package com.hermes.mobile.ui

import com.hermes.mobile.data.emaEnabled

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.hermes.mobile.data.AppSettings
import com.hermes.mobile.data.withFullControl
import com.hermes.mobile.data.BUILTIN_PERSONAS
import com.hermes.mobile.data.HermesAccessibilityService
import com.hermes.mobile.data.LIVE_VOICES
import com.hermes.mobile.data.VoiceStatusLogic
import com.hermes.mobile.ui.theme.BUILTIN_THEMES
import com.hermes.mobile.ui.theme.HermesColors
import com.hermes.mobile.ui.theme.HermesPalette
import com.hermes.mobile.ui.theme.MonoTextStyle
import com.hermes.mobile.ui.theme.toColorOrNull
import androidx.activity.compose.BackHandler
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.foundation.lazy.items
import com.hermes.mobile.data.ShizukuBridge
import com.hermes.mobile.data.AssistantModeLogic
import com.hermes.mobile.data.VoiceSpeakLogic
import com.hermes.mobile.data.LocalTtsLogic
import kotlin.math.roundToInt
import com.hermes.mobile.data.LiveModelLogic
import com.hermes.mobile.data.HermesClient
import com.hermes.mobile.data.LogResponse
import com.hermes.mobile.data.MaintenanceStatusResponse
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/**
 * Ayarlar — görünüm, canlı ses, sohbet, gizlilik, bağlantı, bildirim, geliştirici.
 *
 * Her hedef tek gruptadır. Ses üretimi, canlı konuşma ve asistan davranışı ayrı
 * ekranlarda; Mola bağlantısı ve izinleri tek rehberde yönetilir.
 */
