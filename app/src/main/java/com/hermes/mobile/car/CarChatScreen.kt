package com.hermes.mobile.car

import androidx.car.app.CarContext
import androidx.car.app.Screen
import androidx.car.app.constraints.ConstraintManager
import androidx.car.app.model.Action
import androidx.car.app.model.CarIcon
import androidx.car.app.model.ItemList
import androidx.car.app.model.ListTemplate
import androidx.car.app.model.MessageTemplate
import androidx.car.app.model.Row
import androidx.car.app.model.Template
import androidx.core.graphics.drawable.IconCompat
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import com.hermes.mobile.data.CarConversation
import com.hermes.mobile.data.CrashGuard
import com.hermes.mobile.data.HermesClient
import com.hermes.mobile.data.ServerProfileStore
import com.hermes.mobile.data.SessionMessage
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Araç ekranı — bir oturumun MESAJ AKIŞI.
 *
 * Gerçek `/api/sessions/{id}/messages` dökümünü sürüş sınırlarına uygun (`CONTENT_LIMIT_TYPE_LIST`)
 * olarak çizer; satıra dokununca sürüşe uyumlu okuma ekranı açılır.
 */
class CarMessagesScreen(
    carContext: CarContext,
    private val sessionId: String,
    private val sessionTitle: String?,
    profileId: String? = null,
) : Screen(carContext) {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate + CrashGuard.handler)
    private val store = ServerProfileStore(carContext)

    private var loading = true
    private var error: String? = null
    private var rows: List<CarChatLogic.Row> = emptyList()
    private var actionLine: String? = null
    private var lastAnswer: String? = null
    private var expectedProfileId: String? = profileId
    private val actions = MolaSessionActions(carContext, scope) { line -> actionLine = line; invalidate() }

    init {
        lifecycle.addObserver(object : DefaultLifecycleObserver {
            override fun onDestroy(owner: LifecycleOwner) {
                actions.release()
                scope.cancel()
            }
            override fun onStop(owner: LifecycleOwner) { actions.silence() }
        })
        refresh()
    }

    private fun refresh() {
        loading = true
        error = null
        rows = emptyList()
        lastAnswer = null
        invalidate()
        scope.launch {
            val loaded = runCatching {
                withContext(Dispatchers.IO) {
                    val profile = store.active() ?: error("Sunucu profili yok")
                    if (expectedProfileId != null && expectedProfileId != profile.id) {
                        error("Sunucu profili değişti; araçtaki oturumu yeniden seçin.")
                    }
                    if (profile.token.isBlank()) error("Sunucu anahtarı boş")
                    val messages = CarConversation.messagesFor(profile.id, sessionId)?.map {
                        SessionMessage(role = if (it.isUser) "user" else "assistant", content = it.text)
                    }?.takeIf { it.isNotEmpty() } ?: HermesClient(profile).sessionMessages(sessionId)
                    profile.id to messages
                }
            }
            withContext(Dispatchers.Main) {
                loaded.onSuccess { (profile, messages) ->
                    expectedProfileId = profile
                    rows = CarChatLogic.rows(messages)
                    lastAnswer = PanelContentLogic.lastAssistantMessage(messages)
                }.onFailure {
                    error = "Mesajlar alınamadı: ${it.message ?: "bilinmeyen hata"}"
                }
                loading = false
                invalidate()
            }
        }
    }

    // minCarApiLevel=1 ve metin başlıklı ActionStrip uyumu için Car API 1 builder metodları korunur
    @Suppress("DEPRECATION")
    override fun onGetTemplate(): Template {
        actionLine?.let { line ->
            return MessageTemplate.Builder(line)
                .setTitle("Hermes · Sesli yanıt")
                .setHeaderAction(Action.BACK)
                .addAction(
                    Action.Builder()
                        .setTitle(if (actions.reading) "Sustur" else "Son yanıtı oku")
                        .setOnClickListener { actions.readLastAnswer(lastAnswer) }
                        .build()
                )
                .addAction(
                    Action.Builder()
                        .setTitle("Akışa dön")
                        .setOnClickListener { actions.silence(); actionLine = null; refresh() }
                        .build()
                )
                .build()
        }

        if (loading || error != null || rows.isEmpty()) {
            val body = CarChatLogic.emptyText(loading, error)
            val builder = MessageTemplate.Builder(body)
                .setTitle(CarChatLogic.title(sessionTitle, sessionId))
                .setHeaderAction(Action.BACK)
                .setLoading(loading)
            if (!loading) {
                builder.addAction(
                    Action.Builder()
                        .setTitle("Yenile")
                        .setOnClickListener { refresh() }
                        .build()
                )
            }
            return builder.build()
        }

        val listLimit = runCatching {
            carContext.getCarService(ConstraintManager::class.java)
                .getContentLimit(ConstraintManager.CONTENT_LIMIT_TYPE_LIST)
        }.getOrDefault(6).coerceIn(1, CarChatLogic.MAX_ROWS)

        val list = ItemList.Builder().apply {
            rows.takeLast(listLimit).forEach { row ->
                addItem(
                    Row.Builder()
                        .setTitle(row.sender)
                        .addText(row.snippet)
                        .setOnClickListener {
                            screenManager.push(
                                CarMessageDetailScreen(carContext, CarChatLogic.title(sessionTitle, sessionId), row)
                            )
                        }
                        .build()
                )
            }
        }.build()

        return ListTemplate.Builder()
            .setTitle(CarChatLogic.title(sessionTitle, sessionId))
            .setSingleList(list)
            .setHeaderAction(Action.BACK)
            .setActionStrip(
                androidx.car.app.model.ActionStrip.Builder()
                    .addAction(
                        Action.Builder()
                            .setIcon(CarIcon.Builder(IconCompat.createWithResource(carContext, android.R.drawable.ic_lock_silent_mode_off)).build())
                            .setOnClickListener { actions.readLastAnswer(lastAnswer) }
                            .build()
                    )
                    .addAction(
                        Action.Builder()
                            .setIcon(CarIcon.Builder(IconCompat.createWithResource(carContext, android.R.drawable.ic_media_pause)).build())
                            .setOnClickListener { actions.stopSelected(expectedProfileId, sessionId) }
                            .build()
                    )
                    .addAction(
                        Action.Builder()
                            .setTitle("Yenile")
                            .setOnClickListener { refresh() }
                            .build()
                    )
                    .build()
            )
            .build()
    }
}

