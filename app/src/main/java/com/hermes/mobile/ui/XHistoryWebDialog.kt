package com.hermes.mobile.ui

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.webkit.CookieManager
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Logout
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.DeleteSweep
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.zIndex
import com.hermes.mobile.data.FeedRepository
import com.hermes.mobile.data.ServerProfile
import com.hermes.mobile.data.XFeedConnectionConfig
import com.hermes.mobile.data.XHistoryEngine
import com.hermes.mobile.data.XHistoryRawPost
import com.hermes.mobile.data.XHistorySyncOutcome
import com.hermes.mobile.data.XHistorySyncProgress
import com.hermes.mobile.ui.theme.HermesColors
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.coroutines.resume

/** Android WebView CookieManager üzerinden X oturum durumu yardımcıları. */
object XHistoryWebSession {

    fun hasActiveSession(): Boolean = runCatching {
        val cm = CookieManager.getInstance()
        XHistoryEngine.hasXAuthCookie(cm.getCookie("https://x.com")) ||
            XHistoryEngine.hasXAuthCookie(cm.getCookie("https://twitter.com"))
    }.getOrDefault(false)

    fun clearSession() {
        runCatching {
            val cm = CookieManager.getInstance()
            val domains = listOf("https://x.com", "https://twitter.com", "https://mobile.x.com")
            for (url in domains) {
                val raw = cm.getCookie(url).orEmpty()
                raw.split(';').forEach { part ->
                    val name = part.substringBefore('=').trim()
                    if (name.isNotBlank()) {
                        cm.setCookie(url, "$name=; Max-Age=0; Path=/; Secure")
                        cm.setCookie(url, "$name=; Max-Age=0; Path=/; Domain=.x.com; Secure")
                        cm.setCookie(url, "$name=; Max-Age=0; Path=/; Domain=.twitter.com; Secure")
                    }
                }
            }
            cm.flush()
        }
    }
}

@SuppressLint("SetJavaScriptEnabled")
private fun createConfiguredXWebView(
    context: Context,
    onUrlChanged: (String) -> Unit,
    onPageLoaded: (String) -> Unit,
    onProgress: (Int) -> Unit = {},
): WebView {
    return WebView(context).apply {
        settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            useWideViewPort = true
            loadWithOverviewMode = true
            allowFileAccess = false
            allowContentAccess = false
            mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
            mediaPlaybackRequiresUserGesture = true
            // Google/X oturum açma akışlarının WebView'da takılmaması için "; wv" belirtecini temizle.
            val cleanUa = userAgentString
                .replace("; wv", "")
                .replace(Regex("""Version/\d+\.\d+\s*"""), "")
            userAgentString = cleanUa
        }
        val cm = CookieManager.getInstance()
        cm.setAcceptCookie(true)
        cm.setAcceptThirdPartyCookies(this, true)

        webChromeClient = object : WebChromeClient() {
            override fun onProgressChanged(view: WebView?, newProgress: Int) {
                onProgress(newProgress)
            }
        }
        webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                // X login, 2FA, Google/Apple OAuth akışları WebView içinde serbestçe tamamlanır.
                return false
            }

            override fun onPageStarted(view: WebView?, url: String?, favicon: Bitmap?) {
                if (!url.isNullOrBlank()) onUrlChanged(url)
            }

            override fun onPageFinished(view: WebView?, url: String?) {
                runCatching { CookieManager.getInstance().flush() }
                if (!url.isNullOrBlank()) {
                    onUrlChanged(url)
                    onPageLoaded(url)
                }
            }
        }
    }
}

/** Tek taramada en çok bu kadar kaydırma (her biri ~1 sn); sayfa sonu daha önce durdurur. */
private const val MAX_SCROLL_PASSES = 25

private suspend fun WebView.evalJsSafe(script: String, timeoutMs: Long = 5000L): String? =
    withTimeoutOrNull(timeoutMs) {
        withContext(Dispatchers.Main.immediate) {
            suspendCancellableCoroutine { cont ->
                evaluateJavascript(script) { value ->
                    if (cont.isActive) cont.resume(value)
                }
            }
        }
    }

