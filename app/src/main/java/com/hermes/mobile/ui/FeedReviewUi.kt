package com.hermes.mobile.ui

import androidx.compose.animation.core.animate
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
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
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material.icons.filled.Science
import androidx.compose.material.icons.filled.ThumbDown
import androidx.compose.material.icons.filled.ThumbUp
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import com.hermes.mobile.data.DevStage
import com.hermes.mobile.data.FeedCardItem
import com.hermes.mobile.data.FeedDecision
import com.hermes.mobile.data.FeedDecisionKind
import com.hermes.mobile.data.FeedDecisionLogic
import com.hermes.mobile.data.FeedTopics
import com.hermes.mobile.ui.theme.HermesColors
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.roundToInt

/** Akış çalışma alanının görünümleri. */
enum class FeedWorkspace { Review, Dev, Follow, List }

/** "Hermes'te dene" düğmesinin sohbete gönderdiği istem. */
internal fun buildTryInHermesPrompt(item: FeedCardItem): String = buildString {
    appendLine("[Hermes gelişim fikri] X'te kaydettiğim bir şeyi Hermes'te denemek istiyorum.")
    item.aiTriage?.whatItDoes?.takeIf { it.isNotBlank() }?.let { appendLine("Ne yapıyor: $it") }
    item.aiTriage?.action?.takeIf { it.isNotBlank() }?.let { appendLine("İlk değerlendirmedeki adım: $it") }
    if (item.summary.isNotBlank()) appendLine("Gönderi: ${item.summary.take(1200)}")
    if (item.sourceUrl.isNotBlank()) appendLine("Kaynak: ${item.sourceUrl}")
    appendLine()
    append("Bizim kurulumda (Mac mini'de Hermes, Spark'ta yerel modeller, telefondan yönetim) bunu nasıl deneriz? ")
    append("Önce kısa bir plan ve riskleri çıkar, hiçbir şeyi kurmadan veya değiştirmeden önce bana sor.")
}

/** Takipteki bir şey için "yeni gelişme var mı" kontrol istemi. */
internal fun buildFollowCheckPrompt(item: FeedCardItem): String = buildString {
    appendLine("[Takip kontrolü] Bir süre önce X'te takibe aldığım şu konuda yeni bir sürüm ya da gelişme var mı?")
    item.aiTriage?.whatItDoes?.takeIf { it.isNotBlank() }?.let { appendLine("Konu: $it") }
    if (item.summary.isNotBlank()) appendLine("Gönderi: ${item.summary.take(1000)}")
    if (item.sourceUrl.isNotBlank()) appendLine("Kaynak: ${item.sourceUrl}")
    appendLine()
    append("Kısa yaz: ne değişti, bizim işimize yarar mı, yararsa ilk adım ne.")
}

@Composable
fun FeedWorkspacePills(
    workspace: FeedWorkspace,
    pendingCount: Int,
    devCount: Int,
    followCount: Int,
    followDue: Int,
    onSelect: (FeedWorkspace) -> Unit,
) {
    Row(
        Modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState())
            .padding(horizontal = 12.dp, vertical = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        FeedSegmentPill(
            label = "Değerlendir" + if (pendingCount > 0) " $pendingCount" else "",
            selected = workspace == FeedWorkspace.Review,
            onClick = { onSelect(FeedWorkspace.Review) },
        )
        FeedSegmentPill(
            label = "Hermes gelişim" + if (devCount > 0) " $devCount" else "",
            selected = workspace == FeedWorkspace.Dev,
            onClick = { onSelect(FeedWorkspace.Dev) },
        )
        FeedSegmentPill(
            label = "Takip" + when {
                followDue > 0 -> " $followDue!"
                followCount > 0 -> " $followCount"
                else -> ""
            },
            selected = workspace == FeedWorkspace.Follow,
            onClick = { onSelect(FeedWorkspace.Follow) },
        )
        FeedSegmentPill(
            label = "Listeler",
            selected = workspace == FeedWorkspace.List,
            onClick = { onSelect(FeedWorkspace.List) },
        )
    }
}

