package com.hermes.mobile.data

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.net.wifi.WifiManager
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat

/**
 * Ajan yanıt üretirken uygulama arka plana atılırsa süreci ayakta tutar.
 *
 * Neden gerekiyor: sohbet soketi uygulama sürecinde yaşıyor. Kullanıcı ana
 * ekrana çıkınca Android süreci "cached" duruma alıp donduruyor; soket ölüyor,
 * ajan cevabı geldiğinde kimse dinlemiyor. Ölçtük — sunucuda yanıt vardı,
 * telefonda "Düşünüyor" asılı kalmıştı.
 *
 * Bu servis yalnız **yanıt beklenirken** çalışır ve yanıt gelir gelmez kendini
 * durdurur; sürekli açık bir bağlantı değil, o yüzden pil maliyeti bir istekle
 * sınırlı. Bildirim `IMPORTANCE_MIN` — kullanıcı için gürültü olmasın.
 *
 * ── Tur-10: çökmenin kökü (F1) ────────────────────────────────────────────
 * Tur-5'te eklenen `running` bayrağı yarışı kapatmadı: gerçek cihazda
 * (SM-S918B, 14:09:32, session fb2e7567) çökme **tekrar** görüldü. Sebep:
 * bayrak yalnız "ikinci start"ı engelliyordu, ama asıl yarış
 * `startForegroundService` **çağrıldıktan sonra** `stopService` çağrılmasıydı —
 * sistem, servis `startForeground`'u çağırmadan yok edilirse zaman aşımını
 * yine fırlatıyor. (Ayrıca her state değişimi start/stop üretiyordu.)
 *
 * Kapanan sözleşme (karar makinesi: [AwaitLifecycle], testli):
 *  1. `onStartCommand`'ın **ilk** işi koşulsuz `startForeground` — hiçbir
 *     "artık gerek yok" kararı bu çağrıyı atlayamaz.
 *  2. Onay gelmeden `stopService` **çağrılmaz**; bunun yerine `pendingStop`
 *     işaretlenir ve servis onaydan sonra `stopSelf()` ile kapanır.
 *  3. `stop`'tan sonra gelen geç `start` yeni bir servis başlatmaz.
 *  4. Süreç içi watchdog: `startForegroundService` verildi ama 3 sn'de onay
 *     gelmediyse bayrak serbest bırakılır + tanı kaydına yazılır (sessiz
 *     kilitlenme yerine görünür olay).
 */
class AwaitReplyService : Service() {

    private var wakeLock: PowerManager.WakeLock? = null
    private var wifiLock: WifiManager.WifiLock? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        ensureChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        // 1) SİSTEM SÖZLEŞMESİ: startForegroundService'ten sonra 5 sn içinde
        //    startForeground ZORUNLU. İlk ifade bu; koşullu değil.
        val started = runCatching {
            val n = notification()
            if (android.os.Build.VERSION.SDK_INT >= 29) {
                startForeground(FG_ID, n, android.content.pm.ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
            } else {
                startForeground(FG_ID, n)
            }
        }
        if (started.isFailure) {
            // Bildirim/kanal kurulamadıysa servisi ayakta tutmanın anlamı yok;
            // sistemin zamanlayıcısı da hemen düşsün (tur-5 kararı korundu).
            DiagLog.e("await", "startForeground basarisiz - servis durduruluyor", started.exceptionOrNull()!!)
            runCatching { stopSelf() }
            return START_NOT_STICKY
        }

        acquireWakeLock()

        // 2) Geç start yarışı: bu arada "bekleme bitti" dendiyse onayı ver ve
        //    hemen kapan (stopService çağrılmadığı için çökme üretilmez).
        val shouldStop = lifecycle.onForegroundConfirmed()
        if (shouldStop || !lifecycle.awaiting()) {
            DiagLog.d("await", "gec start onaylandi ve durduruldu (yaris kapatildi)")
            releaseWakeLock()
            runCatching { stopSelf() }
        }
        return START_NOT_STICKY
    }

