package com.hermes.mobile.data

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import java.io.File

/**
 * Akış çalışma alanı — X kayıtları için kullanıcının kararları.
 *
 * Kararlar Room tablosuna sütun eklemeden (göç riski yok) cihazda JSON olarak
 * tutulur; mantık saf [FeedDecisionLogic]'te, birim testli.
 */
@Serializable
enum class FeedDecisionKind { USEFUL, NOT_USEFUL, FOLLOW, HERMES_DEV, LATER }

/** Hermes gelişim panosu sütunları. */
@Serializable
enum class DevStage(val label: String) {
    IDEA("Fikir"), TO_TRY("Denenecek"), TRIED("Denendi"), APPLIED("Uygulandı");

    fun next(): DevStage = entries[(ordinal + 1).coerceAtMost(entries.size - 1)]
}

@Serializable
data class FeedDecision(
    val itemId: String,
    val kind: FeedDecisionKind,
    val decidedAt: Long = 0L,
    /** Kararın kısa özeti (öğrenme örneği için; tam metin değil). */
    val title: String = "",
    val topic: String = "",
    val devStage: DevStage? = null,
    /** FOLLOW için hatırlatma zamanı (epoch ms), yoksa 0. */
    val followUpAt: Long = 0L,
)

object FeedDecisionLogic {
    /** Takibe alınan bir şey için kontrol hatırlatması. */
    const val FOLLOW_UP_DAYS = 10L
    const val DAY_MS = 24L * 60 * 60 * 1000
    const val MAX_ENTRIES = 3000
    /** Modele örnek olarak verilen son kararların sayısı. */
    const val EXAMPLE_COUNT = 8

    fun decide(
        decisions: List<FeedDecision>,
        itemId: String,
        kind: FeedDecisionKind,
        now: Long,
        title: String = "",
        topic: String = "",
    ): List<FeedDecision> {
        val decision = FeedDecision(
            itemId = itemId,
            kind = kind,
            decidedAt = now,
            title = title.trim().replace(Regex("\\s+"), " ").take(160),
            topic = topic,
            devStage = if (kind == FeedDecisionKind.HERMES_DEV) DevStage.IDEA else null,
            followUpAt = if (kind == FeedDecisionKind.FOLLOW) now + FOLLOW_UP_DAYS * DAY_MS else 0L,
        )
        return prune(listOf(decision) + decisions.filterNot { it.itemId == itemId })
    }

    fun undo(decisions: List<FeedDecision>, itemId: String): List<FeedDecision> =
        decisions.filterNot { it.itemId == itemId }

    fun advanceStage(decisions: List<FeedDecision>, itemId: String): List<FeedDecision> =
        decisions.map {
            if (it.itemId == itemId && it.kind == FeedDecisionKind.HERMES_DEV) {
                it.copy(devStage = (it.devStage ?: DevStage.IDEA).next())
            } else it
        }

    fun snoozeFollow(decisions: List<FeedDecision>, itemId: String, now: Long): List<FeedDecision> =
        decisions.map {
            if (it.itemId == itemId && it.kind == FeedDecisionKind.FOLLOW) {
                it.copy(followUpAt = now + FOLLOW_UP_DAYS * DAY_MS)
            } else it
        }

    private fun verdictRank(item: FeedCardItem): Int = when (item.aiTriage?.verdict) {
        "EVET" -> 0
        "KISMEN" -> 1
        null -> 2
        else -> 3 // HAYIR en sona
    }

    /**
     * Karar bekleyen X kayıtları: kararı olmayanlar önce (modelin EVET dediği
     * en üstte, HAYIR en altta, sonra yeniden eskiye), "Sonra" denenler en sonda.
     */
    fun pending(items: List<FeedCardItem>, decisions: List<FeedDecision>): List<FeedCardItem> {
        val byId = decisions.associateBy { it.itemId }
        val open = items.filter { it.source == "x" && !it.dismissed }
        val fresh = open.filter { byId[it.id] == null }
            .sortedWith(compareBy<FeedCardItem> { verdictRank(it) }.thenByDescending { it.publishedAtMs })
        val later = open.filter { byId[it.id]?.kind == FeedDecisionKind.LATER }
            .sortedBy { byId[it.id]?.decidedAt ?: 0L }
        return fresh + later
    }

    fun pendingCount(items: List<FeedCardItem>, decisions: List<FeedDecision>): Int {
        val decided = decisions.filter { it.kind != FeedDecisionKind.LATER }.map { it.itemId }.toSet()
        return items.count { it.source == "x" && !it.dismissed && it.id !in decided }
    }

    fun ofKind(items: List<FeedCardItem>, decisions: List<FeedDecision>, kind: FeedDecisionKind): List<Pair<FeedCardItem, FeedDecision>> {
        val byId = items.associateBy { it.id }
        return decisions.filter { it.kind == kind }
            .mapNotNull { d -> byId[d.itemId]?.let { it to d } }
    }

