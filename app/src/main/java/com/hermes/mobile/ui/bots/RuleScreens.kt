package com.hermes.mobile.ui.bots

import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.provider.Settings
import android.speech.RecognizerIntent
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.hermes.mobile.data.HermesNotificationListener
import com.hermes.mobile.data.ScreenGrab
import com.hermes.mobile.data.bots.PhoneBot
import com.hermes.mobile.data.bots.rules.ActionKind
import com.hermes.mobile.data.bots.rules.BotNote
import com.hermes.mobile.data.bots.rules.BotRule
import com.hermes.mobile.data.bots.rules.RuleDraft
import com.hermes.mobile.data.bots.rules.RuleGuard
import com.hermes.mobile.data.bots.rules.RuleInput
import com.hermes.mobile.data.bots.rules.RuleRun
import com.hermes.mobile.data.bots.rules.RuleRuntime
import com.hermes.mobile.data.bots.rules.RuleShelf
import com.hermes.mobile.data.bots.rules.RuleWords
import com.hermes.mobile.data.bots.rules.RunState
import com.hermes.mobile.data.bots.rules.StepKind
import com.hermes.mobile.data.bots.rules.TriggerKind
import com.hermes.mobile.data.bots.rules.WorkerBots
import com.hermes.mobile.ui.shareChatText
import com.hermes.mobile.ui.theme.HermesColors
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.util.UUID

private val CARD = RoundedCornerShape(20.dp)
private val INK = Color(0xFF0A0D1C)

@Composable
private fun Panel(modifier: Modifier = Modifier, tint: Color? = null, onClick: (() -> Unit)? = null, content: @Composable ColumnScope.() -> Unit) = Column(
    modifier.padding(horizontal = 16.dp, vertical = 5.dp).fillMaxWidth().clip(CARD).background(tint?.copy(alpha = 0.12f) ?: HermesColors.SurfaceCard)
        .border(1.dp, tint?.copy(alpha = 0.45f) ?: HermesColors.Border, CARD).let { if (onClick != null) it.clickable(onClick = onClick) else it }.padding(16.dp),
    content = content,
)

@Composable
private fun Small(text: String, color: Color = HermesColors.TextMuted, modifier: Modifier = Modifier) = Text(text, color = color, style = MaterialTheme.typography.bodySmall, modifier = modifier)

@Composable
private fun Note(text: String, tint: Color, onClick: (() -> Unit)? = null) = Panel(tint = tint, onClick = onClick) { Text(text, color = HermesColors.TextPrimary, style = MaterialTheme.typography.bodyMedium) }

