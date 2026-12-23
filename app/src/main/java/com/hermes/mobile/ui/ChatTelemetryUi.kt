package com.hermes.mobile.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.hermes.mobile.ChatItem
import com.hermes.mobile.ChatState
import com.hermes.mobile.SpeedFormat
import com.hermes.mobile.StreamMeter
import com.hermes.mobile.ToolState
import com.hermes.mobile.data.LiveTurnPhase
import com.hermes.mobile.data.SessionTelemetryFormat
import com.hermes.mobile.data.SessionTelemetryParser
import com.hermes.mobile.data.SessionTelemetrySnapshot
import com.hermes.mobile.ui.theme.HermesColors
import com.hermes.mobile.ui.theme.MonoTextStyle
import kotlinx.coroutines.flow.StateFlow

/**
 * Açık sohbette Orijinal Hermes durum çubuğu tarzında kompakt
 * **Canlı Token Akışı & Yapılan İşlemler** şeridi.
 *
 * - Ajan çalışırken: anlık çalışan araç/komut (`⚙ terminal · pytest -q`), düşünme/yazma evresi
 *   ve canlı akan token hızı (`+412 tok · ≈29,4 t/s`) + kümülatif oturum tokenları görünür.
 * - Beklemedeyken: oturumun girdi/çıktı tokenları (`🪙 ↑225,9k ↓19,1k`), önbellek okuması (`⚡904,8k`),
 *   düşünme tokenı (`🧠8,8k`), yapılan araç işlemi sayısı (`🔧 56 işlem`) ve bağlam yüzdesi gösterilir.
 * - Şeride dokunmak tam **Token & İşlemler Dökümü** alt sayfasını açar; sağdaki `Akış` düğmesi
 *   sohbet içindeki tüm araç ve düşünce adımlarını tek dokunuşla açıp kapatır.
 */
