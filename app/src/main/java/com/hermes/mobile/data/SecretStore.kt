package com.hermes.mobile.data

import android.content.Context
import android.util.Base64
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import com.google.crypto.tink.Aead
import com.google.crypto.tink.KeyTemplates
import com.google.crypto.tink.KeysetHandle
import com.google.crypto.tink.RegistryConfiguration
import com.google.crypto.tink.aead.AeadConfig
import com.google.crypto.tink.integration.android.AndroidKeysetManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import java.io.File
import java.nio.charset.StandardCharsets
import java.util.concurrent.ConcurrentHashMap

/**
 * Modern şifreli gizli veri deposu (v9 Paket 1B):
 * - Sonlandırılan `EncryptedSharedPreferences` yerine **Google Tink AES256-GCM AEAD**
 *   + **Android Keystore** + **Jetpack DataStore Preferences** kullanır.
 * - Her anahtar kendi ilişkili verisiyle (`AAD = "$namespace:$key"`) şifrelenir;
 *   diskteki şifreli veri başka bir anahtarın yerine konulamaz.
 * - Yükseltmede veri kaybı olmaması için [migrateLegacyEncryptedPrefs] ile eski
 *   `EncryptedSharedPreferences` dosyalarından tek seferlik kayıpsız göç yapar.
 */
