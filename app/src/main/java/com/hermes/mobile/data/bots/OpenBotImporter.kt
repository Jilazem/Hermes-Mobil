package com.hermes.mobile.data.bots

import android.content.Context
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import java.io.File

/**
 * Grok Bots (`grok-bot-export` v1), OpenAI Dots (`dots-export`), OpenBot ve serbest
 * Markdown/JSON bot tanımlarını tek dokunuşla Open Bot olarak içe aktarır.
 *
 * Güvenlik: Sızmış token/anahtar kalıplarını (`sk-`, `xai-`, `xox`, `ghp_`, `eyJ`, `Bearer`)
 * okuma anında otomatik redakte eder; hiçbir gizli anahtarı hafızaya veya talimata almaz.
 */
object OpenBotImporter {
    data class ImportedBot(
        val bot: PhoneBot,
        val memories: List<String>,
        val routineNotes: List<String>,
        val sourceKind: String,
    )

    data class ImportSummary(
        val bots: List<ImportedBot>,
        val warnings: List<String> = emptyList(),
    )

    const val GROK_EXPORT_PROMPT = """I'm moving a copy of your setup to my phone assistant. Do not change, pause or delete anything.

Output one valid JSON code block with this exact shape (never include passwords, API keys, tokens or cookies):
```json
{
  "format": "grok-bot-export",
  "version": 1,
  "bots": [
    {
      "name": "your name",
      "title": "short role/job title",
      "instructions": "your complete role, rules and style verbatim",
      "memories": ["important work facts you remember, one per string"],
      "user_facts": ["preferences and facts about me, one per string"],
      "skills": [{"name": "skill name", "description": "when to use", "instructions": "full steps"}],
      "routines": [{"name": "routine name", "schedule_text": "when it runs", "instruction": "what it does"}]
    }
  ]
}
```"""

    const val DOTS_EXPORT_PROMPT = """Export a portable summary of your Dot configuration so I can also run you in my mobile Open Bot workspace. Do not pause or delete anything, and never include secrets or tokens.

Output one valid JSON code block:
```json
{
  "format": "dots-export",
  "version": 1,
  "bots": [
    {
      "name": "dot name",
      "title": "short mission",
      "instructions": "full instructions, rules, tone and approval boundaries",
      "memories": ["persistent facts and project context"],
      "user_facts": ["user preferences"],
      "skills": [{"name": "playbook name", "description": "purpose", "instructions": "steps"}],
      "routines": [{"name": "check-in or schedule", "schedule_text": "cadence", "instruction": "task"}]
    }
  ]
}
```"""