/** Kuralların ana sayfası: ana anahtar, kurallar, hazır öneriler, son çalışmalar. */
@Composable
fun RulesScreen(
    shelf: RuleShelf,
    runs: List<RuleRun>,
    bots: List<PhoneBot>,
    notesCount: Int,
    mailAddress: String,
    hasAccess: Boolean,
    exactTime: Boolean,
    damaged: Boolean,
    now: Long,
    onBack: () -> Unit,
    onSwitch: (Boolean) -> Unit,
    onNew: () -> Unit,
    onOpen: (BotRule) -> Unit,
    onOffer: (WorkerBots.Offer) -> Unit,
    onMail: () -> Unit,
    onNotes: () -> Unit,
    onAccess: () -> Unit,
) {
    val glow = OrbPalettes.of("buz").glow
    fun botName(id: String) = bots.firstOrNull { it.id == id }?.name.orEmpty()
    LazyColumn(Modifier.fillMaxSize().background(HermesColors.Background).botAura(glow, 300.dp, 0.18f), contentPadding = PaddingValues(bottom = 28.dp)) {
        item(key = "ust") {
            BotTopBar("Kurallar", onBack) { IconButton(onClick = onNew, modifier = Modifier.size(48.dp)) { Icon(Icons.Default.Add, "Yeni kural", tint = HermesColors.TextPrimary) } }
        }
        item(key = "ana") {
            Panel(tint = if (shelf.on) glow else null) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f).padding(end = 12.dp)) {
                        Text(if (shelf.on) "Kurallar çalışabilir" else "Bütün kurallar durdu", color = HermesColors.TextPrimary, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Medium)
                        Small("Metni evdeki yerel model okur, buluta gitmez. Kod, parola ve banka mesajları hiç okunmaz.", modifier = Modifier.padding(top = 2.dp))
                    }
                    Switch(shelf.on, onSwitch, colors = SwitchDefaults.colors(checkedTrackColor = glow, checkedThumbColor = INK), modifier = Modifier.semantics { contentDescription = "Bütün kurallar" })
                }
            }
        }
        if (damaged) item(key = "bozuk") { Note("Kural dosyası okunamadı. Eskisini sakladım, kurallar kapalı başladı.", HermesColors.Danger) }
        if (!hasAccess) item(key = "erisim") {
            Panel(tint = HermesColors.Busy) {
                Text("Mesaj gelince ve şarja takılınca çalışan kurallar için bildirim erişimi gerekli.", color = HermesColors.TextPrimary, style = MaterialTheme.typography.bodyMedium)
                PillButton("İzin sayfasını aç", Modifier.padding(top = 10.dp), tint = HermesColors.Busy, filled = true, onClick = onAccess)
            }
        }
        if (shelf.rules.isEmpty()) item(key = "bos") {
            Panel {
                Text("Henüz kuralın yok", color = HermesColors.TextPrimary, style = MaterialTheme.typography.titleMedium)
                Small("Ne istediğini söyle ya da yaz: \"Mahkemeden SMS gelince mailime gönder\". Kart çıkar, sen açmadan çalışmaz.", modifier = Modifier.padding(top = 4.dp))
                PillButton("Yeni kural", Modifier.padding(top = 12.dp), tint = glow, filled = true, onClick = onNew)
            }
        } else {
            item(key = "kural-baslik") { SectionTitle("Kuralların") }
            items(shelf.rules, key = { "k-${it.id}" }) { r ->
                val last = runs.lastOrNull { it.ruleId == r.id }
                Panel(onClick = { onOpen(r) }) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(r.name, color = HermesColors.TextPrimary, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Medium, modifier = Modifier.weight(1f).padding(end = 8.dp))
                        SmallChip(RuleWords.stateText(r), if (r.runs && shelf.on) HermesColors.Online else if (r.isApproved) HermesColors.TextMuted else HermesColors.Busy)
                    }
                    Small(RuleWords.line(r), HermesColors.TextSecondary, Modifier.padding(top = 4.dp))
                    Small(listOf(botName(r.botId), last?.let { "${it.state.title} ${BotUiLogic.shortTime(it.at, now)}" } ?: "henüz çalışmadı").filter(String::isNotBlank).joinToString(" · "), modifier = Modifier.padding(top = 2.dp))
                }
            }
            if (!exactTime && shelf.rules.any { it.runs && it.trigger.kind == TriggerKind.Time }) item(key = "saat-not") { Small("Saatli kurallar pil için birkaç dakika geç çalışabilir.", modifier = Modifier.padding(horizontal = 20.dp, vertical = 6.dp)) }
        }
        val fresh = WorkerBots.offers.filter { o -> shelf.rules.none { it.id == "hazir-${o.key}" } }
        if (fresh.isNotEmpty()) {
            item(key = "hazir-baslik") { SectionTitle("Hazır kurallar", "Dokununca kartı açılır; sen açmadan çalışmaz.") }
            items(fresh, key = { "h-${it.key}" }) { o ->
                Row(Modifier.fillMaxWidth().clickable { onOffer(o) }.heightIn(min = 56.dp).padding(horizontal = 20.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(o.title, color = HermesColors.TextPrimary, style = MaterialTheme.typography.bodyLarge)
                        Small(botName(o.botId))
                    }
                    SmallChip("Bak", glow, Modifier.padding(start = 10.dp))
                }
            }
        }
        item(key = "ayar-baslik") { SectionTitle("Bağlantılar") }
        item(key = "x-baglanti") {
            val ctx = LocalContext.current
            val xStatus = remember(shelf, runs) { RuleRuntime.xStatusSummary(ctx) }
            Panel(onClick = {
                runCatching {
                    ctx.startActivity(
                        Intent(ctx, com.hermes.mobile.MainActivity::class.java)
                            .putExtra("hermes_action", "open_x_feed")
                            .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
                    )
                }
            }) {
                Text("X (Twitter) bağlantısı", color = HermesColors.TextPrimary, style = MaterialTheme.typography.titleMedium)
                Small(xStatus, modifier = Modifier.padding(top = 2.dp))
            }
        }
        item(key = "mail") {
            Panel(onClick = onMail) {
                Text("Mail gönderimi", color = HermesColors.TextPrimary, style = MaterialTheme.typography.titleMedium)
                Small(if (mailAddress.isBlank()) "Kurulu değil. Kurmazsan mail, taslak olarak hazırlanır." else "$mailAddress adresinden gönderir.", modifier = Modifier.padding(top = 2.dp))
            }
        }
        item(key = "not") {
            Panel(onClick = onNotes) {
                Text("Bot notları", color = HermesColors.TextPrimary, style = MaterialTheme.typography.titleMedium)
                Small(if (notesCount == 0) "Henüz not yok." else "$notesCount not", modifier = Modifier.padding(top = 2.dp))
            }
        }
        if (runs.isNotEmpty()) {
            item(key = "kayit-baslik") { SectionTitle("Son çalışmalar", "Mesajların metni burada tutulmaz.") }
            items(runs.takeLast(20).asReversed(), key = { "r-${it.id}" }) { run -> RunRow(run, shelf.rules.firstOrNull { it.id == run.ruleId }?.name ?: "Kaldırılmış kural", now) }
        }
    }
}

