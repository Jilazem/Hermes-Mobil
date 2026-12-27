package com.hermes.mobile.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.CallMerge
import androidx.compose.material.icons.automirrored.filled.CallSplit
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Bolt
import androidx.compose.material.icons.filled.CheckBox
import androidx.compose.material.icons.filled.CheckBoxOutlineBlank
import androidx.compose.material.icons.filled.Checklist
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.CloudDone
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.PushPin
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.filled.SubdirectoryArrowRight
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.hermes.mobile.InterventionKind
import com.hermes.mobile.data.PROJECT_DOMAINS
import com.hermes.mobile.data.PROJECT_DOMAIN_ALL
import com.hermes.mobile.data.ProjectRepository
import com.hermes.mobile.data.SessionBranchStore
import com.hermes.mobile.data.db.ProjectEntity
import com.hermes.mobile.ui.theme.HermesColors
import java.util.Locale

// ══════════════════════════════════════════════════════════════════════════════
// 1. SAF KOMUTA MERKEZİ & PROJE PANOSU KARAR MANTIĞI (Compose'suz, JVM testli)
// ══════════════════════════════════════════════════════════════════════════════

data class WorkOverviewStats(
    val activeNowCount: Int,
    val waitingCount: Int,
    val recentFocusCount: Int,
    val totalProjectsCount: Int,
    val activeProjectsCount: Int,
    val unassignedCount: Int,
    val userBranchesCount: Int,
)

data class LiveCommandDeck(
    val activeNow: List<DrawerRow>,
    val recentFocus: List<DrawerRow>,
)

data class ProjectWorkCardModel(
    val project: ProjectEntity,
    val subProjects: List<ProjectEntity>,
    val sessions: List<DrawerRow>,
    val activeJobCount: Int,
    val waitingJobCount: Int,
    val lastActivityEpoch: Double,
    /** Projede (ve alt dallarında) çalışmış modellerin (biçimli ad → oturum/çalışma sayısı) özeti. */
    val modelCounts: List<Pair<String, Int>> = emptyList(),
    /** Projedeki toplam araç/işlem çağrısı sayısı. */
    val totalToolCalls: Int = 0,
    /** Projedeki toplam token tüketimi. */
    val totalTokens: Long = 0L,
    /** En son değişiklik yapılan oturumun başlığı. */
    val latestChangeTitle: String? = null,
    /** En son yapılan işlemin kısa özeti (aktif işlem / sunucu açıklaması / önizleme). */
    val latestChangeDetail: String? = null,
    /** En son değişiklikte çalışan biçimli model adı. */
    val latestChangeModel: String? = null,
)

data class ProjectMissionBoardModel(
    val projectCards: List<ProjectWorkCardModel>,
    val unassignedSessions: List<DrawerRow>,
) {
    /** Sabitlenen / takibe alınan projeler — en son değişiklik yapılanlar en üstte. */
    val trackedProjects: List<ProjectWorkCardModel>
        get() = projectCards
            .filter { it.project.pinned }
            .sortedWith(
                compareByDescending<ProjectWorkCardModel> { it.activeJobCount > 0 }
                    .thenByDescending { it.lastActivityEpoch }
                    .thenBy { it.project.name.lowercase(Locale.ROOT) },
            )

    /** Sabitlenmemiş diğer projeler — en son değişiklik yapılanlar en üstte. */
    val otherProjects: List<ProjectWorkCardModel>
        get() = projectCards
            .filter { !it.project.pinned }
            .sortedWith(
                compareByDescending<ProjectWorkCardModel> { it.activeJobCount > 0 }
                    .thenByDescending { it.lastActivityEpoch }
                    .thenBy { it.project.name.lowercase(Locale.ROOT) },
            )
}

/**
 * Bir projenin oturumlarında (ve alt dallarında) hangi modellerin kaç kez çalıştığını
 * AGY biçimli temiz model adlarıyla hesaplar (en çok çalışandan aza).
 */
fun computeProjectModelCounts(sessions: List<DrawerRow>): List<Pair<String, Int>> {
    if (sessions.isEmpty()) return emptyList()
    val counts = LinkedHashMap<String, Int>()
    fun record(rawModel: String?) {
        val formatted = AgyModelDisplay.formatModelName(rawModel)
        if (formatted.isNotBlank()) {
            counts[formatted] = (counts[formatted] ?: 0) + 1
        }
    }
    for (row in sessions) {
        record(row.model.ifBlank { row.liveSession?.model })
        for (child in row.childRows) {
            record(child.model.ifBlank { child.liveSession?.model })
        }
    }
    return counts.entries
        .sortedWith(compareByDescending<Map.Entry<String, Int>> { it.value }.thenBy { it.key.lowercase(Locale.ROOT) })
        .map { it.key to it.value }
}

/**
 * `Takipte` sekmesi için sabitlenen (`pinned`) veya takip edilen (`followed`) tüm oturumları
 * (alt dallar dahil, arşivlenmemiş) en son değişiklik yapılan üstte olacak şekilde toplar.
 */
fun buildTrackedSessions(
    rows: List<DrawerRow>,
    projects: List<ProjectEntity>,
    sessionProjectMap: Map<String, String>,
    selectedDomain: String = PROJECT_DOMAIN_ALL,
    selectedProjectId: String? = null,
    query: String = "",
    cwdOf: (DrawerRow) -> String? = { null },
    busyOf: (DrawerRow) -> Boolean = { it.working },
): List<DrawerRow> {
    if (rows.isEmpty()) return emptyList()
    val q = query.trim().lowercase(Locale.ROOT)
    val candidates = buildList {
        for (row in rows) {
            if (!row.archived && (row.pinned || row.followed)) add(row)
            for (child in row.childRows) {
                if (!child.archived && (child.pinned || child.followed)) add(child)
            }
        }
    }.distinctBy { canonicalRowSessionId(it) }

    val projFiltered = ProjectRepository.filterByProject(
        items = candidates,
        sessionKeysOf = { r -> listOf(r.dbId, r.liveId, r.key).filter { it.isNotBlank() } },
        sessionMap = sessionProjectMap,
        projects = projects,
        selectedDomain = selectedDomain,
        selectedProjectId = selectedProjectId,
        sessionCwdOf = cwdOf,
    )

    return projFiltered
        .filter { r ->
            q.isEmpty() ||
                r.title.lowercase(Locale.ROOT).contains(q) ||
                r.preview.lowercase(Locale.ROOT).contains(q)
        }
        .sortedWith(
            compareByDescending<DrawerRow> { busyOf(it) || it.working }
                .thenByDescending { it.dot == "yellow" }
                .thenByDescending { it.epochSeconds }
                .thenBy { it.title.lowercase(Locale.ROOT) },
        )
}

/** Bir satırın (veya alt dalının) şu an aktif işlemde olup olmadığını döner. */
fun isWorkRowBusyOrLive(
    row: DrawerRow,
    busyOf: (DrawerRow) -> Boolean = { it.working },
): Boolean = busyOf(row) || isLiveRow(row) || row.dot == "yellow"

/** Kullanıcının açtığı gerçek bir alt dal mı (`🌿 Alt Dal`)? */
fun isUserBranchRow(row: DrawerRow): Boolean =
    SessionBranchStore.isUserBranch(row.dbId) || SessionBranchStore.isUserBranch(row.liveId)

/** Oturum için kararlı tekil kimlik (`dbId` öncelikli). */
fun canonicalRowSessionId(row: DrawerRow): String =
    row.dbId.ifBlank { row.liveId }.ifBlank { row.key }

/**
 * Her proje ve alan için şu an çalışan/bekleyen aktif iş sayısını hesaplar.
 * Üst projeler kendi alt-projelerindeki aktif işleri de toplar.
 */
fun computeProjectLiveCounts(
    rows: List<DrawerRow>,
    projects: List<ProjectEntity>,
    sessionProjectMap: Map<String, String>,
    cwdOf: (DrawerRow) -> String? = { null },
    busyOf: (DrawerRow) -> Boolean = { it.working },
): Map<String, Int> {
    if (projects.isEmpty() || rows.isEmpty()) return emptyMap()
    val byId = projects.associateBy { it.id }
    val counts = HashMap<String, Int>()
    fun bump(id: String) {
        counts[id] = (counts[id] ?: 0) + 1
    }

    val allCandidateRows = buildList {
        rows.forEach { r ->
            if (!r.archived) {
                add(r)
                r.childRows.filter { !it.archived }.forEach { add(it) }
            }
        }
    }

    for (row in allCandidateRows) {
        if (!isWorkRowBusyOrLive(row, busyOf)) continue
        val resolved = ProjectRepository.resolveProjectIdForSession(
            sessionKeys = listOf(row.dbId, row.liveId, row.key),
            sessionCwd = cwdOf(row),
            sessionMap = sessionProjectMap,
            projects = projects,
        ) ?: continue
        val dom = ProjectRepository.parseDomainTarget(resolved)
        if (dom != null) {
            bump(ProjectRepository.domainTargetId(dom))
            continue
        }
        val proj = byId[resolved] ?: continue
        bump(proj.id)
        proj.parentProjectId?.takeIf { it.isNotBlank() }?.let { parentId ->
            if (byId.containsKey(parentId)) bump(parentId)
        }
        bump(ProjectRepository.domainTargetId(proj.domain))
    }
    return counts
}

/**
 * `⚡ Canlı` görünümü için iki katmanlı komuta destesini üretir:
 * 1. [LiveCommandDeck.activeNow]: Şu an çalışan, yanıt/onay bekleyen veya alt dalı çalışan tüm işler.
 *    (Sistem gürültüsü dışındaki tüm aktif kullanıcı/takip işleri; ebeveyni durmuş ama alt dalı çalışanlar dahil!)
 * 2. [LiveCommandDeck.recentFocus]: Sabitlenmiş veya son 24 saatte üzerinde çalışılmış en güncel işler
 *    (böylece işi yeni biten konuya hemen yeni emir verilebilir veya alt dal açılabilir).
 */
