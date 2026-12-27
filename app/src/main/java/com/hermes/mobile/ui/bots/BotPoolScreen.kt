package com.hermes.mobile.ui.bots

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.hermes.mobile.data.bots.BotDirectoryCatalog
import com.hermes.mobile.data.bots.BotLooks
import com.hermes.mobile.data.bots.BotPool
import com.hermes.mobile.data.bots.OpenBotMemoryStore
import com.hermes.mobile.data.bots.PhoneBot
import com.hermes.mobile.data.bots.PoolSlot
import com.hermes.mobile.ui.S
import com.hermes.mobile.ui.theme.HermesColors
import com.hermes.mobile.ui.tr

/**
 * Ortak Havuzlar (Shared Pools) ana listesi + tek dokunuşla ekip havuzu başlatıcı.
 */
@Composable
fun BotPoolsListScreen(
    pools: List<BotPool>,
    liveStatus: Map<String, String>,
    bots: List<PhoneBot>,
    now: Long,
    initialPresetId: String = "",
    onBack: () -> Unit,
    onCreatePresetPool: (presetId: String, goal: String) -> Unit,
    onOpenPool: (BotPool) -> Unit,
    onAskMaster: () -> Unit,
) {
    val presets = BotDirectoryCatalog.CREW_PRESETS
    var selectedPresetId by rememberSaveable {
        mutableStateOf(initialPresetId.takeIf { id -> presets.any { it.id == id } } ?: presets.first().id)
    }
    val selectedPreset = presets.firstOrNull { it.id == selectedPresetId } ?: presets.first()
    var goalText by rememberSaveable { mutableStateOf("") }
    val amber = OrbPalettes.of("kehribar").glow
    val botById = remember(bots) { bots.associateBy { it.id } }

    LazyColumn(
        Modifier.fillMaxSize().background(HermesColors.Background).botAura(amber, strength = 0.20f).imePadding(),
        contentPadding = PaddingValues(bottom = 28.dp),
    ) {
        item(key = "ust") {
            BotTopBar(S.t2("Ortak Havuzlar", "Shared Pools"), onBack) {
                PillButton(S.t2("👑 CEO", "👑 CEO"), tint = amber, modifier = Modifier.padding(end = 8.dp), onClick = onAskMaster)
            }
        }
        item(key = "kur") {
            val shape = RoundedCornerShape(22.dp)
            Column(
                Modifier.padding(horizontal = 16.dp, vertical = 6.dp).fillMaxWidth().clip(shape)
                    .background(HermesColors.SurfaceCard).border(1.dp, HermesColors.Border, shape).padding(16.dp),
            ) {
                Text(
                    S.t2("Yeni Ekip Ortak Havuzu Kur", "Create Shared Team Pool"),
                    color = HermesColors.TextPrimary, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold,
                )
                Text(
                    S.t2("Her uzman kendi dilimini üretir ve kendinden önceki ekip arkadaşlarının havuz çıktısını görür; sonunda CEO tüm havuzu denetleyip birleştirir.", "Each specialist writes its slot while seeing teammates' outputs on the shared blackboard; CEO audits and synthesizes the final result."),
                    color = HermesColors.TextMuted, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(top = 4.dp),
                )
                Row(
                    Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(top = 12.dp, bottom = 6.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    presets.forEach { pr ->
                        PickChip(pr.name, selectedPreset.id == pr.id, amber) { selectedPresetId = pr.id }
                    }
                }
                Text(
                    selectedPreset.summary,
                    color = amber, style = MaterialTheme.typography.labelMedium, modifier = Modifier.padding(top = 2.dp),
                )
                Text(
                    selectedPreset.slots.joinToString("  →  ") { it.slotTitle },
                    color = HermesColors.TextMuted, style = MaterialTheme.typography.labelSmall, modifier = Modifier.padding(top = 4.dp),
                )
                OutlinedTextField(
                    value = goalText,
                    onValueChange = { goalText = it },
                    placeholder = { Text(selectedPreset.starterGoal) },
                    minLines = 2,
                    maxLines = 6,
                    shape = RoundedCornerShape(16.dp),
                    modifier = Modifier.fillMaxWidth().padding(top = 10.dp),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedTextColor = HermesColors.TextPrimary, unfocusedTextColor = HermesColors.TextPrimary,
                        focusedBorderColor = amber, unfocusedBorderColor = HermesColors.Border, cursorColor = amber,
                    ),
                )
                Row(Modifier.fillMaxWidth().padding(top = 12.dp), horizontalArrangement = Arrangement.End) {
                    PillButton(
                        S.t2("Ekibi Ortak Havuzda Başlat", "Start Team in Shared Pool"),
                        tint = amber,
                        filled = goalText.isNotBlank(),
                    ) {
                        val g = goalText.trim()
                        if (g.isNotEmpty()) {
                            goalText = ""
                            onCreatePresetPool(selectedPreset.id, g)
                        }
                    }
                }
            }
        }
        item(key = "liste-baslik") {
            SectionTitle(
                if (pools.isEmpty()) S.t2("Henüz Ortak Havuz Yok", "No Shared Pools Yet")
                else S.t2("Havuzlar (${pools.size})", "Pools (${pools.size})"),
                if (pools.isEmpty()) S.t2("Yukarıdan hazır bir ekip seçerek ya da CEO'ya yazarak ilk ortak havuzu başlatabilirsin.", "Pick a crew above or message CEO to launch your first shared pool.") else null,
            )
        }
        items(pools, key = { it.id }) { pool ->
            val runningLine = liveStatus[pool.id]
            val isRunning = pool.status == BotPool.STATUS_RUNNING || runningLine != null
            val shape = RoundedCornerShape(22.dp)
            Column(
                Modifier.padding(horizontal = 16.dp, vertical = 5.dp).fillMaxWidth().clip(shape)
                    .background(HermesColors.SurfaceCard)
                    .border(1.dp, if (isRunning) amber else HermesColors.Border, shape)
                    .clickable { onOpenPool(pool) }.padding(14.dp),
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.width((24 + pool.slots.take(5).size * 22).dp).height(40.dp)) {
                        pool.slots.take(5).forEachIndexed { idx, s ->
                            val b = botById[s.botId]
                            val pal = b?.let { BotLooks.palette(it.id, it.palette) } ?: BotLooks.palette(s.key, "")
                            val wing = b?.let { BotLooks.wing(it.id, it.wing) } ?: BotLooks.wing(s.key, "")
                            BotOrb(pal, wing, Modifier.offset(x = (idx * 22).dp).size(38.dp), if (s.status == BotPool.SLOT_RUNNING) OrbState.Thinking else OrbState.Idle, seed = s.botId.hashCode(), calm = !isRunning)
                        }
                    }
                    Column(Modifier.weight(1f).padding(start = 8.dp)) {
                        Text(pool.title, color = HermesColors.TextPrimary, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(
                            runningLine ?: pool.goal,
                            color = if (isRunning) amber else HermesColors.TextMuted,
                            style = MaterialTheme.typography.bodySmall, maxLines = 2, overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
                Row(Modifier.fillMaxWidth().padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                    SmallChip(
                        when {
                            isRunning -> S.t2("Çalışıyor · ${pool.doneCount}/${pool.slots.size}", "Running · ${pool.doneCount}/${pool.slots.size}")
                            pool.status == BotPool.STATUS_FAILED -> S.t2("Hata · ${pool.doneCount}/${pool.slots.size}", "Failed · ${pool.doneCount}/${pool.slots.size}")
                            else -> S.t2("Tamamlandı · ${pool.doneCount}/${pool.slots.size} uzman", "Done · ${pool.doneCount}/${pool.slots.size} bots")
                        },
                        when {
                            isRunning -> amber
                            pool.status == BotPool.STATUS_FAILED -> HermesColors.Danger
                            else -> HermesColors.Online
                        },
                    )
                    Text(BotUiLogic.shortTime(pool.updatedAt, now), color = HermesColors.TextFaint, style = MaterialTheme.typography.labelSmall)
                }
            }
        }
    }
}

/**
 * Tek bir Ortak Havuzun canlı çalışma tahtası (Blackboard): tüm uzman çıktılarını, Başmimar sentezini
 * ve tüm havuza ya da seçili tek uzmana revizyon verme kutusunu gösterir.
 */
@Composable
fun BotPoolDetailScreen(
    pool: BotPool,
    liveLine: String?,
    bots: List<PhoneBot>,
    now: Long,
    onBack: () -> Unit,
    onRevise: (instruction: String, onlySlotKey: String?) -> Unit,
    onRerunAll: () -> Unit,
    onStop: () -> Unit,
    onOpenBot: (String) -> Unit,
    onDelete: () -> Unit,
) {
    val ctx = LocalContext.current
    val amber = OrbPalettes.of("kehribar").glow
    val isRunning = pool.status == BotPool.STATUS_RUNNING || liveLine != null
    val botById = remember(bots) { bots.associateBy { it.id } }
    var targetSlotKey by rememberSaveable(pool.id) { mutableStateOf("") }
    var draft by rememberSaveable(pool.id) { mutableStateOf("") }
    var expandedSlots by rememberSaveable(pool.id) { mutableStateOf(pool.slots.map { it.key }.toSet()) }
    var showSynthesis by rememberSaveable(pool.id) { mutableStateOf(true) }
    var showTimeline by rememberSaveable(pool.id) { mutableStateOf(false) }

    Column(Modifier.fillMaxSize().background(HermesColors.Background).botAura(amber, strength = 0.18f).imePadding()) {
        BotTopBar(pool.title, onBack) {
            IconButton(onClick = { shareText(ctx, pool.title, pool.exportMarkdown()) }) {
                Icon(Icons.Default.Share, S.t2("Paylaş", "Share"), tint = HermesColors.TextPrimary)
            }
            IconButton(onClick = onDelete, enabled = !isRunning) {
                Icon(Icons.Default.DeleteOutline, S.t2("Sil", "Delete"), tint = HermesColors.TextMuted)
            }
        }

        LazyColumn(
            Modifier.weight(1f).fillMaxWidth(),
            contentPadding = PaddingValues(bottom = 16.dp),
        ) {
            item(key = "hedef") {
                val shape = RoundedCornerShape(22.dp)
                Column(
                    Modifier.padding(horizontal = 16.dp, vertical = 6.dp).fillMaxWidth().clip(shape)
                        .background(HermesColors.SurfaceCard)
                        .border(1.dp, if (isRunning) amber else HermesColors.Border, shape).padding(15.dp),
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween, modifier = Modifier.fillMaxWidth()) {
                        SmallChip(
                            if (isRunning) S.t2("🌊 Ortak Havuz Çalışıyor", "🌊 Shared Pool Running")
                            else S.t2("🏛️ Ortak Havuz · ${pool.doneCount}/${pool.slots.size} uzman", "🏛️ Shared Pool · ${pool.doneCount}/${pool.slots.size} specialists"),
                            if (isRunning) amber else HermesColors.Online,
                        )
                        if (isRunning) {
                            PillButton(S.t2("Durdur", "Stop"), tint = HermesColors.Danger, onClick = onStop)
                        } else {
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                PillButton(S.t2("Rapor Kaydet", "Save Brief"), tint = amber) {
                                    OpenBotMemoryStore.saveBrief(ctx, pool.leaderBotId, pool.title, pool.exportMarkdown())
                                    Toast.makeText(ctx, tr("Ortak havuz raporu kaydedildi ✓", "Pool brief saved ✓"), Toast.LENGTH_SHORT).show()
                                }
                                PillButton(S.t2("Yeniden Çalıştır", "Re-run"), onClick = onRerunAll)
                            }
                        }
                    }
                    Text(
                        pool.goal,
                        color = HermesColors.TextPrimary, style = MaterialTheme.typography.bodyMedium,
                        modifier = Modifier.padding(top = 10.dp),
                    )
                    if (!liveLine.isNullOrBlank()) {
                        Text(
                            liveLine,
                            color = amber, style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Medium,
                            modifier = Modifier.padding(top = 8.dp),
                        )
                    }
                }
            }

            if (pool.synthesis.isNotBlank()) {
                item(key = "sentez") {
                    val shape = RoundedCornerShape(22.dp)
                    Column(
                        Modifier.padding(horizontal = 16.dp, vertical = 6.dp).fillMaxWidth().clip(shape)
                            .background(HermesColors.SurfaceCard).border(1.dp, amber.copy(alpha = 0.65f), shape).padding(15.dp),
                    ) {
                        Row(
                            Modifier.fillMaxWidth().clickable { showSynthesis = !showSynthesis },
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            BotOrb("kehribar", "tac", Modifier.size(42.dp), OrbState.Happy, calm = true)
                            Column(Modifier.weight(1f).padding(start = 8.dp)) {
                                Text(
                                    S.t2("👑 CEO Birleşik Sentezi", "👑 CEO Unified Synthesis"),
                                    color = HermesColors.TextPrimary, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold,
                                )
                                Text(
                                    S.t2("Tüm uzman çıktılarını birleştiren süreklilik denetimli final paketi", "Continuity-checked unified deliverable across all bots"),
                                    color = HermesColors.TextMuted, style = MaterialTheme.typography.labelSmall,
                                )
                            }
                            PillButton(S.t2("Kopyala", "Copy"), tint = amber) {
                                copyClipboard(ctx, "pool-synthesis", pool.synthesis)
                            }
                        }
                        if (showSynthesis) {
                            Text(
                                pool.synthesis,
                                color = HermesColors.TextPrimary, style = MaterialTheme.typography.bodyMedium,
                                modifier = Modifier.padding(top = 10.dp),
                            )
                        }
                    }
                }
            }

            item(key = "slotlar-baslik") {
                SectionTitle(
                    S.t2("Uzman Dilimleri (${pool.slots.size})", "Specialist Slots (${pool.slots.size})"),
                    S.t2("Her uzman kendinden önceki havuz çıktılarını okuyarak kendi bölümünü üretti.", "Each bot read preceding pool slots to produce its deliverable."),
                )
            }

            items(pool.slots, key = { it.key }) { slot ->
                val bot = botById[slot.botId]
                val expanded = slot.key in expandedSlots
                PoolSlotCard(
                    slot = slot,
                    bot = bot,
                    expanded = expanded,
                    isPoolRunning = isRunning,
                    onToggle = {
                        expandedSlots = if (expanded) expandedSlots - slot.key else expandedSlots + slot.key
                    },
                    onCopy = { copyClipboard(ctx, slot.key, slot.content) },
                    onOpenBot = { if (slot.botId.isNotBlank()) onOpenBot(slot.botId) },
                    onRerunSlot = { onRevise("Bu uzmanlık dilimini ortak havuzun son durumuna göre yeniden üret ve zenginleştir.", slot.key) },
                )
            }

            if (pool.events.isNotEmpty()) {
                item(key = "zaman-cizelgesi") {
                    Column(Modifier.padding(horizontal = 16.dp, vertical = 10.dp)) {
                        Row(
                            Modifier.fillMaxWidth().clickable { showTimeline = !showTimeline }.padding(vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                S.t2("Havuz İşlem Kaydı (${pool.events.size})", "Pool Activity Log (${pool.events.size})"),
                                color = HermesColors.TextMuted, style = MaterialTheme.typography.labelLarge, modifier = Modifier.weight(1f),
                            )
                            SmallChip(if (showTimeline) S.t2("Gizle", "Hide") else S.t2("Göster", "Show"), HermesColors.TextMuted)
                        }
                        if (showTimeline) {
                            pool.events.asReversed().take(25).forEach { ev ->
                                Text(
                                    "${BotUiLogic.shortTime(ev.at, now)} · ${ev.actor}: ${ev.text}",
                                    color = HermesColors.TextFaint, style = MaterialTheme.typography.bodySmall,
                                    modifier = Modifier.padding(vertical = 2.dp),
                                )
                            }
                        }
                    }
                }
            }
        }

        // Alt revizyon / ortak havuz emir çubuğu
        Column(
            Modifier.fillMaxWidth().background(HermesColors.SurfaceCard)
                .border(1.dp, HermesColors.Border, RoundedCornerShape(topStart = 22.dp, topEnd = 22.dp))
                .padding(horizontal = 12.dp, vertical = 8.dp),
        ) {
            Row(
                Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(bottom = 6.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                PickChip(S.t2("Tüm Havuz", "Whole Pool"), targetSlotKey.isBlank(), amber) { targetSlotKey = "" }
                pool.slots.forEach { s ->
                    PickChip(s.botName.take(18), targetSlotKey == s.key, amber) {
                        targetSlotKey = if (targetSlotKey == s.key) "" else s.key
                    }
                }
            }
            val targetLabel = pool.slots.firstOrNull { it.key == targetSlotKey }?.botName
            BotComposer(
                value = draft,
                onValueChange = { draft = it },
                hint = if (targetLabel == null) S.t2("Ortak havuza revizyon veya yeni emir ver…", "Send revision to the shared pool…")
                else S.t2("$targetLabel dilimini revize et…", "Revise $targetLabel slot…"),
                tint = amber,
                busy = isRunning,
                onStop = onStop,
                onSend = {
                    val t = draft.trim()
                    if (t.isNotEmpty()) {
                        draft = ""
                        onRevise(t, targetSlotKey.ifBlank { null })
                    }
                },
            )
        }
    }
}

@Composable
private fun PoolSlotCard(
    slot: PoolSlot,
    bot: PhoneBot?,
    expanded: Boolean,
    isPoolRunning: Boolean,
    onToggle: () -> Unit,
    onCopy: () -> Unit,
    onOpenBot: () -> Unit,
    onRerunSlot: () -> Unit,
) {
    val pal = bot?.let { BotLooks.palette(it.id, it.palette) } ?: BotLooks.palette(slot.key, "")
    val wing = bot?.let { BotLooks.wing(it.id, it.wing) } ?: BotLooks.wing(slot.key, "")
    val glow = OrbPalettes.of(pal).glow
    val isSlotRunning = slot.status == BotPool.SLOT_RUNNING
    val shape = RoundedCornerShape(22.dp)

    Column(
        Modifier.padding(horizontal = 16.dp, vertical = 5.dp).fillMaxWidth().clip(shape)
            .background(HermesColors.SurfaceCard)
            .border(1.dp, if (isSlotRunning) glow else HermesColors.Border, shape)
            .padding(14.dp),
    ) {
        Row(Modifier.fillMaxWidth().clickable(onClick = onToggle), verticalAlignment = Alignment.CenterVertically) {
            BotOrb(
                pal, wing, Modifier.size(46.dp),
                when (slot.status) {
                    BotPool.SLOT_RUNNING -> OrbState.Thinking
                    BotPool.SLOT_FAILED -> OrbState.Error
                    BotPool.SLOT_DONE -> OrbState.Idle
                    else -> OrbState.Asleep
                },
                seed = slot.botId.hashCode(),
                calm = !isSlotRunning,
            )
            Column(Modifier.weight(1f).padding(horizontal = 8.dp)) {
                Text(slot.title, color = HermesColors.TextPrimary, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                val speedPart = com.hermes.mobile.data.bots.BotTelemetry.formatSpeed(slot.tokensPerSec)
                val tokPart = if (slot.outputTokens > 0) "${slot.outputTokens} tok" else ""
                val subtitle = buildList {
                    add(slot.botName)
                    if (slot.model.isNotBlank()) add(com.hermes.mobile.data.bots.BotPlaces.shortModel(slot.model))
                    if (speedPart.isNotBlank()) add("⚡ $speedPart")
                    if (tokPart.isNotBlank()) add(tokPart)
                }.joinToString(" · ")
                Text(
                    subtitle,
                    color = HermesColors.TextMuted, style = MaterialTheme.typography.labelMedium, maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
            }
            SmallChip(
                when (slot.status) {
                    BotPool.SLOT_RUNNING -> S.t2("Çalışıyor…", "Working…")
                    BotPool.SLOT_DONE -> S.t2("Hazır ✓", "Done ✓")
                    BotPool.SLOT_FAILED -> S.t2("Hata", "Failed")
                    else -> S.t2("Sırada", "Queued")
                },
                when (slot.status) {
                    BotPool.SLOT_RUNNING -> glow
                    BotPool.SLOT_DONE -> HermesColors.Online
                    BotPool.SLOT_FAILED -> HermesColors.Danger
                    else -> HermesColors.TextMuted
                },
            )
        }
        if (expanded) {
            if (slot.content.isNotBlank()) {
                Text(
                    slot.content,
                    color = HermesColors.TextPrimary,
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.padding(top = 10.dp),
                )
            } else if (slot.task.isNotBlank()) {
                Text(
                    slot.task,
                    color = HermesColors.TextMuted,
                    style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.padding(top = 8.dp),
                )
            }
            Row(
                Modifier.fillMaxWidth().padding(top = 10.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
            ) {
                if (bot != null) PillButton(S.t2("Botu Aç", "Open Bot"), onClick = onOpenBot)
                if (!isPoolRunning) PillButton(S.t2("Yenile", "Refresh"), onClick = onRerunSlot)
                if (slot.content.isNotBlank()) PillButton(S.t2("Kopyala", "Copy"), tint = glow, onClick = onCopy)
            }
        }
    }
}

private fun copyClipboard(context: Context, label: String, text: String) {
    (context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager)
        ?.setPrimaryClip(ClipData.newPlainText(label, text))
    Toast.makeText(context, tr("Panoya kopyalandı", "Copied to clipboard"), Toast.LENGTH_SHORT).show()
}

private fun shareText(context: Context, title: String, text: String) {
    val intent = Intent(Intent.ACTION_SEND).apply {
        type = "text/plain"
        putExtra(Intent.EXTRA_SUBJECT, title)
        putExtra(Intent.EXTRA_TEXT, text)
    }
    context.startActivity(Intent.createChooser(intent, title).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
}