// ── Değerlendir: kaydırmalı kart yığını ─────────────────────────────────────

@Composable
fun FeedReviewDeck(
    pending: List<FeedCardItem>,
    scanning: Boolean,
    nightSummary: String,
    onDecide: (FeedCardItem, FeedDecisionKind) -> Unit,
    onOpenSource: (String) -> Unit,
    onScanNow: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var topicFilter by rememberSaveable { mutableStateOf("") }
    val topicCounts = remember(pending) {
        pending.groupingBy { it.aiTriage?.topic.orEmpty() }.eachCount()
    }
    val shown = if (topicFilter.isBlank()) pending else pending.filter { it.aiTriage?.topic == topicFilter }

    Column(modifier.fillMaxSize()) {
        if (topicCounts.keys.any { it.isNotBlank() }) {
            Row(
                Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState())
                    .padding(horizontal = 12.dp, vertical = 2.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                TopicChip("Tümü ${pending.size}", topicFilter.isBlank()) { topicFilter = "" }
                FeedTopics.labels.forEach { (key, label) ->
                    val n = topicCounts[key] ?: 0
                    if (n > 0) TopicChip("$label $n", topicFilter == key) { topicFilter = key }
                }
            }
        }

        val item = shown.firstOrNull()
        if (item == null) {
            Column(
                Modifier
                    .fillMaxWidth()
                    .weight(1f)
                    .padding(24.dp),
                verticalArrangement = Arrangement.Center,
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Text(
                    if (topicFilter.isBlank()) "Değerlendirilecek X kaydı kalmadı" else "Bu konuda bekleyen kayıt yok",
                    color = HermesColors.TextPrimary,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                )
                Spacer(Modifier.height(6.dp))
                Text(
                    nightSummary.ifBlank {
                        "Telefon gece şarjdayken ve ev Wi-Fi'ındayken X kayıtlarını kendisi çeker."
                    },
                    color = HermesColors.TextMuted,
                    style = MaterialTheme.typography.bodySmall,
                )
                Spacer(Modifier.height(12.dp))
                TextButton(onClick = onScanNow, enabled = !scanning) {
                    Text(if (scanning) "Çekiliyor…" else "Şimdi çek", color = HermesColors.Midground, fontWeight = FontWeight.SemiBold)
                }
            }
            return@Column
        }

        Text(
            "${shown.size} kayıt · sağa işe yarar, sola yaramaz, yukarı takip, aşağı sonra, uzun bas Hermes gelişim",
            color = HermesColors.TextMuted,
            style = MaterialTheme.typography.labelSmall,
            maxLines = 2,
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
        )
        Box(
            Modifier
                .fillMaxWidth()
                .weight(1f)
                .padding(horizontal = 12.dp, vertical = 6.dp),
        ) {
            SwipeDecisionCard(
                item = item,
                onDecide = { kind -> onDecide(item, kind) },
                onOpenSource = onOpenSource,
                modifier = Modifier.fillMaxSize(),
            )
        }
        Row(
            Modifier
                .fillMaxWidth()
                .padding(horizontal = 8.dp, vertical = 6.dp),
            horizontalArrangement = Arrangement.SpaceEvenly,
        ) {
            DecisionButton(Icons.Default.ThumbDown, "Yaramaz", HermesColors.Danger) { onDecide(item, FeedDecisionKind.NOT_USEFUL) }
            DecisionButton(Icons.Default.Schedule, "Sonra", HermesColors.TextSecondary) { onDecide(item, FeedDecisionKind.LATER) }
            DecisionButton(Icons.Default.Visibility, "Takip", HermesColors.Busy) { onDecide(item, FeedDecisionKind.FOLLOW) }
            DecisionButton(Icons.Default.Science, "Gelişim", HermesColors.Midground) { onDecide(item, FeedDecisionKind.HERMES_DEV) }
            DecisionButton(Icons.Default.ThumbUp, "İşe yarar", HermesColors.Online) { onDecide(item, FeedDecisionKind.USEFUL) }
        }
    }
}