class SecretStore internal constructor(
    private val dataStore: DataStore<Preferences>,
    private val aead: Aead,
) {
    private val cache = ConcurrentHashMap<String, String>()
    private val migratedFlags = ConcurrentHashMap<String, Boolean>()
    private val writeLock = Any()

    init {
        hydrateCache()
    }

    private fun hydrateCache() {
        val prefs = runCatching { runBlocking(Dispatchers.IO) { dataStore.data.first() } }.getOrNull() ?: return
        for ((prefKey, rawVal) in prefs.asMap()) {
            val name = prefKey.name
            if (name.startsWith(MIGRATED_PREFIX) && rawVal is Boolean) {
                migratedFlags[name.removePrefix(MIGRATED_PREFIX)] = rawVal
            } else if (name.startsWith(SECRET_PREFIX) && rawVal is String) {
                val compositeKey = name.removePrefix(SECRET_PREFIX)
                val plain = decryptValue(compositeKey, rawVal)
                if (plain != null) {
                    cache[compositeKey] = plain
                }
            }
        }
    }

    fun getString(namespace: String, key: String): String? = cache[composite(namespace, key)]

    fun putString(namespace: String, key: String, value: String) {
        val comp = composite(namespace, key)
        val encoded = encryptValue(comp, value)
        synchronized(writeLock) {
            cache[comp] = value
            runBlocking(Dispatchers.IO) {
                dataStore.edit { it[stringPreferencesKey(SECRET_PREFIX + comp)] = encoded }
            }
        }
    }

    fun remove(namespace: String, key: String) {
        val comp = composite(namespace, key)
        synchronized(writeLock) {
            cache.remove(comp)
            runBlocking(Dispatchers.IO) {
                dataStore.edit { it.remove(stringPreferencesKey(SECRET_PREFIX + comp)) }
            }
        }
    }

    /**
     * Eski `EncryptedSharedPreferences` dosyasındaki anahtarları tek seferlik olarak
     * Tink+DataStore'a kayıpsız taşır. Zaten taşındıysa veya eski dosya yoksa hiçbir şey yapmaz.
     */
    @Suppress("DEPRECATION")
    fun migrateLegacyEncryptedPrefs(
        context: Context,
        legacyPrefsName: String,
        namespace: String,
        keys: List<String>,
    ): Int {
        if (migratedFlags[legacyPrefsName] == true) return 0
        var moved = 0
        val legacyFile = File(context.applicationInfo.dataDir, "shared_prefs/$legacyPrefsName.xml")
        if (legacyFile.exists()) {
            runCatching {
                val masterKey = androidx.security.crypto.MasterKey.Builder(context.applicationContext)
                    .setKeyScheme(androidx.security.crypto.MasterKey.KeyScheme.AES256_GCM)
                    .build()
                val oldPrefs = androidx.security.crypto.EncryptedSharedPreferences.create(
                    context.applicationContext,
                    legacyPrefsName,
                    masterKey,
                    androidx.security.crypto.EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
                    androidx.security.crypto.EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM,
                )
                for (k in keys) {
                    if (getString(namespace, k) == null) {
                        val oldVal = oldPrefs.getString(k, null)
                        if (oldVal != null) {
                            putString(namespace, k, oldVal)
                            moved++
                        }
                    }
                }
            }.onFailure { err ->
                DiagLog.w("secret", "Eski '$legacyPrefsName' göçü atlandı: ${err.javaClass.simpleName}")
            }
        }
        synchronized(writeLock) {
            migratedFlags[legacyPrefsName] = true
            runBlocking(Dispatchers.IO) {
                dataStore.edit { it[booleanPreferencesKey(MIGRATED_PREFIX + legacyPrefsName)] = true }
            }
        }
        if (moved > 0) {
            DiagLog.i("secret", "'$legacyPrefsName' -> Tink SecretStore göçü tamamlandı ($moved anahtar)")
        }
        return moved
    }

    internal fun encryptValue(compositeKey: String, plaintext: String): String {
        val aad = compositeKey.toByteArray(StandardCharsets.UTF_8)
        val cipherBytes = aead.encrypt(plaintext.toByteArray(StandardCharsets.UTF_8), aad)
        return Base64.encodeToString(cipherBytes, Base64.NO_WRAP)
    }

    internal fun decryptValue(compositeKey: String, encoded: String): String? = runCatching {
        val aad = compositeKey.toByteArray(StandardCharsets.UTF_8)
        val cipherBytes = Base64.decode(encoded, Base64.NO_WRAP)
        String(aead.decrypt(cipherBytes, aad), StandardCharsets.UTF_8)
    }.getOrNull()

    private fun composite(namespace: String, key: String): String = "$namespace:$key"

    companion object {
        private const val DATASTORE_FILE = "hermes_v9_secrets.preferences_pb"
        private const val KEYSET_PREFS = "hermes_v9_tink_keyset"
        private const val KEYSET_NAME = "hermes_v9_master_aead_keyset"
        private const val MASTER_KEY_URI = "android-keystore://hermes_v9_secret_master_key"
        private const val SECRET_PREFIX = "sec_"
        private const val MIGRATED_PREFIX = "mig_"

        @Volatile
        private var tinkRegistered = false

        @Volatile
        private var instance: SecretStore? = null

        private fun ensureTink() {
            if (!tinkRegistered) {
                synchronized(this) {
                    if (!tinkRegistered) {
                        AeadConfig.register()
                        tinkRegistered = true
                    }
                }
            }
        }

        fun shared(context: Context): SecretStore =
            instance ?: synchronized(this) {
                instance ?: buildProduction(context.applicationContext).also { instance = it }
            }

        private fun buildProduction(appContext: Context): SecretStore {
            ensureTink()
            val aead = createAndroidAead(appContext)
            val ds = PreferenceDataStoreFactory.create(
                scope = CoroutineScope(SupervisorJob() + Dispatchers.IO),
                produceFile = { File(appContext.filesDir, "datastore/$DATASTORE_FILE") },
            )
            return SecretStore(ds, aead)
        }

        private fun createAndroidAead(appContext: Context): Aead {
            val handle = runCatching {
                AndroidKeysetManager.Builder()
                    .withSharedPref(appContext, KEYSET_NAME, KEYSET_PREFS)
                    .withKeyTemplate(KeyTemplates.get("AES256_GCM"))
                    .withMasterKeyUri(MASTER_KEY_URI)
                    .build()
                    .keysetHandle
            }.getOrElse { keystoreErr ->
                // OEM Keystore / Robolectric yedek yolu (uygulama çökmez)
                DiagLog.w("secret", "AndroidKeystore yedek yoluna düşüldü: ${keystoreErr.javaClass.simpleName}")
                runCatching {
                    AndroidKeysetManager.Builder()
                        .withSharedPref(appContext, KEYSET_NAME + "_local", KEYSET_PREFS)
                        .withKeyTemplate(KeyTemplates.get("AES256_GCM"))
                        .build()
                        .keysetHandle
                }.getOrElse {
                    KeysetHandle.generateNew(KeyTemplates.get("AES256_GCM"))
                }
            }
            return handle.getPrimitive(RegistryConfiguration.get(), Aead::class.java)
        }

        /** Birim testleri için gerçek Tink AES256-GCM AEAD + izole DataStore dosyası. */
        internal fun createForTest(file: File, handle: KeysetHandle? = null): SecretStore {
            ensureTink()
            val keyset = handle ?: KeysetHandle.generateNew(KeyTemplates.get("AES256_GCM"))
            val aead = keyset.getPrimitive(RegistryConfiguration.get(), Aead::class.java)
            val ds = PreferenceDataStoreFactory.create(
                scope = CoroutineScope(SupervisorJob() + Dispatchers.IO),
                produceFile = { file },
            )
            return SecretStore(ds, aead)
        }
    }
}
