package com.hermes.mobile.data

import android.app.KeyguardManager
import android.content.Context
import android.content.Intent
import android.os.PowerManager
import com.hermes.mobile.data.bots.BotScreen
import com.hermes.mobile.data.bots.PhoneDevice
import com.hermes.mobile.data.bots.PhoneUseWords
import com.hermes.mobile.data.bots.ScreenItem
import com.hermes.mobile.data.bots.ScreenReader
import com.hermes.mobile.ui.tr
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

/** Telefon botunun eli ve gözü: yalnız kullanıcının açtığı erişilebilirlik servisi üzerinden çalışır. */
class AccessibilityPhone(context: Context) : PhoneDevice {
    private val app = context.applicationContext ?: context
    private val settings by lazy { SettingsStore(app) }

    enum class Missing { None, Permission, NotConnected, KillSwitch, EmergencyStop }

    companion object {
        /** Eksik olan tek şey: ekran bunu açıkça gösterir. */
        fun missing(context: Context): Missing = when {
            AgentKillSwitch.isTripped -> Missing.KillSwitch
            SettingsStore(context.applicationContext ?: context).current().agentEmergencyStop -> Missing.EmergencyStop
            HermesAccessibilityService.isRunning() -> Missing.None
            HermesAccessibilityService.isEnabled(context) -> Missing.NotConnected
            else -> Missing.Permission
        }

        fun text(m: Missing): String = when (m) {
            Missing.None -> ""
            Missing.Permission -> tr("Erişilebilirlik izni kapalı. Bot telefonu ancak bu izinle kullanabilir; izni sen açarsın.", "Accessibility permission is off. The bot needs it to use the phone; only you can turn it on.")
            Missing.NotConnected -> tr("Erişilebilirlik izni açık ama servis bağlanmadı. İzni kapatıp yeniden aç.", "Permission is on but the service is not connected. Turn it off and on again.")
            Missing.KillSwitch -> tr("Acil durdurma etkin. Kaldırmadan bot telefona dokunamaz.", "Emergency stop is on. The bot can't touch the phone until you clear it.")
            Missing.EmergencyStop -> tr("Ayarlar'daki Acil durdur açık. Kapatmadan bot telefona dokunamaz.", "Emergency stop is on in Settings. The bot can't touch the phone until you turn it off.")
        }

        /** Türkçe söylenen uygulama adları; telefon dili İngilizce olsa da bulunsun. */
        private val ALIASES = mapOf(
            "saat" to listOf("clock"), "takvim" to listOf("calendar"), "ayarlar" to listOf("settings"), "kamera" to listOf("camera"),
            "kisiler" to listOf("contacts"), "rehber" to listOf("contacts", "kisiler"), "mesajlar" to listOf("messages"), "telefon" to listOf("phone"),
            "haritalar" to listOf("maps", "google haritalar"), "harita" to listOf("maps", "haritalar", "google haritalar"), "hesap makinesi" to listOf("calculator"),
            "dosyalar" to listOf("files", "my files", "dosyalarim"), "dosyalarim" to listOf("my files", "files"), "galeri" to listOf("gallery", "photos", "fotograflar"),
            "fotograflar" to listOf("photos", "google fotograflar"), "notlar" to listOf("notes", "samsung notes", "keep notes"), "tarayici" to listOf("chrome", "internet"),
            "eposta" to listOf("gmail", "email"), "e posta" to listOf("gmail", "email"), "clock" to listOf("saat"), "calendar" to listOf("takvim"), "settings" to listOf("ayarlar"),
        )

        fun match(query: String, apps: List<PhoneDevice.App>): List<PhoneDevice.App> {
            val q = PhoneUseWords.fold(query)
            if (q.isBlank()) return emptyList()
            for (name in listOf(q) + ALIASES[q].orEmpty()) apps.filter { PhoneUseWords.fold(it.name) == name }.takeIf { it.isNotEmpty() }?.let { return it.take(1) }
            for (name in listOf(q) + ALIASES[q].orEmpty()) apps.filter { " ${PhoneUseWords.fold(it.name)} ".contains(" $name ") }.takeIf { it.isNotEmpty() }?.let { return it }
            return apps.filter { it.pkg.equals(query.trim(), true) || (q.length >= 4 && PhoneUseWords.fold(it.name).contains(q)) }
        }
    }