fun buildLiveCommandDeck(
    rows: List<DrawerRow>,
    sourceOf: (DrawerRow) -> String?,
    projects: List<ProjectEntity>,
    sessionProjectMap: Map<String, String>,
    selectedDomain: String = PROJECT_DOMAIN_ALL,
    selectedProjectId: String? = null,
    query: String = "",
    nowEpochSeconds: Double = System.currentTimeMillis() / 1000.0,
    cwdOf: (DrawerRow) -> String? = { null },
    busyOf: (DrawerRow) -> Boolean = { it.working },
): LiveCommandDeck {
    val q = query.trim().lowercase(Locale.ROOT)
    val recentCutoff = nowEpochSeconds - 86_400.0 // son 24 saat

    val domainFiltered = ProjectRepository.filterByProject(
        items = rows.filter { !it.archived && !isEmptyConversationRow(it) },
        sessionKeysOf = { r -> listOf(r.dbId, r.liveId, r.key).filter { it.isNotBlank() } },
        sessionMap = sessionProjectMap,
        projects = projects,
        selectedDomain = selectedDomain,
        selectedProjectId = selectedProjectId,
        sessionCwdOf = cwdOf,
    )

    val activeList = ArrayList<DrawerRow>()
    val recentList = ArrayList<DrawerRow>()
    val seenIds = HashSet<String>()

    for (row in domainFiltered) {
        val origin = classifySessionOrigin(row, sourceOf(row))
        if (origin == SessionOrigin.SYSTEM_INTERNAL && !row.pinned && !row.followed) continue

        val matchesQuery = q.isEmpty() ||
            row.title.lowercase(Locale.ROOT).contains(q) ||
            row.preview.lowercase(Locale.ROOT).contains(q) ||
            row.childRows.any { it.title.lowercase(Locale.ROOT).contains(q) }
        if (!matchesQuery) continue

        val selfActive = isWorkRowBusyOrLive(row, busyOf)
        val hasActiveChild = row.childRows.any { isWorkRowBusyOrLive(it, busyOf) }

        val cid = canonicalRowSessionId(row)
        if (selfActive || hasActiveChild) {
            if (seenIds.add(cid)) activeList += row
        } else if (origin.isUserTopic || row.pinned || row.followed || isUserBranchRow(row)) {
            if (row.pinned || row.epochSeconds >= recentCutoff) {
                if (seenIds.add(cid)) recentList += row
            }
        }
    }

    val sortedActive = activeList.sortedWith(
        compareByDescending<DrawerRow> { busyOf(it) || it.working }
            .thenByDescending { it.dot == "yellow" }
            .thenByDescending { it.epochSeconds },
    )
    val sortedRecent = recentList.sortedWith(
        compareByDescending<DrawerRow> { it.pinned }
            .thenByDescending { it.epochSeconds },
    ).take(14)

    return LiveCommandDeck(
        activeNow = sortedActive,
        recentFocus = sortedRecent,
    )
}

/**
 * `🗂 Projeler` görünümü ("ilk baktığım ekranda tüm projelerimin aktif işlemlerini görme") için
 * proje kartlarını ve projesiz işler listesini üretir.
 *
 * Sıralama: Aktif çalışan işi olan projeler EN ÜSTTE → Sabit projeler → Son etkinliği en yeni projeler.
 */
fun buildProjectMissionBoard(
    rows: List<DrawerRow>,
    projects: List<ProjectEntity>,
    sessionProjectMap: Map<String, String>,
    sourceOf: (DrawerRow) -> String?,
    selectedDomain: String = PROJECT_DOMAIN_ALL,
    selectedProjectId: String? = null,
    query: String = "",
    cwdOf: (DrawerRow) -> String? = { null },
    busyOf: (DrawerRow) -> Boolean = { it.working },
    telemetryOf: (DrawerRow) -> com.hermes.mobile.data.SessionTelemetrySnapshot? = { null },
): ProjectMissionBoardModel {
    val q = query.trim().lowercase(Locale.ROOT)
    val userRows = rows.filter { row ->
        if (row.archived || isEmptyConversationRow(row)) return@filter false
        val origin = classifySessionOrigin(row, sourceOf(row))
        origin.isUserTopic || row.pinned || row.followed || isUserBranchRow(row) || isWorkRowBusyOrLive(row, busyOf)
    }

    val projectsById = projects.associateBy { it.id }
    val subProjectsByParent = projects
        .filter { !it.parentProjectId.isNullOrBlank() }
        .groupBy { it.parentProjectId.orEmpty() }

    // Üst proje ID -> o projeye (veya alt-projelerine) ait oturumlar
    val bucketByRootProject = HashMap<String, MutableList<DrawerRow>>()
    val unassigned = ArrayList<DrawerRow>()

    // Ayrıca başka bir alt-projeye özel atanmış kullanıcı alt dallarını da kendi projesinde göster
    val candidateRows = buildList {
        userRows.forEach { r ->
            add(r)
            r.childRows.filter { isUserBranchRow(it) && !it.archived }.forEach { child ->
                val childPid = ProjectRepository.resolveProjectIdForSession(
                    sessionKeys = listOf(child.dbId, child.liveId, child.key),
                    sessionCwd = cwdOf(child),
                    sessionMap = sessionProjectMap,
                    projects = projects,
                )
                val parentPid = ProjectRepository.resolveProjectIdForSession(
                    sessionKeys = listOf(r.dbId, r.liveId, r.key),
                    sessionCwd = cwdOf(r),
                    sessionMap = sessionProjectMap,
                    projects = projects,
                )
                if (childPid != null && childPid != parentPid) add(child)
            }
        }
    }

    for (row in candidateRows) {
        val matchesQuery = q.isEmpty() ||
            row.title.lowercase(Locale.ROOT).contains(q) ||
            row.preview.lowercase(Locale.ROOT).contains(q)

        val resolved = ProjectRepository.resolveProjectIdForSession(
            sessionKeys = listOf(row.dbId, row.liveId, row.key),
            sessionCwd = cwdOf(row),
            sessionMap = sessionProjectMap,
            projects = projects,
        )
        val proj = resolved?.let { projectsById[it] }
        if (proj != null) {
            val rootId = proj.parentProjectId?.takeIf { projectsById.containsKey(it) } ?: proj.id
            // Eğer kullanıcı belirli bir alt-proje seçtiyse yalnız o alt-projenin işlerini tut
            if (selectedProjectId != null && selectedProjectId != rootId && selectedProjectId != proj.id) {
                continue
            }
            if (matchesQuery || proj.name.lowercase(Locale.ROOT).contains(q)) {
                bucketByRootProject.getOrPut(rootId) { ArrayList() }.add(row)
            }
        } else {
            // Domain etiketi ("domain:Yazılım") varsa seçili alana uyuyorsa projesiz (henüz somut projeye atanmamış) sayılır
            val domTag = ProjectRepository.parseDomainTarget(resolved)
            val domainMatches = selectedDomain == PROJECT_DOMAIN_ALL ||
                (domTag != null && domTag.equals(selectedDomain, ignoreCase = true))
            if (selectedProjectId == null && domainMatches && matchesQuery) {
                unassigned += row
            }
        }
    }

    val topProjects = projects.filter { proj ->
        val isRoot = proj.parentProjectId == null || !projectsById.containsKey(proj.parentProjectId)
        if (!isRoot) return@filter false
        val domainOk = selectedDomain == PROJECT_DOMAIN_ALL || proj.domain.equals(selectedDomain, ignoreCase = true)
        if (!domainOk) return@filter false
        if (selectedProjectId != null) {
            val subs = subProjectsByParent[proj.id].orEmpty()
            if (proj.id != selectedProjectId && subs.none { it.id == selectedProjectId }) return@filter false
        }
        true
    }

    val cards = topProjects.mapNotNull { rootProj ->
        val subs = subProjectsByParent[rootProj.id].orEmpty()
        val rawSessions = bucketByRootProject[rootProj.id].orEmpty()
            .distinctBy { canonicalRowSessionId(it) }
        val sortedSessions = rawSessions.sortedWith(
            compareByDescending<DrawerRow> { busyOf(it) || it.working || it.childRows.any { c -> busyOf(c) || c.working } }
                .thenByDescending { it.dot == "yellow" }
                .thenByDescending { it.pinned }
                .thenByDescending { it.epochSeconds },
        )
        val projMatchesQuery = q.isEmpty() ||
            rootProj.name.lowercase(Locale.ROOT).contains(q) ||
            rootProj.domain.lowercase(Locale.ROOT).contains(q) ||
            subs.any { it.name.lowercase(Locale.ROOT).contains(q) }
        if (!projMatchesQuery && sortedSessions.isEmpty()) return@mapNotNull null

        val activeJobs = sortedSessions.count { s ->
            busyOf(s) || s.working || s.childRows.any { c -> busyOf(c) || c.working }
        }
        val waitingJobs = sortedSessions.count { s ->
            !busyOf(s) && !s.working && s.dot == "yellow"
        }
        val lastEpoch = maxOf(
            sortedSessions.maxOfOrNull { it.epochSeconds } ?: 0.0,
            rootProj.updatedAtMs / 1000.0,
        )
        val modelCounts = computeProjectModelCounts(sortedSessions)
        var toolSum = 0
        var tokenSum = 0L
        for (s in sortedSessions) {
            val t = telemetryOf(s)
            if (t != null) {
                toolSum += t.toolCallCount
                tokenSum += t.totalTokens
            }
            for (c in s.childRows) {
                val ct = telemetryOf(c)
                if (ct != null) {
                    toolSum += ct.toolCallCount
                    tokenSum += ct.totalTokens
                }
            }
        }
        val latestSession = sortedSessions.maxByOrNull { it.epochSeconds }
        val latestTelemetry = latestSession?.let(telemetryOf)
        val latestDetail = latestTelemetry?.activeOperation?.takeIf { it.isNotBlank() }
            ?: latestTelemetry?.serverActivityDescription?.takeIf { it.isNotBlank() }
            ?: latestSession?.preview?.takeIf { it.isNotBlank() }
        val latestModel = latestSession
            ?.let { AgyModelDisplay.formatModelName(it.model.ifBlank { it.liveSession?.model }) }
            ?.takeIf { it.isNotBlank() }
        ProjectWorkCardModel(
            project = rootProj,
            subProjects = subs,
            sessions = sortedSessions,
            activeJobCount = activeJobs,
            waitingJobCount = waitingJobs,
            lastActivityEpoch = lastEpoch,
            modelCounts = modelCounts,
            totalToolCalls = toolSum,
            totalTokens = tokenSum,
            latestChangeTitle = latestSession?.let { displayLabel(it.title) },
            latestChangeDetail = latestDetail,
            latestChangeModel = latestModel,
        )
    }.sortedWith(
        compareByDescending<ProjectWorkCardModel> { it.activeJobCount > 0 }
            .thenByDescending { it.waitingJobCount > 0 }
            .thenByDescending { it.project.pinned }
            .thenByDescending { it.sessions.isNotEmpty() }
            .thenByDescending { it.lastActivityEpoch },
    )

    val sortedUnassigned = unassigned
        .distinctBy { canonicalRowSessionId(it) }
        .sortedWith(
            compareByDescending<DrawerRow> { isWorkRowBusyOrLive(it, busyOf) }
                .thenByDescending { it.pinned }
                .thenByDescending { it.epochSeconds },
        )

    return ProjectMissionBoardModel(
        projectCards = cards,
        unassignedSessions = sortedUnassigned,
    )
}

