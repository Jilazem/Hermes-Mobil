package com.hermes.mobile.bots

import com.hermes.mobile.data.bots.BotMessage
import com.hermes.mobile.data.bots.BotTurnHistory
import com.hermes.mobile.data.bots.BotConversation
import com.hermes.mobile.data.bots.LocalBotEngine
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class LocalBotEngineTurnTest {
    @Test
    fun `queued boundary excludes future user messages and answers are inserted in turn order`() {
        val a = BotMessage("user", "A", 10)
        val b = BotMessage("user", "B", 20)
        val c = BotMessage("user", "C", 30)
        val stored = BotConversation("c1", "bot", messages = listOf(a, b, c))

        assertEquals(listOf(a), BotTurnHistory.through(stored, 10).messages)
        val withA = BotTurnHistory.withAnswer(stored, 10, BotMessage("assistant", "A yanıtı", 11))!!
        assertEquals(listOf("A", "A yanıtı", "B", "C"), withA.messages.map { it.text })
        val bContext = BotTurnHistory.through(withA, 20)
        assertEquals(listOf("A", "A yanıtı", "B"), bContext.messages.map { it.text })
        val ordered = BotTurnHistory.withAnswer(withA, 20, BotMessage("assistant", "B yanıtı", 21))!!
        assertEquals(listOf("A", "A yanıtı", "B", "B yanıtı", "C"), ordered.messages.map { it.text })
        assertNull(BotTurnHistory.withAnswer(ordered, 99, BotMessage("assistant", "late", 100)))

        val retried = BotTurnHistory.withAnswer(ordered, 20, BotMessage("assistant", "B yeni yanıt", 22))!!
        assertEquals(listOf("A", "A yanıtı", "B", "B yeni yanıt", "C"), retried.messages.map { it.text })
    }

    @Test
    fun `normal and tool stream requests share bearer header behavior`() {
        val normal = LocalBotEngine.chatRequest("https://example.invalid/chat/completions", "{}", "test-key", eventStream = true)
        val tool = LocalBotEngine.chatRequest("https://example.invalid/chat/completions", "{}", null, eventStream = true)
        assertEquals("Bearer test-key", normal.header("Authorization"))
        assertNull(tool.header("Authorization"))
        assertEquals("text/event-stream", normal.header("Accept"))
    }

    @Test
    fun `local health failures can be reset and updates are synchronized`() {
        LocalBotEngine.recordLocalSuccess()
        assertEquals(1, LocalBotEngine.recordLocalFailure())
        assertEquals(2, LocalBotEngine.recordLocalFailure())
        LocalBotEngine.recordLocalSuccess()
        assertEquals(1, LocalBotEngine.recordLocalFailure())
        val pool = java.util.concurrent.Executors.newFixedThreadPool(4)
        try {
            val counts = (1..40).map { pool.submit<Int> { LocalBotEngine.recordLocalFailure() } }
            assertEquals((2..41).toSet(), counts.map { it.get() }.toSet())
        } finally {
            pool.shutdownNow()
            LocalBotEngine.recordLocalSuccess()
        }
    }
}
