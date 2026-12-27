package com.hermes.mobile.data.bots

import android.content.Context
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.nio.file.Files
import java.nio.file.StandardCopyOption

/**
 * OpenBot / OpenClaw `MEMORY.md` ve `briefs/` deseninde şeffaf, okunabilir yerel bot hafızası.
 *
 * Her botun kendi `files/phone-bots/memory/<botId>/MEMORY.md` dosyası ve `files/phone-bots/briefs/<botId>/`
 * rapor klasörü bulunur. Hafıza satırları bot tarafından `memory_save` ile kaydedilir, kullanıcı
 * tarafından profil ekranında doğrudan görüntülenip düzenlenebilir.
 */
object OpenBotMemoryStore {
    private const val MAX_ITEMS = 100
    private const val MAX_LINE_CHARS = 280
    private const val PROMPT_BUDGET_CHARS = 1_800

    data class BriefMeta(val fileName: String, val title: String, val updatedAt: Long, val file: File)

    private fun safeId(raw: String): String =
        raw.replace(Regex("[^A-Za-z0-9._-]"), "_").take(64).ifBlank { "default" }

    internal fun memoryFile(baseDir: File, botId: String): File =
        File(File(File(baseDir, "phone-bots/memory"), safeId(botId)), "MEMORY.md")

    internal fun briefsDir(baseDir: File, botId: String): File =
        File(File(baseDir, "phone-bots/briefs"), safeId(botId))

    fun listEntries(context: Context, botId: String): List<String> = listEntries(context.filesDir, botId)

    internal fun listEntries(baseDir: File, botId: String): List<String> {
        val f = memoryFile(baseDir, botId)
        if (!f.isFile) return emptyList()
        return runCatching {
            f.readLines(Charsets.UTF_8)
                .map { it.trim() }
                .filter { it.startsWith("- ") }
                .map { it.removePrefix("- ").trim() }
                .filter { it.isNotBlank() }
        }.getOrDefault(emptyList())
    }

    fun addEntry(context: Context, botId: String, fact: String, tag: String = ""): Boolean =
        addEntry(context.filesDir, botId, fact, tag)

    @Synchronized
    internal fun addEntry(baseDir: File, botId: String, fact: String, tag: String = ""): Boolean {
        val clean = fact.replace(Regex("\\s+"), " ").trim().take(MAX_LINE_CHARS)
        if (clean.isBlank()) return false
        val stamp = SimpleDateFormat("yyyy-MM-dd", Locale.ROOT).format(Date())
        val prefix = if (tag.isNotBlank()) "[$stamp · ${tag.trim().take(24)}] " else "[$stamp] "
        val existing = listEntries(baseDir, botId).toMutableList()
        val normNew = clean.lowercase(Locale.forLanguageTag("tr-TR"))
        // Aynı gerçeğin yinelenmesini önle (tarih etiketi dışında metni karşılaştır).
        existing.removeAll { entry ->
            entry.substringAfter("] ", entry).trim().lowercase(Locale.forLanguageTag("tr-TR")) == normNew
        }
        existing.add(0, prefix + clean)
        writeEntries(baseDir, botId, existing.take(MAX_ITEMS))
        return true
    }

    fun deleteMatching(context: Context, botId: String, query: String): Int =
        deleteMatching(context.filesDir, botId, query)

    @Synchronized
    internal fun deleteMatching(baseDir: File, botId: String, query: String): Int {
        val needle = query.trim().lowercase(Locale.forLanguageTag("tr-TR"))
        if (needle.isBlank()) return 0
        val existing = listEntries(baseDir, botId)
        val kept = existing.filterNot { it.lowercase(Locale.forLanguageTag("tr-TR")).contains(needle) }
        val removed = existing.size - kept.size
        if (removed > 0) writeEntries(baseDir, botId, kept)
        return removed
    }

    fun clear(context: Context, botId: String) = clear(context.filesDir, botId)

    @Synchronized
    internal fun clear(baseDir: File, botId: String) {
        runCatching { memoryFile(baseDir, botId).delete() }
    }

    fun search(context: Context, botId: String, query: String): List<String> =
        search(context.filesDir, botId, query)

