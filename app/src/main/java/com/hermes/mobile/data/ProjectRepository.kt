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
import java.util.Locale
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

data class ProjectSyncResult(
    val syncedFromMac: Int = 0,
    val pushedToMac: Int = 0,
    val removedDeleted: Int = 0,
    val syncedSessionLinks: Int = 0,
    val activeRemoteId: String? = null,
    val error: String? = null,
)

data class ProjectMutationResult(
    val project: ProjectEntity? = null,
    val syncedToMac: Boolean = false,
    val error: String? = null,
)

/**
 * 2+1 Esnek Proje Ağacı & Hermes Mac Çift Yönlü Senkron Deposu (v9 Paket 1F):
 * - Room yerel önbelleği + Hermes Mac `tui_gateway` (`projects.list/create/update/delete/set_active`)
 *   üzerinden `~/.hermes/projects.db` ile gerçek zamanlı iki yönlü eşitleme.
 * - Ekleme, İsim Değiştirme / Düzenleme, Sabitleme, Alt-Proje ve Silme işlemleri hem
 *   telefonda hem Hermes Mac'te anında yansır.
 * - Çevrimdışıyken telefonda oluşturulan üst projeler (`prj-*`) bağlantı gelince Mac'e
 *   otomatik gönderilip Mac'in kanonik `p_*` kimliğine taşınır (alt-proje ve oturum bağları korunur).
 */
