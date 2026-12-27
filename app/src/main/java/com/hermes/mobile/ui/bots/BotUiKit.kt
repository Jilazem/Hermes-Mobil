package com.hermes.mobile.ui.bots

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.ArrowUpward
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.hermes.mobile.data.bots.BotConversationMeta
import com.hermes.mobile.data.bots.BotLooks
import com.hermes.mobile.data.bots.BotPlace
import com.hermes.mobile.data.bots.BotPlaces
import com.hermes.mobile.data.bots.LiveTurn
import com.hermes.mobile.data.bots.LocalNode
import com.hermes.mobile.data.bots.PhoneBot
import com.hermes.mobile.ui.S
import com.hermes.mobile.ui.theme.HermesColors
import java.util.Calendar

/** Hermes ajanının (profilinin) ekrandaki hâli. Görünümü telefonda, kendisi Mac'teki Hermes'te. */
data class AgentCard(
    val profile: String,
    val title: String,
    val role: String,
    val palette: String,
    val wing: String,
    val technical: Boolean = false,
    /** Son gerçek konuşmanın modeli ve yeri; konuşma yoksa bilinmiyor. */
    val lastModel: String = "",
    val lastPlace: BotPlace = BotPlace.Unknown,
    val lastTitle: String = "",
    val lastAt: Long = 0L,
    /** Oturum listesi okundu mu? Okunmadıysa "hiç konuşulmadı" denmez. */
    val checked: Boolean = false,
)

internal fun PhoneBot.look(): Pair<String, String> = BotLooks.palette(id, palette) to BotLooks.wing(id, wing)

internal object BotUiLogic {
    fun orbState(bot: PhoneBot, live: LiveTurn?, failed: Boolean, unread: Boolean, node: LocalNode, hermesOpen: Boolean): OrbState = when {
        live != null -> if (live.text.isBlank()) OrbState.Thinking else OrbState.Speaking
        failed -> OrbState.Error
        unread -> OrbState.Happy
        bot.usesHermes && !hermesOpen -> OrbState.Asleep
        !bot.usesHermes && node is LocalNode.Down -> OrbState.Asleep
        else -> OrbState.Idle
    }

    /** Başmimar ve sabitler önce, sonra en son konuşulan. */
    fun order(bots: List<PhoneBot>, metas: List<BotConversationMeta>): List<PhoneBot> {
        val last = metas.groupBy { it.botId }.mapValues { (_, v) -> v.maxOf { it.updatedAt } }
        return bots.filterNot { it.archived }
            .sortedWith(
                compareByDescending<PhoneBot> { it.isMaster }
                    .thenByDescending { it.pinned }
                    .thenByDescending { last[it.id] ?: 0L }
                    .thenBy { it.createdAt },
            )
    }

    fun shortTime(ms: Long, now: Long): String {
        if (ms <= 0L) return ""
        val a = Calendar.getInstance().apply { timeInMillis = ms }
        val b = Calendar.getInstance().apply { timeInMillis = now }
        fun day(c: Calendar) = c.get(Calendar.YEAR) * 1000 + c.get(Calendar.DAY_OF_YEAR)
        if (day(a) == day(b)) return "%02d:%02d".format(a.get(Calendar.HOUR_OF_DAY), a.get(Calendar.MINUTE))
        val y = (b.clone() as Calendar).apply { add(Calendar.DAY_OF_YEAR, -1) }
        if (day(a) == day(y)) return "dün"
        val months = listOf("Oca", "Şub", "Mar", "Nis", "May", "Haz", "Tem", "Ağu", "Eyl", "Eki", "Kas", "Ara")
        return "${a.get(Calendar.DAY_OF_MONTH)} ${months[a.get(Calendar.MONTH)]}"
    }

