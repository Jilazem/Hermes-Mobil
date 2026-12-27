package com.hermes.mobile.data.bots.rules

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.CalendarContract
import androidx.core.app.NotificationCompat
import androidx.core.app.RemoteInput
import com.hermes.mobile.MainActivity
import com.hermes.mobile.R
import com.hermes.mobile.data.MessageInbox
import com.hermes.mobile.data.bots.PhoneBotStore
import java.time.LocalTime
import java.time.ZoneId
import java.util.concurrent.ConcurrentHashMap

/** Kuralların bildirimleri. Kilit ekranında yalnız botun adı görünür, içerik görünmez. */
internal object RuleNotify {
    private const val CHANNEL = "hermes_bot_rules"
    private const val TAG = "kural"
    const val SEND = "com.hermes.mobile.RULE_SEND"
    const val DROP = "com.hermes.mobile.RULE_DROP"
    const val COPY = "com.hermes.mobile.RULE_COPY"
    const val INPUT = "metin"

    private fun nm(c: Context) = c.getSystemService(NotificationManager::class.java).also {
        it.createNotificationChannel(NotificationChannel(CHANNEL, "Bot kuralları", NotificationManager.IMPORTANCE_DEFAULT).apply { description = "Kurduğun kuralların sonuçları ve onayını bekleyen yanıtlar" })
    }

    private fun base(c: Context, title: String, text: String, publicText: String) = NotificationCompat.Builder(c, CHANNEL)
        .setSmallIcon(R.drawable.ic_stat_hermes).setContentTitle(title).setContentText(text).setStyle(NotificationCompat.BigTextStyle().bigText(text.take(3000)))
        .setAutoCancel(true).setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
        .setPublicVersion(NotificationCompat.Builder(c, CHANNEL).setSmallIcon(R.drawable.ic_stat_hermes).setContentTitle(publicText).build())

    private fun botName(c: Context, r: BotRule): String { PhoneBotStore.init(c); return PhoneBotStore.bot(r.botId)?.name ?: "Hermes" }

