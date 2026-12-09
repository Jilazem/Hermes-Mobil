package com.hermes.mobile.data

import com.google.crypto.tink.KeyTemplates
import com.google.crypto.tink.KeysetHandle
import com.google.crypto.tink.aead.AeadConfig
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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
class SecretStoreTest {

    @get:Rule
    val tmp = TemporaryFolder()

    @Test
    fun tinkAeadSifrelerVeDiskteDuzMetinBirakmaz() {
        AeadConfig.register()
        val keyset = KeysetHandle.generateNew(KeyTemplates.get("AES256_GCM"))
        val file = File(tmp.root, "sec_test_1.preferences_pb")
        val secretVal = "super-gizli-hermes-token-9150"

        val store = SecretStore.createForTest(file, keyset)
        store.putString("x_feed", "bearer_token", secretVal)
        assertEquals(secretVal, store.getString("x_feed", "bearer_token"))

        // Diskteki ham baytlarda düz metin KESİNLİKLE olmamalı
        val rawDiskText = file.readBytes().toString(Charsets.ISO_8859_1)
        assertFalse(rawDiskText.contains(secretVal))

        // Soğuk başlangıç benzetimi: diskteki şifreli DataStore dosyasını yeni örnekle geri oku
        val coldFile = File(tmp.root, "sec_test_1_reopen.preferences_pb")
        file.copyTo(coldFile, overwrite = true)
        val reopened = SecretStore.createForTest(coldFile, keyset)
        assertEquals(secretVal, reopened.getString("x_feed", "bearer_token"))

        // Farklı anahtar AAD ile şifre çözülememeli (anahtar takas koruması)
        val cipher = store.encryptValue("x_feed:bearer_token", secretVal)
        assertNull(store.decryptValue("other:bearer_token", cipher))
    }

    @Test
    fun serverProfileStoreTinkUzerindenKayipYasamadanCalisir() {
        AeadConfig.register()
        val keyset = KeysetHandle.generateNew(KeyTemplates.get("AES256_GCM"))
        val file = File(tmp.root, "profiles_test.preferences_pb")
        val secretStore = SecretStore.createForTest(file, keyset)
        val profiles = ServerProfileStore(secretStore)

        val p = ServerProfile(
            id = "mac-1",
            name = "Mac Mini",
            baseUrl = "http://192.168.1.101:9150",
            token = "tok-secret-123",
        )
        profiles.upsert(p)
        profiles.setActiveId(p.id)

        assertEquals(1, profiles.list().size)
        assertEquals("tok-secret-123", profiles.active()?.token)
        assertTrue(file.exists())

        profiles.delete("mac-1")
        assertTrue(profiles.list().isEmpty())
        assertNull(profiles.active())
    }
}
