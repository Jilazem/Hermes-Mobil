package com.hermes.mobile.data.bots.rules

import org.junit.Assert.*
import org.junit.Test
import java.time.ZoneId
import java.time.ZonedDateTime

fun mailRule(id: String = "r1", to: String = "ben@example.com", sender: String = "mahkeme", step: StepKind = StepKind.None) =
    BotRule(id, "Mahkeme SMS'i", trigger = RuleTrigger(TriggerKind.Sms, sender = sender), step = step, action = RuleAction(ActionKind.Mail, to = to))
fun fixedRule(name: String = "Ayşe Yılmaz", text: String = "Toplantıdayım, akşam dönerim", step: StepKind = StepKind.None) =
    BotRule("f1", "Ayşe'ye yanıt", trigger = RuleTrigger(TriggerKind.Chat, "WhatsApp", name), step = step, action = RuleAction(ActionKind.FixedReply, text = text))

class RuleGuardTest {
    @Test fun onayIcerigeBaglidir() {
        val r = mailRule(); assertFalse(r.copy(enabled = true).runs)
        val ok = r.approve(); assertTrue(ok.runs)
        // Kayıt dosyası elle değiştirilse bile alıcı değişince kural çalışmaz.
        assertFalse(ok.copy(action = ok.action.copy(to = "kotu@example.com")).runs)
        assertFalse(ok.copy(trigger = ok.trigger.copy(sender = "")).runs)
        assertTrue(ok.copy(name = "Yeni ad").runs)
        assertFalse(RuleGuard.edited(ok, ok.copy(step = StepKind.Summary)).enabled)
        assertTrue(RuleGuard.edited(ok, ok.copy(name = "b")).runs)
    }

    @Test fun parmakIziAlanKaydirmayaKapali() {
        val a = BotRule("x", "a", trigger = RuleTrigger(TriggerKind.Sms, app = "ab", sender = "c"), action = RuleAction(ActionKind.Notify))
        assertNotEquals(a.fingerprint(), a.copy(trigger = RuleTrigger(TriggerKind.Sms, app = "a", sender = "bc")).fingerprint())
    }

    @Test fun eksikKuralAcilamaz() {
        assertTrue(RuleGuard.problems(mailRule()).isEmpty())
        listOf("", "x", "a@b", "a@b.com,c@d.com", "a@b.com\r\nBcc: x@y.com", "a b@c.com", "a..b@c.com").forEach { assertTrue(it, RuleGuard.problems(mailRule(to = it)).isNotEmpty()) }
        assertTrue(RuleGuard.problems(fixedRule(name = "")).isNotEmpty())
        assertTrue(RuleGuard.problems(fixedRule(name = "kargo")).isNotEmpty())
        assertTrue(RuleGuard.problems(fixedRule(text = "")).isNotEmpty())
        assertTrue(RuleGuard.problems(BotRule("t", "t", trigger = RuleTrigger(TriggerKind.Time, time = "25:00"), input = RuleInput.Calendar, action = RuleAction(ActionKind.Notify))).isNotEmpty())
        assertTrue(RuleGuard.problems(BotRule("t", "t", trigger = RuleTrigger(TriggerKind.Sms), input = RuleInput.Calendar, action = RuleAction(ActionKind.Notify))).isNotEmpty())
    }

    private val msg = Incoming(TriggerKind.Chat, "com.whatsapp", "WhatsApp", "Ayşe Yılmaz", "neredesin", 1, "k", canReply = true)

