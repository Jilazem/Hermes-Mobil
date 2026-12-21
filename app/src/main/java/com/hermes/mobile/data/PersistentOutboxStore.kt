package com.hermes.mobile.data

import android.content.Context
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.util.UUID

/**
 * Çevrimdışı bekleyen sohbet mesajı (v9.3.0 — uygulama kapansa da kaybolmaz).
 * Şifreli olarak [SecretStore] içinde saklanır; oturum kimliği ve sunucu profili
 * bağlamıyla yalıtılır.
 */
@Serializable
data class PersistedOutboxItem(
    val id: String,
    val profileId: String,
    val targetSessionId: String? = null,
    val requireFreshSession: Boolean = false,
    val text: String,
    val createdAt: Long = 0L,
)

class PersistentOutboxStore internal constructor(
    private val secretStore: SecretStore,
) {
    constructor(context: Context) : this(SecretStore.shared(context.applicationContext))

    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
    private val lock = Any()

    fun list(profileId: String? = null): List<PersistedOutboxItem> = synchronized(lock) {
        val all = readAllLocked()
        if (profileId.isNullOrBlank()) all else all.filter { it.profileId == profileId }
    }

    /**
     * Yalnız verilen profil ve açık sohbete ait bekleyen mesajları döndürür.
     * Farklı sohbetlere ait bekleyen mesajlar diskte güvende kalır ve asla karışmaz.
     */
    fun forSession(
        profileId: String,
        sessionId: String?,
        storedSessionId: String?,
    ): List<PersistedOutboxItem> = synchronized(lock) {
        val activeIds = setOfNotNull(
            sessionId?.takeIf { it.isNotBlank() },
            storedSessionId?.takeIf { it.isNotBlank() },
        )
        readAllLocked().filter { item ->
            if (item.profileId != profileId) return@filter false
            if (activeIds.isEmpty()) {
                item.requireFreshSession || item.targetSessionId.isNullOrBlank()
            } else {
                !item.requireFreshSession && item.targetSessionId != null && item.targetSessionId in activeIds
            }
        }
    }

    fun enqueue(
        profileId: String,
        targetSessionId: String?,
        requireFreshSession: Boolean,
        text: String,
        createdAt: Long = System.currentTimeMillis(),
        id: String = UUID.randomUUID().toString(),
    ): PersistedOutboxItem {
        val cleanText = text.trim()
        require(cleanText.isNotEmpty()) { "Boş mesaj kuyruğa alınamaz" }
        val item = PersistedOutboxItem(
            id = id,
            profileId = profileId,
            targetSessionId = targetSessionId?.takeIf { it.isNotBlank() },
            requireFreshSession = requireFreshSession,
            text = cleanText.take(MAX_TEXT_LENGTH),
            createdAt = createdAt,
        )
        synchronized(lock) {
            val next = (readAllLocked().filterNot { it.id == item.id } + item).takeLast(MAX_ITEMS)
            writeAllLocked(next)
        }
        return item
    }

    fun remove(id: String): Boolean = synchronized(lock) {
        val current = readAllLocked()
        val next = current.filterNot { it.id == id }
        if (next.size == current.size) return@synchronized false
        writeAllLocked(next)
        true
    }

    fun clearForSession(
        profileId: String,
        sessionId: String?,
        storedSessionId: String?,
    ): Int = synchronized(lock) {
        val toDrop = forSession(profileId, sessionId, storedSessionId).mapTo(HashSet()) { it.id }
        if (toDrop.isEmpty()) return@synchronized 0
        val current = readAllLocked()
        writeAllLocked(current.filterNot { it.id in toDrop })
        toDrop.size
    }

    fun clearAll() = synchronized(lock) {
        secretStore.remove(NAMESPACE, KEY_ITEMS)
    }

    private fun readAllLocked(): List<PersistedOutboxItem> {
        val raw = secretStore.getString(NAMESPACE, KEY_ITEMS) ?: return emptyList()
        return runCatching { json.decodeFromString<List<PersistedOutboxItem>>(raw) }
            .getOrDefault(emptyList())
    }

    private fun writeAllLocked(items: List<PersistedOutboxItem>) {
        if (items.isEmpty()) {
            secretStore.remove(NAMESPACE, KEY_ITEMS)
        } else {
            secretStore.putString(NAMESPACE, KEY_ITEMS, json.encodeToString(items))
        }
    }

    companion object {
        private const val NAMESPACE = "chat_outbox_v9"
        private const val KEY_ITEMS = "items"
        private const val MAX_ITEMS = 40
        private const val MAX_TEXT_LENGTH = 24_000
    }
}
