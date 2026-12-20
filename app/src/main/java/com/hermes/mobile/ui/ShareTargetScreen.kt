package com.hermes.mobile.ui

import androidx.activity.compose.BackHandler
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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.hermes.mobile.data.HermesSession
import com.hermes.mobile.data.StagedIncomingItem
import com.hermes.mobile.data.db.ProjectEntity
import com.hermes.mobile.ui.theme.HermesColors
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Şu an açık olan sohbetin hızlı ekleme özeti (`ShareTargetScreen` üst kartı).
 */
data class OpenSessionShareTarget(
    val liveId: String,
    val dbId: String,
    val title: String,
    val busy: Boolean = false,
    val projectName: String? = null,
)

/**
 * Evrensel Dosya / Görsel / Belge / Metin Yönlendirme Hedef Seçici (v9.0.3).
 *
 * Android'de herhangi bir uygulamadan (Galeri, WhatsApp, UYAP, Dosyalar, Tarayıcı)
 * tekli veya çoklu görsel, PDF, UYAP `.udf`, Word/Excel, ses, video, arşiv ya da metin
 * Hermes Mobil'e paylaşıldığında veya "Birlikte Aç → Hermes ile İncele" seçildiğinde açılır:
 *
 * 1. **✨ Yeni Başlık Aç:** Düzenlenebilir **Başlık Adı** kutusu (içerik/dosya türünden akıllı
 *    öneriyle dolu gelir, tek dokunuşla silinip özel başlık yazılabilir) + opsiyonel **Proje**
 *    seçimi + **`➕ Yeni Başlık Aç`** (taslağa ekler) ve **`⚡ Başlık Aç & Gönder`**.
 * 2. **💬 Açık veya Mevcut Bir Oturuma Ekle:** En üstte **`🟢 Şu An Açık Oturum`** kartı
 *    (açık sohbeti sıfırlamadan dosyayı/resmi doğrudan açık oturuma ekler!) + arama kutusu ve
 *    hem aktif çalışan hem son oturumları kapsayan 30 oturumluk liste.
 */
