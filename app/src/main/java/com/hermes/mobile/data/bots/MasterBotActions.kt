package com.hermes.mobile.data.bots

import android.content.Context
import com.hermes.mobile.data.bots.rules.RulePrompts
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import java.util.Locale

/**
 * Başmimar (Master Bot) yönetim ve Ortak Havuz (Shared Pool) orkestrasyon araçları.
 *
 * Yalnızca `bot.mayOrchestrate == true` olan Master Bot tarafından çağrılabilir:
 * - `master_list_bots`: kurulu botları, yetkilerini, aktif ortak havuzları ve hazır ekip şablonlarını listeler.
 * - `master_fetch_directory`: `elie222/botdirectory.ai` (955+ MIT bot) canlı dizininde arar ve tek adımda içe aktarır.
 * - `master_create_bot`: sıfırdan veya `botdirectory.ai` / `studio-catalog.json` şablonundan yeni uzman bot kurar.
 * - `master_authorize_bot`: botların araç/ağ/tarayıcı/derin dalış/PC/beceri/izin kademesi yetkilerini düzenler.
 * - `master_run_pool`: çoklu uzman bot ekibi kurup Ortak Havuzda (Shared Blackboard) çalıştırır.
 */
internal object MasterBotActions {
    data class PoolTurnRequest(
        val bot: PhoneBot,
        val slot: PoolSlot,
        val prompt: String,
        val onStatus: (String) -> Unit,
    )

    private val validSkillIds: Set<String> get() = OpenBotSkillStore.BUILTIN.mapTo(HashSet()) { it.id }

    fun listBotsAndCatalog(context: Context?, filter: String, includeCatalog: Boolean): OpenBotTools.ExecutionResult {
        val tr = Locale.forLanguageTag("tr")
        val q = filter.trim().lowercase(tr)
        val activeBots = PhoneBotStore.bots.value.filter { !it.archived }.filter { b ->
            q.isBlank() || "${b.id} ${b.name} ${b.role} ${b.skills.joinToString(" ")}".lowercase(tr).contains(q)
        }
        val pools = BotPoolStore.pools.value.take(8)
        val studioTemplates = loadStudioTemplates(context)

        val out = buildString {
            append("[KURULU BOTLAR (${activeBots.size})]\n")
            activeBots.forEach { b ->
                val caps = capabilityLabels(b)
                append("- ").append(b.name).append(" (id=").append(b.id).append(")")
                if (b.isMaster) append(" [👑 MASTER]")
                append(" · Rol: ").append(b.role.ifBlank { "-" })
                append(" · Yetkiler: ").append(caps.joinToString(", "))
                append(" · İzin: ").append(OpenBotPolicy.modeTitle(b.permissionMode))
                if (b.skills.isNotEmpty()) append(" · Beceriler: ").append(b.skills.joinToString(","))
                append('\n')
            }

            if (pools.isNotEmpty()) {
                append("\n[ORTAK HAVUZLAR (${pools.size})]\n")
                pools.forEach { p ->
                    append("- ").append(p.title).append(" (pool_id=").append(p.id).append(") · Durum: ")
                        .append(p.status).append(" · Tamamlanan: ").append(p.doneCount).append('/').append(p.slots.size).append('\n')
                }
            }

            if (includeCatalog) {
                append("\n[HAZIR ORTAK HAVUZ EKİPLERİ (preset_id ile tek çağrıda çalışır)]\n")
                BotDirectoryCatalog.CREW_PRESETS.forEach { pr ->
                    append("- preset_id=\"").append(pr.id).append("\" → ").append(pr.name).append(": ").append(pr.summary).append('\n')
                }

                val catalogPool = (BotDirectoryCatalog.CURATED_TEMPLATES + OpenBotImporter.GROK_AND_DOTS_TEMPLATES + studioTemplates)
                    .distinctBy { it.key }
                    .filter { t -> q.isBlank() || "${t.key} ${t.name} ${t.category} ${t.summary}".lowercase(tr).contains(q) }
                    .take(24)
                append("\n[KÜTÜPHANE ŞABLONLARI (template_key ile kurulabilir, + botdirectory.ai'de 955 canlı bot için master_fetch_directory kullan)]\n")
                catalogPool.forEach { t ->
                    append("- ").append(t.key).append(" | ").append(t.name).append(" [").append(t.category).append("]: ").append(t.summary.take(100)).append('\n')
                }
            }
        }.trim()
        return OpenBotTools.ExecutionResult("Bot ve ekip envanteri okundu (${activeBots.size} bot)", true, out)
    }