    @Test fun sormadanYanitSinirlari() {
        val r = fixedRule().approve(); val u = RuleGuard.Usage(); val now = 100_000_000_000L
        fun go(e: Incoming? = msg, uu: RuleGuard.Usage = u) = RuleGuard.mayAct(r, e, uu, now) == RuleGuard.Decision.Go
        assertTrue(go()); assertFalse(go(null)); assertFalse(go(msg.copy(isGroup = true))); assertFalse(go(msg.copy(canReply = false)))
        assertFalse(go(msg.copy(sender = "Ayşe Yılmaz İş"))); assertFalse(go(msg.copy(sender = "Ayşe")))
        assertFalse(go(uu = u.copy(fixedToday = 20))); assertFalse(go(uu = u.copy(lastFixedToPersonAt = now - 3_600_000L)))
        assertTrue(go(uu = u.copy(lastFixedToPersonAt = now - 5 * 3_600_000L)))
    }

    @Test fun modelinYazdigiYanitIsaretlenir() {
        assertEquals("Toplantıdayım, akşam dönerim", RuleGuard.fixedReplyText(fixedRule(), "başka söz"))
        val m = fixedRule(text = "", step = StepKind.Reply)
        assertEquals("Asistan yanıtı: Birazdan bakar.", RuleGuard.fixedReplyText(m, "Birazdan bakar."))
        assertNull(RuleGuard.fixedReplyText(m, "  "))
    }

    @Test fun eslesme() {
        val court = RuleTrigger(TriggerKind.Sms, sender = "mahkeme")
        assertTrue(RuleMatcher.matches(court, Incoming(TriggerKind.Sms, sender = "UYAP", text = "dosyanız")))
        assertTrue(RuleMatcher.matches(court, Incoming(TriggerKind.Sms, sender = "5555", text = "Örnek Mahkemesi 2026/1 Esas sayılı")))
        assertFalse(RuleMatcher.matches(court, Incoming(TriggerKind.Sms, sender = "Ali", text = "selam")))
        assertFalse(RuleMatcher.matches(court, Incoming(TriggerKind.Chat, sender = "UYAP", text = "x")))
        val a = RuleTrigger(TriggerKind.Chat, "wp", "Ayşe")
        assertTrue(RuleMatcher.matches(a, msg)); assertFalse(RuleMatcher.matches(a, msg.copy(sender = "Ayşegül")))
        assertFalse(RuleMatcher.matches(a, msg.copy(app = "Telegram", pkg = "org.telegram.messenger")))
        assertTrue(RuleMatcher.matches(RuleTrigger(TriggerKind.Sms, contains = listOf("kargo")), Incoming(TriggerKind.Sms, text = "KARGONUZ yolda")))
        assertFalse(RuleMatcher.matches(RuleTrigger(TriggerKind.Sms, contains = listOf("kargo")), Incoming(TriggerKind.Sms, text = "karga")))
    }

    @Test fun numaraYazimiFarkEtmez() {
        listOf("0555 111 22 33", "+90 (555) 111-2233", "(555) 111-2233").forEach { assertTrue(it, RuleMatcher.samePerson("5551112233", it) && RuleMatcher.exactPerson("+905551112233", it)) }
        assertFalse(RuleMatcher.samePerson("5551112233", "5551112234")); assertFalse(RuleMatcher.exactPerson("5551112233", "Ayşe 5551112233")); assertFalse(RuleMatcher.samePerson("Ayşe", "5551112233"))
    }

    @Test fun saat() {
        val z = ZoneId.of("Europe/Istanbul")
        val fri = ZonedDateTime.of(2026, 12, 25, 19, 0, 0, 0, z).toInstant().toEpochMilli()
        val t = RuleTrigger(TriggerKind.Time, time = "08:00")
        fun at(ms: Long?) = java.time.Instant.ofEpochMilli(ms!!).atZone(z).toLocalDateTime().toString()
        assertEquals("2026-12-26T08:00", at(RuleClock.next(t, fri, z)))
        assertEquals("2026-12-28T08:00", at(RuleClock.next(t.copy(days = setOf(1, 2, 3, 4, 5)), fri, z)))
        assertEquals("2027-01-01T18:59", at(RuleClock.next(t.copy(time = "18:59", days = setOf(5)), fri, z)))
        assertNull(RuleClock.next(RuleTrigger(TriggerKind.Sms), fri, z))
    }
}
