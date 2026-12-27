package com.hermes.mobile.ui.bots

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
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
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.hermes.mobile.data.bots.BotConversationMeta
import com.hermes.mobile.data.bots.BotPlaces
import com.hermes.mobile.data.bots.LiveTurn
import com.hermes.mobile.data.bots.LocalNode
import com.hermes.mobile.data.bots.PhoneBot
import com.hermes.mobile.ui.S
import com.hermes.mobile.ui.theme.HermesColors
import kotlinx.coroutines.launch
import kotlin.math.absoluteValue

/** Botlar ekranının verisi: tek yerde toplanır, ekran yalnız çizer. */
data class BotHubState(
    val bots: List<PhoneBot>,
    val metas: List<BotConversationMeta>,
    val live: Map<String, LiveTurn> = emptyMap(),
    val failed: Set<String> = emptySet(),
    val node: LocalNode = LocalNode.Unknown,
    val hermesOpen: Boolean = false,
    val agents: List<AgentCard> = emptyList(),
    val agentsNote: String? = null,
    val librarySize: Int = 0,
    val teamCount: Int = 0,
    val now: Long = System.currentTimeMillis(),
    val poolCount: Int = 0,
    val runningPoolCount: Int = 0,
    val openTaskCount: Int = 0,
    val ceoOpenLoopCount: Int = 0,
    val ceoBrainItems: Int = 0,
    val secondBrainCount: Int = 0,
    val botMetrics: Map<String, com.hermes.mobile.data.bots.BotMetric> = emptyMap(),
) {
    private val byBot = metas.groupBy { it.botId }
    fun last(bot: PhoneBot): BotConversationMeta? = byBot[bot.id]?.maxByOrNull { it.updatedAt }
    fun unread(bot: PhoneBot): Int = byBot[bot.id].orEmpty().count { it.unread }
    fun live(bot: PhoneBot): LiveTurn? = live.values.firstOrNull { it.botId == bot.id }
    fun orb(bot: PhoneBot): OrbState = BotUiLogic.orbState(
        bot, live(bot), last(bot)?.id in failed, unread(bot) > 0, node, hermesOpen,
    )
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun BotHubScreen(
    state: BotHubState,
    onOpen: (PhoneBot) -> Unit,
    onAsk: (PhoneBot, String) -> Unit,
    onProfile: (PhoneBot) -> Unit,
    onNew: () -> Unit,
    onLibrary: () -> Unit,
    onAgent: (AgentCard) -> Unit,
    onRefreshNode: () -> Unit,
    onArchive: () -> Unit,
    onWorkshop: () -> Unit,
    onRules: () -> Unit = {},
    onScreenText: () -> Unit = {},
    onPools: () -> Unit = {},
    onTasks: () -> Unit = {},
    onCeoBrain: () -> Unit = {},
    onSecondBrain: () -> Unit = {},
) {
    val bots = remember(state.bots, state.metas) { BotUiLogic.order(state.bots, state.metas) }
    // Kahramanlar yazışırken yer değiştirmesin: Başmimar ve sabitler kendi sırasında, sonra ötekiler.
    val heroes = remember(state.bots) {
        state.bots.filterNot { it.archived }
            .sortedWith(compareByDescending<PhoneBot> { it.isMaster }.thenByDescending { it.pinned }.thenBy { it.createdAt })
            .take(8)
    }
    val pager = rememberPagerState { heroes.size.coerceAtLeast(1) }
    val hero = heroes.getOrNull(pager.currentPage)
    val heroPal = OrbPalettes.of(hero?.look()?.first ?: "safir")
    val aura by animateColorAsState(heroPal.glow, tween(450), label = "bot-aura")
    var draft by rememberSaveable { mutableStateOf("") }
    var showHermesAgents by rememberSaveable { mutableStateOf(false) }
    var showTechnical by rememberSaveable { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val haptic = LocalHapticFeedback.current
    val archived = state.bots.count { it.archived }

    LazyColumn(
        Modifier.fillMaxSize().background(HermesColors.Background).botAura(aura).imePadding(),
        contentPadding = PaddingValues(bottom = 28.dp),
    ) {
        item(key = "ust") {
            BotTopBar(S.t2("Botlar", "Bots"), onBack = null) {
                IconButton(onClick = onNew, modifier = Modifier.size(48.dp)) {
                    Icon(Icons.Default.Add, S.t2("Yeni bot", "New bot"), tint = HermesColors.TextPrimary)
                }
            }
        }
        if (hero != null) item(key = "kahraman") {
            Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.fillMaxWidth()) {
                HorizontalPager(
                    pager, contentPadding = PaddingValues(horizontal = 98.dp), beyondViewportPageCount = 1,
                    modifier = Modifier.fillMaxWidth().height(196.dp),
                ) { page ->
                    val bot = heroes[page]
                    val (pal, wing) = bot.look()
                    val off = ((pager.currentPage - page) + pager.currentPageOffsetFraction).absoluteValue.coerceIn(0f, 1f)
                    Box(
                        Modifier.fillMaxSize().graphicsLayer {
                            val k = 1f - off * 0.42f
                            scaleX = k; scaleY = k; alpha = 1f - off * 0.55f
                        }.clip(CircleShape).combinedClickable(
                            onClickLabel = S.t2("Sohbeti aç", "Open chat"),
                            onLongClick = { haptic.performHapticFeedback(HapticFeedbackType.LongPress); onProfile(bot) },
                        ) {
                            if (page == pager.currentPage) onOpen(bot) else scope.launch { pager.animateScrollToPage(page) }
                        }.semantics { contentDescription = bot.name },
                        contentAlignment = Alignment.Center,
                    ) {
                        val mood = state.orb(bot)
                        BotOrb(pal, wing, Modifier.size(196.dp), if (mood == OrbState.Idle && page == pager.currentPage && draft.isNotBlank()) OrbState.Listening else mood, seed = bot.id.hashCode(), calm = page != pager.currentPage)
                    }
                }
                Text(
                    hero.name, color = HermesColors.TextPrimary, style = MaterialTheme.typography.headlineMedium,
                    fontWeight = FontWeight.SemiBold, textAlign = TextAlign.Center, maxLines = 1, overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(horizontal = 24.dp),
                )
                Text(
                    hero.role, color = HermesColors.TextSecondary, style = MaterialTheme.typography.bodyMedium, textAlign = TextAlign.Center,
                    maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(horizontal = 32.dp, vertical = 2.dp),
                )
                Spacer(Modifier.height(6.dp))
                BotKindChips(hero)
                val heroModelLine = com.hermes.mobile.data.bots.OpenBotProviders.displayModelAndSpeed(
                    bot = hero,
                    node = state.node,
                    metric = state.botMetrics[hero.id],
                    live = state.live(hero),
                )
                Text(
                    "⚡ $heroModelLine",
                    color = heroPal.glow,
                    style = MaterialTheme.typography.labelMedium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(horizontal = 24.dp, vertical = 4.dp),
                )
                Row(Modifier.padding(top = 12.dp, bottom = 12.dp), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                    heroes.forEachIndexed { i, b ->
                        val on = i == pager.currentPage
                        Box(Modifier.height(6.dp).width(if (on) 20.dp else 6.dp).clip(CircleShape).background(OrbPalettes.of(b.look().first).glow.copy(alpha = if (on) 1f else 0.38f)))
                    }
                }
                BotComposer(
                    draft, { draft = it }, S.t2("${BotUiLogic.toName(hero.name)} yaz", "Message ${hero.name}"), aura,
                    onSend = { val t = draft; draft = ""; onAsk(hero, t) }, modifier = Modifier.padding(horizontal = 16.dp),
                )
                if (hero.starters.isNotEmpty()) Row(
                    Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 10.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    hero.starters.forEach { s ->
                        // İki noktayla biten öneri yarım bırakılmış iştir: kutuya yazılır, gönderilmez.
                        PillButton(s.trim().removeSuffix(":")) { if (s.trimEnd().endsWith(":")) draft = s else onAsk(hero, s) }
                    }
                }
                NodeLine(state.node, onRefreshNode)
            }
        }
        item(key = "havuzlar") {
            SharedPoolsBannerCard(
                poolCount = state.poolCount,
                runningCount = state.runningPoolCount,
                onClick = onPools,
            )
        }
        item(key = "ceo-beyin") {
            val amber = OrbPalettes.of("kehribar").glow
            val shape = RoundedCornerShape(22.dp)
            Row(
                Modifier.padding(horizontal = 16.dp, vertical = 4.dp).fillMaxWidth().clip(shape)
                    .background(HermesColors.SurfaceCard)
                    .border(1.dp, if (state.ceoOpenLoopCount > 0) amber else HermesColors.Border, shape)
                    .clickable(onClick = onCeoBrain)
                    .padding(horizontal = 14.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                BotOrb("kehribar", "tac", Modifier.size(44.dp), OrbState.Idle, seed = 7, calm = true)
                Column(Modifier.weight(1f).padding(start = 10.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(
                            S.t2("👑 CEO Beyin & Radar", "👑 CEO Brain & Radar"),
                            color = HermesColors.TextPrimary, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold,
                            maxLines = 1, overflow = TextOverflow.Ellipsis,
                        )
                        if (state.ceoOpenLoopCount > 0) {
                            SmallChip(S.t2("${state.ceoOpenLoopCount} takip", "${state.ceoOpenLoopCount} open"), amber)
                        } else if (state.ceoBrainItems > 0) {
                            SmallChip(S.t2("${state.ceoBrainItems} kayıt", "${state.ceoBrainItems} learned"), HermesColors.Online)
                        }
                    }
                    Text(
                        S.t2("SMS, Mail, UYAP tarar · bot filosunu yönetir · öğrenip unutmaz", "Scans SMS, Mail & UYAP · manages fleet · learns & remembers"),
                        color = HermesColors.TextMuted, style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis,
                    )
                }
                Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null, tint = HermesColors.TextMuted)
            }
        }
        item(key = "kurallar") {
            Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                HubCard(
                    if (state.openTaskCount > 0) S.t2("Görevler (${state.openTaskCount})", "Tasks (${state.openTaskCount})") else S.t2("Görev & Alan", "Tasks & Files"),
                    S.t2("Kanban, ortak dosya, /beceri", "Kanban, files, /skills"),
                    Modifier.weight(1f),
                    onTasks,
                )
                HubCard(S.t2("Kurallar", "Rules"), S.t2("Sen yokken yapsın", "Runs for you"), Modifier.weight(1f), onRules)
            }
        }
        item(key = "ekran-metin") {
            Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 2.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                HubCard(
                    if (state.secondBrainCount > 0) S.t2("🧠 2. Beyin (${state.secondBrainCount})", "🧠 2nd Brain (${state.secondBrainCount})") else S.t2("🧠 2. Beyin", "🧠 2nd Brain"),
                    S.t2("Hermes'ten ayrı · 2. Göz", "Independent · 2nd Eye"),
                    Modifier.weight(1f),
                    onSecondBrain,
                )
                HubCard(S.t2("Ekrandaki metin", "Screen text"), S.t2("Al, taşı, sor", "Grab, move, ask"), Modifier.weight(1f), onScreenText)
            }
        }
        item(key = "botlar-baslik") { SectionTitle(S.t2("Botların", "Your bots")) }
        items(bots, key = { "bot-${it.id}" }) { bot -> BotListRow(state, bot, onOpen = { onOpen(bot) }, onLong = { onProfile(bot) }) }
        item(key = "kutuphane") { LibraryCard(state.librarySize, state.teamCount, onLibrary) }

        item(key = "ajan-katlanir") {
            Row(
                Modifier.fillMaxWidth().clickable { showHermesAgents = !showHermesAgents }.heightIn(min = 52.dp).padding(horizontal = 20.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f)) {
                    Text(
                        S.t2("Hermes ajanları — ayrı (${state.agents.size})", "Hermes agents — separate (${state.agents.size})"),
                        color = HermesColors.TextMuted, style = MaterialTheme.typography.bodyMedium,
                    )
                    Text(
                        S.t2("Botlarla karışmaz; yalnızca isteğe bağlı açılır.", "Kept separate from bots; expand only if needed."),
                        color = HermesColors.TextFaint, style = MaterialTheme.typography.labelSmall,
                    )
                }
                Icon(if (showHermesAgents) Icons.Default.ExpandLess else Icons.Default.ExpandMore, null, tint = HermesColors.TextMuted)
            }
        }
        if (showHermesAgents) {
            if (state.agentsNote != null) item(key = "ajan-not") {
                Text(state.agentsNote, color = HermesColors.TextMuted, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(horizontal = 20.dp, vertical = 6.dp))
            }
            val (tech, main) = state.agents.partition { it.technical }
            items(main, key = { "ajan-${it.profile}" }) { a -> AgentRow(a, state.hermesOpen, state.now) { onAgent(a) } }
            if (tech.isNotEmpty()) {
                item(key = "teknik") {
                    Row(
                        Modifier.fillMaxWidth().clickable { showTechnical = !showTechnical }.heightIn(min = 48.dp).padding(horizontal = 20.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(S.t2("Teknik profiller (${tech.size})", "Technical profiles (${tech.size})"), color = HermesColors.TextMuted, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
                        Icon(if (showTechnical) Icons.Default.ExpandLess else Icons.Default.ExpandMore, null, tint = HermesColors.TextMuted)
                    }
                }
                if (showTechnical) items(tech, key = { "ajan-${it.profile}" }) { a -> AgentRow(a, state.hermesOpen, state.now) { onAgent(a) } }
            }
        }
        item(key = "alt") {
            Column(Modifier.padding(top = 14.dp)) {
                if (archived > 0) LinkRow(S.t2("Arşiv ($archived)", "Archive ($archived)"), onArchive)
                LinkRow(S.t2("Eski bot atölyesi (Mac)", "Old bot workshop (Mac)"), onWorkshop)
            }
        }
    }
}

