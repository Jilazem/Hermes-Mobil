package com.hermes.mobile.ui.bots

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.hermes.mobile.data.bots.BotDirectoryCatalog
import com.hermes.mobile.data.bots.BotLibrary
import com.hermes.mobile.data.bots.BotLooks
import com.hermes.mobile.data.bots.BotTemplate
import com.hermes.mobile.data.bots.BotTemplateTeam
import com.hermes.mobile.data.bots.PhoneBot
import com.hermes.mobile.ui.S
import com.hermes.mobile.ui.theme.HermesColors
import kotlinx.coroutines.launch
import java.util.Locale

/** Hazır botlar. Eklenen bot telefona kopyalanır ve yalnız sohbet eder; sunucuya kayıt açılmaz. */
@Composable
fun BotLibraryScreen(
    templates: List<BotTemplate>,
    teams: List<BotTemplateTeam>,
    bots: List<PhoneBot>,
    onBack: () -> Unit,
    onAdd: (BotTemplate) -> Unit,
    onAddTeam: (BotTemplateTeam) -> Unit,
    onOpen: (PhoneBot) -> Unit,
    onImported: (Int, Int) -> Unit = { _, _ -> },
    onOpenPools: (presetId: String) -> Unit = {},
) {
    var liveDirectoryTemplates by remember { mutableStateOf<List<BotTemplate>>(emptyList()) }
    var liveLoading by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val allTemplates = remember(templates, liveDirectoryTemplates) {
        val base = (BotDirectoryCatalog.CURATED_TEMPLATES +
            com.hermes.mobile.data.bots.OpenBotImporter.GROK_AND_DOTS_TEMPLATES +
            templates +
            liveDirectoryTemplates).distinctBy { it.key }
        base
    }
    val allTeams = remember(teams) {
        val extra = BotDirectoryCatalog.CURATED_TEAMS + listOf(com.hermes.mobile.data.bots.OpenBotImporter.GROK_AND_DOTS_TEAM)
        val existingIds = teams.map { it.id }.toSet()
        extra.filter { it.id !in existingIds } + teams
    }
    var query by rememberSaveable { mutableStateOf("") }
    var category by rememberSaveable { mutableStateOf("") }
    var open by rememberSaveable { mutableStateOf("") }
    var importOpen by rememberSaveable { mutableStateOf(false) }
    // Ham dışa aktarım temizlenmeden önce gizli bilgiler içerebilir.
    var importText by remember { mutableStateOf("") }
    val ctx = androidx.compose.ui.platform.LocalContext.current
    val tr = remember { Locale.forLanguageTag("tr") }
    val categories = remember(allTemplates) { allTemplates.map { it.category }.filter { it.isNotBlank() }.distinct() }
    val shown = remember(allTemplates, query, category) {
        val q = query.trim().lowercase(tr)
        allTemplates.filter { t -> (category.isBlank() || t.category == category) && (q.isBlank() || "${t.name} ${t.summary} ${t.category}".lowercase(tr).contains(q)) }
    }
    val owned = remember(bots) { bots.associateBy { it.source } }
    val accent = HermesColors.Midground

    LazyColumn(Modifier.fillMaxSize().background(HermesColors.Background).imePadding(), contentPadding = PaddingValues(bottom = 28.dp)) {
        item(key = "ust") { BotTopBar(S.t2("Kütüphane", "Library"), onBack) }
        item(key = "ice-aktar") {
            val shape = RoundedCornerShape(22.dp)
            Column(
                Modifier.padding(horizontal = 16.dp, vertical = 6.dp).fillMaxWidth().clip(shape)
                    .background(HermesColors.SurfaceCard).border(1.dp, if (importOpen) accent else HermesColors.Border, shape).padding(14.dp),
            ) {
                Row(Modifier.fillMaxWidth().clickable { importOpen = !importOpen }, verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(S.t2("Grok Bot / OpenAI Dots / OpenBot İçe Aktar", "Import Grok Bot / OpenAI Dots / OpenBot"), color = HermesColors.TextPrimary, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                        Text(S.t2("Dışa aktarma istemini kopyala veya JSON/rol metnini yapıştır — hafıza & becerileriyle gelir.", "Copy export prompt or paste JSON/text — brings memories & skills."), color = HermesColors.TextMuted, style = MaterialTheme.typography.bodySmall)
                    }
                    SmallChip(if (importOpen) S.t2("Gizle", "Hide") else S.t2("Aç", "Open"), accent)
                }
                if (importOpen) {
                    Row(Modifier.fillMaxWidth().padding(top = 10.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        PillButton(S.t2("Grok Bot İstemi", "Grok Export Prompt"), tint = accent) {
                            (ctx.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager)?.setPrimaryClip(ClipData.newPlainText("grok-export", com.hermes.mobile.data.bots.OpenBotImporter.GROK_EXPORT_PROMPT))
                            Toast.makeText(ctx, com.hermes.mobile.ui.tr("Grok Bot dışa aktarma istemi kopyalandı", "Grok Bot export prompt copied"), Toast.LENGTH_SHORT).show()
                        }
                        PillButton(S.t2("Dots İstemi", "Dots Export Prompt"), tint = accent) {
                            (ctx.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager)?.setPrimaryClip(ClipData.newPlainText("dots-export", com.hermes.mobile.data.bots.OpenBotImporter.DOTS_EXPORT_PROMPT))
                            Toast.makeText(ctx, com.hermes.mobile.ui.tr("OpenAI Dots dışa aktarma istemi kopyalandı", "OpenAI Dots export prompt copied"), Toast.LENGTH_SHORT).show()
                        }
                    }
                    OutlinedTextField(
                        value = importText,
                        onValueChange = { importText = it },
                        placeholder = { Text(S.t2("Grok Bot / Dots JSON çıktısını veya bot rol metnini buraya yapıştır…", "Paste Grok Bot / Dots JSON or role text here…")) },
                        minLines = 3,
                        maxLines = 8,
                        shape = RoundedCornerShape(16.dp),
                        modifier = Modifier.fillMaxWidth().padding(top = 10.dp),
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedTextColor = HermesColors.TextPrimary, unfocusedTextColor = HermesColors.TextPrimary,
                            focusedBorderColor = accent, unfocusedBorderColor = HermesColors.Border,
                        ),
                    )
                    Row(Modifier.fillMaxWidth().padding(top = 10.dp), horizontalArrangement = Arrangement.End) {
                        PillButton(S.t2("Botu İçe Aktar", "Import Bot"), tint = accent, filled = true) {
                            runCatching {
                                val summary = com.hermes.mobile.data.bots.OpenBotImporter.parse(importText, com.hermes.mobile.data.bots.PhoneBotStore::newId)
                                val saved = com.hermes.mobile.data.bots.OpenBotImporter.applyImport(ctx, summary)
                                val memCount = summary.bots.sumOf { it.memories.size + it.routineNotes.size }
                                importText = ""
                                importOpen = false
                                onImported(saved.size, memCount)
                                saved.firstOrNull()?.let(onOpen)
                            }.onFailure { err ->
                                Toast.makeText(ctx, err.message ?: com.hermes.mobile.ui.tr("İçe aktarılamadı", "Import failed"), Toast.LENGTH_LONG).show()
                            }
                        }
                    }
                }
            }
        }
        item(key = "ara") {
            Text(
                S.t2("Eklediğin her bot bağımsız Open Bot (Net + Tarayıcı + Derin Dalış) olarak gelir. İstersen Düzenle'den xAI Grok, OpenAI veya Hermes seçebilirsin.", "Every bot joins as a standalone Open Bot (Web + Browser + Deep Dive). Switch to xAI Grok, OpenAI, or Hermes anytime in Edit."),
                color = HermesColors.TextMuted, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(horizontal = 20.dp, vertical = 4.dp),
            )
            OutlinedTextField(
                query, { query = it }, placeholder = { Text(S.t2("Bot ara (yerel + botdirectory.ai)", "Search bots (local + botdirectory.ai)")) }, singleLine = true, shape = RoundedCornerShape(26.dp),
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
                colors = OutlinedTextFieldDefaults.colors(
                    focusedTextColor = HermesColors.TextPrimary, unfocusedTextColor = HermesColors.TextPrimary, focusedBorderColor = HermesColors.BorderStrong,
                    unfocusedBorderColor = HermesColors.Border, unfocusedPlaceholderColor = HermesColors.TextMuted, focusedPlaceholderColor = HermesColors.TextMuted, cursorColor = accent,
                ),
            )
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                PillButton(
                    if (liveLoading) S.t2("botdirectory.ai aranıyor…", "Searching botdirectory.ai…")
                    else S.t2("🌐 botdirectory.ai'de Canlı Ara (955+)", "🌐 Live Search botdirectory.ai (955+)"),
                    tint = OrbPalettes.of("kehribar").glow,
                ) {
                    if (!liveLoading) {
                        liveLoading = true
                        scope.launch {
                            val entries = runCatching { BotDirectoryCatalog.searchLive(query = query, limit = 24) }.getOrDefault(emptyList())
                            liveDirectoryTemplates = (entries.map { it.template } + liveDirectoryTemplates).distinctBy { it.key }
                            liveLoading = false
                            Toast.makeText(
                                ctx,
                                com.hermes.mobile.ui.tr("botdirectory.ai: ${entries.size} bot getirildi", "botdirectory.ai: ${entries.size} bots fetched"),
                                Toast.LENGTH_SHORT,
                            ).show()
                        }
                    }
                }
                PillButton(S.t2("🏛️ Ortak Havuz", "🏛️ Shared Pool")) { onOpenPools("") }
            }
            Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 4.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                PickChip(S.t2("Hepsi", "All"), category.isBlank(), accent) { category = "" }
                categories.forEach { c -> PickChip(c, category == c, accent) { category = if (category == c) "" else c } }
            }
        }
        if (query.isBlank() && category.isBlank() && allTeams.isNotEmpty()) item(key = "ekipler") {
            SectionTitle(S.t2("Ekipler & Ortak Havuzlar", "Teams & Shared Pools"), S.t2("Üyeleri tek dokunuşla ekler ya da Ortak Havuzda birlikte çalıştırır.", "Add all members at once or run them together in a Shared Pool."))
            Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 4.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                allTeams.forEach { team ->
                    val members = remember(team, allTemplates) { BotLibrary.members(team, allTemplates) }
                    val matchingPreset = remember(team.id) {
                        when (team.id) {
                            "video-produksiyon-ekibi" -> "video-produksiyon"
                            "yazilim-mimari-ekibi" -> "yazilim-mimari"
                            "buyume-x-seo-ekibi" -> "buyume-x-seo"
                            "derin-arastirma-ekibi" -> "derin-arastirma"
                            else -> ""
                        }
                    }
                    if (members.isNotEmpty()) TeamCard(
                        team = team,
                        members = members,
                        have = members.count { "sablon:${it.key}" in owned },
                        onPool = if (matchingPreset.isNotBlank()) ({ onOpenPools(matchingPreset) }) else null,
                        onAdd = { onAddTeam(team) },
                    )
                }
            }
        }
        item(key = "sayi") { SectionTitle(if (shown.isEmpty()) S.t2("Eşleşen bot yok", "No match") else S.t2("${shown.size} bot", "${shown.size} bots")) }
        items(shown, key = { it.key }) { t ->
            val mine = owned["sablon:${t.key}"]
            val expanded = open == t.key
            val shape = RoundedCornerShape(22.dp)
            Column(
                Modifier.padding(horizontal = 12.dp, vertical = 2.dp).fillMaxWidth().clip(shape).background(if (expanded) HermesColors.SurfaceCard else HermesColors.Background)
                    .clickable { open = if (expanded) "" else t.key }.padding(6.dp),
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    BotOrb(BotLooks.palette(t.key, ""), BotLooks.wing(t.key, ""), Modifier.size(60.dp), seed = t.key.hashCode(), calm = true)
                    Column(Modifier.weight(1f).padding(horizontal = 6.dp)) {
                        Text(t.name, color = HermesColors.TextPrimary, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(t.summary, color = HermesColors.TextMuted, style = MaterialTheme.typography.bodySmall, maxLines = if (expanded) 6 else 2, overflow = TextOverflow.Ellipsis)
                    }
                    if (mine != null) PillButton(S.t2("Aç", "Open")) { onOpen(mine) }
                    else PillButton(S.t2("Ekle", "Add"), tint = OrbPalettes.of(BotLooks.palette(t.key, "")).glow, filled = expanded) { onAdd(t) }
                }
                if (expanded) Text(
                    t.persona, color = HermesColors.TextSecondary, style = MaterialTheme.typography.bodySmall, maxLines = 14, overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(start = 12.dp, end = 12.dp, top = 6.dp, bottom = 10.dp),
                )
            }
        }
    }
}

