package com.hermes.mobile.data.bots

import android.content.Context
import com.hermes.mobile.data.DiagLog
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID

/**
 * 👑 CEO'nun Yaşayan, Öğrenen, Unutmayan 5 Katmanlı Bilişsel Beyni (`files/phone-bots/ceo-brain.json`).
 *
 * 1. **İlkeler & Patron Profili (`principles`):** Kullanıcının karar tarzını, önceliklerini ve kırmızı
 *    çizgilerini öğrenir; tekrar doğrulandıkça güven puanı (`reinforced`) artar.
 * 2. **Açık Döngüler & Gözden Kaçanlar (`openLoops`):** Cevapsız SMS/mail, yaklaşan UYAP/takvim teslimi,
 *    verilmiş söz veya askıda kalmış işi kapanana kadar unutmaz.
 * 3. **Öğrenilmiş Dersler / Hata Aşısı (`lessons`):** Hatalardan, kullanıcı düzeltmelerinden ve bot
 *    tökezlemelerinden kalıcı kural çıkarır — aynı hatayı ikinci kez yapmaz.
 * 4. **Önemli Kişiler & Kurumlar (`contacts`):** VIP kişi/kurum bağlamını tutar (hangi SMS/mail acil?).
 * 5. **Bot Filosu Performans Karnesi (`botMetrics`):** Her botun kullanım, başarı ve hata geçmişini ölçer;
 *    gereksizi arşive kaldırma, zayıfı geliştirme ve eksik uzmanı üretme kararlarına kanıt sağlar.
 */
@Serializable
data class CeoPrinciple(
    val id: String,
    val text: String,
    val category: String = "genel",
    val reinforced: Int = 1,
    val updatedAt: Long = 0L,
)

@Serializable
data class CeoOpenLoop(
    val id: String,
    val title: String,
    val source: String = "genel",
    val urgency: String = "normal", // critical | high | normal
    val detail: String = "",
    val resolved: Boolean = false,
    val createdAt: Long = 0L,
    val updatedAt: Long = 0L,
)

@Serializable
data class CeoLesson(
    val id: String,
    val area: String = "genel",
    val mistake: String,
    val rule: String,
    val at: Long = 0L,
)

@Serializable
data class CeoContactNote(
    val id: String,
    val name: String,
    val relation: String = "",
    val note: String = "",
    val vip: Boolean = false,
    val updatedAt: Long = 0L,
)

@Serializable
data class BotMetric(
    val botId: String,
    val runs: Int = 0,
    val successes: Int = 0,
    val failures: Int = 0,
    val lastUsedAt: Long = 0L,
    val lastError: String = "",
    val lastModel: String = "",
    val lastTokensPerSec: Double = 0.0,
    val avgTokensPerSec: Double = 0.0,
)

@Serializable
data class CeoBrainState(
    val version: Int = 1,
    val principles: List<CeoPrinciple> = emptyList(),
    val openLoops: List<CeoOpenLoop> = emptyList(),
    val lessons: List<CeoLesson> = emptyList(),
    val contacts: List<CeoContactNote> = emptyList(),
    val botMetrics: Map<String, BotMetric> = emptyMap(),
    val lastRadarAt: Long = 0L,
    val lastFleetAuditAt: Long = 0L,
    val evolutionCount: Int = 0,
) {
    val activeLoops: List<CeoOpenLoop> get() = openLoops.filterNot { it.resolved }
}

object CeoBrainStore {
    private val json = Json { ignoreUnknownKeys = true; isLenient = true; encodeDefaults = true }
    private const val MAX_PRINCIPLES = 60
    private const val MAX_LOOPS = 80
    private const val MAX_LESSONS = 60
    private const val MAX_CONTACTS = 60

    private val _brain = MutableStateFlow(CeoBrainState())
    val brain: StateFlow<CeoBrainState> = _brain.asStateFlow()

    @Volatile private var dir: File? = null
    private var state = CeoBrainState()

    private val brainFile: File get() = File(requireNotNull(dir), "ceo-brain.json")
    private val readableFile: File get() = File(requireNotNull(dir), "CEO-BRAIN.md")

    @Synchronized
    fun init(context: Context) {
        if (dir != null) return
        initDir(File((context.applicationContext ?: context).filesDir, "phone-bots"))
    }

