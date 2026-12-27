package com.hermes.mobile.data

import com.hermes.mobile.data.db.FeedItemEntity
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.time.Instant
import java.util.Locale

/**
 * X Hesabı Geçmiş / Yer İşaretleri (`https://x.com/i/history` & `https://x.com/i/bookmarks`)
 * tarama, yinelenen gönderi engelleme (dedup), X'ten opsiyonel kaldırma ve yerel AI inceleme motoru.
 */
@Serializable
data class XHistoryRawPost(
    @SerialName("id") val tweetId: String,
    val handle: String = "",
    val author: String = "",
    val text: String = "",
    @SerialName("quote_text") val quoteText: String = "",
    @SerialName("media_type") val mediaType: String = "none",
    @SerialName("image_urls") val imageUrls: List<String> = emptyList(),
    @SerialName("source_url") val sourceUrl: String = "",
    @SerialName("published_at_iso") val publishedAtIso: String = "",
    @SerialName("published_at_ms") val publishedAtMs: Long = 0L,
    val likes: Int = 0,
    val reposts: Int = 0,
    val replies: Int = 0,
    @SerialName("can_unbookmark") val canUnbookmark: Boolean = false,
) {
    val cleanId: String get() = tweetId.trim().filter { it.isDigit() }
    val cleanHandle: String get() = handle.trim().removePrefix("@")
    val canonicalUrl: String
        get() = sourceUrl.trim().ifBlank {
            val h = cleanHandle.ifBlank { "i" }
            "https://x.com/$h/status/$cleanId"
        }
}

@Serializable
data class XHistoryAiTriage(
    /** `"EVET"` | `"KISMEN"` | `"HAYIR"` */
    @SerialName("isimize_yarar") val verdict: String = "KISMEN",
    @SerialName("ne_yapiyor") val whatItDoes: String = "",
    @SerialName("yorum") val comment: String = "",
    @SerialName("aksiyon") val action: String = "",
    @SerialName("model") val modelName: String = "",
    /** `hermes` | `yerel_yz` | `mobil` | `is` | `genel` (boşsa eski kayıt). */
    @SerialName("konu") val topic: String = "",
)

/** Triyaj konu etiketleri ve ekranda görünen adları. */
object FeedTopics {
    val labels: Map<String, String> = linkedMapOf(
        "hermes" to "Hermes gelişim",
        "yerel_yz" to "Yerel yapay zekâ",
        "mobil" to "Mobil",
        "is" to "İş",
        "genel" to "Genel",
    )

    fun normalize(raw: String?): String {
        val s = raw?.trim()?.lowercase(java.util.Locale.ROOT).orEmpty()
            .replace("\u0307", "") // "İ" küçültülünce kalan birleşik nokta
            .replace('ı', 'i').replace('ş', 's').replace('ç', 'c').replace('ğ', 'g').replace('ö', 'o').replace('ü', 'u')
            .replace(' ', '_').replace('-', '_')
        return when {
            s.isBlank() -> ""
            s.startsWith("hermes") -> "hermes"
            s.contains("yerel") || s.contains("local") || s == "yz" || s.contains("model") -> "yerel_yz"
            s.startsWith("mobil") || s.contains("android") || s.contains("mobile") -> "mobil"
            s == "is" || s.startsWith("is_") || s.contains("bilirkisi") || s.contains("work") -> "is"
            else -> "genel"
        }
    }

    fun label(key: String): String = labels[key].orEmpty()
}

data class XHistorySyncProgress(
    val stage: String,
    val detail: String = "",
    val processed: Int = 0,
    val total: Int = 0,
)