    private fun open(c: Context, action: String, code: Int) = PendingIntent.getActivity(
        c, code, Intent(c, MainActivity::class.java).putExtra("hermes_action", action).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP), PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
    )

    fun result(c: Context, r: BotRule, title: String, text: String, chat: String?) {
        val id = r.id.hashCode()
        nm(c).notify(TAG, id, base(c, title, text, "${botName(c, r)}: yeni sonuç").setContentIntent(open(c, if (chat != null) "bottalk:${r.botId}:$chat" else "rules", id)).build())
    }

    /** Yanıt taslağı. Gönder'e kullanıcı basar; telefon kilitliyse önce kilidi açması istenir. */
    fun replyDraft(c: Context, r: BotRule, e: Incoming, text: String) {
        val id = ("t|" + e.key).hashCode()
        fun act(a: String, mutable: Boolean = false, code: Int) = PendingIntent.getBroadcast(
            c, id + code,
            Intent(c, RuleActionReceiver::class.java).setAction(a).setData(Uri.parse("hermes-kural://$id/$code")).putExtra("id", id).putExtra("key", e.key).putExtra("kime", e.sender).putExtra("app", e.app).putExtra("metin", text),
            PendingIntent.FLAG_UPDATE_CURRENT or if (mutable) PendingIntent.FLAG_MUTABLE else PendingIntent.FLAG_IMMUTABLE,
        )
        val send = NotificationCompat.Action.Builder(0, "Gönder", act(SEND, code = 1)).setAuthenticationRequired(true).build()
        val edit = NotificationCompat.Action.Builder(0, "Değiştir", act(SEND, mutable = true, code = 2)).setAuthenticationRequired(true)
            .addRemoteInput(RemoteInput.Builder(INPUT).setLabel("Kendi yanıtını yaz").build()).build()
        val drop = NotificationCompat.Action.Builder(0, "Vazgeç", act(DROP, code = 3)).build()
        nm(c).notify(TAG, id, base(c, "${e.sender} (${e.app}) için yanıt hazır", text, "${botName(c, r)}: yanıt onayını bekliyor").setAutoCancel(false).addAction(send).addAction(edit).addAction(drop).build())
    }

    fun outcome(c: Context, id: Int, title: String, text: String, copy: Boolean) {
        val b = base(c, title, text, "Bot kuralı")
        if (copy) b.addAction(0, "Metni kopyala", PendingIntent.getBroadcast(c, id + 4, Intent(c, RuleActionReceiver::class.java).setAction(COPY).setData(Uri.parse("hermes-kural://$id/4")).putExtra("id", id).putExtra("metin", text), PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE))
        else b.setTimeoutAfter(6_000L)
        nm(c).notify(TAG, id, b.build())
    }

    fun cancel(c: Context, id: Int) = nm(c).cancel(TAG, id)

    fun calendarDraft(c: Context, r: BotRule, text: String) {
        val id = ("c|${r.id}|$text").hashCode()
        val found = RuleDates.find(text)
        val i = Intent(Intent.ACTION_INSERT).setData(CalendarContract.Events.CONTENT_URI).putExtra(CalendarContract.Events.TITLE, r.name).putExtra(CalendarContract.Events.DESCRIPTION, text.take(2000))
        found?.let { (d, t) ->
            val start = d.atTime(t ?: LocalTime.of(9, 0)).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
            i.putExtra(CalendarContract.EXTRA_EVENT_BEGIN_TIME, start).putExtra(CalendarContract.EXTRA_EVENT_END_TIME, start + 3_600_000L)
            if (t == null) i.putExtra(CalendarContract.EXTRA_EVENT_ALL_DAY, true)
        }
        val pi = PendingIntent.getActivity(c, id, i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK), PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        nm(c).notify(TAG, id, base(c, if (found == null) "Takvim kaydı hazır, tarihi sen seç" else "Takvim kaydı hazır", text, "${botName(c, r)}: takvim kaydı hazır").setContentIntent(pi).addAction(0, "Takvimde aç", pi).build())
    }

    fun mailDraft(c: Context, to: String, subject: String, body: String) {
        val id = ("m|$to|$body").hashCode()
        val i = Intent(Intent.ACTION_SENDTO, Uri.parse("mailto:")).putExtra(Intent.EXTRA_EMAIL, arrayOf(to)).putExtra(Intent.EXTRA_SUBJECT, subject).putExtra(Intent.EXTRA_TEXT, body).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        val pi = PendingIntent.getActivity(c, id, i, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        nm(c).notify(TAG, id, base(c, "Mail taslağı hazır", "$to\n$body", "Mail taslağı hazır").setContentIntent(pi).build())
    }

    /** X (Twitter) paylaşım taslağı: tek dokunuşla X bestecisini metin dolu açar + Kopyala düğmesi. */
    fun xPostDraft(c: Context, r: BotRule, text: String, chat: String?) {
        val id = ("x|${r.id}|${text.hashCode()}").hashCode()
        val tweetUrl = "https://x.com/intent/tweet?text=" + Uri.encode(text.take(280))
        val openX = PendingIntent.getActivity(
            c, id + 1,
            Intent(Intent.ACTION_VIEW, Uri.parse(tweetUrl)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val copyPi = PendingIntent.getBroadcast(
            c, id + 2,
            Intent(c, RuleActionReceiver::class.java).setAction(COPY).setData(Uri.parse("hermes-kural://$id/x")).putExtra("id", id).putExtra("metin", text),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        nm(c).notify(
            TAG, id,
            base(c, "X paylaşımı hazır · ${r.name}", text, "${botName(c, r)}: X paylaşımı hazır")
                .setContentIntent(open(c, if (chat != null) "bottalk:${r.botId}:$chat" else "rules", id))
                .addAction(0, "X'te Paylaş", openX)
                .addAction(0, "Kopyala", copyPi)
                .build(),
        )
    }

    /** Hermes Mac ajanına hazır görev bildirimi: dokununca yeni Hermes sohbetini bu görevle açar. */
    fun hermesTask(c: Context, r: BotRule, taskId: String, preview: String) {
        val id = ("h|$taskId").hashCode()
        val launchPi = open(c, "hermes_rule_task:$taskId", id)
        nm(c).notify(
            TAG, id,
            base(c, "Hermes görevi hazır · ${r.name}", preview, "${botName(c, r)}: Hermes görevi hazır")
                .setContentIntent(launchPi)
                .addAction(0, "Hermes'te Başlat", launchPi)
                .build(),
        )
    }
}

/** Yanıt taslağının düğmeleri. Dışa kapalıdır; yalnız bildirimdeki düğmeler ulaşır. */
class RuleActionReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val id = intent.getIntExtra("id", 0)
        val text = RemoteInput.getResultsFromIntent(intent)?.getCharSequence(RuleNotify.INPUT)?.toString()?.trim().takeUnless { it.isNullOrBlank() } ?: intent.getStringExtra("metin").orEmpty()
        when (intent.action) {
            RuleNotify.DROP -> RuleNotify.cancel(context, id)
            RuleNotify.COPY -> { context.getSystemService(ClipboardManager::class.java)?.setPrimaryClip(ClipData.newPlainText("yanıt", text)); RuleNotify.cancel(context, id) }
            RuleNotify.SEND -> {
                // Çift dokunma iki mesaj yollamasın.
                val now = System.currentTimeMillis()
                val mark = "$id|${intent.getStringExtra("metin").orEmpty().hashCode()}"
                sent.entries.removeAll { now - it.value > 60_000L }
                if (sent.putIfAbsent(mark, now) != null) return
                val who = intent.getStringExtra("kime").orEmpty(); val app = intent.getStringExtra("app").orEmpty()
                val ok = runCatching { MessageInbox.replyToKey(context, intent.getStringExtra("key").orEmpty(), who, text) }.getOrDefault(false)
                if (ok) RuleNotify.outcome(context, id, "$who kişisine gönderildi", text, copy = false)
                else { sent.remove(mark); RuleNotify.outcome(context, id, "Gönderilemedi: $app bildirimi kapanmış", text, copy = true) }
            }
        }
    }

    private companion object { val sent = ConcurrentHashMap<String, Long>() }
}
