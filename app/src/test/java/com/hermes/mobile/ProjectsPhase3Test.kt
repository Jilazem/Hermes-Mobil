package com.hermes.mobile

import android.database.sqlite.SQLiteDatabase
import com.hermes.mobile.data.PendingProjectMovesLogic
import com.hermes.mobile.data.ProjectRepository
import com.hermes.mobile.data.db.HermesDatabase
import com.hermes.mobile.data.db.ProjectEntity
import com.hermes.mobile.ui.ChatRowState
import com.hermes.mobile.ui.ChatStatus
import com.hermes.mobile.ui.DrawerRow
import com.hermes.mobile.ui.ProjectCaseLogic
import com.hermes.mobile.ui.projectAttention
import java.io.File
import java.util.TimeZone
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ProjectsPhase3Test {

    private val ist = TimeZone.getTimeZone("Europe/Istanbul")

    private val v2 = listOf(
        "CREATE TABLE `feed_items` (`id` TEXT NOT NULL, `source` TEXT NOT NULL, `author` TEXT NOT NULL, `handle` TEXT NOT NULL, `title` TEXT NOT NULL, `summary` TEXT NOT NULL, `thread_text` TEXT NOT NULL, `media_type` TEXT NOT NULL, `image_urls_json` TEXT NOT NULL, `source_url` TEXT NOT NULL, `session_id` TEXT, `page_key` TEXT NOT NULL, `published_at_ms` INTEGER NOT NULL, `saved` INTEGER NOT NULL, `dismissed` INTEGER NOT NULL, `updated_at_ms` INTEGER NOT NULL, PRIMARY KEY(`id`))",
        "CREATE INDEX `index_feed_items_source_dismissed_published_at_ms` ON `feed_items` (`source`, `dismissed`, `published_at_ms`)",
        "CREATE INDEX `index_feed_items_saved_dismissed_published_at_ms` ON `feed_items` (`saved`, `dismissed`, `published_at_ms`)",
        "CREATE VIRTUAL TABLE `feed_items_fts` USING FTS4(`author` TEXT NOT NULL, `handle` TEXT NOT NULL, `title` TEXT NOT NULL, `summary` TEXT NOT NULL, `thread_text` TEXT NOT NULL, content=`feed_items`)",
        "CREATE TABLE `projects` (`id` TEXT NOT NULL, `domain` TEXT NOT NULL, `parent_project_id` TEXT, `name` TEXT NOT NULL, `description` TEXT NOT NULL, `system_note` TEXT NOT NULL, `default_model` TEXT NOT NULL, `default_profile` TEXT NOT NULL, `workspace_path` TEXT NOT NULL, `pinned` INTEGER NOT NULL, `created_at_ms` INTEGER NOT NULL, `updated_at_ms` INTEGER NOT NULL, `archived` INTEGER NOT NULL DEFAULT 0, PRIMARY KEY(`id`))",
        "CREATE INDEX `index_projects_domain_pinned_updated_at_ms` ON `projects` (`domain`, `pinned`, `updated_at_ms`)",
        "CREATE INDEX `index_projects_parent_project_id` ON `projects` (`parent_project_id`)",
        "CREATE TABLE `session_project_map` (`session_id` TEXT NOT NULL, `project_id` TEXT NOT NULL, `assigned_at_ms` INTEGER NOT NULL, PRIMARY KEY(`session_id`))",
        "CREATE INDEX `index_session_project_map_project_id` ON `session_project_map` (`project_id`)",
        "CREATE TABLE room_master_table (id INTEGER PRIMARY KEY,identity_hash TEXT)",
        "INSERT INTO room_master_table (id,identity_hash) VALUES(42, 'f4250e111fb8c26862aba3cc82d34add')",
        "INSERT INTO projects VALUES('p_1','Kişisel',NULL,'Dosya','','özel not','','','',1,1,1,0)",
        "INSERT INTO projects VALUES('sub-1','Kişisel','p_1','Alt','','alt not','','','',0,1,1,0)",
        "INSERT INTO session_project_map VALUES('sohbet','sub-1',5)",
        "INSERT INTO feed_items VALUES('x1','x','a','h','başlık','özet','','none','[]','',NULL,'',1,1,0,1)",
    )

    @Test fun `v2 veritabani v3'e her satiriyla ve yedekle gecer`() = runBlocking {
        val app = RuntimeEnvironment.getApplication()
        val name = "gecis3.db"
        val file = app.getDatabasePath(name).apply { parentFile!!.mkdirs() }
        SQLiteDatabase.openOrCreateDatabase(file, null).use { db -> v2.forEach(db::execSQL); db.version = 2 }
        val backup = HermesDatabase.backupBeforeMigration(app, name)
        assertTrue(File(backup!!, name).length() > 0)
        val room = HermesDatabase.open(app, name)
        try {
            val dao = room.projectDao()
            val rows = dao.observeAll().first()
            assertEquals(setOf("p_1", "sub-1"), rows.map { it.id }.toSet())
            val p1 = rows.first { it.id == "p_1" }
            assertEquals("özel not", p1.systemNote)
            assertFalse(p1.domainLocked)
            assertEquals("", p1.caseCourt)
            assertEquals(0L, p1.hearingAtMs)
            assertEquals("sub-1", dao.observeSessionMappings().first().single().projectId)
            room.openHelper.readableDatabase.query("SELECT COUNT(*) FROM feed_items WHERE saved = 1").use { it.moveToFirst(); assertEquals(1, it.getInt(0)) }
            // Yeni alanlar yazılıp okunur.
            dao.upsert(p1.copy(caseCourt = "Korkuteli 4. AHM", caseNumber = "2026/38 E", hearingAtMs = 123L, domainLocked = true))
            val again = dao.getById("p_1")!!
            assertEquals("Korkuteli 4. AHM", again.caseCourt)
            assertTrue(again.domainLocked)
            assertEquals(1, dao.observeUpcomingHearings(100L).first().size)
        } finally { room.close() }
    }

    private fun proj(domain: String, locked: Boolean) =
        ProjectEntity(id = "p_x", domain = domain, name = "UYAP Plus raporlar", domainLocked = locked)

    @Test fun `kullanicinin sectigi alan esitlemede degismez`() {
        assertEquals("Adliye", ProjectRepository.resolveSyncedDomain(null, "Adliye"))
        // Kilitsiz Kişisel: ilk yerleşimin boş hali, daha iyi tahminle güncellenir (eski davranış).
        assertEquals("Adliye", ProjectRepository.resolveSyncedDomain(proj("Kişisel", locked = false), "Adliye"))
        // Kullanıcı Kişisel seçti: kalır.
        assertEquals("Kişisel", ProjectRepository.resolveSyncedDomain(proj("Kişisel", locked = true), "Adliye"))
        assertEquals("Medya", ProjectRepository.resolveSyncedDomain(proj("Medya", locked = false), "Adliye"))
    }

    @Test fun `bekleyen tasimalar - yalniz Mac projeleri ve cikarma Mac'e yazilir`() {
        assertTrue(PendingProjectMovesLogic.needsRemote("p_abc"))
        assertTrue(PendingProjectMovesLogic.needsRemote(null))
        assertFalse(PendingProjectMovesLogic.needsRemote("sub-1"))
        assertFalse(PendingProjectMovesLogic.needsRemote("prj-1"))
        var list = PendingProjectMovesLogic.add(emptyList(), "s1", "p_a", now = 10)
        list = PendingProjectMovesLogic.add(list, "s1", "p_b", now = 20)
        assertEquals(1, list.size)
        assertEquals("p_b", list.single().projectId)
        assertEquals(10L, list.single().since)
        assertEquals(2, list.single().attempts)
        assertTrue(PendingProjectMovesLogic.remove(list, "s1").isEmpty())
    }

    @Test fun `durusma tarihi okunur, bicimlenir, hatali olan reddedilir`() {
        val d = ProjectCaseLogic.parseHearing("18.02.2027", ist)!!
        assertEquals("18.02.2027", ProjectCaseLogic.formatHearing(d, ist))
        val t = ProjectCaseLogic.parseHearing("18.02.2027 10:30", ist)!!
        assertEquals("18.02.2027 10:30", ProjectCaseLogic.formatHearing(t, ist))
        assertEquals(d, ProjectCaseLogic.parseHearing("2027-02-18", ist))
        assertEquals(0L, ProjectCaseLogic.parseHearing("  ", ist))
        assertNull(ProjectCaseLogic.parseHearing("31.02.2027", ist))
        assertNull(ProjectCaseLogic.parseHearing("yarın", ist))
        assertEquals(
            "Korkuteli 4. AHM · 2026/38 E · duruşma 18.02.2027",
            ProjectCaseLogic.summaryLine("Korkuteli 4. AHM", "2026/38 E", d, ist),
        )
        assertEquals("", ProjectCaseLogic.summaryLine("", "", 0L, ist))
    }

    @Test fun `yaklasan durusmalar 30 gun icinde, yakin olan once`() {
        val now = ProjectCaseLogic.parseHearing("25.12.2026 12:00", ist)!!
        fun p(id: String, date: String, archived: Boolean = false) = ProjectEntity(
            id = id, domain = "Adliye", name = id, archived = archived,
            hearingAtMs = ProjectCaseLogic.parseHearing(date, ist)!!,
        )
        val list = listOf(
            p("uzak", "18.02.2027"), p("yakin", "27.12.2026"), p("bugun", "25.12.2026 09:00"),
            p("gecmis", "20.12.2026"), p("gizli", "28.12.2026", archived = true),
        )
        assertEquals(listOf("bugun", "yakin"), ProjectCaseLogic.upcomingHearings(list, now, ist).map { it.id })
        assertEquals("bugün", ProjectCaseLogic.daysLeftLabel(list[2].hearingAtMs, now, ist))
        assertEquals("2 gün sonra", ProjectCaseLogic.daysLeftLabel(list[1].hearingAtMs, now, ist))
    }

    @Test fun `proje karti dikkat sayilari`() {
        val rows = listOf(row("a"), row("b"), row("c"))
        val states = mapOf(
            "a" to ChatRowState(ChatStatus.NeedsYou, unread = true, unreadCount = 2, needsYou = true),
            "b" to ChatRowState(ChatStatus.Unread, unread = true, unreadCount = 1, needsYou = false),
        )
        val att = projectAttention(rows) { states[it.key] ?: ChatRowState.IDLE }
        assertEquals(1, att.needsYou)
        assertEquals(2, att.unread)
    }

    private fun row(key: String) = DrawerRow(
        key = key, liveId = "", dbId = key, title = key, preview = "", epochSeconds = 0.0,
        dot = "", working = false, pinned = false, archived = false, current = false, liveSession = null,
    )
}
