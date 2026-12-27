package com.hermes.mobile.bots

import com.hermes.mobile.data.bots.BotMessage
import com.hermes.mobile.data.bots.BotTask
import com.hermes.mobile.data.bots.BotTaskStore
import com.hermes.mobile.data.bots.BuiltinBots
import com.hermes.mobile.data.bots.OpenBotCompactor
import com.hermes.mobile.data.bots.OpenBotMemoryStore
import com.hermes.mobile.data.bots.OpenBotRuntime
import com.hermes.mobile.data.bots.OpenBotSkillStore
import com.hermes.mobile.data.bots.OpenBotTools
import com.hermes.mobile.data.bots.OpenBotWorkspace
import com.hermes.mobile.data.bots.PhoneBotStore
import com.hermes.mobile.data.bots.rules.RuleRuntime
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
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
class OpenBotEcosystemV101Test {
    private val context get() = RuntimeEnvironment.getApplication()

    @Before
    fun setUp() {
        PhoneBotStore.resetForTest()
        File(context.filesDir, "phone-bots").deleteRecursively()
        File(context.filesDir, "bot-rules").deleteRecursively()
        PhoneBotStore.init(context)
    }

    @After
    fun tearDown() {
        PhoneBotStore.resetForTest()
    }

    @Test
    fun `shared workspace blocks path traversal redacts secrets and shares files across bots`() = runBlocking {
        val piko = PhoneBotStore.bot("piko")!!
        val mirmir = PhoneBotStore.bot("mirmir")!!

        // Path traversal reddedilmeli
        assertNull(OpenBotWorkspace.sanitizeRelativePath("../../etc/passwd"))
        assertNull(OpenBotWorkspace.sanitizeRelativePath(".hidden/secret.txt"))

        val writeRes = OpenBotTools.execute(
            context = context,
            bot = piko,
            name = "workspace_write",
            argsJson = """{"path":"video/senaryo.md","content":"Sahne 1: Karaköy gece. Token sk-secret12345678901234567890"}""",
            onStatus = {},
        )
        assertTrue(writeRes.output, writeRes.ok)

        val readRes = OpenBotTools.execute(
            context = context,
            bot = mirmir,
            name = "workspace_read",
            argsJson = """{"path":"video/senaryo.md"}""",
            onStatus = {},
        )
        assertTrue(readRes.output, readRes.ok)
        assertTrue(readRes.output.contains("Sahne 1: Karaköy gece"))
        assertFalse(readRes.output.contains("sk-secret1234567890"))
    }

    @Test
    fun `topic memory Dream consolidation and async bot-to-bot inbox work end to end`() = runBlocking {
        val piko = PhoneBotStore.bot("piko")!!
        val mirmir = PhoneBotStore.bot("mirmir")!!

        // 1. Konu notu yaz & oku
        val w = OpenBotTools.execute(context, piko, "memory_topic_write", """{"topic":"proje-video","content":"9:16 dikey, 60 sn"}""", {})
        assertTrue(w.ok)
        val r = OpenBotTools.execute(context, piko, "memory_topic_read", """{"topic":"proje-video"}""", {})
        assertTrue(r.ok && r.output.contains("9:16 dikey"))

        // 2. Dream hafıza sıkıştırma: yinelemeleri temizler, eskileri archive.md'ye taşır
        repeat(12) { i -> OpenBotMemoryStore.addEntry(context, piko.id, "Proje kuralı #$i", "kural") }
        val rep = OpenBotWorkspace.consolidateMemory(context.filesDir, piko.id, keepRecent = 6)
        assertEquals(6, rep.kept)
        assertEquals(6, rep.archived)
        assertEquals(6, OpenBotMemoryStore.listEntries(context, piko.id).size)

        // 3. Botlar arası asenkron gelen kutusu
        val sendMsg = OpenBotTools.execute(
            context, piko, "bot_send_message",
            """{"to_bot":"Mırmır","subject":"Senaryo kontrolü","message":"video/senaryo.md hazır, çelişki kontrolü yapar mısın?"}""",
            {},
        )
        assertTrue(sendMsg.output, sendMsg.ok)
        val sysPrompt = OpenBotRuntime.systemPrompt(mirmir, context)
        assertTrue(sysPrompt.contains("Ekip Gelen Kutusu"))
        assertTrue(sysPrompt.contains("Senaryo kontrolü"))
    }

