package com.hermes.mobile.data.bots.rules

import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.Serializable
import java.io.IOException
import java.security.MessageDigest
import java.util.concurrent.ConcurrentLinkedDeque

@Serializable
enum class RunState(val title: String) {
    Running("çalışıyor"), Sending("gönderiliyor"), Done("yapıldı"), Skipped("atlandı"), Failed("olmadı"),
    Waiting("yerel modeli bekliyor"),
    /** Gönderirken kesildi: iki kez gitmesin diye kendiliğinden yinelenmez. */
    Unsure("gitti mi belli değil"),
}

/** Kuralın bir çalışması. Mesajın metni, gönderenin adı ve modelin çıktısı buraya YAZILMAZ. */
@Serializable
data class RuleRun(val id: String, val ruleId: String, val at: Long, val state: RunState, val note: String = "", val action: ActionKind = ActionKind.Notify, val personHash: String = "")

/** Kuralların ve kayıtların deposu; gerçeği dosyada, testte bellekte. */
interface RuleBook {
    /** Bütün kuralları durduran ana anahtar. */
    val on: Boolean
    fun rules(): List<BotRule>
    fun allowedSenders(): Set<String>
    fun runs(since: Long): List<RuleRun>
    fun put(run: RuleRun)
    /** Olay daha önce görüldüyse false; görülmediyse kaydeder ve true döner. */
    fun firstTime(eventId: String, now: Long, keepMs: Long): Boolean
}

/** Kuralın elleri. Kararı bunlar vermez; [RuleEngine] her çağrıdan önce kapıya bakar. */
interface RulePorts {
    /** Yerel model; ulaşılamazsa [ModelDown]. */
    suspend fun think(rule: BotRule, step: StepKind, text: String): String
    suspend fun read(input: RuleInput): List<Incoming>
    /** Kuralın kendi hedefi/süzgeciyle (X @hesap, Web/RSS URL vb.) okuma. */
    suspend fun readForRule(rule: BotRule): List<Incoming> = read(rule.input)
    suspend fun notify(rule: BotRule, title: String, text: String)
    suspend fun speak(text: String)
    suspend fun mail(to: String, subject: String, body: String)
    suspend fun replyDraft(rule: BotRule, e: Incoming, text: String)
    suspend fun sendReply(e: Incoming, text: String): Boolean
    suspend fun note(rule: BotRule, text: String)
    suspend fun calendarDraft(rule: BotRule, text: String)
    suspend fun macro(id: String): String
    suspend fun xPostDraft(rule: BotRule, text: String) {}
    suspend fun hermesTask(rule: BotRule, text: String) {}
    suspend fun webhook(url: String, rule: BotRule, text: String) {}
    /** Acil durdurma ya da kullanıcı durdurması. */
    fun stopped(): Boolean
}

class ModelDown(message: String) : IOException(message)

/** İş kullanıcının eline hazır bırakıldı (mail taslağı gibi): hata değildir, gönderilmiş de sayılmaz. */
class HandedOver(message: String) : IOException(message)

