package com.hermes.mobile.ui.bots

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.hermes.mobile.data.AccessibilityPhone
import com.hermes.mobile.data.AccessibilityPhone.Missing
import com.hermes.mobile.data.AgentKillSwitch
import com.hermes.mobile.data.HermesAccessibilityService
import com.hermes.mobile.data.bots.AskKind
import com.hermes.mobile.data.bots.PhoneAsk
import com.hermes.mobile.data.bots.PhoneRun
import com.hermes.mobile.data.bots.PhoneUseLive
import com.hermes.mobile.data.bots.RunLog
import com.hermes.mobile.data.bots.RunStep
import com.hermes.mobile.ui.S
import com.hermes.mobile.ui.theme.HermesColors
import kotlinx.coroutines.delay

/** Eksik izin: ayar sayfasından dönünce kendiliğinden tazelenir. */
@Composable
internal fun rememberPhoneMissing(active: Boolean): Missing {
    val context = LocalContext.current
    var m by remember { mutableStateOf(if (active) runCatching { AccessibilityPhone.missing(context) }.getOrDefault(Missing.Permission) else Missing.None) }
    val still = LocalOrbStill.current != null || LocalInspectionMode.current
    LaunchedEffect(active, still) {
        if (!active) { m = Missing.None; return@LaunchedEffect }
        do { m = runCatching { AccessibilityPhone.missing(context) }.getOrDefault(Missing.Permission); if (!still) delay(1500) } while (!still)
    }
    return m
}

@Composable
internal fun PhoneMissingCard(missing: Missing, modifier: Modifier = Modifier) {
    if (missing == Missing.None) return
    val context = LocalContext.current
    val shape = RoundedCornerShape(20.dp)
    Column(modifier.fillMaxWidth().clip(shape).background(HermesColors.Busy.copy(alpha = 0.12f)).border(1.dp, HermesColors.Busy.copy(alpha = 0.4f), shape).padding(14.dp)) {
        Text(AccessibilityPhone.text(missing), color = HermesColors.TextPrimary, style = MaterialTheme.typography.bodyMedium)
        when (missing) {
            Missing.Permission, Missing.NotConnected -> PillButton(S.t2("İzin sayfasını aç", "Open permission page"), Modifier.padding(top = 10.dp), tint = HermesColors.Busy, filled = true) { HermesAccessibilityService.openPermissionSettings(context) }
            Missing.KillSwitch -> PillButton(S.t2("Acil durdurmayı kaldır", "Clear emergency stop"), Modifier.padding(top = 10.dp), tint = HermesColors.Busy, filled = true) { AgentKillSwitch.shared.reset() }
            else -> Unit
        }
    }
}

/** Open Bot tekil yetenek anahtarı (İnternet, Tarayıcı, Derin Dalış, Bilgisayar). */
@Composable
internal fun CapabilitySwitch(title: String, detail: String, on: Boolean, tint: Color, enabled: Boolean, onChange: (Boolean) -> Unit) {
    val shape = RoundedCornerShape(20.dp)
    Row(
        Modifier.padding(horizontal = 16.dp, vertical = 5.dp).fillMaxWidth().clip(shape)
            .background(if (on) tint.copy(alpha = 0.12f) else HermesColors.SurfaceCard)
            .border(1.dp, if (on) tint else HermesColors.Border, shape)
            .clickable(enabled = enabled) { onChange(!on) }
            .padding(16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f).padding(end = 12.dp)) {
            Text(title, color = if (enabled) HermesColors.TextPrimary else HermesColors.TextFaint, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Medium)
            Text(detail, color = HermesColors.TextMuted, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(top = 2.dp))
        }
        Switch(on, { onChange(it) }, enabled = enabled, colors = SwitchDefaults.colors(checkedTrackColor = tint, checkedThumbColor = Color(0xFF0A0D1C)))
    }
}

/** Botun "Telefonu kullan" anahtarı: kapalı gelir, ne yapacağını ve neyi soracağını açıkça yazar. */
@Composable
internal fun PhoneUseSwitch(on: Boolean, tint: Color, enabled: Boolean, onChange: (Boolean) -> Unit) {
    val shape = RoundedCornerShape(20.dp)
    Column(
        Modifier.padding(horizontal = 16.dp, vertical = 5.dp).fillMaxWidth().clip(shape).background(if (on) tint.copy(alpha = 0.12f) else HermesColors.SurfaceCard)
            .border(1.dp, if (on) tint else HermesColors.Border, shape).clickable(enabled = enabled) { onChange(!on) }.padding(16.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f).padding(end = 12.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(S.t2("Telefonu kullan", "Use the phone"), color = if (enabled) HermesColors.TextPrimary else HermesColors.TextFaint, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Medium)
                    if (enabled) Text(
                        S.t2("Deneme", "Trial"), color = HermesColors.Busy, style = MaterialTheme.typography.labelSmall,
                        modifier = Modifier.padding(start = 8.dp).clip(RoundedCornerShape(8.dp)).background(HermesColors.Busy.copy(alpha = 0.14f)).padding(horizontal = 7.dp, vertical = 2.dp),
                    )
                }
                Text(
                    if (enabled) S.t2("Ekranı okur, uygulama açar, dokunur, yazar ve çok adımlı işi bitirir.", "Reads the screen, opens apps, taps, types and finishes multi-step tasks.")
                    else S.t2("Yalnız sohbet seçeneğiyle açılır. Böylece ekranın yerel modelde kalır, buluta gitmez.", "Available with Chat only, so your screen stays on the local model."),
                    color = HermesColors.TextMuted, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(top = 2.dp),
                )
            }
            Switch(on, { onChange(it) }, enabled = enabled, colors = SwitchDefaults.colors(checkedTrackColor = tint, checkedThumbColor = Color(0xFF0A0D1C)))
        }
        if (on) {
            Rule(S.t2("Önce sorar", "Asks first"), S.t2("mesaj, paylaşım, arama, para, silme, kurma, güvenlik ayarı, form ve sözleşme", "messages, posts, calls, money, deleting, installing, security settings, forms and terms"))
            Rule(S.t2("Hiç girmez", "Never enters"), S.t2("banka, ödeme ve parola uygulamaları; parola ve doğrulama kodu alanları", "bank, payment and password apps; password and code fields"))
            Rule(S.t2("Deneme aşamasında", "On trial"), S.t2("uzun ya da alışılmadık ekranlarda takılabilir; takılınca durur ve söyler, sonucu sen de kontrol et", "it can get stuck on long or unusual screens; it then stops and says so, so check the result"))
            Rule(S.t2("Durdurma", "Stopping"), S.t2("ekrandaki Durdur düğmesi ya da ses kısma tuşuna iki kez basmak", "the Stop button on screen, or volume down twice"))
        }
    }
}

