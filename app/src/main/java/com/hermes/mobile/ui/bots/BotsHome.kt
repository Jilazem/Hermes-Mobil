package com.hermes.mobile.ui.bots

import android.content.Context
import android.content.Intent
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.core.content.pm.ShortcutInfoCompat
import androidx.core.content.pm.ShortcutManagerCompat
import androidx.core.graphics.drawable.IconCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.hermes.mobile.MainActivity
import com.hermes.mobile.data.DiagLog
import com.hermes.mobile.data.HermesClient
import com.hermes.mobile.data.HermesProfile
import com.hermes.mobile.data.HermesSession
import com.hermes.mobile.data.ModelProvider
import com.hermes.mobile.data.ServerProfile
import com.hermes.mobile.data.bots.BotConversationMeta
import com.hermes.mobile.data.bots.BotEngineKind
import com.hermes.mobile.data.bots.BotLibrary
import com.hermes.mobile.data.bots.BotLooks
import com.hermes.mobile.data.bots.BotPlaces
import com.hermes.mobile.data.bots.BotTemplate
import com.hermes.mobile.data.bots.BotTemplateTeam
import com.hermes.mobile.data.bots.HermesAgentNames
import com.hermes.mobile.data.bots.LocalBotEngine
import com.hermes.mobile.data.bots.PhoneBot
import com.hermes.mobile.data.bots.PhoneBotLogic2
import com.hermes.mobile.data.bots.PhoneBotStore
import com.hermes.mobile.data.dashboardWorkspaceScope

import com.hermes.mobile.ui.isInternalProfileName
import com.hermes.mobile.data.bots.rules.RuleDraft
import com.hermes.mobile.data.bots.rules.RuleRuntime
import com.hermes.mobile.ui.tr
import com.hermes.mobile.ui.theme.HermesColors
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext

/** Hermes'te başlatılacak araçlı sohbet. Genel ajan/model seçimini değiştirmez. */
data class BotLaunchRequest(
    val botId: String,
    /** Boş = Hermes'in etkin profili. */
    val profile: String,
    val provider: String,
    val model: String,
    /** Hermes'e giden tam metin (varsa rol dahil). */
    val prompt: String,
    /** Balonda görünen kullanıcı metni. */
    val shown: String,
)

/** Ajanların son sohbetleri: yalnız GET, beş dakikalık bellek içi önbellek. */
object AgentDirectory {
    data class Entry(val sessions: List<HermesSession>? = null, val error: String? = null, val at: Long = 0L)

    private val _entries = MutableStateFlow<Map<String, Entry>>(emptyMap())
    val entries: StateFlow<Map<String, Entry>> = _entries.asStateFlow()
    private var serverId = ""

    fun visible(s: HermesSession): Boolean {
        val src = s.source.orEmpty().lowercase()
        return !src.contains("cron") && !src.contains("subagent") && !src.contains("tool")
    }

    suspend fun load(server: ServerProfile, names: List<String>, force: Boolean = false) = coroutineScope {
        if (serverId != server.id) { serverId = server.id; _entries.value = emptyMap() }
        val now = System.currentTimeMillis()
        val gate = Semaphore(3)
        val client = HermesClient(server)
        names.filter { force || now - (_entries.value[it]?.takeIf { e -> e.error == null }?.at ?: 0L) > 300_000L }.map { name ->
            async(Dispatchers.IO) {
                gate.withPermit {
                    val entry = try {
                        val list = client.profileSessionPage(name, 0, 40).sessions.filter(::visible).sortedByDescending { it.activityTime }.take(15)
                        Entry(sessions = list, at = System.currentTimeMillis())
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        DiagLog.w("bots", "ajan oturumları okunamadı: ${e.javaClass.simpleName}")
                        Entry(_entries.value[name]?.sessions, "Sohbet listesi okunamadı. Hermes kapalı ya da güncellenmiş olabilir.", System.currentTimeMillis())
                    }
                    if (serverId == server.id) _entries.update { it + (name to entry) }
                }
            }
        }.forEach { it.await() }
    }
}

internal fun HermesSession.botTimeMs(): Long = (activityTime * 1000).toLong()

