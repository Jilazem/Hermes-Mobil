package com.hermes.mobile.data

import android.content.Context
import com.hermes.mobile.data.db.FeedItemEntity
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.OkHttpClient
import okhttp3.Request
import org.w3c.dom.Element
import org.xml.sax.InputSource
import java.io.StringReader
import java.text.SimpleDateFormat
import java.util.Locale
import javax.xml.parsers.DocumentBuilderFactory

/**
 * X Akışı bağlantı yöntemi (v9):
 * - [AUTO]: Mac Köprüsü + X API v2 (token varsa) + RSS/RSSHub + Özel Akış URL'leri sırasıyla dener.
 * - [MAC_BRIDGE]: Yalnız Hermes Mac `/feed/feed-index.json` / `x-feed.json`.
 * - [RSS_BRIDGE]: Takip edilen `@handle` listesini RSSHub/Nitter/özel RSS üzerinden çeker.
 * - [X_API_V2]: Tink `SecretStore`'da şifreli X API v2 Bearer Token ile doğrudan `api.x.com/2`.
 * - [LINK_ONLY]: Yalnız kullanıcının yapıştırdığı veya paylaştığı X linkleri (`api.fxtwitter.com`).
 */
@Serializable
enum class XConnectionMode {
    AUTO,
    X_HISTORY,
    MAC_BRIDGE,
    RSS_BRIDGE,
    X_API_V2,
    LINK_ONLY,
}

@Serializable
data class XFeedConnectionConfig(
    val mode: XConnectionMode = XConnectionMode.AUTO,
    /** Kullanıcının X hesap geçmişi / yer işaretleri adresi (`https://x.com/i/history` veya `/i/bookmarks`). */
    @SerialName("history_url") val historyUrl: String = XHistoryEngine.DEFAULT_HISTORY_URL,
    /** Yeni X History gönderilerini yerel LLM ile otomatik özetle ve işimize yarar mı değerlendir. */
    @SerialName("auto_analyze_history") val autoAnalyzeHistory: Boolean = true,
    /** Akışa güvenle aktarıldıktan sonra X sayfasındaki işaretten (`removeBookmark`) de kaldır. */
    @SerialName("remove_from_x_after_import") val removeFromXAfterImport: Boolean = false,
    /** Kalıcı "incelendi" defteri — aynı tweet asla ikinci kez incelenmez. */
    @SerialName("processed_history_ids") val processedHistoryIds: List<String> = emptyList(),
    @SerialName("last_history_sync_at_ms") val lastHistorySyncAtMs: Long = 0L,
    /** Başında `@` olmadan normalize edilmiş takip edilen X kullanıcı adları. */
    val handles: List<String> = emptyList(),
    /** Örn. `https://rsshub.app` veya `https://xcancel.com` veya yerel Mac RSSHub adresi. */
    @SerialName("rss_bridge_base_url") val rssBridgeBaseUrl: String = "",
    /** Ek özel JSON (`feed-index.json`/`x-feed.json`) veya RSS/Atom XML akış adresleri. */
    @SerialName("custom_feed_urls") val customFeedUrls: List<String> = emptyList(),
    /** Yalnız Tink AEAD [SecretStore] içinde saklanır (düz dosyaya asla yazılmaz). */
    @SerialName("x_api_bearer_token") val xApiBearerToken: String = "",
    @SerialName("custom_auth_token") val customAuthToken: String = "",
    @SerialName("last_sync_at_ms") val lastSyncAtMs: Long = 0L,
    @SerialName("last_sync_summary") val lastSyncSummary: String = "",
) {
    val hasToken: Boolean get() = xApiBearerToken.isNotBlank()
    val effectiveHistoryUrl: String
        get() = historyUrl.trim().takeIf { it.startsWith("https://x.com/") || it.startsWith("https://twitter.com/") }
            ?: XHistoryEngine.DEFAULT_HISTORY_URL
    val hasActiveSource: Boolean
        get() = mode == XConnectionMode.X_HISTORY ||
            processedHistoryIds.isNotEmpty() ||
            handles.isNotEmpty() ||
            rssBridgeBaseUrl.isNotBlank() ||
            customFeedUrls.isNotEmpty() ||
            hasToken
}

/** X bağlantı ayarlarını Google Tink AEAD [SecretStore] içinde şifreli saklar. */
class XFeedConfigStore(private val secrets: SecretStore) {
    constructor(context: Context) : this(SecretStore.shared(context))

