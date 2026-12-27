package com.hermes.mobile.data.bots

import android.content.Context
import com.hermes.mobile.data.DiagLog
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.io.File
import java.nio.file.Files
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.ln

/**
 * 🧠 Telefon Botları & CEO İçin Bağımsız 2. Beyin Kasası (`files/phone-bots/beyin/`).
 *
 * `avenoxai/avenoxbeyin` (MIT, v3.40.0) ilkelerinden uyarlanmıştır:
 * 1. **Gerçek Markdown + Obsidian Uyumlu Klasörler:** Her bilgi, karar, proje veya yakalanan kaynak
 *    düz UTF-8 `.md` dosyası + YAML frontmatter + `[[wikilink]]` bağlantılarıyla saklanır.
 * 2. **Disiplinli Hafıza:** Sohbet geçmişini otomatik çöpe dökmez; yalnız kalıcı olması istenen
 *    kararlar, projeler, kişiler ve doğrulanmış notlar kasaya yazılır.
 * 3. **Yalnız Emin Olduğunda Konuşur (Confidence-Gated Search):** Türkçe harf normalizasyonu,
 *    BM25 benzeri terim ağırlığı ve kesin esas/dosya numarası (`2025/733`, `2026/671`) eşleşmesiyle
 *    yüksek güvenli notları **kaynak dosya adıyla** döndürür; düşük güvenli gürültüyü bağlama basmaz.
 * 4. **Gizlilik Kalkanı:** `visibility: private` veya özel klasörlerdeki notlar otomatik aramaya girmez.
 */
object BotSecondBrain {
    const val FOLDER_INBOX = "000-Inbox"
    const val FOLDER_COMMAND = "100-Command-Center"
    const val FOLDER_PROJECTS = "300-Projects"
    const val FOLDER_KNOWLEDGE = "500-Knowledge"
    const val FOLDER_DAILY = "daily"
    const val FOLDER_ARCHIVE = "900-Archive"

    val FOLDERS: List<Pair<String, String>> = listOf(
        FOLDER_INBOX to "📥 Gelen Kutusu (Yakala)",
        FOLDER_COMMAND to "🎯 Kararlar & Komuta",
        FOLDER_PROJECTS to "🏰 Projeler & Dosyalar",
        FOLDER_KNOWLEDGE to "🧠 Kalıcı Bilgi",
        FOLDER_DAILY to "📅 Günlük",
        FOLDER_ARCHIVE to "📦 Arşiv",
    )

    private val PRIVATE_FOLDERS = setOf("özel", "ozel", "müşteriler", "musteriler", "finans", "private")
    private val WIKILINK_RX = Regex("""\[\[([^\]|#]+)(?:#[^\]|]+)?(?:\|[^\]]+)?\]\]""")
    private val CASE_NO_RX = Regex("""\b\d{4}/\d{1,6}\b""")
    private val STOP_WORDS = setOf(
        "ve", "veya", "ile", "icin", "için", "bir", "bu", "su", "şu", "o", "da", "de", "mi", "mu", "mı", "mü",
        "ne", "nedir", "nasil", "nasıl", "kadar", "kim", "nerede", "hangi", "var", "yok", "gibi", "ama", "fakat",
        "the", "and", "for", "with", "that", "this", "from", "what", "how", "who",
    )

    data class BrainNote(
        val relativePath: String,
        val folder: String,
        val slug: String,
        val title: String,
        val body: String,
        val tags: List<String> = emptyList(),
        val links: List<String> = emptyList(),
        val visibility: String = "normal", // normal | private
        val author: String = "",
        val updatedAt: Long = 0L,
    )

    data class SearchHit(
        val note: BrainNote,
        val confidence: Double, // 0.0 .. 1.0
        val snippet: String,
        val matchedTerms: List<String>,
    )

    data class DoctorReport(
        val totalNotes: Int,
        val inboxCount: Int,
        val privateCount: Int,
        val totalLinks: Int,
        val brokenLinks: List<String>,
        val folderCounts: Map<String, Int>,
        val healthy: Boolean,
    )

    private val _notes = MutableStateFlow<List<BrainNote>>(emptyList())
    val notes: StateFlow<List<BrainNote>> = _notes.asStateFlow()

    @Volatile private var rootDir: File? = null

    @Synchronized
    fun init(context: Context) {
        initDir(File((context.applicationContext ?: context).filesDir, "phone-bots/beyin"))
    }

    @Synchronized
    internal fun initDir(dir: File) {
        if (rootDir == dir) return
        rootDir = dir.apply {
            mkdirs()
            FOLDERS.forEach { (f, _) -> File(this, f).mkdirs() }
        }
        reload()
    }

