package com.hermes.mobile.data

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.Manifest
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat

/**
 * Uygulama ön planda değilken gelen ajan yanıtlarını bildirime çevirir —
 * Telegram'daki "mesaj geldi" hissinin karşılığı.
 *
 * Sınır: bildirim ancak süreç yaşarken atılabilir. Android süreci arka planda
 * öldürürse WS de ölür; kalıcı push için FCM ya da sürekli ön plan servisi
 * gerekirdi, ikisi de bu aşamada istenmedi (pil + karmaşıklık). Pratikte
 * "uygulamadan çıktım, cevap gelince haber ver" senaryosunu karşılıyor.
 */
object Notifier {

    /** Ajanın kendi haberleri — yanıt bildiriminden ayrı kimlik. */
    private const val AGENT_MSG_ID = 4814

    private const val CHANNEL_REPLIES = "hermes_replies"
    private const val CHANNEL_APPROVALS = "hermes_approvals"

    /**
     * V5-3: oturum başına konuşma bildirimi kimliği. Sabit kimlik, aynı
     * oturumun yanıtlarının araç ekranında TEK konuşma olarak birikmesini
     * sağlar; her yanıt için yeni bildirim açmak geçmişi kaybettiriyordu.
     */
    private const val CONVERSATION_ID = 4871

    /** Oturum başına son mesajlar (bellek içi; süreç ölünce sıfırlanır). */
    private val conversations =
        java.util.Collections.synchronizedMap(HashMap<String, MutableList<Pair<String, Long>>>())

    /** Konuşma geçmişine mesaj ekler ve güncel listeyi döndürür (en çok 12). */
    private fun rememberMessage(profileId: String, key: String, text: String): List<Pair<String, Long>> =
        synchronized(conversations) {
            val list = conversations.getOrPut("$profileId/$key") { mutableListOf() }
            list.add(text to System.currentTimeMillis())
            while (list.size > 12) list.removeAt(0)
            list.toList()
        }

    /**
     * Uygulama görünür mü? `MainActivity.onStart/onStop` günceller.
     * Görünürken bildirim atılmaz — kullanıcı yanıtı zaten ekranda görüyor.
     */
    @Volatile
    var appVisible: Boolean = false
    @Volatile var visibleSession: Pair<String, String?>? = null

    /**
     * V5-2: sessize alınan bildirim türleri ([NoticeKind]).
     *
     * [MainActivity] ayarlardan günceller. Sessiz tür kutuya YİNE yazar
     * (kayıp olmasın) ama durum çubuğuna düşmez.
     */
    @Volatile
    var mutedKinds: Set<String> = emptySet()

    private fun channel(context: Context): NotificationManager {
        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        nm.createNotificationChannel(
            NotificationChannel(
                CHANNEL_REPLIES,
                "Ajan yanıtları",
                NotificationManager.IMPORTANCE_DEFAULT,
            ).apply { description = "Uygulama kapalıyken gelen Hermes yanıtları" }
        )
        return nm
    }

    // ── JARVIS-2 (tur24): kalıcı "Jarvis dinliyor" ───────────────────

    private const val JARVIS_LISTEN_ID = 4815
    private const val CHANNEL_JARVIS = "hermes_jarvis"

    private fun canPostNotifications(context: Context): Boolean =
        android.os.Build.VERSION.SDK_INT < 33 ||
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED

    private fun replyServicePendingIntent(context: Context, intent: Intent): PendingIntent {
        val flags = PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE
        return PendingIntent.getForegroundService(context, 0, intent, flags)
    }