internal fun agentCards(profiles: List<HermesProfile>, looks: Map<String, String>, entries: Map<String, AgentDirectory.Entry>): List<AgentCard> =
    profiles.filter { it.name.isNotBlank() }.map { p ->
        val look = looks[p.name].orEmpty().split('|')
        val e = entries[p.name]
        val last = e?.sessions?.firstOrNull()
        AgentCard(
            profile = p.name, title = HermesAgentNames.title(p.name, p.displayName), role = HermesAgentNames.role(p.name, p.description),
            palette = BotLooks.palette("ajan-${p.name}", look.getOrElse(0) { "" }.ifBlank { if (p.isDefault || p.name == "default") "ametist" else "" }),
            wing = BotLooks.wing("ajan-${p.name}", look.getOrElse(1) { "" }.ifBlank { if (p.isDefault || p.name == "default") "tuy" else "" }),
            technical = !HermesAgentNames.isKnown(p.name) && (isInternalProfileName(p.name) || p.name.startsWith("su-") || p.name == "omh-tui"),
            lastModel = last?.model.orEmpty(), lastPlace = BotPlaces.of(null, last?.model),
            lastTitle = last?.botTitle().orEmpty(), lastAt = last?.botTimeMs() ?: 0L, checked = e?.sessions != null,
        )
    }.sortedWith(compareByDescending<AgentCard> { it.lastAt }.thenBy { it.title })

/** Açık Hermes sohbetinin küresi: önce telefon botu, yoksa ajanın görünümü, o da yoksa çizilmez. */
@Composable
fun chatBotLook(storedSessionId: String?, agent: String?): Pair<String, String>? {
    val metas by PhoneBotStore.conversations.collectAsStateWithLifecycle()
    val bots by PhoneBotStore.bots.collectAsStateWithLifecycle()
    val looks by PhoneBotStore.agentLooks.collectAsStateWithLifecycle()
    return remember(storedSessionId, agent, metas, bots, looks) {
        val botId = storedSessionId?.takeIf { it.isNotBlank() }?.let { sid -> metas.firstOrNull { it.hermesSession == sid }?.botId }
        bots.firstOrNull { it.id == botId }?.look()
            ?: agent?.takeIf { it.isNotBlank() }?.let { a -> agentCards(listOf(HermesProfile(name = a)), looks, emptyMap()).firstOrNull()?.let { it.palette to it.wing } }
    }
}

/** Bot durumunu tek yerden toplar; açılış şeridi ile Botlar sekmesi aynı veriyi kullanır. */
@Composable
fun rememberBotHubState(
    server: ServerProfile?,
    localUrl: String,
    profiles: List<HermesProfile>,
    hermesOpen: Boolean,
    withAgents: Boolean,
): BotHubState {
    val context = LocalContext.current
    remember { PhoneBotStore.init(context); LocalBotEngine.attachPhone(com.hermes.mobile.data.AccessibilityPhone(context)); true }
    LaunchedEffect(server?.id, server?.activeUrl, server?.candidates, localUrl) {
        withContext(Dispatchers.IO) {
            LocalBotEngine.configure(server, localUrl)
            if (server != null) runCatching { PhoneBotStore.importCompanions(context, dashboardWorkspaceScope(server)) }
        }
        LocalBotEngine.refreshIfStale()
    }
    val bots by PhoneBotStore.bots.collectAsStateWithLifecycle()
    val metas by PhoneBotStore.conversations.collectAsStateWithLifecycle()
    val looks by PhoneBotStore.agentLooks.collectAsStateWithLifecycle()
    val live by LocalBotEngine.live.collectAsStateWithLifecycle()
    val errors by LocalBotEngine.errors.collectAsStateWithLifecycle()
    val node by LocalBotEngine.node.collectAsStateWithLifecycle()
    val entries by AgentDirectory.entries.collectAsStateWithLifecycle()
    val pools by com.hermes.mobile.data.bots.BotPoolStore.pools.collectAsStateWithLifecycle()
    val poolLive by LocalBotEngine.poolLiveStatus.collectAsStateWithLifecycle()
    val tasks by com.hermes.mobile.data.bots.BotTaskStore.tasks.collectAsStateWithLifecycle()
    val ceoBrain by com.hermes.mobile.data.bots.CeoBrainStore.brain.collectAsStateWithLifecycle()
    val brainNotes by com.hermes.mobile.data.bots.BotSecondBrain.notes.collectAsStateWithLifecycle()
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(metas, entries, pools, tasks) { now = System.currentTimeMillis() }
    val agents = remember(profiles, looks, entries, withAgents) { if (withAgents) agentCards(profiles, looks, entries) else emptyList() }
    return remember(bots, metas, live, errors, node, hermesOpen, agents, now, pools.size, poolLive.size, tasks.size, ceoBrain.evolutionCount, ceoBrain.botMetrics, brainNotes.size) {
        val runningPools = pools.count { it.status == com.hermes.mobile.data.bots.BotPool.STATUS_RUNNING || it.id in poolLive }
        val openTasks = tasks.count { it.status != com.hermes.mobile.data.bots.BotTask.STATUS_DONE }
        val brainItems = ceoBrain.principles.size + ceoBrain.lessons.size + ceoBrain.contacts.size
        BotHubState(
            bots = bots, metas = metas, live = live, failed = errors.keys, node = node, hermesOpen = hermesOpen, agents = agents, now = now,
            poolCount = pools.size, runningPoolCount = runningPools, openTaskCount = openTasks,
            ceoOpenLoopCount = ceoBrain.activeLoops.size, ceoBrainItems = brainItems, secondBrainCount = brainNotes.size, botMetrics = ceoBrain.botMetrics,
            agentsNote = if (agents.isNotEmpty()) null
            else if (hermesOpen) tr("Ajan listesi alınamadı ya da boş.", "Agent list is empty or unavailable.")
            else tr("Hermes'e bağlanınca ajanların burada görünür.", "Your agents appear here once connected to Hermes."),
        )
    }
}

