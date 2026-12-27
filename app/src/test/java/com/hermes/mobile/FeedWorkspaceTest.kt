package com.hermes.mobile

import com.hermes.mobile.data.DevStage
import com.hermes.mobile.data.FeedCardItem
import com.hermes.mobile.data.FeedDecisionKind
import com.hermes.mobile.data.FeedDecisionLogic
import com.hermes.mobile.data.FeedTopics
import com.hermes.mobile.data.NightFeedLogic
import com.hermes.mobile.data.XHistoryAiTriage
import com.hermes.mobile.data.XHistoryEngine
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class FeedWorkspaceTest {

    private fun card(id: String, verdict: String? = null, topic: String = "", published: Long = 0L, dismissed: Boolean = false) =
        FeedCardItem(
            id = id, source = "x", author = "a", handle = "@a", title = "başlık $id", summary = "metin",
            threadText = "", mediaType = "none", imageUrls = emptyList(), sourceUrl = "", sessionId = null,
            publishedAtMs = published, saved = false, dismissed = dismissed,
            aiTriage = verdict?.let { XHistoryAiTriage(verdict = it, whatItDoes = "ne $id", topic = topic) },
        )

    @Test
    fun `bekleyenler - EVET once HAYIR sonda, karar verilenler cikar, sonra en sona`() {
        val items = listOf(
            card("1", "HAYIR", published = 30), card("2", "EVET", published = 10),
            card("3", null, published = 50), card("4", "KISMEN", published = 20), card("5", "EVET", published = 40),
            card("6", "EVET", dismissed = true),
        )
        var d = FeedDecisionLogic.decide(emptyList(), "5", FeedDecisionKind.USEFUL, now = 1)
        d = FeedDecisionLogic.decide(d, "2", FeedDecisionKind.LATER, now = 2)
        val pending = FeedDecisionLogic.pending(items, d).map { it.id }
        assertEquals(listOf("4", "3", "1", "2"), pending)
        // "Sonra" sayaçta kalır, karar verilmiş ve gizlenen çıkar.
        assertEquals(4, FeedDecisionLogic.pendingCount(items, d))
    }

    @Test
    fun `takip 10 gun sonra hatirlatir, erteleme ileri atar`() {
        val day = FeedDecisionLogic.DAY_MS
        var d = FeedDecisionLogic.decide(emptyList(), "1", FeedDecisionKind.FOLLOW, now = 0)
        assertEquals(10 * day, d.single().followUpAt)
        assertEquals(0, FeedDecisionLogic.followsDue(d, now = 9 * day))
        assertEquals(1, FeedDecisionLogic.followsDue(d, now = 10 * day))
        d = FeedDecisionLogic.snoozeFollow(d, "1", now = 10 * day)
        assertEquals(20 * day, d.single().followUpAt)
    }

    @Test
    fun `gelisim panosu Fikir ile baslar ve asama ilerler, son asamada kalir`() {
        val items = listOf(card("1", "EVET"))
        var d = FeedDecisionLogic.decide(emptyList(), "1", FeedDecisionKind.HERMES_DEV, now = 1)
        assertEquals(1, FeedDecisionLogic.devBoard(items, d)[DevStage.IDEA]!!.size)
        repeat(5) { d = FeedDecisionLogic.advanceStage(d, "1") }
        assertEquals(DevStage.APPLIED, d.single().devStage)
    }

    @Test
    fun `yeni karar eskisinin yerine gecer, geri al siler`() {
        var d = FeedDecisionLogic.decide(emptyList(), "1", FeedDecisionKind.LATER, now = 1)
        d = FeedDecisionLogic.decide(d, "1", FeedDecisionKind.USEFUL, now = 2)
        assertEquals(1, d.size)
        assertEquals(FeedDecisionKind.USEFUL, d.single().kind)
        assertTrue(FeedDecisionLogic.undo(d, "1").isEmpty())
    }

    @Test
    fun `ogrenme ornekleri yalniz baslik ve karar, sonra haric`() {
        var d = FeedDecisionLogic.decide(emptyList(), "1", FeedDecisionKind.USEFUL, now = 1, title = "Yeni çıkarım motoru")
        d = FeedDecisionLogic.decide(d, "2", FeedDecisionKind.LATER, now = 2, title = "Bekleyen şey")
        d = FeedDecisionLogic.decide(d, "3", FeedDecisionKind.NOT_USEFUL, now = 3, title = "Reklam")
        val p = FeedDecisionLogic.examplesPrompt(d)
        assertTrue(p.contains("\"Yeni çıkarım motoru\" → işe yarar"))
        assertTrue(p.contains("\"Reklam\" → yaramaz"))
        assertFalse(p.contains("Bekleyen şey"))
        assertEquals("", FeedDecisionLogic.examplesPrompt(emptyList()))
    }

    @Test
    fun `konu etiketleri normallesir`() {
        assertEquals("hermes", FeedTopics.normalize("Hermes"))
        assertEquals("yerel_yz", FeedTopics.normalize("yerel_yz"))
        assertEquals("yerel_yz", FeedTopics.normalize("Yerel YZ"))
        assertEquals("mobil", FeedTopics.normalize("Android"))
        assertEquals("is", FeedTopics.normalize("İş"))
        assertEquals("genel", FeedTopics.normalize("başka"))
        assertEquals("", FeedTopics.normalize(null))
    }

    @Test
    fun `triyaj yaniti konu alanini okur, eski yanit konusuz kalir`() {
        val withTopic = XHistoryEngine.parseTriageResponse(
            """{"ne_yapiyor":"Yeni bir yerel model","isimize_yarar":"EVET","yorum":"Spark'ta denenebilir","aksiyon":"indir","konu":"yerel_yz"}""",
        )
        assertEquals("yerel_yz", withTopic!!.topic)
        val old = XHistoryEngine.parseTriageResponse(
            """{"ne_yapiyor":"x","isimize_yarar":"HAYIR","yorum":"y","aksiyon":"z"}""",
        )
        assertEquals("", old!!.topic)
        // Eski kayıtlar (konu alanı olmayan JSON) hâlâ çözülür.
        val (decoded, _) = XHistoryEngine.decodeThreadTriage(
            XHistoryEngine.TRIAGE_PREFIX + """{"isimize_yarar":"EVET","ne_yapiyor":"a","yorum":"b","aksiyon":"c","model":"m"}""",
        )
        assertEquals("", decoded!!.topic)
    }

    @Test
    fun `Spark dogrudan ucu Mac yolundan sonra eklenir`() {
        assertEquals("http://10.0.0.5:8888/v1", XHistoryEngine.directLocalLlmBase("http://10.0.0.5:8888/"))
        assertEquals("http://10.0.0.5:8888/v1", XHistoryEngine.directLocalLlmBase("http://10.0.0.5:8888/v1"))
        assertNull(XHistoryEngine.directLocalLlmBase(""))
        assertEquals(listOf("http://10.0.0.5:8888/v1"), XHistoryEngine.resolveNodeApiBaseUrls(null, "http://10.0.0.5:8888"))
    }

    @Test
    fun `gece isi hata alirsa o gece yeniden dener, oturum yoksa denemez`() {
        assertTrue(NightFeedLogic.countsAsDone(scanError = null, loginRequired = false, scannedCount = 12))
        assertFalse(NightFeedLogic.countsAsDone(scanError = "X sayfası yüklenmedi", loginRequired = false, scannedCount = 0))
        assertFalse(NightFeedLogic.countsAsDone(scanError = null, loginRequired = false, scannedCount = 0))
        assertTrue(NightFeedLogic.countsAsDone(scanError = null, loginRequired = true, scannedCount = 0))
    }

    @Test
    fun `sondaki virgul deseni kacisli ve calisir`() {
        assertEquals(",\\s*\\}", XHistoryEngine.TRAILING_COMMA.pattern)
        assertEquals("{\"a\":1}", "{\"a\":1,  }".replace(XHistoryEngine.TRAILING_COMMA, "}"))
        val parsed = XHistoryEngine.parseTriageResponse(
            """<think>uzun düşünce</think>{"ne_yapiyor":"x","isimize_yarar":"EVET","yorum":"y","aksiyon":"z",}""",
        )
        assertEquals("EVET", parsed!!.verdict)
        assertTrue(com.hermes.mobile.data.RegexSelfCheck.run().contains("yeni-sondaki-virgul=ok"))
    }

    @Test
    fun `gece isi yalniz 01-07 arasi ve gunde bir kez calisir`() {
        val h18 = NightFeedLogic.MIN_GAP_MS
        assertTrue(NightFeedLogic.shouldRun(3, lastRunMs = 0, nowMs = 1000, enabled = true))
        assertFalse(NightFeedLogic.shouldRun(0, lastRunMs = 0, nowMs = 1000, enabled = true))
        assertFalse(NightFeedLogic.shouldRun(7, lastRunMs = 0, nowMs = 1000, enabled = true))
        assertFalse(NightFeedLogic.shouldRun(3, lastRunMs = 1000, nowMs = 1000 + h18 - 1, enabled = true))
        assertTrue(NightFeedLogic.shouldRun(3, lastRunMs = 1000, nowMs = 1000 + h18, enabled = true))
        assertFalse(NightFeedLogic.shouldRun(3, lastRunMs = 0, nowMs = 1000, enabled = false))
    }
}