@Composable
private fun RunRow(run: RuleRun, name: String, now: Long) = Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).padding(horizontal = 20.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
    Column(Modifier.weight(1f)) {
        Text(name, color = HermesColors.TextPrimary, style = MaterialTheme.typography.bodyMedium)
        Small(run.note.ifBlank { run.state.title }, when (run.state) { RunState.Failed, RunState.Unsure -> HermesColors.Danger; RunState.Waiting, RunState.Running, RunState.Sending -> HermesColors.Busy; else -> HermesColors.TextMuted })
    }
    Text(BotUiLogic.shortTime(run.at, now), color = HermesColors.TextFaint, style = MaterialTheme.typography.labelSmall, modifier = Modifier.padding(start = 10.dp))
}

/** Yaz ya da konuş, kart çıksın. */
@Composable
fun RuleTalkScreen(initial: String, onBack: () -> Unit, onDraft: suspend (String) -> RuleDraft.Result, onCard: (BotRule) -> Unit, onJustChat: ((String) -> Unit)?) {
    val glow = OrbPalettes.of("buz").glow
    val scope = rememberCoroutineScope()
    var text by rememberSaveable { mutableStateOf(initial) }
    var busy by remember { mutableStateOf(false) }
    var note by rememberSaveable { mutableStateOf("") }
    fun go(said: String) {
        if (busy || said.isBlank()) return
        busy = true; note = ""
        scope.launch {
            try {
                when (val r = onDraft(said.trim())) {
                    is RuleDraft.Result.Card -> onCard(r.rule)
                    is RuleDraft.Result.Refused -> note = r.why
                    is RuleDraft.Result.Failed -> note = r.why
                }
            } finally { busy = false }
        }
    }
    LaunchedEffect(Unit) { if (initial.isNotBlank() && note.isBlank()) go(initial) }
    val listen = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { res ->
        val heard = res.data?.takeIf { res.resultCode == Activity.RESULT_OK }?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)?.firstOrNull().orEmpty()
        if (heard.isNotBlank()) { text = heard; go(heard) }
    }
    val context = LocalContext.current
    Column(Modifier.fillMaxSize().background(HermesColors.Background).botAura(glow, 300.dp, 0.20f).imePadding()) {
        BotTopBar("Yeni kural", onBack)
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = 24.dp), verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally) {
            BotOrb("buz", "tuy", Modifier.size(170.dp), if (busy) OrbState.Thinking else if (text.isNotBlank()) OrbState.Listening else OrbState.Idle, seed = 7)
            Text(if (busy) "Kartını hazırlıyorum…" else "Ne olunca ne yapayım?", color = HermesColors.TextPrimary, style = MaterialTheme.typography.titleLarge, textAlign = TextAlign.Center)
            if (note.isNotBlank()) {
                Text(note, color = HermesColors.TextPrimary, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(top = 14.dp).clip(CARD).background(HermesColors.Busy.copy(alpha = 0.13f)).padding(14.dp))
                if (onJustChat != null) PillButton("Kural değil, sohbete gönder", Modifier.padding(top = 10.dp)) { onJustChat(text) }
            } else if (!busy) listOf("Her sabah 9'da X akışımı özetle", "Mahkemeden SMS gelince mailime gönder", "Her akşam 6'da cevap bekleyen sohbetleri çıkar").forEach { s ->
                PillButton(s, Modifier.padding(top = 8.dp)) { text = s; go(s) }
            }
        }
        Row(Modifier.padding(start = 12.dp, end = 12.dp, top = 6.dp, bottom = 10.dp), verticalAlignment = Alignment.Bottom) {
            IconButton(onClick = {
                runCatching { listen.launch(Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM).putExtra(RecognizerIntent.EXTRA_LANGUAGE, "tr-TR").putExtra(RecognizerIntent.EXTRA_PROMPT, "Ne olunca ne yapayım?")) }
                    .onFailure { Toast.makeText(context, "Telefonda ses tanıma bulunamadı, yazabilirsin.", Toast.LENGTH_SHORT).show() }
            }, modifier = Modifier.padding(end = 4.dp).size(52.dp)) { Icon(Icons.Default.Mic, "Konuşarak söyle", tint = glow) }
            BotComposer(text, { text = it }, "Örneğin: Patron yazınca haber ver", glow, onSend = { go(text) }, enabled = !busy, modifier = Modifier.weight(1f))
        }
    }
}

