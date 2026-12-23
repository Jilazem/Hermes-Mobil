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
import androidx.compose.material.icons.automirrored.filled.CallSplit
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Bolt
import androidx.compose.material.icons.filled.CheckBox
import androidx.compose.material.icons.filled.CheckBoxOutlineBlank
import androidx.compose.material.icons.filled.Checklist
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.CloudDone
import androidx.compose.material.icons.filled.Compress
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Dns
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.Language
import androidx.compose.material.icons.filled.PushPin
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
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
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.hermes.mobile.data.ConnectionState
import com.hermes.mobile.data.PROJECT_DOMAINS
import com.hermes.mobile.data.PROJECT_DOMAIN_ALL
import com.hermes.mobile.data.ProjectRepository
import com.hermes.mobile.data.SessionTelemetryFormat
import com.hermes.mobile.data.SessionTelemetrySnapshot
import com.hermes.mobile.data.db.ProjectEntity
import com.hermes.mobile.ui.theme.HermesColors
import java.util.Locale

/**
 * Resmî Hermes Mobil (`ai.nousresearch.hermes.mobile`) sadeliğinde üst başlık şeridi:
 * tek satırda başlık + canlı bağlantı noktası, sağda yalnızca dairesel Filtre ve Ara düğmeleri.
 */
@Composable
internal fun HomeCleanHeaderBar(
    connection: ConnectionState,
    serverName: String,
    searching: Boolean,
    hasActiveFilter: Boolean,
    onOpenServers: () -> Unit,
    onOpenFilters: () -> Unit,
    onToggleSearch: () -> Unit,
) {
    val dotColor = when (connection) {
        is ConnectionState.Open -> HermesColors.Online
        is ConnectionState.Connecting, is ConnectionState.Reconnecting -> HermesColors.Busy
        is ConnectionState.Error -> HermesColors.Danger
        is ConnectionState.Idle, ConnectionState.Closed -> HermesColors.Offline
    }
    val statusAlert = when (connection) {
        is ConnectionState.Open -> null
        is ConnectionState.Connecting -> S.t2("Bağlanıyor…", "Connecting…")
        is ConnectionState.Reconnecting -> S.t2("Yeniden bağlanıyor…", "Reconnecting…")
        is ConnectionState.Error -> S.t2("Bağlantı yok", "Offline")
        is ConnectionState.Idle, ConnectionState.Closed -> S.t2("Sunucu seç", "Connect")
    }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = 16.dp, end = 12.dp, top = 8.dp, bottom = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(
            modifier = Modifier
                .weight(1f)
                .clip(RoundedCornerShape(10.dp))
                .clickable(onClick = onOpenServers)
                .padding(vertical = 2.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(
                text = S.t2("Sohbetler", "Sessions"),
                color = HermesColors.TextPrimary,
                style = MaterialTheme.typography.headlineSmall,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Box(
                modifier = Modifier
                    .size(9.dp)
                    .clip(CircleShape)
                    .background(dotColor),
            )
            if (statusAlert != null) {
                Text(
                    text = statusAlert,
                    color = dotColor,
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                )
            } else if (serverName.isNotBlank()) {
                Text(
                    text = serverName,
                    color = HermesColors.TextFaint,
                    style = MaterialTheme.typography.labelSmall,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }

        // Filtreler düğmesi (resmî uygulamadaki dairesel üst düğme kalıbı)
        Box {
            Surface(
                onClick = onOpenFilters,
                shape = CircleShape,
                color = if (hasActiveFilter) HermesColors.Midground.copy(alpha = 0.18f) else HermesColors.SurfaceCard,
                modifier = Modifier
                    .size(40.dp)
                    .border(
                        1.dp,
                        if (hasActiveFilter) HermesColors.Midground.copy(alpha = 0.65f) else HermesColors.Border,
                        CircleShape,
                    ),
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(
                        imageVector = Icons.Default.Tune,
                        contentDescription = S.t2("Filtreler", "Filters"),
                        tint = if (hasActiveFilter) HermesColors.Midground else HermesColors.TextSecondary,
                        modifier = Modifier.size(19.dp),
                    )
                }
            }
            if (hasActiveFilter) {
                Box(
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(3.dp)
                        .size(8.dp)
                        .clip(CircleShape)
                        .background(HermesColors.Midground),
                )
            }
        }

        // Arama düğmesi (varsayılan kapalı — dokununca arama kutusu açılır)
        Surface(
            onClick = onToggleSearch,
            shape = CircleShape,
            color = if (searching) HermesColors.Midground.copy(alpha = 0.18f) else HermesColors.SurfaceCard,
            modifier = Modifier
                .size(40.dp)
                .border(
                    1.dp,
                    if (searching) HermesColors.Midground.copy(alpha = 0.65f) else HermesColors.Border,
                    CircleShape,
                ),
        ) {
            Box(contentAlignment = Alignment.Center) {
                Icon(
                    imageVector = if (searching) Icons.Default.Close else Icons.Default.Search,
                    contentDescription = S.t2("Ara", "Search"),
                    tint = if (searching) HermesColors.Midground else HermesColors.TextSecondary,
                    modifier = Modifier.size(19.dp),
                )
            }
        }
    }
}

/**
 * Tek satırlık ferah 3 bölmeli görünüm seçici: `Oturumlar` | `Canlı` | `Projeler`.
 * Önceki 2 katlı proje şeridi + 7 düğmeli mod çubuğunun yerini alır.
 */
@Composable
internal fun HomeSegmentedTabBar(
    viewMode: HomeViewMode,
    activeNowCount: Int,
    projectCount: Int,
    onSelect: (HomeViewMode) -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 14.dp, vertical = 4.dp)
            .clip(RoundedCornerShape(14.dp))
            .background(HermesColors.SurfaceDim)
            .border(1.dp, HermesColors.Border.copy(alpha = 0.7f), RoundedCornerShape(14.dp))
            .padding(3.dp),
        horizontalArrangement = Arrangement.spacedBy(3.dp),
    ) {
        SegmentedPillItem(
            label = S.t2("Oturumlar", "Sessions"),
            selected = viewMode == HomeViewMode.Cards,
            liveDot = false,
            modifier = Modifier.weight(1f),
            onClick = { onSelect(HomeViewMode.Cards) },
        )
        SegmentedPillItem(
            label = if (activeNowCount > 0) S.t2("Canlı ($activeNowCount)", "Live ($activeNowCount)")
            else S.t2("Canlı", "Live"),
            selected = viewMode == HomeViewMode.Stream,
            liveDot = activeNowCount > 0,
            modifier = Modifier.weight(1f),
            onClick = { onSelect(HomeViewMode.Stream) },
        )
        SegmentedPillItem(
            label = if (projectCount > 0) S.t2("Projeler ($projectCount)", "Projects ($projectCount)")
            else S.t2("Projeler", "Projects"),
            selected = viewMode == HomeViewMode.Projects,
            liveDot = false,
            modifier = Modifier.weight(1f),
            onClick = { onSelect(HomeViewMode.Projects) },
        )
    }
}