@Composable
internal fun ChatSessionTelemetryBar(
    state: ChatState,
    speed: StateFlow<StreamMeter.Snapshot?>,
    fullChatFlow: Boolean,
    onToggleFullChatFlow: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
) {
    val speedSnap by speed.collectAsState()
    val toolItems = remember(state.items) { state.items.filterIsInstance<ChatItem.Tool>() }
    val effectiveToolCount = maxOf(state.telemetry.toolCallCount, toolItems.size)
    val telemetry = remember(state.telemetry, effectiveToolCount) {
        if (effectiveToolCount > state.telemetry.toolCallCount) {
            state.telemetry.copy(toolCallCount = effectiveToolCount)
        } else {
            state.telemetry
        }
    }

    val shouldShow = telemetry.hasAnyTelemetry || state.agentBusy || toolItems.isNotEmpty()
    if (!shouldShow) return

    var detailsOpen by remember { mutableStateOf(false) }
    val en = S.lang == Lang.EN
    val sep = if (en) '.' else ','
    val liveStream = speedSnap?.takeIf { it.active && !it.finished }

    val activeOpLabel = remember(telemetry, toolItems, state.agentBusy, en) {
        val runningTool = toolItems.lastOrNull { it.state == ToolState.Running }
        if (runningTool != null) {
            val preview = SessionTelemetryParser.compactDetailPreview(runningTool.detail, maxLen = 42)
            if (!preview.isNullOrBlank() && !preview.equals(runningTool.name, ignoreCase = true)) {
                "⚙ ${runningTool.name} · $preview"
            } else {
                "⚙ ${runningTool.name}"
            }
        } else {
            SessionTelemetryFormat.activeOperationText(telemetry, busy = state.agentBusy, en = en)
        }
    }

    val primaryText = buildString {
        if (state.agentBusy) {
            when {
                !activeOpLabel.isNullOrBlank() -> append(activeOpLabel)
                liveStream != null -> {
                    val phaseTag = if (liveStream.phase == StreamMeter.PHASE_THINKING) {
                        if (en) "💭 thinking" else "💭 düşünüyor"
                    } else {
                        if (en) "✍ streaming" else "✍ yazıyor"
                    }
                    val rate = SpeedFormat.rate(liveStream.tokensPerSecond, sep)
                    val deltaTok = SpeedFormat.compactTokens(liveStream.tokens, sep)
                    append("$phaseTag · +$deltaTok tok (≈$rate t/s)")
                }
                else -> append(if (en) "💭 Processing…" else "💭 İşleniyor…")
            }
            val baseTokens = SessionTelemetryFormat.rowTokenBadge(telemetry, en)
            if (!baseTokens.isNullOrBlank()) {
                append("  ·  ")
                append(baseTokens)
            }
            if (effectiveToolCount > 0 && activeOpLabel.isNullOrBlank()) {
                append(" · 🔧$effectiveToolCount")
            }
        } else {
            val parts = ArrayList<String>(5)
            SessionTelemetryFormat.rowTokenBadge(telemetry, en)?.let { parts += "🪙 $it" }
            if (telemetry.reasoningTokens > 0L && (telemetry.inputTokens > 0L || telemetry.outputTokens > 0L)) {
                parts += "🧠${SessionTelemetryFormat.compactTokens(telemetry.reasoningTokens, en)}"
            }
            SessionTelemetryFormat.rowOpsBadge(telemetry, en = en)?.let { parts += it }
            if (telemetry.contextPercent != null && telemetry.contextPercent > 0) {
                parts += "%${telemetry.contextPercent}"
            }
            SessionTelemetryFormat.formatCostUsd(telemetry.costUsd)?.let { parts += it }
            if (parts.isEmpty() && !activeOpLabel.isNullOrBlank()) {
                parts += activeOpLabel
            }
            append(parts.joinToString(" · "))
        }
    }

    if (primaryText.isBlank()) return

    val barBorderColor = when {
        state.agentBusy && !activeOpLabel.isNullOrBlank() -> HermesColors.Busy.copy(alpha = 0.48f)
        state.agentBusy -> HermesColors.Online.copy(alpha = 0.45f)
        else -> HermesColors.Border.copy(alpha = 0.7f)
    }

    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Surface(
            onClick = { detailsOpen = true },
            shape = RoundedCornerShape(10.dp),
            color = HermesColors.SurfaceDim.copy(alpha = 0.85f),
            modifier = Modifier
                .weight(1f)
                .border(1.dp, barBorderColor, RoundedCornerShape(10.dp)),
        ) {
            Row(
                modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                if (state.agentBusy) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(10.dp),
                        strokeWidth = 1.5.dp,
                        color = if (!activeOpLabel.isNullOrBlank()) HermesColors.Busy else HermesColors.Online,
                    )
                } else {
                    Box(
                        modifier = Modifier
                            .size(6.dp)
                            .clip(CircleShape)
                            .background(HermesColors.Midground.copy(alpha = 0.8f)),
                    )
                }
                Text(
                    text = primaryText,
                    style = MonoTextStyle.copy(fontSize = 11.sp),
                    color = if (state.agentBusy) HermesColors.TextPrimary else HermesColors.TextSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                Icon(
                    imageVector = Icons.Default.ExpandLess,
                    contentDescription = S.t2("Token ve işlem detayı", "Token and operation details"),
                    tint = HermesColors.TextFaint,
                    modifier = Modifier.size(14.dp),
                )
            }
        }

        Surface(
            onClick = { onToggleFullChatFlow(!fullChatFlow) },
            shape = RoundedCornerShape(10.dp),
            color = if (fullChatFlow) HermesColors.Midground.copy(alpha = 0.18f) else HermesColors.SurfaceDim.copy(alpha = 0.85f),
            modifier = Modifier.border(
                1.dp,
                if (fullChatFlow) HermesColors.Midground.copy(alpha = 0.55f) else HermesColors.Border.copy(alpha = 0.7f),
                RoundedCornerShape(10.dp),
            ),
        ) {
            Text(
                text = if (fullChatFlow) S.t2("Akış Açık", "Flow On") else S.t2("Akış", "Flow"),
                color = if (fullChatFlow) HermesColors.Midground else HermesColors.TextMuted,
                style = MaterialTheme.typography.labelSmall.copy(fontSize = 11.sp),
                fontWeight = if (fullChatFlow) FontWeight.SemiBold else FontWeight.Medium,
                modifier = Modifier.padding(horizontal = 8.dp, vertical = 5.dp),
            )
        }
    }

    if (detailsOpen) {
        ChatSessionTelemetrySheet(
            telemetry = telemetry,
            liveStream = liveStream,
            agentBusy = state.agentBusy,
            activeOpLabel = activeOpLabel,
            toolItems = toolItems,
            fullChatFlow = fullChatFlow,
            onToggleFullChatFlow = onToggleFullChatFlow,
            onDismiss = { detailsOpen = false },
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ChatSessionTelemetrySheet(
    telemetry: SessionTelemetrySnapshot,
    liveStream: StreamMeter.Snapshot?,
    agentBusy: Boolean,
    activeOpLabel: String?,
    toolItems: List<ChatItem.Tool>,
    fullChatFlow: Boolean,
    onToggleFullChatFlow: (Boolean) -> Unit,
    onDismiss: () -> Unit,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val en = S.lang == Lang.EN
    val sep = if (en) '.' else ','

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = HermesColors.Surface,
        contentColor = HermesColors.TextPrimary,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(max = 600.dp)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp)
                .padding(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(
                text = S.t2("Token Akışı & Yapılan İşlemler", "Token Stream & Operations"),
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
                color = HermesColors.TextPrimary,
            )

            // Canlı durum şeridi (aktifse)
            if (agentBusy || !activeOpLabel.isNullOrBlank() || liveStream != null) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .background(HermesColors.Online.copy(alpha = 0.11f))
                        .border(1.dp, HermesColors.Online.copy(alpha = 0.4f), RoundedCornerShape(12.dp))
                        .padding(horizontal = 12.dp, vertical = 9.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(13.dp),
                        strokeWidth = 1.8.dp,
                        color = HermesColors.Online,
                    )
                    Column(Modifier.weight(1f)) {
                        val liveHeadline = activeOpLabel ?: when (telemetry.livePhase) {
                            LiveTurnPhase.Thinking -> S.t2("💭 Model düşünüyor…", "💭 Model is thinking…")
                            LiveTurnPhase.ToolRunning -> S.t2("⚙ Araç çalıştırılıyor…", "⚙ Running tool…")
                            LiveTurnPhase.Streaming -> S.t2("✍ Yanıt akıyor…", "✍ Streaming response…")
                            LiveTurnPhase.Idle -> S.t2("⚡ Oturum aktif", "⚡ Session active")
                        }
                        Text(
                            text = liveHeadline,
                            color = HermesColors.Online,
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.SemiBold,
                        )
                        if (liveStream != null) {
                            val rate = SpeedFormat.rate(liveStream.tokensPerSecond, sep)
                            val tok = SpeedFormat.compactTokens(liveStream.tokens, sep)
                            val clk = SpeedFormat.clock(liveStream.elapsedMs)
                            Text(
                                text = S.t2(
                                    "Bu turda +$tok token · ≈$rate tok/sn · $clk",
                                    "+$tok tokens this turn · ≈$rate tok/s · $clk",
                                ),
                                color = HermesColors.TextSecondary,
                                style = MonoTextStyle.copy(fontSize = 11.sp),
                            )
                        }
                    }
                }
            }

            // 1. Token Metrik Kartları (2x3 ızgara)
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                TelemetryMetricTile(
                    title = S.t2("↑ Girdi (Prompt)", "↑ Input (Prompt)"),
                    primary = SessionTelemetryFormat.compactTokens(telemetry.inputTokens, en),
                    secondary = SessionTelemetryFormat.exactTokens(telemetry.inputTokens, en) + " tok",
                    accent = HermesColors.TextPrimary,
                    modifier = Modifier.weight(1f),
                )
                TelemetryMetricTile(
                    title = S.t2("↓ Çıktı (Yanıt)", "↓ Output (Reply)"),
                    primary = SessionTelemetryFormat.compactTokens(telemetry.outputTokens, en),
                    secondary = SessionTelemetryFormat.exactTokens(telemetry.outputTokens, en) + " tok",
                    accent = HermesColors.Midground,
                    modifier = Modifier.weight(1f),
                )
            }

            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                val cacheSub = buildString {
                    append(SessionTelemetryFormat.exactTokens(telemetry.cacheReadTokens, en))
                    telemetry.cacheHitPercent?.let { append(if (en) " · $it% hit" else " · %$it isabet") }
                }
                TelemetryMetricTile(
                    title = S.t2("⚡ Önbellek Okuma", "⚡ Cache Read"),
                    primary = SessionTelemetryFormat.compactTokens(telemetry.cacheReadTokens, en),
                    secondary = cacheSub,
                    accent = if (telemetry.cacheReadTokens > 0L) HermesColors.Online else HermesColors.TextMuted,
                    modifier = Modifier.weight(1f),
                )
                TelemetryMetricTile(
                    title = S.t2("🧠 Düşünme Tokenı", "🧠 Reasoning"),
                    primary = SessionTelemetryFormat.compactTokens(telemetry.reasoningTokens, en),
                    secondary = SessionTelemetryFormat.exactTokens(telemetry.reasoningTokens, en) + " tok",
                    accent = if (telemetry.reasoningTokens > 0L) HermesColors.Busy else HermesColors.TextMuted,
                    modifier = Modifier.weight(1f),
                )
            }

            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                val opsSecondary = if (telemetry.apiCallCount > 0) {
                    S.t2("${telemetry.apiCallCount} model çağrısı", "${telemetry.apiCallCount} API calls")
                } else {
                    S.t2("Toplam araç adımı", "Total tool calls")
                }
                TelemetryMetricTile(
                    title = S.t2("🔧 Yapılan İşlem", "🔧 Operations"),
                    primary = telemetry.toolCallCount.toString(),
                    secondary = opsSecondary,
                    accent = HermesColors.TextPrimary,
                    modifier = Modifier.weight(1f),
                )
                val costLabel = SessionTelemetryFormat.formatCostUsd(telemetry.costUsd)
                val tpsLabel = (liveStream?.tokensPerSecond ?: telemetry.avgTokensPerSec)
                    ?.takeIf { it > 0.0 }
                    ?.let { "≈${SpeedFormat.rate(it, sep)} tok/s" }
                TelemetryMetricTile(
                    title = S.t2("Toplam & Maliyet", "Total & Cost"),
                    primary = SessionTelemetryFormat.compactTokens(telemetry.totalTokens, en),
                    secondary = listOfNotNull(costLabel, tpsLabel).joinToString(" · ")
                        .ifBlank { SessionTelemetryFormat.exactTokens(telemetry.totalTokens, en) + " tok" },
                    accent = HermesColors.TextPrimary,
                    modifier = Modifier.weight(1f),
                )
            }

            // Bağlam penceresi doluluk çubuğu (gateway context_length gönderdiğinde)
            if (telemetry.contextMaxTokens > 0L && telemetry.contextUsedTokens > 0L) {
                val pct = (telemetry.contextPercent ?: 0).coerceIn(0, 100)
                val barColor = when {
                    pct >= 85 -> HermesColors.Danger
                    pct >= 65 -> HermesColors.Busy
                    else -> HermesColors.Midground
                }
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .background(HermesColors.SurfaceCard)
                        .border(1.dp, HermesColors.Border, RoundedCornerShape(12.dp))
                        .padding(horizontal = 12.dp, vertical = 10.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            text = S.t2("Bağlam Penceresi", "Context Window"),
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = HermesColors.TextPrimary,
                            modifier = Modifier.weight(1f),
                        )
                        Text(
                            text = "${SessionTelemetryFormat.compactTokens(telemetry.contextUsedTokens, en)} / " +
                                "${SessionTelemetryFormat.compactTokens(telemetry.contextMaxTokens, en)} (%$pct)",
                            style = MonoTextStyle.copy(fontSize = 11.sp),
                            color = barColor,
                        )
                    }
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(6.dp)
                            .clip(CircleShape)
                            .background(HermesColors.SurfaceDim),
                    ) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth((pct / 100f).coerceIn(0.02f, 1f))
                                .fillMaxHeight()
                                .clip(CircleShape)
                                .background(barColor),
                        )
                    }
                }
            }

            // 2. Orijinal Hermes Tam İşlem & Düşünce Akışı Anahtarı
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(12.dp))
                    .background(HermesColors.SurfaceCard)
                    .border(1.dp, HermesColors.Border, RoundedCornerShape(12.dp))
                    .clickable { onToggleFullChatFlow(!fullChatFlow) }
                    .padding(horizontal = 12.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Column(Modifier.weight(1f)) {
                    Text(
                        text = S.t2("Sohbette Tam İşlem Akışı", "Full Operation Stream in Chat"),
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = HermesColors.TextPrimary,
                    )
                    Text(
                        text = S.t2(
                            "Orijinal Hermes'teki gibi tüm araç çağrılarını ve düşünme adımlarını katlamadan açık gösterir.",
                            "Unfolds all tool calls and thinking blocks inline like Original Hermes.",
                        ),
                        style = MaterialTheme.typography.labelSmall,
                        color = HermesColors.TextMuted,
                    )
                }
                Switch(
                    checked = fullChatFlow,
                    onCheckedChange = onToggleFullChatFlow,
                )
            }

            // 3. Bu Oturumda Yapılan İşlemler Günlüğü
            if (toolItems.isNotEmpty()) {
                HorizontalDivider(color = HermesColors.Border.copy(alpha = 0.6f))
                Text(
                    text = S.t2(
                        "Bu Oturumda Yapılan İşlemler (${toolItems.size})",
                        "Session Operations (${toolItems.size})",
                    ),
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = HermesColors.TextPrimary,
                )
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    toolItems.asReversed().take(30).forEachIndexed { revIdx, item ->
                        val stepNumber = toolItems.size - revIdx
                        OperationTimelineRow(stepNumber = stepNumber, item = item)
                    }
                }
            }
        }
    }
}

