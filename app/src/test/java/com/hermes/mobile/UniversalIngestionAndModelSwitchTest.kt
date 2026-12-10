package com.hermes.mobile

import com.hermes.mobile.data.AddressHealth
import com.hermes.mobile.data.GatewayWsClient
import com.hermes.mobile.data.IncomingDocumentInspector
import com.hermes.mobile.data.IncomingDocumentInspector.DetectedKind
import com.hermes.mobile.data.ServerProfile
import com.hermes.mobile.data.ShareBatchHandoff
import com.hermes.mobile.data.StagedIncomingItem
import com.hermes.mobile.ui.buildAttachmentMetaLine
import com.hermes.mobile.ui.buildAttachmentQuickPrompts
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okio.ByteString
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.FileOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class UniversalIngestionAndModelSwitchTest {

    @get:Rule
    val tmp = TemporaryFolder()

    @After
    fun tearDown() {
        AddressHealth.onNetworkInterfaceChanged(false)
        AddressHealth.clear()
        ShareBatchHandoff.clearForTests()
    }

    @Test
    fun `whatsapp bin kılığındaki imzalı udf gerçek uzantı ve esas numarasıyla kurtarılır`() {
        val f = tmp.newFile("DOC-20261210-WA0005.bin")
        ZipOutputStream(FileOutputStream(f)).use { zos ->
            zos.putNextEntry(ZipEntry("content.xml"))
            zos.write(
                """<?xml version="1.0" encoding="UTF-8"?><template format_id="1.8"><content><![CDATA[ANTALYA 3. ASLİYE HUKUK MAHKEMESİ Esas No: 2026/145 Bilirkişi Ek Raporu]]></content></template>"""
                    .toByteArray(Charsets.UTF_8)
            )
            zos.closeEntry()
            zos.putNextEntry(ZipEntry("sign.sgn"))
            zos.write(byteArrayOf(0x30, 0x82.toByte(), 0x01, 0x0A))
            zos.closeEntry()
        }

        val inspected = IncomingDocumentInspector.inspect(
            file = f,
            rawDisplayName = "DOC-20261210-WA0005.bin",
            declaredMime = "application/octet-stream",
        )
        assertEquals(DetectedKind.SIGNED_UDF, inspected.kind)
        assertEquals("DOC-20261210-WA0005.udf", inspected.displayName)
        assertEquals("application/udf", inspected.mimeType)
        assertTrue("Esas ipucu bekleniyordu: ${inspected.contextHint}", inspected.contextHint.orEmpty().contains("2026/145"))
        assertFalse(IncomingDocumentInspector.shouldAttachAsVisionImage(inspected))
    }

    @Test
    fun `pdf docx tiff rar ve whatsapp ogg ses kaydı sihirli bayt ile tanınır ve türkçe ad korunur`() {
        val pdf = tmp.newFile("wa_pdf.bin").apply {
            writeBytes("%PDF-1.7\n1 0 obj\n<<>>\nendobj".toByteArray(Charsets.US_ASCII))
        }
        val inspPdf = IncomingDocumentInspector.inspect(pdf, "Bilirkişi Keşif Tutanağı (Ek).bin", "application/octet-stream")
        assertEquals(DetectedKind.PDF, inspPdf.kind)
        assertEquals("Bilirkişi Keşif Tutanağı (Ek).pdf", inspPdf.displayName)
        assertEquals("Bilirkisi_Kesif_Tutanagi_Ek_.pdf", inspPdf.safeServerName)

        val ogg = tmp.newFile("ptt.dat").apply {
            writeBytes(byteArrayOf('O'.code.toByte(), 'g'.code.toByte(), 'g'.code.toByte(), 'S'.code.toByte(), 0, 2, 0, 0))
        }
        val inspOgg = IncomingDocumentInspector.inspect(ogg, "PTT-20261210-WA0009", "application/octet-stream")
        assertEquals(DetectedKind.OGG_OPUS, inspOgg.kind)
        assertEquals("PTT-20261210-WA0009.ogg", inspOgg.displayName)
        assertEquals("audio/ogg", inspOgg.mimeType)

        val rar = tmp.newFile("archive.bin").apply {
            writeBytes(byteArrayOf('R'.code.toByte(), 'a'.code.toByte(), 'r'.code.toByte(), '!'.code.toByte(), 0x1A, 0x07, 0x01, 0x00))
        }
        val inspRar = IncomingDocumentInspector.inspect(rar, "21.10.2026.bin", null)
        assertEquals(DetectedKind.RAR, inspRar.kind)
        assertEquals("21.10.2026.rar", inspRar.displayName)

        val tiff = tmp.newFile("kroki.bin").apply {
            writeBytes(byteArrayOf('I'.code.toByte(), 'I'.code.toByte(), 42, 0, 8, 0, 0, 0))
        }
        val inspTiff = IncomingDocumentInspector.inspect(tiff, "Fen_Krokisi", null)
        assertEquals(DetectedKind.TIFF, inspTiff.kind)
        assertEquals("Fen_Krokisi.tif", inspTiff.displayName)
        assertFalse("TIFF çok sayfalı evrak olduğu için File yolundan gitmeli", IncomingDocumentInspector.shouldAttachAsVisionImage(inspTiff))
    }

    @Test
    fun `whatsapp zip sohbet dışa aktarımı kapsayıcı içinden otomatik tanınır`() {
        val waZip = tmp.newFile("WhatsApp_Chat.zip")
        ZipOutputStream(FileOutputStream(waZip)).use { zos ->
            zos.putNextEntry(ZipEntry("WhatsApp Chat with Heyet.txt"))
            zos.write("10.12.2026 14:22 - Gökhan: Keşif tutanağını gönderdim\n10.12.2026 14:23 - Üye: Aldım inceleyeceğim".toByteArray(Charsets.UTF_8))
            zos.closeEntry()
            zos.putNextEntry(ZipEntry("DOC-20261210-WA0001.pdf"))
            zos.write("%PDF-1.5 test".toByteArray(Charsets.US_ASCII))
            zos.closeEntry()
        }
        val inspected = IncomingDocumentInspector.inspect(waZip, "WhatsApp Chat with Heyet.zip", "application/zip")
        assertEquals(DetectedKind.WHATSAPP_ZIP, inspected.kind)
        assertTrue(inspected.contextHint.orEmpty().contains("WhatsApp sohbet arşivi"))
    }

    @Test
    fun `çoklu dosya batch handoff tek kullanımlık nonce ile çalışır ve akıllı aksiyon çipleri üretir`() {
        val items = listOf(
            StagedIncomingItem("/tmp/a.udf", "Rapor.udf", "application/udf", 245_760L, isVisionImage = false, contextHint = "İmzalı UYAP UDF · Esas: 2026/10"),
            StagedIncomingItem("/tmp/b.ogg", "Ses_Notu.ogg", "audio/ogg", 82_000L, isVisionImage = false, contextHint = "WhatsApp/OGG ses kaydı"),
        )
        val batchId = ShareBatchHandoff.issue(items)
        val consumed = ShareBatchHandoff.consume(batchId)
        assertNotNull(consumed)
        assertEquals(2, consumed!!.size)
        assertNull("Tek kullanımlık batch ikinci kez tüketilememeli", ShareBatchHandoff.consume(batchId))

        val pending = consumed.map {
            PendingAttachment(
                label = it.displayName,
                kind = AttachmentKind.File,
                uploading = false,
                localPath = it.stagedPath,
                sizeBytes = it.sizeBytes,
                mime = it.mimeType,
                contextHint = it.contextHint,
            )
        }
        assertTrue(pending.all { it.ready })
        val meta = buildAttachmentMetaLine(pending.first())
        assertTrue("Boyut ve UDF ipucu görünmeli: $meta", meta.contains("240 KB") && meta.contains("Esas: 2026/10"))

        val chips = buildAttachmentQuickPrompts(pending).map { it.first }
        assertTrue(chips.any { it.contains("Ses Kaydını Çözümle") })
        assertTrue(chips.any { it.contains("Evrakları Özetle") })
    }

    @Test
    fun `hücresel ağda genel https adresi özel lan adresinin önüne geçer eve dönünce sıfırlanır`() {
        val lan = "http://192.168.1.101:9120"
        val remote = "https://hermes.winterfell07.keenetic.pro"

        // Ev Wi-Fi: tercih edilen LAN önde
        AddressHealth.onNetworkInterfaceChanged(isCellularOnly = false)
        assertEquals(listOf(lan, remote), AddressHealth.plan("p1", listOf(lan, remote), preferred = lan))

        // 5G / Hücresel (Wi-Fi ve VPN yok): genel HTTPS anında en öne geçer (10 sn LAN zaman aşımı önlenir!)
        AddressHealth.onNetworkInterfaceChanged(isCellularOnly = true)
        assertEquals(listOf(remote, lan), AddressHealth.plan("p1", listOf(lan, remote), preferred = lan))
    }

    @Test
    fun `hermes-gateway-v1 session mutate model seçimi onay koruması dahil eksiksiz çalışır`() = runBlocking {
        val sentFrames = mutableListOf<String>()
        var listenerRef: WebSocketListener? = null
        var socketRef: WebSocket? = null
        val json = Json { ignoreUnknownKeys = true }

        val client = GatewayWsClient(
            profile = ServerProfile(name = "Mac", baseUrl = "http://192.168.1.101:9120", token = "tok"),
            webSocketFactory = { req, listener ->
                listenerRef = listener
                val ws = object : WebSocket {
                    override fun request(): Request = req
                    override fun queueSize(): Long = 0L
                    override fun send(bytes: ByteString): Boolean = true
                    override fun close(code: Int, reason: String?): Boolean = true
                    override fun cancel() = Unit
                    override fun send(text: String): Boolean {
                        sentFrames += text
                        val obj = json.parseToJsonElement(text).jsonObject
                        val id = obj["id"]?.jsonPrimitive?.content ?: return true
                        val method = obj["method"]?.jsonPrimitive?.content.orEmpty()
                        val params = obj["params"]?.jsonObject
                        when (method) {
                            "session.resume" -> {
                                listener.onMessage(
                                    this,
                                    """{"jsonrpc":"2.0","id":"$id","result":{"session_id":"local-sess-1","revision":7,"execution_generation":2,"info":{"desktop_protocol":"hermes-gateway-v1"}}}""",
                                )
                            }
                            "session.mutate" -> {
                                val payload = params?.get("payload")?.jsonObject
                                val confirm = payload?.get("confirm")?.jsonPrimitive?.content
                                if (confirm == null) {
                                    // Sunucu pahalı model onayı istiyor
                                    listener.onMessage(
                                        this,
                                        """{"jsonrpc":"2.0","id":"$id","result":{"status":"confirmation_required","confirm":"guard-tok-99","confirm_message":"Flagship model"}}""",
                                    )
                                } else {
                                    assertEquals("guard-tok-99", confirm)
                                    listener.onMessage(
                                        this,
                                        """{"jsonrpc":"2.0","id":"$id","result":{"status":"applied","model":"gemini-4-carbon","provider":"gemini"}}""",
                                    )
                                }
                            }
                        }
                        return true
                    }
                }
                socketRef = ws
                ws
            },
        )
        try {
            client.connect(fresh = true)
            val ws = requireNotNull(socketRef)
            requireNotNull(listenerRef).onOpen(
                ws,
                Response.Builder().request(ws.request()).protocol(Protocol.HTTP_1_1).code(101).message("OK").build(),
            )

            val res = client.switchSessionModel(
                sessionId = "local-sess-1",
                provider = "gemini",
                model = "gemini-4-carbon",
                reasoning = "high",
            )
            assertTrue(res.applied)
            assertFalse(res.deferred)
            assertEquals("gemini-4-carbon", res.model)
            assertEquals("gemini", res.provider)
            assertTrue("slash.exec yerine session.mutate çağrılmalıydı", sentFrames.any { it.contains("\"session.mutate\"") })
            assertFalse("kanonik sunucuda slash.exec çağrılmamalı", sentFrames.any { it.contains("\"slash.exec\"") })
        } finally {
            client.close()
        }
    }
}