@Composable
fun SettingsScreen(
    settings: AppSettings,
    customThemes: List<HermesPalette>,
    onUpdate: ((AppSettings) -> AppSettings) -> Unit,
    onSaveTheme: (HermesPalette) -> Unit,
    onDeleteTheme: (String) -> Unit,
    onImportTheme: (String) -> String?,
    onExportTheme: (HermesPalette) -> String,
    /** Shizuku durumu ve izin isteği — derin telefon denetimi için. */
    shizukuState: ShizukuBridge.State = ShizukuBridge.State.Unavailable,
    onRequestShizuku: () -> Unit = {},
    /**
     * K18B-G3: merkezi onay kutusu — Onayla/Reddet geri çağrısı. Yanıt
     * `ChatViewModel.answerApproval` ile `/approve` / `/deny [sebep]` olarak
     * ilgili oturuma gider (karar merkezi: ApprovalCenter).
     */
    onApprovalAnswer: (sessionId: String?, key: String, approve: Boolean, reason: String) -> Unit =
        { _, _, _, _ -> },
    /**
     * K18B-G1: kalıcı bot kimlikleri — roster'ın profil/model adayları ve
     * "bu botla devam et" geri çağrısı (MainActivity → ChatViewModel).
     */
    botRosterProfiles: List<com.hermes.mobile.data.HermesProfile> = emptyList(),
    botRosterProviders: List<com.hermes.mobile.data.ModelProvider> = emptyList(),
    onBotContinue: (com.hermes.mobile.data.BotCard) -> Unit = {},
    onBotModelsLoad: () -> Unit = {},
    /**
     * Bakım ekranı için: aktif sunucu profili. Bakım kartı bu profil üzerinden
     * `hermes doctor` / `hermes update` çalıştırır; profil yoksa kart gizli kalır.
     */
    activeProfile: com.hermes.mobile.data.ServerProfile? = null,
    /** Ayarlar→Sunucular: kayıtlı sunucu/token ekranını tam ekran açar. */
    onOpenServers: () -> Unit = {},
    onOpenPanel: () -> Unit = {},
    onOpenMola: () -> Unit = {},
    /**
     * Ayarlar→Profiller (KALAN-4): Hermes ajan profili seçimi.
     *
     * Tur-4'te `default/ac/android` çipleri sohbet üst şeridinden çıkarıldı ve
     * seçim yalnız ☰ menüsünde kaldı — Ayarlar'da görünür bir giriş yoktu.
     * Bu satır aynı sayfayı (ProfileSheet) Ayarlar'dan da erişilebilir yapar.
     */
    onOpenProfiles: () -> Unit = {},
    /** Aktif Hermes profili adı — satırda görünür (boşsa "—"). */
    activeHermesProfile: String = "",
    /**
     * Ses hattı (voice_api) sağlık denemesi — `GET /health`.
     *
     * Askıya alınabilir (suspend) çünkü soğuk motor uyarısı olan bir kanal:
     * düğmeye basınca sonuç satırı dolar; ağ işi UI iş parçacığında koşmaz.
     *
     * Tur-12: dönüş **yapılandırılmış** ([VoiceStatusLogic.Probe]) — durum
     * satırı motor motor renklendirilir, canlı yenileme aynı yolu kullanır ve
     * "Şimdi dene" motor kapalıysa 'Isıt' ipucunu gösterir.
     */
    onVoiceProbe: suspend () -> VoiceStatusLogic.Probe = { VoiceStatusLogic.Probe() },
    /** Tur-12: `Isıt` — seçili motoru kısa sabit cümleyle ön-yükler. */
    onVoiceWarm: (VoiceSpeakLogic.Engine) -> Unit = {},
    /** Tur-12: motor seçimi değişti — eski "Hazır ✓" işareti sıfırlanır. */
    onVoiceWarmReset: (VoiceSpeakLogic.Engine) -> Unit = {},
    /** Tur-12: `Isıt` durum makinesi (MainActivity'den akış olarak gelir). */
    voiceWarmState: VoiceStatusLogic.WarmState = VoiceStatusLogic.WarmState(),
    /**
     * Tur-21: yerel TTS (Piper) indirme durum makinesi — Ayarlar kartı bu
     * akışı çizer (yoksa NotInstalled görünür, indirme/düzen yok sayılır).
     */
    localTtsState: LocalTtsLogic.State = LocalTtsLogic.State(),
    /** Tur-21: yerel modeli indir / yeniden dene. */
    onLocalTtsDownload: () -> Unit = {},
    /** Tur-21: yerel model disk durumunu yeniden tara (kart açılışında). */
    onLocalTtsRefresh: () -> Unit = {},
    /** Tur-21: yerel model dosyalarını sil (spec: Ayarlar'dan silme kapısı). */
    onLocalTtsDelete: () -> Unit = {},
    /**
     * Tur-21: sesli asistan yerel sağlık noktası — true = bağlı
     * (MainActivity [ChatViewModel.probeLocalHealth]'ten).
     */
    onLocalHealthProbe: suspend () -> LiveModelLogic.Health = { LiveModelLogic.Health.Unknown },
    /** Tur-21: son bilinen yerel sağlık (durum noktası başlangıcı). */
    localHealth: LiveModelLogic.Health = LiveModelLogic.Health.Unknown,
    /**
     * Tur-13: asistan rolü durumu — `RoleManager.getRoleHolders(ROLE_ASSISTANT)`.
     *
     * Saf katmanda hesaplanır ([AssistantModeLogic.roleStatus]); burada yalnız
     * satır çizilir. MainActivity her `onResume`da tazeler.
     */
    assistantRole: AssistantModeLogic.RoleStatus =
        AssistantModeLogic.RoleStatus(AssistantModeLogic.RoleState.None),
    /** "Hermes'i varsayılan asistan yap" — sistem rol diyaloğunu açar. */
    onMakeDefaultAssistant: () -> Unit = {},
    /** K22 — yedeklenebilir veriyi toplar (AppViewModel.yedekVerisi). */
    onYedekTopla: () -> com.hermes.mobile.data.YedekDosya = { com.hermes.mobile.data.YedekDosya(1) },
    /** K22 — yedeği seçilen çakışma politikasıyla cihaza uygular. */
    onYedekUygula: (com.hermes.mobile.data.YedekDosya, com.hermes.mobile.data.YedekModu) -> Unit = { _, _ -> },
) {
    var themeEditor by remember { mutableStateOf<HermesPalette?>(null) }
    var importOpen by remember { mutableStateOf(false) }
    var chatBackups by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf(false) }

    // Açık kategori; null ise kategori listesi gösteriliyor.
    var open by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf<SettingsCategory?>(null) }
    var showAdvanced by remember { mutableStateOf(false) }
    BackHandler(enabled = open != null) { open = null }

    val settingsList = androidx.compose.foundation.lazy.rememberLazyListState()
    LaunchedEffect(open) { settingsList.scrollToItem(0) }
    LazyColumn(
        Modifier.fillMaxSize().padding(horizontal = 16.dp),
        // FR-004 bosluk ritmi: kartlar arasi 8dp (tur18, eski 6dp).
        verticalArrangement = Arrangement.spacedBy(8.dp),
        state = settingsList,
    ) {
        item {
            Row(
                Modifier.fillMaxWidth().padding(top = 12.dp, bottom = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (open != null) {
                    Icon(
                        Icons.AutoMirrored.Filled.ArrowBack,
                        contentDescription = S.back,
                        tint = HermesColors.TextSecondary,
                        modifier = Modifier
                            .size(34.dp)
                            .clickable { open = null }
                            .padding(end = 10.dp),
                    )
                }
                Text(
                    open?.let { catLabel(it) } ?: S.tabSettings,
                    color = HermesColors.TextPrimary,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Medium,
                )
            }
        }

        if (open == null) {
            SettingsGroups.destinations.forEach { (group, categories) ->
                item(key = "group-${group.name}") { Header(when(group) {
                    SettingsGroup.Everyday -> S.t2("Günlük kullanım", "Everyday")
                    SettingsGroup.Assistant -> S.t2("Ses ve asistan", "Voice and assistant")
                    SettingsGroup.Connections -> S.t2("Bağlantılar ve cihazlar", "Connections and devices")
                    SettingsGroup.Privacy -> S.t2("Gizlilik ve veriler", "Privacy and data")
                    SettingsGroup.Advanced -> S.t2("Gelişmiş", "Advanced")
                }) }
                if (group != SettingsGroup.Advanced || showAdvanced) {
                    items(categories, key = { it.name }) { cat ->
                        androidx.compose.material3.ListItem(
                            headlineContent = { Text(catLabel(cat)) },
                            supportingContent = { Text(catHint(cat)) },
                            trailingContent = { Icon(Icons.AutoMirrored.Filled.ArrowForward, null) },
                            modifier = Modifier.clickable { open = cat },
                            colors = androidx.compose.material3.ListItemDefaults.colors(containerColor = HermesColors.SurfaceDim),
                        )
                    }
                }
                if (group == SettingsGroup.Connections) item(key = "mola-panel") {
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        androidx.compose.material3.ListItem(
                        headlineContent = { Text(S.t2("Mola · araçlarım", "Mola · my cars")) },
                            supportingContent = { Text(S.t2("Android Auto, tam ekran sürüş kipi ve kayıtlı araçlar", "Android Auto, full-screen driving mode and saved cars")) },
                            trailingContent = { Icon(Icons.AutoMirrored.Filled.ArrowForward, null) },
                            modifier = Modifier.clickable(onClick = onOpenMola),
                            colors = androidx.compose.material3.ListItemDefaults.colors(containerColor = HermesColors.SurfaceDim),
                        )
                        SwitchRow(
                            S.t2("Mola · sade araç paneli", "Mola · compact car panel"),
                            S.t2("Video, oyun ve yansıtma menülerini gizler. Android Auto'nun sürüş izinlerini değiştirmez.", "Hides video, games and mirroring menus. Does not change Android Auto driving permissions."),
                            settings.molaFullScreenDriving,
                        ) { v -> onUpdate { it.copy(molaFullScreenDriving = v) } }
                        SwitchRow(
                            S.t2("Yansıtma — sürerken durdur", "Mirror — pause while driving"),
                            S.t2(
                                "Açıkken araç ~5 km/sa üstüne çıkınca telefon ekranı yansıtması kesilir. Kapatırsan hareket halinde de kesintisiz yansıtır.",
                                "When on, mirroring stops above ~5 km/h. Turn off to keep mirroring continuously while moving.",
                            ),
                            settings.mirrorPauseWhileDriving,
                        ) { v -> onUpdate { it.copy(mirrorPauseWhileDriving = v) } }
                    }
                }
            }
            item { TextButton(onClick = { showAdvanced = !showAdvanced }) {
                Text(S.t2(if (showAdvanced) "Geliştirici ayarlarını gizle" else "Geliştirici ayarlarını göster", if (showAdvanced) "Hide developer settings" else "Show developer settings"))
            } }
            item {
                Box(
                    modifier = Modifier.fillMaxWidth().padding(top = 16.dp, bottom = 8.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = "Hermes Mobil v${com.hermes.mobile.BuildConfig.VERSION_NAME} (${com.hermes.mobile.BuildConfig.VERSION_CODE})",
                        style = MaterialTheme.typography.bodySmall,
                        color = HermesColors.TextFaint,
                    )
                }
            }
            item { Spacer(Modifier.height(24.dp)) }
        }

        // ── Görünüm ──────────────────────────────────────────────────
        if (open == SettingsCategory.Appearance) {

            item {
                ThemeRow(
                    themes = BUILTIN_THEMES + customThemes,
                    selectedId = settings.themeId,
                    onSelect = { id -> onUpdate { it.copy(themeId = id) } },
                    onEdit = { themeEditor = it },
                )
            }

            item {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    SmallButton("Yeni tema") {
                        themeEditor = ((BUILTIN_THEMES + customThemes).firstOrNull { it.id == settings.themeId }
                            ?: BUILTIN_THEMES.first())
                            .copy(id = "ozel-${System.currentTimeMillis() % 100000}", label = "Kendi temam")
                    }
                    SmallButton(S.t2("İçe aktar", "Import")) { importOpen = true }
                }
            }

            item {
                SwitchRow(
                    S.t2("Sunucu temasını takip et", "Follow the server theme"),
                    S.t2("Hermes bir skin uyguladığında telefon da değişsin", "When Hermes applies a skin, the phone follows"),
                    settings.followServerSkin,
                ) { v -> onUpdate { it.copy(followServerSkin = v) } }
            }

            item {
                SliderRow(
                    S.t2("Yazı boyutu", "Text size"),
                    "%${(settings.fontScale * 100).toInt()}",
                    settings.fontScale,
                    0.85f..1.4f,
                ) { v -> onUpdate { it.copy(fontScale = v) } }
            }

            item {
                ChoiceRow(
                    S.t2("Bot Maskot Animasyonları", "Bot Mascot Animations"),
                    listOf(
                        "normal" to S.t2("Normal (Canlı bakış, göz kırpma, nefes)", "Normal (Live gaze, blink, breath)"),
                        "light" to S.t2("Hafif (Yalnızca durum değişimleri)", "Light (Status changes only)"),
                        "off" to S.t2("Kapalı (Statik Haribo / Pil Tasarrufu)", "Off (Static Haribo / Battery Saver)"),
                    ),
                    settings.botAnimationMode,
                ) { v -> onUpdate { it.copy(botAnimationMode = v) } }
            }

            // ── Canlı ses ────────────────────────────────────────────────
        }

        if (open == SettingsCategory.Live) {
    item { Header(S.t2("Canlı ses ve görüntü", "Live voice and vision")) }

            item {
                ChoiceRow(
                    S.t2("Kişilik", "Personality"),
                    BUILTIN_PERSONAS.map { it.id to it.label },
                    settings.personaId,
                ) { v -> onUpdate { it.copy(personaId = v, customPersona = "") } }
            }

            item {
                TextRow(
                    S.t2("Kendi yönergen", "Your own instruction"),
                    S.t2("Boş bırakırsan yukarıdaki kişilik kullanılır", "Leave empty to use the personality above"),
                    settings.customPersona,
                    minLines = 3,
                ) { v -> onUpdate { it.copy(customPersona = v) } }
            }

            if (!settings.emaEnabled) item {
                ChoiceRow(
                    "Ses karakteri",
                    LIVE_VOICES.map { it to it },
                    settings.liveVoice,
                ) { v -> onUpdate { it.copy(liveVoice = v) } }
            }

            item {
                // Anahtarla erişilebilen bidi (canlı ses) modelleri —
                // 2026-07-30'da models.list ile doğrulandı.
                LiveModelRow(settings.liveModel) { v ->
                    onUpdate { it.copy(liveModel = v) }
                }
            }

            // ── Sesli asistan beyni (tur-21 model seçici) ─────────────────
            // Segment: [Yerel düğüm] [Gemini]. Seçim kalıcı (AppSettings).
            // Yerel seçiliyken durum noktası GERÇEK health-check ile dolar;
            // koparsa hata tooltip'i net — sessiz Gemini geçişi YOK (kilit).
            item {
                var localHealthState by remember(localHealth) {
                    mutableStateOf(localHealth)
                }
                val localScope = rememberCoroutineScope()
                val selected = LiveModelLogic.Provider.fromId(settings.liveProvider)
                HermesCard(Modifier.fillMaxWidth()) {
                    Text(
                        S.t2("Sesli asistan beyni", "Voice assistant brain"),
                        color = HermesColors.TextPrimary,
                        fontSize = 14.sp,
                    )
                    Text(
                        S.t2(
                            "Yerel seçimde sohbet yerel düğümden geçer; bağlantı koparsa " +
                                "hata gösterilir, sessiz Gemini'ye DÖNÜLMEZ.",
                            "When local is selected chat goes through the local node; on disconnect an " +
                                "error is shown — there is NO silent switch to Gemini.",
                        ),
                        color = HermesColors.TextMuted,
                        fontSize = 11.sp,
                        lineHeight = 15.sp,
                    )
                    Spacer(Modifier.height(8.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        LiveModelLogic.options(::tr).forEach { (id, label) ->
                            val on = selected.id == id
                            Box(
                                Modifier
                                    .weight(1f)
                                    .background(
                                        if (on) HermesColors.Midground else HermesColors.SurfaceDim,
                                        RoundedCornerShape(9.dp),
                                    )
                                    .clickable {
                                        onUpdate { s -> s.copy(liveProvider = id) }
                                    }
                                    .padding(vertical = 10.dp),
                                contentAlignment = Alignment.Center,
                            ) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    if (id == LiveModelLogic.Provider.YEREL.id) {
                                        Box(
                                            Modifier
                                                .size(7.dp)
                                                .background(
                                                    when (LiveModelLogic.dotColor(localHealthState)) {
                                                        "green" -> HermesColors.Online
                                                        "red" -> HermesColors.Danger
                                                        else -> HermesColors.Offline
                                                    },
                                                    CircleShape,
                                                ),
                                        )
                                        Spacer(Modifier.width(6.dp))
                                    }
                                    Text(
                                        label,
                                        color = if (on) HermesColors.Background else HermesColors.TextSecondary,
                                        fontSize = 13.sp,
                                    )
                                }
                            }
                        }
                    }
                    Spacer(Modifier.height(6.dp))
                    Text(
                        LiveModelLogic.healthLabel(localHealthState, ::tr),
                        color = HermesColors.TextFaint,
                        fontSize = 10.sp,
                    )
                    // Adres satırı + sağlık taraması.
                    TextRow(
                        S.t2("Yerel LLM adresi", "Local LLM address"),
                        S.t2(
                            "Yerel düğüm örneği: http://192.168.140.20:8888",
                            "Local node example: http://192.168.140.20:8888",
                        ),
                        settings.localLlmUrl,
                    ) { v ->
                        onUpdate { s -> s.copy(localLlmUrl = v.trim(), liveProvider = s.liveProvider) }
                        localHealthState = LiveModelLogic.Health.Unknown
                    }
                    Row(
                        Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.End,
                    ) {
                        Text(
                            S.t2("Sağlığı denetle", "Check health"),
                            color = HermesColors.Midground,
                            fontSize = 12.sp,
                            modifier = Modifier
                                .clickable {
                                    localScope.launch {
                                        localHealthState = onLocalHealthProbe()
                                    }
                                }
                                .padding(6.dp),
                        )
                    }
                }
            }

            // ── Sesli mesaj (tur-11) ──────────────────────────────────────
            // Kayıt (bas-konuş) + sesli okuma: uç `voice_api` (8174 / dış /voice-api).
        }
        if (open == SettingsCategory.Voice) {
            item { Header(S.t2("Ses motoru ve indirme", "Speech engine and downloads")) }
            item { EmaSettingsCard(settings, onUpdate) }
            item { Header(S.t2("Sohbet mesajlarını seslendirme", "Reading chat messages")) }

            item {
                ChoiceRow(
                    S.t2("Seslendirme motoru", "Speech engine"),
                    if (settings.emaEnabled) listOf("ema" to "EMA Lightning") else VoiceSpeakLogic.engineOptions(::tr).filterNot { it.first == "ema" },
                    if (settings.emaEnabled) "ema" else VoiceSpeakLogic.Engine.fromId(settings.voiceEngine).id,
                ) { v ->
                    onUpdate { it.copy(voiceEngine = v) }
                    // Tur-12: motor değişti — eski motora ait "Hazır ✓" kalmasın.
                    onVoiceWarmReset(VoiceSpeakLogic.Engine.fromId(v))
                }
            }

            item {
                Text(
                    VoiceSpeakLogic.engineHint(
                        VoiceSpeakLogic.Engine.fromId(settings.voiceEngine),
                        ::tr,
                    ),
                    color = HermesColors.TextMuted,
                    style = MaterialTheme.typography.labelSmall,
                    modifier = Modifier.padding(horizontal = 2.dp),
                )
            }

            item {
                SwitchRow(
                    S.t2("Metni otomatik gönder", "Send the transcript automatically"),
                    S.t2(
                        "Kapalıyken konuştuğun metin sohbet girdisine yazılır, " +
                            "göndermeden önce düzeltebilirsin.",
                        "When off, the transcript goes into the composer so you can fix it before sending.",
                    ),
                    settings.voiceAutoSend,
                ) { v -> onUpdate { it.copy(voiceAutoSend = v) } }
            }

            item {
                TextRow(
                    title = "voice_api",
                    detail = S.t2(
                        "boş bırakırsan sunucu adresinden türetilir: ev ağında :8174, " +
                            "dışarıda /voice-api",
                        "leave empty to derive it from the server address: :8174 on the " +
                            "home network, /voice-api externally",
                    ),
                    value = settings.voiceUrl,
                ) { v -> onUpdate { it.copy(voiceUrl = v.trim(), voiceLastOk = "") } }
            }

            item {
                // Tur-12: canlı durum (4,5 sn) + "Yenile" + "Şimdi dene" + "Isıt".
                // Tur-21: yerel motor seçiliyse ısıtma anlamsız — kart yalnız
                // bulut motorlarında Isıt düğmesini etkin çizer.
                VoiceStatusCard(
                    engine = VoiceSpeakLogic.Engine.fromId(settings.voiceEngine),
                    warm = voiceWarmState,
                    onProbe = onVoiceProbe,
                    onWarm = onVoiceWarm,
                ) { base -> onUpdate { it.copy(voiceLastOk = base) } }
            }

            // ── Yerel kadın sesi (tur-21) ─────────────────────────────────
            // İndirme durum kartı: ilerleme çubuğu + indirme/silme düğmeleri.
            // Yalnız yerel motor seçiliyken belirgin; her zaman erişilebilir.
            item {
                LaunchedEffect(Unit) { onLocalTtsRefresh() }
                HermesCard(Modifier.fillMaxWidth()) {
                    Text(
                        LocalTtsLogic.engineLabel(::tr),
                        color = HermesColors.TextPrimary,
                        fontSize = 14.sp,
                    )
                    Text(
                        LocalTtsLogic.statusLine(localTtsState, ::tr),
                        color = when (localTtsState.phase) {
                            LocalTtsLogic.Phase.Failed -> HermesColors.Danger
                            LocalTtsLogic.Phase.Ready -> HermesColors.Online
                            else -> HermesColors.TextMuted
                        },
                        fontSize = 12.sp,
                    )
                    if (localTtsState.phase == LocalTtsLogic.Phase.Downloading) {
                        Spacer(Modifier.height(6.dp))
                        LinearProgressIndicator(
                            progress = { (LocalTtsLogic.percent(localTtsState.doneBytes) / 100f).coerceIn(0f, 1f) },
                            modifier = Modifier.fillMaxWidth(),
                            color = HermesColors.Midground,
                            trackColor = HermesColors.SurfaceDim,
                        )
                    }
                    Spacer(Modifier.height(4.dp))
                    Text(
                        LocalTtsLogic.engineHint(::tr),
                        color = HermesColors.TextFaint,
                        fontSize = 10.sp,
                        lineHeight = 14.sp,
                    )
                    Spacer(Modifier.height(8.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        if (localTtsState.phase != LocalTtsLogic.Phase.Ready) {
                            OutlinedButton(
                                onClick = onLocalTtsDownload,
                                enabled = localTtsState.phase != LocalTtsLogic.Phase.Downloading,
                            ) {
                                Text(
                                    if (localTtsState.phase == LocalTtsLogic.Phase.Failed) {
                                        S.t2("Yeniden dene", "Retry")
                                    } else {
                                        S.t2("İndir (~63 MB)", "Download (~63 MB)")
                                    },
                                    fontSize = 12.sp,
                                )
                            }
                        }
                        if (localTtsState.phase == LocalTtsLogic.Phase.Ready) {
                            OutlinedButton(onClick = onLocalTtsDelete) {
                                Text(S.t2("Sil", "Delete"), fontSize = 12.sp)
                            }
                        }
                    }
                }
            }

            // ── Sohbet ───────────────────────────────────────────────────
            if (!settings.emaEnabled) item {
                Header(S.t2("Telefon asistanının sesi", "Phone assistant voice"))
                VoiceStudioCard(settings, onUpdate, localTtsState, onLocalTtsDownload)
            }
        }

        if (open == SettingsCategory.Chat) {
            item {
                SwitchRow(S.t2("Markdown biçimle", "Render markdown"), S.t2("Kapatırsan ham metin gösterilir", "Turn off to see raw text"), settings.renderMarkdown) { v ->
                    onUpdate { it.copy(renderMarkdown = v) }
                }
            }
            item {
                SwitchRow(S.t2("Düşünme bloğu açık gelsin", "Expand thinking blocks by default"), null, settings.expandThinking) { v ->
                    onUpdate { it.copy(expandThinking = v) }
                }
            }
            item {
                SwitchRow(S.t2("Araç kartları açık gelsin", "Expand tool cards by default"), null, settings.expandTools) { v ->
                    onUpdate { it.copy(expandTools = v) }
                }
            }
            item {
                SliderRow(
                    S.t2("Geçmişte yüklenecek mesaj", "Messages to load from history"),
                    "${settings.historyLimit}",
                    settings.historyLimit.toFloat(),
                    50f..500f,
                ) { v -> onUpdate { it.copy(historyLimit = v.toInt()) } }
            }
            item {
                SwitchRow(
                    S.t2("Sistem ve alt ajan faaliyetlerini ana akışta göster", "Show system and subagent activities in main feed"),
                    S.t2("Açılırsa tüm alt ajanlar, arka plan ve sistem oturumları bağımsız konu kartı olarak listelenir (Varsayılan: Kapalı)", "If enabled, all subagents, background and system sessions appear as separate cards (Default: Off)"),
                    settings.showSystemAndSubagentsInFeed,
                ) { v -> onUpdate { it.copy(showSystemAndSubagentsInFeed = v) } }
            }

            // ── Genel ────────────────────────────────────────────────────
        }

        if (open == SettingsCategory.General) {
            item {
                // Arayüz dili: cihaz dilini geçersiz kılmak isteyenler için.
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    listOf("" to S.t2("Cihaz dili", "Device"), "tr" to "Türkçe", "en" to "English")
                        .forEach { (code, label) ->
                            val on = settings.uiLang == code
                            Text(
                                label,
                                color = if (on) HermesColors.Background else HermesColors.TextSecondary,
                                style = MaterialTheme.typography.bodySmall,
                                modifier = Modifier
                                    .weight(1f)
                                    .background(
                                        if (on) HermesColors.Midground else HermesColors.SurfaceDim,
                                        MaterialTheme.shapes.medium,
                                    )
                                    .clickable { onUpdate { it.copy(uiLang = code) } }
                                    .padding(vertical = 11.dp),
                                textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                            )
                        }
                }
            }

            item {
                SwitchRow(
                    S.t2("Çıkarken onay iste", "Confirm before exiting"),
                    "Geri tuşuyla çıkarken \"Çıkılsın mı?\" diye sorulur",
                    settings.confirmExit,
                ) { v -> onUpdate { it.copy(confirmExit = v) } }
            }

            // ── Bakım ──────────────────────────────────────────────────
        }

        if (open == SettingsCategory.General) {
    item { Header(S.t2("Bakım", "Maintenance")) }
            if (activeProfile != null) {
                item {
                    MaintenanceCard(activeProfile)
                }
            } else {
                item {
                    HermesCard(Modifier.fillMaxWidth()) {
                        Text(
                            S.t2("Bağlı sunucu profili yok", "No connected server profile"),
                            color = HermesColors.TextMuted,
                            style = MaterialTheme.typography.bodySmall,
                        )
                    }
                }
            }
        }

        if (open == SettingsCategory.Server) {
            item {
                HermesCard(Modifier.fillMaxWidth().clickable(onClick = onOpenPanel)) {
                    Text(S.t2("Sunucu panosunu aç", "Open server dashboard"), color = HermesColors.TextPrimary)
                    Text(S.t2("Görevler, terminal ve sunucu durumu", "Tasks, terminal and server status"), color = HermesColors.TextMuted)
                }
            }

            // Sunucu/token girişi — ilk kurulum yolu. ConnectScreen'e gerçek
            // bağlantı (ölü kod değildi ama UI'dan erişilemiyordu; 2026-09-14
            // emülatör denetiminde kanıtlandı).
            item {
                HermesCard(Modifier.fillMaxWidth().clickable(onClick = onOpenServers)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(
                                S.t2("Sunucular", "Servers"),
                                color = HermesColors.TextPrimary, style = MaterialTheme.typography.bodyLarge,
                                fontWeight = FontWeight.Medium,
                            )
                            Text(
                                S.t2(
                                    if (activeProfile == null) "Sunucu adresi ve token ekle"
                                    else "${activeProfile.name} — profilleri ve tokeni yönet",
                                    if (activeProfile == null) "Add a server address and token"
                                    else "${activeProfile.name} — manage profiles and token",
                                ),
                                color = HermesColors.TextMuted, style = MaterialTheme.typography.bodySmall,
                            )
                        }
                        Icon(
                            Icons.AutoMirrored.Filled.ArrowForward,
                            contentDescription = null,
                            tint = HermesColors.TextFaint,
                        )
                    }
                }
            }
            item { ConnectionTestCard(activeProfile) }
            // M1c: HTTP ping'in ötesi — gerçek WS oturumu (fresh + resume).
            item { WsSessionTestCard(activeProfile) }
            item { Header(S.t2("Spark izleme", "Spark monitoring")) }
            item {
                SwitchRow(
                    S.t2("DGX Spark panelini göster", "Show the DGX Spark panel"),
                    "Sunucu düğümlerinin GPU/CPU/bellek durumu Pano'da görünür",
                    settings.sparkEnabled,
                ) { v -> onUpdate { it.copy(sparkEnabled = v) } }
            }
            if (settings.sparkEnabled) {
                item {
                    TextRow(
                        title = "sparkDash",
                        detail = S.t2(
                            "boş bırakırsan sunucu adresinin 5555 portu kullanılır",
                            "leave empty to use port 5555 of the server address",
                        ),
                        value = settings.sparkUrl,
                    ) { v -> onUpdate { it.copy(sparkUrl = v.trim()) } }
                }
            }

            // ── Telefon denetimi ─────────────────────────────────────────
        }

        if (open == SettingsCategory.Phone) {
            item {
                SwitchRow(
                    S.t2("Sesli asistan telefonu kullanabilsin",
                        "Let the voice assistant use the phone"),
                    S.t2(
                        "Canlı seste model kendiliğinden uygulama açabilir, yol tarifi " +
                            "başlatabilir. Yazarak verdiğin komutlar bu ayardan bağımsız " +
                            "çalışır — yazmak zaten açık istektir.",
                        "In live voice the model can open apps and start navigation on " +
                            "its own. Typed commands work regardless of this setting — " +
                            "typing is already an explicit request.",
                    ),
                    settings.phoneTools,
                ) { v -> onUpdate { it.copy(phoneTools = v) } }
            }

            item {
                SwitchRow(
                    S.t2("Ajan telefonu kullanabilsin", "Let the agent use the phone"),
                    S.t2(
                        "Telefon sunucuya giden bir bağlantı açar; cron'dan, " +
                            "Telegram'dan ya da terminalden çalışan ajan da telefon " +
                            "araçlarını çağırabilir. \"Sabah 8'de bildirimlerimi oku\" " +
                            "gibi şeyler ancak bununla olur. Açıkken kalıcı bir " +
                            "bildirim durur — bu kanal gizli çalışmamalı.",
                        "The phone opens an outbound connection, so an agent running " +
                            "from cron, Telegram or the terminal can call phone tools " +
                            "too. \"Read me my notifications at 8am\" only works with " +
                            "this on. A persistent notification stays up while it is — " +
                            "this channel should never run hidden.",
                    ),
                    settings.agentMayUsePhone,
                ) { v -> onUpdate { it.copy(agentMayUsePhone = v) } }
            }
            if (settings.agentMayUsePhone) {
                item {
                    SwitchRow(
                        S.t2("Yalnız okuma", "Read-only"),
                        S.t2(
                            "Ajan telefonu görebilir ama değiştiremez — bildirimler, " +
                                "takvim, konum, rehber, pil. Kapatırsan uygulama açma, " +
                                "yol tarifi, sayaç, bildirim gösterme gibi eylemler de " +
                                "açılır. Geri alınamaz hiçbir eylem yok: arama " +
                                "çeviriciyi açar, SMS taslak kalır.",
                            "The agent can see the phone but not change it — " +
                                "notifications, calendar, location, contacts, battery. " +
                                "Turn it off to also allow opening apps, navigation, " +
                                "timers and notifications. Nothing irreversible is " +
                                "included: dialling opens the dialer, SMS stays a draft.",
                        ),
                        settings.agentReadOnly,
                    ) { v -> onUpdate { it.copy(agentReadOnly = v) } }
                }
            }

            item { ArtemisCard(settings, onUpdate) }


            // Tam kontrol her zaman görünür (önceden "Ajan telefonu
            // kullanabilsin" kapalıyken gizliydi → "tam kontrol yok").
            item {
                SwitchRow(
                    S.t2("Ajan mesajlara yanıt verebilsin", "Agent may reply to chats"),
                    S.t2(
                        "WhatsApp/Telegram/SMS'e bildirimden yanıt (Android Auto'nun yolu). Hermes, " +
                            "Telegram'dan ya da araçtan \"Ali'ye geliyorum yaz\" dediğinde gönderir. " +
                            "Kişi belirsizse göndermez, sorar. Uygulamada kendin yazdığın komut bu " +
                            "ayar olmadan da çalışır. Bildirim erişimi gerekir.",
                        "Reply to WhatsApp/Telegram/SMS through the notification (the Android Auto way). " +
                            "Hermes sends when you ask from Telegram or the car. Ambiguous names are never " +
                            "guessed. Commands you type in the app work without this. Needs notification access.",
                    ),
                    settings.agentMayReply,
                ) { v ->
                    onUpdate {
                        if (v) it.copy(agentMayReply = true, agentMayUsePhone = true, agentReadOnly = false)
                        else it.copy(agentMayReply = false)
                    }
                }
            }
            item {
                FullControlRow(
                    on = settings.fullControl && settings.agentMayUsePhone && !settings.agentReadOnly,
                    onToggle = { v -> onUpdate { it.withFullControl(v) } },
                )
            }

            if (settings.agentMayUsePhone) {
                item { BridgeStatusRow() }
            }

            item { Spacer(Modifier.height(10.dp)) }
            item {
                // K2 — birleşik telefon sağlığı taraması (phone-harness doctor deseni).
                DoctorCard(
                    shizukuState = shizukuState,
                    onRequestShizuku = onRequestShizuku,
                    onOpenServers = onOpenServers,
                )
            }
            item { Spacer(Modifier.height(10.dp)) }
            item { ReadAccessRows() }
            item { Spacer(Modifier.height(10.dp)) }

            item {
                ShizukuRow(
                    enabled = settings.shizukuEnabled,
                    state = shizukuState,
                    onToggle = { v -> onUpdate { it.copy(shizukuEnabled = v) } },
                    onRequestPermission = onRequestShizuku,
                )
            }

            // ── Telefon asistanı (tur-13) ────────────────────────────────
        }

        if (open == SettingsCategory.Assistant) {
            item { Header(S.t2("Jarvis — sesli asistan", "Jarvis — voice assistant")) }

            // V3: Google yerine Hermes. Asistan hareketi ekranı kaplamayan
            // Jarvis panelini açar; kurulum + deneme tek kartta.
            item {
                HermesCard(Modifier.fillMaxWidth().clickable(onClick = onOpenProfiles)) {
                    Text(S.t2("Ajan profili", "Agent profile"), color = HermesColors.TextPrimary)
                    Text(activeHermesProfile.ifBlank { S.t2("Kişilik ve araç seti seç", "Choose persona and tools") }, color = HermesColors.TextMuted)
                }
            }
            item { JarvisSetupCard(role = assistantRole, onMakeDefault = onMakeDefaultAssistant) }
            item { JarvisBehaviorCard(settings, onUpdate) }

            item { WakeWordCard(settings, onUpdate) }

            item { Header(S.t2("Uygulama içi asistan kipi", "In-app assistant mode")) }
            item {
                SwitchRow(
                    S.t2("Asistan yanıtını otomatik oku", "Read the assistant reply aloud"),
                    S.t2(
                        "Hermes varsayılan asistan DEĞİLKEN kullanılan eski kip: sohbet açılır, " +
                            "bas-konuş ile sorulan sorunun yanıtı kendiliğinden okunur.",
                        "The older mode used while Hermes is NOT the default assistant: chat opens " +
                            "and the reply to a push-to-talk question is read out automatically.",
                    ),
                    settings.assistantAutoRead,
                ) { v -> onUpdate { it.copy(assistantAutoRead = v) } }
            }

            // ── Sağlayıcılar ─────────────────────────────────────────────
        }

        if (open == SettingsCategory.Providers) {
            item {
                ProvidersScreen(
                    providers = botRosterProviders,
                    onLoad = onBotModelsLoad,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }

        // ── Gizlilik ─────────────────────────────────────────────────
        if (open == SettingsCategory.Privacy) {
            item {
                SwitchRow(
                    S.t2("Biyometrik kilit", "Biometric lock"),
                    S.t2("Uygulama açılışında parmak izi / yüz sorulsun", "Ask for fingerprint / face on launch"),
                    settings.biometricLock,
                ) { v -> onUpdate { it.copy(biometricLock = v) } }
            }
            item {
                SwitchRow(S.t2("Tokeni gizli göster", "Mask the token"), null, settings.maskToken) { v ->
                    onUpdate { it.copy(maskToken = v) }
                }
            }

            // ── Bağlantı ─────────────────────────────────────────────────
        }

        if (open == SettingsCategory.Server) {
    item { Header(S.t2("Bağlantı", "Connection")) }
            item {
                SliderRow(
                    S.t2("Durum yenileme", "Status refresh"),
                    S.t2("${settings.pollSeconds} sn", "${settings.pollSeconds} s"),
                    settings.pollSeconds.toFloat(),
                    5f..60f,
                ) { v -> onUpdate { it.copy(pollSeconds = v.toInt()) } }
            }
            item {
                SliderRow(
                    S.t2("Canlı oturum yenileme", "Live session refresh"),
                    S.t2("${settings.livePollSeconds} sn", "${settings.livePollSeconds} s"),
                    settings.livePollSeconds.toFloat(),
                    3f..30f,
                ) { v -> onUpdate { it.copy(livePollSeconds = v.toInt()) } }
            }

            // ── Bildirimler ──────────────────────────────────────────────
        }

        if (open == SettingsCategory.Privacy) {
    item { Header(S.t2("Bildirimler", "Notifications")) }
            item {
                SwitchRow(S.t2("Cron bitince", "When a cron job ends"), null, settings.notifyCron) { v ->
                    onUpdate { it.copy(notifyCron = v) }
                }
            }
            item {
                SwitchRow(S.t2("Hata olunca", "When an error happens"), null, settings.notifyErrors) { v ->
                    onUpdate { it.copy(notifyErrors = v) }
                }
            }
            item {
                SwitchRow(S.t2("Onay istendiğinde", "When approval is requested"), null, settings.notifyApprovals) { v ->
                    onUpdate { it.copy(notifyApprovals = v) }
                }
            }

            // ── Geliştirici ──────────────────────────────────────────────
        }

        // ── K18B-G3: MERKEZİ ONAY KUTUSU — "Senin onayın bekleniyor" listesi.
        if (open == SettingsCategory.OnayMerkezi) {
            item {
                ApprovalsScreen(
                    onAnswer = onApprovalAnswer,
                    scrollable = false,
                )
            }
        }

        // ── K18B-G1: KALICI BOT KİMLİKLERİ — roster kartları (pin/duplicate,
        // "bu botla devam et" aynı profil+modeli geri seçer).
        if (open == SettingsCategory.Botlarim) {
            item {
                BotRosterScreen(
                    profiles = botRosterProfiles,
                    providers = botRosterProviders,
                    onContinue = onBotContinue,
                    onLoadModels = onBotModelsLoad,
                    scrollable = false,
                )
            }
        }

        if (open == SettingsCategory.Yedekleme) {
            item {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    androidx.compose.material3.FilterChip(selected=!chatBackups,onClick={chatBackups=false},label={Text(S.t2("Uygulama ayarları", "App settings"))})
                    androidx.compose.material3.FilterChip(selected=chatBackups,onClick={chatBackups=true},label={Text(S.t2("Seçili sohbetler", "Selected chats"))})
                }
            }
            if (chatBackups) item { ConversationBackupPanel(activeProfile) }
            else item { YedeklemePanel(onTopla=onYedekTopla,onUygula=onYedekUygula) }
        }

        if (open == SettingsCategory.Developer) {
            item {
                SwitchRow(S.t2("Ham WS olaylarını göster", "Show raw WS events"), null, settings.showRawEvents) { v ->
                    onUpdate { it.copy(showRawEvents = v) }
                }
            }
            item {
                SwitchRow(
                    S.t2("Tanıtım kipi (adları maskele)", "Demo mode (mask names)"),
                    S.t2(
                        "Oturum başlıkları, cron işleri, beceriler, MCP sunucuları, " +
                            "dosya ve makine adları görüntüde takma adla gösterilir. " +
                            "Ekran görüntüsü ya da video paylaşacaksan aç — ölçtük, " +
                            "14 ekranın 9'u gerçek veri gösteriyor. Yalnız görüntüyü " +
                            "değiştirir, sunucuya giden istekler etkilenmez.",
                        "Session titles, cron jobs, skills, MCP servers, file and " +
                            "machine names are shown under aliases. Turn this on " +
                            "before sharing screenshots or video — measured, 9 of 14 " +
                            "screens show real data. Display only; requests to the " +
                            "server are unaffected.",
                    ),
                    settings.demoMask,
                ) { v -> onUpdate { it.copy(demoMask = v) } }
            }

            item { Spacer(Modifier.height(28.dp)) }
        }


    }

    themeEditor?.let { palette ->
        ThemeEditorDialog(
            palette = palette,
            exportText = onExportTheme(palette),
            onDismiss = { themeEditor = null },
            onSave = { onSaveTheme(it); onUpdate { s -> s.copy(themeId = it.id) }; themeEditor = null },
            onDelete = if (BUILTIN_THEMES.none { it.id == palette.id }) {
                { onDeleteTheme(palette.id); themeEditor = null }
            } else null,
        )
    }

    if (importOpen) {
        ImportThemeDialog(
            onDismiss = { importOpen = false },
            onImport = { text ->
                val err = onImportTheme(text)
                if (err == null) importOpen = false
                err
            },
        )
    }
}

