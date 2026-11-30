package com.hermes.mobile

import com.hermes.mobile.data.LiveModelLogic
import com.hermes.mobile.data.LocalModelLogic
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Tur-21 — sesli asistan model seçici (saf): sağlayıcı çözümleme, model
 * kilidi, yerel LLM sözleşme yardımcıları (model picker / chat gövdesi /
 * hata satırları) ve JSON kaçış/çözüm.
 */
class LiveModelChoiceTest {

    private val t: (String, String) -> String = { tr, _ -> tr }

    // ── Sağlayıcı çözümleme ───────────────────────────────────────────

    @Test
    fun `saglayici varsayilani gemini — eski davranis bozulmaz`() {
        assertEquals(LiveModelLogic.Provider.GEMINI, LiveModelLogic.Provider.fromId(null))
        assertEquals(LiveModelLogic.Provider.GEMINI, LiveModelLogic.Provider.fromId("gemini"))
        assertEquals(LiveModelLogic.Provider.GEMINI, LiveModelLogic.Provider.fromId("bozuk-deger"))
        assertEquals(LiveModelLogic.Provider.YEREL, LiveModelLogic.Provider.fromId("yerel"))
        assertEquals(LiveModelLogic.Provider.YEREL, LiveModelLogic.Provider.fromId(" YEREL "))
    }

    @Test
    fun `secenekler iki dilde ve sirali`() {
        val opts = LiveModelLogic.options(t)
        assertEquals(listOf("yerel", "gemini"), opts.map { it.first })
        assertTrue(opts[0].second.contains("Yerel"))
        assertEquals("Gemini", opts[1].second)
    }

    @Test
    fun `kilit — saglik bozukken bile YEREL'de kalir, Gemini'ye gecmez`() {
        val r = LiveModelLogic.resolveActive(
            LiveModelLogic.Provider.YEREL,
            LiveModelLogic.Health.Down,
            localConfigured = true,
            t = t,
        )
        assertEquals(LiveModelLogic.Provider.YEREL, r.provider)
        assertTrue("hata gösterilmeli", r.error != null)
        assertTrue(r.error!!.contains("sessiz Gemini'ye geçilmez") || r.error!!.contains("kontrol"))
    }

    @Test
    fun `adres yoksa ayri hata — yine YEREL'de kalir`() {
        val r = LiveModelLogic.resolveActive(
            LiveModelLogic.Provider.YEREL,
            LiveModelLogic.Health.Unknown,
            localConfigured = false,
            t = t,
        )
        assertEquals(LiveModelLogic.Provider.YEREL, r.provider)
        assertTrue(r.error!!.contains("adres"))
    }

    @Test
    fun `gemini seciliyse saglik tek etkisi yoktur`() {
        val r = LiveModelLogic.resolveActive(
            LiveModelLogic.Provider.GEMINI,
            LiveModelLogic.Health.Down,
            localConfigured = false,
            t = t,
        )
        assertEquals(LiveModelLogic.Provider.GEMINI, r.provider)
        assertNull(r.error)
    }

    @Test
    fun `durum noktasi renkleri eslemesi`() {
        assertEquals("green", LiveModelLogic.dotColor(LiveModelLogic.Health.Ok))
        assertEquals("red", LiveModelLogic.dotColor(LiveModelLogic.Health.Down))
        assertEquals("grey", LiveModelLogic.dotColor(LiveModelLogic.Health.Unknown))
    }

    @Test
    fun `saglik etiketleri`() {
        assertEquals("Bağlı", LiveModelLogic.healthLabel(LiveModelLogic.Health.Ok, t))
        assertTrue(LiveModelLogic.healthLabel(LiveModelLogic.Health.Down, t).contains("Bağlı değil"))
        assertEquals("Denenmedi", LiveModelLogic.healthLabel(LiveModelLogic.Health.Unknown, t))
    }

    // ── Yerel LLM sözleşme yardımcıları ────────────────────────────────

    @Test
    fun `registry sozlesmesi — beklenen model esleşirse secilir`() {
        // K19: null istek DEFAULT_MODEL'e düşer — düğümün gerçekten
        // servis ettiği id ile birebir olmalı (18.10.2026 /v1/models kanıtı:
        // 127.0.0.1:8888 ve 192.168.140.20:8888 → GLM-5.3-Flash-EXL3).
        val json = """{"object":"list","data":[{"id":"GLM-5.3-Flash-EXL3","object":"model"}]}"""
        val served = LocalModelLogic.parseServedId(json)
        assertEquals("GLM-5.3-Flash-EXL3", served)
        assertEquals(served, LocalModelLogic.pickModel(null, served))
        assertEquals(served, LocalModelLogic.pickModel("GLM-5.3-Flash-EXL3", served))
    }

    // ── K19: boş gövde / yapılandırılmamış uç — sessiz boş liste YOK ─────

    @Test
    fun `model secilmediyse dugumun o an sundugu model kullanilir`() {
        // 30.11.2026: node1/node2 now serve DeepSeek-V4.1-Flash-1017; the old fixed default
        // (GLM-5.3-Flash-EXL3) locked chat out. Blank choice follows the node.
        assertEquals("DeepSeek-V4.1-Flash-1017", LocalModelLogic.pickModel(null, "DeepSeek-V4.1-Flash-1017"))
        assertEquals("DeepSeek-V4.1-Flash-1017", LocalModelLogic.pickModel("  ", "DeepSeek-V4.1-Flash-1017"))
        assertNull(LocalModelLogic.pickModel(null, null))
        assertNull(LocalModelLogic.pickModel(null, " "))
        // An explicit choice is still exact.
        assertNull(LocalModelLogic.pickModel("GLM-5.3-Flash-EXL3", "DeepSeek-V4.1-Flash-1017"))
    }