    /** Gelişim panosu: sütun → maddeler (en yeni önce). */
    fun devBoard(items: List<FeedCardItem>, decisions: List<FeedDecision>): Map<DevStage, List<Pair<FeedCardItem, FeedDecision>>> {
        val rows = ofKind(items, decisions, FeedDecisionKind.HERMES_DEV)
        return DevStage.entries.associateWith { stage ->
            rows.filter { (it.second.devStage ?: DevStage.IDEA) == stage }.sortedByDescending { it.second.decidedAt }
        }
    }

    /** Takip listesi: zamanı gelenler önce. */
    fun follows(items: List<FeedCardItem>, decisions: List<FeedDecision>): List<Pair<FeedCardItem, FeedDecision>> =
        ofKind(items, decisions, FeedDecisionKind.FOLLOW).sortedBy { it.second.followUpAt }

    fun followsDue(decisions: List<FeedDecision>, now: Long): Int =
        decisions.count { it.kind == FeedDecisionKind.FOLLOW && it.followUpAt in 1..now }

    /**
     * Modelin kullanıcı ölçüsünü öğrenmesi için son kararlardan kısa örnekler.
     * Yalnız kısa başlık ve karar gider; X metni ya da bağlantı gitmez.
     */
    fun examplesPrompt(decisions: List<FeedDecision>): String {
        val usable = decisions
            .filter { it.kind != FeedDecisionKind.LATER && it.title.isNotBlank() }
            .sortedByDescending { it.decidedAt }
            .take(EXAMPLE_COUNT)
        if (usable.isEmpty()) return ""
        return buildString {
            appendLine("Kullanıcının son kararları (ölçüsünü buna göre ayarla):")
            usable.forEach { d ->
                val label = when (d.kind) {
                    FeedDecisionKind.USEFUL -> "işe yarar"
                    FeedDecisionKind.NOT_USEFUL -> "yaramaz"
                    FeedDecisionKind.FOLLOW -> "takibe aldı"
                    FeedDecisionKind.HERMES_DEV -> "Hermes gelişimine aldı"
                    FeedDecisionKind.LATER -> "sonra"
                }
                appendLine("- \"${d.title}\" → $label")
            }
        }.trim()
    }

    internal fun prune(decisions: List<FeedDecision>): List<FeedDecision> =
        if (decisions.size <= MAX_ENTRIES) decisions
        else decisions.sortedByDescending { it.decidedAt }.take(MAX_ENTRIES)
}

object FeedDecisionStore {
    private val json = Json { ignoreUnknownKeys = true; isLenient = true; encodeDefaults = true }
    private val serializer = ListSerializer(FeedDecision.serializer())
    private val _decisions = MutableStateFlow<List<FeedDecision>>(emptyList())
    val decisions: StateFlow<List<FeedDecision>> = _decisions.asStateFlow()

    @Volatile private var file: File? = null

    @Synchronized
    fun init(context: Context) {
        if (file != null) return
        val f = File(File(context.filesDir, "cache").apply { mkdirs() }, "feed-decisions.json")
        file = f
        _decisions.value = runCatching {
            if (f.exists()) json.decodeFromString(serializer, f.readText()) else emptyList()
        }.getOrDefault(emptyList())
    }

    @Synchronized
    fun decide(item: FeedCardItem, kind: FeedDecisionKind) = save(
        FeedDecisionLogic.decide(
            decisions = _decisions.value,
            itemId = item.id,
            kind = kind,
            now = System.currentTimeMillis(),
            title = item.aiTriage?.whatItDoes?.takeIf { it.isNotBlank() } ?: item.title,
            topic = item.aiTriage?.topic.orEmpty(),
        ),
    )

    @Synchronized
    fun undo(itemId: String) = save(FeedDecisionLogic.undo(_decisions.value, itemId))

    @Synchronized
    fun advanceStage(itemId: String) = save(FeedDecisionLogic.advanceStage(_decisions.value, itemId))

    @Synchronized
    fun snoozeFollow(itemId: String) =
        save(FeedDecisionLogic.snoozeFollow(_decisions.value, itemId, System.currentTimeMillis()))

    fun examplesPrompt(): String = FeedDecisionLogic.examplesPrompt(_decisions.value)

    private fun save(next: List<FeedDecision>) {
        if (next == _decisions.value) return
        _decisions.value = next
        val f = file ?: return
        runCatching {
            val tmp = File(f.parentFile, "${f.name}.tmp")
            tmp.writeText(json.encodeToString(serializer, next))
            if (!tmp.renameTo(f)) {
                f.writeText(tmp.readText())
                tmp.delete()
            }
        }.onFailure { DiagLog.w("feed", "akış kararları yazılamadı") }
    }
}