    @Synchronized
    internal fun initDir(baseDir: File) {
        if (dir == baseDir) return
        dir = baseDir.apply { mkdirs() }
        val f = brainFile
        state = if (!f.exists()) CeoBrainState() else runCatching {
            json.decodeFromString(CeoBrainState.serializer(), f.readText())
        }.getOrElse {
            DiagLog.w("bots", "CEO beyni okunamadı; yedeklendi")
            runCatching { f.copyTo(File(f.parentFile, "ceo-brain.json.bozuk-${System.currentTimeMillis()}"), overwrite = false) }
            CeoBrainState()
        }
        publish()
    }

    @Synchronized
    fun learnPrinciple(text: String, category: String = "genel", now: Long = System.currentTimeMillis()): CeoPrinciple? {
        val clean = OpenBotImporter.redactSecrets(text.trim()).replace(Regex("\\s+"), " ").take(260)
        if (clean.isBlank()) return null
        val norm = normalizeKey(clean)
        val existing = state.principles.firstOrNull { normalizeKey(it.text) == norm }
        val item = if (existing != null) {
            existing.copy(
                text = clean,
                category = category.trim().ifBlank { existing.category }.take(32),
                reinforced = (existing.reinforced + 1).coerceAtMost(99),
                updatedAt = now,
            )
        } else {
            CeoPrinciple(
                id = "pr-${UUID.randomUUID().toString().take(8)}",
                text = clean,
                category = category.trim().ifBlank { "genel" }.take(32),
                reinforced = 1,
                updatedAt = now,
            )
        }
        val next = (listOf(item) + state.principles.filterNot { it.id == item.id })
            .sortedWith(compareByDescending<CeoPrinciple> { it.reinforced }.thenByDescending { it.updatedAt })
            .take(MAX_PRINCIPLES)
        state = state.copy(principles = next, evolutionCount = state.evolutionCount + 1)
        save(); publish()
        return item
    }

    @Synchronized
    fun removePrinciple(id: String) {
        state = state.copy(principles = state.principles.filterNot { it.id == id })
        save(); publish()
    }

    @Synchronized
    fun upsertOpenLoop(
        title: String,
        source: String = "genel",
        urgency: String = "normal",
        detail: String = "",
        now: Long = System.currentTimeMillis(),
    ): CeoOpenLoop? {
        val cleanTitle = OpenBotImporter.redactSecrets(title.trim()).take(140)
        if (cleanTitle.isBlank()) return null
        val norm = normalizeKey(cleanTitle)
        val normUrg = when (urgency.trim().lowercase(Locale.US)) {
            "critical", "kritik", "acil", "p0" -> "critical"
            "high", "yuksek", "yüksek", "p1" -> "high"
            else -> "normal"
        }
        val existing = state.openLoops.firstOrNull { !it.resolved && normalizeKey(it.title) == norm }
        val item = if (existing != null) {
            existing.copy(
                urgency = if (urgRank(normUrg) < urgRank(existing.urgency)) normUrg else existing.urgency,
                detail = OpenBotImporter.redactSecrets(detail.trim()).ifBlank { existing.detail }.take(400),
                updatedAt = now,
            )
        } else {
            CeoOpenLoop(
                id = "lp-${UUID.randomUUID().toString().take(8)}",
                title = cleanTitle,
                source = source.trim().ifBlank { "genel" }.take(24),
                urgency = normUrg,
                detail = OpenBotImporter.redactSecrets(detail.trim()).take(400),
                resolved = false,
                createdAt = now,
                updatedAt = now,
            )
        }
        val next = (listOf(item) + state.openLoops.filterNot { it.id == item.id })
            .sortedWith(compareBy<CeoOpenLoop> { it.resolved }.thenBy { urgRank(it.urgency) }.thenByDescending { it.updatedAt })
            .take(MAX_LOOPS)
        state = state.copy(openLoops = next, evolutionCount = state.evolutionCount + 1)
        save(); publish()
        return item
    }

    @Synchronized
    fun resolveOpenLoop(idOrQuery: String, now: Long = System.currentTimeMillis()): Boolean {
        val q = idOrQuery.trim()
        if (q.isBlank()) return false
        val target = state.openLoops.firstOrNull { !it.resolved && it.id.equals(q, true) }
            ?: state.openLoops.firstOrNull { !it.resolved && it.title.contains(q, ignoreCase = true) }
            ?: return false
        state = state.copy(
            openLoops = state.openLoops.map { if (it.id == target.id) it.copy(resolved = true, updatedAt = now) else it },
            evolutionCount = state.evolutionCount + 1,
        )
        save(); publish()
        return true
    }

