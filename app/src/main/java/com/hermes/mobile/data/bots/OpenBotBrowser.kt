package com.hermes.mobile.data.bots

import android.annotation.SuppressLint
import android.content.Context
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import com.hermes.mobile.data.bots.rules.RuleGuard
import com.hermes.mobile.data.bots.rules.RuleSources
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import java.io.IOException

/**
 * `browser-use` / Playwright-ARIA indeksli DOM desenini uygulayan gömülü Open Bot tarayıcısı:
 *
 * Telefonda görünmez (headless) gerçek bir Android WebView açar, JS'i çalıştırır, görünür tüm
 * etkileşimli öğelere (`a`, `button`, `input`, `textarea`, `[role=button]`, `[role=tab]`) sırayla
 * `[1]`, `[2]`, `[3]` kimlikleri verir. Bot ister metinle (`click_text`), ister doğrudan indeksle
 * (`click_index`, `type_index` + `type_text`, `scroll_down`) sayfayla etkileşebilir.
 */
internal object OpenBotBrowser {
    data class InteractiveElement(
        val index: Int,
        val kind: String,
        val label: String,
        val href: String = "",
    )

    data class PageSnapshot(
        val title: String,
        val url: String,
        val text: String,
        val links: List<Pair<String, String>>,
        val elements: List<InteractiveElement> = emptyList(),
        val actionNote: String = "",
    )

    private const val LOAD_TIMEOUT_MS = 14_000L
    private const val SETTLE_MS = 1_100L
    private const val MAX_TEXT_CHARS = 5_000

    suspend fun open(
        context: Context?,
        url: String,
        clickText: String = "",
        clickIndex: Int? = null,
        typeIndex: Int? = null,
        typeText: String = "",
        scrollDown: Boolean = false,
    ): PageSnapshot {
        val cleanUrl = url.trim()
        if (!RuleGuard.isHttpsUrl(cleanUrl)) {
            throw IOException("Tarayıcı yalnızca geçerli https:// adreslerini açar.")
        }
        // JVM birim testlerinde veya Context yokken hafif HTTP okuyucuya düş.
        if (context == null) return httpFallback(cleanUrl)
        // Arka planda/doze'da Android WebView donar veya hata verirse saf HTTP okuyucuya güvenle düş.
        val webResult = runCatching {
            openInWebView(
                appContext = context.applicationContext,
                url = cleanUrl,
                clickText = clickText.trim(),
                clickIndex = clickIndex,
                typeIndex = typeIndex,
                typeText = typeText,
                scrollDown = scrollDown,
            )
        }.getOrNull()
        if (webResult != null && (webResult.text.isNotBlank() || webResult.elements.isNotEmpty())) {
            return webResult
        }
        return runCatching { httpFallback(cleanUrl) }.getOrNull()
            ?: webResult
            ?: PageSnapshot(title = cleanUrl, url = cleanUrl, text = "", links = emptyList())
    }

    private suspend fun httpFallback(cleanUrl: String): PageSnapshot {
        val items = RuleSources.webFeed(cleanUrl)
        val body = items.joinToString("\n\n") { it.text }.take(MAX_TEXT_CHARS)
        val urls = BotLinkFetcher.extractUrls(body)
        return PageSnapshot(
            title = items.firstOrNull()?.sender.orEmpty().ifBlank { cleanUrl },
            url = cleanUrl,
            text = body,
            links = urls.map { it to it },
            elements = urls.mapIndexed { i, u -> InteractiveElement(i + 1, "Link", u, u) },
        )
    }

