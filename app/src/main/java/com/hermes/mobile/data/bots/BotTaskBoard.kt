package com.hermes.mobile.data.bots

import android.content.Context
import com.hermes.mobile.data.DiagLog
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File
import java.util.UUID

/**
 * Suparagent (`docs/TASKS.md`, Apache-2.0) + OpenAI Dots aktivite panosu deseninde
 * kalıcı Bot Görev Panosu (Kanban + Son Tarih + Bota/Havuz'a Atama).
 */
@Serializable
data class BotTask(
    val id: String,
    val title: String,
    val details: String = "",
    /** "todo" (Yapılacak) | "doing" (Çalışıyor) | "review" (İnceleme) | "done" (Tamamlandı) */
    val status: String = STATUS_TODO,
    /** "high" (Yüksek) | "normal" (Orta) | "low" (Düşük) */
    val priority: String = PRIORITY_NORMAL,
    val botId: String = "",
    val botName: String = "",
    val dueText: String = "",
    val poolId: String = "",
    val conversationId: String = "",
    val createdAt: Long = 0L,
    val updatedAt: Long = 0L,
    val completedAt: Long = 0L,
) {
    companion object {
        const val STATUS_TODO = "todo"
        const val STATUS_DOING = "doing"
        const val STATUS_REVIEW = "review"
        const val STATUS_DONE = "done"

        const val PRIORITY_HIGH = "high"
        const val PRIORITY_NORMAL = "normal"
        const val PRIORITY_LOW = "low"

        fun normalizeStatus(raw: String?): String = when (raw?.trim()?.lowercase()) {
            "doing", "in_progress", "calisiyor", "çalışıyor" -> STATUS_DOING
            "review", "inceleme" -> STATUS_REVIEW
            "done", "completed", "tamamlandi", "tamamlandı" -> STATUS_DONE
            else -> STATUS_TODO
        }

        fun statusLabel(status: String): String = when (normalizeStatus(status)) {
            STATUS_DOING -> "Çalışıyor"
            STATUS_REVIEW -> "İnceleme"
            STATUS_DONE -> "Tamamlandı"
            else -> "Yapılacak"
        }

        fun normalizePriority(raw: String?): String = when (raw?.trim()?.lowercase()) {
            "high", "yuksek", "yüksek", "acil", "p0", "p1" -> PRIORITY_HIGH
            "low", "dusuk", "düşük", "p3" -> PRIORITY_LOW
            else -> PRIORITY_NORMAL
        }

        fun priorityLabel(priority: String): String = when (normalizePriority(priority)) {
            PRIORITY_HIGH -> "Yüksek"
            PRIORITY_LOW -> "Düşük"
            else -> "Orta"
        }
    }
}

@Serializable
internal data class BotTaskIndexFile(
    val version: Int = 1,
    val tasks: List<BotTask> = emptyList(),
)

/** Kalıcı görev deposu: `files/phone-bots/gorevler.json`. */
object BotTaskStore {
    private val json = Json { ignoreUnknownKeys = true; isLenient = true; encodeDefaults = true }
    private const val MAX_TASKS = 200

    private val _tasks = MutableStateFlow<List<BotTask>>(emptyList())
    val tasks: StateFlow<List<BotTask>> = _tasks.asStateFlow()

    private var state = BotTaskIndexFile()
    @Volatile private var dir: File? = null

    private val indexFile: File get() = File(requireNotNull(dir), "gorevler.json")

    @Synchronized
    fun init(context: Context) {
        if (dir != null) return
        initDir(File((context.applicationContext ?: context).filesDir, "phone-bots"))
    }

    @Synchronized
    internal fun initDir(baseDir: File) {
        if (dir == baseDir) return
        dir = baseDir.apply { mkdirs() }
        val f = indexFile
        state = if (!f.exists()) BotTaskIndexFile() else runCatching {
            json.decodeFromString(BotTaskIndexFile.serializer(), f.readText())
        }.getOrElse {
            DiagLog.w("bots", "görev panosu okunamadı; yedeklendi")
            runCatching { f.copyTo(File(f.parentFile, "gorevler.json.bozuk-${System.currentTimeMillis()}"), overwrite = false) }
            BotTaskIndexFile()
        }
        publish()
    }

    fun task(id: String): BotTask? = _tasks.value.firstOrNull { it.id == id }

