package com.hermes.mobile

import android.app.Application
import com.hermes.mobile.data.CrashGuard
import com.hermes.mobile.data.DiagLog
import com.hermes.mobile.data.ShareStaging

/**
 * Yalnız [DiagLog]'u ayağa kaldırmak için var. Çökme yakalayıcısının Activity
 * değil Application içinde kurulması gerekiyor: çökme, Activity yaratılmadan
 * önce de olabiliyor (servisler, döşeme, araç ekranı aynı süreçte).
 */
class HermesApp : Application() {
    override fun onCreate() {
        super.onCreate()
        DiagLog.init(this)
        // Tur-2 K3(a): DiagLog'un kendi CRASH satırının ÜSTÜNE bağlam katmanı
        // (aktif oturum + ekran + banner) — zincir korunur, sistem öldürmez.
        CrashGuard.install()
        // Çökme süreci öldürdüğü için banner ancak bir sonraki açılışta
        // görünebilir: kalıcı izi diskteki diag.log'dan geri yükle.
        CrashGuard.recoverFromDiagLog(filesDir)
        // Çift emniyet (denetmen #1): paylaşım ortasında süreç ölürse consume
        // temizliği hiç çalışmaz; 1 saatini aşan staging kopyalarını süpür.
        ShareStaging.purgeStale(ShareStaging.inboxDir(cacheDir), olderThanMs = 3_600_000L)
        com.hermes.mobile.data.MacroMonitorService.ensureRunningIfEnabled(this)
        com.hermes.mobile.data.PhoneIntent.installedApp = ::isInstalledApp
        com.hermes.mobile.data.bots.LocalBotEngine.attachContext(this)
        com.hermes.mobile.data.bots.rules.RuleRuntime.start(this)
    }

    @Volatile private var appNames: Set<String> = emptySet()
    @Volatile private var appNamesAtMs = 0L

    /** "X aç" için: X, açılabilen bir uygulamanın tam adı mı? Liste 10 dakikada bir yenilenir. */
    private fun isInstalledApp(name: String): Boolean {
        val now = android.os.SystemClock.elapsedRealtime()
        if (appNames.isEmpty() || now - appNamesAtMs > 600_000L) {
            appNames = runCatching {
                val launcher = android.content.Intent(android.content.Intent.ACTION_MAIN)
                    .addCategory(android.content.Intent.CATEGORY_LAUNCHER)
                packageManager.queryIntentActivities(launcher, 0)
                    .mapTo(HashSet()) { com.hermes.mobile.data.PhoneIntent.appKey(it.loadLabel(packageManager).toString()) }
            }.getOrDefault(emptySet<String>())
            appNamesAtMs = now
        }
        return com.hermes.mobile.data.PhoneIntent.appKey(name) in appNames
    }
}
