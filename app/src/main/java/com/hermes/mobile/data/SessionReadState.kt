package com.hermes.mobile.data

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File

/**
 * Yeni arayüz Faz 1 — oturum başına "son görülen an".
 *
 * Okunmamış rozetinin TEK kaynağı. Sunucu okundu bilgisi tutmadığı için cihazda
 * yaşar (SessionFlagsStore ile aynı JSON kalıbı). Karar mantığı saf
 * [SessionReadLogic]'te, birim testli.
 */
@Serializable
data class SessionReadState(
    /**
     * Kaydın ilk oluştuğu an (epoch sn). Hiç açılmamış bir oturum, son etkinliği
     * bu andan yeniyse okunmamış sayılır; eski oturumlar rozet yağmuru yapmaz.
     */
    val baseline: Double = 0.0,
    /** Oturum anahtarı (dbId ya da canlı id) → son görülen an (epoch sn). */
    val seen: Map<String, Double> = emptyMap(),
)

object SessionReadLogic {
    /** Saat ve yuvarlama farkı payı (sn). */
    const val SLACK_SECONDS = 2.0

    /** Saklanacak en fazla kayıt; eskiler budanır. */
    const val MAX_ENTRIES = 2000

    fun lastSeen(state: SessionReadState, keys: List<String>): Double? =
        keys.asSequence().filter { it.isNotBlank() }.mapNotNull { state.seen[it] }.maxOrNull()

    /**
     * Okunmamış mı?
     * - Şu an ekranda açık oturum hiçbir zaman okunmamış değildir.
     * - Etkinlik zamanı bilinmiyorsa (0) okunmuş sayılır: yanlış rozet çıkmasın.
     * - Hiç görülmemişse eşik [SessionReadState.baseline]'dır.
     */
    fun isUnread(
        state: SessionReadState,
        keys: List<String>,
        lastActivity: Double,
        isOpenNow: Boolean,
    ): Boolean {
        if (isOpenNow) return false
        if (!lastActivity.isFinite() || lastActivity <= 0.0) return false
        if (state.baseline <= 0.0) return false
        val seen = lastSeen(state, keys) ?: state.baseline
        return lastActivity > seen + SLACK_SECONDS
    }

    fun withBaseline(state: SessionReadState, now: Double): SessionReadState =
        if (state.baseline > 0.0) state else state.copy(baseline = now)

    fun markSeen(state: SessionReadState, keys: List<String>, at: Double): SessionReadState {
        val clean = keys.filter { it.isNotBlank() }.distinct()
        if (clean.isEmpty() || !at.isFinite() || at <= 0.0) return state
        val updated = state.seen.toMutableMap()
        var changed = false
        clean.forEach { k ->
            val old = updated[k] ?: 0.0
            if (at > old) {
                updated[k] = at
                changed = true
            }
        }
        return if (changed) state.copy(seen = prune(updated)) else state
    }

    /** "Okunmadı say": son görülen an sıfırlanır, bir sonraki etkinliğe kadar rozet görünür. */
    fun markUnread(state: SessionReadState, keys: List<String>): SessionReadState {
        val clean = keys.filter { it.isNotBlank() }.distinct()
        if (clean.isEmpty()) return state
        val updated = state.seen.toMutableMap()
        clean.forEach { updated[it] = 0.0 }
        return state.copy(seen = updated)
    }

    internal fun prune(seen: Map<String, Double>): Map<String, Double> =
        if (seen.size <= MAX_ENTRIES) seen
        else seen.entries.sortedByDescending { it.value }.take(MAX_ENTRIES).associate { it.key to it.value }
}

/** Cihazdaki okuma kaydı. Hata yutulur: okunmamış bilgisi en iyi çaba. */
object SessionReadStore {
    private val json = Json { ignoreUnknownKeys = true; isLenient = true; encodeDefaults = true }
    private val _state = MutableStateFlow(SessionReadState())
    val state: StateFlow<SessionReadState> = _state.asStateFlow()

    @Volatile private var file: File? = null

    @Synchronized
    fun init(context: Context) {
        if (file != null) return
        val f = File(File(context.filesDir, "cache").apply { mkdirs() }, "session-read.json")
        file = f
        val loaded = runCatching {
            if (f.exists()) json.decodeFromString(SessionReadState.serializer(), f.readText()) else SessionReadState()
        }.getOrDefault(SessionReadState())
        val withBase = SessionReadLogic.withBaseline(loaded, nowSeconds())
        _state.value = withBase
        if (withBase != loaded) save(withBase)
    }

    @Synchronized
    fun markSeen(keys: List<String>, at: Double = nowSeconds()) {
        val next = SessionReadLogic.markSeen(_state.value, keys, at)
        if (next !== _state.value) {
            _state.value = next
            save(next)
        }
    }

    @Synchronized
    fun markUnread(keys: List<String>) {
        val next = SessionReadLogic.markUnread(_state.value, keys)
        _state.value = next
        save(next)
    }

    private fun save(s: SessionReadState) {
        val f = file ?: return
        runCatching {
            val tmp = File(f.parentFile, "${f.name}.tmp")
            tmp.writeText(json.encodeToString(SessionReadState.serializer(), s))
            if (!tmp.renameTo(f)) {
                f.writeText(tmp.readText())
                tmp.delete()
            }
        }.onFailure { DiagLog.w("read", "okuma kaydı yazılamadı") }
    }

    fun nowSeconds(): Double = System.currentTimeMillis() / 1000.0
}