@Composable
fun ShareTargetScreen(
    textSnippet: String?,
    fileNote: String?,
    recentSessions: List<HermesSession>,
    onNewTopic: () -> Unit,
    onPickSession: (HermesSession) -> Unit,
    onCancel: () -> Unit,
    titleOf: (HermesSession) -> String = { it.title },
    incomingItems: List<StagedIncomingItem> = emptyList(),
    suggestedTitle: String = "",
    currentOpenSession: OpenSessionShareTarget? = null,
    candidateRows: List<DrawerRow> = emptyList(),
    projects: List<ProjectEntity> = emptyList(),
    defaultProjectId: String? = null,
    projectNameOfRow: (DrawerRow) -> String? = { null },
    busyOfRow: (DrawerRow) -> Boolean = { it.working },
    onCreateTitledTopic: ((title: String, promptNote: String?, projectId: String?, sendImmediately: Boolean) -> Unit)? = null,
    onAppendToOpenSession: ((promptNote: String?, sendImmediately: Boolean) -> Unit)? = null,
    onPickDrawerRow: ((row: DrawerRow, promptNote: String?, sendImmediately: Boolean) -> Unit)? = null,
) {
    BackHandler(onBack = onCancel)

    val initialSuggested = remember(suggestedTitle, incomingItems, textSnippet, fileNote) {
        suggestedTitle.ifBlank {
            if (incomingItems.isNotEmpty() || !textSnippet.isNullOrBlank()) {
                SmartSessionTitle.suggestTitleForIncomingShare(incomingItems, textSnippet)
            } else if (!fileNote.isNullOrBlank()) {
                SmartSessionTitle.humanizeIfCryptic(fileNote.substringBefore(" ("), null) ?: fileNote
            } else {
                ""
            }
        }
    }
    var customTitle by rememberSaveable(initialSuggested) { mutableStateOf(initialSuggested) }
    var promptNote by rememberSaveable(textSnippet) { mutableStateOf(textSnippet?.trim().orEmpty()) }
    var selectedProjectId by rememberSaveable(defaultProjectId) { mutableStateOf(defaultProjectId) }
    var sessionQuery by rememberSaveable { mutableStateOf("") }

    val openCanonicalIds = remember(currentOpenSession) {
        setOfNotNull(
            currentOpenSession?.liveId?.takeIf { it.isNotBlank() },
            currentOpenSession?.dbId?.takeIf { it.isNotBlank() },
        )
    }

    val filteredDrawerRows = remember(candidateRows, sessionQuery, openCanonicalIds, busyOfRow) {
        val q = sessionQuery.trim().lowercase(Locale.ROOT)
        candidateRows
            .filter { row ->
                (!row.isChild || isUserBranchRow(row)) &&
                    !row.archived &&
                    row.liveId !in openCanonicalIds &&
                    row.dbId !in openCanonicalIds &&
                    (q.isEmpty() ||
                        row.title.lowercase(Locale.ROOT).contains(q) ||
                        row.preview.lowercase(Locale.ROOT).contains(q))
            }
            .sortedWith(
                compareByDescending<DrawerRow> { busyOfRow(it) || it.working || it.dot == "green" }
                    .thenByDescending { it.pinned }
                    .thenByDescending { it.epochSeconds }
            )
            .take(30)
    }

    val fallbackRecentSessions = remember(recentSessions, sessionQuery, openCanonicalIds, titleOf) {
        if (candidateRows.isNotEmpty()) emptyList()
        else {
            val q = sessionQuery.trim().lowercase(Locale.ROOT)
            recentSessions
                .filter { s ->
                    s.id !in openCanonicalIds &&
                        (q.isEmpty() || titleOf(s).lowercase(Locale.ROOT).contains(q))
                }
                .take(25)
        }
    }

    val selectableProjects = remember(projects) {
        projects.sortedWith(compareByDescending<ProjectEntity> { it.pinned }.thenBy { it.name })
    }

    Column(
        Modifier
            .fillMaxSize()
            .background(HermesColors.Background)
            .padding(horizontal = 14.dp),
    ) {
        // ── Üst Başlık Çubuğu ──────────────────────────────────────────────
        Row(
            Modifier
                .fillMaxWidth()
                .padding(top = 10.dp, bottom = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                Text(
                    S.t2("Hermes'e Yönlendir", "Send to Hermes"),
                    color = HermesColors.TextPrimary,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                )
                Text(
                    S.t2(
                        "Yeni bir başlık açın veya açık/mevcut oturuma ekleyin",
                        "Open a new titled topic or add to an open/existing session",
                    ),
                    color = HermesColors.TextMuted,
                    style = MaterialTheme.typography.labelSmall,
                )
            }
            Surface(
                onClick = onCancel,
                shape = RoundedCornerShape(10.dp),
                color = HermesColors.SurfaceDim,
            ) {
                Text(
                    S.t2("Vazgeç", "Cancel"),
                    color = HermesColors.TextSecondary,
                    style = MaterialTheme.typography.labelMedium,
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp),
                )
            }
        }

        LazyColumn(
            modifier = Modifier.weight(1f).fillMaxWidth(),
            contentPadding = PaddingValues(bottom = 18.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            // ── 1. Gelen Dosya / Görsel / Metin Özeti + Opsiyonel Talimat Notu ──
            item(key = "incoming-payload-card") {
                IncomingPayloadCard(
                    items = incomingItems,
                    fallbackFileNote = fileNote,
                    promptNote = promptNote,
                    onPromptNoteChange = { promptNote = it },
                )
            }

            // ── 2. ✨ Yeni Başlık Aç Kartı (Düzenlenebilir Başlık + Proje Seçimi) ──
            item(key = "new-titled-topic-card") {
                Surface(
                    shape = RoundedCornerShape(16.dp),
                    color = HermesColors.SurfaceCard,
                    modifier = Modifier
                        .fillMaxWidth()
                        .border(1.dp, HermesColors.Midground.copy(alpha = 0.55f), RoundedCornerShape(16.dp)),
                ) {
                    Column(
                        Modifier.padding(13.dp),
                        verticalArrangement = Arrangement.spacedBy(9.dp),
                    ) {
                        Text(
                            S.t2("✨ Yeni Başlık Aç", "✨ Open New Titled Topic"),
                            color = HermesColors.TextPrimary,
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Bold,
                        )

                        OutlinedTextField(
                            value = customTitle,
                            onValueChange = { customTitle = it.take(70) },
                            singleLine = true,
                            label = {
                                Text(
                                    S.t2("Başlık adı (istediğiniz gibi yazabilirsiniz)", "Topic title"),
                                    style = MaterialTheme.typography.labelSmall,
                                )
                            },
                            placeholder = {
                                Text(
                                    initialSuggested.ifBlank { S.t2("Örn: Tapu Kaydı İncelemesi", "e.g. Photo Review") },
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            },
                            trailingIcon = {
                                if (customTitle.isNotEmpty()) {
                                    IconButton(onClick = { customTitle = "" }) {
                                        Icon(
                                            Icons.Default.Close,
                                            contentDescription = S.t2("Başlığı temizle", "Clear title"),
                                            tint = HermesColors.TextMuted,
                                            modifier = Modifier.size(18.dp),
                                        )
                                    }
                                }
                            },
                            modifier = Modifier.fillMaxWidth(),
                        )

                        if (selectableProjects.isNotEmpty()) {
                            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                Text(
                                    S.t2("📁 Proje (opsiyonel)", "📁 Project (optional)"),
                                    color = HermesColors.TextMuted,
                                    style = MaterialTheme.typography.labelSmall,
                                )
                                Row(
                                    Modifier
                                        .fillMaxWidth()
                                        .horizontalScroll(rememberScrollState()),
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                ) {
                                    ShareProjectChip(
                                        label = S.t2("Projesiz", "Unfiled"),
                                        selected = selectedProjectId == null,
                                        onClick = { selectedProjectId = null },
                                    )
                                    selectableProjects.forEach { proj ->
                                        ShareProjectChip(
                                            label = if (proj.parentProjectId != null) "↳ ${proj.name}" else proj.name,
                                            selected = selectedProjectId == proj.id,
                                            onClick = {
                                                selectedProjectId = if (selectedProjectId == proj.id) null else proj.id
                                            },
                                        )
                                    }
                                }
                            }
                        }

                        Row(
                            Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Surface(
                                onClick = {
                                    val resolvedTitle = customTitle.trim().ifBlank { initialSuggested.ifBlank { "Yeni Konu" } }
                                    val noteArg = promptNote.trim().takeIf { it.isNotEmpty() }
                                    if (onCreateTitledTopic != null) {
                                        onCreateTitledTopic(resolvedTitle, noteArg, selectedProjectId, false)
                                    } else {
                                        onNewTopic()
                                    }
                                },
                                shape = RoundedCornerShape(12.dp),
                                color = HermesColors.Midground.copy(alpha = 0.16f),
                                modifier = Modifier
                                    .weight(1f)
                                    .border(1.dp, HermesColors.Midground.copy(alpha = 0.45f), RoundedCornerShape(12.dp)),
                            ) {
                                Box(
                                    Modifier.padding(horizontal = 10.dp, vertical = 11.dp),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Text(
                                        S.t2("➕ Yeni Başlık Aç", "➕ Open Topic"),
                                        color = HermesColors.Midground,
                                        style = MaterialTheme.typography.labelMedium,
                                        fontWeight = FontWeight.SemiBold,
                                        maxLines = 1,
                                    )
                                }
                            }

                            Surface(
                                onClick = {
                                    val resolvedTitle = customTitle.trim().ifBlank { initialSuggested.ifBlank { "Yeni Konu" } }
                                    val noteArg = promptNote.trim().takeIf { it.isNotEmpty() }
                                    if (onCreateTitledTopic != null) {
                                        onCreateTitledTopic(resolvedTitle, noteArg, selectedProjectId, true)
                                    } else {
                                        onNewTopic()
                                    }
                                },
                                shape = RoundedCornerShape(12.dp),
                                color = HermesColors.Midground,
                                modifier = Modifier.weight(1f),
                            ) {
                                Box(
                                    Modifier.padding(horizontal = 10.dp, vertical = 11.dp),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Text(
                                        S.t2("⚡ Aç & Gönder", "⚡ Open & Send"),
                                        color = HermesColors.OnAccent,
                                        style = MaterialTheme.typography.labelMedium,
                                        fontWeight = FontWeight.Bold,
                                        maxLines = 1,
                                    )
                                }
                            }
                        }
                    }
                }
            }

            // ── 3. 🟢 Şu An Açık Oturuma Ekle (Açık bir sohbet varsa en üstte vurgulu) ──
            if (currentOpenSession != null && onAppendToOpenSession != null) {
                item(key = "open-session-card") {
                    Surface(
                        shape = RoundedCornerShape(16.dp),
                        color = HermesColors.Online.copy(alpha = 0.10f),
                        modifier = Modifier
                            .fillMaxWidth()
                            .border(1.dp, HermesColors.Online.copy(alpha = 0.55f), RoundedCornerShape(16.dp)),
                    ) {
                        Column(
                            Modifier.padding(13.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                Box(
                                    Modifier
                                        .size(9.dp)
                                        .clip(CircleShape)
                                        .background(HermesColors.Online),
                                )
                                Text(
                                    S.t2("Şu An Açık Oturum", "Currently Open Session"),
                                    color = HermesColors.Online,
                                    style = MaterialTheme.typography.labelMedium,
                                    fontWeight = FontWeight.Bold,
                                    modifier = Modifier.weight(1f),
                                )
                                if (!currentOpenSession.projectName.isNullOrBlank()) {
                                    Text(
                                        "📁 ${currentOpenSession.projectName}",
                                        color = HermesColors.Midground,
                                        style = MaterialTheme.typography.labelSmall,
                                    )
                                }
                            }

                            Text(
                                currentOpenSession.title.ifBlank { S.t2("Açık Sohbet", "Active Chat") },
                                color = HermesColors.TextPrimary,
                                style = MaterialTheme.typography.bodyLarge,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                            )

                            Row(
                                Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                Surface(
                                    onClick = {
                                        onAppendToOpenSession(promptNote.trim().takeIf { it.isNotEmpty() }, false)
                                    },
                                    shape = RoundedCornerShape(11.dp),
                                    color = HermesColors.SurfaceCard,
                                    modifier = Modifier
                                        .weight(1f)
                                        .border(1.dp, HermesColors.Online.copy(alpha = 0.45f), RoundedCornerShape(11.dp)),
                                ) {
                                    Box(
                                        Modifier.padding(horizontal = 10.dp, vertical = 10.dp),
                                        contentAlignment = Alignment.Center,
                                    ) {
                                        Text(
                                            S.t2("➕ Bu Oturuma Ekle", "➕ Add to Open Chat"),
                                            color = HermesColors.TextPrimary,
                                            style = MaterialTheme.typography.labelMedium,
                                            fontWeight = FontWeight.SemiBold,
                                            maxLines = 1,
                                        )
                                    }
                                }
                                Surface(
                                    onClick = {
                                        onAppendToOpenSession(promptNote.trim().takeIf { it.isNotEmpty() }, true)
                                    },
                                    shape = RoundedCornerShape(11.dp),
                                    color = HermesColors.Online,
                                    modifier = Modifier.weight(1f),
                                ) {
                                    Box(
                                        Modifier.padding(horizontal = 10.dp, vertical = 10.dp),
                                        contentAlignment = Alignment.Center,
                                    ) {
                                        Text(
                                            S.t2("⚡ Ekle & Gönder", "⚡ Add & Send"),
                                            color = HermesColors.Background,
                                            style = MaterialTheme.typography.labelMedium,
                                            fontWeight = FontWeight.Bold,
                                            maxLines = 1,
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }

            // ── 4. 💬 Mevcut Bir Oturuma Ekle (Arama + Aktif & Son Oturumlar) ──
            item(key = "existing-sessions-header") {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    HorizontalDivider(color = HermesColors.Border)
                    Text(
                        S.t2("💬 Mevcut Bir Oturuma Ekle", "💬 Add to an Existing Session"),
                        color = HermesColors.TextPrimary,
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                    )
                    OutlinedTextField(
                        value = sessionQuery,
                        onValueChange = { sessionQuery = it },
                        singleLine = true,
                        leadingIcon = {
                            Icon(
                                Icons.Default.Search,
                                contentDescription = null,
                                tint = HermesColors.TextMuted,
                                modifier = Modifier.size(18.dp),
                            )
                        },
                        trailingIcon = {
                            if (sessionQuery.isNotEmpty()) {
                                IconButton(onClick = { sessionQuery = "" }) {
                                    Icon(
                                        Icons.Default.Close,
                                        contentDescription = S.t2("Aramayı temizle", "Clear"),
                                        tint = HermesColors.TextMuted,
                                        modifier = Modifier.size(16.dp),
                                    )
                                }
                            }
                        },
                        placeholder = {
                            Text(
                                S.t2("Oturum başlığı veya içerik ara…", "Search session title or preview…"),
                                style = MaterialTheme.typography.bodySmall,
                            )
                        },
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            }

            if (candidateRows.isNotEmpty()) {
                if (filteredDrawerRows.isEmpty()) {
                    item(key = "no-matching-rows") {
                        Text(
                            S.t2("Eşleşen oturum bulunamadı.", "No matching sessions found."),
                            color = HermesColors.TextFaint,
                            style = MaterialTheme.typography.bodyMedium,
                            modifier = Modifier.padding(vertical = 8.dp),
                        )
                    }
                } else {
                    items(filteredDrawerRows, key = { "share-row-${it.key}" }) { row ->
                        val noteArg = promptNote.trim().takeIf { it.isNotEmpty() }
                        ShareTargetDrawerRowItem(
                            row = row,
                            busy = busyOfRow(row),
                            projectName = projectNameOfRow(row),
                            onAttachDraft = {
                                onPickDrawerRow?.invoke(row, noteArg, false)
                            },
                            onAttachAndSend = {
                                onPickDrawerRow?.invoke(row, noteArg, true)
                            },
                        )
                    }
                }
            } else if (fallbackRecentSessions.isEmpty()) {
                item(key = "no-sessions-empty") {
                    Text(
                        S.t2("Henüz başka oturum yok.", "No other sessions yet."),
                        color = HermesColors.TextFaint,
                        style = MaterialTheme.typography.bodyMedium,
                        modifier = Modifier.padding(vertical = 8.dp),
                    )
                }
            } else {
                items(fallbackRecentSessions, key = { "share-legacy-${it.id}" }) { s ->
                    ShareTargetLegacyRow(
                        session = s,
                        title = titleOf(s).ifBlank { S.t2("Oturum", "Session") },
                        onClick = { onPickSession(s) },
                    )
                }
            }
        }
    }
}

@Composable
private fun IncomingPayloadCard(
    items: List<StagedIncomingItem>,
    fallbackFileNote: String?,
    promptNote: String,
    onPromptNoteChange: (String) -> Unit,
) {
    Surface(
        shape = RoundedCornerShape(14.dp),
        color = HermesColors.SurfaceDim,
        modifier = Modifier
            .fillMaxWidth()
            .border(1.dp, HermesColors.Border, RoundedCornerShape(14.dp)),
    ) {
        Column(
            Modifier.padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            if (items.isNotEmpty()) {
                Text(
                    S.t2(
                        "📎 Yönlendirilen İçerik (${items.size} dosya)",
                        "📎 Shared Content (${items.size} file(s))",
                    ),
                    color = HermesColors.TextSecondary,
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.SemiBold,
                )
                items.take(5).forEach { item ->
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(9.dp))
                            .background(HermesColors.SurfaceCard)
                            .padding(horizontal = 10.dp, vertical = 7.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Text(fileBadgeIcon(item), style = MaterialTheme.typography.bodyMedium)
                        Column(Modifier.weight(1f)) {
                            Text(
                                item.displayName,
                                color = HermesColors.TextPrimary,
                                style = MaterialTheme.typography.bodySmall,
                                fontWeight = FontWeight.Medium,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            val meta = buildList {
                                add(fileKindLabelTr(item))
                                if (item.sizeBytes > 0) add(formatFileSizeShort(item.sizeBytes))
                                item.contextHint?.takeIf { it.isNotBlank() }?.let { add(it) }
                            }.joinToString(" · ")
                            Text(
                                meta,
                                color = HermesColors.TextMuted,
                                style = MaterialTheme.typography.labelSmall,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
                if (items.size > 5) {
                    Text(
                        S.t2("+ ${items.size - 5} dosya daha eklenecek", "+ ${items.size - 5} more files"),
                        color = HermesColors.TextMuted,
                        style = MaterialTheme.typography.labelSmall,
                    )
                }
            } else if (!fallbackFileNote.isNullOrBlank()) {
                Text(
                    "📎 $fallbackFileNote",
                    color = HermesColors.TextPrimary,
                    style = MaterialTheme.typography.bodySmall,
                    fontWeight = FontWeight.Medium,
                )
            }

            OutlinedTextField(
                value = promptNote,
                onValueChange = onPromptNoteChange,
                maxLines = 3,
                label = {
                    Text(
                        S.t2("Mesaj / Talimat Notu (opsiyonel)", "Prompt / Note (optional)"),
                        style = MaterialTheme.typography.labelSmall,
                    )
                },
                placeholder = {
                    Text(
                        S.t2(
                            "Örn: Bu görseli incele / Bu raporu özetle…",
                            "e.g. Inspect this image / Summarize this file…",
                        ),
                        style = MaterialTheme.typography.bodySmall,
                    )
                },
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }
}

@Composable
private fun ShareProjectChip(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
) {
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(16.dp),
        color = if (selected) HermesColors.Midground else HermesColors.SurfaceDim,
        modifier = Modifier.border(
            1.dp,
            if (selected) HermesColors.Midground else HermesColors.Border,
            RoundedCornerShape(16.dp),
        ),
    ) {
        Text(
            label,
            color = if (selected) HermesColors.OnAccent else HermesColors.TextSecondary,
            style = MaterialTheme.typography.labelSmall,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
            modifier = Modifier.padding(horizontal = 11.dp, vertical = 6.dp),
        )
    }
}

@Composable
private fun ShareTargetDrawerRowItem(
    row: DrawerRow,
    busy: Boolean,
    projectName: String?,
    onAttachDraft: () -> Unit,
    onAttachAndSend: () -> Unit,
) {
    val fmt = remember { SimpleDateFormat("dd.MM HH:mm", Locale.getDefault()) }
    val whenLabel = row.epochSeconds.takeIf { it > 0 }?.let { fmt.format(Date((it * 1000).toLong())) }.orEmpty()
    val liveActive = busy || row.working || row.dot == "green"

    Surface(
        onClick = onAttachDraft,
        shape = RoundedCornerShape(12.dp),
        color = HermesColors.SurfaceCard,
        modifier = Modifier
            .fillMaxWidth()
            .border(
                1.dp,
                if (liveActive) HermesColors.Online.copy(alpha = 0.45f) else HermesColors.Border,
                RoundedCornerShape(12.dp),
            ),
    ) {
        Row(
            Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    if (liveActive) {
                        Box(
                            Modifier
                                .size(8.dp)
                                .clip(CircleShape)
                                .background(HermesColors.Online),
                        )
                    }
                    Text(
                        displayLabel(row.title),
                        color = HermesColors.TextPrimary,
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false),
                    )
                }
                if (row.preview.isNotBlank()) {
                    Text(
                        row.preview,
                        color = HermesColors.TextSecondary,
                        style = MaterialTheme.typography.labelSmall,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                val metaParts = buildList {
                    if (liveActive) add(S.t2("⚡ aktif", "⚡ active"))
                    if (!projectName.isNullOrBlank()) add("📁 $projectName")
                    if (whenLabel.isNotBlank()) add(whenLabel)
                }
                if (metaParts.isNotEmpty()) {
                    Text(
                        metaParts.joinToString(" · "),
                        color = if (liveActive) HermesColors.Online else HermesColors.TextMuted,
                        style = MaterialTheme.typography.labelSmall,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }

            Surface(
                onClick = onAttachDraft,
                shape = RoundedCornerShape(9.dp),
                color = HermesColors.Midground.copy(alpha = 0.14f),
            ) {
                Text(
                    S.t2("➕ Ekle", "➕ Add"),
                    color = HermesColors.Midground,
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.padding(horizontal = 9.dp, vertical = 7.dp),
                )
            }
            Surface(
                onClick = onAttachAndSend,
                shape = RoundedCornerShape(9.dp),
                color = HermesColors.Midground,
            ) {
                Text(
                    "⚡",
                    color = HermesColors.OnAccent,
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.padding(horizontal = 9.dp, vertical = 7.dp),
                )
            }
        }
    }
}

@Composable
private fun ShareTargetLegacyRow(
    session: HermesSession,
    title: String,
    onClick: () -> Unit,
) {
    val fmt = remember { SimpleDateFormat("dd MMM · HH:mm", Locale.getDefault()) }
    val whenLabel = session.startedAt?.let { fmt.format(Date((it * 1000).toLong())) } ?: ""
    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .background(HermesColors.SurfaceCard)
            .clickable { onClick() }
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(
                title,
                color = HermesColors.TextPrimary,
                style = MaterialTheme.typography.bodyMedium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            val meta = listOf(session.model.orEmpty(), whenLabel).filter { it.isNotBlank() }
            if (meta.isNotEmpty()) {
                Spacer(Modifier.width(4.dp))
                Text(
                    meta.joinToString(" · "),
                    color = HermesColors.TextMuted,
                    style = MaterialTheme.typography.labelSmall,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

private fun fileBadgeIcon(item: StagedIncomingItem): String {
    val ext = item.displayName.substringAfterLast('.', "").lowercase(Locale.ROOT)
    return when {
        item.isVisionImage || item.mimeType.startsWith("image/") -> "🖼"
        ext == "udf" -> "⚖️"
        ext == "pdf" -> "📄"
        ext in setOf("doc", "docx", "rtf", "txt", "md") -> "📝"
        ext in setOf("xls", "xlsx", "csv") -> "📊"
        item.mimeType.startsWith("audio/") || ext in setOf("ogg", "opus", "m4a", "mp3", "wav") -> "🎙"
        item.mimeType.startsWith("video/") || ext in setOf("mp4", "mov", "mkv", "webm") -> "🎬"
        ext in setOf("zip", "rar", "7z") -> "📦"
        else -> "📎"
    }
}

private fun fileKindLabelTr(item: StagedIncomingItem): String {
    val ext = item.displayName.substringAfterLast('.', "").lowercase(Locale.ROOT)
    return when {
        item.isVisionImage || item.mimeType.startsWith("image/") -> "Görsel"
        ext == "udf" -> "UYAP UDF"
        ext == "pdf" -> "PDF"
        ext in setOf("doc", "docx") -> "Word"
        ext in setOf("xls", "xlsx", "csv") -> "Tablo"
        item.mimeType.startsWith("audio/") || ext in setOf("ogg", "opus", "m4a", "mp3", "wav") -> "Ses"
        item.mimeType.startsWith("video/") || ext in setOf("mp4", "mov", "mkv", "webm") -> "Video"
        ext in setOf("zip", "rar", "7z") -> "Arşiv"
        ext.isNotBlank() -> ext.uppercase(Locale.ROOT)
        else -> "Dosya"
    }
}

private fun formatFileSizeShort(bytes: Long): String = when {
    bytes >= 1024L * 1024L -> String.format(Locale.US, "%.1f MB", bytes / (1024.0 * 1024.0))
    bytes >= 1024L -> "${bytes / 1024L} KB"
    else -> "$bytes B"
}
