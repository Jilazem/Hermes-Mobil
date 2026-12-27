package com.hermes.mobile.bots

import com.hermes.mobile.data.bots.BotLibrary
import com.hermes.mobile.data.bots.OpenBotImporter
import com.hermes.mobile.data.bots.OpenBotMemoryStore
import com.hermes.mobile.data.bots.OpenBotProviders
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.file.Files

class OpenBotGrokDotsTest {
    @Test
    fun `parses grok-bot-export fenced json with trailing comma smart quotes and redacts secrets`() {
        val raw = """
            Here is my export:
            ```json
            {
              “format”: “grok-bot-export”,
              "version": 1,
              "bots": [
                {
                  "name": "Grok X Scout",
                  "title": "Real-time X & Tech Analyst",
                  "instructions": "Verify every claim with URLs. Key leaked: sk-1234567890abcdef123456",
                  "memories": ["Tracks open-weight MoE releases",],
                  "user_facts": ["Prefers concise Turkish briefs"],
                  "skills": [{"name": "Triangulate", "description": "Check 2 sources", "instructions": "Always cite two links"}],
                  "routines": [{"name": "Morning Digest", "schedule_text": "Every weekday 08:30", "instruction": "Scan AI news"}],
                }
              ]
            }
            ```
        """.trimIndent()

        var seq = 0
        val summary = OpenBotImporter.parse(raw, newId = { "imp-${++seq}" }, now = 1_000L)
        assertEquals(1, summary.bots.size)
        val item = summary.bots.single()
        assertEquals("grok-bot", item.sourceKind)
        assertEquals("Grok X Scout", item.bot.name)
        assertTrue(item.bot.netAccess)
        assertTrue(item.bot.browserUse)
        assertTrue(item.bot.deepDive)
        assertTrue(item.bot.persona.contains("Triangulate"))
        assertFalse(item.bot.persona.contains("sk-1234567890"))
        assertTrue(item.bot.persona.contains("[GİZLİ-TEMİZLENDİ]"))
        assertEquals(2, item.memories.size)
        assertEquals(1, item.routineNotes.size)

        val dir = Files.createTempDirectory("grok-import").toFile()
        try {
            val saved = OpenBotImporter.applyImport(dir, summary) { it }
            assertEquals(1, saved.size)
            val mems = OpenBotMemoryStore.listEntries(dir, saved.single().id)
            assertEquals(3, mems.size) // 2 memories + 1 routine note
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun `parses openai dots export and plain markdown fallback`() {
        val dotsJson = """{"format":"dots-export","bots":[{"name":"Research Dot","title":"Autonomous Researcher","instructions":"Deep dive all sources","memories":["Project A deadline Friday"]}]}"""
        val s1 = OpenBotImporter.parse(dotsJson, newId = { "d1" })
        assertEquals("openai-dots", s1.bots.single().sourceKind)
        assertEquals("Research Dot", s1.bots.single().bot.name)
        assertTrue("brief-writer" in s1.bots.single().bot.skills)

        val plain = OpenBotImporter.parse("# Hukuk Asistanı\nKısa özetler yazar.\nHer zaman kanun maddesi ver.", newId = { "p1" })
        assertEquals("Hukuk Asistanı", plain.bots.single().bot.name)
        assertTrue(plain.bots.single().bot.persona.contains("kanun maddesi"))
    }

    @Test
    fun `OpenBotProviders normalizes endpoints and grok dots team resolves all members`() {
        assertEquals("https://api.x.ai/v1", OpenBotProviders.normalizeBaseUrl("https://api.x.ai"))
        assertEquals("https://api.openai.com/v1", OpenBotProviders.normalizeBaseUrl("https://api.openai.com/v1/chat/completions"))
        assertEquals(OpenBotProviders.GROK, OpenBotProviders.spec("grok").id)
        assertEquals(OpenBotProviders.OPENAI, OpenBotProviders.spec("openai").id)

        val members = BotLibrary.members(OpenBotImporter.GROK_AND_DOTS_TEAM, OpenBotImporter.GROK_AND_DOTS_TEMPLATES)
        assertEquals(4, members.size)
    }
}
