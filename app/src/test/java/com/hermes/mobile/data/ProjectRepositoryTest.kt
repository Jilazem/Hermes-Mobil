package com.hermes.mobile.data

import com.hermes.mobile.data.db.HermesDatabase
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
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
class ProjectRepositoryTest {

    private lateinit var db: HermesDatabase
    private lateinit var repo: ProjectRepository

    private class FakeMacProjectsPort(initial: List<RemoteProjectDto> = emptyList()) : RemoteProjectsPort {
        val store = LinkedHashMap<String, RemoteProjectDto>().apply {
            initial.forEach { put(it.id, it) }
        }
        var activeId: String? = null
        var seq = 1

        override suspend fun listProjects(): RemoteProjectsResponse =
            RemoteProjectsResponse(projects = store.values.toList(), activeId = activeId)

        override suspend fun createProject(
            name: String,
            description: String?,
            primaryPath: String?,
        ): RemoteProjectDto {
            val id = "p_mac${seq++}"
            val dto = RemoteProjectDto(
                id = id,
                slug = name.lowercase().replace(' ', '-'),
                name = name,
                description = description,
                primaryPath = primaryPath,
                createdAt = 1_796_000_000L + seq,
            )
            store[id] = dto
            return dto
        }

        override suspend fun updateProject(
            id: String,
            name: String?,
            description: String?,
            primaryPath: String?,
        ): RemoteProjectDto {
            val prev = store[id] ?: error("no such project")
            val next = prev.copy(
                name = name ?: prev.name,
                description = description ?: prev.description,
                primaryPath = primaryPath ?: prev.primaryPath,
            )
            store[id] = next
            return next
        }

        override suspend fun deleteProject(id: String): RemoteProjectsResponse {
            store.remove(id)
            return listProjects()
        }

        override suspend fun setActiveProject(id: String?): String? {
            activeId = id
            return activeId
        }
    }

    @Before
    fun setUp() {
        db = HermesDatabase.inMemory(RuntimeEnvironment.getApplication())
        repo = ProjectRepository(dao = db.projectDao(), nowMs = { 10_000L })
    }

    @After
    fun tearDown() {
        db.close()
    }

    @Test
    fun ikiArtiBirDerinlikKuraliUcuncuKatmaniReddeder() = runBlocking {
        val parent = repo.createProject(
            domain = "Yazılım",
            name = "Hermes Mobil",
            defaultModel = "gemini-2.5-pro",
            defaultProfile = "kod-gelistirme",
            systemNote = "Kotlin Compose kuralları",
        )
        val sub = repo.createSubProject(parent.id, name = "Sprint 1")
        assertEquals("Yazılım", sub.domain)
        assertEquals(parent.id, sub.parentProjectId)
        assertEquals("gemini-2.5-pro", sub.defaultModel)
        assertEquals("kod-gelistirme", sub.defaultProfile)

        val thirdLevelError = runCatching {
            repo.createSubProject(sub.id, name = "Derinlik 3")
        }.exceptionOrNull()
        assertNotNull(thirdLevelError)
        assertTrue(thirdLevelError is IllegalArgumentException)
    }