    suspend fun fetchDirectory(
        masterBot: PhoneBot,
        query: String,
        category: String,
        importSlug: String,
        onStatus: (String) -> Unit,
        httpGet: ((String) -> String)? = null,
    ): OpenBotTools.ExecutionResult {
        if (importSlug.isNotBlank()) {
            onStatus("📦 botdirectory.ai'den '$importSlug' çekiliyor…")
            val entry = if (httpGet != null) BotDirectoryCatalog.fetchBySlugOrKey(importSlug, httpGet)
            else BotDirectoryCatalog.fetchBySlugOrKey(importSlug)
            if (entry == null) {
                return OpenBotTools.ExecutionResult(
                    "botdirectory.ai ($importSlug)",
                    false,
                    "botdirectory.ai üzerinde '$importSlug' bulunamadı. Önce query parametresiyle arama yapabilirsin.",
                )
            }
            val saved = ensureBotFromDirectoryEntry(masterBot, entry)
            return OpenBotTools.ExecutionResult(
                "botdirectory.ai'den eklendi: ${saved.name}",
                true,
                "✓ '${saved.name}' (id=${saved.id}, kaynak=${entry.template.key}) telefona eklendi ve yetkilendirildi (${capabilityLabels(saved).joinToString(", ")}).",
            )
        }

        val label = "botdirectory.ai arama: ${query.ifBlank { category.ifBlank { "öne çıkanlar" } }.take(40)}"
        onStatus("🌐 $label")
        val hits = if (httpGet != null) BotDirectoryCatalog.searchLive(query, category, limit = 12, httpGet = httpGet)
        else BotDirectoryCatalog.searchLive(query, category, limit = 12)
        if (hits.isEmpty()) {
            return OpenBotTools.ExecutionResult(label, true, "Eşleşen botdirectory.ai kaydı bulunamadı (sorgu: $query).")
        }
        val body = buildString {
            append("[botdirectory.ai Sonuçları (${hits.size}) — Kurmak için master_fetch_directory(import_slug=...) veya master_create_bot(template_key=...) çağır]\n")
            hits.forEachIndexed { idx, e ->
                append(idx + 1).append(". ").append(e.template.name)
                    .append(" · slug=\"").append(e.slug).append("\" · key=\"").append(e.template.key).append("\"")
                    .append(" [").append(e.template.category).append("]\n")
                if (e.integrations.isNotEmpty()) append("   Entegrasyonlar: ").append(e.integrations.joinToString(", ")).append('\n')
                append("   Özet: ").append(e.template.summary.take(180)).append('\n')
            }
        }.trim()
        return OpenBotTools.ExecutionResult(label, true, RulePrompts.wrap(body))
    }

