package com.hermes.mobile.ui.bots

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.hermes.mobile.data.bots.BuiltinBots
import com.hermes.mobile.data.bots.CeoBrainStore
import com.hermes.mobile.data.bots.OpenBotProviders
import com.hermes.mobile.data.bots.PhoneBot
import com.hermes.mobile.data.bots.PhoneBotStore
import com.hermes.mobile.ui.S
import com.hermes.mobile.ui.theme.HermesColors

/**
 * 👑 CEO Komuta & Yaşayan Beyin Merkezi:
 * - Tek dokunuşla SMS/Mail/UYAP/Takvim kör nokta taraması, Bot Filosu denetimi ve Günün İcra Planı
 * - 5 katmanlı canlı CEO Beyni (Açık Döngüler, İlkeler, Öğrenilmiş Dersler, VIP Kişiler, Bot Karnesi)
 */
@Composable
fun CeoDashboardScreen(
    bots: List<PhoneBot>,
    now: Long,
    onBack: () -> Unit,
    onOpenCeoChat: () -> Unit,
    onAskCeo: (String) -> Unit,
    onOpenBot: (PhoneBot) -> Unit,
    onOpenSecondBrain: () -> Unit = {},
) {
    val brain by CeoBrainStore.brain.collectAsStateWithLifecycle()
    val ctx = LocalContext.current
    val amber = OrbPalettes.of("kehribar").glow
    val botById = remember(bots) { bots.associateBy { it.id } }
    val ceoBot = remember(bots) { bots.firstOrNull { it.isMaster && !it.archived } ?: bots.firstOrNull { it.id == BuiltinBots.MASTER_ID } }
    var newPrinciple by rememberSaveable { mutableStateOf("") }

    val radarPrompt = S.t2(
        "SMS, WhatsApp, e-posta (Gmail/Outlook/Samsung Mail), UYAP Plus, 48 saatlik takvim, görev panosu, ortak havuzlar ve X akışımı ceo_radar_scan ile tara. Gözden kaçırdığım kritik konuları Acil / Bugün / Fırsat diye sırala, uyarılarını ve somut eylem planını çıkar; önemli takipleri ceo_brain_learn ile açık döngüye al.",
        "Scan SMS, WhatsApp, email, UYAP, 48h calendar, tasks, shared pools and X feed using ceo_radar_scan. Prioritize missed items, give warnings and an actionable plan, and save key open loops with ceo_brain_learn.",
    )
    val fleetPrompt = S.t2(
        "ceo_fleet_audit ile tüm bot filomu denetle. Gereksiz veya yinelenen botları gerekçesiyle gösterip uygun olanları ceo_retire_bot ile arşive kaldır, hata yapan/zayıf kalanları ceo_evolve_bot ile geliştir, eksik gördüğün kritik uzman botları öner.",
        "Run ceo_fleet_audit on the bot fleet. Retire unused/duplicate bots with ceo_retire_bot, upgrade weak/failing bots with ceo_evolve_bot, and suggest missing specialist bots.",
    )
    val planPrompt = S.t2(
        "ceo_radar_scan ve görev panosuna bakarak bugün benim yerime en kritik 5 adımlı icra planımı çıkar; hangi işi hangi botuma delege etmeliyim, hangisine bizzat dokunmalıyım net söyle.",
        "Use ceo_radar_scan and task board to produce my top 5 executive actions for today, showing which bot handles each and what needs my personal touch.",
    )

    LazyColumn(
        Modifier.fillMaxSize().background(HermesColors.Background).botAura(amber, strength = 0.24f).imePadding(),
        contentPadding = PaddingValues(bottom = 32.dp),
    ) {
        item(key = "ust") {
            BotTopBar(S.t2("👑 CEO Beyin & Radar", "👑 CEO Brain & Radar"), onBack) {
                PillButton(S.t2("🧠 2. Beyin", "🧠 Vault"), tint = OrbPalettes.of("zumrut").glow, modifier = Modifier.padding(end = 6.dp), onClick = onOpenSecondBrain)
                PillButton(S.t2("Sohbet", "Chat"), tint = amber, filled = true, modifier = Modifier.padding(end = 8.dp), onClick = onOpenCeoChat)
            }
        }

        // Özet & 3 Tek Dokunuş İcra Aksiyonu
        item(key = "komuta") {
            val shape = RoundedCornerShape(22.dp)
            Column(
                Modifier.padding(horizontal = 16.dp, vertical = 6.dp).fillMaxWidth().clip(shape)
                    .background(HermesColors.SurfaceCard).border(1.dp, amber.copy(alpha = 0.45f), shape).padding(16.dp),
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    BotOrb("kehribar", "tac", Modifier.size(60.dp), OrbState.Idle, seed = 42, calm = false)
                    Column(Modifier.weight(1f).padding(start = 10.dp)) {
                        Text(
                            S.t2("CEO Yaşayan İcra Beyni", "CEO Living Executive Brain"),
                            color = HermesColors.TextPrimary, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold,
                        )
                        Text(
                            S.t2(
                                "${brain.evolutionCount} öğrenme · ${brain.principles.size} ilke · ${brain.activeLoops.size} açık döngü · ${brain.lessons.size} ders",
                                "${brain.evolutionCount} updates · ${brain.principles.size} principles · ${brain.activeLoops.size} open loops · ${brain.lessons.size} lessons",
                            ),
                            color = HermesColors.TextMuted, style = MaterialTheme.typography.bodySmall,
                        )
                        if (brain.lastRadarAt > 0L) {
                            Text(
                                S.t2("Son radar: ", "Last radar: ") + BotUiLogic.shortTime(brain.lastRadarAt, now),
                                color = amber, style = MaterialTheme.typography.labelSmall, modifier = Modifier.padding(top = 2.dp),
                            )
                        }
                    }
                }
                Spacer(Modifier.height(12.dp))
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    CeoActionTile(
                        title = S.t2("🔍 Gözden Kaçanları Tara", "🔍 Scan Missed Items"),
                        subtitle = S.t2("SMS, WhatsApp, Mail, UYAP, 48s Takvim, Görev & X akışını denetle", "Scan SMS, WhatsApp, Mail, UYAP, 48h Calendar, Tasks & X"),
                        tint = amber,
                        onClick = { onAskCeo(radarPrompt) },
                    )
                    CeoActionTile(
                        title = S.t2("🏥 Bot Filosunu Denetle & Geliştir", "🏥 Audit & Evolve Bot Fleet"),
                        subtitle = S.t2("Gereksiz botu kaldır, zayıf botu geliştir, eksik uzmanı bul", "Retire unused bots, upgrade weak ones, spot missing specialists"),
                        tint = HermesColors.Online,
                        onClick = { onAskCeo(fleetPrompt) },
                    )
                    CeoActionTile(
                        title = S.t2("📅 Günün İcra Planını Çıkar", "📅 Build Today's Executive Plan"),
                        subtitle = S.t2("Öncelik sırası, bot delegasyonu ve acil uyarılar", "Priority queue, bot delegation, and urgent alerts"),
                        tint = OrbPalettes.of("turkuaz").glow,
                        onClick = { onAskCeo(planPrompt) },
                    )
                }
                if (ceoBot != null) {
                    val curSpec = OpenBotProviders.spec(ceoBot.openProvider)
                    val curModel = ceoBot.localModel.ifBlank { curSpec.defaultModel.ifBlank { S.t2("Otomatik", "Auto") } }
                    val hermesReady = OpenBotProviders.hasApiKey(ctx, OpenBotProviders.HERMES_HUB)
                    val geminiReady = OpenBotProviders.hasApiKey(ctx, OpenBotProviders.GEMINI)
                    val agnesReady = OpenBotProviders.hasApiKey(ctx, OpenBotProviders.AGNES)
                    Spacer(Modifier.height(12.dp))
                    Text(
                        S.t2("⚡ CEO Motoru: ${curSpec.title} · ${curModel.substringAfterLast('/')}", "⚡ CEO Engine: ${curSpec.title} · ${curModel.substringAfterLast('/')}"),
                        color = HermesColors.TextSecondary, style = MaterialTheme.typography.labelMedium,
                    )
                    Row(
                        Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(top = 6.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        PillButton(
                            S.t2("Spark", "Spark"),
                            tint = amber,
                            filled = curSpec.id == OpenBotProviders.SPARK,
                        ) {
                            PhoneBotStore.saveBot(ceoBot.copy(openProvider = OpenBotProviders.SPARK, localModel = ""))
                        }
                        PillButton(
                            if (hermesReady) "Hermes · Neon ✓" else "Hermes · Neon",
                            tint = OrbPalettes.of("ametist").glow,
                            filled = curSpec.id == OpenBotProviders.HERMES_HUB,
                        ) {
                            PhoneBotStore.saveBot(
                                ceoBot.copy(
                                    openProvider = OpenBotProviders.HERMES_HUB,
                                    localModel = OpenBotProviders.spec(OpenBotProviders.HERMES_HUB).defaultModel,
                                ),
                            )
                        }
                        PillButton(
                            if (agnesReady) "Agnes 3.0 ✓" else "Agnes 3.0",
                            tint = HermesColors.Online,
                            filled = curSpec.id == OpenBotProviders.AGNES,
                        ) {
                            PhoneBotStore.saveBot(
                                ceoBot.copy(
                                    openProvider = OpenBotProviders.AGNES,
                                    localModel = OpenBotProviders.spec(OpenBotProviders.AGNES).defaultModel,
                                ),
                            )
                        }
                        PillButton(
                            if (geminiReady) "Gemini API ✓" else "Gemini API",
                            tint = OrbPalettes.of("safir").glow,
                            filled = curSpec.id == OpenBotProviders.GEMINI,
                        ) {
                            PhoneBotStore.saveBot(
                                ceoBot.copy(
                                    openProvider = OpenBotProviders.GEMINI,
                                    localModel = OpenBotProviders.spec(OpenBotProviders.GEMINI).defaultModel,
                                ),
                            )
                        }
                    }
                }
            }
        }

        // 1. Açık Döngüler & Gözden Kaçanlar
        item(key = "loops-baslik") {
            SectionTitle(
                S.t2("🎯 Açık Döngüler (${brain.activeLoops.size})", "🎯 Open Loops (${brain.activeLoops.size})"),
                S.t2("CEO'nun takip ettiği cevapsız mesajlar, teslimler ve yarım kalan işler.", "Unanswered messages, deadlines and pending follow-ups tracked by CEO."),
            )
        }
        if (brain.activeLoops.isEmpty()) {
            item(key = "loops-bos") {
                EmptyBrainNote(S.t2("Açık döngü yok. Yukarıdan 'Gözden Kaçanları Tara'ya dokunarak SMS/Mail/UYAP'ı tarayabilirsin.", "No open loops yet. Tap 'Scan Missed Items' above to scan SMS/Mail/UYAP."))
            }
        } else {
            items(brain.activeLoops, key = { "lp-${it.id}" }) { loop ->
                val urgColor = when (loop.urgency) {
                    "critical" -> HermesColors.Danger
                    "high" -> amber
                    else -> HermesColors.TextMuted
                }
                val shape = RoundedCornerShape(18.dp)
                Row(
                    Modifier.padding(horizontal = 16.dp, vertical = 4.dp).fillMaxWidth().clip(shape)
                        .background(HermesColors.SurfaceCard).border(1.dp, HermesColors.Border, shape).padding(12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(Modifier.weight(1f).padding(end = 8.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            SmallChip(
                                when (loop.urgency) {
                                    "critical" -> S.t2("ACİL", "URGENT")
                                    "high" -> S.t2("Yüksek", "High")
                                    else -> S.t2("Takip", "Track")
                                },
                                urgColor,
                            )
                            SmallChip(loop.source, HermesColors.Midground)
                        }
                        Text(
                            loop.title, color = HermesColors.TextPrimary, style = MaterialTheme.typography.bodyLarge,
                            fontWeight = FontWeight.Medium, modifier = Modifier.padding(top = 6.dp),
                        )
                        if (loop.detail.isNotBlank()) {
                            Text(loop.detail, color = HermesColors.TextMuted, style = MaterialTheme.typography.bodySmall, maxLines = 3, overflow = TextOverflow.Ellipsis)
                        }
                    }
                    PillButton(S.t2("Kapat ✓", "Done ✓"), tint = HermesColors.Online) {
                        CeoBrainStore.resolveOpenLoop(loop.id)
                    }
                }
            }
        }

        // 2. İlkeler & Patron Profili (+ Öğret kutusu)
        item(key = "ilkeler-baslik") {
            SectionTitle(
                S.t2("🧠 İlkeler & Patron Profili (${brain.principles.size})", "🧠 Principles & Profile (${brain.principles.size})"),
                S.t2("CEO'nun karar verirken unutmadığı kuralların. Buradan doğrudan yeni ilke öğretebilirsin.", "Rules CEO never forgets when representing you. Teach a new rule directly below."),
            )
        }
        item(key = "ilke-ekle") {
            Row(
                Modifier.padding(horizontal = 16.dp, vertical = 4.dp).fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                OutlinedTextField(
                    value = newPrinciple,
                    onValueChange = { newPrinciple = it.take(240) },
                    placeholder = { Text(S.t2("Örn: UYAP teslimlerini 3 gün önceden uyar", "e.g. Warn me 3 days before legal deadlines")) },
                    singleLine = true,
                    shape = RoundedCornerShape(16.dp),
                    modifier = Modifier.weight(1f),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedTextColor = HermesColors.TextPrimary, unfocusedTextColor = HermesColors.TextPrimary,
                        focusedBorderColor = amber, unfocusedBorderColor = HermesColors.Border, cursorColor = amber,
                    ),
                )
                PillButton(S.t2("Öğret", "Teach"), tint = amber, filled = newPrinciple.isNotBlank()) {
                    val t = newPrinciple.trim()
                    if (t.isNotEmpty()) {
                        CeoBrainStore.learnPrinciple(t, "patron")
                        newPrinciple = ""
                    }
                }
            }
        }
        items(brain.principles, key = { "pr-${it.id}" }) { p ->
            val shape = RoundedCornerShape(16.dp)
            Row(
                Modifier.padding(horizontal = 16.dp, vertical = 4.dp).fillMaxWidth().clip(shape)
                    .background(HermesColors.SurfaceCard).border(1.dp, HermesColors.Border, shape)
                    .padding(start = 12.dp, top = 8.dp, bottom = 8.dp, end = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f)) {
                    Text(p.text, color = HermesColors.TextPrimary, style = MaterialTheme.typography.bodyMedium)
                    Row(Modifier.padding(top = 4.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        SmallChip(p.category, HermesColors.Midground)
                        if (p.reinforced > 1) SmallChip("×${p.reinforced}", amber)
                    }
                }
                IconButton(onClick = { CeoBrainStore.removePrinciple(p.id) }) {
                    Icon(Icons.Default.Close, S.t2("Sil", "Delete"), tint = HermesColors.TextMuted, modifier = Modifier.size(18.dp))
                }
            }
        }

        // 3. Öğrenilmiş Dersler
        if (brain.lessons.isNotEmpty()) {
            item(key = "dersler-baslik") {
                SectionTitle(
                    S.t2("⚡ Öğrenilmiş Dersler (${brain.lessons.size})", "⚡ Learned Lessons (${brain.lessons.size})"),
                    S.t2("Hatalardan ve filo denetimlerinden çıkan kalıcı kurallar.", "Permanent rules distilled from mistakes and fleet audits."),
                )
            }
            items(brain.lessons.take(15), key = { "ls-${it.id}" }) { l ->
                val shape = RoundedCornerShape(16.dp)
                Column(
                    Modifier.padding(horizontal = 16.dp, vertical = 4.dp).fillMaxWidth().clip(shape)
                        .background(HermesColors.SurfaceCard).border(1.dp, HermesColors.Border, shape).padding(12.dp),
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        SmallChip(l.area, amber)
                        if (l.at > 0L) Text(BotUiLogic.shortTime(l.at, now), color = HermesColors.TextFaint, style = MaterialTheme.typography.labelSmall)
                    }
                    Text(l.rule, color = HermesColors.TextPrimary, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium, modifier = Modifier.padding(top = 5.dp))
                    if (l.mistake.isNotBlank()) {
                        Text(S.t2("Kaynak: ", "From: ") + l.mistake, color = HermesColors.TextMuted, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(top = 2.dp))
                    }
                }
            }
        }

        // 4. Önemli Kişiler (VIP)
        if (brain.contacts.isNotEmpty()) {
            item(key = "kisiler-baslik") {
                SectionTitle(S.t2("⭐ Önemli Kişiler (${brain.contacts.size})", "⭐ Key Contacts (${brain.contacts.size})"))
            }
            items(brain.contacts.take(15), key = { "ct-${it.id}" }) { c ->
                val shape = RoundedCornerShape(16.dp)
                Row(
                    Modifier.padding(horizontal = 16.dp, vertical = 4.dp).fillMaxWidth().clip(shape)
                        .background(HermesColors.SurfaceCard).border(1.dp, HermesColors.Border, shape).padding(12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(Modifier.weight(1f)) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            Text(if (c.vip) "⭐ ${c.name}" else c.name, color = HermesColors.TextPrimary, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                            if (c.relation.isNotBlank()) SmallChip(c.relation, HermesColors.Midground)
                        }
                        if (c.note.isNotBlank()) {
                            Text(c.note, color = HermesColors.TextMuted, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(top = 3.dp))
                        }
                    }
                }
            }
        }

        // 5. Bot Filosu Performans Karnesi
        val metricEntries = brain.botMetrics.values.sortedByDescending { it.runs }
        if (metricEntries.isNotEmpty()) {
            item(key = "filo-baslik") {
                SectionTitle(
                    S.t2("📊 Bot Filosu Karnesi", "📊 Bot Fleet Scorecard"),
                    S.t2("CEO her botun başarı ve hata oranını canlı ölçer.", "CEO tracks each bot's live success and failure rate."),
                )
            }
            items(metricEntries.take(15), key = { "bm-${it.botId}" }) { m ->
                val bot = botById[m.botId]
                val okPct = if (m.runs > 0) (m.successes * 100) / m.runs else 100
                val tint = when {
                    m.failures >= 2 && okPct < 70 -> HermesColors.Danger
                    okPct >= 90 -> HermesColors.Online
                    else -> amber
                }
                val shape = RoundedCornerShape(16.dp)
                Row(
                    Modifier.padding(horizontal = 16.dp, vertical = 4.dp).fillMaxWidth().clip(shape)
                        .background(HermesColors.SurfaceCard).border(1.dp, HermesColors.Border, shape)
                        .clickable(enabled = bot != null) { if (bot != null) onOpenBot(bot) }
                        .padding(12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(bot?.name ?: m.botId, color = HermesColors.TextPrimary, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Medium)
                        val spdLine = buildList {
                            if (m.lastModel.isNotBlank()) add(com.hermes.mobile.data.bots.BotPlaces.shortModel(m.lastModel))
                            val lastSpd = com.hermes.mobile.data.bots.BotTelemetry.formatSpeed(m.lastTokensPerSec)
                            val avgSpd = com.hermes.mobile.data.bots.BotTelemetry.formatSpeed(m.avgTokensPerSec)
                            if (lastSpd.isNotBlank()) add("⚡ $lastSpd" + if (avgSpd.isNotBlank() && avgSpd != lastSpd) " (ort. $avgSpd)" else "")
                        }.joinToString(" · ")
                        if (spdLine.isNotBlank()) {
                            Text(spdLine, color = amber, style = MaterialTheme.typography.labelSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                        Text(
                            S.t2("${m.runs} çalışma · ${m.successes} başarılı · ${m.failures} hata", "${m.runs} runs · ${m.successes} ok · ${m.failures} failed"),
                            color = HermesColors.TextMuted, style = MaterialTheme.typography.bodySmall,
                        )
                        if (m.lastError.isNotBlank()) {
                            Text("⚠ ${m.lastError}", color = HermesColors.Danger, style = MaterialTheme.typography.labelSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    }
                    Spacer(Modifier.width(8.dp))
                    SmallChip("%$okPct", tint)
                }
            }
        }
    }
}

@Composable
private fun CeoActionTile(
    title: String,
    subtitle: String,
    tint: androidx.compose.ui.graphics.Color,
    onClick: () -> Unit,
) {
    val shape = RoundedCornerShape(16.dp)
    Row(
        Modifier.fillMaxWidth().clip(shape).background(tint.copy(alpha = 0.12f))
            .border(1.dp, tint.copy(alpha = 0.35f), shape).clickable(onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(title, color = HermesColors.TextPrimary, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
            Text(subtitle, color = HermesColors.TextMuted, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(top = 2.dp))
        }
        Box(Modifier.size(8.dp).clip(RoundedCornerShape(4.dp)).background(tint))
    }
}

@Composable
private fun EmptyBrainNote(text: String) {
    Text(
        text,
        color = HermesColors.TextMuted,
        style = MaterialTheme.typography.bodySmall,
        modifier = Modifier.padding(horizontal = 20.dp, vertical = 6.dp),
    )
}
