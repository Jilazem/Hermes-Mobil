package com.hermes.mobile

import com.hermes.mobile.data.AttentionSnapshot
import com.hermes.mobile.data.MorningBriefLogic
import com.hermes.mobile.data.MorningBriefScheduler
import com.hermes.mobile.data.TodoItem
import com.hermes.mobile.data.db.ProjectEntity
import com.hermes.mobile.ui.DrawerRow
import com.hermes.mobile.ui.GlobalSearch
import com.hermes.mobile.ui.SearchKind
import com.hermes.mobile.widget.AttentionWidgetText
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.time.LocalDateTime
import java.time.ZoneId

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class Phase5Test {
    private val zone = ZoneId.of("Europe/Istanbul")
    private fun at(h: Int, m: Int, day: Int = 26) = LocalDateTime.of(2026, 12, day, h, m).atZone(zone).toInstant().toEpochMilli()

    private fun row(id: String, title: String, preview: String = "") = DrawerRow(
        key = id, liveId = "", dbId = id, title = title, preview = preview, epochSeconds = 1.0,
        dot = "", working = false, pinned = false, archived = false, current = false, liveSession = null,
    )

    @Test fun `sabah ozeti 08_30 ile 12 arasinda gunde bir kez`() {
        assertFalse(MorningBriefLogic.shouldPost(at(8, 29), "", zone))
        assertTrue(MorningBriefLogic.shouldPost(at(8, 30), "", zone))
        assertFalse("aynı gün ikinci kez yok", MorningBriefLogic.shouldPost(at(9, 0), "2026-12-26", zone))
        assertTrue("ertesi gün yeniden", MorningBriefLogic.shouldPost(at(9, 0, day = 27), "2026-12-26", zone))
        assertFalse("öğleden sonra bayat", MorningBriefLogic.shouldPost(at(13, 0), "", zone))
    }

    @Test fun `sabah ozeti metni bos gunde gonderilmez`() {
        val zero = AttentionSnapshot.Counts(0, 0, 0, 0)
        assertNull(MorningBriefLogic.text(zero, 0, emptyList(), zone))
        val t = MorningBriefLogic.text(
            AttentionSnapshot.Counts(2, 5, 1, 0), 12,
            listOf(MorningBriefLogic.Hearing("Korkuteli 2026/38", at(10, 0, day = 30))), zone,
        )!!
        assertTrue(t, t.contains("2 senden bekliyor") && t.contains("5 okunmamış") && t.contains("12 Akış kaydı"))
        assertTrue(t, t.contains("Duruşma: Korkuteli 2026/38 30.12"))
    }

    @Test fun `sabah ozeti varsayilan kapali`() {
        val app = RuntimeEnvironment.getApplication()
        assertFalse(MorningBriefScheduler.isEnabled(app))
    }

    @Test fun `widget metinleri`() {
        assertEquals("Senden bekleyen yok", AttentionWidgetText.headline(AttentionSnapshot.Counts(0, 0, 0, 0)))
        assertEquals("Her şey yolunda", AttentionWidgetText.detail(AttentionSnapshot.Counts(0, 0, 0, 0)))
        assertEquals("3 senden bekliyor", AttentionWidgetText.headline(AttentionSnapshot.Counts(3, 4, 1, 0)))
        assertEquals("4 okunmamış · 1 çalışıyor", AttentionWidgetText.detail(AttentionSnapshot.Counts(3, 4, 1, 0)))
    }

    @Test fun `anlik sayilar yazilir ve okunur`() {
        val app = RuntimeEnvironment.getApplication()
        AttentionSnapshot.write(app, 2, 7, 1, nowMs = 1000L)
        val c = AttentionSnapshot.read(app)
        assertEquals(listOf(2, 7, 1), listOf(c.needsYou, c.unread, c.working))
    }

    @Test fun `tek arama turkce harfleri katlar ve her kelimeyi arar`() {
        val rows = listOf(row("s1", "Korkuteli ek rapor", "Duruşma tarihi geldi"), row("s2", "Banka ekstresi"))
        val projects = listOf(
            ProjectEntity(id = "p1", domain = "Adliye", name = "Mamatlar 197/1", caseCourt = "Korkuteli 4. AHM", caseNumber = "2026/38 E"),
        )
        val todos = listOf(TodoItem(text = "Bilirkişi ücretini sor"))
        val r1 = GlobalSearch.search("durusma korkuteli", rows, projects, todos)
        assertEquals(listOf("s1"), r1[SearchKind.Session]?.map { it.id })
        val r2 = GlobalSearch.search("2026/38", rows, projects, todos)
        assertEquals(listOf("p1"), r2[SearchKind.Project]?.map { it.id })
        val r3 = GlobalSearch.search("bilirkisi", rows, projects, todos)
        assertEquals(1, r3[SearchKind.Todo]?.size)
        assertTrue(GlobalSearch.search("   ", rows, projects, todos).isEmpty())
        // Projeye bağlı sohbet proje adıyla da bulunur.
        val r4 = GlobalSearch.search("mamatlar", rows, projects, todos, mapOf("s2" to "p1"))
        assertEquals(listOf("s2"), r4[SearchKind.Session]?.map { it.id })
    }
}
