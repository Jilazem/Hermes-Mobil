package com.hermes.mobile.ui.bots

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.os.Handler
import android.os.Looper
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.EditNote
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.StopCircle
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.hermes.mobile.assistant.JarvisVoice
import com.hermes.mobile.data.VoiceSpeakLogic
import com.hermes.mobile.data.bots.BotMessage
import com.hermes.mobile.data.bots.BotTelemetry
import com.hermes.mobile.data.bots.CeoBrainStore
import com.hermes.mobile.data.bots.LiveTurn
import com.hermes.mobile.data.bots.LocalNode
import com.hermes.mobile.data.bots.OpenBotProviders
import com.hermes.mobile.data.bots.PhoneBot
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.hermes.mobile.ui.MarkdownText
import com.hermes.mobile.ui.S
import com.hermes.mobile.ui.shareChatText
import com.hermes.mobile.ui.theme.HermesColors

/** Yalnız sohbet eden botla konuşma. Durumu üst bileşen verir; ekran yalnız çizer. */
@Composable
fun BotTalkScreen(
    bot: PhoneBot,
    conversationId: String?,
    messages: List<BotMessage>,
    live: LiveTurn?,
    error: String?,
    node: LocalNode,
    onBack: () -> Unit,
    onProfile: () -> Unit,
    onNewChat: () -> Unit,
    onSend: (String) -> Unit,
    onStop: () -> Unit,
    onRetry: () -> Unit,
    onHandOff: (String) -> Unit,
    initialDraft: String = "",
    /** Bot telefonu kullanırken canlı iş; biten işlerin kaydı [loadRun] ile açılır. */
    run: com.hermes.mobile.data.bots.PhoneRun? = null,
    loadRun: (String) -> com.hermes.mobile.data.bots.RunLog? = { null },
) {
    val missing = rememberPhoneMissing(bot.mayUsePhone)
    val (pal, wing) = bot.look()
    val colors = OrbPalettes.of(pal)
    val context = LocalContext.current
    val brainState by CeoBrainStore.brain.collectAsStateWithLifecycle()
    val botMetric = brainState.botMetrics[bot.id]
    val modelLine = OpenBotProviders.displayModelAndSpeed(bot, node, botMetric, live)
    var draft by rememberSaveable(bot.id) { mutableStateOf(initialDraft) }
    val orb = when {
        run?.ask != null -> OrbState.Waiting
        live != null -> if (live.text.isBlank()) OrbState.Thinking else OrbState.Speaking
        error != null -> OrbState.Error
        node is LocalNode.Down -> OrbState.Asleep
        draft.isNotBlank() -> OrbState.Listening
        else -> OrbState.Idle
    }
    var pokes by remember { mutableIntStateOf(0) }
    // Sesli okuma: ekrandan çıkınca ve yeni yanıtta susar.
    val handler = remember { Handler(Looper.getMainLooper()) }
    var voice by remember { mutableStateOf<JarvisVoice?>(null) }
    fun hush() { val v = voice; voice = null; v?.release() }
    DisposableEffect(bot.id, conversationId) { onDispose { val v = voice; voice = null; v?.release() } }
    fun speak(text: String) {
        if (voice != null) { hush(); return }
        val v = JarvisVoice.create(context)
        voice = v
        v.onDone = { handler.post { if (voice === v) hush() } }
        v.onError = { m -> handler.post { if (voice === v) { hush(); Toast.makeText(context, m, Toast.LENGTH_SHORT).show() } } }
        v.say(VoiceSpeakLogic.plainText(text)); v.finish()
    }

    Column(Modifier.fillMaxSize().background(HermesColors.Background).botAura(colors.glow, 300.dp, 0.20f).imePadding()) {
        Row(
            Modifier.fillMaxWidth().heightIn(min = 60.dp).padding(horizontal = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton(onClick = onBack, modifier = Modifier.size(48.dp)) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, S.t2("Geri", "Back"), tint = HermesColors.TextPrimary)
            }
            Row(
                Modifier.weight(1f).clip(RoundedCornerShape(18.dp)).clickable(onClickLabel = S.t2("Bot sayfası", "Bot page"), onClick = onProfile).padding(end = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                BotOrb(pal, wing, Modifier.size(52.dp), orb)
                Column(Modifier.padding(start = 6.dp)) {
                    Text(bot.name, color = HermesColors.TextPrimary, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(
                        when (orb) {
                            OrbState.Waiting -> S.t2("Seni bekliyor", "Waiting for you")
                            OrbState.Thinking -> if (run != null) S.t2("Telefonu kullanıyor…", "Using the phone…") else live?.status?.ifBlank { null } ?: "⚡ $modelLine"
                            OrbState.Speaking -> "⚡ $modelLine"
                            OrbState.Asleep -> if (OpenBotProviders.isLocal(bot.openProvider)) S.t2("Yerel modele ulaşılamıyor", "Local model unreachable") else "⚡ $modelLine"
                            else -> "⚡ $modelLine"
                        },
                        color = if (live != null) colors.glow else HermesColors.TextMuted, style = MaterialTheme.typography.labelMedium, maxLines = 1, overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            if (messages.isNotEmpty()) IconButton(onClick = onNewChat, modifier = Modifier.size(48.dp)) {
                Icon(Icons.Default.EditNote, S.t2("Yeni sohbet", "New chat"), tint = HermesColors.TextSecondary)
            }
        }

        Box(Modifier.weight(1f).fillMaxWidth()) {
            if (messages.isEmpty() && live == null) {
                Column(
                    Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 24.dp),
                    horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center,
                ) {
                    BotOrb(
                        pal, wing,
                        Modifier.size(210.dp).clip(CircleShape).clickable(remember { MutableInteractionSource() }, indication = null, onClickLabel = S.t2("Selam ver", "Say hi")) { pokes++ },
                        orb, pokes = pokes,
                    )
                    Text(bot.role.ifBlank { bot.name }, color = HermesColors.TextPrimary, style = MaterialTheme.typography.titleLarge, textAlign = TextAlign.Center)
                    Text(
                        if (bot.mayUsePhone) S.t2("Ne yapmamı istediğini yaz. Önemli adımlarda sana sorarım.", "Tell me what to do. I ask before important steps.")
                        else S.t2("Yanıtlar evdeki yerel modelden gelir, sohbet telefonda kalır.", "Replies come from the local model at home; the chat stays on this phone."),
                        color = HermesColors.TextMuted, style = MaterialTheme.typography.bodySmall, textAlign = TextAlign.Center, modifier = Modifier.padding(top = 6.dp, bottom = 18.dp),
                    )
                    bot.starters.forEach { s ->
                        PillButton(s.trim().removeSuffix(":"), Modifier.padding(vertical = 4.dp)) { if (s.trimEnd().endsWith(":")) draft = s else onSend(s) }
                    }
                }
            } else {
                // Ters liste: yeni yazı hep altta kalır, akarken ekran zıplamaz.
                val list = rememberLazyListState()
                LaunchedEffect(messages.size) { if (messages.lastOrNull()?.role == "user") list.scrollToItem(0) }
                val shown = remember(messages) { messages.asReversed() }
                LazyColumn(
                    Modifier.fillMaxSize(), state = list, reverseLayout = true,
                    contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(18.dp, Alignment.Bottom),
                ) {
                    if (error != null && live == null) item(key = "hata") { ErrorCard(error, onRetry) }
                    if (live != null) item(key = "canli") {
                        if (run != null) PhoneRunCard(run, colors.glow)
                        else if (live.text.isBlank()) Column(Modifier.fillMaxWidth()) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                BotOrb(pal, wing, Modifier.size(44.dp), OrbState.Thinking)
                                Text(live.status.ifBlank { S.t2("Düşünüyor…", "Thinking…") }, color = HermesColors.TextMuted, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(start = 6.dp))
                            }
                            if (live.steps.isNotEmpty()) {
                                Column(Modifier.padding(start = 50.dp, top = 4.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                    live.steps.takeLast(5).forEach { step ->
                                        Text(step, color = HermesColors.TextFaint, style = MaterialTheme.typography.labelSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    }
                                }
                            }
                        } else Column(Modifier.fillMaxWidth()) {
                            MarkdownText(live.text, Modifier.fillMaxWidth(), color = HermesColors.TextPrimary, streaming = true)
                            val liveBadge = BotTelemetry.formatBadge(live.model, live.tokensPerSec, live.outputTokens)
                            if (liveBadge.isNotBlank()) {
                                Text(
                                    "⚡ $liveBadge",
                                    color = colors.glow,
                                    style = MaterialTheme.typography.labelSmall,
                                    modifier = Modifier.padding(top = 4.dp),
                                )
                            }
                        }
                    }
                    itemsIndexed(shown, key = { i, _ -> "m-${shown.size - i}" }) { i, m ->
                        if (m.role == "user") UserBubble(m.text, colors.glow)
                        else Column(Modifier.fillMaxWidth()) {
                            MarkdownText(m.text, Modifier.fillMaxWidth(), color = HermesColors.TextPrimary)
                            val metaBadge = BotTelemetry.formatBadge(m.model, m.tokensPerSec, m.outputTokens)
                            if (metaBadge.isNotBlank()) {
                                Text(
                                    "⚡ $metaBadge",
                                    color = HermesColors.TextFaint,
                                    style = MaterialTheme.typography.labelSmall,
                                    modifier = Modifier.padding(top = 5.dp),
                                )
                            }
                            if (m.run.isNotBlank()) RunLogRow(m.runSteps, colors.glow) { loadRun(m.run) }
                            if (m.stopped && m.run.isBlank()) Text(S.t2("Yanıt yarıda kaldı.", "The reply was cut short."), color = HermesColors.TextMuted, style = MaterialTheme.typography.labelMedium, modifier = Modifier.padding(top = 6.dp))
                            if (i == 0 && live == null) Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(top = 2.dp), verticalAlignment = Alignment.CenterVertically) {
                                MiniAction(Icons.Default.ContentCopy, S.t2("Kopyala", "Copy")) { copy(context, m.text) }
                                MiniAction(if (voice != null) Icons.Default.StopCircle else Icons.AutoMirrored.Filled.VolumeUp, if (voice != null) S.t2("Sustur", "Hush") else S.t2("Dinle", "Listen")) { speak(m.text) }
                                MiniAction(Icons.Default.Refresh, S.t2("Yeniden yanıtla", "Retry"), onRetry)
                                MiniAction(Icons.Default.Share, S.t2("Paylaş", "Share")) { shareChatText(context, m.text) }
                                Text(
                                    S.t2("Hermes'e devret", "Hand to Hermes"), color = HermesColors.TextSecondary, style = MaterialTheme.typography.labelLarge,
                                    modifier = Modifier.clip(RoundedCornerShape(12.dp)).clickable {
                                        val ask = messages.lastOrNull { it.role == "user" }?.text.orEmpty()
                                        onHandOff(handOffText(bot, ask, m.text))
                                    }.heightIn(min = 44.dp).padding(horizontal = 10.dp, vertical = 12.dp),
                                )
                            }
                        }
                    }
                }
            }
        }

        if (node is LocalNode.Down && error == null) Text(
            node.reason, color = HermesColors.TextMuted, style = MaterialTheme.typography.bodySmall, textAlign = TextAlign.Center,
            modifier = Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 4.dp),
        )
        PhoneMissingCard(missing, Modifier.padding(horizontal = 12.dp, vertical = 6.dp))
        // Suparagent / Grok Bots "/" hızlı beceri seçici: '/' yazınca yerleşik ve özel SKILL.md becerileri açılır.
        val slashSkills = remember(draft) {
            if (!bot.usesHermes && draft.trimStart().startsWith("/")) {
                com.hermes.mobile.data.bots.OpenBotSkillStore.suggestForSlashInput(draft, context)
            } else emptyList()
        }
        if (slashSkills.isNotEmpty()) {
            Row(
                Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 12.dp, vertical = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                slashSkills.forEach { sk ->
                    PillButton("/${sk.id} · ${sk.name}", tint = colors.glow) {
                        val afterCmd = draft.trimStart().substringAfter(' ', missingDelimiterValue = "").trimStart()
                        draft = if (afterCmd.isBlank()) "/${sk.id} " else "/${sk.id} $afterCmd"
                    }
                }
            }
        }
        BotComposer(
            draft, { draft = it }, S.t2("${BotUiLogic.toName(bot.name)} yaz (/ beceri)", "Message ${bot.name} (/ skill)"), colors.glow,
            onSend = { val t = draft; draft = ""; hush(); onSend(t) }, busy = live != null, onStop = onStop,
            modifier = Modifier.padding(start = 12.dp, end = 12.dp, top = 6.dp, bottom = 10.dp),
        )
    }
}

/** Hermes'e giden metin kullanıcıya kutuda gösterilir; kendiliğinden gönderilmez. */
internal fun handOffText(bot: PhoneBot, ask: String, answer: String): String =
    "Şu işi araçlarınla sürdür.\n\nİsteğim: ${ask.trim().take(4000)}\n\n${bot.name} botunun önerisi (doğrulanmadı):\n${answer.trim().take(8000)}"



@Composable
private fun UserBubble(text: String, tint: Color) {
    Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.CenterEnd) {
        SelectionContainer {
            Text(
                text, color = HermesColors.TextPrimary, style = MaterialTheme.typography.bodyLarge,
                modifier = Modifier.widthIn(max = 310.dp).clip(RoundedCornerShape(22.dp, 22.dp, 6.dp, 22.dp)).background(HermesColors.SurfaceCard)
                    .background(tint.copy(alpha = 0.16f)).padding(horizontal = 16.dp, vertical = 11.dp),
            )
        }
    }
}

@Composable
private fun ErrorCard(text: String, onRetry: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(HermesColors.Danger.copy(alpha = 0.12f)).padding(start = 16.dp, end = 8.dp, top = 8.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(text, color = HermesColors.TextPrimary, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
        Text(
            S.t2("Yeniden dene", "Retry"), color = HermesColors.Danger, style = MaterialTheme.typography.labelLarge,
            modifier = Modifier.clip(RoundedCornerShape(12.dp)).clickable(onClick = onRetry).heightIn(min = 44.dp).padding(horizontal = 10.dp, vertical = 12.dp),
        )
    }
}

@Composable
private fun MiniAction(icon: ImageVector, label: String, onClick: () -> Unit) {
    IconButton(onClick = onClick, modifier = Modifier.size(44.dp)) { Icon(icon, label, tint = HermesColors.TextMuted, modifier = Modifier.size(19.dp)) }
}

private fun copy(context: Context, text: String) {
    (context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager)?.setPrimaryClip(ClipData.newPlainText("Hermes", text))
    if (android.os.Build.VERSION.SDK_INT < 33) Toast.makeText(context, "Kopyalandı", Toast.LENGTH_SHORT).show()
}