    @SuppressLint("SetJavaScriptEnabled")
    private suspend fun openInWebView(
        appContext: Context,
        url: String,
        clickText: String,
        clickIndex: Int?,
        typeIndex: Int?,
        typeText: String,
        scrollDown: Boolean,
    ): PageSnapshot = withContext(Dispatchers.Main.immediate) {
        val webView = WebView(appContext)
        try {
            webView.settings.apply {
                javaScriptEnabled = true
                domStorageEnabled = true
                loadsImagesAutomatically = false
                blockNetworkImage = true
                allowFileAccess = false
                allowContentAccess = false
                cacheMode = WebSettings.LOAD_NO_CACHE
                userAgentString = "Mozilla/5.0 (Linux; Android 14; Mobile) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/126.0.0.0 Mobile Safari/537.36"
            }

            val loaded = CompletableDeferred<Unit>()
            webView.webViewClient = object : WebViewClient() {
                override fun shouldOverrideUrlLoading(view: WebView?, request: WebResourceRequest?): Boolean {
                    val target = request?.url?.toString().orEmpty()
                    return !RuleGuard.isHttpsUrl(target)
                }

                override fun onPageFinished(view: WebView?, finishedUrl: String?) {
                    if (!loaded.isCompleted) loaded.complete(Unit)
                }
            }

            webView.loadUrl(url)
            withTimeoutOrNull(LOAD_TIMEOUT_MS) { loaded.await() }
            delay(SETTLE_MS)

            // 1) Tüm görünür etkileşimli öğeleri indeksle (browser-use deseni).
            evalJs(webView, INDEX_DOM_JS)

            val notes = ArrayList<String>()

            // 2) İndeksli metin girişi (ör. arama kutusuna yazma).
            if (typeIndex != null && typeIndex > 0 && typeText.isNotBlank()) {
                val esc = escapeJs(typeText.take(300))
                val typed = decodeJsString(
                    evalJs(
                        webView,
                        """
                        (function(){
                          var el = document.querySelector('[data-ob-idx="$typeIndex"]');
                          if (!el) return '';
                          el.focus();
                          el.value = '$esc';
                          el.dispatchEvent(new Event('input', {bubbles:true}));
                          el.dispatchEvent(new Event('change', {bubbles:true}));
                          if (el.form) { try { el.form.submit(); } catch(e){} }
                          return '[$typeIndex] yazıldı';
                        })()
                        """.trimIndent(),
                    ),
                )
                if (typed.isNotBlank()) {
                    notes += typed
                    delay(1_200L)
                    evalJs(webView, INDEX_DOM_JS)
                }
            }

            // 3) İndeksli veya metinli tıklama.
            if (clickIndex != null && clickIndex > 0) {
                val clicked = decodeJsString(
                    evalJs(
                        webView,
                        """
                        (function(){
                          var el = document.querySelector('[data-ob-idx="$clickIndex"]');
                          if (!el) return '';
                          el.click();
                          return '[$clickIndex] ' + ((el.innerText || el.value || el.getAttribute('aria-label') || 'tıklandı') + '').trim().slice(0, 60);
                        })()
                        """.trimIndent(),
                    ),
                )
                if (clicked.isNotBlank()) {
                    notes += "Tıklandı: $clicked"
                    delay(1_400L)
                }
            } else if (clickText.isNotBlank()) {
                val esc = escapeJs(clickText)
                val clicked = decodeJsString(
                    evalJs(
                        webView,
                        """
                        (function(){
                          var needle = '$esc'.toLowerCase();
                          var nodes = Array.from(document.querySelectorAll('a,button,[role="button"],[role="tab"],input[type="submit"]'));
                          var hit = nodes.find(function(el){
                            var t = ((el.innerText || el.value || el.getAttribute('aria-label') || '') + '').trim().toLowerCase();
                            return t && t.indexOf(needle) >= 0;
                          });
                          if (!hit) return '';
                          hit.click();
                          return ((hit.innerText || hit.value || hit.getAttribute('aria-label') || '') + '').trim().slice(0, 60);
                        })()
                        """.trimIndent(),
                    ),
                )
                if (clicked.isNotBlank()) {
                    notes += "Tıklandı: $clicked"
                    delay(1_400L)
                }
            }

            // 4) İsteğe bağlı aşağı kaydırma (lazy-load içerikler için).
            if (scrollDown) {
                evalJs(webView, "window.scrollBy(0, Math.max(900, window.innerHeight * 2));")
                notes += "Aşağı kaydırıldı"
                delay(900L)
            }

            // Son durum: indeksleri tazele ve temiz JSON çıkar.
            evalJs(webView, INDEX_DOM_JS)
            val rawJson = evalJs(webView, EXTRACT_SNAPSHOT_JS)
            parseSnapshotJson(decodeJsString(rawJson), url, notes.joinToString(" · "))
        } finally {
            runCatching {
                webView.stopLoading()
                webView.loadUrl("about:blank")
                webView.destroy()
            }
        }
    }

    private fun escapeJs(s: String): String =
        s.replace("\\", "\\\\").replace("'", "\\'").replace("\n", " ").replace("\r", " ")

    private const val INDEX_DOM_JS = """
        (function(){
          var idx = 0;
          var sel = 'a[href],button,input:not([type="hidden"]),textarea,select,[role="button"],[role="tab"]';
          var nodes = document.querySelectorAll(sel);
          for (var i = 0; i < nodes.length && idx < 40; i++) {
            var el = nodes[i];
            var st = window.getComputedStyle(el);
            if (st && (st.display === 'none' || st.visibility === 'hidden')) continue;
            idx++;
            el.setAttribute('data-ob-idx', String(idx));
          }
          return idx;
        })()
    """

