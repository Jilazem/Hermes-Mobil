package com.hermes.mobile

import com.hermes.mobile.data.HermesProfile
import com.hermes.mobile.data.ServerProfile
import com.hermes.mobile.data.SessionMessage
import com.hermes.mobile.data.bots.BotConversation
import com.hermes.mobile.data.bots.BotEngineKind
import com.hermes.mobile.data.bots.BotLibrary
import com.hermes.mobile.data.bots.BotMessage
import com.hermes.mobile.data.bots.BotPlace
import com.hermes.mobile.data.bots.BotPlaces
import com.hermes.mobile.data.bots.BotSse
import com.hermes.mobile.data.bots.BuiltinBots
import com.hermes.mobile.data.bots.LocalBotEngine
import com.hermes.mobile.data.bots.LocalNode
import com.hermes.mobile.data.bots.PhoneBot
import com.hermes.mobile.data.bots.PhoneBotLogic2
import com.hermes.mobile.data.bots.PhoneBotStore
import com.hermes.mobile.ui.bots.BotUiLogic
import com.hermes.mobile.ui.bots.OrbState
import com.hermes.mobile.ui.bots.agentCards
import com.hermes.mobile.ui.bots.botOrbBitmap
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class PhoneBotsTest {
    private val context get() = org.robolectric.RuntimeEnvironment.getApplication()
    private val bot = PhoneBot(id = "t1", name = "Deneme", role = "Örnek iş", persona = "Kısa yaz.")

    @Before fun setUp() { PhoneBotStore.resetForTest(); File(context.filesDir, "phone-bots").deleteRecursively() }
    @After fun tearDown() { PhoneBotStore.resetForTest() }

    @Test fun `sse parcalari dusunceyi icerikten ayirir`() {
        assertTrue(BotSse.parse("""data: {"choices":[{"delta":{"reasoning_content":"hmm"}}]}""")!!.reasoning)
        assertEquals("", BotSse.parse("""data: {"choices":[{"delta":{"reasoning_content":"hmm","content":null}}]}""")!!.content)
        assertEquals("Mer", BotSse.parse("""data: {"model":"m","choices":[{"delta":{"content":"Mer"}}]}""")!!.content)
        assertTrue(BotSse.parse("data: [DONE]")!!.done)
        assertEquals("dolu", BotSse.parse("""data: {"error":{"message":"dolu"}}""")!!.error)
        assertNull(BotSse.parse(": yorum"))
        assertNull(BotSse.parse("data: {bozuk"))
        // Son kullanım parçası: choices boş gelir, çökmez.
        assertEquals("", BotSse.parse("""data: {"choices":[],"usage":{"total_tokens":5}}""")!!.content)
        assertEquals("Merhaba", BotSse.visible("<think>iç ses</think>\nMerhaba"))
        assertEquals("", BotSse.visible("<think>yarım"))
        assertEquals("düz", BotSse.visible("düz"))
    }

    @Test fun `html ya da baska sayfa model ucu sayilmaz`() {
        assertEquals(emptyList<String>(), BotSse.models("<html>giriş</html>"))
        assertEquals(emptyList<String>(), BotSse.models("""{"detail":"yok"}"""))
        assertEquals(listOf("m1"), BotSse.models("""{"data":[{"id":"m1"},{"x":1}]}"""))
    }

    @Test fun `aday uclar yalniz ev agina ve hermesin kendi yoluna bakar`() {
        val p = ServerProfile(id = "s", name = "Mac", baseUrl = "http://192.168.1.50:9119", token = "x")
        val bases = LocalBotEngine.candidateBases(p, "http://192.168.1.60:8888")
        assertTrue(bases.toString(), bases.any { it.startsWith("http://192.168.1.60:8888") })
        assertTrue(bases.toString(), "http://192.168.1.50:8888/v1" in bases)
        assertTrue(bases.toString(), bases.any { it.endsWith("/node-api/v1") })
        // Ayara bulut adresi yazılmışsa "Yerel" bot onu kullanmaz.
        assertEquals(emptyList<String>(), LocalBotEngine.candidateBases(null, "https://api.openai.com/v1"))
        assertEquals(emptyList<String>(), LocalBotEngine.candidateBases(null, ""))
    }

    @Test fun `gecmis penceresi butceye uyar ve kullanici iletisiyle baslar`() {
        val m = (1..20).map { BotMessage(if (it % 2 == 1) "user" else "assistant", "x".repeat(1000) + it) } + BotMessage("user", "son")
        val w = PhoneBotLogic2.historyWindow(m, 5000)
        assertEquals("son", w.last().text)
        assertEquals("user", w.first().role)
        assertTrue(w.sumOf { it.text.length } <= 5000)
        assertEquals(1, PhoneBotLogic2.historyWindow(listOf(BotMessage("user", "y".repeat(9000))), 100).size)
    }

    @Test fun `istek govdesi arac icermez ve arac olmadigini soyler`() {
        val body = Json.parseToJsonElement(LocalBotEngine.requestBody("m1", bot, BotConversation("c", "t1", messages = listOf(BotMessage("user", "selam"))))).jsonObject
        assertFalse("tools" in body)
        val msgs = body["messages"]!!.jsonArray
        assertEquals("system", msgs[0].jsonObject["role"]!!.jsonPrimitive.content)
        assertTrue(msgs[0].jsonObject["content"]!!.jsonPrimitive.content.contains("aracın yok"))
        assertEquals("selam", msgs[1].jsonObject["content"]!!.jsonPrimitive.content)
    }

    @Test fun `hermes rol blogu gecmiste gorunmez kullanici sozu basta kalir`() {
        val prompt = PhoneBotLogic2.hermesPrompt(bot, "Raporu özetle")
        assertTrue(prompt.startsWith("Raporu özetle"))
        assertTrue(prompt.contains("Kısa yaz."))
        assertEquals("Raporu özetle", PhoneBotLogic2.displayPrompt(prompt))
        assertEquals("düz metin", PhoneBotLogic2.displayPrompt("düz metin"))
        var k = 0
        val items = restoreChatHistory(listOf(SessionMessage(role = "user", content = prompt))) { "$it${k++}" }
        assertEquals("Raporu özetle", (items.single() as ChatItem.User).text)
    }

    @Test fun `depo hazir botlari ekler kaldirma silmez arsive alir`() {
        PhoneBotStore.init(context)
        assertEquals(BuiltinBots.all.map { it.id }.toSet(), PhoneBotStore.bots.value.map { it.id }.toSet())
        assertTrue(PhoneBotStore.putConversation(BotConversation("c1", "piko", "Başlık", 1, 5, listOf(BotMessage("user", "a", 1), BotMessage("assistant", "**b**", 5))), seen = false))
        val meta = PhoneBotStore.latest("piko")!!
        assertTrue(meta.unread); assertEquals("b", meta.snippet)
        PhoneBotStore.markSeen("c1"); assertFalse(PhoneBotStore.latest("piko")!!.unread)
        PhoneBotStore.setArchived("piko", true)
        // Yeniden açılış: bot arşivde kalır, hazır bot olarak geri dirilmez, sohbeti durur.
        PhoneBotStore.resetForTest(); PhoneBotStore.init(context)
        assertTrue(PhoneBotStore.bot("piko")!!.archived)
        assertEquals(1, PhoneBotStore.bots.value.count { it.id == "piko" })
        assertEquals(2, PhoneBotStore.conversation("c1")!!.messages.size)
    }

    @Test fun `bozuk dizin silinmez kenara alinir`() {
        val dir = File(context.filesDir, "phone-bots").apply { mkdirs() }
        File(dir, "dizin.json").writeText("{bozuk")
        PhoneBotStore.init(context)
        assertTrue(PhoneBotStore.bots.value.isNotEmpty())
        assertTrue(dir.list()!!.any { it.startsWith("dizin.json.bozuk-") })
    }

    @Test fun `hermes sohbet kaydi bir kez baglanir ve okunmamis sayilmaz`() {
        PhoneBotStore.init(context)
        repeat(2) { PhoneBotStore.linkHermesSession("piko", "s-9", "İş") }
        assertEquals(1, PhoneBotStore.conversations.value.count { it.hermesSession == "s-9" })
        assertFalse(PhoneBotStore.latest("piko")!!.unread)
    }

    @Test fun `yerel bulut ayrimi bilinmeyeni tahmin etmez`() {
        assertEquals(BotPlace.Local, BotPlaces.of("node-local-models", "DeepSeek-V4.1-Flash-1214"))
        assertEquals(BotPlace.Local, BotPlaces.of(null, "DeepSeek-V4.1-Flash-1214"))
        assertEquals(BotPlace.Cloud, BotPlaces.of("google", "gemini-4-neon"))
        assertEquals(BotPlace.Cloud, BotPlaces.of(null, "gemini-4-neon"))
        assertEquals(BotPlace.Cloud, BotPlaces.of("openrouter", "deepseek/deepseek-v4"))
        assertEquals(BotPlace.Unknown, BotPlaces.of(null, "adi-duyulmamis"))
        assertEquals("DeepSeek V4.1 Flash", BotPlaces.shortModel("DeepSeek-V4.1-Flash-1214"))
    }

    @Test fun `kutuphane okunur ve sablon yalniz sohbet botu olur`() {
        val raw = context.assets.open("bots/studio-catalog.json").bufferedReader().use { it.readText() }
        val (t, teams) = BotLibrary.parse(raw)
        assertTrue("${t.size}", t.size >= 40); assertTrue(teams.isNotEmpty())
        assertTrue("ekip üyeleri bulunmalı", teams.any { BotLibrary.members(it, t).isNotEmpty() })
        val b = BotLibrary.toBot(t.first(), "x", 1)
        assertEquals(BotEngineKind.LOCAL, b.engine); assertNull(PhoneBotLogic2.validate(b.name, b.persona))
    }

    @Test fun `ajan kartlari okunur ad tasir teknik olani ayirir`() {
        val c = agentCards(listOf(HermesProfile(name = "default", isDefault = true), HermesProfile(name = "rapor-destek"), HermesProfile(name = "omh-tui")), emptyMap(), emptyMap())
        assertEquals("Hermes", c.first { it.profile == "default" }.title)
        assertEquals("Rapor Destek", c.first { it.profile == "rapor-destek" }.title)
        assertTrue(c.first { it.profile == "omh-tui" }.technical)
        assertFalse(c.first { it.profile == "rapor-destek" }.checked)
    }

    @Test fun `kure durumu calismayan botu hazir gostermez`() {
        val down = LocalNode.Down("yok"); val up = LocalNode.Up("u", listOf("m"))
        assertEquals(OrbState.Asleep, BotUiLogic.orbState(bot, null, false, false, down, true))
        assertEquals(OrbState.Idle, BotUiLogic.orbState(bot, null, false, false, up, false))
        val h = bot.copy(engine = BotEngineKind.HERMES)
        assertEquals(OrbState.Asleep, BotUiLogic.orbState(h, null, false, false, up, false))
        assertEquals(OrbState.Error, BotUiLogic.orbState(bot, null, true, false, up, true))
    }

    @Test fun `yonelme eki unlu uyumuna gore`() {
        assertEquals("Piko'ya", BotUiLogic.toName("Piko")); assertEquals("Mırmır'a", BotUiLogic.toName("Mırmır"))
        assertEquals("Kalem'e", BotUiLogic.toName("Kalem")); assertEquals("Terazi'ye", BotUiLogic.toName("Terazi"))
    }

    @Test fun `kisayol simgesi cizilir`() = assertEquals(216, botOrbBitmap("mercan", "kivilcim", 216).width)

    /** Uçtan uca: yoklama, akış, kayıt, hata ve yeniden deneme; gerçek sunucuya gitmez. */
    @Test fun `motor akisi kaydeder hatayi anlatir yeniden dener`() {
        PhoneBotStore.init(context)
        TinyServer().use { server ->
            server.enqueue(200, """{"data":[{"id":"yerel-model"}]}""")
            server.enqueue(200,
                "data: {\"model\":\"yerel-model\",\"choices\":[{\"delta\":{\"reasoning_content\":\"x\"}}]}\n\n" +
                    "data: {\"choices\":[{\"delta\":{\"content\":\"Mer\"}}]}\n\ndata: {\"choices\":[{\"delta\":{\"content\":\"haba\"}}]}\n\ndata: [DONE]\n\n",
            )
            LocalBotEngine.configure(null, "http://127.0.0.1:${server.port}")
            await { LocalBotEngine.node.value is LocalNode.Up }
            val piko = PhoneBotStore.bot("piko")!!
            val cid = LocalBotEngine.send(piko, null, "selam")
            await { LocalBotEngine.live.value.isEmpty() && PhoneBotStore.conversation(cid)?.messages?.size == 2 }
            val c = PhoneBotStore.conversation(cid)!!
            assertEquals("Merhaba", c.messages.last().text); assertEquals("yerel-model", c.messages.last().model)
            assertTrue("ekranda değilken gelen yanıt okunmamış görünür", PhoneBotStore.latest("piko")!!.unread)

            server.enqueue(503, "dolu")
            LocalBotEngine.send(piko, cid, "tekrar")
            await { LocalBotEngine.errors.value[cid] != null && LocalBotEngine.live.value.isEmpty() }
            assertTrue(LocalBotEngine.errors.value[cid]!!.message.contains("dolu"))
            assertEquals("kullanıcının sözü hatada kaybolmaz", "tekrar", PhoneBotStore.conversation(cid)!!.messages.last().text)

            server.enqueue(200, "data: {\"choices\":[{\"delta\":{\"content\":\"Tamam\"}}]}\n\ndata: [DONE]\n\n")
            LocalBotEngine.retry(piko, cid)
            await { PhoneBotStore.conversation(cid)!!.messages.size == 4 && LocalBotEngine.live.value.isEmpty() }
            assertNull(LocalBotEngine.errors.value[cid])
            // Hiçbir istek kimlik bilgisi taşımaz.
            assertEquals(4, server.heads.size)
            assertTrue(server.heads.none { it.contains("authorization", true) || it.contains("cookie", true) })
        }
        assertNotNull(PhoneBotStore.latest("piko"))
    }

    /** Sıradaki yanıtı veren küçücük HTTP sunucusu. */
    private class TinyServer : java.io.Closeable {
        private val socket = java.net.ServerSocket(0, 50, java.net.InetAddress.getByName("127.0.0.1"))
        private val replies = java.util.concurrent.LinkedBlockingQueue<Pair<Int, String>>()
        val heads = java.util.concurrent.CopyOnWriteArrayList<String>()
        val port get() = socket.localPort
        private val worker = kotlin.concurrent.thread(isDaemon = true) {
            runCatching {
                while (true) socket.accept().use { s ->
                    val input = s.getInputStream()
                    val head = StringBuilder()
                    while (!head.endsWith("\r\n\r\n")) { val b = input.read(); if (b < 0) break; head.append(b.toChar()) }
                    heads += head.toString()
                    val len = Regex("(?i)content-length: (\\d+)").find(head)?.groupValues?.get(1)?.toInt() ?: 0
                    var left = len
                    while (left > 0) { val n = input.read(ByteArray(left)); if (n < 0) break; left -= n }
                    val (code, body) = replies.take()
                    val bytes = body.toByteArray()
                    s.getOutputStream().apply { write("HTTP/1.1 $code X\r\nContent-Length: ${bytes.size}\r\nConnection: close\r\n\r\n".toByteArray()); write(bytes); flush() }
                }
            }
        }
        fun enqueue(code: Int, body: String) { replies.put(code to body) }
        override fun close() { socket.close() }
    }

    private fun await(ms: Long = 10_000, ok: () -> Boolean) {
        val end = System.currentTimeMillis() + ms
        while (!ok()) { check(System.currentTimeMillis() < end) { "beklenen durum gelmedi: node=${LocalBotEngine.node.value} hata=${LocalBotEngine.errors.value}" }; Thread.sleep(20) }
    }
}
