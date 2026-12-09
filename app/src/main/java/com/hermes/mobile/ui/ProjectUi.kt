package com.hermes.mobile.ui

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.SubdirectoryArrowRight
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.PushPin
import androidx.compose.material3.AlertDialog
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
import com.hermes.mobile.data.db.ProjectEntity
import com.hermes.mobile.ui.theme.HermesColors

/**
 * 2+1 Proje Ağacı Şeridi (v9 Paket 1F):
 * - Satır 1: Yatay Alan Çipleri (`Tümü | Adliye | Yazılım | Medya | Finans | Kişisel`) + `+ Proje`.
 * - Satır 2: Seçili alandaki Projeler ve opsiyonel 1 seviye Alt-Projeler + hızlı `+ Yeni Proje Sohbeti`.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun ProjectTreeBar(
    projects: List<ProjectEntity>,
    selectedDomain: String,
    selectedProjectId: String?,
    onSelectDomain: (String) -> Unit,
    onSelectProject: (String?) -> Unit,
    onRequestCreateProject: (domain: String, parentProject: ProjectEntity?) -> Unit,
    onTogglePinProject: (ProjectEntity) -> Unit,
    onDeleteProject: (ProjectEntity) -> Unit,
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
            // Yetim kalmış alt-proje varsa güvenle ekle
            val seen = map { it.id }.toSet()
            for (p in filtered) if (p.id !in seen) add(p)
        }
    }
    val activeProject = remember(projects, selectedProjectId) {
        projects.firstOrNull { it.id == selectedProjectId }
    }

    Column(Modifier.fillMaxWidth()) {
        // Satır 1: "+ Proje" (anında görünür) + Yatay Alan Çipleri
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
            PROJECT_DOMAINS.forEach { domain ->
                val count = if (domain == PROJECT_DOMAIN_ALL) projects.size
                else projects.count { it.domain.equals(domain, ignoreCase = true) }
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
                        if (domainActive) HermesColors.Midground else HermesColors.Border,
                        RoundedCornerShape(16.dp),
                    ),
                ) {
                    Text(
                        text = if (count > 0 && domain != PROJECT_DOMAIN_ALL) "$domain $count" else domain,
                        color = if (selected) HermesColors.OnAccent else HermesColors.TextSecondary,
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = if (domainActive) FontWeight.SemiBold else FontWeight.Normal,
                        modifier = Modifier.padding(horizontal = 11.dp, vertical = 6.dp),
                    )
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
                    Box {
                        Row(
                            Modifier
                                .clip(RoundedCornerShape(12.dp))
                                .background(
                                    if (isSelected) HermesColors.Midground.copy(alpha = 0.22f)
                                    else HermesColors.SurfaceDim,
                                )
                                .border(
                                    1.dp,
                                    if (isSelected) HermesColors.Midground else HermesColors.Border,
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
                                tint = if (isSelected) HermesColors.Midground else HermesColors.TextMuted,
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
                                color = if (isSelected) HermesColors.TextPrimary else HermesColors.TextSecondary,
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Normal,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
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
                                    if (selectedProjectId == project.id) onSelectProject(null)
                                    onDeleteProject(project)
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

@Composable
fun ProjectCreateDialog(
    initialDomain: String,
    parentProject: ProjectEntity?,
    onDismiss: () -> Unit,
    onConfirm: (domain: String, parentId: String?, name: String, model: String, profile: String, note: String) -> Unit,
) {
    var domain by remember(initialDomain, parentProject) {
        mutableStateOf(parentProject?.domain ?: if (initialDomain == PROJECT_DOMAIN_ALL) "Yazılım" else initialDomain)
    }
    var name by remember { mutableStateOf("") }
    var defaultProfile by remember(parentProject) { mutableStateOf(parentProject?.defaultProfile.orEmpty()) }
    var defaultModel by remember(parentProject) { mutableStateOf(parentProject?.defaultModel.orEmpty()) }
    var systemNote by remember(parentProject) { mutableStateOf(parentProject?.systemNote.orEmpty()) }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = HermesColors.Surface,
        title = {
            Text(
                text = if (parentProject != null) {
                    S.t2("Alt-Proje Ekle · ${parentProject.name}", "Add Sub-Project · ${parentProject.name}")
                } else {
                    S.t2("Yeni Proje", "New Project")
                },
                color = HermesColors.TextPrimary,
            )
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (parentProject == null) {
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
                    label = { Text(S.t2("Sistem notu / bağlam (opsiyonel)", "System note / context (optional)")) },
                    maxLines = 3,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        },
        confirmButton = {
            TextButton(
                enabled = name.trim().isNotEmpty(),
                onClick = {
                    onConfirm(domain, parentProject?.id, name.trim(), defaultModel.trim(), defaultProfile.trim(), systemNote.trim())
                },
            ) {
                Text(S.t2("Oluştur", "Create"), color = HermesColors.Midground)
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
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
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