    fun load(): XFeedConnectionConfig {
        val raw = secrets.getString(NAMESPACE, KEY_CONFIG) ?: return XFeedConnectionConfig()
        return runCatching { FeedJson.decodeFromString<XFeedConnectionConfig>(raw) }
            .getOrDefault(XFeedConnectionConfig())
    }

    fun save(config: XFeedConnectionConfig) {
        val normalized = config.copy(
            historyUrl = config.effectiveHistoryUrl,
            processedHistoryIds = XHistoryEngine.mergeProcessedIds(emptyList(), config.processedHistoryIds),
            handles = config.handles.mapNotNull(XFeedConnector::normalizeXHandle).distinct(),
            rssBridgeBaseUrl = config.rssBridgeBaseUrl.trim().trimEnd('/'),
            customFeedUrls = config.customFeedUrls.map { it.trim() }.filter { it.startsWith("http") }.distinct(),
            xApiBearerToken = config.xApiBearerToken.trim(),
            customAuthToken = config.customAuthToken.trim(),
        )
        secrets.putString(NAMESPACE, KEY_CONFIG, FeedJson.encodeToString(normalized))
    }

    companion object {
        private const val NAMESPACE = "x_feed_connector"
        private const val KEY_CONFIG = "config_v1"
    }
}

data class XStatusRef(val handle: String, val tweetId: String) {
    val canonicalUrl: String get() = "https://x.com/$handle/status/$tweetId"
    val fxApiUrl: String get() = "https://api.fxtwitter.com/$handle/status/$tweetId"
}

data class XConnectorSyncReport(
    val importedCount: Int = 0,
    val sourcesSucceeded: List<String> = emptyList(),
    val warnings: List<String> = emptyList(),
) {
    fun summary(): String = when {
        importedCount > 0 -> "${sourcesSucceeded.joinToString(" + ")} · $importedCount gönderi"
        sourcesSucceeded.isNotEmpty() -> "${sourcesSucceeded.joinToString(" + ")} · yeni gönderi yok"
        warnings.isNotEmpty() -> warnings.first()
        else -> "Kaynak yapılandırılmadı"
    }
}

/**
 * Çok yöntemli X Akışı bağlayıcısı:
 * 1. **Tek tık X Linki (`api.fxtwitter.com`)** — API anahtarı veya giriş gerektirmez; fotoğraf,
 *    video/GIF küçük resmi, uzun gönderi ve alıntı (quote) metnini eksiksiz çeker.
 * 2. **X API v2 (`api.x.com/2`)** — Tink şifreli Bearer Token ile takip edilen `@handle` akışı.
 * 3. **RSS / Atom XML & Özel JSON Akışı** — RSSHub, Nitter/XCancel veya kendi sunucundaki akış.
 */