    suspend fun createBot(
        context: Context?,
        masterBot: PhoneBot,
        args: JsonObject,
        onStatus: (String) -> Unit,
        httpGet: ((String) -> String)? = null,
    ): OpenBotTools.ExecutionResult {
        val templateKey = args.str("template_key").ifBlank { args.str("slug") }
        var resolvedEntry: BotDirectoryCatalog.DirectoryEntry? = null
        var resolvedTemplate: BotTemplate? = null

        if (templateKey.isNotBlank()) {
            onStatus("🛠️ Şablon çözülüyor: $templateKey")
            resolvedEntry = if (httpGet != null) BotDirectoryCatalog.fetchBySlugOrKey(templateKey, httpGet)
            else BotDirectoryCatalog.fetchBySlugOrKey(templateKey)
            if (resolvedEntry == null) {
                val allLocal = OpenBotImporter.GROK_AND_DOTS_TEMPLATES + loadStudioTemplates(context)
                resolvedTemplate = allLocal.firstOrNull {
                    it.key.equals(templateKey, true) ||
                        it.key.substringAfter(':').equals(templateKey, true) ||
                        it.name.equals(templateKey, true)
                }
            } else {
                resolvedTemplate = resolvedEntry.template
            }
        }

        val rawName = args.str("name").ifBlank { resolvedTemplate?.name.orEmpty() }.trim().take(PhoneBotLogic2.MAX_NAME)
        val rawRole = args.str("role").ifBlank { resolvedTemplate?.summary.orEmpty() }.trim().take(120)
        val rawPersona = OpenBotImporter.redactSecrets(
            args.str("persona").ifBlank { resolvedTemplate?.persona.orEmpty() }.trim(),
        ).take(PhoneBotLogic2.MAX_PERSONA)

        if (rawName.isBlank() || rawPersona.isBlank()) {
            return OpenBotTools.ExecutionResult(
                "master_create_bot",
                false,
                "Yeni bot oluşturmak için geçerli 'name' + 'persona' veya geçerli bir 'template_key' gerekli.",
            )
        }

        // Aynı isimde veya aynı şablondan aktif bot zaten varsa kopya çöplüğü yaratma, güncelle/döndür.
        val sourceTag = resolvedTemplate?.let { "sablon:${it.key}" }
            ?: "master:${rawName.lowercase(Locale.US).replace(Regex("[^a-z0-9]+"), "-").trim('-').take(28)}"
        val existing = PhoneBotStore.bots.value.firstOrNull { b ->
            !b.archived && !b.isMaster && (b.name.equals(rawName, ignoreCase = true) || (resolvedTemplate != null && b.source == sourceTag))
        }

        val requestedSkills = parseSkillList(args.str("skills")).ifEmpty {
            resolvedEntry?.skills ?: BotDirectoryCatalog.inferSkills(rawRole, emptyList(), rawPersona)
        }
        val bounds = OpenBotPolicy.sanitizeMasterGrant(
            masterBot = masterBot,
            currentTarget = existing,
            requestedMode = args.str("permission_mode").ifBlank { null },
            requestedPhoneUse = args.boolOrNull("phone_use"),
        )
        val now = System.currentTimeMillis()
        val palette = args.str("palette").takeIf { it in BotLooks.palettes } ?: resolvedEntry?.palette ?: existing?.palette.orEmpty()
        val wing = args.str("wing").takeIf { it in BotLooks.wings } ?: resolvedEntry?.wing ?: existing?.wing.orEmpty()

        val candidate = (existing ?: PhoneBot(id = PhoneBotStore.newId(), name = rawName, createdAt = now)).copy(
            name = rawName,
            role = rawRole.ifBlank { "Uzman Open Bot" },
            persona = rawPersona,
            palette = palette,
            wing = wing,
            engine = BotEngineKind.LOCAL,
            openProvider = args.str("open_provider").takeIf { it.isNotBlank() }?.let { OpenBotProviders.spec(it).id }
                ?: existing?.openProvider ?: masterBot.openProvider,
            netAccess = args.boolOrNull("net_access") ?: true,
            browserUse = args.boolOrNull("browser_use") ?: true,
            deepDive = args.boolOrNull("deep_dive") ?: true,
            computerUse = args.boolOrNull("computer_use") ?: existing?.computerUse ?: false,
            phoneUse = bounds.phoneUseAllowed,
            permissionMode = bounds.permissionMode,
            skills = requestedSkills,
            isMaster = false,
            pinned = args.boolOrNull("pinned") ?: existing?.pinned ?: false,
            archived = false,
            source = existing?.source?.takeIf { it.isNotBlank() } ?: sourceTag,
        )
        val saved = PhoneBotStore.saveBot(candidate)
        val actionWord = if (existing == null) "oluşturuldu" else "güncellenip hazırlandı"
        val noteSuffix = if (bounds.notes.isNotEmpty()) "\nNot: ${bounds.notes.joinToString(" ")}" else ""
        return OpenBotTools.ExecutionResult(
            "Bot $actionWord: ${saved.name}",
            true,
            "✓ ${saved.name} (id=${saved.id}) $actionWord.\nRol: ${saved.role}\nYetkiler: ${capabilityLabels(saved).joinToString(", ")} · İzin: ${OpenBotPolicy.modeTitle(saved.permissionMode)}\nBeceriler: ${saved.skills.joinToString(", ")}$noteSuffix",
        )
    }

