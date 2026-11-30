package com.hermes.mobile.car

import android.content.Context
import android.graphics.Rect
import android.hardware.display.DisplayManager
import com.hermes.mobile.data.HermesClient
import com.hermes.mobile.data.HermesSession
import com.hermes.mobile.data.ServerProfileStore
import com.hermes.mobile.data.SessionMessage
import com.hermes.mobile.data.CarConversation
import com.hermes.mobile.data.SettingsStore
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Pixel safe-area insets computed from Android Auto's stableArea / visibleArea callbacks. */
data class PanelSafeInsets(
    val leftPx: Int = 0,
    val topPx: Int = 0,
    val rightPx: Int = 0,
    val bottomPx: Int = 0,
)

/** NavigationTemplate action kinds built for HermesPanelScreen (strictly <= 4 actions). */
enum class PanelActionKind { BACK, SPEAK, SESSIONS, READ_ANSWER, STOP_SESSION, REFRESH }

/** A private presentation renders only Hermes content, without screen capture. */
internal object PanelContentLogic {
    // Mola's flags=10 means PRESENTATION (2) | OWN_CONTENT_ONLY (8), not PUBLIC (1).
    const val DISPLAY_FLAGS = DisplayManager.VIRTUAL_DISPLAY_FLAG_PRESENTATION or
        DisplayManager.VIRTUAL_DISPLAY_FLAG_OWN_CONTENT_ONLY

    /** Car App Library hard limit for NavigationTemplate ActionStrip. */
    const val MAX_NAVIGATION_ACTIONS = 4

    /**
     * Computes safe-area padding in pixels from Android Auto's [stableArea] (preferred)
     * or [visibleArea], clamped to at most 1/3 of each surface dimension so a malformed
     * host rect can never collapse readable driving content.
     */
    fun computeSafeInsets(
        surfaceWidth: Int,
        surfaceHeight: Int,
        visibleArea: Rect?,
        stableArea: Rect?,
    ): PanelSafeInsets {
        if (surfaceWidth <= 0 || surfaceHeight <= 0) return PanelSafeInsets()
        val rect = stableArea?.takeIf { it.width() > 0 && it.height() > 0 }
            ?: visibleArea?.takeIf { it.width() > 0 && it.height() > 0 }
            ?: return PanelSafeInsets()
        val maxH = surfaceWidth / 3
        val maxV = surfaceHeight / 3
        return PanelSafeInsets(
            leftPx = rect.left.coerceIn(0, maxH),
            topPx = rect.top.coerceIn(0, maxV),
            rightPx = (surfaceWidth - rect.right).coerceIn(0, maxH),
            bottomPx = (surfaceHeight - rect.bottom).coerceIn(0, maxV),
        )
    }

    /**
     * Returns the ordered actions for [HermesPanelScreen]'s NavigationTemplate ActionStrip.
     * Always bounded to at most [MAX_NAVIGATION_ACTIONS] (4) to satisfy CAL driving constraints.
     */
    fun navigationActions(
        fullScreenDriving: Boolean,
        stackDepth: Int,
        hasAssistantAnswer: Boolean,
        hasActiveSession: Boolean,
    ): List<PanelActionKind> {
        val list = mutableListOf<PanelActionKind>()
        if (fullScreenDriving && stackDepth <= 1) {
            list += PanelActionKind.SPEAK
            list += PanelActionKind.SESSIONS
            if (hasAssistantAnswer) list += PanelActionKind.READ_ANSWER
            list += PanelActionKind.REFRESH
        } else {
            list += PanelActionKind.BACK
            list += PanelActionKind.SPEAK
            if (hasAssistantAnswer) {
                list += PanelActionKind.READ_ANSWER
            } else if (hasActiveSession && !fullScreenDriving) {
                list += PanelActionKind.STOP_SESSION
            }
            list += PanelActionKind.REFRESH
        }
        return list.take(MAX_NAVIGATION_ACTIONS)
    }

    fun session(sessions: List<HermesSession>, selectedId: String?): HermesSession? =
        if (selectedId != null) sessions.firstOrNull { it.id == selectedId }
        else sessions.filter { it.isActive && it.id.isNotBlank() }.maxByOrNull { it.startedAt ?: 0.0 }

    fun lastMessage(messages: List<SessionMessage>): String? = messages.lastOrNull {
        (it.isAssistant || it.isUser) && !it.content.isNullOrBlank()
    }?.content?.replace(Regex("\\s+"), " ")?.trim()?.take(400)

    fun lastAssistantMessage(messages: List<SessionMessage>): String? =
        lastMessage(messages.filter { it.isAssistant })

    fun savedSession(profileId: String, saved: String): String? =
        saved.takeIf { it.startsWith("$profileId|") }?.substringAfter('|')?.takeIf { it.isNotBlank() }
}

enum class PanelConnection { Loading, NoProfile, NoKey, Connected, Unavailable }

/** Read-only, profile-scoped source shared by the phone preview and car display. */
internal class HermesPanelDataSource(context: Context, private val selectedId: String? = null) {
    private val store = ServerProfileStore(context.applicationContext)
    private val settings = SettingsStore(context.applicationContext)
    private var selectedProfileId: String? = null

    suspend fun load(): PanelState = withContext(Dispatchers.IO) {
        val profile = try {
            store.active()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            return@withContext PanelState(loaded = true, connection = PanelConnection.Unavailable)
        } ?: return@withContext PanelState(
            loaded = true, connection = PanelConnection.NoProfile,
        )
        val desiredId = selectedId ?: PanelContentLogic.savedSession(profile.id, settings.current().lastSession)
        if (selectedId != null) {
            if (selectedProfileId != null && selectedProfileId != profile.id) {
                return@withContext PanelState(loaded = true, selectedSession = true, connection = PanelConnection.Unavailable)
            }
            selectedProfileId = profile.id
        }
        val initial = PanelState(
            server = profile.name, url = profile.baseUrl, hasToken = profile.token.isNotBlank(),
            loaded = true, selectedSession = desiredId != null, profileId = profile.id,
        )
        if (profile.token.isBlank()) return@withContext initial.copy(connection = PanelConnection.NoKey)
        val client = HermesClient(profile)
        try {
            val session = PanelContentLogic.session(client.sessions(), desiredId)
            val messages = if (session != null) {
                try {
                    CarConversation.messagesFor(profile.id, session.id)?.map {
                        SessionMessage(role = if (it.isUser) "user" else "assistant", content = it.text)
                    }?.takeIf { it.isNotEmpty() } ?: client.sessionMessages(session.id)
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    return@withContext initial.copy(
                        connection = PanelConnection.Connected,
                        activeSession = session.serverTitle?.takeIf { it.isNotBlank() } ?: session.title,
                        activeSessionId = session.id,
                        messageUnavailable = true,
                    )
                }
            } else emptyList()
            initial.copy(
                connection = PanelConnection.Connected,
                activeSession = session?.let { it.serverTitle?.takeIf(String::isNotBlank) ?: it.title },
                activeSessionId = session?.id,
                lastMessage = PanelContentLogic.lastMessage(messages),
                lastAssistantMessage = PanelContentLogic.lastAssistantMessage(messages),
            )
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            // Do not retain another profile/session's last message or expose response bodies.
            initial.copy(connection = PanelConnection.Unavailable)
        }
    }
}