    /**
     * Döngü açıkken kalıcı bildirim — mikrofonun açık OLDUĞUNU kullanıcı
     * her zaman bilsin (görev maddesi 4; arka plan kaydı yok, döngü yalnız
     * ekran açıkken koşar ama durum çubuğu dürüstlük gereği bildirir).
     */
    fun jarvisListening(context: Context, on: Boolean) {
        val nm = channel(context)
        if (!on) {
            nm.cancel(JARVIS_LISTEN_ID)
            return
        }
        if (!canPostNotifications(context)) return
        nm.createNotificationChannel(
            NotificationChannel(
                CHANNEL_JARVIS,
                "Jarvis döngüsü",
                NotificationManager.IMPORTANCE_LOW,
            ).apply { description = "Sürekli sesli sohbet döngüsü açıkken kalır" }
        )
        val n = NotificationCompat.Builder(context, CHANNEL_JARVIS)
            .setSmallIcon(com.hermes.mobile.R.drawable.ic_stat_hermes)
            .setContentTitle("Jarvis dinliyor")
            .setContentText("Sürekli sesli sohbet açık — kapatmak için uygulamayı aç")
            .setOngoing(true)
            .build()
        runCatching { nm.notify(JARVIS_LISTEN_ID, n) }
    }

    /**
     * Ajanın kendiliğinden gönderdiği bildirim.
     *
     * [agentReply]'den ayrı: o, kullanıcının sorduğu bir şeyin cevabı ve
     * uygulama önplandayken gizleniyor. Bu ise ajanın kendi başlattığı bir
     * haber ("yedekleme bitti", "toplantıya 10 dakika") — kullanıcı
     * uygulamaya bakıyor olsa bile görünmesi gerekiyor, çünkü sohbette
     * karşılığı olan bir mesaj yok.
     *
     * V5-2: [kind] bildirimi cron/sistem/ajan diye sınıflandırır ve [mutedKinds]
     * içindeyse kutuya yazıp durum çubuğunu atlar. [id] verilirse aynı olayın
     * tekrarı kutuya ikinci kez girmez (deterministik kimlik).
     */
    fun agentMessage(
        context: Context,
        title: String,
        text: String,
        kind: String = NoticeKind.AGENT,
        sessionId: String? = null,
        profileId: String? = null,
        id: String? = null,
    ) {
        val profile = profileId ?: ServerProfileStore(context).activeId().orEmpty()
        if (text.isNotBlank()) ActivityInbox.get(context).add(
            ActivityNotice(
                id = id ?: java.util.UUID.randomUUID().toString(),
                profileId = profile,
                sessionId = sessionId,
                title = title,
                text = text.take(4_000),
                kind = kind,
            ),
        )
        if (kind in mutedKinds) return
        if (!canPostNotifications(context)) return
        // Sohbeti belli olan haber o sohbeti açar ve başka sohbetin bildirimini silmez.
        val target = sessionId?.takeIf { it.isNotBlank() }
        val openIntent = Intent(context, com.hermes.mobile.MainActivity::class.java)
            .putExtra("hermes_action", "notifications")
            .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP)
        if (target == null) openIntent.setData(android.net.Uri.parse("hermes://notifications/agent"))
        else openIntent
            .putExtra(com.hermes.mobile.MainActivity.EXTRA_OPEN_SESSION, target)
            .putExtra(com.hermes.mobile.MainActivity.EXTRA_OPEN_PROFILE, profile)
            .setData(android.net.Uri.parse("hermes://reply/${android.net.Uri.encode(profile)}/${android.net.Uri.encode(target)}"))
        val open = PendingIntent.getActivity(
            context,
            0,
            openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        channel(context).notify(
            target?.let { "agent:$profile/$it" },
            AGENT_MSG_ID,
            NotificationCompat.Builder(context, CHANNEL_REPLIES)
                .setSmallIcon(com.hermes.mobile.R.drawable.ic_stat_hermes)
                .setContentTitle(title)
                .setContentText(text.take(240))
                .setStyle(NotificationCompat.BigTextStyle().bigText(text.take(1_500)))
                .setAutoCancel(true)
                .setContentIntent(open)
                .build(),
        )
    }

    /** Remove the source's car notification when its voice reply moves into the specialist chat. */
    fun dismissCarConversation(context: Context, profileId: String, sessionId: String) {
        val conversation = "${android.net.Uri.encode(profileId)}/${android.net.Uri.encode(sessionId)}"
        channel(context).cancel("car:$conversation", 4870)
        CarConversation.close(profileId, sessionId)
    }