    fun authorizeBot(masterBot: PhoneBot, args: JsonObject): OpenBotTools.ExecutionResult {
        val targetRef = args.str("bot").ifBlank { args.str("bot_name") }.ifBlank { args.str("bot_id") }
        if (targetRef.isBlank()) {
            return OpenBotTools.ExecutionResult("master_authorize_bot", false, "Hedef bot adı veya kimliği ('bot') gerekli.")
        }
        val target = findInstalledBot(targetRef)
            ?: return OpenBotTools.ExecutionResult("master_authorize_bot", false, "'$targetRef' adlı aktif bot bulunamadı.")
        if (target.id == masterBot.id && args.boolOrNull("archived") == true) {
            return OpenBotTools.ExecutionResult("master_authorize_bot", false, "Başmimar kendi kendini arşivleyemez.")
        }

        val bounds = OpenBotPolicy.sanitizeMasterGrant(
            masterBot = masterBot,
            currentTarget = target,
            requestedMode = args.str("permission_mode").ifBlank { null },
            requestedPhoneUse = args.boolOrNull("phone_use"),
        )

        val rawSkills = args.str("skills")
        val nextSkills = when {
            rawSkills.isBlank() -> target.skills
            rawSkills.startsWith("+") -> (target.skills + parseSkillList(rawSkills.removePrefix("+"))).distinct()
            else -> parseSkillList(rawSkills)
        }

        val nextProvider = args.str("open_provider").takeIf { it.isNotBlank() }?.let { OpenBotProviders.spec(it).id } ?: target.openProvider
        val explicitModel = args.str("model").ifBlank { args.str("local_model") }
        val nextLocalModel = when {
            explicitModel.isNotBlank() -> explicitModel
            nextProvider != target.openProvider -> OpenBotProviders.spec(nextProvider).defaultModel
            else -> target.localModel
        }
        val updated = target.copy(
            role = args.str("role").takeIf { it.isNotBlank() }?.take(120) ?: target.role,
            persona = args.str("persona").takeIf { it.isNotBlank() }?.let(OpenBotImporter::redactSecrets)?.take(PhoneBotLogic2.MAX_PERSONA) ?: target.persona,
            openProvider = nextProvider,
            localModel = nextLocalModel,
            netAccess = args.boolOrNull("net_access") ?: target.netAccess,
            browserUse = args.boolOrNull("browser_use") ?: target.browserUse,
            deepDive = args.boolOrNull("deep_dive") ?: target.deepDive,
            computerUse = args.boolOrNull("computer_use") ?: target.computerUse,
            phoneUse = bounds.phoneUseAllowed,
            permissionMode = bounds.permissionMode,
            skills = nextSkills,
            pinned = args.boolOrNull("pinned") ?: target.pinned,
            archived = if (target.isMaster) false else (args.boolOrNull("archived") ?: target.archived),
        )
        val saved = PhoneBotStore.saveBot(updated)
        val noteSuffix = if (bounds.notes.isNotEmpty()) "\nNot: ${bounds.notes.joinToString(" ")}" else ""
        return OpenBotTools.ExecutionResult(
            "Yetki güncellendi: ${saved.name}",
            true,
            "✓ ${saved.name} (id=${saved.id}) yetkileri güncellendi:\n- Aktif Araçlar: ${capabilityLabels(saved).joinToString(", ")}\n- İzin Kademesi: ${OpenBotPolicy.modeTitle(saved.permissionMode)}\n- Sağlayıcı: ${OpenBotProviders.spec(saved.openProvider).title}\n- Beceriler: ${saved.skills.joinToString(", ").ifBlank { "(yok)" }}$noteSuffix",
        )
    }

