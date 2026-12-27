package com.hermes.mobile.bots

import com.hermes.mobile.data.bots.BotConversation
import com.hermes.mobile.data.bots.BotMessage
import com.hermes.mobile.data.bots.OpenBotBrowser
import com.hermes.mobile.data.bots.OpenBotMath
import com.hermes.mobile.data.bots.OpenBotMemoryStore
import com.hermes.mobile.data.bots.OpenBotRuntime
import com.hermes.mobile.data.bots.OpenBotSkillStore
import com.hermes.mobile.data.bots.OpenBotTools
import com.hermes.mobile.data.bots.PhoneBot
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.file.Files

class OpenBotV2Test {
    @Test
    fun `OpenBotMemoryStore saves deduplicates searches deletes and builds prompt block`() {
        val dir = Files.createTempDirectory("openbot-mem").toFile()
        try {
            assertTrue(OpenBotMemoryStore.addEntry(dir, "bot-1", "Kullanıcı kısa Türkçe özet tercih eder", "tercih"))
            assertTrue(OpenBotMemoryStore.addEntry(dir, "bot-1", "Kullanıcı kısa Türkçe özet tercih eder", "tercih"))
            assertTrue(OpenBotMemoryStore.addEntry(dir, "bot-1", "Ling-3.3-flash MIT lisanslıdır", "kaynak"))

            val all = OpenBotMemoryStore.listEntries(dir, "bot-1")
            assertEquals(2, all.size)
            assertTrue(OpenBotMemoryStore.search(dir, "bot-1", "MIT").single().contains("Ling-3.3-flash"))
            assertTrue(OpenBotMemoryStore.promptBlock(dir, "bot-1").contains("Türkçe özet"))

            assertEquals(1, OpenBotMemoryStore.deleteMatching(dir, "bot-1", "Ling-3.3"))
            assertEquals(1, OpenBotMemoryStore.listEntries(dir, "bot-1").size)

            val brief = OpenBotMemoryStore.saveBrief(dir, "bot-1", "Ling Analizi", "Bulgular: MIT lisans.")
            assertTrue(brief.file.isFile)
            assertEquals(1, OpenBotMemoryStore.listBriefs(dir, "bot-1").size)
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun `OpenBotSkillStore builds prompt block for selected skills`() {
        val block = OpenBotSkillStore.promptBlock(listOf("deep-verify", "x-analyst", "unknown"))
        assertTrue(block.contains("Derin Doğrulama"))
        assertTrue(block.contains("X & Gündem Analizi"))
        assertFalse(block.contains("unknown"))
    }

    @Test
    fun `OpenBotMath evaluates arithmetic percentages and rejects invalid expressions`() {
        assertEquals("36.666667", OpenBotMath.eval("(41 - 30) / 30 * 100"))
        assertEquals("250", OpenBotMath.eval("1000 * 25%"))
        assertEquals("14", OpenBotMath.eval("2 + 3 * 4"))
        assertEquals("8", OpenBotMath.eval("2 ^ 3"))
        assertTrue(runCatching { OpenBotMath.eval("1 / 0") }.isFailure)
        assertTrue(runCatching { OpenBotMath.eval("exec(1)") }.isFailure)
    }

    @Test
    fun `OpenBotBrowser parses indexed DOM elements for browser-use style interaction`() {
        val json = """{"title":"HuggingFace","url":"https://huggingface.co","text":"Model Card","links":[{"t":"Files","u":"https://huggingface.co/files"}],"elements":[{"i":1,"k":"Input","t":"Search models","u":""},{"i":2,"k":"Link","t":"Files","u":"https://huggingface.co/files"}]}"""
        val snap = OpenBotBrowser.parseSnapshotJson(json, "https://huggingface.co", "Aşağı kaydırıldı")
        assertEquals("HuggingFace", snap.title)
        assertEquals(2, snap.elements.size)
        assertEquals(1, snap.elements[0].index)
        assertEquals("Input", snap.elements[0].kind)
        assertEquals("https://huggingface.co/files", snap.elements[1].href)
        assertEquals("Aşağı kaydırıldı", snap.actionNote)
    }

    @Test
    fun `OpenBotRuntime anti-loop breaker blocks duplicate identical tool calls`() = runBlocking {
        val bot = PhoneBot(id = "r1", name = "Araştırmacı", netAccess = true, deepDive = true, skills = listOf("deep-verify"))
        val convo = BotConversation("c1", bot.id, messages = listOf(BotMessage("user", "Test")))
        var toolExecCount = 0
        var round = 0
        val out = OpenBotRuntime.run(
            context = null,
            bot = bot,
            conversation = convo,
            initialModel = "ds4",
            streamCall = { reqJson, _ ->
                round++
                when (round) {
                    1 -> OpenBotRuntime.StreamOutcome("", listOf(OpenBotRuntime.ToolCall("c1", "web_search", """{"query":"same"}""")), "ds4", "tool_calls")
                    2 -> OpenBotRuntime.StreamOutcome("", listOf(OpenBotRuntime.ToolCall("c2", "web_search", """{"query":"same"}""")), "ds4", "tool_calls")
                    else -> {
                        assertTrue(reqJson.contains("zaten yaptın"))
                        OpenBotRuntime.StreamOutcome("Tamamlandı.", emptyList(), "ds4", "stop")
                    }
                }
            },
            onStatus = {},
            onStepsChanged = {},
            onVisibleText = {},
            toolExecutor = { _, _, _ ->
                toolExecCount++
                OpenBotTools.ExecutionResult("Web araması", true, "Sonuç 1")
            },
        )
        assertEquals(1, toolExecCount)
        assertEquals("Tamamlandı.", out.answer)
        assertTrue(out.steps.any { !it.ok && it.text.contains("Yinelenen") })
    }
}