    /** Kütüphaneye hazır eklenen Grok Bot & OpenAI Dots uzman şablonları ve ekibi. */
    val GROK_AND_DOTS_TEMPLATES: List<BotTemplate> = listOf(
        BotTemplate(
            key = "grok-preset:x-nabiz",
            name = "Grok X Nabız",
            category = "Grok & Dots",
            summary = "Grok Bot tarzı canlı X/Twitter + web doğrulama ve gerçek zamanlı gündem avcısı.",
            persona = "Grok Bot tarzında hızlı, keskin ve kanıta dayalı çalış. Önce `fetch_x` / `read_x_feed` / `web_search` ile gerçek veriyi çek; abartılı iddiaları birincil kaynaklarla (resmî duyuru, GitHub, HuggingFace, makale) test et. Önemli gelişmeleri 3-5 net maddede URL'leriyle özetle; doğrulanamayanı açıkça işaretle.",
            firstTask = "Bugün yapay zekâ ve teknoloji gündemindeki en kritik 3 gelişmeyi kanıtlı özetle.",
        ),
        BotTemplate(
            key = "grok-preset:strateji-kod",
            name = "Grok Strateji & Kod",
            category = "Grok & Dots",
            summary = "Grok Bot tarzı açık kaynak repo, benchmark, lisans ve mimari denetçisi.",
            persona = "Açık kaynak projeleri ve teknik iddiaları Grok Bot disipliniyle incele: `web_search`, `fetch_url` ve `browser_open` ile README, LICENSE, release ve benchmark sayfalarını oku. Lisans uyumu (MIT/Apache vs source-available), güçlü desenler ve doğrudan uygulanabilir 3 somut adımı çıkar.",
            firstTask = "Bir GitHub reposunu veya teknik iddiayı inceleyip uygulanabilir mimari çıkarımlar üret.",
        ),
        BotTemplate(
            key = "dots-preset:otonom-arastirma",
            name = "Dots Derin Araştırma",
            category = "Grok & Dots",
            summary = "OpenAI Dots tarzı planlı derin dalış, kaynak üçgenleme ve kalıcı rapor yazıcı.",
            persona = "OpenAI Dots tarzında otonom çalış: karmaşık soruyu alt başlıklara böl, paralel `web_search` / `browser_open` ile en az iki bağımsız kaynakla doğrula, çelişkileri gizleme, sayısal oranları `calc` ile hesapla. Kullanıcı tercihlerini `memory_save` ile sakla, kapsamlı sonuçları `save_brief` ile kaydet.",
            firstTask = "Seçtiğin konuda çok kaynaklı derin araştırma yap ve kalıcı brief kaydet.",
        ),
        BotTemplate(
            key = "dots-preset:proje-yonetici",
            name = "Dots Proje & Takip",
            category = "Grok & Dots",
            summary = "OpenAI Dots tarzı kalıcı hafızalı proje takipçisi ve alt bot koordinatörü.",
            persona = "OpenAI Dots tarzında sürekli proje arkadaşı ol: her projedeki hedefleri, tarihleri ve açık riskleri `memory_save` ile MEMORY.md'de tut. Gerektiğinde `delegate_bot` ile Gözcü veya Araştırma Masası'na alt görev verip sonuçları tek yönetici özetinde topla; kritik adımlarda önce onay sor.",
            firstTask = "Aktif projelerim için günlük öncelik ve takip planı çıkar.",
        ),
    )

    val GROK_AND_DOTS_TEAM = BotTemplateTeam(
        id = "grok-dots-ekibi",
        name = "Grok & Dots Ekibi",
        summary = "Grok Bot (X + kod/strateji) ve OpenAI Dots (derin araştırma + proje takip) uzmanları tek dokunuşla.",
        botIds = listOf("x-nabiz", "strateji-kod", "otonom-arastirma", "proje-yonetici"),
    )