    internal fun search(baseDir: File, botId: String, query: String): List<String> {
        val tokens = query.lowercase(Locale.forLanguageTag("tr-TR"))
            .split(Regex("\\s+"))
            .filter { it.length >= 2 }
        val all = listEntries(baseDir, botId)
        if (tokens.isEmpty()) return all.take(12)
        return all.map { line ->
            val low = line.lowercase(Locale.forLanguageTag("tr-TR"))
            val score = tokens.count { it in low }
            line to score
        }.filter { it.second > 0 }
            .sortedByDescending { it.second }
            .take(12)
            .map { it.first }
    }

    /** Sistem yönergesine otomatik enjekte edilecek kısa ve temiz `MEMORY.md` özeti. */
    fun promptBlock(context: Context?, botId: String): String {
        if (context == null) return ""
        return promptBlock(context.filesDir, botId)
    }

    internal fun promptBlock(baseDir: File, botId: String): String {
        val entries = listEntries(baseDir, botId)
        if (entries.isEmpty()) return ""
        val sb = StringBuilder()
        for (line in entries) {
            val row = "- $line\n"
            if (sb.length + row.length > PROMPT_BUDGET_CHARS) break
            sb.append(row)
        }
        return sb.toString().trim()
    }

    private fun writeEntries(baseDir: File, botId: String, entries: List<String>) {
        val f = memoryFile(baseDir, botId)
        f.parentFile?.mkdirs()
        val body = buildString {
            append("# Bot Hafızası (MEMORY.md)\n\n")
            entries.forEach { append("- ").append(it).append('\n') }
        }
        writeAtomically(f, body)
    }

    @Synchronized
    internal fun replaceAllEntries(baseDir: File, botId: String, entries: List<String>) {
        writeEntries(baseDir, botId, entries.take(MAX_ITEMS))
    }

    private fun writeAtomically(f: File, body: String) {
        val tmp = File.createTempFile(".bot-", ".tmp", f.parentFile)
        try {
            tmp.writeText(body, Charsets.UTF_8)
            try {
                Files.move(tmp.toPath(), f.toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
            } catch (_: java.nio.file.AtomicMoveNotSupportedException) {
                Files.move(tmp.toPath(), f.toPath(), StandardCopyOption.REPLACE_EXISTING)
            }
        } finally {
            tmp.delete()
        }
    }

    // ── Kalıcı Araştırma Raporları / Briefs ──────────────────────────────────

    fun saveBrief(context: Context, botId: String, title: String, markdown: String): BriefMeta =
        saveBrief(context.filesDir, botId, title, markdown)

    @Synchronized
    internal fun saveBrief(baseDir: File, botId: String, title: String, markdown: String): BriefMeta {
        val dir = briefsDir(baseDir, botId).apply { mkdirs() }
        val slug = title.lowercase(Locale.ROOT)
            .replace(Regex("[^a-z0-9]+"), "-")
            .trim('-')
            .take(40)
            .ifBlank { "rapor" }
        val stamp = SimpleDateFormat("yyyyMMdd-HHmm", Locale.ROOT).format(Date())
        var file = File(dir, "$stamp-$slug.md")
        var suffix = 2
        while (file.exists()) file = File(dir, "$stamp-$slug-${suffix++}.md")
        val content = buildString {
            if (!markdown.trimStart().startsWith("#")) {
                append("# ").append(title.trim().ifBlank { "Araştırma Raporu" }).append("\n\n")
            }
            append(markdown.trim()).append('\n')
        }
        writeAtomically(file, content)
        return BriefMeta(file.name, title.trim().ifBlank { file.name }, file.lastModified(), file)
    }

    fun listBriefs(context: Context, botId: String): List<BriefMeta> = listBriefs(context.filesDir, botId)

    internal fun listBriefs(baseDir: File, botId: String): List<BriefMeta> {
        val dir = briefsDir(baseDir, botId)
        if (!dir.isDirectory) return emptyList()
        return dir.listFiles { f -> f.isFile && f.name.endsWith(".md") }
            .orEmpty()
            .sortedByDescending { it.lastModified() }
            .take(20)
            .map { f ->
                val firstLine = runCatching {
                    f.bufferedReader(Charsets.UTF_8).use { it.readLine() }
                }.getOrNull().orEmpty().removePrefix("#").trim()
                BriefMeta(f.name, firstLine.ifBlank { f.nameWithoutExtension }, f.lastModified(), f)
            }
    }
}
