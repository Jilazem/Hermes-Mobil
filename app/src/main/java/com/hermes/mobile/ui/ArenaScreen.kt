package com.hermes.mobile.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Groups
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextField
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.hermes.mobile.ArenaViewModel
import com.hermes.mobile.data.ArenaAnswer
import com.hermes.mobile.data.ArenaMode
import com.hermes.mobile.data.GatewayWsClient
import com.hermes.mobile.data.LiveSession
import com.hermes.mobile.ui.MarkdownText
import com.hermes.mobile.ui.tr
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive

/**
 * Bot Arena — 5. sekme.
 *
 * Kurulum ekranı: konu girişi, 1-4 bot çipi (profil listesi),
 * kip seçimi (Tek bot / Kapışma / Beyin fırtınası),
 * sonuç: bot kartları (ad+t/s+Markdown cevap), tur rozetleri, 'Durdur'.
 *
 * Tur-9: en üstte ~%35 yükseklikte **three.js 3D sahnesi** (WebView, yerel asset).
 * Sahne ekleniktir — kurulum/çipler/sonuç kartları/Durdur aynen korunur.
 *
 * Tur-15: sahne kipi seçici — "İş sahnesi" (varsayılan) | "Outrun yarış".
 * Seçim [sceneMode] ile AppSettings'te kalıcıdır; Outrun WebView'i [outrunHolder]
 * içinde sekme değişiminden sağ çıkar.
 *
 * Tur-20: üçüncü kip "Kafes dövüşü" — botların görev koşusu RINGDE hareketli
 * dövüş olarak canlanır (cage.html + cage-engine.js, deterministik). Veri
 * güdümlü olduğundan iş sahnesiyle aynı host'u kullanır; sahne seçici ve ortak
 * WebView fabrikası aynen korunur.
 */
