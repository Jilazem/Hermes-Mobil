package com.hermes.mobile

import com.hermes.mobile.data.TodoLogic
import com.hermes.mobile.ui.ChatRowState
import com.hermes.mobile.ui.DrawerRow
import com.hermes.mobile.ui.chatRowState
import com.hermes.mobile.ui.todayBadgeCount
import com.hermes.mobile.ui.todaySections
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Yeni arayüz Faz 2: Bugün bölümleri + yapılacaklar mantığı. */
class TodayPhase2Test {

    private fun row(key: String, epoch: Double) = DrawerRow(
        key = key, liveId = "", dbId = key, title = key, preview = "", epochSeconds = epoch,
        dot = "", working = false, pinned = false, archived = false, current = false, liveSession = null,
    )

    @Test
    fun bolumlerVeOncelik() {
        val rows = listOf(row("a", 1.0), row("b", 3.0), row("c", 2.0), row("d", 4.0), row("e", 5.0), row("f", 6.0))
        val states = mapOf(
            "a" to chatRowState(working = true, error = false, needsYou = true, unread = true, unreadNotices = 0),
            "b" to chatRowState(working = true, error = true, needsYou = false, unread = false, unreadNotices = 0),
            "c" to chatRowState(working = true, error = false, needsYou = false, unread = true, unreadNotices = 0),
            "d" to chatRowState(working = false, error = false, needsYou = false, unread = true, unreadNotices = 0),
            "e" to chatRowState(working = false, error = false, needsYou = false, unread = false, unreadNotices = 2),
            "f" to ChatRowState.IDLE,
        )
        val s = todaySections(rows) { states.getValue(it.key) }
        assertEquals(listOf("a"), s.needsYou.map { it.key })
        assertEquals(listOf("b"), s.errors.map { it.key })
        assertEquals(listOf("c"), s.working.map { it.key })
        assertEquals(listOf("e", "d"), s.unread.map { it.key })
        assertFalse(s.isEmpty)
        assertTrue(todaySections(listOf(row("f", 1.0))) { ChatRowState.IDLE }.isEmpty)
    }

    @Test
    fun rozet() {
        assertEquals(2, todayBadgeCount(pendingApprovals = 2, needsYouRows = 1))
        assertEquals(0, todayBadgeCount(0, 0))
    }

    @Test
    fun yapilacakEkleBosVeKirp() {
        val a = TodoLogic.add(emptyList(), "  rapor   ek   yaz  ", now = 10L, id = "1")
        assertEquals("rapor ek yaz", a.single().text)
        assertEquals(a, TodoLogic.add(a, "   ", now = 11L))
        val long = TodoLogic.add(emptyList(), "x".repeat(TodoLogic.MAX_TEXT + 50), now = 1L)
        assertEquals(TodoLogic.MAX_TEXT, long.single().text.length)
    }

    @Test
    fun yapilacakBitirGeriAlSil() {
        var items = TodoLogic.add(emptyList(), "bir", now = 1L, id = "1")
        items = TodoLogic.add(items, "iki", now = 2L, id = "2", sessionId = "s1", sessionTitle = "Korkuteli")
        assertEquals(listOf("2", "1"), TodoLogic.open(items).map { it.id })
        items = TodoLogic.toggle(items, "1", now = 5L)
        assertEquals(listOf("2"), TodoLogic.open(items).map { it.id })
        assertEquals(listOf("1"), TodoLogic.done(items).map { it.id })
        items = TodoLogic.toggle(items, "1", now = 6L)
        assertTrue(TodoLogic.done(items).isEmpty())
        items = TodoLogic.remove(items, "2")
        assertEquals(listOf("1"), items.map { it.id })
    }

    @Test
    fun bitenlerBudanir() {
        var items = emptyList<com.hermes.mobile.data.TodoItem>()
        repeat(TodoLogic.KEEP_DONE + 5) { i -> items = TodoLogic.add(items, "t$i", now = i.toLong(), id = "id$i") }
        repeat(TodoLogic.KEEP_DONE + 5) { i -> items = TodoLogic.toggle(items, "id$i", now = 100L + i) }
        assertEquals(TodoLogic.KEEP_DONE, TodoLogic.done(items).size)
        assertFalse(items.any { it.id == "id0" })
    }
}