/** Kural kartı: kullanıcı neyi açtığını burada görür; "Aç" yalnız gösterilen içeriği onaylar. */
@Composable
fun RuleCardScreen(
    rule: BotRule,
    saved: Boolean,
    bots: List<PhoneBot>,
    macros: Map<String, String>,
    mailReady: Boolean,
    runs: List<RuleRun>,
    now: Long,
    onBack: () -> Unit,
    onChange: (BotRule) -> Unit,
    onEnable: (BotRule) -> Unit,
    onPause: () -> Unit,
    onRemove: () -> Unit,
    onRunNow: () -> Unit,
    onMail: () -> Unit,
) {
    val bot = bots.firstOrNull { it.id == rule.botId }
    val look = bot?.look() ?: ("buz" to "tuy")
    val glow = OrbPalettes.of(look.first).glow
    val problems = remember(rule) { RuleGuard.problems(rule) }
    var confirm by remember { mutableStateOf(false) }
    LaunchedEffect(confirm) { if (confirm) { delay(4000); confirm = false } }
    Column(Modifier.fillMaxSize().background(HermesColors.Background).botAura(glow, 300.dp, 0.18f).imePadding()) {
        BotTopBar("", onBack) { SmallChip(RuleWords.stateText(rule), if (rule.runs) HermesColors.Online else HermesColors.Busy, Modifier.padding(end = 12.dp)) }
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(bottom = 16.dp)) {
            Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                BotOrb(look.first, look.second, Modifier.size(84.dp), if (rule.runs) OrbState.Happy else OrbState.Idle, seed = rule.botId.hashCode())
                Column(Modifier.weight(1f).padding(start = 6.dp, end = 8.dp)) {
                    Text(rule.name, color = HermesColors.TextPrimary, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
                    if (bot != null) Small(bot.name)
                }
            }
            Panel {
                Fact("Ne zaman", RuleWords.whenText(rule))
                RuleWords.whoText(rule).takeIf(String::isNotBlank)?.let { Fact("Kimden", it) }
                Fact("Neyi okur", RuleWords.readText(rule))
                Fact("Ne yapar", RuleWords.thenText(rule, macros[rule.action.macroId].orEmpty()))
                Fact("Nerede çalışır", if (rule.step == StepKind.None) "Yalnız bu telefonda" else "Bu telefonda; metni evdeki yerel model okur")
            }
            RuleGuard.warnings(rule).forEach { Note(it, HermesColors.Busy) }
            if (rule.action.kind == ActionKind.Mail && !mailReady) Note("Mail gönderimi kurulu değil. Kurana kadar mail, taslak olarak bildirime gelir. Kurmak için dokun.", HermesColors.Busy, onMail)

            SectionTitle("Değiştir")
            val t = rule.trigger
            if (t.kind == TriggerKind.Time) Field("Saat", t.time, "08:00", glow) { onChange(rule.copy(trigger = t.copy(time = it.trim().replace('.', ':')))) }
            if (t.kind == TriggerKind.Time) DayPicker(t.days, glow) { onChange(rule.copy(trigger = t.copy(days = it))) }
            if (t.kind.carriesText || rule.input == RuleInput.Waiting) {
                Field("Kimden", t.sender, "Herkes", glow) { onChange(rule.copy(trigger = t.copy(sender = it.trim().take(60)))) }
                if (t.kind == TriggerKind.Chat || t.kind == TriggerKind.Message || t.kind == TriggerKind.Notification) Field("Uygulama", t.app, "Hepsi", glow) { v ->
                    val app = v.trim().take(40)
                    onChange(rule.copy(trigger = t.copy(app = app, kind = if (t.kind == TriggerKind.Notification) t.kind else if (app.isBlank()) TriggerKind.Message else TriggerKind.Chat)))
                }
                Field("İçinde geçen sözcükler, virgülle", t.contains.joinToString(", "), "Fark etmez", glow) { v -> onChange(rule.copy(trigger = t.copy(contains = v.split(',').map(String::trim).filter(String::isNotEmpty)))) }
            }
            if (rule.input == RuleInput.XFeed) {
                Field("X hesapları (@kullanıcı, virgülle — boşsa tüm akış)", t.sender, "@karpathy, @OpenAI", glow) { onChange(rule.copy(trigger = t.copy(sender = it.trim().take(120)))) }
                Field("X'te aranacak konular, virgülle", t.contains.joinToString(", "), "yapay zeka, ai, android", glow) { v -> onChange(rule.copy(trigger = t.copy(contains = v.split(',').map(String::trim).filter(String::isNotEmpty)))) }
            }
            if (rule.input == RuleInput.WebFeed) {
                Field("Web / RSS / GitHub adresi", t.sourceUrl, "https://github.com/.../releases.atom", glow, KeyboardType.Uri) { onChange(rule.copy(trigger = t.copy(sourceUrl = it.trim().take(500)))) }
                Field("İçinde geçen sözcükler, virgülle", t.contains.joinToString(", "), "Fark etmez", glow) { v -> onChange(rule.copy(trigger = t.copy(contains = v.split(',').map(String::trim).filter(String::isNotEmpty)))) }
            }
            if (rule.action.kind == ActionKind.Mail) Field("Mail adresi", rule.action.to, "ad@ornek.com", glow, KeyboardType.Email) { onChange(rule.copy(action = rule.action.copy(to = it.trim()))) }
            if (rule.action.kind == ActionKind.Webhook) Field("Webhook adresi (Discord / Slack / n8n)", rule.action.to, "https://...", glow, KeyboardType.Uri) { onChange(rule.copy(action = rule.action.copy(to = it.trim().take(500)))) }
            if (rule.action.kind == ActionKind.HermesTask) Field("Hermes Mac'e ek talimat (opsiyonel)", rule.action.text, "Örn: Önemli repoları incele ve raporla", glow) { onChange(rule.copy(action = rule.action.copy(text = it.take(500)))) }
            if (rule.action.kind == ActionKind.FixedReply) Field("Gidecek metin", rule.action.text, "Örneğin: Toplantıdayım, akşam dönerim", glow) { onChange(rule.copy(action = rule.action.copy(text = it.take(500)))) }
            if (rule.action.kind == ActionKind.Macro) { if (macros.isEmpty()) Small("Önce Makrolar ekranında bir makro kur.", modifier = Modifier.padding(horizontal = 20.dp)) else Chips(macros.values.distinct(), macros[rule.action.macroId].orEmpty(), glow) { n -> onChange(rule.copy(action = rule.action.copy(macroId = macros.entries.first { it.value == n }.key))) } }
            val mates = bots.filter { b -> !b.usesHermes && !b.archived && (b.id == rule.botId || WorkerBots.bots.any { it.id == b.id }) }
            if (mates.size > 1) { Small("Hangi bot baksın", modifier = Modifier.padding(start = 20.dp, top = 12.dp)); Chips(mates.map { it.name }, bot?.name.orEmpty(), glow) { n -> onChange(rule.copy(botId = mates.first { it.name == n }.id)) } }

            if (runs.isNotEmpty()) { SectionTitle("Son çalışmalar"); runs.takeLast(6).asReversed().forEach { RunRow(it, rule.name, now) } }
            if (saved) Row(Modifier.padding(horizontal = 16.dp, vertical = 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (rule.runs && !t.kind.carriesText) PillButton("Şimdi çalıştır", onClick = onRunNow)
                PillButton(if (confirm) "Emin misin? Kaldır" else "Kuralı kaldır", tint = HermesColors.Danger) { if (confirm) onRemove() else confirm = true }
            }
        }
        Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp)) {
            problems.take(2).forEach { Text(it, color = HermesColors.Busy, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(bottom = 6.dp)) }
            if (rule.runs) PillButton("Duraklat", Modifier.fillMaxWidth().heightIn(min = 50.dp), onClick = onPause)
            else if (problems.isEmpty()) PillButton("Kuralı aç", Modifier.fillMaxWidth().heightIn(min = 50.dp), tint = glow, filled = true) { onEnable(rule) }
        }
    }
}

