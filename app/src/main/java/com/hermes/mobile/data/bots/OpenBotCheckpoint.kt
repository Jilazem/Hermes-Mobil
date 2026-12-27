package com.hermes.mobile.data.bots

import android.content.Context
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption

/**
 * Uzun süren Derin Dalış görevleri için dosya tabanlı kontrol noktası (checkpoint / resume).
 *
 * Ağ kopması, süreç ölümü veya kullanıcı durdurması sonrası "Yeniden yanıtla" dendiğinde
 * son 30 dakika içindeki tamamlanmış araç adımlarını geri yükler; baştan tüm aramaları tekrarlamaz.
 */
internal object OpenBotCheckpoint {
    private const val MAX_AGE_MS = 30 * 60_000L
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }

    @Serializable
    data class State(
        val conversationId: String,
        val botId: String,
        val task: String,
        val updatedAt: Long,
        val findings: List<String> = emptyList(),
    )

    private fun safeId(id: String) = id.replace(Regex("[^A-Za-z0-9._-]"), "_").take(64).ifBlank { "default" }

    internal fun file(baseDir: File, conversationId: String): File =
        File(File(baseDir, "phone-bots/checkpoints"), "${safeId(conversationId)}.json")

    fun save(context: Context?, state: State) {
        if (context == null) return
        save(context.filesDir, state)
    }

    internal fun save(baseDir: File, state: State) {
        runCatching {
            val f = file(baseDir, state.conversationId)
            f.parentFile?.mkdirs()
            val trimmed = state.copy(findings = state.findings.takeLast(12).map { it.take(450) })
            val tmp = File(f.parentFile, "${f.name}.${Thread.currentThread().id}.tmp")
            try {
                tmp.writeText(json.encodeToString(trimmed), Charsets.UTF_8)
                try {
                    Files.move(tmp.toPath(), f.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
                } catch (_: java.nio.file.AtomicMoveNotSupportedException) {
                    Files.move(tmp.toPath(), f.toPath(), StandardCopyOption.REPLACE_EXISTING)
                }
            } finally {
                tmp.delete()
            }
        }
    }

    fun loadFresh(context: Context?, conversationId: String, botId: String, task: String, now: Long = System.currentTimeMillis()): State? {
        if (context == null) return null
        return loadFresh(context.filesDir, conversationId, botId, task, now)
    }

    internal fun loadFresh(baseDir: File, conversationId: String, botId: String, task: String, now: Long = System.currentTimeMillis()): State? {
        val f = file(baseDir, conversationId)
        if (!f.isFile) return null
        val parsed = runCatching { json.decodeFromString<State>(f.readText(Charsets.UTF_8)) }.getOrNull()
        if (parsed == null) {
            clear(baseDir, conversationId)
            return null
        }
        if (parsed.conversationId.isBlank() || parsed.botId.isBlank() || parsed.task.isBlank() ||
            parsed.updatedAt <= 0 || parsed.findings.isEmpty() || parsed.findings.any { it.isBlank() }) {
            clear(baseDir, conversationId)
            return null
        }
        val age = now - parsed.updatedAt
        if (age < 0) return null
        if (age > MAX_AGE_MS) {
            clear(baseDir, conversationId)
            return null
        }
        val normalizedTask = task.trim().replace(Regex("\\s+"), " ")
        val savedTask = parsed.task.trim().replace(Regex("\\s+"), " ")
        val valid = parsed.conversationId == conversationId && parsed.botId == botId &&
            normalizedTask.isNotEmpty() && savedTask.isNotEmpty() &&
            savedTask.equals(normalizedTask, ignoreCase = true) && parsed.findings.isNotEmpty()
        return if (valid) parsed else null
    }

    fun clear(context: Context?, conversationId: String) {
        if (context == null) return
        clear(context.filesDir, conversationId)
    }

    internal fun clear(baseDir: File, conversationId: String) {
        runCatching { file(baseDir, conversationId).delete() }
    }

    fun formatResumeBlock(state: State): String = buildString {
        append("[YARIDA KALAN ÖNCEKİ ARAŞTIRMA KONTROL NOKTASI — Bunları baştan tekrarlamadan kaldığın yerden sürdür]\n")
        state.findings.forEachIndexed { idx, f ->
            append("${idx + 1}. ").append(f).append('\n')
        }
    }.trim()
}
