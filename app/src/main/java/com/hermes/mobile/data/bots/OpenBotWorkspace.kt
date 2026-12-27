package com.hermes.mobile.data.bots

import android.content.Context
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Grok Bots + Suparagent (Apache-2.0) + Nanobot (MIT) esinli 4 çekirdek yerel bot yeteneği:
 *
 * 1. **Ortak Çalışma Alanı (`files/phone-bots/workspace/`):** Tüm Open Botların ortak dosya yazıp
 *    okuyabildiği paylaşımlı klasör (Grok Bots shared filesystem deseni).
 * 2. **Konu Bazlı Hafıza (`files/phone-bots/memory/<botId>/topics/<konu>.md`):** `MEMORY.md` şişmeden
 *    uzun konu notlarını ayrı dosyalarda tutar (Suparagent `docs/MEMORY.md`).
 * 3. **Dream Hafıza Sıkıştırma (`consolidateMemory`):** Yinelenen/eski `MEMORY.md` kayıtlarını ayıklayıp
 *    `archive.md` içine taşır (Nanobot `dream.py`).
 * 4. **Botlar Arası Asenkron Gelen Kutusu (`files/phone-bots/inbox/<botId>.json`):** Bir bot başka bir
 *    bota asenkron devir/bulgu mesajı bırakır; hedef bot sonraki turunda okunmamış ekip mesajlarını görür.
 */
object OpenBotWorkspace {
    private val json = Json { ignoreUnknownKeys = true; isLenient = true; encodeDefaults = true }
    private const val MAX_FILE_CHARS = 64_000
    private const val MAX_WORKSPACE_FILES = 80
    private const val MAX_INBOX_MESSAGES = 40
    private const val DREAM_KEEP_RECENT = 30

    data class WorkspaceFileMeta(val path: String, val sizeBytes: Long, val updatedAt: Long)

    data class ConsolidationReport(val kept: Int, val archived: Int, val deduped: Int)

    @Serializable
    data class BotInboxMessage(
        val id: String,
        val fromBot: String,
        val toBotId: String,
        val subject: String,
        val body: String,
        val at: Long,
        val read: Boolean = false,
    )

    private fun workspaceRoot(baseDir: File): File = File(baseDir, "phone-bots/workspace")

    private fun topicsDir(baseDir: File, botId: String): File =
        File(File(File(baseDir, "phone-bots/memory"), safeId(botId)), "topics")

    private fun archiveFile(baseDir: File, botId: String): File =
        File(File(File(baseDir, "phone-bots/memory"), safeId(botId)), "archive.md")

    private fun inboxFile(baseDir: File, botId: String): File =
        File(File(baseDir, "phone-bots/inbox"), "${safeId(botId)}.json")

    private fun safeId(raw: String): String =
        raw.replace(Regex("[^A-Za-z0-9._-]"), "_").take(64).ifBlank { "default" }

    /** Yol kaçışını (`..`, mutlak yol, symlink) kesinlikle reddeder. */
    internal fun sanitizeRelativePath(rawPath: String): String? {
        val norm = rawPath.trim().replace('\\', '/').trimStart('/')
        if (norm.isBlank() || norm.length > 140) return null
        val segments = norm.split('/').filter { it.isNotBlank() }
        if (segments.isEmpty() || segments.size > 4) return null
        if (segments.any { it == "." || it == ".." || it.startsWith(".") }) return null
        val cleaned = segments.map { seg ->
            seg.replace(Regex("[^A-Za-z0-9._-]"), "_").take(60)
        }
        if (cleaned.any { it.isBlank() }) return null
        return cleaned.joinToString("/")
    }

    internal fun sanitizeTopicSlug(rawTopic: String): String =
        rawTopic.trim().lowercase(Locale.ROOT)
            .replace(Regex("[^a-z0-9_-]+"), "-")
            .trim('-', '_')
            .take(48)
            .ifBlank { "genel" }

    // ── 1. Ortak Çalışma Alanı (Shared Workspace Files) ─────────────────────

    fun writeFile(context: Context, relativePath: String, content: String, authorBot: String): WorkspaceFileMeta? =
        writeFile(context.filesDir, relativePath, content, authorBot)

