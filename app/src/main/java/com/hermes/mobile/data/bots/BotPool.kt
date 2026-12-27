package com.hermes.mobile.data.bots

import android.content.Context
import com.hermes.mobile.data.DiagLog
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File

/**
 * Ortak Havuz (Shared Blackboard) — birden fazla uzman botun aynı proje hedefi üzerinde
 * birbirinin çıktısını görerek çalıştığı paylaşımlı çalışma alanı.
 *
 * Örneğin bir video prodüksiyonunda Hikâye -> Senaryo -> (Çekim Teknikleri + Görsel Prompt + Kurgu/Ses)
 * botları aynı havuza yazar; her uzman kendinden önceki ekip kararlarını görür ve Başmimar
 * tüm havuzu denetleyip birleşik final çıktıyı sentezler.
 */
@Serializable
data class PoolSlot(
    val key: String,
    val title: String,
    val botId: String,
    val botName: String,
    val task: String = "",
    val dependsOn: List<String> = emptyList(),
    val content: String = "",
    val status: String = BotPool.SLOT_PENDING,
    val model: String = "",
    val updatedAt: Long = 0L,
    val tokensPerSec: Double = 0.0,
    val outputTokens: Int = 0,
)

@Serializable
data class PoolEvent(
    val at: Long,
    val actor: String,
    val kind: String,
    val text: String,
)

@Serializable
data class BotPool(
    val id: String,
    val title: String,
    val goal: String,
    val leaderBotId: String = BuiltinBots.MASTER_ID,
    val slots: List<PoolSlot> = emptyList(),
    val notes: List<String> = emptyList(),
    val synthesis: String = "",
    val status: String = STATUS_IDLE,
    val events: List<PoolEvent> = emptyList(),
    val createdAt: Long = 0L,
    val updatedAt: Long = 0L,
) {
    val doneCount: Int get() = slots.count { it.status == SLOT_DONE && it.content.isNotBlank() }
    val memberBotIds: List<String> get() = slots.map { it.botId }.filter { it.isNotBlank() }.distinct()

    /** Ekip üyelerinin birbirini görmesini sağlayan Ortak Çalışma Tahtası (Blackboard) özeti. */
    fun formatBlackboard(excludeSlotKey: String? = null, maxCharsPerSlot: Int = 3_200): String = buildString {
        append("[ORTAK HAVUZ — PAYLAŞILAN ÇALIŞMA TAHTASI]\n")
        append("Havuz: ").append(title).append('\n')
        append("Ortak Hedef: ").append(goal).append('\n')
        val readySlots = slots.filter { it.key != excludeSlotKey && it.content.isNotBlank() }
        if (readySlots.isEmpty()) {
            append("\nHenüz tamamlanmış önceki slot yok; havuzun temelini sen kuruyorsun.\n")
        } else {
            append("\n--- Ekip Arkadaşlarının Havuzdaki Çıktıları ---\n")
            readySlots.forEach { s ->
                append("\n### ").append(s.title).append(" (Uzman: ").append(s.botName).append(")\n")
                append(s.content.trim().take(maxCharsPerSlot)).append('\n')
            }
        }
        if (notes.isNotEmpty()) {
            append("\n--- Ortak Havuz Notları ---\n")
            notes.takeLast(12).forEach { n -> append("- ").append(n).append('\n') }
        }
    }.trim()

    fun exportMarkdown(): String = buildString {
        append("# ").append(title).append("\n\n")
        append("**Ortak Hedef:** ").append(goal).append("\n\n")
        if (synthesis.isNotBlank()) {
            append("## 👑 CEO Birleşik Sentezi\n\n")
            append(synthesis.trim()).append("\n\n---\n\n")
        }
        slots.forEach { s ->
            append("## ").append(s.title).append(" — *").append(s.botName).append("*\n\n")
            if (s.content.isNotBlank()) append(s.content.trim()) else append("_(Henüz üretilmedi)_")
            append("\n\n")
        }
        if (notes.isNotEmpty()) {
            append("## Ortak Havuz Notları\n")
            notes.forEach { append("- ").append(it).append('\n') }
        }
    }.trim()

    companion object {
        const val STATUS_IDLE = "idle"
        const val STATUS_RUNNING = "running"
        const val STATUS_COMPLETED = "completed"
        const val STATUS_FAILED = "failed"

        const val SLOT_PENDING = "pending"
        const val SLOT_RUNNING = "running"
        const val SLOT_DONE = "done"
        const val SLOT_FAILED = "failed"
    }
}