    override fun onTimeout(startId: Int, fgsType: Int) {
        DiagLog.w("await", "Android dataSync foreground time budget reached; stopping cleanly")
        releaseWakeLock()
        synchronized(holders) { holders.clear() }
        lifecycle.onServiceDestroyed()
        watchdog.removeCallbacksAndMessages(null)
        runCatching { stopForeground(STOP_FOREGROUND_REMOVE) }
        stopSelf()
    }

    override fun onDestroy() {
        releaseWakeLock()
        lifecycle.onServiceDestroyed()
        watchdog.removeCallbacksAndMessages(null)
        super.onDestroy()
    }

    private fun acquireWakeLock() {
        runCatching {
            val existing = wakeLock
            if (existing == null || !existing.isHeld) {
                val pm = getSystemService(Context.POWER_SERVICE) as? PowerManager
                if (pm != null) {
                    wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "HermesMobil:AwaitReply").apply {
                        setReferenceCounted(false)
                        acquire(WAKE_LOCK_TIMEOUT_MS)
                    }
                }
            }
        }.onFailure { DiagLog.w("await", "WakeLock alinamadi: ${it.javaClass.simpleName}") }
        // Ekran kapandığında Samsung/Android Wi-Fi uykusunun TCP soketini ECONNABORTED ile kesmesini önler.
        runCatching {
            val existingWifi = wifiLock
            if (existingWifi == null || !existingWifi.isHeld) {
                val wm = applicationContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager
                if (wm != null) {
                    @Suppress("DEPRECATION")
                    val mode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                        WifiManager.WIFI_MODE_FULL_LOW_LATENCY
                    } else {
                        WifiManager.WIFI_MODE_FULL_HIGH_PERF
                    }
                    wifiLock = wm.createWifiLock(mode, "HermesMobil:AwaitWifi").apply {
                        setReferenceCounted(false)
                        acquire()
                    }
                }
            }
        }.onFailure { DiagLog.w("await", "WifiLock alinamadi: ${it.javaClass.simpleName}") }
    }

    private fun releaseWakeLock() {
        runCatching { wakeLock?.takeIf { it.isHeld }?.release() }
        wakeLock = null
        runCatching { wifiLock?.takeIf { it.isHeld }?.release() }
        wifiLock = null
    }

    private fun ensureChannel() {
        runCatching {
            val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            nm.createNotificationChannel(
                NotificationChannel(CHANNEL, "Yanıt bekleniyor", NotificationManager.IMPORTANCE_MIN)
                    .apply { setShowBadge(false) }
            )
        }
    }

    private fun notification(): Notification = buildNotification(this, currentSummary())

    companion object {
        private const val CHANNEL = "hermes_await"
        private const val FG_ID = 4712

        /** start onayı için beklenen en uzun süre (sistem sınırı 5 sn). */
        private const val CONFIRM_TIMEOUT_MS = 3_000L
        private const val WAKE_LOCK_TIMEOUT_MS = 15 * 60_000L

        const val HOLDER_HERMES = "hermes"
        const val HOLDER_LOCAL_BOT = "local_bot"

        private val lifecycle = AwaitLifecycle()
        private val holders = LinkedHashMap<String, String>()
        private val watchdog = Handler(Looper.getMainLooper())

        internal fun currentSummary(): String = synchronized(holders) {
            holders.values.lastOrNull { it.isNotBlank() } ?: "Yanıt gelince haber verilecek"
        }

        internal fun updateHolders(holder: String, active: Boolean, summary: String = ""): Boolean = synchronized(holders) {
            if (active) holders[holder] = summary.ifBlank { "Yanıt gelince haber verilecek" }
            else holders.remove(holder)
            holders.isNotEmpty()
        }

        internal fun clearHoldersForTest() = synchronized(holders) { holders.clear() }

        /**
         * Çoklu sahip desteği: Hermes sohbeti ile yerel Open Bot / Ortak Havuz birbirinin
         * arka plan korumasını yanlışlıkla kapatmaz; son aktif iş bitince servis durur.
         */
        fun setHolder(context: Context, holder: String, active: Boolean, summary: String = "") {
            val anyActive = updateHolders(holder, active, summary)
            applyAwaiting(context, anyActive)
            if (anyActive && lifecycle.isConfirmed()) {
                runCatching {
                    val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
                    nm.notify(FG_ID, buildNotification(context, currentSummary()))
                }
            }
        }

        /**
         * Tek giriş noktası (Hermes sohbeti): "yanıt bekleniyor mu?" durumunu bildirir.
         */
        fun setAwaiting(context: Context, awaiting: Boolean) =
            setHolder(context, HOLDER_HERMES, awaiting, "Yanıt gelince haber verilecek")

        private fun applyAwaiting(context: Context, awaiting: Boolean) {
            when (lifecycle.setAwaiting(awaiting)) {
                AwaitLifecycle.Action.START -> {
                    val result = runCatching {
                        ContextCompat.startForegroundService(
                            context,
                            Intent(context, AwaitReplyService::class.java),
                        )
                    }
                    if (result.isFailure) {
                        // Başlatma reddedildi (ör. arka planda FGS yasağı): bayrağı
                        // bırak, yoksa bir daha denenemez.
                        lifecycle.onServiceDestroyed()
                        DiagLog.w("await", "startForegroundService reddedildi: ${result.exceptionOrNull()?.message}")
                    } else {
                        DiagLog.d("await", "yanit bekleniyor - servis istendi (${currentSummary()})")
                        scheduleWatchdog()
                    }
                }

                AwaitLifecycle.Action.STOP -> {
                    runCatching {
                        context.stopService(Intent(context, AwaitReplyService::class.java))
                    }
                    DiagLog.d("await", "yanit geldi - servis durduruldu")
                }

                AwaitLifecycle.Action.NONE -> Unit
            }
        }

        private fun buildNotification(context: Context, summary: String): Notification {
            runCatching {
                val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
                nm.createNotificationChannel(
                    NotificationChannel(CHANNEL, "Yanıt bekleniyor", NotificationManager.IMPORTANCE_MIN)
                        .apply { setShowBadge(false) },
                )
            }
            val open = PendingIntent.getActivity(
                context,
                0,
                Intent(context, com.hermes.mobile.MainActivity::class.java)
                    .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )
            return NotificationCompat.Builder(context, CHANNEL)
                .setSmallIcon(android.R.drawable.stat_notify_sync)
                .setContentTitle("Hermes arka planda çalışıyor")
                .setContentText(summary)
                .setPriority(NotificationCompat.PRIORITY_MIN)
                .setContentIntent(open)
                .setOngoing(true)
                .build()
        }

        /** Tur-5 API'si — çağıranlar için kısayol. */
        fun start(context: Context) = setAwaiting(context, true)

        fun stop(context: Context) = setAwaiting(context, false)

        /**
         * Onay gelmezse bayrağı serbest bırak. Sistem 5 sn'de zaman aşımı
         * fırlatacağı için 3 sn'de uyarıp toparlanma şansı bırakıyoruz.
         */
        private fun scheduleWatchdog() {
            watchdog.postDelayed(
                {
                    if (lifecycle.isStartPending() && lifecycle.onStartTimeout(CONFIRM_TIMEOUT_MS)) {
                        DiagLog.w(
                            "await",
                            "start onayi ${CONFIRM_TIMEOUT_MS}ms icinde gelmedi - bayrak serbest birakildi",
                        )
                    }
                },
                CONFIRM_TIMEOUT_MS,
            )
        }

        /** Tanı ekranı için kısa iç durum. */
        fun healthSnapshot(): String =
            "await · awaiting=${lifecycle.awaiting()} onay=${lifecycle.isConfirmed()} " +
                "beklemede=${lifecycle.isStartPending()}"

        /** Yalnız test/tanı: süreç içi durumu sıfırlar. */
        internal fun resetForTest() = lifecycle.onServiceDestroyed()
    }
}
