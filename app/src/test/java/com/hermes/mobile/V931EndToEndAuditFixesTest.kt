package com.hermes.mobile

import com.hermes.mobile.data.GatewayWsClient
import com.hermes.mobile.data.HermesClient
import com.hermes.mobile.data.HermesSession
import com.hermes.mobile.data.ServerProfile
import com.hermes.mobile.data.WhatsAppArchiveStore
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okio.Buffer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.io.IOException
import java.io.OutputStream

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class V931EndToEndAuditFixesTest {

    @get:Rule
    val tmp = TemporaryFolder()

    private val json = Json { ignoreUnknownKeys = true }

    @Test
    fun gatewayWsRenameVeDeleteRpcRevizyonKorumaVeCatismaTekrariniCalistirir() = runBlocking {
        var listenerRef: WebSocketListener? = null
        var socketRef: WebSocket? = null
        var conflictTriggered = false
        val mutatePayloads = mutableListOf<String>()

        val client = GatewayWsClient(
            profile = ServerProfile(id = "p-audit", name = "Mac", baseUrl = "http://127.0.0.1:9120", token = "tok"),
            webSocketFactory = { req: Request, listener: WebSocketListener ->
                listenerRef = listener
                val ws = object : WebSocket {
                    override fun request(): Request = req
                    override fun queueSize(): Long = 0L
                    override fun cancel() = Unit
                    override fun close(code: Int, reason: String?): Boolean = true
                    override fun send(bytes: okio.ByteString): Boolean = true
                    override fun send(text: String): Boolean {
                        val obj = json.parseToJsonElement(text).jsonObject
                        val id = obj["id"]?.jsonPrimitive?.content.orEmpty()
                        val method = obj["method"]?.jsonPrimitive?.content.orEmpty()
                        val params = obj["params"]?.jsonObject
                        when (method) {
                            "session.resume" -> {
                                val rev = if (!conflictTriggered) 14 else 15
                                listener.onMessage(
                                    this,
                                    """{"jsonrpc":"2.0","id":"$id","result":{"session_id":"local-uyap-1","revision":$rev,"execution_generation":3}}""",
                                )
                            }
                            "session.mutate" -> {
                                mutatePayloads += params.toString()
                                val op = params?.get("operation")?.jsonPrimitive?.content
                                if (op == "sidebar" && !conflictTriggered) {
                                    conflictTriggered = true
                                    listener.onMessage(
                                        this,
                                        """{"jsonrpc":"2.0","id":"$id","error":{"code":409,"message":"revision_conflict"}}""",
                                    )
                                } else {
                                    listener.onMessage(
                                        this,
                                        """{"jsonrpc":"2.0","id":"$id","result":{"ok":true,"revision":16}}""",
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

        client.connect()
        val okResp = Response.Builder()
            .request(Request.Builder().url("http://127.0.0.1:9120/api/ws").build())
            .protocol(Protocol.HTTP_1_1)
            .code(101)
            .message("Switching Protocols")
            .build()
        listenerRef!!.onOpen(socketRef!!, okResp)

        val renamed = client.renameSessionRpc("local-uyap-1", "2026/1091 · Antalya 8. SHM · Kök Rapor")
        assertTrue(renamed)
        assertEquals(2, mutatePayloads.size)
        assertTrue(mutatePayloads.last().contains("\"expected_revision\":15"))
        assertTrue(mutatePayloads.last().contains("2026/1091"))

        val deleted = client.deleteSessionRpc("local-uyap-1")
        assertTrue(deleted)
        assertTrue(mutatePayloads.last().contains("\"operation\":\"delete\""))
        assertTrue(mutatePayloads.last().contains("\"expected_generation\":3"))
        client.close()
    }

    @Test
    fun hermesClientRenameVeDeleteHttp409AlincaRevizyonCekipTamamlar() = runBlocking {
        val seenRequests = mutableListOf<Pair<String, String>>()
        val fakeHttp = OkHttpClient.Builder()
            .addInterceptor { chain ->
                val req = chain.request()
                val bodyBuf = Buffer()
                req.body?.writeTo(bodyBuf)
                val bodyText = bodyBuf.readUtf8()
                seenRequests += "${req.method} ${req.url.encodedPath}?${req.url.encodedQuery.orEmpty()}" to bodyText

                val codeAndBody = when {
                    req.method == "PATCH" && !bodyText.contains("expected_revision") ->
                        409 to """{"detail":"CLIENT_UPGRADE_REQUIRED"}"""
                    req.method == "PATCH" && bodyText.contains("\"expected_revision\":19") ->
                        200 to """{"ok":true,"revision":20}"""
                    req.method == "DELETE" && req.url.queryParameter("expected_revision") == null ->
                        409 to """{"detail":"mutation_identity_required"}"""
                    req.method == "DELETE" && req.url.queryParameter("expected_revision") == "19" ->
                        200 to """{"ok":true}"""
                    req.method == "GET" && req.url.encodedPath == "/api/sessions" ->
                        200 to """{"sessions":[{"id":"sess-409","runtime_revision":19,"runtime_generation":2}],"has_more":false}"""
                    else -> 404 to """{"detail":"not_found"}"""
                }
                Response.Builder()
                    .request(req)
                    .protocol(Protocol.HTTP_1_1)
                    .code(codeAndBody.first)
                    .message("Mock")
                    .body(codeAndBody.second.toResponseBody("application/json".toMediaType()))
                    .build()
            }
            .build()

        val profile = ServerProfile(id = "p-rest-409", name = "Mac", baseUrl = "http://127.0.0.1:9120", token = "tok")
        val client = HermesClient(profile, httpOverride = fakeHttp)

        client.renameSession("sess-409", "Yeni Başlık")
        client.deleteSession("sess-409")

        assertTrue(seenRequests.any { it.first.startsWith("PATCH") && it.second.contains("\"expected_revision\":19") })
        assertTrue(seenRequests.any { it.first.startsWith("DELETE") && it.first.contains("expected_revision=19") && it.first.contains("expected_generation=2") })
    }

    @Test
    fun hermesClientDosyaYuklemeEvAgiKapaliykenUzakAdreseDuser() = runBlocking {
        val attemptedHosts = mutableListOf<String>()
        val fakeHttp = OkHttpClient.Builder()
            .addInterceptor { chain ->
                val req = chain.request()
                attemptedHosts += req.url.host
                if (req.url.host == "192.168.1.101") {
                    throw IOException("Failed to connect to /192.168.1.101:9120")
                }
                Response.Builder()
                    .request(req)
                    .protocol(Protocol.HTTP_1_1)
                    .code(200)
                    .message("OK")
                    .body("""{"path":".hermes/mobile_uploads/rapor.pdf","entry":{"path":"/Users/gokhanuzman/.hermes/mobile_uploads/rapor.pdf"}}""".toResponseBody("application/json".toMediaType()))
                    .build()
            }
            .build()

        val profile = ServerProfile(
            id = "p-failover-upload",
            name = "Hermes",
            baseUrl = "http://192.168.1.101:9120",
            remoteUrl = "https://hermes.winterfell07.keenetic.pro",
            token = "tok",
        )
        ServerProfile.forget(profile.id)
        val sample = File(tmp.root, "rapor.pdf").apply { writeText("PDF-DATA") }
        val client = HermesClient(profile, httpOverride = fakeHttp)

        val uploaded = client.uploadManagedFileDetailed(sample, "rapor.pdf")
        assertEquals("/Users/gokhanuzman/.hermes/mobile_uploads/rapor.pdf", uploaded.absolutePath)
        assertTrue("hermes.winterfell07.keenetic.pro" in attemptedHosts)
    }

    @Test
    fun whatsAppArchiveExportHataDurumundaOutputStreamKaynaginiKapatir() {
        val store = WhatsAppArchiveStore(File(tmp.root, "wa-root"))
        var closed = false
        val trackingOut = object : OutputStream() {
            override fun write(b: Int) = Unit
            override fun close() {
                closed = true
                super.close()
            }
        }
        val err = runCatching { store.export("gecersiz-id", trackingOut) }.exceptionOrNull()
        assertNotNull(err)
        assertTrue("Hata fırlasa bile OutputStream kapatılmalı", closed)
    }

    @Test
    fun hermesSessionRuntimeRevisionVeGenerationAlanlariniCozumler() {
        val row = json.decodeFromString<HermesSession>(
            """{"id":"20261222_185321_ea141a","runtime_revision":19,"runtime_generation":2,"title":"Test"}""",
        )
        assertEquals(19L, row.runtimeRevision)
        assertEquals(2L, row.runtimeGeneration)
    }
}
