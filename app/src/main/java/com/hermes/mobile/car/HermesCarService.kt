package com.hermes.mobile.car

import android.content.Intent
import androidx.car.app.CarAppService
import androidx.car.app.CarContext
import androidx.car.app.Screen
import androidx.car.app.Session
import androidx.car.app.constraints.ConstraintManager
import androidx.car.app.model.Action
import androidx.car.app.model.ItemList
import androidx.car.app.model.ListTemplate
import androidx.car.app.model.MessageTemplate
import androidx.car.app.model.Row
import androidx.car.app.model.Template
import androidx.car.app.validation.HostValidator
import com.hermes.mobile.R
import com.hermes.mobile.data.CrashGuard
import com.hermes.mobile.data.HermesClient
import com.hermes.mobile.data.HermesSession
import com.hermes.mobile.data.ServerProfileStore
import com.hermes.mobile.data.SettingsStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Android Auto screen and direct car-microphone Hermes assistant. */
class HermesCarService : CarAppService() {

    override fun createHostValidator(): HostValidator =
        HostValidator.Builder(this)
            .addAllowedHosts(R.array.hermes_car_hosts_allowlist)
            .build()

    override fun onCreateSession(): Session = object : Session() {
        override fun onCreateScreen(intent: Intent): Screen {
            val fullScreenDriving = runCatching { SettingsStore(carContext).current().molaFullScreenDriving }.getOrDefault(true)
            return if (fullScreenDriving) {
                HermesPanelScreen(carContext, fullScreenDriving = true)
            } else {
                HermesCarScreen(carContext)
            }
        }
    }
}

/**
 * Araç ekranı — sunucu durumu ve canlı oturumlar.
 *
 * Sürüşte okunabilirlik için her satır tek satırlık özet; ayrıntı yok.
 */
