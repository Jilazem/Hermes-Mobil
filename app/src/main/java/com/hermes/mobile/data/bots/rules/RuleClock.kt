package com.hermes.mobile.data.bots.rules

import java.time.Instant
import java.time.LocalTime
import java.time.ZoneId

object RuleClock {
    /** Bir sonraki çalışma anı; kural saatli değilse null. Yaz saati geçişinde de günde bir kez. */
    fun next(t: RuleTrigger, after: Long, zone: ZoneId): Long? {
        if (t.kind != TriggerKind.Time || !RuleGuard.isTime(t.time)) return null
        val at = LocalTime.parse(t.time)
        val start = Instant.ofEpochMilli(after).atZone(zone).toLocalDate()
        for (i in 0..8L) {
            val d = start.plusDays(i)
            if (t.days.isNotEmpty() && d.dayOfWeek.value !in t.days) continue
            val ms = d.atTime(at).atZone(zone).toInstant().toEpochMilli()
            if (ms > after) return ms
        }
        return null
    }

    fun next(rules: List<BotRule>, after: Long, zone: ZoneId): Pair<BotRule, Long>? =
        rules.filter { it.runs }.mapNotNull { r -> next(r.trigger, after, zone)?.let { r to it } }.minByOrNull { it.second }

    /** Telefon uyuduğu ya da kapalı kaldığı için bundan çok geciken çalışma atlanır: akşam özeti gece gelmesin. */
    const val LATE_MS = 2 * 3_600_000L

    /** [since] ile [now] arasında saati gelmiş kurallar. */
    fun due(rules: List<BotRule>, since: Long, now: Long, zone: ZoneId): List<BotRule> {
        val from = maxOf(since, now - LATE_MS)
        return rules.filter { it.runs }.filter { r -> next(r.trigger, from, zone)?.let { it <= now } == true }
    }

    fun dayStart(now: Long, zone: ZoneId): Long = Instant.ofEpochMilli(now).atZone(zone).toLocalDate().atStartOfDay(zone).toInstant().toEpochMilli()
}
