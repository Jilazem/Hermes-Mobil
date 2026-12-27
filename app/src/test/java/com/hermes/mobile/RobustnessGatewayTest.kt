package com.hermes.mobile

import com.hermes.mobile.data.ApprovalCenter
import com.hermes.mobile.data.ApprovalDecision
import com.hermes.mobile.data.ApprovalOutcome
import com.hermes.mobile.data.GatewayEvent
import com.hermes.mobile.data.GatewayPrompts
import com.hermes.mobile.data.GatewayWsClient
import com.hermes.mobile.data.ServerProfile
import java.util.Collections
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.*
import okhttp3.Request
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okio.ByteString
import org.junit.Assert.*
import org.junit.Test

/** Onay kimliği ve mesaj kimliği sözleşmesi: gerçek JSON-RPC kareleriyle, sahte soket üzerinde. */
class RobustnessGatewayTest {
    private class Harness : AutoCloseable {
        private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val sent: MutableList<JsonObject> = Collections.synchronizedList(mutableListOf())
        val events: MutableList<GatewayEvent> = Collections.synchronizedList(mutableListOf())
        var answers: Map<String, String> = emptyMap()
        var errors: Map<String, String> = emptyMap()
        private lateinit var listener: WebSocketListener
        private lateinit var socket: WebSocket
        val client = GatewayWsClient(
            ServerProfile(name = "test", baseUrl = "http://127.0.0.1:9", token = "test-only"),
            scopeOverride = scope,
            webSocketFactory = { request, callbacks ->
                listener = callbacks
                object : WebSocket {
                    override fun request(): Request = request
                    override fun queueSize() = 0L
                    override fun send(text: String): Boolean {
                        val frame = Json.parseToJsonElement(text).jsonObject
                        sent += frame
                        val method = frame.getValue("method").jsonPrimitive.content
                        listener.onMessage(this, buildJsonObject {
                            put("jsonrpc", "2.0"); put("id", frame.getValue("id"))
                            val error = errors[method]
                            if (error != null) put("error", buildJsonObject { put("code", 4001); put("message", error) })
                            else put("result", Json.parseToJsonElement(answers[method] ?: "{}"))
                        }.toString())
                        return true
                    }
                    override fun send(bytes: ByteString) = true
                    override fun close(code: Int, reason: String?) = true
                    override fun cancel() = Unit
                }.also { socket = it }
            },
        ).also { it.connect() }

        init { scope.launch { client.events.collect { events += it } } }

        fun frame(raw: String) = listener.onMessage(socket, raw)
        fun params(method: String) = sent.last { it["method"]?.jsonPrimitive?.content == method }.getValue("params").jsonObject
        fun count(method: String) = sent.count { it["method"]?.jsonPrimitive?.content == method }
        suspend fun event(type: String): GatewayEvent {
            repeat(100) { synchronized(events) { events.firstOrNull { it.type == type } }?.let { return it }; delay(20) }
            error("$type gelmedi: $events")
        }
        suspend fun ready() { delay(100) }
        override fun close() { client.close(); scope.cancel() }
    }

    private val canonical = """{"session_id":"s","info":{"desktop_protocol":"hermes-gateway-v1"},"prompts":[{"prompt_id":"p1","execution_generation":4}]}"""

    @Test fun `approval sent as a server request becomes a card and its cancel closes it`() = runBlocking {
        Harness().use { h ->
            h.ready()
            h.frame("""{"jsonrpc":"2.0","id":"relay-prompt-p1","method":"approval","params":{"session_id":"s","request_id":"p1","command":"rm x","description":"silme"}}""")
            val asked = h.event("approval.request")
            assertEquals("s", asked.sessionId)
            assertEquals("p1", asked.payload!!["prompt_id"]!!.jsonPrimitive.content)
            h.frame("""{"method":"event","params":{"type":"request.cancel","session_id":"s","payload":{"id":"relay-prompt-p1","method":"approval"}}}""")
            assertEquals("p1", h.event("approval.settled").payload!!["prompt_id"]!!.jsonPrimitive.content)
        }
    }

    @Test fun `answer names the exact request and its generation`() = runBlocking {
        Harness().use { h ->
            h.frame("""{"method":"event","params":{"type":"approval.request","session_id":"s","payload":{"prompt_id":"p2","execution_generation":9,"command":"ls"}}}""")
            h.answers = mapOf("approval.respond" to """{"status":"resolved"}""")
            assertEquals(ApprovalOutcome.Resolved, h.client.respondApproval("s", "p2", approve = true))
            val p = h.params("approval.respond")
            assertEquals(setOf("session_id", "execution_generation", "prompt_id", "choice"), p.keys)
            assertEquals("p2", p["prompt_id"]!!.jsonPrimitive.content)
            assertEquals(9L, p["execution_generation"]!!.jsonPrimitive.long)
            assertEquals("once", p["choice"]!!.jsonPrimitive.content)
            assertEquals(0, h.count("slash.exec"))
        }
    }

