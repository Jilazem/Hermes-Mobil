package com.hermes.mobile.data

import android.content.Context
import androidx.annotation.VisibleForTesting
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.util.concurrent.ConcurrentHashMap

/**
 * Kullanıcının açıkça oluşturduğu alt dalları (`🌿 Alt Dal`) saklar ve çözümler.
 *
 * [SubagentTreeStore] arka plandaki iç sistem alt ajanlarını (`invoke_subagent`) ana listeden
 * gizlemek için kullanılırken, [SessionBranchStore] kullanıcının bir işten açtığı paralel alt
 * dalları hem ana iş kartının altında ağaç (`🌿 Alt Dallar`) olarak hem de ait olduğu projenin
 * ve `Alt Dallar` süzgecinin içinde birinci sınıf iş olarak görünür tutar.
 */
@Serializable
data class SessionBranchRecord(
    val childSessionId: String,
    val parentSessionId: String,
    val parentTitle: String = "",
    val branchTitle: String = "",
    val projectId: String? = null,
    val createdAtMs: Long = System.currentTimeMillis(),
)

class SessionBranchStore(context: Context? = null) {
    private val prefs = context?.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    init {
        prefs?.all?.forEach { (childId, raw) ->
            if (childId.isNotBlank() && raw is String && raw.isNotBlank()) {
                runCatching { json.decodeFromString(SessionBranchRecord.serializer(), raw) }
                    .getOrNull()
                    ?.takeIf { it.childSessionId.isNotBlank() && it.parentSessionId.isNotBlank() }
                    ?.let { records[it.childSessionId] = it }
            }
        }
        publishSnapshot()
    }

    fun rememberBranch(record: SessionBranchRecord) {
        val c = record.childSessionId.trim()
        val p = record.parentSessionId.trim()
        if (c.isBlank() || p.isBlank() || c == p) return
        val clean = record.copy(childSessionId = c, parentSessionId = p)
        records[c] = clean
        prefs?.edit()?.putString(c, json.encodeToString(clean))?.apply()
        publishSnapshot()
    }

    fun removeBranch(childSessionId: String) {
        val c = childSessionId.trim()
        if (c.isBlank()) return
        records.remove(c)
        prefs?.edit()?.remove(c)?.apply()
        publishSnapshot()
    }

    companion object {
        private const val PREFS_NAME = "session-user-branch-store"
        private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
        private val records = ConcurrentHashMap<String, SessionBranchRecord>()
        private val _recordsFlow = MutableStateFlow<Map<String, SessionBranchRecord>>(emptyMap())

        val recordsFlow: StateFlow<Map<String, SessionBranchRecord>> = _recordsFlow.asStateFlow()

        private fun publishSnapshot() {
            _recordsFlow.value = HashMap(records)
        }

        fun record(
            childSessionId: String,
            parentSessionId: String,
            parentTitle: String = "",
            branchTitle: String = "",
            projectId: String? = null,
            createdAtMs: Long = System.currentTimeMillis(),
        ) {
            val c = childSessionId.trim()
            val p = parentSessionId.trim()
            if (c.isBlank() || p.isBlank() || c == p) return
            records[c] = SessionBranchRecord(
                childSessionId = c,
                parentSessionId = p,
                parentTitle = parentTitle.trim(),
                branchTitle = branchTitle.trim(),
                projectId = projectId?.takeIf { it.isNotBlank() },
                createdAtMs = createdAtMs,
            )
            publishSnapshot()
        }

        fun recordFor(sessionId: String?): SessionBranchRecord? {
            val key = sessionId?.trim().orEmpty()
            return if (key.isEmpty()) null else records[key]
        }

        fun parentOf(childSessionId: String?): String? = recordFor(childSessionId)?.parentSessionId

        fun branchesOf(parentSessionId: String?): List<SessionBranchRecord> {
            val p = parentSessionId?.trim().orEmpty()
            if (p.isEmpty()) return emptyList()
            return records.values
                .filter { it.parentSessionId == p }
                .sortedByDescending { it.createdAtMs }
        }

        fun isUserBranch(sessionId: String?): Boolean = recordFor(sessionId) != null

        @VisibleForTesting
        fun clear() {
            records.clear()
            publishSnapshot()
        }
    }
}
