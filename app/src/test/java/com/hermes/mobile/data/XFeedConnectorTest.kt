package com.hermes.mobile.data

import com.google.crypto.tink.KeyTemplates
import com.google.crypto.tink.KeysetHandle
import com.google.crypto.tink.aead.AeadConfig
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class XFeedConnectorTest {

    @get:Rule
    val tmp = TemporaryFolder()

    @Test
    fun xStatusLinkiVeKullaniciAdiNormalizeEdilir() {
        val ref1 = XFeedConnector.extractXStatusRef("Şuna bak: https://x.com/karpathy/status/1899123456789012345?s=20")
        assertNotNull(ref1)
        assertEquals("karpathy", ref1!!.handle)
        assertEquals("1899123456789012345", ref1.tweetId)
        assertEquals("https://api.fxtwitter.com/karpathy/status/1899123456789012345", ref1.fxApiUrl)

        assertEquals("OpenAI", XFeedConnector.normalizeXHandle("https://x.com/OpenAI?s=21"))
        assertEquals("karpathy", XFeedConnector.normalizeXHandle("@karpathy"))
        assertNull(XFeedConnector.normalizeXHandle("geçersiz isim!"))
    }

    @Test
    fun fxTwitterJsonFotoVideoVeAlintiyiDogruAyristirir() {
        val json = """
            {
              "code": 200,
              "tweet": {
                "id": "9988776655",
                "url": "https://x.com/GoogleDeepMind/status/9988776655",
                "text": "Gemini 4 Neon duyuruldu!\nYeni nesil akıl yürütme ve hız.",
                "created_timestamp": 1796800000,
                "author": { "name": "Google DeepMind", "screen_name": "GoogleDeepMind" },
                "media": {
                  "photos": [{ "url": "https://pbs.twimg.com/media/demo1.jpg" }],
                  "videos": [{ "type": "video", "thumbnail_url": "https://pbs.twimg.com/thumb/v1.jpg" }]
                },
                "quote": {
                  "author": { "screen_name": "demishassabis" },
                  "text": "Bugün büyük bir adım attık."
                }
              }
            }
        """.trimIndent()

        val entity = XFeedConnector.parseFxTwitterJson(json)
        assertNotNull(entity)
        assertEquals("x-9988776655", entity!!.id)
        assertEquals("Google DeepMind", entity.author)
        assertEquals("@GoogleDeepMind", entity.handle)
        assertEquals("video", entity.mediaType)
        assertTrue(entity.imageUrlsJson.contains("demo1.jpg"))
        assertTrue(entity.imageUrlsJson.contains("v1.jpg"))
        assertTrue(entity.threadText.contains("@demishassabis"))
    }

    @Test
    fun xApiV2NoteTweetVeMedyaAyristirmasiCalisir() {
        val json = """
            {
              "data": [
                {
                  "id": "5544332211",
                  "text": "Kısa özet...",
                  "note_tweet": { "text": "Uzun X gönderisinin tam metni burada." },
                  "created_at": "2026-12-09T06:00:00Z",
                  "attachments": { "media_keys": ["3_100"] }
                }
              ],
              "includes": {
                "media": [
                  { "media_key": "3_100", "type": "photo", "url": "https://pbs.twimg.com/media/pic.png" }
                ]
              }
            }
        """.trimIndent()

        val items = XFeedConnector.parseXApiV2TweetsJson(json, authorName = "OpenAI", username = "OpenAI")
        assertEquals(1, items.size)
        assertEquals("Uzun X gönderisinin tam metni burada.", items.first().summary)
        assertEquals("photo", items.first().mediaType)
        assertTrue(items.first().imageUrlsJson.contains("pic.png"))
    }

    @Test
    fun rssVeAtomXmlAkislariGorsellerleAyristirilir() {
        val rss = """
            <?xml version="1.0" encoding="UTF-8"?>
            <rss version="2.0" xmlns:media="http://search.yahoo.com/mrss/">
              <channel>
                <title>karpathy</title>
                <item>
                  <title>Yeni LLM Mimarisi</title>
                  <link>https://xcancel.com/karpathy/status/1234567890</link>
                  <description><![CDATA[<p>Kısa değerlendirme</p><img src="https://example.com/chart.png"/>]]></description>
                  <pubDate>Wed, 09 Dec 2026 06:00:00 GMT</pubDate>
                </item>
              </channel>
            </rss>
        """.trimIndent()

        val items = XFeedConnector.parseRssOrAtomFeed(rss, defaultHandle = "karpathy")
        assertEquals(1, items.size)
        assertEquals("x-1234567890", items.first().id)
        assertEquals("@karpathy", items.first().handle)
        assertEquals("https://x.com/karpathy/status/1234567890", items.first().sourceUrl)
        assertEquals("photo", items.first().mediaType)
        assertTrue(items.first().imageUrlsJson.contains("chart.png"))
        assertEquals("Kısa değerlendirme", items.first().summary)
    }

    @Test
    fun xFeedConfigTinkSecretStoreIleSifreliSaklanir() {
        AeadConfig.register()
        val keyset = KeysetHandle.generateNew(KeyTemplates.get("AES256_GCM"))
        val secrets = SecretStore.createForTest(File(tmp.root, "x_cfg.preferences_pb"), keyset)
        val store = XFeedConfigStore(secrets)

        store.save(
            XFeedConnectionConfig(
                mode = XConnectionMode.AUTO,
                handles = listOf("@karpathy", "https://x.com/OpenAI"),
                rssBridgeBaseUrl = "https://rsshub.app/",
                xApiBearerToken = "AAAA-secret-bearer-token",
            )
        )
        val loaded = store.load()
        assertEquals(listOf("karpathy", "OpenAI"), loaded.handles)
        assertEquals("https://rsshub.app", loaded.rssBridgeBaseUrl)
        assertEquals("AAAA-secret-bearer-token", loaded.xApiBearerToken)
        assertEquals("https://rsshub.app/twitter/user/karpathy", XFeedConnector.buildHandleBridgeUrl(loaded.rssBridgeBaseUrl, "karpathy"))
        assertEquals("https://xcancel.com/karpathy/rss", XFeedConnector.buildHandleBridgeUrl("https://xcancel.com", "karpathy"))
    }
}
