package com.hermes.mobile

import com.hermes.mobile.data.SessionReadLogic
import com.hermes.mobile.data.SessionReadState
import com.hermes.mobile.ui.ChatListFilter
import com.hermes.mobile.ui.ChatRowState
import com.hermes.mobile.ui.ChatStatus
import com.hermes.mobile.ui.DrawerRow
import com.hermes.mobile.ui.chatFilterLabel
import com.hermes.mobile.ui.chatListCounts
import com.hermes.mobile.ui.chatListRows
import com.hermes.mobile.ui.chatRowState
import com.hermes.mobile.ui.unreadBadgeText
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

/** Yeni arayüz Faz 1: okunmamış kaydı + tek sohbet listesi süzgeçleri. */
class ChatListPhase1Test {

    private val base = SessionReadState(baseline = 1_000.0)

    @Test
    fun hicGorulmemisEskiOturumOkunmusSayilir() {
        assertFalse(SessionReadLogic.isUnread(base, listOf("a"), lastActivity = 900.0, isOpenNow = false))
    }

    @Test
    fun hicGorulmemisYeniOturumOkunmamis() {
        assertTrue(SessionReadLogic.isUnread(base, listOf("a"), lastActivity = 1_100.0, isOpenNow = false))
    }

    @Test
    fun gorulduktenSonraYeniEtkinlikOkunmamisYapar() {
        val s = SessionReadLogic.markSeen(base, listOf("a"), at = 2_000.0)
        assertFalse(SessionReadLogic.isUnread(s, listOf("a"), lastActivity = 2_001.0, isOpenNow = false))
        assertTrue(SessionReadLogic.isUnread(s, listOf("a"), lastActivity = 2_010.0, isOpenNow = false))
    }

    @Test
    fun acikOturumVeBilinmeyenZamanAsla0kunmamisDegil() {
        assertFalse(SessionReadLogic.isUnread(base, listOf("a"), lastActivity = 5_000.0, isOpenNow = true))
        assertFalse(SessionReadLogic.isUnread(base, listOf("a"), lastActivity = 0.0, isOpenNow = false))
        assertFalse(SessionReadLogic.isUnread(SessionReadState(), listOf("a"), lastActivity = 5_000.0, isOpenNow = false))
    }

    @Test
    fun canliVeKayitKimligiBirlikteSayilir() {
        val s = SessionReadLogic.markSeen(base, listOf("live-1"), at = 3_000.0)
        assertFalse(SessionReadLogic.isUnread(s, listOf("db-1", "live-1"), lastActivity = 2_999.0, isOpenNow = false))
    }

    @Test
    fun markSeenGeriGitmezVeDegismezseAyniNesne() {
        val s = SessionReadLogic.markSeen(base, listOf("a"), at = 3_000.0)
        assertSame(s, SessionReadLogic.markSeen(s, listOf("a"), at = 2_000.0))
        assertEquals(3_000.0, SessionReadLogic.lastSeen(s, listOf("a"))!!, 0.0)
    }

    @Test
    fun okunmadiSayRozetiGeriGetirir() {
        val s = SessionReadLogic.markUnread(SessionReadLogic.markSeen(base, listOf("a"), at = 3_000.0), listOf("a"))
        assertTrue(SessionReadLogic.isUnread(s, listOf("a"), lastActivity = 2_500.0, isOpenNow = false))
    }

    @Test
    fun budamaEnYenileriTutar() {
        val many = (1..(SessionReadLogic.MAX_ENTRIES + 10)).associate { "k$it" to it.toDouble() }
        val pruned = SessionReadLogic.prune(many)
        assertEquals(SessionReadLogic.MAX_ENTRIES, pruned.size)
        assertFalse("k1" in pruned)
        assertTrue("k${SessionReadLogic.MAX_ENTRIES + 10}" in pruned)
    }

    @Test
    fun durumOnceligi() {
        assertEquals(ChatStatus.NeedsYou, chatRowState(working = true, error = true, needsYou = true, unread = true, unreadNotices = 0).status)
        assertEquals(ChatStatus.Error, chatRowState(working = true, error = true, needsYou = false, unread = true, unreadNotices = 0).status)
        assertEquals(ChatStatus.Working, chatRowState(working = true, error = false, needsYou = false, unread = true, unreadNotices = 0).status)
        assertEquals(ChatStatus.Unread, chatRowState(working = false, error = false, needsYou = false, unread = false, unreadNotices = 2).status)
        assertEquals(ChatStatus.Idle, chatRowState(working = false, error = false, needsYou = false, unread = false, unreadNotices = 0).status)
    }

    @Test
    fun rozetSayisi() {
        assertEquals(1, chatRowState(false, false, false, unread = true, unreadNotices = 0).unreadCount)
        assertEquals(3, chatRowState(false, false, false, unread = true, unreadNotices = 3).unreadCount)
        assertEquals(0, chatRowState(false, false, false, unread = false, unreadNotices = 0).unreadCount)
        assertEquals("99+", unreadBadgeText(150))
        assertEquals("1", unreadBadgeText(0))
    }

    private fun row(key: String, pinned: Boolean = false, working: Boolean = false) = DrawerRow(
        key = key, liveId = "", dbId = key, title = key, preview = "", epochSeconds = 0.0,
        dot = "", working = working, pinned = pinned, archived = false, current = false, liveSession = null,
    )

    @Test
    fun suzgecVeSiralama() {
        val rows = listOf(row("a", pinned = true), row("b"), row("c", working = true), row("d"))
        val states = mapOf(
            "a" to ChatRowState.IDLE,
            "b" to chatRowState(false, false, false, unread = true, unreadNotices = 0),
            "c" to chatRowState(true, false, false, unread = false, unreadNotices = 0),
            "d" to chatRowState(false, false, needsYou = true, unread = false, unreadNotices = 0),
        )
        val stateOf = { r: DrawerRow -> states.getValue(r.key) }

        assertEquals(listOf("d", "a", "b", "c"), chatListRows(rows, ChatListFilter.All, stateOf).map { it.key })
        assertEquals(listOf("b"), chatListRows(rows, ChatListFilter.Unread, stateOf).map { it.key })
        assertEquals(listOf("d"), chatListRows(rows, ChatListFilter.NeedsYou, stateOf).map { it.key })
        assertEquals(listOf("c"), chatListRows(rows, ChatListFilter.Working, stateOf).map { it.key })
        assertEquals(listOf("a"), chatListRows(rows, ChatListFilter.Pinned, stateOf).map { it.key })

        val counts = chatListCounts(rows, stateOf)
        assertEquals(4, counts[ChatListFilter.All])
        assertEquals(1, counts[ChatListFilter.Unread])
        assertEquals(1, counts[ChatListFilter.NeedsYou])
    }

    @Test
    fun cipEtiketi() {
        assertEquals("Tümü", chatFilterLabel(ChatListFilter.All, 12, en = false))
        assertEquals("Okunmamış 4", chatFilterLabel(ChatListFilter.Unread, 4, en = false))
        assertEquals("Needs you", chatFilterLabel(ChatListFilter.NeedsYou, 0, en = true))
    }
}