    suspend fun runPoolTool(
        context: Context?,
        masterBot: PhoneBot,
        args: JsonObject,
        onStatus: (String) -> Unit,
        runPoolTurn: (suspend (PoolTurnRequest) -> BotPoolRunner.SlotTurnResult)?,
        httpGet: ((String) -> String)? = null,
    ): OpenBotTools.ExecutionResult {
        val runner = runPoolTurn
            ?: return OpenBotTools.ExecutionResult("master_run_pool", false, "Bu bağlamda iç içe ortak havuz çalıştırılamaz.")

        val existingPoolId = args.str("pool_id")
        val reviseInstruction = args.str("revise_instruction")
        val onlySlotKey = args.str("only_slot").ifBlank { null }
        val executionMode = args.str("execution_mode").ifBlank { "staged" }
        val now = System.currentTimeMillis()

        val pool: BotPool = if (existingPoolId.isNotBlank() && BotPoolStore.pool(existingPoolId) != null) {
            BotPoolStore.pool(existingPoolId)!!
        } else {
            val goal = args.str("goal")
            if (goal.isBlank()) {
                return OpenBotTools.ExecutionResult("master_run_pool", false, "Ortak havuz için 'goal' (ortak hedef/konu) gerekli.")
            }
            val presetId = args.str("preset_id")
            val assignmentsRaw = args.str("assignments_json")
            val builtSlots = when {
                assignmentsRaw.isNotBlank() -> buildSlotsFromJson(context, masterBot, assignmentsRaw, onStatus, httpGet)
                presetId.isNotBlank() -> buildSlotsFromPreset(masterBot, presetId)
                else -> buildSlotsFromPreset(masterBot, inferPresetId(goal))
            }
            if (builtSlots.isEmpty()) {
                return OpenBotTools.ExecutionResult("master_run_pool", false, "Ortak havuz için en az 1 uzman slotu gerekli.")
            }
            val title = args.str("pool_title").ifBlank { PhoneBotLogic2.titleFrom(goal) }
            BotPoolStore.savePool(
                BotPool(
                    id = "pool-${PhoneBotStore.newId().take(12)}",
                    title = title,
                    goal = goal,
                    leaderBotId = masterBot.id,
                    slots = builtSlots,
                    status = BotPool.STATUS_IDLE,
                    createdAt = now,
                    updatedAt = now,
                ),
            )
        }

        onStatus("🏛️ Ortak Havuz başlatıldı: ${pool.title} (${pool.slots.size} uzman)")
        val completed = BotPoolRunner.runPool(
            poolId = pool.id,
            resolveBot = { slot -> PhoneBotStore.bot(slot.botId) ?: findInstalledBot(slot.botName) },
            runSpecialist = { bot, slot, prompt, stCb ->
                runner(PoolTurnRequest(bot = bot, slot = slot, prompt = prompt, onStatus = stCb))
            },
            masterTakeover = { slot, prompt, stCb ->
                runner(PoolTurnRequest(bot = masterBot, slot = slot, prompt = prompt, onStatus = stCb))
            },
            synthesize = null, // Başmimar bir sonraki LLM adımında bu havuzu okuyup kendi sentezini yazar!
            executionMode = executionMode,
            reviseInstruction = reviseInstruction,
            onlySlotKey = onlySlotKey,
            onProgress = onStatus,
        )

        val summary = buildString {
            append("[POOL_ID:").append(completed.id).append("]\n")
            append("Ortak Havuz Tamamlandı: ").append(completed.title)
                .append(" (").append(completed.doneCount).append('/').append(completed.slots.size).append(" uzman çıktı üretti)\n\n")
            append(completed.formatBlackboard(maxCharsPerSlot = 2_400))
            append("\n\n[BAŞMİMAR GÖREVİ]: Yukarıdaki uzman çıktılarını süreklilik, tutarlılık ve bütünlük açısından denetle; kullanıcıya tüm parçaları birleştiren eksiksiz final paketini sun.")
        }
        return OpenBotTools.ExecutionResult(
            "Ortak Havuz (${completed.title} · ${completed.doneCount}/${completed.slots.size} uzman)",
            completed.doneCount > 0,
            summary,
        )
    }

