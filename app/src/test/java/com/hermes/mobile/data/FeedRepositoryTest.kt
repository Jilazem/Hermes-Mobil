package com.hermes.mobile.data

import com.hermes.mobile.data.db.HermesDatabase
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class FeedRepositoryTest {

    @get:Rule
    val tmp = TemporaryFolder()

    private lateinit var db: HermesDatabase
    private lateinit var repo: FeedRepository

    @Before
    fun setUp() {
        db = HermesDatabase.inMemory(RuntimeEnvironment.getApplication())
        repo = FeedRepository(
            dao = db.feedDao(),
            stateFile = File(tmp.root, "feed-state.json"),
            nowMs = { 50_000L },
        )
    }

    @After
    fun tearDown() {
        db.close()
    }

    @Test
    fun sayfaliJsonVeMediaTypeThreadAyristirmasiDogruCalisir() = runBlocking {
        val raw = """
            {
              "source": "x",
              "page_key": "2026-12-09",
              "items": [
                {
                  "id": "tw-100",
                  "author": "Karpathy",
                  "handle": "@karpathy",
                  "title": "LLM OS Notları",
                  "summary": "Bağlam yönetimi üzerine yeni yazı",
                  "thread": ["1/2 Kısa başlangıç", "2/2 Derin analiz"],
                  "image_urls": ["https://example.com/a.jpg"],
                  "source_url": "https://x.com/karpathy/status/100",
                  "published_at_ms": 1700000000000
                },
                {
                  "id": "tw-101",
                  "author": "Demo",
                  "handle": "@demo",
                  "summary": "Klip",
                  "media_type": "video",
                  "image_urls": ["https://example.com/thumb.jpg"],
                  "published_at_ms": 1700000001000
                }
              ]
            }
        """.trimIndent()

        val count = repo.parseAndStorePage(raw, defaultSource = "x", pageKey = "2026-12-09")
        assertEquals(2, count)

        val cards = repo.observeX().first()
        assertEquals(2, cards.size)
        val videoCard = cards.first { it.id == "tw-101" }
        assertEquals("video", videoCard.mediaType)
        val photoCard = cards.first { it.id == "tw-100" }
        assertEquals("photo", photoCard.mediaType)
        assertTrue(photoCard.threadText.contains("1/2 Kısa başlangıç"))
        assertTrue(photoCard.threadText.contains("2/2 Derin analiz"))
    }

    @Test
    fun cronOturumlariKopruVeDurumSenkronuBayraklariKorur() = runBlocking {
        val sessions = listOf(
            HermesSession(
                id = "sess-cron-1",
                source = "cron",
                model = "gemini-2.5-flash",
                displayName = "Sabah Piyasa Özeti",
                preview = "BIST +1.2% açılış",
                lastActivityAt = 1700001000.0,
            ),
            HermesSession(
                id = "sess-user-1",
                source = "android",
                displayName = "Normal Sohbet",
                preview = "Merhaba",
            ),
        )
        assertEquals(1, repo.ingestCronSessions(sessions))

        val initial = repo.observeCron().first()
        assertEquals(1, initial.size)
        val cardId = initial.first().id

        repo.toggleSaved(cardId, true)
        val snap = repo.exportStateSnapshot()
        assertEquals(listOf(cardId), snap.savedIds)

        // Aynı cron tekrar geldiğinde saved bayrağı bozulmamalı
        repo.ingestCronSessions(sessions)
        assertTrue(repo.observeSaved().first().any { it.id == cardId })

        // Gizle ve geri al
        repo.dismiss(cardId)
        assertTrue(repo.observeCron().first().isEmpty())
        repo.restore(cardId)
        assertEquals(1, repo.observeCron().first().size)
    }

    @Test
    fun sanitizeFtsQueryOzelKarakterlerdeCokmez() {
        assertEquals("OpenAI* Gemini*", sanitizeFtsQuery("@OpenAI \"Gemini\"!"))
        assertEquals("", sanitizeFtsQuery("  - @ * ? "))
        assertEquals("BIST* 100*", sanitizeFtsQuery("BIST-100"))
    }

    @Test
    fun sohbeteAktarIstemiTemizBaglamUretir() {
        val prompt = buildFeedTransferPrompt(
            FeedCardItem(
                id = "x-1",
                source = "x",
                author = "Hermes",
                handle = "@hermes",
                title = "v9 Çıktı",
                summary = "Yeni akış ekranı",
                threadText = "Detaylı not",
                mediaType = "none",
                imageUrls = emptyList(),
                sourceUrl = "https://x.com/hermes/1",
                sessionId = null,
                publishedAtMs = 0L,
                saved = false,
                dismissed = false,
            )
        )
        assertTrue(prompt.contains("[X Akışı Gönderisi] Hermes @hermes"))
        assertTrue(prompt.contains("Başlık: v9 Çıktı"))
        assertTrue(prompt.contains("Detaylı not"))
        assertTrue(prompt.contains("https://x.com/hermes/1"))
        assertFalse(prompt.contains("null"))
    }
}