data class XHistorySyncOutcome(
    val scannedCount: Int = 0,
    val skippedSeenCount: Int = 0,
    val importedCount: Int = 0,
    val analyzedCount: Int = 0,
    val removedFromXCount: Int = 0,
    val importedTweetIds: List<String> = emptyList(),
    val loginRequired: Boolean = false,
    val error: String? = null,
) {
    fun summary(): String = when {
        loginRequired -> "X oturumu gerekli — hesabına giriş yap"
        !error.isNullOrBlank() -> "Hata: $error"
        importedCount > 0 -> buildString {
            append("✓ $importedCount yeni X gönderisi eklendi")
            if (analyzedCount > 0) append(" ($analyzedCount incelendi)")
            if (removedFromXCount > 0) append(" · $removedFromXCount X'ten kaldırıldı")
            if (skippedSeenCount > 0) append(" · $skippedSeenCount zaten işlenmişti")
        }
        scannedCount > 0 && skippedSeenCount > 0 ->
            "Yeni gönderi yok ($skippedSeenCount kayıt zaten incelenmişti)"
        scannedCount == 0 ->
            "Sayfada gönderi bulunamadı — X'te işaretli/geçmiş kaydın olduğuna emin ol"
        else -> "X Geçmişi güncel"
    }
}

object XHistoryEngine {

    const val DEFAULT_HISTORY_URL = "https://x.com/i/history"
    const val BOOKMARKS_URL = "https://x.com/i/bookmarks"
    const val MAX_PROCESSED_IDS = 2000
    const val MAX_IMPORT_PER_SYNC = 15

    /** Room `thread_text` içinde geriye dönük uyumlu AI inceleme başlığı (FTS4 aramasına da girer). */
    const val TRIAGE_PREFIX = "[HERMES_AI_TRIAGE]"

    /** JSON'daki sondaki virgül (`,}`); süslü parantez kaçışlı — Android ICU uyumlu. */
    val TRAILING_COMMA = Regex(",\\s*\\}")
    private const val QUOTE_SEPARATOR = "\n---ALINTI---\n"

