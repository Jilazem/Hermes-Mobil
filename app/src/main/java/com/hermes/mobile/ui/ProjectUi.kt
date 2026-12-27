package com.hermes.mobile.ui

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.CloudDone
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.PushPin
import androidx.compose.material.icons.filled.SubdirectoryArrowRight
import androidx.compose.material.icons.filled.Sync
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.hermes.mobile.data.PROJECT_DOMAINS
import com.hermes.mobile.data.PROJECT_DOMAIN_ALL
import com.hermes.mobile.data.ProjectRepository
import com.hermes.mobile.data.db.ProjectEntity
import com.hermes.mobile.ui.theme.HermesColors

/**
 * 2+1 Proje Ağacı Şeridi + Hermes Mac Çift Yönlü Senkron (v9 Paket 1F):
 * - Satır 1: `+ Proje` + Mac Senkron düğmesi + Yatay Alan Çipleri (`Tümü | Adliye | Yazılım | Medya | Finans | Kişisel`).
 * - Satır 2: Projeler ve opsiyonel 1 seviye Alt-Projeler (uzun basma veya aktifken `✎` ile
 *   İsim Değiştir / Düzenle, Alt-Proje Ekle, Sabitle, Sil + `+ Yeni Sohbet`).
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun ProjectTreeBar(
    projects: List<ProjectEntity>,
    selectedDomain: String,
    selectedProjectId: String?,
    syncing: Boolean = false,
    projectLiveCounts: Map<String, Int> = emptyMap(),
    onSyncProjects: () -> Unit = {},
    onSelectDomain: (String) -> Unit,
    onSelectProject: (String?) -> Unit,
    onRequestCreateProject: (domain: String, parentProject: ProjectEntity?) -> Unit,
    onRequestEditProject: (ProjectEntity) -> Unit = {},
    onTogglePinProject: (ProjectEntity) -> Unit,
    onRequestDeleteProject: (ProjectEntity) -> Unit,
    onStartProjectChat: (ProjectEntity) -> Unit,
) {
    val visibleProjects = remember(projects, selectedDomain) {
        val filtered = if (selectedDomain == PROJECT_DOMAIN_ALL) {
            projects
        } else {
            projects.filter { it.domain.equals(selectedDomain, ignoreCase = true) }
        }
        val topLevel = filtered.filter { it.parentProjectId == null }
        val childrenByParent = filtered.filter { it.parentProjectId != null }.groupBy { it.parentProjectId }
        buildList {
            for (p in topLevel) {
                add(p)
                addAll(childrenByParent[p.id].orEmpty())
            }
            val seen = map { it.id }.toSet()
            for (p in filtered) if (p.id !in seen) add(p)
        }
    }
    val activeProject = remember(projects, selectedProjectId) {
        projects.firstOrNull { it.id == selectedProjectId }
    }

    Column(Modifier.fillMaxWidth()) {
        // Satır 1: "+ Proje" + Mac Senkron + Yatay Alan Çipleri
        Row(
            Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState())
                .padding(horizontal = 12.dp, vertical = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Surface(
                onClick = {
                    val targetDomain = if (selectedDomain == PROJECT_DOMAIN_ALL) "Yazılım" else selectedDomain
                    onRequestCreateProject(targetDomain, null)
                },
                shape = RoundedCornerShape(16.dp),
                color = HermesColors.SurfaceDim,
                modifier = Modifier.border(1.dp, HermesColors.Border, RoundedCornerShape(16.dp)),
            ) {
                Row(
                    Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(3.dp),
                ) {
                    Icon(
                        Icons.Default.Add,
                        contentDescription = null,
                        tint = HermesColors.Midground,
                        modifier = Modifier.size(14.dp),
                    )
                    Text(
                        text = S.t2("Proje", "Project"),
                        color = HermesColors.Midground,
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.Medium,
                    )
                }
            }
            Surface(
                onClick = { if (!syncing) onSyncProjects() },
                shape = RoundedCornerShape(16.dp),
                color = HermesColors.SurfaceDim,
                modifier = Modifier.border(1.dp, HermesColors.Border, RoundedCornerShape(16.dp)),
            ) {
                Row(
                    Modifier.padding(horizontal = 8.dp, vertical = 5.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (syncing) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(13.dp),
                            strokeWidth = 1.6.dp,
                            color = HermesColors.Midground,
                        )
                    } else {
                        Icon(
                            Icons.Default.Sync,
                            contentDescription = S.t2("Mac ile projeleri eşitle", "Sync projects with Mac"),
                            tint = HermesColors.TextSecondary,
                            modifier = Modifier.size(14.dp),
                        )
                    }
                }
            }
            PROJECT_DOMAINS.forEach { domain ->
                val count = if (domain == PROJECT_DOMAIN_ALL) projects.size
                else projects.count { it.domain.equals(domain, ignoreCase = true) }
                val liveInDomain = if (domain == PROJECT_DOMAIN_ALL) 0
                else (projectLiveCounts[ProjectRepository.domainTargetId(domain)] ?: 0)
                val selected = selectedDomain == domain && selectedProjectId == null
                val domainActive = selectedDomain == domain
                Surface(
                    onClick = {
                        onSelectDomain(domain)
                        onSelectProject(null)
                    },
                    shape = RoundedCornerShape(16.dp),
                    color = when {
                        selected -> HermesColors.Midground
                        domainActive -> HermesColors.Midground.copy(alpha = 0.22f)
                        else -> HermesColors.SurfaceCard
                    },
                    modifier = Modifier.border(
                        1.dp,
                        if (domainActive) HermesColors.Midground
                        else if (liveInDomain > 0) HermesColors.Online.copy(alpha = 0.6f)
                        else HermesColors.Border,
                        RoundedCornerShape(16.dp),
                    ),
                ) {
                    Row(
                        Modifier.padding(horizontal = 11.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(5.dp),
                    ) {
                        if (liveInDomain > 0) {
                            Box(
                                Modifier
                                    .size(7.dp)
                                    .clip(androidx.compose.foundation.shape.CircleShape)
                                    .background(if (selected) HermesColors.OnAccent else HermesColors.Online),
                            )
                        }
                        Text(
                            text = if (count > 0 && domain != PROJECT_DOMAIN_ALL) "$domain $count" else domain,
                            color = if (selected) HermesColors.OnAccent else HermesColors.TextSecondary,
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = if (domainActive || liveInDomain > 0) FontWeight.SemiBold else FontWeight.Normal,
                        )
                    }
                }
            }
        }

        // Satır 2: Proje + Opsiyonel 1 Alt-Proje şeridi
        if (visibleProjects.isNotEmpty()) {
            Row(
                Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState())
                    .padding(horizontal = 12.dp, vertical = 3.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                visibleProjects.forEach { project ->
                    var menuOpen by remember(project.id) { mutableStateOf(false) }
                    val isSelected = selectedProjectId == project.id
                    val isSub = project.parentProjectId != null
                    val isMacSynced = ProjectRepository.isMacProjectId(project.id)
                    Box {
                        val liveInProject = projectLiveCounts[project.id] ?: 0
                        Row(
                            Modifier
                                .clip(RoundedCornerShape(12.dp))
                                .background(
                                    if (isSelected) HermesColors.Midground.copy(alpha = 0.22f)
                                    else if (liveInProject > 0) HermesColors.Online.copy(alpha = 0.10f)
                                    else HermesColors.SurfaceDim,
                                )
                                .border(
                                    1.dp,
                                    if (isSelected) HermesColors.Midground
                                    else if (liveInProject > 0) HermesColors.Online.copy(alpha = 0.55f)
                                    else HermesColors.Border,
                                    RoundedCornerShape(12.dp),
                                )
                                .combinedClickable(
                                    onClick = {
                                        onSelectDomain(project.domain)
                                        onSelectProject(if (isSelected) null else project.id)
                                    },
                                    onLongClick = { menuOpen = true },
                                )
                                .padding(horizontal = 9.dp, vertical = 5.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            Icon(
                                if (isSub) Icons.Default.SubdirectoryArrowRight else Icons.Default.Folder,
                                contentDescription = null,
                                tint = when {
                                    liveInProject > 0 -> HermesColors.Online
                                    isSelected -> HermesColors.Midground
                                    else -> HermesColors.TextMuted
                                },
                                modifier = Modifier.size(13.dp),
                            )
                            if (project.pinned) {
                                Icon(
                                    Icons.Default.PushPin,
                                    contentDescription = null,
                                    tint = HermesColors.Midground,
                                    modifier = Modifier.size(11.dp),
                                )
                            }
                            Text(
                                text = project.name,
                                color = if (isSelected || liveInProject > 0) HermesColors.TextPrimary else HermesColors.TextSecondary,
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = if (isSelected || liveInProject > 0) FontWeight.SemiBold else FontWeight.Normal,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            if (liveInProject > 0) {
                                Text(
                                    text = "●$liveInProject",
                                    color = HermesColors.Online,
                                    style = MaterialTheme.typography.labelSmall,
                                    fontWeight = FontWeight.Bold,
                                )
                            }
                            if (isMacSynced) {
                                Icon(
                                    Icons.Default.CloudDone,
                                    contentDescription = S.t2("Hermes Mac ile eşli", "Synced with Hermes Mac"),
                                    tint = HermesColors.Online,
                                    modifier = Modifier.size(11.dp),
                                )
                            }
                        }
                        DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                            DropdownMenuItem(
                                text = { Text(S.t2("İsim değiştir / Düzenle", "Rename / Edit")) },
                                leadingIcon = { Icon(Icons.Default.Edit, null) },
                                onClick = {
                                    menuOpen = false
                                    onRequestEditProject(project)
                                },
                            )
                            DropdownMenuItem(
                                text = {
                                    Text(if (project.pinned) S.t2("Sabitlemeyi kaldır", "Unpin") else S.t2("Sabitle", "Pin"))
                                },
                                leadingIcon = { Icon(Icons.Default.PushPin, null) },
                                onClick = {
                                    menuOpen = false
                                    onTogglePinProject(project)
                                },
                            )
                            if (!isSub) {
                                DropdownMenuItem(
                                    text = { Text(S.t2("Alt-proje ekle", "Add sub-project")) },
                                    leadingIcon = { Icon(Icons.Default.Add, null) },
                                    onClick = {
                                        menuOpen = false
                                        onRequestCreateProject(project.domain, project)
                                    },
                                )
                            }
                            DropdownMenuItem(
                                text = { Text(S.t2("Projeyi sil", "Delete project"), color = HermesColors.Danger) },
                                leadingIcon = { Icon(Icons.Default.Delete, null, tint = HermesColors.Danger) },
                                onClick = {
                                    menuOpen = false
                                    onRequestDeleteProject(project)
                                },
                            )
                        }
                    }
                }
                if (activeProject != null) {
                    Surface(
                        onClick = { onStartProjectChat(activeProject) },
                        shape = RoundedCornerShape(12.dp),
                        color = HermesColors.Midground,
                    ) {
                        Row(
                            Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            Icon(
                                Icons.Default.Add,
                                contentDescription = null,
                                tint = HermesColors.OnAccent,
                                modifier = Modifier.size(13.dp),
                            )
                            Text(
                                text = S.t2("Yeni Sohbet", "New Chat"),
                                color = HermesColors.OnAccent,
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.SemiBold,
                            )
                        }
                    }
                    Surface(
                        onClick = { onRequestEditProject(activeProject) },
                        shape = RoundedCornerShape(12.dp),
                        color = HermesColors.SurfaceDim,
                        modifier = Modifier.border(1.dp, HermesColors.Border, RoundedCornerShape(12.dp)),
                    ) {
                        Row(
                            Modifier.padding(horizontal = 8.dp, vertical = 5.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(3.dp),
                        ) {
                            Icon(
                                Icons.Default.Edit,
                                contentDescription = S.t2("Projeyi düzenle", "Edit project"),
                                tint = HermesColors.TextSecondary,
                                modifier = Modifier.size(13.dp),
                            )
                            Text(
                                text = S.t2("Düzenle", "Edit"),
                                color = HermesColors.TextSecondary,
                                style = MaterialTheme.typography.labelSmall,
                            )
                        }
                    }
                }
            }
        }
    }
}

/** Sohbet ekranının tepesinde yer alan ince proje yolu (breadcrumb) şeridi. */
@Composable
fun ChatProjectBreadcrumbBar(
    breadcrumb: String,
    onClick: () -> Unit,
) {
    Surface(
        onClick = onClick,
        color = HermesColors.SurfaceCard,
        shape = RoundedCornerShape(10.dp),
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 4.dp)
            .border(1.dp, HermesColors.Border, RoundedCornerShape(10.dp)),
    ) {
        Row(
            Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Icon(
                Icons.Default.Folder,
                contentDescription = null,
                tint = HermesColors.Midground,
                modifier = Modifier.size(15.dp),
            )
            Text(
                text = breadcrumb,
                color = HermesColors.TextPrimary,
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            Text(
                text = S.t2("Değiştir", "Change"),
                color = HermesColors.Midground,
                style = MaterialTheme.typography.labelSmall,
            )
        }
    }
}

