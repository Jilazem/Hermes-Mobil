package com.hermes.mobile.data

import com.hermes.mobile.data.db.FeedItemEntity
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

/**
 * Bağımsız Akış (X + Cron) veri sözleşmesi — sayfalı JSON (`feed-index.json`),
 * `mediaType` (`none|photo|video|gif`), `thread` / `thread_text` ve hafif
 * durum senkronu (`savedIds` / `dismissedIds`).
 */
internal val FeedJson: Json = Json {
    ignoreUnknownKeys = true
    isLenient = true
    coerceInputValues = true
}

@Serializable
data class FeedIndexResponse(
    val version: Int = 1,
    @SerialName("updated_at_ms") val updatedAtMs: Long = 0L,
    val pages: List<FeedPageRef> = emptyList(),
)

@Serializable
data class FeedPageRef(
    val key: String,
    /** `"x"` veya `"cron"` */
    val source: String = "x",
    /** Göreli ("feed/x-2026-12-09.json") veya tam URL. */
    val url: String,
    @SerialName("updated_at_ms") val updatedAtMs: Long = 0L,
    val count: Int = 0,
)

@Serializable
data class FeedPageResponse(
    val source: String = "x",
    @SerialName("page_key") val pageKey: String = "",
    val items: List<FeedItemDto> = emptyList(),
)

@Serializable
data class FeedItemDto(
    val id: String,
    val source: String = "x",
    val author: String = "",
    val handle: String = "",
    val title: String = "",
    val summary: String = "",
    @SerialName("thread_text") val threadText: String = "",
    /** Alternatif JSON dizisi: `thread: ["1/3 ...", "2/3 ..."]`. */
    val thread: List<String> = emptyList(),
    /** `"none" | "photo" | "video" | "gif"` */
    @SerialName("media_type") val mediaType: String = "none",
    @SerialName("image_urls") val imageUrls: List<String> = emptyList(),
    @SerialName("source_url") val sourceUrl: String = "",
    @SerialName("session_id") val sessionId: String? = null,
    @SerialName("published_at_ms") val publishedAtMs: Long = 0L,
) {
    fun toEntity(defaultSource: String = "x", pageKey: String = ""): FeedItemEntity {
        val cleanSource = source.trim().lowercase().ifBlank { defaultSource }
        val cleanImages = imageUrls.map { it.trim() }.filter { it.isNotBlank() }
        val resolvedMedia = mediaType.trim().lowercase().let { m ->
            when {
                m in setOf("photo", "video", "gif", "none") && !(m == "none" && cleanImages.isNotEmpty()) -> m
                cleanImages.isNotEmpty() -> "photo"
                else -> "none"
            }
        }
        val resolvedThread = threadText.trim().ifBlank {
            thread.map { it.trim() }.filter { it.isNotBlank() }.joinToString("\n\n")
        }
        return FeedItemEntity(
            id = id.trim(),
            source = cleanSource,
            author = author.trim(),
            handle = handle.trim(),
            title = title.trim(),
            summary = summary.trim(),
            threadText = resolvedThread,
            mediaType = resolvedMedia,
            imageUrlsJson = FeedJson.encodeToString(cleanImages),
            sourceUrl = sourceUrl.trim(),
            sessionId = sessionId?.trim()?.takeIf { it.isNotBlank() },
            pageKey = pageKey,
            publishedAtMs = publishedAtMs,
        )
    }
}

/** Mac/NAS veya Gateway ile eşitlenen hafif favori/gizli durum yükü. */
@Serializable
data class FeedStateSyncDto(
    @SerialName("saved_ids") val savedIds: List<String> = emptyList(),
    @SerialName("dismissed_ids") val dismissedIds: List<String> = emptyList(),
    @SerialName("updated_at_ms") val updatedAtMs: Long = 0L,
)

enum class FeedTabFilter(val key: String) {
    X("x"),
    CRON("cron"),
    SAVED("saved"),
}

/** UI için önceden ayrıştırılmış hafif akış kartı modeli (kaydırırken JSON çözmez). */
data class FeedCardItem(
    val id: String,
    val source: String,
    val author: String,
    val handle: String,
    val title: String,
    val summary: String,
    val threadText: String,
    val mediaType: String,
    val imageUrls: List<String>,
    val sourceUrl: String,
    val sessionId: String?,
    val publishedAtMs: Long,
    val saved: Boolean,
    val dismissed: Boolean,
    val aiTriage: XHistoryAiTriage? = null,
    val pageKey: String = "",
)

fun FeedItemEntity.toCardItem(): FeedCardItem {
    val images = runCatching { FeedJson.decodeFromString<List<String>>(imageUrlsJson) }
        .getOrDefault(emptyList())
    val (triage, cleanThread) = XHistoryEngine.decodeThreadTriage(threadText)
    return FeedCardItem(
        id = id,
        source = source,
        author = author,
        handle = handle,
        title = title,
        summary = summary,
        threadText = cleanThread,
        mediaType = mediaType,
        imageUrls = images,
        sourceUrl = sourceUrl,
        sessionId = sessionId,
        publishedAtMs = publishedAtMs,
        saved = saved,
        dismissed = dismissed,
        aiTriage = triage,
        pageKey = pageKey,
    )
}

/**
 * Kullanıcı aramasını SQLite FTS4 MATCH sözdizimine güvenli biçimde çevirir.
 * Özel karakterler (`@`, `"`, `-`, `*`, `:`, parantez vb.) sorgu çökmesi yaratmaz.
 */
fun sanitizeFtsQuery(raw: String): String {
    val tokens = raw.trim()
        .split(Regex("[\\s\"'()*:@/\\\\.,;!?\\[\\]{}+\\-]+"))
        .map { it.trim() }
        .filter { it.length >= 2 }
        .take(6)
    if (tokens.isEmpty()) return ""
    return tokens.joinToString(" ") { "$it*" }
}

/** "Sohbete Aktar" aksiyonu için zengin ve temiz bağlam istemi üretir. */
fun buildFeedTransferPrompt(item: FeedCardItem): String = buildString {
    val header = when (item.source) {
        "cron" -> "Cron Akışı Özeti"
        else -> "X Akışı Gönderisi"
    }
    append("[$header]")
    if (item.author.isNotBlank() || item.handle.isNotBlank()) {
        append(" ")
        append(listOf(item.author, item.handle).filter { it.isNotBlank() }.joinToString(" "))
    }
    appendLine()
    if (item.title.isNotBlank()) appendLine("Başlık: ${item.title}")
    item.aiTriage?.let { tr ->
        appendLine("İlk Değerlendirme: ${tr.verdict} — ${tr.comment}")
        if (tr.action.isNotBlank()) appendLine("Önerilen Aksiyon: ${tr.action}")
    }
    if (item.summary.isNotBlank()) appendLine(item.summary)
    if (item.threadText.isNotBlank()) {
        appendLine()
        appendLine("Detay / Zincir:")
        appendLine(item.threadText.take(1600))
    }
    if (item.sourceUrl.isNotBlank()) {
        appendLine()
        appendLine("Kaynak: ${item.sourceUrl}")
    }
    appendLine()
    append("Bunu analiz et, önemli noktaları ve varsa alınacak aksiyonları özetle.")
}
