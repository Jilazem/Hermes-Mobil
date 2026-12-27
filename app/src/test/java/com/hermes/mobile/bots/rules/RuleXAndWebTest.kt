package com.hermes.mobile.data.bots.rules

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RuleXAndWebTest {

    @Test
    fun xVeWebKurallariDogrulanirVeBotEslesir() {
        val xRule = BotRule(
            id = "x1",
            name = "Sabah X Özeti",
            trigger = RuleTrigger(TriggerKind.Time, sender = "@karpathy", contains = listOf("ai"), time = "09:00"),
            input = RuleInput.XFeed,
            step = StepKind.Summary,
            action = RuleAction(ActionKind.Notify),
            botId = "gozcu",
        )
        assertTrue(RuleGuard.problems(xRule).toString(), RuleGuard.problems(xRule).isEmpty())
        assertEquals("gozcu", WorkerBots.botFor(xRule))
        assertTrue(RuleWords.readText(xRule).contains("X (Twitter)"))

        val webNoUrl = BotRule(
            id = "w1",
            name = "RSS Özeti",
            trigger = RuleTrigger(TriggerKind.Time, time = "10:00"),
            input = RuleInput.WebFeed,
            step = StepKind.Summary,
            action = RuleAction(ActionKind.Notify),
            botId = "kasif",
        )
        assertTrue(RuleGuard.problems(webNoUrl).any { it.contains("https://") })
        val webOk = webNoUrl.copy(trigger = webNoUrl.trigger.copy(sourceUrl = "https://github.com/Jilazem/Hermes-Mobil/releases.atom"))
        assertTrue(RuleGuard.problems(webOk).toString(), RuleGuard.problems(webOk).isEmpty())
        assertEquals("kasif", WorkerBots.botFor(webOk))

        val hookBad = BotRule(
            id = "h1",
            name = "Webhook",
            trigger = RuleTrigger(TriggerKind.Manual),
            input = RuleInput.XFeed,
            step = StepKind.Summary,
            action = RuleAction(ActionKind.Webhook, to = "http://127.0.0.1:8080/hook"),
            botId = "kasif",
        )
        assertTrue(RuleGuard.problems(hookBad).any { it.contains("Webhook") })
        val hookOk = hookBad.copy(action = hookBad.action.copy(to = "https://hooks.example.com/services/abc"))
        assertTrue(RuleGuard.problems(hookOk).toString(), RuleGuard.problems(hookOk).isEmpty())
    }

    @Test
    fun rssVeAtomBeslemesiTemizAyristirilirVeFiltrelenir() {
        val atom = """
            <?xml version="1.0" encoding="utf-8"?>
            <feed xmlns="http://www.w3.org/2005/Atom">
              <entry>
                <title>Hermes Agent v9.6 Release</title>
                <link href="https://github.com/NousResearch/hermes-agent/releases/tag/v9.6"/>
                <summary>&lt;p&gt;Yeni &lt;b&gt;X bot&lt;/b&gt; ve MCP araçları eklendi.&lt;/p&gt;</summary>
              </entry>
              <entry>
                <title>Minor Docs Typo</title>
                <link href="https://github.com/NousResearch/hermes-agent/releases/tag/v9.5.1"/>
                <summary>Sadece doküman düzeltmesi.</summary>
              </entry>
            </feed>
        """.trimIndent()
        val all = RuleSources.parseWebFeedBody(atom, "https://github.com/NousResearch/hermes-agent/releases.atom")
        assertEquals(2, all.size)
        assertTrue(all[0].text.contains("Hermes Agent v9.6 Release"))
        assertTrue(all[0].text.contains("X bot"))
        assertFalse(all[0].text.contains("<b>"))

        val filtered = RuleSources.parseWebFeedBody(atom, "https://github.com/NousResearch/hermes-agent/releases.atom", listOf("mcp"))
        assertEquals(1, filtered.size)
        assertEquals("Hermes Agent v9.6 Release", filtered[0].sender)
    }

    @Test
    fun xPaylasimHermesGorevVeWebhookMotorCalistirir() = runBlocking {
        val book = RuleEngineTest.Book()
        val events = ArrayList<String>()
        val ports = object : RulePorts {
            override suspend fun think(rule: BotRule, step: StepKind, text: String) = "Hazır çıktı: $text"
            override suspend fun read(input: RuleInput) = listOf(Incoming(TriggerKind.Manual, app = "X", sender = "@karpathy", text = "Yeni AI sürümü yayınlandı"))
            override suspend fun notify(rule: BotRule, title: String, text: String) {}
            override suspend fun speak(text: String) {}
            override suspend fun mail(to: String, subject: String, body: String) {}
            override suspend fun replyDraft(rule: BotRule, e: Incoming, text: String) {}
            override suspend fun sendReply(e: Incoming, text: String) = true
            override suspend fun note(rule: BotRule, text: String) {}
            override suspend fun calendarDraft(rule: BotRule, text: String) {}
            override suspend fun macro(id: String) = "ok"
            override suspend fun xPostDraft(rule: BotRule, text: String) { events += "xpost:$text" }
            override suspend fun hermesTask(rule: BotRule, text: String) { events += "hermes:$text" }
            override suspend fun webhook(url: String, rule: BotRule, text: String) { events += "webhook:$url|$text" }
            override fun stopped() = false
        }
        val eng = RuleEngine(book, ports, SensitiveText(), { 1_800_000_000_000L }, { it - it % 86_400_000L })

        val rX = BotRule("rx", "X paylaşım", trigger = RuleTrigger(TriggerKind.Manual), input = RuleInput.XFeed, step = StepKind.PostDraft, action = RuleAction(ActionKind.XPostDraft), botId = "yayinci").approve()
        val rH = BotRule("rh", "Hermes derin", trigger = RuleTrigger(TriggerKind.Manual), input = RuleInput.XFeed, step = StepKind.None, action = RuleAction(ActionKind.HermesTask), botId = "kasif").approve()
        val rW = BotRule("rw", "Webhook", trigger = RuleTrigger(TriggerKind.Manual), input = RuleInput.XFeed, step = StepKind.Summary, action = RuleAction(ActionKind.Webhook, to = "https://hooks.example.com/a"), botId = "kasif").approve()
        book.list = listOf(rX, rH, rW)

        eng.fire("rx")
        eng.fire("rh")
        eng.fire("rw")

        assertEquals(3, events.size)
        assertTrue(events[0].startsWith("xpost:Hazır çıktı:"))
        assertTrue(events[1].startsWith("hermes:X · @karpathy"))
        assertTrue(events[2].startsWith("webhook:https://hooks.example.com/a|Hazır çıktı:"))
    }

    @Test
    fun konusarakXVeWebKuraliCikarilir() {
        val xJson = """{"ad":"Sabah X","tetik":"saat","uygulama":"","kimden":"@karpathy","gecen_sozcukler":["ai"],"saat":"09:00","gunler":[],"yer":"","okunacak":"x_akisi","bot_adimi":"ozetle","eylem":"bildir","mail_adresi":"","sabit_metin":""}"""
        val res = RuleDraft.read(xJson, "Her sabah 9'da @karpathy X akışında ai geçenleri özetle", "id1", 1L) as RuleDraft.Result.Card
        assertTrue(res.questions.toString(), res.questions.isEmpty())
        assertEquals(RuleInput.XFeed, res.rule.input)
        assertEquals("@karpathy", res.rule.trigger.sender)

        val webJson = """{"ad":"GitHub","tetik":"saat","uygulama":"","kimden":"","gecen_sozcukler":[],"saat":"10:00","gunler":[],"yer":"","okunacak":"web_rss","bot_adimi":"ozetle","eylem":"bildir","mail_adresi":"","sabit_metin":""}"""
        val wRes = RuleDraft.read(webJson, "Her sabah 10'da https://github.com/Jilazem/Hermes-Mobil/releases.atom adresini özetle", "id2", 1L) as RuleDraft.Result.Card
        assertTrue(wRes.questions.toString(), wRes.questions.isEmpty())
        assertEquals("https://github.com/Jilazem/Hermes-Mobil/releases.atom", wRes.rule.trigger.sourceUrl)
    }
}