    /**
     * `https://x.com/i/history` veya `https://x.com/i/bookmarks` sayfasında çalışarak
     * görünür gönderileri ve varsa fallback `/status/` kartlarını JSON dizi olarak çıkarır.
     */
    val EXTRACT_HISTORY_POSTS_JS: String = """
        (function() {
          try {
            var parseMetric = function(s) {
              if (!s) return 0;
              var m = String(s).replace(/\./g, '').match(/([\d.,]+)\s*([KMkm])?/);
              if (!m) return 0;
              var n = parseFloat(m[1].replace(',', '.'));
              var u = (m[2] || '').toUpperCase();
              if (u === 'K') n *= 1000;
              if (u === 'M') n *= 1000000;
              return Math.round(n) || 0;
            };
            var metricOf = function(el, tid) {
              var b = el.querySelector('[data-testid="' + tid + '"]');
              return b ? parseMetric(b.getAttribute('aria-label') || b.innerText || '') : 0;
            };
            var seen = Object.create(null);
            var out = [];
            var articles = document.querySelectorAll('article[data-testid="tweet"], article[role="article"]');
            for (var i = 0; i < articles.length; i++) {
              var a = articles[i];
              var id = '';
              var handle = '';
              var links = a.querySelectorAll('a[href*="/status/"]');
              for (var j = 0; j < links.length; j++) {
                var href = links[j].getAttribute('href') || '';
                var m = href.match(/\/([A-Za-z0-9_]{1,20})\/status\/(\d{5,25})/);
                if (m) {
                  handle = m[1];
                  id = m[2];
                  break;
                }
              }
              if (!id || seen[id]) continue;
              seen[id] = true;

              var author = '';
              var un = a.querySelector('div[data-testid="User-Name"]');
              if (un) {
                var firstSpan = un.querySelector('span');
                if (firstSpan && firstSpan.innerText) author = firstSpan.innerText.trim();
                if (!handle) {
                  var uLinks = un.querySelectorAll('a[href^="/"]');
                  for (var k = 0; k < uLinks.length; k++) {
                    var hm = (uLinks[k].getAttribute('href') || '').match(/^\/([A-Za-z0-9_]{1,20})$/);
                    if (hm) { handle = hm[1]; break; }
                  }
                }
              }

              var tweetTexts = a.querySelectorAll('div[data-testid="tweetText"]');
              var mainText = tweetTexts.length > 0 ? (tweetTexts[0].innerText || '').trim() : '';
              var quoteText = tweetTexts.length > 1 ? (tweetTexts[1].innerText || '').trim() : '';

              var images = [];
              var imgs = a.querySelectorAll('img');
              for (var p = 0; p < imgs.length; p++) {
                var src = imgs[p].getAttribute('src') || '';
                if (src.indexOf('pbs.twimg.com/media/') !== -1 ||
                    src.indexOf('pbs.twimg.com/ext_tw_video_thumb/') !== -1 ||
                    src.indexOf('pbs.twimg.com/tweet_video_thumb/') !== -1 ||
                    src.indexOf('pbs.twimg.com/amplify_video_thumb/') !== -1 ||
                    src.indexOf('pbs.twimg.com/card_img/') !== -1) {
                  if (images.indexOf(src) === -1) images.push(src);
                }
              }
              var vids = a.querySelectorAll('video');
              for (var v = 0; v < vids.length; v++) {
                var poster = vids[v].getAttribute('poster') || '';
                if (poster && images.indexOf(poster) === -1) images.push(poster);
              }
              var hasVideo = !!a.querySelector('div[data-testid="videoPlayer"], div[data-testid="videoComponent"], video');
              var isGif = !!(a.innerText && a.querySelector('div[data-testid="videoPlayer"] span') &&
                (a.querySelector('div[data-testid="videoPlayer"]').innerText || '').indexOf('GIF') !== -1);
              var mediaType = isGif ? 'gif' : (hasVideo ? 'video' : (images.length > 0 ? 'photo' : 'none'));

              var timeEl = a.querySelector('time[datetime]');
              var iso = timeEl ? (timeEl.getAttribute('datetime') || '') : '';
              var canUnbookmark = !!a.querySelector('[data-testid="removeBookmark"]');

              out.push({
                id: id,
                handle: handle || 'x',
                author: author || handle || 'X',
                text: mainText,
                quote_text: quoteText,
                media_type: mediaType,
                image_urls: images.slice(0, 4),
                source_url: 'https://x.com/' + (handle || 'i') + '/status/' + id,
                published_at_iso: iso,
                likes: metricOf(a, 'like') || metricOf(a, 'unlike'),
                reposts: metricOf(a, 'retweet') || metricOf(a, 'unretweet'),
                replies: metricOf(a, 'reply'),
                can_unbookmark: canUnbookmark
              });
            }

            // Fallback: yeni X History sekmeleri makale/video kartı olarak doğrudan link sunuyorsa yakala
            if (out.length === 0) {
              var main = document.querySelector('main') || document.body;
              var allLinks = main ? main.querySelectorAll('a[href*="/status/"]') : [];
              for (var q = 0; q < allLinks.length; q++) {
                var lh = allLinks[q].getAttribute('href') || '';
                var lm = lh.match(/\/([A-Za-z0-9_]{1,20})\/status\/(\d{5,25})/);
                if (!lm || seen[lm[2]]) continue;
                seen[lm[2]] = true;
                var card = allLinks[q].closest('div[data-testid="cellInnerDiv"]') || allLinks[q].parentElement;
                var txt = card ? (card.innerText || '').trim().slice(0, 600) : '';
                out.push({
                  id: lm[2],
                  handle: lm[1],
                  author: lm[1],
                  text: txt,
                  quote_text: '',
                  media_type: 'none',
                  image_urls: [],
                  source_url: 'https://x.com/' + lm[1] + '/status/' + lm[2],
                  published_at_iso: '',
                  likes: 0,
                  reposts: 0,
                  replies: 0,
                  can_unbookmark: !!(card && card.querySelector('[data-testid="removeBookmark"]'))
                });
              }
            }
            return JSON.stringify(out);
          } catch (e) {
            return '[]';
          }
        })();
    """.trimIndent()

    val SCROLL_DOWN_JS: String = """
        (function() {
          try {
            var before = window.scrollY || document.documentElement.scrollTop || 0;
            var step = Math.max(Math.round((window.innerHeight || 0) * 0.85), 900);
            window.scrollBy(0, step);
            return String(before);
          } catch (e) { return '0'; }
        })();
    """.trimIndent()

