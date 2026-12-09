package com.hermes.mobile.data

import androidx.room.Room
import com.hermes.mobile.data.db.FeedItemEntity
import com.hermes.mobile.data.db.HermesDatabase
import com.hermes.mobile.data.db.ProjectEntity
import com.hermes.mobile.data.db.SessionProjectMapEntity
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class HermesDatabaseTest {

    private lateinit var db: HermesDatabase

    @Before
    fun setUp() {
        val ctx = RuntimeEnvironment.getApplication()
        db = HermesDatabase.inMemory(ctx)
    }

    @After
    fun tearDown() {
        db.close()
    }

    @Test
    fun upsertFreshItemsKullaniciBayraklariniKorumali() = runBlocking {
        val dao = db.feedDao()
        val first = FeedItemEntity(
            id = "x-1",
            source = "x",
            author = "OpenAI",
            handle = "@OpenAI",
            title = "Yeni sürüm",
            summary = "İlk özet",
            publishedAtMs = 1_000L,
        )
        val second = FeedItemEntity(
            id = "x-2",
            source = "x",
            author = "DeepMind",
            handle = "@GoogleDeepMind",
            title = "Gemini",
            summary = "Gizlenecek gönderi",
            publishedAtMs = 2_000L,
        )
        dao.upsertFreshItems(listOf(first, second))
        dao.setSaved("x-1", true, 5_000L)
        dao.dismiss("x-2", 6_000L)

        // Yeni akış yenilemesi gelir — saved ve dismissed ASLA sıfırlanmamalı
        dao.upsertFreshItems(
            listOf(
                first.copy(summary = "Güncellenmiş özet", threadText = "Zincir 2/3", saved = false, dismissed = false),
                second.copy(summary = "Tekrar geldi", saved = false, dismissed = false),
            )
        )

        val visible = dao.observeBySource("x").first()
        assertEquals(listOf("x-1"), visible.map { it.id })
        assertTrue(visible.first().saved)
        assertEquals("Güncellenmiş özet", visible.first().summary)
        assertEquals("Zincir 2/3", visible.first().threadText)

        assertEquals(listOf("x-1"), dao.savedIds())
        assertEquals(listOf("x-2"), dao.dismissedIds())
    }

    @Test
    fun ftsAramaGizlenenleriHaricTutarVeAnlikBulur() = runBlocking {
        val dao = db.feedDao()
        dao.upsertFreshItems(
            listOf(
                FeedItemEntity(
                    id = "c-1",
                    source = "cron",
                    title = "Sabah Borsa Raporu",
                    summary = "BIST 100 ve döviz kapanış analizi",
                    threadText = "Altın ons fiyatı değerlendirmesi",
                    publishedAtMs = 10_000L,
                ),
                FeedItemEntity(
                    id = "c-2",
                    source = "cron",
                    title = "Eski Borsa Notu",
                    summary = "BIST gizli kayıt",
                    publishedAtMs = 9_000L,
                ),
            )
        )
        dao.dismiss("c-2", 11_000L)

        val hits = dao.searchFts("BIST*")
        assertEquals(1, hits.size)
        assertEquals("c-1", hits.first().id)

        val threadHits = dao.searchFts("Altın*")
        assertEquals(listOf("c-1"), threadHits.map { it.id })
    }

    @Test
    fun uzakSenkronBayraklariGeriYukler() = runBlocking {
        val dao = db.feedDao()
        dao.upsertFreshItems(
            listOf(
                FeedItemEntity(id = "a", source = "x", title = "A", publishedAtMs = 1L),
                FeedItemEntity(id = "b", source = "x", title = "B", publishedAtMs = 2L),
            )
        )
        dao.applyRemoteSyncFlags(savedIds = setOf("a"), dismissedIds = setOf("b"), nowMs = 99L)
        assertEquals(listOf("a"), dao.savedIds())
        assertEquals(listOf("b"), dao.dismissedIds())
        assertEquals(1, dao.countVisibleBySource("x"))
    }

    @Test
    fun projeAgaciCrudVeOturumEslemeCalisir() = runBlocking {
        val dao = db.projectDao()
        val parent = ProjectEntity(
            id = "p-1",
            domain = "Yazılım",
            parentProjectId = null,
            name = "Hermes Mobil",
            defaultModel = "gemini-2.5-pro",
            pinned = true,
            createdAtMs = 100L,
            updatedAtMs = 200L,
        )
        val child = ProjectEntity(
            id = "p-1-sub",
            domain = "Yazılım",
            parentProjectId = "p-1",
            name = "Sprint 1",
            createdAtMs = 150L,
            updatedAtMs = 250L,
        )
        dao.upsert(parent)
        dao.upsert(child)
        dao.assignSession(SessionProjectMapEntity(sessionId = "sess-42", projectId = "p-1-sub", assignedAtMs = 300L))

        val all = dao.observeAll().first()
        assertEquals(2, all.size)
        assertEquals("p-1", all.first().id) // pinned önce gelir

        val maps = dao.observeSessionMappings().first()
        assertEquals("p-1-sub", maps.first { it.sessionId == "sess-42" }.projectId)

        // Üst proje silinince alt proje de temizlenir
        dao.deleteProjectAndChildren("p-1")
        assertTrue(dao.observeAll().first().isEmpty())
        assertNull(dao.getById("p-1-sub"))

        dao.unassignSession("sess-42")
        assertFalse(dao.observeSessionMappings().first().any { it.sessionId == "sess-42" })
    }
}
