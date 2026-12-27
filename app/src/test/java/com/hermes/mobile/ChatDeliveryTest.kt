package com.hermes.mobile

import android.app.Application
import android.os.Looper
import com.hermes.mobile.data.PersistentOutboxStore
import com.hermes.mobile.data.ServerProfile
import org.junit.After
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/** Sohbetin gerçek gönderim yolu, gerçek WebSocket üzerinden: kopma, çevrimdışı, ret, süren tur. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ChatDeliveryTest {
    private val app: Application get() = RuntimeEnvironment.getApplication()
    private val open = mutableListOf<AutoCloseable>()
    private var vm: ChatViewModel? = null

    @After fun tearDown() { vm?.bind(null); open.forEach { it.close() } }

    private fun until(what: String, seconds: Int = 25, test: () -> Boolean) {
        val end = System.currentTimeMillis() + seconds * 1000
        while (System.currentTimeMillis() < end) {
            shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(50))
            if (test()) return
            Thread.sleep(20)
        }
        fail("$what olmadı · " + vm?.state?.value?.let { "conn=${it.connection} busy=${it.agentBusy} items=${it.items}" })
    }

    private fun chat(port: Int) = ChatViewModel(app).also {
        vm = it
        it.bind(ServerProfile(id = "p", name = "t", baseUrl = "http://127.0.0.1:$port", token = "yalniz-test"))
    }
    private fun ChatViewModel.connected() = until("bağlantı") { state.value.connection is com.hermes.mobile.data.ConnectionState.Open }
    private val png = "iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAYAAAAfFcSJAAAADUlEQVR42mNk+M9QDwADhgGAWjR9awAAAABJRU5ErkJggg=="

    @Test fun `lost reply is retried once with the same id and files are not uploaded twice`() {
        val gw = MiniGateway().also { open += it; it.dropSubmits = 1 }
        val chat = chat(gw.port).apply { connected() }
        chat.attachFile("içerik".toByteArray(), "rapor.txt", "text/plain")
        chat.attachImage("data:image/png;base64,$png", "foto.png")
        chat.send("dosyaya bak")
        until("ikinci deneme") { gw.methods("prompt.submit").size >= 2 }
        until("kuyruk boşalması") { PersistentOutboxStore(app).list().isEmpty() }
        val sent = gw.methods("prompt.submit")
        assertEquals(2, sent.size)
        assertEquals(gw.param(sent[0], "submission_id"), gw.param(sent[1], "submission_id"))
        assertEquals(gw.param(sent[0], "text"), gw.param(sent[1], "text"))
        assertTrue(gw.param(sent[0], "text")!!.contains("@file:/srv/rapor.txt"))
        assertEquals(1, gw.methods("file.attach").size)
        assertEquals("görsel her sokete yeniden eklenir", 2, gw.methods("image.attach_bytes").size)
        assertEquals(1, chat.state.value.items.count { it is ChatItem.User })
        assertTrue(chat.state.value.attachments.isEmpty())
        assertTrue(java.io.File(app.filesDir, "outbox").listFiles().orEmpty().isEmpty())
    }

    @Test fun `offline message keeps its file and goes out when the server is back`() {
        val port = MiniGateway().use { it.port }
        val chat = chat(port)
        chat.attachFile("içerik".toByteArray(), "rapor.txt", "text/plain")
        chat.send("çevrimdışı")
        until("kuyruk") { chat.queuedOutbox.value.size == 1 }
        val waiting = PersistentOutboxStore(app).list().single()
        assertEquals("çevrimdışı", waiting.text)
        assertEquals("içerik", java.io.File(waiting.attachments.single().path).readText())
        val gw = MiniGateway(port).also { open += it }
        chat.retryOutboxNow()
        until("gönderim", 40) { gw.methods("prompt.submit").size == 1 }
        val sent = gw.methods("prompt.submit").single()
        assertEquals(waiting.id, gw.param(sent, "submission_id"))
        assertTrue(gw.param(sent, "text")!!.startsWith("çevrimdışı"))
        assertTrue(gw.param(sent, "text")!!.contains("@file:/srv/rapor.txt"))
        until("kuyruk boşalması") { chat.queuedOutbox.value.isEmpty() }
    }

    @Test fun `refused message waits for the person instead of looping`() {
        val gw = MiniGateway().also { open += it; it.submitError = "sunucu dolu" }
        val chat = chat(gw.port).apply { connected() }
        chat.send("merhaba")
        until("saklama") { chat.queuedOutbox.value.size == 1 }
        assertFalse(chat.state.value.agentBusy)
        assertTrue(chat.state.value.items.any { it is ChatItem.Notice && it.isError && it.text.contains("sunucu dolu") })
        repeat(60) { shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(100)); Thread.sleep(5) }
        assertEquals("ret kendiliğinden tekrarlanmaz", 1, gw.methods("prompt.submit").size)
        gw.submitError = null
        chat.retryOutboxNow()
        until("elle gönderim") { gw.methods("prompt.submit").size == 2 && chat.queuedOutbox.value.isEmpty() }
        val ids = gw.methods("prompt.submit").map { gw.param(it, "submission_id") }.toSet()
        assertEquals(1, ids.size)
    }

    @Test fun `running turn stays running after coming back and ends with its own answer`() {
        val gw = MiniGateway().also { open += it }
        val chat = chat(gw.port).apply { connected() }
        chat.send("uzun iş")
        until("gönderim") { gw.methods("prompt.submit").size == 1 && !chat.state.value.sending }
        gw.status = "working"
        gw.history = """[{"role":"user","text":"önceki"},{"role":"assistant","text":"eski yanıt"},{"role":"user","text":"uzun iş"}]"""
        chat.syncPending()
        until("durum okuma") { gw.methods("session.active_list").isNotEmpty() }
        repeat(20) { shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(50)); Thread.sleep(20) }
        assertTrue("süren iş bitmiş görünmemeli", chat.state.value.agentBusy)
        assertFalse(chat.state.value.items.any { it is ChatItem.Assistant && it.text == "eski yanıt" })
        gw.status = "idle"
        gw.history = gw.history.dropLast(1) + """,{"role":"assistant","text":"yeni yanıt"}]"""
        chat.syncPending()
        until("bitiş") { !chat.state.value.agentBusy }
        assertTrue(chat.state.value.items.any { it is ChatItem.Assistant && it.text == "yeni yanıt" })
    }

    @Test fun `message to a person shows a card and sends nothing`() {
        val gw = MiniGateway().also { open += it }
        val chat = chat(gw.port).apply { connected() }
        chat.send("Zeynep'e raporun hazır olduğunu yaz")
        until("kart") { chat.state.value.items.any { it is ChatItem.Clarify } }
        val card = chat.state.value.items.last { it is ChatItem.Clarify } as ChatItem.Clarify
        assertTrue(card.prompt.question.contains("Zeynep"))
        assertTrue(gw.methods("prompt.submit").isEmpty())
        chat.answerClarify(card.key, "Hermes'e ilet")
        until("ajana iletme") { gw.methods("prompt.submit").size == 1 }
        assertEquals("Zeynep'e raporun hazır olduğunu yaz", gw.param(gw.methods("prompt.submit").single(), "text"))
        assertEquals(1, chat.state.value.items.count { it is ChatItem.User })
    }
}