@Composable
private fun Fact(title: String, text: String) = Column(Modifier.padding(vertical = 6.dp)) {
    Text(title, color = HermesColors.TextMuted, style = MaterialTheme.typography.labelMedium)
    Text(text, color = HermesColors.TextPrimary, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.padding(top = 1.dp))
}

@Composable
private fun Field(label: String, value: String, hint: String, tint: Color, type: KeyboardType = KeyboardType.Text, secret: Boolean = false, onValue: (String) -> Unit) {
    // Yazarken virgül ya da boşluk kaybolmasın: ham metin burada, işlenmişi kuralda durur. Şifre ekran durumuna yazılmaz.
    var raw by if (secret) remember(label) { mutableStateOf(value) } else rememberSaveable(label) { mutableStateOf(value) }
    if (secret && value.isEmpty() && raw.isNotEmpty()) raw = ""
    Column(Modifier.padding(horizontal = 16.dp, vertical = 6.dp)) {
        Small(label, modifier = Modifier.padding(start = 4.dp, bottom = 4.dp))
        Box(Modifier.fillMaxWidth().heightIn(min = 50.dp).clip(RoundedCornerShape(16.dp)).background(HermesColors.SurfaceCard).border(1.dp, HermesColors.Border, RoundedCornerShape(16.dp)).padding(horizontal = 16.dp, vertical = 14.dp), contentAlignment = Alignment.CenterStart) {
            if (raw.isEmpty()) Text(hint, color = HermesColors.TextFaint, style = MaterialTheme.typography.bodyLarge)
            BasicTextField(
                raw, { raw = it; onValue(it) }, modifier = Modifier.fillMaxWidth().semantics { contentDescription = label }, singleLine = true,
                textStyle = MaterialTheme.typography.bodyLarge.copy(color = HermesColors.TextPrimary), cursorBrush = SolidColor(tint),
                keyboardOptions = KeyboardOptions(keyboardType = type), visualTransformation = if (secret) PasswordVisualTransformation() else VisualTransformation.None,
            )
        }
    }
}