// ── Parçalar ─────────────────────────────────────────────────────────

@Composable
private fun Header(text: String) {
    Text(
        text,
        color = HermesColors.Midground,
        style = MaterialTheme.typography.bodySmall,
        fontWeight = FontWeight.Medium,
        modifier = Modifier.padding(top = 18.dp, bottom = 4.dp),
    )
}

@Composable
private fun SwitchRow(title: String, detail: String?, value: Boolean, onChange: (Boolean) -> Unit) {
    HermesCard(Modifier.fillMaxWidth().clickable { onChange(!value) }) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(title, color = HermesColors.TextPrimary, style = MaterialTheme.typography.bodyMedium)
                detail?.let {
                    Text(it, color = HermesColors.TextMuted, style = MaterialTheme.typography.labelSmall)
                }
            }
            Switch(checked = value, onCheckedChange = onChange)
        }
    }
}

/**
 * Tur-12 — "Ses ucu durumu" kartı: **canlı** durum + `Yenile` + `Şimdi dene` + `Isıt`.
 *
 * Kullanıcı bildirimi: durum sabit kalıyordu; motor kapalıyken "kapalı" yazıyor,
 * yükleme süreci / ne zaman hazır olacağı görünmüyordu. Çözüm:
 *  - Kart **ekranda görünürken** `/health` [VoiceStatusLogic.REFRESH_MS] (4,5 sn)
 *    aralıkla yenilenir; kart LazyColumn'dan düşünce (bölüm kapanınca ya da
 *    aşağı kaydırılınca) canlı döngü kendiliğinden durur — görünmeyen bölüm
 *    için boşuna soket açılmaz.
 *  - Durum satırı **yapılandırılmış ve renkli**:
 *    `Metinleştirme: açık · Kahya: kapalı · Kadın: kapalı · Chatterbox: kapalı`
 *    (açık = yeşil [HermesColors.Online], kapalı = gri [HermesColors.Offline]).
 *  - `Isıt` yalnız seçili motor KAPALIYSA görünür; kısa sabit cümleyle
 *    `/synthesize` çağırıp motoru ön-yükler (durum: `Isıt → Isıtılıyor… (~2-3 dk)
 *    → Hazır ✓`; tavan [VoiceStatusLogic.WARM_TIMEOUT_MS] = 420 sn).
 *  - Isıtma durumu **denetleyicide** yaşar ([warm]): kullanıcı bölümden çıksa da
 *    yükleme sürer, geri döndüğünde "Hazır ✓" görünür.
 */
