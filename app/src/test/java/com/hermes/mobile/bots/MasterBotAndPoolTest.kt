package com.hermes.mobile.bots

import com.hermes.mobile.data.bots.BotConversation
import com.hermes.mobile.data.bots.BotDirectoryCatalog
import com.hermes.mobile.data.bots.BotMessage
import com.hermes.mobile.data.bots.BotPool
import com.hermes.mobile.data.bots.BotPoolRunner
import com.hermes.mobile.data.bots.BotPoolStore
import com.hermes.mobile.data.bots.BuiltinBots
import com.hermes.mobile.data.bots.OpenBotImporter
import com.hermes.mobile.data.bots.OpenBotPolicy
import com.hermes.mobile.data.bots.OpenBotRuntime
import com.hermes.mobile.data.bots.OpenBotTools
import com.hermes.mobile.data.bots.PhoneBot
import com.hermes.mobile.data.bots.PhoneBotStore
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class MasterBotAndPoolTest {
    private val context get() = RuntimeEnvironment.getApplication()

    @Before
    fun setUp() {
        PhoneBotStore.resetForTest()
        File(context.filesDir, "phone-bots").deleteRecursively()
        PhoneBotStore.init(context)
    }

    @After
    fun tearDown() {
        PhoneBotStore.resetForTest()
    }

    @Test
    fun `BotDirectoryCatalog parses botdirectory_ai frontmatter markdown and description-only bots`() {
        val youtubeMd = """
            ---
            name: YouTube Scriptwriter
            category: Marketing
            added_at: "2026-08-18T12:30:30.143Z"
            contributor: farzyness
            integrations: [YouTube, Google Docs]
            ---
            Write YouTube scripts with a strong opening hook, spoken narration, and B-roll suggestions. Secret sk-abcdefghijklmnopqrstuvwxyz123456
        """.trimIndent()

        val parsed = BotDirectoryCatalog.parseMarkdown("youtube-scriptwriter.md", youtubeMd)
        assertNotNull(parsed)
        assertEquals("youtube-scriptwriter", parsed!!.slug)
        assertEquals("YouTube Scriptwriter", parsed.template.name)
        assertEquals("Büyüme & Pazarlama", parsed.template.category)
        assertEquals(listOf("YouTube", "Google Docs"), parsed.integrations)
        assertTrue("cinema-crew" in parsed.skills)
        assertFalse(parsed.template.persona.contains("sk-abcdefghijklmnopqrstuvwxyz"))

        // master-orchestrator.md gibi gövdesi boş olup yalnız frontmatter description taşıyan kayıtlar da çözülmeli.
        val descOnlyMd = """
            ---
            name: Master (Orchestrator)
            category: Ops
            contributor: farzyness
            integrations: [Grok]
            description: "Lean orchestrator only. Routes immediately to specialist owners."
            ---
        """.trimIndent()
        val descParsed = BotDirectoryCatalog.parseMarkdown("master-orchestrator", descOnlyMd)
        assertNotNull(descParsed)
        assertTrue(descParsed!!.template.persona.contains("Lean orchestrator only"))

        // OpenBotImporter da ham botdirectory.ai .md dosyasını doğrudan tanımalı.
        val imported = OpenBotImporter.parse(youtubeMd, { "imp-1" }, now = 100L)
        assertEquals(1, imported.bots.size)
        assertEquals("botdirectory", imported.bots.single().sourceKind)
        assertEquals("YouTube Scriptwriter", imported.bots.single().bot.name)
    }

    @Test
    fun `BotDirectoryCatalog parses official api_botdirectory_ai JSON payload`() {
        val apiJson = """
            {
              "version": 1,
              "bots": [
                {
                  "slug": "seo-improver",
                  "name": "SEO Improver",
                  "category": "Marketing",
                  "integrations": ["GitHub", "DataForSEO", "Search Console"],
                  "prompt": "You improve my SEO every two weeks and open a PR for review.",
                  "description": null,
                  "contributor": "rakazo",
                  "detailUrl": "https://botdirectory.ai/bots/seo-improver/"
                }
              ]
            }
        """.trimIndent()
        val list = BotDirectoryCatalog.parseApiResponse(apiJson)
        assertEquals(1, list.size)
        assertEquals("botdir:seo-improver", list[0].template.key)
        assertTrue("code-audit" in list[0].skills)
        assertTrue("deep-verify" in list[0].skills)
    }

    @Test
    fun `Master Bot exposes master tools while non-master bots are strictly denied`() {
        val master = PhoneBotStore.bot(BuiltinBots.MASTER_ID)!!
        val piko = PhoneBotStore.bot("piko")!!
        assertTrue(master.isMaster && master.mayOrchestrate)
        assertFalse(piko.isMaster || piko.mayOrchestrate)

        val masterToolNames = OpenBotTools.toolSpecs(master).map {
            it.jsonObject["function"]!!.jsonObject["name"]!!.jsonPrimitive.content
        }.toSet()
        assertTrue("master_list_bots" in masterToolNames)
        assertTrue("master_fetch_directory" in masterToolNames)
        assertTrue("master_create_bot" in masterToolNames)
        assertTrue("master_authorize_bot" in masterToolNames)
        assertTrue("master_run_pool" in masterToolNames)

        val pikoToolNames = OpenBotTools.toolSpecs(piko).map {
            it.jsonObject["function"]!!.jsonObject["name"]!!.jsonPrimitive.content
        }.toSet()
        assertTrue(pikoToolNames.none { it.startsWith("master_") })

        val decision = OpenBotPolicy.checkBeforeExecute(piko, "master_authorize_bot", """{"bot":"piko","computer_use":"true"}""")
        assertTrue(decision is OpenBotPolicy.Decision.Deny)
    }

    @Test
    fun `Master Bot creates imports and authorizes bots while enforcing phoneUse and full-mode safety cap`() = runBlocking {
        val master = PhoneBotStore.bot(BuiltinBots.MASTER_ID)!!

        // 1. botdirectory.ai üzerinden canlı (mock httpGet) bot çekip kurma
        val fakeMd = """
            ---
            name: Rival Watch Desk
            category: Marketing
            integrations: [X, GitHub]
            ---
            Track competitor launches and pricing changes weekly.
        """.trimIndent()
        val importRes = OpenBotTools.execute(
            context = context,
            bot = master,
            name = "master_fetch_directory",
            argsJson = """{"import_slug":"rival-watch-desk"}""",
            onStatus = {},
            directoryHttpGet = { fakeMd },
        )
        assertTrue(importRes.output, importRes.ok)
        val importedBot = PhoneBotStore.bots.value.firstOrNull { it.name == "Rival Watch Desk" }
        assertNotNull(importedBot)
        assertTrue("x-analyst" in importedBot!!.skills)

        // 2. Yetkilendirme + güvenlik tavanı testi (phone_use=true ve permission_mode=full uzaktan sessizce açılamaz!)
        val authRes = OpenBotTools.execute(
            context = context,
            bot = master,
            name = "master_authorize_bot",
            argsJson = """{"bot":"Rival Watch Desk","computer_use":"true","phone_use":"true","permission_mode":"full","skills":"+cinema-crew"}""",
            onStatus = {},
        )
        assertTrue(authRes.output, authRes.ok)
        val updated = PhoneBotStore.bot(importedBot.id)!!
        assertTrue("Bilgisayar yetkisi verilebilmeli", updated.computerUse)
        assertTrue("Beceri eklenebilmeli", "cinema-crew" in updated.skills)
        assertFalse("phoneUse uzaktan sessizce açılamaz", updated.phoneUse)
        assertEquals("Başmimar workspace modundayken Tam Otonom tavanı korunmalı", OpenBotPolicy.MODE_WORKSPACE, updated.permissionMode)
        assertTrue(authRes.output.contains("Güvenlik tavanı"))
    }

    @Test
    fun `Master Bot runs 5-specialist Video Production Shared Pool with cross-bot blackboard visibility and synthesis`() = runBlocking {
        val master = PhoneBotStore.bot(BuiltinBots.MASTER_ID)!!
        val seenPromptsBySlot = LinkedHashMap<String, String>()

        val convo = BotConversation(
            id = "c-master-video",
            botId = master.id,
            messages = listOf(BotMessage("user", "Karaköy'de gece yağmurunda geçen 60 saniyelik siberpunk kısa film için video ekibi kur ve ortak havuzda çalıştır.")),
        )

        var masterRound = 0
        val outcome = OpenBotRuntime.run(
            context = context,
            bot = master,
            conversation = convo,
            initialModel = "DeepSeek-V4.1",
            streamCall = { reqJson, onDelta ->
                masterRound++
                if (masterRound == 1) {
                    OpenBotRuntime.StreamOutcome(
                        content = "",
                        toolCalls = listOf(
                            OpenBotRuntime.ToolCall(
                                id = "call_pool_1",
                                name = "master_run_pool",
                                arguments = """{"pool_title":"Karaköy Siberpunk Kısa Film","goal":"Karaköy gece yağmurunda 60 sn dikey kısa film","preset_id":"video-produksiyon"}""",
                            ),
                        ),
                        model = "DeepSeek-V4.1",
                        finishReason = "tool_calls",
                    )
                } else {
                    // 2. turda Başmimar tüm 5 uzmanın Ortak Havuz çıktısını görmeli!
                    assertTrue(reqJson.contains("Karakter: Defne (sarı yağmurluk)"))
                    assertTrue(reqJson.contains("00:00-00:12 Sahne 1"))
                    assertTrue(reqJson.contains("35mm f/1.8 gimbal dolly-in"))
                    val finalSynth = "👑 Başmimar Final Paketi: Defne'nin Karaköy siberpunk 60 sn çekim planı ve 5 uzman dilimi doğrulandı."
                    onDelta(finalSynth)
                    OpenBotRuntime.StreamOutcome(
                        content = finalSynth,
                        toolCalls = emptyList(),
                        model = "DeepSeek-V4.1",
                        finishReason = "stop",
                    )
                }
            },
            onStatus = {},
            onStepsChanged = {},
            onVisibleText = {},
            runPoolTurn = { req ->
                seenPromptsBySlot[req.slot.key] = req.prompt
                val reply = when (req.slot.key) {
                    "hikaye" -> "Logline & Karakter: Defne (sarı yağmurluk), Karaköy neonlu rıhtımda şifreli kaseti bulur."
                    "senaryo" -> "00:00-00:12 Sahne 1: Defne yağmur altında rıhtımda yürür. Dış ses: 'Bu kaset hiç kaybolmamalıydı.'"
                    "cekim_teknikleri" -> "Sahne 1 Çekim: 9:16 dikey, 35mm f/1.8 gimbal dolly-in, mavi-kehribar sokak lambası konturu, 180° aks korunur."
                    "sahne_gorsel" -> "Keyframe Prompt: Defne in yellow raincoat at rainy Karaköy pier, neon reflections, 9:16 cinematic frame."
                    "kurgu_ses" -> "Kurgu & Ses: 00:03 yağmur + tren düdüğü J-cut, 92 BPM synth bas, -14 LUFS."
                    else -> "Ek çıktı"
                }
                BotPoolRunner.SlotTurnResult(content = reply, model = "DeepSeek-V4.1")
            },
        )

        assertEquals(2, masterRound)
        assertEquals(5, seenPromptsBySlot.size)

        // Dalga 2 (Senaryo), Dalga 1 (Hikâye) çıktısını Ortak Havuzda görmüş olmalı!
        assertTrue(seenPromptsBySlot["senaryo"]!!.contains("Defne (sarı yağmurluk)"))
        // Dalga 3 (Çekim, Görsel, Kurgu), hem Hikâye hem Senaryo çıktılarını Ortak Havuzda görmüş olmalı!
        assertTrue(seenPromptsBySlot["cekim_teknikleri"]!!.contains("00:00-00:12 Sahne 1"))
        assertTrue(seenPromptsBySlot["sahne_gorsel"]!!.contains("Defne (sarı yağmurluk)"))
        assertTrue(seenPromptsBySlot["kurgu_ses"]!!.contains("00:00-00:12 Sahne 1"))

        // Havuz diskte kalıcı olmalı ve Başmimar'ın birleşik sentezi otomatik olarak havuza işlenmiş olmalı!
        val savedPool = BotPoolStore.pools.value.single()
        assertEquals(BotPool.STATUS_COMPLETED, savedPool.status)
        assertEquals(5, savedPool.doneCount)
        assertTrue(savedPool.synthesis.contains("Başmimar Final Paketi"))

        // Diskten yeniden yükleme doğrulaması
        PhoneBotStore.resetForTest()
        PhoneBotStore.init(context)
        val reloaded = BotPoolStore.pool(savedPool.id)
        assertNotNull(reloaded)
        assertEquals(5, reloaded!!.doneCount)
        assertTrue(reloaded.exportMarkdown().contains("35mm f/1.8 gimbal dolly-in"))
    }

    @Test
    fun `background keep-alive holders stay independent and transient socket errors trigger recovery`() {
        com.hermes.mobile.data.AwaitReplyService.clearHoldersForTest()
        assertTrue(com.hermes.mobile.data.AwaitReplyService.updateHolders(com.hermes.mobile.data.AwaitReplyService.HOLDER_HERMES, true, "Hermes"))
        assertTrue(com.hermes.mobile.data.AwaitReplyService.updateHolders(com.hermes.mobile.data.AwaitReplyService.HOLDER_LOCAL_BOT, true, "Ortak Havuz çalışıyor"))
        // Hermes sohbeti bitse bile aktif bot/havuz korumasını kapatmamalı!
        assertTrue(com.hermes.mobile.data.AwaitReplyService.updateHolders(com.hermes.mobile.data.AwaitReplyService.HOLDER_HERMES, false))
        assertEquals("Ortak Havuz çalışıyor", com.hermes.mobile.data.AwaitReplyService.currentSummary())
        assertFalse(com.hermes.mobile.data.AwaitReplyService.updateHolders(com.hermes.mobile.data.AwaitReplyService.HOLDER_LOCAL_BOT, false))

        assertTrue(com.hermes.mobile.data.bots.LocalBotEngine.isTransientSocketError(java.net.SocketException("Software caused connection abort")))
        assertTrue(com.hermes.mobile.data.bots.LocalBotEngine.isTransientSocketError(java.io.EOFException("unexpected end of stream")))
        assertFalse(com.hermes.mobile.data.bots.LocalBotEngine.isTransientSocketError(java.io.IOException("Yerel model isteği reddetti (400).")))
        assertTrue(
            com.hermes.mobile.data.bots.LocalBotEngine.describe(java.net.SocketException("Software caused connection abort"))
                .contains("bağlantı kesildi", ignoreCase = true),
        )
    }

    @Test
    fun `OpenBotRuntime automatically recovers with thinking-false when model returns empty visible content`() = runBlocking {
        val piko = PhoneBotStore.bot("piko")!!
        val convo = BotConversation("c-rec", piko.id, messages = listOf(BotMessage("user", "Kurgu planı çıkar")))
        var calls = 0
        val out = OpenBotRuntime.run(
            context = null,
            bot = piko,
            conversation = convo,
            initialModel = "DeepSeek-V4.1-Flash-1214",
            streamCall = { reqJson, onDelta ->
                calls++
                if (calls == 1) {
                    assertTrue(reqJson.contains("\"max_tokens\":12000"))
                    // Model tüm bütçeyi yarım kalan <think> içinde harcayıp boş görünür yanıt döndürüyor:
                    OpenBotRuntime.StreamOutcome(
                        content = "<think>uzun iç düşünme ama kapanmadı...",
                        toolCalls = emptyList(),
                        model = "DeepSeek-V4.1-Flash-1214",
                        finishReason = "length",
                    )
                } else {
                    // Kurtarma turu thinking=false ve tools olmadan çalışmalı!
                    assertTrue(reqJson.contains("\"thinking\":false"))
                    assertFalse(reqJson.contains("\"tools\""))
                    val ans = "## Kurgu & Ses Planı\n- 00:00–00:10 S1: J-cut 0.4 sn, -14 LUFS."
                    onDelta(ans)
                    OpenBotRuntime.StreamOutcome(ans, emptyList(), "DeepSeek-V4.1-Flash-1214", "stop")
                }
            },
            onStatus = {},
            onStepsChanged = {},
            onVisibleText = {},
        )
        assertEquals(2, calls)
        assertTrue(out.answer.contains("-14 LUFS"))
    }

    @Test
    fun `Başmimar supervisor detects empty and mid-word truncated slots and heals or takes over automatically`() = runBlocking {
        val master = PhoneBotStore.bot(BuiltinBots.MASTER_ID)!!
        val pool = BotPoolStore.savePool(
            BotPool(
                id = "pool-heal-test",
                title = "Video Onarım Testi",
                goal = "60 sn kısa film",
                slots = listOf(
                    com.hermes.mobile.data.bots.PoolSlot("hikaye", "1. Hikâye", "piko", "Piko", "Hikâye yaz"),
                    com.hermes.mobile.data.bots.PoolSlot("kurgu_ses", "2. Kurgu & Ses", "mirmir", "Mırmır", "Kurgu yaz", listOf("hikaye")),
                ),
            ),
        )
        var masterTakeoverCount = 0
        var hikayeCalls = 0
        val result = BotPoolRunner.runPool(
            poolId = pool.id,
            resolveBot = { s -> PhoneBotStore.bot(s.botId) },
            runSpecialist = { _, slot, _, _ ->
                if (slot.key == "hikaye") {
                    hikayeCalls++
                    if (hikayeCalls == 1) {
                        // 1. turda kelime ortasında kesilmiş çıktı üret!
                        BotPoolRunner.SlotTurnResult("A".repeat(260) + " 35mm geni", "DeepSeek-V4.1")
                    } else {
                        // Başmimar onarım turunda tamamlar!
                        BotPoolRunner.SlotTurnResult("geniş açı ile sahne tamamlanır.", "DeepSeek-V4.1")
                    }
                } else {
                    // Kurgu & Ses uzmanı ısrarla boş yanıt döndürüyor -> Başmimar devralmalı!
                    BotPoolRunner.SlotTurnResult("", "DeepSeek-V4.1")
                }
            },
            masterTakeover = { slot, _, _ ->
                masterTakeoverCount++
                BotPoolRunner.SlotTurnResult("👑 Başmimar tarafından tamamlandı (${slot.title}): -14 LUFS, J-cut 0.4 sn.", "DeepSeek-V4.1")
            },
        )

        assertEquals(BotPool.STATUS_COMPLETED, result.status)
        assertEquals(2, result.doneCount)
        assertEquals(1, masterTakeoverCount)
        val hikayeOut = result.slots.first { it.key == "hikaye" }.content
        assertTrue(hikayeOut.contains("sahne tamamlanır."))
        val kurguOut = result.slots.first { it.key == "kurgu_ses" }.content
        assertTrue(kurguOut.contains("Başmimar tarafından tamamlandı"))
        assertTrue(result.events.any { it.actor == "CEO" && it.text.contains("devralıp çözdü") })
    }

    @Test
    fun `PhoneBotStore migrates legacy Basmimar to CEO preserving id and preferences`() {
        val legacy = com.hermes.mobile.data.bots.BotIndexFile(
            bots = listOf(
                PhoneBot(
                    id = BuiltinBots.MASTER_ID,
                    name = "Başmimar",
                    role = "Eski rol",
                    persona = "Eski talimat",
                    isMaster = true,
                    pinned = true,
                    localModel = "DeepSeek-V4.1-Flash-1214",
                    createdAt = 12345L,
                ),
            ),
        )
        val migrated = PhoneBotStore.withBuiltins(legacy, 99999L)
        val ceo = migrated.bots.first { it.id == BuiltinBots.MASTER_ID }
        assertEquals("CEO", ceo.name)
        assertTrue(ceo.isMaster)
        assertEquals("DeepSeek-V4.1-Flash-1214", ceo.localModel)
        assertEquals(12345L, ceo.createdAt)
        assertTrue(ceo.persona.contains("ceo_radar_scan"))
    }

    @Test
    fun `CEO Living Brain persists 5 layers, reinforces principles, resolves loops, and injects into prompt`() {
        val brainDir = kotlin.io.path.createTempDirectory("ceo-brain-test").toFile()
        com.hermes.mobile.data.bots.CeoBrainStore.resetForTest()
        com.hermes.mobile.data.bots.CeoBrainStore.initDir(brainDir)

        val p1 = com.hermes.mobile.data.bots.CeoBrainStore.learnPrinciple("UYAP teslimlerini 3 gün önceden uyar", "uyap")!!
        val p2 = com.hermes.mobile.data.bots.CeoBrainStore.learnPrinciple("UYAP teslimlerini 3 gün önceden uyar", "uyap")!!
        assertEquals(p1.id, p2.id)
        assertEquals(2, p2.reinforced)

        val loop = com.hermes.mobile.data.bots.CeoBrainStore.upsertOpenLoop(
            title = "Kundu 2025/420 ek rapor teslimi",
            source = "uyap",
            urgency = "critical",
            detail = "Son gün Cuma",
        )!!
        com.hermes.mobile.data.bots.CeoBrainStore.learnLesson("Slot boş döndü", "Yaratıcı slotlarda thinking=false kullan", "havuz")
        com.hermes.mobile.data.bots.CeoBrainStore.rememberContact("Av. Mehmet", "Müvekkil", "Acil mesajlarına öncelik ver", vip = true)
        com.hermes.mobile.data.bots.CeoBrainStore.recordBotOutcome("piko", ok = true)
        com.hermes.mobile.data.bots.CeoBrainStore.recordBotOutcome("mirmir", ok = false, errorNote = "timeout")

        val block = com.hermes.mobile.data.bots.CeoBrainStore.promptBlock()
        assertTrue(block.contains("UYAP teslimlerini 3 gün önceden uyar"))
        assertTrue(block.contains("Kundu 2025/420 ek rapor teslimi"))
        assertTrue(block.contains("thinking=false"))
        assertTrue(block.contains("Av. Mehmet"))

        // Yeniden yükleme (kalıcılık) testi
        com.hermes.mobile.data.bots.CeoBrainStore.resetForTest()
        com.hermes.mobile.data.bots.CeoBrainStore.initDir(brainDir)
        val reloaded = com.hermes.mobile.data.bots.CeoBrainStore.brain.value
        assertEquals(1, reloaded.principles.size)
        assertEquals(2, reloaded.principles.first().reinforced)
        assertEquals(1, reloaded.activeLoops.size)
        assertTrue(java.io.File(brainDir, "CEO-BRAIN.md").exists())

        assertTrue(com.hermes.mobile.data.bots.CeoBrainStore.resolveOpenLoop(loop.id))
        assertEquals(0, com.hermes.mobile.data.bots.CeoBrainStore.brain.value.activeLoops.size)
    }

    @Test
    fun `CEO fleet tools audit, evolve, and safely retire bots while policy blocks non-CEO`() = runBlocking {
        val ceo = PhoneBotStore.bot(BuiltinBots.MASTER_ID)!!
        val worker = PhoneBotStore.bot("piko")!!

        // Non-CEO botlar ceo_* araçlarını çağıramaz!
        val deny = OpenBotPolicy.checkBeforeExecute(worker, "ceo_retire_bot", """{"bot":"mirmir"}""")
        assertTrue(deny is OpenBotPolicy.Decision.Deny)

        // Özel bir test botu oluştur, hata kaydet, denetle, geliştir ve arşive kaldır
        val dummy = PhoneBotStore.saveBot(
            PhoneBot(
                id = "dummy-weak-bot",
                name = "Zayıf Bot",
                role = "Test rolü",
                persona = "Kısa test talimatı.",
                pinned = false,
                createdAt = System.currentTimeMillis() - 20L * 86_400_000L,
            ),
        )
        com.hermes.mobile.data.bots.CeoBrainStore.recordBotOutcome(dummy.id, ok = false, errorNote = "Boş yanıt")
        com.hermes.mobile.data.bots.CeoBrainStore.recordBotOutcome(dummy.id, ok = false, errorNote = "Zaman aşımı")

        val auditRes = OpenBotTools.execute(null, ceo, "ceo_fleet_audit", "{}", {})
        assertTrue(auditRes.ok)
        assertTrue(auditRes.output.contains("Zayıf Bot"))
        assertTrue(auditRes.output.contains("Geliştirilmesi Gereken Botlar"))

        val evolveRes = OpenBotTools.execute(
            null,
            ceo,
            "ceo_evolve_bot",
            """{"bot":"Zayıf Bot","improvement":"Her yanıtta 3 net madde yaz.","add_skills":"deep-verify,brief-writer"}""",
            {},
        )
        assertTrue(evolveRes.ok)
        val evolved = PhoneBotStore.bot(dummy.id)!!
        assertTrue(evolved.persona.contains("Her yanıtta 3 net madde yaz."))
        assertTrue("deep-verify" in evolved.skills)

        // CEO kendini kaldıramaz!
        val selfRetire = OpenBotTools.execute(null, ceo, "ceo_retire_bot", """{"bot":"CEO"}""", {})
        assertFalse(selfRetire.ok)

        // Sabitlenmemiş gereksiz botu güvenle arşive kaldırır
        val retireRes = OpenBotTools.execute(null, ceo, "ceo_retire_bot", """{"bot":"Zayıf Bot","reason":"Artık gereksiz"}""", {})
        assertTrue(retireRes.ok)
        assertTrue(PhoneBotStore.bot(dummy.id)!!.archived)
    }

    @Test
    fun `OpenBotProviders exposes Gemini and Agnes with compatible request payloads and model parsing`() = runBlocking {
        val gem = com.hermes.mobile.data.bots.OpenBotProviders.spec(com.hermes.mobile.data.bots.OpenBotProviders.GEMINI)
        val agnes = com.hermes.mobile.data.bots.OpenBotProviders.spec(com.hermes.mobile.data.bots.OpenBotProviders.AGNES)
        val hermesHub = com.hermes.mobile.data.bots.OpenBotProviders.spec(com.hermes.mobile.data.bots.OpenBotProviders.HERMES_HUB)

        assertEquals("google-ai-ultra/gemini-4-neon", hermesHub.defaultModel)
        assertFalse(com.hermes.mobile.data.bots.OpenBotProviders.supportsChatTemplateKwargs(hermesHub.id))

        assertEquals("https://generativelanguage.googleapis.com/v1beta/openai", gem.defaultBaseUrl)
        assertEquals("gemini-4-hydrogen", gem.defaultModel)
        assertFalse(com.hermes.mobile.data.bots.OpenBotProviders.supportsChatTemplateKwargs(gem.id))

        assertEquals("https://apihub.agnes-ai.com/v1", agnes.defaultBaseUrl)
        assertEquals("agnes-3.0-flash", agnes.defaultModel)
        assertTrue(com.hermes.mobile.data.bots.OpenBotProviders.supportsChatTemplateKwargs(agnes.id))

        // Gemini isteği chat_template_kwargs içermemeli (HTTP 400 önlemi), Agnes içerebilir
        val gemJson = OpenBotRuntime.buildRequestJson(
            model = "gemini-4-hydrogen",
            messages = emptyList(),
            tools = kotlinx.serialization.json.JsonArray(emptyList()),
            enableThinking = false,
            supportsChatTemplateKwargs = false,
        )
        assertFalse(gemJson.contains("chat_template_kwargs"))
        val agnesJson = OpenBotRuntime.buildRequestJson(
            model = "agnes-3.0-flash",
            messages = emptyList(),
            tools = kotlinx.serialization.json.JsonArray(emptyList()),
            enableThinking = false,
            supportsChatTemplateKwargs = true,
        )
        assertTrue(agnesJson.contains("chat_template_kwargs"))

        // Gemini /models çıktısındaki "models/" öneki temizlenmeli, TTS/embed filtrelenmeli
        val parsedGem = com.hermes.mobile.data.bots.OpenBotProviders.parseModelIds(
            """{"data":[{"id":"models/gemini-4-hydrogen"},{"id":"models/gemini-2.5-flash-preview-tts"},{"id":"models/gemini-3.5-flash-lite"}]}""",
            com.hermes.mobile.data.bots.OpenBotProviders.GEMINI,
        )
        assertEquals(listOf("gemini-4-hydrogen", "gemini-3.5-flash-lite"), parsedGem)

        // CEO master_authorize_bot ile bir botu Agnes veya Gemini sağlayıcısına atayabilmeli
        val ceo = PhoneBotStore.bot(BuiltinBots.MASTER_ID)!!
        val authRes = OpenBotTools.execute(
            null,
            ceo,
            "master_authorize_bot",
            """{"bot":"Piko","open_provider":"agnes","model":"agnes-3.0-flash"}""",
            {},
        )
        assertTrue(authRes.ok)
        val piko = PhoneBotStore.bot("piko")!!
        assertEquals("agnes", piko.openProvider)
        assertEquals("agnes-3.0-flash", piko.localModel)
    }

    @Test
    fun `BotTelemetry parses usage tokens, computes tokens per sec, and formats model speed badge`() {
        val piece = com.hermes.mobile.data.bots.BotSse.parse(
            """data: {"model":"agnes-3.0-flash","choices":[{"index":0,"delta":{}}],"usage":{"completion_tokens":84,"prompt_tokens":120}}""",
        )!!
        assertEquals(84, piece.completionTokens)
        assertEquals("agnes-3.0-flash", piece.model)

        val tps = com.hermes.mobile.data.bots.BotTelemetry.computeTps(tokens = 84, elapsedMs = 1_500L)
        assertEquals(56.0, tps, 0.1)
        assertEquals("56.0 t/s", com.hermes.mobile.data.bots.BotTelemetry.formatSpeed(tps))
        val badge = com.hermes.mobile.data.bots.BotTelemetry.formatBadge("google-ai-ultra/gemini-4-neon", tps, 84)
        assertTrue(badge.contains("56.0 t/s"))
        assertTrue(badge.contains("84 tok"))

        com.hermes.mobile.data.bots.CeoBrainStore.recordBotOutcome(
            botId = "piko",
            ok = true,
            model = "agnes-3.0-flash",
            tokensPerSec = 62.5,
        )
        val piko = PhoneBotStore.bot("piko")!!.copy(openProvider = com.hermes.mobile.data.bots.OpenBotProviders.AGNES, localModel = "agnes-3.0-flash")
        val metric = com.hermes.mobile.data.bots.CeoBrainStore.brain.value.botMetrics["piko"]!!
        val line = com.hermes.mobile.data.bots.OpenBotProviders.displayModelAndSpeed(piko, metric = metric)
        assertTrue(line.contains("Agnes"))
        assertTrue(line.contains("62.5 t/s"))
    }

    @Test
    fun `CEO on Hermes Hub pre-injects real phone fleet data and executes phone write tools via tool_call bridge`() = runBlocking {
        val ceo = PhoneBotStore.bot(BuiltinBots.MASTER_ID)!!.copy(
            openProvider = com.hermes.mobile.data.bots.OpenBotProviders.HERMES_HUB,
            localModel = "google-ai-ultra/gemini-4-neon",
        )
        val convo = BotConversation(
            id = "hermes-hub-bridge-test",
            botId = ceo.id,
            messages = listOf(BotMessage("user", "Bot filomu denetle ve Piko botunu geliştir.", 1000L)),
        )
        var round = 0
        val out = OpenBotRuntime.run(
            context = null,
            bot = ceo,
            conversation = convo,
            initialModel = "google-ai-ultra/gemini-4-neon",
            streamCall = { reqJson, onDelta ->
                round++
                if (round == 1) {
                    // 1. tur: Gerçek telefon filo verisi ön-enjekte edilmiş olmalı ve OpenAI tools dizisi boş olmalı
                    assertTrue(reqJson.contains("TELEFON CANLI VERİSİ"))
                    assertTrue(reqJson.contains("Piko"))
                    assertFalse(reqJson.contains("\"tools\""))
                    val replyWithBridgeTag = """Piko'yu telefon deposunda geliştiriyorum.<tool_call>{"name":"ceo_evolve_bot","arguments":{"bot":"Piko","improvement":"Her zaman 3 kısa aksiyon ver."}}</tool_call>"""
                    OpenBotRuntime.StreamOutcome(replyWithBridgeTag, emptyList(), "google-ai-ultra/gemini-4-neon", "stop")
                } else {
                    // 2. tur: Telefon aracının gerçek çıktısı user mesajı olarak dönmeli ("role":"tool" DEĞİL!)
                    assertTrue(reqJson.contains("HERMES MOBİL TELEFON ARAÇ SONUÇLARI"))
                    assertTrue(reqJson.contains("CEO tarafından geliştirildi"))
                    assertFalse(reqJson.contains("\"role\":\"tool\""))
                    val finalTxt = "✓ Piko başarıyla geliştirildi ve yeni kuralı telefon deposuna işlendi."
                    onDelta(finalTxt)
                    OpenBotRuntime.StreamOutcome(finalTxt, emptyList(), "google-ai-ultra/gemini-4-neon", "stop")
                }
            },
            onStatus = {},
            onStepsChanged = {},
            onVisibleText = {},
        )
        assertEquals(2, round)
        assertTrue(out.answer.contains("Piko başarıyla geliştirildi"))
        assertTrue(PhoneBotStore.bot("piko")!!.persona.contains("Her zaman 3 kısa aksiyon ver."))
    }

    @Test
    fun `BotSecondBrain and BotHarness support Markdown vault, case-no search, privacy, doctor, and grounding`() = runBlocking {
        val vaultDir = kotlin.io.path.createTempDirectory("second-brain-test").toFile()
        com.hermes.mobile.data.bots.BotSecondBrain.resetForTest()
        com.hermes.mobile.data.bots.BotSecondBrain.initDir(vaultDir)

        val ceo = PhoneBotStore.bot(BuiltinBots.MASTER_ID)!!
        val save1 = OpenBotTools.execute(
            null,
            ceo,
            "brain_save",
            """{"title":"Kundu 2025/420 Karar Özeti","content":"Taşınmaz yüzölçümü 101.758,14 m² olarak tapuda teyit edildi. İlgili karar: [[Antalya Bilirkişi İlkeleri]]","folder":"300-Projects","tags":"uyap,karar"}""",
            {},
        )
        assertTrue(save1.ok)
        assertTrue(save1.output.contains("300-Projects/"))

        // Gizli not otomatik aramaya girmemeli!
        val savePrivate = OpenBotTools.execute(
            null,
            ceo,
            "brain_save",
            """{"title":"Özel Banka Şifresi","content":"Kundu 2025/420 gizli notu","folder":"500-Knowledge","visibility":"private"}""",
            {},
        )
        assertTrue(savePrivate.ok)

        val searchRes = OpenBotTools.execute(null, ceo, "brain_search", """{"query":"2025/420 yüzölçümü"}""", {})
        assertTrue(searchRes.ok)
        assertTrue(searchRes.output.contains("Kundu 2025/420 Karar Özeti"))
        assertFalse(searchRes.output.contains("Özel Banka"))

        // Güven eşiği: tamamen alakasız sorgu gürültü döndürmemeli
        val groundingNone = com.hermes.mobile.data.bots.BotHarness.buildGroundingContext("Mars yörüngesinde roket yakıtı")
        assertEquals("", groundingNone)
        val groundingHit = com.hermes.mobile.data.bots.BotHarness.buildGroundingContext("Kundu 2025/420 kaç metrekare?")
        assertTrue(groundingHit.contains("300-Projects/kundu-2025-420-karar-ozeti.md"))

        // Doktor kopuk wikilink'i yakalamalı
        val docRes = OpenBotTools.execute(null, ceo, "brain_doctor", "{}", {})
        assertTrue(docRes.ok)
        assertTrue(docRes.output.contains("Antalya Bilirkişi İlkeleri"))

        val todayRes = OpenBotTools.execute(null, ceo, "brain_today", "{}", {})
        assertTrue(todayRes.ok)
        assertTrue(todayRes.output.contains("Kundu 2025/420 Karar Özeti"))

        // Harness çıktı kalite kontrolü
        assertFalse(com.hermes.mobile.data.bots.BotHarness.evaluateOutput("A".repeat(240) + " 35mm geni").ok)
        assertTrue(com.hermes.mobile.data.bots.BotHarness.evaluateOutput("Tüm bulgular doğrulandı.").ok)
    }

    @Test
    fun `Bot sessions stay strictly isolated from Hermes Chat and Hermes intervention requires explicit request`() {
        val ceo = PhoneBotStore.bot(BuiltinBots.MASTER_ID)!!

        // 1. Bot/API kaynaklı oturumlar Hermes Sohbet duvarına ve çekmecesine sızmamalı!
        val apiRow = com.hermes.mobile.ui.DrawerRow(
            key = "api-1",
            liveId = "",
            dbId = "api-1",
            title = "CEO API turu",
            preview = "Bot arka plan çağrısı",
            epochSeconds = 1000.0,
            dot = "grey",
            working = false,
            pinned = false,
            archived = false,
            current = false,
            liveSession = null,
            messageCount = 2,
        )
        assertEquals(
            com.hermes.mobile.ui.SessionOrigin.SYSTEM_INTERNAL,
            com.hermes.mobile.ui.classifySessionOrigin(apiRow, "api_server"),
        )
        assertTrue(com.hermes.mobile.ui.isNoticeSource("api_server"))
        assertTrue(
            com.hermes.mobile.ui.homeFeed(
                rows = listOf(apiRow),
                filter = com.hermes.mobile.ui.HomeFilter.All,
                query = "",
                sourceOf = { "api_server" },
                showSystemAndSubagents = false,
            ).isEmpty(),
        )

        // 2. Bot kendiliğinden Hermes'e müdahale edemez (user_requested olmadan onay kapısına takılır)
        val unsolicited = OpenBotPolicy.checkBeforeExecute(
            ceo,
            "hermes_dispatch_task",
            """{"task":"Hermes'e izinsiz görev gönder"}""",
        )
        assertTrue(unsolicited is OpenBotPolicy.Decision.RequireApproval)

        // 3. Kullanıcı açıkça istediğinde (user_requested="true") isteğe bağlı müdahale açılır
        val explicit = OpenBotPolicy.checkBeforeExecute(
            ceo,
            "hermes_dispatch_task",
            """{"task":"Bu işi Hermes'e devret","user_requested":"true"}""",
        )
        assertTrue(explicit is OpenBotPolicy.Decision.Allow)

        // 4. 2. Göz salt-okunur inceleme serbest, sistem yönergesinde bağımsızlık kuralı mevcut
        assertTrue(OpenBotPolicy.checkBeforeExecute(ceo, "hermes_inspect_sessions", "{}") is OpenBotPolicy.Decision.Allow)
        val prompt = OpenBotRuntime.systemPrompt(ceo)
        assertTrue(prompt.contains("Bağımsız 2. Göz & 2. Beyin İzolasyonu"))
    }
}
