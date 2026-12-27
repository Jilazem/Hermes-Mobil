package com.hermes.mobile.data.bots.rules

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.KSerializer
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.nio.file.StandardCopyOption

@Serializable
data class RuleShelf(val on: Boolean = true, val rules: List<BotRule> = emptyList(), val allowedSenders: Set<String> = emptySet(), val version: Int = 1)

@Serializable
data class RuleJournal(val runs: List<RuleRun> = emptyList(), val seen: Map<String, Long> = emptyMap())

@Serializable
data class BotNote(val id: String, val at: Long, val botId: String = "", val title: String = "", val text: String)

@Serializable
private data class NoteShelf(val notes: List<BotNote> = emptyList())

/**
 * Kurallar, çalışma kaydı ve bot notları: telefonda, uygulamanın kendi klasöründe.
 * Kayıtlarda mesaj metni, gönderen adı ve model çıktısı yoktur; notlar kullanıcının istediği metindir.
 */
class RuleStore(private val dir: File, private val clock: () -> Long = System::currentTimeMillis) : RuleBook {
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true; coerceInputValues = false }
    private val lock = Any()
    private val shelfFile = File(dir, "kurallar.json")
    private val journalFile = File(dir, "kayit.json")
    private val notesFile = File(dir, "notlar.json")

    /** Okunamayan dosya silinmez, adı değişir; ekranda söylenir. */
    @Volatile var damaged: Boolean = false; private set

    private val _shelf = MutableStateFlow(load(shelfFile, RuleShelf.serializer()) ?: RuleShelf(on = !damaged))
    private val _journal = MutableStateFlow(load(journalFile, RuleJournal.serializer()) ?: RuleJournal())
    private val _notes = MutableStateFlow(load(notesFile, NoteShelf.serializer())?.notes.orEmpty())
    val shelf: StateFlow<RuleShelf> = _shelf.asStateFlow()
    val journal: StateFlow<RuleJournal> = _journal.asStateFlow()
    val notes: StateFlow<List<BotNote>> = _notes.asStateFlow()

    // ── RuleBook ──
    override val on: Boolean get() = _shelf.value.on
    override fun rules(): List<BotRule> = _shelf.value.rules
    override fun allowedSenders(): Set<String> = _shelf.value.allowedSenders
    override fun runs(since: Long): List<RuleRun> = _journal.value.runs.filter { it.at >= since }

    override fun put(run: RuleRun) = synchronized(lock) {
        val old = _journal.value
        val at = old.runs.indexOfFirst { it.id == run.id }
        val list = if (at >= 0) old.runs.toMutableList().also { it[at] = run } else old.runs + run
        // Sınırlar son bir güne bakar: o günün kayıtları sayı dolsa da düşmez.
        val now = clock()
        val kept = list.filterIndexed { i, r -> now - r.at < DAY || (i >= list.size - MAX_RUNS && now - r.at < KEEP_MS) }
        saveJournal(old.copy(runs = kept))
    }

    override fun firstTime(eventId: String, now: Long, keepMs: Long): Boolean = synchronized(lock) {
        val old = _journal.value
        val live = old.seen.filterValues { it > now }
        if (eventId in live) return false
        saveJournal(old.copy(seen = live + (eventId to now + keepMs)))
        true
    }

    // ── Kullanıcının ekranından ──
    fun setOn(value: Boolean) = editShelf { it.copy(on = value) }

    /** Yeni kural ya da düzenleme. İçerik değiştiyse onay düşer; yeniden kart ister. */
    fun save(rule: BotRule): Boolean = synchronized(lock) {
        val old = _shelf.value.rules.firstOrNull { it.id == rule.id }
        if (old == null && _shelf.value.rules.size >= RuleGuard.MAX_RULES) return false
        val next = if (old == null) rule.copy(enabled = false, approved = "") else RuleGuard.edited(old, rule)
        editShelf { s -> s.copy(rules = if (old == null) s.rules + next else s.rules.map { if (it.id == rule.id) next else it }) }
    }

    /**
     * Kartın "Aç" düğmesi. [shown] ekranda gösterilen kuralın izidir: kart açıkken kural değiştiyse
     * görülmemiş içerik onaylanmaz.
     */
    fun approve(id: String, shown: String): Boolean = synchronized(lock) {
        val r = _shelf.value.rules.firstOrNull { it.id == id } ?: return false
        if (r.fingerprint() != shown || RuleGuard.problems(r).isNotEmpty()) return false
        editShelf { s -> s.copy(rules = s.rules.map { if (it.id == id) it.approve().copy(openedAt = clock()) else it }) }
    }

    fun pause(id: String) = editShelf { s -> s.copy(rules = s.rules.map { if (it.id == id) it.copy(enabled = false) else it }) }
    fun remove(id: String) = editShelf { s -> s.copy(rules = s.rules.filterNot { it.id == id }) }
    fun allowSender(name: String, allow: Boolean) = editShelf { s -> s.copy(allowedSenders = RuleText.fold(name).let { if (allow) s.allowedSenders + it else s.allowedSenders - it }) }

    fun addNote(note: BotNote) = synchronized(lock) { saveNotes((_notes.value + note.copy(text = note.text.take(MAX_NOTE))).takeLast(MAX_NOTES)) }
    fun removeNote(id: String) = synchronized(lock) { saveNotes(_notes.value.filterNot { it.id == id }) }

    // ── Dosya ──
    private fun editShelf(change: (RuleShelf) -> RuleShelf): Boolean = synchronized(lock) {
        val next = change(_shelf.value)
        // Durdurma diske yazılamasa da bellekte geçerli olsun; açma ise yazılamadıysa geçerli sayılmaz.
        val saved = write(shelfFile, RuleShelf.serializer(), next)
        val tightens = !next.on || next.rules.count { it.runs } < _shelf.value.rules.count { it.runs }
        if (saved || tightens) _shelf.value = next
        saved
    }

    /** Kayıt yazılamazsa eylem yapılmaz: iki kez gönderme ve sınır aşma korumaları bu kayda dayanır. */
    private fun saveJournal(next: RuleJournal) {
        if (!write(journalFile, RuleJournal.serializer(), next)) throw IOException("Kayıt telefona yazılamadı")
        _journal.value = next
    }

    private fun saveNotes(next: List<BotNote>) {
        if (!write(notesFile, NoteShelf.serializer(), NoteShelf(next))) throw IOException("Not telefona yazılamadı")
        _notes.value = next
    }

    private fun <T> load(f: File, s: KSerializer<T>): T? {
        if (!f.exists()) return null
        return runCatching { json.decodeFromString(s, f.readText()) }.getOrElse {
            damaged = true
            runCatching { f.renameTo(File(dir, f.name + ".bozuk-" + clock())) }
            null
        }
    }

    private fun <T> write(f: File, s: KSerializer<T>, v: T): Boolean = runCatching {
        dir.mkdirs()
        val tmp = File(dir, f.name + ".tmp")
        tmp.outputStream().use { o -> o.write(json.encodeToString(s, v).toByteArray()); o.fd.sync() }
        runCatching {
            Files.move(tmp.toPath(), f.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
        }.getOrElse {
            Thread.sleep(5)
            Files.move(tmp.toPath(), f.toPath(), StandardCopyOption.REPLACE_EXISTING)
        }
    }.isSuccess

    companion object {
        private const val DAY = 24 * 3_600_000L
        const val KEEP_MS = 14 * DAY
        const val MAX_RUNS = 400
        const val MAX_NOTES = 1000
        const val MAX_NOTE = 8000
    }
}
