package com.hermes.mobile.data

import com.hermes.mobile.data.db.HermesDatabase
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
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
        // Alt-proje boş bırakılan üst bağlamı miras alır
        assertEquals("gemini-2.5-pro", sub.defaultModel)
        assertEquals("kod-gelistirme", sub.defaultProfile)

        // 3. katman girişimi açıkça reddedilmeli
        val thirdLevelError = runCatching {
            repo.createSubProject(sub.id, name = "Derinlik 3")
        }.exceptionOrNull()
        assertNotNull(thirdLevelError)
        assertTrue(thirdLevelError is IllegalArgumentException)
    }

    @Test
    fun breadcrumbVeOturumFiltrelemeUstVeAltProjeleriKapsar() = runBlocking {
        val parent = repo.createProject(domain = "Adliye", name = "Kira Ek Rapor")
        val sub = repo.createSubProject(parent.id, name = "Emsal Araştırma")
        val other = repo.createProject(domain = "Finans", name = "BIST")

        repo.assignSession("s-1", parent.id)
        repo.assignSession("s-2", sub.id)
        repo.assignSession("s-3", other.id)

        val projects = repo.observeProjects().first()
        val map = repo.observeSessionMap().first()

        val crumb = ProjectRepository.breadcrumbFor("s-2", map, projects)
        assertEquals("Adliye › Kira Ek Rapor › Emsal Araştırma", crumb?.formatted())
        assertNull(ProjectRepository.breadcrumbFor("s-yok", map, projects))

        val allIds = listOf("s-1", "s-2", "s-3", "s-unassigned")

        // Üst proje seçilince hem kendi hem alt-proje sohbetleri gelir
        val byParent = ProjectRepository.filterByProject(
            items = allIds,
            sessionKeysOf = { listOf(it) },
            sessionMap = map,
            projects = projects,
            selectedDomain = "Adliye",
            selectedProjectId = parent.id,
        )
        assertEquals(listOf("s-1", "s-2"), byParent)

        // Alt proje seçilince yalnız alt-proje sohbeti gelir
        val bySub = ProjectRepository.filterByProject(
            items = allIds,
            sessionKeysOf = { listOf(it) },
            sessionMap = map,
            projects = projects,
            selectedDomain = "Adliye",
            selectedProjectId = sub.id,
        )
        assertEquals(listOf("s-2"), bySub)

        // Alan çipi seçilince o alandaki tüm projeler gelir
        val byDomain = ProjectRepository.filterByProject(
            items = allIds,
            sessionKeysOf = { listOf(it) },
            sessionMap = map,
            projects = projects,
            selectedDomain = "Finans",
            selectedProjectId = null,
        )
        assertEquals(listOf("s-3"), byDomain)

        // "Tümü" filtresi hiçbir sohbeti elemez
        val byAll = ProjectRepository.filterByProject(
            items = allIds,
            sessionKeysOf = { listOf(it) },
            sessionMap = map,
            projects = projects,
            selectedDomain = PROJECT_DOMAIN_ALL,
            selectedProjectId = null,
        )
        assertEquals(allIds, byAll)
    }
}