/**
 * Botlar sekmesinin tamamı: ana sayfa, sohbet, bot sayfası, düzenleyici, kütüphane, ajanlar.
 * Hermes'e yalnız var olan çağrılarla bağlanır (profil listesi, oturum listesi, sohbet açma).
 */
@Composable
fun BotsHome(
    server: ServerProfile?,
    localUrl: String,
    profiles: List<HermesProfile>,
    hermesOpen: Boolean,
    providers: List<ModelProvider>,
    onLoadModels: () -> Unit,
    onRefreshHermes: () -> Unit,
    onLaunch: (BotLaunchRequest) -> Unit,
    onOpenSession: (profile: String?, id: String, title: String, model: String?) -> Unit,
    onHandOff: (String) -> Unit,
    /** Dışarıdan gelen hedef: "bot:<id>" ya da "hub". */
    request: String?,
    onRequestDone: () -> Unit,
    onInner: (Boolean) -> Unit,
    workshop: @Composable () -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val base = rememberBotHubState(server, localUrl, profiles, hermesOpen, withAgents = true)
    val library by produceState(emptyList<BotTemplate>() to emptyList<BotTemplateTeam>()) {
        value = withContext(Dispatchers.IO) {
            runCatching { context.assets.open("bots/studio-catalog.json").bufferedReader().use { BotLibrary.parse(it.readText()) } }
                .getOrElse { DiagLog.w("bots", "kütüphane okunamadı"); emptyList<BotTemplate>() to emptyList() }
        }
    }
    val state = remember(base, library) {
        val extraTemplates = com.hermes.mobile.data.bots.BotDirectoryCatalog.CURATED_TEMPLATES.size +
            com.hermes.mobile.data.bots.OpenBotImporter.GROK_AND_DOTS_TEMPLATES.size
        val extraTeams = com.hermes.mobile.data.bots.BotDirectoryCatalog.CURATED_TEAMS.size + 1
        base.copy(
            librarySize = library.first.size + extraTemplates,
            teamCount = library.second.size + extraTeams,
        )
    }
    val pools by com.hermes.mobile.data.bots.BotPoolStore.pools.collectAsStateWithLifecycle()
    val poolLive by LocalBotEngine.poolLiveStatus.collectAsStateWithLifecycle()
    val tasks by com.hermes.mobile.data.bots.BotTaskStore.tasks.collectAsStateWithLifecycle()
    var stack by rememberSaveable { mutableStateOf(arrayListOf<String>()) }
    // Yarım kalan metin (Hermes kapalıyken yazılan iş) kaybolmasın.
    var carried by rememberSaveable { mutableStateOf("") }
    val route = stack.lastOrNull().orEmpty()
    val ruleShelf by remember { RuleRuntime.store(context) }.shelf.collectAsStateWithLifecycle()
    fun go(to: String) { stack = ArrayList(stack + to) }
    fun back() { stack = ArrayList(stack.dropLast(1)) }
    fun replace(to: String) { stack = ArrayList(stack.dropLast(1) + to) }
    fun toast(t: String) = Toast.makeText(context, t, Toast.LENGTH_SHORT).show()

    LaunchedEffect(route.isEmpty()) { onInner(route.isNotEmpty()) }
    DisposableEffect(Unit) { onDispose { LocalBotEngine.visibleConversation = null; onInner(false) } }
    BackHandler(enabled = route.isNotEmpty()) { back() }
    LaunchedEffect(hermesOpen) { if (hermesOpen && profiles.isEmpty()) onRefreshHermes() }
    LaunchedEffect(server?.id, hermesOpen, profiles.size) {
        if (server != null && hermesOpen && profiles.isNotEmpty()) AgentDirectory.load(server, profiles.map { it.name }.filter { it.isNotBlank() })
    }

    fun open(bot: PhoneBot) {
        if (bot.usesHermes) { go("bot:${bot.id}"); return }
        val last = PhoneBotStore.latest(bot.id)
        go("talk:${bot.id}:${last?.id ?: PhoneBotStore.newId()}")
    }
    fun ask(bot: PhoneBot, text: String) {
        val t = text.trim()
        if (t.isEmpty()) return
        if (!bot.usesHermes && RuleDraft.looksLikeRule(t)) go("rulefor:${bot.id}::$t")
        else if (!bot.usesHermes) {
            // Ana sayfadan yazılan her iş kendi sohbetinde başlar; eski sohbetler bot sayfasında durur.
            val id = LocalBotEngine.send(bot, null, t)
            go("talk:${bot.id}:$id")
        } else if (!hermesOpen) {
            carried = t
            if (route != "bot:${bot.id}") go("bot:${bot.id}")
            toast(tr("Hermes'e bağlı değil. Yazdığın burada duruyor.", "Not connected to Hermes. Your text is kept here."))
        } else onLaunch(BotLaunchRequest(bot.id, bot.hermesProfile, bot.provider, bot.model, PhoneBotLogic2.hermesPrompt(bot, t), t))
    }
    fun openMeta(bot: PhoneBot, m: BotConversationMeta) {
        if (m.hermesSession.isNotBlank()) onOpenSession(bot.hermesProfile.ifBlank { null }, m.hermesSession, m.title, bot.model.ifBlank { null })
        else go("talk:${bot.id}:${m.id}")
    }

    LaunchedEffect(request) {
        val r = request ?: return@LaunchedEffect
        stack = arrayListOf()
        when {
            r.startsWith("bot:") -> PhoneBotStore.bot(r.removePrefix("bot:"))?.let(::open)
            r.startsWith("bottalk:") -> r.removePrefix("bottalk:").split(':', limit = 2).let { p -> if (PhoneBotStore.bot(p[0]) != null && p.getOrNull(1)?.let(PhoneBotStore::conversation) != null) go("talk:${p[0]}:${p[1]}") }
            r == "rules" -> go("rules:liste")
            r.startsWith("rules:") -> go(r)
        }
        onRequestDone()
    }

    val parts = route.split(':', limit = 3)
    when (parts[0]) {
        "talk" -> {
            val bot = state.bots.firstOrNull { it.id == parts.getOrNull(1) }
            val cid = parts.getOrNull(2).orEmpty()
            if (bot == null || cid.isBlank()) { LaunchedEffect(route) { back() }; return }
            val meta = state.metas.firstOrNull { it.id == cid }
            val conversation = remember(cid, meta?.updatedAt, meta?.count, state.live.containsKey(cid)) { PhoneBotStore.conversation(cid) }
            val errors by LocalBotEngine.errors.collectAsStateWithLifecycle()
            DisposableEffect(cid) {
                LocalBotEngine.visibleConversation = cid
                PhoneBotStore.markSeen(cid)
                onDispose { if (LocalBotEngine.visibleConversation == cid) LocalBotEngine.visibleConversation = null }
            }
            LaunchedEffect(cid) { LocalBotEngine.refreshIfStale(20_000L) }
            val phoneRun by com.hermes.mobile.data.bots.PhoneUseLive.run.collectAsStateWithLifecycle()
            BotTalkScreen(
                run = phoneRun?.takeIf { it.conversationId == cid && it.result == null }, loadRun = PhoneBotStore::run,
                bot = bot, conversationId = cid, live = state.live[cid],
                // Yanıt akarken eski yanıt gizlenir: yeniden yanıtlamada iki yanıt üst üste görünmez.
                messages = conversation?.messages.orEmpty().let { m -> if (state.live.containsKey(cid)) m.dropLastWhile { it.role != "user" } else m }, error = errors[cid]?.message, node = state.node,
                onBack = ::back, onProfile = { go("bot:${bot.id}") }, onNewChat = { replace("talk:${bot.id}:${PhoneBotStore.newId()}") },
                onSend = { if (RuleDraft.looksLikeRule(it)) go("rulefor:${bot.id}:$cid:$it") else LocalBotEngine.send(bot, cid, it) }, onStop = { LocalBotEngine.stop(cid) }, onRetry = { LocalBotEngine.retry(bot, cid) },
                onHandOff = { text -> if (hermesOpen) onHandOff(text) else toast(tr("Hermes'e bağlı değil.", "Not connected to Hermes.")) },
            )
        }
        "bot" -> {
            val bot = state.bots.firstOrNull { it.id == parts.getOrNull(1) }
            if (bot == null) { LaunchedEffect(route) { back() }; return }
            BotProfileScreen(
                bot = bot, orb = state.orb(bot), conversations = state.metas.filter { it.botId == bot.id }.sortedByDescending { it.updatedAt }, now = state.now, hermesOpen = hermesOpen,
                initialDraft = carried,
                onBack = { carried = ""; back() },
                onChat = {
                    val target = "talk:${bot.id}:${PhoneBotStore.latest(bot.id)?.id ?: PhoneBotStore.newId()}"
                    if (stack.getOrNull(stack.size - 2)?.startsWith("talk:${bot.id}:") == true) back() else go(target)
                },
                onAsk = { carried = ""; ask(bot, it) },
                onEdit = { go("edit:${bot.id}") }, onPin = { PhoneBotStore.setPinned(bot.id, !bot.pinned) }, onHomeShortcut = { pinToLauncher(context, bot) },
                onArchive = {
                    PhoneBotStore.setArchived(bot.id, !bot.archived)
                    toast(if (bot.archived) tr("${bot.name} geri geldi", "${bot.name} is back") else tr("${bot.name} arşivde, sohbetleri duruyor", "${bot.name} archived, chats kept"))
                    if (!bot.archived) stack = arrayListOf()
                },
                onOpenConversation = { openMeta(bot, it) },
                rules = ruleShelf.rules.filter { it.botId == bot.id }, onRule = { go("rules:" + if (it == null) "liste" else "kural:${it.id}") },
                onPhoneUse = { PhoneBotStore.saveBot(bot.copy(phoneUse = it)); if (!it) toast(tr("${bot.name} artık telefonu kullanamaz", "${bot.name} can no longer use the phone")) },
                onOpenPools = { go("pools") },
            )
        }
        "edit", "new" -> {
            val isNew = parts[0] == "new"
            val initial = remember(route) {
                if (isNew) { val id = parts.getOrNull(1).orEmpty().ifBlank { PhoneBotStore.newId() }; PhoneBot(id = id, name = "", createdAt = System.currentTimeMillis()) }
                else PhoneBotStore.bot(parts.getOrNull(1).orEmpty())
            }
            if (initial == null) { LaunchedEffect(route) { back() }; return }
            LaunchedEffect(Unit) { LocalBotEngine.refreshIfStale() }
            BotEditorScreen(initial, isNew, state.node, state.agents, providers, onLoadModels, onBack = ::back) { edited ->
                val saved = PhoneBotStore.saveBot(edited)
                if (isNew) replace(if (saved.usesHermes) "bot:${saved.id}" else "talk:${saved.id}:${PhoneBotStore.newId()}") else back()
            }
        }
        "lib" -> BotLibraryScreen(
            library.first, library.second, state.bots, onBack = ::back,
            onAdd = { t ->
                val curated = com.hermes.mobile.data.bots.BotDirectoryCatalog.CURATED_ENTRIES.firstOrNull { it.template.key == t.key }
                val botToSave = if (curated != null) {
                    com.hermes.mobile.data.bots.BotDirectoryCatalog.toPhoneBot(curated, PhoneBotStore.newId(), System.currentTimeMillis())
                } else {
                    val inferredSkills = com.hermes.mobile.data.bots.BotDirectoryCatalog.inferSkills(t.category, emptyList(), t.persona)
                    BotLibrary.toBot(t, PhoneBotStore.newId(), System.currentTimeMillis()).copy(skills = inferredSkills)
                }
                val b = PhoneBotStore.saveBot(botToSave)
                toast(tr("${b.name} eklendi", "${b.name} added"))
            },
            onAddTeam = { team ->
                val allTemplates = com.hermes.mobile.data.bots.BotDirectoryCatalog.CURATED_TEMPLATES +
                    com.hermes.mobile.data.bots.OpenBotImporter.GROK_AND_DOTS_TEMPLATES +
                    library.first
                val have = PhoneBotStore.bots.value.map { it.source }.toSet()
                val fresh = BotLibrary.members(team, allTemplates).filter { "sablon:${it.key}" !in have }
                fresh.forEach { tmpl ->
                    val curated = com.hermes.mobile.data.bots.BotDirectoryCatalog.CURATED_ENTRIES.firstOrNull { it.template.key == tmpl.key }
                    val botToSave = if (curated != null) {
                        com.hermes.mobile.data.bots.BotDirectoryCatalog.toPhoneBot(curated, PhoneBotStore.newId(), System.currentTimeMillis())
                    } else {
                        BotLibrary.toBot(tmpl, PhoneBotStore.newId(), System.currentTimeMillis())
                    }
                    PhoneBotStore.saveBot(botToSave)
                }
                toast(tr("${fresh.size} bot eklendi", "${fresh.size} bots added"))
            },
            onOpen = { if (it.archived) go("bot:${it.id}") else open(it) },
            onImported = { botCount, memCount ->
                toast(tr("$botCount bot ($memCount hafıza) içe aktarıldı ✓", "$botCount bots ($memCount memories) imported ✓"))
            },
            onOpenPools = { presetId -> go(if (presetId.isBlank()) "pools" else "pools:$presetId") },
        )
        "pools" -> {
            val presetHint = parts.getOrNull(1).orEmpty()
            BotPoolsListScreen(
                pools = pools,
                liveStatus = poolLive,
                bots = state.bots,
                now = state.now,
                initialPresetId = presetHint,
                onBack = ::back,
                onCreatePresetPool = { presetId, goal ->
                    val created = LocalBotEngine.createAndRunPresetPool(presetId, goal)
                    go("pool:${created.id}")
                },
                onOpenPool = { go("pool:${it.id}") },
                onAskMaster = {
                    val master = state.bots.firstOrNull { it.isMaster && !it.archived }
                        ?: PhoneBotStore.bot(com.hermes.mobile.data.bots.BuiltinBots.MASTER_ID)
                    if (master != null) open(master)
                },
            )
        }
        "ceo" -> CeoDashboardScreen(
            bots = state.bots,
            now = state.now,
            onBack = ::back,
            onOpenCeoChat = {
                val ceo = state.bots.firstOrNull { it.isMaster && !it.archived }
                    ?: PhoneBotStore.bot(com.hermes.mobile.data.bots.BuiltinBots.MASTER_ID)
                if (ceo != null) open(ceo)
            },
            onAskCeo = { prompt ->
                val ceo = state.bots.firstOrNull { it.isMaster && !it.archived }
                    ?: PhoneBotStore.bot(com.hermes.mobile.data.bots.BuiltinBots.MASTER_ID)
                if (ceo != null) {
                    val cid = LocalBotEngine.send(ceo, null, prompt)
                    go("talk:${ceo.id}:$cid")
                }
            },
            onOpenBot = { open(it) },
            onOpenSecondBrain = { go("brain") },
        )
        "brain" -> SecondBrainScreen(
            now = state.now,
            onBack = ::back,
            onAskCeo = { prompt ->
                val ceo = state.bots.firstOrNull { it.isMaster && !it.archived }
                    ?: PhoneBotStore.bot(com.hermes.mobile.data.bots.BuiltinBots.MASTER_ID)
                if (ceo != null) {
                    if (prompt.trimEnd().endsWith(":")) {
                        go("talk:${ceo.id}:${PhoneBotStore.newId()}")
                    } else {
                        val cid = LocalBotEngine.send(ceo, null, prompt)
                        go("talk:${ceo.id}:$cid")
                    }
                }
            },
        )
        "tasks" -> BotTaskBoardScreen(
            tasks = tasks,
            bots = state.bots,
            now = state.now,
            onBack = ::back,
            onRunTask = { task ->
                val target = PhoneBotStore.bot(task.botId)?.takeIf { !it.archived && !it.usesHermes }
                    ?: PhoneBotStore.bot(com.hermes.mobile.data.bots.BuiltinBots.MASTER_ID)
                    ?: state.bots.firstOrNull { !it.archived && !it.usesHermes }
                if (target == null) {
                    toast(tr("Çalıştırılacak uygun yerel bot yok.", "No local bot available."))
                } else {
                    val prompt = buildString {
                        append("[Görev Panosu · ${task.id}] ${task.title}")
                        if (task.details.isNotBlank()) append("\n\nAyrıntı: ").append(task.details)
                        if (task.dueText.isNotBlank()) append("\nHedef Zaman: ").append(task.dueText)
                        append("\n\nBu görevi yürüt; bitirdiğinde `task_manage(action=\"done\", task_id=\"${task.id}\")` ile panoda tamamlandı işaretle.")
                    }
                    val cid = LocalBotEngine.send(target, null, prompt)
                    com.hermes.mobile.data.bots.BotTaskStore.updateTask(
                        id = task.id,
                        status = com.hermes.mobile.data.bots.BotTask.STATUS_DOING,
                        botId = target.id,
                        botName = target.name,
                        conversationId = cid,
                    )
                    go("talk:${target.id}:$cid")
                }
            },
        )
        "pool" -> {
            val poolId = parts.getOrNull(1).orEmpty()
            val pool = pools.firstOrNull { it.id == poolId }
            if (pool == null) { LaunchedEffect(route) { back() }; return }
            BotPoolDetailScreen(
                pool = pool,
                liveLine = poolLive[pool.id],
                bots = state.bots,
                now = state.now,
                onBack = ::back,
                onRevise = { instruction, slotKey ->
                    LocalBotEngine.runPoolFromUi(pool.id, reviseInstruction = instruction, onlySlotKey = slotKey)
                },
                onRerunAll = { LocalBotEngine.runPoolFromUi(pool.id) },
                onStop = { LocalBotEngine.stopPool(pool.id) },
                onOpenBot = { bid -> PhoneBotStore.bot(bid)?.let(::open) },
                onDelete = {
                    LocalBotEngine.stopPool(pool.id)
                    com.hermes.mobile.data.bots.BotPoolStore.deletePool(pool.id)
                    back()
                },
            )
        }
        "agent" -> {
            val agent = state.agents.firstOrNull { it.profile == parts.getOrNull(1) }
            if (agent == null) { LaunchedEffect(route) { back() }; return }
            val entries by AgentDirectory.entries.collectAsStateWithLifecycle()
            val e = entries[agent.profile]
            fun reload(force: Boolean) { if (server != null && hermesOpen) scope.launch { AgentDirectory.load(server, listOf(agent.profile), force) } }
            LaunchedEffect(agent.profile, hermesOpen) { reload(false) }
            AgentPageScreen(
                agent, hermesOpen, e?.sessions, if (e?.sessions.isNullOrEmpty()) e?.error ?: (if (!hermesOpen && e == null) tr("Hermes'e bağlı değil.", "Not connected to Hermes.") else null) else null,
                state.now, onBack = ::back,
                onAsk = { onLaunch(BotLaunchRequest("", agent.profile, "", "", it, it)) },
                onOpenSession = { s -> onOpenSession(agent.profile, s.id, s.botTitle(), s.model) },
                onLook = { p, w -> PhoneBotStore.setAgentLook(agent.profile, p, w) }, onRetry = { reload(true) },
            )
        }
        "rules" -> androidx.compose.runtime.key(route) {
            RulesHome(
                route.removePrefix("rules:"), state.bots, onExit = ::back,
                onAskScreen = PhoneBotStore.bot("cimbiz")?.takeIf { !it.usesHermes }?.let { b -> { text: String ->
                    // Ekran metni başkasının sözü olabilir: bu yanıtta telefonu kullanma yetkisi verilmez.
                    replace("talk:${b.id}:" + LocalBotEngine.send(b.copy(phoneUse = false), null, tr("Ekrandan aldığım metni kısaca özetle; tarih, tutar, numara ve adları ayrı satırda yaz.", "Summarize the text I took from the screen; list dates, amounts, numbers and names.") + "\n\n" + text, RuleRuntime.RULE_MARK))
                } },
                onJustChat = if (!hermesOpen) null else { t -> com.hermes.mobile.data.PhoneCommandGate.sendAsPlain(t); back(); onHandOff(t) },
            )
        }
        "rulefor" -> androidx.compose.runtime.key(route) {
            // Botla konuşurken kurulan kural: "kural değil" denirse söz o sohbete gider.
            val (bid, cid, text) = route.removePrefix("rulefor:").split(':', limit = 3).let { Triple(it[0], it.getOrElse(1) { "" }, it.getOrElse(2) { "" }) }
            RulesHome("yeni:$text", state.bots, onExit = ::back, onJustChat = { t ->
                val b = PhoneBotStore.bot(bid)
                if (b == null) back() else { val id = LocalBotEngine.send(b, cid.ifBlank { null }, t); if (cid.isBlank()) replace("talk:$bid:$id") else back() }
            })
        }
        "archive" -> ArchiveList(state, ::back) { go("bot:${it.id}") }
        "workshop" -> Column(Modifier.fillMaxSize().background(HermesColors.Background)) {
            BotTopBar(tr("Eski bot atölyesi (Mac)", "Old bot workshop (Mac)"), ::back)
            workshop()
        }
        else -> BotHubScreen(
            state, onOpen = ::open, onAsk = ::ask, onProfile = { go("bot:${it.id}") }, onNew = { go("new:${PhoneBotStore.newId()}") }, onLibrary = { go("lib") },
            onAgent = { go("agent:${it.profile}") }, onRefreshNode = { LocalBotEngine.refresh() }, onArchive = { go("archive") }, onWorkshop = { go("workshop") }, onRules = { go("rules:liste") }, onScreenText = { go("rules:ekran") },
            onPools = { go("pools") }, onTasks = { go("tasks") }, onCeoBrain = { go("ceo") }, onSecondBrain = { go("brain") },
        )
    }
}