    /**
     * Yalnız Room'a güvenle yazılmış sayısal tweet ID'leri için X sayfasındaki
     * `[data-testid="removeBookmark"]` düğmesini tetikler. Kullanıcının kendi tweetini
     * asla silmez; yalnız yer işareti / history işaretini kaldırır.
     */
    fun buildRemoveFromHistoryJs(tweetIds: Collection<String>): String {
        val safeIds = tweetIds
            .map { it.trim().filter { ch -> ch.isDigit() } }
            .filter { it.length in 5..25 }
            .distinct()
        if (safeIds.isEmpty()) return "0"
        val jsArray = safeIds.joinToString(",") { "\"$it\"" }
        return """
            (function() {
              try {
                var targets = [$jsArray];
                var removed = 0;
                var articles = document.querySelectorAll('article[data-testid="tweet"], article[role="article"]');
                for (var i = 0; i < articles.length; i++) {
                  var a = articles[i];
                  var matched = false;
                  var links = a.querySelectorAll('a[href*="/status/"]');
                  for (var j = 0; j < links.length; j++) {
                    var href = links[j].getAttribute('href') || '';
                    for (var k = 0; k < targets.length; k++) {
                      if (href.indexOf('/status/' + targets[k]) !== -1) {
                        matched = true;
                        break;
                      }
                    }
                    if (matched) break;
                  }
                  if (!matched) continue;
                  var btn = a.querySelector('[data-testid="removeBookmark"]');
                  if (btn) {
                    btn.click();
                    removed++;
                  }
                }
                return String(removed);
              } catch (e) {
                return '0';
              }
            })();
        """.trimIndent()
    }

    /** WebView `evaluateJavascript` sonucunu temizleyip [XHistoryRawPost] listesine çevirir. */
    fun parseExtractedPosts(jsEvalResult: String?): List<XHistoryRawPost> {
        if (jsEvalResult.isNullOrBlank() || jsEvalResult == "null") return emptyList()
        val unwrapped = unwrapJsString(jsEvalResult)
        if (!unwrapped.startsWith("[")) return emptyList()
        val parsed = runCatching { FeedJson.decodeFromString<List<XHistoryRawPost>>(unwrapped) }
            .getOrDefault(emptyList())
        return parsed
            .filter { it.cleanId.length >= 5 }
            .distinctBy { it.cleanId }
    }

    /** Android `WebView.evaluateJavascript` çift tırnaklı JSON string döndürdüğünde temizler. */
    internal fun unwrapJsString(raw: String): String {
        val trimmed = raw.trim()
        if (trimmed.startsWith("\"") && trimmed.endsWith("\"") && trimmed.length >= 2) {
            return runCatching { FeedJson.decodeFromString<String>(trimmed) }.getOrDefault(trimmed)
        }
        return trimmed
    }

    /** X cookie dizesinden aktif oturum olup olmadığını kontrol eder (`auth_token` varlığı). */
    fun hasXAuthCookie(cookieHeader: String?): Boolean {
        if (cookieHeader.isNullOrBlank()) return false
        return cookieHeader.split(';').any { part ->
            val kv = part.trim()
            kv.startsWith("auth_token=") && kv.substringAfter('=').trim().length >= 10
        }
    }

    /** WebView oturum yoksa X'in yönlendirdiği login/onboarding adreslerini tanır. */
    fun isXLoginRedirectUrl(url: String?): Boolean {
        if (url.isNullOrBlank()) return false
        val low = url.lowercase(Locale.ROOT)
        return low.contains("/i/flow/login") ||
            low.contains("/i/jf/onboarding") ||
            low.contains("redirect_after_login") ||
            low.contains("x.com/login") ||
            low.contains("twitter.com/login") ||
            low.contains("/account/access")
    }

