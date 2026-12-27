package com.hermes.mobile.data.bots.rules

import org.junit.Assert.*
import org.junit.Test
import java.time.*

class RuleWordsTest {
    private val ist = ZoneId.of("Europe/Istanbul")
    private fun at(s: String) = LocalDateTime.parse(s).atZone(ist).toInstant().toEpochMilli()

    @Test fun kartSozleri() {
        val o = WorkerBots.offers.associateBy { it.key }.mapValues { it.value.rule("x", 0) }
        val m = o.getValue("mahkeme-mail").let { it.copy(action = it.action.copy(to = "ornek@example.com")) }
        assertEquals("SMS gelince → ornek@example.com adresine mail gönderir", RuleWords.line(m)); assertTrue(RuleWords.whoText(m).startsWith("Mahkeme ve UYAP"))
        assertEquals("Hafta içi her gün, saat 08:00", RuleWords.whenText(o.getValue("sabah-takvim")))
        assertEquals("Her pazartesi, saat 09:00", RuleWords.whenText(o.getValue("uyap-pazartesi"))); assertEquals("", RuleWords.whoText(o.getValue("uyap-pazartesi")))
        assertEquals("Herkes; içinde keşif geçen", RuleWords.whoText(o.getValue("kesif-not")))
        assertEquals("Özetler, sana bildirir", RuleWords.thenText(o.getValue("aksam-not")))
        assertEquals("ornek@example.com adresine mail gönderir", RuleWords.thenText(m)); assertEquals("Onay bekliyor", RuleWords.stateText(m)); assertEquals("Açık", RuleWords.stateText(m.approve())); assertEquals("Kapalı", RuleWords.stateText(m.approve().copy(enabled = false)))
        o.values.forEach { assertFalse(RuleWords.thenText(it), RuleWords.line(it).contains("…") && it.action.kind != ActionKind.Mail) }
    }

    @Test fun saatiGelenler() {
        val r = BotRule("a", "x", trigger = RuleTrigger(TriggerKind.Time, time = "19:00"), input = RuleInput.Notes, action = RuleAction(ActionKind.Notify)).approve()
        val l = listOf(r)
        assertEquals(l, RuleClock.due(l, at("2026-12-25T18:50:00"), at("2026-12-25T19:00:05"), ist))
        assertTrue("aynı gün ikinci kez çalışmaz", RuleClock.due(l, at("2026-12-25T19:00:05"), at("2026-12-25T20:00:00"), ist).isEmpty())
        assertEquals("bir saat geciken çalışır", l, RuleClock.due(l, at("2026-12-25T12:00:00"), at("2026-12-25T20:00:00"), ist))
        assertTrue("gece yarısı akşam özeti gelmez", RuleClock.due(l, at("2026-12-25T12:00:00"), at("2026-12-25T23:30:00"), ist).isEmpty())
        assertTrue(RuleClock.due(listOf(r.copy(enabled = false)), 0, at("2026-12-25T19:00:05"), ist).isEmpty())
    }

    @Test fun botSecimiOnerilerleAyni() = WorkerBots.offers.forEach { o -> assertEquals(o.key, o.botId, WorkerBots.botFor(o.rule("x", 0))) }

    @Test fun tarihBulur() {
        assertEquals(LocalDate.of(2027, 2, 18) to LocalTime.of(10, 30), RuleDates.find("Duruşma 18.02.2027 günü saat 10:30'da"))
        assertEquals(LocalDate.of(2027, 2, 18) to LocalTime.of(9, 5), RuleDates.find("18 Şubat 2027 saat 9.05 keşif"))
        assertEquals(LocalDate.of(2027, 1, 3) to null, RuleDates.find("Teslim: 3/1/2027"))
        assertNull(RuleDates.find("Yarın 10:30'da gel")); assertNull(RuleDates.find("Esas 2026/38, 45.13.2027"))
    }

    @Test fun bulutModeliSecilmez() {
        val cloud = { m: String -> m.startsWith("agnes") }
        assertEquals("DeepSeek", RuleModels.pick(listOf("agnes-3", "DeepSeek"), "", cloud))
        assertNull(RuleModels.pick(listOf("agnes-3"), "", cloud)); assertNull(RuleModels.pick(listOf("agnes-3", "DeepSeek"), "agnes-3", cloud)); assertNull(RuleModels.pick(listOf("DeepSeek"), "Baska", cloud))
    }

    @Test fun makroAdiSozdenGelir() {
        val said = "Telefon şarja takılınca gece modu makrosunu çalıştır"
        val reply = """{"ad":"Gece","tetik":"sarj","uygulama":"","kimden":"","gecen_sozcukler":[],"saat":"","gunler":[],"yer":"","okunacak":"bot_notlari","bot_adimi":"yok","eylem":"makro_calistir","mail_adresi":"","sabit_metin":""}"""
        val c = RuleDraft.read(reply, said, "i", 1, mapOf("m1" to "Gece", "m2" to "Gece modu")) as RuleDraft.Result.Card
        assertEquals("m2", c.rule.action.macroId); assertTrue(c.questions.toString(), c.questions.isEmpty())
        assertTrue((RuleDraft.read(reply, said, "i", 1) as RuleDraft.Result.Card).questions.any { it.contains("makro") })
    }
}
