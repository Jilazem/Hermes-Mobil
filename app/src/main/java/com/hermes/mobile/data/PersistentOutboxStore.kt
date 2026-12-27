package com.hermes.mobile.data

import android.content.Context
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File
import java.util.UUID

/** Bekleyen mesajın dosyası. [path] uygulamanın kendi kuyruk klasöründedir; önbellek temizliği silmez. */
@Serializable
data class OutboxAttachment(
    val label: String,
    val path: String,
    val isImage: Boolean = false,
    val mime: String = "application/octet-stream",
    val sizeBytes: Long = -1L,
    val contextHint: String? = null,
    val batchFolder: String? = null,
)

/** Kuyruğa alınacak dosyanın kaynağı: diskte hazır dosya ya da bellekteki base64. */
data class OutboxFileSource(
    val label: String,
    val localPath: String? = null,
    val contentBase64: String? = null,
    val isImage: Boolean = false,
    val mime: String = "application/octet-stream",
    val contextHint: String? = null,
    val batchFolder: String? = null,
)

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
    val attachments: List<OutboxAttachment> = emptyList(),
    /** Dosyalar yüklendikten sonra oluşan metin. Doluysa yeniden denemede AYNI metin gider. */
    val preparedPrompt: String? = null,
    /** Sunucuya en az bir kez gönderilmeye çalışıldı; ulaşıp ulaşmadığı belirsiz olabilir. */
    val attempts: Int = 0,
    /** Sunucu açıkça reddettiyse neden; dolu olan kendiliğinden yeniden gönderilmez. */
    val refusal: String? = null,
) {
    /** Şeritte gösterilecek kısa metin. */
    val displayText: String
        get() = (attachments.map { "[${it.label}]" } + text).filter { it.isNotBlank() }.joinToString(" ")

    /**
     * Bağlantı gelince kendiliğinden gönderilebilir mi? Sunucu [id] ile tekrarı
     * ayırt edemiyorsa ([dedupes] yanlış) denenmiş mesaj kullanıcıya bırakılır:
     * aynı işi iki kez başlatmaktansa sormak yeğdir.
     */
    fun autoSendable(dedupes: Boolean): Boolean = refusal == null && (attempts == 0 || dedupes)
}

class PersistentOutboxStore internal constructor(
    private val secretStore: SecretStore,
    private val filesRoot: File? = null,
) {
    constructor(context: Context) : this(
        SecretStore.shared(context.applicationContext),
        File(context.applicationContext.filesDir, "outbox"),
    )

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
        files: List<OutboxFileSource> = emptyList(),
    ): PersistedOutboxItem {
        val cleanText = text.trim()
        require(cleanText.isNotEmpty() || files.isNotEmpty()) { "Boş mesaj kuyruğa alınamaz" }
        require(cleanText.length <= MAX_TEXT_LENGTH) { "Mesaj kuyruk için çok uzun" }
        val stored = storeFiles(id, files)
        val item = PersistedOutboxItem(
            id = id,
            profileId = profileId,
            targetSessionId = targetSessionId?.takeIf { it.isNotBlank() },
            requireFreshSession = requireFreshSession,
            text = cleanText,
            createdAt = createdAt,
            attachments = stored,
        )
        synchronized(lock) {
            val all = readAllLocked().filterNot { it.id == item.id } + item
            val next = all.takeLast(MAX_ITEMS)
            writeAllLocked(next)
            (all - next.toSet()).forEach { deleteFiles(it.id) }
        }
        return item
    }

    fun get(id: String): PersistedOutboxItem? = synchronized(lock) { readAllLocked().firstOrNull { it.id == id } }

    fun update(id: String, change: (PersistedOutboxItem) -> PersistedOutboxItem): PersistedOutboxItem? = synchronized(lock) {
        val all = readAllLocked()
        val current = all.firstOrNull { it.id == id } ?: return@synchronized null
        val next = change(current).copy(id = id)
        if (next != current) writeAllLocked(all.map { if (it.id == id) next else it })
        next
    }

    /**
     * Dosyaları kuyruğun kendi klasörüne alır. Biri bile okunamazsa hiçbiri
     * taşınmış sayılmaz ve hata yükselir; mesaj eksik dosyayla kuyruğa girmez.
     */
    private fun storeFiles(id: String, files: List<OutboxFileSource>): List<OutboxAttachment> {
        if (files.isEmpty()) return emptyList()
        val root = requireNotNull(filesRoot) { "Kuyruk klasörü yok" }
        files.firstOrNull { f ->
            f.contentBase64.isNullOrBlank() && !(f.localPath?.let { File(it).let { p -> p.isFile && p.length() > 0L } } ?: false)
        }?.let { error("Dosya okunamadı: ${it.label}") }
        val dir = File(root, id).apply { mkdirs() }
        val moved = ArrayList<Pair<File, File>>()
        try {
            return files.mapIndexed { index, f ->
                val ext = f.label.substringAfterLast('.', "").filter { it.isLetterOrDigit() }.take(8)
                val target = File(dir, "$index" + if (ext.isBlank()) ".bin" else ".$ext")
                val source = f.localPath?.let(::File)?.takeIf { it.isFile }
                if (source != null) {
                    if (source.canonicalFile != target.canonicalFile) {
                        if (source.renameTo(target)) moved += source to target
                        else { source.copyTo(target, overwrite = true); source.delete() }
                    }
                } else {
                    target.writeBytes(java.util.Base64.getMimeDecoder().decode(f.contentBase64.orEmpty()))
                }
                OutboxAttachment(f.label, target.absolutePath, f.isImage, f.mime, target.length(), f.contextHint, f.batchFolder)
            }
        } catch (e: Exception) {
            moved.forEach { (from, to) -> runCatching { to.renameTo(from) } }
            deleteFiles(id)
            throw e
        }
    }

    /** Kaydı olmayan eski dosya klasörlerini siler (yazma ortasında kapanma artığı). */
    fun sweepOrphans(nowMs: Long = System.currentTimeMillis(), olderThanMs: Long = 24 * 3_600_000L) {
        val known = synchronized(lock) { readAllLocked().mapTo(HashSet()) { it.id } }
        filesRoot?.listFiles().orEmpty()
            .filter { it.isDirectory && it.name !in known && nowMs - it.lastModified() > olderThanMs }
            .forEach { deleteFiles(it.name) }
    }

    private fun deleteFiles(id: String) {
        val root = filesRoot ?: return
        if (id.isBlank() || id.contains('/') || id.contains('\\') || id.contains("..")) return
        runCatching { File(root, id).deleteRecursively() }
    }

    fun remove(id: String): Boolean = synchronized(lock) {
        val current = readAllLocked()
        val next = current.filterNot { it.id == id }
        if (next.size == current.size) return@synchronized false
        writeAllLocked(next)
        deleteFiles(id)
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
        toDrop.forEach(::deleteFiles)
        toDrop.size
    }

    fun clearAll() = synchronized(lock) {
        readAllLocked().forEach { deleteFiles(it.id) }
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
        private const val MAX_TEXT_LENGTH = 400_000
    }
}
