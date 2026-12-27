package com.hermes.mobile.ui.bots

import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.AddToHomeScreen
import androidx.compose.material.icons.filled.Archive
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.PushPin
import androidx.compose.material.icons.filled.Unarchive
import androidx.compose.material.icons.outlined.PushPin
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import kotlinx.coroutines.launch
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.hermes.mobile.data.HermesSession
import com.hermes.mobile.data.ModelProvider
import com.hermes.mobile.data.bots.BotConversationMeta
import com.hermes.mobile.data.bots.BotEngineKind
import com.hermes.mobile.data.bots.BotLooks
import com.hermes.mobile.data.bots.BotPlace
import com.hermes.mobile.data.bots.BotPlaces
import com.hermes.mobile.data.bots.LocalNode
import com.hermes.mobile.data.bots.PhoneBot
import com.hermes.mobile.data.bots.PhoneBotLogic2
import com.hermes.mobile.ui.S
import com.hermes.mobile.ui.theme.HermesColors

/** Botun kendi sayfası: ne yapar, nerede çalışır, neler konuşuldu. */
@Composable
fun BotProfileScreen(
    bot: PhoneBot,
    orb: OrbState,
    conversations: List<BotConversationMeta>,
    now: Long,
    hermesOpen: Boolean,
    initialDraft: String,
    onBack: () -> Unit,
    onChat: () -> Unit,
    onAsk: (String) -> Unit,
    onEdit: () -> Unit,
    onPin: () -> Unit,
    onHomeShortcut: () -> Unit,
    onArchive: () -> Unit,
    onOpenConversation: (BotConversationMeta) -> Unit,
    onPhoneUse: (Boolean) -> Unit = {},
    rules: List<com.hermes.mobile.data.bots.rules.BotRule> = emptyList(),
    onRule: (com.hermes.mobile.data.bots.rules.BotRule?) -> Unit = {},
    onOpenPools: () -> Unit = {},
) {
    val (pal, wing) = bot.look()
    val glow = OrbPalettes.of(pal).glow
    var draft by rememberSaveable(bot.id) { mutableStateOf(initialDraft) }
    LazyColumn(Modifier.fillMaxSize().background(HermesColors.Background).botAura(glow).imePadding(), contentPadding = PaddingValues(bottom = 28.dp)) {
        item(key = "ust") { BotTopBar("", onBack) }
        item(key = "kimlik") {
            PageHead(bot.name, bot.role, pal, wing, orb) { BotKindChips(bot) }
            if (bot.usesHermes) {
                BotComposer(
                    draft, { draft = it }, S.t2("${BotUiLogic.toName(bot.name)} yeni iş yaz", "New task for ${bot.name}"), glow, enabled = hermesOpen,
                    onSend = { val t = draft; draft = ""; onAsk(t) }, modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 16.dp),
                )
                if (!hermesOpen) HermesOffline()
            } else Row(
                Modifier.fillMaxWidth().padding(top = 18.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp, Alignment.CenterHorizontally),
            ) {
                PillButton(if (conversations.isEmpty()) S.t2("Konuşmaya başla", "Start talking") else S.t2("Sohbete dön", "Back to chat"), tint = glow, filled = true, onClick = onChat)
                if (bot.mayOrchestrate) {
                    PillButton(S.t2("🏛️ Ortak Havuzlar", "🏛️ Shared Pools"), tint = glow, onClick = onOpenPools)
                }
            }
            Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 14.dp), horizontalArrangement = Arrangement.SpaceEvenly) {
                IconAction(Icons.Default.Edit, S.t2("Düzenle", "Edit"), onEdit)
                IconAction(if (bot.pinned) Icons.Default.PushPin else Icons.Outlined.PushPin, if (bot.pinned) S.t2("Öne çıkmasın", "Unpin") else S.t2("Öne çıkar", "Pin"), onPin)
                IconAction(Icons.AutoMirrored.Filled.AddToHomeScreen, S.t2("Ana ekrana ekle", "Add to home"), onHomeShortcut)
                IconAction(if (bot.archived) Icons.Default.Unarchive else Icons.Default.Archive, if (bot.archived) S.t2("Geri getir", "Restore") else S.t2("Arşivle", "Archive"), onArchive)
            }
        }
        item(key = "nasil") {
            InfoCard(S.t2("Nasıl çalışır", "How it works")) {
                if (!bot.usesHermes) {
                    InfoLine(S.t2("Motor", "Engine"), S.t2("Bağımsız Open Bot · Evdeki yerel model (Hermes oturumlarına karışmaz).", "Standalone Open Bot · Local home model (independent of Hermes sessions)."))
                    val caps = buildList {
                        if (bot.mayOrchestrate) add(S.t2("Master Orkestratör (bot üretme, botdirectory.ai, yetkilendirme ve ortak havuz yönetimi)", "Master Orchestrator (create bots, botdirectory.ai, permissions & shared pools)"))
                        if (bot.mayUseNet) add(S.t2("İnternet arama, X/Twitter ve sayfa okuma", "Web search, X/Twitter and URL reading"))
                        if (bot.mayUseBrowser) add(S.t2("Gömülü canlı tarayıcı (JS & DOM)", "Embedded live browser (JS & DOM)"))
                        if (bot.mayDeepDive) add(S.t2("Derin Dalış (çok adımlı kaynak doğrulama)", "Deep Dive (multi-step verification)"))
                        if (bot.mayUsePhone) add(S.t2("Mobil kullanım (onay kapılı telefon kontrolü)", "Mobile use (phone control with approval gate)"))
                        if (bot.mayUseComputer) add(S.t2("Bilgisayar kullanımı (Win11/Mac köprüsü)", "Computer use (Win11/Mac bridge)"))
                    }
                    InfoLine(
                        S.t2("Yetenekler", "Capabilities"),
                        if (caps.isEmpty()) S.t2("Yalnız sohbet.", "Chat only.") else caps.joinToString(" · "),
                    )
                } else {
                    InfoLine(S.t2("Yanıt", "Replies"), if (bot.model.isBlank()) S.t2("Hermes'in o anki varsayılan modeli.", "Hermes' current default model.") else BotPlaces.shortModel(bot.model) + if (BotPlaces.of(bot.provider, bot.model) == BotPlace.Local) S.t2(", yerel.", ", local.") else S.t2(", bulut.", ", cloud."))
                    InfoLine(S.t2("Yapabildiği", "Can do"), S.t2("Hermes'in dosya ve komut araçlarını kullanır. İzinleri Hermes'in ayarı belirler, telefondan daraltılamaz.", "Uses Hermes file and command tools. Hermes settings decide permissions; the phone can't narrow them."))
                }
                InfoLine(S.t2("Kayıt", "Stored"), if (bot.usesHermes) S.t2("Kimliği telefonda, sohbetleri Hermes'te.", "Identity on the phone, chats in Hermes.") else S.t2("Kimliği ve sohbetleri yalnız bu telefonda.", "Identity and chats only on this phone."))
            }
        }
        if (bot.phoneUse && !bot.usesHermes) item(key = "telefon") {
            PhoneUseSwitch(true, glow, true) { onPhoneUse(it) }
            PhoneMissingCard(rememberPhoneMissing(true), Modifier.padding(horizontal = 16.dp, vertical = 5.dp))
        }
        if (!bot.usesHermes) item(key = "hafiza-raporlar") {
            BotMemoryAndBriefsCard(bot.id, glow)
        }
        if (rules.isNotEmpty()) {
            item(key = "kural-baslik") { SectionTitle(S.t2("Kuralları", "Rules")) }
            items(rules, key = { "kural-${it.id}" }) { r ->
                Row(Modifier.fillMaxWidth().clickable { onRule(r) }.heightIn(min = 56.dp).padding(horizontal = 20.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(r.name, color = HermesColors.TextPrimary, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f).padding(end = 10.dp))
                    SmallChip(com.hermes.mobile.data.bots.rules.RuleWords.stateText(r), if (r.runs) HermesColors.Online else HermesColors.TextMuted)
                }
            }
        }
        if (bot.persona.isNotBlank()) item(key = "talimat") { PersonaCard(bot.persona) }
        if (conversations.isNotEmpty()) {
            item(key = "gecmis-baslik") { SectionTitle(S.t2("Sohbetler", "Chats")) }
            items(conversations, key = { "sohbet-${it.id}" }) { c ->
                Row(
                    Modifier.fillMaxWidth().clickable { onOpenConversation(c) }.heightIn(min = 60.dp).padding(horizontal = 20.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(c.title.ifBlank { S.t2("Sohbet", "Chat") }, color = HermesColors.TextPrimary, style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        if (c.snippet.isNotBlank() && c.snippet != c.title) Text(c.snippet, color = HermesColors.TextMuted, style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    Text(BotUiLogic.shortTime(c.updatedAt, now), color = HermesColors.TextFaint, style = MaterialTheme.typography.labelSmall, modifier = Modifier.padding(start = 10.dp))
                }
            }
        }
    }
}

/** Hermes ajanının sayfası. Hermes'e yazma yapmaz; yalnız oturumları okur ve sohbet açar. */
@Composable
fun AgentPageScreen(
    agent: AgentCard,
    hermesOpen: Boolean,
    sessions: List<HermesSession>?,
    sessionsError: String?,
    now: Long,
    onBack: () -> Unit,
    onAsk: (String) -> Unit,
    onOpenSession: (HermesSession) -> Unit,
    onLook: (String, String) -> Unit,
    onRetry: () -> Unit,
) {
    val glow = OrbPalettes.of(agent.palette).glow
    var draft by rememberSaveable(agent.profile) { mutableStateOf("") }
    var looks by rememberSaveable(agent.profile) { mutableStateOf(false) }
    LazyColumn(Modifier.fillMaxSize().background(HermesColors.Background).botAura(glow).imePadding(), contentPadding = PaddingValues(bottom = 28.dp)) {
        item(key = "ust") {
            BotTopBar("", onBack) {
                PillButton(if (looks) S.t2("Tamam", "Done") else S.t2("Görünüm", "Look")) { looks = !looks }
            }
        }
        item(key = "kimlik") {
            PageHead(agent.title, agent.role, agent.palette, agent.wing, if (hermesOpen) OrbState.Idle else OrbState.Asleep) {
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    SmallChip(S.t2("Hermes araçlı", "Hermes tools"), HermesColors.Midground)
                    PlaceChip(agent.lastPlace, agent.lastModel)
                }
            }
        }
        if (looks) item(key = "gorunum") {
            LookPicker(agent.palette, agent.wing, onPalette = { onLook(it, agent.wing) }, onWing = { onLook(agent.palette, it) })
        }
        item(key = "yaz") {
            BotComposer(
                draft, { draft = it }, S.t2("Yeni iş yaz", "Write a new task"), glow, enabled = hermesOpen,
                onSend = { val t = draft; draft = ""; onAsk(t) }, modifier = Modifier.padding(horizontal = 16.dp, vertical = 14.dp),
            )
            if (!hermesOpen) HermesOffline()
        }
        item(key = "nasil") {
            InfoCard(S.t2("Bilmen gereken", "Good to know")) {
                InfoLine(S.t2("Araçlar", "Tools"), S.t2("Mac'te dosya açabilir ve komut çalıştırabilir. İzinleri Hermes belirler.", "Can open files and run commands on the Mac. Hermes decides permissions."))
                InfoLine(
                    S.t2("Model", "Model"),
                    when (agent.lastPlace) {
                        BotPlace.Cloud -> S.t2("Son konuşma bulutta yanıtlandı. Yerel model yanıt vermezse Hermes kendi sırasıyla buluta geçebilir.", "The last chat was answered in the cloud. If the local model fails, Hermes may switch to the cloud.")
                        else -> S.t2("Yerel model yanıt vermezse Hermes kendi sırasıyla buluta geçebilir.", "If the local model fails, Hermes may switch to the cloud.")
                    },
                )
            }
        }
        item(key = "son-baslik") { SectionTitle(S.t2("Son sohbetler", "Recent chats")) }
        when {
            sessionsError != null -> item(key = "hata") {
                Row(Modifier.fillMaxWidth().padding(horizontal = 20.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(sessionsError, color = HermesColors.TextMuted, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f).padding(end = 10.dp))
                    PillButton(S.t2("Yenile", "Retry"), onClick = onRetry)
                }
            }
            sessions == null -> item(key = "bekle") { Text(S.t2("Yükleniyor…", "Loading…"), color = HermesColors.TextMuted, modifier = Modifier.padding(horizontal = 20.dp, vertical = 8.dp)) }
            sessions.isEmpty() -> item(key = "bos") { Text(S.t2("Bu ajanla henüz konuşulmadı.", "No chats with this agent yet."), color = HermesColors.TextMuted, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(horizontal = 20.dp, vertical = 8.dp)) }
            else -> items(sessions, key = { "s-${it.id}" }) { s ->
                Row(
                    Modifier.fillMaxWidth().clickable { onOpenSession(s) }.heightIn(min = 60.dp).padding(horizontal = 20.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(s.botTitle(), color = HermesColors.TextPrimary, style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        s.model?.takeIf { it.isNotBlank() }?.let { PlaceChip(BotPlaces.of(null, it), it) }
                    }
                    Text(BotUiLogic.shortTime(s.botTimeMs(), now), color = HermesColors.TextFaint, style = MaterialTheme.typography.labelSmall, modifier = Modifier.padding(start = 10.dp))
                }
            }
        }
    }
}

/** Bot kur / düzenle: üstte canlı önizleme, altta kısa form. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun BotEditorScreen(
    initial: PhoneBot,
    isNew: Boolean,
    node: LocalNode,
    agents: List<AgentCard>,
    providers: List<ModelProvider>,
    onLoadModels: () -> Unit,
    onBack: () -> Unit,
    onSave: (PhoneBot) -> Unit,
) {
    var name by rememberSaveable(initial.id) { mutableStateOf(initial.name) }
    var role by rememberSaveable(initial.id) { mutableStateOf(initial.role) }
    var persona by rememberSaveable(initial.id) { mutableStateOf(initial.persona) }
    val start = initial.look()
    var palette by rememberSaveable(initial.id) { mutableStateOf(start.first) }
    var wing by rememberSaveable(initial.id) { mutableStateOf(start.second) }
    var engine by rememberSaveable(initial.id) { mutableStateOf(initial.engine) }
    var openProvider by rememberSaveable(initial.id) { mutableStateOf(initial.openProvider.ifBlank { com.hermes.mobile.data.bots.OpenBotProviders.SPARK }) }
    var localModel by rememberSaveable(initial.id) { mutableStateOf(initial.localModel) }
    var agent by rememberSaveable(initial.id) { mutableStateOf(initial.hermesProfile) }
    var provider by rememberSaveable(initial.id) { mutableStateOf(initial.provider) }
    var model by rememberSaveable(initial.id) { mutableStateOf(initial.model) }
    var problem by rememberSaveable(initial.id) { mutableStateOf<String?>(null) }
    var pickModel by rememberSaveable(initial.id) { mutableStateOf(false) }
    var phoneUse by rememberSaveable(initial.id) { mutableStateOf(initial.phoneUse) }
    var netAccess by rememberSaveable(initial.id) { mutableStateOf(initial.netAccess) }
    var browserUse by rememberSaveable(initial.id) { mutableStateOf(initial.browserUse) }
    var deepDive by rememberSaveable(initial.id) { mutableStateOf(initial.deepDive) }
    var computerUse by rememberSaveable(initial.id) { mutableStateOf(initial.computerUse) }
    var isMaster by rememberSaveable(initial.id) { mutableStateOf(initial.isMaster) }
    var permissionMode by rememberSaveable(initial.id) { mutableStateOf(com.hermes.mobile.data.bots.OpenBotPolicy.normalizeMode(initial.permissionMode)) }
    var skills by rememberSaveable(initial.id) { mutableStateOf(initial.skills) }
    val ctx = androidx.compose.ui.platform.LocalContext.current
    var computerUrl by remember(initial.id) { mutableStateOf(com.hermes.mobile.data.bots.OpenBotComputerClient.loadEndpoint(ctx)) }
    val savedCustomUrl = remember(initial.id) { com.hermes.mobile.data.bots.OpenBotProviders.loadCustomBaseUrl(ctx) }
    var customBaseUrl by remember(initial.id) { mutableStateOf(savedCustomUrl) }
    var providerApiKey by remember(initial.id, openProvider) {
        val changed = openProvider == com.hermes.mobile.data.bots.OpenBotProviders.CUSTOM &&
            customBaseUrl.trim().trimEnd('/') != savedCustomUrl.trim().trimEnd('/')
        mutableStateOf(if (changed) "" else com.hermes.mobile.data.bots.OpenBotProviders.loadApiKey(ctx, openProvider))
    }
    val scope = rememberCoroutineScope()
    var probingProvider by remember(initial.id, openProvider) { mutableStateOf(false) }
    var probeMessage by remember(initial.id, openProvider) { mutableStateOf<String?>(null) }
    var probeOk by remember(initial.id, openProvider) { mutableStateOf(false) }
    var liveProviderModels by remember(initial.id, openProvider) { mutableStateOf<List<String>>(emptyList()) }
    val glow by animateColorAsState(OrbPalettes.of(palette).glow, label = "duzen-aura")
    val hermes = engine == BotEngineKind.HERMES

    fun save() {
        problem = PhoneBotLogic2.validate(name, persona)
        if (problem != null) return
        if (computerUse && !hermes && computerUrl.isNotBlank() &&
            com.hermes.mobile.data.bots.OpenBotComputerClient.normalizeEndpoint(computerUrl) !=
            com.hermes.mobile.data.bots.OpenBotComputerClient.loadEndpoint(ctx)
        ) {
            com.hermes.mobile.data.bots.OpenBotComputerClient.saveConfig(ctx, computerUrl)
        }
        if (!hermes && openProvider != com.hermes.mobile.data.bots.OpenBotProviders.SPARK) {
            com.hermes.mobile.data.bots.OpenBotProviders.saveApiKey(ctx, openProvider, providerApiKey)
            if (openProvider == com.hermes.mobile.data.bots.OpenBotProviders.CUSTOM) {
                com.hermes.mobile.data.bots.OpenBotProviders.saveCustomBaseUrl(ctx, customBaseUrl)
            }
        }
        onSave(
            initial.copy(
                name = name, role = role, persona = persona, palette = palette, wing = wing, engine = engine,
                openProvider = if (hermes) com.hermes.mobile.data.bots.OpenBotProviders.SPARK else openProvider,
                localModel = if (hermes) "" else localModel, hermesProfile = if (hermes) agent else "",
                provider = if (hermes) provider else "", model = if (hermes) model else "",
                phoneUse = phoneUse && !hermes,
                netAccess = netAccess && !hermes,
                browserUse = browserUse && !hermes,
                deepDive = deepDive && !hermes,
                computerUse = computerUse && !hermes,
                isMaster = isMaster && !hermes,
                permissionMode = if (hermes) com.hermes.mobile.data.bots.OpenBotPolicy.MODE_WORKSPACE else permissionMode,
                skills = if (hermes) emptyList() else skills,
            ),
        )
    }

    Column(Modifier.fillMaxSize().background(HermesColors.Background).botAura(glow, 360.dp).imePadding()) {
        BotTopBar(if (isNew) S.t2("Yeni bot", "New bot") else S.t2("Botu düzenle", "Edit bot"), onBack) {
            PillButton(S.t2("Kaydet", "Save"), Modifier.padding(end = 8.dp), tint = glow, filled = true) { save() }
        }
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(bottom = 28.dp)) {
            Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
                BotOrb(palette, wing, Modifier.size(170.dp), if (problem != null) OrbState.Error else OrbState.Idle)
                Text(name.ifBlank { S.t2("Adını sen koy", "Give it a name") }, color = if (name.isBlank()) HermesColors.TextFaint else HermesColors.TextPrimary, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(horizontal = 24.dp))
            }
            problem?.let { Text(it, color = HermesColors.Danger, style = MaterialTheme.typography.bodyMedium, textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth().padding(top = 6.dp)) }
            LookPicker(palette, wing, { palette = it }, { wing = it })
            Field(S.t2("Ad", "Name"), name, { name = it.take(PhoneBotLogic2.MAX_NAME); problem = null }, glow)
            Field(S.t2("Kısa işi", "Short job"), role, { role = it.take(80) }, glow, S.t2("Örnek: Toplantı notunu toparlar", "Example: Tidies meeting notes"))
            Field(S.t2("Nasıl davransın?", "How should it behave?"), persona, { persona = it.take(PhoneBotLogic2.MAX_PERSONA); problem = null }, glow, S.t2("Ne yapacağını, nasıl yazacağını ve neden kaçınacağını anlat.", "Describe what it does, how it writes and what to avoid."), minLines = 4)

            SectionTitle(S.t2("Çalışma biçimi", "Engine"))
            Choice(!hermes, S.t2("Open Bot (Bağımsız)", "Open Bot (Standalone)"), S.t2("Kendi yerel modeli ve açık araçlarıyla çalışır (Net, Tarayıcı, Derin Dalış, Mobil & Bilgisayar). Hermes oturumlarına karışmaz.", "Runs independently on your local model with Net, Browser, Deep Dive, Mobile & Computer tools."), glow) { engine = BotEngineKind.LOCAL }
            Choice(hermes, S.t2("Hermes araçlarıyla", "With Hermes tools"), S.t2("Mac'teki Hermes çalıştırır. Dosya ve komut kullanabilir; izinleri Hermes belirler.", "Runs in Hermes on the Mac. Can use files and commands; Hermes decides permissions."), glow) { engine = BotEngineKind.HERMES }

            SectionTitle(S.t2("Open Bot Yetenekleri", "Open Bot Capabilities"), S.t2("Her botun kendi yetkilerini ayrı ayrı açıp kapatabilirsin.", "Toggle each capability per bot."))
            CapabilitySwitch(S.t2("👑 CEO Yetkisi (İcra & Filo Yönetimi)", "👑 CEO Authority (Executive & Fleet)"), S.t2("SMS/Mail/UYAP tarar, Yaşayan Beyinle öğrenir, gereksiz botları kaldırır, zayıfları geliştirir, botdirectory.ai'den yeni bot kurar ve Ortak Havuz ekipleri yönetir.", "Scans SMS/Mail/UYAP, learns in Living Brain, retires/evolves bots, imports from botdirectory.ai, and orchestrates Shared Pools."), isMaster && !hermes, glow, enabled = !hermes) { isMaster = it }
            CapabilitySwitch(S.t2("İnternet & X desteği", "Web & X access"), S.t2("Canlı web araması, X gönderisi, RSS, GitHub/HuggingFace ve bağlı X Akışı okur.", "Live web search, X posts, RSS, GitHub/HuggingFace and synced X Feed."), netAccess && !hermes, glow, enabled = !hermes) { netAccess = it }
            CapabilitySwitch(S.t2("Canlı Tarayıcı (Browser)", "Live Browser"), S.t2("JS ile yüklenen dinamik sayfaları gömülü tarayıcıda açar, tıklar ve okur.", "Opens JS/SPA pages in the embedded browser, clicks elements and extracts links."), browserUse && !hermes, glow, enabled = !hermes) { browserUse = it }
            CapabilitySwitch(S.t2("Derin Dalış (Deep Dive)", "Deep Dive Research"), S.t2("Çok adımlı araştırma yapar, birincil kaynakları çapraz doğrular, çelişkileri raporlar.", "Multi-step research loop verifying primary sources and reporting disagreements."), deepDive && !hermes, glow, enabled = !hermes) { deepDive = it }
            PhoneUseSwitch(phoneUse && !hermes, glow, enabled = !hermes) { phoneUse = it }
            if (phoneUse && !hermes) PhoneMissingCard(rememberPhoneMissing(true), Modifier.padding(horizontal = 16.dp, vertical = 5.dp))
            CapabilitySwitch(S.t2("Bilgisayar Kullanımı (Computer Use)", "Computer Use (Win11 / Mac)"), S.t2("Win11 ve Mac bilgisayarına şifreli köprüyle bağlanır (komut, dosya, masaüstü tarayıcı).", "Connects to Win11 & Mac via encrypted bridge (shell, files, desktop browser)."), computerUse && !hermes, glow, enabled = !hermes) { computerUse = it }
            if (computerUse && !hermes) {
                Field(
                    S.t2("Bilgisayar Köprü Adresi", "Computer Bridge URL"),
                    computerUrl,
                    { computerUrl = it },
                    glow,
                    "https://.../kapi/<anahtar>/openbot/computer",
                    sensitive = true,
                )
            }
            if (!hermes) {
                SectionTitle(
                    S.t2("İzin Kademesi (Geri Alınabilirlik)", "Permission Tier (Reversibility)"),
                    S.t2("Geri alınamaz bilgisayar komutları ağ çağrısından önce bu politikadan geçer.", "Irreversible computer actions are gated before any network call."),
                )
                ChipFlow {
                    listOf(
                        com.hermes.mobile.data.bots.OpenBotPolicy.MODE_ASK_FIRST to S.t2("Önce Sor", "Ask First"),
                        com.hermes.mobile.data.bots.OpenBotPolicy.MODE_WORKSPACE to S.t2("Çalışma Alanı", "Workspace"),
                        com.hermes.mobile.data.bots.OpenBotPolicy.MODE_FULL to S.t2("Tam Otonom", "Full"),
                    ).forEach { (id, title) ->
                        PickChip(title, permissionMode == id, glow) { permissionMode = id }
                    }
                }
                SectionTitle(S.t2("Beceriler (Skills)", "Skills"), S.t2("Botun çalışma disiplinini güçlendiren hazır OpenBot becerileri.", "Reusable OpenBot playbooks injected into the bot."))
                ChipFlow {
                    com.hermes.mobile.data.bots.OpenBotSkillStore.BUILTIN.forEach { sk ->
                        val active = sk.id in skills
                        PickChip(sk.name, active, glow) {
                            skills = if (active) skills - sk.id else skills + sk.id
                        }
                    }
                }
            }

            if (!hermes) {
                val pSpec = com.hermes.mobile.data.bots.OpenBotProviders.spec(openProvider)
                SectionTitle(
                    S.t2("Model Sağlayıcısı", "Model Provider"),
                    S.t2("Yerel Spark, Google Gemini, Agnes AI, xAI Grok, OpenAI veya özel OpenAI-uyumlu uç. Anahtar bir kez kaydedilince tüm botlarda kullanılır.", "Local Spark, Google Gemini, Agnes AI, xAI Grok, OpenAI, or custom endpoint. Saved keys are shared across all bots."),
                )
                ChipFlow {
                    com.hermes.mobile.data.bots.OpenBotProviders.ALL.forEach { sp ->
                        val hasKey = sp.needsKey && com.hermes.mobile.data.bots.OpenBotProviders.hasApiKey(ctx, sp.id)
                        val label = if (hasKey) "${sp.title} ✓" else sp.title
                        PickChip(label, openProvider == sp.id, glow) {
                            if (sp.id != openProvider) {
                                openProvider = sp.id
                                localModel = if (sp.id == com.hermes.mobile.data.bots.OpenBotProviders.SPARK) "" else sp.defaultModel
                            }
                        }
                    }
                }
                if (pSpec.id == com.hermes.mobile.data.bots.OpenBotProviders.SPARK) {
                    SectionTitle(S.t2("Model", "Model"))
                    ChipFlow {
                        PickChip(S.t2("O an çalışan model", "Whatever is running"), localModel.isBlank(), glow) { localModel = "" }
                        val served = (node as? LocalNode.Up)?.models.orEmpty()
                        (served + listOf(localModel).filter { it.isNotBlank() && it !in served }).forEach { m -> PickChip(BotPlaces.shortModel(m), localModel == m, glow) { localModel = m } }
                    }
                } else if (pSpec.id == com.hermes.mobile.data.bots.OpenBotProviders.HERMES_HUB) {
                    androidx.compose.runtime.LaunchedEffect(pSpec.id, providers.size) {
                        if (providers.isEmpty()) onLoadModels()
                    }
                    SectionTitle(
                        S.t2("Hermes Hesabındaki Tüm Modeller", "All Models in Your Hermes Account"),
                        S.t2("Gemini 4 Neon/Carbon/Hydrogen, Agnes 3.0, Claude, Grok, GPT ve yerel modellerin tamamı buradan seçilebilir.", "Pick any model configured in Hermes: Gemini 4, Agnes 3.0, Claude, Grok, GPT, and local models."),
                    )
                    if (providers.isNotEmpty()) {
                        providers.forEach { p ->
                            if (p.models.isNotEmpty()) {
                                Text(
                                    p.name.ifBlank { p.slug },
                                    color = HermesColors.TextSecondary,
                                    style = MaterialTheme.typography.labelLarge,
                                    modifier = Modifier.padding(start = 20.dp, end = 20.dp, top = 10.dp, bottom = 4.dp),
                                )
                                ChipFlow {
                                    p.models.take(12).forEach { m ->
                                        val fullId = if (m.contains('/')) m else "${p.slug}/$m"
                                        PickChip(m.substringAfterLast('/'), localModel == fullId || localModel == m, glow) {
                                            localModel = fullId
                                        }
                                    }
                                }
                            }
                        }
                    } else {
                        ChipFlow {
                            pSpec.suggestedModels.forEach { m ->
                                PickChip(m.substringAfterLast('/'), localModel == m, glow) { localModel = m }
                            }
                        }
                    }
                    Field(S.t2("Seçili Hermes modeli (sağlayıcı/model)", "Selected Hermes model (provider/model)"), localModel, { localModel = it.trim() }, glow, pSpec.defaultModel)
                    Field(
                        S.t2("Hermes API Anahtarı (Tink şifreli)", "Hermes API Key (Tink encrypted)"),
                        providerApiKey,
                        { providerApiKey = it },
                        glow,
                        pSpec.keyHint,
                        sensitive = true,
                    )
                } else {
                    val modelChoices = (liveProviderModels + pSpec.suggestedModels).distinct().take(16)
                    if (modelChoices.isNotEmpty()) {
                        SectionTitle(S.t2("Model (${pSpec.title})", "Model (${pSpec.title})"))
                        ChipFlow {
                            modelChoices.forEach { m ->
                                PickChip(m, localModel == m, glow) { localModel = m }
                            }
                        }
                    }
                    Field(S.t2("Model adı", "Model ID"), localModel, { localModel = it.trim() }, glow, pSpec.defaultModel.ifBlank { "gemini-4-hydrogen / agnes-3.0-flash" })
                    if (pSpec.id == com.hermes.mobile.data.bots.OpenBotProviders.CUSTOM) {
                        Field(S.t2("Özel Uç Adresi (Base URL)", "Custom Base URL"), customBaseUrl, {
                            if (customBaseUrl.trim().trimEnd('/') != it.trim().trimEnd('/')) providerApiKey = ""
                            customBaseUrl = it
                        }, glow, "https://openrouter.ai/api/v1")
                    }
                    Field(
                        S.t2("${pSpec.title} API Anahtarı (Tink şifreli)", "${pSpec.title} API Key (Tink encrypted)"),
                        providerApiKey,
                        { providerApiKey = it },
                        glow,
                        pSpec.keyHint.ifBlank { if (pSpec.needsKey) "API anahtarı..." else S.t2("İsteğe bağlı", "Optional") },
                        sensitive = true,
                    )
                    Row(
                        Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        PillButton(
                            if (probingProvider) S.t2("Test ediliyor…", "Testing…") else S.t2("Bağlantıyı Test Et & Modelleri Çek", "Test & Fetch Models"),
                            tint = glow,
                            filled = !probingProvider && providerApiKey.isNotBlank(),
                        ) {
                            if (!probingProvider) {
                                probingProvider = true
                                probeMessage = null
                                scope.launch {
                                    if (providerApiKey.isNotBlank()) {
                                        com.hermes.mobile.data.bots.OpenBotProviders.saveApiKey(ctx, pSpec.id, providerApiKey)
                                    }
                                    if (pSpec.id == com.hermes.mobile.data.bots.OpenBotProviders.CUSTOM && customBaseUrl.isNotBlank()) {
                                        com.hermes.mobile.data.bots.OpenBotProviders.saveCustomBaseUrl(ctx, customBaseUrl)
                                    }
                                    val res = com.hermes.mobile.data.bots.OpenBotProviders.testConnectionAndModels(pSpec.id, providerApiKey, customBaseUrl)
                                    probeOk = res.ok
                                    probeMessage = res.message
                                    if (res.models.isNotEmpty()) liveProviderModels = res.models
                                    probingProvider = false
                                }
                            }
                        }
                    }
                    probeMessage?.let { msg ->
                        Text(
                            msg,
                            color = if (probeOk) HermesColors.Online else HermesColors.Danger,
                            style = MaterialTheme.typography.bodySmall,
                            modifier = Modifier.padding(horizontal = 20.dp, vertical = 2.dp),
                        )
                    }
                }
            } else {
                SectionTitle(S.t2("Hangi ajanla?", "Which agent?"))
                ChipFlow {
                    PickChip(S.t2("Hermes karar versin", "Let Hermes decide"), agent.isBlank(), glow) { agent = "" }
                    agents.filterNot { it.technical }.forEach { a -> PickChip(a.title, agent == a.profile, glow) { agent = a.profile } }
                    if (agent.isNotBlank() && agents.none { !it.technical && it.profile == agent }) PickChip(agent, true, glow) {}
                }
                SectionTitle(S.t2("Model", "Model"))
                ChipFlow {
                    PickChip(S.t2("Hermes varsayılanı", "Hermes default"), model.isBlank(), glow) { model = ""; provider = "" }
                    if (model.isNotBlank()) PickChip(BotPlaces.shortModel(model), true, glow) {}
                    PickChip(if (pickModel) S.t2("Listeyi kapat", "Close list") else S.t2("Başka model…", "Another model…"), false, glow) { pickModel = !pickModel; if (pickModel) onLoadModels() }
                }
                if (model.isNotBlank() && BotPlaces.of(provider, model) != BotPlace.Local) Text(
                    S.t2("Bu model bulutta. Bu bota yazdıkların model sağlayıcısının sunucusuna gider.", "This model is in the cloud. What you write goes to the provider's servers."),
                    color = HermesColors.Busy, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(horizontal = 20.dp, vertical = 8.dp),
                )
                if (pickModel) {
                    if (providers.isEmpty()) Text(S.t2("Model listesi bekleniyor…", "Waiting for the model list…"), color = HermesColors.TextMuted, modifier = Modifier.padding(horizontal = 20.dp, vertical = 8.dp))
                    providers.sortedBy { if (BotPlaces.of(it.slug, null) == BotPlace.Local) 0 else 1 }.forEach { p ->
                        val local = BotPlaces.of(p.slug, p.models.firstOrNull()) == BotPlace.Local
                        Row(Modifier.padding(start = 20.dp, end = 20.dp, top = 12.dp, bottom = 4.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text(p.name.ifBlank { p.slug }, color = HermesColors.TextSecondary, style = MaterialTheme.typography.labelLarge)
                            PlaceChip(if (local) BotPlace.Local else BotPlace.Cloud)
                        }
                        ChipFlow { p.models.take(12).forEach { m -> PickChip(m.substringAfterLast('/'), provider == p.slug && model == m, glow) { provider = p.slug; model = m; pickModel = false } } }
                    }
                }
            }
        }
    }
}

@Composable
private fun BotMemoryAndBriefsCard(botId: String, tint: Color) {
    val ctx = androidx.compose.ui.platform.LocalContext.current
    var rev by remember(botId) { mutableStateOf(0) }
    val memories = remember(botId, rev) { com.hermes.mobile.data.bots.OpenBotMemoryStore.listEntries(ctx, botId) }
    val briefs = remember(botId, rev) { com.hermes.mobile.data.bots.OpenBotMemoryStore.listBriefs(ctx, botId) }
    var newFact by rememberSaveable(botId) { mutableStateOf("") }
    var open by rememberSaveable(botId) { mutableStateOf(false) }

    Column(Modifier.padding(horizontal = 16.dp, vertical = 6.dp).fillMaxWidth().clip(RoundedCornerShape(20.dp)).background(HermesColors.SurfaceCard).border(1.dp, HermesColors.Border, RoundedCornerShape(20.dp)).padding(16.dp)) {
        Row(Modifier.fillMaxWidth().clickable { open = !open }, verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(S.t2("Kalıcı Hafıza (MEMORY.md)", "Persistent Memory (MEMORY.md)"), color = HermesColors.TextPrimary, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                Text(S.t2("${memories.size} kayıt · ${briefs.size} rapor", "${memories.size} memories · ${briefs.size} briefs"), color = HermesColors.TextMuted, style = MaterialTheme.typography.bodySmall)
            }
            SmallChip(if (open) S.t2("Gizle", "Hide") else S.t2("Göster", "View"), tint)
        }
        if (open) {
            if (memories.isEmpty()) {
                Text(S.t2("Henüz hafıza kaydı yok. Bot sohbet sırasında önemli bilgileri buraya kaydeder veya aşağıdan kendin ekleyebilirsin.", "No saved memories yet."), color = HermesColors.TextMuted, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(top = 10.dp))
            } else {
                memories.take(12).forEach { m ->
                    Text("• $m", color = HermesColors.TextSecondary, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(top = 6.dp))
                }
            }
            Row(Modifier.fillMaxWidth().padding(top = 12.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = newFact,
                    onValueChange = { newFact = it.take(240) },
                    placeholder = { Text(S.t2("Hafızaya not ekle…", "Add memory…"), color = HermesColors.TextFaint) },
                    singleLine = true,
                    modifier = Modifier.weight(1f),
                    colors = OutlinedTextFieldDefaults.colors(focusedBorderColor = tint, unfocusedBorderColor = HermesColors.Border, focusedTextColor = HermesColors.TextPrimary, unfocusedTextColor = HermesColors.TextPrimary),
                )
                PillButton(S.t2("Ekle", "Add"), tint = tint, filled = true) {
                    if (com.hermes.mobile.data.bots.OpenBotMemoryStore.addEntry(ctx, botId, newFact, "kullanıcı")) {
                        newFact = ""
                        rev++
                    }
                }
            }
            if (memories.isNotEmpty()) {
                Row(Modifier.fillMaxWidth().padding(top = 8.dp), horizontalArrangement = Arrangement.End) {
                    PillButton(S.t2("Hafızayı temizle", "Clear memory"), tint = HermesColors.Danger) {
                        com.hermes.mobile.data.bots.OpenBotMemoryStore.clear(ctx, botId)
                        rev++
                    }
                }
            }
            if (briefs.isNotEmpty()) {
                Text(S.t2("Kayıtlı Raporlar", "Saved Briefs"), color = HermesColors.TextPrimary, style = MaterialTheme.typography.labelLarge, modifier = Modifier.padding(top = 12.dp, bottom = 4.dp))
                briefs.take(8).forEach { b ->
                    Row(
                        Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).clickable {
                            val txt = runCatching { b.file.readText(Charsets.UTF_8) }.getOrDefault("")
                            if (txt.isNotBlank()) com.hermes.mobile.ui.shareChatText(ctx, txt)
                        }.padding(vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text("📝 ${b.title}", color = HermesColors.TextPrimary, style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                        SmallChip(S.t2("Paylaş", "Share"), tint)
                    }
                }
            }
        }
    }
}

@Composable
private fun HermesOffline() = Text(
    S.t2("Hermes'e bağlı değil. Bağlanınca gönderebilirsin.", "Not connected to Hermes. You can send once connected."),
    color = HermesColors.TextMuted, style = MaterialTheme.typography.bodySmall, textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 8.dp),
)

@Composable
internal fun PageHead(name: String, role: String, palette: String, wing: String, orb: OrbState, chips: @Composable () -> Unit) {
    Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
        BotOrb(palette, wing, Modifier.size(200.dp), orb)
        Text(name, color = HermesColors.TextPrimary, style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(horizontal = 24.dp))
        if (role.isNotBlank()) Text(role, color = HermesColors.TextSecondary, style = MaterialTheme.typography.bodyMedium, textAlign = TextAlign.Center, maxLines = 3, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(horizontal = 32.dp, vertical = 4.dp))
        Box(Modifier.padding(top = 6.dp)) { chips() }
    }
}

@Composable
private fun IconAction(icon: ImageVector, label: String, onClick: () -> Unit) {
    Column(
        Modifier.width(80.dp).clip(RoundedCornerShape(16.dp)).clickable(onClick = onClick).padding(vertical = 8.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(Modifier.size(44.dp).clip(CircleShape).background(HermesColors.SurfaceCard), contentAlignment = Alignment.Center) { Icon(icon, null, tint = HermesColors.TextPrimary, modifier = Modifier.size(20.dp)) }
        Text(label, color = HermesColors.TextSecondary, style = MaterialTheme.typography.labelSmall, textAlign = TextAlign.Center, maxLines = 2, modifier = Modifier.padding(top = 6.dp))
    }
}

@Composable
private fun InfoCard(title: String, content: @Composable ColumnScope.() -> Unit) {
    val shape = RoundedCornerShape(22.dp)
    Column(Modifier.padding(horizontal = 16.dp, vertical = 8.dp).fillMaxWidth().clip(shape).background(HermesColors.SurfaceCard).border(1.dp, HermesColors.Border, shape).padding(16.dp)) {
        Text(title, color = HermesColors.TextPrimary, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(bottom = 4.dp))
        content()
    }
}

@Composable
private fun InfoLine(label: String, text: String) {
    Row(Modifier.fillMaxWidth().padding(top = 8.dp)) {
        Text(label, color = HermesColors.TextMuted, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.width(88.dp))
        Text(text, color = HermesColors.TextSecondary, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
    }
}

@Composable
private fun PersonaCard(persona: String) {
    var open by rememberSaveable(persona) { mutableStateOf(false) }
    InfoCard(S.t2("Talimatı", "Instructions")) {
        Text(
            persona, color = HermesColors.TextSecondary, style = MaterialTheme.typography.bodyMedium, maxLines = if (open) Int.MAX_VALUE else 4, overflow = TextOverflow.Ellipsis,
            modifier = Modifier.fillMaxWidth().clickable { open = !open }.padding(vertical = 4.dp),
        )
    }
}

@Composable
internal fun LookPicker(palette: String, wing: String, onPalette: (String) -> Unit, onWing: (String) -> Unit) {
    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 14.dp, vertical = 10.dp)) {
        BotLooks.palettes.forEach { id ->
            val p = OrbPalettes.of(id)
            val on = id == palette
            Box(
                Modifier.size(48.dp).clip(CircleShape).clickable { onPalette(id) }.semantics { contentDescription = BotLooks.paletteTitle(id) }
                    .padding(5.dp).border(if (on) 2.dp else 0.dp, if (on) HermesColors.TextPrimary else Color.Transparent, CircleShape).padding(5.dp)
                    .clip(CircleShape).background(androidx.compose.ui.graphics.Brush.linearGradient(listOf(p.light, p.base, p.deep))),
            )
        }
    }
    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 14.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        BotLooks.wings.forEach { id ->
            val on = id == wing
            Column(
                Modifier.width(74.dp).clip(RoundedCornerShape(18.dp)).background(if (on) HermesColors.SurfaceCard else Color.Transparent)
                    .border(1.dp, if (on) HermesColors.BorderStrong else Color.Transparent, RoundedCornerShape(18.dp)).clickable { onWing(id) }.padding(vertical = 6.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                BotOrb(palette, id, Modifier.size(56.dp), calm = true)
                Text(BotLooks.wingTitle(id), color = if (on) HermesColors.TextPrimary else HermesColors.TextMuted, style = MaterialTheme.typography.labelMedium)
            }
        }
    }
}

@Composable
private fun Field(label: String, value: String, onChange: (String) -> Unit, tint: Color, hint: String = "", minLines: Int = 1, sensitive: Boolean = false) {
    OutlinedTextField(
        value, onChange, label = { Text(label) }, placeholder = if (hint.isBlank()) null else ({ Text(hint, color = HermesColors.TextFaint) }),
        minLines = minLines, maxLines = if (minLines == 1) 1 else 14, singleLine = minLines == 1, shape = RoundedCornerShape(18.dp),
        visualTransformation = if (sensitive) PasswordVisualTransformation() else androidx.compose.ui.text.input.VisualTransformation.None,
        keyboardOptions = KeyboardOptions(keyboardType = if (sensitive) KeyboardType.Password else KeyboardType.Text),
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp),
        colors = OutlinedTextFieldDefaults.colors(
            focusedTextColor = HermesColors.TextPrimary, unfocusedTextColor = HermesColors.TextPrimary, focusedBorderColor = tint, unfocusedBorderColor = HermesColors.Border,
            focusedLabelColor = tint, unfocusedLabelColor = HermesColors.TextMuted, cursorColor = tint,
        ),
    )
}

@Composable
private fun Choice(on: Boolean, title: String, text: String, tint: Color, onClick: () -> Unit) {
    val shape = RoundedCornerShape(20.dp)
    Row(
        Modifier.padding(horizontal = 16.dp, vertical = 5.dp).fillMaxWidth().clip(shape).background(if (on) tint.copy(alpha = 0.12f) else HermesColors.SurfaceCard)
            .border(1.dp, if (on) tint else HermesColors.Border, shape).clickable(onClick = onClick).padding(16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(title, color = HermesColors.TextPrimary, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Medium)
            Text(text, color = HermesColors.TextMuted, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(top = 2.dp))
        }
        Box(Modifier.padding(start = 12.dp).size(24.dp).clip(CircleShape).background(if (on) tint else Color.Transparent).border(1.dp, if (on) tint else HermesColors.BorderStrong, CircleShape), contentAlignment = Alignment.Center) {
            if (on) Icon(Icons.Default.Check, null, tint = Color(0xFF0A0D1C), modifier = Modifier.size(16.dp))
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun ChipFlow(content: @Composable () -> Unit) {
    FlowRow(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) { content() }
}

@Composable
internal fun PickChip(text: String, on: Boolean, tint: Color, onClick: () -> Unit) =
    PillButton(text, tint = if (on) tint else HermesColors.TextSecondary, filled = on, onClick = onClick)

internal fun HermesSession.botTitle(): String =
    (serverTitle?.takeIf { it.isNotBlank() && it != id } ?: displayName?.takeIf { it.isNotBlank() && it != id } ?: preview).orEmpty().replace(Regex("\\s+"), " ").trim().ifBlank { com.hermes.mobile.ui.tr("Adsız sohbet", "Untitled chat") }