@Serializable
internal data class BotPoolIndexFile(
    val version: Int = 1,
    val pools: List<BotPool> = emptyList(),
)

/**
 * Ortak Havuzların kalıcı yerel deposu (`files/phone-bots/havuz-dizin.json`).
 * Bozuk dosya silinmez, `.bozuk-<an>` olarak yedeklenir.
 */
object BotPoolStore {
    private val json = Json { ignoreUnknownKeys = true; isLenient = true; encodeDefaults = true }
    private const val MAX_POOLS = 60
    private const val MAX_EVENTS = 80

    private val _pools = MutableStateFlow<List<BotPool>>(emptyList())
    val pools: StateFlow<List<BotPool>> = _pools.asStateFlow()

    private var state = BotPoolIndexFile()
    @Volatile private var dir: File? = null

    private val indexFile: File get() = File(requireNotNull(dir), "havuz-dizin.json")

    @Synchronized
    fun init(context: Context) {
        if (dir != null) return
        val app = context.applicationContext ?: context
        initDir(File(app.filesDir, "phone-bots"))
    }

    @Synchronized
    internal fun initDir(baseDir: File) {
        if (dir == baseDir) return
        dir = baseDir.apply { mkdirs() }
        val f = indexFile
        val loaded = if (!f.exists()) null else runCatching {
            json.decodeFromString(BotPoolIndexFile.serializer(), f.readText())
        }.getOrElse {
            DiagLog.w("bots", "ortak havuz dizini okunamadı; yedeklendi")
            runCatching { f.copyTo(File(f.parentFile, "havuz-dizin.json.bozuk-${System.currentTimeMillis()}"), overwrite = false) }
            null
        }
        // Yarım kalmış "running" havuzları açılışta güvenli "idle" durumuna çek.
        val recovered = (loaded ?: BotPoolIndexFile()).let { idx ->
            idx.copy(
                pools = idx.pools.map { p ->
                    if (p.status == BotPool.STATUS_RUNNING) {
                        p.copy(
                            status = if (p.doneCount > 0) BotPool.STATUS_COMPLETED else BotPool.STATUS_IDLE,
                            slots = p.slots.map { s -> if (s.status == BotPool.SLOT_RUNNING) s.copy(status = BotPool.SLOT_PENDING) else s },
                        )
                    } else p
                },
            )
        }
        state = recovered
        if (loaded != null && recovered != loaded) save()
        publish()
    }

    fun pool(id: String): BotPool? = _pools.value.firstOrNull { it.id == id }

    @Synchronized
    fun savePool(pool: BotPool): BotPool {
        val clean = pool.copy(
            title = pool.title.trim().take(80).ifBlank { "Ortak Havuz" },
            goal = pool.goal.trim().take(4_000),
            events = pool.events.takeLast(MAX_EVENTS),
        )
        val exists = state.pools.any { it.id == clean.id }
        val nextList = if (exists) state.pools.map { if (it.id == clean.id) clean else it } else listOf(clean) + state.pools
        state = state.copy(pools = nextList.sortedByDescending { it.updatedAt }.take(MAX_POOLS))
        save(); publish()
        return clean
    }

