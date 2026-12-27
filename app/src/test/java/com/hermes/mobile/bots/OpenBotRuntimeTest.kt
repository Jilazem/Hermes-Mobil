package com.hermes.mobile.bots

import com.hermes.mobile.data.bots.BotConversation
import com.hermes.mobile.data.bots.BotMessage
import com.hermes.mobile.data.bots.BotSse
import com.hermes.mobile.data.bots.OpenBotComputerClient
import com.hermes.mobile.data.bots.OpenBotRuntime
import com.hermes.mobile.data.bots.OpenBotTools
import com.hermes.mobile.data.bots.PhoneBot
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class OpenBotRuntimeTest {
    private val researcher = PhoneBot(
        id = "arastirma",
        name = "Araştırma Masası",
        role = "Derin araştırma",
        persona = "İddiaları URL ile kanıtla.",
        netAccess = true,
        browserUse = true,
        deepDive = true,
        phoneUse = false,
        computerUse = false,
    )

    @Test
    fun `toolSpecs reflects per-bot capability switches`() {
        val names = OpenBotTools.toolSpecs(researcher).map {
            it.jsonObject["function"]!!.jsonObject["name"]!!.jsonPrimitive.content
        }.toSet()
        assertTrue("web_search" in names)
        assertTrue("fetch_x" in names)
        assertTrue("fetch_url" in names)
        assertTrue("read_x_feed" in names)
        assertTrue("browser_open" in names)
        assertFalse("mobile_use" in names)
        assertFalse("computer_use" in names)

        val fullBot = researcher.copy(phoneUse = true, computerUse = true)
        val fullNames = OpenBotTools.toolSpecs(fullBot).map {
            it.jsonObject["function"]!!.jsonObject["name"]!!.jsonPrimitive.content
        }.toSet()
        assertTrue("mobile_use" in fullNames)
        assertTrue("computer_use" in fullNames)
    }

    @Test
    fun `parseDuckDuckGoHtml unwraps uddg redirect urls and snippets`() {
        val html = """
            <div class="result">
              <a class="result__a" href="//duckduckgo.com/l/?uddg=https%3A%2F%2Fhuggingface.co%2FinclusionAI%2FLing-3.3-flash&amp;rut=1">inclusionAI/Ling-3.3-flash · Hugging Face</a>
              <a class="result__snippet">Open-source 560B MoE model with 25B active parameters.</a>
            </div>
        """.trimIndent()
        val hits = OpenBotTools.parseDuckDuckGoHtml(html)
        assertEquals(1, hits.size)
        assertEquals("https://huggingface.co/inclusionAI/Ling-3.3-flash", hits[0].url)
        assertTrue(hits[0].title.contains("Ling-3.3-flash"))
        assertTrue(hits[0].snippet.contains("560B MoE"))
    }

    @Test
    fun `BotSse parses streaming tool_calls deltas and finish_reason`() {
        val line1 = """data: {"model":"DeepSeek-V4.1","choices":[{"delta":{"tool_calls":[{"index":0,"id":"call_1","type":"function","function":{"name":"web_search","arguments":"{\"query\":\"Ling"}}]}}]}"""
        val line2 = """data: {"choices":[{"delta":{"tool_calls":[{"index":0,"function":{"arguments":" 3.3\"}"}}]},"finish_reason":"tool_calls"}]}"""
        val p1 = BotSse.parse(line1)!!
        val p2 = BotSse.parse(line2)!!
        assertEquals("DeepSeek-V4.1", p1.model)
        assertEquals(1, p1.toolCalls.size)
        assertEquals("call_1", p1.toolCalls[0].id)
        assertEquals("web_search", p1.toolCalls[0].name)
        assertEquals("""{"query":"Ling""", p1.toolCalls[0].arguments)
        assertEquals("tool_calls", p2.finishReason)
        assertEquals(""" 3.3"}""", p2.toolCalls[0].arguments)
    }

    @Test
    fun `OpenBotRuntime runs multi-round deep dive tool loop and records real steps`() = runBlocking {
        val convo = BotConversation(
            id = "c-dive",
            botId = researcher.id,
            messages = listOf(BotMessage("user", "Ling-3.3-flash benchmarklarını doğrula")),
        )
        var round = 0
        val capturedSteps = mutableListOf<List<String>>()
        val outcome = OpenBotRuntime.run(
            context = null,
            bot = researcher,
            conversation = convo,
            initialModel = "DeepSeek-V4.1",
            streamCall = { reqJson, onText ->
                round++
                if (round == 1) {
                    assertTrue(reqJson.contains("web_search"))
                    assertTrue(reqJson.contains("browser_open"))
                    OpenBotRuntime.StreamOutcome(
                        content = "",
                        toolCalls = listOf(
                            OpenBotRuntime.ToolCall("call_1", "web_search", """{"query":"Ling-3.3-flash benchmark"}"""),
                            OpenBotRuntime.ToolCall("call_2", "browser_open", """{"url":"https://huggingface.co/inclusionAI/Ling-3.3-flash"}"""),
                        ),
                        model = "DeepSeek-V4.1",
                        finishReason = "tool_calls",
                    )
                } else {
                    assertTrue(reqJson.contains("tool_call_id"))
                    assertTrue(reqJson.contains("MIT"))
                    val ans = "Doğrulandı: Ling-3.3-flash 560B/25B MoE, MIT lisanslıdır."
                    onText(ans)
                    OpenBotRuntime.StreamOutcome(
                        content = ans,
                        toolCalls = emptyList(),
                        model = "DeepSeek-V4.1",
                        finishReason = "stop",
                    )
                }
            },
            onStatus = {},
            onStepsChanged = { capturedSteps += it },
            onVisibleText = {},
            toolExecutor = { name, _, _ ->
                if (name == "web_search") OpenBotTools.ExecutionResult("Web araması: Ling-3.3-flash", true, "1. HuggingFace https://huggingface.co/inclusionAI/Ling-3.3-flash")
                else OpenBotTools.ExecutionResult("Tarayıcı: huggingface.co", true, "MIT License, 560B total / 25B active")
            },
        )
        assertEquals(2, round)
        assertTrue(outcome.answer.contains("MIT lisanslıdır"))
        assertEquals(2, outcome.steps.size)
        assertTrue(capturedSteps.last().any { it.contains("Web araması") })
    }

    @Test
    fun `runtime enforces four calls and pairs every requested call with a tool result`() = runBlocking {
        val convo = BotConversation(
            id = "c-limit",
            botId = researcher.id,
            messages = listOf(BotMessage("user", "Araştır")),
        )
        var round = 0
        val executed = mutableListOf<String>()
        val outcome = OpenBotRuntime.run(
            context = null,
            bot = researcher,
            conversation = convo,
            initialModel = "test-model",
            streamCall = { reqJson, _ ->
                round++
                if (round == 1) {
                    assertTrue(reqJson.contains("\"tools\""))
                    OpenBotRuntime.StreamOutcome(
                        content = "",
                        toolCalls = listOf(
                            OpenBotRuntime.ToolCall("c0", "not_a_tool", "{}"),
                            OpenBotRuntime.ToolCall("c1", "web_search", "{\"query\":\"one\"}"),
                            OpenBotRuntime.ToolCall("c2", "web_search", "{\"query\":\"two\"}"),
                            OpenBotRuntime.ToolCall("c3", "web_search", "{\"query\":\"three\"}"),
                            OpenBotRuntime.ToolCall("c4", "web_search", "{\"query\":\"four\"}"),
                        ),
                        model = "test-model",
                        finishReason = "tool_calls",
                    )
                } else {
                    // Tüm beş çağrıya birer sonuç iletildi; araca izin verilmeyen ve beşinci çağrı yürütülmedi.
                    listOf("c0", "c1", "c2", "c3", "c4").forEach { id ->
                        assertTrue(reqJson.contains("\"tool_call_id\":\"$id\""))
                    }
                    OpenBotRuntime.StreamOutcome("Bitti", emptyList(), "test-model", "stop")
                }
            },
            onStatus = {},
            onStepsChanged = {},
            onVisibleText = {},
            toolExecutor = { name, args, _ ->
                executed += args
                OpenBotTools.ExecutionResult(name, true, "ok")
            },
        )
        assertEquals(2, round)
        assertEquals(3, executed.size)
        assertTrue(executed.none { it == "{}" || it.contains("four") })
        assertEquals("Bitti", outcome.answer)
    }

    @Test
    fun `a model cannot run tools on the final toolless round`() = runBlocking {
        val bot = researcher.copy(deepDive = false)
        var round = 0
        var executions = 0
        val outcome = OpenBotRuntime.run(
            context = null, bot = bot, initialModel = "test",
            conversation = BotConversation("last", bot.id, messages = listOf(BotMessage("user", "hesapla"))),
            streamCall = { _, _ ->
                round++
                val call = OpenBotRuntime.ToolCall("id$round", "calc", """{"expression":"$round+1"}""")
                OpenBotRuntime.StreamOutcome(if (round == 5) "Son" else "", listOf(call), "test", "tool_calls")
            },
            onStatus = {}, onStepsChanged = {}, onVisibleText = {},
            toolExecutor = { name, _, _ -> executions++; OpenBotTools.ExecutionResult(name, true, "ok") },
        )
        assertEquals(5, round)
        assertEquals(4, executions)
        assertEquals("Son", outcome.answer)
    }

    @Test
    fun `OpenBotComputerClient normalizes mcp and root urls to openbot computer`() {
        assertEquals(
            "https://example.com/kapi/abc/openbot/computer",
            OpenBotComputerClient.normalizeEndpoint("https://example.com/kapi/abc/mcp"),
        )
        assertEquals(
            "https://example.com/kapi/abc/openbot/computer",
            OpenBotComputerClient.normalizeEndpoint("https://example.com/kapi/abc/openbot/computer/"),
        )
        assertEquals(
            "http://192.168.1.101:8781/openbot/computer",
            OpenBotComputerClient.normalizeEndpoint("http://192.168.1.101:8781"),
        )
    }
}
