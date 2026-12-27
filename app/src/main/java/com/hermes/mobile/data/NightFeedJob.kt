package com.hermes.mobile.data

import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import android.content.Context
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import java.util.Calendar

/**
 * Akış gece işi — kararı saf, birim testli.
 *
 * Telefon şarjda ve ölçülmeyen ağdayken (ev Wi-Fi) saat 01:00–06:59 arasında
 * günde en fazla bir kez: X kayıtlarını çeker, sonra modele ulaşılamadığı için
 * incelenmeden kalanları inceler. X'teki kayıtlara dokunmaz.
 */
object NightFeedLogic {
    const val START_HOUR = 1
    const val END_HOUR_EXCLUSIVE = 7
    const val MIN_GAP_MS = 18L * 60 * 60 * 1000

    /**
     * Gece "yapıldı" sayılır mı: tarama hata vermediyse evet. X oturumu yoksa
     * da evet (her saat boşuna denemesin; giriş kullanıcının işi).
     */
    fun countsAsDone(scanError: String?, loginRequired: Boolean, scannedCount: Int): Boolean = when {
        loginRequired -> true
        !scanError.isNullOrBlank() -> false
        // Sayfa açıldı ama hiç gönderi okunamadı: sayfa çizilmemiş olabilir, yeniden dene.
        scannedCount == 0 -> false
        else -> true
    }

    fun shouldRun(hourOfDay: Int, lastRunMs: Long, nowMs: Long, enabled: Boolean): Boolean =
        enabled &&
            hourOfDay in START_HOUR until END_HOUR_EXCLUSIVE &&
            (lastRunMs <= 0L || nowMs - lastRunMs >= MIN_GAP_MS)
}

object NightFeedScheduler {
    private const val JOB_ID = 0x48_4E_46 // "HNF"
    private const val PERIOD_MS = 60L * 60 * 1000
    private const val PREFS = "night_feed"
    private const val KEY_LAST = "last_run_ms"
    private const val KEY_ENABLED = "enabled"
    private const val KEY_SUMMARY = "last_summary"
    private const val KEY_SCHEDULE_VERSION = "schedule_version"
    private const val SCHEDULE_VERSION = 2

    fun isEnabled(context: Context): Boolean =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean(KEY_ENABLED, true)

    fun setEnabled(context: Context, enabled: Boolean) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putBoolean(KEY_ENABLED, enabled).apply()
        if (enabled) ensureScheduled(context) else cancel(context)
    }

    fun lastRunMs(context: Context): Long =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getLong(KEY_LAST, 0L)

    fun lastSummary(context: Context): String =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY_SUMMARY, "").orEmpty()

    /** Özet her denemede yazılır; "bu gece yapıldı" damgası yalnız başarılı taramada. */
    internal fun recordRun(context: Context, nowMs: Long, summary: String, success: Boolean) {
        val edit = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putString(KEY_SUMMARY, summary.take(200))
        if (success) edit.putLong(KEY_LAST, nowMs)
        edit.apply()
    }

    /** Uygulama her açıldığında çağrılır; iş zaten kuruluysa dokunmaz. */
    fun ensureScheduled(context: Context) {
        if (!isEnabled(context)) return
        val scheduler = context.getSystemService(JobScheduler::class.java) ?: return
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        // Kuruluş ayarları değiştiyse (ör. yeniden başlatmaya dayanıklılık) eski iş bir kez yenilenir.
        if (prefs.getInt(KEY_SCHEDULE_VERSION, 0) < SCHEDULE_VERSION) {
            scheduler.cancel(JOB_ID)
            prefs.edit().putInt(KEY_SCHEDULE_VERSION, SCHEDULE_VERSION).apply()
        }
        if (scheduler.getPendingJob(JOB_ID) != null) return
        val info = JobInfo.Builder(JOB_ID, ComponentName(context, NightFeedJobService::class.java))
            .setRequiresCharging(true)
            .setRequiredNetworkType(JobInfo.NETWORK_TYPE_UNMETERED)
            .setPeriodic(PERIOD_MS)
            // Telefon yeniden başlasa da iş kalır (RECEIVE_BOOT_COMPLETED izni manifestte var).
            .setPersisted(true)
            .build()
        runCatching { scheduler.schedule(info) }
            .onFailure { DiagLog.w("feed", "gece işi kurulamadı: ${it.message}") }
    }

    fun cancel(context: Context) {
        context.getSystemService(JobScheduler::class.java)?.cancel(JOB_ID)
    }

    /** Salt okuma: işin sistemde kurulu olup olmadığını tanı kaydı için anlatır. */
    @Suppress("DEPRECATION")
    fun describe(context: Context): String {
        val scheduler = context.getSystemService(JobScheduler::class.java) ?: return "jobscheduler-yok"
        val job = scheduler.getPendingJob(JOB_ID) ?: return "kurulu-degil acik=${isEnabled(context)}"
        return "kurulu periyot=${job.intervalMillis / 60_000}dk sarj=${job.isRequireCharging} " +
            "wifi=${job.networkType == JobInfo.NETWORK_TYPE_UNMETERED} kalici=${job.isPersisted} " +
            "son_basari_ms=${lastRunMs(context)} ozet=${lastSummary(context).take(60).ifBlank { "-" }}"
    }
}

class NightFeedJobService : JobService() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var running: Job? = null

    override fun onStartJob(params: JobParameters): Boolean {
        val now = System.currentTimeMillis()
        val hour = Calendar.getInstance().get(Calendar.HOUR_OF_DAY)
        if (!NightFeedLogic.shouldRun(hour, NightFeedScheduler.lastRunMs(this), now, NightFeedScheduler.isEnabled(this))) {
            return false
        }
        running = scope.launch {
            // İptal (şarj çekildi, Wi-Fi gitti) yakalanmaz: o gece bir sonraki saatte yeniden denenir.
            val result = try {
                withTimeoutOrNull(9L * 60 * 1000) { runNight() }
                    ?: NightResult("Gece taraması zaman aşımına uğradı", success = false)
            } catch (c: kotlinx.coroutines.CancellationException) {
                DiagLog.i("feed", "gece işi durduruldu, sonraki saatte yeniden denenecek")
                throw c
            } catch (t: Throwable) {
                NightResult("Gece taraması hata verdi: ${t.message}", success = false)
            }
            NightFeedScheduler.recordRun(this@NightFeedJobService, System.currentTimeMillis(), result.summary, result.success)
            DiagLog.i("feed", "gece işi (${if (result.success) "tamam" else "yeniden denenecek"}): ${result.summary}")
            jobFinished(params, false)
        }
        return true
    }

    private data class NightResult(val summary: String, val success: Boolean)

    private suspend fun runNight(): NightResult {
        val repo = FeedRepository(applicationContext)
        val profile = runCatching { ServerProfileStore(applicationContext).active() }.getOrNull()
        val scan = com.hermes.mobile.ui.runHeadlessXScan(applicationContext, repo, profile)
        val analyzed = repo.analyzePendingX(profile)
        val summary = buildString {
            append(scan.summary())
            if (analyzed > 0) append(" · $analyzed bekleyen incelendi")
        }
        return NightResult(summary, success = NightFeedLogic.countsAsDone(scan.error, scan.loginRequired, scan.scannedCount))
    }

    override fun onStopJob(params: JobParameters): Boolean {
        running?.cancel()
        return true
    }
}
