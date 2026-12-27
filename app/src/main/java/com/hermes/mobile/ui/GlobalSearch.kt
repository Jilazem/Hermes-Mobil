package com.hermes.mobile.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.Message
import androidx.compose.material.icons.filled.CheckCircleOutline
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.hermes.mobile.data.TodoItem
import com.hermes.mobile.data.db.ProjectEntity
import com.hermes.mobile.ui.theme.HermesColors

/** Tek arama sonucu; [id] sohbet için oturum, proje için proje kimliği. */
data class SearchHit(val kind: SearchKind, val id: String, val title: String, val subtitle: String)

enum class SearchKind(val label: String) { Session("Sohbetler"), Project("Projeler"), Todo("Yapılacaklar") }

/**
 * 5. aşama: tek arama. Sohbet başlığı ve önizlemesi, proje adı, mahkeme ve esas no,
 * yapılacaklar. Türkçe harfler katlanır ("durusma" "Duruşma"yı bulur), kelimelerin
 * hepsi geçmelidir.
 */
object GlobalSearch {
    const val LIMIT_PER_KIND = 8

    fun fold(s: String): String = s.lowercase(java.util.Locale("tr", "TR"))
        .replace('ı', 'i').replace('ş', 's').replace('ğ', 'g')
        .replace('ü', 'u').replace('ö', 'o').replace('ç', 'c').replace('â', 'a').replace('î', 'i')

    private fun matches(tokens: List<String>, haystack: String): Boolean {
        val h = fold(haystack)
        return tokens.all { h.contains(it) }
    }

    fun search(
        query: String,
        rows: List<DrawerRow>,
        projects: List<ProjectEntity>,
        todos: List<TodoItem>,
        sessionProjectMap: Map<String, String> = emptyMap(),
    ): Map<SearchKind, List<SearchHit>> {
        val tokens = fold(query).split(Regex("\\s+")).filter { it.isNotBlank() }
        if (tokens.isEmpty()) return emptyMap()
        val projectName = projects.associate { it.id to it.name }
        val sessions = rows.asSequence()
            .filter { !it.archived && !it.isChild }
            .filter { r ->
                val pid = sessionProjectMap[r.dbId] ?: sessionProjectMap[r.liveId]
                matches(tokens, "${r.title} ${r.preview} ${pid?.let(projectName::get).orEmpty()}")
            }
            .sortedByDescending { it.epochSeconds }
            .take(LIMIT_PER_KIND)
            .map { r ->
                val pid = sessionProjectMap[r.dbId] ?: sessionProjectMap[r.liveId]
                val sub = listOfNotNull(pid?.let(projectName::get), r.preview.takeIf { it.isNotBlank() }).joinToString(" · ")
                SearchHit(SearchKind.Session, r.dbId.ifBlank { r.liveId }, r.title, sub)
            }.toList()
        val projectHits = projects.asSequence()
            .filter { !it.archived }
            .filter { p -> matches(tokens, "${p.name} ${p.domain} ${p.caseCourt} ${p.caseNumber} ${p.description}") }
            .sortedWith(compareByDescending<ProjectEntity> { it.pinned }.thenByDescending { it.updatedAtMs })
            .take(LIMIT_PER_KIND)
            .map { p ->
                val case = ProjectCaseLogic.summaryLine(p.caseCourt, p.caseNumber, p.hearingAtMs)
                val sub = listOf(p.domain, case).filter { it.isNotBlank() }.joinToString(" · ")
                SearchHit(SearchKind.Project, p.id, p.name, sub)
            }.toList()
        val todoHits = todos.asSequence()
            .filter { t -> matches(tokens, "${t.text} ${t.sessionTitle.orEmpty()}") }
            .sortedWith(compareBy<TodoItem> { it.done }.thenByDescending { it.createdAt })
            .take(LIMIT_PER_KIND)
            .map { t -> SearchHit(SearchKind.Todo, t.id, t.text, if (t.done) "Bitti" else "Açık") }
            .toList()
        return buildMap {
            if (sessions.isNotEmpty()) put(SearchKind.Session, sessions)
            if (projectHits.isNotEmpty()) put(SearchKind.Project, projectHits)
            if (todoHits.isNotEmpty()) put(SearchKind.Todo, todoHits)
        }
    }
}