@Composable
private fun VoiceStatusCard(
    engine: VoiceSpeakLogic.Engine,
    warm: VoiceStatusLogic.WarmState,
    onProbe: suspend () -> VoiceStatusLogic.Probe,
    onWarm: (VoiceSpeakLogic.Engine) -> Unit,
    onBase: (String) -> Unit = {},
) {
    val scope = rememberCoroutineScope()
    var probe by remember { mutableStateOf<VoiceStatusLogic.Probe?>(null) }
    /** Hangi düğme koşuyor: "" (canlı) · "yenile" · "dene". */
    var busy by remember { mutableStateOf("") }
    /** Üst üste istek olmasın (canlı döngü + elle düğme). */
    var inFlight by remember { mutableStateOf(false) }
    /** "Şimdi dene" en az bir kez basıldı mı — kapalı motor ipucu için. */
    var probed by remember { mutableStateOf(false) }
    var probes by remember { androidx.compose.runtime.mutableIntStateOf(0) }

    suspend fun refresh(which: String) {
        if (inFlight) return
        inFlight = true
        busy = which
        val p = try {
            onProbe()
        } catch (e: CancellationException) {
            busy = ""; inFlight = false
            throw e
        } catch (e: Exception) {
            VoiceStatusLogic.Probe(
                error = e.message ?: tr("Ses ucuna ulaşılamadı", "Voice endpoint unreachable"),
            )
        }
        probe = p
        probes++
        if (p.base.isNotBlank()) onBase(p.base)
        if (which == "dene") probed = true
        busy = ""
        inFlight = false
    }

    // Canlı yenileme: kart ekranda olduğu sürece 4,5 sn'de bir.
    LaunchedEffect(Unit) {
        while (isActive) {
            refresh("")
            delay(VoiceStatusLogic.REFRESH_MS)
        }
    }

    // Isıtma bitti: durum satırı hemen tazelenir (motor artık "açık" görünür).
    LaunchedEffect(warm.phase, warm.engineId) {
        if (warm.phase == VoiceStatusLogic.WarmPhase.Ready) refresh("")
    }

    val onColor = HermesColors.Online
    val offColor = HermesColors.Offline
    val labelColor = HermesColors.TextMuted
    val sepColor = HermesColors.TextFaint
    val chips = probe?.health?.let { VoiceStatusLogic.chips(it, ::tr) }
    val knownClosed = probe?.health != null && !VoiceStatusLogic.engineOpen(probe?.health, engine)
    val warmReady = VoiceStatusLogic.warmReadyFor(warm, engine)

    HermesCard(Modifier.fillMaxWidth()) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                "Ses ucu durumu",
                color = HermesColors.TextPrimary,
                style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier.weight(1f),
            )
            if (inFlight) {
                CircularProgressIndicator(
                    Modifier.size(11.dp),
                    strokeWidth = 1.5.dp,
                    color = HermesColors.Midground,
                )
                Spacer(Modifier.width(6.dp))
            }
            Text(
                if (probes == 0) "yoklanıyor…"
                else "canlı · ${probes}. yoklama · 4,5 sn",
                color = HermesColors.TextFaint,
                style = MaterialTheme.typography.labelSmall,
            )
        }

        if (chips != null) {
            val line = buildAnnotatedString {
                chips.forEachIndexed { i, c ->
                    if (i > 0) withStyle(SpanStyle(color = sepColor)) { append(" · ") }
                    withStyle(SpanStyle(color = labelColor)) { append("${c.label}: ") }
                    withStyle(
                        SpanStyle(
                            color = if (c.on) onColor else offColor,
                            fontWeight = if (c.on) FontWeight.Medium else FontWeight.Normal,
                        ),
                    ) { append(VoiceStatusLogic.valueText(c, ::tr)) }
                }
            }
            Text(
                line,
                style = MaterialTheme.typography.bodySmall,
                modifier = Modifier.padding(top = 4.dp),
            )
        } else if (probe == null) {
            Text(
                "Motor durumu okunuyor…",
                color = HermesColors.TextMuted,
                style = MaterialTheme.typography.labelSmall,
                modifier = Modifier.padding(top = 3.dp),
            )
        }

        probe?.base?.takeIf { it.isNotBlank() }?.let {
            Text("Çalışan adres: $it", color = HermesColors.TextMuted, style = MaterialTheme.typography.labelSmall)
        }
        probe?.error?.let {
            Text(it, color = HermesColors.Danger, style = MaterialTheme.typography.labelSmall)
        }
        // "Şimdi dene" kapalı motor gördüyse: ısıtma ipucu (görev maddesi 3).
        if (probed && knownClosed && !warmReady && !warm.busy) {
            Text(
                VoiceStatusLogic.coldHint(::tr),
                color = HermesColors.Busy,
                style = MaterialTheme.typography.labelSmall,
            )
        }
        warm.message?.let {
            Text(
                it,
                color = if (warm.phase == VoiceStatusLogic.WarmPhase.Failed) HermesColors.Danger
                else HermesColors.TextSecondary,
                style = MaterialTheme.typography.labelSmall,
            )
        }

        Spacer(Modifier.height(7.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            SmallButton(if (busy == "yenile") "Yenileniyor…" else S.t2("Yenile", "Refresh")) {
                scope.launch { refresh("yenile") }
            }
            Spacer(Modifier.width(8.dp))
            SmallButton(if (busy == "dene") "Deneniyor…" else S.t2("Şimdi dene", "Test now")) {
                scope.launch { refresh("dene") }
            }
            // Isıt: yalnız motor kapalıyken görünür; ısıtma sürerken spinner
            // (düğme yok → çift tıklama imkânsız), bitince yeşil "Hazır ✓".
            if (warm.busy) {
                Spacer(Modifier.width(8.dp))
                CircularProgressIndicator(
                    Modifier.size(12.dp),
                    strokeWidth = 1.5.dp,
                    color = HermesColors.Midground,
                )
                Spacer(Modifier.width(7.dp))
                Text(
                    VoiceStatusLogic.warmLabel(warm, engine, ::tr),
                    color = HermesColors.TextSecondary,
                    style = MaterialTheme.typography.bodySmall,
                )
            } else if (warmReady) {
                Spacer(Modifier.width(10.dp))
                Text(
                    VoiceStatusLogic.warmLabel(warm, engine, ::tr),
                    color = HermesColors.Online,
                    style = MaterialTheme.typography.bodySmall,
                    fontWeight = FontWeight.Medium,
                )
            } else if (knownClosed || VoiceStatusLogic.warmVisible(probe, engine)) {
                Spacer(Modifier.width(8.dp))
                SmallButton(VoiceStatusLogic.warmLabel(warm, engine, ::tr)) { onWarm(engine) }
            }
        }
    }
}

@Composable
private fun SliderRow(
    title: String,
    valueLabel: String,
    value: Float,
    range: ClosedFloatingPointRange<Float>,
    onChange: (Float) -> Unit,
) {
    HermesCard(Modifier.fillMaxWidth()) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(title, color = HermesColors.TextPrimary, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
            Text(valueLabel, color = HermesColors.Midground, style = MaterialTheme.typography.bodyMedium)
        }
        Slider(value = value, onValueChange = onChange, valueRange = range)
    }
}

@Composable
private fun TextRow(
    title: String,
    detail: String?,
    value: String,
    minLines: Int = 1,
    onChange: (String) -> Unit,
) {
    HermesCard(Modifier.fillMaxWidth()) {
        Text(title, color = HermesColors.TextPrimary, style = MaterialTheme.typography.bodyMedium)
        detail?.let { Text(it, color = HermesColors.TextMuted, style = MaterialTheme.typography.labelSmall) }
        Spacer(Modifier.height(7.dp))
        OutlinedTextField(
            value = value,
            onValueChange = onChange,
            modifier = Modifier.fillMaxWidth(),
            minLines = minLines,
            textStyle = MaterialTheme.typography.bodyMedium.copy(color = HermesColors.TextSecondary),
        )
    }
}