    @Test
    fun `bos model listesi mesaji denenen adresi icerir`() {
        val msg = LocalModelLogic.emptyModelListMessage("http://192.168.140.20:8888/v1/models") { tr, _ -> tr }
        assertTrue(msg.contains("http://192.168.140.20:8888/v1/models"))
        assertTrue(msg.contains("boş"))
    }

    @Test
    fun `yapilandirilmamis adres mesaji yonlendirme icerir`() {
        val msg = LocalModelLogic.unconfiguredMessage { tr, _ -> tr }
        assertTrue(msg.contains("Ayarlar"))
    }

    @Test
    fun `model adi farkliysa null — sessiz baska model YOK`() {
        val served = "some/other-model"
        assertNull(LocalModelLogic.pickModel("Qwen/Qwen3.8-Flash-Next", served))
        // Ad eşleşmesi yalnız tam eşitlik (regex değil).
        assertNull(LocalModelLogic.pickModel("Qwen", "Qwen/Qwen3.8-Flash-Next"))
    }

    @Test
    fun `kullanicinin istegi baska model — uyari mesaji net`() {
        val m = LocalModelLogic.modelMismatchMessage("X", "Y", t)
        assertTrue(m.contains("beklenen \"X\"") && m.contains("servis edilen \"Y\""))
        // Kilidi kırma: mesaj otomatik geçiş ÖNERMEMELİ.
        assertTrue(!m.contains("otomatik geç"))
    }

    @Test
    fun `http hata satiri kodu tasir`() {
        assertTrue(LocalModelLogic.httpError(502, null, t).contains("502"))
        assertTrue(LocalModelLogic.httpError(404, "model not found", t).contains("404"))
        assertTrue(LocalModelLogic.httpError(404, "x".repeat(500), t).length < 250)
    }

    @Test
    fun `ulasilamama satiri adresi ve aksiyonu soyler`() {
        val m = LocalModelLogic.unreachableMessage("http://192.168.140.20:8888/v1/models", "connect refused", t)
        assertTrue(m.contains("192.168.140.20"))
        assertTrue(m.contains("aynı ağda"))
    }

    @Test
    fun `chat govdesi — kacislar dogru, icerik geri cozulur`() {
        val body = LocalModelLogic.chatBody(
            model = "Qwen/Qwen3.8-Flash-Next",
            system = "Sen Hermes'sin\nkısa \"konuş\"",
            userText = "Merhaba \"canım\"\n nasılsın?",
        )
        assertTrue(body.startsWith("{\"model\":\"Qwen/Qwen3.8-Flash-Next\""))
        assertTrue(body.contains("\\\"canım\\\""))
        // Geri çözüm — round-trip.
        val fake = "{\"choices\":[{\"message\":{\"content\":\"İyiyim\\n\\\"her şey\\\" yolunda\"}}]}"
        assertEquals("İyiyim\n\"her şey\" yolunda", LocalModelLogic.extractContent(fake))
    }

    @Test
    fun `content yoksa null — cagiran hata uretir`() {
        assertNull(LocalModelLogic.extractContent("""{"error":"patladı"}"""))
    }

    @Test
    fun `unicode kacisi cozulur`() {
        // Gerçek JSON: content = "A\u011F 99\tOK" (unicode + tab kacislari).
        val j = "{\"choices\":[{\"message\":{\"content\":\"A\\u011F 99\\tOK\"}}]}"
        assertEquals("Ağ 99\tOK", LocalModelLogic.extractContent(j))
    }

    @Test
    fun `govde ipucu 200 ile sinirli`() {
        assertEquals(200, LocalModelLogic.bodySnippet("z".repeat(999))?.length)
        assertNull(LocalModelLogic.bodySnippet("   "))
    }

    @Test
    fun `chat govdesi gecmisi tasiyabilir — user assistant sirali, son tur en sonda`() {
        val body = LocalModelLogic.chatBody(
            model = "Qwen/Qwen3.8-Flash-Next",
            system = "Sen Hermes'sin",
            history = listOf(
                "user" to "bugün hava nasıl",
                "assistant" to "Güneşli.",
            ),
            userText = "peki yarın",
        )
        // Sıra: system → geçmiş user → geçmiş assistant → son kullanıcı turu.
        val sys = body.indexOf("\"system\"")
        val u1 = body.indexOf("bugün hava nasıl")
        val a1 = body.indexOf("Güneşli.")
        val u2 = body.indexOf("peki yarın")
        assertTrue(sys in 0 until u1)
        assertTrue(u1 < a1 && a1 < u2)
        assertTrue(body.contains("\"role\":\"user\""))
        assertTrue(body.contains("\"role\":\"assistant\""))
        // Geçmişsiz kısayol aynı gövdeyi üretir (geriye uyum).
        val plain = LocalModelLogic.chatBody("m", "s", "u")
        assertTrue(plain.contains("\"messages\":[{\"role\":\"system\",\"content\":\"s\"},{\"role\":\"user\",\"content\":\"u\"}]"))
    }
}
