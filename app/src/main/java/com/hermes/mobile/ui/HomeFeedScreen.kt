package com.hermes.mobile.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material3.Surface
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.filled.ArrowDownward
import androidx.compose.material.icons.filled.Terminal
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.rememberCoroutineScope
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import com.hermes.mobile.data.LiveBotEventStore
import com.hermes.mobile.data.LiveBotEvent
import com.hermes.mobile.data.BotEventType


import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.automirrored.filled.CallMerge
import androidx.compose.foundation.clickable
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Compress
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.TextButton
import androidx.compose.material.icons.filled.Dns
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material.icons.filled.PushPin
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.Language
import androidx.compose.material.icons.filled.Refresh
import com.hermes.mobile.data.PROJECT_DOMAIN_ALL
import com.hermes.mobile.data.ProjectRepository
import com.hermes.mobile.data.db.ProjectEntity
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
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
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.hermes.mobile.data.ConnectionState
import com.hermes.mobile.ui.theme.HermesColors

/**
 * V3 ana duvar akışı — uygulama açılınca ilk görülen ekran.
 *
 * ChatGPT / Claude mobil düzeni: üstte selamlama + bağlantı durumu, altında
 * süzgeç çipleri ve konu kartları (canlı olanlar üstte), en altta her zaman
 * hazır "Hermes'e sor" kutusu. Karta dokununca o konunun sohbetine girilir;
 * sohbetten geri gelince yine burası. Karar mantığı [homeFeed] içinde (testli).
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HomeFeedScreen(
    rows: List<DrawerRow>,
    loading: Boolean,
    refreshing: Boolean,
    connection: ConnectionState,
    serverName: String,
    sourceOf: (DrawerRow) -> String?,
    messageCountOf: (DrawerRow) -> Int,
    showSystemAndSubagents: Boolean = false,
    onOpen: (DrawerRow) -> Unit,
    onNewChat: (String) -> Unit,
    onVoice: () -> Unit,
    onRefresh: () -> Unit,
    onOpenServers: () -> Unit,
    onTogglePin: (DrawerRow) -> Unit,
    onToggleFollow: (DrawerRow) -> Unit = {},
    onArchive: (DrawerRow) -> Unit,
    onCzip: (DrawerRow) -> Unit,
    onRename: (DrawerRow, String) -> Unit = { _, _ -> },
    onAutoName: (DrawerRow) -> Unit = {},
    onDelete: (DrawerRow) -> Unit = {},
    loadError: String? = null,
    onOpenWeb: (() -> Unit)? = null,
    busyOf: (DrawerRow) -> Boolean = { it.working },
    speedOf: (DrawerRow) -> String? = { null },
    projects: List<ProjectEntity> = emptyList(),
    sessionProjectMap: Map<String, String> = emptyMap(),
    selectedDomain: String = PROJECT_DOMAIN_ALL,
    selectedProjectId: String? = null,
    projectsSyncing: Boolean = false,
    onSyncProjects: () -> Unit = {},
    onSelectDomain: (String) -> Unit = {},
    onSelectProject: (String?) -> Unit = {},
    onRequestCreateProject: (domain: String, parentProject: ProjectEntity?) -> Unit = { _, _ -> },
    onRequestEditProject: (ProjectEntity) -> Unit = {},
    onTogglePinProject: (ProjectEntity) -> Unit = {},
    onDeleteProject: (ProjectEntity) -> Unit = {},
    onRequestAssignProject: (DrawerRow) -> Unit = {},
    onStartProjectChat: (ProjectEntity) -> Unit = {},
    cwdOf: (DrawerRow) -> String? = { null },
    onQuickCommand: (row: DrawerRow, commandText: String, kind: com.hermes.mobile.InterventionKind, openInChat: Boolean) -> Unit = { _, _, _, _ -> },
    onCreateBranch: (parentRow: DrawerRow, branchTitle: String, initialCommand: String, targetProjectId: String?, openInChat: Boolean) -> Unit = { _, _, _, _, _ -> },
    onStopSession: (DrawerRow) -> Unit = {},
    onAssignSessionsToProject: (sessionIds: List<String>, projectId: String?) -> Unit = { _, _ -> },
    telemetryOf: (DrawerRow) -> com.hermes.mobile.data.SessionTelemetrySnapshot? = { null },
    /** 4. aşama: alt çubuktaki Projeler sekmesi duvarı bu görünüme getirir. */
    requestedViewMode: HomeViewMode? = null,
    onViewModeChange: (HomeViewMode) -> Unit = {},
    /** Açılış ekranının tepesindeki canlı botlar; arama ve süzgeç açıkken gizlenir. */
    botStrip: (@Composable () -> Unit)? = null,
) {
    var viewMode by rememberSaveable { mutableStateOf(requestedViewMode ?: HomeViewMode.Cards) }
    androidx.compose.runtime.LaunchedEffect(requestedViewMode) {
        if (requestedViewMode != null && viewMode != requestedViewMode) viewMode = requestedViewMode
    }
    androidx.compose.runtime.LaunchedEffect(viewMode) { onViewModeChange(viewMode) }
    var filter by rememberSaveable { mutableStateOf(HomeFilter.All) }
    var chatFilter by rememberSaveable { mutableStateOf(ChatListFilter.All) }
    var unassignedOnly by rememberSaveable { mutableStateOf(false) }
    var bulkMode by rememberSaveable { mutableStateOf(false) }
    var selectedBulkIds by remember { mutableStateOf(setOf<String>()) }
    var commandDialogRow by remember { mutableStateOf<DrawerRow?>(null) }
    var branchDialogRow by remember { mutableStateOf<DrawerRow?>(null) }
    var assignDialogTarget by remember { mutableStateOf<Pair<List<String>, String>?>(null) }
    var actionSheetRow by remember { mutableStateOf<DrawerRow?>(null) }
    var renameDialogRow by remember { mutableStateOf<DrawerRow?>(null) }
    var deleteDialogRow by remember { mutableStateOf<DrawerRow?>(null) }
    var filterSheetOpen by remember { mutableStateOf(false) }
    var query by rememberSaveable { mutableStateOf("") }
    var searching by rememberSaveable { mutableStateOf(false) }
    var draft by rememberSaveable { mutableStateOf("") }
    val en = S.lang == Lang.EN

    val branchRecords by com.hermes.mobile.data.SessionBranchStore.recordsFlow.collectAsStateWithLifecycle()
    val projectsById = remember(projects) { projects.associateBy { it.id } }
    val projectNameById = remember(projects) { projects.associate { it.id to it.name } }
    val projectLiveCounts = remember(rows, projects, sessionProjectMap) {
        computeProjectLiveCounts(rows, projects, sessionProjectMap, cwdOf, busyOf)
    }
    val overviewStats = remember(rows, projects, sessionProjectMap, branchRecords) {
        computeWorkOverviewStats(
            rows = rows,
            projects = projects,
            sessionProjectMap = sessionProjectMap,
            sourceOf = sourceOf,
            cwdOf = cwdOf,
            busyOf = busyOf,
        )
    }
    val liveCommandDeck = remember(rows, projects, sessionProjectMap, selectedDomain, selectedProjectId, query, branchRecords) {
        buildLiveCommandDeck(
            rows = rows,
            sourceOf = sourceOf,
            projects = projects,
            sessionProjectMap = sessionProjectMap,
            selectedDomain = selectedDomain,
            selectedProjectId = selectedProjectId,
            query = query,
            cwdOf = cwdOf,
            busyOf = busyOf,
        )
    }
    val projectBoard = remember(rows, projects, sessionProjectMap, selectedDomain, selectedProjectId, query, branchRecords) {
        buildProjectMissionBoard(
            rows = rows,
            projects = projects,
            sessionProjectMap = sessionProjectMap,
            sourceOf = sourceOf,
            selectedDomain = selectedDomain,
            selectedProjectId = selectedProjectId,
            query = query,
            cwdOf = cwdOf,
            busyOf = busyOf,
            telemetryOf = telemetryOf,
        )
    }
    val trackedSessions = remember(rows, projects, sessionProjectMap, selectedDomain, selectedProjectId, query, branchRecords) {
        buildTrackedSessions(
            rows = rows,
            projects = projects,
            sessionProjectMap = sessionProjectMap,
            selectedDomain = selectedDomain,
            selectedProjectId = selectedProjectId,
            query = query,
            cwdOf = cwdOf,
            busyOf = busyOf,
        )
    }
    val trackedTotalCount = projectBoard.trackedProjects.size + trackedSessions.size
    val untrackSession: (DrawerRow) -> Unit = { target ->
        if (target.pinned) onTogglePin(target)
        if (target.followed) onToggleFollow(target)
    }

    val baseFeed = remember(rows, filter, query, showSystemAndSubagents) { homeFeed(rows, filter, query, sourceOf, showSystemAndSubagents) }
    val feed = remember(baseFeed, sessionProjectMap, projects, selectedDomain, selectedProjectId, unassignedOnly) {
        val projFiltered = ProjectRepository.filterByProject(
            items = baseFeed,
            sessionKeysOf = { r -> listOf(r.dbId, r.liveId, r.key).filter { it.isNotBlank() } },
            sessionMap = sessionProjectMap,
            projects = projects,
            selectedDomain = selectedDomain,
            selectedProjectId = selectedProjectId,
            sessionCwdOf = cwdOf,
        )
        if (!unassignedOnly) projFiltered
        else projFiltered.filter { r ->
            val resolved = ProjectRepository.resolveProjectIdForSession(
                sessionKeys = listOf(r.dbId, r.liveId, r.key),
                sessionCwd = cwdOf(r),
                sessionMap = sessionProjectMap,
                projects = projects,
            )
            resolved == null || !projectsById.containsKey(resolved)
        }
    }
    val filterCounts = remember(rows, showSystemAndSubagents) { homeFilterCounts(rows, sourceOf, showSystemAndSubagents) }
    val liveCount = overviewStats.activeNowCount
    val liveEvents by LiveBotEventStore.events.collectAsStateWithLifecycle()
    // Canlı akış en yeniden en eskiye: yeni olay listenin TEPESİNE gelir.
    val filteredEvents = remember(liveEvents, filter, query) { chatOnlyLiveEvents(filterLiveEvents(liveEvents, filter, query)).asReversed() }
    val cardsListState = rememberLazyListState()
    val streamListState = rememberLazyListState()
    val trackedListState = rememberLazyListState()
    val projectsListState = rememberLazyListState()
    val activeListState = when (viewMode) {
        HomeViewMode.Stream -> streamListState
        HomeViewMode.Tracked -> trackedListState
        HomeViewMode.Projects -> projectsListState
        HomeViewMode.Cards -> cardsListState
    }
    val showScrollToTop by remember(activeListState) {
        derivedStateOf { activeListState.firstVisibleItemIndex >= 4 }
    }
    val haptic = LocalHapticFeedback.current
    val scope = rememberCoroutineScope()
    var unreadCount by remember { androidx.compose.runtime.mutableIntStateOf(0) }
    var lastEventsSize by remember { androidx.compose.runtime.mutableIntStateOf(filteredEvents.size) }

    // "Yeni uç" artık listenin tepesi: kullanıcı en üstteyse yeni olaylar kendiliğinden görünür.
    val isAtBottom by remember {
        derivedStateOf { streamListState.firstVisibleItemIndex <= 1 }
    }

    LaunchedEffect(filteredEvents.size, viewMode) {
        if (viewMode != HomeViewMode.Stream) {
            lastEventsSize = filteredEvents.size
            return@LaunchedEffect
        }
        if (isAtBottom) {
            unreadCount = 0
            if (filteredEvents.isNotEmpty()) {
                streamListState.animateScrollToItem(0)
            }
        } else {
            val diff = filteredEvents.size - lastEventsSize
            if (diff > 0) unreadCount += diff
        }
        lastEventsSize = filteredEvents.size
    }

    LaunchedEffect(isAtBottom) {
        if (isAtBottom) {
            unreadCount = 0
        }
    }

    val hasActiveFilter = selectedDomain != PROJECT_DOMAIN_ALL ||
        selectedProjectId != null ||
        filter != HomeFilter.All ||
        unassignedOnly ||
        bulkMode

    Column(
        Modifier
            .fillMaxSize()
            .background(HermesColors.Background)
            .imePadding(),
    ) {
        // ── Resmî Hermes sadeliğinde üst başlık şeridi (Başlık · Durum · Filtre · Ara) ──
        HomeCleanHeaderBar(
            connection = connection,
            serverName = serverName,
            searching = searching,
            hasActiveFilter = hasActiveFilter,
            onOpenServers = onOpenServers,
            onOpenFilters = { filterSheetOpen = true },
            onToggleSearch = {
                searching = !searching
                if (!searching) query = ""
            },
        )

        AnimatedVisibility(
            visible = !loadError.isNullOrBlank(),
            enter = fadeIn() + expandVertically(),
            exit = fadeOut() + shrinkVertically(),
        ) {
            Surface(
                color = HermesColors.Danger.copy(alpha = 0.12f),
                shape = MaterialTheme.shapes.medium,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 14.dp, vertical = 4.dp)
                    .border(1.dp, HermesColors.Danger.copy(alpha = 0.35f), MaterialTheme.shapes.medium),
            ) {
                Row(
                    Modifier.padding(start = 12.dp, end = 6.dp, top = 6.dp, bottom = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Icon(
                        Icons.Default.ErrorOutline,
                        contentDescription = null,
                        tint = HermesColors.Danger,
                        modifier = Modifier.size(18.dp),
                    )
                    Text(
                        S.t2("Sohbet listesi güncellenemedi: ", "Could not refresh chats: ") + loadError.orEmpty(),
                        color = HermesColors.TextPrimary,
                        modifier = Modifier.weight(1f),
                        style = MaterialTheme.typography.bodySmall,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                    TextButton(enabled = !refreshing, onClick = onRefresh) {
                        Text(S.t2("Tekrar dene", "Retry"), color = HermesColors.Danger)
                    }
                }
            }
        }

        AnimatedVisibility(
            visible = searching,
            enter = fadeIn() + expandVertically(),
            exit = fadeOut() + shrinkVertically(),
        ) {
            OutlinedTextField(
                value = query,
                onValueChange = { query = it },
                modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 4.dp),
                placeholder = { Text(S.t2("Oturumlarda ara…", "Search sessions…")) },
                leadingIcon = {
                    Icon(Icons.Default.Search, contentDescription = null, tint = HermesColors.TextMuted, modifier = Modifier.size(18.dp))
                },
                trailingIcon = if (query.isNotEmpty()) {
                    {
                        IconButton(onClick = { query = "" }) {
                            Icon(Icons.Default.Close, contentDescription = S.t2("Aramayı temizle", "Clear search"), tint = HermesColors.TextSecondary, modifier = Modifier.size(18.dp))
                        }
                    }
                } else null,
                singleLine = true,
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                shape = MaterialTheme.shapes.extraLarge,
                colors = OutlinedTextFieldDefaults.colors(
                    focusedTextColor = HermesColors.TextPrimary,
                    unfocusedTextColor = HermesColors.TextPrimary,
                    focusedBorderColor = HermesColors.BorderStrong,
                    unfocusedBorderColor = HermesColors.Border,
                    cursorColor = HermesColors.Midground,
                ),
            )
        }

        // ── Tek satırlık sade 4'lü görünüm seçici: Oturumlar | Canlı | Takipte | Projeler ──
        HomeSegmentedTabBar(
            viewMode = viewMode,
            activeNowCount = overviewStats.activeNowCount,
            trackedProjectCount = trackedTotalCount,
            otherProjectCount = projectBoard.otherProjects.size,
            onSelect = { targetMode ->
                viewMode = targetMode
                if (targetMode != HomeViewMode.Cards) unassignedOnly = false
            },
        )

        // ── Yalnızca aktif filtre varsa görünen tek satır temizleme şeridi (yoksa 0dp) ──
        ActiveFilterBadgeStrip(
            selectedDomain = selectedDomain,
            selectedProjectName = selectedProjectId?.let { projectNameById[it] },
            filter = filter,
            unassignedOnly = unassignedOnly,
            bulkMode = bulkMode,
            onClearDomain = { onSelectDomain(PROJECT_DOMAIN_ALL) },
            onClearProject = { onSelectProject(null) },
            onClearFilter = { filter = HomeFilter.All },
            onClearUnassigned = { unassignedOnly = false },
            onToggleBulkMode = {
                bulkMode = !bulkMode
                if (!bulkMode) selectedBulkIds = emptySet()
            },
        )

        // ── Görünüme Göre İçerik: Oturumlar (Varsayılan) | Canlı | Projeler ──
        PullToRefreshBox(
            isRefreshing = refreshing,
            onRefresh = onRefresh,
            modifier = Modifier.weight(1f).fillMaxWidth(),
        ) {
            Box(Modifier.fillMaxSize()) {
                when {
                    loading && rows.isEmpty() -> {
                        LazyColumn(
                            modifier = Modifier.fillMaxSize(),
                            contentPadding = PaddingValues(horizontal = 14.dp, vertical = 4.dp),
                        ) {
                            item(key = "skeleton") { SessionListSkeleton(modifier = Modifier.padding(vertical = 4.dp), rows = 6) }
                        }
                    }

                    viewMode == HomeViewMode.Stream -> {
                        CleanLiveCommandView(
                            deck = liveCommandDeck,
                            listState = streamListState,
                            projects = projects,
                            sessionProjectMap = sessionProjectMap,
                            projectNameById = projectNameById,
                            bulkMode = bulkMode,
                            selectedSessionIds = selectedBulkIds,
                            cwdOf = cwdOf,
                            busyOf = busyOf,
                            speedOf = speedOf,
                            messageCountOf = messageCountOf,
                            telemetryOf = telemetryOf,
                            onToggleSelectSession = { sid ->
                                if (!bulkMode) bulkMode = true
                                selectedBulkIds = if (sid in selectedBulkIds) selectedBulkIds - sid else selectedBulkIds + sid
                            },
                            onOpenRow = onOpen,
                            onCommandRow = { r -> commandDialogRow = r },
                            onBranchRow = { r -> branchDialogRow = r },
                            onStopRow = onStopSession,
                            onLongPressRow = { r -> actionSheetRow = r },
                        )
                    }

                    viewMode == HomeViewMode.Tracked -> {
                        CleanProjectsDirectoryView(
                            board = projectBoard,
                            listState = trackedListState,
                            projectsSyncing = projectsSyncing,
                            trackedOnly = true,
                            trackedSessions = trackedSessions,
                            projects = projects,
                            sessionProjectMap = sessionProjectMap,
                            projectNameById = projectNameById,
                            cwdOf = cwdOf,
                            busyOf = busyOf,
                            speedOf = speedOf,
                            messageCountOf = messageCountOf,
                            telemetryOf = telemetryOf,
                            onTogglePinProject = onTogglePinProject,
                            onUntrackSession = untrackSession,
                            onSwitchToAllProjects = { viewMode = HomeViewMode.Projects },
                            onOpenUnassignedList = {
                                onSelectDomain(PROJECT_DOMAIN_ALL)
                                onSelectProject(null)
                                filter = HomeFilter.All
                                unassignedOnly = true
                                viewMode = HomeViewMode.Cards
                            },
                            onOpenProjectFilter = { proj ->
                                onSelectDomain(proj.domain)
                                onSelectProject(proj.id)
                                unassignedOnly = false
                                viewMode = HomeViewMode.Cards
                            },
                            onStartProjectChat = onStartProjectChat,
                            onEditProject = onRequestEditProject,
                            onCreateProject = {
                                val targetDomain = if (selectedDomain == PROJECT_DOMAIN_ALL) "Yazılım" else selectedDomain
                                onRequestCreateProject(targetDomain, null)
                            },
                            onCreateSubProject = { parent -> onRequestCreateProject(parent.domain, parent) },
                            onSyncProjects = onSyncProjects,
                            onOpenRow = onOpen,
                            onLongPressRow = { r -> actionSheetRow = r },
                        )
                    }

                    viewMode == HomeViewMode.Projects -> {
                        CleanProjectsDirectoryView(
                            board = projectBoard,
                            listState = projectsListState,
                            projectsSyncing = projectsSyncing,
                            trackedOnly = false,
                            busyOf = busyOf,
                            speedOf = speedOf,
                            messageCountOf = messageCountOf,
                            telemetryOf = telemetryOf,
                            onTogglePinProject = onTogglePinProject,
                            onSwitchToAllProjects = { viewMode = HomeViewMode.Projects },
                            onOpenUnassignedList = {
                                onSelectDomain(PROJECT_DOMAIN_ALL)
                                onSelectProject(null)
                                filter = HomeFilter.All
                                unassignedOnly = true
                                viewMode = HomeViewMode.Cards
                            },
                            onOpenProjectFilter = { proj ->
                                onSelectDomain(proj.domain)
                                onSelectProject(proj.id)
                                unassignedOnly = false
                                viewMode = HomeViewMode.Cards
                            },
                            onStartProjectChat = onStartProjectChat,
                            onEditProject = onRequestEditProject,
                            onCreateProject = {
                                val targetDomain = if (selectedDomain == PROJECT_DOMAIN_ALL) "Yazılım" else selectedDomain
                                onRequestCreateProject(targetDomain, null)
                            },
                            onCreateSubProject = { parent -> onRequestCreateProject(parent.domain, parent) },
                            onSyncProjects = onSyncProjects,
                            onOpenRow = onOpen,
                            onLongPressRow = { r -> actionSheetRow = r },
                        )
                    }

                    else -> {
                        // Varsayılan Oturumlar akışında sabitlenen/takip edilen oturumlar Takipte sekmesine taşınır;
                        // arama, proje filtresi veya özel durum filtresinde tümü yine görünür kalır.
                        // Yeni arayüz Faz 1: tek sohbet listesi. Sabit/takip edilenler artık ayrı
                        // şeritte değil, listede kalır (sabitler üstte); durum çipleri tek kuraldan süzer.
                        val stateOf = ChatRowStates.resolver
                        val chatCounts = remember(feed, stateOf) { chatListCounts(feed, stateOf) }
                        val mainFeed = remember(feed, chatFilter, stateOf) { chatListRows(feed, chatFilter, stateOf) }
                        LazyColumn(
                            state = cardsListState,
                            modifier = Modifier.fillMaxSize(),
                            contentPadding = PaddingValues(top = 2.dp, bottom = 12.dp),
                        ) {
                            if (botStrip != null && query.isBlank() && !hasActiveFilter) {
                                item(key = "home-bot-strip") { botStrip() }
                            }
                            item(key = "home-chat-filter-chips") {
                                ChatFilterChipRow(
                                    selected = chatFilter,
                                    counts = chatCounts,
                                    onSelect = { chatFilter = it },
                                )
                            }
                            items(mainFeed, key = { "home-${it.key}" }) { row ->
                                val assignedProjectName = ProjectRepository.badgeLabelForSession(
                                    sessionKeys = listOf(row.dbId, row.liveId, row.key),
                                    sessionCwd = cwdOf(row),
                                    sessionMap = sessionProjectMap,
                                    projects = projects,
                                    projectNameById = projectNameById,
                                )
                                val sid = canonicalRowSessionId(row)
                                CleanSessionRow(
                                    row = row,
                                    projectName = assignedProjectName,
                                    messageCount = messageCountOf(row),
                                    busy = busyOf(row),
                                    speed = speedOf(row),
                                    bulkMode = bulkMode,
                                    selected = sid in selectedBulkIds,
                                    telemetry = telemetryOf(row),
                                    onOpen = { onOpen(row) },
                                    onToggleSelect = {
                                        if (!bulkMode) bulkMode = true
                                        selectedBulkIds = if (sid in selectedBulkIds) selectedBulkIds - sid else selectedBulkIds + sid
                                    },
                                    onLongPressMenu = { actionSheetRow = row },
                                )
                            }
                            if (!loading && mainFeed.isEmpty()) {
                                item(key = "empty") {
                                    when {
                                        connection is ConnectionState.Error && rows.isEmpty() -> EmptyState(
                                            icon = EmptyStateIcons.NoConnection,
                                            message = S.t2(
                                                "Sunucuya ulaşılamadı. Adres ve anahtarı kontrol et.",
                                                "Could not reach the server. Check the address and token.",
                                            ),
                                            modifier = Modifier.fillMaxWidth().padding(24.dp),
                                            actionLabel = S.t2("Sunucular", "Servers"),
                                            onAction = onOpenServers,
                                        )
                                        query.isNotBlank() -> EmptyState(
                                            icon = EmptyStateIcons.NoResults,
                                            message = emptyStateNoResults(query),
                                            modifier = Modifier.fillMaxWidth().padding(24.dp),
                                            actionLabel = S.t2("Aramayı temizle", "Clear search"),
                                            onAction = { query = "" },
                                        )
                                        else -> EmptyState(
                                            icon = EmptyStateIcons.NoSessions,
                                            message = if (unassignedOnly) S.t2(
                                                "Harika — tüm oturumların bir projeye atanmış durumda!",
                                                "All sessions are assigned to a project!",
                                            ) else S.t2(
                                                "Burada henüz oturum yok. Aşağıdan yeni bir sohbet başlat.",
                                                "No sessions here yet. Start one below.",
                                            ),
                                            modifier = Modifier.fillMaxWidth().padding(24.dp),
                                            actionLabel = if (chatFilter != ChatListFilter.All || filter != HomeFilter.All || unassignedOnly || selectedProjectId != null || selectedDomain != PROJECT_DOMAIN_ALL) {
                                                S.t2("Filtreleri Temizle", "Clear Filters")
                                            } else null,
                                            onAction = if (chatFilter != ChatListFilter.All || filter != HomeFilter.All || unassignedOnly || selectedProjectId != null || selectedDomain != PROJECT_DOMAIN_ALL) ({
                                                chatFilter = ChatListFilter.All
                                                unassignedOnly = false
                                                filter = HomeFilter.All
                                                onSelectDomain(PROJECT_DOMAIN_ALL)
                                                onSelectProject(null)
                                            }) else null,
                                        )
                                    }
                                }
                            }
                            item(key = "bottom-space") { Spacer(Modifier.height(8.dp)) }
                        }
                    }
                }

                if (viewMode == HomeViewMode.Stream && unreadCount > 0 && !isAtBottom) {
                    androidx.compose.material3.Surface(
                        onClick = {
                            scope.launch {
                                unreadCount = 0
                                if (filteredEvents.isNotEmpty()) {
                                    streamListState.animateScrollToItem(0)
                                }
                            }
                        },
                        shape = MaterialTheme.shapes.extraLarge,
                        color = MaterialTheme.colorScheme.primary,
                        shadowElevation = 6.dp,
                        modifier = Modifier
                            .align(Alignment.TopCenter)
                            .padding(top = 8.dp),
                    ) {
                        Row(
                            Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            Text(
                                text = "$unreadCount ${if (en) "New Events" else "Yeni Olay"} ↑",
                                color = androidx.compose.ui.graphics.Color.White,
                                style = MaterialTheme.typography.labelMedium.copy(
                                    fontWeight = androidx.compose.ui.text.font.FontWeight.Bold
                                ),
                            )
                        }
                    }
                }

                androidx.compose.animation.AnimatedVisibility(
                    visible = showScrollToTop,
                    enter = fadeIn(),
                    exit = fadeOut(),
                    modifier = Modifier
                        .align(Alignment.BottomEnd)
                        .padding(end = 14.dp, bottom = 12.dp),
                ) {
                    Surface(
                        onClick = {
                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            scope.launch { activeListState.animateScrollToItem(0) }
                        },
                        shape = CircleShape,
                        color = HermesColors.SurfaceOverlay,
                        shadowElevation = 6.dp,
                        modifier = Modifier
                            .size(44.dp)
                            .border(1.dp, HermesColors.BorderStrong, CircleShape),
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(
                                Icons.Default.KeyboardArrowUp,
                                contentDescription = S.t2("Yukarı çık", "Scroll to top"),
                                tint = HermesColors.TextPrimary,
                                modifier = Modifier.size(22.dp),
                            )
                        }
                    }
                }
            }
        }

        // Toplu Seçim Çubuğu (açıksa soru kutusunun hemen üstünde)
        AnimatedVisibility(visible = bulkMode) {
            BulkProjectAssignBar(
                selectedCount = selectedBulkIds.size,
                onSelectAllVisible = {
                    val visibleIds = when (viewMode) {
                        HomeViewMode.Stream -> (liveCommandDeck.activeNow + liveCommandDeck.recentFocus).map(::canonicalRowSessionId)
                        HomeViewMode.Tracked -> (projectBoard.trackedProjects.flatMap { it.sessions } + trackedSessions).map(::canonicalRowSessionId).distinct()
                        HomeViewMode.Projects -> projectBoard.unassignedSessions.map(::canonicalRowSessionId)
                        HomeViewMode.Cards -> feed.map(::canonicalRowSessionId)
                    }
                    selectedBulkIds = selectedBulkIds + visibleIds
                },
                onAssignSelected = {
                    val list = selectedBulkIds.toList()
                    if (list.isNotEmpty()) {
                        assignDialogTarget = list to (if (en) "${list.size} selected topics" else "${list.size} seçili iş")
                    }
                },
                onCancelBulk = {
                    bulkMode = false
                    selectedBulkIds = emptySet()
                },
            )
        }

        // ── Her zaman hazır soru kutusu ────────────────────────────────────
        val activeTargetLabel = remember(selectedProjectId, selectedDomain, projectNameById) {
            selectedProjectId?.let { projectNameById[it] }
                ?: selectedDomain.takeIf { it != PROJECT_DOMAIN_ALL }
        }
        AskBar(
            draft = draft,
            placeholder = if (activeTargetLabel != null) {
                S.t2("$activeTargetLabel içinde yeni konu başlat…", "Start new topic in $activeTargetLabel…")
            } else {
                S.t2("Hermes'e sor — yeni konu başlat", "Ask Hermes — start a new topic")
            },
            onDraft = { draft = it },
            onSend = {
                val t = draft.trim()
                if (t.isNotEmpty()) {
                    draft = ""
                    onNewChat(t)
                }
            },
            onVoice = onVoice,
        )
    }

    // ── Uzun Basma Alt Eylem Sayfası & Filtre Alt Sayfası (Resmî Sade UX) ──
    actionSheetRow?.let { target ->
        val pName = ProjectRepository.badgeLabelForSession(
            sessionKeys = listOf(target.dbId, target.liveId, target.key),
            sessionCwd = cwdOf(target),
            sessionMap = sessionProjectMap,
            projects = projects,
            projectNameById = projectNameById,
        )
        val sid = canonicalRowSessionId(target)
        SessionActionBottomSheet(
            row = target,
            projectName = pName,
            busy = busyOf(target) || target.working,
            telemetry = telemetryOf(target),
            onDismiss = { actionSheetRow = null },
            onQuickCommand = { commandDialogRow = target },
            onBranch = { branchDialogRow = target },
            onAssignProject = { assignDialogTarget = listOf(sid) to displayLabel(target.title) },
            onAutoName = { onAutoName(target) },
            onTogglePin = {
                if (target.pinned || target.followed) untrackSession(target)
                else onTogglePin(target)
            },
            onRename = { renameDialogRow = target },
            onCzip = { onCzip(target) },
            onArchive = { onArchive(target) },
            onStop = { onStopSession(target) },
            onDelete = { deleteDialogRow = target },
        )
    }

    if (filterSheetOpen) {
        HomeFilterBottomSheet(
            filter = filter,
            filterCounts = filterCounts,
            unassignedOnly = unassignedOnly,
            unassignedCount = overviewStats.unassignedCount,
            selectedDomain = selectedDomain,
            selectedProjectId = selectedProjectId,
            projects = projects,
            bulkMode = bulkMode,
            projectsSyncing = projectsSyncing,
            onSelectFilter = { chosen ->
                if (chosen == HomeFilter.Pinned) {
                    filter = HomeFilter.All
                    viewMode = HomeViewMode.Tracked
                } else {
                    filter = chosen
                    viewMode = HomeViewMode.Cards
                }
            },
            onSelectUnassigned = { only ->
                unassignedOnly = only
                if (only) viewMode = HomeViewMode.Cards
            },
            onSelectDomain = { dom ->
                onSelectDomain(dom)
                viewMode = HomeViewMode.Cards
            },
            onSelectProject = { pid ->
                onSelectProject(pid)
                viewMode = HomeViewMode.Cards
            },
            onToggleBulkMode = {
                bulkMode = !bulkMode
                if (!bulkMode) selectedBulkIds = emptySet()
            },
            onCreateProject = {
                val targetDomain = if (selectedDomain == PROJECT_DOMAIN_ALL) "Yazılım" else selectedDomain
                onRequestCreateProject(targetDomain, null)
            },
            onSyncProjects = onSyncProjects,
            onOpenWeb = onOpenWeb,
            onOpenServers = onOpenServers,
            onResetAll = {
                filter = HomeFilter.All
                unassignedOnly = false
                bulkMode = false
                selectedBulkIds = emptySet()
                onSelectDomain(PROJECT_DOMAIN_ALL)
                onSelectProject(null)
            },
            onDismiss = { filterSheetOpen = false },
        )
    }

    renameDialogRow?.let { target ->
        TopicRenameDeleteDialogs(
            title = target.title,
            renaming = true,
            deleting = false,
            closeRename = { renameDialogRow = null },
            closeDelete = {},
            onRename = { newTitle -> onRename(target, newTitle) },
            onDelete = {},
            onAutoName = { onAutoName(target) },
        )
    }

    deleteDialogRow?.let { target ->
        TopicRenameDeleteDialogs(
            title = target.title,
            renaming = false,
            deleting = true,
            closeRename = {},
            closeDelete = { deleteDialogRow = null },
            onRename = {},
            onDelete = { onDelete(target) },
        )
    }

    // ── Komuta Merkezi Diyalogları: ⚡ Emir Ver · 🌿 Alt Dal Aç · 📁 Projeye Ata ──
    commandDialogRow?.let { target ->
        val pName = ProjectRepository.badgeLabelForSession(
            sessionKeys = listOf(target.dbId, target.liveId, target.key),
            sessionCwd = cwdOf(target),
            sessionMap = sessionProjectMap,
            projects = projects,
            projectNameById = projectNameById,
        )
        QuickCommandDialog(
            targetRow = target,
            projectName = pName,
            isCurrentlyRunning = busyOf(target) || target.working,
            onDismiss = { commandDialogRow = null },
            onStopTurn = { onStopSession(target) },
            onSubmitCommand = { cmdText, kind, openChat ->
                onQuickCommand(target, cmdText, kind, openChat)
            },
        )
    }

    branchDialogRow?.let { parent ->
        val currentPid = ProjectRepository.resolveProjectIdForSession(
            sessionKeys = listOf(parent.dbId, parent.liveId, parent.key),
            sessionCwd = cwdOf(parent),
            sessionMap = sessionProjectMap,
            projects = projects,
        )?.takeIf { projectsById.containsKey(it) } ?: selectedProjectId
        CreateSubBranchDialog(
            parentRow = parent,
            projects = projects,
            initialProjectId = currentPid,
            parentIsBusy = busyOf(parent) || parent.working,
            onDismiss = { branchDialogRow = null },
            onRequestCreateSubProject = { rootProj ->
                branchDialogRow = null
                onRequestCreateProject(rootProj.domain, rootProj)
            },
            onConfirmBranch = { branchTitle, initialCmd, targetPid, openChat ->
                onCreateBranch(parent, branchTitle, initialCmd, targetPid, openChat)
            },
        )
    }

    assignDialogTarget?.let { (sids, labelSummary) ->
        val currentPid = if (sids.size == 1) sessionProjectMap[sids.first()] else null
        QuickAssignProjectDialog(
            titleSummary = labelSummary,
            sessionCount = sids.size,
            projects = projects,
            currentProjectId = currentPid,
            onAssign = { targetPid ->
                onAssignSessionsToProject(sids, targetPid)
                assignDialogTarget = null
                if (bulkMode) {
                    bulkMode = false
                    selectedBulkIds = emptySet()
                }
            },
            onCreateNewProject = { dom ->
                assignDialogTarget = null
                onRequestCreateProject(dom, null)
            },
            onCreateSubProject = { rootProj ->
                assignDialogTarget = null
                onRequestCreateProject(rootProj.domain, rootProj)
            },
            onDismiss = { assignDialogTarget = null },
        )
    }
}

