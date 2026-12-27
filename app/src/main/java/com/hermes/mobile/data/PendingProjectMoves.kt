package com.hermes.mobile.data

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import java.io.File

/**
 * 3. aşama: Mac'e yazılamayan "sohbeti projeye taşı" işlemleri.
 *
 * Önceden Mac yazımı başarısız olunca hata sessizce yutuluyor, sonraki eşitleme
 * Mac'in eski bilgisiyle taşımayı geri alıyordu. Artık taşıma burada bekler:
 * eşitleme bu sohbetlere dokunmaz, bağlantı gelince yeniden denenir.
 * `projectId` boşsa "projeden çıkar" demektir.
 */
@Serializable
data class PendingProjectMove(
    val sessionId: String,
    val projectId: String = "",
    val since: Long = 0L,
    val attempts: Int = 0,
)

object PendingProjectMovesLogic {
    const val MAX_ENTRIES = 500

    /** Mac'e yazılması gereken bir taşıma mı? Alt proje ve yerel projeler Mac'te yok. */
    fun needsRemote(projectId: String?): Boolean =
        projectId.isNullOrBlank() || ProjectRepository.isMacProjectId(projectId)

    fun add(list: List<PendingProjectMove>, sessionId: String, projectId: String?, now: Long): List<PendingProjectMove> {
        if (sessionId.isBlank()) return list
        val prev = list.firstOrNull { it.sessionId == sessionId }
        val next = PendingProjectMove(
            sessionId = sessionId,
            projectId = projectId.orEmpty(),
            since = prev?.since?.takeIf { it > 0L } ?: now,
            attempts = (prev?.attempts ?: 0) + 1,
        )
        return (listOf(next) + list.filterNot { it.sessionId == sessionId }).take(MAX_ENTRIES)
    }

    fun remove(list: List<PendingProjectMove>, sessionId: String): List<PendingProjectMove> =
        list.filterNot { it.sessionId == sessionId }
}

object PendingProjectMoves {
    private val json = Json { ignoreUnknownKeys = true; isLenient = true; encodeDefaults = true }
    private val serializer = ListSerializer(PendingProjectMove.serializer())
    private val _items = MutableStateFlow<List<PendingProjectMove>>(emptyList())
    val items: StateFlow<List<PendingProjectMove>> = _items.asStateFlow()

    @Volatile private var file: File? = null

    @Synchronized
    fun init(context: Context) {
        if (file != null) return
        val f = File(File(context.filesDir, "cache").apply { mkdirs() }, "pending-project-moves.json")
        file = f
        _items.value = runCatching {
            if (f.exists()) json.decodeFromString(serializer, f.readText()) else emptyList()
        }.getOrDefault(emptyList())
    }

    fun ids(): Set<String> = _items.value.map { it.sessionId }.toSet()

    @Synchronized
    fun markPending(sessionId: String, projectId: String?) =
        save(PendingProjectMovesLogic.add(_items.value, sessionId, projectId, System.currentTimeMillis()))

    @Synchronized
    fun clear(sessionId: String) = save(PendingProjectMovesLogic.remove(_items.value, sessionId))

    private fun save(next: List<PendingProjectMove>) {
        if (next == _items.value) return
        _items.value = next
        val f = file ?: return
        runCatching {
            val tmp = File(f.parentFile, "${f.name}.tmp")
            tmp.writeText(json.encodeToString(serializer, next))
            if (!tmp.renameTo(f)) {
                f.writeText(tmp.readText())
                tmp.delete()
            }
        }.onFailure { DiagLog.w("project", "bekleyen proje taşımaları yazılamadı") }
    }

    /**
     * Taşımayı Mac'e yazar. Başarısızsa bekleyen olarak saklar ve false döner.
     * Mac'te karşılığı olmayan (alt/yerel) proje için Mac yazımı gerekmez: true.
     */
    suspend fun push(gateway: GatewayWsClient?, sessionId: String, projectId: String?): Boolean {
        if (sessionId.isBlank()) return true
        if (!PendingProjectMovesLogic.needsRemote(projectId)) {
            clear(sessionId)
            return true
        }
        val ok = gateway != null && runCatching {
            gateway.syncSessionProjectMembership(sessionId, projectId?.takeIf { it.isNotBlank() })
        }.getOrDefault(false)
        if (ok) clear(sessionId) else markPending(sessionId, projectId)
        DiagLog.i("project", "proje taşıma ${if (ok) "Mac'e yazıldı" else "bekliyor"}: ${sessionId.take(12)}")
        return ok
    }

    /** Bağlantı gelince bekleyenleri sırayla yeniden dener; kaç tanesinin yazıldığını döner. */
    suspend fun retryAll(gateway: GatewayWsClient?): Int {
        if (gateway == null) return 0
        var done = 0
        for (move in _items.value.toList()) {
            if (push(gateway, move.sessionId, move.projectId.ifBlank { null })) done++
        }
        return done
    }
}