/**
 * Tek mesajın sürüşe uygun özeti ve sesli okuma ekranı.
 *
 * `LongMessageTemplate` Android Auto tarafından sürüş sırasında engellendiği için
 * `MessageTemplate` + sesli okuma düğmesi kullanılır.
 */
class CarMessageDetailScreen(
    carContext: CarContext,
    private val chatTitle: String,
    private val row: CarChatLogic.Row,
) : Screen(carContext) {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate + CrashGuard.handler)
    private var voiceStatus: String? = null
    private val actions = MolaSessionActions(carContext, scope) { line -> voiceStatus = line; invalidate() }

    init {
        lifecycle.addObserver(object : DefaultLifecycleObserver {
            override fun onStop(owner: LifecycleOwner) { actions.silence() }
            override fun onDestroy(owner: LifecycleOwner) {
                actions.release()
                scope.cancel()
            }
        })
    }

    @Suppress("DEPRECATION")
    override fun onGetTemplate(): Template {
        val body = voiceStatus ?: formatDrivingMessage(row.fullText)
        return MessageTemplate.Builder(body)
            .setTitle("${row.sender} · $chatTitle")
            .setHeaderAction(Action.BACK)
            .addAction(
                Action.Builder()
                    .setTitle(if (actions.reading) "Sustur" else "Sesli oku")
                    .setOnClickListener { actions.readLastAnswer(row.fullText) }
                    .build()
            )
            .build()
    }

    companion object {
        internal fun formatDrivingMessage(text: String, maxChars: Int = 360): String {
            val clean = text.replace(Regex("\\s+"), " ").trim()
            if (clean.length <= maxChars) return clean.ifEmpty { "—" }
            val cut = clean.take(maxChars)
            val space = cut.lastIndexOf(' ')
            val head = if (space > maxChars / 2) cut.take(space) else cut
            return head.trimEnd() + "…"
        }
    }
}
