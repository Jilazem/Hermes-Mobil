package com.hermes.mobile.data.bots

import android.content.Context
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.Locale

/**
 * OpenBot / Grok Bots / Suparagent (`docs/SKILLS.md`, Apache-2.0) modüler beceri (skill playbook)
 * deposu:
 * - Yerleşik 8 çekirdek beceri (`BUILTIN`)
 * - Kullanıcı veya botların (`skill_save`) oluşturup kalıcı olarak kaydettiği özel `SKILL.md`
 *   becerileri (`files/phone-bots/skills/<slug>.md`, symlink reddi + sır redaksiyonu)
 * - Sohbette `/` ile anında beceri seçimi (`suggestForInput`)
 */
object OpenBotSkillStore {
    private const val MAX_CUSTOM_SKILLS = 30
    private const val MAX_SKILL_CHARS = 16_000

    data class Skill(
        val id: String,
        val name: String,
        val summary: String,
        val instructions: String,
        val triggers: List<String> = emptyList(),
        val isCustom: Boolean = false,
    )

    val BUILTIN: List<Skill> = listOf(
        Skill(
            id = "deep-verify",
            name = "Derin Doğrulama",
            summary = "İki bağımsız kaynak, çelişki ve kanıt alıntısı",
            instructions = "Her temel sayısal veya teknik iddiayı en az iki bağımsız kaynakla (tercihen resmî doküman, HuggingFace, GitHub, ArXiv veya birincil duyuru) doğrula. Çelişen verileri gizleme, iki URL'yi yan yana göster. Bulamadığın bilgiyi açıkça 'Doğrulanamadı' diye işaretle.",
            triggers = listOf("doğrula", "kanıt", "benchmark"),
        ),
        Skill(
            id = "x-analyst",
            name = "X & Gündem Analizi",
            summary = "Tweet + gömülü kaynak + gerçeklik kontrolü",
            instructions = "X gönderisini `fetch_x` ile oku; içinde geçen repo/makale/ürün bağlantısını `fetch_url` veya `browser_open` ile kontrol et; abartılı pazarlama iddialarını gerçek benchmark ve lisans bilgisiyle kıyasla.",
            triggers = listOf("tweet", "x.com", "gündem"),
        ),
        Skill(
            id = "code-audit",
            name = "Kod & Repo İnceleme",
            summary = "GitHub, mimari, lisans ve güvenlik taraması",
            instructions = "Açık kaynak repoları incelerken lisans (MIT/Apache-2.0/GPL), son güncelleme tarihi, temel mimari desenler, bağımlılık riskleri ve doğrudan uyarlanabilir bileşenleri madde madde çıkar.",
            triggers = listOf("repo", "github", "denetle", "kod"),
        ),
        Skill(
            id = "tr-legal",
            name = "Türkçe Hukuk & Mevzuat",
            summary = "Kanun maddesi, Yargıtay ilkesi ve tarafsız dil",
            instructions = "Hukuki sorularda güncel Türk mevzuatını (TBK, TMK, İİK, HMK, 2942 s.K.) esas al; kesin hüküm kurmadan tarafsız teknik değerlendirme yap, belirsiz veya güncel içtihat gerektiren noktaları web aramasıyla teyit et.",
            triggers = listOf("kanun", "yargıtay", "sözleşme", "bilirkişi"),
        ),
        Skill(
            id = "brief-writer",
            name = "Yönetici Özeti & Rapor",
            summary = "Karar odaklı brief + kalıcı kaydetme",
            instructions = "Sonucu 'Özet Karar -> Kanıtlı Bulgular (URL) -> Risk/Çelişkiler -> Sonraki Adım' düzeninde kısa ve taranabilir yaz. Kapsamlı araştırmalarda `save_brief` ile kalıcı Markdown raporu kaydet.",
            triggers = listOf("brif", "özet", "rapor"),
        ),
        Skill(
            id = "mobile-pilot",
            name = "Mobil & PC Otomasyon",
            summary = "Adım adım güvenli cihaz yürütme planı",
            instructions = "Telefon veya bilgisayar görevi gerektiğinde önce kısa 2-4 adımlık plan kur, güvenli salt-okunur kontrolleri yap, yıkıcı veya mesaj/ödeme içeren adımlarda kullanıcı onayını bekle.",
            triggers = listOf("bilgisayar", "ekran", "otomasyon"),
        ),
        Skill(
            id = "cinema-crew",
            name = "Sinema & Görsel Süreklilik",
            summary = "Hikâye, senaryo, lens/ışık, 180° aks ve görsel istem disiplini",
            instructions = "Video ve sinema görevlerinde soyut sıfatlar yerine somut sinema dili kullan: sahne süresi, kadraj ölçeği, lens (mm), ışık yönü, 180° aks sürekliliği, sabit karakter/kostüm/mekân çapası ve doğal İstanbul Türkçesi diyalog üret.",
            triggers = listOf("video", "senaryo", "sahne", "çekim"),
        ),
        Skill(
            id = "pool-collab",
            name = "Ortak Havuz İşbirliği",
            summary = "Ekip arkadaşlarının havuz çıktılarını okuyup çelişkisiz tamamlama",
            instructions = "Bir Ortak Havuz (ekip) görevinde çalışırken [ORTAK HAVUZ] bloğundaki önceki ekip arkadaşlarının karakter, isim, mimari, sayı ve kararlarını birebir koru; asla kendi başına çelişen ad veya varsayım uydurma, yalnız kendi uzmanlık dilimini eksiksiz teslim et.",
            triggers = listOf("ortak havuz", "ekip"),
        ),
    )