@Composable
private fun Rule(title: String, text: String) = Column(Modifier.padding(top = 10.dp)) {
    Text(title, color = HermesColors.TextSecondary, style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Medium)
    Text(text, color = HermesColors.TextMuted, style = MaterialTheme.typography.bodySmall)
}

/** Çalışan telefon işi: adımlar canlı akar, soru gelirse burada da yanıtlanır. */
@Composable
internal fun PhoneRunCard(run: PhoneRun, tint: Color, onAnswer: (PhoneAsk, Boolean) -> Unit = { a, y -> PhoneUseLive.answer(a.id, y) }) {
    val shape = RoundedCornerShape(20.dp)
    Column(Modifier.fillMaxWidth().clip(shape).background(HermesColors.SurfaceCard).border(1.dp, if (run.ask != null) HermesColors.Busy else HermesColors.Border, shape).padding(14.dp)) {
        Text(S.t2("Telefonu kullanıyor", "Using the phone"), color = tint, style = MaterialTheme.typography.labelLarge)
        if (run.steps.size > 6) Text(S.t2("${run.steps.size - 6} adım daha", "${run.steps.size - 6} earlier steps"), color = HermesColors.TextFaint, style = MaterialTheme.typography.labelSmall, modifier = Modifier.padding(top = 6.dp))
        run.steps.takeLast(6).forEach { StepRow(it, tint) }
        val ask = run.ask
        if (ask == null) StepLine(run.now.ifBlank { S.t2("Başlıyor", "Starting") } + "…", tint, HermesColors.TextPrimary)
        else {
            Text(ask.kind.title, color = HermesColors.Busy, style = MaterialTheme.typography.labelLarge, modifier = Modifier.padding(top = 12.dp))
            Text(ask.what + if (ask.kind == AskKind.Hands) "." else S.t2(". Yapayım mı?", ". Should I?"), color = HermesColors.TextPrimary, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.padding(top = 2.dp))
            Row(Modifier.fillMaxWidth().padding(top = 12.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                PillButton(S.t2("Hayır", "No"), Modifier.weight(1f).heightIn(min = 46.dp)) { onAnswer(ask, false) }
                PillButton(if (ask.kind == AskKind.Hands) S.t2("Geçtim", "Done") else S.t2("Evet, yap", "Yes, do it"), Modifier.weight(1f).heightIn(min = 46.dp), tint = HermesColors.Busy, filled = true) { onAnswer(ask, true) }
            }
        }
    }
}

@Composable
private fun StepRow(s: RunStep, tint: Color) = StepLine(
    s.text + (if (s.app.isNotBlank()) "  ·  ${s.app}" else "") + when (s.asked) { "evet" -> S.t2("  ·  sen onayladın", "  ·  you approved"); "hayır" -> S.t2("  ·  sen istemedin", "  ·  you declined"); else -> "" },
    if (s.ok) tint else HermesColors.TextFaint, if (s.ok) HermesColors.TextSecondary else HermesColors.TextMuted,
)

@Composable
private fun StepLine(text: String, dot: Color, color: Color) = Row(Modifier.padding(top = 8.dp)) {
    Box(Modifier.padding(top = 6.dp, end = 10.dp).size(7.dp).clip(CircleShape).background(dot))
    Text(text, color = color, style = MaterialTheme.typography.bodyMedium)
}

/** Biten işin kaydı: "12 adım" satırı, dokununca açılır. */
@Composable
internal fun RunLogRow(count: Int, tint: Color, load: () -> RunLog?) {
    var open by rememberSaveable { mutableStateOf(false) }
    Column(Modifier.fillMaxWidth()) {
        Text(
            if (open) S.t2("Adımları gizle", "Hide steps") else S.t2("$count araç adımı", "$count tool steps"), color = tint, style = MaterialTheme.typography.labelLarge,
            modifier = Modifier.clip(RoundedCornerShape(12.dp)).clickable { open = !open }.heightIn(min = 44.dp).padding(vertical = 12.dp),
        )
        if (open) {
            val log = remember { load() }
            if (log == null) Text(S.t2("Kayıt bulunamadı.", "No record found."), color = HermesColors.TextMuted, style = MaterialTheme.typography.bodySmall)
            else log.steps.forEach { StepRow(it, tint) }
        }
    }
}
