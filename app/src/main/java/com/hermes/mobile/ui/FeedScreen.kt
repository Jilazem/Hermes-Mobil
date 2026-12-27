package com.hermes.mobile.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.AddLink
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Bookmark
import androidx.compose.material.icons.filled.BookmarkBorder
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.GifBox
import androidx.compose.material.icons.filled.Link
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.PlayCircleOutline
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.hermes.mobile.data.FeedCardItem
import com.hermes.mobile.data.FeedRepository
import com.hermes.mobile.data.FeedTabFilter
import com.hermes.mobile.data.HermesSession
import com.hermes.mobile.data.ServerProfile
import com.hermes.mobile.data.XConnectionMode
import com.hermes.mobile.data.XFeedConnectionConfig
import com.hermes.mobile.data.XFeedConnector
import com.hermes.mobile.data.XHistoryAiTriage
import com.hermes.mobile.data.XHistoryEngine
import com.hermes.mobile.data.XHistorySyncProgress
import com.hermes.mobile.data.buildFeedTransferPrompt
import com.hermes.mobile.ui.theme.HermesColors
import kotlinx.coroutines.launch

/**
 * Bağımsız Akış Sekmesi (v9 Paket 1D + Çok Yöntemli X Bağlantısı):
 * - Gateway WebSocket'ten bağımsız olarak Room + FTS4 + Coil 3 üzerinde çalışır.
 * - Alt sekmeler: `X Akışı` | `Cronlar` | `Kaydedilenler`.
 * - X Bağlantı Yöntemleri: Tek tık X Linki (`api.fxtwitter.com`), Takip Edilen `@handle` +
 *   RSS/RSSHub/Nitter Köprüsü, Tink AEAD şifreli X API v2 Bearer Token, Mac Hermes Köprüsü
 *   ve tek dokunuşla "Hermes'e X Özeti Çektir".
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun FeedScreen(
    profile: ServerProfile?,
    cronSessions: List<HermesSession>,
    onTransferToChat: (String) -> Unit,
    onOpenCronSession: (sessionId: String, title: String) -> Unit,
) {
    val context = LocalContext.current
    val repo = remember(context) { FeedRepository(context) }
    val scope = rememberCoroutineScope()
    val snackbarHostState = remember { SnackbarHostState() }
    val openExternalLink = rememberExternalLinkOpener()
    val clipboard = LocalClipboardManager.current

    var activeFilter by rememberSaveable { mutableStateOf(FeedTabFilter.X) }
    var searching by rememberSaveable { mutableStateOf(false) }
    var searchQuery by rememberSaveable { mutableStateOf("") }
    var refreshing by remember { mutableStateOf(false) }
    var searchResults by remember { mutableStateOf<List<FeedCardItem>>(emptyList()) }
    var lightboxUrl by remember { mutableStateOf<String?>(null) }

    var xConfig by remember { mutableStateOf(repo.loadXConfig()) }
    var xLoggedIn by remember { mutableStateOf(XHistoryWebSession.hasActiveSession()) }
    var showXHistoryWeb by remember { mutableStateOf(false) }
    var silentHistorySyncing by remember { mutableStateOf(false) }
    var historyProgress by remember { mutableStateOf<XHistorySyncProgress?>(null) }
    var analyzingItemId by remember { mutableStateOf<String?>(null) }
    var showXConnectDialog by remember { mutableStateOf(false) }
    var showQuickLinkDialog by remember { mutableStateOf(false) }

    val xItems by repo.observeX().collectAsStateWithLifecycle(initialValue = emptyList())
    val cronItems by repo.observeCron().collectAsStateWithLifecycle(initialValue = emptyList())
    val savedItems by repo.observeSaved().collectAsStateWithLifecycle(initialValue = emptyList())

    // ── Akış çalışma alanı: değerlendir / Hermes gelişim / takip ──────────
    var workspace by rememberSaveable { mutableStateOf(FeedWorkspace.Review) }
    val decisions by com.hermes.mobile.data.FeedDecisionStore.decisions.collectAsStateWithLifecycle()
    val pendingReview = remember(xItems, decisions) {
        com.hermes.mobile.data.FeedDecisionLogic.pending(xItems, decisions)
    }
    val pendingCount = remember(xItems, decisions) {
        com.hermes.mobile.data.FeedDecisionLogic.pendingCount(xItems, decisions)
    }
    val workspaceItems = remember(xItems, savedItems) { (xItems + savedItems).distinctBy { it.id } }
    val devBoard = remember(workspaceItems, decisions) {
        com.hermes.mobile.data.FeedDecisionLogic.devBoard(workspaceItems, decisions)
    }
    val followRows = remember(workspaceItems, decisions) {
        com.hermes.mobile.data.FeedDecisionLogic.follows(workspaceItems, decisions)
    }
    val nowForFollow = remember(decisions) { System.currentTimeMillis() }
    val followDue = remember(decisions) {
        com.hermes.mobile.data.FeedDecisionLogic.followsDue(decisions, nowForFollow)
    }
    val nightSummary = remember(xItems) { com.hermes.mobile.data.NightFeedScheduler.lastSummary(context) }
    val decideFeedItem: (FeedCardItem, com.hermes.mobile.data.FeedDecisionKind) -> Unit = { item, kind ->
        com.hermes.mobile.data.FeedDecisionStore.decide(item, kind)
        scope.launch {
            val keep = kind == com.hermes.mobile.data.FeedDecisionKind.USEFUL ||
                kind == com.hermes.mobile.data.FeedDecisionKind.FOLLOW ||
                kind == com.hermes.mobile.data.FeedDecisionKind.HERMES_DEV
            val wasSaved = item.saved
            if (keep && !wasSaved) repo.toggleSaved(item.id, true, profile)
            if (kind == com.hermes.mobile.data.FeedDecisionKind.NOT_USEFUL) repo.dismiss(item.id, profile)
            val label = when (kind) {
                com.hermes.mobile.data.FeedDecisionKind.USEFUL -> "Kitaplığa alındı"
                com.hermes.mobile.data.FeedDecisionKind.NOT_USEFUL -> "Arşive gitti"
                com.hermes.mobile.data.FeedDecisionKind.FOLLOW -> "Takibe alındı, 10 gün sonra hatırlatırım"
                com.hermes.mobile.data.FeedDecisionKind.HERMES_DEV -> "Hermes gelişim panosuna eklendi"
                com.hermes.mobile.data.FeedDecisionKind.LATER -> "Sona alındı"
            }
            snackbarHostState.currentSnackbarData?.dismiss()
            val res = snackbarHostState.showSnackbar(label, actionLabel = "Geri al", duration = SnackbarDuration.Short)
            if (res == SnackbarResult.ActionPerformed) {
                com.hermes.mobile.data.FeedDecisionStore.undo(item.id)
                if (kind == com.hermes.mobile.data.FeedDecisionKind.NOT_USEFUL) repo.restore(item.id, profile)
                if (keep && !wasSaved) repo.toggleSaved(item.id, false, profile)
            }
        }
    }

    // Sunucudan gelen gerçek cron oturumlarını Room'a köprüle
    LaunchedEffect(cronSessions) {
        if (cronSessions.isNotEmpty()) {
            repo.ingestCronSessions(cronSessions)
        }
    }

    // Sekme açıldığında ilk bağımsız HTTP akış yenilemesi
    LaunchedEffect(profile?.id, profile?.activeUrl) {
        refreshing = true
        repo.refreshFromServer(profile)
        xConfig = repo.loadXConfig()
        refreshing = false
    }

    // FTS4 çevrimdışı arama
    LaunchedEffect(searchQuery, searching) {
        searchResults = if (searching && searchQuery.trim().length >= 2) {
            repo.searchOffline(searchQuery)
        } else {
            emptyList()
        }
    }

    val displayedItems = when {
        searching && searchQuery.trim().length >= 2 -> searchResults
        activeFilter == FeedTabFilter.X -> xItems
        activeFilter == FeedTabFilter.CRON -> cronItems
        else -> savedItems
    }

    val xStatusBadge = remember(xConfig, xLoggedIn) {
        when {
            xLoggedIn && xConfig.processedHistoryIds.isNotEmpty() ->
                "X History · ${xConfig.processedHistoryIds.size}"
            xLoggedIn -> "X History ✓"
            xConfig.hasToken && xConfig.handles.isNotEmpty() -> "X API v2 · ${xConfig.handles.size} hesap"
            xConfig.rssBridgeBaseUrl.isNotBlank() && xConfig.handles.isNotEmpty() -> "RSS · ${xConfig.handles.size} hesap"
            xConfig.customFeedUrls.isNotEmpty() -> "Özel Akış · ${xConfig.customFeedUrls.size} URL"
            xConfig.handles.isNotEmpty() -> "${xConfig.handles.size} X hesabı"
            else -> "X Hesabı Bağla"
        }
    }

    Box(
        Modifier
            .fillMaxSize()
            .background(HermesColors.Background),
    ) {
        // Oturum açıksa tam ekran boyutunda arka plan WebView (dokunma almaz; opak Column üstünde)
        val signInActionLabel = S.t2("Giriş Yap", "Sign In")
        if (silentHistorySyncing) {
            XHistorySilentScanner(
                targetUrl = xConfig.effectiveHistoryUrl,
                repo = repo,
                profile = profile,
                modifier = Modifier.fillMaxSize(),
                onProgress = { historyProgress = it },
                onFinished = { outcome ->
                    silentHistorySyncing = false
                    historyProgress = null
                    xConfig = repo.loadXConfig()
                    xLoggedIn = XHistoryWebSession.hasActiveSession()
                    scope.launch {
                        if (outcome.loginRequired) {
                            val res = snackbarHostState.showSnackbar(
                                message = outcome.summary(),
                                actionLabel = signInActionLabel,
                                duration = SnackbarDuration.Long,
                            )
                            if (res == SnackbarResult.ActionPerformed) showXHistoryWeb = true
                        } else {
                            snackbarHostState.showSnackbar(outcome.summary(), duration = SnackbarDuration.Short)
                        }
                    }
                },
            )
        }

        Column(
            Modifier
                .fillMaxSize()
                .background(HermesColors.Background),
        ) {
            // ── Üst Başlık ──────────────────────────────────────────────
            Row(
                Modifier
                    .fillMaxWidth()
                    .padding(start = 16.dp, end = 6.dp, top = 8.dp, bottom = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f)) {
                    Text(
                        S.t2("Akış", "Feed"),
                        color = HermesColors.TextPrimary,
                        style = MaterialTheme.typography.headlineSmall,
                        fontWeight = FontWeight.SemiBold,
                    )
                    Text(
                        xConfig.lastSyncSummary.ifBlank {
                            S.t2(
                                "X takibi ve zamanlanmış cron özetleri · çevrimdışı önbellekli",
                                "X digest & scheduled cron runs · offline cached",
                            )
                        },
                        color = HermesColors.TextMuted,
                        style = MaterialTheme.typography.labelSmall,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                IconButton(onClick = { showQuickLinkDialog = true }) {
                    Icon(
                        Icons.Default.AddLink,
                        contentDescription = S.t2("X linki ekle", "Import X link"),
                        tint = HermesColors.Midground,
                    )
                }
                IconButton(onClick = { showXConnectDialog = true }) {
                    Icon(
                        Icons.Default.Link,
                        contentDescription = S.t2("X bağlantısı ayarları", "X connection settings"),
                        tint = if (xConfig.hasActiveSource) HermesColors.Online else HermesColors.TextSecondary,
                    )
                }
                IconButton(onClick = {
                    searching = !searching
                    if (!searching) searchQuery = ""
                }) {
                    Icon(
                        if (searching) Icons.Default.Close else Icons.Default.Search,
                        contentDescription = S.t2("Akışta ara", "Search feed"),
                        tint = HermesColors.TextSecondary,
                    )
                }
                IconButton(
                    enabled = !refreshing && !silentHistorySyncing,
                    onClick = {
                        if (activeFilter == FeedTabFilter.X && xLoggedIn) {
                            silentHistorySyncing = true
                        }
                        scope.launch {
                            refreshing = true
                            repo.ingestCronSessions(cronSessions)
                            val res = repo.refreshFromServer(profile)
                            xConfig = repo.loadXConfig()
                            xLoggedIn = XHistoryWebSession.hasActiveSession()
                            refreshing = false
                            if (!silentHistorySyncing && res.summary.isNotBlank()) {
                                snackbarHostState.showSnackbar(res.summary, duration = SnackbarDuration.Short)
                            }
                        }
                    },
                ) {
                    Icon(
                        Icons.Default.Refresh,
                        contentDescription = S.t2("Yenile", "Refresh"),
                        tint = HermesColors.TextSecondary,
                    )
                }
            }

            // ── Çevrimdışı FTS4 Arama Kutusu ────────────────────────────
            AnimatedVisibility(visible = searching) {
                OutlinedTextField(
                    value = searchQuery,
                    onValueChange = { searchQuery = it },
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 4.dp),
                    placeholder = {
                        Text(S.t2("Akışta ve zincirlerde anlık ara…", "Instant offline search…"))
                    },
                    leadingIcon = {
                        Icon(
                            Icons.Default.Search,
                            contentDescription = null,
                            tint = HermesColors.TextMuted,
                            modifier = Modifier.size(18.dp),
                        )
                    },
                    trailingIcon = if (searchQuery.isNotEmpty()) {
                        {
                            IconButton(onClick = { searchQuery = "" }) {
                                Icon(
                                    Icons.Default.Close,
                                    contentDescription = S.t2("Temizle", "Clear"),
                                    tint = HermesColors.TextSecondary,
                                    modifier = Modifier.size(18.dp),
                                )
                            }
                        }
                    } else null,
                    singleLine = true,
                    shape = MaterialTheme.shapes.large,
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedTextColor = HermesColors.TextPrimary,
                        unfocusedTextColor = HermesColors.TextPrimary,
                        focusedBorderColor = HermesColors.BorderStrong,
                        unfocusedBorderColor = HermesColors.Border,
                        cursorColor = HermesColors.Midground,
                    ),
                )
            }

            // ── Çalışma alanı seçici ─────────────────────────────────────
            FeedWorkspacePills(
                workspace = workspace,
                pendingCount = pendingCount,
                devCount = devBoard.values.sumOf { it.size },
                followCount = followRows.size,
                followDue = followDue,
                onSelect = { workspace = it },
            )

            when (workspace) {
                FeedWorkspace.Review -> FeedReviewDeck(
                    pending = pendingReview,
                    scanning = silentHistorySyncing,
                    nightSummary = xConfig.lastSyncSummary.ifBlank { nightSummary },
                    onDecide = decideFeedItem,
                    onOpenSource = { url -> openExternalLink(url) },
                    onScanNow = {
                        if (xLoggedIn) silentHistorySyncing = true else showXHistoryWeb = true
                    },
                    modifier = Modifier.weight(1f),
                )
                FeedWorkspace.Dev -> FeedDevBoard(
                    board = devBoard,
                    onAdvance = { com.hermes.mobile.data.FeedDecisionStore.advanceStage(it.id) },
                    onTry = { onTransferToChat(buildTryInHermesPrompt(it)) },
                    onRemove = { com.hermes.mobile.data.FeedDecisionStore.decide(it, com.hermes.mobile.data.FeedDecisionKind.USEFUL) },
                    onOpenSource = { url -> openExternalLink(url) },
                    modifier = Modifier.weight(1f),
                )
                FeedWorkspace.Follow -> FeedFollowList(
                    rows = followRows,
                    nowMs = nowForFollow,
                    onCheck = { onTransferToChat(buildFollowCheckPrompt(it)) },
                    onSnooze = { com.hermes.mobile.data.FeedDecisionStore.snoozeFollow(it.id) },
                    onRemove = { com.hermes.mobile.data.FeedDecisionStore.decide(it, com.hermes.mobile.data.FeedDecisionKind.USEFUL) },
                    onOpenSource = { url -> openExternalLink(url) },
                    modifier = Modifier.weight(1f),
                )
                FeedWorkspace.List -> Unit
            }

            if (workspace == FeedWorkspace.List) {
            // ── Alt Sekme Çipleri + Canlı X Bağlantı Rozeti ─────────────
            Row(
                Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState())
                    .padding(horizontal = 12.dp, vertical = 6.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                FeedSegmentPill(
                    label = S.t2("X Akışı", "X Feed") + if (xItems.isNotEmpty()) " ${xItems.size}" else "",
                    selected = activeFilter == FeedTabFilter.X,
                    onClick = { activeFilter = FeedTabFilter.X },
                )
                FeedSegmentPill(
                    label = S.t2("Cronlar", "Crons") + if (cronItems.isNotEmpty()) " ${cronItems.size}" else "",
                    selected = activeFilter == FeedTabFilter.CRON,
                    onClick = { activeFilter = FeedTabFilter.CRON },
                )
                FeedSegmentPill(
                    label = S.t2("Kitaplık", "Library") + if (savedItems.isNotEmpty()) " ${savedItems.size}" else "",
                    selected = activeFilter == FeedTabFilter.SAVED,
                    onClick = { activeFilter = FeedTabFilter.SAVED },
                )
                Surface(
                    onClick = { showXHistoryWeb = true },
                    shape = RoundedCornerShape(20.dp),
                    color = if (xLoggedIn || xConfig.hasActiveSource) HermesColors.Online.copy(alpha = 0.14f) else HermesColors.SurfaceDim,
                    border = androidx.compose.foundation.BorderStroke(
                        1.dp,
                        if (xLoggedIn || xConfig.hasActiveSource) HermesColors.Online.copy(alpha = 0.5f) else HermesColors.Border,
                    ),
                ) {
                    Row(
                        Modifier.padding(horizontal = 11.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Icon(
                            Icons.Default.Link,
                            contentDescription = null,
                            tint = if (xLoggedIn || xConfig.hasActiveSource) HermesColors.Online else HermesColors.Midground,
                            modifier = Modifier.size(14.dp),
                        )
                        Text(
                            text = xStatusBadge,
                            color = if (xLoggedIn || xConfig.hasActiveSource) HermesColors.Online else HermesColors.Midground,
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.SemiBold,
                        )
                    }
                }
            }

            // ── X History Canlı Tarama Şeridi ──────────────────────────
            if (activeFilter == FeedTabFilter.X && (silentHistorySyncing || (xLoggedIn && xItems.isNotEmpty()))) {
                Surface(
                    color = HermesColors.SurfaceCard,
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 4.dp)
                        .border(1.dp, HermesColors.Border, RoundedCornerShape(12.dp)),
                ) {
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp, vertical = 7.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        if (silentHistorySyncing) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(15.dp),
                                strokeWidth = 2.dp,
                                color = HermesColors.Midground,
                            )
                            Text(
                                text = historyProgress?.let {
                                    listOf(it.stage, it.detail).filter { s -> s.isNotBlank() }.joinToString(" · ")
                                } ?: S.t2("x.com/i/history taranıyor…", "Scanning x.com/i/history…"),
                                color = HermesColors.TextPrimary,
                                style = MaterialTheme.typography.labelSmall,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f),
                            )
                            TextButton(
                                onClick = {
                                    silentHistorySyncing = false
                                    historyProgress = null
                                },
                                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp),
                            ) {
                                Text(S.t2("Durdur", "Stop"), color = HermesColors.TextMuted, style = MaterialTheme.typography.labelSmall)
                            }
                        } else {
                            Icon(
                                Icons.Default.AutoAwesome,
                                contentDescription = null,
                                tint = HermesColors.Online,
                                modifier = Modifier.size(15.dp),
                            )
                            Text(
                                text = xConfig.effectiveHistoryUrl.removePrefix("https://") +
                                    " · ${xConfig.processedHistoryIds.size} " + S.t2("incelendi", "seen") +
                                    if (xConfig.removeFromXAfterImport) " · " + S.t2("X'ten kaldır açık", "auto-remove ON") else "",
                                color = HermesColors.TextSecondary,
                                style = MaterialTheme.typography.labelSmall,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f),
                            )
                            TextButton(
                                onClick = { silentHistorySyncing = true },
                                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp),
                            ) {
                                Text(S.t2("Tara", "Scan"), color = HermesColors.Midground, style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.SemiBold)
                            }
                            TextButton(
                                onClick = { showXHistoryWeb = true },
                                contentPadding = PaddingValues(horizontal = 6.dp, vertical = 0.dp),
                            ) {
                                Text(S.t2("Aç", "Open"), color = HermesColors.TextSecondary, style = MaterialTheme.typography.labelSmall)
                            }
                        }
                    }
                }
            }

            // ── Kart Listesi ────────────────────────────────────────────
            PullToRefreshBox(
                isRefreshing = refreshing || silentHistorySyncing,
                onRefresh = {
                    if (activeFilter == FeedTabFilter.X && xLoggedIn && !silentHistorySyncing) {
                        silentHistorySyncing = true
                    }
                    scope.launch {
                        refreshing = true
                        repo.ingestCronSessions(cronSessions)
                        repo.refreshFromServer(profile)
                        xConfig = repo.loadXConfig()
                        xLoggedIn = XHistoryWebSession.hasActiveSession()
                        refreshing = false
                    }
                },
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth(),
            ) {
                LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    if (displayedItems.isEmpty()) {
                        item(key = "feed-empty") {
                            if (activeFilter == FeedTabFilter.X && !(searching && searchQuery.trim().length >= 2)) {
                                XEmptyConnectCard(
                                    xLoggedIn = xLoggedIn,
                                    historyUrl = xConfig.effectiveHistoryUrl,
                                    seenCount = xConfig.processedHistoryIds.size,
                                    scanning = silentHistorySyncing,
                                    onOpenXHistory = { showXHistoryWeb = true },
                                    onScanHistoryNow = { silentHistorySyncing = true },
                                    onConnectSettings = { showXConnectDialog = true },
                                    onImportLink = { showQuickLinkDialog = true },
                                    onAskHermesDigest = {
                                        onTransferToChat(XFeedConnector.buildHermesXDigestPrompt(xConfig.handles))
                                    },
                                )
                            } else {
                                val msg = when {
                                    searching && searchQuery.trim().length >= 2 -> S.t2(
                                        "\"$searchQuery\" için kayıtlı akış sonucu bulunamadı.",
                                        "No cached feed items matching \"$searchQuery\".",
                                    )
                                    activeFilter == FeedTabFilter.CRON -> S.t2(
                                        "Henüz tamamlanmış cron çalışması yok. Zamanlanmış görevler burada özetlenir.",
                                        "No cron summaries yet. Scheduled jobs will appear here.",
                                    )
                                    else -> S.t2(
                                        "Henüz kaydedilen akış öğesi yok. Beğendiğin kartları yer imiyle buraya sabitleyebilirsin.",
                                        "No saved items yet. Bookmark any card to keep it here.",
                                    )
                                }
                                EmptyState(
                                    icon = EmptyStateIcons.NoSessions,
                                    message = msg,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(24.dp),
                                    actionLabel = S.t2("Yenile", "Refresh"),
                                    onAction = {
                                        scope.launch {
                                            refreshing = true
                                            repo.ingestCronSessions(cronSessions)
                                            repo.refreshFromServer(profile)
                                            refreshing = false
                                        }
                                    },
                                )
                            }
                        }
                    } else {
                        items(displayedItems, key = { it.id }) { item ->
                            val hiddenMsg = S.t2("Gönderi akıştan gizlendi", "Item hidden from feed")
                            val undoLabel = S.t2("Geri Al", "Undo")
                            FeedItemCard(
                                item = item,
                                authToken = profile?.token,
                                analyzing = analyzingItemId == item.id,
                                onAnalyze = if (item.source == "x" && item.aiTriage == null) {
                                    {
                                        if (analyzingItemId == null) {
                                            analyzingItemId = item.id
                                            scope.launch {
                                                val res = repo.analyzeExistingCard(item, profile)
                                                analyzingItemId = null
                                                val msg = if (res.isSuccess) {
                                                    "AI incelemesi tamamlandı ✓"
                                                } else {
                                                    res.exceptionOrNull()?.message ?: "İnceleme başarısız"
                                                }
                                                snackbarHostState.showSnackbar(msg, duration = SnackbarDuration.Short)
                                            }
                                        }
                                    }
                                } else null,
                                onToggleSave = {
                                    scope.launch { repo.toggleSaved(item.id, !item.saved, profile) }
                                },
                                onDismiss = {
                                    scope.launch {
                                        repo.dismiss(item.id, profile)
                                        val res = snackbarHostState.showSnackbar(
                                            message = hiddenMsg,
                                            actionLabel = undoLabel,
                                            duration = SnackbarDuration.Short,
                                        )
                                        if (res == SnackbarResult.ActionPerformed) {
                                            repo.restore(item.id, profile)
                                        }
                                    }
                                },
                                onTransfer = {
                                    if (item.source == "cron" && !item.sessionId.isNullOrBlank()) {
                                        onOpenCronSession(
                                            item.sessionId,
                                            item.title.ifBlank { "Cron" },
                                        )
                                    } else {
                                        onTransferToChat(buildFeedTransferPrompt(item))
                                    }
                                },
                                onOpenSource = if (item.sourceUrl.isNotBlank()) {
                                    { openExternalLink(item.sourceUrl) }
                                } else null,
                                onImageClick = { url -> lightboxUrl = url },
                            )
                        }
                    }
                }
            }
            }
        }

        SnackbarHost(
            hostState = snackbarHostState,
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .padding(12.dp),
        )

        // ── Canlı X Hesabı / History WebView Penceresi (Scaffold içi güvenli katman) ──
        if (showXHistoryWeb) {
            XHistoryWebDialog(
                initialConfig = xConfig,
                repo = repo,
                profile = profile,
                onConfigUpdated = { updated ->
                    xConfig = updated
                    xLoggedIn = XHistoryWebSession.hasActiveSession()
                },
                onCompleted = { outcome ->
                    showXHistoryWeb = false
                    activeFilter = FeedTabFilter.X
                    xConfig = repo.loadXConfig()
                    xLoggedIn = XHistoryWebSession.hasActiveSession()
                    scope.launch {
                        snackbarHostState.showSnackbar(outcome.summary(), duration = SnackbarDuration.Long)
                    }
                },
                onDismiss = {
                    showXHistoryWeb = false
                    xConfig = repo.loadXConfig()
                    xLoggedIn = XHistoryWebSession.hasActiveSession()
                },
            )
        }
    }

    // ── Tek Tık X Linki Ekleme Diyaloğu (api.fxtwitter.com, sıfır anahtar) ──
    if (showQuickLinkDialog) {
        val clipPrefill = remember {
            val clipText = clipboard.getText()?.text.orEmpty()
            if (XFeedConnector.extractXStatusRef(clipText) != null) clipText else ""
        }
        QuickXLinkImportDialog(
            initialUrl = clipPrefill,
            onDismiss = { showQuickLinkDialog = false },
            onImport = { rawUrl, onDone ->
                scope.launch {
                    val res = repo.importXLink(rawUrl)
                    if (res.isSuccess) {
                        activeFilter = FeedTabFilter.X
                        showQuickLinkDialog = false
                        onDone(null)
                        snackbarHostState.showSnackbar("X gönderisi akışa eklendi ✓", duration = SnackbarDuration.Short)
                    } else {
                        onDone(res.exceptionOrNull()?.message ?: "Gönderi alınamadı")
                    }
                }
            },
        )
    }

    // ── Çok Yöntemli X Bağlantı Merkezi ─────────────────────────────────────
    if (showXConnectDialog) {
        XConnectionSettingsDialog(
            initialConfig = xConfig,
            xLoggedIn = xLoggedIn,
            onDismiss = { showXConnectDialog = false },
            onOpenXHistory = { updatedCfg ->
                repo.saveXConfig(updatedCfg)
                xConfig = repo.loadXConfig()
                showXConnectDialog = false
                showXHistoryWeb = true
            },
            onResetSeenIds = {
                repo.resetProcessedHistoryIds()
                xConfig = repo.loadXConfig()
                scope.launch {
                    snackbarHostState.showSnackbar("İncelenen X kayıt defteri sıfırlandı", duration = SnackbarDuration.Short)
                }
            },
            onSaveAndSync = { updatedCfg, onStatus ->
                repo.saveXConfig(updatedCfg)
                xConfig = repo.loadXConfig()
                scope.launch {
                    val res = repo.refreshFromServer(profile)
                    xConfig = repo.loadXConfig()
                    val msg = when {
                        res.fetchedItems > 0 -> "✓ Bağlandı · ${res.fetchedItems} gönderi çekildi"
                        res.error != null -> "⚠ ${res.error}"
                        res.summary.isNotBlank() -> res.summary
                        else -> "Ayarlar şifreli kaydedildi ✓"
                    }
                    onStatus(msg)
                }
            },
            onAskHermesDigest = { handles ->
                showXConnectDialog = false
                onTransferToChat(XFeedConnector.buildHermesXDigestPrompt(handles))
            },
        )
    }

    lightboxUrl?.let { url ->
        FeedImageLightbox(
            url = url,
            authToken = profile?.token,
            onDismiss = { lightboxUrl = null },
        )
    }
}

@Composable
private fun XEmptyConnectCard(
    xLoggedIn: Boolean,
    historyUrl: String,
    seenCount: Int,
    scanning: Boolean,
    onOpenXHistory: () -> Unit,
    onScanHistoryNow: () -> Unit,
    onConnectSettings: () -> Unit,
    onImportLink: () -> Unit,
    onAskHermesDigest: () -> Unit,
) {
    Column(
        Modifier
            .fillMaxWidth()
            .padding(vertical = 12.dp)
            .clip(MaterialTheme.shapes.large)
            .background(HermesColors.SurfaceCard)
            .border(1.dp, HermesColors.Border, MaterialTheme.shapes.large)
            .padding(18.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Text(
            text = if (xLoggedIn) S.t2("X History Bağlı ✓", "X History Connected ✓")
            else S.t2("X Hesabını Bağla (x.com/i/history)", "Connect X Account (x.com/i/history)"),
            color = HermesColors.TextPrimary,
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.SemiBold,
        )
        Text(
            text = if (xLoggedIn) {
                S.t2(
                    "${historyUrl.removePrefix("https://")} hesabın bağlı ($seenCount kayıt daha önce incelendi). Şimdi tara diyerek yeni işaretlenenleri inceleyip X akışı kartı olarak getirebilirsin.",
                    "${historyUrl.removePrefix("https://")} is connected ($seenCount already seen). Tap Scan Now to analyze new items into your feed.",
                )
            } else {
                S.t2(
                    "X hesabına uygulama içinde 1 kez giriş yap. Hermes senin x.com/i/history (veya yer işaretleri) kayıtlarını yapay zekâyla inceleyip X akışı olarak sunar; incelenenleri tekrar taramaz ve istersen X'ten de kaldırır.",
                    "Sign in to X once inside the app. Hermes scans your x.com/i/history, analyzes new posts into native X cards, skips already-seen items, and optionally removes them from X.",
                )
            },
            color = HermesColors.TextSecondary,
            style = MaterialTheme.typography.bodySmall,
        )

        // Birincil CTA: X Hesabına Giriş Yap / Şimdi Tara
        Surface(
            onClick = if (xLoggedIn) onScanHistoryNow else onOpenXHistory,
            enabled = !scanning,
            shape = RoundedCornerShape(12.dp),
            color = HermesColors.Midground,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Row(
                Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
                horizontalArrangement = Arrangement.Center,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (scanning) {
                    CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp, color = HermesColors.OnAccent)
                } else {
                    Icon(Icons.Default.AutoAwesome, null, tint = HermesColors.OnAccent, modifier = Modifier.size(17.dp))
                }
                Spacer(Modifier.width(7.dp))
                Text(
                    text = when {
                        scanning -> S.t2("x.com/i/history taranıyor…", "Scanning x.com/i/history…")
                        xLoggedIn -> S.t2("x.com/i/history Şimdi Tara", "Scan x.com/i/history Now")
                        else -> S.t2("X Hesabına Giriş Yap (x.com/i/history)", "Sign in to X (x.com/i/history)")
                    },
                    color = HermesColors.OnAccent,
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.SemiBold,
                )
            }
        }

        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Surface(
                onClick = if (xLoggedIn) onOpenXHistory else onConnectSettings,
                shape = RoundedCornerShape(12.dp),
                color = HermesColors.SurfaceDim,
                modifier = Modifier
                    .weight(1f)
                    .border(1.dp, HermesColors.Border, RoundedCornerShape(12.dp)),
            ) {
                Row(
                    Modifier.padding(horizontal = 10.dp, vertical = 10.dp),
                    horizontalArrangement = Arrangement.Center,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(Icons.Default.Link, null, tint = HermesColors.Midground, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(5.dp))
                    Text(
                        if (xLoggedIn) S.t2("X Sayfasını Aç", "Open X Page") else S.t2("Gelişmiş Ayar", "Advanced"),
                        color = HermesColors.TextPrimary,
                        style = MaterialTheme.typography.labelMedium,
                    )
                }
            }
            Surface(
                onClick = onImportLink,
                shape = RoundedCornerShape(12.dp),
                color = HermesColors.SurfaceDim,
                modifier = Modifier
                    .weight(1f)
                    .border(1.dp, HermesColors.Border, RoundedCornerShape(12.dp)),
            ) {
                Row(
                    Modifier.padding(horizontal = 10.dp, vertical = 10.dp),
                    horizontalArrangement = Arrangement.Center,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(Icons.Default.AddLink, null, tint = HermesColors.Midground, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(5.dp))
                    Text(
                        S.t2("Link Ekle", "Add Link"),
                        color = HermesColors.TextPrimary,
                        style = MaterialTheme.typography.labelMedium,
                    )
                }
            }
        }
        Surface(
            onClick = onAskHermesDigest,
            shape = RoundedCornerShape(12.dp),
            color = HermesColors.SurfaceDim,
            modifier = Modifier
                .fillMaxWidth()
                .border(1.dp, HermesColors.Border, RoundedCornerShape(12.dp)),
        ) {
            Row(
                Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                horizontalArrangement = Arrangement.Center,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(Icons.Default.AutoAwesome, null, tint = HermesColors.Online, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(6.dp))
                Text(
                    S.t2("Hermes'e X Özeti Çektir", "Ask Hermes for X Digest"),
                    color = HermesColors.TextPrimary,
                    style = MaterialTheme.typography.labelMedium,
                )
            }
        }
    }
}

@Composable
private fun QuickXLinkImportDialog(
    initialUrl: String,
    onDismiss: () -> Unit,
    onImport: (url: String, onDone: (error: String?) -> Unit) -> Unit,
) {
    var url by remember(initialUrl) { mutableStateOf(initialUrl) }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }

    AlertDialog(
        onDismissRequest = { if (!busy) onDismiss() },
        containerColor = HermesColors.Surface,
        title = { Text(S.t2("X Gönderisi Ekle", "Import X Post"), color = HermesColors.TextPrimary) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    S.t2(
                        "Herhangi bir x.com/.../status/... linkini yapıştır; fotoğraf, video önizleme ve alıntısıyla anahtarsız olarak akışa eklenir.",
                        "Paste any x.com/.../status/... link to fetch full text, media and quote into your feed without an API key.",
                    ),
                    color = HermesColors.TextSecondary,
                    style = MaterialTheme.typography.bodySmall,
                )
                OutlinedTextField(
                    value = url,
                    onValueChange = { url = it; error = null },
                    label = { Text("https://x.com/kullanici/status/...") },
                    singleLine = true,
                    enabled = !busy,
                    modifier = Modifier.fillMaxWidth(),
                )
                if (!error.isNullOrBlank()) {
                    Text(error!!, color = HermesColors.Danger, style = MaterialTheme.typography.labelSmall)
                }
            }
        },
        confirmButton = {
            TextButton(
                enabled = !busy && url.isNotBlank(),
                onClick = {
                    busy = true
                    error = null
                    onImport(url) { err ->
                        busy = false
                        error = err
                    }
                },
            ) {
                if (busy) {
                    CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                } else {
                    Text(S.t2("Akışa Ekle", "Import"), color = HermesColors.Midground)
                }
            }
        },
        dismissButton = {
            TextButton(enabled = !busy, onClick = onDismiss) {
                Text(S.t2("Kapat", "Close"), color = HermesColors.TextSecondary)
            }
        },
    )
}

@Composable
private fun XConnectionSettingsDialog(
    initialConfig: XFeedConnectionConfig,
    xLoggedIn: Boolean,
    onDismiss: () -> Unit,
    onOpenXHistory: (XFeedConnectionConfig) -> Unit,
    onResetSeenIds: () -> Unit,
    onSaveAndSync: (XFeedConnectionConfig, onStatus: (String) -> Unit) -> Unit,
    onAskHermesDigest: (List<String>) -> Unit,
) {
    var mode by remember(initialConfig) { mutableStateOf(initialConfig.mode) }
    var historyUrl by remember(initialConfig) { mutableStateOf(initialConfig.effectiveHistoryUrl) }
    var autoAnalyze by remember(initialConfig) { mutableStateOf(initialConfig.autoAnalyzeHistory) }
    var removeAfterImport by remember(initialConfig) { mutableStateOf(initialConfig.removeFromXAfterImport) }
    var handles by remember(initialConfig) { mutableStateOf(initialConfig.handles) }
    var handleInput by remember { mutableStateOf("") }
    var rssBase by remember(initialConfig) { mutableStateOf(initialConfig.rssBridgeBaseUrl) }
    var customUrlText by remember(initialConfig) { mutableStateOf(initialConfig.customFeedUrls.joinToString("\n")) }
    var bearerToken by remember(initialConfig) { mutableStateOf(initialConfig.xApiBearerToken) }
    var testing by remember { mutableStateOf(false) }
    var statusText by remember { mutableStateOf(initialConfig.lastSyncSummary) }

    val quickSuggestions = listOf("OpenAI", "GoogleDeepMind", "karpathy", "AnthropicAI")

    AlertDialog(
        onDismissRequest = { if (!testing) onDismiss() },
        containerColor = HermesColors.Surface,
        title = {
            Text(S.t2("X Bağlantı Merkezi", "X Connection Hub"), color = HermesColors.TextPrimary)
        },
        text = {
            Column(
                Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                // ── Önerilen Yöntem: Doğrudan X Hesabı (x.com/i/history) ──
                Surface(
                    color = if (xLoggedIn) HermesColors.Online.copy(alpha = 0.10f) else HermesColors.SurfaceDim,
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .border(
                            1.dp,
                            if (xLoggedIn) HermesColors.Online.copy(alpha = 0.45f) else HermesColors.Border,
                            RoundedCornerShape(12.dp),
                        ),
                ) {
                    Column(
                        Modifier.padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Text(
                            text = if (xLoggedIn) S.t2("✓ X Hesabın Bağlı (x.com/i/history)", "✓ X Account Connected")
                            else S.t2("Önerilen: X Hesabınla Giriş Yap", "Recommended: Sign in to X"),
                            color = if (xLoggedIn) HermesColors.Online else HermesColors.TextPrimary,
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.SemiBold,
                        )
                        Text(
                            text = S.t2(
                                "API anahtarı veya dış köprü olmadan doğrudan kendi x.com/i/history kayıtlarını inceler, akış kartına çevirir ve incelenenleri tekrar işleme almaz.",
                                "Scans your own x.com/i/history without paid API keys, runs AI triage into cards, and skips processed items.",
                            ),
                            color = HermesColors.TextSecondary,
                            style = MaterialTheme.typography.bodySmall,
                        )
                        OutlinedTextField(
                            value = historyUrl,
                            onValueChange = { historyUrl = it },
                            label = { Text(S.t2("Takip Edilen X Sayfası", "Tracked X Page")) },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth(),
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            listOf(
                                "x.com/i/history" to XHistoryEngine.DEFAULT_HISTORY_URL,
                                "x.com/i/bookmarks" to XHistoryEngine.BOOKMARKS_URL,
                            ).forEach { (lbl, u) ->
                                Surface(
                                    onClick = { historyUrl = u },
                                    shape = RoundedCornerShape(12.dp),
                                    color = if (historyUrl == u) HermesColors.Midground else HermesColors.Surface,
                                ) {
                                    Text(
                                        lbl,
                                        color = if (historyUrl == u) HermesColors.OnAccent else HermesColors.TextSecondary,
                                        style = MaterialTheme.typography.labelSmall,
                                        modifier = Modifier.padding(horizontal = 9.dp, vertical = 4.dp),
                                    )
                                }
                            }
                        }
                        Row(
                            Modifier.horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            Surface(
                                onClick = { autoAnalyze = !autoAnalyze },
                                shape = RoundedCornerShape(12.dp),
                                color = if (autoAnalyze) HermesColors.Online.copy(alpha = 0.16f) else HermesColors.Surface,
                            ) {
                                Text(
                                    S.t2("AI İncele", "AI Triage") + if (autoAnalyze) " ✓" else "",
                                    color = if (autoAnalyze) HermesColors.Online else HermesColors.TextMuted,
                                    style = MaterialTheme.typography.labelSmall,
                                    modifier = Modifier.padding(horizontal = 9.dp, vertical = 5.dp),
                                )
                            }
                            Surface(
                                onClick = { removeAfterImport = !removeAfterImport },
                                shape = RoundedCornerShape(12.dp),
                                color = if (removeAfterImport) HermesColors.Midground.copy(alpha = 0.16f) else HermesColors.Surface,
                            ) {
                                Text(
                                    S.t2("Aktarınca X'ten Kaldır", "Remove from X") + if (removeAfterImport) " ✓" else "",
                                    color = if (removeAfterImport) HermesColors.Midground else HermesColors.TextMuted,
                                    style = MaterialTheme.typography.labelSmall,
                                    modifier = Modifier.padding(horizontal = 9.dp, vertical = 5.dp),
                                )
                            }
                        }
                        Row(
                            Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Surface(
                                onClick = {
                                    onOpenXHistory(
                                        initialConfig.copy(
                                            mode = mode,
                                            historyUrl = historyUrl.trim().ifBlank { XHistoryEngine.DEFAULT_HISTORY_URL },
                                            autoAnalyzeHistory = autoAnalyze,
                                            removeFromXAfterImport = removeAfterImport,
                                        )
                                    )
                                },
                                shape = RoundedCornerShape(10.dp),
                                color = HermesColors.Midground,
                            ) {
                                Text(
                                    text = if (xLoggedIn) S.t2("X History Aç & Tara", "Open & Scan X History")
                                    else S.t2("X Hesabına Giriş Yap", "Sign in to X"),
                                    color = HermesColors.OnAccent,
                                    style = MaterialTheme.typography.labelMedium,
                                    fontWeight = FontWeight.SemiBold,
                                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                                )
                            }
                            if (initialConfig.processedHistoryIds.isNotEmpty()) {
                                TextButton(onClick = onResetSeenIds) {
                                    Text(
                                        S.t2("Sıfırla (${initialConfig.processedHistoryIds.size})", "Reset (${initialConfig.processedHistoryIds.size})"),
                                        color = HermesColors.TextMuted,
                                        style = MaterialTheme.typography.labelSmall,
                                    )
                                }
                            }
                        }
                    }
                }

                // Bağlantı modu çipleri
                Text(
                    S.t2("Bağlantı Yöntemi", "Connection Method"),
                    color = HermesColors.TextMuted,
                    style = MaterialTheme.typography.labelSmall,
                )
                Row(
                    Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    val modes = listOf(
                        XConnectionMode.AUTO to S.t2("Otomatik", "Auto"),
                        XConnectionMode.X_HISTORY to "X History",
                        XConnectionMode.RSS_BRIDGE to "RSS / RSSHub",
                        XConnectionMode.X_API_V2 to "X API v2",
                        XConnectionMode.MAC_BRIDGE to S.t2("Mac Köprüsü", "Mac Bridge"),
                        XConnectionMode.LINK_ONLY to S.t2("Sadece Link", "Link Only"),
                    )
                    modes.forEach { (m, lbl) ->
                        val sel = mode == m
                        Surface(
                            onClick = { mode = m },
                            shape = RoundedCornerShape(14.dp),
                            color = if (sel) HermesColors.Midground else HermesColors.SurfaceDim,
                        ) {
                            Text(
                                lbl,
                                color = if (sel) HermesColors.OnAccent else HermesColors.TextSecondary,
                                style = MaterialTheme.typography.labelSmall,
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                            )
                        }
                    }
                }

                // Takip edilen @handle hesapları
                Text(
                    S.t2("Takip Edilen X Hesapları (@kullanıcı)", "Followed X Handles"),
                    color = HermesColors.TextMuted,
                    style = MaterialTheme.typography.labelSmall,
                )
                Row(
                    Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    OutlinedTextField(
                        value = handleInput,
                        onValueChange = { handleInput = it },
                        placeholder = { Text("@karpathy") },
                        singleLine = true,
                        modifier = Modifier.weight(1f),
                    )
                    TextButton(
                        onClick = {
                            XFeedConnector.normalizeXHandle(handleInput)?.let { norm ->
                                if (norm !in handles) handles = handles + norm
                                handleInput = ""
                            }
                        },
                    ) {
                        Text(S.t2("Ekle", "Add"), color = HermesColors.Midground)
                    }
                }
                if (handles.isNotEmpty()) {
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        handles.forEach { h ->
                            Surface(
                                onClick = { handles = handles - h },
                                shape = RoundedCornerShape(14.dp),
                                color = HermesColors.Midground.copy(alpha = 0.16f),
                            ) {
                                Text(
                                    "@$h  ✕",
                                    color = HermesColors.TextPrimary,
                                    style = MaterialTheme.typography.labelSmall,
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                                )
                            }
                        }
                    }
                } else {
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        quickSuggestions.forEach { sug ->
                            Surface(
                                onClick = { if (sug !in handles) handles = handles + sug },
                                shape = RoundedCornerShape(14.dp),
                                color = HermesColors.SurfaceDim,
                            ) {
                                Text(
                                    "+ @$sug",
                                    color = HermesColors.TextSecondary,
                                    style = MaterialTheme.typography.labelSmall,
                                    modifier = Modifier.padding(horizontal = 9.dp, vertical = 5.dp),
                                )
                            }
                        }
                    }
                }

                // RSS / RSSHub / Nitter köprü adresi
                OutlinedTextField(
                    value = rssBase,
                    onValueChange = { rssBase = it },
                    label = { Text(S.t2("RSS / RSSHub / Nitter Köprü URL", "RSS / RSSHub / Nitter Bridge URL")) },
                    placeholder = { Text("https://rsshub.app veya https://xcancel.com") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf(
                        "RSSHub" to "https://rsshub.app",
                        "XCancel" to "https://xcancel.com",
                    ).forEach { (lbl, preset) ->
                        Surface(
                            onClick = { rssBase = preset },
                            shape = RoundedCornerShape(12.dp),
                            color = HermesColors.SurfaceDim,
                        ) {
                            Text(
                                lbl,
                                color = HermesColors.Midground,
                                style = MaterialTheme.typography.labelSmall,
                                modifier = Modifier.padding(horizontal = 9.dp, vertical = 4.dp),
                            )
                        }
                    }
                }

                // Özel JSON veya RSS/Atom Akış URL'leri
                OutlinedTextField(
                    value = customUrlText,
                    onValueChange = { customUrlText = it },
                    label = { Text(S.t2("Özel Akış URL (JSON / RSS, satır başına 1)", "Custom Feed URLs (JSON/RSS)")) },
                    maxLines = 2,
                    modifier = Modifier.fillMaxWidth(),
                )

                // X API v2 Bearer Token (Tink AEAD şifreli)
                OutlinedTextField(
                    value = bearerToken,
                    onValueChange = { bearerToken = it },
                    label = { Text(S.t2("X API v2 Bearer Token (opsiyonel)", "X API v2 Bearer Token (optional)")) },
                    visualTransformation = PasswordVisualTransformation(),
                    leadingIcon = {
                        Icon(Icons.Default.Lock, null, tint = HermesColors.Online, modifier = Modifier.size(16.dp))
                    },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                Text(
                    S.t2(
                        "Anahtarlar Google Tink AES256-GCM + Android Keystore ile şifrelenir.",
                        "Tokens are encrypted with Google Tink AES256-GCM + Android Keystore.",
                    ),
                    color = HermesColors.TextFaint,
                    style = MaterialTheme.typography.labelSmall,
                )

                if (statusText.isNotBlank()) {
                    Surface(
                        color = HermesColors.SurfaceDim,
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text(
                            statusText,
                            color = HermesColors.TextPrimary,
                            style = MaterialTheme.typography.bodySmall,
                            modifier = Modifier.padding(10.dp),
                        )
                    }
                }

                TextButton(
                    onClick = { onAskHermesDigest(handles) },
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Icon(Icons.Default.AutoAwesome, null, tint = HermesColors.Online, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(6.dp))
                    Text(
                        S.t2("Hermes Mac'e Bu Hesaplardan X Özeti Çektir", "Ask Hermes Mac for Digest"),
                        color = HermesColors.Online,
                    )
                }
            }
        },
        confirmButton = {
            TextButton(
                enabled = !testing,
                onClick = {
                    testing = true
                    statusText = "Bağlantı test ediliyor…"
                    val customUrls = customUrlText.lines().map { it.trim() }.filter { it.startsWith("http") }
                    val next = initialConfig.copy(
                        mode = mode,
                        historyUrl = historyUrl.trim().ifBlank { XHistoryEngine.DEFAULT_HISTORY_URL },
                        autoAnalyzeHistory = autoAnalyze,
                        removeFromXAfterImport = removeAfterImport,
                        handles = handles,
                        rssBridgeBaseUrl = rssBase.trim(),
                        customFeedUrls = customUrls,
                        xApiBearerToken = bearerToken.trim(),
                    )
                    onSaveAndSync(next) { msg ->
                        testing = false
                        statusText = msg
                    }
                },
            ) {
                if (testing) {
                    CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                } else {
                    Text(S.t2("Kaydet ve Test Et", "Save & Test"), color = HermesColors.Midground)
                }
            }
        },
        dismissButton = {
            TextButton(enabled = !testing, onClick = onDismiss) {
                Text(S.t2("Kapat", "Close"), color = HermesColors.TextSecondary)
            }
        },
    )
}

@Composable
internal fun FeedSegmentPill(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
) {
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(20.dp),
        color = if (selected) HermesColors.Midground else HermesColors.SurfaceCard,
        border = androidx.compose.foundation.BorderStroke(
            1.dp,
            if (selected) HermesColors.Midground else HermesColors.Border,
        ),
    ) {
        Text(
            text = label,
            color = if (selected) HermesColors.OnAccent else HermesColors.TextSecondary,
            style = MaterialTheme.typography.labelMedium,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 7.dp),
        )
    }
}

@Composable
private fun FeedItemCard(
    item: FeedCardItem,
    authToken: String?,
    analyzing: Boolean = false,
    onAnalyze: (() -> Unit)? = null,
    onToggleSave: () -> Unit,
    onDismiss: () -> Unit,
    onTransfer: () -> Unit,
    onOpenSource: (() -> Unit)?,
    onImageClick: (String) -> Unit,
) {
    var threadExpanded by remember(item.id) { mutableStateOf(false) }
    val initial = (item.author.firstOrNull() ?: item.title.firstOrNull() ?: 'H').uppercaseChar().toString()
    val epochSeconds = (item.publishedAtMs / 1000.0).takeIf { it > 0.0 }

    Column(
        Modifier
            .fillMaxWidth()
            .clip(MaterialTheme.shapes.large)
            .background(HermesColors.SurfaceCard)
            .border(1.dp, HermesColors.Border, MaterialTheme.shapes.large)
            .padding(14.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(
                Modifier
                    .size(34.dp)
                    .clip(CircleShape)
                    .background(
                        if (item.source == "cron") HermesColors.Online.copy(alpha = 0.18f)
                        else HermesColors.Midground.copy(alpha = 0.18f),
                    ),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = initial,
                    color = if (item.source == "cron") HermesColors.Online else HermesColors.Midground,
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.Bold,
                )
            }
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        text = item.author.ifBlank { if (item.source == "cron") "Hermes Cron" else "X Akışı" },
                        color = HermesColors.TextPrimary,
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    if (item.handle.isNotBlank()) {
                        Text(
                            text = item.handle,
                            color = HermesColors.TextFaint,
                            style = MaterialTheme.typography.labelSmall,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
                Text(
                    text = listOfNotNull(
                        when {
                            item.source == "cron" -> "CRON"
                            item.pageKey == "x-history" -> "X HISTORY"
                            else -> "X"
                        },
                        formatRelative(epochSeconds).takeIf { it.isNotBlank() },
                    ).joinToString(" · "),
                    color = HermesColors.TextFaint,
                    style = MaterialTheme.typography.labelSmall,
                )
            }
            item.aiTriage?.let { triage ->
                val (badgeLabel, badgeColor) = when (triage.verdict) {
                    "EVET" -> "✓ EVET" to HermesColors.Online
                    "HAYIR" -> "× HAYIR" to HermesColors.TextMuted
                    else -> "~ KISMEN" to HermesColors.Busy
                }
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = badgeColor.copy(alpha = 0.16f),
                    modifier = Modifier.border(1.dp, badgeColor.copy(alpha = 0.45f), RoundedCornerShape(10.dp)),
                ) {
                    Text(
                        text = badgeLabel,
                        color = badgeColor,
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                    )
                }
            }
        }

        // ── Hermes AI İnceleme Kutusu (X History Triyaj) ────────────────
        item.aiTriage?.let { triage ->
            Spacer(Modifier.height(8.dp))
            Column(
                Modifier
                    .fillMaxWidth()
                    .clip(MaterialTheme.shapes.medium)
                    .background(HermesColors.SurfaceDim)
                    .border(1.dp, HermesColors.Border, MaterialTheme.shapes.medium)
                    .padding(10.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                if (triage.whatItDoes.isNotBlank()) {
                    Text(
                        text = triage.whatItDoes,
                        color = HermesColors.TextPrimary,
                        style = MaterialTheme.typography.bodySmall,
                        fontWeight = FontWeight.SemiBold,
                    )
                }
                if (triage.comment.isNotBlank()) {
                    Text(
                        text = triage.comment,
                        color = HermesColors.TextSecondary,
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
                if (triage.action.isNotBlank()) {
                    Text(
                        text = S.t2("Aksiyon: ", "Action: ") + triage.action,
                        color = HermesColors.Midground,
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.Medium,
                    )
                }
            }
        }

        if (item.title.isNotBlank() && item.title != item.aiTriage?.whatItDoes) {
            Spacer(Modifier.height(8.dp))
            Text(
                text = item.title,
                color = HermesColors.TextPrimary,
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
            )
        }

        if (item.summary.isNotBlank() && item.summary != item.title) {
            Spacer(Modifier.height(4.dp))
            Text(
                text = item.summary,
                color = HermesColors.TextSecondary,
                style = MaterialTheme.typography.bodyMedium,
            )
        }

        if (item.threadText.isNotBlank()) {
            Spacer(Modifier.height(6.dp))
            AnimatedVisibility(visible = threadExpanded) {
                Surface(
                    color = HermesColors.SurfaceDim,
                    shape = MaterialTheme.shapes.medium,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(bottom = 4.dp),
                ) {
                    Text(
                        text = item.threadText,
                        color = HermesColors.TextSecondary,
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.padding(10.dp),
                    )
                }
            }
            Text(
                text = if (threadExpanded) S.t2("Detayı gizle ▲", "Hide details ▲")
                else S.t2("Zincir / Alıntıyı oku ▼", "Read thread / quote ▼"),
                color = HermesColors.Midground,
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.Medium,
                modifier = Modifier
                    .clip(RoundedCornerShape(6.dp))
                    .clickable { threadExpanded = !threadExpanded }
                    .padding(vertical = 2.dp),
            )
        }

        if (item.imageUrls.isNotEmpty()) {
            Spacer(Modifier.height(10.dp))
            val primaryUrl = item.imageUrls.first()
            Box(
                Modifier
                    .fillMaxWidth()
                    .aspectRatio(16f / 9f)
                    .clip(MaterialTheme.shapes.medium)
                    .border(1.dp, HermesColors.Border, MaterialTheme.shapes.medium)
                    .clickable { onImageClick(primaryUrl) },
            ) {
                HermesAsyncImage(
                    url = primaryUrl,
                    contentDescription = item.title.ifBlank { item.author },
                    modifier = Modifier.fillMaxSize(),
                    contentScale = ContentScale.Crop,
                    authToken = authToken,
                )
                if (item.mediaType == "video" || item.mediaType == "gif") {
                    Row(
                        Modifier
                            .align(Alignment.BottomStart)
                            .padding(8.dp)
                            .clip(RoundedCornerShape(8.dp))
                            .background(Color.Black.copy(alpha = 0.72f))
                            .padding(horizontal = 8.dp, vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Icon(
                            if (item.mediaType == "video") Icons.Default.PlayCircleOutline else Icons.Default.GifBox,
                            contentDescription = null,
                            tint = Color.White,
                            modifier = Modifier.size(16.dp),
                        )
                        Text(
                            text = item.mediaType.uppercase(),
                            color = Color.White,
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.Bold,
                        )
                    }
                }
                if (item.imageUrls.size > 1) {
                    Text(
                        text = "+${item.imageUrls.size - 1}",
                        color = Color.White,
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier
                            .align(Alignment.BottomEnd)
                            .padding(8.dp)
                            .clip(RoundedCornerShape(8.dp))
                            .background(Color.Black.copy(alpha = 0.72f))
                            .padding(horizontal = 8.dp, vertical = 3.dp),
                    )
                }
            }
        }

        Spacer(Modifier.height(8.dp))

        Row(
            Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = onToggleSave) {
                    Icon(
                        if (item.saved) Icons.Default.Bookmark else Icons.Default.BookmarkBorder,
                        contentDescription = if (item.saved) S.t2("Kaydı kaldır", "Unsave") else S.t2("Kaydet", "Save"),
                        tint = if (item.saved) HermesColors.Midground else HermesColors.TextMuted,
                    )
                }
                TextButton(onClick = onTransfer) {
                    Icon(
                        Icons.AutoMirrored.Filled.Send,
                        contentDescription = null,
                        tint = HermesColors.Midground,
                        modifier = Modifier.size(15.dp),
                    )
                    Spacer(Modifier.width(5.dp))
                    Text(
                        text = if (item.source == "cron" && !item.sessionId.isNullOrBlank())
                            S.t2("Oturumu Aç", "Open Run")
                        else S.t2("Sohbete Aktar", "Send to Chat"),
                        color = HermesColors.Midground,
                        style = MaterialTheme.typography.labelMedium,
                    )
                }
                if (onAnalyze != null) {
                    TextButton(enabled = !analyzing, onClick = onAnalyze) {
                        if (analyzing) {
                            CircularProgressIndicator(modifier = Modifier.size(13.dp), strokeWidth = 1.8.dp, color = HermesColors.Online)
                        } else {
                            Icon(Icons.Default.AutoAwesome, contentDescription = null, tint = HermesColors.Online, modifier = Modifier.size(14.dp))
                        }
                        Spacer(Modifier.width(4.dp))
                        Text(
                            text = if (analyzing) S.t2("İnceleniyor", "Analyzing") else S.t2("İncele", "Analyze"),
                            color = HermesColors.Online,
                            style = MaterialTheme.typography.labelSmall,
                        )
                    }
                }
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (onOpenSource != null) {
                    IconButton(onClick = onOpenSource) {
                        Icon(
                            Icons.AutoMirrored.Filled.OpenInNew,
                            contentDescription = S.t2("Kaynağı aç", "Open source"),
                            tint = HermesColors.TextMuted,
                            modifier = Modifier.size(18.dp),
                        )
                    }
                }
                IconButton(onClick = onDismiss) {
                    Icon(
                        Icons.Default.DeleteOutline,
                        contentDescription = S.t2("Gizle", "Hide"),
                        tint = HermesColors.TextFaint,
                        modifier = Modifier.size(19.dp),
                    )
                }
            }
        }
    }
}

@Composable
private fun FeedImageLightbox(
    url: String,
    authToken: String?,
    onDismiss: () -> Unit,
) {
    var scale by remember { mutableFloatStateOf(1f) }
    var offset by remember { mutableStateOf(Offset.Zero) }
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Box(
            Modifier
                .fillMaxSize()
                .background(Color.Black.copy(alpha = 0.94f))
                .pointerInput(Unit) {
                    detectTransformGestures { _, pan, zoom, _ ->
                        val nextScale = (scale * zoom).coerceIn(1f, 4f)
                        scale = nextScale
                        offset = if (nextScale > 1f) offset + pan else Offset.Zero
                    }
                },
        ) {
            HermesAsyncImage(
                url = url,
                contentDescription = null,
                contentScale = ContentScale.Fit,
                authToken = authToken,
                modifier = Modifier
                    .fillMaxSize()
                    .graphicsLayer {
                        scaleX = scale
                        scaleY = scale
                        translationX = offset.x
                        translationY = offset.y
                    },
            )
            IconButton(
                onClick = onDismiss,
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .statusBarsPadding()
                    .navigationBarsPadding()
                    .padding(16.dp)
                    .clip(CircleShape)
                    .background(Color.Black.copy(alpha = 0.6f)),
            ) {
                Icon(
                    Icons.Default.Close,
                    contentDescription = S.t2("Kapat", "Close"),
                    tint = Color.White,
                )
            }
        }
    }
}
