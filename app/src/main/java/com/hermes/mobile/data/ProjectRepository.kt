package com.hermes.mobile.data

import android.content.Context
import com.hermes.mobile.data.db.HermesDatabase
import com.hermes.mobile.data.db.ProjectDao
import com.hermes.mobile.data.db.ProjectEntity
import com.hermes.mobile.data.db.SessionProjectMapEntity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import java.util.UUID

const val PROJECT_DOMAIN_ALL = "Tümü"

val PROJECT_DOMAINS: List<String> = listOf(
    PROJECT_DOMAIN_ALL,
    "Adliye",
    "Yazılım",
    "Medya",
    "Finans",
    "Kişisel",
)

data class ProjectBreadcrumb(
    val domain: String,
    val parentName: String?,
    val projectName: String,
    val projectId: String,
) {
    fun formatted(): String = listOfNotNull(
        domain.takeIf { it.isNotBlank() },
        parentName?.takeIf { it.isNotBlank() },
        projectName.takeIf { it.isNotBlank() },
    ).joinToString(" › ")
}

data class ProjectChatContext(
    val projectId: String,
    val domain: String,
    val name: String,
    val defaultModel: String,
    val defaultProfile: String,
    val systemNote: String,
    val workspacePath: String,
)

/**
 * 2+1 Esnek Proje Ağacı Deposu (v9 Paket 1F — Room tabanlı):
 * - Üstte tek dokunuşluk yatay **Alan/Kategori Çipi** ([PROJECT_DOMAINS]),
 * - Altında **Proje** (`parentProjectId == null`),
 * - Yalnızca gerektiğinde en fazla **1 seviye Alt-Proje** (`parentProjectId != null`).
 *
 * Dar mobil ekranda 4 zorunlu katman yükünü engellemek için 3. derinlik (alt-projenin
 * altına alt-proje) açıkça reddedilir.
 */
