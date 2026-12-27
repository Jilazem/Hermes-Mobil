package com.hermes.mobile.ui.bots

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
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
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.hermes.mobile.data.bots.BotSecondBrain
import com.hermes.mobile.ui.S
import com.hermes.mobile.ui.shareChatText
import com.hermes.mobile.ui.theme.HermesColors
import com.hermes.mobile.ui.tr

/**
 * 🧠 2. Beyin Kasası (AvenoxBeyin MIT v3.40 uyarlaması) + 2. Göz & Hermes Görev Merkezi:
 * - Obsidian uyumlu gerçek `.md` klasörleri (Inbox, Kararlar, Projeler, Bilgi, Günlük, Arşiv)
 * - Güven eşikli Türkçe / esas no (`2025/733`) araması + `[[wikilink]]` grafiği + Doktor sağlığı
 * - Tek dokunuşla "Hermes'i 2. Gözle Denetle" ve "Hermes'e Görev Ver" Harness aksiyonları
 */
@Composable
fun SecondBrainScreen(
    now: Long,
    onBack: () -> Unit,
    onAskCeo: (String) -> Unit,
) {
    val ctx = LocalContext.current
    val notes by BotSecondBrain.notes.collectAsStateWithLifecycle()
    val emerald = OrbPalettes.of("zumrut").glow
    val amber = OrbPalettes.of("kehribar").glow

    var query by rememberSaveable { mutableStateOf("") }
    var selectedFolder by rememberSaveable { mutableStateOf("") }
    var showCapture by rememberSaveable { mutableStateOf(false) }
    var capTitle by rememberSaveable { mutableStateOf("") }
    var capBody by rememberSaveable { mutableStateOf("") }
    var capFolder by rememberSaveable { mutableStateOf(BotSecondBrain.FOLDER_INBOX) }
    var capTags by rememberSaveable { mutableStateOf("") }
    var expandedPath by rememberSaveable { mutableStateOf("") }

    val doctor = remember(notes) { BotSecondBrain.doctor() }
    val searchHits = remember(query, selectedFolder, notes) {
        if (query.trim().length >= 2) {
            BotSecondBrain.search(query, folderFilter = selectedFolder, limit = 20, minConfidence = 0.22, includeArchive = selectedFolder == BotSecondBrain.FOLDER_ARCHIVE)
        } else emptyList()
    }
    val visibleNotes = remember(notes, selectedFolder) {
        notes.filter { n ->
            if (selectedFolder.isBlank()) n.folder != BotSecondBrain.FOLDER_ARCHIVE
            else n.folder == selectedFolder
        }
    }

    val secondEyePrompt = S.t2(
        "hermes_inspect_sessions ile Mac Mini Hermes'in son oturumunu ve son çıktısını 2. Göz olarak incele. 2. Beyin notlarımla (brain_search) çapraz kontrol et: eksik, çelişki, risk veya unutulan bir detay varsa maddeler hâlinde bildir; kalıcı çıkarımı brain_save ile 2. Beyne kaydet.",
        "Use hermes_inspect_sessions to audit Hermes's latest session as a 2nd Eye, cross-check against Second Brain notes (brain_search), report any gaps/contradictions, and save key findings with brain_save.",
    )
    val dispatchPrompt = S.t2(
        "Şu işi Mac Mini Hermes'e hermes_dispatch_task ile devret, sonucunu al ve 2. Gözle kontrol edip bana özetle: ",
        "Delegate this task to Mac Mini Hermes via hermes_dispatch_task, audit the result as a 2nd Eye, and summarize: ",
    )

    LazyColumn(
        Modifier.fillMaxSize().background(HermesColors.Background).botAura(emerald, strength = 0.20f).imePadding(),
        contentPadding = PaddingValues(bottom = 32.dp),
    ) {
        item(key = "ust") {
            BotTopBar(S.t2("🧠 2. Beyin (Kasa)", "🧠 Second Brain"), onBack) {
                PillButton(
                    if (showCapture) S.t2("Kapat", "Close") else S.t2("+ Yakala", "+ Capture"),
                    tint = emerald,
                    filled = !showCapture,
                    modifier = Modifier.padding(end = 8.dp),
                ) { showCapture = !showCapture }
            }
        }

        // Sağlık özeti + 2. Göz & Hermes Köprü düğmeleri
        item(key = "doktor-harness") {
            val shape = RoundedCornerShape(20.dp)
            Column(
                Modifier.padding(horizontal = 16.dp, vertical = 4.dp).fillMaxWidth().clip(shape)
                    .background(HermesColors.SurfaceCard).border(1.dp, HermesColors.Border, shape).padding(14.dp),
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    SmallChip(
                        if (doctor.healthy) S.t2("🩺 Kasa Sağlıklı ✓", "🩺 Vault Healthy ✓") else S.t2("🩺 İnceleme Gerekli", "🩺 Needs Review"),
                        if (doctor.healthy) HermesColors.Online else amber,
                    )
                    Text(
                        S.t2("${doctor.totalNotes} not · ${doctor.totalLinks} link · Inbox: ${doctor.inboxCount}", "${doctor.totalNotes} notes · ${doctor.totalLinks} links · Inbox: ${doctor.inboxCount}"),
                        color = HermesColors.TextMuted, style = MaterialTheme.typography.labelMedium,
                    )
                }
                if (doctor.brokenLinks.isNotEmpty()) {
                    Text(
                        S.t2("⚠ Kopuk bağlantı: ${doctor.brokenLinks.first()}", "⚠ Broken link: ${doctor.brokenLinks.first()}"),
                        color = amber, style = MaterialTheme.typography.labelSmall, modifier = Modifier.padding(top = 4.dp),
                    )
                }
                Row(
                    Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(top = 10.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    PillButton(S.t2("👁️ Hermes'i 2. Gözle Denetle", "👁️ 2nd-Eye Audit Hermes"), tint = emerald) {
                        onAskCeo(secondEyePrompt)
                    }
                    PillButton(S.t2("🚀 Hermes'e Görev Ver", "🚀 Dispatch to Hermes"), tint = amber) {
                        onAskCeo(dispatchPrompt)
                    }
                }
            }
        }

        // Hızlı Yakala / Yeni Not
        if (showCapture) {
            item(key = "yakala") {
                val shape = RoundedCornerShape(20.dp)
                Column(
                    Modifier.padding(horizontal = 16.dp, vertical = 6.dp).fillMaxWidth().clip(shape)
                        .background(HermesColors.SurfaceCard).border(1.dp, emerald.copy(alpha = 0.5f), shape).padding(14.dp),
                ) {
                    Text(S.t2("Yeni 2. Beyin Notu (Markdown)", "New Second Brain Note (Markdown)"), color = HermesColors.TextPrimary, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                    Row(
                        Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(top = 8.dp),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        BotSecondBrain.FOLDERS.filter { it.first != BotSecondBrain.FOLDER_ARCHIVE }.forEach { (fId, fLabel) ->
                            PickChip(fLabel.substringBefore('(').trim(), capFolder == fId, emerald) { capFolder = fId }
                        }
                    }
                    OutlinedTextField(
                        value = capTitle,
                        onValueChange = { capTitle = it.take(100) },
                        placeholder = { Text(S.t2("Başlık (ör. 2025/733 Karar Özeti)", "Title")) },
                        singleLine = true,
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedTextColor = HermesColors.TextPrimary, unfocusedTextColor = HermesColors.TextPrimary,
                            focusedBorderColor = emerald, unfocusedBorderColor = HermesColors.Border, cursorColor = emerald,
                        ),
                    )
                    OutlinedTextField(
                        value = capBody,
                        onValueChange = { capBody = it },
                        placeholder = { Text(S.t2("Kalıcı bilgi, karar veya [[Bağlı Not]] yaz…", "Write durable note or [[Linked Note]]…")) },
                        minLines = 3,
                        maxLines = 8,
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedTextColor = HermesColors.TextPrimary, unfocusedTextColor = HermesColors.TextPrimary,
                            focusedBorderColor = emerald, unfocusedBorderColor = HermesColors.Border, cursorColor = emerald,
                        ),
                    )
                    OutlinedTextField(
                        value = capTags,
                        onValueChange = { capTags = it.take(80) },
                        placeholder = { Text(S.t2("Etiketler (isteğe bağlı, ör. karar, uyap)", "Tags (optional)")) },
                        singleLine = true,
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedTextColor = HermesColors.TextPrimary, unfocusedTextColor = HermesColors.TextPrimary,
                            focusedBorderColor = emerald, unfocusedBorderColor = HermesColors.Border, cursorColor = emerald,
                        ),
                    )
                    Row(Modifier.fillMaxWidth().padding(top = 10.dp), horizontalArrangement = Arrangement.End) {
                        PillButton(S.t2("Kasaya Kaydet", "Save to Vault"), tint = emerald, filled = capTitle.isNotBlank() && capBody.isNotBlank()) {
                            val tags = capTags.split(',', ';', ' ').map { it.trim() }.filter { it.isNotBlank() }
                            val saved = BotSecondBrain.saveNote(capTitle, capBody, folder = capFolder, tags = tags, author = "Patron")
                            if (saved != null) {
                                capTitle = ""; capBody = ""; capTags = ""; showCapture = false
                                Toast.makeText(ctx, tr("2. Beyne kaydedildi ✓", "Saved to Second Brain ✓"), Toast.LENGTH_SHORT).show()
                            }
                        }
                    }
                }
            }
        }

        // Arama + Klasör filtreleri
        item(key = "ara") {
            Column(Modifier.padding(horizontal = 16.dp, vertical = 6.dp)) {
                OutlinedTextField(
                    value = query,
                    onValueChange = { query = it.take(120) },
                    placeholder = { Text(S.t2("Ara: 2025/733, karar, proje, kişi…", "Search vault: case no, decision, project…")) },
                    singleLine = true,
                    shape = RoundedCornerShape(16.dp),
                    modifier = Modifier.fillMaxWidth(),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedTextColor = HermesColors.TextPrimary, unfocusedTextColor = HermesColors.TextPrimary,
                        focusedBorderColor = emerald, unfocusedBorderColor = HermesColors.Border, cursorColor = emerald,
                    ),
                )
                Row(
                    Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(top = 8.dp),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    PickChip(S.t2("Tümü", "All"), selectedFolder.isBlank(), emerald) { selectedFolder = "" }
                    BotSecondBrain.FOLDERS.forEach { (fId, fLabel) ->
                        val count = doctor.folderCounts[fId] ?: 0
                        val short = fLabel.substringBefore('(').trim() + if (count > 0) " ($count)" else ""
                        PickChip(short, selectedFolder == fId, emerald) { selectedFolder = fId }
                    }
                }
            }
        }

        // Arama sonuçları veya klasör listesi
        if (query.trim().length >= 2) {
            if (searchHits.isEmpty()) {
                item(key = "bos-arama") {
                    Text(
                        S.t2("'$query' için emin olunan not bulunamadı (yalnız yüksek güvenli eşleşmeler gösterilir).", "No high-confidence notes matched '$query'."),
                        color = HermesColors.TextMuted, style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.padding(horizontal = 20.dp, vertical = 10.dp),
                    )
                }
            } else {
                items(searchHits, key = { "hit-${it.note.relativePath}" }) { hit ->
                    BrainNoteCard(
                        note = hit.note,
                        confidencePct = (hit.confidence * 100).toInt(),
                        expanded = expandedPath == hit.note.relativePath,
                        now = now,
                        tint = emerald,
                        onToggle = { expandedPath = if (expandedPath == hit.note.relativePath) "" else hit.note.relativePath },
                        onCopy = {
                            (ctx.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager)
                                ?.setPrimaryClip(ClipData.newPlainText(hit.note.title, hit.note.body))
                            Toast.makeText(ctx, tr("Panoya kopyalandı", "Copied"), Toast.LENGTH_SHORT).show()
                        },
                        onShare = { shareChatText(ctx, "# ${hit.note.title}\n\n${hit.note.body}") },
                        onArchive = { BotSecondBrain.archiveNote(hit.note.relativePath) },
                    )
                }
            }
        } else if (visibleNotes.isEmpty()) {
            item(key = "bos-kasa") {
                Text(
                    S.t2("Bu klasörde henüz not yok. '+ Yakala' ile not ekleyebilir ya da CEO'ya \"bunu 2. beynime kaydet\" diyebilirsin.", "No notes in this folder yet. Tap '+ Capture' or ask CEO to save a note to Second Brain."),
                    color = HermesColors.TextMuted, style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.padding(horizontal = 20.dp, vertical = 12.dp),
                )
            }
        } else {
            items(visibleNotes, key = { "n-${it.relativePath}" }) { note ->
                BrainNoteCard(
                    note = note,
                    confidencePct = null,
                    expanded = expandedPath == note.relativePath,
                    now = now,
                    tint = emerald,
                    onToggle = { expandedPath = if (expandedPath == note.relativePath) "" else note.relativePath },
                    onCopy = {
                        (ctx.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager)
                            ?.setPrimaryClip(ClipData.newPlainText(note.title, note.body))
                        Toast.makeText(ctx, tr("Panoya kopyalandı", "Copied"), Toast.LENGTH_SHORT).show()
                    },
                    onShare = { shareChatText(ctx, "# ${note.title}\n\n${note.body}") },
                    onArchive = { BotSecondBrain.archiveNote(note.relativePath) },
                )
            }
        }
    }
}