fun computeWorkOverviewStats(
    rows: List<DrawerRow>,
    projects: List<ProjectEntity>,
    sessionProjectMap: Map<String, String>,
    sourceOf: (DrawerRow) -> String?,
    nowEpochSeconds: Double = System.currentTimeMillis() / 1000.0,
    cwdOf: (DrawerRow) -> String? = { null },
    busyOf: (DrawerRow) -> Boolean = { it.working },
): WorkOverviewStats {
    val liveCounts = computeProjectLiveCounts(rows, projects, sessionProjectMap, cwdOf, busyOf)
    val deck = buildLiveCommandDeck(
        rows = rows,
        sourceOf = sourceOf,
        projects = projects,
        sessionProjectMap = sessionProjectMap,
        nowEpochSeconds = nowEpochSeconds,
        cwdOf = cwdOf,
        busyOf = busyOf,
    )
    val projectsById = projects.associateBy { it.id }
    var unassigned = 0
    var waiting = 0
    var branchCount = 0

    for (row in rows) {
        if (row.archived || isEmptyConversationRow(row)) continue
        if (row.dot == "yellow" && !busyOf(row)) waiting++
        branchCount += row.childRows.count { isUserBranchRow(it) }
        if (isUserBranchRow(row)) branchCount++

        val origin = classifySessionOrigin(row, sourceOf(row))
        if (!origin.isUserTopic && !row.pinned && !row.followed) continue
        val resolved = ProjectRepository.resolveProjectIdForSession(
            sessionKeys = listOf(row.dbId, row.liveId, row.key),
            sessionCwd = cwdOf(row),
            sessionMap = sessionProjectMap,
            projects = projects,
        )
        if (resolved == null || !projectsById.containsKey(resolved)) {
            unassigned++
        }
    }

    val topProjects = projects.filter { it.parentProjectId == null || !projectsById.containsKey(it.parentProjectId) }
    val activeProjCount = topProjects.count { (liveCounts[it.id] ?: 0) > 0 }

    return WorkOverviewStats(
        activeNowCount = deck.activeNow.size,
        waitingCount = waiting,
        recentFocusCount = deck.recentFocus.size,
        totalProjectsCount = topProjects.size,
        activeProjectsCount = activeProjCount,
        unassignedCount = unassigned,
        userBranchesCount = branchCount,
    )
}

// ══════════════════════════════════════════════════════════════════════════════
// 2. ETKİLEŞİMLİ KOMUTA MERKEZİ BİLEŞENLERİ (Compose UI)
// ══════════════════════════════════════════════════════════════════════════════

/**
 * İlk ekranın (`Sohbetler`) üst mod seçicisi ve canlı durum özeti:
 * - `⚡ Canlı` (Aktif işler + son odak konular)
 * - `🗂 Projeler` (Tüm projeler + içlerindeki aktif işlemler + projesiz işler)
 * - `📋 Konular` (Tüm sohbet kartları + toplu proje atama)
 */