@Composable
private fun TopicChip(label: String, selected: Boolean, onClick: () -> Unit) {
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(14.dp),
        color = if (selected) HermesColors.Midground.copy(alpha = 0.18f) else HermesColors.SurfaceDim,
        border = androidx.compose.foundation.BorderStroke(1.dp, if (selected) HermesColors.Midground else HermesColors.Border),
    ) {
        Text(
            label,
            color = if (selected) HermesColors.Midground else HermesColors.TextSecondary,
            style = MaterialTheme.typography.labelSmall,
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
        )
    }
}

@Composable
private fun DecisionButton(icon: ImageVector, label: String, tint: Color, onClick: () -> Unit) {
    Surface(onClick = onClick, shape = RoundedCornerShape(12.dp), color = Color.Transparent) {
        Column(
            Modifier.padding(horizontal = 6.dp, vertical = 4.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Icon(icon, contentDescription = label, tint = tint, modifier = Modifier.size(24.dp))
            Text(label, color = HermesColors.TextSecondary, style = MaterialTheme.typography.labelSmall)
        }
    }
}

private fun verdictText(verdict: String?): String = when (verdict) {
    "EVET" -> "Hermes: işimize yarar"
    "KISMEN" -> "Hermes: belki, takip edilebilir"
    "HAYIR" -> "Hermes: işimize yaramaz"
    else -> "Henüz incelenmedi"
}

@Composable
private fun verdictColor(verdict: String?): Color = when (verdict) {
    "EVET" -> HermesColors.Online
    "KISMEN" -> HermesColors.Busy
    "HAYIR" -> HermesColors.Danger
    else -> HermesColors.TextMuted
}

@Composable
private fun SwipeDecisionCard(
    item: FeedCardItem,
    onDecide: (FeedDecisionKind) -> Unit,
    onOpenSource: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val scope = rememberCoroutineScope()
    var dx by remember(item.id) { mutableFloatStateOf(0f) }
    var dy by remember(item.id) { mutableFloatStateOf(0f) }
    val threshold = with(LocalDensity.current) { 110.dp.toPx() }
    val hint: Pair<String, Color>? = when {
        dx > threshold / 2 && abs(dx) >= abs(dy) -> "İşe yarar" to HermesColors.Online
        dx < -threshold / 2 && abs(dx) >= abs(dy) -> "Yaramaz" to HermesColors.Danger
        dy < -threshold / 2 -> "Takip" to HermesColors.Busy
        dy > threshold / 2 -> "Sonra" to HermesColors.TextSecondary
        else -> null
    }
    val triage = item.aiTriage

    Surface(
        modifier = modifier
            .offset { IntOffset(dx.roundToInt(), dy.roundToInt()) }
            .graphicsLayer { rotationZ = dx / 60f }
            .border(1.dp, hint?.second ?: HermesColors.Border, RoundedCornerShape(18.dp))
            .pointerInput(item.id) {
                detectDragGestures(
                    onDragEnd = {
                        val kind = when {
                            abs(dx) >= abs(dy) && dx > threshold -> FeedDecisionKind.USEFUL
                            abs(dx) >= abs(dy) && dx < -threshold -> FeedDecisionKind.NOT_USEFUL
                            dy < -threshold -> FeedDecisionKind.FOLLOW
                            dy > threshold -> FeedDecisionKind.LATER
                            else -> null
                        }
                        if (kind != null) {
                            onDecide(kind)
                        } else {
                            scope.launch { animate(dx, 0f) { v, _ -> dx = v } }
                            scope.launch { animate(dy, 0f) { v, _ -> dy = v } }
                        }
                    },
                    onDragCancel = {
                        dx = 0f
                        dy = 0f
                    },
                ) { change, drag ->
                    change.consume()
                    dx += drag.x
                    dy += drag.y
                }
            }
            .pointerInput(item.id) {
                detectTapGestures(onLongPress = { onDecide(FeedDecisionKind.HERMES_DEV) })
            },
        shape = RoundedCornerShape(18.dp),
        color = HermesColors.SurfaceCard,
    ) {
        Column(
            Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    listOf(item.author, item.handle).filter { it.isNotBlank() }.joinToString(" "),
                    color = HermesColors.TextSecondary,
                    style = MaterialTheme.typography.labelMedium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                val topic = FeedTopics.label(triage?.topic.orEmpty())
                if (topic.isNotBlank()) {
                    Text(
                        topic,
                        color = HermesColors.Midground,
                        style = MaterialTheme.typography.labelSmall,
                        modifier = Modifier
                            .background(HermesColors.Midground.copy(alpha = 0.14f), RoundedCornerShape(8.dp))
                            .padding(horizontal = 8.dp, vertical = 3.dp),
                    )
                }
            }
            if (hint != null) {
                Text(hint.first, color = hint.second, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
            }
            Text(
                triage?.whatItDoes?.takeIf { it.isNotBlank() } ?: item.title,
                color = HermesColors.TextPrimary,
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
            )
            Text(
                verdictText(triage?.verdict),
                color = verdictColor(triage?.verdict),
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.SemiBold,
            )
            if (!triage?.comment.isNullOrBlank()) {
                Text(triage!!.comment, color = HermesColors.TextPrimary, style = MaterialTheme.typography.bodyMedium)
            }
            if (!triage?.action.isNullOrBlank()) {
                Text("Önerilen adım: ${triage!!.action}", color = HermesColors.TextSecondary, style = MaterialTheme.typography.bodySmall)
            }
            if (item.summary.isNotBlank()) {
                Text(
                    item.summary,
                    color = HermesColors.TextSecondary,
                    style = MaterialTheme.typography.bodySmall,
                    maxLines = 10,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            if (item.imageUrls.isNotEmpty() || item.mediaType != "none") {
                Text(
                    when (item.mediaType) {
                        "video" -> "Videolu gönderi"
                        "gif" -> "GIF'li gönderi"
                        else -> "Görselli gönderi"
                    },
                    color = HermesColors.TextMuted,
                    style = MaterialTheme.typography.labelSmall,
                )
            }
            if (item.sourceUrl.isNotBlank()) {
                TextButton(onClick = { onOpenSource(item.sourceUrl) }, contentPadding = PaddingValues(0.dp)) {
                    Icon(Icons.AutoMirrored.Filled.OpenInNew, contentDescription = null, tint = HermesColors.Midground, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.size(6.dp))
                    Text("X'te aç", color = HermesColors.Midground, style = MaterialTheme.typography.labelMedium)
                }
            }
        }
    }
}

// ── Hermes gelişim panosu ───────────────────────────────────────────────────

@Composable
fun FeedDevBoard(
    board: Map<DevStage, List<Pair<FeedCardItem, FeedDecision>>>,
    onAdvance: (FeedCardItem) -> Unit,
    onTry: (FeedCardItem) -> Unit,
    onRemove: (FeedCardItem) -> Unit,
    onOpenSource: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    var stage by rememberSaveable { mutableStateOf(DevStage.IDEA) }
    Column(modifier.fillMaxSize()) {
        Row(
            Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState())
                .padding(horizontal = 12.dp, vertical = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            DevStage.entries.forEach { s ->
                TopicChip("${s.label} ${board[s].orEmpty().size}", stage == s) { stage = s }
            }
        }
        val rows = board[stage].orEmpty()
        if (rows.isEmpty()) {
            Text(
                if (board.values.all { it.isEmpty() }) {
                    "Hermes gelişim panosu boş. Değerlendirirken bir karta uzun basınca buraya gelir."
                } else "Bu sütunda madde yok.",
                color = HermesColors.TextMuted,
                style = MaterialTheme.typography.bodySmall,
                modifier = Modifier.padding(24.dp),
            )
            return@Column
        }
        LazyColumn(
            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            items(rows, key = { it.first.id }) { (item, decision) ->
                WorkspaceRowCard(item = item, onOpenSource = onOpenSource) {
                    if ((decision.devStage ?: DevStage.IDEA) != DevStage.APPLIED) {
                        TextButton(onClick = { onAdvance(item) }) {
                            Text(
                                "→ " + (decision.devStage ?: DevStage.IDEA).next().label,
                                color = HermesColors.Midground,
                                style = MaterialTheme.typography.labelMedium,
                            )
                        }
                    }
                    TextButton(onClick = { onTry(item) }) {
                        Text("Hermes'te dene", color = HermesColors.Online, style = MaterialTheme.typography.labelMedium)
                    }
                    TextButton(onClick = { onRemove(item) }) {
                        Text("Kitaplığa al", color = HermesColors.TextMuted, style = MaterialTheme.typography.labelMedium)
                    }
                }
            }
        }
    }
}

// ── Takip listesi ───────────────────────────────────────────────────────────

@Composable
fun FeedFollowList(
    rows: List<Pair<FeedCardItem, FeedDecision>>,
    nowMs: Long,
    onCheck: (FeedCardItem) -> Unit,
    onSnooze: (FeedCardItem) -> Unit,
    onRemove: (FeedCardItem) -> Unit,
    onOpenSource: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    if (rows.isEmpty()) {
        Text(
            "Takip listesi boş. Değerlendirirken kartı yukarı kaydırınca buraya gelir; 10 gün sonra kontrol zamanı gelir.",
            color = HermesColors.TextMuted,
            style = MaterialTheme.typography.bodySmall,
            modifier = modifier.padding(24.dp),
        )
        return
    }
    LazyColumn(
        modifier = modifier.fillMaxSize(),
        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        items(rows, key = { it.first.id }) { (item, decision) ->
            val due = decision.followUpAt in 1..nowMs
            val daysLeft = ((decision.followUpAt - nowMs) / FeedDecisionLogic.DAY_MS).coerceAtLeast(0)
            WorkspaceRowCard(
                item = item,
                onOpenSource = onOpenSource,
                status = if (due) "Kontrol zamanı geldi" else "$daysLeft gün sonra kontrol",
                statusColor = if (due) HermesColors.Busy else HermesColors.TextMuted,
            ) {
                TextButton(onClick = { onCheck(item) }) {
                    Text("Hermes kontrol etsin", color = HermesColors.Online, style = MaterialTheme.typography.labelMedium)
                }
                TextButton(onClick = { onSnooze(item) }) {
                    Text("10 gün ertele", color = HermesColors.Midground, style = MaterialTheme.typography.labelMedium)
                }
                TextButton(onClick = { onRemove(item) }) {
                    Text("Kitaplığa al", color = HermesColors.TextMuted, style = MaterialTheme.typography.labelMedium)
                }
            }
        }
    }
}

@Composable
private fun WorkspaceRowCard(
    item: FeedCardItem,
    onOpenSource: (String) -> Unit,
    status: String = "",
    statusColor: Color = Color.Unspecified,
    actions: @Composable () -> Unit,
) {
    Surface(
        shape = RoundedCornerShape(14.dp),
        color = HermesColors.SurfaceCard,
        modifier = Modifier
            .fillMaxWidth()
            .border(1.dp, HermesColors.Border, RoundedCornerShape(14.dp)),
    ) {
        Column(Modifier.padding(horizontal = 14.dp, vertical = 10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            if (status.isNotBlank()) {
                Text(status, color = statusColor, style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.SemiBold)
            }
            Text(
                item.aiTriage?.whatItDoes?.takeIf { it.isNotBlank() } ?: item.title,
                color = HermesColors.TextPrimary,
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.SemiBold,
                maxLines = 3,
                overflow = TextOverflow.Ellipsis,
            )
            item.aiTriage?.action?.takeIf { it.isNotBlank() }?.let {
                Text(it, color = HermesColors.TextSecondary, style = MaterialTheme.typography.bodySmall, maxLines = 3, overflow = TextOverflow.Ellipsis)
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    item.handle,
                    color = HermesColors.TextMuted,
                    style = MaterialTheme.typography.labelSmall,
                    modifier = Modifier
                        .weight(1f)
                        .pointerInput(item.id) {
                            detectTapGestures(onTap = { if (item.sourceUrl.isNotBlank()) onOpenSource(item.sourceUrl) })
                        },
                )
            }
            Row(Modifier.horizontalScroll(rememberScrollState())) { actions() }
        }
    }
}
