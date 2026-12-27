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
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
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
import com.hermes.mobile.data.bots.BotLooks
import com.hermes.mobile.data.bots.BotTask
import com.hermes.mobile.data.bots.BotTaskStore
import com.hermes.mobile.data.bots.BuiltinBots
import com.hermes.mobile.data.bots.OpenBotSkillStore
import com.hermes.mobile.data.bots.OpenBotWorkspace
import com.hermes.mobile.data.bots.PhoneBot
import com.hermes.mobile.ui.S
import com.hermes.mobile.ui.theme.HermesColors
import com.hermes.mobile.ui.tr

/**
 * Suparagent (`TASKS.md`, `SKILLS.md`) + Grok Bots Shared Workspace + OpenAI Dots aktivite panosu:
 * - Sekme 0: Kanban Görev Panosu (`Yapılacak | Çalışıyor | İnceleme | Tamamlandı`) + tek dokunuş "Bota Çalıştır"
 * - Sekme 1: Tüm botların ortak dosya alanı (`workspace/`) + özel `/beceri` (`SKILL.md`) editörü
 */
@Composable
fun BotTaskBoardScreen(
    tasks: List<BotTask>,
    bots: List<PhoneBot>,
    now: Long,
    onBack: () -> Unit,
    onRunTask: (BotTask) -> Unit,
) {
    val ctx = LocalContext.current
    val accent = OrbPalettes.of("turkuaz").glow
    val amber = OrbPalettes.of("kehribar").glow
    val activeBots = remember(bots) { bots.filter { !it.archived && !it.usesHermes } }
    val botById = remember(bots) { bots.associateBy { it.id } }

    var tab by rememberSaveable { mutableIntStateOf(0) }
    var statusFilter by rememberSaveable { mutableStateOf("") }
    var addTaskOpen by rememberSaveable { mutableStateOf(false) }
    var newTitle by rememberSaveable { mutableStateOf("") }
    var newDetails by rememberSaveable { mutableStateOf("") }
    var newDue by rememberSaveable { mutableStateOf("") }
    var newPrio by rememberSaveable { mutableStateOf(BotTask.PRIORITY_NORMAL) }
    var newBotId by rememberSaveable { mutableStateOf(BuiltinBots.MASTER_ID) }

    var refreshNonce by remember { mutableIntStateOf(0) }
    val workspaceFiles = remember(tab, refreshNonce) { OpenBotWorkspace.listFiles(ctx) }
    val customSkills = remember(tab, refreshNonce) { OpenBotSkillStore.allSkills(ctx).filter { it.isCustom } }
    var openFilePath by rememberSaveable { mutableStateOf("") }
    var newSkillOpen by rememberSaveable { mutableStateOf(false) }
    var skillName by rememberSaveable { mutableStateOf("") }
    var skillSummary by rememberSaveable { mutableStateOf("") }
    var skillInstr by rememberSaveable { mutableStateOf("") }

    val shownTasks = remember(tasks, statusFilter) {
        if (statusFilter.isBlank()) tasks else tasks.filter { it.status == statusFilter }
    }

    LazyColumn(
        Modifier.fillMaxSize().background(HermesColors.Background).botAura(accent, strength = 0.16f).imePadding(),
        contentPadding = PaddingValues(bottom = 28.dp),
    ) {
        item(key = "ust") {
            BotTopBar(S.t2("Görevler & Ortak Alan", "Tasks & Workspace"), onBack) {
                if (tab == 0) {
                    PillButton(if (addTaskOpen) S.t2("Kapat", "Close") else S.t2("+ Görev", "+ Task"), tint = accent, modifier = Modifier.padding(end = 8.dp)) {
                        addTaskOpen = !addTaskOpen
                    }
                } else {
                    PillButton(if (newSkillOpen) S.t2("Kapat", "Close") else S.t2("+ Beceri", "+ Skill"), tint = amber, modifier = Modifier.padding(end = 8.dp)) {
                        newSkillOpen = !newSkillOpen
                    }
                }
            }
        }
        item(key = "sekmeler") {
            Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                PickChip(S.t2("📋 Görev Panosu (${tasks.count { it.status != BotTask.STATUS_DONE }})", "📋 Tasks (${tasks.count { it.status != BotTask.STATUS_DONE }})"), tab == 0, accent) { tab = 0 }
                PickChip(S.t2("📁 Ortak Alan (${workspaceFiles.size}) & Beceriler", "📁 Workspace (${workspaceFiles.size}) & Skills"), tab == 1, amber) { tab = 1; refreshNonce++ }
            }
        }

        if (tab == 0) {
            if (addTaskOpen) {
                item(key = "yeni-gorev") {
                    val shape = RoundedCornerShape(22.dp)
                    Column(
                        Modifier.padding(horizontal = 16.dp, vertical = 6.dp).fillMaxWidth().clip(shape)
                            .background(HermesColors.SurfaceCard).border(1.dp, accent, shape).padding(14.dp),
                    ) {
                        Text(S.t2("Yeni Bot Görevi Planla", "Plan New Bot Task"), color = HermesColors.TextPrimary, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                        OutlinedTextField(
                            value = newTitle, onValueChange = { newTitle = it }, singleLine = true,
                            placeholder = { Text(S.t2("Görev başlığı (ör. Haftalık X ve rakip analizi)", "Task title")) },
                            shape = RoundedCornerShape(14.dp), modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
                            colors = OutlinedTextFieldDefaults.colors(focusedTextColor = HermesColors.TextPrimary, unfocusedTextColor = HermesColors.TextPrimary, focusedBorderColor = accent, unfocusedBorderColor = HermesColors.Border),
                        )
                        OutlinedTextField(
                            value = newDetails, onValueChange = { newDetails = it }, minLines = 2, maxLines = 4,
                            placeholder = { Text(S.t2("İsteğe bağlı ayrıntı veya çıktı beklentisi…", "Optional details or deliverable…")) },
                            shape = RoundedCornerShape(14.dp), modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
                            colors = OutlinedTextFieldDefaults.colors(focusedTextColor = HermesColors.TextPrimary, unfocusedTextColor = HermesColors.TextPrimary, focusedBorderColor = accent, unfocusedBorderColor = HermesColors.Border),
                        )
                        OutlinedTextField(
                            value = newDue, onValueChange = { newDue = it }, singleLine = true,
                            placeholder = { Text(S.t2("Son tarih / zaman (isteğe bağlı, ör. Yarın 18:00)", "Deadline (optional)")) },
                            shape = RoundedCornerShape(14.dp), modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
                            colors = OutlinedTextFieldDefaults.colors(focusedTextColor = HermesColors.TextPrimary, unfocusedTextColor = HermesColors.TextPrimary, focusedBorderColor = accent, unfocusedBorderColor = HermesColors.Border),
                        )
                        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            listOf(BotTask.PRIORITY_HIGH to S.t2("Yüksek", "High"), BotTask.PRIORITY_NORMAL to S.t2("Orta", "Normal"), BotTask.PRIORITY_LOW to S.t2("Düşük", "Low")).forEach { (p, lbl) ->
                                PickChip(lbl, newPrio == p, accent) { newPrio = p }
                            }
                        }
                        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(top = 6.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            activeBots.take(10).forEach { b ->
                                PickChip(b.name, newBotId == b.id, amber) { newBotId = b.id }
                            }
                        }
                        Row(Modifier.fillMaxWidth().padding(top = 10.dp), horizontalArrangement = Arrangement.End) {
                            PillButton(S.t2("Panoya Ekle", "Add to Board"), tint = accent, filled = newTitle.isNotBlank()) {
                                val t = newTitle.trim()
                                if (t.isNotEmpty()) {
                                    val chosen = activeBots.firstOrNull { it.id == newBotId }
                                    BotTaskStore.createTask(
                                        title = t, details = newDetails, priority = newPrio,
                                        botId = chosen?.id.orEmpty(), botName = chosen?.name.orEmpty(), dueText = newDue,
                                    )
                                    newTitle = ""; newDetails = ""; newDue = ""; addTaskOpen = false
                                }
                            }
                        }
                    }
                }
            }
            item(key = "filtre") {
                Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 6.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    PickChip(S.t2("Tümü (${tasks.size})", "All (${tasks.size})"), statusFilter.isBlank(), accent) { statusFilter = "" }
                    listOf(
                        BotTask.STATUS_TODO to S.t2("Yapılacak", "To Do"),
                        BotTask.STATUS_DOING to S.t2("Çalışıyor", "In Progress"),
                        BotTask.STATUS_REVIEW to S.t2("İnceleme", "Review"),
                        BotTask.STATUS_DONE to S.t2("Tamamlandı", "Done"),
                    ).forEach { (st, lbl) ->
                        val count = tasks.count { it.status == st }
                        PickChip("$lbl ($count)", statusFilter == st, accent) { statusFilter = if (statusFilter == st) "" else st }
                    }
                }
            }
            if (shownTasks.isEmpty()) {
                item(key = "bos-gorev") {
                    Text(
                        S.t2("Görev panosu boş. '+ Görev' ile planlayabilir veya herhangi bir bota 'bunu görev panosuna ekle' diyebilirsin.", "Task board is empty. Add a task above or ask any bot to add one."),
                        color = HermesColors.TextMuted, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(20.dp),
                    )
                }
            }
            items(shownTasks, key = { it.id }) { task ->
                val b = botById[task.botId]
                val shape = RoundedCornerShape(20.dp)
                val prioColor = when (task.priority) {
                    BotTask.PRIORITY_HIGH -> HermesColors.Danger
                    BotTask.PRIORITY_LOW -> HermesColors.TextMuted
                    else -> amber
                }
                Column(
                    Modifier.padding(horizontal = 16.dp, vertical = 5.dp).fillMaxWidth().clip(shape)
                        .background(HermesColors.SurfaceCard).border(1.dp, HermesColors.Border, shape).padding(14.dp),
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        if (b != null) {
                            val (pal, wing) = b.look()
                            BotOrb(pal, wing, Modifier.size(40.dp), OrbState.Idle, seed = b.id.hashCode(), calm = true)
                        }
                        Column(Modifier.weight(1f).padding(horizontal = if (b != null) 8.dp else 0.dp)) {
                            Text(task.title, color = HermesColors.TextPrimary, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold, maxLines = 2, overflow = TextOverflow.Ellipsis)
                            Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.padding(top = 4.dp)) {
                                SmallChip(BotTask.statusLabel(task.status), if (task.status == BotTask.STATUS_DONE) HermesColors.Online else accent)
                                SmallChip(BotTask.priorityLabel(task.priority), prioColor)
                                if (task.botName.isNotBlank()) SmallChip(task.botName, HermesColors.TextSecondary)
                                if (task.dueText.isNotBlank()) SmallChip(task.dueText, HermesColors.TextMuted)
                            }
                        }
                        IconButton(onClick = { onRunTask(task) }) {
                            Icon(Icons.Default.PlayArrow, S.t2("Bota Çalıştır", "Run on Bot"), tint = accent)
                        }
                        IconButton(onClick = { BotTaskStore.deleteTask(task.id) }) {
                            Icon(Icons.Default.DeleteOutline, S.t2("Sil", "Delete"), tint = HermesColors.TextMuted)
                        }
                    }
                    if (task.details.isNotBlank()) {
                        Text(task.details, color = HermesColors.TextSecondary, style = MaterialTheme.typography.bodySmall, maxLines = 4, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 6.dp))
                    }
                    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        listOf(BotTask.STATUS_TODO, BotTask.STATUS_DOING, BotTask.STATUS_REVIEW, BotTask.STATUS_DONE).forEach { st ->
                            PickChip(BotTask.statusLabel(st), task.status == st, if (st == BotTask.STATUS_DONE) HermesColors.Online else accent) {
                                BotTaskStore.updateTask(task.id, status = st)
                            }
                        }
                    }
                }
            }
        } else {
            // Sekme 1: Ortak Çalışma Alanı (Shared Workspace Files) + Özel Beceriler (SKILL.md)
            if (newSkillOpen) {
                item(key = "yeni-beceri") {
                    val shape = RoundedCornerShape(22.dp)
                    Column(
                        Modifier.padding(horizontal = 16.dp, vertical = 6.dp).fillMaxWidth().clip(shape)
                            .background(HermesColors.SurfaceCard).border(1.dp, amber, shape).padding(14.dp),
                    ) {
                        Text(S.t2("Yeni Tekrar Kullanılabilir Beceri (SKILL.md)", "Create Reusable Skill (SKILL.md)"), color = HermesColors.TextPrimary, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                        OutlinedTextField(
                            value = skillName, onValueChange = { skillName = it }, singleLine = true,
                            placeholder = { Text(S.t2("Beceri adı (ör. Haftalık Rapor)", "Skill name")) },
                            shape = RoundedCornerShape(14.dp), modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
                            colors = OutlinedTextFieldDefaults.colors(focusedTextColor = HermesColors.TextPrimary, unfocusedTextColor = HermesColors.TextPrimary, focusedBorderColor = amber, unfocusedBorderColor = HermesColors.Border),
                        )
                        OutlinedTextField(
                            value = skillSummary, onValueChange = { skillSummary = it }, singleLine = true,
                            placeholder = { Text(S.t2("Kısa açıklama", "Short description")) },
                            shape = RoundedCornerShape(14.dp), modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
                            colors = OutlinedTextFieldDefaults.colors(focusedTextColor = HermesColors.TextPrimary, unfocusedTextColor = HermesColors.TextPrimary, focusedBorderColor = amber, unfocusedBorderColor = HermesColors.Border),
                        )
                        OutlinedTextField(
                            value = skillInstr, onValueChange = { skillInstr = it }, minLines = 3, maxLines = 8,
                            placeholder = { Text(S.t2("Beceri talimatları (sohbette '/' ile seçilir)", "Skill instructions (triggered via '/' in chat)")) },
                            shape = RoundedCornerShape(14.dp), modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
                            colors = OutlinedTextFieldDefaults.colors(focusedTextColor = HermesColors.TextPrimary, unfocusedTextColor = HermesColors.TextPrimary, focusedBorderColor = amber, unfocusedBorderColor = HermesColors.Border),
                        )
                        Row(Modifier.fillMaxWidth().padding(top = 10.dp), horizontalArrangement = Arrangement.End) {
                            PillButton(S.t2("Beceriyi Kaydet", "Save Skill"), tint = amber, filled = skillName.isNotBlank() && skillInstr.isNotBlank()) {
                                val saved = OpenBotSkillStore.saveCustomSkill(ctx, skillName, skillName, skillSummary, skillInstr)
                                if (saved != null) {
                                    skillName = ""; skillSummary = ""; skillInstr = ""; newSkillOpen = false; refreshNonce++
                                    Toast.makeText(ctx, tr("/${saved.id} becerisi kaydedildi ✓", "/${saved.id} skill saved ✓"), Toast.LENGTH_SHORT).show()
                                } else {
                                    Toast.makeText(ctx, tr("Beceri kaydedilemedi (ad/talimat kontrol et)", "Could not save skill"), Toast.LENGTH_SHORT).show()
                                }
                            }
                        }
                    }
                }
            }
            item(key = "ws-baslik") {
                SectionTitle(
                    S.t2("Ortak Bot Çalışma Alanı (${workspaceFiles.size})", "Shared Bot Workspace (${workspaceFiles.size})"),
                    S.t2("Tüm Open Botlar `workspace_write` / `workspace_read` ile bu ortak klasörden dosya paylaşır.", "All Open Bots share files here via workspace_write / workspace_read."),
                )
            }
            if (workspaceFiles.isEmpty()) {
                item(key = "ws-bos") {
                    Text(
                        S.t2("Henüz ortak dosya yok. Bir bota 'bunu ortak çalışma alanına senaryo.md olarak kaydet' diyebilirsin.", "No shared files yet."),
                        color = HermesColors.TextMuted, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(horizontal = 20.dp, vertical = 6.dp),
                    )
                }
            }
            items(workspaceFiles, key = { "ws-${it.path}" }) { meta ->
                val expanded = openFilePath == meta.path
                val body = remember(meta.path, expanded, refreshNonce) { if (expanded) OpenBotWorkspace.readFile(ctx, meta.path).orEmpty() else "" }
                val shape = RoundedCornerShape(18.dp)
                Column(
                    Modifier.padding(horizontal = 16.dp, vertical = 4.dp).fillMaxWidth().clip(shape)
                        .background(HermesColors.SurfaceCard).border(1.dp, HermesColors.Border, shape)
                        .clickable { openFilePath = if (expanded) "" else meta.path }.padding(12.dp),
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(meta.path, color = HermesColors.TextPrimary, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text("${meta.sizeBytes} B · ${BotUiLogic.shortTime(meta.updatedAt, now)}", color = HermesColors.TextFaint, style = MaterialTheme.typography.labelSmall)
                        }
                        if (expanded && body.isNotBlank()) {
                            IconButton(onClick = {
                                val intent = Intent(Intent.ACTION_SEND).apply {
                                    type = "text/plain"
                                    putExtra(Intent.EXTRA_SUBJECT, meta.path)
                                    putExtra(Intent.EXTRA_TEXT, body)
                                }
                                ctx.startActivity(Intent.createChooser(intent, meta.path).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                            }) { Icon(Icons.Default.Share, S.t2("Paylaş", "Share"), tint = HermesColors.TextSecondary) }
                        }
                    }
                    if (expanded && body.isNotBlank()) {
                        Text(body.take(3500), color = HermesColors.TextSecondary, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(top = 8.dp))
                        Row(Modifier.fillMaxWidth().padding(top = 6.dp), horizontalArrangement = Arrangement.End) {
                            PillButton(S.t2("Kopyala", "Copy"), tint = accent) {
                                (ctx.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager)?.setPrimaryClip(ClipData.newPlainText(meta.path, body))
                                Toast.makeText(ctx, tr("Panoya kopyalandı", "Copied"), Toast.LENGTH_SHORT).show()
                            }
                        }
                    }
                }
            }
            item(key = "sk-baslik") {
                SectionTitle(
                    S.t2("Özel Beceriler (${customSkills.size})", "Custom Skills (${customSkills.size})"),
                    S.t2("Sohbet kutusuna '/' yazarak herhangi bir beceriyi tek dokunuşla çağırabilirsin.", "Type '/' in any bot chat to attach a skill chip."),
                )
            }
            items(customSkills, key = { "sk-${it.id}" }) { sk ->
                val shape = RoundedCornerShape(18.dp)
                Row(
                    Modifier.padding(horizontal = 16.dp, vertical = 4.dp).fillMaxWidth().clip(shape)
                        .background(HermesColors.SurfaceCard).border(1.dp, HermesColors.Border, shape).padding(12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(Modifier.weight(1f)) {
                        Text("/${sk.id} · ${sk.name}", color = HermesColors.TextPrimary, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Medium)
                        Text(sk.summary.ifBlank { sk.instructions.take(100) }, color = HermesColors.TextMuted, style = MaterialTheme.typography.bodySmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    }
                    IconButton(onClick = { OpenBotSkillStore.deleteCustomSkill(ctx, sk.id); refreshNonce++ }) {
                        Icon(Icons.Default.DeleteOutline, S.t2("Sil", "Delete"), tint = HermesColors.TextMuted)
                    }
                }
            }
        }
    }
}
