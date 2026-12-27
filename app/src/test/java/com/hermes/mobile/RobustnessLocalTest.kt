package com.hermes.mobile

import android.content.ComponentName
import android.content.Intent
import android.content.pm.ActivityInfo
import android.database.sqlite.SQLiteDatabase
import com.google.crypto.tink.KeyTemplates
import com.google.crypto.tink.KeysetHandle
import com.google.crypto.tink.aead.AeadConfig
import com.hermes.mobile.car.CarEntryActivity
import com.hermes.mobile.data.LiveSession
import com.hermes.mobile.data.OutboxFileSource
import com.hermes.mobile.data.PersistentOutboxStore
import com.hermes.mobile.data.PhoneCommandGate
import com.hermes.mobile.data.PhoneIntent
import com.hermes.mobile.data.SecretStore
import com.hermes.mobile.data.SessionMessage
import com.hermes.mobile.data.TurnRecovery
import com.hermes.mobile.data.db.HermesDatabase
import java.io.File
import java.util.Base64
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class RobustnessLocalTest {
    @get:Rule val tmp = TemporaryFolder()

    // ── Kuyruk ──

    private fun store(root: File): PersistentOutboxStore {
        AeadConfig.register()
        val keys = KeysetHandle.generateNew(KeyTemplates.get("AES256_GCM"))
        return PersistentOutboxStore(SecretStore.createForTest(File(tmp.root, "o.preferences_pb"), keys), root)
    }

    @Test fun `queued message owns its files until it is delivered`() {
        val root = File(tmp.root, "outbox"); val box = store(root)
        val cache = File(tmp.root, "paylasilan.pdf").apply { writeText("rapor") }
        val item = box.enqueue("p", "s", false, "", id = "m1", files = listOf(
            OutboxFileSource("Rapor.pdf", localPath = cache.path, mime = "application/pdf"),
            OutboxFileSource("foto.jpg", contentBase64 = Base64.getEncoder().encodeToString(byteArrayOf(1, 2, 3)), isImage = true),
        ))
        assertFalse("önbellekteki kopya taşınmalı", cache.exists())
        assertEquals("rapor", File(item.attachments[0].path).readText())
        assertArrayEquals(byteArrayOf(1, 2, 3), File(item.attachments[1].path).readBytes())
        assertEquals("[Rapor.pdf] [foto.jpg]", item.displayText)
        assertEquals(item, box.get("m1"))
        box.update("m1") { it.copy(attempts = 1, preparedPrompt = "hazır metin") }
        assertEquals("hazır metin", box.get("m1")!!.preparedPrompt)
        assertTrue(box.remove("m1"))
        assertFalse(File(root, "m1").exists())
    }

    @Test fun `missing file stops queueing and leaves the others in place`() {
        val box = store(File(tmp.root, "outbox"))
        val ok = File(tmp.root, "a.txt").apply { writeText("a") }
        assertTrue(runCatching {
            box.enqueue("p", "s", false, "bak", files = listOf(
                OutboxFileSource("a.txt", localPath = ok.path), OutboxFileSource("yok.txt", localPath = "/yok/yok.txt")))
        }.isFailure)
        assertEquals("a", ok.readText())
        assertTrue(box.list().isEmpty())
    }

    @Test fun `tried or refused messages are not resent blindly`() {
        val item = store(File(tmp.root, "outbox")).enqueue("p", "s", false, "x")
        assertTrue(item.autoSendable(dedupes = false))
        assertTrue(item.copy(attempts = 1).autoSendable(dedupes = true))
        assertFalse(item.copy(attempts = 1).autoSendable(dedupes = false))
        assertFalse(item.copy(refusal = "ret").autoSendable(dedupes = true))
    }

    @Test fun `long prompt is stored whole`() {
        val text = "a".repeat(60_000)
        assertEquals(60_000, store(File(tmp.root, "outbox")).enqueue("p", "s", false, text).text.length)
    }

    // ── Süren tur ──

    private fun m(role: String, text: String) = SessionMessage(role = role, content = text)

    @Test fun `previous answer does not end a running turn`() {
        val rows = listOf(LiveSession(id = "s", status = "working"))
        assertEquals(TurnRecovery.Server.Running, TurnRecovery.server(rows, setOf("s")))
        assertEquals(TurnRecovery.Server.Idle, TurnRecovery.server(emptyList(), setOf("s")))
        assertEquals(TurnRecovery.Server.Unknown, TurnRecovery.server(null, setOf("s")))
        val history = listOf(m("user", "1"), m("assistant", "eski"), m("user", "2"))
        assertEquals(TurnRecovery.Decision.KeepWaiting, TurnRecovery.decide(TurnRecovery.Server.Running, history))
        assertEquals(TurnRecovery.Decision.KeepWaiting, TurnRecovery.decide(TurnRecovery.Server.Unknown, history))
        assertEquals(TurnRecovery.Decision.Stopped, TurnRecovery.decide(TurnRecovery.Server.Idle, history))
        assertEquals(TurnRecovery.Decision.Finished("yeni"),
            TurnRecovery.decide(TurnRecovery.Server.Idle, history + m("assistant", "yeni")))
        assertEquals(TurnRecovery.Decision.KeepWaiting, TurnRecovery.decide(TurnRecovery.Server.Idle, null))
    }

    // ── Veritabanı ──

    private val v1 = listOf(
        "CREATE TABLE `feed_items` (`id` TEXT NOT NULL, `source` TEXT NOT NULL, `author` TEXT NOT NULL, `handle` TEXT NOT NULL, `title` TEXT NOT NULL, `summary` TEXT NOT NULL, `thread_text` TEXT NOT NULL, `media_type` TEXT NOT NULL, `image_urls_json` TEXT NOT NULL, `source_url` TEXT NOT NULL, `session_id` TEXT, `page_key` TEXT NOT NULL, `published_at_ms` INTEGER NOT NULL, `saved` INTEGER NOT NULL, `dismissed` INTEGER NOT NULL, `updated_at_ms` INTEGER NOT NULL, PRIMARY KEY(`id`))",
        "CREATE INDEX `index_feed_items_source_dismissed_published_at_ms` ON `feed_items` (`source`, `dismissed`, `published_at_ms`)",
        "CREATE INDEX `index_feed_items_saved_dismissed_published_at_ms` ON `feed_items` (`saved`, `dismissed`, `published_at_ms`)",
        "CREATE VIRTUAL TABLE `feed_items_fts` USING FTS4(`author` TEXT NOT NULL, `handle` TEXT NOT NULL, `title` TEXT NOT NULL, `summary` TEXT NOT NULL, `thread_text` TEXT NOT NULL, content=`feed_items`)",
        "CREATE TABLE `projects` (`id` TEXT NOT NULL, `domain` TEXT NOT NULL, `parent_project_id` TEXT, `name` TEXT NOT NULL, `description` TEXT NOT NULL, `system_note` TEXT NOT NULL, `default_model` TEXT NOT NULL, `default_profile` TEXT NOT NULL, `workspace_path` TEXT NOT NULL, `pinned` INTEGER NOT NULL, `created_at_ms` INTEGER NOT NULL, `updated_at_ms` INTEGER NOT NULL, PRIMARY KEY(`id`))",
        "CREATE INDEX `index_projects_domain_pinned_updated_at_ms` ON `projects` (`domain`, `pinned`, `updated_at_ms`)",
        "CREATE INDEX `index_projects_parent_project_id` ON `projects` (`parent_project_id`)",
        "CREATE TABLE `session_project_map` (`session_id` TEXT NOT NULL, `project_id` TEXT NOT NULL, `assigned_at_ms` INTEGER NOT NULL, PRIMARY KEY(`session_id`))",
        "CREATE INDEX `index_session_project_map_project_id` ON `session_project_map` (`project_id`)",
        "CREATE TABLE room_master_table (id INTEGER PRIMARY KEY,identity_hash TEXT)",
        "INSERT INTO room_master_table (id,identity_hash) VALUES(42, '76c487d06a24d1ef37675714854c70f5')",
        "INSERT INTO projects VALUES('p_1','Adliye',NULL,'Dosya','','özel not','','','',1,1,1)",
        "INSERT INTO projects VALUES('sub-1','Adliye','p_1','Alt','','alt not','','','',0,1,1)",
        "INSERT INTO session_project_map VALUES('sohbet','sub-1',5)",
        "INSERT INTO feed_items VALUES('x1','x','a','h','başlık','özet','','none','[]','',NULL,'',1,1,0,1)",
    )

    @Test fun `phone database moves to the new version with every row and a backup`() = runBlocking {
        val app = RuntimeEnvironment.getApplication()
        val name = "gecis.db"
        val file = app.getDatabasePath(name).apply { parentFile!!.mkdirs() }
        SQLiteDatabase.openOrCreateDatabase(file, null).use { db -> v1.forEach(db::execSQL); db.version = 1 }
        val backup = HermesDatabase.backupBeforeMigration(app, name)
        assertTrue(File(backup!!, name).length() > 0)
        val room = HermesDatabase.open(app, name)
        try {
            val dao = room.projectDao()
            val rows = dao.observeAll().first()
            assertEquals(setOf("p_1", "sub-1"), rows.map { it.id }.toSet())
            assertTrue(rows.none { it.archived })
            assertEquals("özel not", rows.first { it.id == "p_1" }.systemNote)
            assertEquals("sub-1", dao.observeSessionMappings().first().single().projectId)
            room.openHelper.readableDatabase.query("SELECT COUNT(*) FROM feed_items WHERE saved = 1").use { it.moveToFirst(); assertEquals(1, it.getInt(0)) }
            // Arşivlenen proje gizlenir ama satırları durur ve geri gelir.
            dao.setArchivedWithChildren("p_1", true)
            assertTrue(dao.observeAll().first().isEmpty())
            assertTrue(dao.observeSessionMappings().first().isEmpty())
            assertEquals(2, dao.listAllOnce().size)
            dao.setArchivedWithChildren("p_1", false)
            assertEquals(2, dao.observeAll().first().size)
            assertEquals(1, dao.observeSessionMappings().first().size)
        } finally { room.close() }
        assertNull("geçmiş sürüm yoksa yedek alınmaz", HermesDatabase.backupBeforeMigration(app, name).takeIf { it != backup })
    }

    // ── Telefon komutu ──

    @Test fun `work requests reach the agent`() {
        listOf(
            "Hermes mobilde bildirim gelmiyor, düzelt", "Gece işini başlat", "Testleri çalıştır", "Yeni bir proje aç",
            "Mesaj kutusunu düzelt", "Makro bölümünü sadeleştir", "Bilirkişi raporu için randevu tarihini rapora yaz",
            "Takvim ekranını yeniden tasarla", "Tapu maliğinin telefonu dosyada yok", "Bildirim ekranını düzelt",
            "Batarya raporunu hazırla", "Ses modülünü kapat ve yeniden yaz", "Salon lambasını yak",
            "internette emsal kararları araştır", "Wifi ayarlarını açan kodu düzelt", "Takvimde yarınki duruşmayı taşı",
            "Projede hangi ağ kullanılıyor", "Müziği durduran kodu bul",
        ).forEach { assertNull(it, PhoneIntent.parse(it)) }
    }

    @Test fun `installed app names still open`() {
        val before = PhoneIntent.installedApp
        try {
            assertNull(PhoneIntent.parse("Testleri başlat"))
            PhoneIntent.installedApp = { PhoneIntent.appKey(it) == "bankam" }
            assertEquals("phone_open_app", PhoneIntent.parse("Bankam'ı aç")?.tool)
        } finally { PhoneIntent.installedApp = before }
    }

    @Test fun `message to a person is never sent without asking`() {
        val said = "Mehmet'e raporun hazır olduğunu yaz"
        val ask = PhoneCommandGate.resolve("a", said, nowMs = 1_000) as PhoneCommandGate.Result.Ask
        assertTrue(ask.question.contains("Mehmet")); assertTrue(ask.question.contains("raporun hazır olduğunu"))
        // Başka sohbetteki "evet" bu mesajı göndermez.
        assertEquals(PhoneCommandGate.Result.None, PhoneCommandGate.resolve("b", "evet", nowMs = 2_000))
        assertEquals("phone_reply", (PhoneCommandGate.resolve("a", "Evet, gönder".replace(",", ""), nowMs = 3_000) as PhoneCommandGate.Result.Run).action.tool)
        // Bir onay bir kez geçer; araya başka söz girerse ya da süre dolarsa düşer.
        assertEquals(PhoneCommandGate.Result.None, PhoneCommandGate.resolve("a", "evet", nowMs = 4_000))
        PhoneCommandGate.resolve("a", said, nowMs = 5_000)
        assertEquals(PhoneCommandGate.Result.None, PhoneCommandGate.resolve("a", "bugün hava güzel", nowMs = 6_000))
        assertEquals(PhoneCommandGate.Result.None, PhoneCommandGate.resolve("a", "evet", nowMs = 7_000))
        PhoneCommandGate.resolve("a", said, nowMs = 8_000)
        assertEquals(PhoneCommandGate.Result.None, PhoneCommandGate.resolve("a", "evet", nowMs = 200_000))
        PhoneCommandGate.resolve("a", said, nowMs = 300_000)
        assertTrue(PhoneCommandGate.resolve("a", "vazgeç", nowMs = 301_000) is PhoneCommandGate.Result.Dropped)
        assertEquals("phone_flashlight", (PhoneCommandGate.resolve("a", "feneri aç") as PhoneCommandGate.Result.Run).action.tool)
    }

    // ── Tek kopya ──

    @Test fun `phone screen has one instance and the car icon has its own entry`() {
        val app = RuntimeEnvironment.getApplication()
        val main = app.packageManager.getActivityInfo(ComponentName(app, MainActivity::class.java), 0)
        assertEquals(ActivityInfo.LAUNCH_SINGLE_TASK, main.launchMode)
        val car = app.packageManager.getActivityInfo(ComponentName(app, CarEntryActivity::class.java), 0)
        assertTrue(car.exported)
        assertNotEquals(main.taskAffinity, car.taskAffinity)
        val activity = Robolectric.buildActivity(CarEntryActivity::class.java,
            Intent(app, CarEntryActivity::class.java).addCategory("android.intent.category.CAR_LAUNCHER")).create().get()
        assertTrue(activity.isFinishing)
        assertEquals("com.hermes.mobile.car.ParkedMolaActivity", shadowOf(activity).nextStartedActivity.component?.className)
    }
}
