package com.hermes.mobile.data.bots.rules

/** Kuralın kurulup çalışabileceğine kod karar verir; modelin sözü yetmez. */
object RuleGuard {
    const val MAX_RULES = 100
    const val FIXED_GAP_MS = 4 * 60 * 60_000L
    const val FIXED_PER_DAY = 20
    const val MAIL_PER_DAY = 100
    const val WEBHOOK_PER_DAY = 100
    const val RUNS_PER_HOUR = 60
    const val REPLY_MARK = "Asistan yanıtı: "

    /** Bu sürümde olayı gerçekten dinlenen tetikleyiciler; ötekilerle kural açılmaz. */
    val READY: Set<TriggerKind> = setOf(TriggerKind.Sms, TriggerKind.Chat, TriggerKind.Message, TriggerKind.Notification, TriggerKind.Time, TriggerKind.Charge, TriggerKind.Manual)

    private val EMAIL = Regex("^[A-Za-z0-9._%+-]{1,64}@[A-Za-z0-9-]+(\\.[A-Za-z0-9-]+)*\\.[A-Za-z]{2,24}$")
    private val TIME = Regex("^([01]\\d|2[0-3]):[0-5]\\d$")

    fun isEmail(s: String): Boolean = s.length <= 254 && EMAIL.matches(s) && !s.contains("..")
    fun isTime(s: String): Boolean = TIME.matches(s)

    /** Güvenli HTTPS adres kontrolü (Web/RSS/GitHub ve Webhook hedefleri için). */
    fun isHttpsUrl(s: String): Boolean {
        val u = s.trim()
        if (u.length !in 12..500 || u.any { it.isWhitespace() || it.code < 32 }) return false
        val uri = runCatching { java.net.URI(u) }.getOrNull() ?: return false
        val scheme = uri.scheme?.lowercase().orEmpty()
        val host = uri.host?.lowercase().orEmpty()
        if (scheme != "https" || host.isBlank() || !host.contains('.')) return false
        if (host == "localhost" || host.startsWith("127.") || host.startsWith("169.254.") || host == "0.0.0.0") return false
        return true
    }

    /** Kuralın açılmasını engelleyenler, kullanıcı dilinde. Boşsa kart açılabilir. */
    fun problems(r: BotRule): List<String> = buildList {
        val t = r.trigger; val a = r.action
        if (r.name.isBlank() || r.name.length > 80) add("Kurala kısa bir ad ver.")
        if (t.kind !in READY) add(if (t.kind == TriggerKind.Place) "Yere varınca çalışan kurallar henüz yok, sonraki sürümde gelecek." else "Mail kutusunu okuyan kurallar henüz yok. Şimdilik Gmail bildirimi gelince çalışan bir kural kurabilirsin.")
        if (t.contains.size > 12 || t.contains.any { it.length > 60 }) add("En çok 12 kısa sözcük yazılabilir.")
        if (t.kind == TriggerKind.Time && !isTime(t.time)) add("Saat kaçta çalışsın?")
        if (t.days.any { it !in 1..7 }) add("Gün seçimi anlaşılmadı.")
        if (t.kind == TriggerKind.Place && t.place.isBlank()) add("Hangi yere varınca?")
        if (t.kind.carriesText && r.input != RuleInput.Event) add("Bu kural yalnız gelen metni okuyabilir.")
        if (!t.kind.carriesText && r.input == RuleInput.Event && r.action.kind != ActionKind.Macro && r.action.kind != ActionKind.Notify && r.action.kind != ActionKind.HermesTask) add("Bu kural neyi okusun: mesajlar, X akışı, web/RSS, takvim, UYAP görevleri ya da notlar?")
        if (r.input == RuleInput.WebFeed && !isHttpsUrl(t.sourceUrl)) add("Hangi web, RSS ya da GitHub adresi (https://…)?")
        if (r.cooldownSec !in 0..86_400) add("Bekleme süresi en çok bir gün olabilir.")
        when (a.kind) {
            ActionKind.Mail -> if (!isEmail(a.to)) add("Hangi mail adresine gitsin?")
            ActionKind.Webhook -> if (!isHttpsUrl(a.to)) add("Hangi Webhook adresine (https://…) gitsin?")
            ActionKind.ReplyDraft -> if (!t.kind.isMessage) add("Yanıt yalnız gelen mesaja hazırlanabilir.")
            ActionKind.FixedReply -> {
                if (!t.kind.isMessage) add("Yanıt yalnız gelen mesaja verilebilir.")
                else if (t.kind != TriggerKind.Sms && t.app.isBlank()) add("Hangi uygulamadan yazınca: WhatsApp, SMS ya da başka biri?")
                if (t.sender.isBlank() || SenderGroups.of(t.sender) != null) add("Sormadan yanıt için tek bir kişi seç.")
                if (r.step == StepKind.None && a.text.isBlank()) add("Gidecek metni yaz.")
                if (a.text.length > 500) add("Yanıt en çok 500 karakter olabilir.")
                if (r.step != StepKind.None && r.step != StepKind.Reply) add("Sormadan yanıt ya senin metnin ya da işaretli asistan yanıtı olabilir.")
            }
            ActionKind.Macro -> if (a.macroId.isBlank()) add("Hangi makro çalışsın?")
            else -> Unit
        }
        if (a.kind != ActionKind.Mail && a.kind != ActionKind.Webhook && a.to.isNotBlank()) add("Bu eylemde alıcı olmaz.")
        if (r.step == StepKind.Reply && a.kind != ActionKind.ReplyDraft && a.kind != ActionKind.FixedReply) add("Yanıt taslağı yalnız yanıt eylemiyle kullanılır.")
        if (a.kind == ActionKind.ReplyDraft && r.step != StepKind.Reply) add("Yanıtı bot yazsın mı? Bot adımını \"yanıt taslağı\" yap.")
    }

