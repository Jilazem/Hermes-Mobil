package com.hermes.mobile.bots

import com.hermes.mobile.data.bots.OpenBotImporter
import com.hermes.mobile.data.bots.OpenBotMemoryStore
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.file.Files
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors

class OpenBotPrivacyAndConcurrencyTest {
    @Test
    fun `parallel memory writes keep every distinct entry`() {
        val dir = Files.createTempDirectory("memory-parallel").toFile()
        try {
            val pool = Executors.newFixedThreadPool(8)
            val gate = CountDownLatch(1)
            val jobs = (0 until 40).map { index -> pool.submit { gate.await(); OpenBotMemoryStore.addEntry(dir, "bot", "fact-$index") } }
            gate.countDown()
            jobs.forEach { it.get() }
            pool.shutdown()
            val entries = OpenBotMemoryStore.listEntries(dir, "bot")
            assertEquals(40, entries.size)
            assertEquals(40, entries.map { it.substringAfter("] ") }.toSet().size)
        } finally { dir.deleteRecursively() }
    }

    @Test
    fun `same minute briefs with same title do not replace each other`() {
        val dir = Files.createTempDirectory("brief-parallel").toFile()
        try {
            val pool = Executors.newFixedThreadPool(8)
            val gate = CountDownLatch(1)
            val jobs = (0 until 24).map { index -> pool.submit { gate.await(); OpenBotMemoryStore.saveBrief(dir, "bot", "Rapor", "İçerik $index") } }
            gate.countDown()
            jobs.forEach { it.get() }
            pool.shutdown()
            val briefs = OpenBotMemoryStore.listBriefs(dir, "bot")
            assertEquals(20, briefs.size) // listBriefs intentionally returns newest 20
            val all = OpenBotMemoryStore.briefsDir(dir, "bot").listFiles()!!.filter { it.extension == "md" }
            assertEquals(24, all.size)
            assertEquals(24, all.map { it.readText() }.toSet().size)
        } finally { dir.deleteRecursively() }
    }

    @Test
    fun `decoded json values redact secrets in persona memories routine and skill fields`() {
        val secret = "sk-1234567890abcdef123456"
        val json = """{"format":"grok-bot-export","bots":[{"name":"N","instructions":"role $secret","skills":[{"name":"S","description":"desc $secret","instructions":"step $secret"}],"memories":["fact $secret"],"user_facts":["pref $secret"],"routines":[{"name":"R $secret","schedule_text":"at $secret","instruction":"do $secret"}]}]}"""
        val encoded = json.replace("sk-", "sk\\u002d")
        assertFalse(encoded.contains(secret))
        val item = OpenBotImporter.parse(encoded, { "id" }).bots.single()
        val persisted = listOf(item.bot.name, item.bot.role, item.bot.persona) + item.memories + item.routineNotes
        assertTrue(persisted.all { secret !in it })
        assertTrue(item.bot.persona.contains("[GİZLİ-TEMİZLENDİ]"))
        assertTrue(item.memories.all { it.contains("[GİZLİ-TEMİZLENDİ]") })
        assertTrue(item.routineNotes.single().contains("[GİZLİ-TEMİZLENDİ]"))
    }

    @Test
    fun `broken json is rejected while markdown stays plain text`() {
        val malformed = "```json\n{\"bots\":[}\n```"
        assertTrue(runCatching { OpenBotImporter.parse(malformed, { "id" }) }.exceptionOrNull() is IllegalArgumentException)
        for (invalid in listOf("{\"bots\":[", "{\"bots\":[]}", "```json\n[]\n```")) {
            assertTrue(runCatching { OpenBotImporter.parse(invalid, { "id" }) }.exceptionOrNull() is IllegalArgumentException)
        }
        val markdown = OpenBotImporter.parse("# Başlık\nRol metni ve { örnek }", { "id" })
        assertEquals("Başlık", markdown.bots.single().bot.name)
        assertFalse(markdown.bots.single().bot.persona.isBlank())
    }
}