    /** "Piko'ya", "Mırmır'a": yönelme eki ünlü uyumuna göre. */
    fun toName(name: String): String {
        val lower = name.trim().lowercase(java.util.Locale.forLanguageTag("tr"))
        val vowel = lower.lastOrNull { it in "aeıioöuüâîû" } ?: return "$name'e"
        val e = if (vowel in "aıouâû") "a" else "e"
        return if (lower.last() in "aeıioöuüâîû") "$name'y$e" else "$name'$e"
    }
}

/** Seçili botun renginden üstte yumuşak ışık; zemin temanın kendisi kalır. */
internal fun Modifier.botAura(color: Color, height: Dp = 420.dp, strength: Float = 0.30f): Modifier = drawBehind {
    val r = height.toPx()
    drawRect(
        Brush.radialGradient(
            0f to color.copy(alpha = strength), 0.55f to color.copy(alpha = strength * 0.28f), 1f to Color.Transparent,
            center = Offset(size.width / 2f, r * 0.36f), radius = r * 0.86f,
        ),
    )
}

@Composable
internal fun SmallChip(text: String, color: Color, modifier: Modifier = Modifier) {
    Text(
        text, color = color, style = MaterialTheme.typography.labelSmall, maxLines = 1, softWrap = false,
        modifier = modifier.clip(CircleShape).background(color.copy(alpha = 0.13f)).padding(horizontal = 8.dp, vertical = 3.dp),
    )
}

/** Botun ne yapabildiği ve nerede çalıştığı: tek bakışta, renk + yazı. */
@Composable
internal fun BotKindChips(bot: PhoneBot) {
    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        if (!bot.usesHermes) {
            if (bot.mayOrchestrate) {
                SmallChip(S.t2("👑 Master Bot", "👑 Master Bot"), OrbPalettes.of("kehribar").glow)
            }
            if (bot.hasOpenTools) {
                val provSpec = com.hermes.mobile.data.bots.OpenBotProviders.spec(bot.openProvider)
                SmallChip(
                    if (provSpec.id == com.hermes.mobile.data.bots.OpenBotProviders.SPARK) S.t2("Open Bot", "Open Bot") else provSpec.title,
                    if (provSpec.id == com.hermes.mobile.data.bots.OpenBotProviders.SPARK) HermesColors.Midground else HermesColors.Busy,
                )
                if (bot.mayUseNet) SmallChip(S.t2("Net", "Web"), HermesColors.Online)
                if (bot.mayUseBrowser) SmallChip(S.t2("Tarayıcı", "Browser"), HermesColors.Online)
                if (bot.mayDeepDive) SmallChip(S.t2("Dalış", "Dive"), HermesColors.Midground)
                if (bot.mayUsePhone) SmallChip(S.t2("Mobil", "Mobile"), HermesColors.Busy)
                if (bot.mayUseComputer) SmallChip(S.t2("PC", "PC"), HermesColors.Busy)
            } else {
                SmallChip(S.t2("Yalnız sohbet", "Chat only"), HermesColors.TextMuted)
                SmallChip(S.t2("Yerel", "Local"), HermesColors.Online)
            }
        } else {
            SmallChip(S.t2("Hermes araçlı", "Hermes tools"), HermesColors.Midground)
            PlaceChip(if (bot.model.isBlank() && bot.provider.isBlank()) BotPlace.Unknown else BotPlaces.of(bot.provider, bot.model), bot.model)
        }
    }
}

@Composable
internal fun PlaceChip(place: BotPlace, model: String = "") {
    val name = BotPlaces.shortModel(model)
    when (place) {
        BotPlace.Local -> SmallChip(S.t2("Yerel", "Local") + if (name.isBlank()) "" else " · $name", HermesColors.Online)
        BotPlace.Cloud -> SmallChip(S.t2("Bulut", "Cloud") + if (name.isBlank()) "" else " · $name", HermesColors.Busy)
        BotPlace.Unknown -> if (name.isNotBlank()) SmallChip(name, HermesColors.TextMuted)
    }
}

