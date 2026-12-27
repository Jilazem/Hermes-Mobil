package com.hermes.mobile.data.bots.rules

import android.app.AlarmManager
import android.app.PendingIntent
import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Build
import android.service.notification.StatusBarNotification
import androidx.core.content.ContextCompat
import com.hermes.mobile.data.AgentKillSwitch
import com.hermes.mobile.data.DiagLog
import com.hermes.mobile.data.FeedRepository
import com.hermes.mobile.data.MacroRunner
import com.hermes.mobile.data.MacroStore
import com.hermes.mobile.data.MessageInbox
import com.hermes.mobile.data.SecretStore
import com.hermes.mobile.data.ServerProfileStore
import com.hermes.mobile.data.SettingsStore
import com.hermes.mobile.data.SharedHttp
import com.hermes.mobile.data.VoiceController
import com.hermes.mobile.data.XFeedConfigStore
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.util.concurrent.ConcurrentHashMap
import com.hermes.mobile.data.bots.BotConversation
import com.hermes.mobile.data.bots.BotMessage
import com.hermes.mobile.data.bots.LocalBotEngine
import com.hermes.mobile.data.bots.PhoneBotStore
import com.hermes.mobile.data.bots.PhoneUseWords
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.time.ZoneId

/**
 * Kuralların telefondaki gövdesi: olayları motora taşır, motorun elleri olur. Karar vermez;
 * neyin yapılacağına [RuleGuard] ve [RuleEngine] bakar. Mesaj metni kayda ve DiagLog'a yazılmaz.
 */
object RuleRuntime {
    private const val PREFS = "bot_rules_clock"
    private const val KEY_TICK = "last_tick"
    private const val MAIL_NS = "bot_mail"
    private const val WINDOW_MS = 10 * 60_000L
    const val ACTION_ALARM = "com.hermes.mobile.RULE_ALARM"

    /** Kuralın yazdığı ileti: başkasının sözünden türediği için telefonu kullanan işe bağlam olarak verilmez. */
    const val RULE_MARK = "kural"

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var built: Pair<RuleStore, RuleEngine>? = null
    @Volatile private var retry: Job? = null
    internal val secret = SensitiveText(PhoneUseWords::isClosedApp)
    private val pendingHermesTasks = ConcurrentHashMap<String, String>()

    fun takePendingHermesTask(taskId: String): String? = pendingHermesTasks.remove(taskId)

    /** Kurallar ekranındaki X bağlantısı durum satırı. */
    fun xStatusSummary(context: Context): String = runCatching {
        val cfg = XFeedConfigStore(context).load()
        val parts = buildList {
            if (cfg.handles.isNotEmpty()) add("${cfg.handles.size} @hesap")
            if (cfg.processedHistoryIds.isNotEmpty()) add("${cfg.processedHistoryIds.size} geçmiş kaydı")
            if (cfg.hasToken) add("X API v2")
            if (cfg.rssBridgeBaseUrl.isNotBlank()) add("RSS köprüsü")
        }
        if (parts.isEmpty()) "Bağlı değil — Akış sekmesinden X geçmişi veya @hesap bağla."
        else "Bağlı: ${parts.joinToString(" · ")}"
    }.getOrDefault("Akış sekmesinden X bağlantısı açılabilir.")

    private fun parts(context: Context): Pair<RuleStore, RuleEngine> = synchronized(this) {
        built ?: run {
            val app = context.applicationContext ?: context
            val store = RuleStore(File(app.filesDir, "bot-rules"))
            val engine = RuleEngine(store, Ports(app, store), secret, dayStart = { RuleClock.dayStart(it, ZoneId.systemDefault()) })
            runCatching { engine.recover() }.onFailure { DiagLog.w("kural", "yarım kalan kayıtlar işaretlenemedi") }
            (store to engine).also { built = it }
        }
    }

    fun store(context: Context): RuleStore = parts(context).first