@Composable
private fun TelemetryMetricTile(
    title: String,
    primary: String,
    secondary: String,
    accent: Color,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier
            .clip(RoundedCornerShape(12.dp))
            .background(HermesColors.SurfaceCard)
            .border(1.dp, HermesColors.Border, RoundedCornerShape(12.dp))
            .padding(horizontal = 11.dp, vertical = 9.dp),
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        Text(
            text = title,
            style = MaterialTheme.typography.labelSmall,
            color = HermesColors.TextMuted,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Text(
            text = primary,
            style = MonoTextStyle.copy(fontSize = 16.sp, fontWeight = FontWeight.Bold),
            color = accent,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Text(
            text = secondary,
            style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.5.sp),
            color = HermesColors.TextFaint,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun OperationTimelineRow(
    stepNumber: Int,
    item: ChatItem.Tool,
) {
    var expanded by remember(item.key) { mutableStateOf(item.state == ToolState.Running) }
    val hasDetail = !item.detail.isNullOrBlank()
    val preview = remember(item.detail) {
        SessionTelemetryParser.compactDetailPreview(item.detail, maxLen = 58)
    }
    val statusColor = when (item.state) {
        ToolState.Running -> HermesColors.Busy
        ToolState.Done -> HermesColors.Online
        ToolState.Failed -> HermesColors.Danger
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .background(HermesColors.SurfaceCard)
            .border(
                1.dp,
                if (item.state == ToolState.Running) HermesColors.Busy.copy(alpha = 0.5f) else HermesColors.Border,
                RoundedCornerShape(10.dp),
            )
            .then(if (hasDetail) Modifier.clickable { expanded = !expanded } else Modifier)
            .padding(horizontal = 10.dp, vertical = 8.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = "#$stepNumber",
                style = MonoTextStyle.copy(fontSize = 11.sp),
                color = HermesColors.TextFaint,
                modifier = Modifier.width(30.dp),
            )
            if (item.state == ToolState.Running) {
                CircularProgressIndicator(
                    modifier = Modifier.size(11.dp),
                    strokeWidth = 1.6.dp,
                    color = statusColor,
                )
            } else {
                Text(
                    text = if (item.state == ToolState.Failed) "✕" else "✓",
                    color = statusColor,
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.Bold,
                )
            }
            Spacer(Modifier.width(7.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    text = item.name,
                    style = MonoTextStyle.copy(fontSize = 12.sp, fontWeight = FontWeight.SemiBold),
                    color = HermesColors.TextPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (!preview.isNullOrBlank() && !preview.equals(item.name, ignoreCase = true)) {
                    Text(
                        text = preview,
                        style = MonoTextStyle.copy(fontSize = 11.sp),
                        color = HermesColors.TextMuted,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            if (hasDetail) {
                Icon(
                    imageVector = if (expanded) Icons.Default.ExpandLess else Icons.Default.ExpandMore,
                    contentDescription = null,
                    tint = HermesColors.TextFaint,
                    modifier = Modifier.size(16.dp),
                )
            }
        }
        AnimatedVisibility(visible = expanded && hasDetail) {
            Text(
                text = item.detail.orEmpty().take(4_000),
                style = MonoTextStyle.copy(fontSize = 11.sp),
                color = HermesColors.TextSecondary,
                modifier = Modifier
                    .padding(top = 6.dp)
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(6.dp))
                    .background(HermesColors.Background)
                    .padding(8.dp),
            )
        }
    }
}