    @Synchronized
    fun updateSlot(
        poolId: String,
        slotKey: String,
        status: String,
        content: String? = null,
        model: String? = null,
        tokensPerSec: Double? = null,
        outputTokens: Int? = null,
        now: Long = System.currentTimeMillis(),
    ): BotPool? {
        val current = state.pools.firstOrNull { it.id == poolId } ?: return null
        val updated = current.copy(
            updatedAt = maxOf(current.updatedAt, now),
            slots = current.slots.map { s ->
                if (s.key != slotKey) s
                else s.copy(
                    status = status,
                    content = content ?: s.content,
                    model = model?.ifBlank { s.model } ?: s.model,
                    tokensPerSec = tokensPerSec?.takeIf { it > 0.0 } ?: s.tokensPerSec,
                    outputTokens = outputTokens?.takeIf { it > 0 } ?: s.outputTokens,
                    updatedAt = now,
                )
            },
        )
        return savePool(updated)
    }

    @Synchronized
    fun addNote(poolId: String, actor: String, note: String, now: Long = System.currentTimeMillis()): BotPool? {
        val current = state.pools.firstOrNull { it.id == poolId } ?: return null
        val clean = note.trim().take(600)
        if (clean.isBlank()) return current
        return savePool(
            current.copy(
                updatedAt = maxOf(current.updatedAt, now),
                notes = (current.notes + "$actor: $clean").takeLast(40),
                events = (current.events + PoolEvent(now, actor, "note", clean)).takeLast(MAX_EVENTS),
            ),
        )
    }

    @Synchronized
    fun appendEvent(poolId: String, actor: String, kind: String, text: String, now: Long = System.currentTimeMillis()): BotPool? {
        val current = state.pools.firstOrNull { it.id == poolId } ?: return null
        return savePool(
            current.copy(
                updatedAt = maxOf(current.updatedAt, now),
                events = (current.events + PoolEvent(now, actor, kind, text.trim().take(280))).takeLast(MAX_EVENTS),
            ),
        )
    }

    @Synchronized
    fun setStatus(poolId: String, status: String, synthesis: String? = null, now: Long = System.currentTimeMillis()): BotPool? {
        val current = state.pools.firstOrNull { it.id == poolId } ?: return null
        return savePool(
            current.copy(
                status = status,
                synthesis = synthesis ?: current.synthesis,
                updatedAt = maxOf(current.updatedAt, now),
            ),
        )
    }

    @Synchronized
    fun deletePool(poolId: String) {
        state = state.copy(pools = state.pools.filterNot { it.id == poolId })
        save(); publish()
    }

    private fun publish() {
        _pools.value = state.pools.sortedByDescending { it.updatedAt }
    }

    private fun save() {
        val d = dir ?: return
        val f = File(d, "havuz-dizin.json")
        runCatching {
            f.parentFile?.mkdirs()
            val tmp = File(f.parentFile, "${f.name}.tmp")
            tmp.writeText(json.encodeToString(BotPoolIndexFile.serializer(), state))
            if (!tmp.renameTo(f)) { f.writeText(tmp.readText()); tmp.delete() }
        }.onFailure { DiagLog.w("bots", "ortak havuz kaydedilemedi: ${it.javaClass.simpleName}") }
    }

    @Synchronized
    internal fun resetForTest() {
        dir = null
        state = BotPoolIndexFile()
        _pools.value = emptyList()
    }
}

/**
 * Ortak Havuz yürütücüsü: uzman botları bağımlılık dalgalarına (waves) göre çalıştırır.
 * Her bot çalıştığında o ana kadar havuza yazılmış tüm ekip çıktılarını görür.
 */
internal object BotPoolRunner {
    data class SlotTurnResult(
        val content: String,
        val model: String = "",
        val tokensPerSec: Double = 0.0,
        val outputTokens: Int = 0,
    )