    @Synchronized
    fun reload() {
        val root = rootDir ?: return
        val out = ArrayList<BrainNote>()
        val rootCanonical = root.canonicalFile.path
        root.walkTopDown()
            .maxDepth(4)
            .filter { it.isFile && it.extension.equals("md", true) && !it.name.startsWith(".") && !Files.isSymbolicLink(it.toPath()) }
            .forEach { file ->
                val rel = file.canonicalFile.path.removePrefix(rootCanonical).trimStart(File.separatorChar).replace(File.separatorChar, '/')
                val parsed = runCatching { parseMarkdown(rel, file.readText(Charsets.UTF_8), file.lastModified()) }.getOrNull()
                if (parsed != null) out += parsed
            }
        _notes.value = out.sortedByDescending { it.updatedAt }
    }

    fun normalizeFolder(raw: String?): String {
        val low = foldTr(raw.orEmpty())
        return when {
            low.isBlank() -> FOLDER_INBOX
            "inbox" in low || "gelen" in low || "yakala" in low || low == "000" -> FOLDER_INBOX
            "command" in low || "karar" in low || "komuta" in low || low == "100" -> FOLDER_COMMAND
            "project" in low || "proje" in low || "dosya" in low || "dava" in low || low == "300" -> FOLDER_PROJECTS
            "know" in low || "bilgi" in low || "kural" in low || "kisi" in low || low == "500" -> FOLDER_KNOWLEDGE
            "daily" in low || "gunluk" in low || "bugun" in low -> FOLDER_DAILY
            "arch" in low || "arsiv" in low || low == "900" -> FOLDER_ARCHIVE
            else -> FOLDER_KNOWLEDGE
        }
    }

    @Synchronized
    fun saveNote(
        title: String,
        content: String,
        folder: String = FOLDER_KNOWLEDGE,
        tags: List<String> = emptyList(),
        links: List<String> = emptyList(),
        visibility: String = "normal",
        author: String = "CEO",
        append: Boolean = false,
        now: Long = System.currentTimeMillis(),
    ): BrainNote? {
        val root = rootDir ?: return null
        val cleanTitle = OpenBotImporter.redactSecrets(title.trim()).take(110)
        val cleanBody = OpenBotImporter.redactSecrets(content.trim()).take(32_000)
        if (cleanTitle.isBlank() || cleanBody.isBlank()) return null

        val targetFolder = normalizeFolder(folder)
        val slug = slugify(cleanTitle)
        val folderDir = File(root, targetFolder).apply { mkdirs() }
        val file = File(folderDir, "$slug.md")
        val canonicalRoot = root.canonicalFile.path
        if (!file.canonicalFile.path.startsWith(canonicalRoot + File.separator)) return null

        val existing = if (append && file.isFile) {
            runCatching { parseMarkdown("$targetFolder/$slug.md", file.readText(Charsets.UTF_8), file.lastModified()) }.getOrNull()
        } else null

        val mergedTags = ((existing?.tags.orEmpty()) + tags)
            .map { foldTr(it).replace(Regex("[^a-z0-9_-]"), "") }
            .filter { it.isNotBlank() }
            .distinct()
            .take(12)
        val mergedLinks = ((existing?.links.orEmpty()) + links + extractWikilinks(cleanBody))
            .map { it.trim().take(80) }
            .filter { it.isNotBlank() }
            .distinct()
            .take(20)
        val finalVisibility = if (visibility.equals("private", true)) "private" else (existing?.visibility ?: "normal")
        val stamp = SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.ROOT).format(Date(now))
        val mergedBody = if (existing != null) {
            (existing.body.trimEnd() + "\n\n---\n_" + stamp + " · " + author.take(32) + "_\n" + cleanBody).take(48_000)
        } else {
            cleanBody
        }