class ProjectRepository(
    private val dao: ProjectDao,
    private val nowMs: () -> Long = { System.currentTimeMillis() },
) {
    /**
     * Çevrimdışı / ağ hatası sırasında telefonda yeniden adlandırılan Mac projeleri (`p_*`):
     * sonraki `syncWithRemote` çağrısında Mac'in eski adı yerel adı EZMEZ; önce yerel ad Mac'e itilir.
     */
    private val pendingLocalRenames: MutableSet<String> =
        java.util.Collections.synchronizedSet(HashSet())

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
            // Alanı kullanıcı (ya da çağıran kod) açıkça verdi: eşitleme ada bakıp değiştirmesin.
            domainLocked = true,
        )
        dao.upsert(entity)
        entity
    }

    /**
     * Dava şablonu: mahkeme, esas no, sonraki duruşma. Yalnız telefonda tutulur
     * (Mac'te karşılığı yok); eşitleme bu alanlara dokunmaz.
     */
    suspend fun updateCaseInfo(
        projectId: String,
        court: String,
        caseNumber: String,
        hearingAtMs: Long,
    ) = withContext(Dispatchers.IO) {
        val existing = dao.getById(projectId) ?: return@withContext
        val next = existing.copy(
            caseCourt = court.trim().take(120),
            caseNumber = caseNumber.trim().take(60),
            hearingAtMs = hearingAtMs.coerceAtLeast(0L),
        )
        if (next != existing) dao.upsert(next)
    }

    /**
     * Telefon + Hermes Mac eşzamanlı proje oluşturma.
     * Mac çevrimiçiyse önce `projects.create` ile kanonik `p_*` ID alır; çevrimdışıysa
     * yerel `prj-*` kaydeder (ilk bağlantıda `syncWithRemote` Mac'e aktarır).
     */
    suspend fun createProjectSynced(
        port: RemoteProjectsPort?,
        domain: String,
        name: String,
        description: String = "",
        defaultModel: String = "",
        defaultProfile: String = "",
        systemNote: String = "",
        workspacePath: String = "",
    ): ProjectMutationResult = withContext(Dispatchers.IO) {
        val cleanName = name.trim()
        require(cleanName.isNotEmpty()) { "Proje adı boş olamaz." }
        val cleanDomain = normalizeDomain(domain)
        val ts = nowMs()

        if (port != null) {
            val remote = runCatching {
                port.createProject(
                    name = cleanName,
                    description = description.trim().takeIf { it.isNotBlank() },
                    primaryPath = workspacePath.trim().takeIf { it.isNotBlank() },
                )
            }
            if (remote.isSuccess) {
                val dto = remote.getOrThrow()
                val entity = ProjectEntity(
                    id = dto.id.ifBlank { "p_${UUID.randomUUID().toString().take(8)}" },
                    domain = cleanDomain,
                    parentProjectId = null,
                    name = dto.name.ifBlank { cleanName },
                    description = dto.description?.trim().orEmpty().ifBlank { description.trim() },
                    systemNote = systemNote.trim(),
                    defaultModel = defaultModel.trim(),
                    defaultProfile = defaultProfile.trim(),
                    workspacePath = dto.effectiveWorkspacePath.ifBlank { workspacePath.trim() },
                    pinned = false,
                    createdAtMs = (dto.createdAt * 1000L).takeIf { it > 0L } ?: ts,
                    updatedAtMs = ts,
                    domainLocked = true,
                )
                dao.upsert(entity)
                return@withContext ProjectMutationResult(project = entity, syncedToMac = true)
            } else {
                val local = createProject(
                    domain = cleanDomain,
                    name = cleanName,
                    description = description,
                    defaultModel = defaultModel,
                    defaultProfile = defaultProfile,
                    systemNote = systemNote,
                    workspacePath = workspacePath,
                )
                return@withContext ProjectMutationResult(
                    project = local,
                    syncedToMac = false,
                    error = remote.exceptionOrNull()?.message,
                )
            }
        }

        val local = createProject(
            domain = cleanDomain,
            name = cleanName,
            description = description,
            defaultModel = defaultModel,
            defaultProfile = defaultProfile,
            systemNote = systemNote,
            workspacePath = workspacePath,
        )
        ProjectMutationResult(project = local, syncedToMac = false)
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

    /**
     * Proje isim değiştirme ve tüm alanlarını düzenleme (Telefon + Hermes Mac eşzamanlı).
     * Mac'e bağlı projelerde (`p_*`) `projects.update` (+ yol değiştiyse `projects.add_folder`) çağırır.
     */
    suspend fun updateProjectSynced(
        port: RemoteProjectsPort?,
        projectId: String,
        domain: String,
        name: String,
        description: String = "",
        defaultModel: String = "",
        defaultProfile: String = "",
        systemNote: String = "",
        workspacePath: String = "",
    ): ProjectMutationResult = withContext(Dispatchers.IO) {
        val cleanName = name.trim()
        require(cleanName.isNotEmpty()) { "Proje adı boş olamaz." }
        val existing = dao.getById(projectId)
            ?: throw IllegalArgumentException("Proje bulunamadı: $projectId")
        val cleanDomain = if (existing.parentProjectId != null) existing.domain else normalizeDomain(domain)
        val ts = nowMs()
        val updated = existing.copy(
            domain = cleanDomain,
            // Düzenleme ekranında alanı gören ve kaydeden kullanıcı onu seçmiş sayılır.
            domainLocked = existing.domainLocked || existing.parentProjectId == null,
            name = cleanName,
            description = description.trim(),
            defaultModel = defaultModel.trim(),
            defaultProfile = defaultProfile.trim(),
            systemNote = systemNote.trim(),
            workspacePath = workspacePath.trim(),
            updatedAtMs = ts,
        )
        dao.upsert(updated)

        if (port != null && isMacProjectId(projectId)) {
            val pathChanged = updated.workspacePath != existing.workspacePath && updated.workspacePath.isNotBlank()
            val remote = runCatching {
                port.updateProject(
                    id = projectId,
                    name = updated.name,
                    description = updated.description,
                    primaryPath = if (pathChanged) updated.workspacePath else null,
                )
            }
            if (remote.isSuccess) {
                pendingLocalRenames.remove(projectId)
                val dto = remote.getOrThrow()
                val reconciled = updated.copy(
                    name = dto.name.ifBlank { updated.name },
                    description = dto.description?.trim() ?: updated.description,
                    workspacePath = dto.effectiveWorkspacePath.ifBlank { updated.workspacePath },
                )
                dao.upsert(reconciled)
                return@withContext ProjectMutationResult(project = reconciled, syncedToMac = true)
            } else {
                pendingLocalRenames.add(projectId)
                return@withContext ProjectMutationResult(
                    project = updated,
                    syncedToMac = false,
                    error = remote.exceptionOrNull()?.message,
                )
            }
        }
        if (isMacProjectId(projectId)) {
            pendingLocalRenames.add(projectId)
        }
        ProjectMutationResult(project = updated, syncedToMac = false)
    }

    suspend fun togglePin(projectId: String, pinned: Boolean) = withContext(Dispatchers.IO) {
        dao.setPinned(projectId, pinned, nowMs())
    }

    suspend fun deleteProject(projectId: String) = withContext(Dispatchers.IO) {
        val all = dao.listAllOnce()
        val childIds = all.filter { it.parentProjectId == projectId }.map { it.id }
        dao.clearSessionsForProject(projectId)
        for (cid in childIds) dao.clearSessionsForProject(cid)
        dao.deleteProjectAndChildren(projectId)
    }

    /**
     * Telefon + Hermes Mac eşzamanlı proje silme.
     * Mac projesi (`p_*`) ise önce Hermes Mac'te `projects.delete` çağırır, ardından Room'dan temizler.
     */
    suspend fun deleteProjectSynced(
        port: RemoteProjectsPort?,
        projectId: String,
    ): ProjectMutationResult = withContext(Dispatchers.IO) {
        var synced = false
        var err: String? = null
        if (port != null && isMacProjectId(projectId)) {
            val remote = runCatching { port.deleteProject(projectId) }
            if (remote.isSuccess) synced = true
            else err = remote.exceptionOrNull()?.message
        }
        deleteProject(projectId)
        ProjectMutationResult(project = null, syncedToMac = synced, error = err)
    }

    /**
     * Çift yönlü Hermes Mac ↔ Telefon senkronizasyonu:
     * 1. Çevrimdışıyken telefonda oluşturulan üst projeleri (`prj-*`) Mac'e gönderir ve
     *    yerel ID'lerini Mac'in kanonik `p_*` kimliğine taşır.
     * 2. Mac'ten gelen tüm aktif projeleri Room'a yazar (yerel Alan/Sabit/Profil/Model tercihlerini korur).
     * 3. Mac'te silinmiş veya arşivlenmiş eski `p_*` projelerini telefonda gizler (veri silinmez).
     */
    suspend fun syncWithRemote(
        port: RemoteProjectsPort?,
        /** Mac'e henüz yazılamamış taşımalar: Mac'in eski bilgisi bunları geri almaz. */
        pendingSessionIds: Set<String> = emptySet(),
    ): ProjectSyncResult = withContext(Dispatchers.IO) {
        if (port == null) return@withContext ProjectSyncResult(error = "Sunucu bağlantısı yok")
        val ts = nowMs()
        var pushed = 0

        // 1. Çevrimdışı bekleyen yerel üst projeleri Mac'e it
        val initialLocal = dao.listAllOnce()
        val pendingUploads = initialLocal.filter { it.parentProjectId == null && it.id.startsWith("prj-") }
        for (local in pendingUploads) {
            val created = runCatching {
                port.createProject(
                    name = local.name,
                    description = local.description.takeIf { it.isNotBlank() },
                    primaryPath = local.workspacePath.takeIf { it.isNotBlank() },
                )
            }.getOrNull() ?: continue
            val newId = created.id.takeIf { it.isNotBlank() } ?: continue
            val migrated = local.copy(
                id = newId,
                name = created.name.ifBlank { local.name },
                description = created.description?.trim().orEmpty().ifBlank { local.description },
                workspacePath = created.effectiveWorkspacePath.ifBlank { local.workspacePath },
                updatedAtMs = ts,
            )
            dao.upsert(migrated)
            dao.reparentChildren(local.id, newId)
            dao.remapSessions(local.id, newId)
            dao.deleteById(local.id)
            pushed++
        }

        // 1b. Çevrimdışıyken telefonda adı değiştirilen Mac projelerinin adını önce Mac'e it
        val dirtySnapshot = pendingLocalRenames.toList()
        for (dirtyId in dirtySnapshot) {
            val local = dao.getById(dirtyId)
            if (local == null) {
                pendingLocalRenames.remove(dirtyId)
                continue
            }
            val pushedRename = runCatching {
                port.updateProject(
                    id = dirtyId,
                    name = local.name,
                    description = local.description,
                    primaryPath = local.workspacePath.takeIf { it.isNotBlank() },
                )
            }
            if (pushedRename.isSuccess) {
                pendingLocalRenames.remove(dirtyId)
                pushed++
            }
        }

        // 2. Mac'teki güncel otoriter proje listesini çek
        val remoteRes = runCatching { port.listProjects() }.getOrElse { e ->
            return@withContext ProjectSyncResult(pushedToMac = pushed, error = e.message)
        }
        val activeRemote = remoteRes.projects.filter { !it.archived && it.id.isNotBlank() }
        val localById = dao.listAllOnce().associateBy { it.id }

        var synced = 0
        val activeRemoteIds = HashSet<String>(activeRemote.size)
        for (dto in activeRemote) {
            activeRemoteIds.add(dto.id)
            val prev = localById[dto.id]
            val wsPath = dto.effectiveWorkspacePath
            val inferred = inferDomain(dto.name, wsPath)
            val resolvedDomain = resolveSyncedDomain(prev, inferred)
            val keepLocalName = prev != null && dto.id in pendingLocalRenames && prev.name.isNotBlank()
            val remoteCreatedMs = (dto.createdAt * 1000L).takeIf { it > 0L }
            val merged = ProjectEntity(
                id = dto.id,
                domain = resolvedDomain,
                parentProjectId = null,
                name = if (keepLocalName) prev!!.name else dto.name.trim().ifBlank { prev?.name ?: dto.slug },
                description = if (keepLocalName) prev!!.description else (dto.description?.trim() ?: prev?.description.orEmpty()),
                systemNote = prev?.systemNote.orEmpty(),
                defaultModel = prev?.defaultModel.orEmpty(),
                defaultProfile = prev?.defaultProfile.orEmpty(),
                workspacePath = wsPath.ifBlank { prev?.workspacePath.orEmpty() },
                pinned = prev?.pinned ?: false,
                createdAtMs = remoteCreatedMs ?: (prev?.createdAtMs ?: ts),
                updatedAtMs = prev?.updatedAtMs ?: remoteCreatedMs ?: ts,
                // Yalnız telefonda tutulan alanlar her eşitlemede korunur.
                archived = prev?.archived ?: false,
                domainLocked = prev?.domainLocked ?: false,
                caseCourt = prev?.caseCourt.orEmpty(),
                caseNumber = prev?.caseNumber.orEmpty(),
                hearingAtMs = prev?.hearingAtMs ?: 0L,
            )
            dao.upsert(merged)
            if (prev?.archived == true) dao.setArchivedWithChildren(dto.id, archived = false)
            synced++
        }

        // 3. Mac'te silinmiş / arşivlenmiş eski Mac projelerini telefonda gizle
        var removed = 0
        for (local in localById.values) {
            if (isMacProjectId(local.id) && local.id !in activeRemoteIds && !local.archived) {
                // Alt projeler ve sohbet bağları yalnız telefonda durur: silme, gizle.
                // Proje Mac'te geri açılırsa hepsi olduğu gibi döner.
                dao.setArchivedWithChildren(local.id, archived = true)
                removed++
            }
        }

        // 4. Mac'teki açık oturum → proje atamalarını (`projects.tree`) Room'a eşitle
        var syncedLinks = 0
        val remoteSessionMap = runCatching { port.fetchProjectSessionMap() }.getOrDefault(emptyMap())
        if (remoteSessionMap.isNotEmpty()) {
            val currentMap = dao.listSessionMappingsOnce().associate { it.sessionId to it.projectId }
            for ((sid, pid) in remoteSessionMap) {
                if (sid.isBlank() || pid !in activeRemoteIds) continue
                if (sid in pendingSessionIds) continue
                val existingPid = currentMap[sid]
                val shouldUpdate = existingPid == null ||
                    parseDomainTarget(existingPid) != null ||
                    (isMacProjectId(existingPid) && existingPid != pid)
                if (shouldUpdate) {
                    dao.assignSession(
                        SessionProjectMapEntity(
                            sessionId = sid,
                            projectId = pid,
                            assignedAtMs = ts,
                        )
                    )
                    syncedLinks++
                }
            }
        }

        ProjectSyncResult(
            syncedFromMac = synced,
            pushedToMac = pushed,
            removedDeleted = removed,
            syncedSessionLinks = syncedLinks,
            activeRemoteId = remoteRes.activeId,
        )
    }

    /**
     * Adına göre üst projeyi bulur (örn. `"UYAP+"`); yerelde yoksa önce Mac ile eşitler,
     * hâlâ yoksa Mac + Room üzerinde oluşturup döndürür.
     */
    suspend fun ensureProjectByNameSynced(
        port: RemoteProjectsPort?,
        name: String,
        domain: String,
        description: String = "",
    ): ProjectEntity = withContext(Dispatchers.IO) {
        val cleanName = name.trim()
        require(cleanName.isNotEmpty()) { "Proje adı boş olamaz." }
        suspend fun findExisting(): ProjectEntity? =
            dao.listAllOnce().firstOrNull { it.parentProjectId == null && !it.archived && it.name.trim().equals(cleanName, ignoreCase = true) }

        findExisting()?.let { return@withContext it }
        if (port != null) {
            runCatching { syncWithRemote(port) }
            findExisting()?.let { return@withContext it }
        }
        val created = createProjectSynced(
            port = port,
            domain = domain,
            name = cleanName,
            description = description,
        )
        created.project ?: createProject(domain = domain, name = cleanName, description = description)
    }

    suspend fun notifyActiveProject(port: RemoteProjectsPort?, projectId: String?) = withContext(Dispatchers.IO) {
        if (port == null) return@withContext
        val remoteId = projectId?.takeIf { isMacProjectId(it) }
        runCatching { port.setActiveProject(remoteId) }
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
        private const val DOMAIN_PREFIX = "domain:"
        /** UYAP+'tan gönderilen görevlerin oturumları Mac'teki bu projede açılır. */
        const val EXPERT_REPORTS_PROJECT_NAME = "BİLİRKİŞİ RAPORLARI"
        const val UYAP_PLUS_PROJECT_NAME = "UYAP+"
        const val UYAP_PLUS_PROJECT_DESCRIPTION =
            "UYAP Mobil (UYAP+) üzerinden gönderilen bilirkişi rapor ve dosya inceleme görevleri"

        fun isMacProjectId(id: String): Boolean = id.startsWith("p_")

        /**
         * Eşitlemede alan kararı: yeni proje ada göre yerleşir; kullanıcının seçtiği
         * (kilitli) alan asla değişmez. Kilitsiz "Kişisel" yalnız ilk yerleşimin boş
         * kalmış hali sayılır ve daha iyi bir tahmin gelirse güncellenir.
         */
        fun resolveSyncedDomain(prev: ProjectEntity?, inferred: String): String = when {
            prev == null -> inferred
            prev.domainLocked -> prev.domain
            prev.domain == "Kişisel" && inferred != "Kişisel" -> inferred
            else -> prev.domain
        }

        fun domainTargetId(domain: String): String = DOMAIN_PREFIX + normalizeDomain(domain)

        fun parseDomainTarget(targetId: String?): String? =
            targetId?.takeIf { it.startsWith(DOMAIN_PREFIX) }?.removePrefix(DOMAIN_PREFIX)?.takeIf { it.isNotBlank() }

        fun normalizeDomain(domain: String): String {
            val clean = domain.trim()
            return if (clean.isEmpty() || clean == PROJECT_DOMAIN_ALL) "Kişisel" else clean
        }

        /** Mac'ten ilk kez gelen projeyi adına ve klasör yoluna göre akıllı alana yerleştirir. */
        fun inferDomain(name: String, workspacePath: String = ""): String {
            val hay = ("$name $workspacePath").lowercase(Locale.forLanguageTag("tr-TR"))
            return when {
                listOf("uyap", "bilirkişi", "bilirkisi", "kamulaştırma", "kamulastirma", "adliye", "mahkeme", "icra", "kira", "rapor", "dava", "tapu").any { it in hay } -> "Adliye"
                listOf("video", "viral", "minimax", "medya", "film", "shorts", "reels", "studio", "kurg", "sinema").any { it in hay } -> "Medya"
                listOf("borsa", "finans", "bist", "hisse", "kripto", "altın", "altin", "döviz").any { it in hay } -> "Finans"
                listOf("kod", "hermes", "mobil", "android", "yazılım", "yazilim", "github", "repo", "app", "web").any { it in hay } -> "Yazılım"
                else -> "Kişisel"
            }
        }

        /**
         * Bir proje klasörünün otomatik `cwd` eşlemesine uygun (münhasır yaprak klasör)
         * olup olmadığını denetler.
         *
         * Sığ kök dizinler (`/Volumes/EX`, `/Users/...`) veya başka bir projenin üst
         * klasörü olan paylaşımlı çalışma kökleri (ör. Mac gateway'in varsayılan açılış
         * dizini `/Volumes/EX/.../01-CALISMA`) ilişkisiz sohbetleri yutmaması için
         * otomatik `cwd` eşlemesine dahil edilmez; bu projelere sohbetler yalnızca açık
         * atamayla (`session_project_map`) bağlanır.
         */
        internal fun isExclusiveWorkspaceFolder(
            folderPath: String,
            allNormalizedFolders: List<String>,
        ): Boolean {
            val norm = folderPath.trim().trimEnd('/', '\\').lowercase(Locale.ROOT)
            if (norm.isBlank()) return false
            val segments = norm.split('/', '\\').filter { it.isNotBlank() }
            if (segments.size < 3) return false
            val isAncestorOfAnother = allNormalizedFolders.any { other ->
                other.length > norm.length &&
                    (other.startsWith("$norm/") || other.startsWith("$norm\\"))
            }
            return !isAncestorOfAnother
        }

        /**
         * Bir oturumun bağlı olduğu proje veya alan etiketini (`projectId` veya `"domain:<Alan>"`) çözer:
         * 1. Önce kullanıcının açık ataması (`sessionMap[sessionId]`) — her zaman kazanır.
         * 2. Yoksa yalnız münhasır (paylaşımlı kök olmayan) proje klasörleriyle en uzun `cwd` önek eşlemesi.
         */
        fun resolveProjectIdForSession(
            sessionKeys: List<String>,
            sessionCwd: String?,
            sessionMap: Map<String, String>,
            projects: List<ProjectEntity>,
        ): String? {
            for (k in sessionKeys) {
                if (k.isNotBlank()) {
                    sessionMap[k]?.let { return it }
                }
            }
            val cleanCwd = sessionCwd?.trim()?.trimEnd('/', '\\').orEmpty()
            if (cleanCwd.isBlank()) return null
            val normCwd = cleanCwd.lowercase(Locale.ROOT)
            val allNormFolders = projects
                .map { it.workspacePath.trim().trimEnd('/', '\\').lowercase(Locale.ROOT) }
                .filter { it.isNotBlank() }
            return projects
                .filter { isExclusiveWorkspaceFolder(it.workspacePath, allNormFolders) }
                .map { it to it.workspacePath.trim().trimEnd('/', '\\').lowercase(Locale.ROOT) }
                .filter { (_, folder) ->
                    normCwd == folder || normCwd.startsWith("$folder/") || normCwd.startsWith("$folder\\")
                }
                .maxByOrNull { (_, folder) -> folder.length }
                ?.first?.id
        }

        /** Kart üzerinde gösterilecek proje veya alan etiketini çözer. */
        fun badgeLabelForSession(
            sessionKeys: List<String>,
            sessionCwd: String?,
            sessionMap: Map<String, String>,
            projects: List<ProjectEntity>,
            projectNameById: Map<String, String>,
        ): String? {
            val resolved = resolveProjectIdForSession(sessionKeys, sessionCwd, sessionMap, projects) ?: return null
            parseDomainTarget(resolved)?.let { return it }
            return projectNameById[resolved]
        }

        fun breadcrumbFor(
            sessionId: String?,
            sessionMap: Map<String, String>,
            projects: List<ProjectEntity>,
            sessionCwd: String? = null,
        ): ProjectBreadcrumb? {
            val keys = listOfNotNull(sessionId?.takeIf { it.isNotBlank() })
            val resolved = resolveProjectIdForSession(keys, sessionCwd, sessionMap, projects) ?: return null
            parseDomainTarget(resolved)?.let { dom ->
                return ProjectBreadcrumb(domain = dom, parentName = null, projectName = "", projectId = resolved)
            }
            return breadcrumbForProject(resolved, projects)
        }

        fun breadcrumbForProject(
            projectId: String?,
            projects: List<ProjectEntity>,
        ): ProjectBreadcrumb? {
            if (projectId.isNullOrBlank()) return null
            parseDomainTarget(projectId)?.let { dom ->
                return ProjectBreadcrumb(domain = dom, parentName = null, projectName = "", projectId = projectId)
            }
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
         * Verilen alan (domain) veya seçili proje/alt-projeye ait tüm geçerli hedef ID'leri çözer.
         * Alan seçiliyse o alandaki tüm projeler + `"domain:<Alan>"` etiketli sohbetler eşleşir.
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
                return buildSet {
                    add(domainTargetId(selectedDomain))
                    projects
                        .filter { it.domain.equals(selectedDomain, ignoreCase = true) }
                        .forEach { add(it.id) }
                }
            }
            return null
        }

        fun <T> filterByProject(
            items: List<T>,
            sessionKeysOf: (T) -> List<String>,
            sessionMap: Map<String, String>,
            projects: List<ProjectEntity>,
            selectedDomain: String,
            selectedProjectId: String?,
            sessionCwdOf: (T) -> String? = { null },
        ): List<T> {
            val allowed = matchingProjectIds(projects, selectedDomain, selectedProjectId) ?: return items
            if (allowed.isEmpty()) return emptyList()
            return items.filter { item ->
                val pid = resolveProjectIdForSession(
                    sessionKeys = sessionKeysOf(item),
                    sessionCwd = sessionCwdOf(item),
                    sessionMap = sessionMap,
                    projects = projects,
                )
                pid != null && pid in allowed
            }
        }
    }
}