    /**
     * V5-3: araç sohbetini sohbet GEÇMİŞİYLE başlatır. AA yalnız aktif oturumu
     * sırasında gelen bildirimleri gösterir; akışın görünmesi için konuşma
     * başlatılır ve her mesajda yeniden bildirilir.
     */
    fun carConversationStart(
        context: Context,
        sessionId: String?,
        profileId: String?,
        title: String?,
        history: List<CarConversation.Msg>,
    ) {
        val targetProfile = profileId ?: ServerProfileStore(context).activeId().orEmpty()
        val msgs = CarConversation.start(targetProfile, sessionId, title, history)
        postCarConversation(context, targetProfile, sessionId, msgs)
    }

    /**
     * V5-3: sohbet akışını aktif araç konuşmasına düşürür. Konuşma başka bir
     * oturumdaysa ya da hiç başlamadıysa sessizce hiçbir şey yapmaz.
     */
    fun carFlow(context: Context, text: String, sessionId: String?, profileId: String?, isUser: Boolean) {
        val targetProfile = profileId ?: ServerProfileStore(context).activeId().orEmpty()
        val msgs = CarConversation.append(targetProfile, sessionId,
            CarConversation.Msg(isUser, text, System.currentTimeMillis())) ?: return
        postCarConversation(context, targetProfile, sessionId, msgs)
    }

