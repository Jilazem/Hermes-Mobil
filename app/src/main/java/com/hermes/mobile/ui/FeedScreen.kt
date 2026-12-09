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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.Bookmark
import androidx.compose.material.icons.filled.BookmarkBorder
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.GifBox
import androidx.compose.material.icons.filled.PlayCircleOutline
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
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
import com.hermes.mobile.data.buildFeedTransferPrompt
import com.hermes.mobile.ui.theme.HermesColors
import kotlinx.coroutines.launch

/**
 * Bağımsız Akış Sekmesi (v9 Paket 1D):
 * - Gateway WebSocket'ten bağımsız olarak Room + Coil 3 üzerinde çalışır.
 * - Alt sekmeler: `X Akışı` | `Cronlar` | `Kaydedilenler`.
 * - Anlık çevrimdışı FTS4 arama, tam ekran yakınlaştırılabilir görsel önizleme,
 *   Kaydet, Gizle (+ Geri Al Snackbar) ve "Sohbete Aktar" aksiyonları.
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

    var activeFilter by rememberSaveable { mutableStateOf(FeedTabFilter.X) }
    var searching by rememberSaveable { mutableStateOf(false) }
    var searchQuery by rememberSaveable { mutableStateOf("") }
    var refreshing by remember { mutableStateOf(false) }
    var searchResults by remember { mutableStateOf<List<FeedCardItem>>(emptyList()) }
    var lightboxUrl by remember { mutableStateOf<String?>(null) }

    val xItems by repo.observeX().collectAsStateWithLifecycle(initialValue = emptyList())
    val cronItems by repo.observeCron().collectAsStateWithLifecycle(initialValue = emptyList())
    val savedItems by repo.observeSaved().collectAsStateWithLifecycle(initialValue = emptyList())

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

    Box(
        Modifier
            .fillMaxSize()
            .background(HermesColors.Background),
    ) {
        Column(Modifier.fillMaxSize()) {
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
                        S.t2(
                            "X takibi ve zamanlanmış cron özetleri · çevrimdışı önbellekli",
                            "X digest & scheduled cron runs · offline cached",
                        ),
                        color = HermesColors.TextMuted,
                        style = MaterialTheme.typography.labelSmall,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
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
                    enabled = !refreshing,
                    onClick = {
                        scope.launch {
                            refreshing = true
                            repo.ingestCronSessions(cronSessions)
                            repo.refreshFromServer(profile)
                            refreshing = false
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

            // ── Alt Sekme Çipleri (X Akışı | Cronlar | Kaydedilenler) ──
            Row(
                Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState())
                    .padding(horizontal = 12.dp, vertical = 6.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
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
                    label = S.t2("Kaydedilenler", "Saved") + if (savedItems.isNotEmpty()) " ${savedItems.size}" else "",
                    selected = activeFilter == FeedTabFilter.SAVED,
                    onClick = { activeFilter = FeedTabFilter.SAVED },
                )
            }

            // ── Kart Listesi ────────────────────────────────────────────
            PullToRefreshBox(
                isRefreshing = refreshing,
                onRefresh = {
                    scope.launch {
                        refreshing = true
                        repo.ingestCronSessions(cronSessions)
                        repo.refreshFromServer(profile)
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
                            val msg = when {
                                searching && searchQuery.trim().length >= 2 -> S.t2(
                                    "\"$searchQuery\" için kayıtlı akış sonucu bulunamadı.",
                                    "No cached feed items matching \"$searchQuery\".",
                                )
                                activeFilter == FeedTabFilter.X -> S.t2(
                                    "Henüz X akışı öğesi yok. Sunucu /feed/feed-index.json veya /feed/x-feed.json yayınladığında burada görünecek.",
                                    "No X feed items yet. They will appear once /feed/feed-index.json or /feed/x-feed.json is published.",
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
                    } else {
                        items(displayedItems, key = { it.id }) { item ->
                            val hiddenMsg = S.t2("Gönderi akıştan gizlendi", "Item hidden from feed")
                            val undoLabel = S.t2("Geri Al", "Undo")
                            FeedItemCard(
                                item = item,
                                authToken = profile?.token,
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

        SnackbarHost(
            hostState = snackbarHostState,
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .padding(12.dp),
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
private fun FeedSegmentPill(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
) {
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(20.dp),
        color = if (selected) HermesColors.Midground else HermesColors.SurfaceCard,
        modifier = Modifier.border(
            1.dp,
            if (selected) HermesColors.Midground else HermesColors.Border,
            RoundedCornerShape(20.dp),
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
        // Üst satır: Avatar + Yazar + @handle + Zaman + Kaynak etiketi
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
                        if (item.source == "cron") "CRON" else "X",
                        formatRelative(epochSeconds).takeIf { it.isNotBlank() },
                    ).joinToString(" · "),
                    color = HermesColors.TextFaint,
                    style = MaterialTheme.typography.labelSmall,
                )
            }
        }

        if (item.title.isNotBlank()) {
            Spacer(Modifier.height(8.dp))
            Text(
                text = item.title,
                color = HermesColors.TextPrimary,
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
            )
        }

        if (item.summary.isNotBlank()) {
            Spacer(Modifier.height(4.dp))
            Text(
                text = item.summary,
                color = HermesColors.TextSecondary,
                style = MaterialTheme.typography.bodyMedium,
            )
        }

        // Genişletilebilir Zincir / Tam Metin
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
                text = if (threadExpanded) S.t2("Zinciri gizle ▲", "Hide thread ▲")
                else S.t2("Zincirin tamamını oku ▼", "Read full thread ▼"),
                color = HermesColors.Midground,
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.Medium,
                modifier = Modifier
                    .clip(RoundedCornerShape(6.dp))
                    .clickable { threadExpanded = !threadExpanded }
                    .padding(vertical = 2.dp),
            )
        }

        // Coil 3 Medya Şeridi (photo / video / gif)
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

        // Aksiyon Satırı: Kaydet | Sohbete Aktar | Kaynak | Gizle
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