    /**
     * [executionMode]:
     * - `"staged"` (varsayılan): `dependsOn` tanımlıysa topolojik dalgalar hâlinde paralel (max 2 eşzamanlı),
     *   tanımlı değilse her botun bir öncekini görmesi için sıralı yürütür.
     * - `"parallel"`: tüm hedef slotları aynı dalgada (max 2 eşzamanlı) yürütür.
     * - `"sequential"`: her slotu tek tek sırayla yürütür.
     */
    suspend fun runPool(
        poolId: String,
        resolveBot: (PoolSlot) -> PhoneBot?,
        runSpecialist: suspend (bot: PhoneBot, slot: PoolSlot, prompt: String, onStatus: (String) -> Unit) -> SlotTurnResult,
        masterTakeover: (suspend (slot: PoolSlot, prompt: String, onStatus: (String) -> Unit) -> SlotTurnResult)? = null,
        synthesize: (suspend (pool: BotPool) -> String)? = null,
        executionMode: String = "staged",
        reviseInstruction: String = "",
        onlySlotKey: String? = null,
        maxConcurrency: Int = 2,
        onProgress: (String) -> Unit = {},
        clock: () -> Long = System::currentTimeMillis,
    ): BotPool {
        val initial = BotPoolStore.pool(poolId) ?: error("Ortak havuz bulunamadı: $poolId")
        val targetKeys: Set<String> = if (!onlySlotKey.isNullOrBlank()) {
            setOf(onlySlotKey)
        } else {
            initial.slots.map { it.key }.toSet()
        }

        // Çalışacak slotları "pending" olarak işaretle (önceki içerikleri revizyonda referans için koruyabiliriz)
        val priorContents = initial.slots.associate { it.key to it.content }
        BotPoolStore.savePool(
            initial.copy(
                status = BotPool.STATUS_RUNNING,
                updatedAt = clock(),
                slots = initial.slots.map { s ->
                    if (s.key in targetKeys) s.copy(status = BotPool.SLOT_PENDING) else s
                },
                events = initial.events + PoolEvent(
                    at = clock(),
                    actor = "CEO",
                    kind = "assign",
                    text = if (reviseInstruction.isNotBlank()) "Revizyon başlatıldı: ${reviseInstruction.take(140)}"
                    else "Ortak havuz başlatıldı (${targetKeys.size} uzman görevde)",
                ),
            ),
        )

        val waves = buildWaves(initial.slots.filter { it.key in targetKeys }, executionMode)
        val gate = Semaphore(maxConcurrency.coerceIn(1, 4))

        try {
            for ((waveIdx, waveSlots) in waves.withIndex()) {
                currentCoroutineContext().ensureActive()
                coroutineScope {
                    waveSlots.map { slot ->
                        async {
                            gate.withPermit {
                                currentCoroutineContext().ensureActive()
                                val bot = resolveBot(slot)
                                if (bot == null) {
                                    val msg = "Uzman bot bulunamadı: ${slot.botName}"
                                    BotPoolStore.updateSlot(poolId, slot.key, BotPool.SLOT_FAILED, content = msg, now = clock())
                                    BotPoolStore.appendEvent(poolId, slot.botName, "error", msg, now = clock())
                                    return@withPermit
                                }
                                BotPoolStore.updateSlot(poolId, slot.key, BotPool.SLOT_RUNNING, now = clock())
                                onProgress("🌊 Dalga ${waveIdx + 1}/${waves.size} · ${bot.name} (${slot.title}) çalışıyor…")
                                val freshPool = BotPoolStore.pool(poolId) ?: initial
                                val prompt = buildSlotPrompt(
                                    pool = freshPool,
                                    slot = slot,
                                    bot = bot,
                                    priorContent = priorContents[slot.key].orEmpty(),
                                    reviseInstruction = reviseInstruction,
                                )
                                try {
                                    val out = runSpecialist(bot, slot, prompt) { st ->
                                        onProgress("🤝 ${bot.name} (${slot.title}): $st")
                                    }
                                    val cleanText = out.content.trim()
                                    if (cleanText.isBlank()) {
                                        CeoBrainStore.recordBotOutcome(bot.id, ok = false, errorNote = "${slot.title} boş yanıt döndü", model = out.model, now = clock())
                                        BotPoolStore.updateSlot(poolId, slot.key, BotPool.SLOT_FAILED, content = "(Boş yanıt döndü)", model = out.model, now = clock())
                                        BotPoolStore.appendEvent(poolId, bot.name, "error", "${slot.title} boş yanıt döndü", now = clock())
                                    } else {
                                        CeoBrainStore.recordBotOutcome(bot.id, ok = true, model = out.model, tokensPerSec = out.tokensPerSec, now = clock())
                                        BotPoolStore.updateSlot(
                                            poolId,
                                            slot.key,
                                            BotPool.SLOT_DONE,
                                            content = cleanText,
                                            model = out.model,
                                            tokensPerSec = out.tokensPerSec,
                                            outputTokens = out.outputTokens,
                                            now = clock(),
                                        )
                                        val spdTag = BotTelemetry.formatSpeed(out.tokensPerSec).let { if (it.isNotBlank()) " · $it" else "" }
                                        BotPoolStore.appendEvent(poolId, bot.name, "slot_done", "✓ ${slot.title} ortak havuza yazıldı$spdTag", now = clock())
                                    }
                                } catch (ce: CancellationException) {
                                    throw ce
                                } catch (e: Exception) {
                                    val errText = "Hata: ${e.message?.take(180) ?: e.javaClass.simpleName}"
                                    CeoBrainStore.recordBotOutcome(bot.id, ok = false, errorNote = errText, now = clock())
                                    BotPoolStore.updateSlot(poolId, slot.key, BotPool.SLOT_FAILED, content = errText, now = clock())
                                    BotPoolStore.appendEvent(poolId, bot.name, "error", "${slot.title} → $errText", now = clock())
                                }
                            }
                        }
                    }.awaitAll()
                }
            }

            // ── CEO Otonom Denetim & Problem Çözme Döngüsü (Supervisor Self-Healing) ──
            // Hatalı, boş veya kelime ortasında kesilmiş tüm hedef slotları CEO otomatik tespit eder:
            // 1) Önce uzmanı sade kurtarma talimatıyla yeniden görevlendirir,
            // 2) Hâlâ sonuç alınamazsa CEO o dilimi bizzat devralıp tamamlar.
            val supervisedPool = BotPoolStore.pool(poolId) ?: initial
            val brokenSlots = supervisedPool.slots.filter { s ->
                s.key in targetKeys && needsSupervisorHeal(s)
            }
            for (slot in brokenSlots) {
                currentCoroutineContext().ensureActive()
                val wasTruncated = slot.status == BotPool.SLOT_DONE && looksTruncated(slot.content)
                val reasonLabel = if (wasTruncated) "yarım kaldı" else "boş/hatalı döndü"
                onProgress("👑 CEO sorun yakaladı: ${slot.title} ($reasonLabel) — otomatik düzeltiliyor…")
                BotPoolStore.appendEvent(poolId, "CEO", "assign", "Sorun tespit edildi (${slot.title} $reasonLabel) → otomatik onarım başlatıldı", now = clock())
                BotPoolStore.updateSlot(poolId, slot.key, BotPool.SLOT_RUNNING, now = clock())

                val freshPool = BotPoolStore.pool(poolId) ?: supervisedPool
                val healPrompt = buildSupervisorHealPrompt(freshPool, slot, wasTruncated)
                var healed: SlotTurnResult? = null

                // 1. Aşama: Uzman botu temiz kurtarma istemiyle yeniden dene
                val specialist = resolveBot(slot)
                if (specialist != null) {
                    healed = runCatching {
                        runSpecialist(specialist, slot, healPrompt) { st ->
                            onProgress("👑 CEO takibi · ${specialist.name}: $st")
                        }
                    }.onFailure { if (it is CancellationException) throw it }.getOrNull()
                        ?.takeIf { it.content.trim().length >= 30 }
                }

                // 2. Aşama: Uzman yine boş/hatalı dönerse CEO işi bizzat devralır!
                var takenOverByMaster = false
                if (healed == null && masterTakeover != null) {
                    onProgress("👑 CEO '${slot.title}' dilimini bizzat devralıp tamamlıyor…")
                    BotPoolStore.appendEvent(poolId, "CEO", "assign", "Uzman yanıt veremedi; CEO '${slot.title}' dilimini bizzat devraldı", now = clock())
                    healed = runCatching {
                        masterTakeover(slot, healPrompt) { st ->
                            onProgress("👑 CEO (${slot.title}): $st")
                        }
                    }.onFailure { if (it is CancellationException) throw it }.getOrNull()
                        ?.takeIf { it.content.trim().isNotBlank() }
                    takenOverByMaster = healed != null
                }

                if (healed != null) {
                    val mergedText = if (wasTruncated) {
                        mergeTruncatedContent(slot.content, healed.content)
                    } else {
                        healed.content.trim()
                    }
                    BotPoolStore.updateSlot(
                        poolId,
                        slot.key,
                        BotPool.SLOT_DONE,
                        content = mergedText,
                        model = healed.model,
                        tokensPerSec = healed.tokensPerSec,
                        outputTokens = healed.outputTokens,
                        now = clock(),
                    )
                    val evMsg = if (takenOverByMaster) "✓ CEO '${slot.title}' sorununu bizzat devralıp çözdü"
                    else "✓ CEO denetimiyle '${slot.title}' onarılıp tamamlandı"
                    BotPoolStore.appendEvent(poolId, "CEO", "slot_done", evMsg, now = clock())
                } else {
                    val keepStatus = if (wasTruncated) BotPool.SLOT_DONE else BotPool.SLOT_FAILED
                    BotPoolStore.updateSlot(poolId, slot.key, keepStatus, now = clock())
                    BotPoolStore.appendEvent(poolId, "CEO", "error", "CEO onarım denemesi sonuçsuz kaldı (${slot.title})", now = clock())
                }
            }

            val afterSlots = BotPoolStore.pool(poolId) ?: initial
            val synthText = if (synthesize != null && afterSlots.doneCount > 0) {
                onProgress("👑 CEO ortak havuzu denetleyip birleştiriyor…")
                runCatching { synthesize(afterSlots).trim() }.getOrDefault("")
            } else afterSlots.synthesis

            val finalStatus = if (afterSlots.doneCount > 0) BotPool.STATUS_COMPLETED else BotPool.STATUS_FAILED
            if (synthText.isNotBlank() && synthText != afterSlots.synthesis) {
                BotPoolStore.appendEvent(poolId, "CEO", "synthesis", "Birleşik ortak havuz sentezi hazırlandı", now = clock())
            }
            return BotPoolStore.setStatus(
                poolId = poolId,
                status = finalStatus,
                synthesis = synthText.ifBlank { afterSlots.synthesis },
                now = clock(),
            ) ?: afterSlots
        } catch (ce: CancellationException) {
            BotPoolStore.setStatus(poolId, BotPool.STATUS_IDLE, now = clock())
            throw ce
        }
    }