    /** Uygulama süreci başlarken: ana iş parçacığını bekletmez. */
    fun start(context: Context) { guarded("başlangıç") { parts(context); schedule(context) } }

    private fun guarded(what: String, block: suspend () -> Unit): Job = scope.launch {
        try { block() } catch (e: CancellationException) { throw e } catch (e: Exception) { DiagLog.w("kural", "$what: ${e.javaClass.simpleName}") }
    }

    // ── Olaylar ──
    fun onNotification(context: Context, sbn: StatusBarNotification) {
        guarded("bildirim") {
            val (store, engine) = parts(context)
            if (!store.on || store.rules().none { it.runs }) return@guarded
            RuleSources.events(context, sbn, System.currentTimeMillis()).let { l -> l.forEachIndexed { i, e -> engine.onEvent(e, newerWaiting = i < l.lastIndex) } }
            keepRetrying(engine)
            tick(context)
        }
    }

    /** Dinleyici (yeniden) bağlandı: arada gelmiş mesajlar kaçmasın. Saati bilinmeyen eski bildirimler sayılmaz. */
    fun onConnected(context: Context, standing: List<StatusBarNotification>) {
        listenCharge(context)
        guarded("bağlantı") {
            val (store, engine) = parts(context)
            if (!store.on || store.rules().none { it.runs }) return@guarded
            standing.sortedBy { it.postTime }.forEach { sbn ->
                RuleSources.events(context, sbn, System.currentTimeMillis()).filter { it.at > 0 }.let { l -> l.forEachIndexed { i, e -> engine.onEvent(e, newerWaiting = i < l.lastIndex) } }
            }
            keepRetrying(engine)
        }
    }

    fun onCharge(context: Context) {
        guarded("şarj") {
            val (store, engine) = parts(context)
            store.rules().filter { it.runs && it.trigger.kind == TriggerKind.Charge }.forEach { engine.fire(it.id) }
            keepRetrying(engine)
        }
    }

    /** Kullanıcının "Şimdi çalıştır" düğmesi. */
    fun runNow(context: Context, id: String): Job = guarded("elle") { parts(context).second.let { it.fire(id); keepRetrying(it) } }

    /** Saati gelenleri çalıştırır. Damga işten önce yazılır: aynı saat iki kez çalışmaz. */
    suspend fun tick(context: Context) {
        val (store, engine) = parts(context)
        val due = dueNow(context, store) ?: return
        due.forEach { engine.fire(it.id) }
        if (due.isNotEmpty()) keepRetrying(engine)
        schedule(context)
    }

    private fun dueNow(context: Context, store: RuleStore): List<BotRule>? = synchronized(this) {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val now = System.currentTimeMillis()
        val last = prefs.getLong(KEY_TICK, now)
        if (!prefs.edit().putLong(KEY_TICK, now).commit()) return null
        // Saat geri alındıysa eski çalışmalar yeniden sayılmaz.
        if (last > now) emptyList() else RuleClock.due(store.rules(), last, now, ZoneId.systemDefault())
    }

    /** Kart açılmadan hemen önce: geçmişte kalan saat yeni kural için sayılmasın. */
    fun beforeChange(context: Context) {
        val (store, engine) = parts(context)
        val due = dueNow(context, store).orEmpty()
        if (due.isNotEmpty()) guarded("saat") { due.forEach { engine.fire(it.id) }; keepRetrying(engine) }
    }

    /** Kural açıldı, kapandı ya da değişti: saat yeniden kurulur. */
    fun changed(context: Context) { guarded("kurulum") { schedule(context) } }

    private fun keepRetrying(engine: RuleEngine) {
        if (engine.waiting == 0 || retry?.isActive == true) return
        retry = scope.launch { while (engine.waiting > 0) { delay(120_000L); runCatching { engine.retryParked() }.onFailure { if (it is CancellationException) throw it } } }
    }