    @Synchronized
    fun learnLesson(mistake: String, rule: String, area: String = "genel", now: Long = System.currentTimeMillis()): CeoLesson? {
        val cleanRule = OpenBotImporter.redactSecrets(rule.trim()).take(260)
        if (cleanRule.isBlank()) return null
        val cleanMistake = OpenBotImporter.redactSecrets(mistake.trim()).take(180)
        val norm = normalizeKey(cleanRule)
        if (state.lessons.any { normalizeKey(it.rule) == norm }) return state.lessons.first { normalizeKey(it.rule) == norm }
        val item = CeoLesson(
            id = "ls-${UUID.randomUUID().toString().take(8)}",
            area = area.trim().ifBlank { "genel" }.take(32),
            mistake = cleanMistake,
            rule = cleanRule,
            at = now,
        )
        state = state.copy(
            lessons = (listOf(item) + state.lessons).take(MAX_LESSONS),
            evolutionCount = state.evolutionCount + 1,
        )
        save(); publish()
        return item
    }

    @Synchronized
    fun removeLesson(id: String) {
        state = state.copy(lessons = state.lessons.filterNot { it.id == id })
        save(); publish()
    }

    @Synchronized
    fun rememberContact(name: String, relation: String = "", note: String = "", vip: Boolean = false, now: Long = System.currentTimeMillis()): CeoContactNote? {
        val cleanName = OpenBotImporter.redactSecrets(name.trim()).take(60)
        if (cleanName.isBlank()) return null
        val existing = state.contacts.firstOrNull { it.name.equals(cleanName, ignoreCase = true) }
        val item = if (existing != null) {
            existing.copy(
                relation = relation.trim().ifBlank { existing.relation }.take(60),
                note = OpenBotImporter.redactSecrets(note.trim()).ifBlank { existing.note }.take(240),
                vip = vip || existing.vip,
                updatedAt = now,
            )
        } else {
            CeoContactNote(
                id = "ct-${UUID.randomUUID().toString().take(8)}",
                name = cleanName,
                relation = relation.trim().take(60),
                note = OpenBotImporter.redactSecrets(note.trim()).take(240),
                vip = vip,
                updatedAt = now,
            )
        }
        val next = (listOf(item) + state.contacts.filterNot { it.id == item.id })
            .sortedWith(compareByDescending<CeoContactNote> { it.vip }.thenByDescending { it.updatedAt })
            .take(MAX_CONTACTS)
        state = state.copy(contacts = next, evolutionCount = state.evolutionCount + 1)
        save(); publish()
        return item
    }

    /** Her bot veya havuz çalışması bittiğinde otomatik performans & hız (t/s) telemetrisi işler. */
    @Synchronized
    fun recordBotOutcome(
        botId: String,
        ok: Boolean,
        errorNote: String = "",
        model: String = "",
        tokensPerSec: Double = 0.0,
        now: Long = System.currentTimeMillis(),
    ) {
        if (botId.isBlank()) return
        val prev = state.botMetrics[botId] ?: BotMetric(botId = botId)
        val cleanTps = if (ok && tokensPerSec > 0.0) kotlin.math.round(tokensPerSec * 10.0) / 10.0 else 0.0
        val nextAvg = when {
            cleanTps <= 0.0 -> prev.avgTokensPerSec
            prev.avgTokensPerSec <= 0.0 -> cleanTps
            else -> kotlin.math.round((prev.avgTokensPerSec * 0.7 + cleanTps * 0.3) * 10.0) / 10.0
        }
        val next = prev.copy(
            runs = prev.runs + 1,
            successes = prev.successes + if (ok) 1 else 0,
            failures = prev.failures + if (ok) 0 else 1,
            lastUsedAt = now,
            lastError = if (ok) "" else errorNote.trim().take(160),
            lastModel = model.trim().ifBlank { prev.lastModel }.take(80),
            lastTokensPerSec = if (cleanTps > 0.0) cleanTps else prev.lastTokensPerSec,
            avgTokensPerSec = nextAvg,
        )
        state = state.copy(botMetrics = state.botMetrics + (botId to next))
        save(); publish()
    }

    @Synchronized
    fun markRadarScanned(now: Long = System.currentTimeMillis()) {
        state = state.copy(lastRadarAt = now)
        save(); publish()
    }

    @Synchronized
    fun markFleetAudited(now: Long = System.currentTimeMillis()) {
        state = state.copy(lastFleetAuditAt = now)
        save(); publish()
    }

