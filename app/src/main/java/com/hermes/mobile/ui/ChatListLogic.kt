package com.hermes.mobile.ui

/**
 * Yeni arayüz Faz 1 — sohbet listesinin saf karar mantığı (Compose'suz, birim testli).
 *
 * Her oturumun TEK bir durumu var; liste rozetleri, süzgeç çipleri ve alt çubuk
 * sayacı aynı kuraldan beslenir. Öncelik: Senden bekliyor > Hata > Çalışıyor >
 * Okunmamış > Boşta.
 */
enum class ChatStatus { NeedsYou, Error, Working, Unread, Idle }

data class ChatRowState(
    val status: ChatStatus,
    val unread: Boolean,
    /** Rozette yazan sayı; okunmamış ama sayı bilinmiyorsa 1. */
    val unreadCount: Int,
    val needsYou: Boolean,
) {
    companion object {
        val IDLE = ChatRowState(ChatStatus.Idle, unread = false, unreadCount = 0, needsYou = false)
    }
}

fun chatRowState(
    working: Boolean,
    error: Boolean,
    needsYou: Boolean,
    unread: Boolean,
    unreadNotices: Int,
): ChatRowState {
    val isUnread = unread || unreadNotices > 0
    val count = if (isUnread) maxOf(unreadNotices, 1) else 0
    val status = when {
        needsYou -> ChatStatus.NeedsYou
        error -> ChatStatus.Error
        working -> ChatStatus.Working
        isUnread -> ChatStatus.Unread
        else -> ChatStatus.Idle
    }
    return ChatRowState(status, isUnread, count, needsYou)
}

/** Sohbetler listesinin üstündeki tek sıra çip. */
enum class ChatListFilter(val labelTr: String, val labelEn: String) {
    All("Tümü", "All"),
    Unread("Okunmamış", "Unread"),
    NeedsYou("Senden bekliyor", "Needs you"),
    Working("Çalışan", "Working"),
    Pinned("Sabit", "Pinned"),
}

fun chatListMatches(row: DrawerRow, state: ChatRowState, filter: ChatListFilter): Boolean = when (filter) {
    ChatListFilter.All -> true
    ChatListFilter.Unread -> state.unread
    ChatListFilter.NeedsYou -> state.needsYou
    ChatListFilter.Working -> state.status == ChatStatus.Working || row.working
    ChatListFilter.Pinned -> row.pinned
}

/**
 * Süzgeç uygulanmış liste. Giriş sırası (sabit → en yeni) korunur; yalnız
 * "senden bekliyor" olanlar en üste çıkar — en acil iş en üstte görünsün.
 */
fun chatListRows(
    rows: List<DrawerRow>,
    filter: ChatListFilter,
    stateOf: (DrawerRow) -> ChatRowState,
): List<DrawerRow> {
    val matched = rows.filter { chatListMatches(it, stateOf(it), filter) }
    val (urgent, rest) = matched.partition { stateOf(it).needsYou }
    return urgent + rest
}

fun chatListCounts(
    rows: List<DrawerRow>,
    stateOf: (DrawerRow) -> ChatRowState,
): Map<ChatListFilter, Int> {
    val counts = java.util.EnumMap<ChatListFilter, Int>(ChatListFilter::class.java)
    ChatListFilter.entries.forEach { counts[it] = 0 }
    rows.forEach { row ->
        val st = stateOf(row)
        ChatListFilter.entries.forEach { f ->
            if (chatListMatches(row, st, f)) counts[f] = (counts[f] ?: 0) + 1
        }
    }
    return counts
}

/** Çip etiketi: "Okunmamış 4"; Tümü ve 0 sayıda yalnız ad. */
fun chatFilterLabel(filter: ChatListFilter, count: Int, en: Boolean): String {
    val name = if (en) filter.labelEn else filter.labelTr
    return if (filter == ChatListFilter.All || count <= 0) name else "$name $count"
}

/** Rozet metni: 99 üstü "99+". */
fun unreadBadgeText(count: Int): String = if (count > 99) "99+" else count.coerceAtLeast(1).toString()