/**
 * Açık olan X WebView sayfasından (`https://x.com/i/history` veya `/i/bookmarks`)
 * gönderileri sanal liste kaydırarak toplar, `FeedRepository.ingestXHistoryPosts` ile
 * inceler/kaydeder ve kullanıcı seçtiyse aktarılanları X işaretinden kaldırır.
 */
suspend fun scanXWebViewAndImport(
    webView: WebView,
    repo: FeedRepository,
    profile: ServerProfile?,
    waitForInitialRender: Boolean = false,
    /** Gece işi gibi kimsenin izlemediği taramalarda X'teki kayıtlara asla dokunulmaz. */
    allowRemoveFromX: Boolean = true,
    onProgress: (XHistorySyncProgress) -> Unit = {},
): XHistorySyncOutcome {
    val currentUrl = withContext(Dispatchers.Main.immediate) { webView.url.orEmpty() }
    if (XHistoryEngine.isXLoginRedirectUrl(currentUrl) || !XHistoryWebSession.hasActiveSession()) {
        return XHistorySyncOutcome(loginRequired = true)
    }

    onProgress(XHistorySyncProgress("X History taranıyor", "Gönderiler okunuyor…"))

    // X React SPA'sı `onPageFinished` sonrasında XHR ile tweetleri çizer; görünene kadar kısa bekle.
    if (waitForInitialRender) {
        for (attempt in 0 until 12) {
            val urlNow = withContext(Dispatchers.Main.immediate) { webView.url.orEmpty() }
            if (XHistoryEngine.isXLoginRedirectUrl(urlNow)) {
                return XHistorySyncOutcome(loginRequired = true)
            }
            val probe = XHistoryEngine.parseExtractedPosts(webView.evalJsSafe(XHistoryEngine.EXTRACT_HISTORY_POSTS_JS))
            if (probe.isNotEmpty()) break
            delay(850L)
        }
    }

    val cfg = repo.loadXConfig()
    val seenSet = cfg.processedHistoryIds.toSet()
    val collected = LinkedHashMap<String, XHistoryRawPost>()
    var prevScrollY = -1L
    var stagnantScrolls = 0

    // Kaydırarak yeni gönderileri topla. Üstteki kayıtlar zaten incelenmiş olsa da aşağı
    // inmeye devam edilir: bir taramada en çok 15 kayıt alındığı için daha eskileri
    // ancak böyle sıraya girer. Sayfa sonu (kaydırma ilerlemiyor) ya da 15 yeni kayıtta durur.
    for (pass in 0 until MAX_SCROLL_PASSES) {
        val raw = webView.evalJsSafe(XHistoryEngine.EXTRACT_HISTORY_POSTS_JS)
        val batch = XHistoryEngine.parseExtractedPosts(raw)
        var newlyAddedUnseen = 0
        for (post in batch) {
            val id = post.cleanId
            if (id.isBlank()) continue
            if (collected.putIfAbsent(id, post) == null && id !in seenSet) {
                newlyAddedUnseen++
            }
        }
        val unseenSoFar = collected.keys.count { it !in seenSet }
        onProgress(
            XHistorySyncProgress(
                stage = "X History taranıyor",
                detail = "${collected.size} gönderi bulundu ($unseenSoFar yeni)",
            )
        )
        if (unseenSoFar >= XHistoryEngine.MAX_IMPORT_PER_SYNC) break
        val scrollRes = webView.evalJsSafe(XHistoryEngine.SCROLL_DOWN_JS)
            ?.let(XHistoryEngine::unwrapJsString)?.toLongOrNull() ?: 0L
        if (scrollRes == prevScrollY && pass > 0) {
            stagnantScrolls++
            if (stagnantScrolls >= 2) break
        } else {
            stagnantScrolls = 0
        }
        prevScrollY = scrollRes
        delay(1000L)
    }

    if (collected.isEmpty()) {
        return XHistorySyncOutcome(scannedCount = 0)
    }

    val outcome = repo.ingestXHistoryPosts(
        extracted = collected.values.toList(),
        profile = profile,
        onProgress = onProgress,
    )

    // Kullanıcı "Aktarınca X'ten de kaldır" seçeneğini açtıysa yalnız Room'a güvenle giren ID'leri kaldır.
    var removedCount = 0
    val latestCfg = repo.loadXConfig()
    if (allowRemoveFromX && latestCfg.removeFromXAfterImport && outcome.importedTweetIds.isNotEmpty()) {
        onProgress(
            XHistorySyncProgress(
                stage = "X işareti temizleniyor",
                detail = "${outcome.importedTweetIds.size} kayıt kaldırılıyor…",
            )
        )
        webView.evalJsSafe("window.scrollTo(0, 0); 'ok';")
        delay(650L)
        val removeScript = XHistoryEngine.buildRemoveFromHistoryJs(outcome.importedTweetIds)
        for (step in 0 until 4) {
            val res = webView.evalJsSafe(removeScript)
                ?.let(XHistoryEngine::unwrapJsString)?.toIntOrNull() ?: 0
            removedCount += res
            if (removedCount >= outcome.importedTweetIds.size) break
            webView.evalJsSafe(XHistoryEngine.SCROLL_DOWN_JS)
            delay(750L)
        }
        if (removedCount > 0) {
            val finalOutcome = outcome.copy(removedFromXCount = removedCount)
            repo.recordHistorySyncSummary(finalOutcome.summary())
            return finalOutcome
        }
    }

    return outcome
}