    private fun schedule(context: Context) {
        val am = context.getSystemService(AlarmManager::class.java) ?: return
        val pi = PendingIntent.getBroadcast(context, 0, Intent(context, RuleAlarmReceiver::class.java).setAction(ACTION_ALARM), PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        val store = store(context)
        val next = if (store.on) RuleClock.next(store.rules(), System.currentTimeMillis(), ZoneId.systemDefault())?.second else null
        if (next == null) { am.cancel(pi); return }
        // Tam saat izni yoksa Android birkaç dakika geciktirebilir; ekranda böyle yazar.
        if (exact(context)) runCatching { am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, next, pi) }.onFailure { am.setWindow(AlarmManager.RTC_WAKEUP, next, WINDOW_MS, pi) }
        else am.setWindow(AlarmManager.RTC_WAKEUP, next, WINDOW_MS, pi)
    }

    fun exact(context: Context): Boolean = Build.VERSION.SDK_INT < 31 || context.getSystemService(AlarmManager::class.java)?.canScheduleExactAlarms() == true

    // ── Mail hesabı ──
    fun mailAddress(context: Context): String = SecretStore.shared(context).getString(MAIL_NS, "adres").orEmpty()

    fun setMail(context: Context, address: String, password: String): Boolean {
        val a = address.trim(); val p = password.replace(" ", "")
        if (!RuleGuard.isEmail(a) || p.isBlank() || p.any { it.isWhitespace() }) return false
        SecretStore.shared(context).run { putString(MAIL_NS, "sifre", p); putString(MAIL_NS, "adres", a) }
        return true
    }

    fun clearMail(context: Context) = SecretStore.shared(context).run { remove(MAIL_NS, "adres"); remove(MAIL_NS, "sifre") }

    private fun account(context: Context): MailAccount? {
        val s = SecretStore.shared(context)
        val a = s.getString(MAIL_NS, "adres").orEmpty(); val p = s.getString(MAIL_NS, "sifre").orEmpty()
        return if (a.isBlank() || p.isBlank()) null else MailAccount(a, p)
    }

    /** Kullanıcının "Kendime deneme maili gönder" düğmesi: yalnız kendi adresine. Hata metni döner, başarıda null. */
    suspend fun tryMail(context: Context): String? = withContext(Dispatchers.IO) {
        val a = account(context) ?: return@withContext "Önce adresi ve uygulama şifresini yaz."
        try { MailSender().send(a, a.address, "Hermes deneme maili", "Bot kurallarının mail gönderimi çalışıyor."); null } catch (e: IOException) { e.message ?: "Mail gönderilemedi" }
    }

    // ── Konuşarak kurma ──
    fun macros(context: Context): Map<String, String> = runCatching { MacroStore(context).rules().associate { it.id to it.name } }.getOrDefault(emptyMap())

    suspend fun draft(context: Context, said: String, id: String): RuleDraft.Result {
        RuleDraft.refusal(said)?.let { return RuleDraft.Result.Refused(it) }
        return try {
            withContext(Dispatchers.IO) {
                configure(context)
                val reply = LocalBotEngine.askLocal("") { RuleDraft.requestBody(it, said) }
                RuleDraft.read(reply, said, id, System.currentTimeMillis(), macros(context))
            }
        } catch (e: IOException) { RuleDraft.Result.Failed(LocalBotEngine.describe(e)) }
    }

    /** Uygulama ekranı açılmadan da yerel uç bilinsin. */
    private fun configure(context: Context) = LocalBotEngine.configure(ServerProfileStore(context).active(), SettingsStore(context).current().localLlmUrl)

    private class Ports(private val app: Context, private val store: RuleStore) : RulePorts {
        override fun stopped(): Boolean = AgentKillSwitch.isTripped

