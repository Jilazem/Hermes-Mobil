package com.hermes.mobile.data

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/**
 * Uygulama açıkken hesaplanan "dikkat" sayıları. Sabah özeti ve ana ekran
 * widget'ı bunları okur; sunucuya bağlanmadan da son bilinen hâli gösterirler.
 */
object AttentionSnapshot {
    private const val PREFS = "attention_snapshot"

    data class Counts(val needsYou: Int, val unread: Int, val working: Int, val updatedAtMs: Long)

    fun write(context: Context, needsYou: Int, unread: Int, working: Int, nowMs: Long = System.currentTimeMillis()) {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val same = prefs.getInt("needs", -1) == needsYou && prefs.getInt("unread", -1) == unread &&
            prefs.getInt("working", -1) == working
        if (same) return
        prefs.edit().putInt("needs", needsYou).putInt("unread", unread).putInt("working", working)
            .putLong("at", nowMs).apply()
        runCatching { com.hermes.mobile.widget.AttentionWidget.refreshAll(context) }
    }

    fun read(context: Context): Counts {
        val p = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        return Counts(p.getInt("needs", 0).coerceAtLeast(0), p.getInt("unread", 0).coerceAtLeast(0),
            p.getInt("working", 0).coerceAtLeast(0), p.getLong("at", 0L))
    }
}

/** Sabah özetinin saf kararları (birim testli). */
object MorningBriefLogic {
    const val HOUR = 8
    const val MINUTE = 30
    /** Öğleden sonra açılan telefonda sabah özeti artık bayat; o gün atlanır. */
    const val LATEST_HOUR = 12

    data class Hearing(val title: String, val atMs: Long)

    fun dayKey(nowMs: Long, zone: ZoneId): String =
        Instant.ofEpochMilli(nowMs).atZone(zone).toLocalDate().toString()

    fun shouldPost(nowMs: Long, lastPostedDay: String, zone: ZoneId): Boolean {
        val t = Instant.ofEpochMilli(nowMs).atZone(zone)
        val minutes = t.hour * 60 + t.minute
        if (minutes < HOUR * 60 + MINUTE || t.hour >= LATEST_HOUR) return false
        return lastPostedDay != dayKey(nowMs, zone)
    }

    /** Boş gün için null: söyleyecek bir şey yoksa bildirim gönderilmez. */
    fun text(
        counts: AttentionSnapshot.Counts,
        feedPending: Int,
        hearings: List<Hearing>,
        zone: ZoneId,
    ): String? {
        val parts = ArrayList<String>()
        if (counts.needsYou > 0) parts += "${counts.needsYou} senden bekliyor"
        if (counts.unread > 0) parts += "${counts.unread} okunmamış"
        if (counts.working > 0) parts += "${counts.working} çalışıyor"
        if (feedPending > 0) parts += "$feedPending Akış kaydı"
        val fmt = DateTimeFormatter.ofPattern("dd.MM")
        val hearingLine = hearings.take(2).joinToString(", ") { h ->
            "${h.title.take(28)} ${Instant.ofEpochMilli(h.atMs).atZone(zone).format(fmt)}"
        }
        if (parts.isEmpty() && hearingLine.isEmpty()) return null
        return buildString {
            if (parts.isNotEmpty()) append(parts.joinToString(", "))
            if (hearingLine.isNotEmpty()) {
                if (isNotEmpty()) append(". ")
                append("Duruşma: ").append(hearingLine)
            }
        }
    }
}

object MorningBriefScheduler {
    private const val JOB_ID = 0x48_4D_42 // "HMB"
    private const val PERIOD_MS = 60L * 60 * 1000
    private const val PREFS = "morning_brief"
    private const val KEY_ENABLED = "enabled"
    private const val KEY_LAST_DAY = "last_day"
    const val CHANNEL = "hermes_morning"
    private const val NOTIFY_ID = 4_901

    /** Yeni bildirim gönderen özellik: varsayılan KAPALI, Ben ekranından açılır. */
    fun isEnabled(context: Context): Boolean =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean(KEY_ENABLED, false)