@Composable
private fun ChoiceRow(
    title: String,
    options: List<Pair<String, String>>,
    selected: String,
    onSelect: (String) -> Unit,
) {
    HermesCard(Modifier.fillMaxWidth()) {
        Text(title, color = HermesColors.TextPrimary, style = MaterialTheme.typography.bodyMedium)
        Spacer(Modifier.height(8.dp))
        Row(
            Modifier.horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(7.dp),
        ) {
            options.forEach { (id, label) ->
                val on = id == selected
                Row(
                    Modifier
                        .background(
                            if (on) HermesColors.Midground else HermesColors.SurfaceDim,
                            MaterialTheme.shapes.large,
                        )
                        .clickable { onSelect(id) }
                        .padding(horizontal = 13.dp, vertical = 8.dp),
                ) {
                    Text(
                        label,
                        color = if (on) HermesColors.Background else HermesColors.TextSecondary,
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
            }
        }
    }
}

@Composable
private fun SmallButton(text: String, onClick: () -> Unit) {
    Row(
        Modifier
            .background(HermesColors.SurfaceDim, MaterialTheme.shapes.medium)
            .border(1.dp, HermesColors.BorderStrong, MaterialTheme.shapes.medium)
            .clickable(onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 9.dp),
    ) {
        Text(text, color = HermesColors.TextSecondary, style = MaterialTheme.typography.bodySmall)
    }
}

/** Tema şeridi — her tema kendi renkleriyle önizlenir. */
@Composable
private fun ThemeRow(
    themes: List<HermesPalette>,
    selectedId: String,
    onSelect: (String) -> Unit,
    onEdit: (HermesPalette) -> Unit,
) {
    Row(
        Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        themes.forEach { theme ->
            val on = theme.id == selectedId
            Column(
                Modifier
                    .width(96.dp)
                    .background(
                        theme.background.toColorOrNull() ?: HermesColors.Surface,
                        MaterialTheme.shapes.medium,
                    )
                    .border(
                        if (on) 2.dp else 1.dp,
                        if (on) HermesColors.Midground else HermesColors.Border,
                        MaterialTheme.shapes.medium,
                    )
                    .clickable { onSelect(theme.id) }
                    .padding(9.dp),
            ) {
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    listOf(theme.accent, theme.textSecondary, theme.border).forEach { hex ->
                        Box(
                            Modifier
                                .size(13.dp)
                                .background(hex.toColorOrNull() ?: HermesColors.Border, CircleShape)
                        )
                    }
                }
                Spacer(Modifier.height(8.dp))
                Text(
                    theme.label,
                    color = theme.textPrimary.toColorOrNull() ?: HermesColors.TextPrimary,
                    style = MaterialTheme.typography.labelSmall,
                    maxLines = 2,
                )
                Spacer(Modifier.height(6.dp))
                Text(
                    S.t2("düzenle", "edit"),
                    color = theme.textMuted.toColorOrNull() ?: HermesColors.TextMuted,
                    style = MaterialTheme.typography.labelSmall,
                    modifier = Modifier.clickable { onEdit(theme) },
                )
            }
        }
    }
}

/** Tema düzenleyici — her renk hex olarak girilir, canlı önizlenir. */
@Composable
private fun ThemeEditorDialog(
    palette: HermesPalette,
    exportText: String,
    onDismiss: () -> Unit,
    onSave: (HermesPalette) -> Unit,
    onDelete: (() -> Unit)?,
) {
    var draft by remember(palette.id) { mutableStateOf(palette) }
    val clipboard = LocalClipboardManager.current

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = HermesColors.Surface,
        titleContentColor = HermesColors.TextPrimary,
        textContentColor = HermesColors.TextSecondary,
        title = { Text(S.t2("Tema düzenle", "Edit theme")) },
        text = {
            Column(Modifier.fillMaxWidth()) {
                OutlinedTextField(
                    value = draft.label,
                    onValueChange = { draft = draft.copy(label = it) },
                    label = { Text("Ad") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                Spacer(Modifier.height(8.dp))

                // Üçlü: kararlı anahtar · görünen etiket · o anki değer.
                // Anahtar şart — bu alanlar önceden **görünen metne** göre
                // dallanıyordu (`when (label)`), yani etiketi çevirmek
                // düzenleyiciyi sessizce bozuyordu: İngilizce arayüzde hiçbir
                // dal eşleşmeyip her düzenleme kenarlığa yazılıyordu.
                val fields = listOf(
                    Triple("background", S.t2("Arka plan", "Background"), draft.background),
                    Triple("surface", S.t2("Yüzey", "Surface"), draft.surface),
                    Triple("accent", S.t2("Vurgu", "Accent"), draft.accent),
                    Triple("textPrimary", S.t2("Ana metin", "Primary text"), draft.textPrimary),
                    Triple("textSecondary", S.t2("İkincil metin", "Secondary text"), draft.textSecondary),
                    Triple("border", S.t2("Kenarlık", "Border"), draft.border),
                )
                Column(
                    Modifier.height(210.dp).verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    fields.forEach { (key, label, value) ->
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Box(
                                Modifier
                                    .size(20.dp)
                                    .background(
                                        value.toColorOrNull() ?: HermesColors.Border,
                                        MaterialTheme.shapes.extraSmall,
                                    )
                            )
                            Spacer(Modifier.width(8.dp))
                            OutlinedTextField(
                                value = value,
                                onValueChange = { v ->
                                    draft = when (key) {
                                        "background" -> draft.copy(background = v, surfaceDim = v)
                                        "surface" -> draft.copy(surface = v)
                                        "accent" -> draft.copy(accent = v)
                                        "textPrimary" -> draft.copy(textPrimary = v)
                                        "textSecondary" ->
                                            draft.copy(textSecondary = v, textMuted = v)
                                        else -> draft.copy(border = v, borderStrong = v)
                                    }
                                },
                                label = { Text(label, style = MaterialTheme.typography.labelSmall) },
                                singleLine = true,
                                textStyle = MonoTextStyle,
                                modifier = Modifier.weight(1f),
                            )
                        }
                    }
                }

                Spacer(Modifier.height(8.dp))
                Row(
                    Modifier
                        .clickable {
                            val currentExport = runCatching {
                                kotlinx.serialization.json.Json.encodeToString(HermesPalette.serializer(), draft)
                            }.getOrDefault(exportText)
                            clipboard.setText(AnnotatedString(currentExport))
                        }
                        .padding(vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(
                        Icons.Default.ContentCopy,
                        contentDescription = null,
                        tint = HermesColors.TextMuted,
                        modifier = Modifier.size(14.dp),
                    )
                    Spacer(Modifier.width(6.dp))
                    Text(S.t2("Temayı panoya kopyala", "Copy theme to clipboard"), color = HermesColors.TextMuted, style = MaterialTheme.typography.labelSmall)
                }
            }
        },
        confirmButton = {
            TextButton(onClick = { onSave(draft) }) {
                Text("Kaydet", color = HermesColors.Midground)
            }
        },
        dismissButton = {
            Row {
                onDelete?.let {
                    TextButton(onClick = it) { Text("Sil", color = HermesColors.Danger) }
                }
                TextButton(onClick = onDismiss) { Text("Kapat") }
            }
        },
    )
}

@Composable
private fun ImportThemeDialog(onDismiss: () -> Unit, onImport: (String) -> String?) {
    var text by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = HermesColors.Surface,
        titleContentColor = HermesColors.TextPrimary,
        textContentColor = HermesColors.TextSecondary,
        title = { Text(S.t2("Tema içe aktar", "Import theme")) },
        text = {
            Column {
                Text(
                    S.t2("Tema JSON'unu yapıştır.", "Paste the theme JSON."),
                    color = HermesColors.TextMuted,
                    style = MaterialTheme.typography.bodySmall,
                )
                Spacer(Modifier.height(8.dp))
                OutlinedTextField(
                    value = text,
                    onValueChange = { text = it; error = null },
                    modifier = Modifier.fillMaxWidth(),
                    minLines = 5,
                    maxLines = 8,
                    textStyle = MonoTextStyle,
                )
                error?.let {
                    Spacer(Modifier.height(6.dp))
                    Text(it, color = HermesColors.Danger, style = MaterialTheme.typography.labelSmall)
                }
            }
        },
        confirmButton = {
            TextButton(
                enabled = text.isNotBlank(),
                onClick = { error = onImport(text) },
            ) { Text("Aktar", color = HermesColors.Midground) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(S.t2("Vazgeç", "Cancel")) } },
    )
}




/** Ayar kategorileri — panonun bölüm listesiyle aynı desen. */
enum class SettingsCategory { Appearance, Voice, Live, Chat, General, Phone, Assistant, Server, Providers, Privacy, OnayMerkezi, Botlarim, Yedekleme, Developer }

/**
 * J1: "Bağlantıyı test et".
 *
 * J1 regresyonunda kullanıcı "sunucuya bağlanamıyorum" diyordu ama hangi
 * katmanın (token / adres / ağ / sunucu) bozuk olduğu görünmüyordu. Bu kart
 * gerçek bir HTTP çağrısı yapar ve sonucu tek satırda yazar:
 *   HTTP 200 · 43 ms · Bağlantı sağlam · model: glm-5.3
 *   HTTP 401 · 12 ms · Token reddedildi…
 *   TIMEOUT · 8000 ms · Sunucu zamanında yanıt vermedi…
 */
@Composable
private fun ConnectionTestCard(profile: com.hermes.mobile.data.ServerProfile?) {
    val scope = rememberCoroutineScope()
    var busy by remember { mutableStateOf(false) }
    var result by remember { mutableStateOf<com.hermes.mobile.data.ConnectionTest?>(null) }
    HermesCard(Modifier.fillMaxWidth()) {
        Column(
            Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Text(
                S.t2("Bağlantıyı test et", "Test connection"),
                color = HermesColors.TextPrimary,
                style = MaterialTheme.typography.bodyLarge,
                fontWeight = FontWeight.Medium,
            )
            Text(
                S.t2(
                    "Sunucuya gerçek bir HTTP çağrısı yapar: token, adres ve ağ ayrımını gösterir",
                    "Makes a real HTTP call: separates token, address and network problems",
                ),
                color = HermesColors.TextMuted,
                style = MaterialTheme.typography.bodySmall,
            )
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                OutlinedButton(
                    onClick = {
                        if (profile == null || busy) return@OutlinedButton
                        busy = true
                        result = null
                        scope.launch {
                            // Ağ çağrısı IO'da; UI askıda kalmaz.
                            result = com.hermes.mobile.data.HermesClient(profile).testConnection()
                            busy = false
                        }
                    },
                    enabled = profile != null && !busy,
                ) {
                    if (busy) {
                        CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
                        Spacer(Modifier.width(8.dp))
                    }
                    Text(S.t2("Test et", "Test"))
                }
                val r = result
                if (r != null) {
                    Text(
                        r.line(),
                        color = if (r.ok) HermesColors.Online else HermesColors.Danger,
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
            }
            if (profile == null) {
                Text(
                    S.t2("Önce bir sunucu ekleyin (adres + token).", "Add a server first (address + token)."),
                    color = HermesColors.TextFaint,
                    style = MaterialTheme.typography.bodySmall,
                )
            }
        }
    }
}

/**
 * M1c: "WS oturum testi".
 *
 * Sohbetin kullandığı yolun aynısını dener — HTTP ping'i değil:
 *   1) `/api/ws?token=…&fresh=1` ile soket açılır (`gateway.ready` beklenir)
 *   2) `session.create` → GERÇEK gateway oturumu (runtime + stored kimlik)
 *   3) soket kapatılır, `/api/ws?token=…&resume=<stored>` ile yeniden açılır
 *   4) `session.resume` → aynı oturuma dönüş
 *
 * `/api/ws` fresh/resume sorgu parametrelerini yok sayar (canlı denetim
 * 22.10.2026); gerçek bağ RPC ile kurulur. Kart bunu tek tek yazar, böylece
 * "fresh=1 yeter" yanılgısı ekranda da görünmez.
 *
 * İptal: koşan iş `cancel()` + `close()` ile durur; yarım soket bırakılmaz.
 */
@Composable
private fun WsSessionTestCard(profile: com.hermes.mobile.data.ServerProfile?) {
    val scope = rememberCoroutineScope()
    var job by remember { mutableStateOf<kotlinx.coroutines.Job?>(null) }
    var lines by remember { mutableStateOf<List<String>>(emptyList()) }
    val busy = job?.isActive == true
    HermesCard(Modifier.fillMaxWidth()) {
        Column(
            Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Text(
                S.t2("WS oturum testi", "WebSocket session test"),
                color = HermesColors.TextPrimary,
                style = MaterialTheme.typography.bodyLarge,
                fontWeight = FontWeight.Medium,
            )
            Text(
                S.t2(
                    "Yeni sohbet (?fresh=1) ve devam (?resume=id) yolunu gerçek gateway oturumuyla dener",
                    "Tests the new-chat (?fresh=1) and resume (?resume=id) paths against a real gateway session",
                ),
                color = HermesColors.TextMuted,
                style = MaterialTheme.typography.bodySmall,
            )
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                OutlinedButton(
                    onClick = {
                        val p = profile ?: return@OutlinedButton
                        if (busy) return@OutlinedButton
                        lines = emptyList()
                        job = scope.launch {
                            val gw = com.hermes.mobile.data.GatewayWsClient(p)
                            val out = mutableListOf<String>()
                            fun push(s: String) { out += s; lines = out.toList() }
                            try {
                                val t0 = System.currentTimeMillis()
                                push("1) ?fresh=1 ile soket açılıyor…")
                                gw.connect(fresh = true)
                                if (!gw.awaitOpen()) {
                                    val err = (gw.connection.value as? com.hermes.mobile.data.ConnectionState.Error)?.reason
                                    push("✗ soket açılmadı: ${err ?: "zaman aşımı"}")
                                    return@launch
                                }
                                push("✓ soket hazır (${System.currentTimeMillis() - t0} ms)")
                                val binding = gw.createSessionBinding(title = "M1c testi")
                                push("✓ session.create → runtime ${binding.runtimeId.take(10)}… · stored ${binding.storedId.take(10)}…")
                                gw.close()
                                val t1 = System.currentTimeMillis()
                                push("2) ?resume=${binding.storedId.take(10)}… ile yeniden açılıyor")
                                gw.connect(resumeId = binding.storedId)
                                if (!gw.awaitOpen()) {
                                    val err = (gw.connection.value as? com.hermes.mobile.data.ConnectionState.Error)?.reason
                                    push("✗ resume soketi açılmadı: ${err ?: "zaman aşımı"}")
                                    return@launch
                                }
                                val resumed = gw.resumeSession(binding.storedId)
                                push("✓ session.resume → ${resumed.take(10)}… (${System.currentTimeMillis() - t1} ms)")
                                push("Sonuç: yeni sohbet + devam yolu ÇALIŞIYOR")
                            } catch (e: kotlinx.coroutines.CancellationException) {
                                push("■ iptal edildi")
                                throw e
                            } catch (e: Exception) {
                                push("✗ ${e.message ?: e::class.simpleName}")
                            } finally {
                                runCatching { gw.close() }
                            }
                        }
                    },
                    enabled = profile != null && !busy,
                ) {
                    if (busy) {
                        CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
                        Spacer(Modifier.width(8.dp))
                    }
                    Text(S.t2("WS testi", "WS test"))
                }
                if (busy) {
                    TextButton(onClick = { job?.cancel() }) {
                        Text(S.t2("İptal", "Cancel"), color = HermesColors.Danger)
                    }
                }
            }
            if (lines.isNotEmpty()) {
                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    lines.forEach { line ->
                        Text(
                            line,
                            color = when {
                                line.startsWith("✗") -> HermesColors.Danger
                                line.startsWith("✓") -> HermesColors.Online
                                line.startsWith("■") -> HermesColors.TextMuted
                                else -> HermesColors.TextFaint
                            },
                            style = MaterialTheme.typography.bodySmall,
                        )
                    }
                }
            }
            if (profile == null) {
                Text(
                    S.t2("Önce bir sunucu ekleyin (adres + token).", "Add a server first (address + token)."),
                    color = HermesColors.TextFaint,
                    style = MaterialTheme.typography.bodySmall,
                )
            }
        }
    }
}

@Composable
private fun catLabel(c: SettingsCategory): String = when (c) {
    SettingsCategory.Appearance -> S.t2("Görünüm", "Appearance")
    SettingsCategory.Voice -> S.t2("Sesler ve ses motorları", "Voices and speech engines")
    SettingsCategory.Live -> S.t2("Canlı konuşma", "Live conversation")
    SettingsCategory.Chat -> S.t2("Sohbet", "Chat")
    SettingsCategory.General -> S.t2("Genel", "General")
    SettingsCategory.Phone -> S.t2("Telefon denetimi", "Phone control")
    SettingsCategory.Assistant -> S.t2("Varsayılan asistan", "Default assistant")
    SettingsCategory.Server -> S.t2("Bağlantı", "Connection")
    SettingsCategory.Providers -> S.t2("Sağlayıcılar", "Providers")
    SettingsCategory.Privacy -> S.t2("Gizlilik ve bildirim", "Privacy & notifications")
    // K18B-G3: merkezi onay kutusu — riskli ajan eylemleri tek listede.
    SettingsCategory.OnayMerkezi -> S.t2("Onay merkezi", "Approval center")
    // K18B-G1: kalıcı bot kimlikleri — roster kartları.
    SettingsCategory.Botlarim -> S.t2("Botlarım", "My bots")
    // K22: kişisel veri yedeği — export/import (tokensız).
    SettingsCategory.Yedekleme -> S.t2("Yedekle / Geri Yükle", "Backup / Restore")
    SettingsCategory.Developer -> S.t2("Geliştirici", "Developer")
}

@Composable
private fun catHint(c: SettingsCategory): String = when (c) {
    SettingsCategory.Appearance -> S.t2("Tema, yazı boyutu", "Theme, text size")
    SettingsCategory.Voice -> S.t2("EMA, telefon sesi, indirmeler ve seslendirme", "EMA, phone voices, downloads and speech")
    SettingsCategory.Live -> S.t2("Konuşma modeli, kişilik ve yerel bağlantı", "Conversation model, persona and local connection")
    SettingsCategory.Chat -> S.t2("Düşünme, araçlar, geçmiş", "Thinking, tools, history")
    SettingsCategory.General -> S.t2("Arayüz dili, çıkış onayı", "Interface language, exit confirmation")
    SettingsCategory.Phone -> S.t2("Sesli asistanın telefonu kullanması", "Letting voice use the phone")
    SettingsCategory.Assistant -> S.t2("Ajan profili, varsayılan asistan ve uyandırma", "Agent profile, default assistant and wake word")
    SettingsCategory.Server -> S.t2("Ev ve dış erişim, kayıtlı sunucular", "Home and remote access, saved servers")
    SettingsCategory.Providers -> S.t2("Bağlı hesaplar ve diğer sağlayıcılar", "Connected accounts and other providers")
    SettingsCategory.Privacy -> S.t2("Kilit, token, bildirimler", "Lock, token, notifications")
    SettingsCategory.OnayMerkezi -> S.t2("Senin onayın bekleniyor", "Waiting on your yes")
    SettingsCategory.Botlarim -> S.t2("Kalıcı bot kartları: ad, kişilik, model", "Persistent bot cards: name, personality, model")
    SettingsCategory.Yedekleme -> S.t2("Kişisel veriyi tek JSON'a yedekle (token yedeklenmez)", "Back up personal data to one JSON (no tokens)")
    SettingsCategory.Developer -> S.t2("Ham olaylar", "Raw events")
}