    @Test
    fun macCiftYonluSenkronEkleIsimDegistirVeSilCalisir() = runBlocking {
        val mac = FakeMacProjectsPort(
            listOf(
                RemoteProjectDto(
                    id = "p_263038af",
                    name = "BİLİRKİŞİ RAPORLARI",
                    primaryPath = "/Volumes/EX/01-BİLİRKİŞİ RAPORLARI",
                ),
                RemoteProjectDto(
                    id = "p_4b14c1dc",
                    name = "Viral Video",
                    primaryPath = "/Volumes/EX/08-VİRAL VIDEO",
                ),
            )
        )

        // 1. Çevrimdışı iken telefonda oluşturulan yerel proje + alt-proje + oturum eşlemesi
        val offline = repo.createProject(domain = "Yazılım", name = "Telefon Taslak")
        val offlineSub = repo.createSubProject(offline.id, name = "Alt Görev")
        repo.assignSession("sess-offline", offline.id)

        // 2. İlk senkron: çevrimdışı proje Mac'e gider (p_mac1 olur), Mac'teki 2 proje telefona gelir
        val sync1 = repo.syncWithRemote(mac)
        assertNull(sync1.error)
        assertEquals(1, sync1.pushedToMac)
        assertEquals(3, sync1.syncedFromMac)

        val afterSync = repo.observeProjects().first()
        val migrated = afterSync.first { it.name == "Telefon Taslak" }
        assertTrue(migrated.id.startsWith("p_"))
        // Alt-proje ve oturum eşlemesi yeni Mac ID'sine taşınmış olmalı
        val migratedSub = afterSync.first { it.id == offlineSub.id }
        assertEquals(migrated.id, migratedSub.parentProjectId)
        assertEquals(migrated.id, repo.observeSessionMap().first()["sess-offline"])

        // Alan çıkarımı doğru çalışmalı
        assertEquals("Adliye", afterSync.first { it.id == "p_263038af" }.domain)
        assertEquals("Medya", afterSync.first { it.id == "p_4b14c1dc" }.domain)

        // 3. Telefondan İSİM DEĞİŞTİRME → Mac'e anında yansır
        val upd = repo.updateProjectSynced(
            port = mac,
            projectId = "p_4b14c1dc",
            domain = "Medya",
            name = "Viral Video v2",
            description = "Reels üretim hattı",
            workspacePath = "/Volumes/EX/08-VİRAL VIDEO",
        )
        assertTrue(upd.syncedToMac)
        assertEquals("Viral Video v2", mac.store["p_4b14c1dc"]?.name)
        assertEquals("Reels üretim hattı", mac.store["p_4b14c1dc"]?.description)

        // 4. Telefondan SİLME → Mac'ten de silinir
        val del = repo.deleteProjectSynced(mac, "p_4b14c1dc")
        assertTrue(del.syncedToMac)
        assertFalse(mac.store.containsKey("p_4b14c1dc"))
        assertFalse(repo.observeProjects().first().any { it.id == "p_4b14c1dc" })

        // 5. Mac tarafında silinen proje sonraki senkronda telefondan da temizlenir
        mac.store.remove("p_263038af")
        val sync2 = repo.syncWithRemote(mac)
        assertEquals(1, sync2.removedDeleted)
        assertFalse(repo.observeProjects().first().any { it.id == "p_263038af" })
    }

    @Test
    fun cwdEnUzunOnekEslemesiVeBreadcrumbDogruCalisir() = runBlocking {
        val mac = FakeMacProjectsPort(
            listOf(
                RemoteProjectDto(
                    id = "p_d1af63cb",
                    name = "KAMULAŞTIRMA RAPORLARI",
                    primaryPath = "/Volumes/EX/01-CALISMA",
                ),
                RemoteProjectDto(
                    id = "p_263038af",
                    name = "BİLİRKİŞİ RAPORLARI",
                    primaryPath = "/Volumes/EX/01-CALISMA/01-BİLİRKİŞİ RAPORLARI",
                ),
            )
        )
        repo.syncWithRemote(mac)
        val projects = repo.observeProjects().first()

        // En uzun klasör öneki kazanmalı (Mac projects_db.project_for_path ile birebir aynı kural)
        val resolved = ProjectRepository.resolveProjectIdForSession(
            sessionKeys = listOf("s-99"),
            sessionCwd = "/Volumes/EX/01-CALISMA/01-BİLİRKİŞİ RAPORLARI/2026-445",
            sessionMap = emptyMap(),
            projects = projects,
        )
        assertEquals("p_263038af", resolved)

        val crumb = ProjectRepository.breadcrumbFor(
            sessionId = "s-99",
            sessionMap = emptyMap(),
            projects = projects,
            sessionCwd = "/Volumes/EX/01-CALISMA/01-BİLİRKİŞİ RAPORLARI/2026-445",
        )
        assertEquals("Adliye › BİLİRKİŞİ RAPORLARI", crumb?.formatted())
    }