    private val byId: Map<String, Skill> = BUILTIN.associateBy { it.id }
    private val FRONTMATTER_RX = Regex("""\A---\r?\n(.*?)\r?\n---\r?\n?(.*)\z""", setOf(RegexOption.DOT_MATCHES_ALL))

    private fun skillsDir(baseDir: File): File = File(baseDir, "phone-bots/skills")

    fun sanitizeSlug(raw: String): String =
        raw.trim().lowercase(Locale.ROOT)
            .replace(Regex("[^a-z0-9-]+"), "-")
            .trim('-')
            .take(48)

    fun allSkills(context: Context?): List<Skill> =
        if (context == null) BUILTIN else allSkills(context.filesDir)

    internal fun allSkills(baseDir: File): List<Skill> {
        val custom = loadCustomSkills(baseDir)
        val merged = LinkedHashMap<String, Skill>()
        BUILTIN.forEach { merged[it.id] = it }
        custom.forEach { merged[it.id] = it }
        return merged.values.toList()
    }

    fun find(id: String, context: Context? = null): Skill? =
        if (context == null) byId[id] else allSkills(context.filesDir).firstOrNull { it.id == id }

    fun saveCustomSkill(
        context: Context,
        slug: String,
        name: String,
        summary: String,
        instructions: String,
        triggers: List<String> = emptyList(),
    ): Skill? = saveCustomSkill(context.filesDir, slug, name, summary, instructions, triggers)