    internal fun buildWaves(slots: List<PoolSlot>, executionMode: String): List<List<PoolSlot>> {
        if (slots.isEmpty()) return emptyList()
        val mode = executionMode.trim().lowercase()
        if (mode == "parallel") return listOf(slots)
        if (mode == "sequential" || slots.none { it.dependsOn.isNotEmpty() }) {
            // Açık bağımlılık verilmediyse her bot kendinden önceki uzmanların kararlarını görsün diye sıralı dalga kur.
            return slots.map { listOf(it) }
        }
        val remaining = slots.toMutableList()
        val completedKeys = HashSet<String>()
        val knownKeys = slots.mapTo(HashSet()) { it.key }
        val waves = ArrayList<List<PoolSlot>>()
        while (remaining.isNotEmpty()) {
            val ready = remaining.filter { s ->
                s.dependsOn.all { dep -> dep !in knownKeys || dep in completedKeys }
            }
            val wave = if (ready.isNotEmpty()) ready else listOf(remaining.first())
            waves += wave
            remaining.removeAll(wave.toSet())
            wave.forEach { completedKeys += it.key }
        }
        return waves
    }

    private fun buildSlotPrompt(
        pool: BotPool,
        slot: PoolSlot,
        bot: PhoneBot,
        priorContent: String,
        reviseInstruction: String,
    ): String = buildString {
        append(pool.formatBlackboard(excludeSlotKey = slot.key))
        append("\n\n[SENİN UZMANLIK GÖREVİN]\n")
        append("Slot: ").append(slot.title).append(" (").append(slot.key).append(")\n")
        append("Rolün: ").append(bot.name)
        if (bot.role.isNotBlank()) append(" — ").append(bot.role)
        append('\n')
        if (slot.task.isNotBlank()) append("Görev Talimatı: ").append(slot.task).append('\n')
        if (reviseInstruction.isNotBlank()) {
            if (priorContent.isNotBlank()) {
                append("\n[ÖNCEKİ ÇIKTIN (Güncellenecek)]\n").append(priorContent.take(2_200)).append('\n')
            }
            append("\n[KULLANICI REVİZYON EMRİ]\n").append(reviseInstruction.trim()).append('\n')
        }
        append("\nKurallar:\n")
        append("1. Yukarıdaki [ORTAK HAVUZ] içindeki ekip arkadaşlarının isim, karakter, sahne, mimari ve sayısal kararlarını birebir koru; çelişen ad veya varsayım uydurma.\n")
        append("2. Yalnızca kendi uzmanlık dilimini (").append(slot.title).append(") doğrudan uygulanabilir, özlü ama eksiksiz Türkçe Markdown (yaklaşık 500–1100 kelime) olarak tamamla; yarım bırakma.")
    }