    @Test
    fun paylasimliKokKlasorIliskisizSohbetiYutmazVeAlanEtiketiDogruFiltrelenir() = runBlocking {
        val mac = FakeMacProjectsPort(
            listOf(
                RemoteProjectDto(
                    id = "p_d1af63cb",
                    name = "KAMULAŞTIRMA RAPORLARI",
                    primaryPath = "/Volumes/EX/007-HERMES-M4-LIVE/01-CALISMA",
                ),
                RemoteProjectDto(
                    id = "p_263038af",
                    name = "BİLİRKİŞİ RAPORLARI",
                    primaryPath = "/Volumes/EX/007-HERMES-M4-LIVE/01-CALISMA/01-BİLİRKİŞİ RAPORLARI",
                ),
                RemoteProjectDto(
                    id = "p_eb667a43",
                    name = "Minimax H3 1,5",
                    primaryPath = "/Volumes/EX",
                ),
            )
        )
        repo.syncWithRemote(mac)
        val projects = repo.observeProjects().first()

        // 1. Atanmamış yeni sohbet ("V") Mac'in varsayılan çalışma dizininden (01-CALISMA) açılsa bile
        // KAMULAŞTIRMA RAPORLARI veya Minimax tarafından yutulmamalı!
        val unassigned = ProjectRepository.resolveProjectIdForSession(
            sessionKeys = listOf("s-v"),
            sessionCwd = "/Volumes/EX/007-HERMES-M4-LIVE/01-CALISMA",
            sessionMap = emptyMap(),
            projects = projects,
        )
        assertNull(unassigned)

        // 2. Yazılım alanında açılan "V" sohbeti domain:Yazılım olarak atanınca yalnız Yazılım'da görünür
        repo.assignSession("s-v", ProjectRepository.domainTargetId("Yazılım"))
        val map = repo.observeSessionMap().first()

        val inYazilim = ProjectRepository.filterByProject(
            items = listOf("s-v"),
            sessionKeysOf = { listOf(it) },
            sessionMap = map,
            projects = projects,
            selectedDomain = "Yazılım",
            selectedProjectId = null,
            sessionCwdOf = { "/Volumes/EX/007-HERMES-M4-LIVE/01-CALISMA" },
        )
        assertEquals(listOf("s-v"), inYazilim)

        val inAdliye = ProjectRepository.filterByProject(
            items = listOf("s-v"),
            sessionKeysOf = { listOf(it) },
            sessionMap = map,
            projects = projects,
            selectedDomain = "Adliye",
            selectedProjectId = null,
            sessionCwdOf = { "/Volumes/EX/007-HERMES-M4-LIVE/01-CALISMA" },
        )
        assertTrue(inAdliye.isEmpty())

        val badge = ProjectRepository.badgeLabelForSession(
            sessionKeys = listOf("s-v"),
            sessionCwd = "/Volumes/EX/007-HERMES-M4-LIVE/01-CALISMA",
            sessionMap = map,
            projects = projects,
            projectNameById = projects.associate { it.id to it.name },
        )
        assertEquals("Yazılım", badge)
        assertEquals("Yazılım", ProjectRepository.breadcrumbFor("s-v", map, projects)?.formatted())
    }

    @Test
    fun cevrimdisiIsimDegisikligiSenkrondaGeriAlinmazVeMacTarafinaGonderilir() = runBlocking {
        val mac = FakeMacProjectsPort(
            listOf(
                RemoteProjectDto(
                    id = "p_keepname",
                    name = "Eski Mac Adı",
                    primaryPath = "/Volumes/EX/proje",
                    createdAt = 1_700_000_000L,
                ),
            )
        )
        repo.syncWithRemote(mac)

        // Kullanıcı çevrimdışıyken (port = null) projenin adını değiştirdi
        val offlineUpd = repo.updateProjectSynced(
            port = null,
            projectId = "p_keepname",
            domain = "Yazılım",
            name = "Yeni Telefon Adı",
            description = "Güncel açıklama",
            workspacePath = "/Volumes/EX/proje",
        )
        assertFalse(offlineUpd.syncedToMac)
        assertEquals("Yeni Telefon Adı", repo.observeProjects().first().first { it.id == "p_keepname" }.name)

        // Tekrar bağlantı gelip syncWithRemote çalıştığında Mac'teki eski ad kullanıcının adını EZMEMELİ,
        // aksine kullanıcının yeni adı Mac'e push edilmeli!
        val resync = repo.syncWithRemote(mac)
        assertNull(resync.error)
        assertEquals("Yeni Telefon Adı", mac.store["p_keepname"]?.name)
        assertEquals("Yeni Telefon Adı", repo.observeProjects().first().first { it.id == "p_keepname" }.name)
    }
}