class ProjectRepository(
    private val dao: ProjectDao,
    private val nowMs: () -> Long = { System.currentTimeMillis() },
) {
    constructor(context: Context) : this(dao = HermesDatabase.get(context).projectDao())

    fun observeProjects(): Flow<List<ProjectEntity>> = dao.observeAll()

    fun observeSessionMap(): Flow<Map<String, String>> =
        dao.observeSessionMappings().map { rows -> rows.associate { it.sessionId to it.projectId } }

    suspend fun createProject(
        domain: String,
        name: String,
        description: String = "",
        defaultModel: String = "",
        defaultProfile: String = "",
        systemNote: String = "",
        workspacePath: String = "",
    ): ProjectEntity = withContext(Dispatchers.IO) {
        val cleanName = name.trim()
        require(cleanName.isNotEmpty()) { "Proje adı boş olamaz." }
        val cleanDomain = normalizeDomain(domain)
        val ts = nowMs()
        val entity = ProjectEntity(
            id = "prj-${UUID.randomUUID().toString().take(8)}",
            domain = cleanDomain,
            parentProjectId = null,
            name = cleanName,
            description = description.trim(),
            systemNote = systemNote.trim(),
            defaultModel = defaultModel.trim(),
            defaultProfile = defaultProfile.trim(),
            workspacePath = workspacePath.trim(),
            pinned = false,
            createdAtMs = ts,
            updatedAtMs = ts,
        )
        dao.upsert(entity)
        entity
    }

    /**
     * 2+1 derinlik koruyuculu alt-proje oluşturma.
     * Üst projenin kendi `parentProjectId` alanı doluysa (zaten alt-proje ise)
     * 3. katmana izin verilmez.
     */
    suspend fun createSubProject(
        parentProjectId: String,
        name: String,
        description: String = "",
        defaultModel: String = "",
        defaultProfile: String = "",
        systemNote: String = "",
        workspacePath: String = "",
    ): ProjectEntity = withContext(Dispatchers.IO) {
        val cleanName = name.trim()
        require(cleanName.isNotEmpty()) { "Alt-proje adı boş olamaz." }
        val parent = dao.getById(parentProjectId)
            ?: throw IllegalArgumentException("Üst proje bulunamadı: $parentProjectId")
        require(parent.parentProjectId == null) {
            "2+1 kuralı: Alt-projenin altına yeni alt-proje eklenemez."
        }
        val ts = nowMs()
        val entity = ProjectEntity(
            id = "sub-${UUID.randomUUID().toString().take(8)}",
            domain = parent.domain,
            parentProjectId = parent.id,
            name = cleanName,
            description = description.trim(),
            systemNote = systemNote.trim().ifBlank { parent.systemNote },
            defaultModel = defaultModel.trim().ifBlank { parent.defaultModel },
            defaultProfile = defaultProfile.trim().ifBlank { parent.defaultProfile },
            workspacePath = workspacePath.trim().ifBlank { parent.workspacePath },
            pinned = false,
            createdAtMs = ts,
            updatedAtMs = ts,
        )
        dao.upsert(entity)
        entity
    }

    suspend fun togglePin(projectId: String, pinned: Boolean) = withContext(Dispatchers.IO) {
        dao.setPinned(projectId, pinned, nowMs())
    }

    suspend fun deleteProject(projectId: String) = withContext(Dispatchers.IO) {
        dao.deleteProjectAndChildren(projectId)
    }

    suspend fun assignSession(sessionId: String, projectId: String) = withContext(Dispatchers.IO) {
        if (sessionId.isBlank() || projectId.isBlank()) return@withContext
        dao.assignSession(
            SessionProjectMapEntity(
                sessionId = sessionId,
                projectId = projectId,
                assignedAtMs = nowMs(),
            )
        )
    }

    suspend fun unassignSession(sessionId: String) = withContext(Dispatchers.IO) {
        if (sessionId.isBlank()) return@withContext
        dao.unassignSession(sessionId)
    }

    companion object {
        fun normalizeDomain(domain: String): String {
            val clean = domain.trim()
            return if (clean.isEmpty() || clean == PROJECT_DOMAIN_ALL) "Kişisel" else clean
        }

        fun breadcrumbFor(
            sessionId: String?,
            sessionMap: Map<String, String>,
            projects: List<ProjectEntity>,
        ): ProjectBreadcrumb? {
            if (sessionId.isNullOrBlank()) return null
            val projectId = sessionMap[sessionId] ?: return null
            return breadcrumbForProject(projectId, projects)
        }

        fun breadcrumbForProject(
            projectId: String?,
            projects: List<ProjectEntity>,
        ): ProjectBreadcrumb? {
            if (projectId.isNullOrBlank()) return null
            val byId = projects.associateBy { it.id }
            val project = byId[projectId] ?: return null
            val parent = project.parentProjectId?.let { byId[it] }
            return ProjectBreadcrumb(
                domain = project.domain,
                parentName = parent?.name,
                projectName = project.name,
                projectId = project.id,
            )
        }

        fun contextFor(project: ProjectEntity, allProjects: List<ProjectEntity>): ProjectChatContext {
            val parent = project.parentProjectId?.let { pid -> allProjects.firstOrNull { it.id == pid } }
            return ProjectChatContext(
                projectId = project.id,
                domain = project.domain,
                name = project.name,
                defaultModel = project.defaultModel.ifBlank { parent?.defaultModel.orEmpty() },
                defaultProfile = project.defaultProfile.ifBlank { parent?.defaultProfile.orEmpty() },
                systemNote = project.systemNote.ifBlank { parent?.systemNote.orEmpty() },
                workspacePath = project.workspacePath.ifBlank { parent?.workspacePath.orEmpty() },
            )
        }

        /**
         * Verilen alan (domain) veya seçili proje/alt-projeye ait tüm geçerli proje ID'lerini çözer.
         * Üst proje seçiliyse alt-projelerindeki sohbetleri de kapsar.
         */
        fun matchingProjectIds(
            projects: List<ProjectEntity>,
            selectedDomain: String,
            selectedProjectId: String?,
        ): Set<String>? {
            if (!selectedProjectId.isNullOrBlank()) {
                val children = projects
                    .filter { it.parentProjectId == selectedProjectId }
                    .map { it.id }
                return buildSet {
                    add(selectedProjectId)
                    addAll(children)
                }
            }
            if (selectedDomain != PROJECT_DOMAIN_ALL) {
                return projects
                    .filter { it.domain.equals(selectedDomain, ignoreCase = true) }
                    .map { it.id }
                    .toSet()
            }
            return null // Filtre yok — tüm sohbetler
        }

        fun <T> filterByProject(
            items: List<T>,
            sessionKeysOf: (T) -> List<String>,
            sessionMap: Map<String, String>,
            projects: List<ProjectEntity>,
            selectedDomain: String,
            selectedProjectId: String?,
        ): List<T> {
            val allowed = matchingProjectIds(projects, selectedDomain, selectedProjectId) ?: return items
            if (allowed.isEmpty()) return emptyList()
            return items.filter { item ->
                sessionKeysOf(item).any { key ->
                    val pid = sessionMap[key]
                    pid != null && pid in allowed
                }
            }
        }
    }
}