@Composable
private fun TeamCard(
    team: BotTemplateTeam,
    members: List<BotTemplate>,
    have: Int,
    onPool: (() -> Unit)? = null,
    onAdd: () -> Unit,
) {
    val shape = RoundedCornerShape(22.dp)
    Column(Modifier.width(248.dp).clip(shape).background(HermesColors.SurfaceCard).border(1.dp, HermesColors.Border, shape).padding(14.dp)) {
        Box(Modifier.size(width = 200.dp, height = 48.dp)) {
            members.take(5).forEachIndexed { i, m -> BotOrb(BotLooks.palette(m.key, ""), BotLooks.wing(m.key, ""), Modifier.offset(x = (i * 30).dp).size(48.dp), seed = i * 31, calm = true) }
        }
        Text(team.name, color = HermesColors.TextPrimary, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 6.dp))
        Text(members.joinToString(", ") { it.name }, color = HermesColors.TextMuted, style = MaterialTheme.typography.bodySmall, maxLines = 2, minLines = 2, overflow = TextOverflow.Ellipsis)
        Row(Modifier.fillMaxWidth().padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(if (have == members.size) S.t2("Sende", "Added") else S.t2("${members.size} üye", "${members.size} bots"), color = HermesColors.TextFaint, style = MaterialTheme.typography.labelMedium, modifier = Modifier.weight(1f))
            if (onPool != null) PillButton(S.t2("Havuz", "Pool"), tint = OrbPalettes.of("kehribar").glow, onClick = onPool)
            if (have < members.size) PillButton(S.t2("Ekle", "Add"), onClick = onAdd)
        }
    }
}