    /** CEO'nun her konuşmasına otomatik enjekte edilen kompakt Yaşayan Beyin özeti. */
    fun promptBlock(maxChars: Int = 2_400): String {
        val s = _brain.value
        val activeLoops = s.activeLoops
        if (s.principles.isEmpty() && activeLoops.isEmpty() && s.lessons.isEmpty() && s.contacts.isEmpty()) {
            return "## 👑 CEO Yaşayan Beyni (Henüz yeni öğreniyor)\nKullanıcının tercihlerini, karar ilkelerini, VIP kişilerini, açık işlerini ve hatalardan çıkan dersleri `ceo_brain_learn` ile kaydet ki asla unutma."
        }
        return buildString {
            append("## 👑 CEO Yaşayan Beyni (Gelişim #").append(s.evolutionCount).append(")\n")
            if (s.principles.isNotEmpty()) {
                append("### Patron Profili & İlkeler\n")
                s.principles.take(10).forEach { p ->
                    append("- [").append(p.category).append("] ").append(p.text)
                    if (p.reinforced > 1) append(" (×").append(p.reinforced).append(')')
                    append('\n')
                }
            }
            if (activeLoops.isNotEmpty()) {
                append("### Açık Döngüler / Takip Edilenler (${activeLoops.size})\n")
                activeLoops.take(8).forEach { l ->
                    append("- [").append(l.id).append(" · ").append(l.urgency.uppercase(Locale.US)).append(" · ").append(l.source).append("] ")
                        .append(l.title)
                    if (l.detail.isNotBlank()) append(" — ").append(l.detail.take(100))
                    append('\n')
                }
            }
            if (s.lessons.isNotEmpty()) {
                append("### Öğrenilmiş Dersler (Tekrarlama!)\n")
                s.lessons.take(8).forEach { ls ->
                    append("- [").append(ls.area).append("] ").append(ls.rule).append('\n')
                }
            }
            if (s.contacts.isNotEmpty()) {
                append("### Önemli Kişiler / Kurumlar\n")
                s.contacts.take(8).forEach { c ->
                    append("- ").append(if (c.vip) "⭐ " else "").append(c.name)
                    if (c.relation.isNotBlank()) append(" (").append(c.relation).append(')')
                    if (c.note.isNotBlank()) append(": ").append(c.note.take(80))
                    append('\n')
                }
            }
        }.trim().take(maxChars)
    }

    private fun exportReadableMarkdown(s: CeoBrainState): String = buildString {
        val stamp = SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.ROOT).format(Date())
        append("# 👑 CEO Yaşayan Beyni (Güncelleme: ").append(stamp).append(" · Gelişim #").append(s.evolutionCount).append(")\n\n")
        if (s.principles.isNotEmpty()) {
            append("## İlkeler & Patron Profili\n")
            s.principles.forEach { append("- [${it.category}] ${it.text} (×${it.reinforced})\n") }
            append('\n')
        }
        if (s.activeLoops.isNotEmpty()) {
            append("## Açık Döngüler\n")
            s.activeLoops.forEach { append("- [${it.urgency}] ${it.title} (${it.source}) ${it.detail}\n") }
            append('\n')
        }
        if (s.lessons.isNotEmpty()) {
            append("## Öğrenilmiş Dersler\n")
            s.lessons.forEach { append("- [${it.area}] ${it.rule}\n") }
            append('\n')
        }
        if (s.contacts.isNotEmpty()) {
            append("## Önemli Kişiler & Kurumlar\n")
            s.contacts.forEach { append("- ${if (it.vip) "⭐ " else ""}${it.name} (${it.relation}): ${it.note}\n") }
        }
    }

    private fun normalizeKey(s: String): String =
        s.lowercase(Locale.forLanguageTag("tr-TR")).replace(Regex("[^a-z0-9çğıöşü]+"), " ").trim()

    private fun urgRank(u: String): Int = when (u) {
        "critical" -> 0
        "high" -> 1
        else -> 2
    }

    private fun publish() { _brain.value = state }

    private fun save() {
        val d = dir ?: return
        runCatching {
            val f = File(d, "ceo-brain.json")
            f.parentFile?.mkdirs()
            val tmp = File(d, "ceo-brain.json.tmp")
            tmp.writeText(json.encodeToString(CeoBrainState.serializer(), state), Charsets.UTF_8)
            if (!tmp.renameTo(f)) { f.writeText(tmp.readText(), Charsets.UTF_8); tmp.delete() }
            runCatching { readableFile.writeText(exportReadableMarkdown(state), Charsets.UTF_8) }
        }.onFailure { DiagLog.w("bots", "CEO beyni kaydedilemedi: ${it.javaClass.simpleName}") }
    }

    @Synchronized
    internal fun resetForTest() {
        dir = null
        state = CeoBrainState()
        _brain.value = state
    }
}