    internal fun buildSlotsFromPreset(masterBot: PhoneBot, presetId: String): List<PoolSlot> {
        val preset = BotDirectoryCatalog.CREW_PRESETS.firstOrNull {
            it.id.equals(presetId.trim(), ignoreCase = true)
        } ?: BotDirectoryCatalog.CREW_PRESETS.first()
        return preset.slots.mapNotNull { spec ->
            val entry = BotDirectoryCatalog.CURATED_ENTRIES.firstOrNull { it.template.key == spec.templateKey } ?: return@mapNotNull null
            val bot = ensureBotFromDirectoryEntry(masterBot, entry)
            PoolSlot(
                key = spec.slotKey,
                title = spec.slotTitle,
                botId = bot.id,
                botName = bot.name,
                task = spec.taskInstruction,
                dependsOn = spec.dependsOn,
            )
        }
    }

    private suspend fun buildSlotsFromJson(
        context: Context?,
        masterBot: PhoneBot,
        rawJson: String,
        onStatus: (String) -> Unit,
        httpGet: ((String) -> String)?,
    ): List<PoolSlot> {
        val arr = runCatching { Json.parseToJsonElement(rawJson) as? JsonArray }.getOrNull() ?: return emptyList()
        val studioTemplates = loadStudioTemplates(context)
        val out = ArrayList<PoolSlot>()
        arr.forEachIndexed { idx, el ->
            val o = el as? JsonObject ?: return@forEachIndexed
            val slotKey = o.str("slot").ifBlank { o.str("key") }.ifBlank { "slot_${idx + 1}" }
                .lowercase(Locale.US).replace(Regex("[^a-z0-9_]+"), "_").trim('_').ifBlank { "slot_${idx + 1}" }
            val slotTitle = o.str("title").ifBlank { "Adım ${idx + 1}" }
            val botRef = o.str("bot").ifBlank { o.str("bot_name") }
            val templateRef = o.str("template").ifBlank { o.str("template_key") }
            val task = o.str("task").ifBlank { "$slotTitle dilimini hazırla." }
            val deps = (o["depends_on"] as? JsonArray).orEmpty()
                .mapNotNull { (it as? JsonPrimitive)?.contentOrNull?.trim()?.takeIf(String::isNotBlank) }

            val resolvedBot: PhoneBot = findInstalledBot(botRef)
                ?: run {
                    // Yoksa şablondan veya satır içi rolden otomatik üret!
                    val entry = listOf(templateRef, botRef).firstNotNullOfOrNull { ref ->
                        if (ref.isBlank()) null
                        else if (httpGet != null) BotDirectoryCatalog.fetchBySlugOrKey(ref, httpGet)
                        else BotDirectoryCatalog.fetchBySlugOrKey(ref)
                    }
                    if (entry != null) {
                        ensureBotFromDirectoryEntry(masterBot, entry)
                    } else {
                        val st = (OpenBotImporter.GROK_AND_DOTS_TEMPLATES + studioTemplates).firstOrNull {
                            it.key.equals(templateRef, true) || it.name.equals(botRef, true)
                        }
                        if (st != null) {
                            PhoneBotStore.saveBot(
                                BotLibrary.toBot(st, PhoneBotStore.newId(), System.currentTimeMillis())
                                    .copy(skills = listOf("deep-verify", "pool-collab")),
                            )
                        } else {
                            val inlineName = botRef.ifBlank { slotTitle }.take(PhoneBotLogic2.MAX_NAME)
                            val inlineRole = o.str("role").ifBlank { "$slotTitle uzmanı" }.take(120)
                            val inlinePersona = OpenBotImporter.redactSecrets(
                                o.str("persona").ifBlank {
                                    "Sen ortak havuzda çalışan '$inlineName' uzmanısın ($inlineRole). Ekip arkadaşlarının havuz çıktılarını temel alarak yalnız kendi uzmanlık dilimini somut ve çelişkisiz biçimde üret."
                                },
                            )
                            onStatus("✨ Yeni uzman bot kuruluyor: $inlineName")
                            PhoneBotStore.saveBot(
                                PhoneBot(
                                    id = PhoneBotStore.newId(),
                                    name = inlineName,
                                    role = inlineRole,
                                    persona = inlinePersona,
                                    engine = BotEngineKind.LOCAL,
                                    openProvider = masterBot.openProvider,
                                    netAccess = true,
                                    browserUse = true,
                                    deepDive = true,
                                    skills = listOf("deep-verify", "pool-collab"),
                                    source = "master:havuz-$slotKey",
                                    createdAt = System.currentTimeMillis(),
                                ),
                            )
                        }
                    }
                }
            out += PoolSlot(
                key = slotKey,
                title = slotTitle,
                botId = resolvedBot.id,
                botName = resolvedBot.name,
                task = task,
                dependsOn = deps,
            )
        }
        return out
    }