@Composable
fun ArenaScreen(
    arenaViewModel: ArenaViewModel,
    gateway: GatewayWsClient?,
    liveSessions: List<LiveSession> = emptyList(),
    sceneMode: String = ArenaSceneKind.DEFAULT.id,
    onSceneModeChange: (String) -> Unit = {},
    outrunHolder: ArenaOutrunHolder = remember { ArenaOutrunHolder() },
) {
    val st by arenaViewModel.state.collectAsState()
    val sceneKind = ArenaSceneKind.fromId(sceneMode)

    // İş sahnesine geçilince yarış WebView'i yok edilir (GPU bağlamı arka planda tutulmaz).
    // LaunchedEffect: Outrun host'unun onDispose'u (söküm) BUNDAN önce koşar.
    LaunchedEffect(sceneKind) {
        if (sceneKind != ArenaSceneKind.OUTRUN) outrunHolder.release()
    }

    // Tur-20: yarış veri sürücüsü — arena koşarken 250 ms'de bir nabız örnekle,
    // hız/şerit/geçiş komutunu outrun'a gönder (saf karar: raceDriveJs).
    LaunchedEffect(sceneKind, st.phase) {
        if (sceneKind != ArenaSceneKind.OUTRUN) return@LaunchedEffect
        var driving = false
        while (isActive) {
            if (st.phase !is com.hermes.mobile.ArenaPhase.Running) break
            val now = System.currentTimeMillis()
            val pulses = arenaViewModel.sampleRace(now)
            val cmd = raceDriveJs(pulses, now)
            if (cmd != null) {
                driving = true
                outrunHolder.eval(cmd)
            } else if (driving) {
                // çalışan bot kalmadı: sürücüyü bırak, klasik oynanışa düş
                driving = false
                outrunHolder.eval("window.outrun&&window.outrun.setDrive(null)")
            }
            delay(250)
        }
    }

    // Sahne durumu: JS 'ready'/'nowebgl'/'error' olayları + zaman aşımı kararı.
    // İş sahnesi durumu kip başına yerel; Outrun durumu holder'da (sekme dönüşünde READY kalır).
    var workStatus by remember(sceneKind) { mutableStateOf(ArenaSceneStatus.LOADING) }
    val workStartedAt = remember(sceneKind) { System.currentTimeMillis() }
    val sceneStatus = if (sceneKind == ArenaSceneKind.OUTRUN)
        arenaSceneStatusOf(outrunHolder.run.game) else workStatus
    val sceneStartedAt = if (sceneKind == ArenaSceneKind.OUTRUN) outrunHolder.loadStartedAt else workStartedAt
    var sceneCheckedAt by remember(sceneKind) { androidx.compose.runtime.mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(sceneKind, sceneStatus, sceneStartedAt) {
        if (sceneStatus == ArenaSceneStatus.LOADING) {
            sceneCheckedAt = System.currentTimeMillis()
            delay(sceneKind.timeoutMs)
            sceneCheckedAt = System.currentTimeMillis()
        }
    }
    val sceneElapsed = if (sceneStartedAt == 0L) 0L else (sceneCheckedAt - sceneStartedAt).coerceAtLeast(0L)
    val sceneFallback = arenaSceneFallbackReason(sceneStatus, sceneElapsed, sceneKind.timeoutMs)

    val sceneLabels = if (S.lang == Lang.EN) ArenaSceneLabels.EN else ArenaSceneLabels.TR
    val sceneFigures = arenaSceneFigures(st, liveSessions, sceneLabels)
    val sceneJson = ArenaSceneJson.encode(arenaScenePhase(st), sceneFigures)

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 12.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        // Başlık
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Column {
                Text(
                    "ARENA",
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Black,
                    letterSpacing = 3.sp,
                )
                Text(
                    S.t2("Müdahale & Eğlence", "Intervene & Play"),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            when (st.phase) {
                is com.hermes.mobile.ArenaPhase.Running -> TextButton(
                    onClick = { arenaViewModel.stop() }
                ) {
                    Icon(
                        Icons.Default.Stop,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp),
                    )
                    Spacer(modifier = Modifier.width(4.dp))
                    Text(
                        S.t2("Durdur", "Stop"),
                        color = MaterialTheme.colorScheme.error,
                        style = MaterialTheme.typography.bodyMedium,
                    )
                }

                else -> TextButton(onClick = { arenaViewModel.clear() }) {
                    Icon(
                        Icons.Default.Close,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp),
                    )
                    Spacer(modifier = Modifier.width(4.dp))
                    Text(S.t2("Temizle", "Clear"), style = MaterialTheme.typography.bodyMedium)
                }
            }
        }

        // Eğlence bölümü — sahne (tur25.1: bölüm kimliği "Müdahale & Eğlence").
        Text(
            S.t2("EĞLENCE — sahne", "PLAY — stage"),
            style = MaterialTheme.typography.labelSmall,
            fontWeight = FontWeight.Bold,
            letterSpacing = 1.sp,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )

        // Tur-15: sahne kipi seçici (kalıcı).
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            modeChip(ArenaSceneKind.WORK, S.t2("İş sahnesi", "Work scene"), sceneKind, {
                onSceneModeChange(arenaSceneModeValue(ArenaSceneKind.WORK))
            })
            modeChip(ArenaSceneKind.OUTRUN, S.t2("Outrun yarış", "Outrun race"), sceneKind, {
                onSceneModeChange(arenaSceneModeValue(ArenaSceneKind.OUTRUN))
            })
            modeChip(ArenaSceneKind.CAGE, S.t2("Kafes dövüşü", "Cage fight"), sceneKind, {
                onSceneModeChange(arenaSceneModeValue(ArenaSceneKind.CAGE))
            })
        }

        // 3D sahne — iş sahnesi Arena alanının ~%35'i, yarış oynanabilir olsun diye ~%50'si;
        // WebGL yoksa zarif kart listesine düşer.
        val screenH = LocalConfiguration.current.screenHeightDp.toFloat()
        val sceneHeight = if (sceneKind == ArenaSceneKind.OUTRUN)
            (screenH * 0.5f).coerceIn(260f, 520f).dp
        else if (sceneKind == ArenaSceneKind.CAGE)
            (screenH * 0.42f).coerceIn(240f, 420f).dp
        else
            (screenH * 0.35f).coerceIn(200f, 340f).dp
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(sceneHeight),
        ) {
            when (sceneKind) {
                ArenaSceneKind.WORK -> ArenaSceneHost(
                    json = sceneJson,
                    theme = ArenaSceneTheme.DARK,
                    modifier = Modifier.fillMaxSize(),
                ) { type, _ ->
                    when (type) {
                        "ready" -> workStatus = ArenaSceneStatus.READY
                        "nowebgl" -> workStatus = ArenaSceneStatus.NO_WEBGL
                        "error" -> workStatus = ArenaSceneStatus.ERROR
                        else -> {}
                    }
                }

                // Durum holder'da (arenaSceneReduce) tutulur; olay dinleyicisi gerekmez.
                ArenaSceneKind.OUTRUN -> ArenaOutrunHost(
                    holder = outrunHolder,
                    modifier = Modifier.fillMaxSize(),
                )

                // Tur-20: kafes dövüşü — veri güdümlü, aynı host (kind=CAGE).
                ArenaSceneKind.CAGE -> ArenaSceneHost(
                    json = sceneJson,
                    theme = ArenaSceneTheme.DARK,
                    kind = ArenaSceneKind.CAGE,
                    modifier = Modifier.fillMaxSize(),
                ) { type, _ ->
                    when (type) {
                        "ready" -> workStatus = ArenaSceneStatus.READY
                        "nowebgl" -> workStatus = ArenaSceneStatus.NO_WEBGL
                        "error" -> workStatus = ArenaSceneStatus.ERROR
                        else -> {}
                    }
                }
            }
            when {
                arenaUseCardFallback(sceneFallback) ->
                    ArenaSceneFallback(sceneFigures, sceneFallback, Modifier.fillMaxSize())

                sceneStatus == ArenaSceneStatus.LOADING -> ArenaSceneSkeleton(Modifier.fillMaxSize())

                else -> {}
            }
        }

        // Hata bildirimi
        st.error?.let { err ->
            Text(
                err,
                color = MaterialTheme.colorScheme.error,
                style = MaterialTheme.typography.bodySmall,
                modifier = Modifier.fillMaxWidth(),
            )
        }

        // Müdahale bölümü — konu, kip, botlar, başlat (tur25.1: bölüm kimliği).
        Text(
            S.t2("MÜDAHALE — konu ve botlar", "INTERVENE — topic & bots"),
            style = MaterialTheme.typography.labelSmall,
            fontWeight = FontWeight.Bold,
            letterSpacing = 1.sp,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )

        // Konu girişi
        TextField(
            value = st.topic,
            onValueChange = { arenaViewModel.setTopic(it) },
            label = { Text(S.t2("Konu / görev", "Topic / task")) },
            placeholder = {
                Text(S.t2("Arena görevi — örn. \"API error rate'ı düşür\"", "Arena task — e.g. \"reduce API error rate\""))
            },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
        )

        // Kip seçimi
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            modeChip(ArenaMode.SINGLE, S.t2("Tek bot", "Single"), st.mode,
                { arenaViewModel.setMode(ArenaMode.SINGLE) })
            modeChip(ArenaMode.BATTLE, S.t2("Kapışma", "Battle"), st.mode,
                { arenaViewModel.setMode(ArenaMode.BATTLE) })
            modeChip(ArenaMode.BRAINSTORM, S.t2("Beyin fırtınası", "Brainstorm"), st.mode,
                { arenaViewModel.setMode(ArenaMode.BRAINSTORM) })
        }

        // Bot çipleri
        Text(
            S.t2("Botlar (maks 4)", "Bots (max 4)"),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )

        val profiles = st.profiles
        if (profiles.isEmpty() && st.loadingProfiles) {
            Text(
                S.t2("Profiller yükleniyor…", "Loading profiles…"),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        } else if (profiles.isEmpty()) {
            // FR-002: hata YUTULMAZ. Gerçek neden (ör. "HTTP 502 · /api/profiles")
            // gösterilir + Yeniden Dene — "gateway bağlı değil" sabit metni
            // yanıltıcıydı: 502'de gateway BAĞLI, sunucu hata veriyordu.
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    st.error?.let {
                        S.t2("Profiller yüklenemedi — $it", "Profiles not loaded — $it")
                    } ?: S.t2(
                        "Sunucuda profil bulunamadı.",
                        "No profiles found on the server.",
                    ),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                )
                OutlinedButton(
                    onClick = { arenaViewModel.refreshProfiles() },
                    contentPadding = androidx.compose.foundation.layout.PaddingValues(
                        horizontal = 12.dp, vertical = 2.dp,
                    ),
                ) {
                    Text(S.t2("Yeniden dene", "Retry"), style = MaterialTheme.typography.bodySmall)
                }
            }
        } else {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                profiles.take(8).forEach { p ->
                    val selected = p.name in st.selectedProfiles
                    val canAdd = selected || st.selectedProfiles.size < 4
                    Box(
                        modifier = Modifier
                            .height(32.dp)
                            .border(
                                width = 1.dp,
                                color = if (selected)
                                    MaterialTheme.colorScheme.primary
                                else
                                    MaterialTheme.colorScheme.outlineVariant,
                                shape = MaterialTheme.shapes.medium,
                            )
                            .background(
                                if (selected)
                                    MaterialTheme.colorScheme.primary.copy(alpha = 0.12f)
                                else
                                    MaterialTheme.colorScheme.surface,
                                shape = MaterialTheme.shapes.medium,
                            )
                            .clickable(enabled = canAdd) {
                                arenaViewModel.toggleProfile(p.name)
                            }
                            .padding(horizontal = 10.dp, vertical = 6.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(
                                if (selected) Icons.Default.AutoAwesome
                                else Icons.Default.Groups,
                                contentDescription = null,
                                modifier = Modifier.size(14.dp),
                                tint = if (selected)
                                    MaterialTheme.colorScheme.primary
                                else
                                    MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            Spacer(modifier = Modifier.width(4.dp))
                            Text(p.name, style = MaterialTheme.typography.bodySmall, maxLines = 1)
                        }
                    }
                }
            }
        }

        // Başlat düğmesi
        OutlinedButton(
            onClick = { arenaViewModel.startArena(gateway) },
            enabled = st.phase !is com.hermes.mobile.ArenaPhase.Running,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Icon(
                Icons.AutoMirrored.Filled.Send,
                contentDescription = null,
                modifier = Modifier.size(16.dp),
            )
            Spacer(modifier = Modifier.width(6.dp))
            Text(S.t2("Arena'yı Başlat", "Start Arena"))
        }

        // Sonuç kartları
        when (val phase = st.phase) {
            is com.hermes.mobile.ArenaPhase.Running -> {
                Text(
                    S.t2("Botlar çalışıyor…", "Bots running…"),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

            is com.hermes.mobile.ArenaPhase.Done -> {
                val allAnswers: List<ArenaAnswer> =
                    phase.answers + listOfNotNull(
                        phase.synthesisAnswer?.let { it.copy(bot = "[Sentez]", round = 3) }
                    )
                if (allAnswers.isEmpty()) {
                    Text(
                        S.t2("Cevap yok — durduruldu veya hata oluştu.",
                            "No answers — stopped or error."),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                } else {
                    LazyColumn(
                        modifier = Modifier
                            .fillMaxWidth()
                            .weight(1f),
                    ) {
                        items(allAnswers) { ans -> BotCard(ans) }
                    }
                }
            }

            else -> {}
        }
    }
}

@Composable
private fun <T> RowScope.modeChip(
    mode: T,
    label: String,
    active: T,
    onClick: () -> Unit,
) {
    val isActive = mode == active
    Box(
        modifier = Modifier
            .height(32.dp)
            .border(
                width = 1.dp,
                color = if (isActive)
                    MaterialTheme.colorScheme.primary
                else
                    MaterialTheme.colorScheme.outlineVariant,
                shape = MaterialTheme.shapes.medium,
            )
            .background(
                if (isActive)
                    MaterialTheme.colorScheme.primary.copy(alpha = 0.15f)
                else
                    MaterialTheme.colorScheme.surface,
                shape = MaterialTheme.shapes.medium,
            )
            .clickable { onClick() }
            .padding(horizontal = 10.dp, vertical = 6.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            label,
            style = MaterialTheme.typography.bodySmall,
            fontWeight = if (isActive) FontWeight.SemiBold else FontWeight.Normal,
            color = if (isActive)
                MaterialTheme.colorScheme.primary
            else
                MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

/** Bot kartı: ad, tur rozeti, Markdown cevap. */
@Composable
private fun BotCard(ans: ArenaAnswer) {
    val roundLabel = when (ans.round) {
        1 -> tr("Tur 1", "Round 1")
        2 -> if (ans.bot == "[Sentez]") tr("Sentez", "Synthesis")
        else tr("Tur 2", "Round 2")
        else -> tr("Tur ${ans.round}", "Round ${ans.round}")
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .border(
                width = 1.dp,
                color = MaterialTheme.colorScheme.outlineVariant,
                shape = MaterialTheme.shapes.medium,
            )
            .background(
                MaterialTheme.colorScheme.surface,
                shape = MaterialTheme.shapes.medium,
            )
            .padding(10.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                ans.bot,
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
            )
            Spacer(modifier = Modifier.width(6.dp))
            // Tur rozeti
            Box(
                modifier = Modifier
                    .background(
                        color = when (ans.round) {
                            1 -> MaterialTheme.colorScheme.primary.copy(alpha = 0.15f)
                            2 -> MaterialTheme.colorScheme.tertiary.copy(alpha = 0.2f)
                            else -> MaterialTheme.colorScheme.error.copy(alpha = 0.15f)
                        },
                        shape = MaterialTheme.shapes.extraSmall,
                    )
                    .padding(horizontal = 6.dp, vertical = 2.dp),
            ) {
                Text(roundLabel, style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold)
            }
            Spacer(modifier = Modifier.weight(1f).width(0.dp))
            if (!ans.ok) {
                Text(
                    "Hata: " + (ans.error ?: "?"),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.error,
                )
            }
        }
        Spacer(modifier = Modifier.height(6.dp))
        MarkdownText(ans.text)
    }
}
