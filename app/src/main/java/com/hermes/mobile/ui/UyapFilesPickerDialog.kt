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
import androidx.compose.foundation.layout.imePadding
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
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.filled.AttachFile
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import com.hermes.mobile.data.UyapBridgeCase
import com.hermes.mobile.data.UyapBridgeClient
import com.hermes.mobile.data.UyapBridgeFile
import com.hermes.mobile.data.UyapBridgeStatus
import com.hermes.mobile.ui.theme.HermesColors
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Hermes Mobil içinden UYAP Plus (`com.udfpro.mobil`) dosyalarını ve aktif bilirkişi
 * davalarını doğrudan sorgulayıp sohbete ekleyen veya UYAP Plus'tan indirilmesini isteyen pencere.
 */
@Composable
fun UyapFilesPickerDialog(
    onAttachStagedFiles: (List<com.hermes.mobile.data.StagedIncomingItem>, contextNote: String) -> Unit,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    val client = remember(context) { UyapBridgeClient(context) }
    val scope = rememberCoroutineScope()

    var activeTab by remember { mutableStateOf("FILES") } // FILES | CASES
    var query by remember { mutableStateOf("") }
    var selectedFolder by remember { mutableStateOf<String?>(null) }
    var selectedPaths by remember { mutableStateOf<Set<String>>(emptySet()) }
    var status by remember { mutableStateOf<UyapBridgeStatus?>(null) }
    var files by remember { mutableStateOf<List<UyapBridgeFile>>(emptyList()) }
    var cases by remember { mutableStateOf<List<UyapBridgeCase>>(emptyList()) }
    var loading by remember { mutableStateOf(true) }
    var attaching by remember { mutableStateOf(false) }
    var errorMsg by remember { mutableStateOf<String?>(null) }
    var reloadTick by remember { mutableIntStateOf(0) }

    LaunchedEffect(reloadTick) {
        loading = true
        errorMsg = null
        val (st, fl, cs) = withContext(Dispatchers.IO) {
            val s = client.ping()
            if (!s.connected) {
                Triple(s, emptyList(), emptyList())
            } else {
                val fList = client.listFiles(limit = 150).getOrDefault(emptyList())
                val cList = client.listCases(limit = 80).getOrDefault(emptyList())
                Triple(s, fList, cList)
            }
        }
        status = st
        files = fl
        cases = cs
        errorMsg = st.error
        loading = false
    }

    val folders = remember(files) {
        files.map { it.caseFolder }.filter { it.isNotBlank() }.distinct()
    }
    val filteredFiles = remember(files, query, selectedFolder) {
        val q = query.trim()
        files.filter { f ->
            val folderOk = selectedFolder.isNullOrBlank() || f.caseFolder.equals(selectedFolder, ignoreCase = true)
            val qOk = q.isBlank() ||
                f.name.contains(q, ignoreCase = true) ||
                f.caseFolder.contains(q, ignoreCase = true) ||
                f.kind.contains(q, ignoreCase = true)
            folderOk && qOk
        }
    }
    val filteredCases = remember(cases, query) {
        val q = query.trim()
        cases.filter { c ->
            q.isBlank() ||
                c.esasNo.contains(q, ignoreCase = true) ||
                c.mahkeme.contains(q, ignoreCase = true) ||
                c.gorevTuru.contains(q, ignoreCase = true)
        }
    }
    val selectedFileObjects = remember(files, selectedPaths) {
        files.filter { it.relPath in selectedPaths }
    }

    BackHandler(enabled = true) {
        if (!attaching) onDismiss()
    }
    Surface(
        color = HermesColors.Background,
        modifier = Modifier
            .fillMaxSize()
            .zIndex(90f),
    ) {
        Column(
            Modifier
                .fillMaxSize()
                .background(HermesColors.Background)
                .statusBarsPadding()
                .navigationBarsPadding()
                .imePadding(),
        ) {
            // ── Üst Başlık ──────────────────────────────────────────────
            Row(
                Modifier
                    .fillMaxWidth()
                    .background(HermesColors.Surface)
                    .padding(horizontal = 8.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                IconButton(enabled = !attaching, onClick = onDismiss) {
                    Icon(Icons.Default.Close, contentDescription = "Kapat", tint = HermesColors.TextPrimary)
                }
                Column(Modifier.weight(1f)) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        Box(
                            Modifier
                                .size(8.dp)
                                .clip(CircleShape)
                                .background(if (status?.connected == true) HermesColors.Online else HermesColors.Danger),
                        )
                        Text(
                            text = "UYAP Plus'tan Dosya İste",
                            color = HermesColors.TextPrimary,
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold,
                        )
                    }
                    Text(
                        text = when {
                            loading -> "UYAP Plus bağlantısı kontrol ediliyor…"
                            status?.connected == true ->
                                "${status!!.app} v${status!!.version} · ${status!!.fileCount} dosya · ${status!!.activeTaskCount} aktif iş"
                            else -> status?.error ?: "Bağlantı yok"
                        },
                        color = HermesColors.TextMuted,
                        style = MaterialTheme.typography.labelSmall,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                IconButton(enabled = !loading && !attaching, onClick = { reloadTick++ }) {
                    Icon(Icons.Default.Refresh, contentDescription = "Yenile", tint = HermesColors.TextSecondary)
                }
                if (status?.installed == true) {
                    IconButton(
                        enabled = !attaching,
                        onClick = { client.openUyapToRequestFiles(esasNo = query.trim()) },
                    ) {
                        Icon(
                            Icons.AutoMirrored.Filled.OpenInNew,
                            contentDescription = "UYAP Plus'ı aç",
                            tint = HermesColors.Midground,
                        )
                    }
                }
            }

            // ── Arama + Sekme Seçici ────────────────────────────────────
            Column(
                Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                OutlinedTextField(
                    value = query,
                    onValueChange = { query = it },
                    placeholder = { Text("Esas no, mahkeme veya evrak adı ara…") },
                    leadingIcon = { Icon(Icons.Default.Search, null, tint = HermesColors.TextMuted, modifier = Modifier.size(18.dp)) },
                    trailingIcon = if (query.isNotEmpty()) {
                        {
                            IconButton(onClick = { query = "" }) {
                                Icon(Icons.Default.Close, "Temizle", tint = HermesColors.TextSecondary, modifier = Modifier.size(18.dp))
                            }
                        }
                    } else null,
                    singleLine = true,
                    shape = MaterialTheme.shapes.large,
                    modifier = Modifier.fillMaxWidth(),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedTextColor = HermesColors.TextPrimary,
                        unfocusedTextColor = HermesColors.TextPrimary,
                        focusedBorderColor = HermesColors.BorderStrong,
                        unfocusedBorderColor = HermesColors.Border,
                    ),
                )

                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf(
                        "FILES" to "Dosyalar (${filteredFiles.size})",
                        "CASES" to "UYAP İşlerim (${filteredCases.size})",
                    ).forEach { (id, label) ->
                        val sel = activeTab == id
                        Surface(
                            onClick = { activeTab = id },
                            shape = RoundedCornerShape(18.dp),
                            color = if (sel) HermesColors.Midground else HermesColors.SurfaceCard,
                            modifier = Modifier.border(
                                1.dp,
                                if (sel) HermesColors.Midground else HermesColors.Border,
                                RoundedCornerShape(18.dp),
                            ),
                        ) {
                            Text(
                                text = label,
                                color = if (sel) HermesColors.OnAccent else HermesColors.TextSecondary,
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = if (sel) FontWeight.SemiBold else FontWeight.Normal,
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                            )
                        }
                    }
                }

                if (activeTab == "FILES" && folders.isNotEmpty()) {
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Surface(
                            onClick = { selectedFolder = null },
                            shape = RoundedCornerShape(14.dp),
                            color = if (selectedFolder == null) HermesColors.Midground.copy(alpha = 0.2f) else HermesColors.SurfaceDim,
                        ) {
                            Text(
                                "Tümü",
                                color = HermesColors.TextPrimary,
                                style = MaterialTheme.typography.labelSmall,
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                            )
                        }
                        folders.forEach { folder ->
                            val sel = selectedFolder == folder
                            Surface(
                                onClick = { selectedFolder = if (sel) null else folder },
                                shape = RoundedCornerShape(14.dp),
                                color = if (sel) HermesColors.Midground else HermesColors.SurfaceDim,
                            ) {
                                Text(
                                    folder,
                                    color = if (sel) HermesColors.OnAccent else HermesColors.TextSecondary,
                                    style = MaterialTheme.typography.labelSmall,
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                                )
                            }
                        }
                    }
                }
            }

            // ── İçerik Listesi ──────────────────────────────────────────
            Box(Modifier.weight(1f).fillMaxWidth()) {
                when {
                    loading -> {
                        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                            CircularProgressIndicator(color = HermesColors.Midground)
                        }
                    }
                    status?.connected != true -> {
                        Column(
                            Modifier
                                .fillMaxWidth()
                                .padding(20.dp)
                                .clip(MaterialTheme.shapes.large)
                                .background(HermesColors.SurfaceCard)
                                .border(1.dp, HermesColors.Border, MaterialTheme.shapes.large)
                                .padding(16.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Text("UYAP Plus Köprüsü Hazır Değil", color = HermesColors.TextPrimary, fontWeight = FontWeight.SemiBold)
                            Text(
                                errorMsg ?: "UYAP Plus uygulamasının v2.17.3+ sürümü kurulu olmalı.",
                                color = HermesColors.TextSecondary,
                                style = MaterialTheme.typography.bodySmall,
                            )
                            TextButton(onClick = { reloadTick++ }) {
                                Text("Tekrar Dene", color = HermesColors.Midground)
                            }
                        }
                    }
                    activeTab == "FILES" -> {
                        if (filteredFiles.isEmpty()) {
                            Column(
                                Modifier
                                    .fillMaxWidth()
                                    .padding(20.dp)
                                    .clip(MaterialTheme.shapes.large)
                                    .background(HermesColors.SurfaceCard)
                                    .border(1.dp, HermesColors.Border, MaterialTheme.shapes.large)
                                    .padding(16.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                Text("Eşleşen yerel dosya yok", color = HermesColors.TextPrimary, fontWeight = FontWeight.SemiBold)
                                Text(
                                    "Dosyayı UYAP Plus içinden indirip tekrar yenileyebilir veya doğrudan UYAP Plus'ı açıp gönderebilirsin.",
                                    color = HermesColors.TextSecondary,
                                    style = MaterialTheme.typography.bodySmall,
                                )
                                TextButton(onClick = { client.openUyapToRequestFiles(esasNo = query.trim()) }) {
                                    Text("UYAP Plus'ı Aç ve Dosya İste", color = HermesColors.Midground)
                                }
                            }
                        } else {
                            LazyColumn(
                                modifier = Modifier.fillMaxSize(),
                                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                items(filteredFiles, key = { it.relPath }) { item ->
                                    val checked = item.relPath in selectedPaths
                                    Row(
                                        Modifier
                                            .fillMaxWidth()
                                            .clip(MaterialTheme.shapes.medium)
                                            .background(if (checked) HermesColors.Midground.copy(alpha = 0.14f) else HermesColors.SurfaceCard)
                                            .border(
                                                1.dp,
                                                if (checked) HermesColors.Midground else HermesColors.Border,
                                                MaterialTheme.shapes.medium,
                                            )
                                            .clickable {
                                                selectedPaths = if (checked) selectedPaths - item.relPath else selectedPaths + item.relPath
                                            }
                                            .padding(horizontal = 8.dp, vertical = 8.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                    ) {
                                        Checkbox(
                                            checked = checked,
                                            onCheckedChange = { c ->
                                                selectedPaths = if (c) selectedPaths + item.relPath else selectedPaths - item.relPath
                                            },
                                        )
                                        Icon(
                                            Icons.Default.Description,
                                            contentDescription = null,
                                            tint = HermesColors.Midground,
                                            modifier = Modifier.size(18.dp),
                                        )
                                        Spacer(Modifier.width(8.dp))
                                        Column(Modifier.weight(1f)) {
                                            Text(
                                                text = item.name,
                                                color = HermesColors.TextPrimary,
                                                style = MaterialTheme.typography.bodyMedium,
                                                fontWeight = FontWeight.SemiBold,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                            )
                                            Text(
                                                text = "${item.kind} · ${UyapBridgeClient.formatSize(item.sizeBytes)} · ${item.caseFolder}",
                                                color = HermesColors.TextMuted,
                                                style = MaterialTheme.typography.labelSmall,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                    else -> {
                        LazyColumn(
                            modifier = Modifier.fillMaxSize(),
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            items(filteredCases, key = { it.id.ifBlank { "${it.mahkeme}_${it.esasNo}" } }) { c ->
                                Column(
                                    Modifier
                                        .fillMaxWidth()
                                        .clip(MaterialTheme.shapes.medium)
                                        .background(HermesColors.SurfaceCard)
                                        .border(1.dp, HermesColors.Border, MaterialTheme.shapes.medium)
                                        .padding(12.dp),
                                    verticalArrangement = Arrangement.spacedBy(6.dp),
                                ) {
                                    Text(
                                        text = "${c.mahkeme} · ${c.esasNo}",
                                        color = HermesColors.TextPrimary,
                                        style = MaterialTheme.typography.bodyMedium,
                                        fontWeight = FontWeight.SemiBold,
                                    )
                                    Text(
                                        text = listOfNotNull(
                                            c.gorevTuru.takeIf { it.isNotBlank() },
                                            c.durumLabel.takeIf { it.isNotBlank() },
                                            c.teslimTarihiIso.takeIf { it.isNotBlank() }?.let { "Teslim: $it" },
                                        ).joinToString(" · "),
                                        color = HermesColors.TextMuted,
                                        style = MaterialTheme.typography.labelSmall,
                                    )
                                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                        if (c.localFileCount > 0) {
                                            Surface(
                                                onClick = {
                                                    selectedFolder = c.localFolder.takeIf { it.isNotBlank() }
                                                    query = if (selectedFolder == null) c.esasNo else ""
                                                    activeTab = "FILES"
                                                },
                                                shape = RoundedCornerShape(10.dp),
                                                color = HermesColors.Midground,
                                            ) {
                                                Row(
                                                    Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                                                    verticalAlignment = Alignment.CenterVertically,
                                                    horizontalArrangement = Arrangement.spacedBy(5.dp),
                                                ) {
                                                    Icon(Icons.Default.FolderOpen, null, tint = HermesColors.OnAccent, modifier = Modifier.size(14.dp))
                                                    Text(
                                                        "Evrakları Gör (${c.localFileCount})",
                                                        color = HermesColors.OnAccent,
                                                        style = MaterialTheme.typography.labelSmall,
                                                        fontWeight = FontWeight.SemiBold,
                                                    )
                                                }
                                            }
                                        }
                                        Surface(
                                            onClick = {
                                                client.openUyapToRequestFiles(
                                                    esasNo = c.esasNo,
                                                    note = "${c.mahkeme} ${c.esasNo} evrakları istendi",
                                                )
                                            },
                                            shape = RoundedCornerShape(10.dp),
                                            color = HermesColors.SurfaceDim,
                                            modifier = Modifier.border(1.dp, HermesColors.Border, RoundedCornerShape(10.dp)),
                                        ) {
                                            Text(
                                                text = if (c.localFileCount > 0) "UYAP Plus'ta Aç" else "UYAP Plus'tan İste",
                                                color = HermesColors.TextPrimary,
                                                style = MaterialTheme.typography.labelSmall,
                                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }

            // ── Alt Aksiyon Çubuğu ──────────────────────────────────────
            if (selectedFileObjects.isNotEmpty()) {
                Row(
                    Modifier
                        .fillMaxWidth()
                        .background(HermesColors.Surface)
                        .border(1.dp, HermesColors.Border)
                        .padding(horizontal = 12.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(
                        text = "${selectedFileObjects.size} dosya seçili",
                        color = HermesColors.TextSecondary,
                        style = MaterialTheme.typography.labelMedium,
                        modifier = Modifier.weight(1f),
                    )
                    Surface(
                        onClick = {
                            if (attaching) return@Surface
                            attaching = true
                            scope.launch {
                                val inbox = com.hermes.mobile.data.ShareStaging.inboxDir(context.cacheDir)
                                val loaded = withContext(Dispatchers.IO) {
                                    selectedFileObjects.take(com.hermes.mobile.data.UyapBridgeContract.MAX_ATTACHED_FILES).mapNotNull { f ->
                                        client.stageFileToDisk(f, inbox).getOrNull()
                                    }
                                }
                                attaching = false
                                if (loaded.isNotEmpty()) {
                                    val folder = selectedFileObjects.firstOrNull()?.caseFolder.orEmpty()
                                    val note = if (folder.isNotBlank()) "UYAP Plus ($folder) evrakları eklendi." else ""
                                    onAttachStagedFiles(loaded, note)
                                } else {
                                    errorMsg = "Seçilen dosyalar okunamadı (100 MB sınırını kontrol edin)."
                                }
                            }
                        },
                        enabled = !attaching,
                        shape = RoundedCornerShape(12.dp),
                        color = HermesColors.Midground,
                    ) {
                        Row(
                            Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            if (attaching) {
                                CircularProgressIndicator(modifier = Modifier.size(15.dp), strokeWidth = 2.dp, color = HermesColors.OnAccent)
                            } else {
                                Icon(Icons.Default.AttachFile, null, tint = HermesColors.OnAccent, modifier = Modifier.size(16.dp))
                            }
                            Text(
                                text = if (attaching) "Alınıyor…" else "Sohbete Ekle (${selectedFileObjects.size})",
                                color = HermesColors.OnAccent,
                                style = MaterialTheme.typography.labelLarge,
                                fontWeight = FontWeight.SemiBold,
                            )
                        }
                    }
                }
            }
        }
    }
}