/**
 * Ekransız (gece) X taraması: telefondaki X oturumuyla görünmez bir WebView açar,
 * kayıtlar sayfasını yükler ve [scanXWebViewAndImport] ile içeri alır. X'teki
 * kayıtlara dokunmaz. Oturum yoksa ya da sayfa yüklenmezse sessizce çıkar.
 */
suspend fun runHeadlessXScan(
    context: Context,
    repo: FeedRepository,
    profile: ServerProfile?,
): XHistorySyncOutcome {
    if (!XHistoryWebSession.hasActiveSession()) return XHistorySyncOutcome(loginRequired = true)
    val targetUrl = repo.loadXConfig().effectiveHistoryUrl
    var webView: WebView? = null
    return try {
        val loaded = kotlinx.coroutines.CompletableDeferred<Unit>()
        withContext(Dispatchers.Main.immediate) {
            val wv = createConfiguredXWebView(
                context = context.applicationContext,
                onUrlChanged = {},
                onPageLoaded = { if (!loaded.isCompleted) loaded.complete(Unit) },
            )
            // Pencereye bağlı olmayan WebView'a telefon boyutunda bir alan ver ki kaydırma çalışsın.
            val w = 1080
            val h = 2340
            wv.measure(
                android.view.View.MeasureSpec.makeMeasureSpec(w, android.view.View.MeasureSpec.EXACTLY),
                android.view.View.MeasureSpec.makeMeasureSpec(h, android.view.View.MeasureSpec.EXACTLY),
            )
            wv.layout(0, 0, w, h)
            wv.loadUrl(targetUrl)
            webView = wv
        }
        if (withTimeoutOrNull(45_000L) { loaded.await() } == null) {
            return XHistorySyncOutcome(error = "X sayfası gece taramasında yüklenmedi")
        }
        val wv = webView ?: return XHistorySyncOutcome(error = "WebView açılamadı")
        scanXWebViewAndImport(
            webView = wv,
            repo = repo,
            profile = profile,
            waitForInitialRender = true,
            allowRemoveFromX = false,
        )
    } catch (t: Throwable) {
        if (t is kotlinx.coroutines.CancellationException) throw t
        XHistorySyncOutcome(error = t.message ?: t.javaClass.simpleName)
    } finally {
        val wv = webView
        if (wv != null) {
            withContext(kotlinx.coroutines.NonCancellable + Dispatchers.Main) {
                runCatching {
                    wv.stopLoading()
                    wv.destroy()
                }
            }
        }
    }
}