    /** Kartta uyarı olarak görünür, açmayı engellemez. */
    fun warnings(r: BotRule): List<String> = buildList {
        val t = r.trigger
        if (r.action.kind == ActionKind.Mail && t.kind.carriesText && t.sender.isBlank() && t.contains.isEmpty()) add("Bu kural gelen her ${if (t.kind == TriggerKind.Sms) "SMS'i" else "metni"} maile gönderir. Gizli içerik yine gitmez.")
        if (r.action.kind == ActionKind.Webhook) add("Çıktı verdiğin Webhook adresine JSON olarak gider. Gizli içerik yine gönderilmez.")
        if (r.action.kind == ActionKind.FixedReply) add("Bu kişiye sana sormadan yanıt gider. WhatsApp otomatik mesajı kısıtlayabilir.")
        if (r.action.kind == ActionKind.ReplyDraft && t.sender.isBlank()) add("Kişi seçmezsen gelen her mesaja yanıt taslağı hazırlanır.")
        if (t.kind == TriggerKind.Chat || t.kind == TriggerKind.Message) add("Sessize aldığın sohbetler bu kuralı başlatmaz.")
    }

    /** Kural kaydı değiştirilirken: içerik değiştiyse onay düşer. */
    fun edited(old: BotRule, new: BotRule): BotRule = if (new.fingerprint() == old.approved) new.copy(approved = old.approved) else new.copy(enabled = false, approved = "")

    sealed interface Decision {
        data object Go : Decision
        data class Skip(val why: String) : Decision
    }

    data class Usage(val lastRunAt: Long = 0L, val runsLastHour: Int = 0, val mailsToday: Int = 0, val fixedToday: Int = 0, val lastFixedToPersonAt: Long = 0L, val webhooksToday: Int = 0)

    /** Eylemden hemen önceki son bakış. */
    fun mayAct(r: BotRule, e: Incoming?, u: Usage, now: Long): Decision {
        if (!r.runs) return Decision.Skip("Kural kapalı ya da onaysız")
        problems(r).firstOrNull()?.let { return Decision.Skip(it) }
        if (r.cooldownSec > 0 && u.lastRunAt > 0 && now - u.lastRunAt < r.cooldownSec * 1000L) return Decision.Skip("Bekleme süresi dolmadı")
        if (u.runsLastHour >= RUNS_PER_HOUR) return Decision.Skip("Bu kural bir saatte $RUNS_PER_HOUR kez çalıştı, durdurdum")
        when (r.action.kind) {
            ActionKind.Mail -> if (u.mailsToday >= MAIL_PER_DAY) return Decision.Skip("Günlük $MAIL_PER_DAY mail sınırı doldu")
            ActionKind.Webhook -> if (u.webhooksToday >= WEBHOOK_PER_DAY) return Decision.Skip("Günlük $WEBHOOK_PER_DAY webhook sınırı doldu")
            ActionKind.FixedReply -> {
                e ?: return Decision.Skip("Yanıtlanacak mesaj yok")
                if (e.isGroup) return Decision.Skip("Gruplara sormadan yanıt verilmez")
                if (!RuleMatcher.exactPerson(r.trigger.sender, e.sender)) return Decision.Skip("Ad birebir tutmadı, yanıt verilmedi")
                if (!e.canReply) return Decision.Skip("Bu mesajın yanıt düğmesi yok")
                if (u.fixedToday >= FIXED_PER_DAY) return Decision.Skip("Günlük $FIXED_PER_DAY yanıt sınırı doldu")
                if (u.lastFixedToPersonAt > 0 && now - u.lastFixedToPersonAt < FIXED_GAP_MS) return Decision.Skip("Bu kişiye son 4 saatte yanıt verildi")
            }
            else -> Unit
        }
        return Decision.Go
    }

    /** Sormadan giden metin: kullanıcının kendi sözü ya da asistandan geldiği açıkça yazan yanıt. */
    fun fixedReplyText(r: BotRule, modelText: String): String? = when {
        r.action.kind != ActionKind.FixedReply -> null
        r.step == StepKind.None -> r.action.text.trim().ifBlank { null }
        else -> modelText.trim().take(600).ifBlank { null }?.let { REPLY_MARK + it.removePrefix(REPLY_MARK) }
    }
}