    fun setEnabled(context: Context, enabled: Boolean) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putBoolean(KEY_ENABLED, enabled).apply()
        if (enabled) ensureScheduled(context) else cancel(context)
    }

    fun ensureScheduled(context: Context) {
        if (!isEnabled(context)) return
        val scheduler = context.getSystemService(JobScheduler::class.java) ?: return
        if (scheduler.getPendingJob(JOB_ID) != null) return
        val info = JobInfo.Builder(JOB_ID, ComponentName(context, MorningBriefJobService::class.java))
            .setPeriodic(PERIOD_MS)
            .setPersisted(true)
            .build()
        runCatching { scheduler.schedule(info) }
            .onFailure { DiagLog.w("sabah", "sabah özeti kurulamadı: ${it.message}") }
    }

    fun cancel(context: Context) {
        context.getSystemService(JobScheduler::class.java)?.cancel(JOB_ID)
    }

    internal fun lastDay(context: Context): String =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY_LAST_DAY, "").orEmpty()

    internal fun markPosted(context: Context, day: String) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString(KEY_LAST_DAY, day).apply()
    }

    /** Gerekirse özeti gönderir; gönderdiyse true. */
    suspend fun runOnce(context: Context, nowMs: Long = System.currentTimeMillis()): Boolean {
        if (!isEnabled(context)) return false
        val zone = ZoneId.systemDefault()
        if (!MorningBriefLogic.shouldPost(nowMs, lastDay(context), zone)) return false
        val counts = AttentionSnapshot.read(context)
        val feedPending = runCatching {
            FeedDecisionStore.init(context)
            val x = FeedRepository(context).observeX().first()
            FeedDecisionLogic.pendingCount(x, FeedDecisionStore.decisions.value)
        }.getOrDefault(0)
        val hearings = runCatching {
            val start = com.hermes.mobile.ui.ProjectCaseLogic.startOfDay(nowMs)
            com.hermes.mobile.data.db.HermesDatabase.get(context).projectDao()
                .observeUpcomingHearings(start).first()
                .filter { it.hearingAtMs <= nowMs + 7L * 86_400_000L }
                .map { MorningBriefLogic.Hearing(it.name, it.hearingAtMs) }
        }.getOrDefault(emptyList())
        // Aynı gün ikinci kez denemesin: boş gün de "bakıldı" sayılır.
        markPosted(context, MorningBriefLogic.dayKey(nowMs, zone))
        val text = MorningBriefLogic.text(counts, feedPending, hearings, zone) ?: return false
        post(context, text)
        return true
    }

    private fun post(context: Context, text: String) {
        if (android.os.Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            DiagLog.w("sabah", "bildirim izni yok; sabah özeti gösterilemedi")
            return
        }
        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        nm.createNotificationChannel(
            NotificationChannel(CHANNEL, "Sabah özeti", NotificationManager.IMPORTANCE_DEFAULT)
                .apply { description = "Her sabah senden bekleyenler, okunmamışlar ve yaklaşan duruşmalar" },
        )
        val open = PendingIntent.getActivity(
            context,
            NOTIFY_ID,
            Intent(context, com.hermes.mobile.MainActivity::class.java)
                .putExtra("hermes_action", "today")
                .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        nm.notify(
            NOTIFY_ID,
            NotificationCompat.Builder(context, CHANNEL)
                .setSmallIcon(com.hermes.mobile.R.drawable.ic_stat_hermes)
                .setContentTitle("Günaydın")
                .setContentText(text)
                .setStyle(NotificationCompat.BigTextStyle().bigText(text))
                .setAutoCancel(true)
                .setContentIntent(open)
                .build(),
        )
    }
}

class MorningBriefJobService : JobService() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    override fun onStartJob(params: JobParameters): Boolean {
        scope.launch {
            runCatching { MorningBriefScheduler.runOnce(applicationContext) }
                .onFailure { if (it is kotlinx.coroutines.CancellationException) throw it; DiagLog.w("sabah", "sabah özeti: ${it.javaClass.simpleName}") }
            jobFinished(params, false)
        }
        return true
    }

    override fun onStopJob(params: JobParameters): Boolean = true

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }
}