class RuleEngine(
    private val book: RuleBook,
    private val ports: RulePorts,
    private val secret: SensitiveText,
    private val clock: () -> Long = System::currentTimeMillis,
    private val dayStart: (Long) -> Long,
    private val newId: () -> String = { java.util.UUID.randomUUID().toString() },
) {
    private data class Parked(val ruleId: String, val runId: String, val e: Incoming?, val until: Long)

    /** Model kapalıyken bekleyenler. Yalnız bellekte: mesaj metni diske yazılmaz. */
    private val parked = ConcurrentLinkedDeque<Parked>()

    private val live: Boolean get() = book.on && !ports.stopped()

    /** Uygulama açılırken: yarım kalan işler açıkça işaretlenir, gönderim yinelenmez. */
    fun recover() {
        book.runs(0L).forEach {
            when (it.state) {
                RunState.Sending -> book.put(it.copy(state = RunState.Unsure, note = "Gönderirken kesildi, yinelemedim"))
                RunState.Running, RunState.Waiting -> book.put(it.copy(state = RunState.Failed, note = "Yarım kaldı"))
                else -> Unit
            }
        }
    }

    /** Telefona gelen olay. Gizli içerik burada düşer ve hiçbir yere yazılmaz. */
    suspend fun onEvent(e: Incoming, newerWaiting: Boolean = false): Int {
        if (!live) return 0
        if (e.kind.carriesText && (e.text.isBlank() || secret.check(e, book.allowedSenders()) != null)) return 0
        val hits = book.rules().filter { it.runs && (e.at <= 0 || e.at >= it.openedAt) && RuleMatcher.matches(it.trigger, e) }
        if (hits.isEmpty()) return 0
        // Bildirimler aynı mesajla yeniden yayınlanır; saati bilinmeyen aynı metin 10 dakika içinde bir kez sayılır.
        if (e.kind.carriesText && !book.firstTime(eventId(e), clock(), if (e.at > 0) DAY else 10 * 60_000L)) return 0
        // Aynı sohbette daha yenisi varsa yanıt yalnız ona hazırlanır.
        hits.filterNot { newerWaiting && (it.action.kind == ActionKind.ReplyDraft || it.action.kind == ActionKind.FixedReply) }.forEach { run(it.id, e) }
        return hits.size
    }

    /** Saat, şarj ya da kullanıcının "Şimdi çalıştır" düğmesi. */
    suspend fun fire(ruleId: String) = run(ruleId, null)

    suspend fun retryParked() {
        val now = clock()
        repeat(parked.size) {
            val p = parked.pollFirst() ?: return
            if (p.until < now) finish(p.runId, p.ruleId, RunState.Failed, "Yerel modele ulaşılamadı") else run(p.ruleId, p.e, p.runId, p.until)
        }
    }

    val waiting: Int get() = parked.size

    private fun eventId(e: Incoming) = hash("${e.kind}|${e.pkg}|${e.sender}|${e.text}|${e.at}")

    private fun usage(r: BotRule, e: Incoming?, now: Long, self: String): RuleGuard.Usage {
        val day = dayStart(now)
        val all = book.runs(minOf(day, now - DAY)).filter { it.id != self }
        val acted = all.filter { it.state == RunState.Done || it.state == RunState.Sending || it.state == RunState.Unsure }
        val person = e?.let { hash("k|" + RuleText.fold(it.sender)) }
        return RuleGuard.Usage(
            lastRunAt = acted.filter { it.ruleId == r.id }.maxOfOrNull { it.at } ?: 0L,
            runsLastHour = all.count { it.ruleId == r.id && it.state != RunState.Skipped && now - it.at < 3_600_000L },
            mailsToday = acted.count { it.action == ActionKind.Mail && it.at >= day },
            fixedToday = acted.count { it.action == ActionKind.FixedReply && it.at >= day },
            lastFixedToPersonAt = acted.filter { it.action == ActionKind.FixedReply && it.personHash == person }.maxOfOrNull { it.at } ?: 0L,
            webhooksToday = acted.count { it.action == ActionKind.Webhook && it.at >= day },
        )
    }

    private fun finish(runId: String, ruleId: String, s: RunState, note: String, a: ActionKind = ActionKind.Notify, person: String = "", at: Long = clock()) =
        book.put(RuleRun(runId, ruleId, at, s, note.take(160), a, person))

    /** Sıra: iki olay aynı anda gelirse günlük ve kişi başı sınırlar birlikte aşılmasın. */
    private val turn = Mutex()

    private suspend fun run(ruleId: String, e: Incoming?, runId: String = newId(), until: Long = clock() + PARK_MS) =
        turn.withLock { runLocked(ruleId, e, runId, until) }

    private suspend fun runLocked(ruleId: String, e: Incoming?, runId: String, until: Long) {
        val at = clock()
        val r = book.rules().firstOrNull { it.id == ruleId } ?: return
        val a = r.action.kind
        val person = if (a == ActionKind.FixedReply && e != null) hash("k|" + RuleText.fold(e.sender)) else ""
        fun end(s: RunState, note: String) = finish(runId, r.id, s, note, a, person, at)
        if (!live) return end(RunState.Skipped, "Kurallar durduruldu")
        (RuleGuard.mayAct(r, e, usage(r, e, at, runId), at) as? RuleGuard.Decision.Skip)?.let { return end(RunState.Skipped, it.why) }
        end(RunState.Running, "")
        try {
            val items = when {
                e != null && r.input == RuleInput.Event -> listOf(e)
                r.input == RuleInput.Event -> emptyList()
                else -> ports.readForRule(r).filter { secret.check(it, book.allowedSenders()) == null }
                    .filter { r.input != RuleInput.Waiting || RuleMatcher.matches(r.trigger.copy(kind = it.kind, app = r.trigger.app), it) }
            }
            if (r.input != RuleInput.Event && items.isEmpty()) return end(RunState.Done, "Okunacak bir şey yoktu")
            val source = items.joinToString("\n\n") { i -> listOf(i.app, i.sender).filter(String::isNotBlank).joinToString(" · ").let { h -> if (h.isBlank()) i.text else "$h\n${i.text}" } }
            val text = when {
                a == ActionKind.FixedReply && r.step == StepKind.None -> ""
                r.step == StepKind.None || source.isBlank() -> source
                else -> ports.think(r, r.step, source).trim().ifBlank { throw IOException("Model boş yanıt verdi") }.take(RulePrompts.MAX_OUT)
            }
            // Düşünürken kural durdurulmuş, silinmiş ya da değişmiş olabilir: eylem taze kayda göre yapılır.
            val fresh = book.rules().firstOrNull { it.id == ruleId }
            if (!live || fresh == null || fresh.fingerprint() != r.fingerprint()) return end(RunState.Skipped, "Çalışırken durduruldu")
            (RuleGuard.mayAct(fresh, e, usage(r, e, clock(), runId), clock()) as? RuleGuard.Decision.Skip)?.let { return end(RunState.Skipped, it.why) }
            if (a.leavesPhone && secret.check("", text) .let { it != null && it.canAllow.not() }) return end(RunState.Skipped, "Çıktıda gizli içerik vardı, göndermedim")

            val note = when (a) {
                ActionKind.Notify -> { ports.notify(r, r.name, text.ifBlank { r.trigger.kind.title }); "Bildirdi" }
                ActionKind.Speak -> { ports.speak(text); "Sesli okudu" }
                ActionKind.Note -> { ports.note(r, text); "Nota ekledi" }
                ActionKind.CalendarDraft -> { ports.calendarDraft(r, text); "Takvim kaydını hazırladı" }
                ActionKind.Macro -> ports.macro(r.action.macroId)
                ActionKind.XPostDraft -> { ports.xPostDraft(r, text); "X paylaşım taslağını hazırladı" }
                ActionKind.HermesTask -> { ports.hermesTask(r, text.ifBlank { r.action.text }); "Hermes Mac görevini hazırladı" }
                ActionKind.Webhook -> { end(RunState.Sending, ""); ports.webhook(r.action.to, r, text); "Webhook gitti" }
                ActionKind.ReplyDraft -> { ports.replyDraft(r, requireNotNull(e), RulePrompts.cleanReply(text)); "Yanıtı hazırladı, göndermen bekleniyor" }
                ActionKind.Mail -> { end(RunState.Sending, ""); ports.mail(r.action.to, subject(r, e), text); "Mail gitti" }
                ActionKind.FixedReply -> {
                    val out = RuleGuard.fixedReplyText(r, RulePrompts.cleanReply(text)) ?: return end(RunState.Skipped, "Gidecek metin yok")
                    end(RunState.Sending, "")
                    if (!ports.sendReply(requireNotNull(e), out)) return end(RunState.Failed, "Yanıt gönderilemedi")
                    "Yanıt gitti"
                }
            }
            end(RunState.Done, note)
        } catch (x: kotlin.coroutines.cancellation.CancellationException) {
            end(if (sending(runId)) RunState.Unsure else RunState.Skipped, "Durduruldu"); throw x
        } catch (x: ModelDown) {
            if (clock() >= until || parked.size >= MAX_PARKED) return end(RunState.Failed, "Yerel modele ulaşılamadı")
            parked.addLast(Parked(r.id, runId, e, until))
            end(RunState.Waiting, "Yerel model hazır olunca sürecek")
        } catch (x: HandedOver) {
            finish(runId, r.id, RunState.Done, x.message.orEmpty(), ActionKind.Notify, "", at)
        } catch (x: MailSender.Rejected) {
            end(RunState.Failed, x.message ?: "Mail gitmedi")
        } catch (x: Exception) {
            // Gönderim başladıysa sonucu bilinmez; aynı mail ikinci kez gönderilmez.
            if (sending(runId)) end(RunState.Unsure, "Gönderirken bağlantı koptu, yinelemedim") else end(RunState.Failed, (x as? IOException)?.message ?: "Beklenmeyen hata: ${x.javaClass.simpleName}")
        }
    }

    private fun sending(runId: String) = book.runs(0L).firstOrNull { it.id == runId }?.state == RunState.Sending

    /** Konu satırı yalnız kural adını ve uygulamayı taşır; kilit ekranında mesaj görünmesin. */
    private fun subject(r: BotRule, e: Incoming?): String = listOf(r.name, e?.app.orEmpty()).filter(String::isNotBlank).joinToString(" · ").take(120)

    companion object {
        private const val DAY = 24 * 3_600_000L
        const val PARK_MS = 30 * 60_000L
        const val MAX_PARKED = 50
        internal fun hash(s: String): String = MessageDigest.getInstance("SHA-256").digest(s.toByteArray()).take(12).joinToString("") { "%02x".format(it) }
    }
}
