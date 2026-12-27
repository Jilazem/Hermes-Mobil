package com.hermes.mobile.data.bots.rules

import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class RuleStoreTest {
    @get:Rule val tmp = TemporaryFolder()
    private var now = 1_000_000_000L
    private fun store(d: File = tmp.root) = RuleStore(d) { now }
    private fun rule(id: String = "a") = BotRule(id, "Not", trigger = RuleTrigger(TriggerKind.Sms, contains = listOf("kargo")), action = RuleAction(ActionKind.Note))

    @Test fun kuralOnaysizGirerVeKapaninKaybolmaz() {
        val s = store()
        assertTrue(s.save(rule().approve())); assertFalse("dışarıdan onaylı gelse de kapalı", s.rules().single().runs)
        assertFalse(s.approve("a", "başka iz")); assertTrue(s.approve("a", s.rules().single().fingerprint()))
        assertTrue(store().rules().single().runs)
    }

    @Test fun degisenKuralYenidenOnayIster() {
        val s = store(); s.save(rule()); s.approve("a", rule().fingerprint())
        s.save(s.rules().single().copy(name = "Yeni ad")); assertTrue(s.rules().single().runs)
        s.save(s.rules().single().copy(action = RuleAction(ActionKind.Mail, to = "ornek@example.com"))); assertFalse(s.rules().single().runs)
        val old = s.rules().single(); s.save(old.copy(action = RuleAction(ActionKind.Mail)))
        assertFalse("eksik kural açılmaz", s.approve("a", s.rules().single().fingerprint()))
    }

    @Test fun ayniOlayBirKezVeKayitSinirli() {
        val s = store()
        assertTrue(s.firstTime("x", now, 1000)); assertFalse(s.firstTime("x", now + 1, 1000)); assertFalse(store().firstTime("x", now + 1, 1000)); assertTrue(s.firstTime("x", now + 2000, 1000))
        repeat(450) { s.put(RuleRun("$it", "a", now, RunState.Done)) }
        assertEquals("son günün kaydı düşmez", 450, s.runs(0).size)
        now += 2 * 86_400_000L; s.put(RuleRun("son", "a", now, RunState.Running)); s.put(RuleRun("son", "a", now, RunState.Done))
        assertEquals(RuleStore.MAX_RUNS, s.runs(0).size); assertEquals(RunState.Done, s.runs(0).last().state)
    }

    @Test fun bozukDosyaSilinmezVeKurallarKapaliAcilir() {
        store().save(rule()); File(tmp.root, "kurallar.json").writeText("{bozuk")
        val s = store(); assertTrue(s.damaged); assertFalse(s.on); assertTrue(s.rules().isEmpty())
        assertTrue(tmp.root.list()!!.any { it.startsWith("kurallar.json.bozuk") })
    }

    @Test fun yazilamayanKayitGonderimiDurdurur() {
        val block = File(tmp.root, "dosya").apply { writeText("x") }
        val s = store(File(block, "alt"))
        assertThrows(java.io.IOException::class.java) { s.put(RuleRun("1", "a", now, RunState.Sending)) }
        assertFalse(s.save(rule())); assertTrue(s.rules().isEmpty())
        s.setOn(false); assertFalse("durdurma yazılamasa da geçerli", s.on)
    }

    @Test fun hazirBotlarVeOneriler() {
        assertEquals(9, WorkerBots.bots.map { it.id }.toSet().size)
        assertTrue(WorkerBots.bots.none { it.phoneUse })
        assertEquals(WorkerBots.offers.size, WorkerBots.offers.map { it.key }.toSet().size)
        WorkerBots.offers.forEach { o ->
            val r = o.rule("i", 1L)
            assertTrue(o.key, WorkerBots.bots.any { it.id == o.botId } && r.botId == o.botId); assertFalse(r.runs)
            assertEquals(
                o.key,
                when (o.key) {
                    "mahkeme-mail" -> listOf("Hangi mail adresine gitsin?")
                    "yanit-taslagi" -> listOf("Kim yazınca?")
                    "web-rss-takip" -> listOf("Hangi web, RSS ya da GitHub adresi (https://…)?")
                    "webhook-aktar" -> listOf("Hangi Webhook adresine (https://…) gitsin?")
                    else -> emptyList()
                },
                WorkerBots.questions(o),
            )
        }
        // Kütüphanedeki örnek sözler kuralla karşılanamayan bir şey istemesin.
        WorkerBots.bots.flatMap { it.starters }.forEach { assertNull(it, RuleDraft.refusal(it)) }
    }

    /** Ana sohbet ve sesli asistan: yalnız telefon kuralı kart açar, Mac işi ve sıradan söz Hermes'e gider. */
    @Test fun telefonKuraliHermestenAyrilir() {
        val g = com.hermes.mobile.data.PhoneCommandGate
        listOf("Mahkemeden SMS gelince mailime gönder", "Annem WhatsApp'tan yazınca cevap hazırla", "Telefon şarja takılınca notlarımı özetle").forEach { assertTrue(it, g.isPhoneRule(it)) }
        listOf("Her sabah 8'de Hermes'e cron kur, mesajları özetle", "Derleme bitince haber ver", "WhatsApp aç", "bildirim gelmiyor, düzelt", "Her gece projedeki bildirim testlerini çalıştır", "Mesajları özetle").forEach { assertFalse(it, g.isPhoneRule(it)) }
        val said = "Patrondan mesaj gelince haber ver"
        assertEquals("rule_open", (g.resolve("t1", said) as com.hermes.mobile.data.PhoneCommandGate.Result.Run).action.tool)
        assertEquals(com.hermes.mobile.data.PhoneCommandGate.Result.None, g.resolve("reply:x", said))
        g.sendAsPlain(said); assertEquals(com.hermes.mobile.data.PhoneCommandGate.Result.None, g.resolve("t1", said))
        assertTrue("yalnız bir kez geçer", g.resolve("t1", said) is com.hermes.mobile.data.PhoneCommandGate.Result.Run)
    }
}