    internal fun ensureBotFromDirectoryEntry(masterBot: PhoneBot, entry: BotDirectoryCatalog.DirectoryEntry): PhoneBot {
        val sourceKey = "sablon:${entry.template.key}"
        val existing = PhoneBotStore.bots.value.firstOrNull { !it.archived && (it.source == sourceKey || it.name.equals(entry.template.name, true)) }
        if (existing != null) return existing
        val created = BotDirectoryCatalog.toPhoneBot(entry, PhoneBotStore.newId(), System.currentTimeMillis())
            .copy(openProvider = masterBot.openProvider)
        return PhoneBotStore.saveBot(created)
    }

    internal fun findInstalledBot(ref: String): PhoneBot? {
        val q = ref.trim()
        if (q.isBlank()) return null
        val active = PhoneBotStore.bots.value.filter { !it.archived && !it.usesHermes }
        return active.firstOrNull { it.id.equals(q, true) || it.name.equals(q, true) }
            ?: active.firstOrNull { it.name.contains(q, ignoreCase = true) }
    }

    internal fun inferPresetId(goal: String): String {
        val g = goal.lowercase(Locale.forLanguageTag("tr"))
        return when {
            listOf("video", "film", "senaryo", "sahne", "çekim", "cekim", "reels", "shorts", "youtube", "klip", "animasyon").any { it in g } ->
                "video-produksiyon"
            listOf("kod", "yazılım", "mimari", "uygulama", "apk", "api", "modül", "repo", "bug", "test").any { it in g } ->
                "yazilim-mimari"
            listOf("seo", "büyüme", "lansman", "pazarlama", "x ", "tweet", "rakip", "bülten").any { it in g } ->
                "buyume-x-seo"
            else -> "derin-arastirma"
        }
    }

    private fun parseSkillList(raw: String): List<String> {
        if (raw.isBlank()) return emptyList()
        return raw.split(',', ';', ' ')
            .map { it.trim().lowercase(Locale.US) }
            .filter { it in validSkillIds }
            .distinct()
    }

    private fun capabilityLabels(b: PhoneBot): List<String> = buildList {
        if (b.mayUseNet) add("Net")
        if (b.mayUseBrowser) add("Tarayıcı")
        if (b.mayDeepDive) add("Derin Dalış")
        if (b.mayUseComputer) add("PC")
        if (b.mayUsePhone) add("Mobil")
        if (b.mayOrchestrate) add("Master Orkestratör")
        if (isEmpty()) add("Yalnız Sohbet")
    }

    private fun loadStudioTemplates(context: Context?): List<BotTemplate> =
        if (context == null) emptyList()
        else runCatching {
            context.assets.open("bots/studio-catalog.json").bufferedReader().use { BotLibrary.parse(it.readText()).first }
        }.getOrDefault(emptyList())

    private fun JsonObject.str(k: String): String = (get(k) as? JsonPrimitive)?.contentOrNull?.trim().orEmpty()
    private fun JsonObject.boolOrNull(k: String): Boolean? = when ((get(k) as? JsonPrimitive)?.contentOrNull?.trim()?.lowercase(Locale.US)) {
        "true", "1", "evet", "acik", "açık", "on" -> true
        "false", "0", "hayir", "hayır", "kapali", "kapalı", "off" -> false
        else -> null
    }
}