@Composable
private fun ConnectionLine(
    connection: ConnectionState,
    serverName: String,
    liveCount: Int,
    onOpenServers: () -> Unit,
) {
    val (label, color) = when (connection) {
        ConnectionState.Open -> S.t2("Bağlı", "Connected") to HermesColors.Online
        ConnectionState.Connecting -> S.t2("Bağlanıyor…", "Connecting…") to HermesColors.Busy
        // B3 (v6.3): "Yeniden bağlanıyor (3. deneme, 4 sn)" — deneme ve gecikme
        // kullanıcıya görünür; eski hâli "Bekliyor" diyordu.
        is ConnectionState.Reconnecting -> com.hermes.mobile.data.WsBackoff.describe(connection.attempt) to HermesColors.Busy
        is ConnectionState.Error -> S.t2("Bağlantı kurulamadı", "Connection failed") to HermesColors.Danger
        else -> S.t2("Bekliyor", "Idle") to HermesColors.TextFaint
    }
    Row(
        Modifier.combinedClickableCompat(onOpenServers).padding(vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(7.dp).clip(CircleShape).background(color))
        Spacer(Modifier.width(6.dp))
        val live = if (liveCount > 0) S.t2(" · $liveCount aktif oturum", " · $liveCount active sessions") else ""
        Text(
            "$label · $serverName$live",
            color = HermesColors.TextMuted,
            style = MaterialTheme.typography.bodySmall,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
    if (connection is ConnectionState.Error && connection.reason.isNotBlank()) {
        Text(
            connection.reason,
            color = HermesColors.TextFaint,
            style = MaterialTheme.typography.labelSmall,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun Modifier.combinedClickableCompat(onClick: () -> Unit): Modifier =
    this.then(Modifier.clip(MaterialTheme.shapes.small)).then(
        Modifier.combinedClickableNoLong(onClick),
    )

@OptIn(ExperimentalFoundationApi::class)
private fun Modifier.combinedClickableNoLong(onClick: () -> Unit): Modifier =
    this.combinedClickable(onClick = onClick)

@Composable
private fun FilterPill(label: String, selected: Boolean, onClick: () -> Unit) {
    val bg = if (selected) HermesColors.Midground else HermesColors.SurfaceDim
    val fg = if (selected) HermesColors.OnAccent else HermesColors.TextSecondary
    Text(
        label,
        color = fg,
        style = MaterialTheme.typography.labelMedium,
        fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
        modifier = Modifier
            .heightIn(min = 36.dp)
            .clip(MaterialTheme.shapes.extraLarge)
            .background(bg)
            .combinedClickableNoLong(onClick)
            .padding(horizontal = 14.dp, vertical = 9.dp),
    )
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun SubagentBranchList(
    childRows: List<DrawerRow>,
    onOpenChild: (DrawerRow) -> Unit,
) {
    if (childRows.isEmpty()) return
    var expanded by rememberSaveable { mutableStateOf(false) }
    val workingCount = remember(childRows) { childRows.count { it.working || it.dot == "green" } }
    val statusSummary = if (workingCount > 0) "$workingCount " + S.t2("Çalışıyor", "Working") else S.t2("Tamamlandı", "Completed")
    val en = S.lang == Lang.EN

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(MaterialTheme.shapes.small)
            .background(HermesColors.SurfaceDim.copy(alpha = 0.7f))
            .padding(horizontal = 8.dp, vertical = 6.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(MaterialTheme.shapes.extraSmall)
                .clickable { expanded = !expanded }
                .padding(vertical = 2.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Icon(
                Icons.AutoMirrored.Filled.CallMerge,
                contentDescription = null,
                tint = if (workingCount > 0) HermesColors.Online else HermesColors.Midground,
                modifier = Modifier.size(13.dp),
            )
            Text(
                text = "↳ ${childRows.size} ${if (en) "Subagents" else "Alt Ajan"} · $statusSummary",
                color = HermesColors.TextPrimary,
                style = MaterialTheme.typography.labelSmall,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.weight(1f),
            )
            Text(
                text = if (expanded) "▴ " + S.t2("Gizle", "Hide") else "▾ " + S.t2("Detaylar", "Details"),
                color = HermesColors.TextMuted,
                style = MaterialTheme.typography.labelSmall,
            )
        }

        if (expanded) {
            Spacer(Modifier.height(2.dp))
            childRows.forEachIndexed { idx, child ->
                val isLast = idx == childRows.lastIndex
                val branchPrefix = if (isLast) "└── " else "├── "
                val childWorking = child.working || child.dot == "green"
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(MaterialTheme.shapes.extraSmall)
                        .clickable { onOpenChild(child) }
                        .padding(horizontal = 4.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Text(
                        branchPrefix,
                        color = HermesColors.Midground.copy(alpha = 0.8f),
                        style = MaterialTheme.typography.labelSmall,
                    )
                    Text(
                        child.title,
                        color = HermesColors.TextPrimary,
                        style = MaterialTheme.typography.labelSmall,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                    if (childWorking) {
                        Badge(S.t2("çalışıyor", "working"), HermesColors.Online)
                    } else {
                        Badge(S.t2("tamamlandı", "completed"), HermesColors.TextMuted)
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun TopicCard(
    row: DrawerRow,
    source: String?,
    long: Boolean,
    messageCount: Int,
    bulkMode: Boolean = false,
    selected: Boolean = false,
    onToggleSelect: () -> Unit = {},
    onOpen: () -> Unit,
    onOpenChild: (DrawerRow) -> Unit = {},
    onCommand: () -> Unit = {},
    onCommandChild: (DrawerRow) -> Unit = {},
    onBranch: () -> Unit = {},
    onStop: () -> Unit = {},
    onTogglePin: () -> Unit,
    onArchive: () -> Unit,
    onCzip: () -> Unit,
    onRename: (String) -> Unit = {},
    onAutoName: () -> Unit = {},
    onDelete: () -> Unit = {},
    onAssignProject: () -> Unit = {},
    onAssignChildProject: (DrawerRow) -> Unit = {},
    projectName: String? = null,
    busy: Boolean = row.working,
    speed: String? = null,
) {
    val haptics = LocalHapticFeedback.current
    var menu by remember { mutableStateOf(false) }
    var renaming by remember { mutableStateOf(false) }
    var deleting by remember { mutableStateOf(false) }
    TopicRenameDeleteDialogs(row.title, renaming, deleting, { renaming = false }, { deleting = false }, onRename, onDelete, onAutoName)
    val en = S.lang == Lang.EN

    Box {
        Column(
            Modifier
                .fillMaxWidth()
                .clip(MaterialTheme.shapes.large)
                .background(HermesColors.SurfaceCard)
                .workingBorder(busy, MaterialTheme.shapes.large, if (selected) HermesColors.Midground else HermesColors.Border)
                .combinedClickable(
                    onClick = { if (bulkMode) onToggleSelect() else onOpen() },
                    onLongClick = {
                        haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                        menu = true
                    },
                )
                .padding(horizontal = 14.dp, vertical = 12.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (bulkMode) {
                    androidx.compose.material3.Checkbox(
                        checked = selected,
                        onCheckedChange = { onToggleSelect() },
                        modifier = Modifier.size(20.dp),
                    )
                    Spacer(Modifier.width(8.dp))
                } else {
                    StatusDot(row)
                }
                Text(
                    displayLabel(row.title),
                    color = HermesColors.TextPrimary,
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                if (row.pinned) {
                    Icon(
                        Icons.Default.PushPin,
                        contentDescription = S.t2("Sabit", "Pinned"),
                        tint = HermesColors.TextFaint,
                        modifier = Modifier.size(13.dp),
                    )
                    Spacer(Modifier.width(6.dp))
                }
                Text(
                    formatRelative(row.epochSeconds.takeIf { it > 0 }),
                    color = HermesColors.TextFaint,
                    style = MaterialTheme.typography.labelSmall,
                )
            }
            if (row.preview.isNotBlank()) {
                Spacer(Modifier.height(4.dp))
                Text(
                    row.preview,
                    color = HermesColors.TextSecondary,
                    style = MaterialTheme.typography.bodySmall,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Spacer(Modifier.height(8.dp))
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                SourceBadgeIcon(source, en = en)
                if (busy) Badge(speed ?: S.t2("çalışıyor", "working"), HermesColors.Online)
                else if (row.dot == "yellow") Badge(S.t2("yanıt bekliyor", "waiting"), HermesColors.Busy)
                if (messageCount > 0) {
                    Text(
                        S.t2("$messageCount ileti", "$messageCount msgs"),
                        color = HermesColors.TextFaint,
                        style = MaterialTheme.typography.labelSmall,
                    )
                }
                if (long) Badge(S.t2("uzun · czip", "long · czip"), HermesColors.Midground)
            }

            WorkCardQuickActionBar(
                projectName = projectName,
                busy = busy,
                onAssignProject = onAssignProject,
                onQuickCommand = onCommand,
                onBranch = onBranch,
                onStop = if (busy) onStop else null,
            )

            InteractiveBranchTree(
                childRows = row.childRows,
                busyOf = { it.working },
                onOpenChild = onOpenChild,
                onCommandChild = onCommandChild,
                onAssignChildProject = onAssignChildProject,
            )
        }
        DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
            DropdownMenuItem(
                text = { Text(S.t2("Hızlı emir ver", "Quick command")) },
                onClick = { menu = false; onCommand() },
            )
            DropdownMenuItem(
                text = { Text(S.t2("Alt dal aç", "Open sub-branch")) },
                onClick = { menu = false; onBranch() },
            )
            DropdownMenuItem(
                text = { Text(S.t2("Projeye taşı", "Move to project")) },
                leadingIcon = { Icon(Icons.Default.Folder, null) },
                onClick = { menu = false; onAssignProject() },
            )
            DropdownMenuItem(
                text = { Text(if (row.pinned) S.t2("Sabitlemeyi kaldır", "Unpin") else S.t2("Sabitle", "Pin")) },
                onClick = { menu = false; onTogglePin() },
            )
            DropdownMenuItem(
                text = { Text(S.t2("Arşivle", "Archive")) },
                onClick = { menu = false; onArchive() },
            )
            DropdownMenuItem(
                text = { Text(S.t2("Czip ile yeni oturumda sürdür", "Continue in new session with czip")) },
                leadingIcon = { Icon(Icons.Default.Compress, null) },
                onClick = { menu = false; onCzip() },
            )
            DropdownMenuItem(
                text = { Text(S.t2("✨ İçerikten otomatik adlandır", "✨ Auto-name from content")) },
                onClick = { menu = false; onAutoName() },
            )
            DropdownMenuItem(
                text = { Text(S.t2("Yeniden adlandır", "Rename")) },
                leadingIcon = { Icon(Icons.Default.Edit, null) },
                onClick = { menu = false; renaming = true },
            )
            DropdownMenuItem(
                text = { Text(S.t2("Sil", "Delete"), color = HermesColors.Danger) },
                leadingIcon = { Icon(Icons.Default.Delete, null, tint = HermesColors.Danger) },
                onClick = { menu = false; deleting = true },
            )
        }
    }
}

@Composable
private fun StatusDot(row: DrawerRow) {
    val c: Color? = when (row.dot) {
        "green" -> HermesColors.Online
        "yellow" -> HermesColors.Busy
        "red" -> HermesColors.Danger
        "grey" -> HermesColors.Offline
        else -> null
    }
    if (c != null) {
        Box(Modifier.size(8.dp).clip(CircleShape).background(c))
        Spacer(Modifier.width(8.dp))
    }
}

@Composable
private fun Badge(text: String, color: Color) {
    Text(
        text,
        color = color,
        style = MaterialTheme.typography.labelSmall,
        fontWeight = FontWeight.Medium,
        modifier = Modifier
            .clip(MaterialTheme.shapes.small)
            .background(color.copy(alpha = 0.12f))
            .padding(horizontal = 6.dp, vertical = 2.dp),
    )
}

@Composable
private fun AskBar(
    draft: String,
    placeholder: String = S.t2("Hermes'e sor — yeni konu başlat", "Ask Hermes — start a new topic"),
    onDraft: (String) -> Unit,
    onSend: () -> Unit,
    onVoice: () -> Unit,
) {
    Row(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = 14.dp, vertical = 5.dp)
            .clip(MaterialTheme.shapes.extraLarge)
            .background(HermesColors.Surface)
            .border(1.dp, HermesColors.Border, MaterialTheme.shapes.extraLarge)
            .padding(start = 6.dp, end = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        TextField(
            value = draft,
            onValueChange = onDraft,
            modifier = Modifier.weight(1f),
            placeholder = { Text(placeholder) },
            maxLines = 4,
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
            keyboardActions = KeyboardActions(onSend = { onSend() }),
            colors = TextFieldDefaults.colors(
                focusedContainerColor = Color.Transparent,
                unfocusedContainerColor = Color.Transparent,
                focusedIndicatorColor = Color.Transparent,
                unfocusedIndicatorColor = Color.Transparent,
                focusedTextColor = HermesColors.TextPrimary,
                unfocusedTextColor = HermesColors.TextPrimary,
                cursorColor = HermesColors.Midground,
            ),
        )
        if (draft.isBlank()) {
            IconButton(onClick = onVoice) {
                Icon(Icons.Default.GraphicEq, S.t2("Sesli konuş", "Voice"), tint = HermesColors.TextSecondary)
            }
        } else {
            IconButton(
                onClick = onSend,
                modifier = Modifier.clip(CircleShape).background(HermesColors.Midground).size(40.dp),
            ) {
                Icon(
                    Icons.AutoMirrored.Filled.Send,
                    S.t2("Gönder", "Send"),
                    tint = HermesColors.OnAccent,
                    modifier = Modifier.size(18.dp),
                )
            }
        }
    }
}

/**
 * Sohbet ekranında, composer'ın üstünde: açık oturum uzunsa czip önerisi.
 * Otomatik çıkar (ayar gerekmez); tek dokunuşla paketleyip yeni oturumda
 * sürdürür, "×" ile bu oturum için kapanır.
 */
@Composable
fun CzipBanner(
    messageCount: Int,
    onCzip: () -> Unit,
    onDismiss: () -> Unit,
) {
    Row(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 4.dp)
            .clip(MaterialTheme.shapes.medium)
            .background(HermesColors.Midground.copy(alpha = 0.10f))
            .padding(start = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(Icons.Default.Compress, null, tint = HermesColors.Midground, modifier = Modifier.size(16.dp))
        Spacer(Modifier.width(8.dp))
        Text(
            S.t2(
                "Uzun oturum ($messageCount ileti) — czip ile yeni oturumda sürdür",
                "Long session ($messageCount msgs) — continue lean with czip",
            ),
            color = HermesColors.TextSecondary,
            style = MaterialTheme.typography.bodySmall,
            modifier = Modifier.weight(1f),
        )
        Text(
            S.t2("Taşı", "Move"),
            color = HermesColors.Midground,
            style = MaterialTheme.typography.labelMedium,
            fontWeight = FontWeight.SemiBold,
            modifier = Modifier
                .heightIn(min = 40.dp)
                .combinedClickableNoLong(onCzip)
                .padding(horizontal = 10.dp, vertical = 11.dp),
        )
        IconButton(onClick = onDismiss) {
            Icon(Icons.Default.Close, S.t2("Kapat", "Dismiss"), tint = HermesColors.TextFaint, modifier = Modifier.size(16.dp))
        }
    }
}


enum class HomeViewMode { Stream, Tracked, Projects, Cards }

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun StreamItemCard(
    row: DrawerRow,
    source: String?,
    long: Boolean,
    messageCount: Int,
    onOpen: () -> Unit,
    onOpenChild: (DrawerRow) -> Unit = {},
    onTogglePin: () -> Unit,
    onArchive: () -> Unit,
    onCzip: () -> Unit,
    onRename: (String) -> Unit = {},
    onAutoName: () -> Unit = {},
    onDelete: () -> Unit = {},
    onAssignProject: () -> Unit = {},
    projectName: String? = null,
    busy: Boolean = row.working,
    speed: String? = null,
) {
    val haptics = LocalHapticFeedback.current
    var menu by remember { mutableStateOf(false) }
    var renaming by remember { mutableStateOf(false) }
    var deleting by remember { mutableStateOf(false) }
    TopicRenameDeleteDialogs(row.title, renaming, deleting, { renaming = false }, { deleting = false }, onRename, onDelete, onAutoName)
    val en = S.lang == Lang.EN

    Box {
        Column(
            Modifier
                .fillMaxWidth()
                .clip(MaterialTheme.shapes.large)
                .background(HermesColors.SurfaceCard)
                .workingBorder(busy, MaterialTheme.shapes.large, HermesColors.Border)
                .combinedClickable(
                    onClick = onOpen,
                    onLongClick = {
                        haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                        menu = true
                    },
                )
                .padding(horizontal = 14.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                StatusDot(row)
                Column(Modifier.weight(1f)) {
                    Text(
                        displayLabel(row.title),
                        color = HermesColors.TextPrimary,
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    val shortId = (row.dbId.ifBlank { row.liveId }).take(8)
                    val timeStr = formatRelative(row.epochSeconds.takeIf { it > 0 })
                    Text(
                        "#$shortId · $timeStr",
                        color = HermesColors.TextMuted,
                        style = MaterialTheme.typography.labelSmall,
                    )
                }
                if (row.pinned) {
                    Icon(
                        Icons.Default.PushPin,
                        contentDescription = S.t2("Sabit", "Pinned"),
                        tint = HermesColors.TextFaint,
                        modifier = Modifier.size(13.dp),
                    )
                }
                Surface(
                    onClick = onOpen,
                    shape = androidx.compose.foundation.shape.RoundedCornerShape(8.dp),
                    color = HermesColors.Midground.copy(alpha = 0.18f),
                ) {
                    Text(
                        S.t2("Konuya Git ↗", "Go to Chat ↗"),
                        color = HermesColors.Midground,
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                    )
                }
            }

            val contentText = row.preview.ifBlank { row.title }
            if (contentText.isNotBlank()) {
                Surface(
                    shape = androidx.compose.foundation.shape.RoundedCornerShape(8.dp),
                    color = HermesColors.SurfaceDim,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(Modifier.padding(horizontal = 10.dp, vertical = 8.dp)) {
                        MarkdownText(
                            markdown = contentText,
                            fontSize = MaterialTheme.typography.bodySmall.fontSize,
                            color = HermesColors.TextSecondary,
                            selectable = false,
                        )
                    }
                }
            }

            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                SourceBadgeIcon(source, en = en)
                if (busy) Badge(speed ?: S.t2("çalışıyor", "working"), HermesColors.Online)
                else if (row.dot == "yellow") Badge(S.t2("yanıt bekliyor", "waiting"), HermesColors.Busy)
                if (messageCount > 0) {
                    Text(
                        S.t2("$messageCount ileti", "$messageCount msgs"),
                        color = HermesColors.TextFaint,
                        style = MaterialTheme.typography.labelSmall,
                    )
                }
                if (!projectName.isNullOrBlank()) Badge("📁 $projectName", HermesColors.Midground)
                if (long) Badge(S.t2("uzun · czip", "long · czip"), HermesColors.Midground)
            }

            SubagentBranchList(row.childRows, onOpenChild)
        }

        DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
            DropdownMenuItem(
                text = { Text(S.t2("Projeye taşı", "Move to project")) },
                leadingIcon = { Icon(Icons.Default.Folder, null) },
                onClick = { menu = false; onAssignProject() },
            )
            DropdownMenuItem(
                text = { Text(if (row.pinned) S.t2("Sabitlemeyi kaldır", "Unpin") else S.t2("Sabitle", "Pin")) },
                onClick = { menu = false; onTogglePin() },
            )
            DropdownMenuItem(
                text = { Text(S.t2("Arşivle", "Archive")) },
                onClick = { menu = false; onArchive() },
            )
            DropdownMenuItem(
                text = { Text(S.t2("Czip ile yeni oturumda sürdür", "Continue in new session with czip")) },
                leadingIcon = { Icon(Icons.Default.Compress, null) },
                onClick = { menu = false; onCzip() },
            )
            DropdownMenuItem(
                text = { Text(S.t2("✨ İçerikten otomatik adlandır", "✨ Auto-name from content")) },
                onClick = { menu = false; onAutoName() },
            )
            DropdownMenuItem(
                text = { Text(S.t2("Yeniden adlandır", "Rename")) },
                leadingIcon = { Icon(Icons.Default.Edit, null) },
                onClick = { menu = false; renaming = true },
            )
            DropdownMenuItem(
                text = { Text(S.t2("Sil", "Delete"), color = HermesColors.Danger) },
                leadingIcon = { Icon(Icons.Default.Delete, null, tint = HermesColors.Danger) },
                onClick = { menu = false; deleting = true },
            )
        }
    }
}


/**
 * "Canlı" akışta tek sohbet mesajı: avatar sütunu yok, kart ekranın tam genişliğini kullanır.
 * Üstte konu ve saat, altta mesaj; uzun mesaj kısaltılır, tamamı sohbet açılınca görünür.
 */
@Composable
private fun LiveChatStreamItem(
    event: com.hermes.mobile.data.LiveBotEvent,
    topic: String?,
    onOpen: () -> Unit,
) {
    val timeFormat = remember { SimpleDateFormat("HH:mm", Locale.getDefault()) }
    val (preview, cut) = remember(event.content) { liveChatPreview(event.content) }
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(MaterialTheme.shapes.medium)
            .background(HermesColors.SurfaceCard)
            .border(
                1.dp,
                if (event.isStreaming) HermesColors.Online.copy(alpha = 0.5f) else HermesColors.Border,
                MaterialTheme.shapes.medium,
            )
            .clickable(onClick = onOpen)
            .padding(horizontal = 14.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(
                topic?.takeIf { it.isNotBlank() } ?: event.botName,
                color = HermesColors.TextSecondary,
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            if (event.isStreaming) Text(S.t2("yazıyor…", "typing…"), color = HermesColors.Online, style = MaterialTheme.typography.labelSmall)
            Text(timeFormat.format(Date(event.timestamp)), color = HermesColors.TextMuted, style = MaterialTheme.typography.labelSmall)
        }
        MarkdownText(
            markdown = preview,
            fontSize = MaterialTheme.typography.bodyMedium.fontSize,
            color = HermesColors.TextPrimary,
            selectable = false,
        )
        if (cut) Text(S.t2("Devamı sohbette ›", "More in chat ›"), color = HermesColors.Midground, style = MaterialTheme.typography.labelSmall)
    }
}

@Composable
private fun LiveEventStreamItem(
    event: com.hermes.mobile.data.LiveBotEvent,
    onOpen: () -> Unit,
) {
    val timeFormat = remember { SimpleDateFormat("HH:mm", Locale.getDefault()) }
    val timeStr = timeFormat.format(Date(event.timestamp))

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(MaterialTheme.shapes.medium)
            .clickable(onClick = onOpen)
            .padding(horizontal = 4.dp, vertical = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalAlignment = Alignment.Top,
    ) {
        com.hermes.mobile.ui.bots.CompanionFace(
            identity = event.botName,
            mood = event.mood,
            modifier = Modifier
                .size(38.dp)
                .clip(CircleShape),
        )

        Column(
            modifier = Modifier
                .weight(1f)
                .clip(MaterialTheme.shapes.medium)
                .background(HermesColors.SurfaceCard)
                .border(
                    width = 1.dp,
                    color = if (event.status == "working") HermesColors.Online.copy(alpha = 0.5f) else HermesColors.Border,
                    shape = MaterialTheme.shapes.medium,
                )
                .padding(horizontal = 12.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Text(
                    timeStr,
                    color = HermesColors.TextMuted,
                    style = MaterialTheme.typography.labelSmall,
                )
                Text(
                    "· ${event.botName}",
                    color = HermesColors.TextPrimary,
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.SemiBold,
                )
                Spacer(Modifier.weight(1f))
                val statusColor = when (event.status) {
                    "working" -> HermesColors.Online
                    "waiting" -> HermesColors.Busy
                    "failed" -> HermesColors.Danger
                    else -> HermesColors.TextMuted
                }
                Badge(
                    text = when (event.status) {
                        "working" -> S.t2("çalışıyor", "working")
                        "waiting" -> S.t2("onay bekliyor", "waiting")
                        "failed" -> S.t2("hata", "error")
                        else -> S.t2("tamamlandı", "completed")
                    },
                    color = statusColor,
                )
            }

            Text(
                event.title,
                color = HermesColors.TextPrimary,
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.Medium,
            )

            if (event.content.isNotBlank()) {
                Surface(
                    shape = MaterialTheme.shapes.small,
                    color = HermesColors.SurfaceDim.copy(alpha = 0.5f),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(Modifier.padding(horizontal = 8.dp, vertical = 6.dp)) {
                        MarkdownText(
                            markdown = event.content,
                            fontSize = MaterialTheme.typography.bodySmall.fontSize,
                            color = HermesColors.TextSecondary,
                            selectable = false,
                        )
                    }
                }
            }

            if (!event.terminalOutput.isNullOrBlank()) {
                var termOpen by remember { mutableStateOf(false) }
                Surface(
                    onClick = { termOpen = !termOpen },
                    shape = MaterialTheme.shapes.small,
                    color = HermesColors.SurfaceDim,
                    modifier = Modifier.fillMaxWidth().padding(top = 2.dp),
                ) {
                    Column(Modifier.padding(horizontal = 8.dp, vertical = 6.dp)) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            Icon(Icons.Default.Terminal, contentDescription = null, tint = HermesColors.Midground, modifier = Modifier.size(13.dp))
                            Text(
                                event.toolName?.let { "Terminal · $it" } ?: "Terminal Çıktısı",
                                color = HermesColors.Midground,
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.Medium,
                                modifier = Modifier.weight(1f),
                            )
                            Text(
                                if (termOpen) "▾ Kapat" else "▸ Çıktıyı Aç",
                                color = HermesColors.TextMuted,
                                style = MaterialTheme.typography.labelSmall,
                            )
                        }
                        if (termOpen) {
                            Spacer(Modifier.height(4.dp))
                            Text(
                                event.terminalOutput,
                                color = HermesColors.TextPrimary,
                                style = com.hermes.mobile.ui.theme.MonoTextStyle,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .background(HermesColors.Background, MaterialTheme.shapes.extraSmall)
                                    .padding(6.dp),
                            )
                        }
                    }
                }
            }
        }
    }
}

/**
 * Rename and delete from the home list's long-press menu. Delete removes the conversation from the
 * server (AppViewModel.deleteSession), so it always asks first and says it cannot be undone.
 */
@Composable
private fun TopicRenameDeleteDialogs(
    title: String,
    renaming: Boolean,
    deleting: Boolean,
    closeRename: () -> Unit,
    closeDelete: () -> Unit,
    onRename: (String) -> Unit,
    onDelete: () -> Unit,
    onAutoName: (() -> Unit)? = null,
) {
    if (renaming) {
        var text by remember(title) { mutableStateOf(displayLabel(title)) }
        AlertDialog(
            onDismissRequest = closeRename,
            title = { Text(S.t2("Yeniden adlandır", "Rename")) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(text, { text = it.take(60) }, singleLine = true, modifier = Modifier.fillMaxWidth())
                    if (onAutoName != null) {
                        TextButton(
                            onClick = {
                                onAutoName()
                                closeRename()
                            },
                        ) {
                            Text(S.t2("✨ İçerikten otomatik adlandır", "✨ Auto-name from content"))
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(enabled = text.isNotBlank(), onClick = { onRename(text.trim()); closeRename() }) { Text(S.t2("Kaydet", "Save")) }
            },
            dismissButton = { TextButton(onClick = closeRename) { Text(S.t2("Vazgeç", "Cancel")) } },
        )
    }
    if (deleting) {
        AlertDialog(
            onDismissRequest = closeDelete,
            title = { Text(S.t2("Sohbet silinsin mi?", "Delete this conversation?")) },
            text = {
                Text(S.t2("\"${displayLabel(title)}\" sunucudan silinecek. Bu işlem geri alınamaz.",
                    "\"${displayLabel(title)}\" will be deleted from the server. This cannot be undone."))
            },
            confirmButton = {
                TextButton(onClick = { onDelete(); closeDelete() }) { Text(S.t2("Sil", "Delete"), color = HermesColors.Danger) }
            },
            dismissButton = { TextButton(onClick = closeDelete) { Text(S.t2("Vazgeç", "Cancel")) } },
        )
    }
}