        val md = buildString {
            append("---\n")
            append("title: \"").append(cleanTitle.replace("\"", "'")).append("\"\n")
            append("folder: ").append(targetFolder).append('\n')
            append("updated: \"").append(stamp).append("\"\n")
            if (author.isNotBlank()) append("author: \"").append(author.take(32).replace("\"", "'")).append("\"\n")
            if (mergedTags.isNotEmpty()) append("tags: [").append(mergedTags.joinToString(", ")).append("]\n")
            if (finalVisibility != "normal") append("visibility: ").append(finalVisibility).append('\n')
            append("---\n\n")
            append("# ").append(cleanTitle).append("\n\n")
            append(mergedBody).append('\n')
            val inlineLinks = extractWikilinks(mergedBody).map { foldTr(it) }.toSet()
            val extraLinks = mergedLinks.filter { foldTr(it) !in inlineLinks }
            if (extraLinks.isNotEmpty()) {
                append("\n## Bağlantılar\n")
                extraLinks.forEach { append("- [[").append(it).append("]]\n") }
            }
        }
        writeAtomically(file, md)
        reload()
        return _notes.value.firstOrNull { it.relativePath == "$targetFolder/$slug.md" }
    }

    @Synchronized
    fun archiveNote(relativePath: String): Boolean {
        val root = rootDir ?: return false
        val safeRel = relativePath.trim().replace('\\', '/').trimStart('/')
        if (safeRel.isBlank() || ".." in safeRel) return false
        val src = File(root, safeRel)
        if (!src.isFile || !src.canonicalFile.path.startsWith(root.canonicalFile.path + File.separator)) return false
        val dstDir = File(root, FOLDER_ARCHIVE).apply { mkdirs() }
        val dst = File(dstDir, src.name)
        val ok = runCatching {
            if (src.canonicalFile == dst.canonicalFile) src.delete()
            else {
                dst.writeText(src.readText(Charsets.UTF_8), Charsets.UTF_8)
                src.delete()
            }
        }.getOrDefault(false)
        if (ok) reload()
        return ok
    }

    /**
     * AvenoxBeyin v3.40.0 güven eşikli arama:
     * - `visibility: private` ve özel klasörleri aramaya almaz.
     * - Esas/dosya numaralarını (`2025/733` vb.) kesin eşleşme olarak yüksek puanlar.
     * - Türkçe harf duyarsız terim + başlık + etiket + gövde BM25 skorlaması yapar.
     * - Yalnız `confidence >= minConfidence` olan notları döndürür ("yalnız emin olduğunda konuşur").
     */
    fun search(
        query: String,
        folderFilter: String = "",
        limit: Int = 5,
        minConfidence: Double = 0.30,
        includeArchive: Boolean = false,
    ): List<SearchHit> {
        val rawQ = query.trim()
        if (rawQ.isBlank()) return emptyList()

        val normFolder = if (folderFilter.isNotBlank()) normalizeFolder(folderFilter) else ""
        val pool = _notes.value.filter { n ->
            if (n.visibility.equals("private", true)) return@filter false
            if (foldTr(n.folder) in PRIVATE_FOLDERS) return@filter false
            if (!includeArchive && n.folder == FOLDER_ARCHIVE && normFolder != FOLDER_ARCHIVE) return@filter false
            if (normFolder.isNotBlank() && n.folder != normFolder) return@filter false
            true
        }
        if (pool.isEmpty()) return emptyList()

        val exactCases = CASE_NO_RX.findAll(rawQ).map { it.value }.toSet()
        val terms = tokenize(rawQ)
        if (terms.isEmpty() && exactCases.isEmpty()) return emptyList()

        val docCount = pool.size.coerceAtLeast(1)
        val df = HashMap<String, Int>()
        val foldedDocs = pool.map { n ->
            val fTitle = foldTr(n.title)
            val fTags = n.tags.joinToString(" ") { foldTr(it) }
            val fBody = foldTr(n.body)
            val combined = "$fTitle $fTags $fBody"
            val docTokens = tokenize(combined).toSet()
            docTokens.forEach { t -> df[t] = (df[t] ?: 0) + 1 }
            Triple(n, Triple(fTitle, fTags, fBody), combined)
        }

        val hits = ArrayList<SearchHit>()
        for ((note, parts, combined) in foldedDocs) {
            val (fTitle, fTags, fBody) = parts
            var score = 0.0
            var maxPossible = 0.0
            val matched = ArrayList<String>()

            for (cno in exactCases) {
                maxPossible += 4.0
                if (cno in note.title || cno in note.body || cno in note.relativePath) {
                    score += 4.0
                    matched += cno
                }
            }

            for (term in terms) {
                val idf = ln(1.0 + (docCount.toDouble() / ((df[term] ?: 0) + 0.5))).coerceIn(0.6, 3.0)
                maxPossible += idf * 2.2
                val inTitle = term in fTitle
                val inTags = term in fTags
                val inBody = term in fBody
                if (inTitle || inTags || inBody) {
                    matched += term
                    score += when {
                        inTitle -> idf * 2.2
                        inTags -> idf * 1.8
                        else -> idf * 1.15
                    }
                } else if (term.length >= 4 && combined.contains(term.take(term.length - 1))) {
                    // Basit Türkçe ek toleransı (ör. "kiram" -> "kira", "raporu" -> "rapor")
                    matched += term
                    score += idf * 0.75
                }
            }

            if (matched.isEmpty() || maxPossible <= 0.0) continue
            val coverage = matched.size.toDouble() / (terms.size + exactCases.size).coerceAtLeast(1)
            val rawRatio = (score / maxPossible).coerceIn(0.0, 1.0)
            val confidence = (rawRatio * 0.65 + coverage * 0.35).coerceIn(0.0, 1.0)
            if (confidence >= minConfidence) {
                hits += SearchHit(
                    note = note,
                    confidence = kotlin.math.round(confidence * 100.0) / 100.0,
                    snippet = extractSnippet(note.body, matched),
                    matchedTerms = matched.distinct(),
                )
            }
        }
        return hits.sortedWith(compareByDescending<SearchHit> { it.confidence }.thenByDescending { it.note.updatedAt }).take(limit)
    }

    /** AvenoxBeyin `bugün` özeti: bugün dokunulan notlar, gelen kutusu, açık döngüler ve görev panosu. */
    fun todayRecap(now: Long = System.currentTimeMillis()): String {
        val dayStart = now - 24L * 3_600_000L
        val all = _notes.value
        val recent = all.filter { it.updatedAt >= dayStart && !it.visibility.equals("private", true) }
        val inbox = all.filter { it.folder == FOLDER_INBOX && !it.visibility.equals("private", true) }
        val openLoops = CeoBrainStore.brain.value.activeLoops
        val openTasks = BotTaskStore.tasks.value.filter { it.status != BotTask.STATUS_DONE }

        return buildString {
            append("## 📅 2. Beyin — Bugün Özeti (${all.size} toplam not)\n")
            append("\n### Son 24 Saatte İşlenen Notlar (${recent.size})\n")
            if (recent.isEmpty()) append("- Son 24 saatte kaydedilen not yok.\n")
            else recent.take(10).forEach { n ->
                append("- **").append(n.title).append("** (`").append(n.relativePath).append("`)\n")
            }
            append("\n### 📥 Gelen Kutusu / Yakalananlar (${inbox.size})\n")
            if (inbox.isEmpty()) append("- Gelen kutusu temiz.\n")
            else inbox.take(10).forEach { n ->
                append("- **").append(n.title).append("** (`").append(n.relativePath).append("`) — ")
                    .append(n.body.replace(Regex("\\s+"), " ").take(110)).append('\n')
            }
            if (openLoops.isNotEmpty()) {
                append("\n### 🎯 CEO Açık Döngüleri (${openLoops.size})\n")
                openLoops.take(8).forEach { l -> append("- [").append(l.urgency).append("] ").append(l.title).append('\n') }
            }
            if (openTasks.isNotEmpty()) {
                append("\n### 📋 Açık Bot Görevleri (${openTasks.size})\n")
                openTasks.take(8).forEach { t -> append("- [").append(BotTask.statusLabel(t.status)).append("] ").append(t.title).append('\n') }
            }
        }.trim()
    }

    /** AvenoxBeyin `doktor` kasa sağlık denetimi. */
    fun doctor(): DoctorReport {
        val all = _notes.value
        val byFolder = all.groupingBy { it.folder }.eachCount()
        val knownTargets = HashSet<String>()
        all.forEach { n ->
            knownTargets += foldTr(n.title)
            knownTargets += foldTr(n.slug)
            knownTargets += foldTr(n.relativePath.removeSuffix(".md"))
        }
        val broken = ArrayList<String>()
        var linkCount = 0
        all.forEach { n ->
            n.links.forEach { target ->
                linkCount++
                val norm = foldTr(target.removeSuffix(".md"))
                if (norm !in knownTargets) broken += "${n.relativePath} → [[$target]]"
            }
        }
        val inboxCount = byFolder[FOLDER_INBOX] ?: 0
        val privCount = all.count { it.visibility.equals("private", true) }
        return DoctorReport(
            totalNotes = all.size,
            inboxCount = inboxCount,
            privateCount = privCount,
            totalLinks = linkCount,
            brokenLinks = broken.take(15),
            folderCounts = byFolder,
            healthy = broken.isEmpty() && inboxCount <= 25,
        )
    }

    /** Bot Harness Pre-Turn Grounding: yalnız yüksek güvenli (≥%35) notlar varsa bağlama enjekte eder. */
    fun groundingBlockFor(query: String, limit: Int = 3): String {
        val hits = search(query, limit = limit, minConfidence = 0.35)
        if (hits.isEmpty()) return ""
        return buildString {
            append("## 🧠 2. Beyin İlgili Notlar (Yalnız Yüksek Güvenli Eşleşmeler)\n")
            hits.forEach { h ->
                val pct = (h.confidence * 100).toInt()
                append("- **").append(h.note.title).append("** (`").append(h.note.relativePath)
                    .append("` · güven %").append(pct).append("): ").append(h.snippet).append('\n')
            }
            append("Not: Bu notları kullanırken kaynak dosya adını parantez içinde belirt; uydurma bilgi ekleme.")
        }.trim()
    }

    internal fun parseMarkdown(relativePath: String, raw: String, updatedAt: Long): BrainNote {
        val folder = relativePath.substringBefore('/', FOLDER_KNOWLEDGE)
        val slug = relativePath.substringAfterLast('/').removeSuffix(".md")
        var title = slug.replace('-', ' ').replaceFirstChar { it.uppercaseChar() }
        val tags = ArrayList<String>()
        var visibility = "normal"
        var author = ""
        var body = raw

        if (raw.startsWith("---\n") || raw.startsWith("---\r\n")) {
            val endIdx = raw.indexOf("\n---", 4)
            if (endIdx > 0) {
                val fm = raw.substring(4, endIdx)
                body = raw.substring(endIdx + 4).trimStart('\r', '\n')
                fm.lines().forEach { line ->
                    val k = line.substringBefore(':').trim().lowercase(Locale.ROOT)
                    val v = line.substringAfter(':', "").trim().trim('"', '\'')
                    when (k) {
                        "title" -> if (v.isNotBlank()) title = v
                        "visibility" -> if (v.isNotBlank()) visibility = v.lowercase(Locale.ROOT)
                        "author" -> author = v
                        "tags" -> v.trim('[', ']').split(',').map { it.trim().trim('"', '\'') }.filter { it.isNotBlank() }.forEach(tags::add)
                    }
                }
            }
        }
        // Başlık satırını gövdeden ayır (varsa)
        val firstLine = body.lineSequence().firstOrNull()?.trim().orEmpty()
        if (firstLine.startsWith("# ")) {
            if (title.equals(slug.replace('-', ' '), true)) title = firstLine.removePrefix("# ").trim()
            body = body.substringAfter('\n', "").trimStart()
        }
        val links = extractWikilinks(body)
        return BrainNote(
            relativePath = relativePath,
            folder = folder,
            slug = slug,
            title = title,
            body = body.trim(),
            tags = tags.distinct(),
            links = links,
            visibility = visibility,
            author = author,
            updatedAt = updatedAt,
        )
    }

    internal fun extractWikilinks(text: String): List<String> =
        WIKILINK_RX.findAll(text).map { it.groupValues[1].trim() }.filter { it.isNotBlank() }.distinct().toList()

    internal fun foldTr(s: String): String = s.lowercase(Locale.forLanguageTag("tr"))
        .replace('ç', 'c').replace('ğ', 'g').replace('ı', 'i').replace('İ', 'i')
        .replace('ö', 'o').replace('ş', 's').replace('ü', 'u')
        .trim()

    private fun tokenize(text: String): List<String> =
        foldTr(text).split(Regex("[^a-z0-9/]+"))
            .map { it.trim('/') }
            .filter { it.length >= 2 && it !in STOP_WORDS }
            .distinct()

    private fun slugify(title: String): String =
        foldTr(title).replace(Regex("[^a-z0-9]+"), "-").trim('-').take(56).ifBlank { "not-${System.currentTimeMillis()}" }

    private fun extractSnippet(body: String, matchedTerms: List<String>): String {
        val clean = body.replace(Regex("\\s+"), " ").trim()
        if (clean.length <= 220) return clean
        val folded = foldTr(clean)
        val pos = matchedTerms.mapNotNull { t -> folded.indexOf(foldTr(t)).takeIf { it >= 0 } }.minOrNull() ?: 0
        val start = (pos - 60).coerceAtLeast(0)
        val end = (start + 220).coerceAtMost(clean.length)
        return (if (start > 0) "…" else "") + clean.substring(start, end).trim() + (if (end < clean.length) "…" else "")
    }

    private fun writeAtomically(target: File, text: String) {
        runCatching {
            target.parentFile?.mkdirs()
            val tmp = File(target.parentFile, "${target.name}.tmp")
            tmp.writeText(text, Charsets.UTF_8)
            if (!tmp.renameTo(target)) { target.writeText(text, Charsets.UTF_8); tmp.delete() }
        }.onFailure { DiagLog.w("bots", "2. Beyin notu yazılamadı: ${it.javaClass.simpleName}") }
    }

    @Synchronized
    internal fun resetForTest() {
        rootDir = null
        _notes.value = emptyList()
    }
}