    @Test fun `unseen request takes its generation from the snapshot and a closed one is never approved`() = runBlocking {
        Harness().use { h ->
            h.answers = mapOf("session.resume" to canonical, "approval.respond" to """{"status":"resolved"}""")
            assertEquals(ApprovalOutcome.Resolved, h.client.respondApproval("s", "p1", approve = false))
            assertEquals(4L, h.params("approval.respond")["execution_generation"]!!.jsonPrimitive.long)
            assertEquals("deny", h.params("approval.respond")["choice"]!!.jsonPrimitive.content)
            val before = h.count("approval.respond")
            assertEquals(ApprovalOutcome.AlreadyClosed, h.client.respondApproval("s", "gone", approve = true))
            assertEquals(before, h.count("approval.respond"))
        }
    }

    @Test fun `card without id is not guessed when several requests wait`() = runBlocking {
        Harness().use { h ->
            h.answers = mapOf("approval.pending" to """{"approvals":[{"request_id":"a"},{"request_id":"b"}]}""")
            assertTrue(runCatching { h.client.respondApproval("s", null, approve = true) }.isFailure)
            assertEquals(0, h.count("approval.respond"))
        }
    }

    @Test fun `approve never widens to a permanent permission`() {
        assertEquals("once", GatewayPrompts.choiceFor(true, listOf("once", "always")))
        assertEquals("session", GatewayPrompts.choiceFor(true, listOf("session", "always")))
        assertNull(GatewayPrompts.choiceFor(true, listOf("always")))
        assertEquals("deny", GatewayPrompts.choiceFor(false, listOf("always")))
    }

    @Test fun `retry carries the same submission id and an earlier admission counts as delivered`() = runBlocking {
        Harness().use { h ->
            h.answers = mapOf("session.resume" to canonical)
            h.client.resumeSession("s")
            assertTrue(h.client.dedupesSubmissions)
            assertTrue(h.client.submitPrompt("s", "merhaba", "id-1"))
            assertTrue(h.client.submitPrompt("s", "merhaba", "id-1"))
            val ids = h.sent.filter { it["method"]?.jsonPrimitive?.content == "prompt.submit" }
                .map { it.getValue("params").jsonObject["submission_id"]!!.jsonPrimitive.content }
            assertEquals(listOf("id-1", "id-1"), ids)
            h.errors = mapOf("prompt.submit" to "admission_conflict")
            assertFalse(h.client.submitPrompt("s", "merhaba", "id-1"))
            h.errors = mapOf("prompt.submit" to "permission_denied")
            assertTrue(runCatching { h.client.submitPrompt("s", "merhaba", "id-1") }.isFailure)
        }
    }

    @Test fun `every request of an agent chat names its agent`() = runBlocking {
        Harness().use { h ->
            h.answers = mapOf("session.create" to """{"session_id":"r1","stored_session_id":"d1"}""", "session.resume" to canonical)
            val b = h.client.createSessionBinding(profile = "video-uretim")
            h.client.submitPrompt(b.runtimeId, "merhaba", "id-1")
            fun profileOf(m: String) = h.sent.last { it["method"]?.jsonPrimitive?.content == m }.getValue("params").jsonObject["profile"]?.jsonPrimitive?.content
            assertEquals("video-uretim", profileOf("prompt.submit"))
            h.client.createSessionBinding(profile = "default").let { h.client.submitPrompt("baska", "x", "id-2") }
            assertNull(profileOf("prompt.submit"))
        }
    }

    @Test fun `refused chat is reattached once with the same message id`() = runBlocking {
        Harness().use { h ->
            h.answers = mapOf("session.resume" to canonical)
            h.client.resumeSession("s", "kahya")
            h.errors = mapOf("prompt.submit" to "permission_denied")
            assertTrue(runCatching { h.client.submitPrompt("s", "merhaba", "id-9") }.isFailure)
            assertEquals(2, h.count("prompt.submit")); assertEquals(2, h.count("session.resume"))
            assertTrue(h.sent.filter { it["method"]?.jsonPrimitive?.content == "prompt.submit" }.all { it.getValue("params").jsonObject.let { p -> p["submission_id"]!!.jsonPrimitive.content == "id-9" && p["profile"]!!.jsonPrimitive.content == "kahya" } })
        }
        val t = com.hermes.mobile.data.RefusalText.of("permission_denied"); assertFalse(t.contains("_")); assertEquals("bilinmeyen ret", com.hermes.mobile.data.RefusalText.of("bilinmeyen ret."))
    }

    @Test fun `approval list closes cards answered elsewhere but keeps fresh ones`() {
        ApprovalCenter.reset()
        try {
            val old = ApprovalCenter.submit("s", "A", "x", promptId = "old", createdAt = 1_000)
            ApprovalCenter.submit("s", "A", "y", promptId = "live", createdAt = 1_000)
            ApprovalCenter.submit("s", "A", "z", promptId = "fresh", createdAt = 99_000)
            ApprovalCenter.submit("t", "B", "w", promptId = "other", createdAt = 1_000)
            assertEquals(listOf(old.id), ApprovalCenter.reconcile("s", setOf("live"), nowMs = 100_000))
            assertEquals(setOf("live", "fresh", "other"), ApprovalCenter.pending().map { it.promptId }.toSet())
            assertEquals(ApprovalDecision.SettledElsewhere, ApprovalCenter.entries.value.first { it.promptId == "old" }.decision)
            assertEquals(old.id, ApprovalCenter.submit("s", "A", "x", promptId = "old").id)
        } finally { ApprovalCenter.reset() }
    }
}