@Composable
private fun SegmentedPillItem(
    label: String,
    selected: Boolean,
    liveDot: Boolean,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(11.dp),
        color = if (selected) HermesColors.SurfaceCard else Color.Transparent,
        shadowElevation = if (selected) 1.dp else 0.dp,
        modifier = modifier
            .height(34.dp)
            .then(
                if (selected) Modifier.border(1.dp, HermesColors.BorderStrong.copy(alpha = 0.6f), RoundedCornerShape(11.dp))
                else Modifier
            ),
    ) {
        Row(
            modifier = Modifier.fillMaxSize().padding(horizontal = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.Center,
        ) {
            if (liveDot) {
                Box(
                    Modifier
                        .size(7.dp)
                        .clip(CircleShape)
                        .background(HermesColors.Online),
                )
                Spacer(Modifier.width(5.dp))
            }
            Text(
                text = label,
                color = when {
                    selected -> HermesColors.TextPrimary
                    liveDot -> HermesColors.Online
                    else -> HermesColors.TextMuted
                },
                style = MaterialTheme.typography.labelMedium,
                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

/**
 * Yalnızca kullanıcı bir filtre (Proje, Alan, Projesiz, Sabit vb.) seçtiğinde görünen
 * ince temizlenebilir rozet şeridi. Varsayılan durumda 0dp yer kaplar.
 */
@Composable
internal fun ActiveFilterBadgeStrip(
    selectedDomain: String,
    selectedProjectName: String?,
    filter: HomeFilter,
    unassignedOnly: Boolean,
    bulkMode: Boolean,
    onClearDomain: () -> Unit,
    onClearProject: () -> Unit,
    onClearFilter: () -> Unit,
    onClearUnassigned: () -> Unit,
    onToggleBulkMode: () -> Unit,
) {
    val hasAny = selectedDomain != PROJECT_DOMAIN_ALL ||
        selectedProjectName != null ||
        filter != HomeFilter.All ||
        unassignedOnly
    if (!hasAny) return

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState())
            .padding(horizontal = 14.dp, vertical = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (selectedProjectName != null) {
            DismissibleFilterChip("📁 $selectedProjectName", onDismiss = onClearProject)
        } else if (selectedDomain != PROJECT_DOMAIN_ALL) {
            DismissibleFilterChip("🏷 $selectedDomain", onDismiss = onClearDomain)
        }
        if (unassignedOnly) {
            DismissibleFilterChip(S.t2("📥 Projesiz", "📥 Unfiled"), onDismiss = onClearUnassigned)
            Surface(
                onClick = onToggleBulkMode,
                shape = RoundedCornerShape(14.dp),
                color = if (bulkMode) HermesColors.Midground else HermesColors.SurfaceDim,
                modifier = Modifier.border(
                    1.dp,
                    if (bulkMode) HermesColors.Midground else HermesColors.Border,
                    RoundedCornerShape(14.dp),
                ),
            ) {
                Text(
                    text = if (bulkMode) S.t2("✓ Seçim Açık", "✓ Selecting") else S.t2("☑ Toplu Ata", "☑ Bulk Move"),
                    color = if (bulkMode) HermesColors.OnAccent else HermesColors.TextSecondary,
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.Medium,
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                )
            }
        }
        if (filter != HomeFilter.All) {
            val label = if (S.lang == Lang.EN) filter.labelEn else filter.labelTr
            DismissibleFilterChip(label, onDismiss = onClearFilter)
        }
    }
}

@Composable
private fun DismissibleFilterChip(label: String, onDismiss: () -> Unit) {
    Surface(
        onClick = onDismiss,
        shape = RoundedCornerShape(14.dp),
        color = HermesColors.Midground.copy(alpha = 0.16f),
        modifier = Modifier.border(1.dp, HermesColors.Midground.copy(alpha = 0.45f), RoundedCornerShape(14.dp)),
    ) {
        Row(
            Modifier.padding(start = 10.dp, end = 7.dp, top = 5.dp, bottom = 5.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Text(
                text = label,
                color = HermesColors.Midground,
                style = MaterialTheme.typography.labelSmall,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
            )
            Icon(
                Icons.Default.Close,
                contentDescription = S.t2("Temizle", "Clear"),
                tint = HermesColors.Midground,
                modifier = Modifier.size(13.dp),
            )
        }
    }
}

/**
 * `Oturumlar` sekmesinde arka planda aktif çalışan bir ajan varsa en üstte ince tek satır
 * canlı özet şeridi; çalışan iş yoksa 0dp yer kaplar.
 */
@Composable
internal fun LiveActivityCompactStrip(
    activeRows: List<DrawerRow>,
    onOpenLiveTab: () -> Unit,
    telemetryOf: (DrawerRow) -> SessionTelemetrySnapshot? = { null },
) {
    if (activeRows.isEmpty()) return
    val en = S.lang == Lang.EN
    val firstRow = activeRows.first()
    val firstTitle = displayLabel(firstRow.title)
    val firstOp = SessionTelemetryFormat.activeOperationText(telemetryOf(firstRow), busy = true, en = en)
    val summary = if (activeRows.size == 1) {
        val opSuffix = if (!firstOp.isNullOrBlank()) " · $firstOp" else ""
        S.t2("Çalışıyor: $firstTitle$opSuffix", "Running: $firstTitle$opSuffix")
    } else {
        val opSuffix = if (!firstOp.isNullOrBlank()) " · $firstOp" else ""
        S.t2("${activeRows.size} işlem çalışıyor · $firstTitle$opSuffix", "${activeRows.size} active · $firstTitle$opSuffix")
    }

    Surface(
        onClick = onOpenLiveTab,
        shape = RoundedCornerShape(12.dp),
        color = HermesColors.Online.copy(alpha = 0.11f),
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 14.dp, vertical = 4.dp)
            .border(1.dp, HermesColors.Online.copy(alpha = 0.35f), RoundedCornerShape(12.dp)),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Box(
                Modifier
                    .size(8.dp)
                    .clip(CircleShape)
                    .background(HermesColors.Online),
            )
            Text(
                text = summary,
                color = HermesColors.TextPrimary,
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            Text(
                text = S.t2("Canlı ›", "Live ›"),
                color = HermesColors.Online,
                style = MaterialTheme.typography.labelSmall,
                fontWeight = FontWeight.SemiBold,
            )
        }
    }
}

/**
 * Resmî Hermes Agent (`ai.nousresearch.hermes.mobile`) kalıbında ferah, yalın,
 * tek bakışta 9–11 oturum sığdıran düz oturum satırı.
 *
 * - Sol: 40dp yumuşak avatar dairesi (canlı çalışıyorsa yeşil halka + nokta; toplu modda onay kutusu)
 * - Orta: 1. satır kalın başlık, 2. satır proje/önizleme özeti (tekrarsız)
 * - Sağ: üstte sabit ikonu + kısa zaman (`3g`, `2s`, `15d`) veya `çalışıyor`, altta ileti sayısı
 * - Dokun: sohbeti aç · Uzun bas: modern alt eylem menüsü (Emir, Alt Dal, Proje, Akıllı Adlandır, Sil…)
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun CleanSessionRow(
    row: DrawerRow,
    projectName: String?,
    messageCount: Int,
    busy: Boolean,
    speed: String?,
    bulkMode: Boolean,
    selected: Boolean,
    showDivider: Boolean = true,
    telemetry: SessionTelemetrySnapshot? = null,
    onOpen: () -> Unit,
    onToggleSelect: () -> Unit,
    onLongPressMenu: () -> Unit,
) {
    val haptics = LocalHapticFeedback.current
    val titleText = displayLabel(row.title)
    val cleanPreview = remember(row.preview, titleText) {
        val p = row.preview.trim()
        if (p.isBlank() || p.equals(titleText, ignoreCase = true)) "" else p
    }
    val subtitleText = remember(projectName, cleanPreview, row.childRows.size) {
        buildList {
            if (!projectName.isNullOrBlank()) add(projectName)
            if (row.childRows.isNotEmpty()) add("🌿 ${row.childRows.size}")
            if (cleanPreview.isNotEmpty()) add(cleanPreview)
        }.joinToString(" · ")
    }
    val en = S.lang == Lang.EN
    val activeOpText = remember(telemetry, busy, en) {
        SessionTelemetryFormat.activeOperationText(telemetry, busy = busy, en = en)
    }
    val telemetryMetaText = remember(telemetry, en) {
        SessionTelemetryFormat.rowCompactMeta(telemetry, en = en)
    }
    val timeText = remember(row.epochSeconds, en) { compactTimeAgo(row.epochSeconds, en) }
    val avatarGlyph = remember(titleText, projectName) {
        val base = (projectName?.takeIf { it.isNotBlank() } ?: titleText)
            .firstOrNull { it.isLetterOrDigit() }
            ?.uppercaseChar()
            ?.toString()
            ?: "H"
        base
    }
    val isWaiting = !busy && row.dot == "yellow"

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(if (selected) HermesColors.Midground.copy(alpha = 0.08f) else Color.Transparent)
            .combinedClickable(
                onClick = { if (bulkMode) onToggleSelect() else onOpen() },
                onLongClick = {
                    haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                    onLongPressMenu()
                },
            ),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 66.dp)
                .padding(horizontal = 16.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            if (bulkMode) {
                Icon(
                    imageVector = if (selected) Icons.Default.CheckBox else Icons.Default.CheckBoxOutlineBlank,
                    contentDescription = null,
                    tint = if (selected) HermesColors.Midground else HermesColors.TextMuted,
                    modifier = Modifier.size(22.dp),
                )
            } else {
                // Resmî uygulama sol avatar + canlı durum göstergesi
                Box(modifier = Modifier.size(40.dp)) {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .clip(CircleShape)
                            .background(
                                when {
                                    busy -> HermesColors.Online.copy(alpha = 0.16f)
                                    isWaiting -> HermesColors.Busy.copy(alpha = 0.16f)
                                    !projectName.isNullOrBlank() -> HermesColors.Midground.copy(alpha = 0.14f)
                                    else -> HermesColors.SurfaceCard
                                },
                            )
                            .border(
                                width = if (busy || isWaiting) 1.5.dp else 1.dp,
                                color = when {
                                    busy -> HermesColors.Online
                                    isWaiting -> HermesColors.Busy
                                    else -> HermesColors.Border
                                },
                                shape = CircleShape,
                            ),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = avatarGlyph,
                            color = when {
                                busy -> HermesColors.Online
                                isWaiting -> HermesColors.Busy
                                !projectName.isNullOrBlank() -> HermesColors.Midground
                                else -> HermesColors.TextSecondary
                            },
                            fontSize = 15.sp,
                            fontWeight = FontWeight.SemiBold,
                        )
                    }
                    if (busy || isWaiting) {
                        Box(
                            modifier = Modifier
                                .align(Alignment.BottomEnd)
                                .size(11.dp)
                                .clip(CircleShape)
                                .background(HermesColors.Background)
                                .padding(1.5.dp)
                                .clip(CircleShape)
                                .background(if (busy) HermesColors.Online else HermesColors.Busy),
                        )
                    }
                }
            }

            // Orta: Başlık + tek satır sade alt bilgi
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(3.dp),
            ) {
                Text(
                    text = titleText,
                    color = HermesColors.TextPrimary,
                    style = MaterialTheme.typography.bodyLarge.copy(fontSize = 15.sp),
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (!activeOpText.isNullOrBlank()) {
                    Text(
                        text = activeOpText,
                        color = if (busy) HermesColors.Online else HermesColors.Busy,
                        style = MaterialTheme.typography.labelSmall.copy(fontSize = 11.5.sp),
                        fontWeight = FontWeight.Medium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                if (subtitleText.isNotBlank()) {
                    Text(
                        text = subtitleText,
                        color = HermesColors.TextMuted,
                        style = MaterialTheme.typography.bodySmall.copy(fontSize = 12.5.sp),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                if (!telemetryMetaText.isNullOrBlank()) {
                    Text(
                        text = telemetryMetaText,
                        color = HermesColors.TextFaint,
                        style = MaterialTheme.typography.labelSmall.copy(fontSize = 11.sp),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }

            // Sağ: Üstte sabit + kısa zaman (veya canlı), altta ileti sayısı
            Column(
                horizontalAlignment = Alignment.End,
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    if (row.pinned) {
                        Icon(
                            imageVector = Icons.Default.PushPin,
                            contentDescription = S.t2("Sabit", "Pinned"),
                            tint = HermesColors.TextFaint,
                            modifier = Modifier.size(12.dp),
                        )
                    }
                    if (busy) {
                        Text(
                            text = speed ?: S.t2("çalışıyor", "live"),
                            color = HermesColors.Online,
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier
                                .clip(RoundedCornerShape(6.dp))
                                .background(HermesColors.Online.copy(alpha = 0.14f))
                                .padding(horizontal = 6.dp, vertical = 1.dp),
                        )
                    } else if (isWaiting) {
                        Text(
                            text = S.t2("bekliyor", "waiting"),
                            color = HermesColors.Busy,
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.SemiBold,
                        )
                    } else if (timeText.isNotEmpty()) {
                        Text(
                            text = timeText,
                            color = HermesColors.TextFaint,
                            style = MaterialTheme.typography.labelSmall,
                        )
                    }
                }
                if (messageCount > 0) {
                    Text(
                        text = S.t2("$messageCount ileti", "$messageCount msgs"),
                        color = HermesColors.TextFaint,
                        style = MaterialTheme.typography.labelSmall.copy(fontSize = 11.sp),
                    )
                }
            }
        }
        if (showDivider) {
            HorizontalDivider(
                modifier = Modifier.padding(start = 68.dp, end = 16.dp),
                thickness = 0.5.dp,
                color = HermesColors.Border.copy(alpha = 0.45f),
            )
        }
    }
}

/**
 * Sadeleştirilmiş `Canlı` görünümü:
 * - Üstte yalnızca şu an çalışan/bekleyen işler (kompakt Emir / Alt Dal / Durdur düğmeleriyle)
 * - Altta son odak işler aynı temiz düz satır ritmiyle (düğme kalabalığı olmadan)
 */
@Composable
internal fun CleanLiveCommandView(
    deck: LiveCommandDeck,
    listState: LazyListState,
    projects: List<ProjectEntity>,
    sessionProjectMap: Map<String, String>,
    projectNameById: Map<String, String>,
    bulkMode: Boolean,
    selectedSessionIds: Set<String>,
    cwdOf: (DrawerRow) -> String?,
    busyOf: (DrawerRow) -> Boolean,
    speedOf: (DrawerRow) -> String?,
    messageCountOf: (DrawerRow) -> Int,
    telemetryOf: (DrawerRow) -> SessionTelemetrySnapshot? = { null },
    onToggleSelectSession: (String) -> Unit,
    onOpenRow: (DrawerRow) -> Unit,
    onCommandRow: (DrawerRow) -> Unit,
    onBranchRow: (DrawerRow) -> Unit,
    onStopRow: (DrawerRow) -> Unit,
    onLongPressRow: (DrawerRow) -> Unit,
) {
    LazyColumn(
        state = listState,
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(top = 4.dp, bottom = 18.dp),
    ) {
        if (deck.activeNow.isNotEmpty()) {
            item(key = "clean-live-sec-active") {
                SectionMiniHeader(
                    title = S.t2("Aktif İşlemler (${deck.activeNow.size})", "Active Now (${deck.activeNow.size})"),
                    accent = HermesColors.Online,
                )
            }
            items(deck.activeNow, key = { "clean-live-act-${it.key}" }) { row ->
                val projLabel = ProjectRepository.badgeLabelForSession(
                    sessionKeys = listOf(row.dbId, row.liveId, row.key),
                    sessionCwd = cwdOf(row),
                    sessionMap = sessionProjectMap,
                    projects = projects,
                    projectNameById = projectNameById,
                )
                ActiveLiveOperationCard(
                    row = row,
                    projectName = projLabel,
                    busy = busyOf(row),
                    speed = speedOf(row),
                    telemetry = telemetryOf(row),
                    onOpen = { onOpenRow(row) },
                    onCommand = { onCommandRow(row) },
                    onBranch = { onBranchRow(row) },
                    onStop = if (busyOf(row)) ({ onStopRow(row) }) else null,
                    onLongPress = { onLongPressRow(row) },
                )
            }
        } else {
            item(key = "clean-live-idle") {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 14.dp)
                        .clip(RoundedCornerShape(14.dp))
                        .background(HermesColors.SurfaceCard)
                        .border(1.dp, HermesColors.Border, RoundedCornerShape(14.dp))
                        .padding(horizontal = 14.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Box(Modifier.size(8.dp).clip(CircleShape).background(HermesColors.TextFaint))
                    Text(
                        text = S.t2(
                            "Şu an arka planda çalışan işlem yok. Uzun basarak herhangi bir konuya emir verebilir veya alt dal açabilirsin.",
                            "No running agents right now. Long-press any session to send a command or open a branch.",
                        ),
                        color = HermesColors.TextSecondary,
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
            }
        }

        if (deck.recentFocus.isNotEmpty()) {
            item(key = "clean-live-sec-recent") {
                SectionMiniHeader(
                    title = S.t2("Son Odak Oturumlar", "Recent Focus"),
                    accent = HermesColors.TextMuted,
                )
            }
            items(deck.recentFocus, key = { "clean-live-rec-${it.key}" }) { row ->
                val sid = canonicalRowSessionId(row)
                val projLabel = ProjectRepository.badgeLabelForSession(
                    sessionKeys = listOf(row.dbId, row.liveId, row.key),
                    sessionCwd = cwdOf(row),
                    sessionMap = sessionProjectMap,
                    projects = projects,
                    projectNameById = projectNameById,
                )
                CleanSessionRow(
                    row = row,
                    projectName = projLabel,
                    messageCount = messageCountOf(row),
                    busy = busyOf(row),
                    speed = speedOf(row),
                    bulkMode = bulkMode,
                    selected = sid in selectedSessionIds,
                    telemetry = telemetryOf(row),
                    onOpen = { onOpenRow(row) },
                    onToggleSelect = { onToggleSelectSession(sid) },
                    onLongPressMenu = { onLongPressRow(row) },
                )
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun ActiveLiveOperationCard(
    row: DrawerRow,
    projectName: String?,
    busy: Boolean,
    speed: String?,
    telemetry: SessionTelemetrySnapshot? = null,
    onOpen: () -> Unit,
    onCommand: () -> Unit,
    onBranch: () -> Unit,
    onStop: (() -> Unit)?,
    onLongPress: () -> Unit,
) {
    val haptics = LocalHapticFeedback.current
    val en = S.lang == Lang.EN
    val activeOp = remember(telemetry, busy, en) {
        SessionTelemetryFormat.activeOperationText(telemetry, busy = busy, en = en)
    }
    val telemetryLine = remember(telemetry, en) {
        SessionTelemetryFormat.rowCompactMeta(telemetry, en = en)
    }
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 14.dp, vertical = 4.dp)
            .clip(RoundedCornerShape(14.dp))
            .background(HermesColors.SurfaceCard)
            .border(
                1.dp,
                if (busy) HermesColors.Online.copy(alpha = 0.5f) else HermesColors.Busy.copy(alpha = 0.45f),
                RoundedCornerShape(14.dp),
            )
            .combinedClickable(
                onClick = onOpen,
                onLongClick = {
                    haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                    onLongPress()
                },
            )
            .padding(horizontal = 14.dp, vertical = 11.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Box(
                Modifier
                    .size(9.dp)
                    .clip(CircleShape)
                    .background(if (busy) HermesColors.Online else HermesColors.Busy),
            )
            Column(Modifier.weight(1f)) {
                Text(
                    text = displayLabel(row.title),
                    color = HermesColors.TextPrimary,
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                val sub = listOfNotNull(projectName, row.preview.takeIf { it.isNotBlank() }).joinToString(" · ")
                if (sub.isNotBlank()) {
                    Text(
                        text = sub,
                        color = HermesColors.TextMuted,
                        style = MaterialTheme.typography.labelSmall,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            Text(
                text = if (busy) (speed ?: S.t2("çalışıyor", "working")) else S.t2("bekliyor", "waiting"),
                color = if (busy) HermesColors.Online else HermesColors.Busy,
                style = MaterialTheme.typography.labelSmall,
                fontWeight = FontWeight.SemiBold,
            )
        }

        if (!activeOp.isNullOrBlank() || !telemetryLine.isNullOrBlank()) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(9.dp))
                    .background(HermesColors.SurfaceDim.copy(alpha = 0.75f))
                    .padding(horizontal = 10.dp, vertical = 6.dp),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                if (!activeOp.isNullOrBlank()) {
                    Text(
                        text = activeOp,
                        color = if (busy) HermesColors.Online else HermesColors.Busy,
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                if (!telemetryLine.isNullOrBlank()) {
                    Text(
                        text = telemetryLine,
                        color = HermesColors.TextSecondary,
                        style = MaterialTheme.typography.labelSmall.copy(fontSize = 11.sp),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }

        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            CompactActionPill(
                label = S.t2("⚡ Emir", "⚡ Command"),
                fg = HermesColors.Online,
                bg = HermesColors.Online.copy(alpha = 0.13f),
                onClick = onCommand,
            )
            CompactActionPill(
                label = S.t2("🌿 Alt Dal", "🌿 Branch"),
                fg = HermesColors.TextSecondary,
                bg = HermesColors.SurfaceDim,
                onClick = onBranch,
            )
            if (onStop != null) {
                Spacer(Modifier.weight(1f))
                CompactActionPill(
                    label = S.t2("⏹ Durdur", "⏹ Stop"),
                    fg = HermesColors.Danger,
                    bg = HermesColors.Danger.copy(alpha = 0.13f),
                    onClick = onStop,
                )
            }
        }
    }
}

@Composable
private fun CompactActionPill(label: String, fg: Color, bg: Color, onClick: () -> Unit) {
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(9.dp),
        color = bg,
    ) {
        Text(
            text = label,
            color = fg,
            style = MaterialTheme.typography.labelSmall,
            fontWeight = FontWeight.SemiBold,
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
        )
    }
}

/**
 * Sadeleştirilmiş `Projeler` dizini:
 * - Dev sarı "Projesiz İşler" duvarı yerine tek satırlık temiz özet şeridi
 * - Açılır/kapanır klasör mantığında proje satırları (varsayılan kompakt; yalnız aktif işi olan açık)
 */
@Composable
internal fun CleanProjectsDirectoryView(
    board: ProjectMissionBoardModel,
    listState: LazyListState,
    projectsSyncing: Boolean,
    busyOf: (DrawerRow) -> Boolean,
    speedOf: (DrawerRow) -> String?,
    messageCountOf: (DrawerRow) -> Int,
    telemetryOf: (DrawerRow) -> SessionTelemetrySnapshot? = { null },
    onOpenUnassignedList: () -> Unit,
    onOpenProjectFilter: (ProjectEntity) -> Unit,
    onStartProjectChat: (ProjectEntity) -> Unit,
    onEditProject: (ProjectEntity) -> Unit,
    onCreateProject: () -> Unit,
    onCreateSubProject: (ProjectEntity) -> Unit,
    onSyncProjects: () -> Unit,
    onOpenRow: (DrawerRow) -> Unit,
    onLongPressRow: (DrawerRow) -> Unit,
) {
    LazyColumn(
        state = listState,
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 6.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        // 1. Tek satırlık sade Projesiz İşler yönlendiricisi
        if (board.unassignedSessions.isNotEmpty()) {
            item(key = "clean-unassigned-strip") {
                Surface(
                    onClick = onOpenUnassignedList,
                    shape = RoundedCornerShape(13.dp),
                    color = HermesColors.SurfaceCard,
                    modifier = Modifier
                        .fillMaxWidth()
                        .border(1.dp, HermesColors.Border, RoundedCornerShape(13.dp)),
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Default.FolderOpen,
                            contentDescription = null,
                            tint = HermesColors.Busy,
                            modifier = Modifier.size(19.dp),
                        )
                        Column(Modifier.weight(1f)) {
                            Text(
                                text = S.t2(
                                    "Projesiz Oturumlar (${board.unassignedSessions.size})",
                                    "Unfiled Sessions (${board.unassignedSessions.size})",
                                ),
                                color = HermesColors.TextPrimary,
                                style = MaterialTheme.typography.bodyMedium,
                                fontWeight = FontWeight.SemiBold,
                            )
                            Text(
                                text = S.t2("Görüntüle ve projelere dağıt", "View and organize into projects"),
                                color = HermesColors.TextMuted,
                                style = MaterialTheme.typography.labelSmall,
                            )
                        }
                        Icon(
                            Icons.AutoMirrored.Filled.KeyboardArrowRight,
                            contentDescription = null,
                            tint = HermesColors.TextMuted,
                            modifier = Modifier.size(18.dp),
                        )
                    }
                }
            }
        }

        // 2. Temiz klasör biçimli Proje Kartları
        if (board.projectCards.isEmpty()) {
            item(key = "clean-projects-empty") {
                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = HermesColors.SurfaceCard,
                    modifier = Modifier
                        .fillMaxWidth()
                        .border(1.dp, HermesColors.Border, RoundedCornerShape(14.dp)),
                ) {
                    Column(
                        Modifier.padding(18.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Text(
                            S.t2("Henüz proje oluşturulmadı.", "No projects yet."),
                            color = HermesColors.TextSecondary,
                            style = MaterialTheme.typography.bodyMedium,
                        )
                        Surface(
                            onClick = onCreateProject,
                            shape = RoundedCornerShape(10.dp),
                            color = HermesColors.Midground,
                        ) {
                            Text(
                                S.t2("+ Yeni Proje", "+ New Project"),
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
            items(board.projectCards, key = { "clean-proj-${it.project.id}" }) { card ->
                CleanProjectFolderCard(
                    card = card,
                    busyOf = busyOf,
                    speedOf = speedOf,
                    messageCountOf = messageCountOf,
                    telemetryOf = telemetryOf,
                    onOpenAllInProject = { onOpenProjectFilter(card.project) },
                    onStartProjectChat = { onStartProjectChat(card.project) },
                    onStartSubProjectChat = onStartProjectChat,
                    onEditProject = { onEditProject(card.project) },
                    onCreateSubProject = { onCreateSubProject(card.project) },
                    onOpenRow = onOpenRow,
                    onLongPressRow = onLongPressRow,
                )
            }
        }

        // 3. Alt eylem şeridi: Yeni Proje + Mac ile Eşitle
        item(key = "clean-projects-footer") {
            Row(
                modifier = Modifier.fillMaxWidth().padding(top = 4.dp, bottom = 14.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Surface(
                    onClick = onCreateProject,
                    shape = RoundedCornerShape(12.dp),
                    color = HermesColors.Midground.copy(alpha = 0.14f),
                    modifier = Modifier
                        .weight(1f)
                        .border(1.dp, HermesColors.Midground.copy(alpha = 0.4f), RoundedCornerShape(12.dp)),
                ) {
                    Row(
                        Modifier.padding(vertical = 10.dp),
                        horizontalArrangement = Arrangement.Center,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(Icons.Default.Add, null, tint = HermesColors.Midground, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text(
                            S.t2("Yeni Proje", "New Project"),
                            color = HermesColors.Midground,
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.SemiBold,
                        )
                    }
                }
                Surface(
                    onClick = { if (!projectsSyncing) onSyncProjects() },
                    shape = RoundedCornerShape(12.dp),
                    color = HermesColors.SurfaceCard,
                    modifier = Modifier
                        .weight(1f)
                        .border(1.dp, HermesColors.Border, RoundedCornerShape(12.dp)),
                ) {
                    Row(
                        Modifier.padding(vertical = 10.dp),
                        horizontalArrangement = Arrangement.Center,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(Icons.Default.Refresh, null, tint = HermesColors.TextSecondary, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text(
                            if (projectsSyncing) S.t2("Eşitleniyor…", "Syncing…") else S.t2("Mac Eşitle", "Sync Mac"),
                            color = HermesColors.TextSecondary,
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.Medium,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun CleanProjectFolderCard(
    card: ProjectWorkCardModel,
    busyOf: (DrawerRow) -> Boolean,
    speedOf: (DrawerRow) -> String?,
    messageCountOf: (DrawerRow) -> Int,
    telemetryOf: (DrawerRow) -> SessionTelemetrySnapshot? = { null },
    onOpenAllInProject: () -> Unit,
    onStartProjectChat: () -> Unit,
    onStartSubProjectChat: (ProjectEntity) -> Unit,
    onEditProject: () -> Unit,
    onCreateSubProject: () -> Unit,
    onOpenRow: (DrawerRow) -> Unit,
    onLongPressRow: (DrawerRow) -> Unit,
) {
    val hasActive = card.activeJobCount > 0
    var expanded by rememberSaveable(card.project.id) { mutableStateOf(hasActive) }
    val isMacSynced = ProjectRepository.isMacProjectId(card.project.id)
    val en = S.lang == Lang.EN
    val projectTotalTokens = card.sessions.sumOf { telemetryOf(it)?.totalTokens ?: 0L }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(HermesColors.SurfaceCard)
            .border(
                1.dp,
                if (hasActive) HermesColors.Online.copy(alpha = 0.45f) else HermesColors.Border,
                RoundedCornerShape(14.dp),
            ),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clickable { expanded = !expanded }
                .padding(start = 14.dp, end = 6.dp, top = 11.dp, bottom = 11.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Icon(
                imageVector = Icons.Default.Folder,
                contentDescription = null,
                tint = if (hasActive) HermesColors.Online else HermesColors.Midground,
                modifier = Modifier.size(20.dp),
            )
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                    Text(
                        text = card.project.name,
                        color = HermesColors.TextPrimary,
                        style = MaterialTheme.typography.bodyLarge.copy(fontSize = 15.sp),
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    if (isMacSynced) {
                        Icon(Icons.Default.CloudDone, null, tint = HermesColors.Online, modifier = Modifier.size(13.dp))
                    }
                }
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    val tokenSuffix = if (projectTotalTokens > 0L) {
                        " · 🪙 ${SessionTelemetryFormat.compactTokens(projectTotalTokens, en)}"
                    } else ""
                    Text(
                        text = "${card.project.domain} · ${card.sessions.size} ${S.t2("oturum", "chats")}$tokenSuffix",
                        color = HermesColors.TextMuted,
                        style = MaterialTheme.typography.labelSmall,
                    )
                    if (card.activeJobCount > 0) {
                        Text(
                            text = "● ${card.activeJobCount} ${S.t2("aktif", "active")}",
                            color = HermesColors.Online,
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.SemiBold,
                        )
                    }
                }
            }
            IconButton(onClick = onStartProjectChat, modifier = Modifier.size(36.dp)) {
                Icon(Icons.Default.Add, S.t2("Yeni sohbet", "New chat"), tint = HermesColors.Midground, modifier = Modifier.size(19.dp))
            }
            Icon(
                imageVector = if (expanded) Icons.Default.ExpandLess else Icons.Default.ExpandMore,
                contentDescription = null,
                tint = HermesColors.TextMuted,
                modifier = Modifier.padding(end = 6.dp).size(20.dp),
            )
        }

        AnimatedVisibility(visible = expanded) {
            Column(Modifier.fillMaxWidth()) {
                HorizontalDivider(color = HermesColors.Border.copy(alpha = 0.5f), thickness = 0.5.dp)
                if (card.subProjects.isNotEmpty()) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState())
                            .padding(horizontal = 12.dp, vertical = 8.dp),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        card.subProjects.forEach { sub ->
                            Surface(
                                onClick = { onStartSubProjectChat(sub) },
                                shape = RoundedCornerShape(10.dp),
                                color = HermesColors.SurfaceDim,
                                modifier = Modifier.border(1.dp, HermesColors.Border, RoundedCornerShape(10.dp)),
                            ) {
                                Text(
                                    text = "↳ ${sub.name}",
                                    color = HermesColors.TextSecondary,
                                    style = MaterialTheme.typography.labelSmall,
                                    modifier = Modifier.padding(horizontal = 9.dp, vertical = 5.dp),
                                )
                            }
                        }
                    }
                }

                if (card.sessions.isEmpty()) {
                    Text(
                        text = S.t2("Bu projede henüz oturum yok.", "No sessions in this project yet."),
                        color = HermesColors.TextFaint,
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                    )
                } else {
                    card.sessions.take(4).forEachIndexed { idx, row ->
                        CleanSessionRow(
                            row = row,
                            projectName = null,
                            messageCount = messageCountOf(row),
                            busy = busyOf(row),
                            speed = speedOf(row),
                            bulkMode = false,
                            selected = false,
                            showDivider = idx < card.sessions.take(4).lastIndex,
                            telemetry = telemetryOf(row),
                            onOpen = { onOpenRow(row) },
                            onToggleSelect = {},
                            onLongPressMenu = { onLongPressRow(row) },
                        )
                    }
                }

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(HermesColors.SurfaceDim.copy(alpha = 0.55f))
                        .padding(horizontal = 12.dp, vertical = 6.dp),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = S.t2("Tümünü Gör ›", "View All ›"),
                        color = HermesColors.Midground,
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.clickable(onClick = onOpenAllInProject).padding(vertical = 4.dp),
                    )
                    Text(
                        text = S.t2("+ Alt Proje", "+ Sub-project"),
                        color = HermesColors.TextSecondary,
                        style = MaterialTheme.typography.labelSmall,
                        modifier = Modifier.clickable(onClick = onCreateSubProject).padding(vertical = 4.dp),
                    )
                    Spacer(Modifier.weight(1f))
                    Text(
                        text = S.t2("Düzenle", "Edit"),
                        color = HermesColors.TextMuted,
                        style = MaterialTheme.typography.labelSmall,
                        modifier = Modifier.clickable(onClick = onEditProject).padding(vertical = 4.dp),
                    )
                }
            }
        }
    }
}

/**
 * Uzun basma ile açılan modern, parmak dostu Alt Eylem Sayfası (`ModalBottomSheet`).
 * Kartların üzerine kalabalık düğmeler yığmak yerine tüm ileri işlemler burada toplanır.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun SessionActionBottomSheet(
    row: DrawerRow,
    projectName: String?,
    busy: Boolean,
    telemetry: SessionTelemetrySnapshot? = null,
    onDismiss: () -> Unit,
    onQuickCommand: () -> Unit,
    onBranch: () -> Unit,
    onAssignProject: () -> Unit,
    onAutoName: () -> Unit,
    onTogglePin: () -> Unit,
    onRename: () -> Unit,
    onCzip: () -> Unit,
    onArchive: () -> Unit,
    onStop: () -> Unit,
    onDelete: () -> Unit,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = HermesColors.Surface,
        contentColor = HermesColors.TextPrimary,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp)
                .padding(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    text = displayLabel(row.title),
                    color = HermesColors.TextPrimary,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                val sub = listOfNotNull(
                    projectName?.let { "📁 $it" },
                    if (busy) S.t2("● Şu an çalışıyor", "● Running now") else null,
                ).joinToString(" · ")
                if (sub.isNotBlank()) {
                    Text(
                        text = sub,
                        color = if (busy) HermesColors.Online else HermesColors.TextMuted,
                        style = MaterialTheme.typography.labelMedium,
                    )
                }
                val en = S.lang == Lang.EN
                val opLine = SessionTelemetryFormat.activeOperationText(telemetry, busy = busy, en = en)
                if (!opLine.isNullOrBlank()) {
                    Text(
                        text = opLine,
                        color = if (busy) HermesColors.Online else HermesColors.Busy,
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.SemiBold,
                    )
                }
                if (telemetry != null && telemetry.hasAnyTelemetry) {
                    Spacer(Modifier.height(4.dp))
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(10.dp))
                            .background(HermesColors.SurfaceCard)
                            .border(1.dp, HermesColors.Border, RoundedCornerShape(10.dp))
                            .padding(horizontal = 12.dp, vertical = 8.dp),
                        verticalArrangement = Arrangement.spacedBy(3.dp),
                    ) {
                        val line1 = buildList {
                            add(S.t2("↑ Girdi: ", "↑ Input: ") + SessionTelemetryFormat.exactTokens(telemetry.inputTokens, en))
                            add(S.t2("↓ Çıktı: ", "↓ Output: ") + SessionTelemetryFormat.exactTokens(telemetry.outputTokens, en))
                        }.joinToString("  ·  ")
                        Text(line1, color = HermesColors.TextPrimary, style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Medium)
                        val extras = buildList {
                            if (telemetry.cacheReadTokens > 0L) {
                                val hit = telemetry.cacheHitPercent?.let { " (%$it)" }.orEmpty()
                                add(S.t2("⚡ Önbellek: ", "⚡ Cache: ") + SessionTelemetryFormat.compactTokens(telemetry.cacheReadTokens, en) + hit)
                            }
                            if (telemetry.reasoningTokens > 0L) {
                                add(S.t2("🧠 Düşünme: ", "🧠 Reasoning: ") + SessionTelemetryFormat.compactTokens(telemetry.reasoningTokens, en))
                            }
                            if (telemetry.toolCallCount > 0) {
                                add(S.t2("🔧 ${telemetry.toolCallCount} işlem", "🔧 ${telemetry.toolCallCount} ops"))
                            }
                            SessionTelemetryFormat.formatCostUsd(telemetry.costUsd)?.let { add(it) }
                        }.joinToString(" · ")
                        if (extras.isNotBlank()) {
                            Text(extras, color = HermesColors.TextMuted, style = MaterialTheme.typography.labelSmall)
                        }
                    }
                }
            }

            // 2x2 Hızlı Komuta Kutuları
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                SheetQuickTile(
                    icon = Icons.Default.Bolt,
                    label = S.t2("Hızlı Emir", "Command"),
                    tint = HermesColors.Online,
                    modifier = Modifier.weight(1f),
                    onClick = { onDismiss(); onQuickCommand() },
                )
                SheetQuickTile(
                    icon = Icons.AutoMirrored.Filled.CallSplit,
                    label = S.t2("Alt Dal Aç", "Sub-branch"),
                    tint = HermesColors.Midground,
                    modifier = Modifier.weight(1f),
                    onClick = { onDismiss(); onBranch() },
                )
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                SheetQuickTile(
                    icon = Icons.Default.Folder,
                    label = S.t2("Projeye Ata", "Assign Project"),
                    tint = HermesColors.Midground,
                    modifier = Modifier.weight(1f),
                    onClick = { onDismiss(); onAssignProject() },
                )
                SheetQuickTile(
                    icon = Icons.Default.Edit,
                    label = S.t2("✨ Akıllı Adlandır", "✨ Smart Name"),
                    tint = HermesColors.TextPrimary,
                    modifier = Modifier.weight(1f),
                    onClick = { onDismiss(); onAutoName() },
                )
            }

            HorizontalDivider(color = HermesColors.Border.copy(alpha = 0.6f))

            if (busy) {
                SheetActionRow(
                    icon = Icons.Default.Stop,
                    label = S.t2("Aktif İşlemi Durdur", "Stop Active Turn"),
                    tint = HermesColors.Danger,
                    onClick = { onDismiss(); onStop() },
                )
            }
            SheetActionRow(
                icon = Icons.Default.PushPin,
                label = if (row.pinned) S.t2("Sabitlemeyi kaldır", "Unpin") else S.t2("Üste sabitle", "Pin to top"),
                onClick = { onDismiss(); onTogglePin() },
            )
            SheetActionRow(
                icon = Icons.Default.Edit,
                label = S.t2("Elle yeniden adlandır", "Rename manually"),
                onClick = { onDismiss(); onRename() },
            )
            SheetActionRow(
                icon = Icons.Default.Compress,
                label = S.t2("Czip ile yeni oturumda sürdür", "Continue lean with czip"),
                onClick = { onDismiss(); onCzip() },
            )
            SheetActionRow(
                icon = Icons.Default.FolderOpen,
                label = S.t2("Arşivle", "Archive"),
                onClick = { onDismiss(); onArchive() },
            )
            SheetActionRow(
                icon = Icons.Default.Delete,
                label = S.t2("Oturumu sil", "Delete session"),
                tint = HermesColors.Danger,
                onClick = { onDismiss(); onDelete() },
            )
        }
    }
}

@Composable
private fun SheetQuickTile(
    icon: ImageVector,
    label: String,
    tint: Color,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(12.dp),
        color = HermesColors.SurfaceCard,
        modifier = modifier.border(1.dp, HermesColors.Border, RoundedCornerShape(12.dp)),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Icon(icon, contentDescription = null, tint = tint, modifier = Modifier.size(18.dp))
            Text(
                text = label,
                color = HermesColors.TextPrimary,
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun SheetActionRow(
    icon: ImageVector,
    label: String,
    tint: Color = HermesColors.TextPrimary,
    onClick: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 8.dp, vertical = 11.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Icon(icon, contentDescription = null, tint = tint, modifier = Modifier.size(19.dp))
        Text(
            text = label,
            color = tint,
            style = MaterialTheme.typography.bodyMedium,
            fontWeight = FontWeight.Medium,
        )
    }
}

/**
 * Üstteki `[≡]` Filtre düğmesine basılınca açılan düzenli Filtre & Araçlar alt sayfası
 * (Resmî Hermes uygulamasındaki `[Filters]` akışına birebir uyumlu).
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun HomeFilterBottomSheet(
    filter: HomeFilter,
    filterCounts: Map<HomeFilter, Int>,
    unassignedOnly: Boolean,
    unassignedCount: Int,
    selectedDomain: String,
    selectedProjectId: String?,
    projects: List<ProjectEntity>,
    bulkMode: Boolean,
    projectsSyncing: Boolean,
    onSelectFilter: (HomeFilter) -> Unit,
    onSelectUnassigned: (Boolean) -> Unit,
    onSelectDomain: (String) -> Unit,
    onSelectProject: (String?) -> Unit,
    onToggleBulkMode: () -> Unit,
    onCreateProject: () -> Unit,
    onSyncProjects: () -> Unit,
    onOpenWeb: (() -> Unit)?,
    onOpenServers: () -> Unit,
    onResetAll: () -> Unit,
    onDismiss: () -> Unit,
) {
    val en = S.lang == Lang.EN
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = HermesColors.Surface,
        contentColor = HermesColors.TextPrimary,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp)
                .padding(bottom = 26.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Row(
                Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(
                    text = S.t2("Filtreler ve Düzen", "Filters & Tools"),
                    color = HermesColors.TextPrimary,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                )
                Text(
                    text = S.t2("Sıfırla", "Reset"),
                    color = HermesColors.Midground,
                    style = MaterialTheme.typography.labelLarge,
                    modifier = Modifier.clickable { onResetAll(); onDismiss() }.padding(6.dp),
                )
            }

            // 1. Durum Süzgeci
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(
                    text = S.t2("Oturum Durumu", "Session Status"),
                    color = HermesColors.TextMuted,
                    style = MaterialTheme.typography.labelMedium,
                )
                Row(
                    Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(7.dp),
                ) {
                    HomeFilter.entries.forEach { f ->
                        val n = filterCounts[f] ?: 0
                        val lbl = (if (en) f.labelEn else f.labelTr) + if (n > 0) " ($n)" else ""
                        SheetChoiceChip(
                            label = lbl,
                            selected = filter == f && !unassignedOnly,
                            onClick = {
                                onSelectUnassigned(false)
                                onSelectFilter(f)
                                onDismiss()
                            },
                        )
                    }
                    if (unassignedCount > 0) {
                        SheetChoiceChip(
                            label = S.t2("📥 Projesiz ($unassignedCount)", "📥 Unfiled ($unassignedCount)"),
                            selected = unassignedOnly,
                            onClick = {
                                onSelectFilter(HomeFilter.All)
                                onSelectUnassigned(!unassignedOnly)
                                onDismiss()
                            },
                        )
                    }
                }
            }

            // 2. Alanlar
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(
                    text = S.t2("Alanlar", "Domains"),
                    color = HermesColors.TextMuted,
                    style = MaterialTheme.typography.labelMedium,
                )
                Row(
                    Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(7.dp),
                ) {
                    (listOf(PROJECT_DOMAIN_ALL) + PROJECT_DOMAINS).forEach { dom ->
                        SheetChoiceChip(
                            label = dom,
                            selected = selectedDomain.equals(dom, ignoreCase = true) && selectedProjectId == null,
                            onClick = {
                                onSelectDomain(dom)
                                onDismiss()
                            },
                        )
                    }
                }
            }

            // 3. Projeler
            if (projects.isNotEmpty()) {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        text = S.t2("Proje Filtresi", "Project Filter"),
                        color = HermesColors.TextMuted,
                        style = MaterialTheme.typography.labelMedium,
                    )
                    Row(
                        Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(7.dp),
                    ) {
                        SheetChoiceChip(
                            label = S.t2("Tümü", "All"),
                            selected = selectedProjectId == null,
                            onClick = { onSelectProject(null); onDismiss() },
                        )
                        projects.forEach { p ->
                            SheetChoiceChip(
                                label = if (p.parentProjectId != null) "↳ ${p.name}" else "📁 ${p.name}",
                                selected = selectedProjectId == p.id,
                                onClick = { onSelectProject(p.id); onDismiss() },
                            )
                        }
                    }
                }
            }

            HorizontalDivider(color = HermesColors.Border.copy(alpha = 0.6f))

            // 4. Araçlar
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                SheetActionRow(
                    icon = Icons.Default.Checklist,
                    label = if (bulkMode) S.t2("Toplu proje atamayı kapat", "Exit bulk project assign")
                    else S.t2("Toplu projeye ata (çoklu seçim)", "Bulk assign sessions to project"),
                    tint = if (bulkMode) HermesColors.Midground else HermesColors.TextPrimary,
                    onClick = { onToggleBulkMode(); onDismiss() },
                )
                SheetActionRow(
                    icon = Icons.Default.Add,
                    label = S.t2("Yeni proje oluştur", "Create new project"),
                    onClick = { onDismiss(); onCreateProject() },
                )
                SheetActionRow(
                    icon = Icons.Default.Refresh,
                    label = if (projectsSyncing) S.t2("Mac ile eşitleniyor…", "Syncing with Mac…")
                    else S.t2("Projeleri Mac ile eşitle", "Sync projects with Mac"),
                    onClick = { onSyncProjects(); onDismiss() },
                )
                if (onOpenWeb != null) {
                    SheetActionRow(
                        icon = Icons.Default.Language,
                        label = S.t2("Web arayüzünü aç", "Open Web interface"),
                        onClick = { onDismiss(); onOpenWeb() },
                    )
                }
                SheetActionRow(
                    icon = Icons.Default.Dns,
                    label = S.t2("Sunucular ve bağlantı", "Servers & connection"),
                    onClick = { onDismiss(); onOpenServers() },
                )
            }
        }
    }
}

@Composable
private fun SheetChoiceChip(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
) {
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(16.dp),
        color = if (selected) HermesColors.Midground else HermesColors.SurfaceCard,
        modifier = Modifier.border(
            1.dp,
            if (selected) HermesColors.Midground else HermesColors.Border,
            RoundedCornerShape(16.dp),
        ),
    ) {
        Text(
            text = label,
            color = if (selected) HermesColors.OnAccent else HermesColors.TextSecondary,
            style = MaterialTheme.typography.labelMedium,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp),
        )
    }
}

@Composable
private fun SectionMiniHeader(title: String, accent: Color) {
    Text(
        text = title,
        color = accent,
        style = MaterialTheme.typography.labelMedium,
        fontWeight = FontWeight.SemiBold,
        modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp),
    )
}

/** Resmî uygulamadaki gibi ultra-kısa zaman damgası (`şimdi`, `5d`, `2s`, `3g`, `2h`). */
internal fun compactTimeAgo(epochSeconds: Double, en: Boolean = false): String {
    if (epochSeconds <= 0.0) return ""
    val diffSec = ((System.currentTimeMillis() / 1000L) - epochSeconds.toLong()).coerceAtLeast(0L)
    return when {
        diffSec < 60L -> if (en) "now" else "şimdi"
        diffSec < 3_600L -> "${diffSec / 60L}" + if (en) "m" else "d"
        diffSec < 86_400L -> "${diffSec / 3_600L}" + if (en) "h" else "s"
        diffSec < 7 * 86_400L -> "${diffSec / 86_400L}" + if (en) "d" else "g"
        diffSec < 30 * 86_400L -> "${diffSec / (7 * 86_400L)}" + if (en) "w" else "h"
        else -> "${diffSec / (30 * 86_400L)}" + if (en) "mo" else "ay"
    }
}