    /** Daha önce incelenmiş ID'leri çıkarır; yalnız taze gönderileri sırasıyla döndürür. */
    fun filterUnseenPosts(
        extracted: List<XHistoryRawPost>,
        processedIds: Collection<String>,
        maxBatch: Int = MAX_IMPORT_PER_SYNC,
    ): Pair<List<XHistoryRawPost>, Int> {
        val seen = processedIds.map { it.trim().filter { ch -> ch.isDigit() } }.toSet()
        val fresh = mutableListOf<XHistoryRawPost>()
        var skipped = 0
        for (post in extracted) {
            val id = post.cleanId
            if (id.isBlank()) continue
            if (id in seen) {
                skipped++
            } else if (fresh.size < maxBatch) {
                fresh += post
            }
        }
        return fresh to skipped
    }

    /** Yeni işlenen ID'leri kalıcı `processedHistoryIds` defterine birleştirir (en fazla [MAX_PROCESSED_IDS]). */
    fun mergeProcessedIds(existing: List<String>, newlyProcessed: Collection<String>): List<String> {
        val ordered = LinkedHashSet<String>()
        existing.forEach { id ->
            val c = id.trim().filter { it.isDigit() }
            if (c.isNotBlank()) ordered.add(c)
        }
        newlyProcessed.forEach { id ->
            val c = id.trim().filter { it.isDigit() }
            if (c.isNotBlank()) ordered.add(c)
        }
        val list = ordered.toList()
        return if (list.size > MAX_PROCESSED_IDS) list.takeLast(MAX_PROCESSED_IDS) else list
    }

    fun parseIsoTimestampMs(iso: String?, fallbackMs: Long): Long {
        if (iso.isNullOrBlank()) return fallbackMs
        return runCatching { Instant.parse(iso.trim()).toEpochMilli() }.getOrDefault(fallbackMs)
    }

    /** Ham X geçmiş gönderisini (+ opsiyonel AI incelemesini) Room [FeedItemEntity] kartına dönüştürür. */
    fun toFeedEntity(
        post: XHistoryRawPost,
        triage: XHistoryAiTriage? = null,
        enrichedFromFx: FeedItemEntity? = null,
        fallbackNowMs: Long = System.currentTimeMillis(),
    ): FeedItemEntity {
        val cleanId = post.cleanId
        val handle = post.cleanHandle.ifBlank {
            enrichedFromFx?.handle?.removePrefix("@").orEmpty().ifBlank { "x" }
        }
        val author = post.author.trim().ifBlank {
            enrichedFromFx?.author?.takeIf { it.isNotBlank() } ?: handle
        }
        val baseText = enrichedFromFx?.summary?.takeIf { it.length > post.text.length + 12 }
            ?: post.text.trim().ifBlank { enrichedFromFx?.summary.orEmpty() }

        val fxImages = enrichedFromFx?.imageUrlsJson?.let {
            runCatching { FeedJson.decodeFromString<List<String>>(it) }.getOrDefault(emptyList())
        }.orEmpty()
        val images = (post.imageUrls + fxImages).map { it.trim() }.filter { it.isNotBlank() }.distinct()
        val mediaType = when {
            post.mediaType in setOf("video", "gif") -> post.mediaType
            enrichedFromFx != null && enrichedFromFx.mediaType in setOf("video", "gif") -> enrichedFromFx.mediaType
            images.isNotEmpty() -> "photo"
            else -> "none"
        }
        val publishedMs = post.publishedAtMs.takeIf { it > 0L }
            ?: parseIsoTimestampMs(post.publishedAtIso, enrichedFromFx?.publishedAtMs?.takeIf { it > 0L } ?: fallbackNowMs)

        val quote = post.quoteText.trim().ifBlank {
            enrichedFromFx?.threadText?.takeIf { !it.startsWith(TRIAGE_PREFIX) }.orEmpty()
        }

        val lines = baseText.lines().map { it.trim() }.filter { it.isNotBlank() }
        val title = triage?.whatItDoes?.trim()?.takeIf { it.isNotBlank() }
            ?: lines.firstOrNull()?.take(110).orEmpty().ifBlank { "@$handle paylaşımı" }

        val encodedThread = encodeThreadWithTriage(triage = triage, quoteText = quote)

        return FeedItemEntity(
            id = "x-$cleanId",
            source = "x",
            author = author,
            handle = "@$handle",
            title = title,
            summary = baseText,
            threadText = encodedThread,
            mediaType = mediaType,
            imageUrlsJson = FeedJson.encodeToString(images),
            sourceUrl = post.canonicalUrl,
            pageKey = "x-history",
            publishedAtMs = publishedMs,
        )
    }