    @Synchronized
    fun createTask(
        title: String,
        details: String = "",
        priority: String = BotTask.PRIORITY_NORMAL,
        botId: String = "",
        botName: String = "",
        dueText: String = "",
        status: String = BotTask.STATUS_TODO,
        now: Long = System.currentTimeMillis(),
    ): BotTask {
        val cleanTitle = OpenBotImporter.redactSecrets(title.trim()).take(120).ifBlank { "Yeni Görev" }
        val normStatus = BotTask.normalizeStatus(status)
        val item = BotTask(
            id = "tsk-${UUID.randomUUID().toString().take(8)}",
            title = cleanTitle,
            details = OpenBotImporter.redactSecrets(details.trim()).take(2_000),
            status = normStatus,
            priority = BotTask.normalizePriority(priority),
            botId = botId.trim(),
            botName = botName.trim().take(32),
            dueText = dueText.trim().take(48),
            createdAt = now,
            updatedAt = now,
            completedAt = if (normStatus == BotTask.STATUS_DONE) now else 0L,
        )
        state = state.copy(tasks = (listOf(item) + state.tasks).take(MAX_TASKS))
        save(); publish()
        return item
    }

    @Synchronized
    fun updateTask(
        id: String,
        title: String? = null,
        details: String? = null,
        status: String? = null,
        priority: String? = null,
        botId: String? = null,
        botName: String? = null,
        dueText: String? = null,
        conversationId: String? = null,
        poolId: String? = null,
        now: Long = System.currentTimeMillis(),
    ): BotTask? {
        val existing = state.tasks.firstOrNull { it.id == id } ?: return null
        val nextStatus = status?.let(BotTask::normalizeStatus) ?: existing.status
        val nextCompletedAt = when {
            nextStatus == BotTask.STATUS_DONE && existing.completedAt == 0L -> now
            nextStatus != BotTask.STATUS_DONE -> 0L
            else -> existing.completedAt
        }
        val updated = existing.copy(
            title = title?.trim()?.takeIf { it.isNotBlank() }?.let(OpenBotImporter::redactSecrets)?.take(120) ?: existing.title,
            details = details?.trim()?.let(OpenBotImporter::redactSecrets)?.take(2_000) ?: existing.details,
            status = nextStatus,
            priority = priority?.let(BotTask::normalizePriority) ?: existing.priority,
            botId = botId ?: existing.botId,
            botName = botName?.take(32) ?: existing.botName,
            dueText = dueText?.take(48) ?: existing.dueText,
            conversationId = conversationId ?: existing.conversationId,
            poolId = poolId ?: existing.poolId,
            updatedAt = now,
            completedAt = nextCompletedAt,
        )
        state = state.copy(tasks = state.tasks.map { if (it.id == id) updated else it })
        save(); publish()
        return updated
    }

    @Synchronized
    fun deleteTask(id: String) {
        state = state.copy(tasks = state.tasks.filterNot { it.id == id })
        save(); publish()
    }

    private fun publish() {
        val rankStatus = mapOf(
            BotTask.STATUS_DOING to 0,
            BotTask.STATUS_REVIEW to 1,
            BotTask.STATUS_TODO to 2,
            BotTask.STATUS_DONE to 3,
        )
        val rankPrio = mapOf(
            BotTask.PRIORITY_HIGH to 0,
            BotTask.PRIORITY_NORMAL to 1,
            BotTask.PRIORITY_LOW to 2,
        )
        _tasks.value = state.tasks.sortedWith(
            compareBy<BotTask> { rankStatus[it.status] ?: 2 }
                .thenBy { rankPrio[it.priority] ?: 1 }
                .thenByDescending { it.updatedAt },
        )
    }

    private fun save() {
        val d = dir ?: return
        val f = File(d, "gorevler.json")
        runCatching {
            f.parentFile?.mkdirs()
            val tmp = File(f.parentFile, "${f.name}.tmp")
            tmp.writeText(json.encodeToString(BotTaskIndexFile.serializer(), state))
            if (!tmp.renameTo(f)) { f.writeText(tmp.readText()); tmp.delete() }
        }.onFailure { DiagLog.w("bots", "görev panosu yazılamadı: ${it.javaClass.simpleName}") }
    }

    @Synchronized
    internal fun resetForTest() {
        dir = null
        state = BotTaskIndexFile()
        _tasks.value = emptyList()
    }
}