    internal fun needsSupervisorHeal(slot: PoolSlot): Boolean {
        val c = slot.content.trim()
        if (slot.status != BotPool.SLOT_DONE) return true
        if (c.isBlank() || c == "(Boş yanıt döndü)" || c.startsWith("Hata:")) return true
        return looksTruncated(c)
    }

    internal fun looksTruncated(content: String): Boolean {
        val c = content.trimEnd()
        if (c.length < 240) return false
        val last = c.last()
        // Doğal bitiş noktalama/biçim karakterleri varsa kesilmemiş say.
        if (last in ".!?:;)]}\"»”`*—…|") return false
        // Kelime ortasında harf ile kesildiyse (ör. "35mm geni", "tonu kesme değ") yarım kalmıştır.
        return last.isLetter()
    }

    private fun buildSupervisorHealPrompt(pool: BotPool, slot: PoolSlot, wasTruncated: Boolean): String = buildString {
        append(pool.formatBlackboard(excludeSlotKey = slot.key, maxCharsPerSlot = 2_000))
        append("\n\n[CEO OTOMATİK ONARIM TALİMATI]\n")
        append("Eksik/Sorunlu Dilim: ").append(slot.title).append(" (").append(slot.key).append(")\n")
        if (slot.task.isNotBlank()) append("Görev: ").append(slot.task).append('\n')
        if (wasTruncated) {
            append("\nÖnceki çıktı kelime ortasında kesildi. Son kısım:\n")
            append("…").append(slot.content.trim().takeLast(600)).append("\n\n")
            append("Düşünme bloğu açmadan, önceki kısmı tekrarlamadan doğrudan kaldığı yerden bu bölümü temiz ve eksiksiz biçimde tamamla.")
        } else {
            append("\nBu uzmanlık dilimi önceki turda boş/hatalı kaldı. Düşünme bloğu açmadan, araç çağırmadan doğrudan [ORTAK HAVUZ] ile %100 uyumlu, özlü ve eksiksiz Türkçe Markdown çıktısını yaz.")
        }
    }

    private fun mergeTruncatedContent(previous: String, continuation: String): String {
        val prev = previous.trimEnd()
        val cont = continuation.trim()
        if (cont.isBlank()) return prev
        // Eğer model baştan bütün bölümü daha eksiksiz yeniden yazdıysa yenisini al.
        if (cont.length > prev.length && cont.startsWith("#")) return cont
        return "$prev\n\n$cont"
    }
}