@Composable
private fun Chips(all: List<String>, chosen: String, tint: Color, onPick: (String) -> Unit) = Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 6.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
    all.forEach { PillButton(it, tint = if (it == chosen) tint else HermesColors.TextSecondary, filled = it == chosen) { onPick(it) } }
}

@Composable
private fun DayPicker(days: Set<Int>, tint: Color, onChange: (Set<Int>) -> Unit) = Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 6.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
    val on = days.ifEmpty { (1..7).toSet() }
    listOf("Pzt", "Sal", "Çar", "Per", "Cum", "Cmt", "Paz").forEachIndexed { i, d ->
        val n = i + 1
        PillButton(d, tint = if (n in on) tint else HermesColors.TextSecondary, filled = n in on) { val next = if (n in on) on - n else on + n; if (next.isNotEmpty()) onChange(if (next.size == 7) emptySet() else next) }
    }
}

/** Mail gönderimi: şifre yalnız telefonda şifreli durur, ekrana geri yazılmaz. */
@Composable
fun RuleMailScreen(address: String, onBack: () -> Unit, onSave: (String, String) -> Boolean, onTry: suspend () -> String?, onClear: () -> Unit) {
    val glow = OrbPalettes.of("buz").glow
    val scope = rememberCoroutineScope()
    var a by rememberSaveable { mutableStateOf(address) }
    var p by remember { mutableStateOf("") }
    var note by rememberSaveable { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    Column(Modifier.fillMaxSize().background(HermesColors.Background).botAura(glow, 300.dp, 0.16f).imePadding()) {
        BotTopBar("Mail gönderimi", onBack)
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState())) {
            Panel {
                Text("Gmail için uygulama şifresi gerekir", color = HermesColors.TextPrimary, style = MaterialTheme.typography.titleMedium)
                Small("1. Google hesabında Güvenlik bölümünü aç. İki adımlı doğrulama açık olmalı.\n2. Aramaya \"Uygulama şifreleri\" yaz, \"Hermes\" adıyla bir tane oluştur.\n3. Çıkan 16 harfi buraya yaz. Asıl şifreni yazma.", HermesColors.TextSecondary, Modifier.padding(top = 6.dp))
                Small("Bu uygulama onu yalnız mail göndermek için kullanır ve telefonda şifreli tutar. İstediğin an Google hesabından iptal edebilirsin.", modifier = Modifier.padding(top = 8.dp))
            }
            Field("Gmail adresin", a, "ad@gmail.com", glow, KeyboardType.Email) { a = it }
            Field("Uygulama şifresi", p, if (address.isBlank()) "16 harf" else "Kayıtlı. Değiştirmek için yaz", glow, KeyboardType.Password, secret = true) { p = it }
            if (note.isNotBlank()) Small(note, HermesColors.TextPrimary, Modifier.padding(horizontal = 20.dp, vertical = 8.dp))
            Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                PillButton("Kaydet", tint = glow, filled = true) { note = if (onSave(a, p)) { p = ""; "Kaydedildi." } else "Adresi ve uygulama şifresini kontrol et." }
                if (address.isNotBlank()) {
                    PillButton(if (busy) "Gönderiliyor…" else "Kendime deneme maili gönder") { if (!busy) { busy = true; scope.launch { note = onTry() ?: "Deneme maili gitti, gelen kutuna bak."; busy = false } } }
                    PillButton("Kaldır", tint = HermesColors.Danger) { onClear(); note = "Kaldırıldı." }
                }
            }
        }
    }
}

