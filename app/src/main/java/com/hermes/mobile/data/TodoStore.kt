package com.hermes.mobile.data

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File
import java.util.UUID

/**
 * Yeni arayüz Faz 2 — "Yapılacaklar".
 *
 * Kullanıcının kendi listesi (bot görevleri değil). Cihazda JSON olarak tutulur
 * (SessionFlagsStore kalıbı); karar mantığı saf [TodoLogic]'te, birim testli.
 * İsteğe bağlı olarak bir oturuma bağlanır: dokununca o sohbet açılır.
 */
@Serializable
data class TodoItem(
    val id: String = UUID.randomUUID().toString(),
    val text: String,
    val done: Boolean = false,
    /** epoch ms */
    val createdAt: Long = 0L,
    /** epoch ms; açıksa 0 */
    val doneAt: Long = 0L,
    val sessionId: String? = null,
    val sessionTitle: String? = null,
)

object TodoLogic {
    const val MAX_TEXT = 300
    /** Bitenlerden en fazla bu kadarı saklanır (en yeniler). */
    const val KEEP_DONE = 50

    fun add(
        items: List<TodoItem>,
        text: String,
        now: Long,
        sessionId: String? = null,
        sessionTitle: String? = null,
        id: String = UUID.randomUUID().toString(),
    ): List<TodoItem> {
        val clean = text.trim().replace(Regex("\\s+"), " ").take(MAX_TEXT)
        if (clean.isEmpty()) return items
        return listOf(
            TodoItem(
                id = id,
                text = clean,
                createdAt = now,
                sessionId = sessionId?.takeIf { it.isNotBlank() },
                sessionTitle = sessionTitle?.takeIf { it.isNotBlank() },
            ),
        ) + items
    }

    fun toggle(items: List<TodoItem>, id: String, now: Long): List<TodoItem> = prune(
        items.map {
            if (it.id != id) it
            else if (it.done) it.copy(done = false, doneAt = 0L)
            else it.copy(done = true, doneAt = now)
        },
    )

    fun remove(items: List<TodoItem>, id: String): List<TodoItem> = items.filterNot { it.id == id }

    /** Açıklar en yeni önce; bitenler en son biten önce. */
    fun open(items: List<TodoItem>): List<TodoItem> = items.filter { !it.done }.sortedByDescending { it.createdAt }
    fun done(items: List<TodoItem>): List<TodoItem> = items.filter { it.done }.sortedByDescending { it.doneAt }

    internal fun prune(items: List<TodoItem>): List<TodoItem> {
        val doneItems = items.filter { it.done }
        if (doneItems.size <= KEEP_DONE) return items
        val keep = doneItems.sortedByDescending { it.doneAt }.take(KEEP_DONE).map { it.id }.toSet()
        return items.filter { !it.done || it.id in keep }
    }
}

object TodoStore {
    private val json = Json { ignoreUnknownKeys = true; isLenient = true; encodeDefaults = true }
    private val _items = MutableStateFlow<List<TodoItem>>(emptyList())
    val items: StateFlow<List<TodoItem>> = _items.asStateFlow()

    @Volatile private var file: File? = null

    @Synchronized
    fun init(context: Context) {
        if (file != null) return
        val f = File(File(context.filesDir, "cache").apply { mkdirs() }, "todos.json")
        file = f
        _items.value = runCatching {
            if (f.exists()) json.decodeFromString(kotlinx.serialization.builtins.ListSerializer(TodoItem.serializer()), f.readText())
            else emptyList()
        }.onFailure {
            // Bozuk dosyanın üstüne boş liste yazma: kenara al, elle kurtarılabilsin.
            runCatching { f.copyTo(File(f.parentFile, "todos-bozuk-${System.currentTimeMillis()}.json")) }
            DiagLog.w("todo", "yapılacaklar okunamadı; dosyanın kopyası saklandı")
        }.getOrDefault(emptyList())
    }

    @Synchronized
    fun add(text: String, sessionId: String? = null, sessionTitle: String? = null) =
        save(TodoLogic.add(_items.value, text, System.currentTimeMillis(), sessionId, sessionTitle))

    @Synchronized
    fun toggle(id: String) = save(TodoLogic.toggle(_items.value, id, System.currentTimeMillis()))

    @Synchronized
    fun remove(id: String) = save(TodoLogic.remove(_items.value, id))

    private fun save(next: List<TodoItem>) {
        if (next == _items.value) return
        _items.value = next
        val f = file ?: return
        runCatching {
            val tmp = File(f.parentFile, "${f.name}.tmp")
            tmp.writeText(json.encodeToString(kotlinx.serialization.builtins.ListSerializer(TodoItem.serializer()), next))
            if (!tmp.renameTo(f)) {
                f.writeText(tmp.readText())
                tmp.delete()
            }
        }.onFailure { DiagLog.w("todo", "yapılacaklar yazılamadı") }
    }
}