    private const val EXTRACT_SNAPSHOT_JS = """
        (function(){
          var title = (document.title || '').trim();
          var href = (window.location && window.location.href) ? window.location.href : '';
          var clone = document.body ? document.body.cloneNode(true) : null;
          if (clone) {
            clone.querySelectorAll('script,style,noscript,svg').forEach(function(n){ n.remove(); });
          }
          var txt = clone ? (clone.innerText || clone.textContent || '') : '';
          txt = txt.replace(/\n{3,}/g, '\n\n').trim().slice(0, 5000);
          var els = [];
          var links = [];
          var seen = {};
          var nodes = document.querySelectorAll('[data-ob-idx]');
          for (var i = 0; i < nodes.length && els.length < 35; i++) {
            var el = nodes[i];
            var id = parseInt(el.getAttribute('data-ob-idx') || '0', 10);
            if (!id) continue;
            var tag = (el.tagName || '').toLowerCase();
            var kind = tag === 'a' ? 'Link' : (tag === 'input' || tag === 'textarea' || tag === 'select' ? 'Input' : 'Button');
            var label = ((el.innerText || el.placeholder || el.value || el.getAttribute('aria-label') || '') + '').replace(/\s+/g, ' ').trim().slice(0, 80);
            var u = (tag === 'a' && el.href && /^https:\/\//i.test(el.href)) ? el.href : '';
            if (!label && !u) continue;
            els.push({i: id, k: kind, t: label || u, u: u});
            if (u && !seen[u] && links.length < 25) {
              seen[u] = true;
              links.push({t: label || u, u: u});
            }
          }
          return JSON.stringify({title: title, url: href, text: txt, links: links, elements: els});
        })()
    """

    private suspend fun evalJs(webView: WebView, script: String): String {
        val d = CompletableDeferred<String>()
        webView.evaluateJavascript(script) { value ->
            if (!d.isCompleted) d.complete(value.orEmpty())
        }
        return withTimeoutOrNull(4_000L) { d.await() }.orEmpty()
    }

    internal fun decodeJsString(raw: String): String {
        val t = raw.trim()
        if (t.isEmpty() || t == "null") return ""
        return runCatching { (Json.parseToJsonElement(t) as? JsonPrimitive)?.contentOrNull.orEmpty() }
            .getOrElse { t.trim('"') }
    }

    internal fun parseSnapshotJson(jsonText: String, fallbackUrl: String, actionNote: String = ""): PageSnapshot {
        val obj = runCatching { Json.parseToJsonElement(jsonText) as? JsonObject }.getOrNull()
            ?: return PageSnapshot(title = fallbackUrl, url = fallbackUrl, text = jsonText.take(MAX_TEXT_CHARS), links = emptyList(), actionNote = actionNote)
        val title = (obj["title"] as? JsonPrimitive)?.contentOrNull.orEmpty().ifBlank { fallbackUrl }
        val finalUrl = (obj["url"] as? JsonPrimitive)?.contentOrNull.orEmpty().ifBlank { fallbackUrl }
        val text = (obj["text"] as? JsonPrimitive)?.contentOrNull.orEmpty().take(MAX_TEXT_CHARS)
        val links = (obj["links"] as? JsonArray).orEmpty().mapNotNull { elem ->
            val o = elem as? JsonObject ?: return@mapNotNull null
            val t = (o["t"] as? JsonPrimitive)?.contentOrNull.orEmpty().trim()
            val u = (o["u"] as? JsonPrimitive)?.contentOrNull.orEmpty().trim()
            if (u.startsWith("https://")) (t.ifBlank { u } to u) else null
        }
        val elements = (obj["elements"] as? JsonArray).orEmpty().mapNotNull { elem ->
            val o = elem as? JsonObject ?: return@mapNotNull null
            val idx = (o["i"] as? JsonPrimitive)?.contentOrNull?.toIntOrNull() ?: return@mapNotNull null
            val k = (o["k"] as? JsonPrimitive)?.contentOrNull.orEmpty().ifBlank { "Element" }
            val t = (o["t"] as? JsonPrimitive)?.contentOrNull.orEmpty().trim()
            val u = (o["u"] as? JsonPrimitive)?.contentOrNull.orEmpty().trim()
            InteractiveElement(idx, k, t.ifBlank { u }, u)
        }
        return PageSnapshot(title = title, url = finalUrl, text = text, links = links, elements = elements, actionNote = actionNote)
    }
}