/** Canlı ses modeli seçimi — elle yazmak yerine doğrulanmış liste. */
@Composable
private fun LiveModelRow(current: String, onPick: (String) -> Unit) {
    val options = listOf(
        "gemini-2.5-flash-native-audio-latest" to
            S.t2("Native ses · güncel (önerilen)", "Native audio · latest (recommended)"),
        "gemini-2.5-flash-native-audio-preview-12-2025" to
            S.t2("Native ses · 12-2025", "Native audio · 12-2025"),
        "gemini-3.1-flash-live-preview" to
            S.t2("Gemini 3.1 Flash Live", "Gemini 3.1 Flash Live"),
        "gemini-3.5-live-translate-preview" to
            S.t2("Canlı çeviri", "Live translate"),
    )
    HermesCard(Modifier.fillMaxWidth()) {
        Text(
            S.t2("Canlı ses modeli", "Live voice model"),
            color = HermesColors.TextPrimary,
            style = MaterialTheme.typography.bodyMedium,
        )
        Text(
            S.t2("Röleye iletilir", "Passed to the relay"),
            color = HermesColors.TextMuted,
            style = MaterialTheme.typography.labelSmall,
        )
        Spacer(Modifier.height(8.dp))
        options.forEach { (id, label) ->
            val on = current == id
            Row(
                Modifier
                    .fillMaxWidth()
                    .background(
                        if (on) HermesColors.Midground else HermesColors.SurfaceDim,
                        MaterialTheme.shapes.medium,
                    )
                    .clickable { onPick(id) }
                    .padding(horizontal = 12.dp, vertical = 10.dp),
            ) {
                Column {
                    Text(
                        label,
                        color = if (on) HermesColors.Background else HermesColors.TextSecondary,
                        style = MaterialTheme.typography.bodyMedium,
                    )
                    Text(
                        id,
                        style = MonoTextStyle.copy(fontSize = MaterialTheme.typography.labelSmall.fontSize, lineHeight = MaterialTheme.typography.labelSmall.lineHeight),
                    )
                }
            }
            Spacer(Modifier.height(5.dp))
        }
    }
}


/**
 * Bakım kartı — `hermes doctor` / `hermes update` detached olarak başlatılır.
 *
 * Eylemler sonuca kadar beklemez; "Çalışıyor" rozeti ve durum yoklaması
 * (3 sn Ö 20, toplam ~1 dk) bitiş kodunu getirir. "Çıktıyı gör" son 200
 * satırlık log ekranını açar.
 */
@Composable
private fun MaintenanceCard(profile: com.hermes.mobile.data.ServerProfile) {
    val client = remember(profile) { HermesClient(profile) }
    val scope = rememberCoroutineScope()
    var fixOn by remember { mutableStateOf(false) }
    var runningLabel by remember { mutableStateOf<String?>(null) }
    var lastStatus by remember { mutableStateOf<MaintenanceStatusResponse?>(null) }
    var logLines by remember { mutableStateOf<List<String>>(emptyList()) }
    var logOpen by remember { mutableStateOf(false) }
    var updatingConfirmation by remember { mutableStateOf(false) }
    var probeJob by remember { mutableStateOf<kotlinx.coroutines.Job?>(null) }

    fun probeStatus() {
        probeJob?.cancel()
        probeJob = scope.launch {
            repeat(20) {
                if (runningLabel == null) return@launch
                try {
                    val st = client.maintenanceStatus()
                    lastStatus = st
                    if (!st.running) {
                        runningLabel = null
                    }
                } catch (c: kotlinx.coroutines.CancellationException) {
                    throw c
                } catch (_: Exception) {
                    // Ulaşılamıyorsa sessizce dene; kart durumu yine gösterir.
                }
                delay(3000)
            }
        }
    }

    fun openLog() {
        scope.launch {
            val resp = runCatching { client.maintenanceLog(lines = 200) }
                .getOrElse {
                    LogResponse(file = "maintenance", lines = listOf("Log okunamadı: ${it.message}"))
                }
            logLines = resp.lines
            logOpen = true
        }
    }

    fun startDoctor() {
        scope.launch {
            val fix = fixOn
            val r = runCatching { client.maintenanceDoctor(fix = fix) }.getOrElse { e ->
                runningLabel = tr("başlatılamadı: ${e.message}", "failed to start: ${e.message}")
                return@launch
            }
            runningLabel = if (r.alreadyRunning) {
                tr("zaten çalışıyor", "already running")
            } else {
                tr("çalışıyor…", "running…")
            }
            probeStatus()
        }
    }

    fun startUpdate() {
        scope.launch {
            val r = runCatching { client.maintenanceUpdate() }.getOrElse { e ->
                runningLabel = tr("başlatılamadı: ${e.message}", "failed to start: ${e.message}")
                return@launch
            }
            runningLabel = if (r.alreadyRunning) {
                tr("zaten çalışıyor", "already running")
            } else {
                tr("çalışıyor…", "running…")
            }
            probeStatus()
        }
    }

    HermesCard(Modifier.fillMaxWidth()) {
        Text(S.t2("Bakım", "Maintenance"), color = HermesColors.TextPrimary, style = MaterialTheme.typography.bodyMedium)
        Text(
            S.t2(
                "Hermes'i teşhis et veya güncelle — sunucuda ayrılmış süreç olarak koşar",
                "Diagnose or update Hermes — runs as a detached process on the server",
            ),
            color = HermesColors.TextMuted,
            style = MaterialTheme.typography.labelSmall,
        )

        Spacer(Modifier.height(8.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            SmallButton(
                if (fixOn) S.t2("Doktor + Onar", "Doctor + fix") else S.t2("Doktor çalıştır", "Run doctor"),
            ) { startDoctor() }
            SmallButton(S.t2("Hermes'i güncelle", "Update Hermes")) { updatingConfirmation = true }
            SmallButton(S.t2("Çıktıyı gör", "View output")) { openLog() }
        }

        Spacer(Modifier.height(7.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(S.t2("Onar (--fix)", "Repair (--fix)"), color = HermesColors.TextSecondary, style = MaterialTheme.typography.bodySmall)
            Spacer(Modifier.weight(1f))
            Switch(checked = fixOn, onCheckedChange = { fixOn = it })
        }

        val status = lastStatus
        if (runningLabel != null || (status != null && status.running)) {
            Spacer(Modifier.height(7.dp))
            Text(
                runningLabel ?: S.t2("çalışıyor…", "running…"),
                color = HermesColors.Busy,
                style = MaterialTheme.typography.bodySmall,
            )
        } else if (status != null) {
            Spacer(Modifier.height(7.dp))
            Text(
                S.t2(
                    "Son: ${status.lastKind ?: "?"} · bitiş ${status.exitCode ?: "?"}",
                    "Last: ${status.lastKind ?: "?"} · exit ${status.exitCode ?: "?"}",
                ),
                color = if ((status.exitCode ?: 1) == 0) HermesColors.Online else HermesColors.Danger,
                style = MaterialTheme.typography.bodySmall,
            )
        }
    }

    if (updatingConfirmation) {
        AlertDialog(
            onDismissRequest = { updatingConfirmation = false },
            containerColor = HermesColors.Surface,
            titleContentColor = HermesColors.TextPrimary,
            textContentColor = HermesColors.TextSecondary,
            title = { Text(S.t2("Hermes güncellensin mi?", "Update Hermes?")) },
            text = {
                Text(
                    S.t2(
                        "Gateway yeniden başlayacak ve güncelleme sırasında " +
                            "aktif seanslar kesilebilir.",
                        "The gateway will restart and active sessions may be interrupted " +
                            "during the update.",
                    ),
                    color = HermesColors.TextSecondary,
                    style = MaterialTheme.typography.bodyMedium,
                )
            },
            confirmButton = {
                TextButton(onClick = { updatingConfirmation = false; startUpdate() }) {
                    Text(S.t2("Güncelle", "Update"), color = HermesColors.Midground)
                }
            },
            dismissButton = {
                TextButton(onClick = { updatingConfirmation = false }) {
                    Text(S.t2("Vazgeç", "Cancel"), color = HermesColors.TextMuted)
                }
            },
        )
    }

    if (logOpen) {
        AlertDialog(
            onDismissRequest = { logOpen = false },
            containerColor = HermesColors.Surface,
            titleContentColor = HermesColors.TextPrimary,
            textContentColor = HermesColors.TextSecondary,
            title = { Text(S.t2("Bakım çıktısı", "Maintenance output")) },
            text = {
                Column(
                    Modifier
                        .height(260.dp)
                        .verticalScroll(rememberScrollState()),
                ) {
                    if (logLines.isEmpty()) {
                        Text(
                            S.t2("Henüz çıktı yok.", "No output yet."),
                            color = HermesColors.TextMuted,
                            style = MaterialTheme.typography.bodySmall,
                        )
                    } else {
                        logLines.forEach { line ->
                            Text(
                                line,
                                style = MonoTextStyle.copy(fontSize = MaterialTheme.typography.labelSmall.fontSize, lineHeight = MaterialTheme.typography.labelSmall.lineHeight),
                            )
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { logOpen = false }) {
                    Text(S.t2("Kapat", "Close"), color = HermesColors.Midground)
                }
            },
        )
    }
}

/**
 * "Tam kontrol" anahtarı.

 *
 * İki katmanlı bir izin: buradaki anahtar ajanın niyetini kaydediyor,
 * erişilebilirlik servisi ise gerçek yetkiyi veriyor. İkisi ayrı gösteriliyor
 * çünkü uygulama erişilebilirlik iznini programatik olarak veremez — kullanıcı
 * sistem ayar sayfasından açmak zorunda ve bunu görmezse "açtım ama
 * çalışmıyor" durumuna düşer.
 */
@Composable
private fun FullControlRow(
    on: Boolean,
    onToggle: (Boolean) -> Unit,
) {
    val context = androidx.compose.ui.platform.LocalContext.current
    var serviceOn by remember { mutableStateOf(false) }
    // Ayarlar → Erişilebilirlik'ten dönüldüğünde durum tazelenmeli; her
    // yeniden başlatmada değil, ekran öne geldiğinde okuyoruz.
    androidx.lifecycle.compose.LifecycleResumeEffect(Unit) {
        serviceOn = HermesAccessibilityService.isEnabled(context)
        onPauseOrDispose { }
    }

    HermesCard(Modifier.fillMaxWidth()) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(
                    S.t2("Tam kontrol", "Full control"),
                    color = HermesColors.TextPrimary,
                    style = MaterialTheme.typography.bodyMedium,
                )
                Text(
                    S.t2(
                        "Ekranı okur, dokunur, yazar, kaydırır, ekran görüntüsü alır",
                        "Reads the screen, taps, types, swipes, takes screenshots",
                    ),
                    color = HermesColors.TextMuted,
                    style = MaterialTheme.typography.labelSmall,
                )
            }
            androidx.compose.material3.Switch(checked = on, onCheckedChange = onToggle)
        }

        if (on) {
            Spacer(Modifier.height(10.dp))
            val (label, color) = if (serviceOn) {
                S.t2("erişilebilirlik izni verildi", "accessibility permission granted") to
                    HermesColors.Online
            } else {
                S.t2("erişilebilirlik izni bekliyor", "accessibility permission missing") to
                    HermesColors.Busy
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    Modifier
                        .size(7.dp)
                        .background(color, MaterialTheme.shapes.extraSmall),
                )
                Spacer(Modifier.width(8.dp))
                Text(label, color = color, style = MaterialTheme.typography.labelSmall)
                Spacer(Modifier.weight(1f))
                if (!serviceOn) {
                    Text(
                        S.t2("İzin ver", "Grant"),
                        color = HermesColors.Midground,
                        style = MaterialTheme.typography.labelSmall,
                        modifier = Modifier
                            .background(HermesColors.SurfaceDim, MaterialTheme.shapes.medium)
                            .clickable { HermesAccessibilityService.openPermissionSettings(context) }
                            .padding(horizontal = 11.dp, vertical = 6.dp),
                    )
                }
            }
            if (!serviceOn && android.os.Build.VERSION.SDK_INT >= 33) {
                // Android 13+: Play dışından kurulan uygulamada erişilebilirlik
                // anahtarı gri ("Kısıtlanmış ayar"). Kilit yalnız Uygulama
                // bilgisi → ⋮ menüsünden açılır; yol göstermezsek kullanıcı
                // izni hiç veremiyor.
                Spacer(Modifier.height(8.dp))
                Text(
                    S.t2(
                        "Erişilebilirlik anahtarı gri/kısıtlı görünüyorsa: Uygulama bilgisi → " +
                            "sağ üst ⋮ → \"Kısıtlanmış ayarlara izin ver\" → sonra tekrar \"İzin ver\".",
                        "If the accessibility switch is greyed out (restricted setting): App info → " +
                            "top-right ⋮ → \"Allow restricted settings\" → then \"Grant\" again.",
                    ),
                    color = HermesColors.Busy,
                    style = MaterialTheme.typography.labelSmall,
                )
                Spacer(Modifier.height(6.dp))
                Text(
                    S.t2("Uygulama bilgisini aç", "Open app info"),
                    color = HermesColors.Midground,
                    style = MaterialTheme.typography.labelSmall,
                    modifier = Modifier
                        .background(HermesColors.SurfaceDim, MaterialTheme.shapes.medium)
                        .clickable {
                            runCatching {
                                context.startActivity(
                                    android.content.Intent(
                                        android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                                        android.net.Uri.fromParts("package", context.packageName, null),
                                    ).addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK),
                                )
                            }
                        }
                        .padding(horizontal = 11.dp, vertical = 6.dp),
                )
            }
            Spacer(Modifier.height(8.dp))
            Text(
                S.t2(
                    "Geri alınamaz eylemler bu katmanda yok: SMS gönderilmez, arama " +
                        "başlatılmaz, uygulama kaldırılmaz, kilitli ekranda kod girilmez. " +
                        "Açıkken kalıcı bir bildirim durur ve her eylem tanı günlüğüne yazılır.",
                    "Nothing irreversible is included: no sending SMS, no placing calls, " +
                        "no uninstalling apps, no entering codes on the lock screen. While " +
                        "it is on a persistent notification stays up and every action is " +
                        "written to the diagnostics log.",
                ),
                color = HermesColors.TextMuted,
                style = MaterialTheme.typography.labelSmall,
            )
        }
    }
}

