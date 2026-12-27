package com.hermes.mobile.bots

import com.hermes.mobile.data.bots.BotConversation
import com.hermes.mobile.data.bots.BotMessage
import com.hermes.mobile.data.bots.BotSse
import com.hermes.mobile.data.bots.OpenBotDsmlParser
import com.hermes.mobile.data.bots.OpenBotPolicy
import com.hermes.mobile.data.bots.OpenBotRuntime
import com.hermes.mobile.data.bots.OpenBotTools
import com.hermes.mobile.data.bots.PhoneBot
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class OpenBotDsmlParserTest {
    private val leakedSample = """
        Kart çerçeveyi %98 dolduruyor (1876/1920 px) — kamerayı geri çekiyorum.

        <｜DSML｜ calls>
        <｜DSML｜ invoke name="computer_use">
        <｜DSML｜ parameter name="target" string="true">win11</｜DSML｜ parameter>
        <｜DSML｜ parameter name="action" string="true">shell</｜DSML｜ parameter>
        <｜DSML｜ parameter name="command" string="true">bob eval scene.pipe --spp 4 --frames 4</｜DSML｜ parameter>
        </｜DSML｜ invoke>
        </｜DSML｜ calls>
    """.trimIndent()

    @Test
    fun `extractToolCalls recovers leaked DeepSeek DSML invoke blocks verbatim`() {
        val calls = OpenBotDsmlParser.extractToolCalls(leakedSample)
        assertEquals(1, calls.size)
        assertEquals("computer_use", calls[0].name)
        val args = Json.parseToJsonElement(calls[0].arguments).jsonObject
        assertEquals("win11", args["target"]!!.jsonPrimitive.content)
        assertEquals("shell", args["action"]!!.jsonPrimitive.content)
        assertEquals("bob eval scene.pipe --spp 4 --frames 4", args["command"]!!.jsonPrimitive.content)
    }

    @Test
    fun `BotSse visible strips complete and partial DSML blocks from user view`() {
        val clean = BotSse.visible(leakedSample)
        assertTrue(clean.contains("Kart çerçeveyi %98 dolduruyor"))
        assertFalse(clean.contains("DSML"))
        assertFalse(clean.contains("invoke"))

        val partial = "Kamerayı ayarlıyorum...\n<｜DSML｜ calls>\n<｜DSML｜ invoke name=\"comp"
        assertEquals("Kamerayı ayarlıyorum...", BotSse.visible(partial))
    }

    @Test
    fun `OpenBotRuntime continues seamlessly when model leaks DSML tool call in content`() = runBlocking {
        val bot = PhoneBot(
            id = "piko",
            name = "Piko",
            computerUse = true,
            permissionMode = OpenBotPolicy.MODE_FULL,
        )
        val convo = BotConversation("c-dsml", bot.id, messages = listOf(BotMessage("user", "Devam et")))
        var round = 0
        var executedCmd = ""
        val out = OpenBotRuntime.run(
            context = null,
            bot = bot,
            conversation = convo,
            initialModel = "DeepSeek-V4.1",
            streamCall = { _, _ ->
                round++
                if (round == 1) {
                    OpenBotRuntime.StreamOutcome(
                        content = leakedSample,
                        toolCalls = emptyList(),
                        model = "DeepSeek-V4.1",
                        finishReason = "stop",
                    )
                } else {
                    OpenBotRuntime.StreamOutcome(
                        content = "4 kare render tamamlandı (p4.y4m hazır).",
                        toolCalls = emptyList(),
                        model = "DeepSeek-V4.1",
                        finishReason = "stop",
                    )
                }
            },
            onStatus = {},
            onStepsChanged = {},
            onVisibleText = {},
            toolExecutor = { name, argsJson, _ ->
                assertEquals("computer_use", name)
                executedCmd = Json.parseToJsonElement(argsJson).jsonObject["command"]!!.jsonPrimitive.content
                OpenBotTools.ExecutionResult("Bilgisayar (win11 · shell)", true, "wall_ms=3200 p4.y4m OK")
            },
        )
        assertEquals(2, round)
        assertEquals("bob eval scene.pipe --spp 4 --frames 4", executedCmd)
        assertTrue(out.answer.contains("p4.y4m hazır"))
        assertFalse(out.answer.contains("DSML"))
    }
}
