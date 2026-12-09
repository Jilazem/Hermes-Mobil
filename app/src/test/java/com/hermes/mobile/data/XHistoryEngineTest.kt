package com.hermes.mobile.data

import com.hermes.mobile.data.db.FeedItemEntity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class XHistoryEngineTest {

    @Test
    fun jsCiktisiAyrilirVeYinelenenlerElenir() {
        val jsResult = "\"[{\\\"id\\\":\\\"1900000000000000001\\\",\\\"handle\\\":\\\"karpathy\\\",\\\"author\\\":\\\"Andrej Karpathy\\\",\\\"text\\\":\\\"Yeni LLM mimarisi notlari\\\",\\\"quote_text\\\":\\\"Alinti metni\\\",\\\"media_type\\\":\\\"photo\\\",\\\"image_urls\\\":[\\\"https://pbs.twimg.com/media/abc.jpg\\\"],\\\"source_url\\\":\\\"https://x.com/karpathy/status/1900000000000000001\\\",\\\"published_at_iso\\\":\\\"2026-12-09T10:15:00.000Z\\\",\\\"likes\\\":1200,\\\"reposts\\\":340,\\\"replies\\\":45,\\\"can_unbookmark\\\":true},{\\\"id\\\":\\\"1900000000000000001\\\",\\\"handle\\\":\\\"karpathy\\\",\\\"text\\\":\\\"Tekrar\\\"},{\\\"id\\\":\\\"1900000000000000002\\\",\\\"handle\\\":\\\"OpenAI\\\",\\\"author\\\":\\\"OpenAI\\\",\\\"text\\\":\\\"Ikinci gonderi\\\",\\\"media_type\\\":\\\"video\\\",\\\"can_unbookmark\\\":false}]\""

        val posts = XHistoryEngine.parseExtractedPosts(jsResult)
        assertEquals(2, posts.size)
        assertEquals("1900000000000000001", posts[0].cleanId)
        assertEquals("karpathy", posts[0].cleanHandle)
        assertTrue(posts[0].canUnbookmark)
        assertEquals("photo", posts[0].mediaType)
        assertEquals(1, posts[0].imageUrls.size)

        val (fresh, skipped) = XHistoryEngine.filterUnseenPosts(
            extracted = posts,
            processedIds = listOf("1900000000000000001"),
        )
        assertEquals(1, skipped)
        assertEquals(1, fresh.size)
        assertEquals("1900000000000000002", fresh[0].cleanId)
    }

    @Test
    fun aiTriyajCozumlemeVeKartDonusumuDogruCalisir() {
        val rawModelOutput = """
            <think>Kisa analiz yapalim.</think>
            ```json
            {
              "ne_yapiyor": "Yerel vLLM icin yeni bellek sikistirma yontemi tanitiyor.",
              "isimize_yarar": "EVET",
              "yorum": "DGX Spark kumemizde baglam uzunlugunu artirabilir.",
              "aksiyon": "GitHub reposunu incele ve test et."
            }
            ```
        """.trimIndent()

        val triage = XHistoryEngine.parseTriageResponse(rawModelOutput, modelName = "Inkling-2-Small")
        assertNotNull(triage)
        assertEquals("EVET", triage!!.verdict)
        assertEquals("Inkling-2-Small", triage.modelName)
        assertTrue(triage.action.contains("GitHub"))

        val post = XHistoryRawPost(
            tweetId = "1900000000000000009",
            handle = "karpathy",
            author = "Andrej Karpathy",
            text = "Detayli teknik paylasim metni",
            quoteText = "Orijinal alinti",
            mediaType = "photo",
            imageUrls = listOf("https://pbs.twimg.com/media/xyz.jpg"),
            publishedAtIso = "2026-12-09T12:00:00Z",
        )
        val entity: FeedItemEntity = XHistoryEngine.toFeedEntity(post, triage = triage)
        assertEquals("x-1900000000000000009", entity.id)
        assertEquals("x-history", entity.pageKey)
        assertTrue(entity.threadText.startsWith(XHistoryEngine.TRIAGE_PREFIX))

        val card = entity.toCardItem()
        assertNotNull(card.aiTriage)
        assertEquals("EVET", card.aiTriage!!.verdict)
        assertEquals("Orijinal alinti", card.threadText)
        assertTrue(buildFeedTransferPrompt(card).contains("EVET"))
    }

    @Test
    fun oturumCerezVeKaldirmaBetigiGuvenliCalisir() {
        assertTrue(XHistoryEngine.hasXAuthCookie("guest_id=v1; auth_token=abcdef1234567890; ct0=xyz"))
        assertFalse(XHistoryEngine.hasXAuthCookie("guest_id=v1; ct0=xyz"))
        assertTrue(XHistoryEngine.isXLoginRedirectUrl("https://x.com/i/flow/login?redirect_after_login=%2Fi%2Fhistory"))
        assertTrue(XHistoryEngine.isXLoginRedirectUrl("https://x.com/i/jf/onboarding/web?redirect_after_login=%2Fi%2Fhistory"))
        assertFalse(XHistoryEngine.isXLoginRedirectUrl("https://x.com/i/history"))

        // Enjeksiyon guvenligi: rakam disi karakterler temizlenir
        val script = XHistoryEngine.buildRemoveFromHistoryJs(listOf("1900000000000000010", "bad\";alert(1);//"))
        assertTrue(script.contains("\"1900000000000000010\""))
        assertFalse(script.contains("alert(1)"))

        assertNull(XHistoryEngine.parseTriageResponse("Sadece sohbet metni JSON yok"))
    }

    @Test
    fun incelenenDefterSiniriKorurVeTekrarEklemez() {
        val seed = (1..2005).map { (100000L + it).toString() }
        val merged = XHistoryEngine.mergeProcessedIds(seed, listOf("100005", "999999"))
        assertEquals(XHistoryEngine.MAX_PROCESSED_IDS, merged.size)
        assertEquals("999999", merged.last())
    }
}