@Composable
fun RuleNotesScreen(notes: List<BotNote>, now: Long, onBack: () -> Unit, onRemove: (String) -> Unit) {
    var ask by remember { mutableStateOf("") }
    LazyColumn(Modifier.fillMaxSize().background(HermesColors.Background), contentPadding = PaddingValues(bottom = 28.dp)) {
        item(key = "ust") { BotTopBar("Bot notları", onBack) }
        if (notes.isEmpty()) item(key = "bos") { Text("Henüz not yok.", color = HermesColors.TextMuted, modifier = Modifier.padding(20.dp)) }
        items(notes.asReversed(), key = { it.id }) { n ->
            Panel {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(n.title, color = HermesColors.TextSecondary, style = MaterialTheme.typography.labelLarge, modifier = Modifier.weight(1f))
                    Small(BotUiLogic.shortTime(n.at, now))
                }
                SelectionContainer { Text(n.text, color = HermesColors.TextPrimary, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(top = 4.dp)) }
                Text(
                    if (ask == n.id) "Emin misin? Sil" else "Sil", color = if (ask == n.id) HermesColors.Danger else HermesColors.TextMuted, style = MaterialTheme.typography.labelLarge,
                    modifier = Modifier.clip(CARD).clickable { if (ask == n.id) onRemove(n.id) else ask = n.id }.heightIn(min = 40.dp).padding(vertical = 10.dp, horizontal = 4.dp),
                )
            }
        }
    }
}

/** Ekrandan alınan metin: kullanıcı görür, sonra nereye gideceğini kendisi seçer. */
@Composable
fun ScreenTextScreen(taken: ScreenGrab.Taken?, onBack: () -> Unit, onNote: (String) -> Unit, onAsk: ((String) -> Unit)?) {
    val context = LocalContext.current
    val glow = OrbPalettes.of("limon").glow
    val missing = rememberPhoneMissing(true)
    Column(Modifier.fillMaxSize().background(HermesColors.Background).botAura(glow, 300.dp, 0.18f)) {
        BotTopBar("Ekrandaki metin", onBack)
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(bottom = 16.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            BotOrb("limon", "kivilcim", Modifier.size(110.dp), if (taken?.text.isNullOrBlank()) OrbState.Idle else OrbState.Happy, seed = 21)
            PhoneMissingCard(missing, Modifier.padding(horizontal = 16.dp, vertical = 5.dp))
            when {
                taken == null -> Panel { Text("Hızlı Ayarlar'a \"Ekrandaki metni al\" döşemesini ekle. Metni almak istediğin uygulama açıkken perdeyi indirip döşemeye bas; yazı buraya gelir.", color = HermesColors.TextPrimary, style = MaterialTheme.typography.bodyMedium) }
                taken.problem.isNotBlank() -> Note(taken.problem, HermesColors.Busy)
                else -> Panel { Small(taken.app); SelectionContainer { Text(taken.text, color = HermesColors.TextPrimary, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(top = 4.dp)) } }
            }
        }
        if (!taken?.text.isNullOrBlank()) Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            val text = taken?.text.orEmpty()
            if (onAsk != null) PillButton("Cımbız'a sor", tint = glow, filled = true) { onAsk(text) }
            PillButton("Kopyala") { (context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager).setPrimaryClip(ClipData.newPlainText("ekran", text)); Toast.makeText(context, "Kopyalandı", Toast.LENGTH_SHORT).show() }
            PillButton("Nota ekle") { onNote(text); Toast.makeText(context, "Nota eklendi", Toast.LENGTH_SHORT).show() }
            PillButton("Paylaş ya da maille") { shareChatText(context, text) }
        }
    }
}

/**
 * Kural ekranlarının tamamı; BotsHome'dan tek satırla açılır.
 * [start]: "liste", "yeni:<söz>", "kural:<id>" ya da "ekran".
 */