/**
 * Kullanıcının kendi X hesabına giriş yapıp `https://x.com/i/history` (veya `/i/bookmarks`)
 * sayfasını canlı görebildiği, tek dokunuşla tarayıp AI incelemesiyle Akışa aktardığı tam ekran pencere.
 */
@Composable
fun XHistoryWebDialog(
    initialConfig: XFeedConnectionConfig,
    repo: FeedRepository,
    profile: ServerProfile?,
    onConfigUpdated: (XFeedConnectionConfig) -> Unit,
    onCompleted: (XHistorySyncOutcome) -> Unit,
    onDismiss: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    var targetUrl by remember(initialConfig) { mutableStateOf(initialConfig.effectiveHistoryUrl) }
    var currentUrl by remember { mutableStateOf(targetUrl) }
    var loggedIn by remember { mutableStateOf(XHistoryWebSession.hasActiveSession()) }
    var loadProgress by remember { mutableIntStateOf(0) }
    var autoAnalyze by remember(initialConfig) { mutableStateOf(initialConfig.autoAnalyzeHistory) }
    var removeAfterImport by remember(initialConfig) { mutableStateOf(initialConfig.removeFromXAfterImport) }
    var scanning by remember { mutableStateOf(false) }
    var progressState by remember { mutableStateOf<XHistorySyncProgress?>(null) }
    var statusBanner by remember { mutableStateOf<String?>(null) }
    var webViewRef by remember { mutableStateOf<WebView?>(null) }

    fun persistToggles(
        nextUrl: String = targetUrl,
        nextAnalyze: Boolean = autoAnalyze,
        nextRemove: Boolean = removeAfterImport,
    ) {
        val updated = repo.loadXConfig().copy(
            historyUrl = nextUrl,
            autoAnalyzeHistory = nextAnalyze,
            removeFromXAfterImport = nextRemove,
        )
        repo.saveXConfig(updated)
        onConfigUpdated(repo.loadXConfig())
    }

    BackHandler(enabled = true) {
        if (!scanning) onDismiss()
    }
    Surface(
        color = HermesColors.Background,
        modifier = Modifier
            .fillMaxSize()
            .zIndex(95f),
    ) {
        Column(
            Modifier
                .fillMaxSize()
                .background(HermesColors.Background)
                .imePadding(),
        ) {
            // ── Üst Çubuk ──────────────────────────────────────────────
            Row(
                Modifier
                    .fillMaxWidth()
                    .background(HermesColors.Surface)
                    .padding(horizontal = 8.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                IconButton(enabled = !scanning, onClick = onDismiss) {
                    Icon(Icons.Default.Close, contentDescription = S.t2("Kapat", "Close"), tint = HermesColors.TextPrimary)
                }
                Column(Modifier.weight(1f)) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Box(
                            Modifier
                                .size(8.dp)
                                .clip(CircleShape)
                                .background(if (loggedIn) HermesColors.Online else HermesColors.Busy),
                        )
                        Text(
                            text = if (loggedIn) S.t2("X Hesabı Bağlı", "X Account Connected")
                            else S.t2("X Hesabına Giriş Yap", "Sign in to X"),
                            color = HermesColors.TextPrimary,
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    Text(
                        text = currentUrl.removePrefix("https://").take(48),
                        color = HermesColors.TextFaint,
                        style = MaterialTheme.typography.labelSmall,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                IconButton(
                    enabled = !scanning,
                    onClick = { webViewRef?.reload() },
                ) {
                    Icon(Icons.Default.Refresh, contentDescription = S.t2("Yenile", "Reload"), tint = HermesColors.TextSecondary)
                }
                if (loggedIn) {
                    val signedOutMsg = S.t2("X oturumu kapatıldı. Tekrar giriş yapabilirsin.", "Signed out of X.")
                    IconButton(
                        enabled = !scanning,
                        onClick = {
                            XHistoryWebSession.clearSession()
                            loggedIn = false
                            statusBanner = signedOutMsg
                            webViewRef?.loadUrl(targetUrl)
                        },
                    ) {
                        Icon(Icons.AutoMirrored.Filled.Logout, contentDescription = S.t2("X çıkışı", "Sign out"), tint = HermesColors.TextMuted)
                    }
                }
            }

            if (loadProgress in 1..99) {
                LinearProgressIndicator(
                    progress = { loadProgress / 100f },
                    modifier = Modifier.fillMaxWidth().height(2.dp),
                    color = HermesColors.Midground,
                )
            }

            // ── Sayfa Seçici Çipler: Geçmiş vs Yer İşaretleri ───────────
            Row(
                Modifier
                    .fillMaxWidth()
                    .background(HermesColors.Surface)
                    .horizontalScroll(rememberScrollState())
                    .padding(horizontal = 12.dp, vertical = 6.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                val pages = listOf(
                    XHistoryEngine.DEFAULT_HISTORY_URL to "x.com/i/history",
                    XHistoryEngine.BOOKMARKS_URL to "x.com/i/bookmarks",
                )
                pages.forEach { (url, label) ->
                    val selected = targetUrl == url
                    Surface(
                        onClick = {
                            if (!scanning) {
                                targetUrl = url
                                persistToggles(nextUrl = url)
                                webViewRef?.loadUrl(url)
                            }
                        },
                        shape = RoundedCornerShape(16.dp),
                        color = if (selected) HermesColors.Midground else HermesColors.SurfaceDim,
                    ) {
                        Text(
                            text = label,
                            color = if (selected) HermesColors.OnAccent else HermesColors.TextSecondary,
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                        )
                    }
                }
                val seenCount = repo.loadXConfig().processedHistoryIds.size
                if (seenCount > 0) {
                    Text(
                        text = S.t2("$seenCount incelendi", "$seenCount seen"),
                        color = HermesColors.TextMuted,
                        style = MaterialTheme.typography.labelSmall,
                    )
                }
            }

            // ── Canlı X WebView ─────────────────────────────────────────
            Box(Modifier.weight(1f).fillMaxWidth()) {
                AndroidView(
                    factory = { ctx ->
                        createConfiguredXWebView(
                            context = ctx,
                            onUrlChanged = { u ->
                                currentUrl = u
                                loggedIn = XHistoryWebSession.hasActiveSession() && !XHistoryEngine.isXLoginRedirectUrl(u)
                            },
                            onPageLoaded = { u ->
                                currentUrl = u
                                val nowLoggedIn = XHistoryWebSession.hasActiveSession() && !XHistoryEngine.isXLoginRedirectUrl(u)
                                loggedIn = nowLoggedIn
                                // Giriş yeni tamamlanıp X ana sayfaya döndüyse otomatik /i/history'ye götür
                                if (nowLoggedIn && (u.endsWith("x.com/home") || u.endsWith("x.com/home/"))) {
                                    webViewRef?.loadUrl(targetUrl)
                                }
                            },
                            onProgress = { loadProgress = it },
                        ).also { wv ->
                            webViewRef = wv
                            wv.loadUrl(targetUrl)
                        }
                    },
                    modifier = Modifier.fillMaxSize(),
                )

                DisposableEffect(Unit) {
                    onDispose {
                        runCatching { CookieManager.getInstance().flush() }
                        webViewRef?.destroy()
                        webViewRef = null
                    }
                }
            }

            // ── Alt Aksiyon Paneli ──────────────────────────────────────
            Column(
                Modifier
                    .fillMaxWidth()
                    .background(HermesColors.Surface)
                    .border(1.dp, HermesColors.Border)
                    .padding(horizontal = 12.dp, vertical = 10.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                if (progressState != null) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp, color = HermesColors.Midground)
                        Text(
                            text = listOf(progressState!!.stage, progressState!!.detail)
                                .filter { it.isNotBlank() }
                                .joinToString(" · "),
                            color = HermesColors.TextPrimary,
                            style = MaterialTheme.typography.labelMedium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                } else if (!statusBanner.isNullOrBlank()) {
                    Text(
                        text = statusBanner!!,
                        color = HermesColors.TextSecondary,
                        style = MaterialTheme.typography.labelMedium,
                    )
                } else if (!loggedIn) {
                    Text(
                        text = S.t2(
                            "Yukarıda X hesabına 1 kez giriş yap; sonra tek tıkla x.com/i/history kayıtlarını inceleyip Akışa aktaracağız.",
                            "Sign in to X once above, then tap Scan to analyze and import your x.com/i/history.",
                        ),
                        color = HermesColors.TextSecondary,
                        style = MaterialTheme.typography.labelSmall,
                    )
                }

                // Seçenek Çipleri: AI İncele & Aktarınca X'ten Kaldır
                Row(
                    Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Surface(
                        onClick = {
                            if (!scanning) {
                                autoAnalyze = !autoAnalyze
                                persistToggles(nextAnalyze = autoAnalyze)
                            }
                        },
                        shape = RoundedCornerShape(14.dp),
                        color = if (autoAnalyze) HermesColors.Online.copy(alpha = 0.16f) else HermesColors.SurfaceDim,
                        modifier = Modifier.border(
                            1.dp,
                            if (autoAnalyze) HermesColors.Online.copy(alpha = 0.5f) else HermesColors.Border,
                            RoundedCornerShape(14.dp),
                        ),
                    ) {
                        Row(
                            Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(5.dp),
                        ) {
                            Icon(
                                Icons.Default.AutoAwesome,
                                contentDescription = null,
                                tint = if (autoAnalyze) HermesColors.Online else HermesColors.TextMuted,
                                modifier = Modifier.size(14.dp),
                            )
                            Text(
                                text = S.t2("AI İncele", "AI Triage") + if (autoAnalyze) " ✓" else "",
                                color = if (autoAnalyze) HermesColors.Online else HermesColors.TextSecondary,
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.Medium,
                            )
                        }
                    }

                    Surface(
                        onClick = {
                            if (!scanning) {
                                removeAfterImport = !removeAfterImport
                                persistToggles(nextRemove = removeAfterImport)
                            }
                        },
                        shape = RoundedCornerShape(14.dp),
                        color = if (removeAfterImport) HermesColors.Midground.copy(alpha = 0.18f) else HermesColors.SurfaceDim,
                        modifier = Modifier.border(
                            1.dp,
                            if (removeAfterImport) HermesColors.Midground.copy(alpha = 0.55f) else HermesColors.Border,
                            RoundedCornerShape(14.dp),
                        ),
                    ) {
                        Row(
                            Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(5.dp),
                        ) {
                            Icon(
                                Icons.Default.DeleteSweep,
                                contentDescription = null,
                                tint = if (removeAfterImport) HermesColors.Midground else HermesColors.TextMuted,
                                modifier = Modifier.size(14.dp),
                            )
                            Text(
                                text = S.t2("Aktarınca X'ten Kaldır", "Remove from X after sync") + if (removeAfterImport) " ✓" else "",
                                color = if (removeAfterImport) HermesColors.Midground else HermesColors.TextSecondary,
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.Medium,
                            )
                        }
                    }
                }

                // Ana Tara ve Akışa Aktar Düğmesi
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Surface(
                        onClick = {
                            val wv = webViewRef ?: return@Surface
                            if (scanning) return@Surface
                            scanning = true
                            statusBanner = null
                            persistToggles()
                            scope.launch {
                                val outcome = scanXWebViewAndImport(
                                    webView = wv,
                                    repo = repo,
                                    profile = profile,
                                    waitForInitialRender = false,
                                    onProgress = { progressState = it },
                                )
                                scanning = false
                                progressState = null
                                onConfigUpdated(repo.loadXConfig())
                                if (outcome.importedCount > 0) {
                                    onCompleted(outcome)
                                } else {
                                    statusBanner = outcome.summary()
                                }
                            }
                        },
                        enabled = loggedIn && !scanning,
                        shape = RoundedCornerShape(12.dp),
                        color = if (loggedIn) HermesColors.Midground else HermesColors.SurfaceDim,
                        modifier = Modifier.weight(1f),
                    ) {
                        Row(
                            Modifier.padding(horizontal = 14.dp, vertical = 11.dp),
                            horizontalArrangement = Arrangement.Center,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Icon(
                                Icons.Default.CheckCircle,
                                contentDescription = null,
                                tint = if (loggedIn) HermesColors.OnAccent else HermesColors.TextFaint,
                                modifier = Modifier.size(17.dp),
                            )
                            Spacer(Modifier.width(7.dp))
                            Text(
                                text = if (scanning) S.t2("İnceleniyor…", "Analyzing…")
                                else S.t2("Şimdi Tara ve Akışa Aktar", "Scan & Import to Feed"),
                                color = if (loggedIn) HermesColors.OnAccent else HermesColors.TextFaint,
                                style = MaterialTheme.typography.labelLarge,
                                fontWeight = FontWeight.SemiBold,
                            )
                        }
                    }
                }
            }
        }
    }
}

/**
 * Oturum zaten açıksa (`XHistoryWebSession.hasActiveSession()`), kullanıcı "X History Tara"
 * veya aşağı çek-yenile dediğinde görünmeden `x.com/i/history` sayfasını yükleyip
 * yeni gönderileri toplayan hafif 1dp arka plan WebView tarayıcısı.
 */
@Composable
fun XHistorySilentScanner(
    targetUrl: String,
    repo: FeedRepository,
    profile: ServerProfile?,
    modifier: Modifier = Modifier,
    onProgress: (XHistorySyncProgress) -> Unit,
    onFinished: (XHistorySyncOutcome) -> Unit,
) {
    val scope = rememberCoroutineScope()
    var webViewRef by remember { mutableStateOf<WebView?>(null) }
    var pageLoadedOnce by remember { mutableStateOf(false) }
    var finished by remember { mutableStateOf(false) }

    // Sayfa 28 sn'de hiç yüklenmezse zaman aşımı. Tarama başladıysa kesilmez: model
    // kayıt başına ~10 sn istiyor, 15 kayıt dakikalar sürebilir (üst sınır 8 dk).
    LaunchedEffect(targetUrl) {
        delay(28_000L)
        if (!finished && !pageLoadedOnce) {
            finished = true
            onFinished(XHistorySyncOutcome(error = "X sayfası zaman aşımına uğradı — tarayıcıda açıp kontrol et"))
            return@LaunchedEffect
        }
        delay(8 * 60_000L - 28_000L)
        if (!finished) {
            finished = true
            onFinished(XHistorySyncOutcome(error = "X taraması 8 dakikada bitmedi — gelenler kaydedildi, kalanı sonra"))
        }
    }

    AndroidView(
        factory = { ctx ->
            createConfiguredXWebView(
                context = ctx,
                onUrlChanged = { u ->
                    if (!finished && XHistoryEngine.isXLoginRedirectUrl(u)) {
                        finished = true
                        onFinished(XHistorySyncOutcome(loginRequired = true))
                    }
                },
                onPageLoaded = { u ->
                    if (finished) return@createConfiguredXWebView
                    if (XHistoryEngine.isXLoginRedirectUrl(u)) {
                        finished = true
                        onFinished(XHistorySyncOutcome(loginRequired = true))
                        return@createConfiguredXWebView
                    }
                    if (!pageLoadedOnce) {
                        pageLoadedOnce = true
                        val wv = webViewRef ?: return@createConfiguredXWebView
                        scope.launch {
                            val outcome = scanXWebViewAndImport(
                                webView = wv,
                                repo = repo,
                                profile = profile,
                                waitForInitialRender = true,
                                onProgress = onProgress,
                            )
                            if (!finished) {
                                finished = true
                                onFinished(outcome)
                            }
                        }
                    }
                },
            ).also { wv ->
                webViewRef = wv
                wv.loadUrl(targetUrl)
            }
        },
        modifier = modifier.alpha(0f),
    )

    DisposableEffect(Unit) {
        onDispose {
            webViewRef?.destroy()
            webViewRef = null
        }
    }
}
