package com.hermes.mobile.data

import android.content.Context
import android.content.SharedPreferences
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArraySet

/**
 * Google Tink AES256-GCM AEAD + Jetpack DataStore ([SecretStore]) tabanlı
 * tam uyumlu [SharedPreferences] adaptörü (v9.3.0 — `EncryptedSharedPreferences` halefi).
 *
 * - Tüm 6 primitif tipi (`String`, `Boolean`, `Int`, `Long`, `Float`, `Set<String>`)
 *   bijective tip önekiyle kayıpsız saklar.
 * - Aynı dosya adı için tek paylaşımlı örnek döndürür; böylece UI ve arka plan
 *   servislerindeki [SharedPreferences.OnSharedPreferenceChangeListener] dinleyicileri
 *   anında senkronize çalışır.
 * - İlk açılışta eski `shared_prefs/<name>.xml` (`EncryptedSharedPreferences`)
 *   dosyasındaki tüm anahtarları tek seferlik ve kayıpsız olarak Tink deposuna taşır.
 */
class TinkSharedPreferences internal constructor(
    private val secretStore: SecretStore,
    private val namespace: String,
) : SharedPreferences {

    private val listeners = CopyOnWriteArraySet<SharedPreferences.OnSharedPreferenceChangeListener>()
    private val editLock = Any()

    override fun getAll(): MutableMap<String, *> {
        val raw = secretStore.entriesInNamespace(namespace)
        val out = LinkedHashMap<String, Any?>(raw.size)
        for ((k, encoded) in raw) {
            out[k] = decodeAny(encoded)
        }
        return out
    }

    override fun getString(key: String, defValue: String?): String? {
        val encoded = secretStore.getString(namespace, key) ?: return defValue
        return when {
            encoded.startsWith(PREFIX_STRING) -> encoded.substring(PREFIX_STRING.length)
            hasTypedPrefix(encoded) -> defValue
            else -> encoded // Eski düz metin uyumu
        }
    }

    override fun getStringSet(key: String, defValues: MutableSet<String>?): MutableSet<String>? {
        val encoded = secretStore.getString(namespace, key) ?: return defValues
        if (!encoded.startsWith(PREFIX_STRING_SET)) return defValues
        return runCatching {
            Json.decodeFromString<List<String>>(encoded.substring(PREFIX_STRING_SET.length)).toMutableSet()
        }.getOrDefault(defValues)
    }

    override fun getInt(key: String, defValue: Int): Int {
        val encoded = secretStore.getString(namespace, key) ?: return defValue
        return if (encoded.startsWith(PREFIX_INT)) {
            encoded.substring(PREFIX_INT.length).toIntOrNull() ?: defValue
        } else defValue
    }

    override fun getLong(key: String, defValue: Long): Long {
        val encoded = secretStore.getString(namespace, key) ?: return defValue
        return if (encoded.startsWith(PREFIX_LONG)) {
            encoded.substring(PREFIX_LONG.length).toLongOrNull() ?: defValue
        } else defValue
    }

    override fun getFloat(key: String, defValue: Float): Float {
        val encoded = secretStore.getString(namespace, key) ?: return defValue
        return if (encoded.startsWith(PREFIX_FLOAT)) {
            encoded.substring(PREFIX_FLOAT.length).toFloatOrNull() ?: defValue
        } else defValue
    }

    override fun getBoolean(key: String, defValue: Boolean): Boolean {
        val encoded = secretStore.getString(namespace, key) ?: return defValue
        return if (encoded.startsWith(PREFIX_BOOLEAN)) {
            encoded.substring(PREFIX_BOOLEAN.length).toBooleanStrictOrNull() ?: defValue
        } else defValue
    }

    override fun contains(key: String): Boolean = secretStore.getString(namespace, key) != null

    override fun edit(): SharedPreferences.Editor = EditorImpl()

    override fun registerOnSharedPreferenceChangeListener(
        listener: SharedPreferences.OnSharedPreferenceChangeListener?,
    ) {
        if (listener != null) listeners.add(listener)
    }

    override fun unregisterOnSharedPreferenceChangeListener(
        listener: SharedPreferences.OnSharedPreferenceChangeListener?,
    ) {
        if (listener != null) listeners.remove(listener)
    }

    private inner class EditorImpl : SharedPreferences.Editor {
        private var clearRequested = false
        private val pendingPuts = LinkedHashMap<String, String>()
        private val pendingRemoves = LinkedHashSet<String>()

        override fun putString(key: String, value: String?): SharedPreferences.Editor = apply {
            if (value == null) remove(key)
            else {
                pendingRemoves.remove(key)
                pendingPuts[key] = PREFIX_STRING + value
            }
        }

        override fun putStringSet(key: String, values: MutableSet<String>?): SharedPreferences.Editor = apply {
            if (values == null) remove(key)
            else {
                pendingRemoves.remove(key)
                pendingPuts[key] = PREFIX_STRING_SET + Json.encodeToString(values.toList())
            }
        }

        override fun putInt(key: String, value: Int): SharedPreferences.Editor = apply {
            pendingRemoves.remove(key)
            pendingPuts[key] = PREFIX_INT + value.toString()
        }

        override fun putLong(key: String, value: Long): SharedPreferences.Editor = apply {
            pendingRemoves.remove(key)
            pendingPuts[key] = PREFIX_LONG + value.toString()
        }

        override fun putFloat(key: String, value: Float): SharedPreferences.Editor = apply {
            pendingRemoves.remove(key)
            pendingPuts[key] = PREFIX_FLOAT + value.toString()
        }

        override fun putBoolean(key: String, value: Boolean): SharedPreferences.Editor = apply {
            pendingRemoves.remove(key)
            pendingPuts[key] = PREFIX_BOOLEAN + value.toString()
        }

        override fun remove(key: String): SharedPreferences.Editor = apply {
            pendingPuts.remove(key)
            pendingRemoves.add(key)
        }

        override fun clear(): SharedPreferences.Editor = apply {
            clearRequested = true
            pendingPuts.clear()
            pendingRemoves.clear()
        }

        override fun commit(): Boolean = flush()

        override fun apply() {
            flush()
        }

        private fun flush(): Boolean {
            val changedKeys = LinkedHashSet<String>()
            var notifyClear = false
            synchronized(editLock) {
                val existing = secretStore.entriesInNamespace(namespace)
                if (clearRequested) {
                    if (existing.isNotEmpty()) {
                        notifyClear = true
                        changedKeys.addAll(existing.keys)
                    }
                    changedKeys.addAll(pendingPuts.keys)
                } else {
                    for (k in pendingRemoves) {
                        if (k in existing) changedKeys.add(k)
                    }
                    for ((k, encoded) in pendingPuts) {
                        if (existing[k] != encoded) changedKeys.add(k)
                    }
                }
                secretStore.batchWrite(
                    namespace = namespace,
                    puts = pendingPuts.toMap(),
                    removes = pendingRemoves.toSet(),
                    clearNamespace = clearRequested,
                )
            }
            if (notifyClear) {
                for (l in listeners) l.onSharedPreferenceChanged(this@TinkSharedPreferences, null)
            }
            for (k in changedKeys) {
                for (l in listeners) l.onSharedPreferenceChanged(this@TinkSharedPreferences, k)
            }
            return true
        }
    }

    companion object {
        private const val PREFIX_STRING = "S:"
        private const val PREFIX_BOOLEAN = "B:"
        private const val PREFIX_INT = "I:"
        private const val PREFIX_LONG = "L:"
        private const val PREFIX_FLOAT = "F:"
        private const val PREFIX_STRING_SET = "Z:"

        private val instances = ConcurrentHashMap<String, TinkSharedPreferences>()

        /**
         * Verilen [name] için tek paylaşımlı Tink şifreli [SharedPreferences] örneğini açar
         * ve eski `EncryptedSharedPreferences` verisi varsa tek seferlik kayıpsız göç yapar.
         */
        fun open(context: Context, name: String): SharedPreferences {
            val appCtx = context.applicationContext ?: context
            val scopeKey = runCatching { appCtx.filesDir.canonicalPath }.getOrDefault("default")
            val cacheKey = "$scopeKey|$name"
            return instances.getOrPut(cacheKey) {
                val store = SecretStore.shared(appCtx)
                val ns = "prefs_$name"
                store.migrateAllLegacyEncryptedPrefs(
                    context = appCtx,
                    legacyPrefsName = name,
                    namespace = ns,
                    encoder = ::encodeAny,
                )
                TinkSharedPreferences(store, ns)
            }
        }

        /** Birim testleri için izole Tink deposu üstünde [SharedPreferences] örneği. */
        internal fun forTest(secretStore: SecretStore, namespace: String): TinkSharedPreferences =
            TinkSharedPreferences(secretStore, namespace)

        internal fun encodeAny(raw: Any?): String? = when (raw) {
            is String -> PREFIX_STRING + raw
            is Boolean -> PREFIX_BOOLEAN + raw.toString()
            is Int -> PREFIX_INT + raw.toString()
            is Long -> PREFIX_LONG + raw.toString()
            is Float -> PREFIX_FLOAT + raw.toString()
            is Set<*> -> PREFIX_STRING_SET + Json.encodeToString(raw.mapNotNull { it as? String })
            else -> null
        }

        private fun hasTypedPrefix(encoded: String): Boolean =
            encoded.startsWith(PREFIX_STRING) ||
                encoded.startsWith(PREFIX_BOOLEAN) ||
                encoded.startsWith(PREFIX_INT) ||
                encoded.startsWith(PREFIX_LONG) ||
                encoded.startsWith(PREFIX_FLOAT) ||
                encoded.startsWith(PREFIX_STRING_SET)

        private fun decodeAny(encoded: String): Any? = when {
            encoded.startsWith(PREFIX_STRING) -> encoded.substring(PREFIX_STRING.length)
            encoded.startsWith(PREFIX_BOOLEAN) -> encoded.substring(PREFIX_BOOLEAN.length).toBooleanStrictOrNull()
            encoded.startsWith(PREFIX_INT) -> encoded.substring(PREFIX_INT.length).toIntOrNull()
            encoded.startsWith(PREFIX_LONG) -> encoded.substring(PREFIX_LONG.length).toLongOrNull()
            encoded.startsWith(PREFIX_FLOAT) -> encoded.substring(PREFIX_FLOAT.length).toFloatOrNull()
            encoded.startsWith(PREFIX_STRING_SET) -> runCatching {
                Json.decodeFromString<List<String>>(encoded.substring(PREFIX_STRING_SET.length)).toMutableSet()
            }.getOrNull()
            else -> encoded
        }
    }
}