    @Test
    fun `custom SKILL_md playbooks persist and trigger via slash picker in chat`() = runBlocking {
        val master = PhoneBotStore.bot(BuiltinBots.MASTER_ID)!!
        val saveRes = OpenBotTools.execute(
            context, master, "skill_save",
            """{"slug":"haftalik-ozet","name":"Haftalık Özet","summary":"5 maddelik haftalık rapor","instructions":"Tüm gelişmeleri 5 maddede özetle ve risk ekle.","triggers":"haftalık,özet"}""",
            {},
        )
        assertTrue(saveRes.output, saveRes.ok)

        val suggestions = OpenBotSkillStore.suggestForSlashInput("/haft", context)
        assertTrue(suggestions.any { it.id == "haftalik-ozet" })

        val injected = OpenBotRuntime.extractExplicitSkillBlock("/haftalik-ozet bu haftayı çıkar", context)
        assertTrue(injected.contains("5 maddede özetle"))
    }

    @Test
    fun `Kanban task_manage and paused-by-default routine_draft with rehearsal work safely`() = runBlocking {
        val master = PhoneBotStore.bot(BuiltinBots.MASTER_ID)!!
        val createTask = OpenBotTools.execute(
            context, master, "task_manage",
            """{"action":"create","title":"X rakip analizi çıkar","priority":"high","assign_bot":"Gözcü","due":"Yarın 10:00"}""",
            {},
        )
        assertTrue(createTask.output, createTask.ok)
        val task = BotTaskStore.tasks.value.single()
        assertEquals(BotTask.PRIORITY_HIGH, task.priority)
        assertEquals("Gözcü", task.botName)

        val doneRes = OpenBotTools.execute(context, master, "task_manage", """{"action":"done","task_id":"${task.id}"}""", {})
        assertTrue(doneRes.ok)
        assertEquals(BotTask.STATUS_DONE, BotTaskStore.task(task.id)!!.status)

        // Rutin taslağı: her zaman KAPALI (runs=false) kaydedilmeli ve kuru prova saatini dönmeli!
        val routineRes = OpenBotTools.execute(
            context, master, "routine_draft",
            """{"name":"Sabah X Brifingi","time_hhmm":"08:30","source":"xfeed","prompt":"Günün en önemli 3 AI gelişmesini özetle"}""",
            {},
        )
        assertTrue(routineRes.output, routineRes.ok)
        assertTrue(routineRes.output.contains("KAPALI"))
        val savedRule = RuleRuntime.store(context).rules().firstOrNull { it.name == "Sabah X Brifingi" }
        assertNotNull(savedRule)
        assertFalse("Rutin kullanıcı onayı olmadan kendiliğinden açık başlayamaz", savedRule!!.runs)
    }

    @Test
    fun `OpenBotCompactor preserves early goals and URLs instead of silently dropping history`() {
        val msgs = (1..24).map { i ->
            BotMessage(
                role = if (i % 2 == 1) "user" else "assistant",
                text = if (i == 1) "İlk hedef: https://github.com/Anil-matcha/suparagent mimarisini uyarla. " + "x".repeat(600)
                else "Mesaj #$i içeriği " + "a".repeat(600),
                at = i * 1000L,
            )
        }
        val compacted = OpenBotCompactor.compact(msgs, budgetChars = 6_000)
        assertTrue(compacted.compactedCount > 0)
        assertTrue(compacted.summaryHeader.contains("ÖNCEKİ KONUŞMA ÖZETİ"))
        assertTrue(compacted.summaryHeader.contains("https://github.com/Anil-matcha/suparagent"))
        assertEquals(msgs.last().text, compacted.recentMessages.last().text)
    }
}
