package com.hermes.mobile.data

import android.accessibilityservice.AccessibilityService
import android.app.PendingIntent
import android.content.Intent
import android.os.Build
import android.service.quicksettings.TileService
import com.hermes.mobile.MainActivity
import com.hermes.mobile.data.bots.BotScreen
import com.hermes.mobile.data.bots.PhoneUseWords
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/**
 * Ekrandaki metni alma. Yalnız kullanıcı döşemeye basınca, bir kez okur. Metin bellekte durur,
 * dosyaya ya da kayda yazılmaz; kod ve kart numarası maskelenir, banka ve parola uygulamasında çalışmaz.
 */
object ScreenGrab {
    data class Taken(val app: String, val text: String, val problem: String = "")

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var job: Job? = null
    private val _taken = MutableStateFlow<Taken?>(null)
    val taken: StateFlow<Taken?> = _taken.asStateFlow()

    fun clear() { _taken.value = null }

    /** Ekrandan yazı: okunan sırayla, yinelenen satırlar bir kez. */
    fun textOf(s: BotScreen): String {
        val r = PhoneUseWords.redact(s)
        val lines = r.texts + r.items.filterNot { it.secret }.flatMap { listOf(it.label, it.value) }
        return lines.map { it.replace(Regex("[ \\t]+"), " ").trim() }.filter { it.length > 1 }.distinct().joinToString("\n").take(20_000)
    }

    fun take(service: HermesAccessibilityService) {
        job?.cancel()
        job = scope.launch {
            if (Build.VERSION.SDK_INT >= 31) service.performGlobalAction(AccessibilityService.GLOBAL_ACTION_DISMISS_NOTIFICATION_SHADE)
            var screen: BotScreen? = null
            // Perde kapanana kadar altındaki uygulama görünmez.
            for (i in 0 until 8) {
                delay(350)
                val s = AccessibilityPhone(service).screen()
                if (s != null && s.pkg != "com.android.systemui" && s.pkg != service.packageName) { screen = s; break }
            }
            _taken.value = when {
                screen == null -> Taken("", "", "Ekrandaki uygulama okunamadı. Uygulama açıkken döşemeye yeniden bas.")
                PhoneUseWords.isClosedApp(screen.pkg, screen.app) -> Taken(screen.app, "", "Banka, ödeme ve parola uygulamalarının ekranı okunmaz.")
                else -> textOf(screen).let { Taken(screen.app, it, if (it.isBlank()) "Bu ekranda okunabilen yazı yok. Resim içindeki yazı henüz okunamıyor." else "") }
            }
            runCatching { service.startActivity(Intent(service, MainActivity::class.java).putExtra("hermes_action", "rules:ekran").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)) }
        }
    }
}

/** Hızlı Ayarlar döşemesi: "Ekrandaki metni al". */
class ScreenTextTileService : TileService() {
    @android.annotation.SuppressLint("StartActivityAndCollapseDeprecated")
    override fun onClick() {
        super.onClick()
        if (isLocked) return
        val service = HermesAccessibilityService.instanceOrNull()
        if (service != null && AccessibilityPhone.missing(this) == AccessibilityPhone.Missing.None) { ScreenGrab.take(service); return }
        // İzin yoksa nedenini gösteren sayfa açılır.
        val i = Intent(this, MainActivity::class.java).putExtra("hermes_action", "rules:ekran").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        if (Build.VERSION.SDK_INT >= 34) startActivityAndCollapse(PendingIntent.getActivity(this, 71, i, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE))
        else @Suppress("DEPRECATION") startActivityAndCollapse(i)
    }
}