@Composable
fun GlobalSearchScreen(
    rows: List<DrawerRow>,
    projects: List<ProjectEntity>,
    todos: List<TodoItem>,
    sessionProjectMap: Map<String, String>,
    onClose: () -> Unit,
    onOpenSession: (SearchHit) -> Unit,
    onOpenProject: (ProjectEntity) -> Unit,
    onOpenToday: () -> Unit,
    initialQuery: String = "",
) {
    var query by rememberSaveable { mutableStateOf(initialQuery) }
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { runCatching { focus.requestFocus() } }
    val results = remember(query, rows, projects, todos, sessionProjectMap) {
        GlobalSearch.search(query, rows, projects, todos, sessionProjectMap)
    }
    Column(Modifier.fillMaxSize().background(HermesColors.Background)) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton(onClick = onClose) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Kapat", tint = HermesColors.TextSecondary)
            }
            OutlinedTextField(
                value = query,
                onValueChange = { query = it },
                singleLine = true,
                placeholder = { Text("Sohbet, proje, esas no, yapılacak…", color = HermesColors.TextFaint) },
                shape = RoundedCornerShape(16.dp),
                colors = OutlinedTextFieldDefaults.colors(
                    focusedTextColor = HermesColors.TextPrimary,
                    unfocusedTextColor = HermesColors.TextPrimary,
                    focusedBorderColor = HermesColors.Midground,
                    unfocusedBorderColor = HermesColors.Border,
                    cursorColor = HermesColors.Midground,
                ),
                modifier = Modifier.weight(1f).padding(end = 10.dp).focusRequester(focus),
            )
        }
        if (query.isBlank()) {
            Text(
                "Sohbet başlıklarında, son mesajlarda, proje adlarında, mahkeme ve esas numaralarında ve yapılacaklarda arar.",
                color = HermesColors.TextMuted,
                style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier.padding(20.dp),
            )
            return@Column
        }
        if (results.isEmpty()) {
            Text("\"$query\" için sonuç yok.", color = HermesColors.TextMuted, modifier = Modifier.padding(20.dp))
            return@Column
        }
        val byId = projects.associateBy { it.id }
        LazyColumn(contentPadding = PaddingValues(bottom = 24.dp)) {
            results.forEach { (kind, hits) ->
                item(key = "h-${kind.name}") {
                    Text(
                        "${kind.label} · ${hits.size}",
                        color = HermesColors.TextSecondary,
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.padding(start = 20.dp, top = 14.dp, bottom = 4.dp),
                    )
                }
                items(hits, key = { "${kind.name}-${it.id}" }) { hit ->
                    val icon: ImageVector = when (kind) {
                        SearchKind.Session -> Icons.AutoMirrored.Filled.Message
                        SearchKind.Project -> Icons.Default.Folder
                        SearchKind.Todo -> Icons.Default.CheckCircleOutline
                    }
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .heightIn(min = 52.dp)
                            .clickable {
                                when (kind) {
                                    SearchKind.Session -> onOpenSession(hit)
                                    SearchKind.Project -> byId[hit.id]?.let(onOpenProject)
                                    SearchKind.Todo -> onOpenToday()
                                }
                            }
                            .padding(horizontal = 20.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(icon, contentDescription = null, tint = HermesColors.Midground, modifier = Modifier.size(20.dp))
                        Spacer(Modifier.width(14.dp))
                        Column(Modifier.weight(1f)) {
                            Text(hit.title, color = HermesColors.TextPrimary, style = MaterialTheme.typography.bodyLarge,
                                maxLines = 2, overflow = TextOverflow.Ellipsis)
                            if (hit.subtitle.isNotBlank()) {
                                Text(hit.subtitle, color = HermesColors.TextMuted, style = MaterialTheme.typography.bodySmall,
                                    maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                        }
                    }
                }
            }
        }
    }
}
