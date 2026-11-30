package com.hermes.mobile

import android.app.Application
import android.graphics.Rect
import android.net.Uri
import androidx.car.app.HostInfo
import com.hermes.mobile.car.CarMessageDetailScreen
import com.hermes.mobile.car.HermesCarService
import com.hermes.mobile.car.PanelActionKind
import com.hermes.mobile.car.PanelContentLogic
import com.hermes.mobile.car.PanelSafeInsets
import com.hermes.mobile.data.BotEventType
import com.hermes.mobile.ui.bots.BotMascotMood
import com.hermes.mobile.data.GatewayEvent
import com.hermes.mobile.data.LiveBotEvent
import com.hermes.mobile.data.LiveBotEventStore
import com.hermes.mobile.data.PhoneBridgeService
import com.hermes.mobile.data.ServerProfile
import com.hermes.mobile.data.SubagentActivity
import com.hermes.mobile.data.WhatsAppArchiveStore
import com.hermes.mobile.data.mergeSubagentSnapshot
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.nio.file.Files
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class HermesV64AuditAndAutoTest {

    @Test
    fun `car host allowlist includes AA 18 rotated cert and still rejects untrusted host`() {
        val app = RuntimeEnvironment.getApplication()
        val entries = app.resources.getStringArray(R.array.hermes_car_hosts_allowlist).toList()
        assertTrue(
            "Android Auto 18.0 rotated cert must be allowlisted",
            entries.any {
                it.contains("1ca8dcc0bed3cbd872d2cb791200c0292ca9975768a82d676b8b424fb65b5295", ignoreCase = true) &&
                    it.contains("com.google.android.projection.gearhead")
            },
        )
        assertTrue(
            "Standard Gearhead release cert must remain allowlisted",
            entries.any {
                it.contains("fdb00c43dbde8b51cb312aa81d3b5fa17713adb94b28f598d77f8eb89daceedf", ignoreCase = true)
            },
        )
        val controller = Robolectric.buildService(HermesCarService::class.java).create()
        try {
            assertFalse(controller.get().createHostValidator().isValidHost(HostInfo("untrusted.example.host", 99999)))
        } finally {
            controller.destroy()
        }
    }

    @Test
    fun `navigation template action strip never exceeds CAL limit of 4 in any mode`() {
        for (fullScreen in listOf(true, false)) {
            for (depth in listOf(1, 2, 3)) {
                for (hasAnswer in listOf(true, false)) {
                    for (hasSession in listOf(true, false)) {
                        val actions = PanelContentLogic.navigationActions(fullScreen, depth, hasAnswer, hasSession)
                        assertTrue(
                            "Expected <= 4 actions for ($fullScreen,$depth,$hasAnswer,$hasSession), got ${actions.size}",
                            actions.size <= PanelContentLogic.MAX_NAVIGATION_ACTIONS,
                        )
                        assertTrue(PanelActionKind.SPEAK in actions)
                        if (fullScreen && depth <= 1) {
                            assertTrue(PanelActionKind.SESSIONS in actions)
                            assertFalse(PanelActionKind.BACK in actions)
                        } else {
                            assertTrue(PanelActionKind.BACK in actions)
                        }
                    }
                }
            }
        }
    }

    @Test
    fun `safe insets honor stable area fall back to visible area and clamp extreme rects`() {
        val stable = PanelContentLogic.computeSafeInsets(
            surfaceWidth = 1280,
            surfaceHeight = 720,
            visibleArea = Rect(0, 40, 1280, 720),
            stableArea = Rect(100, 80, 1200, 680),
        )
        assertEquals(PanelSafeInsets(leftPx = 100, topPx = 80, rightPx = 80, bottomPx = 40), stable)

        val fallback = PanelContentLogic.computeSafeInsets(
            surfaceWidth = 1280,
            surfaceHeight = 720,
            visibleArea = Rect(60, 50, 1240, 700),
            stableArea = Rect(0, 0, 0, 0),
        )
        assertEquals(PanelSafeInsets(leftPx = 60, topPx = 50, rightPx = 40, bottomPx = 20), fallback)

        val clamped = PanelContentLogic.computeSafeInsets(
            surfaceWidth = 900,
            surfaceHeight = 600,
            visibleArea = null,
            stableArea = Rect(450, 300, 460, 310),
        )
        assertEquals(PanelSafeInsets(leftPx = 300, topPx = 200, rightPx = 300, bottomPx = 200), clamped)
    }

    @Test
    fun `driving message detail formats text cleanly without parked-only template`() {
        assertEquals("Kısa yanıt", CarMessageDetailScreen.formatDrivingMessage("  Kısa\n  yanıt  "))
        val longText = (1..80).joinToString(" ") { "kelime$it" }
        val formatted = CarMessageDetailScreen.formatDrivingMessage(longText, maxChars = 120)
        assertTrue(formatted.endsWith("…"))
        assertTrue(formatted.length <= 121)
    }

    @Test
    fun `phone bridge candidates include lan proxy and direct fallback and detect terminal http codes`() {
        val profile = ServerProfile(
            id = "p1",
            name = "Ev",
            baseUrl = "http://192.168.1.101:9150",
            remoteUrl = "https://hermes.example.com",
            token = "tok",
        )
        val candidates = PhoneBridgeService.bridgeCandidates(profile)
        assertTrue(candidates.any { it == "ws://192.168.1.101:9120/phone-bridge/phone" })
        assertTrue(candidates.any { it == "ws://192.168.1.101:9180/phone" })
        assertTrue(candidates.any { it == "wss://hermes.example.com/phone-bridge/phone" })

        assertTrue(PhoneBridgeService.isTerminalBridgeHttpCode(401))
        assertTrue(PhoneBridgeService.isTerminalBridgeHttpCode(403))
        assertTrue(PhoneBridgeService.isTerminalBridgeHttpCode(404))
        assertFalse(PhoneBridgeService.isTerminalBridgeHttpCode(502))
        assertFalse(PhoneBridgeService.isTerminalBridgeHttpCode(503))
        assertFalse(PhoneBridgeService.isTerminalBridgeHttpCode(null))
    }

    @Test
    fun `share proxy rejects file scheme and own package authorities`() {
        val pkg = "com.hermes.mobile.v3"
        assertFalse(ShareProxyActivity.isSafeExternalShareUri(Uri.parse("file:///data/data/$pkg/shared_prefs/a.xml"), pkg))
        assertFalse(ShareProxyActivity.isSafeExternalShareUri(Uri.parse("content://$pkg.fileprovider/files/secret.txt"), pkg))
        assertFalse(ShareProxyActivity.isSafeExternalShareUri(Uri.parse("content://$pkg/private"), pkg))
        assertTrue(ShareProxyActivity.isSafeExternalShareUri(Uri.parse("content://com.whatsapp.provider.media/item/42"), pkg))
    }

    @Test
    fun `live bot event store preserves repeated tokens handles negative offset and seals thinking`() {
        LiveBotEventStore.clear()
        try {
            val base = LiveBotEvent(
                id = "msg_s1_turn_1",
                sessionId = "s1",
                botName = "Hermes",
                mood = BotMascotMood.WORKING,
                type = BotEventType.BOT_MESSAGE,
                title = "Mesaj üretiyor",
                content = "1",
                isStreaming = true,
            )
            LiveBotEventStore.appendOrUpdate(base)
            repeat(3) {
                LiveBotEventStore.appendOrUpdate(base.copy(content = "0"))
            }
            assertEquals("1000", LiveBotEventStore.events.value.first { it.id == "msg_s1_turn_1" }.content)

            // Negative offset must not throw StringIndexOutOfBoundsException.
            LiveBotEventStore.appendOrUpdate(base.copy(content = "!"), offset = -5)
            assertEquals("1000!", LiveBotEventStore.events.value.first { it.id == "msg_s1_turn_1" }.content)

            // Active thinking closes on message.complete.
            LiveBotEventStore.processGatewayEvent(
                GatewayEvent("thinking.delta", "s1", Json.parseToJsonElement("""{"text":"düşünce"}""").jsonObject),
            )
            assertTrue(LiveBotEventStore.events.value.first { it.id == "think_s1_active" }.isStreaming)
            LiveBotEventStore.processGatewayEvent(
                GatewayEvent("message.complete", "s1", Json.parseToJsonElement("""{"text":"bitti"}""").jsonObject),
            )
            assertFalse(LiveBotEventStore.events.value.first { it.id == "think_s1_active" }.isStreaming)
        } finally {
            LiveBotEventStore.clear()
        }
    }

    @Test
    fun `subagent snapshot merge preserves delegation summary when error is absent`() {
        val prev = listOf(SubagentActivity(id = "d1:0", status = "running", summary = "İlk özet"))
        val snap = Json.parseToJsonElement(
            """{"delegations":[{"delegation_id":"d1","task_index":0,"status":"completed","summary":"Görev tamamlandı"}]}""",
        ).jsonObject
        val merged = mergeSubagentSnapshot(prev, snap)
        assertEquals("Görev tamamlandı", merged.single().summary)
    }

    @Test
    fun `whatsapp archive keeps docx attachments intact instead of unzipping office xml`() {
        val root = Files.createTempDirectory("wa-docx-test").toFile()
        try {
            val store = WhatsAppArchiveStore(root)
            val chat = "5.11.2026 12:34 - Ada: Rapor ekte"
            val docxBytes = ByteArrayOutputStream().apply {
                ZipOutputStream(this).use { z ->
                    z.putNextEntry(ZipEntry("[Content_Types].xml"))
                    z.write("<Types/>".toByteArray())
                    z.closeEntry()
                    z.putNextEntry(ZipEntry("word/document.xml"))
                    z.write("<w:document/>".toByteArray())
                    z.closeEntry()
                }
            }.toByteArray()
            val info = store.importFiles(
                listOf(
                    "chat.txt" to { ByteArrayInputStream(chat.toByteArray()) },
                    "rapor.docx" to { ByteArrayInputStream(docxBytes) },
                ),
                "Docx testi",
            )
            assertEquals(1, info.messages)
            assertEquals(1, info.attachments)
        } finally {
            root.deleteRecursively()
        }
    }
}