    @Synchronized
    internal fun writeFile(baseDir: File, relativePath: String, content: String, authorBot: String): WorkspaceFileMeta? {
        val safePath = sanitizeRelativePath(relativePath) ?: return null
        val root = workspaceRoot(baseDir).apply { mkdirs() }
        val target = File(root, safePath)
        val canonicalRoot = root.canonicalFile
        val canonicalTarget = target.canonicalFile
        if (!canonicalTarget.path.startsWith(canonicalRoot.path + File.separator)) return null
        if (Files.isSymbolicLink(target.toPath())) return null

        val existingCount = listFiles(baseDir).size
        if (!target.exists() && existingCount >= MAX_WORKSPACE_FILES) return null

        target.parentFile?.mkdirs()
        val safeBody = OpenBotImporter.redactSecrets(content.trim()).take(MAX_FILE_CHARS)
        val stamp = SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.ROOT).format(Date())
        val payload = if (safePath.endsWith(".md", true) && !safeBody.startsWith("<!--")) {
            "<!-- yazar: ${authorBot.take(32)} · $stamp -->\n$safeBody\n"
        } else {
            "$safeBody\n"
        }
        writeAtomically(target, payload)
        return WorkspaceFileMeta(safePath, target.length(), target.lastModified())
    }

    fun readFile(context: Context, relativePath: String): String? = readFile(context.filesDir, relativePath)

    internal fun readFile(baseDir: File, relativePath: String): String? {
        val safePath = sanitizeRelativePath(relativePath) ?: return null
        val root = workspaceRoot(baseDir)
        val target = File(root, safePath)
        if (!target.isFile || Files.isSymbolicLink(target.toPath())) return null
        if (!target.canonicalFile.path.startsWith(root.canonicalFile.path + File.separator)) return null
        return runCatching {
            OpenBotImporter.redactSecrets(target.readText(Charsets.UTF_8)).take(MAX_FILE_CHARS)
        }.getOrNull()
    }

    fun listFiles(context: Context): List<WorkspaceFileMeta> = listFiles(context.filesDir)

    internal fun listFiles(baseDir: File): List<WorkspaceFileMeta> {
        val root = workspaceRoot(baseDir)
        if (!root.isDirectory) return emptyList()
        val rootPath = root.canonicalFile.path
        return root.walkTopDown()
            .maxDepth(5)
            .filter { it.isFile && !Files.isSymbolicLink(it.toPath()) && !it.name.startsWith(".") }
            .mapNotNull { f ->
                val rel = f.canonicalFile.path.removePrefix(rootPath).trimStart(File.separatorChar).replace(File.separatorChar, '/')
                if (rel.isBlank()) null else WorkspaceFileMeta(rel, f.length(), f.lastModified())
            }
            .sortedByDescending { it.updatedAt }
            .take(MAX_WORKSPACE_FILES)
            .toList()
    }

    // ── 2. Konu Bazlı Hafıza (memory/<botId>/topics/<topic>.md) ─────────────

    fun writeTopic(context: Context, botId: String, topic: String, content: String, append: Boolean = false): String =
        writeTopic(context.filesDir, botId, topic, content, append)

    @Synchronized
    internal fun writeTopic(baseDir: File, botId: String, topic: String, content: String, append: Boolean = false): String {
        val slug = sanitizeTopicSlug(topic)
        val dir = topicsDir(baseDir, botId).apply { mkdirs() }
        val file = File(dir, "$slug.md")
        val clean = OpenBotImporter.redactSecrets(content.trim()).take(24_000)
        val next = if (append && file.isFile) {
            (file.readText(Charsets.UTF_8).trimEnd() + "\n\n" + clean).take(32_000)
        } else {
            if (clean.startsWith("#")) clean else "# Konu: $slug\n\n$clean"
        }
        writeAtomically(file, "$next\n")
        return slug
    }

    fun readTopic(context: Context, botId: String, topic: String): String? = readTopic(context.filesDir, botId, topic)

    internal fun readTopic(baseDir: File, botId: String, topic: String): String? {
        val slug = sanitizeTopicSlug(topic)
        val file = File(topicsDir(baseDir, botId), "$slug.md")
        if (!file.isFile) return null
        return runCatching { OpenBotImporter.redactSecrets(file.readText(Charsets.UTF_8)).take(12_000) }.getOrNull()
    }

    fun listTopics(context: Context?, botId: String): List<String> =
        if (context == null) emptyList() else listTopics(context.filesDir, botId)

    internal fun listTopics(baseDir: File, botId: String): List<String> {
        val dir = topicsDir(baseDir, botId)
        if (!dir.isDirectory) return emptyList()
        return dir.listFiles { f -> f.isFile && f.name.endsWith(".md") }
            .orEmpty()
            .sortedByDescending { it.lastModified() }
            .take(30)
            .map { it.nameWithoutExtension }
    }

    // ── 3. Dream Hafıza Sıkıştırma (Nanobot dream.py + Suparagent archive.md) ──

    fun consolidateMemory(context: Context, botId: String): ConsolidationReport =
        consolidateMemory(context.filesDir, botId)

    @Synchronized
    internal fun consolidateMemory(baseDir: File, botId: String, keepRecent: Int = DREAM_KEEP_RECENT): ConsolidationReport {
        val entries = OpenBotMemoryStore.listEntries(baseDir, botId)
        if (entries.isEmpty()) return ConsolidationReport(0, 0, 0)

        val seenKeys = HashSet<String>()
        val unique = ArrayList<String>()
        var deduped = 0
        for (line in entries) {
            val core = line.substringAfter("] ", line)
                .lowercase(Locale.forLanguageTag("tr-TR"))
                .replace(Regex("[^a-z0-9çğıöşü]+"), " ")
                .trim()
            if (core.isBlank() || !seenKeys.add(core)) {
                deduped++
            } else {
                unique += line
            }
        }

        val kept = unique.take(keepRecent.coerceAtLeast(5))
        val toArchive = unique.drop(kept.size)

        if (toArchive.isNotEmpty()) {
            val arch = archiveFile(baseDir, botId)
            arch.parentFile?.mkdirs()
            val stamp = SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.ROOT).format(Date())
            val existingArch = if (arch.isFile) arch.readText(Charsets.UTF_8).trimEnd() + "\n\n" else "# Arşivlenmiş Hafıza\n\n"
            val added = buildString {
                append("## Arşiv · ").append(stamp).append('\n')
                toArchive.forEach { append("- ").append(it).append('\n') }
            }
            writeAtomically(arch, (existingArch + added).takeLast(64_000))
        }

        if (deduped > 0 || toArchive.isNotEmpty()) {
            OpenBotMemoryStore.replaceAllEntries(baseDir, botId, kept)
        }
        return ConsolidationReport(kept = kept.size, archived = toArchive.size, deduped = deduped)
    }

    // ── 4. Botlar Arası Asenkron Gelen Kutusu (Bot-to-Bot Async Inbox) ──────

    fun sendBotMessage(context: Context, fromBot: String, toBotId: String, subject: String, body: String): BotInboxMessage =
        sendBotMessage(context.filesDir, fromBot, toBotId, subject, body)

    @Synchronized
    internal fun sendBotMessage(
        baseDir: File,
        fromBot: String,
        toBotId: String,
        subject: String,
        body: String,
        now: Long = System.currentTimeMillis(),
    ): BotInboxMessage {
        val msg = BotInboxMessage(
            id = "msg-${now}-${(Math.random() * 9999).toInt()}",
            fromBot = fromBot.trim().take(32).ifBlank { "Bot" },
            toBotId = toBotId.trim(),
            subject = OpenBotImporter.redactSecrets(subject.trim()).take(80).ifBlank { "Ekip Mesajı" },
            body = OpenBotImporter.redactSecrets(body.trim()).take(1_600),
            at = now,
            read = false,
        )
        val list = (listInbox(baseDir, toBotId) + msg).takeLast(MAX_INBOX_MESSAGES)
        saveInbox(baseDir, toBotId, list)
        return msg
    }

    fun listInbox(context: Context?, botId: String): List<BotInboxMessage> =
        if (context == null) emptyList() else listInbox(context.filesDir, botId)

    internal fun listInbox(baseDir: File, botId: String): List<BotInboxMessage> {
        val f = inboxFile(baseDir, botId)
        if (!f.isFile) return emptyList()
        return runCatching {
            json.decodeFromString(ListSerializer(BotInboxMessage.serializer()), f.readText(Charsets.UTF_8))
        }.getOrDefault(emptyList())
    }

    @Synchronized
    internal fun markInboxRead(baseDir: File, botId: String) {
        val current = listInbox(baseDir, botId)
        if (current.none { !it.read }) return
        saveInbox(baseDir, botId, current.map { it.copy(read = true) })
    }

    /** Bot çalışırken okunmamış ekip mesajları varsa sistem bağlamına kısa özet enjekte eder. */
    fun unreadInboxPromptBlock(context: Context?, botId: String): String {
        if (context == null) return ""
        return unreadInboxPromptBlock(context.filesDir, botId)
    }

    internal fun unreadInboxPromptBlock(baseDir: File, botId: String): String {
        val unread = listInbox(baseDir, botId).filter { !it.read }.takeLast(5)
        if (unread.isEmpty()) return ""
        return buildString {
            append("## Ekip Gelen Kutusu (Okunmamış Bot Mesajları)\n")
            unread.forEach { m ->
                append("- **").append(m.fromBot).append("** [").append(m.subject).append("]: ")
                    .append(m.body.replace(Regex("\\s+"), " ").take(260)).append('\n')
            }
        }.trim()
    }

    private fun saveInbox(baseDir: File, botId: String, items: List<BotInboxMessage>) {
        val f = inboxFile(baseDir, botId)
        f.parentFile?.mkdirs()
        writeAtomically(f, json.encodeToString(ListSerializer(BotInboxMessage.serializer()), items))
    }

    private fun writeAtomically(f: File, body: String) {
        f.parentFile?.mkdirs()
        val tmp = File.createTempFile(".ws-", ".tmp", f.parentFile)
        try {
            tmp.writeText(body, Charsets.UTF_8)
            try {
                Files.move(tmp.toPath(), f.toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
            } catch (_: Exception) {
                Files.move(tmp.toPath(), f.toPath(), StandardCopyOption.REPLACE_EXISTING)
            }
        } finally {
            tmp.delete()
        }
    }
}
