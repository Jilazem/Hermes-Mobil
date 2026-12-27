package com.hermes.mobile.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.CheckBox
import androidx.compose.material.icons.filled.CheckBoxOutlineBlank
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.DoneAll
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.hermes.mobile.data.ApprovalCenter
import com.hermes.mobile.data.ApprovalDecision
import com.hermes.mobile.data.ConnectionState
import com.hermes.mobile.data.SessionReadStore
import com.hermes.mobile.data.TodoItem
import com.hermes.mobile.data.TodoLogic
import com.hermes.mobile.data.TodoStore
import com.hermes.mobile.ui.theme.HermesColors

/**
 * Yeni arayüz Faz 2 — "Bugün": senden bekleyenler tek ekranda.
 *
 * Sıra: onay kartları ve onay bekleyen sohbetler → yapılacaklar → okunmamış
 * yanıtlar → şu an çalışanlar → hatalar. Boş bölüm çizilmez; hepsi boşsa
 * "Her şey yolunda". Bölüm kararları saf [todaySections]'ta.
 */
@Composable
fun TodayScreen(
    rows: List<DrawerRow>,
    connection: ConnectionState,
    serverName: String,
    onOpenRow: (DrawerRow) -> Unit,
    onOpenSession: (sessionId: String, title: String) -> Unit,
    onApprovalAnswer: (sessionId: String?, key: String, approve: Boolean, reason: String) -> Unit,
    onOpenChats: () -> Unit,
    onOpenFeed: () -> Unit = {},
    onOpenProject: (com.hermes.mobile.data.db.ProjectEntity) -> Unit = {},
    /** 5. aşama: tek arama (sohbet, proje, esas no, yapılacak). */
    onSearch: (() -> Unit)? = null,
) {

    val context = LocalContext.current
    remember(context) { TodoStore.init(context.applicationContext); true }
    // Akış sayacı: değerlendirilmeyi bekleyen X kayıtları ve zamanı gelen takipler.
    val feedRepo = remember(context) { com.hermes.mobile.data.FeedRepository(context.applicationContext) }
    val feedX by feedRepo.observeX().collectAsStateWithLifecycle(initialValue = emptyList())
    val feedDecisions by com.hermes.mobile.data.FeedDecisionStore.decisions.collectAsStateWithLifecycle()
    val feedPending = remember(feedX, feedDecisions) { com.hermes.mobile.data.FeedDecisionLogic.pendingCount(feedX, feedDecisions) }
    val feedFollowDue = remember(feedDecisions) {
        com.hermes.mobile.data.FeedDecisionLogic.followsDue(feedDecisions, System.currentTimeMillis())
    }
    // 3. aşama: dava projelerinde girilen yaklaşan duruşmalar (30 gün içinde).
    val todayProjectRepo = remember(context) { com.hermes.mobile.data.ProjectRepository(context.applicationContext) }
    val todayProjects by todayProjectRepo.observeProjects().collectAsStateWithLifecycle(initialValue = emptyList())
    val todayNow = remember(todayProjects) { System.currentTimeMillis() }
    val hearings = remember(todayProjects, todayNow) { ProjectCaseLogic.upcomingHearings(todayProjects, todayNow) }
    val todos by TodoStore.items.collectAsStateWithLifecycle()
    val approvals by ApprovalCenter.entries.collectAsStateWithLifecycle()
    val pendingApprovals = remember(approvals) { approvals.filter { it.decision == ApprovalDecision.Pending } }
    val stateOf = ChatRowStates.resolver
    val sections = remember(rows, stateOf) { todaySections(rows, stateOf) }
    val openTodos = remember(todos) { TodoLogic.open(todos) }
    val doneTodos = remember(todos) { TodoLogic.done(todos) }
    var showDone by rememberSaveable { mutableStateOf(false) }
    var draft by rememberSaveable { mutableStateOf("") }
    val en = S.lang == Lang.EN
    val approvalSessionIds = remember(pendingApprovals) { pendingApprovals.mapNotNull { it.sessionId }.toSet() }
    // Onay kartı zaten görünen oturum "senden bekliyor" satırında ikinci kez çizilmez.
    val needsRows = remember(sections, approvalSessionIds) {
        sections.needsYou.filterNot { r -> r.dbId in approvalSessionIds || r.liveId in approvalSessionIds }
    }
    val allClear = pendingApprovals.isEmpty() && sections.isEmpty && openTodos.isEmpty()

    LazyColumn(
        modifier = Modifier.fillMaxSize().background(HermesColors.Background).imePadding(),
        contentPadding = PaddingValues(bottom = 24.dp),
    ) {
        item(key = "today-header") {
            TodayHeader(connection = connection, serverName = serverName, en = en, onSearch = onSearch)
        }

        if (pendingApprovals.isNotEmpty() || needsRows.isNotEmpty()) {
            item(key = "sec-needs") {
                SectionTitle(S.t2("Senden bekleyenler", "Waiting on you"), pendingApprovals.size + needsRows.size, HermesColors.Busy)
            }
            items(pendingApprovals, key = { "ap-${it.id}" }) { entry ->
                Box(Modifier.padding(horizontal = 14.dp, vertical = 4.dp)) {
                    PendingCard(entry = entry, onAnswer = onApprovalAnswer)
                }
            }
            items(needsRows, key = { "needs-${it.key}" }) { row ->
                TodayRow(row, S.t2("senden bekliyor", "needs you"), HermesColors.Busy, en) { onOpenRow(row) }
            }
        }

        item(key = "sec-todo") {
            SectionTitle(S.t2("Yapılacaklar", "To-dos"), openTodos.size, HermesColors.Midground)
        }
        item(key = "todo-input") {
            TodoInput(
                value = draft,
                onValue = { draft = it },
                onAdd = {
                    if (draft.isNotBlank()) {
                        TodoStore.add(draft)
                        draft = ""
                    }
                },
            )
        }
        items(openTodos, key = { "todo-${it.id}" }) { item ->
            TodoRow(item, onToggle = { TodoStore.toggle(item.id) }, onDelete = { TodoStore.remove(item.id) }, onOpen = {
                val sid = item.sessionId
                if (!sid.isNullOrBlank()) onOpenSession(sid, item.sessionTitle ?: item.text)
            })
        }
        if (doneTodos.isNotEmpty()) {
            item(key = "todo-done-toggle") {
                TextButton(onClick = { showDone = !showDone }, modifier = Modifier.padding(horizontal = 6.dp)) {
                    Text(
                        (if (showDone) S.t2("Bitenleri gizle", "Hide done") else S.t2("Bitenler", "Done")) + " (${doneTodos.size})",
                        color = HermesColors.TextMuted,
                        style = MaterialTheme.typography.labelMedium,
                    )
                }
            }
            if (showDone) {
                items(doneTodos, key = { "todo-done-${it.id}" }) { item ->
                    TodoRow(item, onToggle = { TodoStore.toggle(item.id) }, onDelete = { TodoStore.remove(item.id) }, onOpen = {})
                }
            }
        }

        if (hearings.isNotEmpty()) {
            item(key = "sec-hearings") {
                SectionTitle(S.t2("Yaklaşan duruşmalar", "Upcoming hearings"), hearings.size, HermesColors.Busy)
            }
            items(hearings, key = { "hearing-${it.id}" }) { proj ->
                Column(
                    Modifier
                        .fillMaxWidth()
                        .clickable { onOpenProject(proj) }
                        .padding(horizontal = 16.dp, vertical = 8.dp),
                ) {
                    Text(
                        text = "${ProjectCaseLogic.daysLeftLabel(proj.hearingAtMs, todayNow)} · ${ProjectCaseLogic.formatHearing(proj.hearingAtMs)}",
                        color = HermesColors.Busy,
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.SemiBold,
                    )
                    Text(
                        text = listOf(proj.name, proj.caseCourt, proj.caseNumber).filter { it.isNotBlank() }.joinToString(" · "),
                        color = HermesColors.TextPrimary,
                        style = MaterialTheme.typography.bodyMedium,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }

        if (feedPending > 0 || feedFollowDue > 0) {
            item(key = "feed-counter") {
                Column(
                    Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 14.dp, vertical = 8.dp)
                        .clip(RoundedCornerShape(14.dp))
                        .background(HermesColors.SurfaceCard)
                        .border(1.dp, HermesColors.Border, RoundedCornerShape(14.dp))
                        .clickable(onClick = onOpenFeed)
                        .padding(horizontal = 16.dp, vertical = 12.dp),
                ) {
                    Text(
                        buildString {
                            if (feedPending > 0) append("Değerlendirilecek $feedPending X kaydı")
                            if (feedFollowDue > 0) {
                                if (isNotEmpty()) append(" · ")
                                append("$feedFollowDue takipte kontrol zamanı")
                            }
                        },
                        color = HermesColors.TextPrimary,
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.SemiBold,
                    )
                    Text(
                        S.t2("Akış'ta kaydırarak karar ver", "Swipe through them in Feed"),
                        color = HermesColors.TextMuted,
                        style = MaterialTheme.typography.labelSmall,
                    )
                }
            }
        }

        if (sections.unread.isNotEmpty()) {
            item(key = "sec-unread") {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.weight(1f)) {
                        SectionTitle(S.t2("Okunmamış yanıtlar", "Unread replies"), sections.unread.size, HermesColors.Midground)
                    }
                    TextButton(
                        onClick = {
                            val keys = sections.unread.flatMap { listOf(it.dbId, it.liveId, it.key) }
                            SessionReadStore.markSeen(keys)
                        },
                        modifier = Modifier.padding(end = 6.dp, top = 10.dp),
                    ) {
                        Icon(Icons.Default.DoneAll, contentDescription = null, tint = HermesColors.TextMuted, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text(S.t2("Hepsi okundu", "Mark all read"), color = HermesColors.TextMuted, style = MaterialTheme.typography.labelMedium)
                    }
                }
            }
            items(sections.unread.take(TODAY_SECTION_LIMIT), key = { "unread-${it.key}" }) { row ->
                val st = stateOf(row)
                TodayRow(row, null, HermesColors.Midground, en, unreadCount = st.unreadCount) { onOpenRow(row) }
            }
            if (sections.unread.size > TODAY_SECTION_LIMIT) {
                item(key = "unread-more") { MoreLink(sections.unread.size - TODAY_SECTION_LIMIT, onOpenChats) }
            }
        }

        if (sections.working.isNotEmpty()) {
            item(key = "sec-working") {
                SectionTitle(S.t2("Şu an çalışanlar", "Working now"), sections.working.size, HermesColors.Online)
            }
            items(sections.working.take(TODAY_SECTION_LIMIT), key = { "work-${it.key}" }) { row ->
                TodayRow(row, S.t2("çalışıyor", "working"), HermesColors.Online, en) { onOpenRow(row) }
            }
            if (sections.working.size > TODAY_SECTION_LIMIT) {
                item(key = "work-more") { MoreLink(sections.working.size - TODAY_SECTION_LIMIT, onOpenChats) }
            }
        }

        if (sections.errors.isNotEmpty()) {
            item(key = "sec-errors") {
                SectionTitle(S.t2("Hatalar", "Errors"), sections.errors.size, HermesColors.Danger)
            }
            items(sections.errors.take(TODAY_SECTION_LIMIT), key = { "err-${it.key}" }) { row ->
                TodayRow(row, S.t2("hata", "error"), HermesColors.Danger, en) { onOpenRow(row) }
            }
            if (sections.errors.size > TODAY_SECTION_LIMIT) {
                item(key = "err-more") { MoreLink(sections.errors.size - TODAY_SECTION_LIMIT, onOpenChats) }
            }
        }

        if (allClear) {
            item(key = "all-clear") {
                Column(
                    Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 14.dp, vertical = 16.dp)
                        .clip(RoundedCornerShape(14.dp))
                        .background(HermesColors.SurfaceCard)
                        .border(1.dp, HermesColors.Border, RoundedCornerShape(14.dp))
                        .padding(16.dp),
                ) {
                    Text(S.t2("Her şey yolunda", "All clear"), color = HermesColors.TextPrimary, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                    Spacer(Modifier.height(4.dp))
                    Text(
                        S.t2("Senden bekleyen bir şey, okunmamış yanıt ya da hata yok.", "Nothing is waiting on you: no unread replies or errors."),
                        color = HermesColors.TextMuted,
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
            }
        }
    }
}

@Composable
private fun TodayHeader(connection: ConnectionState, serverName: String, en: Boolean, onSearch: (() -> Unit)? = null) {
    val hour = remember { java.util.Calendar.getInstance().get(java.util.Calendar.HOUR_OF_DAY) }
    val dateText = remember(en) {
        val loc = if (en) java.util.Locale.ENGLISH else java.util.Locale.forLanguageTag("tr-TR")
        java.text.SimpleDateFormat("d MMMM EEEE", loc).format(java.util.Date())
    }
    val dot = when (connection) {
        is ConnectionState.Open -> HermesColors.Online
        is ConnectionState.Connecting, is ConnectionState.Reconnecting -> HermesColors.Busy
        is ConnectionState.Error -> HermesColors.Danger
        else -> HermesColors.Offline
    }
    val statusText = when (connection) {
        is ConnectionState.Open -> serverName
        is ConnectionState.Connecting -> S.t2("Bağlanıyor…", "Connecting…")
        is ConnectionState.Reconnecting -> S.t2("Yeniden bağlanıyor…", "Reconnecting…")
        is ConnectionState.Error -> S.t2("Bağlantı yok", "Offline")
        else -> S.t2("Sunucu seç", "Connect")
    }
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
    Column(Modifier.weight(1f).padding(start = 16.dp, end = 8.dp, top = 12.dp, bottom = 4.dp)) {
        Text(homeGreeting(hour, en), color = HermesColors.TextMuted, style = MaterialTheme.typography.labelLarge)
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(S.t2("Bugün", "Today"), color = HermesColors.TextPrimary, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
            Spacer(Modifier.width(10.dp))
            Box(Modifier.size(8.dp).clip(CircleShape).background(dot))
            Spacer(Modifier.width(6.dp))
            Text(statusText, color = HermesColors.TextFaint, style = MaterialTheme.typography.labelSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        Text(dateText, color = HermesColors.TextFaint, style = MaterialTheme.typography.labelSmall)
    }
    if (onSearch != null) {
        IconButton(onClick = onSearch, modifier = Modifier.padding(end = 8.dp).size(48.dp)) {
            Icon(
                androidx.compose.material.icons.Icons.Default.Search,
                contentDescription = S.t2("Ara", "Search"),
                tint = HermesColors.TextSecondary,
            )
        }
    }
    }
}

@Composable
private fun SectionTitle(title: String, count: Int, accent: Color) {
    Row(
        Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 18.dp, bottom = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(8.dp).clip(CircleShape).background(accent))
        Spacer(Modifier.width(8.dp))
        Text(title, color = HermesColors.TextPrimary, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
        if (count > 0) {
            Spacer(Modifier.width(6.dp))
            Text(count.toString(), color = HermesColors.TextMuted, style = MaterialTheme.typography.labelMedium)
        }
    }
}

@Composable
private fun TodayRow(
    row: DrawerRow,
    label: String?,
    accent: Color,
    en: Boolean,
    unreadCount: Int = 0,
    onClick: () -> Unit,
) {
    val title = displayLabel(row.title)
    val time = remember(row.epochSeconds, en) { compactTimeAgo(row.epochSeconds, en) }
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 56.dp)
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            Modifier.size(34.dp).clip(CircleShape).background(accent.copy(alpha = 0.14f)),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                (title.firstOrNull { it.isLetterOrDigit() }?.uppercaseChar() ?: 'H').toString(),
                color = accent,
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.SemiBold,
            )
        }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(
                title,
                color = HermesColors.TextPrimary,
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = if (unreadCount > 0) FontWeight.Bold else FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (row.preview.isNotBlank()) {
                Text(row.preview, color = HermesColors.TextMuted, style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
        Spacer(Modifier.width(8.dp))
        Column(horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(3.dp)) {
            if (label != null) {
                Text(label, color = accent, style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.SemiBold)
            } else if (time.isNotEmpty()) {
                Text(time, color = HermesColors.TextFaint, style = MaterialTheme.typography.labelSmall)
            }
            if (unreadCount > 0) UnreadCountBadge(unreadCount)
        }
    }
}

@Composable
private fun TodoInput(value: String, onValue: (String) -> Unit, onAdd: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        OutlinedTextField(
            value = value,
            onValueChange = onValue,
            modifier = Modifier.weight(1f),
            placeholder = { Text(S.t2("Yapılacak ekle…", "Add a to-do…")) },
            singleLine = true,
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
            keyboardActions = KeyboardActions(onDone = { onAdd() }),
            shape = RoundedCornerShape(14.dp),
            colors = OutlinedTextFieldDefaults.colors(
                focusedTextColor = HermesColors.TextPrimary,
                unfocusedTextColor = HermesColors.TextPrimary,
                focusedBorderColor = HermesColors.BorderStrong,
                unfocusedBorderColor = HermesColors.Border,
                cursorColor = HermesColors.Midground,
            ),
        )
        IconButton(onClick = onAdd) {
            Icon(Icons.Default.Add, contentDescription = S.t2("Ekle", "Add"), tint = HermesColors.Midground)
        }
    }
}

@Composable
private fun TodoRow(item: TodoItem, onToggle: () -> Unit, onDelete: () -> Unit, onOpen: () -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .clickable(enabled = !item.sessionId.isNullOrBlank(), onClick = onOpen)
            .padding(start = 6.dp, end = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        IconButton(onClick = onToggle) {
            Icon(
                if (item.done) Icons.Default.CheckBox else Icons.Default.CheckBoxOutlineBlank,
                contentDescription = if (item.done) S.t2("Bitti", "Done") else S.t2("Bitir", "Complete"),
                tint = if (item.done) HermesColors.Online else HermesColors.TextMuted,
            )
        }
        Column(Modifier.weight(1f)) {
            Text(
                item.text,
                color = if (item.done) HermesColors.TextFaint else HermesColors.TextPrimary,
                style = MaterialTheme.typography.bodyMedium,
                textDecoration = if (item.done) TextDecoration.LineThrough else null,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            if (!item.sessionTitle.isNullOrBlank()) {
                Text("↳ ${item.sessionTitle}", color = HermesColors.TextMuted, style = MaterialTheme.typography.labelSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
        IconButton(onClick = onDelete) {
            Icon(Icons.Default.Close, contentDescription = S.t2("Sil", "Delete"), tint = HermesColors.TextFaint, modifier = Modifier.size(18.dp))
        }
    }
}

@Composable
private fun MoreLink(more: Int, onClick: () -> Unit) {
    TextButton(onClick = onClick, modifier = Modifier.padding(horizontal = 6.dp)) {
        Text(S.t2("+$more tane daha · Sohbetlerde gör", "+$more more · see in Chats"), color = HermesColors.Midground, style = MaterialTheme.typography.labelMedium)
    }
}