@Composable
private fun BridgeStatusRow() {
    val context = androidx.compose.ui.platform.LocalContext.current
    val state by com.hermes.mobile.data.PhoneBridgeService.stateFlow
        .collectAsState()
    val (label, color) = when (state) {
        com.hermes.mobile.data.BridgeState.CONNECTED ->
            S.t2("bağlı", "connected") to HermesColors.Online
        com.hermes.mobile.data.BridgeState.TAKEN_OVER ->
            S.t2("devralındı", "taken over") to HermesColors.Busy
        com.hermes.mobile.data.BridgeState.RETRYING ->
            S.t2("yeniden bağlanıyor", "reconnecting") to HermesColors.Busy
        com.hermes.mobile.data.BridgeState.CONNECTING ->
            S.t2("bağlanıyor", "connecting") to HermesColors.Busy
        com.hermes.mobile.data.BridgeState.OFF ->
            S.t2("kapalı", "off") to HermesColors.TextMuted
    }

    HermesCard(Modifier.fillMaxWidth()) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(
                    S.t2("Köprü durumu", "Bridge status"),
                    color = HermesColors.TextPrimary,
                    style = MaterialTheme.typography.bodyMedium,
                )
                Text(
                    S.t2(
                        "Telefonun sunucuya açtığı kalıcı bağlantı",
                        "The persistent connection the phone opens to the server",
                    ),
                    color = HermesColors.TextMuted,
                    style = MaterialTheme.typography.labelSmall,
                )
            }
            Box(
                Modifier
                    .size(7.dp)
                    .background(color, MaterialTheme.shapes.extraSmall),
            )
            Spacer(Modifier.width(8.dp))
            Text(label, color = color, style = MaterialTheme.typography.labelSmall)
        }

        if (state == com.hermes.mobile.data.BridgeState.TAKEN_OVER) {
            Spacer(Modifier.height(10.dp))
            Text(
                S.t2(
                    "Köprü başka bir cihaz tarafından devralındı — yeniden bağlanmak " +
                        "için dokun. Kendiliğinden yeniden bağlanma durduruldu; aksi " +
                        "hâlde iki cihaz birbirini sonsuz devirir.",
                    "The bridge was taken over by another device — tap to reconnect. " +
                        "Automatic reconnection is stopped; otherwise the two devices " +
                        "would keep evicting each other forever.",
                ),
                color = HermesColors.TextMuted,
                style = MaterialTheme.typography.labelSmall,
            )
            Spacer(Modifier.height(8.dp))
            Text(
                S.t2("Yeniden bağlan", "Reconnect"),
                color = HermesColors.Midground,
                style = MaterialTheme.typography.labelSmall,
                modifier = Modifier
                    .background(HermesColors.SurfaceDim, MaterialTheme.shapes.medium)
                    .clickable { com.hermes.mobile.data.PhoneBridgeService.reconnect(context) }
                    .padding(horizontal = 11.dp, vertical = 6.dp),
            )
        } else if (state != com.hermes.mobile.data.BridgeState.CONNECTED) {
            Spacer(Modifier.height(10.dp))
            Text(
                S.t2(
                    "Koptuğunda artan aralıkla yeniden denenir (2 → 5 → 15 → 30 → 60 sn). " +
                        "Hemen denemek istersen:",
                    "On drop it retries with growing backoff (2 → 5 → 15 → 30 → 60 s). " +
                        "To try right now:",
                ),
                color = HermesColors.TextMuted,
                style = MaterialTheme.typography.labelSmall,
            )
            Spacer(Modifier.height(8.dp))
            Text(
                S.t2("Yeniden bağlan", "Reconnect"),
                color = HermesColors.Midground,
                style = MaterialTheme.typography.labelSmall,
                modifier = Modifier
                    .background(HermesColors.SurfaceDim, MaterialTheme.shapes.medium)
                    .clickable { com.hermes.mobile.data.PhoneBridgeService.reconnect(context) }
                    .padding(horizontal = 11.dp, vertical = 6.dp),
            )
        }
    }
}

@Composable
private fun ShizukuRow(
    enabled: Boolean,
    state: ShizukuBridge.State,
    onToggle: (Boolean) -> Unit,
    onRequestPermission: () -> Unit,
) {
    HermesCard(Modifier.fillMaxWidth()) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(
                    S.t2("Shizuku ile derin denetim", "Deep control via Shizuku"),
                    color = HermesColors.TextPrimary,
                    style = MaterialTheme.typography.bodyMedium,
                )
                Text(
                    S.t2(
                        "Wi-Fi/Bluetooth'u gerçekten aç-kapa, rahatsız etme, kabuk komutu",
                        "Actually toggle Wi-Fi/Bluetooth, Do Not Disturb, shell commands",
                    ),
                    color = HermesColors.TextMuted,
                    style = MaterialTheme.typography.labelSmall,
                )
            }
            androidx.compose.material3.Switch(
                checked = enabled,
                onCheckedChange = onToggle,
            )
        }

        if (enabled) {
            Spacer(Modifier.height(10.dp))
            val (label, color) = when (state) {
                ShizukuBridge.State.Ready -> S.t2("hazır", "ready") to HermesColors.Online
                ShizukuBridge.State.NeedsPermission -> S.t2("izin gerekiyor", "permission needed") to HermesColors.Busy
                ShizukuBridge.State.Unavailable -> S.t2("Shizuku çalışmıyor", "Shizuku not running") to HermesColors.Danger
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    Modifier
                        .size(7.dp)
                        .background(color, MaterialTheme.shapes.extraSmall)
                )
                Spacer(Modifier.width(8.dp))
                Text(label, color = color, style = MaterialTheme.typography.labelSmall)
                Spacer(Modifier.weight(1f))
                if (state == ShizukuBridge.State.NeedsPermission) {
                    Text(
                        S.t2("İzin ver", "Grant"),
                        color = HermesColors.Midground,
                        style = MaterialTheme.typography.labelSmall,
                        modifier = Modifier
                            .background(HermesColors.SurfaceDim, MaterialTheme.shapes.medium)
                            .clickable(onClick = onRequestPermission)
                            .padding(horizontal = 11.dp, vertical = 6.dp),
                    )
                }
            }
            if (state == ShizukuBridge.State.Unavailable) {
                Spacer(Modifier.height(8.dp))
                Text(
                    S.t2(
                        "Shizuku uygulamasını kur, kablosuz hata ayıklamayla başlat. " +
                            "Her yeniden başlatmada tekrar başlatmak gerekiyor — bu adımı " +
                            "Tasker ile otomatikleştirebilirsin.",
                        "Install the Shizuku app and start it with wireless debugging. " +
                            "It must be restarted after every reboot — you can automate " +
                            "that step with Tasker.",
                    ),
                    color = HermesColors.TextFaint,
                    style = MaterialTheme.typography.labelSmall,
                )
            }
        }
    }
}


/**
 * Google Artemis — sunucuda koşan "telefonu insan gibi kullanan" ajan.
 *
 * Telefonun kendi erişilebilirlik katmanından (Tam kontrol) farklı olarak
 * Artemis ADB ile bağlanır: Android'in "Kısıtlanmış ayar" engeline takılmaz,
 * uygulamalar arası uzun işleri planlayıp doğrulayabilir. Sohbette
 * "/telefon <görev>" ile çağrılır. Kurulum adımları: docs/ARTEMIS.md.
 */
@Composable
private fun ArtemisCard(
    settings: AppSettings,
    onUpdate: ((AppSettings) -> AppSettings) -> Unit,
) {
    val context = androidx.compose.ui.platform.LocalContext.current
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    var probe by remember { mutableStateOf<String?>(null) }
    HermesCard(Modifier.fillMaxWidth()) {
        Text(
            S.t2("Artemis — telefonu insan gibi kullanan ajan", "Artemis — agent that uses the phone like a human"),
            color = HermesColors.TextPrimary,
            style = MaterialTheme.typography.bodyMedium,
        )
        Text(
            S.t2(
                "Google Artemis sunucunda koşar, telefonu kablosuz hata ayıklama (ADB) ile kullanır. " +
                    "Sohbette \"/telefon WhatsApp'ta Ali'ye 'geliyorum' yaz\" gibi komut ver.",
                "Google Artemis runs on your server and drives the phone over wireless debugging (ADB). " +
                    "In chat type e.g. \"/phone open Settings and tell me the battery level\".",
            ),
            color = HermesColors.TextMuted,
            style = MaterialTheme.typography.labelSmall,
        )
        Spacer(Modifier.height(6.dp))
        TextRow(
            S.t2("Artemis adresi", "Artemis address"),
            S.t2("Sunucu: http://192.168.140.20:8000 (yalnız ev ağı)", "Server: http://192.168.140.20:8000 (home network only)"),
            settings.artemisUrl,
        ) { v -> onUpdate { it.copy(artemisUrl = v.trim()) } }
        TextRow(
            S.t2("Artemis belirteci (token)", "Artemis token"),
            S.t2(
                "Release'de zorunlu · Authorization: Bearer başlığında gider",
                "Required in release · sent as Authorization: Bearer header",
            ),
            settings.artemisToken,
        ) { v -> onUpdate { it.copy(artemisToken = v.trim()) } }
        TextRow(
            S.t2("Cihaz seri no (isteğe bağlı)", "Device serial (optional)"),
            S.t2("Boşsa telefonun Wi-Fi IP'sinden bulunur", "Empty = matched by the phone's Wi-Fi IP"),
            settings.artemisDevice,
        ) { v -> onUpdate { it.copy(artemisDevice = v.trim()) } }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                S.t2("Kip", "Mode"),
                color = HermesColors.TextSecondary,
                style = MaterialTheme.typography.bodySmall,
                modifier = Modifier.weight(1f),
            )
            listOf("flash" to S.t2("Hızlı", "Flash"), "pro" to S.t2("Planlı (Pro)", "Pro")).forEach { (id, label) ->
                val on = settings.artemisProfile == id
                Text(
                    label,
                    color = if (on) HermesColors.OnAccent else HermesColors.TextSecondary,
                    style = MaterialTheme.typography.labelMedium,
                    modifier = Modifier
                        .padding(start = 6.dp)
                        .background(if (on) HermesColors.Midground else HermesColors.SurfaceDim, MaterialTheme.shapes.medium)
                        .clickable { onUpdate { it.copy(artemisProfile = id) } }
                        .padding(horizontal = 12.dp, vertical = 8.dp),
                )
            }
        }
        Spacer(Modifier.height(8.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(
                S.t2("Bağlantıyı dene", "Test connection"),
                color = HermesColors.Midground,
                style = MaterialTheme.typography.labelMedium,
                modifier = Modifier
                    .background(HermesColors.SurfaceDim, MaterialTheme.shapes.medium)
                    .clickable {
                        probe = "…"
                        scope.launch {
                            probe = runCatching {
                                val c = com.hermes.mobile.data.ArtemisClient(settings.artemisUrl, settings.artemisToken)
                                val list = c.devices()
                                if (list.isEmpty()) tr("Artemis ayakta, ama bağlı telefon yok (adb connect gerekli)",
                                    "Artemis is up, but no phone attached (adb connect needed)")
                                else tr("Artemis ayakta · cihazlar: ", "Artemis up · devices: ") +
                                    list.joinToString { "${it.serial} (${it.state})" }
                            }.getOrElse { tr("Ulaşılamadı: ", "Unreachable: ") + (it.message ?: "") }
                        }
                    }
                    .padding(horizontal = 11.dp, vertical = 8.dp),
            )
            Text(
                S.t2("Kablosuz hata ayıklama", "Wireless debugging"),
                color = HermesColors.Midground,
                style = MaterialTheme.typography.labelMedium,
                modifier = Modifier
                    .background(HermesColors.SurfaceDim, MaterialTheme.shapes.medium)
                    .clickable {
                        runCatching {
                            context.startActivity(
                                android.content.Intent(android.provider.Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS)
                                    .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK),
                            )
                        }
                    }
                    .padding(horizontal = 11.dp, vertical = 8.dp),
            )
        }
        probe?.let {
            Spacer(Modifier.height(6.dp))
            Text(it, color = HermesColors.TextSecondary, style = MaterialTheme.typography.labelSmall)
        }
    }
}


/**
 * Android Auto ekran yansıtma: telefonun ekranı araç ekranında, araçtaki
 * dokunuş telefona (Tam kontrol ile). İzin her yeniden başlatmada bir kez istenir.
 */
// ── V3 Jarvis ayarları ─────────────────────────────────────────────────

/**
 * Jarvis kurulumu: Hermes varsayılan dijital asistan mı, değilse tek düğmeyle
 * sistem ekranına git; Samsung yan tuş adımları; "Şimdi dene".
 */