    private val FENCE_RX = Regex("""```(?:json)?\s*\n(.*?)\n```""", setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE))
    private val TRAILING_COMMA_RX = Regex(""",(\s*[}\]])""")
    private val SECRET_VALUE_RX = Regex(
        """\b(?:sk-[A-Za-z0-9_-]{16,}|xai-[A-Za-z0-9_-]{16,}|xox[abprs]-[A-Za-z0-9-]{10,}|gh[pousr]_[A-Za-z0-9]{20,}|eyJ[A-Za-z0-9_-]{10,}\.[A-Za-z0-9_-]{10,}\.[A-Za-z0-9_-]{10,})|(?i:bearer\s+[A-Za-z0-9._~+/-]{20,})""",
    )

    fun redactSecrets(text: String): String = SECRET_VALUE_RX.replace(text, "[GİZLİ-TEMİZLENDİ]")

    /** Grok Bot, OpenAI Dots, OpenBot veya düz Markdown metnini güvenli [ImportSummary]'e çevirir. */
    fun parse(rawInput: String, newId: () -> String, now: Long = System.currentTimeMillis()): ImportSummary {
        val cleaned = redactSecrets(rawInput.trim())
        if (cleaned.isBlank()) throw IllegalArgumentException("İçe aktarılacak metin boş.")

        val expectsJson = cleaned.startsWith("{") || cleaned.startsWith("```json", ignoreCase = true)
        val jsonCandidate = extractJsonPayload(cleaned)
        require(!expectsJson || jsonCandidate != null) { "Bot JSON eksik. Lütfen tüm metni yapıştırın." }
        if (jsonCandidate != null) {
            val decoded = try { Json.parseToJsonElement(jsonCandidate) } catch (e: IllegalArgumentException) {
                if (expectsJson) throw IllegalArgumentException("Bot JSON geçersiz. İçe aktarma durduruldu.", e)
                null
            }
            val root = decoded as? JsonObject
            require(!expectsJson || root != null) { "Bot tanımı bir JSON nesnesi olmalı." }
            if (root != null) {
                return parseJsonRoot(root, newId, now)
            }
        }
        // botdirectory.ai / agency-agents YAML-frontmatter Markdown (.md) biçimi yapıştırıldıysa doğrudan tanı.
        if (BotDirectoryCatalog.looksLikeFrontmatterMarkdown(cleaned)) {
            BotDirectoryCatalog.parseMarkdown("imported-md", cleaned)?.let { entry ->
                val bot = BotDirectoryCatalog.toPhoneBot(entry, newId(), now)
                val notes = if (entry.integrations.isNotEmpty()) {
                    listOf("botdirectory.ai entegrasyonları: ${entry.integrations.joinToString(", ")}")
                } else emptyList()
                return ImportSummary(listOf(ImportedBot(bot = bot, memories = notes, routineNotes = emptyList(), sourceKind = "botdirectory")))
            }
        }
        // Düz metin / Markdown bot rolü yapıştırıldıysa tek bot olarak içe aktar.
        return parsePlainText(cleaned, newId, now)
    }

    /** Ayrıştırılan botları telefona ve `MEMORY.md` hafızasına kalıcı kaydeder. */
    fun applyImport(context: Context, summary: ImportSummary): List<PhoneBot> =
        applyImport(context.filesDir, summary) { PhoneBotStore.saveBot(it) }

    internal fun applyImport(
        baseDir: File,
        summary: ImportSummary,
        saveBot: (PhoneBot) -> PhoneBot,
    ): List<PhoneBot> = summary.bots.map { item ->
        val saved = saveBot(item.bot)
        item.memories.forEach { fact ->
            OpenBotMemoryStore.addEntry(baseDir, saved.id, fact, item.sourceKind)
        }
        item.routineNotes.forEach { note ->
            OpenBotMemoryStore.addEntry(baseDir, saved.id, "Rutin: $note", "rutin")
        }
        saved
    }

    private fun extractJsonPayload(raw: String): String? {
        val fenced = FENCE_RX.find(raw)?.groupValues?.get(1)?.trim()
        val base = fenced ?: run {
            val start = raw.indexOf('{')
            val end = raw.lastIndexOf('}')
            if (start >= 0 && end > start) raw.substring(start, end + 1) else return null
        }
        return base
            .replace('\u201c', '"').replace('\u201d', '"')
            .replace('\u2018', '\'').replace('\u2019', '\'')
            .replace(TRAILING_COMMA_RX, "$1")
            .trim()
    }

    private fun parseJsonRoot(root: JsonObject, newId: () -> String, now: Long): ImportSummary {
        val format = root.str("format").lowercase()
        val sourceKind = when {
            "grok" in format -> "grok-bot"
            "dot" in format -> "openai-dots"
            "openbot" in format -> "openbot"
            else -> "import"
        }
        val list = (root["bots"] as? JsonArray ?: root["agents"] as? JsonArray)
            ?.mapNotNull { it as? JsonObject }
            ?: listOf(root)

        val imported = ArrayList<ImportedBot>()
        val warnings = ArrayList<String>()

        list.forEachIndexed { idx, obj ->
            val rawName = safe(obj.str("name")).ifBlank { safe(obj.str("title")) }.ifBlank { "İçe Aktarılan Bot ${idx + 1}" }
            val role = safe(obj.str("title")).ifBlank { safe(obj.str("role")) }.ifBlank { safe(obj.str("description")) }.take(120)
            val baseInstructions = obj.str("instructions")
                .ifBlank { obj.str("persona") }
                .ifBlank { obj.str("system_prompt") }
                .let(::safe)
                .ifBlank { role.ifBlank { rawName } }

            val skillObjs = (obj["skills"] as? JsonArray).orEmpty().mapNotNull { it as? JsonObject }
            val extraSkillsBlock = if (skillObjs.isNotEmpty()) {
                buildString {
                    append("\n\n## İçe Aktarılan Beceriler\n")
                    skillObjs.take(12).forEach { sk ->
                        val sName = safe(sk.str("name")).ifBlank { "Beceri" }
                        val sDesc = safe(sk.str("description"))
                        val sInstr = safe(sk.str("instructions"))
                        append("- **").append(sName).append("**: ")
                        if (sDesc.isNotBlank()) append(sDesc).append(" — ")
                        append(sInstr.take(700)).append('\n')
                    }
                }
            } else ""

            val fullPersona = (baseInstructions + extraSkillsBlock).trim().take(PhoneBotLogic2.MAX_PERSONA)
            val memories = buildList {
                (obj["memories"] as? JsonArray).orEmpty().forEach { e ->
                    (e as? JsonPrimitive)?.contentOrNull?.let(::safe)?.takeIf(String::isNotBlank)?.let(::add)
                }
                (obj["user_facts"] as? JsonArray).orEmpty().forEach { e ->
                    (e as? JsonPrimitive)?.contentOrNull?.let(::safe)?.takeIf(String::isNotBlank)?.let { add("Kullanıcı: $it") }
                }
            }.distinct().take(60)

            val routineNotes = (obj["routines"] as? JsonArray).orEmpty().mapNotNull { el ->
                val r = el as? JsonObject ?: return@mapNotNull null
                val rName = safe(r.str("name")).ifBlank { "Rutin" }
                val sched = safe(r.str("schedule_text")).ifBlank { safe(r.str("schedule_cron")) }.ifBlank { safe(r.str("trigger")) }
                val instr = safe(r.str("instruction")).take(140)
                listOf(rName, sched, instr).filter { it.isNotBlank() }.joinToString(" · ").takeIf(String::isNotBlank)
            }

            val defaultSkills = when (sourceKind) {
                "grok-bot" -> listOf("x-analyst", "deep-verify")
                "openai-dots" -> listOf("deep-verify", "brief-writer")
                else -> listOf("deep-verify")
            }

            val bot = PhoneBot(
                id = newId(),
                name = rawName.take(PhoneBotLogic2.MAX_NAME),
                role = role,
                persona = fullPersona,
                engine = BotEngineKind.LOCAL,
                openProvider = OpenBotProviders.SPARK,
                netAccess = true,
                browserUse = true,
                deepDive = true,
                skills = defaultSkills,
                source = "$sourceKind:${rawName.lowercase().replace(Regex("[^a-z0-9]+"), "-").trim('-').take(32)}",
                createdAt = now,
            )
            imported += ImportedBot(bot = bot, memories = memories, routineNotes = routineNotes, sourceKind = sourceKind)
        }
        require(imported.isNotEmpty()) { "JSON içinde geçerli bot tanımı bulunamadı." }
        return ImportSummary(imported, warnings)
    }

    private fun parsePlainText(cleaned: String, newId: () -> String, now: Long): ImportSummary {
        val lines = cleaned.lines().map { it.trim() }.filter { it.isNotBlank() }
        val firstLine = lines.firstOrNull().orEmpty().removePrefix("#").trim()
        val name = firstLine.take(PhoneBotLogic2.MAX_NAME).ifBlank { "Özel Bot" }
        val bot = PhoneBot(
            id = newId(),
            name = name,
            role = lines.getOrNull(1)?.take(100).orEmpty(),
            persona = cleaned.take(PhoneBotLogic2.MAX_PERSONA),
            engine = BotEngineKind.LOCAL,
            openProvider = OpenBotProviders.SPARK,
            netAccess = true,
            browserUse = true,
            deepDive = true,
            skills = listOf("deep-verify"),
            source = "import:metin",
            createdAt = now,
        )
        return ImportSummary(listOf(ImportedBot(bot, emptyList(), emptyList(), "import")))
    }

    private fun JsonObject.str(k: String): String = (get(k) as? JsonPrimitive)?.contentOrNull?.trim().orEmpty()
    private fun safe(value: String): String = redactSecrets(value.trim())
}