@Composable
internal fun BotTopBar(title: String, onBack: (() -> Unit)?, actions: @Composable RowScope.() -> Unit = {}) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 56.dp).padding(start = if (onBack == null) 20.dp else 4.dp, end = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (onBack != null) IconButton(onClick = onBack, modifier = Modifier.size(48.dp)) {
            Icon(Icons.AutoMirrored.Filled.ArrowBack, S.t2("Geri", "Back"), tint = HermesColors.TextPrimary)
        }
        Text(
            title, color = HermesColors.TextPrimary, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis,
            style = if (onBack == null) MaterialTheme.typography.headlineSmall else MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold,
        )
        actions()
    }
}

@Composable
internal fun SectionTitle(text: String, note: String? = null, modifier: Modifier = Modifier) {
    Column(modifier.padding(start = 20.dp, end = 20.dp, top = 22.dp, bottom = 6.dp)) {
        Text(text, color = HermesColors.TextPrimary, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
        if (note != null) Text(note, color = HermesColors.TextMuted, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(top = 2.dp))
    }
}

/** Yuvarlak yazı kutusu. [tint] odaktaki botun rengi. */
@Composable
internal fun BotComposer(
    value: String,
    onValueChange: (String) -> Unit,
    hint: String,
    tint: Color,
    onSend: () -> Unit,
    modifier: Modifier = Modifier,
    busy: Boolean = false,
    onStop: () -> Unit = {},
    enabled: Boolean = true,
    maxLines: Int = 6,
) {
    val canSend = value.isNotBlank() && enabled && !busy
    Row(
        modifier.fillMaxWidth().clip(RoundedCornerShape(26.dp)).background(HermesColors.SurfaceCard)
            .border(1.dp, HermesColors.Border, RoundedCornerShape(26.dp)).padding(start = 18.dp, end = 4.dp, top = 4.dp, bottom = 4.dp),
        verticalAlignment = Alignment.Bottom,
    ) {
        Box(Modifier.weight(1f).heightIn(min = 44.dp).padding(vertical = 11.dp), contentAlignment = Alignment.CenterStart) {
            if (value.isEmpty()) Text(hint, color = HermesColors.TextMuted, style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
            BasicTextField(
                value, onValueChange,
                modifier = Modifier.fillMaxWidth().semantics { contentDescription = hint },
                textStyle = MaterialTheme.typography.bodyLarge.copy(color = HermesColors.TextPrimary),
                cursorBrush = SolidColor(tint), maxLines = maxLines,
                keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences, imeAction = ImeAction.Default),
                keyboardActions = KeyboardActions(onSend = { if (canSend) onSend() }),
            )
        }
        Spacer(Modifier.width(6.dp))
        val lit = busy || canSend
        Box(
            Modifier.size(44.dp).clip(CircleShape).background(if (lit) tint else HermesColors.BorderStrong.copy(alpha = 0.35f))
                .clickable(enabled = lit) { if (busy) onStop() else onSend() },
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                if (busy) Icons.Default.Stop else Icons.Default.ArrowUpward,
                if (busy) S.t2("Durdur", "Stop") else S.t2("Gönder", "Send"),
                tint = if (lit) Color(0xFF0A0D1C) else HermesColors.TextMuted, modifier = Modifier.size(22.dp),
            )
        }
    }
}

/** Yazı düğmesi görünümlü hafif çip; en az 40 dp dokunma alanı. */
@Composable
internal fun PillButton(text: String, modifier: Modifier = Modifier, tint: Color = HermesColors.TextSecondary, filled: Boolean = false, onClick: () -> Unit) {
    val shape = CircleShape
    Box(
        modifier.heightIn(min = 40.dp).clip(shape)
            .background(if (filled) tint else HermesColors.SurfaceCard)
            .border(1.dp, if (filled) Color.Transparent else HermesColors.Border, shape)
            .clickable(onClick = onClick).padding(horizontal = 15.dp, vertical = 9.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(text, color = if (filled) Color(0xFF0A0D1C) else tint, style = MaterialTheme.typography.labelLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}