class XFeedConnector(
    private val http: OkHttpClient = SharedHttp.client,
    private val nowMs: () -> Long = { System.currentTimeMillis() },
) {

    /** Tek bir X/Twitter gönderi linkini (`api.fxtwitter.com`) zengin karta dönüştürür. */
    fun fetchTweetByUrl(rawInput: String): Result<FeedItemEntity> {
        val ref = extractXStatusRef(rawInput)
            ?: return Result.failure(IllegalArgumentException("Geçerli bir x.com/.../status/... linki bulunamadı."))
        val body = httpGet(ref.fxApiUrl)
            ?: return Result.failure(IllegalStateException("X gönderisi alınamadı (ağ veya erişim hatası)."))
        val entity = parseFxTwitterJson(body, fallbackRef = ref)
            ?: return Result.failure(IllegalStateException("Gönderi yanıtı çözümlenemedi."))
        return Result.success(entity)
    }

    /** Yapılandırılmış yöntemlere göre tüm aktif X kaynaklarından gönderi toplar. */
    fun fetchConfiguredSources(config: XFeedConnectionConfig): Pair<List<FeedItemEntity>, XConnectorSyncReport> {
        val collected = LinkedHashMap<String, FeedItemEntity>()
        val okSources = mutableListOf<String>()
        val warnings = mutableListOf<String>()

        if (config.mode == XConnectionMode.LINK_ONLY) {
            return emptyList<FeedItemEntity>() to XConnectorSyncReport(
                importedCount = 0,
                sourcesSucceeded = listOf("Sadece Link"),
            )
        }

        // 1. X API v2 (Bearer Token tanımlıysa)
        if ((config.mode == XConnectionMode.AUTO || config.mode == XConnectionMode.X_API_V2) &&
            config.hasToken && config.handles.isNotEmpty()
        ) {
            var apiCount = 0
            for (handle in config.handles.take(10)) {
                val items = fetchHandleViaXApiV2(handle, config.xApiBearerToken)
                items.forEach { collected[it.id] = it }
                apiCount += items.size
            }
            if (apiCount > 0) okSources += "X API v2"
            else warnings += "X API v2 gönderi döndürmedi (token/kota kontrol et)"
        }

        // 2. RSS / RSSHub / Nitter Köprüsü (`@handle` listesi için)
        if ((config.mode == XConnectionMode.AUTO || config.mode == XConnectionMode.RSS_BRIDGE) &&
            config.rssBridgeBaseUrl.isNotBlank() && config.handles.isNotEmpty()
        ) {
            var rssCount = 0
            val auth = config.customAuthToken.takeIf { it.isNotBlank() }
            for (handle in config.handles.take(12)) {
                val feedUrl = buildHandleBridgeUrl(config.rssBridgeBaseUrl, handle)
                val body = httpGet(feedUrl, bearerToken = auth) ?: continue
                val items = parseAutoFeed(body, defaultHandle = handle, pageKey = "rss-$handle")
                items.forEach { collected[it.id] = it }
                rssCount += items.size
            }
            if (rssCount > 0) okSources += "RSS Köprüsü"
            else warnings += "RSS köprüsü yanıt vermedi (${config.rssBridgeBaseUrl})"
        }

        // 3. Özel JSON veya RSS/Atom Akış URL'leri
        if (config.customFeedUrls.isNotEmpty()) {
            var customCount = 0
            val auth = config.customAuthToken.takeIf { it.isNotBlank() }
            for (url in config.customFeedUrls.take(8)) {
                val body = httpGet(url, bearerToken = auth) ?: continue
                val items = parseAutoFeed(body, defaultHandle = "", pageKey = "custom")
                items.forEach { collected[it.id] = it }
                customCount += items.size
            }
            if (customCount > 0) okSources += "Özel Akış"
            else warnings += "Özel akış adresinden veri alınamadı"
        }

        val list = collected.values.toList()
        return list to XConnectorSyncReport(
            importedCount = list.size,
            sourcesSucceeded = okSources,
            warnings = warnings,
        )
    }

    private fun fetchHandleViaXApiV2(handle: String, bearerToken: String): List<FeedItemEntity> {
        val userUrl = "https://api.x.com/2/users/by/username/$handle?user.fields=name,username"
        val userBody = httpGet(userUrl, bearerToken = bearerToken) ?: return emptyList()
        val userObj = runCatching { FeedJson.parseToJsonElement(userBody).jsonObject["data"]?.jsonObject }.getOrNull()
            ?: return emptyList()
        val userId = userObj["id"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() } ?: return emptyList()
        val authorName = userObj["name"]?.jsonPrimitive?.contentOrNull.orEmpty().ifBlank { handle }
        val username = userObj["username"]?.jsonPrimitive?.contentOrNull.orEmpty().ifBlank { handle }

        val tweetsUrl = "https://api.x.com/2/users/$userId/tweets?max_results=15&exclude=replies" +
            "&tweet.fields=created_at,note_tweet,text&expansions=attachments.media_keys" +
            "&media.fields=url,preview_image_url,type"
        val tweetsBody = httpGet(tweetsUrl, bearerToken = bearerToken) ?: return emptyList()
        return parseXApiV2TweetsJson(tweetsBody, authorName = authorName, username = username)
    }

    private fun parseAutoFeed(body: String, defaultHandle: String, pageKey: String): List<FeedItemEntity> {
        val trimmed = body.trim()
        return if (trimmed.startsWith("{") || trimmed.startsWith("[")) {
            FeedRepository.parseFeedItemsJson(trimmed, defaultSource = "x", pageKey = pageKey)
        } else {
            parseRssOrAtomFeed(trimmed, defaultHandle = defaultHandle, pageKey = pageKey, fallbackNowMs = nowMs())
        }
    }

    private fun httpGet(url: String, bearerToken: String? = null): String? = runCatching {
        val req = Request.Builder()
            .url(url)
            .header("User-Agent", "HermesMobile/9.0 (Android; FeedConnector)")
            .header("Accept", "application/json, application/rss+xml, application/atom+xml, application/xml, text/xml")
            .apply {
                if (!bearerToken.isNullOrBlank()) header("Authorization", "Bearer $bearerToken")
            }
            .get()
            .build()
        http.newCall(req).execute().use { res ->
            if (!res.isSuccessful) return null
            res.body?.string()
        }
    }.getOrNull()

    companion object {
        private val STATUS_URL_REGEX = Regex(
            pattern = """https?://(?:www\.|mobile\.)?(?:x\.com|twitter\.com|fxtwitter\.com|vxtwitter\.com|fixupx\.com|xcancel\.com)/([A-Za-z0-9_]{1,20})/status/(\d{5,25})""",
            option = RegexOption.IGNORE_CASE,
        )
        private val HANDLE_REGEX = Regex("^[A-Za-z0-9_]{1,20}$")
        private val IMG_SRC_REGEX = Regex("""<img[^>]+src=["']([^"']+)["']""", RegexOption.IGNORE_CASE)
        private val HTML_TAG_REGEX = Regex("<[^>]+>")

        fun normalizeXHandle(raw: String): String? {
            val clean = raw.trim()
                .removePrefix("https://x.com/")
                .removePrefix("https://twitter.com/")
                .removePrefix("http://x.com/")
                .removePrefix("http://twitter.com/")
                .substringBefore('/')
                .substringBefore('?')
                .removePrefix("@")
                .trim()
            return clean.takeIf { HANDLE_REGEX.matches(it) }
        }

        fun extractXStatusRef(text: String): XStatusRef? {
            val match = STATUS_URL_REGEX.find(text.trim()) ?: return null
            return XStatusRef(handle = match.groupValues[1], tweetId = match.groupValues[2])
        }

        /** RSSHub ve Nitter/XCancel köprü adreslerini otomatik doğru yola çevirir. */
        fun buildHandleBridgeUrl(baseUrl: String, handle: String): String {
            val clean = baseUrl.trim().trimEnd('/')
            return when {
                clean.contains("{handle}") -> clean.replace("{handle}", handle)
                clean.contains("rsshub", ignoreCase = true) -> "$clean/twitter/user/$handle"
                else -> "$clean/$handle/rss"
            }
        }

        /** Hermes Mac'ten seçili hesaplar için yapay zekâ destekli X özeti istemi oluşturur. */
        fun buildHermesXDigestPrompt(handles: List<String>): String {
            val list = handles.map { "@$it" }.joinToString(", ")
            return if (list.isNotBlank()) {
                "Şu X (Twitter) hesaplarının son öne çıkan paylaşımlarını ve gündemini derle: $list. " +
                    "Her önemli gönderi için yazar, kısa özet, neden önemli olduğu ve varsa bağlantısını maddeler halinde sun."
            } else {
                "Bugün yapay zekâ, yazılım ve Türkiye gündeminde X (Twitter) üzerinde öne çıkan en önemli gelişmeleri maddeler halinde özetle."
            }
        }

        /** `https://api.fxtwitter.com/<handle>/status/<id>` JSON yanıtını [FeedItemEntity]'e çevirir. */
        fun parseFxTwitterJson(rawJson: String, fallbackRef: XStatusRef? = null): FeedItemEntity? {
            val root = runCatching { FeedJson.parseToJsonElement(rawJson).jsonObject }.getOrNull() ?: return null
            val tweet = root["tweet"]?.jsonObject ?: return null
            val id = tweet["id"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() }
                ?: fallbackRef?.tweetId
                ?: return null
            val authorObj = tweet["author"]?.jsonObject
            val screenName = authorObj?.get("screen_name")?.jsonPrimitive?.contentOrNull
                ?: fallbackRef?.handle
                ?: "x"
            val authorName = authorObj?.get("name")?.jsonPrimitive?.contentOrNull.orEmpty().ifBlank { screenName }
            val rawText = tweet["text"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
            val articleObj = tweet["article"]?.jsonObject
            val articleTitle = articleObj?.get("title")?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
            val articlePreview = articleObj?.get("preview_text")?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
            val articleBlocks = (articleObj?.get("content")?.jsonObject?.get("blocks") as? JsonArray)
                ?.mapNotNull { it.jsonObject["text"]?.jsonPrimitive?.contentOrNull?.trim()?.takeIf(String::isNotBlank) }
                ?.joinToString("\n")
                .orEmpty()
            val text = rawText.ifBlank {
                listOf(articleTitle, articleBlocks.ifBlank { articlePreview })
                    .filter { it.isNotBlank() }
                    .joinToString("\n\n")
            }
            val url = tweet["url"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() }
                ?: fallbackRef?.canonicalUrl
                ?: "https://x.com/$screenName/status/$id"
            val createdSec = tweet["created_timestamp"]?.jsonPrimitive?.contentOrNull?.toLongOrNull() ?: 0L
            val publishedAtMs = if (createdSec > 0L) createdSec * 1000L else System.currentTimeMillis()

            val images = mutableListOf<String>()
            var mediaType = "none"
            val mediaObj = tweet["media"]?.jsonObject
            val photos = mediaObj?.get("photos") as? JsonArray
            photos?.forEach { elem ->
                val u = elem.jsonObject["url"]?.jsonPrimitive?.contentOrNull?.trim()
                if (!u.isNullOrBlank()) images += u
            }
            val videos = mediaObj?.get("videos") as? JsonArray
            videos?.forEach { elem ->
                val obj = elem.jsonObject
                val thumb = obj["thumbnail_url"]?.jsonPrimitive?.contentOrNull?.trim()
                if (!thumb.isNullOrBlank()) images += thumb
                val vType = obj["type"]?.jsonPrimitive?.contentOrNull?.lowercase().orEmpty()
                mediaType = if (vType.contains("gif")) "gif" else "video"
            }
            if (mediaType == "none" && images.isNotEmpty()) mediaType = "photo"

            val quoteObj = tweet["quote"]?.jsonObject
            val threadText = if (quoteObj != null) {
                val qAuthor = quoteObj["author"]?.jsonObject?.get("screen_name")?.jsonPrimitive?.contentOrNull.orEmpty()
                val qText = quoteObj["text"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
                if (qText.isNotBlank()) "Alıntı (@$qAuthor): $qText" else ""
            } else ""

            val lines = text.lines().map { it.trim() }.filter { it.isNotBlank() }
            val title = lines.firstOrNull()?.take(96).orEmpty()
            val summary = if (lines.size > 1) lines.drop(1).joinToString("\n") else text

            return FeedItemEntity(
                id = "x-$id",
                source = "x",
                author = authorName,
                handle = "@$screenName",
                title = title,
                summary = summary,
                threadText = threadText,
                mediaType = mediaType,
                imageUrlsJson = FeedJson.encodeToString(images.distinct()),
                sourceUrl = url,
                pageKey = "fxtwitter",
                publishedAtMs = publishedAtMs,
            )
        }

        /** Resmî X API v2 (`/2/users/{id}/tweets`) JSON yanıtını [FeedItemEntity] listesine çevirir. */
        fun parseXApiV2TweetsJson(
            rawJson: String,
            authorName: String,
            username: String,
        ): List<FeedItemEntity> {
            val root = runCatching { FeedJson.parseToJsonElement(rawJson).jsonObject }.getOrNull() ?: return emptyList()
            val data = root["data"] as? JsonArray ?: return emptyList()

            val mediaByKey = HashMap<String, Pair<String, String>>() // key -> (type, imageUrl)
            val includesMedia = root["includes"]?.jsonObject?.get("media") as? JsonArray
            includesMedia?.forEach { elem ->
                val obj = elem.jsonObject
                val key = obj["media_key"]?.jsonPrimitive?.contentOrNull ?: return@forEach
                val type = obj["type"]?.jsonPrimitive?.contentOrNull?.lowercase().orEmpty()
                val imgUrl = obj["url"]?.jsonPrimitive?.contentOrNull
                    ?: obj["preview_image_url"]?.jsonPrimitive?.contentOrNull
                    ?: ""
                val mappedType = when (type) {
                    "animated_gif" -> "gif"
                    "video" -> "video"
                    "photo" -> "photo"
                    else -> "none"
                }
                if (imgUrl.isNotBlank()) mediaByKey[key] = mappedType to imgUrl
            }

            return data.mapNotNull { elem ->
                val obj = elem.jsonObject
                val id = obj["id"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
                val fullText = obj["note_tweet"]?.jsonObject?.get("text")?.jsonPrimitive?.contentOrNull?.trim()
                    ?.takeIf { it.isNotBlank() }
                    ?: obj["text"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
                val createdIso = obj["created_at"]?.jsonPrimitive?.contentOrNull.orEmpty()
                val tsMs = parseIsoOrRfcDate(createdIso) ?: System.currentTimeMillis()

                val mediaKeys = obj["attachments"]?.jsonObject?.get("media_keys") as? JsonArray
                val images = mutableListOf<String>()
                var mediaType = "none"
                mediaKeys?.forEach { mk ->
                    val hit = mediaByKey[(mk as? JsonPrimitive)?.contentOrNull.orEmpty()]
                    if (hit != null) {
                        images += hit.second
                        if (hit.first == "video" || hit.first == "gif") mediaType = hit.first
                        else if (mediaType == "none") mediaType = hit.first
                    }
                }

                FeedItemEntity(
                    id = "x-$id",
                    source = "x",
                    author = authorName,
                    handle = "@$username",
                    title = fullText.lines().firstOrNull()?.take(96).orEmpty(),
                    summary = fullText,
                    mediaType = mediaType,
                    imageUrlsJson = FeedJson.encodeToString(images.distinct()),
                    sourceUrl = "https://x.com/$username/status/$id",
                    pageKey = "x-api-v2",
                    publishedAtMs = tsMs,
                )
            }
        }

        /** Standart RSS 2.0 (`<item>`) ve Atom (`<entry>`) XML akışlarını XXE-korumalı olarak ayrıştırır. */
        fun parseRssOrAtomFeed(
            rawXml: String,
            defaultHandle: String = "",
            pageKey: String = "rss",
            fallbackNowMs: Long = System.currentTimeMillis(),
        ): List<FeedItemEntity> {
            val cleaned = rawXml.trim()
            if (!cleaned.startsWith("<")) return emptyList()
            val doc = runCatching {
                val factory = DocumentBuilderFactory.newInstance().apply {
                    isNamespaceAware = false
                    runCatching { setFeature("http://apache.org/xml/features/disallow-doctype-decl", true) }
                    runCatching { setFeature("http://xml.org/sax/features/external-general-entities", false) }
                    runCatching { setFeature("http://xml.org/sax/features/external-parameter-entities", false) }
                    isExpandEntityReferences = false
                }
                factory.newDocumentBuilder().parse(InputSource(StringReader(cleaned)))
            }.getOrNull() ?: return emptyList()

            val results = mutableListOf<FeedItemEntity>()
            val items = doc.getElementsByTagName("item")
            if (items.length > 0) {
                for (i in 0 until items.length) {
                    val el = items.item(i) as? Element ?: continue
                    val link = childText(el, "link")
                    val guid = childText(el, "guid").ifBlank { link }
                    val rawTitle = stripHtml(childText(el, "title"))
                    val rawDesc = childText(el, "description").ifBlank { childText(el, "content:encoded") }
                    val creator = stripHtml(childText(el, "dc:creator").ifBlank { childText(el, "author") })
                    val pubDate = parseIsoOrRfcDate(childText(el, "pubDate")) ?: (fallbackNowMs - i * 1000L)

                    val images = extractXmlImages(el, rawDesc)
                    val statusRef = extractXStatusRef(link) ?: extractXStatusRef(guid)
                    val id = statusRef?.let { "x-${it.tweetId}" }
                        ?: "rss-${guid.hashCode().toUInt().toString(16)}"
                    val handle = statusRef?.handle?.let { "@$it" }
                        ?: defaultHandle.takeIf { it.isNotBlank() }?.let { "@$it" }
                        ?: creator.takeIf { it.startsWith("@") }.orEmpty()
                    val cleanDesc = stripHtml(rawDesc)

                    if (rawTitle.isBlank() && cleanDesc.isBlank()) continue
                    results += FeedItemEntity(
                        id = id,
                        source = "x",
                        author = creator.removePrefix("@").ifBlank { defaultHandle.ifBlank { "X Akışı" } },
                        handle = handle,
                        title = rawTitle.take(110),
                        summary = cleanDesc.ifBlank { rawTitle }.take(1200),
                        mediaType = if (images.isNotEmpty()) "photo" else "none",
                        imageUrlsJson = FeedJson.encodeToString(images),
                        sourceUrl = statusRef?.canonicalUrl ?: link,
                        pageKey = pageKey,
                        publishedAtMs = pubDate,
                    )
                }
                return results
            }

            // Atom <entry> desteği
            val entries = doc.getElementsByTagName("entry")
            for (i in 0 until entries.length) {
                val el = entries.item(i) as? Element ?: continue
                val idText = childText(el, "id")
                val link = childLinkHref(el).ifBlank { childText(el, "link") }
                val rawTitle = stripHtml(childText(el, "title"))
                val rawContent = childText(el, "content").ifBlank { childText(el, "summary") }
                val author = stripHtml(childText(el, "name").ifBlank { childText(el, "author") })
                val updated = parseIsoOrRfcDate(childText(el, "updated").ifBlank { childText(el, "published") })
                    ?: (fallbackNowMs - i * 1000L)
                val images = extractXmlImages(el, rawContent)
                val statusRef = extractXStatusRef(link) ?: extractXStatusRef(idText)
                val id = statusRef?.let { "x-${it.tweetId}" }
                    ?: "atom-${idText.ifBlank { link }.hashCode().toUInt().toString(16)}"
                val cleanBody = stripHtml(rawContent)
                if (rawTitle.isBlank() && cleanBody.isBlank()) continue
                results += FeedItemEntity(
                    id = id,
                    source = "x",
                    author = author.ifBlank { defaultHandle.ifBlank { "X Akışı" } },
                    handle = statusRef?.handle?.let { "@$it" }
                        ?: defaultHandle.takeIf { it.isNotBlank() }?.let { "@$it" }.orEmpty(),
                    title = rawTitle.take(110),
                    summary = cleanBody.ifBlank { rawTitle }.take(1200),
                    mediaType = if (images.isNotEmpty()) "photo" else "none",
                    imageUrlsJson = FeedJson.encodeToString(images),
                    sourceUrl = statusRef?.canonicalUrl ?: link,
                    pageKey = pageKey,
                    publishedAtMs = updated,
                )
            }
            return results
        }

        private fun childText(el: Element, tag: String): String {
            val nodes = el.getElementsByTagName(tag)
            if (nodes.length == 0) return ""
            return nodes.item(0)?.textContent?.trim().orEmpty()
        }

        private fun childLinkHref(el: Element): String {
            val nodes = el.getElementsByTagName("link")
            for (i in 0 until nodes.length) {
                val node = nodes.item(i) as? Element ?: continue
                val href = node.getAttribute("href").trim()
                if (href.startsWith("http")) return href
            }
            return ""
        }

        private fun extractXmlImages(el: Element, htmlBody: String): List<String> {
            val imgs = mutableListOf<String>()
            for (tag in listOf("media:content", "media:thumbnail", "enclosure")) {
                val nodes = el.getElementsByTagName(tag)
                for (i in 0 until nodes.length) {
                    val n = nodes.item(i) as? Element ?: continue
                    val u = n.getAttribute("url").trim()
                    if (u.startsWith("http")) imgs += u
                }
            }
            IMG_SRC_REGEX.findAll(htmlBody).forEach { m ->
                val u = m.groupValues[1].trim()
                if (u.startsWith("http")) imgs += u
            }
            return imgs.distinct().take(4)
        }

        private fun stripHtml(raw: String): String = raw
            .replace("<br>", "\n", ignoreCase = true)
            .replace("<br/>", "\n", ignoreCase = true)
            .replace("<br />", "\n", ignoreCase = true)
            .replace("</p>", "\n", ignoreCase = true)
            .replace(HTML_TAG_REGEX, " ")
            .replace("&amp;", "&")
            .replace("&lt;", "<")
            .replace("&gt;", ">")
            .replace("&quot;", "\"")
            .replace("&#39;", "'")
            .replace("&nbsp;", " ")
            .replace(Regex("[ \\t]+"), " ")
            .replace(Regex("\\n{3,}"), "\n\n")
            .trim()

        private fun parseIsoOrRfcDate(raw: String): Long? {
            val s = raw.trim()
            if (s.isBlank()) return null
            val patterns = listOf(
                "yyyy-MM-dd'T'HH:mm:ss.SSS'Z'",
                "yyyy-MM-dd'T'HH:mm:ss'Z'",
                "yyyy-MM-dd'T'HH:mm:ssXXX",
                "EEE, dd MMM yyyy HH:mm:ss Z",
                "EEE, dd MMM yyyy HH:mm:ss zzz",
            )
            for (p in patterns) {
                val parsed = runCatching {
                    SimpleDateFormat(p, Locale.US).apply {
                        timeZone = java.util.TimeZone.getTimeZone("UTC")
                    }.parse(s)?.time
                }.getOrNull()
                if (parsed != null) return parsed
            }
            return null
        }
    }
}