@Composable
fun RulesHome(start: String, bots: List<PhoneBot>, onExit: () -> Unit, onAskScreen: ((String) -> Unit)? = null, onJustChat: ((String) -> Unit)? = null) {
    val context = LocalContext.current
    val store = remember { RuleRuntime.store(context) }
    val shelf by store.shelf.collectAsStateWithLifecycle()
    val journal by store.journal.collectAsStateWithLifecycle()
    val notes by store.notes.collectAsStateWithLifecycle()
    val taken by ScreenGrab.taken.collectAsStateWithLifecycle()
    var stack by rememberSaveable { mutableStateOf(arrayListOf(start)) }
    // Kaydedilmemiş kart: "Aç" denene kadar listeye girmez.
    var draft by remember { mutableStateOf<BotRule?>(null) }
    var mail by remember { mutableStateOf(RuleRuntime.mailAddress(context)) }
    var access by remember { mutableStateOf(HermesNotificationListener.accessGranted(context)) }
    LaunchedEffect(Unit) { while (true) { delay(2000); access = HermesNotificationListener.accessGranted(context) } }
    val now = remember(shelf, journal, notes) { System.currentTimeMillis() }
    val macros = remember(shelf) { RuleRuntime.macros(context) }
    fun go(to: String) { stack = ArrayList(stack + to) }
    fun back() { if (stack.size <= 1) onExit() else stack = ArrayList(stack.dropLast(1)) }
    fun swap(to: String) { stack = ArrayList(stack.dropLast(1) + to) }
    fun card(r: BotRule, replace: Boolean) { draft = r; if (replace) swap("kart") else go("kart") }
    BackHandler { back() }
    val route = stack.last()
    when {
        route.startsWith("yeni") -> RuleTalkScreen(
            route.removePrefix("yeni").removePrefix(":"), ::back,
            onDraft = { RuleRuntime.draft(context, it, UUID.randomUUID().toString()) },
            onCard = { r -> card(r.copy(botId = r.botId.ifBlank { WorkerBots.botFor(r) }), replace = true) }, onJustChat = onJustChat,
        )
        route == "ekran" -> ScreenTextScreen(
            taken, onBack = { ScreenGrab.clear(); back() },
            onNote = { t -> store.addNote(BotNote(UUID.randomUUID().toString(), System.currentTimeMillis(), "cimbiz", taken?.app.orEmpty().ifBlank { "Ekran" }, t)) },
            onAsk = onAskScreen?.let { ask -> { t: String -> ScreenGrab.clear(); ask(t) } },
        )
        route == "mail" -> RuleMailScreen(mail, ::back, onSave = { a, p -> RuleRuntime.setMail(context, a, p).also { mail = RuleRuntime.mailAddress(context) } }, onTry = { RuleRuntime.tryMail(context) }, onClear = { RuleRuntime.clearMail(context); mail = "" })
        route == "not" -> RuleNotesScreen(notes, now, ::back) { store.removeNote(it) }
        route == "kart" || route.startsWith("kural:") -> {
            val id = route.removePrefix("kural:")
            val savedRule = shelf.rules.firstOrNull { it.id == (if (route == "kart") draft?.id else id) }
            // Düzenleme ekranda birikir; açık kural, yeni hâli onaylanana kadar eski hâliyle çalışır.
            val shown = draft?.takeIf { route == "kart" || it.id == id } ?: savedRule
            if (shown == null) { LaunchedEffect(route) { back() }; return }
            RuleCardScreen(
                shown, savedRule != null, bots, macros, mail.isNotBlank(), journal.runs.filter { it.ruleId == shown.id }, now,
                onBack = { draft = null; back() }, onChange = { draft = it.copy(enabled = false, approved = "") },
                onEnable = { r ->
                    RuleRuntime.beforeChange(context)
                    val ok = store.save(r) && store.approve(r.id, r.fingerprint())
                    if (ok) { draft = null; RuleRuntime.changed(context); swap("kural:${r.id}"); Toast.makeText(context, "Kural açıldı", Toast.LENGTH_SHORT).show() }
                    else Toast.makeText(context, "Kural kaydedilemedi.", Toast.LENGTH_LONG).show()
                },
                onPause = { store.pause(shown.id); RuleRuntime.changed(context) }, onRemove = { store.remove(shown.id); draft = null; RuleRuntime.changed(context); back() },
                onRunNow = { RuleRuntime.runNow(context, shown.id); Toast.makeText(context, "Çalıştırıyorum", Toast.LENGTH_SHORT).show() }, onMail = { go("mail") },
            )
        }
        else -> RulesScreen(
            shelf, journal.runs, bots, notes.size, mail, access, RuleRuntime.exact(context), store.damaged, now, ::back,
            onSwitch = { RuleRuntime.beforeChange(context); store.setOn(it); RuleRuntime.changed(context) }, onNew = { go("yeni") }, onOpen = { draft = null; go("kural:${it.id}") },
            onOffer = { o -> card(o.rule("hazir-${o.key}", System.currentTimeMillis()), replace = false) },
            onMail = { go("mail") }, onNotes = { go("not") }, onAccess = { runCatching { context.startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)) } },
        )
    }
}