/**
 * Birleşik Proje Ekleme ve İsim Değiştirme / Düzenleme Diyaloğu.
 * [existing] doluysa düzenleme modunda açılır ve Mac klasör yolu + Silme seçeneği de sunar.
 */
@Composable
fun ProjectEditorDialog(
    initialDomain: String,
    parentProject: ProjectEntity? = null,
    existing: ProjectEntity? = null,
    onDismiss: () -> Unit,
    onRequestDelete: ((ProjectEntity) -> Unit)? = null,
    onConfirm: (
        domain: String,
        parentId: String?,
        name: String,
        description: String,
        workspacePath: String,
        model: String,
        profile: String,
        note: String,
    ) -> Unit,
    /** 3. aşama: Adliye projelerinde dava şablonu (mahkeme, esas no, duruşma ms; 0 = yok). */
    onConfirmCase: ((court: String, caseNumber: String, hearingAtMs: Long) -> Unit)? = null,
) {
    val isEdit = existing != null
    val isSub = existing?.parentProjectId != null || parentProject != null
    var domain by remember(initialDomain, parentProject, existing) {
        mutableStateOf(
            existing?.domain
                ?: parentProject?.domain
                ?: if (initialDomain == PROJECT_DOMAIN_ALL) "Yazılım" else initialDomain,
        )
    }
    var name by remember(existing) { mutableStateOf(existing?.name.orEmpty()) }
    var description by remember(existing) { mutableStateOf(existing?.description.orEmpty()) }
    var workspacePath by remember(existing, parentProject) {
        mutableStateOf(existing?.workspacePath ?: parentProject?.workspacePath.orEmpty())
    }
    var defaultProfile by remember(existing, parentProject) {
        mutableStateOf(existing?.defaultProfile ?: parentProject?.defaultProfile.orEmpty())
    }
    var defaultModel by remember(existing, parentProject) {
        mutableStateOf(existing?.defaultModel ?: parentProject?.defaultModel.orEmpty())
    }
    var systemNote by remember(existing, parentProject) {
        mutableStateOf(existing?.systemNote ?: parentProject?.systemNote.orEmpty())
    }
    var caseCourt by remember(existing) { mutableStateOf(existing?.caseCourt.orEmpty()) }
    var caseNumber by remember(existing) { mutableStateOf(existing?.caseNumber.orEmpty()) }
    var hearingText by remember(existing) {
        mutableStateOf(ProjectCaseLogic.formatHearing(existing?.hearingAtMs ?: 0L))
    }
    val showCase = onConfirmCase != null && domain == "Adliye"
    val hearingMs = ProjectCaseLogic.parseHearing(hearingText)
    val hearingInvalid = showCase && hearingMs == null

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = HermesColors.Surface,
        title = {
            Text(
                text = when {
                    isEdit -> S.t2("Projeyi Düzenle", "Edit Project")
                    parentProject != null -> S.t2("Alt-Proje Ekle · ${parentProject.name}", "Add Sub-Project · ${parentProject.name}")
                    else -> S.t2("Yeni Proje (Mac Eşli)", "New Project (Mac Synced)")
                },
                color = HermesColors.TextPrimary,
            )
        },
        text = {
            Column(
                Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                if (!isSub) {
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        PROJECT_DOMAINS.filter { it != PROJECT_DOMAIN_ALL }.forEach { d ->
                            val sel = domain == d
                            Surface(
                                onClick = { domain = d },
                                shape = RoundedCornerShape(14.dp),
                                color = if (sel) HermesColors.Midground else HermesColors.SurfaceDim,
                            ) {
                                Text(
                                    text = d,
                                    color = if (sel) HermesColors.OnAccent else HermesColors.TextSecondary,
                                    style = MaterialTheme.typography.labelSmall,
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                                )
                            }
                        }
                    }
                }
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = { Text(S.t2("Proje adı", "Project name")) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = description,
                    onValueChange = { description = it },
                    label = { Text(S.t2("Açıklama (opsiyonel)", "Description (optional)")) },
                    maxLines = 2,
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = workspacePath,
                    onValueChange = { workspacePath = it },
                    label = { Text(S.t2("Mac klasör yolu (opsiyonel)", "Mac workspace path (optional)")) },
                    placeholder = { Text("/Volumes/EX/...") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = defaultProfile,
                    onValueChange = { defaultProfile = it },
                    label = { Text(S.t2("Varsayılan profil (opsiyonel)", "Default profile (optional)")) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = defaultModel,
                    onValueChange = { defaultModel = it },
                    label = { Text(S.t2("Varsayılan model (opsiyonel)", "Default model (optional)")) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = systemNote,
                    onValueChange = { systemNote = it },
                    label = { Text(S.t2("Sistem notu (opsiyonel)", "System note (optional)")) },
                    maxLines = 2,
                    modifier = Modifier.fillMaxWidth(),
                )
                if (showCase) {
                    Text(
                        text = S.t2("Dava bilgisi (yalnız telefonda tutulur)", "Case info (kept on phone)"),
                        color = HermesColors.TextMuted,
                        style = MaterialTheme.typography.labelSmall,
                    )
                    OutlinedTextField(
                        value = caseCourt,
                        onValueChange = { caseCourt = it },
                        label = { Text(S.t2("Mahkeme", "Court")) },
                        placeholder = { Text("Korkuteli 4. AHM") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    OutlinedTextField(
                        value = caseNumber,
                        onValueChange = { caseNumber = it },
                        label = { Text(S.t2("Esas no", "Case no")) },
                        placeholder = { Text("2026/38 E") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    OutlinedTextField(
                        value = hearingText,
                        onValueChange = { hearingText = it },
                        label = { Text(S.t2("Sonraki duruşma (GG.AA.YYYY, saat isteğe bağlı)", "Next hearing (DD.MM.YYYY)")) },
                        placeholder = { Text("18.02.2027 10:30") },
                        singleLine = true,
                        isError = hearingInvalid,
                        supportingText = if (hearingInvalid) {
                            { Text(S.t2("Tarih anlaşılmadı, örnek: 18.02.2027", "Use e.g. 18.02.2027")) }
                        } else null,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
                if (existing != null && onRequestDelete != null) {
                    Spacer(Modifier.height(2.dp))
                    TextButton(
                        onClick = { onRequestDelete(existing) },
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Icon(
                            Icons.Default.Delete,
                            contentDescription = null,
                            tint = HermesColors.Danger,
                            modifier = Modifier.size(16.dp),
                        )
                        Text(
                            text = "  " + S.t2("Projeyi Sil", "Delete Project"),
                            color = HermesColors.Danger,
                        )
                    }
                }
            }
        },
        confirmButton = {
            TextButton(
                enabled = name.trim().isNotEmpty() && !hearingInvalid,
                onClick = {
                    if (showCase) onConfirmCase?.invoke(caseCourt.trim(), caseNumber.trim(), hearingMs ?: 0L)
                    onConfirm(
                        domain,
                        existing?.parentProjectId ?: parentProject?.id,
                        name.trim(),
                        description.trim(),
                        workspacePath.trim(),
                        defaultModel.trim(),
                        defaultProfile.trim(),
                        systemNote.trim(),
                    )
                },
            ) {
                Text(
                    if (isEdit) S.t2("Kaydet", "Save") else S.t2("Oluştur", "Create"),
                    color = HermesColors.Midground,
                )
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(S.t2("Vazgeç", "Cancel"), color = HermesColors.TextSecondary)
            }
        },
    )
}

@Composable
fun ProjectDeleteConfirmDialog(
    project: ProjectEntity,
    onDismiss: () -> Unit,
    onConfirmDelete: () -> Unit,
) {
    val isMac = ProjectRepository.isMacProjectId(project.id)
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = HermesColors.Surface,
        title = { Text(S.t2("Proje Silinsin mi?", "Delete Project?"), color = HermesColors.TextPrimary) },
        text = {
            Text(
                text = if (isMac) {
                    S.t2(
                        "\"${project.name}\" projesi hem telefondan hem Hermes Mac'ten silinecek. Sohbet geçmişin silinmez.",
                        "\"${project.name}\" will be deleted from both phone and Hermes Mac. Your chats will remain safe.",
                    )
                } else {
                    S.t2(
                        "\"${project.name}\" projesi (ve varsa alt-projeleri) silinecek. Sohbet geçmişin silinmez.",
                        "\"${project.name}\" (and any sub-projects) will be deleted. Your chats will remain safe.",
                    )
                },
                color = HermesColors.TextSecondary,
            )
        },
        confirmButton = {
            TextButton(onClick = onConfirmDelete) {
                Text(S.t2("Sil", "Delete"), color = HermesColors.Danger)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(S.t2("Vazgeç", "Cancel"), color = HermesColors.TextSecondary)
            }
        },
    )
}

@Composable
fun AssignSessionProjectDialog(
    sessionTitle: String,
    projects: List<ProjectEntity>,
    currentProjectId: String?,
    onAssign: (String?) -> Unit,
    onCreateNew: () -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = HermesColors.Surface,
        title = {
            Text(
                text = S.t2("Projeye Taşı", "Move to Project"),
                color = HermesColors.TextPrimary,
            )
        },
        text = {
            Column(
                Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Text(
                    text = sessionTitle,
                    color = HermesColors.TextMuted,
                    style = MaterialTheme.typography.bodySmall,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Spacer(Modifier.height(2.dp))
                if (currentProjectId != null) {
                    Surface(
                        onClick = { onAssign(null) },
                        color = HermesColors.SurfaceDim,
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text(
                            text = S.t2("Projeden çıkar (Genel)", "Remove from project"),
                            color = HermesColors.Danger,
                            style = MaterialTheme.typography.bodySmall,
                            modifier = Modifier.padding(10.dp),
                        )
                    }
                }
                if (projects.isEmpty()) {
                    Text(
                        text = S.t2("Henüz proje yok. Önce bir proje oluştur.", "No projects yet. Create one first."),
                        color = HermesColors.TextSecondary,
                        style = MaterialTheme.typography.bodySmall,
                    )
                } else {
                    projects.forEach { p ->
                        val selected = p.id == currentProjectId
                        val prefix = if (p.parentProjectId != null) "   ↳ " else ""
                        Surface(
                            onClick = { onAssign(p.id) },
                            color = if (selected) HermesColors.Midground.copy(alpha = 0.2f) else HermesColors.SurfaceCard,
                            shape = RoundedCornerShape(10.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .border(
                                    1.dp,
                                    if (selected) HermesColors.Midground else HermesColors.Border,
                                    RoundedCornerShape(10.dp),
                                ),
                        ) {
                            Row(
                                Modifier.padding(horizontal = 10.dp, vertical = 9.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(
                                    text = "$prefix${p.name}",
                                    color = HermesColors.TextPrimary,
                                    style = MaterialTheme.typography.bodySmall,
                                    fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                                    modifier = Modifier.weight(1f),
                                )
                                Text(
                                    text = p.domain,
                                    color = HermesColors.TextFaint,
                                    style = MaterialTheme.typography.labelSmall,
                                )
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onCreateNew) {
                Text(S.t2("+ Yeni Proje", "+ New Project"), color = HermesColors.Midground)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(S.t2("Kapat", "Close"), color = HermesColors.TextSecondary)
            }
        },
    )
}