        override suspend fun think(rule: BotRule, step: StepKind, text: String): String {
            PhoneBotStore.init(app)
            val bot = PhoneBotStore.bot(rule.botId)
            configure(app)
            return try {
                LocalBotEngine.askLocal(bot?.localModel.orEmpty()) { RulePrompts.requestBody(it, step, text, bot?.persona.orEmpty()) }
            } catch (e: IOException) { throw ModelDown(LocalBotEngine.describe(e)) }
        }

        override suspend fun read(input: RuleInput): List<Incoming> = when (input) {
            RuleInput.Event -> emptyList()
            RuleInput.Waiting -> RuleSources.waiting(app, secret, store.allowedSenders())
            RuleInput.Calendar -> RuleSources.calendar(app)
            RuleInput.Uyap -> RuleSources.uyap(app)
            RuleInput.Notes -> System.currentTimeMillis().let { now -> store.notes.value.filter { now - it.at < 86_400_000L }.map { Incoming(TriggerKind.Manual, app = "Not", sender = it.title, text = it.text, at = it.at) } }
            RuleInput.XFeed -> RuleSources.xFeed(app, null)
            RuleInput.WebFeed -> emptyList()
        }

        override suspend fun readForRule(rule: BotRule): List<Incoming> = when (rule.input) {
            RuleInput.XFeed -> RuleSources.xFeed(app, rule)
            RuleInput.WebFeed -> RuleSources.webFeed(rule.trigger.sourceUrl, rule.trigger.contains)
            else -> read(rule.input)
        }

        override suspend fun notify(rule: BotRule, title: String, text: String) {
            val chat = if (rule.step == StepKind.None) null else keepInChat(rule, text)
            RuleNotify.result(app, rule, title, text, chat)
        }

        /** Özetler botun sohbetinde de durur: üstüne soru sorulabilir. Gizli içerik buraya zaten gelmez. */
        private fun keepInChat(rule: BotRule, text: String): String? {
            PhoneBotStore.init(app)
            val bot = PhoneBotStore.bot(rule.botId)?.takeIf { !it.usesHermes } ?: return null
            val id = "k-" + rule.id.take(60)
            val now = System.currentTimeMillis()
            val old = PhoneBotStore.conversation(id) ?: BotConversation(id, bot.id, rule.name, now)
            val next = old.copy(updatedAt = now, messages = (old.messages + BotMessage("assistant", text, now, RULE_MARK)).takeLast(60))
            return id.takeIf { PhoneBotStore.putConversation(next, seen = false) }
        }

        override suspend fun speak(text: String) { withContext(Dispatchers.Main) { VoiceController.speakOnce(app, text.take(1500)) } }

        override suspend fun mail(to: String, subject: String, body: String) = withContext(Dispatchers.IO) {
            val a = account(app) ?: run {
                RuleNotify.mailDraft(app, to, subject, body)
                throw HandedOver("Mail taslağını bildirime koydum, göndermek sende")
            }
            MailSender().send(a, to, subject, body)
        }

        override suspend fun replyDraft(rule: BotRule, e: Incoming, text: String) = RuleNotify.replyDraft(app, rule, e, text)
        override suspend fun sendReply(e: Incoming, text: String): Boolean = MessageInbox.replyToKey(app, e.key, e.sender, text)
        override suspend fun note(rule: BotRule, text: String) = store.addNote(BotNote(java.util.UUID.randomUUID().toString(), System.currentTimeMillis(), rule.botId, rule.name, text))
        override suspend fun calendarDraft(rule: BotRule, text: String) = RuleNotify.calendarDraft(app, rule, text)

        override suspend fun macro(id: String): String = withContext(Dispatchers.IO) {
            val m = MacroStore(app).rules().firstOrNull { it.id == id } ?: throw IOException("Makro bulunamadı")
            if (m.actions.any { it.kind == "whatsapp_archive" }) throw IOException("Bu makro senin seçimini ister, kuraldan çalışmaz")
            val out = MacroRunner(app) { stopped() }.execute(id, manual = true)
            if (!out.startsWith("Tamamlandı")) throw IOException(out)
            "Makro çalıştı"
        }