@Composable
fun MissionControlModeBar(
    viewMode: HomeViewMode,
    stats: WorkOverviewStats,
    unassignedFilterActive: Boolean,
    bulkMode: Boolean,
    refreshing: Boolean,
    onSelectViewMode: (HomeViewMode) -> Unit,
    onSelectUnassignedQuick: () -> Unit,
    onToggleBulkMode: () -> Unit,
    onNewChat: () -> Unit,
    onRefresh: () -> Unit,
) {
    Row(
        Modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState())
            .padding(horizontal = 12.dp, vertical = 6.dp),
        horizontalArrangement = Arrangement.spacedBy(7.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        // ⚡ Canlı Komuta
        ModeTabChip(
            label = buildString {
                append(S.t2("⚡ Canlı", "⚡ Live"))
                if (stats.activeNowCount > 0) append(" ${stats.activeNowCount}")
            },
            selected = viewMode == HomeViewMode.Stream,
            livePulse = stats.activeNowCount > 0,
            onClick = { onSelectViewMode(HomeViewMode.Stream) },
        )

        // 🗂 Projeler Panosu
        ModeTabChip(
            label = buildString {
                append(S.t2("🗂 Projeler", "🗂 Projects"))
                if (stats.activeProjectsCount > 0) append(" · ${stats.activeProjectsCount} aktif")
                else if (stats.totalProjectsCount > 0) append(" ${stats.totalProjectsCount}")
            },
            selected = viewMode == HomeViewMode.Projects,
            livePulse = stats.activeProjectsCount > 0 && viewMode != HomeViewMode.Projects,
            onClick = { onSelectViewMode(HomeViewMode.Projects) },
        )

        // 📋 Tüm Konular
        ModeTabChip(
            label = S.t2("📋 Konular", "📋 Topics"),
            selected = viewMode == HomeViewMode.Cards && !unassignedFilterActive,
            livePulse = false,
            onClick = { onSelectViewMode(HomeViewMode.Cards) },
        )

        // 📥 Projesiz İşler Hızlı Yakalama Çipi
        if (stats.unassignedCount > 0) {
            ModeTabChip(
                label = S.t2("📥 Projesiz ${stats.unassignedCount}", "📥 Unfiled ${stats.unassignedCount}"),
                selected = unassignedFilterActive,
                livePulse = false,
                accentBorder = true,
                onClick = onSelectUnassignedQuick,
            )
        }

        // ☑ Toplu Projeye Ata Modu
        Surface(
            onClick = onToggleBulkMode,
            shape = RoundedCornerShape(18.dp),
            color = if (bulkMode) HermesColors.Midground else HermesColors.SurfaceDim,
            border = androidx.compose.foundation.BorderStroke(
                1.dp,
                if (bulkMode) HermesColors.Midground else HermesColors.Border,
            ),
        ) {
            Row(
                Modifier.padding(horizontal = 11.dp, vertical = 7.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Icon(
                    Icons.Default.Checklist,
                    contentDescription = null,
                    tint = if (bulkMode) HermesColors.OnAccent else HermesColors.TextSecondary,
                    modifier = Modifier.size(14.dp),
                )
                Text(
                    S.t2("Toplu Ata", "Bulk Move"),
                    color = if (bulkMode) HermesColors.OnAccent else HermesColors.TextSecondary,
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = if (bulkMode) FontWeight.SemiBold else FontWeight.Normal,
                )
            }
        }

        IconButton(onClick = onNewChat, modifier = Modifier.size(34.dp)) {
            Icon(Icons.Default.Add, S.t2("Yeni sohbet", "New chat"), tint = HermesColors.Midground)
        }
        IconButton(enabled = !refreshing, onClick = onRefresh, modifier = Modifier.size(34.dp)) {
            Icon(
                imageVector = Icons.Default.Refresh,
                contentDescription = S.t2("Yenile", "Refresh"),
                tint = HermesColors.TextSecondary,
                modifier = Modifier.size(18.dp),
            )
        }
    }
}

@Composable
private fun ModeTabChip(
    label: String,
    selected: Boolean,
    livePulse: Boolean,
    accentBorder: Boolean = false,
    onClick: () -> Unit,
) {
    val bg = when {
        selected -> HermesColors.Midground
        livePulse -> HermesColors.Online.copy(alpha = 0.14f)
        else -> HermesColors.SurfaceCard
    }
    val borderCol = when {
        selected -> HermesColors.Midground
        livePulse -> HermesColors.Online.copy(alpha = 0.6f)
        accentBorder -> HermesColors.Busy.copy(alpha = 0.55f)
        else -> HermesColors.Border
    }
    val fg = when {
        selected -> HermesColors.OnAccent
        livePulse -> HermesColors.Online
        else -> HermesColors.TextPrimary
    }
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(18.dp),
        color = bg,
        border = androidx.compose.foundation.BorderStroke(1.dp, borderCol),
        modifier = Modifier.heightIn(min = 36.dp),
    ) {
        Row(
            Modifier.padding(horizontal = 13.dp, vertical = 7.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(5.dp),
        ) {
            if (livePulse) {
                Box(
                    Modifier
                        .size(7.dp)
                        .clip(CircleShape)
                        .background(if (selected) HermesColors.OnAccent else HermesColors.Online),
                )
            }
            Text(
                text = label,
                color = fg,
                style = MaterialTheme.typography.labelMedium,
                fontWeight = if (selected || livePulse) FontWeight.SemiBold else FontWeight.Medium,
            )
        }
    }
}

/**
 * Her iş kartının altında yer alan **tek dokunuş komuta şeridi**:
 * - `📁 ProjeAdı ▾` veya `+ 📁 Projeye Ata`
 * - `⚡ Emir Ver`
 * - `🌿 Alt Dal`
 * - `⏹ Durdur` (yalnızca aktif çalışırken)
 */
@Composable
fun WorkCardQuickActionBar(
    projectName: String?,
    busy: Boolean,
    onAssignProject: () -> Unit,
    onQuickCommand: () -> Unit,
    onBranch: () -> Unit,
    onStop: (() -> Unit)? = null,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState())
            .padding(top = 6.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        // 1. Projeye Ata / Değiştir Çipi
        val hasProj = !projectName.isNullOrBlank()
        Surface(
            onClick = onAssignProject,
            shape = RoundedCornerShape(10.dp),
            color = if (hasProj) HermesColors.Midground.copy(alpha = 0.14f) else HermesColors.Busy.copy(alpha = 0.13f),
            border = androidx.compose.foundation.BorderStroke(
                1.dp,
                if (hasProj) HermesColors.Midground.copy(alpha = 0.4f) else HermesColors.Busy.copy(alpha = 0.45f),
            ),
        ) {
            Row(
                Modifier.padding(horizontal = 9.dp, vertical = 5.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Icon(
                    if (hasProj) Icons.Default.Folder else Icons.Default.FolderOpen,
                    contentDescription = null,
                    tint = if (hasProj) HermesColors.Midground else HermesColors.Busy,
                    modifier = Modifier.size(13.dp),
                )
                Text(
                    text = if (hasProj) "$projectName ▾" else S.t2("+ Projeye Ata", "+ Assign Project"),
                    color = if (hasProj) HermesColors.Midground else HermesColors.Busy,
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }

        // 2. ⚡ Emir Ver
        Surface(
            onClick = onQuickCommand,
            shape = RoundedCornerShape(10.dp),
            color = HermesColors.Online.copy(alpha = 0.13f),
            modifier = Modifier.border(1.dp, HermesColors.Online.copy(alpha = 0.4f), RoundedCornerShape(10.dp)),
        ) {
            Row(
                Modifier.padding(horizontal = 9.dp, vertical = 5.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(3.dp),
            ) {
                Icon(
                    Icons.Default.Bolt,
                    contentDescription = null,
                    tint = HermesColors.Online,
                    modifier = Modifier.size(13.dp),
                )
                Text(
                    text = if (busy) S.t2("Müdahale / Emir", "Steer / Command") else S.t2("Emir Ver", "Command"),
                    color = HermesColors.Online,
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.SemiBold,
                )
            }
        }

        // 3. 🌿 Alt Dal Aç
        Surface(
            onClick = onBranch,
            shape = RoundedCornerShape(10.dp),
            color = HermesColors.SurfaceDim,
            modifier = Modifier.border(1.dp, HermesColors.BorderStrong, RoundedCornerShape(10.dp)),
        ) {
            Row(
                Modifier.padding(horizontal = 9.dp, vertical = 5.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Icon(
                    Icons.AutoMirrored.Filled.CallSplit,
                    contentDescription = null,
                    tint = HermesColors.TextPrimary,
                    modifier = Modifier.size(13.dp),
                )
                Text(
                    text = S.t2("Alt Dal Aç", "Branch"),
                    color = HermesColors.TextPrimary,
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.Medium,
                )
            }
        }

        // 4. ⏹ Durdur (yalnız aktif çalışırken)
        if (busy && onStop != null) {
            Surface(
                onClick = onStop,
                shape = RoundedCornerShape(10.dp),
                color = HermesColors.Danger.copy(alpha = 0.14f),
                modifier = Modifier.border(1.dp, HermesColors.Danger.copy(alpha = 0.45f), RoundedCornerShape(10.dp)),
            ) {
                Row(
                    Modifier.padding(horizontal = 9.dp, vertical = 5.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(3.dp),
                ) {
                    Icon(
                        Icons.Default.Stop,
                        contentDescription = null,
                        tint = HermesColors.Danger,
                        modifier = Modifier.size(13.dp),
                    )
                    Text(
                        text = S.t2("Durdur", "Stop"),
                        color = HermesColors.Danger,
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.SemiBold,
                    )
                }
            }
        }
    }
}

/**
 * Ebeveyn kartın altında hem kullanıcının açtığı `🌿 Alt Dallar`ı hem de `↳ Alt Ajanlar`ı
 * gösteren ve her dala doğrudan `⚡ Emir Ver` veya `↗ Aç` imkanı tanıyan gelişmiş dal ağacı.
 */
@Composable
fun InteractiveBranchTree(
    childRows: List<DrawerRow>,
    busyOf: (DrawerRow) -> Boolean = { it.working },
    onOpenChild: (DrawerRow) -> Unit,
    onCommandChild: (DrawerRow) -> Unit,
    onAssignChildProject: ((DrawerRow) -> Unit)? = null,
) {
    if (childRows.isEmpty()) return
    val userBranchesCount = remember(childRows) { childRows.count { isUserBranchRow(it) } }
    val workingCount = remember(childRows) { childRows.count { busyOf(it) || it.working || it.dot == "green" } }
    var expanded by rememberSaveable(childRows.size, userBranchesCount > 0, workingCount > 0) {
        mutableStateOf(userBranchesCount > 0 || workingCount > 0)
    }

    val summaryTitle = buildString {
        if (userBranchesCount > 0) {
            append("🌿 $userBranchesCount " + S.t2("Alt Dal", "Branches"))
            val subCount = childRows.size - userBranchesCount
            if (subCount > 0) append(" · $subCount " + S.t2("Alt Ajan", "Subagents"))
        } else {
            append("↳ ${childRows.size} " + S.t2("Alt Ajan", "Subagents"))
        }
        append(" · ")
        append(
            if (workingCount > 0) "$workingCount " + S.t2("Çalışıyor", "Working")
            else S.t2("Hazır", "Ready"),
        )
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 6.dp)
            .clip(RoundedCornerShape(10.dp))
            .background(HermesColors.SurfaceDim.copy(alpha = 0.75f))
            .border(1.dp, HermesColors.Border, RoundedCornerShape(10.dp))
            .padding(horizontal = 9.dp, vertical = 6.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clickable { expanded = !expanded }
                .padding(vertical = 2.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Icon(
                if (userBranchesCount > 0) Icons.AutoMirrored.Filled.CallSplit else Icons.AutoMirrored.Filled.CallMerge,
                contentDescription = null,
                tint = if (workingCount > 0) HermesColors.Online else HermesColors.Midground,
                modifier = Modifier.size(14.dp),
            )
            Text(
                text = summaryTitle,
                color = HermesColors.TextPrimary,
                style = MaterialTheme.typography.labelSmall,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.weight(1f),
            )
            Text(
                text = if (expanded) S.t2("▴ Gizle", "▴ Hide") else S.t2("▾ Göster", "▾ Show"),
                color = HermesColors.TextMuted,
                style = MaterialTheme.typography.labelSmall,
            )
        }

        AnimatedVisibility(visible = expanded) {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                childRows.forEachIndexed { idx, child ->
                    val isLast = idx == childRows.lastIndex
                    val prefix = if (isLast) "└─" else "├─"
                    val isBranch = isUserBranchRow(child)
                    val childWorking = busyOf(child) || child.working || child.dot == "green"
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(8.dp))
                            .background(HermesColors.SurfaceCard.copy(alpha = 0.85f))
                            .clickable { onOpenChild(child) }
                            .padding(horizontal = 8.dp, vertical = 5.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Text(
                            text = if (isBranch) "$prefix 🌿" else "$prefix 🤖",
                            color = HermesColors.Midground,
                            style = MaterialTheme.typography.labelSmall,
                        )
                        Column(Modifier.weight(1f)) {
                            Text(
                                text = displayLabel(child.title),
                                color = HermesColors.TextPrimary,
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.Medium,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            if (child.preview.isNotBlank()) {
                                Text(
                                    text = child.preview,
                                    color = HermesColors.TextMuted,
                                    style = MaterialTheme.typography.labelSmall,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                        if (childWorking) {
                            MiniStatusPill(S.t2("çalışıyor", "working"), HermesColors.Online)
                        }
                        Surface(
                            onClick = { onCommandChild(child) },
                            shape = RoundedCornerShape(7.dp),
                            color = HermesColors.Online.copy(alpha = 0.14f),
                        ) {
                            Text(
                                text = "⚡",
                                style = MaterialTheme.typography.labelSmall,
                                modifier = Modifier.padding(horizontal = 7.dp, vertical = 4.dp),
                            )
                        }
                        if (onAssignChildProject != null && isBranch) {
                            Surface(
                                onClick = { onAssignChildProject(child) },
                                shape = RoundedCornerShape(7.dp),
                                color = HermesColors.Midground.copy(alpha = 0.14f),
                            ) {
                                Text(
                                    text = "📁",
                                    style = MaterialTheme.typography.labelSmall,
                                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 4.dp),
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun MiniStatusPill(text: String, color: Color) {
    Text(
        text = text,
        color = color,
        style = MaterialTheme.typography.labelSmall,
        fontWeight = FontWeight.SemiBold,
        modifier = Modifier
            .clip(RoundedCornerShape(6.dp))
            .background(color.copy(alpha = 0.14f))
            .padding(horizontal = 6.dp, vertical = 2.dp),
    )
}

/**
 * `⚡ Canlı` Komuta Görünümü:
 * 1. Şu an çalışan & onay/yanıt bekleyen tüm işlemler (doğrudan Emir Ver · Alt Dal Aç · Projeye Ata · Durdur)
 * 2. Bugün / Sabit üzerinde çalıştığınız son odak konular (tek dokunuşla devam et veya alt dal aç)
 */
@Composable
fun LiveCommandCenterList(
    deck: LiveCommandDeck,
    listState: LazyListState,
    projects: List<ProjectEntity>,
    sessionProjectMap: Map<String, String>,
    projectNameById: Map<String, String>,
    bulkMode: Boolean,
    selectedSessionIds: Set<String>,
    onToggleSelectSession: (String) -> Unit,
    cwdOf: (DrawerRow) -> String?,
    busyOf: (DrawerRow) -> Boolean,
    speedOf: (DrawerRow) -> String?,
    messageCountOf: (DrawerRow) -> Int,
    onOpenRow: (DrawerRow) -> Unit,
    onCommandRow: (DrawerRow) -> Unit,
    onBranchRow: (DrawerRow) -> Unit,
    onAssignProjectRow: (DrawerRow) -> Unit,
    onStopRow: (DrawerRow) -> Unit,
    onSwitchToProjectsBoard: () -> Unit,
) {
    LazyColumn(
        state = listState,
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
        verticalArrangement = Arrangement.spacedBy(9.dp),
    ) {
        // Bölüm 1: Şu An Aktif İşlemler
        item(key = "live-header-active") {
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 2.dp, vertical = 2.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Box(
                        Modifier
                            .size(9.dp)
                            .clip(CircleShape)
                            .background(if (deck.activeNow.isNotEmpty()) HermesColors.Online else HermesColors.TextFaint),
                    )
                    Text(
                        text = if (deck.activeNow.isNotEmpty()) {
                            S.t2("Şu An Aktif İşlemler (${deck.activeNow.size})", "Active Operations Now (${deck.activeNow.size})")
                        } else {
                            S.t2("Şu An Çalışan İşlem Yok", "No Operations Running Right Now")
                        },
                        color = HermesColors.TextPrimary,
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold,
                    )
                }
                TextButton(onClick = onSwitchToProjectsBoard) {
                    Text(
                        S.t2("🗂 Proje Panosu ›", "🗂 Project Board ›"),
                        color = HermesColors.Midground,
                        style = MaterialTheme.typography.labelMedium,
                    )
                }
            }
        }

        if (deck.activeNow.isEmpty()) {
            item(key = "live-active-empty-banner") {
                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = HermesColors.SurfaceCard,
                    modifier = Modifier
                        .fillMaxWidth()
                        .border(1.dp, HermesColors.Border, RoundedCornerShape(14.dp)),
                ) {
                    Text(
                        text = S.t2(
                            "Şu an arka planda çalışan ajan yok. Aşağıdaki son çalıştığın işlere tek dokunuşla emir verebilir, alt dal açabilir veya projeye atayabilirsin.",
                            "No background agents running right now. Send a command, open a sub-branch, or assign any recent topic below.",
                        ),
                        color = HermesColors.TextSecondary,
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.padding(14.dp),
                    )
                }
            }
        } else {
            items(deck.activeNow, key = { "live-act-${it.key}" }) { row ->
                val projLabel = ProjectRepository.badgeLabelForSession(
                    sessionKeys = listOf(row.dbId, row.liveId, row.key),
                    sessionCwd = cwdOf(row),
                    sessionMap = sessionProjectMap,
                    projects = projects,
                    projectNameById = projectNameById,
                )
                val sid = canonicalRowSessionId(row)
                LiveWorkCommandCard(
                    row = row,
                    projectName = projLabel,
                    busy = busyOf(row),
                    speed = speedOf(row),
                    messageCount = messageCountOf(row),
                    bulkMode = bulkMode,
                    selected = sid in selectedSessionIds,
                    onToggleSelect = { onToggleSelectSession(sid) },
                    onOpen = { onOpenRow(row) },
                    onOpenChild = onOpenRow,
                    onCommand = { onCommandRow(row) },
                    onCommandChild = onCommandRow,
                    onBranch = { onBranchRow(row) },
                    onAssignProject = { onAssignProjectRow(row) },
                    onAssignChildProject = onAssignProjectRow,
                    onStop = { onStopRow(row) },
                )
            }
        }

        // Bölüm 2: Son Aktif / Sabit Çalışma Masası
        if (deck.recentFocus.isNotEmpty()) {
            item(key = "live-header-recent") {
                Spacer(Modifier.height(4.dp))
                Text(
                    text = S.t2(
                        "Son Çalıştığım & Sabit İşler (${deck.recentFocus.size})",
                        "Recent & Pinned Focus (${deck.recentFocus.size})",
                    ),
                    color = HermesColors.TextSecondary,
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.padding(horizontal = 2.dp, vertical = 2.dp),
                )
            }
            items(deck.recentFocus, key = { "live-rec-${it.key}" }) { row ->
                val projLabel = ProjectRepository.badgeLabelForSession(
                    sessionKeys = listOf(row.dbId, row.liveId, row.key),
                    sessionCwd = cwdOf(row),
                    sessionMap = sessionProjectMap,
                    projects = projects,
                    projectNameById = projectNameById,
                )
                val sid = canonicalRowSessionId(row)
                LiveWorkCommandCard(
                    row = row,
                    projectName = projLabel,
                    busy = busyOf(row),
                    speed = speedOf(row),
                    messageCount = messageCountOf(row),
                    bulkMode = bulkMode,
                    selected = sid in selectedSessionIds,
                    onToggleSelect = { onToggleSelectSession(sid) },
                    onOpen = { onOpenRow(row) },
                    onOpenChild = onOpenRow,
                    onCommand = { onCommandRow(row) },
                    onCommandChild = onCommandRow,
                    onBranch = { onBranchRow(row) },
                    onAssignProject = { onAssignProjectRow(row) },
                    onAssignChildProject = onAssignProjectRow,
                    onStop = null,
                )
            }
        }

        item(key = "live-bottom-pad") { Spacer(Modifier.height(16.dp)) }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun LiveWorkCommandCard(
    row: DrawerRow,
    projectName: String?,
    busy: Boolean,
    speed: String?,
    messageCount: Int,
    bulkMode: Boolean,
    selected: Boolean,
    onToggleSelect: () -> Unit,
    onOpen: () -> Unit,
    onOpenChild: (DrawerRow) -> Unit,
    onCommand: () -> Unit,
    onCommandChild: (DrawerRow) -> Unit,
    onBranch: () -> Unit,
    onAssignProject: () -> Unit,
    onAssignChildProject: (DrawerRow) -> Unit,
    onStop: (() -> Unit)?,
) {
    val branchRecord = SessionBranchStore.recordFor(row.dbId) ?: SessionBranchStore.recordFor(row.liveId)
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(HermesColors.SurfaceCard)
            .workingBorder(busy, RoundedCornerShape(16.dp), if (selected) HermesColors.Midground else HermesColors.Border)
            .combinedClickable(
                onClick = { if (bulkMode) onToggleSelect() else onOpen() },
                onLongClick = onToggleSelect,
            )
            .padding(horizontal = 14.dp, vertical = 12.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (bulkMode) {
                Icon(
                    if (selected) Icons.Default.CheckBox else Icons.Default.CheckBoxOutlineBlank,
                    contentDescription = null,
                    tint = if (selected) HermesColors.Midground else HermesColors.TextMuted,
                    modifier = Modifier.size(20.dp),
                )
            } else {
                val dotCol = when {
                    busy -> HermesColors.Online
                    row.dot == "yellow" -> HermesColors.Busy
                    row.dot == "red" -> HermesColors.Danger
                    else -> HermesColors.TextFaint
                }
                Box(Modifier.size(9.dp).clip(CircleShape).background(dotCol))
            }
            Column(Modifier.weight(1f)) {
                Text(
                    text = displayLabel(row.title),
                    color = HermesColors.TextPrimary,
                    style = MaterialTheme.typography.bodyLarge,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (branchRecord != null && branchRecord.parentTitle.isNotBlank()) {
                    Text(
                        text = "🌿 " + S.t2("Ana İş: ", "Parent: ") + branchRecord.parentTitle,
                        color = HermesColors.Midground,
                        style = MaterialTheme.typography.labelSmall,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            if (busy) {
                MiniStatusPill(speed ?: S.t2("çalışıyor", "working"), HermesColors.Online)
            } else if (row.dot == "yellow") {
                MiniStatusPill(S.t2("yanıt bekliyor", "waiting"), HermesColors.Busy)
            }
            Text(
                text = formatRelative(row.epochSeconds.takeIf { it > 0 }),
                color = HermesColors.TextFaint,
                style = MaterialTheme.typography.labelSmall,
            )
        }

        if (row.preview.isNotBlank()) {
            Spacer(Modifier.height(6.dp))
            Text(
                text = row.preview,
                color = HermesColors.TextSecondary,
                style = MaterialTheme.typography.bodySmall,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }

        if (messageCount > 0 || row.pinned) {
            Spacer(Modifier.height(4.dp))
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (row.pinned) {
                    Text("📌 Sabit", color = HermesColors.TextMuted, style = MaterialTheme.typography.labelSmall)
                }
                if (messageCount > 0) {
                    Text(
                        S.t2("$messageCount ileti", "$messageCount msgs"),
                        color = HermesColors.TextFaint,
                        style = MaterialTheme.typography.labelSmall,
                    )
                }
                Spacer(Modifier.weight(1f))
                Text(
                    text = S.t2("Sohbeti Aç ↗", "Open Chat ↗"),
                    color = HermesColors.Midground,
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.SemiBold,
                )
            }
        }

        WorkCardQuickActionBar(
            projectName = projectName,
            busy = busy,
            onAssignProject = onAssignProject,
            onQuickCommand = onCommand,
            onBranch = onBranch,
            onStop = onStop,
        )

        InteractiveBranchTree(
            childRows = row.childRows,
            busyOf = { it.working },
            onOpenChild = onOpenChild,
            onCommandChild = onCommandChild,
            onAssignChildProject = onAssignChildProject,
        )
    }
}

/**
 * `🗂 Projeler` İlk Bakış Proje & Aktif İşlemler Panosu:
 * Tüm projeleri, alt-projeleri, içlerindeki canlı/son işleri ve projesiz işleri tek ekranda toplar.
 */
@Composable
fun ProjectMissionBoardView(
    board: ProjectMissionBoardModel,
    listState: LazyListState,
    projects: List<ProjectEntity>,
    sessionProjectMap: Map<String, String>,
    bulkMode: Boolean,
    selectedSessionIds: Set<String>,
    onToggleBulkMode: () -> Unit,
    onToggleSelectSession: (String) -> Unit,
    onSelectAllUnassigned: (List<String>) -> Unit,
    cwdOf: (DrawerRow) -> String?,
    busyOf: (DrawerRow) -> Boolean,
    speedOf: (DrawerRow) -> String?,
    onOpenRow: (DrawerRow) -> Unit,
    onCommandRow: (DrawerRow) -> Unit,
    onBranchRow: (DrawerRow) -> Unit,
    onAssignProjectRow: (DrawerRow) -> Unit,
    onStopRow: (DrawerRow) -> Unit,
    onStartProjectChat: (ProjectEntity) -> Unit,
    onCreateProject: () -> Unit,
    onCreateSubProject: (ProjectEntity) -> Unit,
    onEditProject: (ProjectEntity) -> Unit,
    onSelectProjectFilter: (ProjectEntity) -> Unit,
) {
    val subNameById = remember(projects) {
        projects.filter { it.parentProjectId != null }.associate { it.id to it.name }
    }

    LazyColumn(
        state = listState,
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        // 1. Projesiz İşler Kutusu (varsa en üstte rahatça projelere dağıtmak için)
        if (board.unassignedSessions.isNotEmpty()) {
            item(key = "board-unassigned-card") {
                UnassignedInboxCard(
                    sessions = board.unassignedSessions,
                    projects = projects,
                    bulkMode = bulkMode,
                    selectedSessionIds = selectedSessionIds,
                    busyOf = busyOf,
                    onToggleBulkMode = onToggleBulkMode,
                    onToggleSelectSession = onToggleSelectSession,
                    onSelectAll = {
                        onSelectAllUnassigned(board.unassignedSessions.map(::canonicalRowSessionId))
                    },
                    onOpenRow = onOpenRow,
                    onCommandRow = onCommandRow,
                    onBranchRow = onBranchRow,
                    onAssignProjectRow = onAssignProjectRow,
                )
            }
        }

        // 2. Proje Kartları
        if (board.projectCards.isEmpty()) {
            item(key = "board-no-projects") {
                Surface(
                    shape = RoundedCornerShape(16.dp),
                    color = HermesColors.SurfaceCard,
                    modifier = Modifier
                        .fillMaxWidth()
                        .border(1.dp, HermesColors.Border, RoundedCornerShape(16.dp)),
                ) {
                    Column(
                        Modifier.padding(18.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Text(
                            S.t2("Bu alanda henüz proje yok.", "No projects in this domain yet."),
                            color = HermesColors.TextSecondary,
                            style = MaterialTheme.typography.bodyMedium,
                        )
                        Surface(
                            onClick = onCreateProject,
                            shape = RoundedCornerShape(12.dp),
                            color = HermesColors.Midground,
                        ) {
                            Text(
                                S.t2("+ Yeni Proje Oluştur", "+ Create New Project"),
                                color = HermesColors.OnAccent,
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.SemiBold,
                                modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp),
                            )
                        }
                    }
                }
            }
        } else {
            items(board.projectCards, key = { "proj-board-${it.project.id}" }) { card ->
                ProjectMissionCard(
                    card = card,
                    subProjectNameOf = { row ->
                        val resolved = ProjectRepository.resolveProjectIdForSession(
                            sessionKeys = listOf(row.dbId, row.liveId, row.key),
                            sessionCwd = cwdOf(row),
                            sessionMap = sessionProjectMap,
                            projects = projects,
                        )
                        resolved?.let { subNameById[it] }
                    },
                    busyOf = busyOf,
                    speedOf = speedOf,
                    onOpenRow = onOpenRow,
                    onCommandRow = onCommandRow,
                    onBranchRow = onBranchRow,
                    onAssignProjectRow = onAssignProjectRow,
                    onStopRow = onStopRow,
                    onStartProjectChat = { onStartProjectChat(card.project) },
                    onStartSubProjectChat = onStartProjectChat,
                    onCreateSubProject = { onCreateSubProject(card.project) },
                    onEditProject = { onEditProject(card.project) },
                    onOpenAllInProject = { onSelectProjectFilter(card.project) },
                )
            }
        }

        item(key = "board-bottom-pad") { Spacer(Modifier.height(16.dp)) }
    }
}

@Composable
private fun UnassignedInboxCard(
    sessions: List<DrawerRow>,
    projects: List<ProjectEntity>,
    bulkMode: Boolean,
    selectedSessionIds: Set<String>,
    busyOf: (DrawerRow) -> Boolean,
    onToggleBulkMode: () -> Unit,
    onToggleSelectSession: (String) -> Unit,
    onSelectAll: () -> Unit,
    onOpenRow: (DrawerRow) -> Unit,
    onCommandRow: (DrawerRow) -> Unit,
    onBranchRow: (DrawerRow) -> Unit,
    onAssignProjectRow: (DrawerRow) -> Unit,
) {
    val activeUnassigned = remember(sessions) { sessions.count { isWorkRowBusyOrLive(it, busyOf) } }
    var expanded by rememberSaveable { mutableStateOf(true) }
    val previewSlice = if (expanded) sessions.take(6) else sessions.take(2)

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(HermesColors.SurfaceCard)
            .border(1.dp, HermesColors.Busy.copy(alpha = 0.45f), RoundedCornerShape(16.dp))
            .padding(13.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(
            Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Icon(
                Icons.Default.FolderOpen,
                contentDescription = null,
                tint = HermesColors.Busy,
                modifier = Modifier.size(18.dp),
            )
            Column(Modifier.weight(1f)) {
                Text(
                    text = S.t2("📥 Projesiz İşler (${sessions.size})", "📥 Unassigned Work (${sessions.size})"),
                    color = HermesColors.TextPrimary,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold,
                )
                Text(
                    text = if (activeUnassigned > 0) {
                        S.t2("$activeUnassigned aktif iş henüz bir projeye atanmadı", "$activeUnassigned active jobs not filed yet")
                    } else {
                        S.t2("Tek dokunuşla veya toplu seçerek projelere dağıt", "Assign to projects in 1 tap or bulk select")
                    },
                    color = HermesColors.TextMuted,
                    style = MaterialTheme.typography.labelSmall,
                )
            }
            if (projects.isNotEmpty()) {
                Surface(
                    onClick = {
                        if (!bulkMode) onToggleBulkMode()
                        onSelectAll()
                    },
                    shape = RoundedCornerShape(10.dp),
                    color = HermesColors.Midground.copy(alpha = 0.16f),
                ) {
                    Text(
                        text = S.t2("☑ Tümünü Seç", "☑ Select All"),
                        color = HermesColors.Midground,
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.padding(horizontal = 9.dp, vertical = 5.dp),
                    )
                }
            }
            Text(
                text = if (expanded) "▴" else "▾",
                color = HermesColors.TextSecondary,
                modifier = Modifier.clickable { expanded = !expanded }.padding(4.dp),
            )
        }

        previewSlice.forEach { row ->
            val sid = canonicalRowSessionId(row)
            val isBusy = busyOf(row) || row.working
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(10.dp))
                    .background(HermesColors.SurfaceDim)
                    .clickable { if (bulkMode) onToggleSelectSession(sid) else onOpenRow(row) }
                    .padding(horizontal = 10.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(7.dp),
            ) {
                if (bulkMode) {
                    Checkbox(
                        checked = sid in selectedSessionIds,
                        onCheckedChange = { onToggleSelectSession(sid) },
                        modifier = Modifier.size(20.dp),
                    )
                } else {
                    Box(
                        Modifier
                            .size(8.dp)
                            .clip(CircleShape)
                            .background(if (isBusy) HermesColors.Online else HermesColors.Busy),
                    )
                }
                Column(Modifier.weight(1f)) {
                    Text(
                        text = displayLabel(row.title),
                        color = HermesColors.TextPrimary,
                        style = MaterialTheme.typography.bodySmall,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    if (row.preview.isNotBlank()) {
                        Text(
                            text = row.preview,
                            color = HermesColors.TextMuted,
                            style = MaterialTheme.typography.labelSmall,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
                Surface(
                    onClick = { onAssignProjectRow(row) },
                    shape = RoundedCornerShape(8.dp),
                    color = HermesColors.Busy.copy(alpha = 0.16f),
                ) {
                    Text(
                        text = S.t2("+ 📁 Ata", "+ 📁 File"),
                        color = HermesColors.Busy,
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 5.dp),
                    )
                }
                Surface(
                    onClick = { onCommandRow(row) },
                    shape = RoundedCornerShape(8.dp),
                    color = HermesColors.Online.copy(alpha = 0.14f),
                ) {
                    Text(
                        text = "⚡",
                        style = MaterialTheme.typography.labelSmall,
                        modifier = Modifier.padding(horizontal = 7.dp, vertical = 5.dp),
                    )
                }
                Surface(
                    onClick = { onBranchRow(row) },
                    shape = RoundedCornerShape(8.dp),
                    color = HermesColors.SurfaceCard,
                ) {
                    Text(
                        text = "🌿",
                        style = MaterialTheme.typography.labelSmall,
                        modifier = Modifier.padding(horizontal = 7.dp, vertical = 5.dp),
                    )
                }
            }
        }

        if (sessions.size > previewSlice.size) {
            Text(
                text = S.t2("+ ${sessions.size - previewSlice.size} projesiz iş daha göster", "+ Show ${sessions.size - previewSlice.size} more"),
                color = HermesColors.Midground,
                style = MaterialTheme.typography.labelSmall,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.clickable { expanded = true }.padding(top = 2.dp),
            )
        }
    }
}

@Composable
private fun ProjectMissionCard(
    card: ProjectWorkCardModel,
    subProjectNameOf: (DrawerRow) -> String?,
    busyOf: (DrawerRow) -> Boolean,
    speedOf: (DrawerRow) -> String?,
    onOpenRow: (DrawerRow) -> Unit,
    onCommandRow: (DrawerRow) -> Unit,
    onBranchRow: (DrawerRow) -> Unit,
    onAssignProjectRow: (DrawerRow) -> Unit,
    onStopRow: (DrawerRow) -> Unit,
    onStartProjectChat: () -> Unit,
    onStartSubProjectChat: (ProjectEntity) -> Unit,
    onCreateSubProject: () -> Unit,
    onEditProject: () -> Unit,
    onOpenAllInProject: () -> Unit,
) {
    val hasActive = card.activeJobCount > 0
    var showAll by rememberSaveable(card.project.id) { mutableStateOf(false) }
    val visibleSessions = if (showAll) card.sessions.take(12) else card.sessions.take(3)
    val isMacSynced = ProjectRepository.isMacProjectId(card.project.id)

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(HermesColors.SurfaceCard)
            .workingBorder(hasActive, RoundedCornerShape(16.dp), HermesColors.Border)
            .padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        // Proje Başlığı + Aktif Rozet + Hızlı Aksiyonlar
        Row(
            Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Icon(
                Icons.Default.Folder,
                contentDescription = null,
                tint = if (hasActive) HermesColors.Online else HermesColors.Midground,
                modifier = Modifier.size(20.dp),
            )
            Column(Modifier.weight(1f).clickable { onOpenAllInProject() }) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                    Text(
                        text = card.project.name,
                        color = HermesColors.TextPrimary,
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    if (card.project.pinned) {
                        Icon(Icons.Default.PushPin, null, tint = HermesColors.Midground, modifier = Modifier.size(12.dp))
                    }
                    if (isMacSynced) {
                        Icon(Icons.Default.CloudDone, null, tint = HermesColors.Online, modifier = Modifier.size(12.dp))
                    }
                }
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        text = card.project.domain,
                        color = HermesColors.Midground,
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.Medium,
                    )
                    Text(
                        text = "· ${card.sessions.size} " + S.t2("iş", "items"),
                        color = HermesColors.TextMuted,
                        style = MaterialTheme.typography.labelSmall,
                    )
                    if (card.activeJobCount > 0) {
                        MiniStatusPill("🟢 ${card.activeJobCount} " + S.t2("aktif", "active"), HermesColors.Online)
                    } else if (card.waitingJobCount > 0) {
                        MiniStatusPill("🟡 ${card.waitingJobCount} " + S.t2("bekliyor", "waiting"), HermesColors.Busy)
                    }
                }
            }

            // Projede Yeni İş / Emir Başlat
            Surface(
                onClick = onStartProjectChat,
                shape = RoundedCornerShape(10.dp),
                color = HermesColors.Midground,
            ) {
                Row(
                    Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(3.dp),
                ) {
                    Icon(Icons.Default.Add, null, tint = HermesColors.OnAccent, modifier = Modifier.size(14.dp))
                    Text(
                        S.t2("Yeni İş", "New Job"),
                        color = HermesColors.OnAccent,
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.SemiBold,
                    )
                }
            }

            // Alt-Proje Ekle
            Surface(
                onClick = onCreateSubProject,
                shape = RoundedCornerShape(10.dp),
                color = HermesColors.SurfaceDim,
                modifier = Modifier.border(1.dp, HermesColors.Border, RoundedCornerShape(10.dp)),
            ) {
                Icon(
                    Icons.Default.SubdirectoryArrowRight,
                    contentDescription = S.t2("Alt-proje ekle", "Add sub-project"),
                    tint = HermesColors.TextSecondary,
                    modifier = Modifier.padding(6.dp).size(15.dp),
                )
            }

            // Projeyi Düzenle
            Surface(
                onClick = onEditProject,
                shape = RoundedCornerShape(10.dp),
                color = HermesColors.SurfaceDim,
                modifier = Modifier.border(1.dp, HermesColors.Border, RoundedCornerShape(10.dp)),
            ) {
                Icon(
                    Icons.Default.Edit,
                    contentDescription = S.t2("Projeyi düzenle", "Edit project"),
                    tint = HermesColors.TextSecondary,
                    modifier = Modifier.padding(6.dp).size(15.dp),
                )
            }
        }

        // Alt-Projeler Şeridi (varsa)
        if (card.subProjects.isNotEmpty()) {
            Row(
                Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                card.subProjects.forEach { sub ->
                    Surface(
                        onClick = { onStartSubProjectChat(sub) },
                        shape = RoundedCornerShape(10.dp),
                        color = HermesColors.SurfaceDim,
                        modifier = Modifier.border(1.dp, HermesColors.Border, RoundedCornerShape(10.dp)),
                    ) {
                        Row(
                            Modifier.padding(horizontal = 9.dp, vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            Text("↳", color = HermesColors.Midground, style = MaterialTheme.typography.labelSmall)
                            Text(
                                sub.name,
                                color = HermesColors.TextPrimary,
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.Medium,
                            )
                            Text("+İş", color = HermesColors.Midground, style = MaterialTheme.typography.labelSmall)
                        }
                    }
                }
            }
        }

        // Projenin Aktif & Son İşlemleri
        if (visibleSessions.isEmpty()) {
            Surface(
                onClick = onStartProjectChat,
                shape = RoundedCornerShape(10.dp),
                color = HermesColors.SurfaceDim.copy(alpha = 0.6f),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text(
                    text = S.t2("Henüz aktif iş yok — bu projede yeni iş başlatmak için dokun.", "No sessions yet — tap to start work in this project."),
                    color = HermesColors.TextMuted,
                    style = MaterialTheme.typography.labelSmall,
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 9.dp),
                )
            }
        } else {
            visibleSessions.forEach { row ->
                val rowBusy = busyOf(row) || row.working
                val subName = subProjectNameOf(row)
                val spd = speedOf(row)
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(11.dp))
                        .background(HermesColors.SurfaceDim)
                        .border(
                            1.dp,
                            if (rowBusy) HermesColors.Online.copy(alpha = 0.45f) else HermesColors.Border.copy(alpha = 0.6f),
                            RoundedCornerShape(11.dp),
                        )
                        .clickable { onOpenRow(row) }
                        .padding(horizontal = 10.dp, vertical = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(5.dp),
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        val dotCol = when {
                            rowBusy -> HermesColors.Online
                            row.dot == "yellow" -> HermesColors.Busy
                            else -> HermesColors.TextFaint
                        }
                        Box(Modifier.size(8.dp).clip(CircleShape).background(dotCol))
                        Text(
                            text = displayLabel(row.title),
                            color = HermesColors.TextPrimary,
                            style = MaterialTheme.typography.bodySmall,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f),
                        )
                        if (!subName.isNullOrBlank()) {
                            MiniStatusPill("↳ $subName", HermesColors.Midground)
                        }
                        if (rowBusy) {
                            MiniStatusPill(spd ?: S.t2("çalışıyor", "working"), HermesColors.Online)
                        } else if (row.dot == "yellow") {
                            MiniStatusPill(S.t2("bekliyor", "waiting"), HermesColors.Busy)
                        }
                        Text(
                            text = formatRelative(row.epochSeconds.takeIf { it > 0 }),
                            color = HermesColors.TextFaint,
                            style = MaterialTheme.typography.labelSmall,
                        )
                    }

                    if (row.preview.isNotBlank()) {
                        Text(
                            text = row.preview,
                            color = HermesColors.TextSecondary,
                            style = MaterialTheme.typography.labelSmall,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }

                    // Satır İçi Hızlı Aksiyonlar: Emir Ver · Alt Dal Aç · Taşı · Durdur · Aç
                    Row(
                        Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        MiniActionButton(
                            label = if (rowBusy) S.t2("⚡ Müdahale", "⚡ Steer") else S.t2("⚡ Emir Ver", "⚡ Command"),
                            tint = HermesColors.Online,
                            onClick = { onCommandRow(row) },
                        )
                        MiniActionButton(
                            label = S.t2("🌿 Alt Dal", "🌿 Branch"),
                            tint = HermesColors.TextPrimary,
                            onClick = { onBranchRow(row) },
                        )
                        MiniActionButton(
                            label = S.t2("📁 Taşı", "📁 Move"),
                            tint = HermesColors.Midground,
                            onClick = { onAssignProjectRow(row) },
                        )
                        if (rowBusy) {
                            MiniActionButton(
                                label = S.t2("⏹ Durdur", "⏹ Stop"),
                                tint = HermesColors.Danger,
                                onClick = { onStopRow(row) },
                            )
                        }
                        Spacer(Modifier.weight(1f))
                        Icon(
                            Icons.AutoMirrored.Filled.OpenInNew,
                            contentDescription = S.t2("Sohbeti aç", "Open chat"),
                            tint = HermesColors.TextMuted,
                            modifier = Modifier.size(14.dp),
                        )
                    }

                    if (row.childRows.isNotEmpty()) {
                        InteractiveBranchTree(
                            childRows = row.childRows,
                            busyOf = busyOf,
                            onOpenChild = onOpenRow,
                            onCommandChild = onCommandRow,
                            onAssignChildProject = onAssignProjectRow,
                        )
                    }
                }
            }

            if (card.sessions.size > 3) {
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = if (showAll) S.t2("▴ Daralt", "▴ Collapse")
                        else S.t2("▾ ${card.sessions.size - 3} işi daha göster", "▾ Show ${card.sessions.size - 3} more"),
                        color = HermesColors.Midground,
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.clickable { showAll = !showAll }.padding(vertical = 3.dp),
                    )
                    Text(
                        text = S.t2("Projeye odaklan ›", "Focus project ›"),
                        color = HermesColors.TextMuted,
                        style = MaterialTheme.typography.labelSmall,
                        modifier = Modifier.clickable { onOpenAllInProject() }.padding(vertical = 3.dp),
                    )
                }
            }
        }
    }
}

@Composable
private fun MiniActionButton(
    label: String,
    tint: Color,
    onClick: () -> Unit,
) {
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(8.dp),
        color = tint.copy(alpha = 0.12f),
    ) {
        Text(
            text = label,
            color = tint,
            style = MaterialTheme.typography.labelSmall,
            fontWeight = FontWeight.SemiBold,
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
        )
    }
}

// ══════════════════════════════════════════════════════════════════════════════
// 3. HIZLI EMİR VER · ALT DAL AÇ · HIZLI & TOPLU PROJEYE ATA DİYALOGLARI
// ══════════════════════════════════════════════════════════════════════════════

@Composable
fun QuickCommandDialog(
    targetRow: DrawerRow,
    projectName: String?,
    isCurrentlyRunning: Boolean,
    onDismiss: () -> Unit,
    onStopTurn: () -> Unit,
    onSubmitCommand: (commandText: String, kind: InterventionKind, openInChat: Boolean) -> Unit,
) {
    var text by remember { mutableStateOf("") }
    var kind by remember { mutableStateOf(InterventionKind.Add) }

    val quickPresets = remember(isCurrentlyRunning) {
        if (isCurrentlyRunning) {
            listOf(
                "📊 Şu ana kadar ne yaptığını kısaca özetle ve devam et.",
                "🎯 Önce en kritik adımı tamamla, detayları sonraya bırak.",
                "🧪 Değişiklikleri test etmeden bitirme.",
                "📝 Bittiğinde sonucu net maddeler halinde raporla.",
            )
        } else {
            listOf(
                "📊 Son durumun kısa özetini ve kalan açık maddeleri çıkar.",
                "🚀 Kaldığımız yerden bir sonraki adımı uygula.",
                "🧪 Son yaptığımız değişiklikleri uçtan uca kontrol et.",
                "📝 Bu çalışmanın nihai özet raporunu hazırla.",
            )
        }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = HermesColors.Surface,
        title = {
            Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Text(
                    text = if (isCurrentlyRunning) S.t2("⚡ Çalışan İşe Müdahale / Emir", "⚡ Steer Running Work")
                    else S.t2("⚡ Hızlı Emir Ver", "⚡ Quick Command"),
                    color = HermesColors.TextPrimary,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                )
                Text(
                    text = buildString {
                        append(displayLabel(targetRow.title))
                        if (!projectName.isNullOrBlank()) append(" · 📁 $projectName")
                    },
                    color = HermesColors.Midground,
                    style = MaterialTheme.typography.labelSmall,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        },
        text = {
            Column(
                Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                if (isCurrentlyRunning) {
                    Row(
                        Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        ModeTabChip(
                            label = S.t2("➕ Tura Ekle", "➕ Steer"),
                            selected = kind == InterventionKind.Add,
                            livePulse = false,
                            onClick = { kind = InterventionKind.Add },
                        )
                        ModeTabChip(
                            label = S.t2("🧭 Yönlendir", "🧭 Redirect"),
                            selected = kind == InterventionKind.Redirect,
                            livePulse = false,
                            onClick = { kind = InterventionKind.Redirect },
                        )
                        Spacer(Modifier.weight(1f))
                        Surface(
                            onClick = {
                                onStopTurn()
                                onDismiss()
                            },
                            shape = RoundedCornerShape(12.dp),
                            color = HermesColors.Danger.copy(alpha = 0.14f),
                        ) {
                            Text(
                                text = S.t2("⏹ Durdur", "⏹ Stop"),
                                color = HermesColors.Danger,
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.Bold,
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 7.dp),
                            )
                        }
                    }
                }

                // Hızlı Hazır Emir Çipleri
                Row(
                    Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    quickPresets.forEach { preset ->
                        Surface(
                            onClick = { text = preset },
                            shape = RoundedCornerShape(10.dp),
                            color = HermesColors.SurfaceDim,
                            modifier = Modifier.border(1.dp, HermesColors.Border, RoundedCornerShape(10.dp)),
                        ) {
                            Text(
                                text = preset.take(36) + if (preset.length > 36) "…" else "",
                                color = HermesColors.TextSecondary,
                                style = MaterialTheme.typography.labelSmall,
                                modifier = Modifier.padding(horizontal = 9.dp, vertical = 6.dp),
                            )
                        }
                    }
                }

                OutlinedTextField(
                    value = text,
                    onValueChange = { text = it },
                    placeholder = {
                        Text(
                            if (isCurrentlyRunning) S.t2("Çalışan ajana talimat yaz…", "Type instruction for running agent…")
                            else S.t2("Bu işe yeni talimat / görev yaz…", "Type new command for this topic…"),
                        )
                    },
                    minLines = 3,
                    maxLines = 6,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        },
        confirmButton = {
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                TextButton(
                    enabled = text.trim().isNotEmpty(),
                    onClick = {
                        val cmd = text.trim()
                        onSubmitCommand(cmd, kind, false)
                        onDismiss()
                    },
                ) {
                    Text(
                        S.t2("⚡ Panoda Gönder", "⚡ Send Here"),
                        color = HermesColors.Online,
                        fontWeight = FontWeight.Bold,
                    )
                }
                Surface(
                    onClick = {
                        val cmd = text.trim()
                        if (cmd.isNotEmpty()) {
                            onSubmitCommand(cmd, kind, true)
                            onDismiss()
                        }
                    },
                    enabled = text.trim().isNotEmpty(),
                    shape = RoundedCornerShape(10.dp),
                    color = if (text.trim().isNotEmpty()) HermesColors.Midground else HermesColors.SurfaceDim,
                ) {
                    Text(
                        text = S.t2("Gönder & Aç ↗", "Send & Open ↗"),
                        color = if (text.trim().isNotEmpty()) HermesColors.OnAccent else HermesColors.TextMuted,
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                    )
                }
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(S.t2("Vazgeç", "Cancel"), color = HermesColors.TextSecondary)
            }
        },
    )
}

@Composable
fun CreateSubBranchDialog(
    parentRow: DrawerRow,
    projects: List<ProjectEntity>,
    initialProjectId: String?,
    parentIsBusy: Boolean,
    onDismiss: () -> Unit,
    onRequestCreateSubProject: (ProjectEntity) -> Unit,
    onConfirmBranch: (
        branchTitle: String,
        initialCommand: String,
        targetProjectId: String?,
        openInChat: Boolean,
    ) -> Unit,
) {
    val cleanParentTitle = remember(parentRow.title) { displayLabel(parentRow.title) }
    var branchTitle by remember(cleanParentTitle) {
        mutableStateOf("$cleanParentTitle · Alt Dal")
    }
    var command by remember { mutableStateOf("") }
    var targetProjectId by remember(initialProjectId) { mutableStateOf(initialProjectId) }

    val branchPresets = remember {
        listOf(
            "🔍 Ana işi bozmadan alternatif yaklaşımı araştır ve karşılaştır.",
            "🧪 Mevcut çalışmanın bağımsız doğrulama ve kenar-durum testlerini yap.",
            "📄 Ana işteki bulgulardan özet rapor / teslim dokümanı hazırla.",
        )
    }

    val selectedProj = remember(projects, targetProjectId) {
        projects.firstOrNull { it.id == targetProjectId }
    }
    val rootForSub = remember(projects, selectedProj) {
        when {
            selectedProj == null -> null
            selectedProj.parentProjectId == null -> selectedProj
            else -> projects.firstOrNull { it.id == selectedProj.parentProjectId }
        }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = HermesColors.Surface,
        title = {
            Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Text(
                    text = S.t2("🌿 Alt Dal (Paralel İş) Aç", "🌿 Open Sub-Branch"),
                    color = HermesColors.TextPrimary,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                )
                Text(
                    text = S.t2("Ana İş: ", "Parent: ") + cleanParentTitle,
                    color = HermesColors.Midground,
                    style = MaterialTheme.typography.labelSmall,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        },
        text = {
            Column(
                Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                if (parentIsBusy) {
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = HermesColors.Online.copy(alpha = 0.12f),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text(
                            text = S.t2(
                                "🟢 Ana iş şu an çalışıyor — kesintiye uğratılmadan son bağlamıyla paralel alt dal açılacak.",
                                "🟢 Parent job is running — a parallel sub-branch will start with its context without interrupting it.",
                            ),
                            color = HermesColors.Online,
                            style = MaterialTheme.typography.labelSmall,
                            modifier = Modifier.padding(9.dp),
                        )
                    }
                }

                OutlinedTextField(
                    value = branchTitle,
                    onValueChange = { branchTitle = it.take(80) },
                    label = { Text(S.t2("Alt dal başlığı", "Branch title")) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )

                // Proje / Alt-Proje Seçici Şeridi
                Text(
                    text = S.t2("Bağlanacağı Proje / Alt-Proje", "Target Project / Sub-Project"),
                    color = HermesColors.TextSecondary,
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.SemiBold,
                )
                Row(
                    Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    projects.forEach { p ->
                        val sel = p.id == targetProjectId
                        val prefix = if (p.parentProjectId != null) "↳ " else "📁 "
                        Surface(
                            onClick = { targetProjectId = if (sel) null else p.id },
                            shape = RoundedCornerShape(12.dp),
                            color = if (sel) HermesColors.Midground else HermesColors.SurfaceDim,
                            modifier = Modifier.border(
                                1.dp,
                                if (sel) HermesColors.Midground else HermesColors.Border,
                                RoundedCornerShape(12.dp),
                            ),
                        ) {
                            Text(
                                text = "$prefix${p.name}",
                                color = if (sel) HermesColors.OnAccent else HermesColors.TextPrimary,
                                style = MaterialTheme.typography.labelSmall,
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                            )
                        }
                    }
                    if (rootForSub != null) {
                        Surface(
                            onClick = { onRequestCreateSubProject(rootForSub) },
                            shape = RoundedCornerShape(12.dp),
                            color = HermesColors.SurfaceCard,
                            modifier = Modifier.border(1.dp, HermesColors.Midground, RoundedCornerShape(12.dp)),
                        ) {
                            Text(
                                text = S.t2("+ Alt-Proje", "+ Sub-Project"),
                                color = HermesColors.Midground,
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.SemiBold,
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                            )
                        }
                    }
                }

                // Hızlı Alt Dal Görev Çipleri
                Row(
                    Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    branchPresets.forEach { preset ->
                        Surface(
                            onClick = { command = preset },
                            shape = RoundedCornerShape(10.dp),
                            color = HermesColors.SurfaceDim,
                            modifier = Modifier.border(1.dp, HermesColors.Border, RoundedCornerShape(10.dp)),
                        ) {
                            Text(
                                text = preset.take(34) + "…",
                                color = HermesColors.TextSecondary,
                                style = MaterialTheme.typography.labelSmall,
                                modifier = Modifier.padding(horizontal = 9.dp, vertical = 6.dp),
                            )
                        }
                    }
                }

                OutlinedTextField(
                    value = command,
                    onValueChange = { command = it },
                    label = { Text(S.t2("İlk emir / odak görevi (opsiyonel)", "Initial branch instruction (optional)")) },
                    placeholder = { Text(S.t2("Boş bırakırsan yalnız geçmişi çatallayıp hazır açar…", "Leave blank to fork history only…")) },
                    minLines = 2,
                    maxLines = 5,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        },
        confirmButton = {
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                if (command.trim().isNotEmpty()) {
                    TextButton(
                        onClick = {
                            onConfirmBranch(branchTitle.trim(), command.trim(), targetProjectId, false)
                            onDismiss()
                        },
                    ) {
                        Text(
                            S.t2("⚡ Arka Planda Başlat", "⚡ Run in Background"),
                            color = HermesColors.Online,
                            fontWeight = FontWeight.Bold,
                        )
                    }
                }
                Surface(
                    onClick = {
                        onConfirmBranch(branchTitle.trim(), command.trim(), targetProjectId, true)
                        onDismiss()
                    },
                    shape = RoundedCornerShape(10.dp),
                    color = HermesColors.Midground,
                ) {
                    Text(
                        text = S.t2("🌿 Alt Dalı Aç ↗", "🌿 Open Branch ↗"),
                        color = HermesColors.OnAccent,
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                    )
                }
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(S.t2("Vazgeç", "Cancel"), color = HermesColors.TextSecondary)
            }
        },
    )
}

/**
 * Tekli veya Çoklu (Toplu) Oturum Hızlı Proje Atama Diyaloğu:
 * - Arama + Alan (`Adliye | Yazılım | Medya | Finans | Kişisel`) çipleri
 * - Sabit projeler üstte + hiyerarşik `↳ Alt-Proje` görünümü
 * - Üst projenin yanından tek dokunuşla `+ Alt-Proje` açma
 */
@Composable
fun QuickAssignProjectDialog(
    titleSummary: String,
    sessionCount: Int = 1,
    projects: List<ProjectEntity>,
    currentProjectId: String?,
    onAssign: (String?) -> Unit,
    onCreateNewProject: (domain: String) -> Unit,
    onCreateSubProject: (ProjectEntity) -> Unit,
    onDismiss: () -> Unit,
) {
    var search by remember { mutableStateOf("") }
    var domainFilter by remember { mutableStateOf(PROJECT_DOMAIN_ALL) }

    val orderedProjects = remember(projects, search, domainFilter) {
        val q = search.trim().lowercase(Locale.ROOT)
        val filtered = projects.filter { p ->
            val domOk = domainFilter == PROJECT_DOMAIN_ALL || p.domain.equals(domainFilter, ignoreCase = true)
            val qOk = q.isEmpty() || p.name.lowercase(Locale.ROOT).contains(q) || p.domain.lowercase(Locale.ROOT).contains(q)
            domOk && qOk
        }
        val roots = filtered.filter { it.parentProjectId == null }
            .sortedWith(compareByDescending<ProjectEntity> { it.pinned }.thenByDescending { it.updatedAtMs })
        val childrenByParent = filtered.filter { it.parentProjectId != null }.groupBy { it.parentProjectId }
        buildList {
            for (r in roots) {
                add(r)
                addAll(childrenByParent[r.id].orEmpty())
            }
            val seen = map { it.id }.toSet()
            filtered.filter { it.id !in seen }.forEach { add(it) }
        }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = HermesColors.Surface,
        title = {
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    text = if (sessionCount > 1) {
                        S.t2("📁 Toplu Projeye Ata ($sessionCount iş)", "📁 Bulk Assign ($sessionCount items)")
                    } else {
                        S.t2("📁 Projeye Ata / Taşı", "📁 Assign to Project")
                    },
                    color = HermesColors.TextPrimary,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                )
                Text(
                    text = titleSummary,
                    color = HermesColors.TextMuted,
                    style = MaterialTheme.typography.labelSmall,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        },
        text = {
            Column(
                Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(7.dp),
            ) {
                // Alan süzgeç çipleri
                Row(
                    Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(5.dp),
                ) {
                    PROJECT_DOMAINS.forEach { d ->
                        val sel = domainFilter == d
                        Surface(
                            onClick = { domainFilter = d },
                            shape = RoundedCornerShape(12.dp),
                            color = if (sel) HermesColors.Midground else HermesColors.SurfaceDim,
                        ) {
                            Text(
                                text = d,
                                color = if (sel) HermesColors.OnAccent else HermesColors.TextSecondary,
                                style = MaterialTheme.typography.labelSmall,
                                modifier = Modifier.padding(horizontal = 9.dp, vertical = 5.dp),
                            )
                        }
                    }
                }

                if (projects.size > 4) {
                    OutlinedTextField(
                        value = search,
                        onValueChange = { search = it },
                        placeholder = { Text(S.t2("Proje ara…", "Search project…")) },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }

                if (currentProjectId != null || sessionCount > 1) {
                    Surface(
                        onClick = { onAssign(null) },
                        color = HermesColors.Danger.copy(alpha = 0.1f),
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text(
                            text = S.t2("✕ Projeden çıkar (Projesiz)", "✕ Remove from project"),
                            color = HermesColors.Danger,
                            style = MaterialTheme.typography.labelMedium,
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
                        )
                    }
                }

                if (orderedProjects.isEmpty()) {
                    Text(
                        text = S.t2("Eşleşen proje bulunamadı. Aşağıdan yeni proje oluştur.", "No matching project. Create a new one below."),
                        color = HermesColors.TextSecondary,
                        style = MaterialTheme.typography.bodySmall,
                    )
                } else {
                    orderedProjects.forEach { p ->
                        val selected = p.id == currentProjectId
                        val isSub = p.parentProjectId != null
                        Row(
                            Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(5.dp),
                        ) {
                            Surface(
                                onClick = { onAssign(p.id) },
                                color = if (selected) HermesColors.Midground.copy(alpha = 0.2f) else HermesColors.SurfaceCard,
                                shape = RoundedCornerShape(10.dp),
                                modifier = Modifier
                                    .weight(1f)
                                    .padding(start = if (isSub) 14.dp else 0.dp)
                                    .border(
                                        1.dp,
                                        if (selected) HermesColors.Midground else HermesColors.Border,
                                        RoundedCornerShape(10.dp),
                                    ),
                            ) {
                                Row(
                                    Modifier.padding(horizontal = 10.dp, vertical = 9.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                ) {
                                    Text(
                                        text = if (isSub) "↳" else if (p.pinned) "📌" else "📁",
                                        style = MaterialTheme.typography.labelSmall,
                                    )
                                    Text(
                                        text = p.name,
                                        color = HermesColors.TextPrimary,
                                        style = MaterialTheme.typography.bodySmall,
                                        fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.weight(1f),
                                    )
                                    Text(
                                        text = p.domain,
                                        color = HermesColors.TextFaint,
                                        style = MaterialTheme.typography.labelSmall,
                                    )
                                }
                            }
                            if (!isSub) {
                                Surface(
                                    onClick = { onCreateSubProject(p) },
                                    shape = RoundedCornerShape(8.dp),
                                    color = HermesColors.SurfaceDim,
                                ) {
                                    Text(
                                        text = "+↳",
                                        color = HermesColors.Midground,
                                        style = MaterialTheme.typography.labelSmall,
                                        fontWeight = FontWeight.Bold,
                                        modifier = Modifier.padding(horizontal = 7.dp, vertical = 8.dp),
                                    )
                                }
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(
                onClick = {
                    val dom = if (domainFilter == PROJECT_DOMAIN_ALL) "Yazılım" else domainFilter
                    onCreateNewProject(dom)
                },
            ) {
                Text(S.t2("+ Yeni Proje", "+ New Project"), color = HermesColors.Midground, fontWeight = FontWeight.Bold)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(S.t2("Kapat", "Close"), color = HermesColors.TextSecondary)
            }
        },
    )
}

/** Toplu seçim açıkken ekranın altında beliren hızlı atama çubuğu. */
@Composable
fun BulkProjectAssignBar(
    selectedCount: Int,
    onSelectAllVisible: () -> Unit,
    onAssignSelected: () -> Unit,
    onCancelBulk: () -> Unit,
) {
    Surface(
        color = HermesColors.SurfaceOverlay,
        shape = RoundedCornerShape(16.dp),
        shadowElevation = 8.dp,
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 4.dp)
            .border(1.dp, HermesColors.Midground, RoundedCornerShape(16.dp)),
    ) {
        Row(
            Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(
                text = S.t2("$selectedCount iş seçili", "$selectedCount selected"),
                color = HermesColors.TextPrimary,
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.weight(1f),
            )
            TextButton(onClick = onSelectAllVisible) {
                Text(S.t2("Tümünü Seç", "Select All"), color = HermesColors.Midground)
            }
            Surface(
                onClick = { if (selectedCount > 0) onAssignSelected() },
                enabled = selectedCount > 0,
                shape = RoundedCornerShape(12.dp),
                color = if (selectedCount > 0) HermesColors.Midground else HermesColors.SurfaceDim,
            ) {
                Text(
                    text = S.t2("📁 Projeye Ata", "📁 Assign"),
                    color = if (selectedCount > 0) HermesColors.OnAccent else HermesColors.TextMuted,
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                )
            }
            IconButton(onClick = onCancelBulk, modifier = Modifier.size(30.dp)) {
                Icon(Icons.Default.Close, S.t2("Kapat", "Cancel"), tint = HermesColors.TextSecondary, modifier = Modifier.size(18.dp))
            }
        }
    }
}
