package com.hermes.mobile.ui

/**
 * Yeni arayüz Faz 2 — "Bugün" ekranının saf karar mantığı (Compose'suz, birim testli).
 *
 * Bölümler aynı [ChatRowState] kuralından beslenir; bir oturum en fazla bir
 * bölümde görünür (öncelik: senden bekliyor > hata > çalışıyor > okunmamış).
 * Onay kartları ayrıca [com.hermes.mobile.data.ApprovalCenter]'dan gelir.
 */
data class TodaySections(
    val needsYou: List<DrawerRow>,
    val errors: List<DrawerRow>,
    val working: List<DrawerRow>,
    val unread: List<DrawerRow>,
) {
    val isEmpty: Boolean get() = needsYou.isEmpty() && errors.isEmpty() && working.isEmpty() && unread.isEmpty()
}

/** Bölüm başına en fazla satır — kalanı "Sohbetlerde gör" ile açılır. */
const val TODAY_SECTION_LIMIT = 6

fun todaySections(
    rows: List<DrawerRow>,
    stateOf: (DrawerRow) -> ChatRowState,
): TodaySections {
    val needs = ArrayList<DrawerRow>()
    val err = ArrayList<DrawerRow>()
    val work = ArrayList<DrawerRow>()
    val unread = ArrayList<DrawerRow>()
    rows.forEach { row ->
        when (stateOf(row).status) {
            ChatStatus.NeedsYou -> needs += row
            ChatStatus.Error -> err += row
            ChatStatus.Working -> work += row
            ChatStatus.Unread -> unread += row
            ChatStatus.Idle -> Unit
        }
    }
    val byRecent = compareByDescending<DrawerRow> { it.epochSeconds }
    return TodaySections(
        needsYou = needs.sortedWith(byRecent),
        errors = err.sortedWith(byRecent),
        working = work.sortedWith(byRecent),
        unread = unread.sortedWith(byRecent),
    )
}

/**
 * Alt çubuktaki Bugün rozeti: senden bekleyen işler (onay kartları + onay
 * bekleyen oturumlar, aynı oturum iki kez sayılmaz) + açık yapılacaklar değil —
 * rozet yalnız "şimdi sana bakıyor" olanları sayar.
 */
fun todayBadgeCount(pendingApprovals: Int, needsYouRows: Int): Int = maxOf(pendingApprovals, needsYouRows)