        override suspend fun xPostDraft(rule: BotRule, text: String) {
            val chat = keepInChat(rule, text)
            RuleNotify.xPostDraft(app, rule, text, chat)
        }

        override suspend fun hermesTask(rule: BotRule, text: String) {
            val taskId = java.util.UUID.randomUUID().toString().take(12)
            val instruction = rule.action.text.trim().ifBlank {
                "Bot kuralı (${rule.name}) için aşağıdaki veriyi derinlemesine incele, eyleme dönük Türkçe rapor çıkar:"
            }
            val fullPrompt = if (text.isBlank()) instruction else "$instruction\n\n${RulePrompts.wrap(text)}"
            if (pendingHermesTasks.size > 30) pendingHermesTasks.clear()
            pendingHermesTasks[taskId] = fullPrompt
            keepInChat(rule, "Hermes Mac görevi hazır:\n" + text.take(400))
            RuleNotify.hermesTask(app, rule, taskId, text.ifBlank { instruction }.take(400))
        }

        override suspend fun webhook(url: String, rule: BotRule, text: String) = withContext(Dispatchers.IO) {
            if (!RuleGuard.isHttpsUrl(url)) throw IOException("Geçersiz Webhook adresi (https:// gerekli)")
            val payload = buildJsonObject {
                put("rule", rule.name)
                put("ruleId", rule.id)
                put("botId", rule.botId)
                put("content", text.take(2000)) // Discord/Slack/n8n ortak alan
                put("text", text.take(3000))
                put("at", System.currentTimeMillis())
            }.toString()
            val req = Request.Builder()
                .url(url)
                .header("User-Agent", "HermesMobilBot/9.6")
                .post(payload.toRequestBody("application/json; charset=utf-8".toMediaType()))
                .build()
            SharedHttp.client.newCall(req).execute().use { res ->
                if (!res.isSuccessful) throw IOException("Webhook HTTP ${res.code} döndü")
            }
        }
    }

    /** Şarj olayı: bildirim dinleyicisi yaşadıkça dinlenir, ayrı bir ön plan hizmeti açılmaz. */
    private val chargeReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) { if (intent.action == Intent.ACTION_POWER_CONNECTED) onCharge(context.applicationContext) }
    }
    private var charging = false

    @Synchronized fun listenCharge(context: Context) {
        if (charging) return
        charging = runCatching { ContextCompat.registerReceiver(context.applicationContext, chargeReceiver, IntentFilter(Intent.ACTION_POWER_CONNECTED), ContextCompat.RECEIVER_NOT_EXPORTED) }.isSuccess
    }
}

/** Saat geldi: iş, modelin yanıtını bekleyebilsin diye JobService'e verilir. */
class RuleAlarmReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != RuleRuntime.ACTION_ALARM) return
        val js = context.getSystemService(JobScheduler::class.java) ?: return
        val service = ComponentName(context, RuleJobService::class.java)
        val fast = Build.VERSION.SDK_INT >= 31 &&
            runCatching { js.schedule(JobInfo.Builder(JOB_ID, service).setExpedited(true).build()) }.getOrDefault(JobScheduler.RESULT_FAILURE) == JobScheduler.RESULT_SUCCESS
        if (!fast) js.schedule(JobInfo.Builder(JOB_ID, service).setOverrideDeadline(1_000L).build())
    }

    companion object { const val JOB_ID = 0x48_4B_52 }
}

class RuleJobService : JobService() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var job: Job? = null

    override fun onStartJob(params: JobParameters): Boolean {
        job = scope.launch {
            try { RuleRuntime.tick(applicationContext) } catch (e: CancellationException) { throw e } catch (e: Exception) { DiagLog.w("kural", "saatli kural: ${e.javaClass.simpleName}") }
            jobFinished(params, false)
        }
        return true
    }

    override fun onStopJob(params: JobParameters): Boolean { job?.cancel(); return false }
}
