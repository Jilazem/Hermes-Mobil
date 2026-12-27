package com.hermes.mobile

import com.hermes.mobile.data.GatewayWsClient
import com.hermes.mobile.data.HermesSession
import com.hermes.mobile.data.LiveSession
import com.hermes.mobile.data.ProjectRepository
import com.hermes.mobile.data.SessionBranchStore
import com.hermes.mobile.data.SessionFlags
import com.hermes.mobile.data.SessionTelemetrySnapshot
import com.hermes.mobile.data.SubagentTreeStore
import com.hermes.mobile.data.db.ProjectEntity
import com.hermes.mobile.ui.DrawerRow
import com.hermes.mobile.ui.HomeViewMode
import com.hermes.mobile.ui.buildLiveCommandDeck
import com.hermes.mobile.ui.buildProjectMissionBoard
import com.hermes.mobile.ui.buildTrackedSessions
import com.hermes.mobile.ui.computeProjectLiveCounts
import com.hermes.mobile.ui.computeProjectModelCounts
import com.hermes.mobile.ui.computeWorkOverviewStats
import com.hermes.mobile.ui.drawerRows
import kotlinx.serialization.json.Json
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class WorkCommandCenterTest {

    @Before
    fun setUp() {
        SessionBranchStore.clear()
        SubagentTreeStore.clear()
    }

    @After
    fun tearDown() {
        SessionBranchStore.clear()
        SubagentTreeStore.clear()
    }

    private fun sampleProject(
        id: String,
        name: String,
        domain: String = "Yazılım",
        parentId: String? = null,
        pinned: Boolean = false,
        updatedAtMs: Long = 1_000L,
    ) = ProjectEntity(
        id = id,
        domain = domain,
        parentProjectId = parentId,
        name = name,
        description = "",
        systemNote = "",
        defaultModel = "",
        defaultProfile = "",
        workspacePath = "",
        pinned = pinned,
        createdAtMs = 1_000L,
        updatedAtMs = updatedAtMs,
    )

    private fun sampleRow(
        id: String,
        title: String,
        working: Boolean = false,
        dot: String = if (working) "green" else "grey",
        epochSeconds: Double = 10_000.0,
        pinned: Boolean = false,
        children: List<DrawerRow> = emptyList(),
        model: String = "",
    ) = DrawerRow(
        key = id,
        liveId = id,
        dbId = id,
        title = title,
        preview = "Önizleme $title",
        epochSeconds = epochSeconds,
        dot = dot,
        working = working,
        pinned = pinned,
        archived = false,
        current = false,
        liveSession = if (working) LiveSession(id = id, sessionKey = id, title = title, status = "working", model = model) else null,
        childRows = children,
        messageCount = 4,
        model = model,
    )

    @Test
    fun parseForkResponse_supportsCanonicalBranchedSessionIdAndLegacySessionId() {
        val canonicalJson = Json.parseToJsonElement(
            """{"session_id":"local-parent-1","branched_session_id":"local-branch-99","revision":4}""",
        )
        val parsedCanonical = GatewayWsClient.parseForkResponse(canonicalJson)
        assertNotNull(parsedCanonical)
        assertEquals("local-branch-99", parsedCanonical!!.sessionId)
        assertEquals("local-branch-99", parsedCanonical.storedSessionId)
        assertEquals("local-parent-1", parsedCanonical.parent)

        val legacyJson = Json.parseToJsonElement(
            """{"session_id":"rt-42","stored_session_id":"db-42","title":"Alt Dal Test","parent":"db-1","message_count":12}""",
        )
        val parsedLegacy = GatewayWsClient.parseForkResponse(legacyJson)
        assertNotNull(parsedLegacy)
        assertEquals("rt-42", parsedLegacy!!.sessionId)
        assertEquals("db-42", parsedLegacy.storedSessionId)
        assertEquals("Alt Dal Test", parsedLegacy.title)
        assertEquals(12, parsedLegacy.messageCount)
    }

    @Test
    fun userBranchStore_linksParallelBranchesUnderParentInDrawerRows() {
        SessionBranchStore.record(
            childSessionId = "s-branch-1",
            parentSessionId = "s-parent-1",
            parentTitle = "Kamulaştırma Raporu",
            branchTitle = "Kamulaştırma Raporu · Emsal Alt Dalı",
            projectId = "p_kamulastirma",
        )
        val sessions = listOf(
            HermesSession(id = "s-parent-1", displayName = "Kamulaştırma Raporu", source = "local", startedAt = 100.0),
            HermesSession(id = "s-branch-1", displayName = "?", source = "local", startedAt = 120.0),
        )
        val rows = drawerRows(
            sessions = sessions,
            live = emptyList(),
            liveByDbId = emptyMap(),
            flags = SessionFlags(),
            cronNames = emptyMap(),
        )
        assertEquals(1, rows.size)
        assertEquals("s-parent-1", rows.first().dbId)
        assertEquals(1, rows.first().childRows.size)
        assertEquals("Kamulaştırma Raporu · Emsal Alt Dalı", rows.first().childRows.first().title)
    }

    @Test
    fun projectMissionBoard_sortsActiveProjectsFirstRollsUpSubProjectsAndCapturesUnassigned() {
        val rootIdle = sampleProject(id = "p_idle", name = "Eski Proje", domain = "Yazılım", pinned = true, updatedAtMs = 9_000L)
        val rootActive = sampleProject(id = "p_adliye", name = "Bilirkişi Raporları", domain = "Adliye", pinned = false, updatedAtMs = 2_000L)
        val subActive = sampleProject(id = "sub_ekrapor", name = "2026 Ek Raporlar", domain = "Adliye", parentId = "p_adliye")
        val projects = listOf(rootIdle, rootActive, subActive)

        val rows = listOf(
            sampleRow(id = "s-idle", title = "Tamamlanan Kod İşi", working = false, epochSeconds = 9_500.0),
            sampleRow(id = "s-running", title = "2026/455 Ek Rapor Hesabı", working = true, epochSeconds = 8_000.0),
            sampleRow(id = "s-unfiled", title = "WhatsApp'tan Gelen Tapu", working = true, epochSeconds = 9_900.0),
        )
        val sessionMap = mapOf(
            "s-idle" to "p_idle",
            "s-running" to "sub_ekrapor",
        )

        val board = buildProjectMissionBoard(
            rows = rows,
            projects = projects,
            sessionProjectMap = sessionMap,
            sourceOf = { "local" },
        )

        assertEquals(2, board.projectCards.size)
        // Alt-projesinde aktif çalışan işi olan "Bilirkişi Raporları" sabit ama boşta olan projenin ÖNÜNE geçmeli!
        assertEquals("p_adliye", board.projectCards[0].project.id)
        assertEquals(1, board.projectCards[0].activeJobCount)
        assertEquals(1, board.projectCards[0].subProjects.size)
        assertEquals("s-running", board.projectCards[0].sessions.first().dbId)

        // Projesiz işler listesinde "s-unfiled" yakalanmalı
        assertEquals(1, board.unassignedSessions.size)
        assertEquals("s-unfiled", board.unassignedSessions.first().dbId)

        val liveCounts = computeProjectLiveCounts(rows, projects, sessionMap)
        assertEquals(1, liveCounts["sub_ekrapor"])
        assertEquals(1, liveCounts["p_adliye"])
        assertEquals(1, liveCounts[ProjectRepository.domainTargetId("Adliye")])
    }

    @Test
    fun liveCommandDeck_surfacesIdleParentsWithRunningChildBranchAndRecentFocus() {
        val now = 100_000.0
        val activeChild = sampleRow(id = "c-1", title = "Alt Dal Test Koşusu", working = true, epochSeconds = now - 30)
        val parentWithActiveChild = sampleRow(
            id = "p-1",
            title = "Hermes Mobil Derleme",
            working = false,
            epochSeconds = now - 3_600,
            children = listOf(activeChild),
        )
        val recentIdle = sampleRow(id = "r-1", title = "Dünkü Kira Emsali", working = false, epochSeconds = now - 7_200)
        val oldIdle = sampleRow(id = "old-1", title = "Geçen Ayki Konu", working = false, epochSeconds = now - 500_000)

        SessionBranchStore.record("c-1", "p-1", "Hermes Mobil Derleme", "Alt Dal Test Koşusu")

        val rows = listOf(parentWithActiveChild, recentIdle, oldIdle)
        val deck = buildLiveCommandDeck(
            rows = rows,
            sourceOf = { "local" },
            projects = emptyList(),
            sessionProjectMap = emptyMap(),
            nowEpochSeconds = now,
        )

        assertEquals(1, deck.activeNow.size)
        assertEquals("p-1", deck.activeNow.first().dbId)
        assertEquals(1, deck.recentFocus.size)
        assertEquals("r-1", deck.recentFocus.first().dbId)

        val stats = computeWorkOverviewStats(
            rows = rows,
            projects = listOf(sampleProject("p1", "Hermes")),
            sessionProjectMap = mapOf("p-1" to "p1"),
            sourceOf = { "local" },
            nowEpochSeconds = now,
        )
        assertEquals(1, stats.activeNowCount)
        assertEquals(2, stats.unassignedCount) // r-1 ve old-1 projesiz
        assertTrue(stats.userBranchesCount >= 1)
    }

    @Test
    fun trackedAndOtherProjects_strictlySeparatedSortedByLatestChangeWithModelSummary() {
        val trackedOld = sampleProject(id = "p_t_old", name = "Sabit Eski", pinned = true, updatedAtMs = 1_000L)
        val trackedNew = sampleProject(id = "p_t_new", name = "Sabit Yeni", pinned = true, updatedAtMs = 2_000L)
        val otherNew = sampleProject(id = "p_o_new", name = "Diğer Yeni", pinned = false, updatedAtMs = 3_000L)
        val otherOld = sampleProject(id = "p_o_old", name = "Diğer Eski", pinned = false, updatedAtMs = 500L)

        val childQ4 = sampleRow(
            id = "s-child-q4",
            title = "Alt Ajan İnceleme",
            epochSeconds = 20_100.0,
            model = "qwen4-35b-a3b",
        )
        val rows = listOf(
            sampleRow(id = "s-t1", title = "Eski Sabit İşi", epochSeconds = 12_000.0, model = "DeepSeek-V4.1-Flash-1214"),
            sampleRow(
                id = "s-t2",
                title = "En Yeni Sabit İşi",
                epochSeconds = 25_000.0,
                model = "DeepSeek-V4.1-Flash-1214",
                children = listOf(childQ4),
            ),
            sampleRow(id = "s-t3", title = "Gemini Analizi", epochSeconds = 21_000.0, model = "gemini-4-neon"),
            sampleRow(id = "s-o1", title = "Diğer Proje Son İş", epochSeconds = 19_000.0, model = "DeepSeek-V4.1-Flash-1214"),
        )
        val sessionMap = mapOf(
            "s-t1" to "p_t_old",
            "s-t2" to "p_t_new",
            "s-t3" to "p_t_new",
            "s-o1" to "p_o_new",
        )

        val board = buildProjectMissionBoard(
            rows = rows,
            projects = listOf(trackedOld, trackedNew, otherNew, otherOld),
            sessionProjectMap = sessionMap,
            sourceOf = { "local" },
            telemetryOf = { r ->
                when (r.dbId) {
                    "s-t2" -> SessionTelemetrySnapshot(
                        inputTokens = 3_000L,
                        outputTokens = 1_500L,
                        toolCallCount = 7,
                        activeOperation = "Dosya tarandı",
                    )
                    "s-child-q4" -> SessionTelemetrySnapshot(
                        inputTokens = 800L,
                        outputTokens = 400L,
                        toolCallCount = 3,
                    )
                    else -> null
                }
            },
        )

        // Takipte vs Diğer kesin ayrım + en son değişen en üstte
        assertEquals(listOf("p_t_new", "p_t_old"), board.trackedProjects.map { it.project.id })
        assertEquals(listOf("p_o_new", "p_o_old"), board.otherProjects.map { it.project.id })

        val topTracked = board.trackedProjects.first()
        assertEquals("En Yeni Sabit İşi", topTracked.latestChangeTitle)
        assertEquals("Dosya tarandı", topTracked.latestChangeDetail)
        assertEquals(10, topTracked.totalToolCalls)
        assertEquals(5_700L, topTracked.totalTokens)

        // Çalışan model özetinde ana oturum + alt ajan modelleri yer almalı
        val modelsByName = topTracked.modelCounts.toMap()
        assertTrue(modelsByName.keys.any { it.contains("DeepSeek", ignoreCase = true) })
        assertTrue(modelsByName.keys.any { it.contains("Qwen", ignoreCase = true) })
        assertTrue(modelsByName.keys.any { it.contains("Gemini", ignoreCase = true) })

        // DrawerRow model aktarımı ve HomeViewMode.Tracked varlığı
        val builtRows = drawerRows(
            sessions = listOf(
                HermesSession(id = "s-m1", displayName = "Model Test", source = "local", model = "qwen4-35b-a3b", startedAt = 100.0),
            ),
            live = emptyList(),
            liveByDbId = emptyMap(),
            flags = SessionFlags(),
            cronNames = emptyMap(),
        )
        assertEquals("qwen4-35b-a3b", builtRows.first().model)
        assertTrue(HomeViewMode.entries.contains(HomeViewMode.Tracked))
        assertTrue(computeProjectModelCounts(builtRows).isNotEmpty())
    }

    @Test
    fun buildTrackedSessions_collectsPinnedFollowedAndChildBranchesSortedByLatestChange() {
        val childFollowed = sampleRow(
            id = "s-child-f",
            title = "Takip Edilen Alt Dal",
            epochSeconds = 18_000.0,
        ).copy(followed = true)
        val pinnedOld = sampleRow(
            id = "s-pin-old",
            title = "Eski Sabit",
            epochSeconds = 12_000.0,
            pinned = true,
        )
        val followedNew = sampleRow(
            id = "s-fol-new",
            title = "Yeni Takip",
            epochSeconds = 22_000.0,
        ).copy(followed = true)
        val pinnedWorking = sampleRow(
            id = "s-pin-work",
            title = "Çalışan Sabit",
            working = true,
            epochSeconds = 10_000.0,
            pinned = true,
        )
        val normalParent = sampleRow(
            id = "s-normal",
            title = "Normal Oturum",
            epochSeconds = 30_000.0,
            children = listOf(childFollowed),
        )
        val archivedPinned = sampleRow(
            id = "s-arch",
            title = "Arşivli Sabit",
            epochSeconds = 40_000.0,
            pinned = true,
        ).copy(archived = true)

        val tracked = buildTrackedSessions(
            rows = listOf(pinnedOld, followedNew, pinnedWorking, normalParent, archivedPinned),
            projects = emptyList(),
            sessionProjectMap = emptyMap(),
        )

        // Arşivli ve normal oturum dahil olmamalı; çalışan ilk, sonra en son değişen sırada olmalı
        assertEquals(
            listOf("s-pin-work", "s-fol-new", "s-child-f", "s-pin-old"),
            tracked.map { it.dbId },
        )
    }
}
