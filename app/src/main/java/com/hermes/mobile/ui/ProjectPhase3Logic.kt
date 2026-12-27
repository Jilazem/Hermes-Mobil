package com.hermes.mobile.ui

import com.hermes.mobile.data.db.ProjectEntity
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Locale
import java.util.TimeZone

/**
 * Yeni arayüz 3. aşama — Projeler'in saf karar mantığı (Compose'suz, birim testli).
 */

/** Proje kartındaki dikkat sayıları; Bugün ekranıyla aynı satır durumundan hesaplanır. */
data class ProjectAttention(val needsYou: Int, val unread: Int)

fun projectAttention(sessions: List<DrawerRow>, stateOf: (DrawerRow) -> ChatRowState): ProjectAttention {
    var needs = 0
    var unread = 0
    for (row in sessions) {
        val st = stateOf(row)
        if (st.needsYou) needs++
        if (st.unread) unread++
    }
    return ProjectAttention(needs, unread)
}

object ProjectCaseLogic {
    const val DAY_MS = 24L * 60 * 60 * 1000
    /** Bugün ekranında gösterilecek ufuk. */
    const val HEARING_HORIZON_DAYS = 30

    private fun tz(): TimeZone = TimeZone.getDefault()

    /**
     * "18.02.2027", "18.02.2027 10:30", "18/02/2027", "2027-02-18" kabul edilir.
     * Boşsa 0 (tarih yok); anlaşılamazsa null (kullanıcıya hata göster).
     */
    fun parseHearing(text: String, zone: TimeZone = tz()): Long? {
        val s = text.trim()
        if (s.isEmpty()) return 0L
        val patterns = listOf("dd.MM.yyyy HH:mm", "dd.MM.yyyy", "dd/MM/yyyy HH:mm", "dd/MM/yyyy", "yyyy-MM-dd HH:mm", "yyyy-MM-dd")
        for (p in patterns) {
            val fmt = SimpleDateFormat(p, Locale.ROOT).apply { isLenient = false; timeZone = zone }
            val pos = java.text.ParsePosition(0)
            val d = fmt.parse(s, pos) ?: continue
            if (pos.index != s.length) continue
            val cal = Calendar.getInstance(zone).apply { time = d }
            val year = cal.get(Calendar.YEAR)
            if (year < 2000 || year > 2100) return null
            return d.time
        }
        return null
    }

    /** Düzenleme kutusunda gösterilecek metin; saat 00:00 ise yalnız tarih. */
    fun formatHearing(ms: Long, zone: TimeZone = tz()): String {
        if (ms <= 0L) return ""
        val cal = Calendar.getInstance(zone).apply { timeInMillis = ms }
        val hasTime = cal.get(Calendar.HOUR_OF_DAY) != 0 || cal.get(Calendar.MINUTE) != 0
        val p = if (hasTime) "dd.MM.yyyy HH:mm" else "dd.MM.yyyy"
        return SimpleDateFormat(p, Locale.ROOT).apply { timeZone = zone }.format(cal.time)
    }

    /** Kartta tek satır: "Korkuteli 4. AHM · 2026/38 E · duruşma 18.02.2027". */
    fun summaryLine(court: String, caseNumber: String, hearingAtMs: Long, zone: TimeZone = tz()): String =
        listOfNotNull(
            court.trim().takeIf { it.isNotBlank() },
            caseNumber.trim().takeIf { it.isNotBlank() },
            formatHearing(hearingAtMs, zone).takeIf { it.isNotBlank() }?.let { "duruşma $it" },
        ).joinToString(" · ")

    fun startOfDay(nowMs: Long, zone: TimeZone = tz()): Long =
        Calendar.getInstance(zone).apply {
            timeInMillis = nowMs
            set(Calendar.HOUR_OF_DAY, 0); set(Calendar.MINUTE, 0); set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0)
        }.timeInMillis

    /** Bugünden itibaren ufuk içindeki duruşmalar, yakın olan önce. */
    fun upcomingHearings(projects: List<ProjectEntity>, nowMs: Long, zone: TimeZone = tz()): List<ProjectEntity> {
        val from = startOfDay(nowMs, zone)
        val until = from + HEARING_HORIZON_DAYS * DAY_MS
        return projects
            .filter { !it.archived && it.hearingAtMs in from until until }
            .sortedBy { it.hearingAtMs }
    }

    /** "bugün", "yarın", "5 gün sonra". */
    fun daysLeftLabel(hearingAtMs: Long, nowMs: Long, zone: TimeZone = tz()): String {
        val days = ((startOfDay(hearingAtMs, zone) - startOfDay(nowMs, zone) + DAY_MS / 2) / DAY_MS).toInt()
        return when {
            days <= 0 -> "bugün"
            days == 1 -> "yarın"
            else -> "$days gün sonra"
        }
    }
}
