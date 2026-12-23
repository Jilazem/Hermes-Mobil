package com.hermes.mobile

import com.hermes.mobile.data.GatewayEvent
import com.hermes.mobile.data.HermesSession
import com.hermes.mobile.data.LiveTurnPhase
import com.hermes.mobile.data.SessionTelemetryFormat
import com.hermes.mobile.data.SessionTelemetryParser
import com.hermes.mobile.data.SessionTelemetrySnapshot
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class V940SessionTokensAndOperationsTest {

    private val json = Json { ignoreUnknownKeys = true; isLenient = true }

    @Test
    fun `HermesSession decodes full Original Hermes token cache reasoning cost and live operation fields`() {
        val raw = """
            {
              "id": "uyap-5099049aa",
              "title": "UYAP Kamulaştırma İnceleme",
              "model": "gemini-4-neon",
              "input_tokens": 225869,
              "output_tokens": 19102,
              "cache_read_tokens": 904778,
              "cache_write_tokens": 1200,
              "reasoning_tokens": 8826,
              "api_call_count": 19,
              "tool_call_count": 56,
              "estimated_cost_usd": 1.0998537,
              "actual_cost_usd": null,
              "last_activity_description": "terminal command running (40s elapsed)"
            }
        """.trimIndent()

        val session = json.decodeFromString(HermesSession.serializer(), raw)
        assertEquals(225869L, session.inputTokens)
        assertEquals(19102L, session.outputTokens)
        assertEquals(244971L, session.totalTokens)
        assertEquals(904778L, session.cacheReadTokens)
        assertEquals(1200L, session.cacheWriteTokens)
        assertEquals(8826L, session.reasoningTokens)
        assertEquals(19, session.apiCallCount)
        assertEquals(56, session.toolCallCount)
        assertEquals(1.0998537, session.effectiveCostUsd ?: 0.0, 0.0001)
        assertEquals("terminal command running (40s elapsed)", session.lastActivityDescription)

        val snap = SessionTelemetryParser.fromRestSession(session)
        assertNotNull(snap)
        val metaTr = SessionTelemetryFormat.rowCompactMeta(snap, en = false)
        assertEquals("🪙 ↑226k ↓19,1k · ⚡905k · 🔧 56 işlem · $1.10", metaTr)
        assertEquals(
            "⚙ terminal command running (40s elapsed)",
            SessionTelemetryFormat.activeOperationText(snap, busy = false, en = false),
        )
    }

    @Test
    fun `HermesSession tolerates explicit null token and counter fields without decode crash`() {
        val raw = """
            {
              "id": "local-null-test",
              "input_tokens": null,
              "output_tokens": null,
              "cache_read_tokens": null,
              "cache_write_tokens": null,
              "reasoning_tokens": null,
              "api_call_count": null,
              "tool_call_count": null,
              "estimated_cost_usd": 0.0,
              "actual_cost_usd": null,
              "last_activity_description": "5 dk önce"
            }
        """.trimIndent()

        val session = json.decodeFromString(HermesSession.serializer(), raw)
        assertEquals(0L, session.inputTokens)
        assertEquals(0L, session.outputTokens)
        assertEquals(0L, session.cacheReadTokens)
        assertEquals(0L, session.reasoningTokens)
        assertEquals(0, session.toolCallCount)
        assertEquals(0, session.apiCallCount)
        assertNull(session.effectiveCostUsd)
        // Salt göreli zaman damgası canlı işlem sanılmamalı, boş oturumda uydurma telemetri çizilmemeli
        assertNull(SessionTelemetryParser.fromRestSession(session))
    }

    @Test
    fun `SessionTelemetryParser parses canonical session usage ticks and nested message complete usage`() {
        val midTurnTick = json.parseToJsonElement(
            """
            {
              "input_tokens": 64344,
              "output_tokens": 6510,
              "cache_read_tokens": 1065712,
              "reasoning_tokens": 2257,
              "api_calls": 22,
              "last_prompt_tokens": 82000,
              "context_length": 200000,
              "tokens_per_s": 31.4
            }
            """.trimIndent(),
        ).jsonObject

        val snap1 = SessionTelemetryParser.fromWsPayload(midTurnTick)
        assertNotNull(snap1)
        assertEquals(64344L, snap1!!.inputTokens)
        assertEquals(6510L, snap1.outputTokens)
        assertEquals(1065712L, snap1.cacheReadTokens)
        assertEquals(2257L, snap1.reasoningTokens)
        assertEquals(22, snap1.apiCallCount)
        assertEquals(41, snap1.contextPercent)
        assertEquals(31.4, snap1.avgTokensPerSec ?: 0.0, 0.01)

        // message.complete içindeki kısmi `usage` nesnesi cache_read_tokens taşımasa bile önceki sayacı sıfırlamamalı
        val completePayload = json.parseToJsonElement(
            """
            {
              "text": "Tamamlandı",
              "usage": {
                "input": 68900,
                "output": 7120,
                "reasoning": 2500,
                "calls": 23,
                "context_used": 86000,
                "context_max": 200000,
                "context_percent": 43
              }
            }
            """.trimIndent(),
        ).jsonObject

        val snap2 = SessionTelemetryParser.fromWsPayload(completePayload, previous = snap1)
        assertNotNull(snap2)
        assertEquals(68900L, snap2!!.inputTokens)
        assertEquals(7120L, snap2.outputTokens)
        assertEquals(1065712L, snap2.cacheReadTokens)
        assertEquals(2500L, snap2.reasoningTokens)
        assertEquals(23, snap2.apiCallCount)
        assertEquals(43, snap2.contextPercent)
    }

    @Test
    fun `summarizeToolOperation and compactDetailPreview extract crisp command and progress labels`() {
        val startPayload = json.parseToJsonElement(
            """
            {
              "tool_id": "call_1",
              "name": "terminal",
              "args": {
                "command": "pytest tests/test_gateway.py -q"
              }
            }
            """.trimIndent(),
        ).jsonObject
        val ev = GatewayEvent(type = "tool.start", sessionId = "s1", payload = startPayload)
        assertEquals("terminal · pytest tests/test_gateway.py -q", ev.toolPreview)

        val progressPayload = json.parseToJsonElement(
            """
            {
              "tool_id": "call_2",
              "name": "rapor_kontrol",
              "percent": 75,
              "message": "6 kapı doğrulanıyor"
            }
            """.trimIndent(),
        ).jsonObject
        assertEquals(
            "rapor_kontrol · %75 · 6 kapı doğrulanıyor",
            SessionTelemetryParser.summarizeToolOperation("rapor_kontrol", progressPayload),
        )

        val jsonDetail = """{"path":"/Users/gokhanuzman/hermes-agent/tui_gateway/methods_session.py","start_line":1}"""
        val compact = SessionTelemetryParser.compactDetailPreview(jsonDetail)
        assertNotNull(compact)
        assertTrue("Beklenen kısaltılmış dosya yolu, gelen: $compact", compact!!.contains("tui_gateway/methods_session.py"))
    }

    @Test
    fun `mergeRestFloor preserves live ahead counters and active phase while absorbing REST cost and cache`() {
        val live = SessionTelemetrySnapshot(
            inputTokens = 12_000L,
            outputTokens = 1_500L,
            toolCallCount = 9,
            activeOperation = "read_file · Models.kt",
            livePhase = LiveTurnPhase.ToolRunning,
        )
        val rest = SessionTelemetrySnapshot(
            inputTokens = 10_500L,
            outputTokens = 1_200L,
            cacheReadTokens = 88_400L,
            reasoningTokens = 940L,
            toolCallCount = 7,
            costUsd = 0.42,
        )
        val merged = live.mergeRestFloor(rest)
        assertEquals(12_000L, merged.inputTokens)
        assertEquals(1_500L, merged.outputTokens)
        assertEquals(88_400L, merged.cacheReadTokens)
        assertEquals(940L, merged.reasoningTokens)
        assertEquals(9, merged.toolCallCount)
        assertEquals(0.42, merged.costUsd ?: 0.0, 0.001)
        assertEquals("⚙ read_file · Models.kt", SessionTelemetryFormat.activeOperationText(merged, busy = true, en = false))
    }
}