    /** AI incelemesi + alıntı metnini tek geriye dönük uyumlu `thread_text` alanında kodlar. */
    fun encodeThreadWithTriage(triage: XHistoryAiTriage?, quoteText: String = ""): String {
        val cleanQuote = quoteText.trim()
        if (triage == null) return cleanQuote
        val jsonLine = FeedJson.encodeToString(triage)
        return buildString {
            append(TRIAGE_PREFIX)
            append(jsonLine)
            if (cleanQuote.isNotBlank()) {
                append(QUOTE_SEPARATOR)
                append(cleanQuote)
            }
        }
    }

    /** `thread_text` içinden [XHistoryAiTriage] ve kalan alıntı metnini ayrıştırır. */
    fun decodeThreadTriage(threadText: String): Pair<XHistoryAiTriage?, String> {
        if (!threadText.startsWith(TRIAGE_PREFIX)) return null to threadText
        val rest = threadText.removePrefix(TRIAGE_PREFIX)
        val sepIdx = rest.indexOf(QUOTE_SEPARATOR)
        val jsonPart = if (sepIdx >= 0) rest.substring(0, sepIdx).trim() else rest.trim()
        val quotePart = if (sepIdx >= 0) rest.substring(sepIdx + QUOTE_SEPARATOR.length).trim() else ""
        val triage = runCatching { FeedJson.decodeFromString<XHistoryAiTriage>(jsonPart) }.getOrNull()
        return triage to quotePart
    }

