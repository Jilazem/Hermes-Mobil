package com.hermes.mobile

import android.content.SharedPreferences
import com.google.crypto.tink.KeyTemplates
import com.google.crypto.tink.KeysetHandle
import com.google.crypto.tink.aead.AeadConfig
import com.hermes.mobile.data.ApprovalActionLogic
import com.hermes.mobile.data.ApprovalCenter
import com.hermes.mobile.data.ApprovalDecision
import com.hermes.mobile.data.PersistentOutboxStore
import com.hermes.mobile.data.QrPairingLogic
import com.hermes.mobile.data.QrParseResult
import com.hermes.mobile.data.SecretStore
import com.hermes.mobile.data.SettingsStore
import com.hermes.mobile.data.TinkSharedPreferences
import com.hermes.mobile.data.remote.RemoteAgentConnection
import com.hermes.mobile.data.remote.RemoteAgentConnectionStore
import com.hermes.mobile.data.remote.RemoteAgentKind
import com.hermes.mobile.ui.AgyModelDisplay
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.BeforeClass
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.nio.charset.StandardCharsets
import java.util.Base64

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class V930PolishSecurityAndFeaturesTest {

    @get:Rule
    val tmp = TemporaryFolder()

    companion object {
        @JvmStatic
        @BeforeClass
        fun initTink() {
            AeadConfig.register()
        }
    }

    @Test
    fun claudeFableVeGenelSurumAdlariDuzgunBicimlenir() {
        assertEquals("Claude Fable 5.2", AgyModelDisplay.formatModelName("claude-fable-5-2"))
        assertEquals("Claude Fable 5.2", AgyModelDisplay.formatModelName("anthropic/claude-fable-5-2-20261201"))
        assertEquals("Claude Opus 5.5", AgyModelDisplay.formatModelName("claude-opus-5-5"))
        assertEquals("Claude Sonnet 4.6", AgyModelDisplay.formatModelName("claude-sonnet-4-6"))
        assertEquals("Spark Birleşik", AgyModelDisplay.formatModelName("spark-birlesik"))
        assertEquals("Spark Birleşik", AgyModelDisplay.formatProviderName("spark-birlesik"))
    }

    @Test
    fun tinkSharedPreferencesTumTipleriVeDinleyicileriKayipsizSaklar() {
        val keyset = KeysetHandle.generateNew(KeyTemplates.get("AES256_GCM"))
        val file1 = File(tmp.root, "tink_prefs_1.preferences_pb")
        val store1 = SecretStore.createForTest(file1, keyset)
        val prefs1 = TinkSharedPreferences.forTest(store1, "prefs_test")

        val changed = mutableListOf<String?>()
        val listener = SharedPreferences.OnSharedPreferenceChangeListener { _, key -> changed.add(key) }
        prefs1.registerOnSharedPreferenceChangeListener(listener)

        assertTrue(
            prefs1.edit()
                .putString("plain", "Merhaba Hermes")
                .putString("prefixed", "S:icinde-onek-var")
                .putBoolean("flag", true)
                .putInt("count", 42)
                .putLong("ts", 1_765_432_100_999L)
                .putFloat("ratio", 3.5f)
                .putStringSet("tags", mutableSetOf("uyap", "adliye"))
                .commit(),
        )

        assertTrue("plain" in changed)
        assertTrue("flag" in changed)
        assertEquals("Merhaba Hermes", prefs1.getString("plain", null))
        assertEquals("S:icinde-onek-var", prefs1.getString("prefixed", null))
        assertTrue(prefs1.getBoolean("flag", false))
        assertEquals(42, prefs1.getInt("count", 0))
        assertEquals(1_765_432_100_999L, prefs1.getLong("ts", 0L))
        assertEquals(3.5f, prefs1.getFloat("ratio", 0f), 0.0001f)
        assertEquals(setOf("uyap", "adliye"), prefs1.getStringSet("tags", null))

        // Soğuk yeniden açılışta diskten Tink AEAD ile çözülerek eksiksiz dönmeli
        val copyFile = File(tmp.root, "tink_prefs_reopen.preferences_pb")
        file1.copyTo(copyFile, overwrite = true)
        val store2 = SecretStore.createForTest(copyFile, keyset)
        val prefs2 = TinkSharedPreferences.forTest(store2, "prefs_test")

        assertEquals("Merhaba Hermes", prefs2.getString("plain", null))
        assertEquals("S:icinde-onek-var", prefs2.getString("prefixed", null))
        assertTrue(prefs2.getBoolean("flag", false))
        assertEquals(42, prefs2.getInt("count", 0))
        assertEquals(1_765_432_100_999L, prefs2.getLong("ts", 0L))
        assertEquals(3.5f, prefs2.getFloat("ratio", 0f), 0.0001f)
        assertEquals(setOf("uyap", "adliye"), prefs2.getStringSet("tags", null))

        // Silme ve temizleme dinleyiciyi tetikler
        changed.clear()
        prefs1.edit().remove("count").commit()
        assertFalse(prefs1.contains("count"))
        assertEquals(listOf("count"), changed)

        changed.clear()
        prefs1.edit().clear().commit()
        assertTrue(prefs1.all.isEmpty())
        assertTrue(null in changed)
    }

    @Test
    fun settingsStoreVeRemoteAgentStoreTinkUstundeCalisir() {
        val keyset = KeysetHandle.generateNew(KeyTemplates.get("AES256_GCM"))
        val secretStore = SecretStore.createForTest(File(tmp.root, "stores.preferences_pb"), keyset)
        val settingsPrefs = TinkSharedPreferences.forTest(secretStore, "prefs_hermes_settings")
        val s1 = SettingsStore(settingsPrefs)
        val s2 = SettingsStore(settingsPrefs)

        s1.update { it.copy(reasoningLevel = "high") }
        assertEquals("high", s2.settings.value.reasoningLevel)

        val remotePrefs = TinkSharedPreferences.forTest(secretStore, "prefs_remote")
        val r1 = RemoteAgentConnectionStore(remotePrefs)
        val r2 = RemoteAgentConnectionStore(remotePrefs)
        r1.upsert(
            RemoteAgentConnection(
                id = "win11-desk",
                label = "Win11 Ofis",
                kind = RemoteAgentKind.PHONGENT,
                baseUrl = "http://192.168.1.50:8775",
                token = "tok_123456",
            ),
        )
        assertEquals(1, r2.connections.value.size)
        assertEquals("Win11 Ofis", r2.get("win11-desk")?.label)
    }

    @Test
    fun persistentOutboxYenidenBaslatmadaKorunurVeOturumYalitimiSaglar() {
        val keyset = KeysetHandle.generateNew(KeyTemplates.get("AES256_GCM"))
        val file = File(tmp.root, "outbox.preferences_pb")
        val outbox1 = PersistentOutboxStore(SecretStore.createForTest(file, keyset))

        val itemA = outbox1.enqueue("prof-1", "sess-uyap", false, "Ek raporu tamamla", createdAt = 100L)
        val itemB = outbox1.enqueue("prof-1", "sess-kod", false, "Testleri koş", createdAt = 200L)
        val itemFresh = outbox1.enqueue("prof-1", null, true, "Yeni sohbet sorusu", createdAt = 300L)
        outbox1.enqueue("prof-2", "sess-uyap", false, "Başka sunucu mesajı", createdAt = 400L)

        // Soğuk yeniden açılış simülasyonu
        val reopenFile = File(tmp.root, "outbox_reopen.preferences_pb")
        file.copyTo(reopenFile, overwrite = true)
        val outbox2 = PersistentOutboxStore(SecretStore.createForTest(reopenFile, keyset))

        val uyapQueue = outbox2.forSession("prof-1", "sess-uyap", "sess-uyap")
        assertEquals(listOf(itemA.id), uyapQueue.map { it.id })

        val freshQueue = outbox2.forSession("prof-1", null, null)
        assertEquals(listOf(itemFresh.id), freshQueue.map { it.id })

        // Tek oturumu temizlemek diğer oturumun bekleyen mesajını bozmaz
        assertEquals(1, outbox2.clearForSession("prof-1", "sess-uyap", "sess-uyap"))
        assertTrue(outbox2.forSession("prof-1", "sess-uyap", "sess-uyap").isEmpty())
        assertEquals(listOf(itemB.id), outbox2.forSession("prof-1", "sess-kod", "sess-kod").map { it.id })
    }

    @Test
    fun qrPairingUriJsonPipeBase64VeHataDurumlariDogrulanir() {
        val uriRes = QrPairingLogic.parse(
            "hermes://pair?url=http%3A%2F%2F192.168.1.101%3A9120&token=tok_secret_99&name=Mac+Mini&remote=https%3A%2F%2Fhermes.example.com",
        )
        assertTrue(uriRes is QrParseResult.Ok)
        val p1 = (uriRes as QrParseResult.Ok).payload
        assertEquals("Mac Mini", p1.name)
        assertEquals("http://192.168.1.101:9120", p1.baseUrl)
        assertEquals("tok_secret_99", p1.token)
        assertEquals("https://hermes.example.com", p1.remoteUrl)

        val jsonRes = QrPairingLogic.parse(
            """{"label":"Ev Sunucusu","base_url":"http://10.0.0.5:9120/","session_token":"abc123456789"}""",
        )
        assertTrue(jsonRes is QrParseResult.Ok)
        val p2 = (jsonRes as QrParseResult.Ok).payload
        assertEquals("Ev Sunucusu", p2.name)
        assertEquals("http://10.0.0.5:9120", p2.baseUrl)
        assertEquals("abc1••••6789", QrPairingLogic.maskToken(p2.token))

        val pipeRes = QrPairingLogic.parse("http://192.168.1.101:9120|my_tok_42")
        assertTrue(pipeRes is QrParseResult.Ok)
        assertEquals("Hermes (192.168.1.101)", (pipeRes as QrParseResult.Ok).payload.name)

        val rawB64 = Base64.getEncoder().encodeToString(
            """{"url":"https://mac.local:9120","token":"b64tok"}""".toByteArray(StandardCharsets.UTF_8),
        )
        val b64Res = QrPairingLogic.parse("hermes-qr:$rawB64")
        assertTrue(b64Res is QrParseResult.Ok)
        assertEquals("b64tok", (b64Res as QrParseResult.Ok).payload.token)

        // Geçersiz girdiler reddedilir
        assertTrue(QrPairingLogic.parse("") is QrParseResult.Error)
        assertTrue(QrPairingLogic.parse("javascript://alert(1)|tok") is QrParseResult.Error)
        assertTrue(QrPairingLogic.parse("hermes://pair?url=http://192.168.1.101:9120") is QrParseResult.Error)
        assertTrue(QrPairingLogic.parse("http://192.168.1.101:9120|bad\ntoken") is QrParseResult.Error)
    }

    @Test
    fun bildirimOnayEylemleriDogruCozulurVeApprovalCenterIleUyumludur() {
        val approve = ApprovalActionLogic.parse(ApprovalActionLogic.ACTION_APPROVE, "ap-77", "sess-1")
        assertNotNull(approve)
        assertTrue(approve!!.approve)
        assertEquals("ap-77", approve.entryId)
        assertEquals("sess-1", approve.sessionId)

        val deny = ApprovalActionLogic.parse(ApprovalActionLogic.ACTION_DENY, "ap-78", "sess-2")
        assertNotNull(deny)
        assertFalse(deny!!.approve)

        assertNull(ApprovalActionLogic.parse("com.other.ACTION", "ap-1", "sess-1"))
        assertNull(ApprovalActionLogic.parse(ApprovalActionLogic.ACTION_APPROVE, "", "sess-1"))
        assertNull(ApprovalActionLogic.parse(ApprovalActionLogic.ACTION_APPROVE, "ap-1", " "))
        assertEquals("approval:ap-77", ApprovalActionLogic.notificationTag("ap-77"))

        val entry = ApprovalCenter.submit(
            sessionId = "sess-notif-test",
            sessionTitle = "UYAP Raporu",
            request = "git push çalıştırılsın mı?",
            tool = "terminal",
            promptId = "prompt-v930-test",
        )
        assertTrue(ApprovalCenter.decide(entry.id, approve = true))
        assertEquals(ApprovalDecision.Approved, ApprovalCenter.entries.value.first { it.id == entry.id }.decision)
        // İletim hatasında karar geri açılabilmeli
        assertTrue(ApprovalCenter.reopen(entry.id))
        assertEquals(ApprovalDecision.Pending, ApprovalCenter.entries.value.first { it.id == entry.id }.decision)
        // Temizlik: test kaydını kapat
        assertTrue(ApprovalCenter.decide(entry.id, approve = false))
    }
}