class HermesCarScreen(carContext: CarContext) : Screen(carContext) {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO + CrashGuard.handler)
    private val store = ServerProfileStore(carContext)

    private var voiceLine: String? = null
    private val voice = CarVoiceSession(carContext) { line, _ ->
        voiceLine = line
        android.os.Handler(android.os.Looper.getMainLooper()).post { invalidate() }
    }

    private var loading = true
    private var error: String? = null
    private var statusLine = ""
    private var systemLine = ""
    private var sessionLines: List<HermesSession> = emptyList()
    private var sessionProfileId: String? = null

    init {
        lifecycle.addObserver(object : androidx.lifecycle.DefaultLifecycleObserver {
            override fun onDestroy(owner: androidx.lifecycle.LifecycleOwner) {
                voice.release()
                scope.cancel()
            }
        })
        refresh()
    }

    private fun isFullScreenDriving(): Boolean =
        runCatching { SettingsStore(carContext).current().molaFullScreenDriving }.getOrDefault(true)

    private fun refresh() {
        scope.launch {
            val profile = runCatching { store.active() }.getOrNull()
            if (profile == null || profile.token.isBlank()) {
                withContext(Dispatchers.Main) {
                    loading = false
                    error = "Hermes'i telefonda açıp sunucu adresini, anahtarını ve EMA bağlantısını tamamla."
                    invalidate()
                }
                return@launch
            }

            val client = HermesClient(profile)
            val result = runCatching {
                val status = client.status()
                val stats = runCatching { client.systemStats() }.getOrNull()
                val sessions = runCatching { client.sessions() }.getOrDefault(emptyList())

                Triple(
                    "Gateway ${status.gatewayState} · v${status.version} · ${status.activeAgents} ajan",
                    stats?.let { "CPU %${it.cpuPercent.toInt()} · RAM %${it.memory.percent.toInt()} · Disk %${it.disk.percent.toInt()}" }
                        ?: "Sistem istatistikleri alınamadı",
                    sessions.filter { it.isActive }.take(5),
                )
            }
            withContext(Dispatchers.Main) {
                result.onSuccess { (status, system, sessions) ->
                    statusLine = status
                    systemLine = system
                    sessionLines = sessions
                    sessionProfileId = profile.id
                    error = null
                }.onFailure {
                    error = "Sunucuya ulaşılamadı. Telefonun ağını ve Hermes sunucu profilini kontrol et."
                }
                loading = false
                invalidate()
            }
        }
    }

    // minCarApiLevel=1 ve metin başlıklı ActionStrip uyumu için Car API 1 builder metodları korunur
    @Suppress("DEPRECATION")
    override fun onGetTemplate(): Template {
        val fullScreenDriving = isFullScreenDriving()
        val headerAction = if (runCatching { screenManager.screenStack.size }.getOrDefault(1) > 1) {
            Action.BACK
        } else {
            Action.APP_ICON
        }
        voiceLine?.let { line ->
            return MessageTemplate.Builder(line).setTitle("Hermes · Ses").setHeaderAction(headerAction)
                .addAction(Action.Builder().setTitle(if (voice.busy) "İptal" else "Konuş")
                    .setOnClickListener { voice.toggle() }.build())
                .addAction(Action.Builder().setTitle("Durum")
                    .setOnClickListener { voice.cancel(); voiceLine = null; invalidate() }.build())
                .build()
        }
        if (loading) {
            return MessageTemplate.Builder("Hermes'e bağlanılıyor…")
                .setTitle("Hermes")
                .setHeaderAction(headerAction)
                .setLoading(true)
                .setActionStrip(molaActions(fullScreenDriving))
                .build()
        }

        error?.let { message ->
            return MessageTemplate.Builder(message)
                .setTitle("Hermes")
                .setHeaderAction(headerAction)
                .setActionStrip(molaActions(fullScreenDriving))
                .addAction(Action.Builder().setTitle("Konuş").setOnClickListener { startCarVoice() }.build())
                .addAction(
                    Action.Builder()
                        .setTitle("Yeniden dene")
                        .setOnClickListener { loading = true; invalidate(); refresh() }
                        .build()
                )
                .build()
        }

        val listLimit = runCatching {
            carContext.getCarService(ConstraintManager::class.java)
                .getContentLimit(ConstraintManager.CONTENT_LIMIT_TYPE_LIST)
        }.getOrDefault(6).coerceIn(3, 12)

        var added = 0
        val list = ItemList.Builder().apply {
            if (!fullScreenDriving && added < listLimit) {
                addItem(Row.Builder().setTitle("Telefonu Kullan · Mola")
                    .addText("Ekran paylaşımı ve telefon kontrolü")
                    .setOnClickListener { screenManager.push(MirrorScreen(carContext)) }.build())
                added++
            }
            if (added < listLimit) {
                addItem(
                    Row.Builder()
                        .setTitle(if (fullScreenDriving) "Mola Tam Ekran · Sürüş Kipi" else "Hermes sohbet paneli")
                        .addText(
                            if (fullScreenDriving) "Tam ekran Mola paneli · YouTube ve telefon gizli · sürüşte kesintisiz"
                            else "Telefon yansıtması yok · panel doğrudan araç ekranında"
                        )
                        .setOnClickListener {
                            if (fullScreenDriving && runCatching { screenManager.screenStack.size }.getOrDefault(1) > 1) {
                                screenManager.pop()
                            } else {
                                screenManager.push(HermesPanelScreen(carContext, fullScreenDriving = fullScreenDriving))
                            }
                        }
                        .build()
                )
                added++
            }
            if (added < listLimit) {
                addItem(Row.Builder().setTitle("Hermes Asistan")
                    .addText("Araç mikrofonuyla Hermes’e sor")
                    .setOnClickListener { startCarVoice() }.build())
                added++
            }
            if (added < listLimit) {
                addItem(
                    Row.Builder()
                        .setTitle("Durum")
                        .addText(statusLine)
                        .addText(systemLine)
                        .setOnClickListener { loading = true; invalidate(); refresh() }
                        .build()
                )
                added++
            }
            val remaining = (listLimit - added).coerceAtLeast(0)
            if (remaining > 0) {
                if (sessionLines.isEmpty()) {
                    addItem(Row.Builder().setTitle("Etkin oturum yok").build())
                } else {
                    sessionLines.take(remaining).forEach { session ->
                        addItem(
                            Row.Builder()
                                .setTitle(CarChatLogic.title(session.serverTitle ?: session.title, session.id))
                                .addText(
                                    listOfNotNull(
                                        "${session.messageCount} mesaj",
                                        session.preview?.takeIf { it.isNotBlank() }?.let { CarChatLogic.snippet(it) },
                                    ).joinToString(" · ")
                                )
                                .setOnClickListener {
                                    screenManager.push(
                                        CarMessagesScreen(carContext, session.id, session.serverTitle ?: session.title, sessionProfileId)
                                    )
                                }
                                .build()
                        )
                    }
                }
            }
        }.build()

        return ListTemplate.Builder()
            .setTitle(if (fullScreenDriving) "Hermes · Mola Sürüş" else "Hermes")
            .setSingleList(list)
            .setHeaderAction(headerAction)
            .setActionStrip(
                androidx.car.app.model.ActionStrip.Builder()
                    .addAction(
                        Action.Builder()
                            .setTitle("Konuş")
                            .setOnClickListener { startCarVoice() }
                            .build()
                    )
                    .build()
            )
            .build()
    }

    private fun startCarVoice() { voice.toggle() }

    private fun molaActions(fullScreenDriving: Boolean) = androidx.car.app.model.ActionStrip.Builder().apply {
        if (fullScreenDriving) {
            addAction(Action.Builder().setTitle("Mola Tam Ekran").setOnClickListener {
                screenManager.push(HermesPanelScreen(carContext, fullScreenDriving = true))
            }.build())
        } else {
            addAction(Action.Builder().setTitle("Telefonu kullan").setOnClickListener {
                screenManager.push(MirrorScreen(carContext))
            }.build())
        }
    }.build()
}