    /** Araç konuşmasını AA uyumlu MessagingStyle bildirimi olarak yollar. */
    private fun postCarConversation(
        context: Context,
        targetProfile: String,
        sessionId: String?,
        msgs: List<CarConversation.Msg>,
    ) {
        if (!canPostNotifications(context)) return
        val conversation = "${android.net.Uri.encode(targetProfile)}/${android.net.Uri.encode(sessionId.orEmpty())}"
        val tag = "car:$conversation"
        val id = 4870
        val open = PendingIntent.getActivity(
            context,
            0,
            Intent(context, com.hermes.mobile.MainActivity::class.java)
                .putExtra(com.hermes.mobile.MainActivity.EXTRA_OPEN_SESSION, sessionId)
                .putExtra(com.hermes.mobile.MainActivity.EXTRA_OPEN_PROFILE, targetProfile)
                .putExtra("hermes_action", "notifications")
                .setData(android.net.Uri.parse("hermes://reply/${android.net.Uri.encode(targetProfile)}/${android.net.Uri.encode(sessionId.orEmpty())}"))
                .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val remoteInput = androidx.core.app.RemoteInput.Builder(ReplyService.KEY_REPLY)
            .setLabel("Yanıtla…")
            .build()
        val replyIntent = Intent(context, ReplyService::class.java)
            .setAction(ReplyService.ACTION_REPLY)
            .setData(android.net.Uri.parse("hermes://notification-reply/$conversation/ema"))
            .putExtra(ReplyService.EXTRA_CAR_VOICE, true)
            .putExtra(ReplyService.EXTRA_SESSION, sessionId)
            .putExtra(ReplyService.EXTRA_PROFILE, targetProfile)
        val replyPending = replyServicePendingIntent(context, replyIntent)
        val replyAction = NotificationCompat.Action.Builder(
            android.R.drawable.ic_menu_send, "Yanıtla", replyPending,
        )
            .addRemoteInput(remoteInput)
            .setAllowGeneratedReplies(true)
            .setSemanticAction(NotificationCompat.Action.SEMANTIC_ACTION_REPLY)
            .setShowsUserInterface(false)
            .build()
        val markRead = NotificationCompat.Action.Builder(
            android.R.drawable.ic_menu_view, "Okundu",
            PendingIntent.getBroadcast(
                context, id,
                Intent(context, MarkReadReceiver::class.java)
                    .setData(android.net.Uri.parse("hermes://notification-read/$conversation/$id"))
                    .putExtra(MarkReadReceiver.EXTRA_ID, id)
                    .putExtra(MarkReadReceiver.EXTRA_TAG, tag),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            ),
        )
            .setSemanticAction(NotificationCompat.Action.SEMANTIC_ACTION_MARK_AS_READ)
            .setShowsUserInterface(false)
            .build()
        val me = androidx.core.app.Person.Builder().setName("Sen").setKey("me").build()
        val hermes = androidx.core.app.Person.Builder().setName("Hermes").setKey("hermes").setBot(true).build()
        // AA kuralı: MessagingStyle konuşmadaki TÜM mesajları taşır — akış böylece
        // araç ekranında birikerek görünür.
        val style = NotificationCompat.MessagingStyle(me)
            .setConversationTitle(CarConversation.currentTitle().ifBlank { "Hermes" })
            .setGroupConversation(false)
        msgs.forEach { m ->
            style.addMessage(
                CarConversation.Msg(m.isUser, m.text, m.time).let {
                    NotificationCompat.MessagingStyle.Message(
                        it.text, it.time, if (it.isUser) me else hermes,
                    )
                },
            )
        }
        val last = msgs.lastOrNull()?.text.orEmpty()
        val n = NotificationCompat.Builder(context, CHANNEL_REPLIES)
            .setSmallIcon(android.R.drawable.stat_notify_chat)
            .setContentTitle("Hermes")
            .setContentText(last)
            .setStyle(style)
            .setCategory(NotificationCompat.CATEGORY_MESSAGE)
            .setContentIntent(open)
            .addAction(replyAction)
            .addInvisibleAction(markRead)
            // Konuşma akışı sürerken tıklanınca kaybolmasın (AA'da "yeni mesajınız
            // yok"a düşmemesi için).
            .setAutoCancel(false)
            .setOngoing(false)
            .build()
        channel(context).notify(tag, id, n)
    }

    /**
     * @param sessionId yanıtın gideceği oturum; null ise yeni oturum açılır
     * @param force uygulama görünürken bile göster (bildirimden yanıtın sonucu)
     */
    fun agentReply(
        context: Context,
        text: String,
        sessionId: String? = null,
        force: Boolean = false,
        profileId: String? = null,
        title: String = "Hermes",
        carVoice: Boolean = false,
        kind: String = NoticeKind.REPLY,
    ) {
        val targetProfile = profileId ?: ServerProfileStore(context).activeId().orEmpty()
        if (text.isNotBlank()) ActivityInbox.get(context).add(ActivityNotice(profileId = targetProfile,
            sessionId = sessionId, title = title.ifBlank { "Hermes" }, text = text.take(4_000),
            read = appVisible && visibleSession == (targetProfile to sessionId), kind = kind))
        if (kind in mutedKinds) return
        // V5-3: araç konuşması ya akışı besler (aktif konuşma) ya da yeni konuşma açar.
        if (carVoice) {
            val msg = CarConversation.Msg(false, text, System.currentTimeMillis())
            val msgs = CarConversation.append(targetProfile, sessionId, msg)
                ?: CarConversation.start(targetProfile, sessionId, title, listOf(msg))
            postCarConversation(context, targetProfile, sessionId, msgs)
            return
        }
        if (CarConversation.isActive(targetProfile, sessionId)) {
            carFlow(context, text, sessionId, targetProfile, isUser = false)
            return
        }
        if (appVisible && !force) return
        if (kind in mutedKinds) return
        if (!canPostNotifications(context)) return

        val open = PendingIntent.getActivity(
            context,
            0,
            Intent(context, com.hermes.mobile.MainActivity::class.java)
                .putExtra(com.hermes.mobile.MainActivity.EXTRA_OPEN_SESSION, sessionId)
                .putExtra(com.hermes.mobile.MainActivity.EXTRA_OPEN_PROFILE, targetProfile)
                .putExtra("hermes_action", "notifications")
                .setData(android.net.Uri.parse("hermes://reply/${android.net.Uri.encode(targetProfile)}/${android.net.Uri.encode(sessionId.orEmpty())}"))
                .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

        // Bildirimden doğrudan yanıt — Telegram'daki gibi uygulamayı açmadan.
        val remoteInput = androidx.core.app.RemoteInput.Builder(ReplyService.KEY_REPLY)
            .setLabel("Yanıtla…")
            .build()
        val conversation = "${android.net.Uri.encode(targetProfile)}/${android.net.Uri.encode(sessionId.orEmpty())}"
        val replyIntent = Intent(context, ReplyService::class.java)
            .setAction(ReplyService.ACTION_REPLY)
            .setData(android.net.Uri.parse("hermes://notification-reply/$conversation/${if (carVoice) "ema" else "quiet"}"))
            .putExtra(ReplyService.EXTRA_CAR_VOICE, carVoice)
            .putExtra(ReplyService.EXTRA_SESSION, sessionId)
            .putExtra(ReplyService.EXTRA_PROFILE, targetProfile)
        val replyPending = replyServicePendingIntent(context, replyIntent)
        // Android Auto şartları: yanıt eylemi SEMANTIC_ACTION_REPLY + arayüz
        // açmaz; ayrıca görünmez bir "okundu" eylemi; MessagingStyle. Böylece
        // araç ekranında Hermes bir mesajlaşma uygulaması gibi görünür, yanıtı
        // sesle okunur ve sesle cevap verilebilir (cevap ReplyService'e gelir).
        val replyAction = NotificationCompat.Action.Builder(
            android.R.drawable.ic_menu_send, "Yanıtla", replyPending,
        )
            .addRemoteInput(remoteInput)
            .setAllowGeneratedReplies(true)
            .setSemanticAction(NotificationCompat.Action.SEMANTIC_ACTION_REPLY)
            .setShowsUserInterface(false)
            .build()

        // V5-3: tek oturum = tek konuşma. Etiket kimliği oturuma sabitlenir;
        // aksi hâlde her yanıt yeni bir bildirim açar ve araç ekranında sohbet
        // geçmişi görünmez ("yeni mesajınız yok").
        val conversationKey = sessionId?.takeIf { it.isNotBlank() } ?: "default"
        val tag = if (carVoice) "car:$conversation" else "conv:$conversation"
        val id = if (carVoice) 4870 else CONVERSATION_ID
        val history = rememberMessage(targetProfile, conversationKey, text.trim().take(4_000))

        val markRead = NotificationCompat.Action.Builder(
            android.R.drawable.ic_menu_view, "Okundu",
            PendingIntent.getBroadcast(
                context, id,
                Intent(context, MarkReadReceiver::class.java)
                    .setData(android.net.Uri.parse("hermes://notification-read/$conversation/$id"))
                    .putExtra(MarkReadReceiver.EXTRA_ID, id)
                    .putExtra(MarkReadReceiver.EXTRA_TAG, tag),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            ),
        )
            .setSemanticAction(NotificationCompat.Action.SEMANTIC_ACTION_MARK_AS_READ)
            .setShowsUserInterface(false)
            .build()

        val short = text.trim().take(4_000)
        val me = androidx.core.app.Person.Builder().setName("Sen").setKey("me").build()
        val hermes = androidx.core.app.Person.Builder().setName("Hermes").setKey("hermes").setBot(true).build()
        val style = NotificationCompat.MessagingStyle(me)
            .setConversationTitle(title.ifBlank { "Hermes" })
        history.forEach { (line, at) -> style.addMessage(line, at, hermes) }
        val n = NotificationCompat.Builder(context, CHANNEL_REPLIES)
            .setSmallIcon(android.R.drawable.stat_notify_chat)
            .setContentTitle("Hermes")
            .setContentText(short)
            .setStyle(style)
            .setCategory(NotificationCompat.CATEGORY_MESSAGE)
            .setContentIntent(open)
            .addAction(replyAction)
            .addInvisibleAction(markRead)
            .setOnlyAlertOnce(true)
            .setAutoCancel(false)
            .build()

        channel(context).notify(tag, id, n)
    }

    /**
     * v9.3.0: Arka planda gelen `approval.request` / `sudo.request` için bildirim
     * çubuğunda tek dokunuşla **"✓ Onayla"** ve **"✕ Reddet"** düğmeli yüksek öncelikli uyarı.
     */
    fun approvalRequest(
        context: Context,
        entry: ApprovalEntry,
        profileId: String? = null,
        force: Boolean = false,
    ) {
        if (appVisible && !force) return
        if (!canPostNotifications(context)) return
        val sessionId = entry.sessionId?.takeIf { it.isNotBlank() } ?: return
        val nm = channel(context)
        nm.createNotificationChannel(
            NotificationChannel(
                CHANNEL_APPROVALS,
                "Ajan onay istekleri",
                NotificationManager.IMPORTANCE_HIGH,
            ).apply {
                description = "Ajanın tehlikeli veya yönetici izni gerektiren komut onayları"
            },
        )
        val targetProfile = profileId ?: ServerProfileStore(context).activeId().orEmpty()
        val tag = ApprovalActionLogic.notificationTag(entry.id)
        val notifId = ApprovalActionLogic.notificationId(entry.id)

        val open = PendingIntent.getActivity(
            context,
            notifId,
            Intent(context, com.hermes.mobile.MainActivity::class.java)
                .putExtra(com.hermes.mobile.MainActivity.EXTRA_OPEN_SESSION, sessionId)
                .putExtra(com.hermes.mobile.MainActivity.EXTRA_OPEN_PROFILE, targetProfile)
                .putExtra("hermes_action", "notifications")
                .setData(android.net.Uri.parse("hermes://approval-open/${android.net.Uri.encode(entry.id)}"))
                .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

        fun actionPending(action: String, codeOffset: Int): PendingIntent =
            PendingIntent.getBroadcast(
                context,
                notifId + codeOffset,
                Intent(context, ApprovalActionReceiver::class.java)
                    .setAction(action)
                    .setData(android.net.Uri.parse("hermes://approval-action/${android.net.Uri.encode(entry.id)}/$codeOffset"))
                    .putExtra(ApprovalActionLogic.EXTRA_ENTRY_ID, entry.id)
                    .putExtra(ApprovalActionLogic.EXTRA_PROMPT_ID, entry.promptId.orEmpty())
                    .putExtra(ApprovalActionLogic.EXTRA_SESSION_ID, sessionId),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )

        val approveAction = NotificationCompat.Action.Builder(
            android.R.drawable.checkbox_on_background,
            "✓ Onayla",
            actionPending(ApprovalActionLogic.ACTION_APPROVE, 1),
        ).setShowsUserInterface(false).build()

        val denyAction = NotificationCompat.Action.Builder(
            android.R.drawable.ic_delete,
            "✕ Reddet",
            actionPending(ApprovalActionLogic.ACTION_DENY, 2),
        ).setShowsUserInterface(false).build()

        val title = if (entry.isSudo) {
            "🔐 Yönetici Onayı · ${entry.sessionTitle}"
        } else {
            "⚡ Onay Bekleniyor · ${entry.sessionTitle}"
        }
        val cmdLine = listOfNotNull(entry.tool, entry.argsSummary).joinToString(" ").trim()
        val summary = if (cmdLine.isNotBlank()) "$cmdLine — ${entry.request}" else entry.request

        val notification = NotificationCompat.Builder(context, CHANNEL_APPROVALS)
            .setSmallIcon(com.hermes.mobile.R.drawable.ic_stat_hermes)
            .setContentTitle(title)
            .setContentText(summary.take(240))
            .setStyle(NotificationCompat.BigTextStyle().bigText(summary.take(1_200)))
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setCategory(NotificationCompat.CATEGORY_ALARM)
            .setContentIntent(open)
            .addAction(approveAction)
            .addAction(denyAction)
            .setAutoCancel(true)
            .build()

        runCatching { nm.notify(tag, notifId, notification) }
    }

    /** Yanıtlanmış veya başka kanaldan kapanmış onay bildirimini kaldırır. */
    fun cancelApproval(context: Context, entryId: String) {
        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
        nm.cancel(ApprovalActionLogic.notificationTag(entryId), ApprovalActionLogic.notificationId(entryId))
    }
}


/** Android Auto "okundu" eylemi — Hermes yanıt bildirimini kaldırır. */
class MarkReadReceiver : android.content.BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val id = intent.getIntExtra(EXTRA_ID, -1)
        if (id >= 0) {
            (context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager).cancel(intent.getStringExtra(EXTRA_TAG), id)
        }
    }

    companion object {
        const val EXTRA_ID = "hermes_notification_id"
        const val EXTRA_TAG = "hermes_notification_tag"
    }
}