    /** Model ham yanıtından (`<think>` veya markdown kod bloğu içerse bile) JSON triyajını kurtarır. */
    fun parseTriageResponse(rawText: String?, modelName: String = ""): XHistoryAiTriage? {
        if (rawText.isNullOrBlank()) return null
        val stripped = rawText
            .replace(Regex("(?s)<think>.*?</think>"), "")
            .replace("```json", "")
            .replace("```", "")
            .trim()
        val start = stripped.indexOf('{')
        val end = stripped.lastIndexOf('}')
        if (start < 0 || end <= start) return null
        val candidate = stripped.substring(start, end + 1)
            // Android'in (ICU) regex motoru kaçışsız "}" ile çöker; JVM'de çalışması yanıltıcı.
            .replace(TRAILING_COMMA, "}")
        val obj = runCatching { FeedJson.parseToJsonElement(candidate).jsonObject }.getOrNull() ?: return null
        val rawVerdict = obj["isimize_yarar"]?.jsonPrimitive?.contentOrNull?.trim()?.uppercase(Locale.ROOT).orEmpty()
        val verdict = when {
            rawVerdict.startsWith("EVET") || rawVerdict == "YES" -> "EVET"
            rawVerdict.startsWith("KISMEN") || rawVerdict == "MAYBE" || rawVerdict == "PARTIAL" -> "KISMEN"
            rawVerdict.startsWith("HAYIR") || rawVerdict == "NO" -> "HAYIR"
            else -> return null
        }
        val what = obj["ne_yapiyor"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
        val comment = obj["yorum"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
        val action = obj["aksiyon"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
        if (what.isBlank() && comment.isBlank()) return null
        val topic = FeedTopics.normalize(obj["konu"]?.jsonPrimitive?.contentOrNull)
        return XHistoryAiTriage(
            verdict = verdict,
            whatItDoes = what,
            comment = comment,
            action = action,
            modelName = modelName,
            topic = topic,
        )
    }

    /**
     * Mac Caddy `/node-api/v1` ve LAN fallback yerel LLM aday adreslerini üretir.
     * Önce Mac'teki Hermes yolu (modeller Spark'ta), o düşerse Spark'ın kendi
     * OpenAI uyumlu ucu ([directLocalLlm] + `/v1`) en sona eklenir.
     */
    fun resolveNodeApiBaseUrls(
        profile: ServerProfile?,
        directLocalLlm: String = com.hermes.mobile.BuildConfig.DEFAULT_LOCAL_LLM_URL,
    ): List<String> {
        val out = LinkedHashSet<String>()
        if (profile == null) return directLocalLlmBase(directLocalLlm)?.let { listOf(it) } ?: emptyList()
        FeedRepository.resolveBaseUrl(profile)?.let { base ->
            out += "${base.trimEnd('/')}/node-api/v1"
        }
        profile.webDashboardUrl.trim().trimEnd('/').takeIf { it.startsWith("http") }?.let { dash ->
            out += "$dash/node-api/v1"
        }
        profile.candidates.forEach { cand ->
            val clean = cand.trim().trimEnd('/')
            if (clean.startsWith("http")) out += "$clean/node-api/v1"
        }
        directLocalLlmBase(directLocalLlm)?.let { out += it }
        return out.toList()
    }

    /** `http://host:8888` → `http://host:8888/v1`; boş ya da geçersizse null. */
    fun directLocalLlmBase(raw: String): String? {
        val clean = raw.trim().trimEnd('/')
        if (!clean.startsWith("http")) return null
        return if (clean.endsWith("/v1")) clean else "$clean/v1"
    }
}

/**
 * Yerel Mac/node1 LLM ucu (`/node-api/v1/chat/completions`) üzerinden X History gönderilerini
 * hızlı, ücretsiz ve ana sohbet oturumuna hiç dokunmadan Türkçe triyajla inceler.
 */
class XHistoryAiAnalyzer(
    private val http: OkHttpClient = SharedHttp.client,
) {
    /**
     * Model çağrısı akışsız (tek parça) döner: düşünen model 1500 belirteçte 20 sn'lik
     * ortak okuma sınırını aşabilir, bu yüzden yalnız bu çağrı için süre uzatılır.
     */
    private val llmHttp: OkHttpClient = http.newBuilder()
        .readTimeout(120, java.util.concurrent.TimeUnit.SECONDS)
        .callTimeout(150, java.util.concurrent.TimeUnit.SECONDS)
        .build()

    private val systemPrompt = """
        Kullanıcının çalışma profili:
        - Mac mini M4 + yerel GPU kümesi (DGX Spark), Hermes Agent otomasyonu, Android mobil uygulama geliştirme.
        - Gayrimenkul değerleme, mahkeme bilirkişiliği, UYAP/Word/Excel otomasyonu, yapay zekâ araçları, yazılım mühendisliği ve verimlilik.

        Görevin: Kullanıcının X (Twitter) geçmişinden/işaretlediklerinden gelen bu gönderiyi incelemek ve YALNIZCA geçerli tek bir JSON döndürmek (başka açıklama veya markdown yazma):
        {"ne_yapiyor": "1-2 kısa cümle Türkçe özet", "isimize_yarar": "EVET|KISMEN|HAYIR", "yorum": "tek cümle net değerlendirme", "aksiyon": "somut tek adım veya kısa gerekçe", "konu": "hermes|yerel_yz|mobil|is|genel"}
        EVET: doğrudan uygulanabilir araç, yöntem, iş veya yazılım iyileştirmesi.
        KISMEN: ilginç veya takip edilebilir, acil değil.
        HAYIR: gürültü, reklam veya işimize ilgisiz.
        konu: hermes = Hermes ajanını/otomasyonu geliştirir; yerel_yz = yerel model, hız, sıkıştırma, GPU, çıkarım araçları;
        mobil = Android/telefon denetimi; is = bilirkişilik, değerleme, ofis işi; genel = diğerleri.
        Öncelik: yerel yapay zekâyı en güçlü hale getirmek ve her şeyi telefondan yönetmek.
    """.trimIndent()

    /** Önce aktif modeli `/models` ucundan otomatik keşfeder; ulaşılamazsa null döner (fail-soft). */
    fun discoverEndpoint(profile: ServerProfile?): Pair<String, String>? {
        val candidates = XHistoryEngine.resolveNodeApiBaseUrls(profile)
        for (base in candidates) {
            val modelId = fetchFirstModelId("$base/models", profile?.token)
            if (!modelId.isNullOrBlank()) return base to modelId
        }
        return null
    }

    fun analyzePost(
        post: XHistoryRawPost,
        endpoint: Pair<String, String>,
        authToken: String?,
        overrideText: String? = null,
        examples: String = "",
    ): XHistoryAiTriage? {
        val (baseUrl, modelId) = endpoint
        val text = (overrideText?.takeIf { it.isNotBlank() } ?: post.text).trim()
        val userPrompt = buildString {
            append("@${post.cleanHandle.ifBlank { "x" }} paylaşımı")
            if (post.mediaType != "none") append(" (medya: ${post.mediaType})")
            if (post.likes > 0 || post.reposts > 0) {
                append(" [${post.likes} beğeni, ${post.reposts} RT]")
            }
            appendLine(":")
            appendLine()
            appendLine(text.ifBlank { "(metin yok, görsel/video paylaşımı)" }.take(1800))
            if (post.quoteText.isNotBlank()) {
                appendLine()
                appendLine("Alıntı: ${post.quoteText.take(600)}")
            }
        }
        val payload = buildJsonObject {
            put("model", JsonPrimitive(modelId))
            put("temperature", JsonPrimitive(0.2))
            // Düşünen modeller (DeepSeek, Qwen) önce <think> yazar; 500 sınırı cevabı yarıda kesiyordu.
            put("max_tokens", JsonPrimitive(1500))
            put(
                "messages",
                buildJsonArray {
                    add(buildJsonObject {
                        put("role", JsonPrimitive("system"))
                        put(
                            "content",
                            JsonPrimitive(
                                if (examples.isBlank()) systemPrompt else systemPrompt + "\n\n" + examples.take(2000),
                            ),
                        )
                    })
                    add(buildJsonObject {
                        put("role", JsonPrimitive("user"))
                        put("content", JsonPrimitive(userPrompt))
                    })
                },
            )
        }
        val bodyStr = runCatching {
            val req = Request.Builder()
                .url("$baseUrl/chat/completions")
                .header("Content-Type", "application/json")
                .header("X-Priority", "background")
                .apply {
                    if (!authToken.isNullOrBlank()) header("Authorization", "Bearer $authToken")
                }
                .post(payload.toString().toRequestBody("application/json; charset=utf-8".toMediaType()))
                .build()
            llmHttp.newCall(req).execute().use { res ->
                if (!res.isSuccessful) return null
                res.body?.string()
            }
        }.getOrNull() ?: return null

        val content = runCatching {
            val root = FeedJson.parseToJsonElement(bodyStr).jsonObject
            val choices = root["choices"] as? JsonArray ?: return null
            val first = choices.firstOrNull()?.jsonObject ?: return null
            val msg = first["message"]?.jsonObject ?: return null
            msg["content"]?.jsonPrimitive?.contentOrNull
                ?: msg["reasoning_content"]?.jsonPrimitive?.contentOrNull
        }.getOrNull() ?: return null

        return XHistoryEngine.parseTriageResponse(content, modelName = modelId)
    }

    private fun fetchFirstModelId(modelsUrl: String, authToken: String?): String? = runCatching {
        val req = Request.Builder()
            .url(modelsUrl)
            .apply {
                if (!authToken.isNullOrBlank()) header("Authorization", "Bearer $authToken")
            }
            .get()
            .build()
        http.newCall(req).execute().use { res ->
            if (!res.isSuccessful) return null
            val body = res.body?.string() ?: return null
            val root = FeedJson.parseToJsonElement(body).jsonObject
            val data = root["data"]?.jsonArray ?: return null
            data.firstOrNull()?.jsonObject?.get("id")?.jsonPrimitive?.contentOrNull
        }
    }.getOrNull()
}
