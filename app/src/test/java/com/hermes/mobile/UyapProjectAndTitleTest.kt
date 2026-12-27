package com.hermes.mobile

import com.hermes.mobile.data.HermesSession
import com.hermes.mobile.data.ProjectRepository
import com.hermes.mobile.data.StagedIncomingItem
import com.hermes.mobile.data.parseProjectTreeSessionMap
import com.hermes.mobile.ui.HomeFilter
import com.hermes.mobile.ui.SmartSessionTitle
import com.hermes.mobile.ui.drawerRows
import com.hermes.mobile.ui.homeFeed
import com.hermes.mobile.ui.visibleDrawerRows
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class UyapProjectAndTitleTest {

    private val json = Json { ignoreUnknownKeys = true; isLenient = true }

    @Test
    fun localGatewaySessionWithCliSourceRemainsVisibleInHomeAndDrawer() {
        val uyapSession = HermesSession(
            id = "local-46c43fc9edf8f0c45f42557e3f48d9503e52610c0fa9f7da70330899d0d50fd0",
            source = "cli",
            serverTitle = "2026/375 · Antalya 7. AHM · Ek Rapor",
            startedAt = 1000.0,
        )
        val pureCliSession = HermesSession(
            id = "term",
            source = "cli",
            serverTitle = "Shell session",
            startedAt = 900.0,
        )
        val rows = drawerRows(
            sessions = listOf(uyapSession, pureCliSession),
            live = emptyList(),
            liveByDbId = emptyMap(),
            flags = com.hermes.mobile.data.SessionFlags(),
            cronNames = emptyMap(),
        )
        val allFeed = homeFeed(rows, HomeFilter.All, "", { "cli" })
        assertEquals(listOf(uyapSession.id), allFeed.map { it.dbId })

        val termFeed = homeFeed(rows, HomeFilter.Terminal, "", { "cli" })
        assertEquals(listOf("term"), termFeed.map { it.dbId })

        val drawerAll = visibleDrawerRows(rows, 0, { "cli" })
        assertEquals(listOf(uyapSession.id), drawerAll.map { it.dbId })

        val drawerTerm = visibleDrawerRows(rows, 4, { "cli" })
        assertEquals(listOf("term"), drawerTerm.map { it.dbId })
    }

    @Test
    fun abbreviatesTurkishCourtNamesCleanly() {
        assertEquals("Antalya 7. AHM", SmartSessionTitle.abbreviateCourtName("Antalya 7. Asliye Hukuk Mahkemesi"))
        assertEquals("Antalya BAM 5. HD", SmartSessionTitle.abbreviateCourtName("Antalya Bölge Adliye Mahkemesi 5. Hukuk Dairesi"))
        assertEquals("Antalya 1. TM", SmartSessionTitle.abbreviateCourtName("Antalya 1. Tüketici Mahkemesi"))
        assertEquals("Korkuteli 2. AHM", SmartSessionTitle.abbreviateCourtName("Korkuteli 2. Asliye Hukuk Mahkemesi"))
        assertEquals("Antalya 3. SHM", SmartSessionTitle.abbreviateCourtName("Antalya 3. Sulh Hukuk Mahkemesi"))
        assertEquals("Antalya 2. İHM", SmartSessionTitle.abbreviateCourtName("Antalya 2. İcra Hukuk Mahkemesi"))
    }

    @Test
    fun buildsContentBasedUyapCaseTitlesFromFieldsAndStructuredPrompts() {
        assertEquals(
            "2026/375 · Antalya 7. AHM · Ek Rapor",
            SmartSessionTitle.buildUyapCaseTitle(
                mahkeme = "Antalya 7. Asliye Hukuk Mahkemesi",
                esasNo = "2026/375",
                taskType = "ek_rapor",
            ),
        )
        assertEquals(
            "2026/367 · Antalya 7. AHM · Ek Rapor (Zarar Tespiti)",
            SmartSessionTitle.buildUyapCaseTitle(
                prompt = """
                    📁 Drive Yolu: G:\Drive'ım\0-ADLIYE\02-YAZ\2026_367_Antalya_7_AHM
                    [UYAP Plus → Ek Rapor Hazırla]
                    Mahkeme: Antalya 7. Asliye Hukuk Mahkemesi
                    Esas No: 2026/367
                    Görev Türü: Ek Rapor — zarar tespiti dosyası
                """.trimIndent(),
            ),
        )
        assertEquals(
            "2026/2453 · Antalya BAM 5. HD · Ek Rapor (Zarar Tespiti)",
            SmartSessionTitle.buildUyapCaseTitle(
                mahkeme = "Antalya Bölge Adliye Mahkemesi 5. Hukuk Dairesi",
                esasNo = "2026/2453",
                taskType = "ek_rapor",
                prompt = "zarar tespiti ek rapor hazırla",
            ),
        )
    }

    @Test
    fun repeatedDispatchGetsNumberedTitleInsteadOfReusingOldSession() {
        val name = "7ah-2026-601-kamulaştırma-ek"
        assertEquals(name, SmartSessionTitle.uniqueTitle(name, listOf(null, "başka")))
        assertEquals("$name #2", SmartSessionTitle.uniqueTitle(name, listOf(name)))
        assertEquals("$name #3", SmartSessionTitle.uniqueTitle(name, listOf(name, "$name #2")))
    }

    @Test
    fun humanizesCrypticDrivePathTitleIntoUyapCaseTitle() {
        val rawTitle = """📁 Drive Yolu: G:\Drive'ım\0-ADLIYE\02-YAZ\2026_375_Antalya_7_AHM"""
        assertTrue(SmartSessionTitle.isCrypticTitle(rawTitle))
        val clean = SmartSessionTitle.humanizeIfCryptic(
            rawTitle = rawTitle,
            preview = "[UYAP Plus → Ek Rapor Hazırla]\nMahkeme: Antalya 7. Asliye Hukuk Mahkemesi\nEsas No: 2026/375",
        )
        assertEquals("2026/375 · Antalya 7. AHM · Ek Rapor", clean)
    }

    @Test
    fun detectsUyapIncomingPayloadsAndInfersAdliyeDomain() {
        assertEquals("Adliye", ProjectRepository.inferDomain("UYAP+"))
        assertTrue(
            SmartSessionTitle.isUyapPayload(
                items = listOf(
                    StagedIncomingItem(
                        displayName = "Bilirkisi_Raporu.udf",
                        mimeType = "application/octet-stream",
                        stagedPath = "/tmp/a.udf",
                        sizeBytes = 1024,
                        isVisionImage = false,
                        contextHint = "İmzalı UYAP UDF · Esas: 2025/287",
                    ),
                ),
                sharedText = null,
            ),
        )
        assertFalse(
            SmartSessionTitle.isUyapPayload(
                items = listOf(
                    StagedIncomingItem(
                        displayName = "IMG-20261220-WA0014.jpg",
                        mimeType = "image/jpeg",
                        stagedPath = "/tmp/img.jpg",
                        sizeBytes = 2048,
                        isVisionImage = true,
                        contextHint = null,
                    ),
                ),
                sharedText = "Bu fotoğrafı analiz et",
            ),
        )
    }

    @Test
    fun parsesProjectTreeSessionMapWithoutSharedFolderCwdBleed() {
        val payload = json.parseToJsonElement(
            """
            {
              "projects": [
                {
                  "id": "p_uyap_plus",
                  "label": "UYAP+",
                  "path": null,
                  "folders": [],
                  "isAuto": false,
                  "isNoProject": false,
                  "previewSessions": [
                    {"id": "local-aaa", "project_id": "p_uyap_plus"}
                  ],
                  "sessionIds": ["local-aaa", "local-bbb"]
                },
                {
                  "id": "p_d1af63cb",
                  "label": "KAMULAŞTIRMA RAPORLARI",
                  "path": "/Volumes/EX/007-HERMES-M4-LIVE/01-CALISMA",
                  "folders": ["/Volumes/EX/007-HERMES-M4-LIVE/01-CALISMA"],
                  "isAuto": false,
                  "isNoProject": false,
                  "previewSessions": [
                    {"id": "local-explicit-kamu", "project_id": "p_d1af63cb"},
                    {"id": "local-unrelated-cwd", "project_id": null}
                  ],
                  "sessionIds": ["local-explicit-kamu", "local-unrelated-cwd"]
                },
                {
                  "id": "/Volumes/EX/random",
                  "label": "random",
                  "isAuto": true,
                  "isNoProject": false,
                  "sessionIds": ["local-auto"]
                }
              ]
            }
            """.trimIndent(),
        ) as JsonObject

        val map = parseProjectTreeSessionMap(payload)
        assertEquals("p_uyap_plus", map["local-aaa"])
        assertEquals("p_uyap_plus", map["local-bbb"])
        assertEquals("p_d1af63cb", map["local-explicit-kamu"])
        assertNull(map["local-unrelated-cwd"])
        assertNull(map["local-auto"])
    }

    @Test
    fun hermesSessionDecodesProjectIdSafely() {
        val decoded = json.decodeFromString<HermesSession>(
            """{"id":"local-1","source":"local","project_id":"p_uyap_plus","title":"2026/375 · Antalya 7. AHM · Ek Rapor"}""",
        )
        assertEquals("p_uyap_plus", decoded.projectId)
        val withoutPid = json.decodeFromString<HermesSession>("""{"id":"local-2","source":"local"}""")
        assertNull(withoutPid.projectId)
    }

    @Test
    fun compactedLocalGatewayHeadWithCliSourceRemainsVisibleAsTopLevelTopic() {
        val compactedHead = json.decodeFromString<HermesSession>(
            """
            {
              "id": "20261220_211052_a20862",
              "source": "cli",
              "title": "2026/367 · Antalya 7. AHM · Ek Rapor (Zarar Tespiti)",
              "parent_session_id": "20261220_210239_019589",
              "_lineage_root_id": "local-7069c42d338b7fa8852278a4fcec1f0d0273a2202987c23e1f99219e4578183f",
              "is_internal_child": false,
              "started_at": 1797790252.0
            }
            """.trimIndent(),
        )
        assertNull(compactedHead.effectiveParentId)

        val rows = drawerRows(
            sessions = listOf(compactedHead),
            live = emptyList(),
            liveByDbId = emptyMap(),
            flags = com.hermes.mobile.data.SessionFlags(),
            cronNames = emptyMap(),
        )
        assertFalse(rows.single().isChild)
        val allFeed = homeFeed(rows, HomeFilter.All, "", { "cli" })
        assertEquals(listOf("20261220_211052_a20862"), allFeed.map { it.dbId })
        assertTrue(homeFeed(rows, HomeFilter.Terminal, "", { "cli" }).isEmpty())
    }
}