@Composable
private fun JarvisSetupCard(
    role: AssistantModeLogic.RoleStatus,
    onMakeDefault: () -> Unit,
) {
    val context = androidx.compose.ui.platform.LocalContext.current
    var active by remember { mutableStateOf(false) }
    androidx.lifecycle.compose.LifecycleResumeEffect(Unit) {
        active = com.hermes.mobile.assistant.HermesVoiceInteractionService.isActive(context)
        onPauseOrDispose { }
    }
    val isDefault = active || role.state == AssistantModeLogic.RoleState.Hermes
    HermesCard(Modifier.fillMaxWidth()) {
        Text(
            S.t2("Hermes'i Google yerine asistan yap", "Use Hermes instead of Google"),
            color = HermesColors.TextPrimary,
            style = MaterialTheme.typography.bodyMedium,
        )
        Spacer(Modifier.height(4.dp))
        Text(
            if (isDefault) S.t2("Hermes varsayılan asistan ✓", "Hermes is the default assistant ✓")
            else AssistantModeLogic.roleLine(role, ::tr),
            color = if (isDefault) HermesColors.Online else HermesColors.TextSecondary,
            style = MaterialTheme.typography.bodySmall,
        )
        Spacer(Modifier.height(10.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (!isDefault) {
                SmallButton(S.t2("Varsayılan asistan yap", "Make default")) { onMakeDefault() }
            }
            SmallButton(S.t2("▶ Şimdi dene", "▶ Try now")) {
                if (!com.hermes.mobile.assistant.HermesVoiceInteractionService.show()) {
                    android.widget.Toast.makeText(
                        context,
                        tr("Önce Hermes'i varsayılan asistan yap", "Make Hermes the default assistant first"),
                        android.widget.Toast.LENGTH_LONG,
                    ).show()
                }
            }
        }
        Spacer(Modifier.height(10.dp))
        Text(
            S.t2(
                "Nasıl açılır:\n" +
                    "• Yan tuşa basılı tut (Samsung: Ayarlar → Gelişmiş özellikler → Yan tuş → " +
                    "Basılı tut → \"Dijital asistanı uyandır\")\n" +
                    "• ya da ekranın alt köşesinden çapraz yukarı kaydır\n" +
                    "• ya da \"Hey Jarvis\" de (uyandırma kelimesi açıksa)\n\n" +
                    "Varsayılan asistan yolu: Ayarlar → Uygulamalar → Varsayılan uygulamaları seç → " +
                    "Dijital asistan uygulaması → Hermes V3 Asistan.",
                "How to open it:\n" +
                    "• Press and hold the side key (Samsung: Settings → Advanced features → Side key → " +
                    "Press and hold → \"Wake digital assistant\")\n" +
                    "• or swipe up diagonally from a bottom corner\n" +
                    "• or say \"Hey Jarvis\" (if the wake word is on)",
            ),
            color = HermesColors.TextMuted,
            style = MaterialTheme.typography.labelSmall,
        )
    }
}

/** Beyin, hitap, sürekli sohbet, ekran bağlamı. */
@Composable
private fun JarvisBehaviorCard(
    settings: AppSettings,
    onUpdate: ((AppSettings) -> AppSettings) -> Unit,
) {
    HermesCard(Modifier.fillMaxWidth()) {
        Text(S.t2("Asistanın beyni", "Assistant brain"), color = HermesColors.TextPrimary, style = MaterialTheme.typography.bodyMedium)
        Text(
            S.t2(
                "Hermes ajanı: araçlar, hafıza, telefon kontrolü (önerilen). Yerel model: yerel düğümdeki " +
                    "modele doğrudan, daha hızlı ama araçsız. Telefon komutları (\"feneri aç\", " +
                    "\"Ali'ye geliyorum yaz\") her iki durumda da anında telefonda yapılır.",
                "Hermes agent: tools, memory, phone control (recommended). Local model: straight to the local node, " +
                    "faster but without tools. Phone commands run instantly on the phone either way.",
            ),
            color = HermesColors.TextMuted,
            style = MaterialTheme.typography.labelSmall,
        )
        Spacer(Modifier.height(8.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf("hermes" to S.t2("Hermes ajanı", "Hermes agent"), "yerel" to S.t2("Yerel model", "Local model")).forEach { (id, label) ->
                StudioChip(label, settings.assistantBrain == id) { onUpdate { it.copy(assistantBrain = id) } }
            }
        }
    }
    Spacer(Modifier.height(8.dp))
    TextRow(
        S.t2("Hitap", "Form of address"),
        S.t2("Jarvis sana böyle seslenir (ör. efendim). Boş = hitapsız.", "How Jarvis addresses you. Empty = none."),
        settings.assistantAddress,
    ) { v -> onUpdate { it.copy(assistantAddress = v) } }
    SwitchRow(
        S.t2("Sürekli sohbet", "Continuous conversation"),
        S.t2(
            "Yanıttan sonra kendiliğinden yeniden dinler; sessiz kalırsan durur. \"Teşekkürler\", " +
                "\"kapat\" deyince panel kapanır.",
            "Listens again after replying; stops if you stay silent. Say \"thanks\" or \"close\" to dismiss.",
        ),
        settings.assistantContinuous,
    ) { v -> onUpdate { it.copy(assistantContinuous = v) } }
    SwitchRow(
        S.t2("Ekranı görebilsin", "Can see the screen"),
        S.t2(
            "\"Ekranda ne var\", \"bunu özetle\", \"bu mesaja ne yazayım\" dediğinde o anki ekranın " +
                "metni soruya eklenir. Yalnız böyle sorularda gönderilir; şifre alanları asla.",
            "When you ask about the screen, its text is added to the question — only then, never password fields.",
        ),
        settings.assistantScreenContext,
    ) { v -> onUpdate { it.copy(assistantScreenContext = v) } }
}

@Composable
private fun StudioChip(label: String, selected: Boolean, onClick: () -> Unit) {
    Text(
        label,
        color = if (selected) HermesColors.OnAccent else HermesColors.TextSecondary,
        style = MaterialTheme.typography.labelMedium,
        modifier = Modifier
            .background(if (selected) HermesColors.Midground else HermesColors.SurfaceDim, MaterialTheme.shapes.medium)
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 9.dp),
    )
}

/**
 * Ses stüdyosu: asistanın sesini seç ve DİNLE. Telefon sesleri anında çalar
 * (Google/Samsung TTS, internetsiz), yerel Piper indirilmişse telefonda,
 * sunucu sesleri (kahya/kadın) sunucudan gelir — ilk açılışta yavaş olabilir.
 */
@Composable
private fun VoiceStudioCard(
    settings: AppSettings,
    onUpdate: ((AppSettings) -> AppSettings) -> Unit,
    localTtsState: LocalTtsLogic.State,
    onLocalTtsDownload: () -> Unit,
) {
    val context = androidx.compose.ui.platform.LocalContext.current
    val preview = remember { com.hermes.mobile.assistant.VoicePreview(context) }
    var playing by remember { mutableStateOf<String?>(null) }
    var engines by remember { mutableStateOf<List<Pair<String, String>>>(emptyList()) }
    var voices by remember { mutableStateOf<List<com.hermes.mobile.assistant.TtsVoiceInfo>>(emptyList()) }
    var ttsError by remember { mutableStateOf<String?>(null) }
    val engine = settings.assistantVoiceEngine

    // Seçili telefon motorunun Türkçe seslerini oku (motor değişince yeniden).
    androidx.compose.runtime.DisposableEffect(settings.assistantTtsPackage) {
        val mainHandler = android.os.Handler(android.os.Looper.getMainLooper())
        val disposed = java.util.concurrent.atomic.AtomicBoolean(false)
        var tts: android.speech.tts.TextToSpeech? = null
        tts = android.speech.tts.TextToSpeech(
            context.applicationContext,
            { status ->
                mainHandler.post {
                    if (disposed.get()) return@post
                    val t = tts ?: return@post
                    if (status == android.speech.tts.TextToSpeech.SUCCESS) {
                        engines = com.hermes.mobile.assistant.TtsCatalog.engines(t)
                        voices = com.hermes.mobile.assistant.TtsCatalog.voices(t)
                        ttsError = if (voices.isEmpty()) tr(
                            "Bu motorda Türkçe ses yok — motoru değiştir ya da ayarlarından Türkçe ses verisini indir.",
                        "No Turkish voice in this engine — switch engine or install Turkish voice data.",
                        ) else null
                    } else {
                    ttsError = tr("Telefon ses motoru açılamadı.", "Could not start the phone speech engine.")
                    }
                }
            },
            settings.assistantTtsPackage.takeIf { it.isNotBlank() },
        )
        onDispose {
            disposed.set(true)
            mainHandler.removeCallbacksAndMessages(null)
            runCatching { tts?.shutdown() }
            tts = null
            preview.stop()
        }
    }

    fun listen(key: String, voiceName: String = settings.assistantVoiceName, eng: String = engine) {
        if (playing == key) { preview.stop(); playing = null; return }
        playing = key
        preview.play(eng, settings.assistantTtsPackage, voiceName, settings.assistantSpeechRate, settings.assistantPitch) {
            if (playing == key) playing = null
        }
    }

    HermesCard(Modifier.fillMaxWidth()) {
        Text(S.t2("Ses stüdyosu", "Voice studio"), color = HermesColors.TextPrimary, style = MaterialTheme.typography.bodyMedium)
        Text(
            S.t2("Asistanın sesini seç, dinle, hız ve tonunu ayarla.", "Pick the assistant voice, listen, tune speed and pitch."),
            color = HermesColors.TextMuted,
            style = MaterialTheme.typography.labelSmall,
        )
        Spacer(Modifier.height(8.dp))
        // Motor seçimi
        Row(
            Modifier.horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            listOf(
                "android" to S.t2("Telefon sesi (anında)", "Phone voice (instant)"),
                "yerel" to S.t2("Yerel Piper", "Local Piper"),
                "kahya" to S.t2("Sunucu: Kahya", "Server: Kahya"),
                "kadin" to S.t2("Sunucu: Kadın", "Server: Female"),
            ).forEach { (id, label) ->
                StudioChip(label, engine == id) { onUpdate { it.copy(assistantVoiceEngine = id) } }
            }
        }
        Spacer(Modifier.height(10.dp))

        when (engine) {
            "android" -> {
                if (engines.size > 1) {
                    Text(S.t2("Motor", "Engine"), color = HermesColors.TextSecondary, style = MaterialTheme.typography.labelSmall)
                    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        StudioChip(S.t2("Sistem", "System"), settings.assistantTtsPackage.isBlank()) {
                            onUpdate { it.copy(assistantTtsPackage = "", assistantVoiceName = "") }
                        }
                        engines.forEach { (pkg, label) ->
                            StudioChip(label, settings.assistantTtsPackage == pkg) {
                                onUpdate { it.copy(assistantTtsPackage = pkg, assistantVoiceName = "") }
                            }
                        }
                    }
                    Spacer(Modifier.height(8.dp))
                }
                ttsError?.let { Text(it, color = HermesColors.Busy, style = MaterialTheme.typography.labelSmall) }
                val all = listOf(com.hermes.mobile.assistant.TtsVoiceInfo("", S.t2("Varsayılan Türkçe", "Default Turkish"), false, 0)) + voices
                all.forEach { v ->
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .clickable { onUpdate { it.copy(assistantVoiceName = v.name) } }
                            .padding(vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        androidx.compose.material3.RadioButton(
                            selected = settings.assistantVoiceName == v.name,
                            onClick = { onUpdate { it.copy(assistantVoiceName = v.name) } },
                        )
                        Text(v.label, color = HermesColors.TextPrimary, style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(1f))
                        SmallButton(if (playing == "v:${v.name}") S.t2("■ Dur", "■ Stop") else S.t2("▶ Dinle", "▶ Listen")) {
                            listen("v:${v.name}", v.name, "android")
                        }
                    }
                }
            }
            "yerel" -> {
                Text(LocalTtsLogic.statusLine(localTtsState, ::tr), color = HermesColors.TextSecondary, style = MaterialTheme.typography.bodySmall)
                Spacer(Modifier.height(6.dp))
                if (localTtsState.phase != LocalTtsLogic.Phase.Ready) {
                    Text(S.t2("Yerel modeli bu sayfanın indirme kartından yönet.", "Manage the local model in the download card on this page."), color = HermesColors.TextMuted)
                    Spacer(Modifier.height(4.dp))
                    Text(
                        S.t2("İndirilmemişken telefon sesiyle okunur.", "Until downloaded the phone voice is used."),
                        color = HermesColors.TextMuted, style = MaterialTheme.typography.labelSmall,
                    )
                }
            }
            else -> Text(
                S.t2(
                    "Sunucu sesi. İlk cümle motoru ısıtır, 1-3 dk sürebilir; sonra hızlanır. Sürekli sohbet için telefon sesi önerilir.",
                    "Server voice. The first sentence warms the engine (1-3 min); faster afterwards. Phone voice is recommended.",
                ),
                color = HermesColors.TextMuted,
                style = MaterialTheme.typography.labelSmall,
            )
        }

        Spacer(Modifier.height(8.dp))
        SliderRow(
            S.t2("Konuşma hızı", "Speech rate"),
            "×" + "%.2f".format(settings.assistantSpeechRate),
            settings.assistantSpeechRate,
            0.6f..1.6f,
        ) { v -> onUpdate { it.copy(assistantSpeechRate = (v * 20).roundToInt() / 20f) } }
        if (engine == "android") {
            SliderRow(
                S.t2("Ses tonu", "Pitch"),
                "×" + "%.2f".format(settings.assistantPitch),
                settings.assistantPitch,
                0.7f..1.4f,
            ) { v -> onUpdate { it.copy(assistantPitch = (v * 20).roundToInt() / 20f) } }
        }
        Spacer(Modifier.height(6.dp))
        SmallButton(if (playing == "sample") S.t2("■ Durdur", "■ Stop") else S.t2("▶ Seçili sesle örnek cümle", "▶ Sample with selected voice")) {
            listen("sample")
        }
    }
}


/** "Hey Jarvis" uyandırma kelimesi — aç/kapat, durum, hassasiyet. */
@Composable
private fun WakeWordCard(
    settings: AppSettings,
    onUpdate: ((AppSettings) -> AppSettings) -> Unit,
) {
    val running by com.hermes.mobile.assistant.WakeWordControl.running.collectAsState()
    // Ayar boşsa tetikleyici adı gösterilir: kullanıcı ne söylemesi
    // gerektiğini görür (normalleştirme fold() ile).
    val wakeWord = settings.wakeWord.trim().ifEmpty { com.hermes.mobile.assistant.WakeWordLogic.TRIGGER_PHRASE }
    HermesCard(Modifier.fillMaxWidth()) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(S.t2("\"$wakeWord\" ile uyandır", "Wake with \"$wakeWord\""), color = HermesColors.TextPrimary, style = MaterialTheme.typography.bodyMedium)
                Text(
                    when {
                        !settings.wakeWordEnabled -> S.t2("kapalı", "off")
                        running -> S.t2("dinleniyor ✓", "listening ✓")
                        else -> S.t2("başlıyor… (ilk açılışta model iner, 3,7 MB)", "starting… (downloads a 3.7 MB model once)")
                    },
                    color = if (running && settings.wakeWordEnabled) HermesColors.Online else HermesColors.TextMuted,
                    style = MaterialTheme.typography.labelSmall,
                )
            }
            androidx.compose.material3.Switch(
                checked = settings.wakeWordEnabled,
                onCheckedChange = { v -> onUpdate { it.copy(wakeWordEnabled = v) } },
            )
        }
        if (settings.wakeWordEnabled) {
            Spacer(Modifier.height(8.dp))
            OutlinedTextField(
                value = settings.wakeWord,
                onValueChange = { v -> onUpdate { it.copy(wakeWord = v.take(24)) } },
                modifier = Modifier.fillMaxWidth(),
                singleLine = true,
                label = { Text(S.t2("Seslenme kelimesi", "Wake word"), color = HermesColors.TextSecondary) },
                textStyle = MaterialTheme.typography.bodyMedium.copy(color = HermesColors.TextSecondary),
            )
            Text(
                S.t2(
                    "UYANDIRAN KELİME SABİT: \"${com.hermes.mobile.assistant.WakeWordLogic.TRIGGER_PHRASE}\" " +
                        "(openWakeWord hey_jarvis, CC BY-NC-SA 4.0). Yukarıdaki kutu tetikleyiciden " +
                        "SONRA söylenen komutun başındaki kelimeyi ayırmak içindir — başka bir " +
                        "kelime yazarsan uyanma yine aynı kelimeyle olur.",
                    "The trigger is fixed: \"${com.hermes.mobile.assistant.WakeWordLogic.TRIGGER_PHRASE}\" " +
                        "(openWakeWord hey_jarvis, CC BY-NC-SA 4.0). The box above only splits the " +
                        "command that comes after it; another word will not change the trigger.",
                ),
                color = HermesColors.TextMuted,
                style = MaterialTheme.typography.labelSmall,
            )
            Spacer(Modifier.height(8.dp))
            Text(S.t2("Hassasiyet", "Sensitivity"), color = HermesColors.TextSecondary, style = MaterialTheme.typography.labelSmall)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf(
                    "yuksek" to S.t2("Yüksek", "High"),
                    "normal" to S.t2("Normal", "Normal"),
                    "siki" to S.t2("Sıkı", "Strict"),
                ).forEach { (id, label) ->
                    StudioChip(label, settings.wakeWordSensitivity == id) { onUpdate { it.copy(wakeWordSensitivity = id) } }
                }
            }
        }
        Spacer(Modifier.height(8.dp))
        Text(
            S.t2(
                "\"$wakeWord\" de; asistan paneli açılır. Ses tamamen telefonda " +
                    "işlenir, hiçbir yere gönderilmez; açıkken kalıcı bir bildirim durur. Hermes varsayılan " +
                    "asistan ise panel doğrudan açılır, değilse dokunulacak bir bildirim gelir. Pil: sürekli " +
                    "küçük bir model çalışır — pil tasarrufunda Hermes'i \"kısıtlanmamış\" yap. " +
                    "Model: openWakeWord hey_jarvis (CC BY-NC-SA 4.0, kişisel kullanım).",
                "Say \"$wakeWord\" to open the assistant panel. Audio is processed on the phone only; a " +
                    "persistent notification shows while it listens. Model: openWakeWord hey_jarvis (CC BY-NC-SA 4.0).",
            ),
            color = HermesColors.TextMuted,
            style = MaterialTheme.typography.labelSmall,
        )
    }
}
