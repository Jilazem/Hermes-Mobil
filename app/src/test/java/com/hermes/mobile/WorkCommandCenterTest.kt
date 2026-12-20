package com.hermes.mobile

import com.hermes.mobile.data.GatewayWsClient
import com.hermes.mobile.data.HermesSession
import com.hermes.mobile.data.LiveSession
import com.hermes.mobile.data.ProjectRepository
import com.hermes.mobile.data.SessionBranchStore
import com.hermes.mobile.data.SessionFlags
import com.hermes.mobile.data.SubagentTreeStore
import com.hermes.mobile.data.db.ProjectEntity
import com.hermes.mobile.ui.DrawerRow
import com.hermes.mobile.ui.buildLiveCommandDeck
import com.hermes.mobile.ui.buildProjectMissionBoard
import com.hermes.mobile.ui.computeProjectLiveCounts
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
        liveSession = if (working) LiveSession(id = id, sessionKey = id, title = title, status = "working") else null,
        childRows = children,
        messageCount = 4,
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
}