    override fun problem(): String? {
        missing(app).takeIf { it != Missing.None }?.let { return text(it) }
        val power = app.getSystemService(Context.POWER_SERVICE) as? PowerManager
        if (power?.isInteractive == false) return tr("Ekran kapandı, durdum.", "The screen turned off, so I stopped.")
        val lock = app.getSystemService(Context.KEYGUARD_SERVICE) as? KeyguardManager
        if (lock?.isKeyguardLocked == true) return tr("Telefon kilitli, durdum. Kilidi yalnız sen açarsın.", "The phone is locked, so I stopped. Only you can unlock it.")
        return null
    }

    private fun service() = HermesAccessibilityService.instanceOrNull()

    override suspend fun screen(): BotScreen? = withContext(Dispatchers.IO) {
        val (root, pkg) = service()?.botSnapshot() ?: return@withContext null
        ScreenReader.read(root, pkg, label(pkg))
    }

    private fun label(pkg: String): String = when {
        pkg.contains("launcher", true) -> tr("Ana ekran", "Home screen")
        pkg.contains("permissioncontroller") -> tr("İzin penceresi", "Permission dialog")
        pkg.contains("settings.intelligence") -> tr("Ayarlar", "Settings")
        else -> runCatching { app.packageManager.run { getApplicationLabel(getApplicationInfo(pkg, 0)).toString() } }
            .getOrDefault(pkg.substringAfterLast('.'))
    }

    private fun launchable(): List<PhoneDevice.App> = runCatching {
        val pm = app.packageManager
        pm.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER), 0)
            .map { PhoneDevice.App(it.activityInfo.packageName, it.loadLabel(pm).toString()) }.distinctBy { it.pkg }
            .filterNot { it.pkg == app.packageName }
    }.getOrDefault(emptyList())

    override fun findApp(name: String): List<PhoneDevice.App> = match(name, launchable())

    override fun appNames(): List<String> = launchable().filterNot { PhoneUseWords.isClosedApp(it.pkg, it.name) }.map { it.name }.sorted()

    override suspend fun open(app: PhoneDevice.App): PhoneDevice.Result {
        val intent = this.app.packageManager.getLaunchIntentForPackage(app.pkg) ?: return PhoneDevice.Result(false, tr("açılamıyor", "can't be opened"))
        val ok = runCatching { (service() ?: this.app).startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED)) }.isSuccess
        // Yavaş açılan uygulamada ilk okuma eski ekranı görmesin.
        repeat(10) { if (service()?.botSnapshot()?.second == app.pkg) return PhoneDevice.Result(true, ""); delay(300) }
        return PhoneDevice.Result(ok, if (ok) "" else tr("açılamadı", "couldn't open"))
    }

    private suspend fun act(block: (HermesAccessibilityService) -> FullControl.Outcome): PhoneDevice.Result = withContext(Dispatchers.IO) {
        val s = service() ?: return@withContext PhoneDevice.Result(false, tr("erişilebilirlik servisi koptu", "accessibility service disconnected"))
        val o = block(s)
        PhoneDevice.Result(o.ok, o.text.take(160))
    }

    override suspend fun tap(item: ScreenItem, long: Boolean) = act { it.botTap(item.node ?: return@act FullControl.fail("öğe yok"), long) }
    override suspend fun type(item: ScreenItem, text: String) = act { it.botType(item.node ?: return@act FullControl.fail("öğe yok"), text) }
    override suspend fun submit(item: ScreenItem) = act { it.botEnter(item.node ?: return@act FullControl.fail("öğe yok")) }
    override suspend fun scroll(down: Boolean) = act { it.botScroll(down) }
    override suspend fun back() = act { if (it.global(FullControl.GlobalKind.BACK)) FullControl.done("") else FullControl.fail("olmadı") }
    override suspend fun home() = act { if (it.global(FullControl.GlobalKind.HOME)) FullControl.done("") else FullControl.fail("olmadı") }
}