@Composable
private fun NodeLine(node: LocalNode, onRefresh: () -> Unit) {
    val (color, text) = when (node) {
        is LocalNode.Up -> HermesColors.Online to S.t2("Yerel model hazır · ", "Local model ready · ") + BotPlaces.shortModel(node.models.first())
        is LocalNode.Down -> HermesColors.Danger to node.reason + S.t2(" Yenile", " Retry")
        else -> HermesColors.Busy to S.t2("Yerel model aranıyor…", "Looking for the local model…")
    }
    Row(
        Modifier.clip(CircleShape).clickable(onClick = onRefresh).heightIn(min = 40.dp).padding(horizontal = 16.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Box(Modifier.size(7.dp).clip(CircleShape).background(color))
        Text(text, color = HermesColors.TextMuted, style = MaterialTheme.typography.labelMedium, textAlign = TextAlign.Start)
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun BotListRow(state: BotHubState, bot: PhoneBot, onOpen: () -> Unit, onLong: () -> Unit) {
    val (pal, wing) = bot.look()
    val last = state.last(bot)
    val live = state.live(bot)
    val unread = state.unread(bot)
    val glow = OrbPalettes.of(pal).glow
    Row(
        Modifier.fillMaxWidth().combinedClickable(onLongClick = onLong, onClick = onOpen).padding(horizontal = 12.dp, vertical = 5.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        BotOrb(pal, wing, Modifier.size(62.dp), state.orb(bot), seed = bot.id.hashCode(), calm = true)
        Column(Modifier.weight(1f).padding(start = 6.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    bot.name, color = HermesColors.TextPrimary, style = MaterialTheme.typography.titleMedium,
                    fontWeight = if (unread > 0) FontWeight.Bold else FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false),
                )
                if (bot.isMaster) {
                    Spacer(Modifier.width(8.dp))
                    SmallChip(S.t2("👑 CEO", "👑 CEO"), OrbPalettes.of("kehribar").glow)
                } else if (bot.usesHermes || bot.mayUsePhone) {
                    Spacer(Modifier.width(8.dp))
                    SmallChip(if (bot.usesHermes) S.t2("Araçlı", "Tools") else S.t2("Telefon", "Phone"), HermesColors.Midground)
                }
            }
            val modelBadge = com.hermes.mobile.data.bots.OpenBotProviders.displayModelAndSpeed(
                bot = bot,
                node = state.node,
                metric = state.botMetrics[bot.id],
                live = live,
            )
            Text(
                "⚡ $modelBadge",
                color = if (live != null) glow else HermesColors.TextFaint,
                style = MaterialTheme.typography.labelSmall,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(top = 1.dp),
            )
            Text(
                when {
                    live != null && live.text.isBlank() -> S.t2("Düşünüyor…", "Thinking…")
                    live != null -> S.t2("Yanıtlıyor…", "Replying…")
                    last != null && last.snippet.isNotBlank() -> last.snippet
                    else -> bot.role
                },
                color = if (live != null) glow else if (unread > 0) HermesColors.TextPrimary else HermesColors.TextMuted,
                style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
        }
        Column(horizontalAlignment = Alignment.End, modifier = Modifier.padding(start = 10.dp, end = 8.dp)) {
            Text(BotUiLogic.shortTime(last?.updatedAt ?: 0L, state.now), color = HermesColors.TextFaint, style = MaterialTheme.typography.labelSmall)
            if (unread > 0) Box(Modifier.padding(top = 6.dp).size(10.dp).clip(CircleShape).background(glow))
        }
    }
}

@Composable
private fun AgentRow(a: AgentCard, open: Boolean, now: Long, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clickable(onClick = onClick).padding(horizontal = 12.dp, vertical = 5.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        BotOrb(a.palette, a.wing, Modifier.size(56.dp), if (open) OrbState.Idle else OrbState.Asleep, seed = a.profile.hashCode(), calm = true)
        Column(Modifier.weight(1f).padding(start = 8.dp)) {
            Text(a.title, color = HermesColors.TextPrimary, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(
                a.lastTitle.ifBlank { a.role }, color = HermesColors.TextMuted, style = MaterialTheme.typography.bodyMedium,
                maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
        }
        Column(horizontalAlignment = Alignment.End, modifier = Modifier.padding(start = 10.dp, end = 8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(
                if (a.lastAt > 0) BotUiLogic.shortTime(a.lastAt, now) else if (a.checked) S.t2("yeni", "new") else "",
                color = HermesColors.TextFaint, style = MaterialTheme.typography.labelSmall,
            )
            PlaceChip(a.lastPlace)
        }
    }
}

@Composable
private fun SharedPoolsBannerCard(poolCount: Int, runningCount: Int, onClick: () -> Unit) {
    val shape = RoundedCornerShape(22.dp)
    val amber = OrbPalettes.of("kehribar").glow
    Row(
        Modifier.padding(horizontal = 16.dp, vertical = 6.dp).fillMaxWidth().clip(shape)
            .background(HermesColors.SurfaceCard)
            .border(1.dp, if (runningCount > 0) amber else HermesColors.Border, shape)
            .clickable(onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.width(90.dp).height(44.dp)) {
            listOf("kehribar" to "tac", "mercan" to "kivilcim", "safir" to "yorunge").forEachIndexed { i, (p, w) ->
                BotOrb(p, w, Modifier.offset(x = (i * 22).dp).size(44.dp), if (runningCount > 0 && i == 0) OrbState.Thinking else OrbState.Idle, seed = i * 37, calm = runningCount == 0)
            }
        }
        Column(Modifier.weight(1f).padding(start = 6.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    S.t2("Ortak Havuzlar (Ekipler)", "Shared Pools (Crews)"),
                    color = HermesColors.TextPrimary, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold,
                    maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
                if (runningCount > 0) {
                    SmallChip(S.t2("$runningCount aktif", "$runningCount live"), amber)
                } else if (poolCount > 0) {
                    SmallChip("$poolCount", HermesColors.Online)
                }
            }
            Text(
                S.t2("Video, senaryo, çekim, mimari ve araştırma botları tek ortak havuzda çalışır.", "Video, script, camera, architecture & research bots collaborate in one pool."),
                color = HermesColors.TextMuted, style = MaterialTheme.typography.bodySmall, maxLines = 2, overflow = TextOverflow.Ellipsis,
            )
        }
        Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null, tint = HermesColors.TextMuted)
    }
}

@Composable
private fun HubCard(title: String, note: String, modifier: Modifier, onClick: () -> Unit) {
    val shape = RoundedCornerShape(22.dp)
    Column(modifier.clip(shape).background(HermesColors.SurfaceCard).border(1.dp, HermesColors.Border, shape).clickable(onClick = onClick).padding(horizontal = 16.dp, vertical = 14.dp)) {
        Text(title, color = HermesColors.TextPrimary, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Text(note, color = HermesColors.TextMuted, style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 2.dp))
    }
}

@Composable
private fun LibraryCard(size: Int, teams: Int, onClick: () -> Unit) {
    val shape = RoundedCornerShape(22.dp)
    Row(
        Modifier.padding(horizontal = 16.dp, vertical = 14.dp).fillMaxWidth().clip(shape).background(HermesColors.SurfaceCard)
            .border(1.dp, HermesColors.Border, shape).clickable(onClick = onClick).padding(start = 14.dp, end = 10.dp, top = 10.dp, bottom = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.width(104.dp).height(52.dp)) {
            listOf("gul" to "tac", "limon" to "yaprak", "buz" to "yorunge").forEachIndexed { i, (p, w) ->
                BotOrb(p, w, Modifier.offset(x = (i * 27).dp).size(52.dp), seed = i * 40, calm = true)
            }
        }
        Column(Modifier.weight(1f).padding(start = 8.dp)) {
            Text(S.t2("Kütüphane", "Library"), color = HermesColors.TextPrimary, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Medium)
            Text(
                if (size > 0) S.t2("$size hazır bot, $teams ekip", "$size ready bots, $teams teams") else S.t2("Hazır botlar", "Ready bots"),
                color = HermesColors.TextMuted, style = MaterialTheme.typography.bodySmall,
            )
        }
        Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null, tint = HermesColors.TextMuted)
    }
}

@Composable
private fun LinkRow(text: String, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clickable(onClick = onClick).heightIn(min = 48.dp).padding(horizontal = 20.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(text, color = HermesColors.TextMuted, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
        Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null, tint = HermesColors.TextFaint)
    }
}

/** Açılış ekranının tepesindeki canlı bot şeridi: dokun, doğrudan o botla konuş. */
@Composable
fun BotStrip(state: BotHubState, onOpen: (PhoneBot) -> Unit, onAll: () -> Unit, modifier: Modifier = Modifier) {
    val bots = remember(state.bots, state.metas) { BotUiLogic.order(state.bots, state.metas).take(10) }
    LazyRow(modifier.fillMaxWidth(), contentPadding = PaddingValues(horizontal = 8.dp)) {
        items(bots, key = { it.id }) { bot ->
            val (pal, wing) = bot.look()
            val unread = state.unread(bot) > 0
            StripCell(bot.name, onClick = { onOpen(bot) }, bold = unread) {
                BotOrb(pal, wing, Modifier.size(64.dp), state.orb(bot), seed = bot.id.hashCode(), calm = true)
                if (unread) Box(
                    Modifier.align(Alignment.TopEnd).offset(x = (-6).dp, y = 6.dp).size(12.dp).clip(CircleShape).background(HermesColors.Background).padding(2.dp)
                        .clip(CircleShape).background(OrbPalettes.of(pal).glow),
                )
            }
        }
        item(key = "tumu") {
            StripCell(S.t2("Tümü", "All"), onClick = onAll) {
                Box(Modifier.size(44.dp).clip(CircleShape).background(HermesColors.SurfaceCard).border(1.dp, HermesColors.Border, CircleShape), contentAlignment = Alignment.Center) {
                    Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null, tint = HermesColors.TextSecondary)
                }
            }
        }
    }
}

@Composable
private fun StripCell(label: String, onClick: () -> Unit, bold: Boolean = false, content: @Composable androidx.compose.foundation.layout.BoxScope.() -> Unit) {
    Column(
        Modifier.width(74.dp).clip(RoundedCornerShape(18.dp)).clickable(onClick = onClick).padding(vertical = 4.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(Modifier.size(64.dp), contentAlignment = Alignment.Center, content = content)
        Text(
            label, color = if (bold) HermesColors.TextPrimary else HermesColors.TextSecondary, style = MaterialTheme.typography.labelMedium,
            fontWeight = if (bold) FontWeight.Bold else FontWeight.Normal, maxLines = 1, overflow = TextOverflow.Ellipsis,
        )
    }
}