@Composable
private fun ArchiveList(state: BotHubState, onBack: () -> Unit, onOpen: (PhoneBot) -> Unit) {
    val list = state.bots.filter { it.archived }
    LazyColumn(Modifier.fillMaxSize().background(HermesColors.Background), contentPadding = PaddingValues(bottom = 24.dp)) {
        item(key = "ust") { BotTopBar(tr("Arşiv", "Archive"), onBack) }
        if (list.isEmpty()) item(key = "bos") { Text(tr("Arşiv boş.", "Archive is empty."), color = HermesColors.TextMuted, modifier = Modifier.padding(20.dp)) }
        items(list, key = { it.id }) { b ->
            val (pal, wing) = b.look()
            Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                BotOrb(pal, wing, Modifier.size(56.dp), OrbState.Asleep, calm = true)
                Text(b.name, color = HermesColors.TextPrimary, style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f).padding(start = 8.dp))
                PillButton(tr("Aç", "Open")) { onOpen(b) }
                PillButton(tr("Geri getir", "Restore"), Modifier.padding(start = 8.dp)) { PhoneBotStore.setArchived(b.id, false) }
            }
        }
    }
}

/** Telefonun kendi ana ekranına bot simgesi: Android onay penceresini gösterir. */
private fun pinToLauncher(context: Context, bot: PhoneBot) {
    val (pal, wing) = bot.look()
    val ok = runCatching {
        if (!ShortcutManagerCompat.isRequestPinShortcutSupported(context)) return@runCatching false
        val intent = Intent(context, MainActivity::class.java).setAction(Intent.ACTION_VIEW).putExtra("hermes_action", "bot:${bot.id}")
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        val info = ShortcutInfoCompat.Builder(context, "bot-${bot.id}").setShortLabel(bot.name.take(12)).setLongLabel(bot.name)
            .setIcon(IconCompat.createWithAdaptiveBitmap(botOrbBitmap(pal, wing))).setIntent(intent).build()
        ShortcutManagerCompat.requestPinShortcut(context, info, null)
    }.getOrDefault(false)
    if (!ok) Toast.makeText(context, tr("Bu ana ekran kısayol eklemeyi desteklemiyor.", "This launcher can't pin shortcuts."), Toast.LENGTH_LONG).show()
}