@Composable
private fun BrainNoteCard(
    note: BotSecondBrain.BrainNote,
    confidencePct: Int?,
    expanded: Boolean,
    now: Long,
    tint: androidx.compose.ui.graphics.Color,
    onToggle: () -> Unit,
    onCopy: () -> Unit,
    onShare: () -> Unit,
    onArchive: () -> Unit,
) {
    val shape = RoundedCornerShape(18.dp)
    Column(
        Modifier.padding(horizontal = 16.dp, vertical = 4.dp).fillMaxWidth().clip(shape)
            .background(HermesColors.SurfaceCard).border(1.dp, if (expanded) tint.copy(alpha = 0.5f) else HermesColors.Border, shape)
            .clickable(onClick = onToggle).padding(13.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(note.title, color = HermesColors.TextPrimary, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (confidencePct != null) SmallChip("%$confidencePct", tint)
            if (note.visibility.equals("private", true)) SmallChip(S.t2("Gizli", "Private"), HermesColors.Danger)
        }
        Text(
            "${note.relativePath} · ${BotUiLogic.shortTime(note.updatedAt, now)}" + if (note.author.isNotBlank()) " · ${note.author}" else "",
            color = HermesColors.TextFaint, style = MaterialTheme.typography.labelSmall, modifier = Modifier.padding(top = 2.dp),
        )
        Text(
            note.body,
            color = HermesColors.TextSecondary,
            style = MaterialTheme.typography.bodySmall,
            maxLines = if (expanded) 40 else 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(top = 6.dp),
        )
        if (note.tags.isNotEmpty() || note.links.isNotEmpty()) {
            Row(Modifier.padding(top = 6.dp).horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                note.tags.forEach { SmallChip("#$it", HermesColors.Midground) }
                note.links.forEach { SmallChip("[[$it]]", tint) }
            }
        }
        if (expanded) {
            Spacer(Modifier.height(8.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End)) {
                PillButton(S.t2("Kopyala", "Copy"), onClick = onCopy)
                PillButton(S.t2("Paylaş", "Share"), tint = tint, onClick = onShare)
                PillButton(if (note.folder == BotSecondBrain.FOLDER_ARCHIVE) S.t2("Sil", "Delete") else S.t2("Arşivle", "Archive"), tint = HermesColors.Danger, onClick = onArchive)
            }
        }
    }
}
