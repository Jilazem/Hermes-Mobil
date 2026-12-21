package com.hermes.mobile

import com.hermes.mobile.data.GatewayWsClient
import com.hermes.mobile.data.ModelOptions
import com.hermes.mobile.data.ServerProfile
import com.hermes.mobile.data.extractUnknownAdmissions
import com.hermes.mobile.data.parseSessionModelSnapshot
import com.hermes.mobile.ui.AgyModelDisplay
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AgyModelPickerAndSwitchTest {

    private val json = Json { ignoreUnknownKeys = true; isLenient = true }

    @Test
    fun formatsModelAndProviderNamesInCleanAgyStyle() {
        assertEquals("Gemini 4 Neon", AgyModelDisplay.formatModelName("gemini-4-neon"))
        assertEquals("Gemini 4 Carbon", AgyModelDisplay.formatModelName("gemini-4-carbon"))
        assertEquals("DeepSeek V4.1 Flash", AgyModelDisplay.formatModelName("DeepSeek-V4.1-Flash-1214"))
        assertEquals("Qwen 4 35B", AgyModelDisplay.formatModelName("qwen4-35b-a3b"))
        assertEquals("Claude Opus 5.5", AgyModelDisplay.formatModelName("claude-opus-5-5"))
        assertEquals("GPT-5.6 Luna", AgyModelDisplay.formatModelName("openai/gpt-5.6-luna"))
        assertEquals("Laguna-S 2.1", AgyModelDisplay.formatModelName("/home/user/models/hf/Laguna-S-2.1-NVFP4"))

        assertEquals("Google Ultra", AgyModelDisplay.formatProviderName("google-ai-ultra"))
        assertEquals("Yerel GX10", AgyModelDisplay.formatProviderName("node-local-models"))
        assertEquals("Yerel / Özel", AgyModelDisplay.formatProviderName("custom"))
        assertEquals("Anthropic", AgyModelDisplay.formatProviderName("anthropic"))
        assertTrue(AgyModelDisplay.isLocalProvider("node-local-models"))
        assertTrue(AgyModelDisplay.isLocalProvider("custom"))
        assertFalse(AgyModelDisplay.isLocalProvider("google-ai-ultra"))
    }

    @Test
    fun translatesRawSwitchErrorsIntoFriendlyTurkishMessages() {
        val unknownErr = AgyModelDisplay.friendlySwitchError("unknown_execution", "custom", "DeepSeek-V4.1-Flash-1214", en = false)
        assertFalse(unknownErr.contains("unknown_execution"))
        assertTrue(unknownErr.contains("yarım kalmış"))

        val authErr = AgyModelDisplay.friendlySwitchError("provider_reauth_required", "anthropic", "claude-opus-5-5", en = false)
        assertTrue(authErr.contains("Anthropic"))
    }

    @Test
    fun parsesSessionModelSnapshotAndUnknownAdmissions() {
        val resumePayload = json.parseToJsonElement(
            """
            {
              "session_id": "local-abc",
              "revision": 7,
              "execution_generation": 11,
              "info": {
                "model": "DeepSeek-V4.1-Flash-1214",
                "provider": "node-local-models",
                "reasoning_effort": "xhigh",
                "desktop_protocol": "hermes-gateway-v1"
              },
              "pending": [
                {"admission_id": "adm-lost-1", "status": "unknown", "generation": 11},
                {"admission_id": "adm-queued-2", "status": "queued", "generation": 12}
              ]
            }
            """.trimIndent(),
        ) as JsonObject

        val snap = parseSessionModelSnapshot(resumePayload)
        assertNotNull(snap)
        assertEquals("DeepSeek-V4.1-Flash-1214", snap!!.model)
        assertEquals("node-local-models", snap.provider)
        assertEquals("xhigh", snap.reasoningEffort)

        val unknowns = extractUnknownAdmissions(resumePayload)
        assertEquals(listOf("adm-lost-1" to 11L), unknowns)
    }

    @Test
    fun modelOptionsDecodesCurrentModelAndProviderFallback() {
        val decoded = json.decodeFromString<ModelOptions>(
            """
            {
              "current_model": "gemini-4-neon",
              "current_provider": "google-ai-ultra",
              "providers": [
                {"slug": "google-ai-ultra", "name": "Google Ultra", "is_current": true, "models": ["gemini-4-neon"]}
              ]
            }
            """.trimIndent(),
        )
        assertEquals("gemini-4-neon", decoded.resolvedCurrentModel)
        assertEquals("google-ai-ultra", decoded.resolvedCurrentProvider)
    }

    @Test
    fun switchSessionModelAutoResolvesUnknownExecutionAndRetriesCleanly() = runBlocking {
        val sentMethods = mutableListOf<String>()
        var resolvedUnknown = false
        var listenerRef: WebSocketListener? = null
        var socketRef: WebSocket? = null

        val client = GatewayWsClient(
            profile = ServerProfile(id = "p1", name = "Mac", baseUrl = "http://127.0.0.1:9120", token = "tok"),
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
                        sentMethods += method
                        when (method) {
                            "session.resume" -> {
                                val pendingJson = if (!resolvedUnknown) {
                                    """[{"admission_id":"adm-lost-42","status":"unknown","generation":11}]"""
                                } else {
                                    "[]"
                                }
                                val rev = if (!resolvedUnknown) 7 else 8
                                listener.onMessage(
                                    this,
                                    """{"jsonrpc":"2.0","id":"$id","result":{"session_id":"local-1","revision":$rev,"execution_generation":11,"pending":$pendingJson,"info":{"desktop_protocol":"hermes-gateway-v1","model":"qwen4-35b-a3b","provider":"qwen4-spark"}}}""",
                                )
                            }
                            "prompt.resolve_unknown" -> {
                                val params = obj["params"]!!.jsonObject
                                assertEquals("local-1", params["session_id"]?.jsonPrimitive?.content)
                                assertEquals("adm-lost-42", params["admission_id"]?.jsonPrimitive?.content)
                                assertEquals("11", params["execution_generation"]?.jsonPrimitive?.content)
                                resolvedUnknown = true
                                listener.onMessage(
                                    this,
                                    """{"jsonrpc":"2.0","id":"$id","result":{"status":"resolved","revision":8,"execution_generation":11}}""",
                                )
                            }
                            "session.mutate" -> {
                                if (!resolvedUnknown) {
                                    listener.onMessage(
                                        this,
                                        """{"jsonrpc":"2.0","id":"$id","error":{"code":409,"message":"unknown_execution"}}""",
                                    )
                                } else {
                                    listener.onMessage(
                                        this,
                                        """{"jsonrpc":"2.0","id":"$id","result":{"status":"applied","model":"DeepSeek-V4.1-Flash-1214","provider":"node-local-models"}}""",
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
                sessionId = "local-1",
                provider = "node-local-models",
                model = "DeepSeek-V4.1-Flash-1214",
                reasoning = "xhigh",
            )
            assertTrue(res.applied)
            assertEquals("DeepSeek-V4.1-Flash-1214", res.model)
            assertEquals("node-local-models", res.provider)
            assertTrue("prompt.resolve_unknown must run automatically", "prompt.resolve_unknown" in sentMethods)
            assertTrue("session.mutate must succeed after resolve_unknown", "session.mutate" in sentMethods)
            assertEquals("DeepSeek-V4.1-Flash-1214", client.sessionModelInfo("local-1")?.model)
        } finally {
            client.close()
        }
    }
}