    @Synchronized
    internal fun saveCustomSkill(
        baseDir: File,
        slug: String,
        name: String,
        summary: String,
        instructions: String,
        triggers: List<String> = emptyList(),
    ): Skill? {
        val cleanSlug = sanitizeSlug(slug.ifBlank { name })
        if (cleanSlug.isBlank() || cleanSlug in byId) return null
        val cleanName = OpenBotImporter.redactSecrets(name.trim()).take(48).ifBlank { cleanSlug }
        val cleanSummary = OpenBotImporter.redactSecrets(summary.trim()).take(220)
        val cleanInstr = OpenBotImporter.redactSecrets(instructions.trim()).take(MAX_SKILL_CHARS)
        if (cleanInstr.isBlank()) return null

        val dir = skillsDir(baseDir).apply { mkdirs() }
        val existing = loadCustomSkills(baseDir)
        val target = File(dir, "$cleanSlug.md")
        if (!target.exists() && existing.size >= MAX_CUSTOM_SKILLS) return null
        if (Files.isSymbolicLink(target.toPath())) return null

        val cleanTriggers = triggers.map { it.trim().take(48) }.filter { it.length >= 2 }.distinct().take(8)
        val md = buildString {
            append("---\n")
            append("name: ").append(cleanName.replace("\n", " ")).append('\n')
            append("description: ").append(cleanSummary.replace("\n", " ")).append('\n')
            if (cleanTriggers.isNotEmpty()) {
                append("triggers: ").append(cleanTriggers.joinToString(" | ")).append('\n')
            }
            append("---\n\n")
            append(cleanInstr).append('\n')
        }
        val tmp = File.createTempFile(".skill-", ".tmp", dir)
        try {
            tmp.writeText(md, Charsets.UTF_8)
            try {
                Files.move(tmp.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
            } catch (_: Exception) {
                Files.move(tmp.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING)
            }
        } finally {
            tmp.delete()
        }
        return Skill(cleanSlug, cleanName, cleanSummary, cleanInstr, cleanTriggers, isCustom = true)
    }

    @Synchronized
    fun deleteCustomSkill(context: Context, slug: String): Boolean = deleteCustomSkill(context.filesDir, slug)

    @Synchronized
    internal fun deleteCustomSkill(baseDir: File, slug: String): Boolean {
        val cleanSlug = sanitizeSlug(slug)
        if (cleanSlug.isBlank()) return false
        return runCatching { File(skillsDir(baseDir), "$cleanSlug.md").delete() }.getOrDefault(false)
    }

    internal fun loadCustomSkills(baseDir: File): List<Skill> {
        val dir = skillsDir(baseDir)
        if (!dir.isDirectory) return emptyList()
        return dir.listFiles { f -> f.isFile && f.name.endsWith(".md") && !Files.isSymbolicLink(f.toPath()) }
            .orEmpty()
            .sortedByDescending { it.lastModified() }
            .take(MAX_CUSTOM_SKILLS)
            .mapNotNull { file ->
                val raw = runCatching { file.readText(Charsets.UTF_8) }.getOrNull() ?: return@mapNotNull null
                parseSkillMarkdown(file.nameWithoutExtension, raw)
            }
    }

    internal fun parseSkillMarkdown(slug: String, raw: String): Skill? {
        val cleaned = OpenBotImporter.redactSecrets(raw.trim())
        val m = FRONTMATTER_RX.find(cleaned) ?: return null
        val fields = LinkedHashMap<String, String>()
        m.groupValues[1].lines().forEach { line ->
            val idx = line.indexOf(':')
            if (idx > 0) fields[line.substring(0, idx).trim().lowercase(Locale.US)] = line.substring(idx + 1).trim()
        }
        val body = m.groupValues[2].trim().take(MAX_SKILL_CHARS)
        if (body.isBlank()) return null
        val cleanSlug = sanitizeSlug(slug)
        val name = fields["name"].orEmpty().ifBlank { cleanSlug }
        val desc = fields["description"].orEmpty()
        val triggers = fields["triggers"].orEmpty().split('|', ',').map { it.trim() }.filter { it.length >= 2 }
        return Skill(cleanSlug, name, desc, body, triggers, isCustom = true)
    }

    /** Sohbette `/` yazıldığında eşleşen yerleşik + özel becerileri önerir (Suparagent `docs/SKILLS.md`). */
    fun suggestForSlashInput(input: String, context: Context?): List<Skill> {
        val trimmed = input.trimStart()
        if (!trimmed.startsWith("/")) return emptyList()
        val token = trimmed.removePrefix("/").substringBefore(' ').lowercase(Locale.forLanguageTag("tr"))
        val all = allSkills(context)
        if (token.isBlank()) return all.take(10)
        return all.filter { s ->
            s.id.lowercase(Locale.US).contains(token) ||
                s.name.lowercase(Locale.forLanguageTag("tr")).contains(token) ||
                s.triggers.any { it.lowercase(Locale.forLanguageTag("tr")).contains(token) }
        }.take(8)
    }

    fun promptBlock(skillIds: List<String>, context: Context? = null): String {
        val all = allSkills(context).associateBy { it.id }
        val active = skillIds.mapNotNull { all[it] }.distinctBy { it.id }
        if (active.isEmpty()) return ""
        return buildString {
            append("## Etkin Beceriler (Skills)\n")
            active.forEach { s ->
                append("- **").append(s.name).append(" (`").append(s.id).append("`):** ").append(s.instructions).append('\n')
            }
        }.trim()
    }
}
