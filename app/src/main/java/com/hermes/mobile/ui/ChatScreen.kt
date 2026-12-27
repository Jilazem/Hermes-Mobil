package com.hermes.mobile.ui

import androidx.compose.material3.OutlinedButton

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.isImeVisible
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.CallSplit
import androidx.compose.material3.Surface
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Bolt
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.Psychology
import androidx.compose.material.icons.filled.Headphones
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Menu
import androidx.compose.material.icons.filled.RecordVoiceOver
import androidx.compose.material.icons.filled.EditNote
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.snapshotFlow
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.sizeIn
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch
import androidx.compose.runtime.rememberCoroutineScope
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import androidx.compose.ui.Alignment
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.hermes.mobile.ChatItem
import com.hermes.mobile.ChatState
import com.hermes.mobile.SpeedFormat
import com.hermes.mobile.StreamMeter
import com.hermes.mobile.ToolState
import com.hermes.mobile.liveThinkingTail
import com.hermes.mobile.data.ConnectionState
import com.hermes.mobile.data.BotRosterStore
import com.hermes.mobile.data.ChatScrollPositionStore
import com.hermes.mobile.data.HermesProfile
import com.hermes.mobile.data.PhoneIntent
import com.hermes.mobile.data.SavedPrompt
import com.hermes.mobile.data.VoiceController
import com.hermes.mobile.ui.theme.HermesColors
import com.hermes.mobile.ui.theme.MonoTextStyle
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import com.hermes.mobile.data.DemoMask

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ChatScreen(
    state: ChatState,
    onSend: (String) -> Unit,
    onNewSession: () -> Unit,
    onStop: () -> Unit = {},
    onContinueInCar: () -> Unit = {},
    onDictate: () -> Unit = {},
    onToggleHandsFree: () -> Unit = {},
    onPickImage: () -> Unit = {},
    onPickFile: () -> Unit = {},
    onPickUyapFile: () -> Unit = {},
    onRemoveAttachment: (String) -> Unit = {},
    onOpenModelPicker: () -> Unit = {},
    onSuggestion: (String) -> Unit = {},
    onApproval: (String, Boolean) -> Unit = { _, _ -> },
    onOpenCommands: () -> Unit = {},
    onOpenFile: (FileRef) -> Unit = {},
    onOpenProfiles: () -> Unit = {},
    /** Boş sohbet CTA'sı: sunucu + token ekranını açar (ilk kurulum yolu). */
    onOpenServers: () -> Unit = {},
    /** Üst çubuk Psychology ikonu: düşünce panosu alt sayfasını açar. */
    onOpenReasoning: () -> Unit = {},
    /**
     * ⋯ menüsünden çalışan ajana müdahale (KALAN-2): açık sohbette
     * `session.steer` / `session.redirect` — talimat metni bir diyalogla
     * sorulur, gönderim ChatViewModel'de yapılır.
     */
    onIntervene: (com.hermes.mobile.InterventionKind, String) -> Unit = { _, _ -> },
    onFork: () -> Unit = {},
    /** Düşünce panosundaki çaba seçimi — `/reasoning <seviye>` slash komutu. */
    onReasoningLevel: (String) -> Unit = {},
    /** Gateway'in rapor ettiği aktif /reasoning seviyesi (null = bilinmiyor). */
    reasoningLevel: String? = null,
    /** "Düşünürken canlı göster" — canlı çizimi buna bağlı (aynı sayfa). */
    showLiveThinking: Boolean = true,
    onShowLiveThinking: (Boolean) -> Unit = {},
    activeProfileName: String = "",
    /**
     * Tur-16: üst çubuktaki ☰ ikonu — oturum çekmecesini açar (ModalNavigationDrawer,
     * sohbet arkada kalır; ayrı sayfa yok).
     */
    onOpenDrawer: () -> Unit = {},
    /**
     * Bot (profil) ataması — Composer üstündeki yatay çipler.
     *
     * `profiles` = `GET /api/profiles` listesi (hata/boşsa yalnız varsayılan
     * "Yönlendirici" çipi kalır). `selectedProfile` = kalıcı seçim
     * (settings); YENİ sohbette seçilen profil `createSession(profile)`
     * argümanı olur. `currentProfile` = mevcut oturumun profili; `null`
     * olmayan oturumda çipler salt-okunur (kilit) ve mevcut profil
     * (bilinmiyorsa "—") gösterilir.
     */
    profiles: List<com.hermes.mobile.data.HermesProfile> = emptyList(),
    selectedProfile: String = "",
    currentProfile: String? = null,
    onProfileChipClick: (String) -> Unit = {},
    /** Başka uygulamadan paylaşılan metin; geldiğinde taslağa eklenir. */
    sharedText: String? = null,
    onSharedTextConsumed: () -> Unit = {},
    /** Kayıtlı promptlar — boşsa boş-ekranda sabit öneriler gösterilir. */
    savedPrompts: List<SavedPrompt> = emptyList(),
    /** Sheet'e bağlanan CRUD + AI iyileştirme (AppViewModel / ChatViewModel). */
    onSavePrompt: (etiket: String, metin: String) -> Unit = { _, _ -> },
    onUpdatePrompt: (id: String, etiket: String, metin: String) -> Unit = { _, _, _ -> },
    onDeletePrompt: (id: String) -> Unit = {},
    onImprovePrompt: suspend (metin: String) -> String = { it },
    /** Yazma hızı göstergesi — ayrı StateFlow; ana `state` recomposition'ını tetiklemez. */
    speed: StateFlow<StreamMeter.Snapshot?> = MutableStateFlow(null),
    /**
     * Tur-19 FR-003: ekran altı eşzamanlılık istatistik şeridi — composer'ın
     * hemen üstünde sabit tek satır. Klavye açıkken ProfileChips gibi gizlenir
     * (yazma alanı korunur).
     */
    statusStrip: (@Composable () -> Unit)? = null,
    /**
     * Sesli mesaj (tur-11): kayıt fazı + seslendirme fazı.
     *
     * Ayrı bir StateFlow olarak geçirilir (`speed` deseni): kayıt sayacı her
     * 120 ms'de bir güncellenir, ana sohbet state'ini yeniden çizdirmesi
     * gerekmez.
     */
    voice: com.hermes.mobile.data.VoiceMessageController.UiState =
        com.hermes.mobile.data.VoiceMessageController.UiState(),
    /** Tur-23: çalan sesin gerçek seviyesi (0..1) — asistan şeridi görseli. */
    voiceSpeakLevel: Float = 0f,
    /** Sesle yazılan metin — taslağa eklenir, sonra tüketilir (kapalıysa gönderilir). */
    voicePrefill: String? = null,
    onVoicePrefillConsumed: () -> Unit = {},
    onVoiceHoldStart: () -> Unit = {},
    onVoiceHoldRelease: () -> Unit = {},
    onVoiceCancel: () -> Unit = {},
    /** JARVIS-2 (tur24): mikrofon düğmesine tek dokunuş — döngüyü aç/kapat. */
    onVoiceQuickTap: () -> Unit = {},
    /** Döngü aktif mi — mikrofon düğmesi bu durumda yalnız kapatır. */
    jarvisLoopActive: Boolean = false,
    /** Asistan balonunu seslendir/durdur — (balon anahtarı, metin). */
    onSpeak: (String, String) -> Unit = { _, _ -> },
    /**
     * Uzun basma menüsü eylemi (sesli/slash). `MainActivity` bunu
     * `ChatViewModel.runSlash` ile bağlar; ChatItemView kendi menüsünü açar.
     */
    onBubbleAction: (BubbleAction, String) -> Unit = { _, _ -> },
    /**
     * Tur-13: asistan modu şeridi — "yanıtı otomatik oku" anahtarının durumu
     * (`AppSettings.assistantAutoRead`).
     */
    autoReadAssistant: Boolean = true,
    /** Anahtar değişti — Ayarlar'daki aynı değere yazılır (tek kaynak). */
    onToggleAssistantAutoRead: (Boolean) -> Unit = {},
    /** Asistan modundan çık — normal sohbet davranışına dön. */
    onExitAssistantMode: () -> Unit = {},
    fullChatFlow: Boolean = false,
    onFullChatFlow: (Boolean) -> Unit = {},
    conversationNamespace: String = "local",
    readingEnabled: Boolean = true,
    onRefreshSubagents: () -> Unit = {},
    onOpenChildSession: (String) -> Unit = {},
    onBackToFeed: (() -> Unit)? = null,
    onOpenWebDashboard: (() -> Unit)? = null,
    projectBreadcrumb: String? = null,
    onAssignProject: (() -> Unit)? = null,
    latencyMs: Long? = null,
    onReconnect: () -> Unit = {},
    queuedOutbox: List<com.hermes.mobile.data.PersistedOutboxItem> = emptyList(),
    onRetryOutbox: () -> Unit = {},
    onClearOutbox: () -> Unit = {},
) {
    // Sheet burada açılıyor: taslak `draft` bu kompozablda, "satıra dokun →
    // taslağı doldur" akışı (onUsePrompt) ancak burada çalışabilir.
    var promptsSheet by remember { mutableStateOf(false) }
    var reasoningSheet by remember { mutableStateOf(false) }
    // KALAN-2: ⋯ → "Müdahale" bu diyaloğu açar (yalnız ajan çalışırken).
    var interventionOpen by remember { mutableStateOf(false) }
    val textContext = LocalContext.current
    val textToolsScope = rememberCoroutineScope()
    val openExternalLink = rememberExternalLinkOpener()
    val shelf = remember(textContext) { com.hermes.mobile.data.MessageShelfStore(textContext) }
    val savedMessages by shelf.messages.collectAsStateWithLifecycle()
    val canonicalSession = state.storedSessionId ?: state.sessionId
    val messageScope = canonicalSession?.takeIf(String::isNotBlank)?.let { "$conversationNamespace|$it" }
    val pinnedMessages = remember(savedMessages, messageScope) { savedMessages.filter { it.scope == messageScope } }
    val entries = remember(state.items) { chatTextEntries(state.items) }
    var conversationToolsOpen by remember { mutableStateOf(false) }
    var inspectedMessage by remember { mutableStateOf<ChatTextEntry?>(null) }
    var pendingExportPath by rememberSaveable { mutableStateOf<String?>(null) }
    val exportDocument = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/markdown")) { uri ->
        val path = pendingExportPath
        pendingExportPath = null
        if (path != null) textToolsScope.launch {
            val file = java.io.File(path)
            if (file.parentFile?.canonicalPath != textContext.cacheDir.canonicalPath || !file.name.startsWith("chat-export-")) return@launch
            try {
                if (uri != null) {
                    withContext(Dispatchers.IO) {
                        requireNotNull(textContext.contentResolver.openOutputStream(uri)).use { output ->
                            file.inputStream().use { it.copyTo(output) }
                        }
                    }
                    android.widget.Toast.makeText(textContext, "Sohbet kaydedildi", android.widget.Toast.LENGTH_SHORT).show()
                }
            } catch (_: Exception) {
                android.widget.Toast.makeText(textContext, "Sohbet kaydedilemedi", android.widget.Toast.LENGTH_LONG).show()
            } finally { file.delete() }
        }
    }
    fun togglePin(entry: ChatTextEntry) {
        val scope = messageScope ?: return
        runCatching { shelf.toggle(com.hermes.mobile.data.PinnedChatMessage(scope, entry.key, entry.role, entry.text, System.currentTimeMillis())) }
            .onFailure { android.widget.Toast.makeText(textContext, it.message ?: "Mesaj sabitlenemedi", android.widget.Toast.LENGTH_LONG).show() }
    }
    LaunchedEffect(messageScope) { shelf.refresh() }

    var draft by rememberSaveable { mutableStateOf("") }
    val clipboard = androidx.compose.ui.platform.LocalClipboardManager.current

    LaunchedEffect(sharedText) {
        val incoming = sharedText ?: return@LaunchedEffect
        // Yazmakta olduğu bir şey varsa üstüne yazma, altına ekle.
        draft = if (draft.isBlank()) incoming else draft + "\n" + incoming
        onSharedTextConsumed()
    }

    // Sesli mesajdan gelen metin: "otomatik gönder" KAPALIYKEN buraya düşer.
    // Taslak doluysa üstüne yazmaz, altına ekler (paylaşılan metinle aynı kural).
    LaunchedEffect(voicePrefill) {
        val incoming = voicePrefill ?: return@LaunchedEffect
        draft = if (draft.isBlank()) incoming else draft + "\n" + incoming
        onVoicePrefillConsumed()
    }
    val listState = remember(messageScope, fullChatFlow) { LazyListState() }
    var followBottom by remember(messageScope, fullChatFlow) { mutableStateOf(false) }
    var openingHandled by remember(messageScope, fullChatFlow) { mutableStateOf(false) }
    var seenThrough by remember(messageScope, fullChatFlow) { androidx.compose.runtime.mutableIntStateOf(-1) }

    // Tur-8 klavye düzeltmesi: klavye açılınca görünür alan kısalıyor;
    // LazyColumn konumu İLK görünür öğeye göre koruduğu için en alttaki
    // satırlar görünmez oluyordu ("metin yutulmuş"). Bu bayrak KULLANICI
    // NİYETİDİR: yalnız kullanıcı kaydırırken güncellenir, yerleşimin
    // kısalması niyeti bozmaz.
    var userPinnedBottom by remember(messageScope, fullChatFlow) { mutableStateOf(false) }
    // Klavye görünür mü (imePadding ile aynı inset kaynağı).
    val imeVisible = WindowInsets.isImeVisible

    // Ardışık araç çağrıları tek satıra katlanır; ham liste bozulmadan yalnız
    // görüntüleme katmanında gruplanır. RENDER EDİLEN liste budur — kaydırma
    // hedefi de bundan hesaplanır (tur-2 K1: eski kod ham items.lastIndex'i
    // katlanmış rows'a uyguluyor, taşkın indeks balonu header'ın altına
    // itip İLK SATIRI kırpıyordu).
    val rows = remember(state.items, fullChatFlow) {
        if (fullChatFlow) state.items.map { ChatRow.Single(it) } else foldToolRuns(state.items)
    }

    // K18B-B: bot kimliği rozeti — her bot grubunun başında "ad+emoji+model"
    // afişi. Kimlik G1 roster kartından ([BotRosterStore] cihaz JSON'u),
    // model afişi oturumun AKTİF modelinden: model değişince afiş yenilenir.
    // Kullanıcı mesajlarında rozet YOK ([botBadgeRowKeys] yalnız bot
    // gruplarının ilk satırını döndürür — BotBadgeLogicTest).
    val appContext = LocalContext.current.applicationContext
    val rosterCards = remember { BotRosterStore(appContext).yukle() }
    val botBadge = remember(currentProfile, selectedProfile, state.currentModel) {
        resolveBotBadge(
            cards = rosterCards,
            profile = currentProfile ?: createSessionProfileArg(selectedProfile),
            model = state.currentModel,
        )
    }
    val botBadgeKeys = remember(rows, botBadge) {
        if (botBadge == null) emptySet() else botBadgeRowKeys(rows)
    }

    // M8 (patron eki) + TUR-31: "sona git" butonu — takip açıkken görülen
    // satır sayısı hatırlanır; takip kapalıyken gelen yeni satırlar
    // okunmamış sayacıdır. Buton en altta değilken HER ZAMAN erişilebilir.
    val scrollScope = rememberCoroutineScope()
    var seenRows by remember(messageScope) { androidx.compose.runtime.mutableIntStateOf(0) }
    LaunchedEffect(followBottom, rows.size) {
        if (followBottom) seenRows = rows.size
    }
    val unreadRows = unreadRowCount(rows.size, seenRows)

    // Kullanıcı bilinçli olarak yukarı kaydırırsa takip kapanır; alta dönünce
    // kendiliğinden açılır. (Eski kodda bayrağı false'a çeken hiçbir yol
    // yoktu — tek emniyet 'en altta değilse kaydırma' dalıydı.)
    LaunchedEffect(listState) {
        snapshotFlow {
            val info = listState.layoutInfo
            val total = if (openingHandled) info.totalItemsCount else 0
            val near = !listState.canScrollForward
            // Tur-8: kullanıcı niyeti — kaydırma sürerken "dipte" kararı
            // güncellenir; yerleşim değişimi (klavye) niyeti bozmaz.
            Triple(total, near, listState.isScrollInProgress)
        }.collect { (total, near, scrolling) ->
            if (total == 0) return@collect
            followBottom = near
            if (total <= 1 || near) userPinnedBottom = true
            else if (scrolling) userPinnedBottom = false
        }
    }

    // Tur-8: görünür alan KISALDIĞINDA (klavye açıldı) kullanıcı dipteyse dibe
    // yasla — LazyColumn konumu ilk görünür öğeye göre korunduğu için en
    // alttaki satırlar aksi hâlde görünmez oluyordu ("metin yutulmuş").
    // Ölçüt IME animasyonunun kaç kare sürdüğü DEĞİL, yerleşimin kendisidir:
    // viewportSize değişimi layoutInfo'dan (yerleşim sonrası) okunur, yani
    // yeni yüksekliğe göre hesaplanır. Kullanıcı yukarıdaysa dokunulmaz.
    val currentRows by rememberUpdatedState(rows)
    LaunchedEffect(listState) {
        snapshotFlow { listState.layoutInfo.viewportSize.height }
            .distinctUntilChanged()
            .collect {
                if (!openingHandled || !shouldPinToBottom(userPinnedBottom, listState.isScrollInProgress, currentRows.isEmpty())) return@collect
                listState.scrollToItem(currentRows.lastIndex, LAST_ROW_END)
            }
    }

    // Tur-2 K1: akışta izleme her mesaj türünde güncellenmeli — eski efekt
    // yalnız Thinking uzayan metni görüyordu, akan Assistant/Tool'da
    // kaydırma tetiklenmiyordu. Saf imza (test: ChatScrollTest) her
    // büyüme/eklenmede değişir.
    val streamSig = remember(state.items) { streamSignature(state.items) }
    LaunchedEffect(messageScope, streamSig, fullChatFlow, openingHandled) {
        if (!openingHandled || state.historyLoading || rows.isEmpty() || !followBottom) return@LaunchedEffect
        // Son balonun SONUNA yasla. Başına yaslamak ekrandan uzun yanıtta akan
        // satırları ekranın altında bırakıyordu.
        listState.scrollToItem(rows.lastIndex, LAST_ROW_END)
    }

    // Opening is one transaction: restore first, then enable follow/read tracking.
    // A streaming/live item may have no server timestamp; content anchors survive that reload.
    val scrollPosContext = LocalContext.current.applicationContext
    val scrollPosStore = remember { ChatScrollPositionStore(scrollPosContext) }
    val identityCache = remember(messageScope) { ChatReadIdentityCache() }
    val readableRows = remember(rows) { readableChatRows(rows, identityCache) }
    var firstUnreadAt by remember(messageScope, fullChatFlow) { mutableStateOf<Int?>(null) }
    LaunchedEffect(messageScope, fullChatFlow, state.historyLoading, rows.isEmpty()) {
        if (state.historyLoading) { openingHandled = false; return@LaunchedEffect }
        if (openingHandled || rows.isEmpty()) return@LaunchedEffect
        val cursor = messageScope?.let(scrollPosStore::read)
        val target = chatOpeningPosition(readableRows, rows.size, cursor)
        firstUnreadAt = target.index.takeIf { target.hasUnread }
        listState.scrollToItem(target.index)
        seenThrough = if (target.hasUnread) target.index - 1 else -1
        seenRows = if (target.hasUnread) target.index else rows.size
        followBottom = !target.hasUnread
        userPinnedBottom = !target.hasUnread
        openingHandled = true
    }

    val readingOwner = androidx.lifecycle.compose.LocalLifecycleOwner.current
    val refreshSubagents by rememberUpdatedState(onRefreshSubagents)
    LaunchedEffect(state.sessionId, readingOwner) {
        if (state.sessionId != null) readingOwner.lifecycle.repeatOnLifecycle(androidx.lifecycle.Lifecycle.State.RESUMED) {
            while (true) { refreshSubagents(); kotlinx.coroutines.delay(8_000) }
        }
    }
    val readingActive = readingEnabled && !promptsSheet && !reasoningSheet &&
        !conversationToolsOpen && inspectedMessage == null
    LaunchedEffect(messageScope, readableRows, openingHandled, state.historyLoading, readingActive, readingOwner) {
        val scope = messageScope ?: return@LaunchedEffect
        if (!openingHandled || state.historyLoading || !readingActive) return@LaunchedEffect
        readingOwner.lifecycle.repeatOnLifecycle(androidx.lifecycle.Lifecycle.State.RESUMED) {
            androidx.compose.runtime.withFrameNanos { }
            snapshotFlow {
                val info = listState.layoutInfo
                // A tall message is not read just because its first line is on screen.
                info.visibleItemsInfo.filter { it.index < rows.size &&
                    it.offset + it.size <= info.viewportEndOffset }.maxOfOrNull { it.index }
            }.distinctUntilChanged().collect { visibleEnd ->
                val last = readableRows.lastOrNull { it.index <= (visibleEnd ?: -1) && !it.streaming }
                    ?: return@collect
                if (last.index <= seenThrough) return@collect
                seenThrough = last.index
                scrollPosStore.save(scope, com.hermes.mobile.data.ChatReadCursor(last.anchor, last.timestamp))
            }
        }
    }

    var chromeVisible by rememberSaveable(messageScope) { mutableStateOf(false) }
    var chromeMenuOpen by remember { mutableStateOf(false) }
    LaunchedEffect(chromeVisible, chromeMenuOpen) {
        if (chromeVisible && !chromeMenuOpen) { kotlinx.coroutines.delay(7_000); chromeVisible = false }
    }
    val chromeActionLabel = S.t2("Sohbet araçlarını aç", "Show chat tools")
    Box(Modifier.fillMaxSize().semantics {
        customActions = listOf(CustomAccessibilityAction(chromeActionLabel) { chromeVisible = true; true })
    }.pointerInput(messageScope) {
        // Observe only the right-edge reveal; leave scrolling, text selection and the left drawer intact.
        awaitPointerEventScope {
            var start: androidx.compose.ui.geometry.Offset? = null
            while (true) {
                val event = awaitPointerEvent(androidx.compose.ui.input.pointer.PointerEventPass.Initial)
                val point = event.changes.firstOrNull()
                if (point == null || event.changes.size != 1) { start = null; continue }
                if (point.pressed && !point.previousPressed) start = point.position.takeIf { it.x > size.width - 32.dp.toPx() }
                val origin = start
                if (origin != null && point.pressed) {
                    val dx = point.position.x - origin.x
                    if (dx < -72.dp.toPx() && kotlin.math.abs(point.position.y - origin.y) < -dx * .5f) {
                        chromeVisible = true; start = null
                    }
                }
                if (!point.pressed) start = null
            }
        }
    }) {
    Column(Modifier.fillMaxSize().imePadding()) {

        if (!chromeVisible) {
            ChatCompactTopBar(
                state = state,
                latencyMs = latencyMs,
                onOpenDrawer = onOpenDrawer,
                onReconnect = onReconnect,
                onNewSession = onNewSession,
                onExpandTools = { chromeVisible = true },
            )
        }

        if (!projectBreadcrumb.isNullOrBlank() || (!canonicalSession.isNullOrBlank() && onAssignProject != null)) {
            Row(
                Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 3.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Surface(
                    onClick = { onAssignProject?.invoke() },
                    color = HermesColors.SurfaceCard,
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier
                        .weight(1f)
                        .border(
                            1.dp,
                            if (projectBreadcrumb.isNullOrBlank()) HermesColors.Busy.copy(alpha = 0.45f) else HermesColors.Border,
                            RoundedCornerShape(10.dp),
                        ),
                ) {
                    Row(
                        Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Text(
                            text = if (projectBreadcrumb.isNullOrBlank()) {
                                "📁 " + S.t2("+ Projeye Ata", "+ Assign Project")
                            } else {
                                "📁 $projectBreadcrumb"
                            },
                            color = if (projectBreadcrumb.isNullOrBlank()) HermesColors.Busy else HermesColors.TextPrimary,
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.Medium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f),
                        )
                        if (!projectBreadcrumb.isNullOrBlank()) {
                            Text(
                                text = S.t2("Değiştir", "Change"),
                                color = HermesColors.Midground,
                                style = MaterialTheme.typography.labelSmall,
                            )
                        }
                    }
                }
                if (!canonicalSession.isNullOrBlank()) {
                    Surface(
                        onClick = onFork,
                        color = HermesColors.SurfaceCard,
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier.border(1.dp, HermesColors.Border, RoundedCornerShape(10.dp)),
                    ) {
                        Text(
                            text = S.t2("🌿 Alt Dal", "🌿 Branch"),
                            color = HermesColors.TextPrimary,
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 7.dp),
                        )
                    }
                }
                if (onBackToFeed != null) {
                    Surface(
                        onClick = onBackToFeed,
                        color = HermesColors.Midground.copy(alpha = 0.14f),
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier.border(1.dp, HermesColors.Midground.copy(alpha = 0.4f), RoundedCornerShape(10.dp)),
                    ) {
                        Text(
                            text = S.t2("🗂 Pano", "🗂 Board"),
                            color = HermesColors.Midground,
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier.padding(horizontal = 9.dp, vertical = 7.dp),
                        )
                    }
                }
            }
        }

        val a11yRunning = remember(textContext) {
            com.hermes.mobile.data.HermesAccessibilityService.isRunning()
        }
        var a11yBannerDismissed by rememberSaveable { mutableStateOf(false) }
        if (!a11yRunning && !a11yBannerDismissed) {
            Surface(
                color = HermesColors.Surface,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 4.dp),
                shape = RoundedCornerShape(8.dp),
            ) {
                Row(
                    modifier = Modifier.padding(start = 10.dp, end = 4.dp, top = 4.dp, bottom = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier
                            .weight(1f)
                            .clickable {
                                com.hermes.mobile.data.HermesAccessibilityService.openPermissionSettings(textContext)
                            }
                            .padding(vertical = 3.dp),
                    ) {
                        Icon(
                            Icons.Default.Bolt,
                            contentDescription = null,
                            tint = HermesColors.Midground,
                            modifier = Modifier.requiredSize(16.dp),
                        )
                        Spacer(Modifier.width(6.dp))
                        Text(
                            text = S.t2(
                                "Asistanın ekrana dokunabilmesi için Erişilebilirlik iznini aç",
                                "Enable Accessibility for full assistant phone control",
                            ),
                            color = HermesColors.TextPrimary,
                            style = MaterialTheme.typography.labelSmall,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f),
                        )
                        Spacer(Modifier.width(6.dp))
                        Text(
                            text = S.t2("Aç ↗", "Open ↗"),
                            color = HermesColors.Midground,
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.Bold,
                        )
                    }
                    IconButton(
                        onClick = { a11yBannerDismissed = true },
                        modifier = Modifier.size(26.dp),
                    ) {
                        Icon(
                            Icons.Default.Close,
                            contentDescription = S.t2("Gizle", "Dismiss"),
                            tint = HermesColors.TextFaint,
                            modifier = Modifier.size(15.dp),
                        )
                    }
                }
            }
        }

        SubagentActivityPanel(state.subagents, onOpenChildSession = onOpenChildSession)
        if(onOpenWebDashboard!=null && state.items.filterIsInstance<ChatItem.Notice>().any{it.isError && com.hermes.mobile.unsupportedConversationProtocol(it.text)}) {
            Column(Modifier.fillMaxWidth().padding(12.dp)) {
                Text(S.t2("Bu sunucu yerel sohbetin bazı komutlarını desteklemiyor. Güncel web arayüzünden devam edebilirsin.","This server does not support some native chat commands. Continue in its current web interface."),style=MaterialTheme.typography.bodySmall)
                androidx.compose.material3.FilledTonalButton(onClick=onOpenWebDashboard,modifier=Modifier.fillMaxWidth()){Text("Hermes Web’i aç")}
            }
        }
        Box(Modifier.weight(1f)) {
            // KALAN-1: geçmiş yüklenirken boş ekran yerine iskelet balonlar
            // (boş-sohbet öneri ekranı ile "henüz gelmedi" karışmasın).
            val historyPlaceholder = skeletonRowCount(state.historyLoading, state.items.size, placeholder = 4)
            if (state.items.isEmpty() && historyPlaceholder > 0) {
                ChatSkeleton(
                    modifier = Modifier.align(Alignment.TopCenter).padding(top = 14.dp),
                    rows = historyPlaceholder,
                )
            } else if (state.items.isEmpty()) {
                EmptyChatHint(
                    Modifier.align(Alignment.Center),
                    state.connection,
                    onSuggestion,
                    // Chip'ler mesaj GÖNDERMEZ, taslağa yazar — promptlar uzun,
                    // model seçimi önemli; gönderimi kullanıcı/IME yapar.
                    onUsePrompt = { prompt ->
                        draft = if (draft.isBlank()) prompt else draft + "\n" + prompt
                    },
                    savedPrompts = savedPrompts,
                    onOpenPrompts = { promptsSheet = true },
                    onOpenServers = onOpenServers,
                )
            } else {
                // rows yukarıda hesaplandı (render + kaydırma tek kaynak).
                // Tur-14: her satırın üstüne gün ayırıcı gerekir mi — önceki
                // damgalı mesajın tarihine bakılır (saf needsDaySeparator).
                val prevTsByKey = remember(rows) {
                    val m = HashMap<String, Double?>()
                    var last: Double? = null
                    rows.forEach { r ->
                        val ts = (r as? ChatRow.Single)?.item?.let { o ->
                            when (o) {
                                is ChatItem.User -> o.ts
                                is ChatItem.Assistant -> o.ts
                                else -> null
                            }
                        }
                        m[r.key] = last
                        if (ts != null) last = ts
                    }
                    m
                }
                LazyColumn(
                    state = listState,
                    modifier = Modifier.fillMaxSize().padding(horizontal = 14.dp),
                    verticalArrangement = Arrangement.spacedBy(9.dp),
                ) {
                    itemsIndexed(rows, key = { _, r -> r.key }) { rowIndex, row ->
                        Column(
                            // Tur22 madde-1: mesaj girişi — fade + 20dp kayma
                            // (graphicsLayer, layout'a dokunmaz → topuklama yok).
                            Modifier.messageEntrance(row.key),
                        ) {
                            if (rowIndex == firstUnreadAt) Text(
                                S.t2("Okunmamış mesajlar", "Unread messages"),
                                color = HermesColors.Midground, style = MaterialTheme.typography.labelMedium,
                                modifier = Modifier.padding(vertical = 8.dp),
                            )
                            val prevTs = prevTsByKey[row.key]
                            val ts = (row as? ChatRow.Single)?.item?.let { o ->
                                when (o) {
                                    is ChatItem.User -> o.ts
                                    is ChatItem.Assistant -> o.ts
                                    else -> null
                                }
                            }
                            if (needsDaySeparator(prevTs, ts)) {
                                DaySeparatorRow(daySeparatorLabel(ts))
                            }
                            // K18B-B: bot grubu başında kimlik rozeti (gün
                            // ayırıcının altında, mesajın üstünde).
                            if (row.key in botBadgeKeys) {
                                botBadge?.let { BotBadgeRow(it) }
                            }
                            when (row) {
                                is ChatRow.Single -> ChatItemView(
                                    row.item,
                                    onApproval,
                                    onOpenFile,
                                    onOpenLink = openExternalLink,
                                    onInspect = { inspectedMessage = it },
                                    pinned = pinnedMessages.any { it.key == row.item.key },
                                    onPin = if (messageScope == null) null else { entry -> togglePin(entry) },
                                    fullFlow = fullChatFlow,
                                    onSpeak = onSpeak,
                                    onBubbleAction = onBubbleAction,
                                    speakKey = voice.speak.key,
                                    speakBusy = voice.speak.phase ==
                                        com.hermes.mobile.data.VoiceSpeakLogic.Phase.Downloading,
                                )
                                is ChatRow.Tools -> Column {
                                    ToolActivityRow(
                                        row.entries,
                                        label = if (S.lang == Lang.TR) DETAIL_ROW_TR else DETAIL_ROW_EN,
                                    )
                                    // Images the tools looked at stay visible, as on Hermes Desktop.
                                    ToolImages(row.entries)
                                }
                            }
                        }
                    }
                    item { Spacer(Modifier.height(6.dp)) }
                }
            }

            // M8 + TUR-31: "sona git" yüzen butonu — en altta değilken sağ
            // altta HER ZAMAN erişilebilir; basınca animasyonlu sona kayar,
            // okunmamış sayısı rozet olarak.
            if (scrollButtonVisible(followBottom, rows.isEmpty())) {
                ScrollToBottomButton(
                    unread = unreadRows,
                    modifier = Modifier
                        .align(Alignment.BottomEnd)
                        .padding(end = 14.dp, bottom = 10.dp),
                    onClick = {
                        scrollScope.launch {
                            listState.animateScrollToItem(rows.lastIndex, LAST_ROW_END)
                        }
                    },
                )
            }
        }

        // Sesli kipte söylenen canlı olarak gösterilir; kullanıcı ne anlaşıldığını görür.
        if (state.voicePartial.isNotBlank()) {
            Text(
                state.voicePartial,
                color = HermesColors.Midground,
                style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier.padding(horizontal = 18.dp, vertical = 4.dp),
            )
        }

        // TUR-29A: AITypingIndicator benzeri durum göstergesi — ajan meşgul ama
        // hiçbir şey akmıyorsa (araç çağrısı sürüyor / ilk token bekleniyor)
        // üç nokta nabız atar; akış başlayınca imleç zaten var, gösterge çekilir.
        if (typingIndicatorVisible(state.agentBusy, state.items)) {
            TypingIndicator(Modifier.padding(horizontal = 18.dp, vertical = 3.dp))
        }

        state.statusLine?.takeIf { !fullChatFlow }?.let { line ->
            Text(
                line,
                style = MonoTextStyle,
                color = HermesColors.TextFaint,
                modifier = Modifier.padding(horizontal = 18.dp, vertical = 3.dp),
            )
        }

        if (state.steerQueued) {
            Text(
                S.t2("Direktif kuyrukta — ajan sıradaki adımında işleyecek", "Directive queued — the agent will process it on its next step"),
                style = MonoTextStyle,
                color = HermesColors.Midground,
                modifier = Modifier.padding(horizontal = 18.dp, vertical = 3.dp).testTag("k24_steer_queued"),
            )
        }

        // Bot (profil) ataması: SpeedLine'ın ÜSTÜNDE yatay çipler —
        // "Yönlendirici" (varsayılan) + profiller. Mevcut oturumda kilitli.
        // Tur-8 kararı (GİZLE): klavye açıkken bu çip satırı gizlenir. Bot
        // seçimi oturum BAŞINDA yapılan bir karar; yazarken mesaj alanına
        // ~36dp kazandırmak daha değerli (kullanıcı şikâyeti: klavye açıkken
        // içerik sıkışıyor). Klavye kapanınca satır aynı yerine döner.
        // Yazma hızı: tek satır + akan shimmer. message.complete'te değerler
        // donar; satır 600 ms sönüşle kalkar. Akış AYNI sayfada toplanıyor ama
        // collect SpeedRow içinde: her pencere yalnız bu satırı yeniden derler.
        SpeedRow(speed)

        // Seslendirme satırı: indiriliyor (soğuk motor uyarısı 8 sn sonra) /
        // çalıyor / son hata. Aynı satır balonun hoparlör ikonuna da bağlı.
        com.hermes.mobile.data.VoiceSpeakLogic
            .statusLine(voice.speak, ::tr)
            ?.let { line ->
                Text(
                    line,
                    color = if (voice.speak.phase == com.hermes.mobile.data.VoiceSpeakLogic.Phase.Idle)
                        HermesColors.Danger else HermesColors.Midground,
                    style = MaterialTheme.typography.labelSmall,
                    modifier = Modifier.padding(horizontal = 18.dp, vertical = 2.dp),
                )
            }

        // ── Telefon asistanı şeridi (tur-13) ─────────────────────────────
        // Asistan modunda bas-konuş ÖNE ÇIKAR: faz ipucu + "yanıtı otomatik
        // oku" anahtarı + çıkış. Mikrofonu açan tek şey kullanıcının basışı;
        // bu şerit yalnız durumu gösterir.
        if (state.assistantMode) {
            AssistantBanner(
                phase = com.hermes.mobile.data.AssistantModeLogic.phase(
                    active = true,
                    record = voice.record,
                    speak = voice.speak,
                    agentBusy = state.agentBusy,
                ),
                level = voiceSpeakLevel,
                autoRead = autoReadAssistant,
                onToggleAutoRead = onToggleAssistantAutoRead,
                onExit = onExitAssistantMode,
            )
        }

        // Tur-19 FR-003: eşzamanlılık şeridi — composer'ın hemen üstü, tek
        // satır; klavye açılınca ProfileChips ile birlikte kalkar.
        if (!imeVisible && statusStrip != null) {
            statusStrip()
        }

        // v9.3.0: Çevrimdışı kalıcı kuyruk şeridi — uygulama kapansa da korunan bekleyen mesajlar
        if (queuedOutbox.isNotEmpty()) {
            OutboxQueueStrip(
                items = queuedOutbox,
                online = state.connection is ConnectionState.Open,
                onRetry = onRetryOutbox,
                onClear = onClearOutbox,
            )
        }

        // v9.4.0: Orijinal Hermes tarzı oturum token akışı & yapılan işlemler şeridi
        ChatSessionTelemetryBar(
            state = state,
            speed = speed,
            fullChatFlow = fullChatFlow,
            onToggleFullChatFlow = onFullChatFlow,
        )

        // Antigravity (AGY) tarzı hızlı model + düşünme çubuğu — composer'ın hemen üstünde,
        // başparmak mesafesinde her zaman görünür.
        AgyComposerModelBar(
            currentModel = state.currentModel,
            currentProvider = state.currentProvider,
            reasoningLevel = reasoningLevel,
            online = state.connection is ConnectionState.Open,
            onOpenModelPicker = onOpenModelPicker,
            onOpenReasoning = { onOpenReasoning(); reasoningSheet = true },
        )

        ChatComposer(
            draft = draft,
            // Yazmak her zaman açık; kopukken mesaj kuyruğa giriyor.
            enabled = !state.historyLoading,
            online = state.connection is ConnectionState.Open,
            agentBusy = state.agentBusy,
            attachments = state.attachments,
            voiceMode = state.voiceMode,
            voiceRecord = voice.record,
            onVoiceHoldStart = onVoiceHoldStart,
            onVoiceHoldRelease = onVoiceHoldRelease,
            onVoiceCancel = onVoiceCancel,
            onVoiceQuickTap = onVoiceQuickTap,
            jarvisLoopActive = jarvisLoopActive,
            onDraftChange = { draft = it },
            onSend = {
                onSend(draft)
                draft = ""
            },
            onStop = onStop,
            onPickImage = onPickImage,
            onPickFile = onPickFile,
            onPickUyapFile = onPickUyapFile,
            onPasteUrl = {
                // Panodaki metni taslağın sonuna ekler — URL, hata çıktısı,
                // başka uygulamadan kopyalanan parça.
                clipboard.getText()?.text?.takeIf { it.isNotBlank() }?.let { text ->
                    draft = if (draft.isBlank()) text else draft + "\n" + text
                }
            },
            onOpenSnippets = onOpenCommands,
            onDictate = onDictate,
            onRemoveAttachment = onRemoveAttachment,
        )
    }
    AnimatedVisibility(visible = chromeVisible, modifier = Modifier.align(Alignment.TopCenter)) {
        Surface(color = HermesColors.Background, shadowElevation = 8.dp, modifier = Modifier.fillMaxWidth()) {
            ChatHeader(
                state, onNewSession, onToggleHandsFree, onOpenModelPicker, onOpenCommands, onOpenProfiles,
                onOpenReasoning = { onOpenReasoning(); reasoningSheet = true }, onIntervene = { interventionOpen = true },
                onFork = onFork, onStop = onStop, activeProfileName = activeProfileName,
                onOpenDrawer = onOpenDrawer, fullChatFlow = fullChatFlow, onFullChatFlow = onFullChatFlow,
                onContinueInCar = onContinueInCar, onOpenTextTools = { conversationToolsOpen = true },
                onBackToFeed = onBackToFeed, onOpenWebDashboard = onOpenWebDashboard,
                onMenuVisibility = { chromeMenuOpen = it },
            )
        }
    }
    }

    if (promptsSheet) {
        PromptsSheet(
            prompts = savedPrompts,
            onSave = onSavePrompt,
            onUpdate = onUpdatePrompt,
            onDelete = onDeletePrompt,
            // Chip akışıyla aynı kural: draft doluysa sonuna eklenir.
            onUsePrompt = { prompt ->
                draft = if (draft.isBlank()) prompt else draft + "\n" + prompt
            },
            onImprove = onImprovePrompt,
            onDismiss = { promptsSheet = false },
        )
    }

    if (reasoningSheet) {
        ReasoningSheet(
            selected = reasoningLevel,
            onLevel = { lvl -> onReasoningLevel(lvl); reasoningSheet = false },
            showLiveThinking = showLiveThinking,
            onShowLiveThinking = onShowLiveThinking,
            onDismiss = { reasoningSheet = false },
        )
    }

    // KALAN-2: açık sohbetten çalışan ajana müdahale — Canlı sekmesindeki
    // diyaloğun aynısı (tek sözleşme: "Ekle" turu kesmez, "Yönlendir" çevirir).
    if (interventionOpen) {
        InterventionDialog(
            session = interventionSession(state),
            title = state.topic.takeIf { it.isNotBlank() } ?: S.t2("Oturum", "Session"),
            sending = false,
            onDismiss = { interventionOpen = false },
            onSubmit = { kind, text ->
                onIntervene(kind, text)
                interventionOpen = false
            },
        )
    }

    if (conversationToolsOpen) ConversationToolsSheet(
        title = state.topic, entries = entries, pinned = pinnedMessages,
        onInspect = { conversationToolsOpen = false; inspectedMessage = it },
        onUnpin = { togglePin(ChatTextEntry(it.key, it.role, it.text)) },
        onExport = {
            val snapshot = exportChatMarkdown(state.topic, entries)
            val filename = chatExportFilename(state.topic)
            textToolsScope.launch {
                var prepared: java.io.File? = null
                try {
                    val file = withContext(Dispatchers.IO) {
                        java.io.File.createTempFile("chat-export-", ".md", textContext.cacheDir).also {
                            prepared = it
                            it.writeText(snapshot)
                        }
                    }
                    pendingExportPath = file.absolutePath
                    exportDocument.launch(filename)
                } catch (error: Exception) {
                    prepared?.delete()
                    pendingExportPath = null
                    if (error is kotlinx.coroutines.CancellationException) throw error
                    android.widget.Toast.makeText(textContext, "Sohbet dışa aktarılamadı", android.widget.Toast.LENGTH_LONG).show()
                }
            }
        },
        onDismiss = { conversationToolsOpen = false },
    )
    inspectedMessage?.let { entry -> SelectableMessageSheet(entry,
        pinned = pinnedMessages.any { it.key == entry.key },
        onPin = if (messageScope == null) null else { { togglePin(entry) } },
        onDismiss = { inspectedMessage = null },
    ) }
}

/**
 * Müdahale diyaloğu bir `LiveSession` bekliyor; açık sohbette elimizde yalnız
 * sohbet state'i var. Köprü saf ve önemsiz görünse de tek yerde tutuluyor:
 * başlık boşsa "Sohbet" yazılır (diyalog başlığı boş çıkmasın).
 */
fun interventionSession(state: ChatState): com.hermes.mobile.data.LiveSession =
    com.hermes.mobile.data.LiveSession(
        id = state.sessionId.orEmpty(),
        sessionKey = state.sessionId.orEmpty(),
        title = state.topic,
    )

/** ⋯ menüsü etiketi — dile göre. */
@Composable
private fun chatMenuLabel(action: ChatMenuAction): String = when (action) {
    ChatMenuAction.Model -> S.t2("Model ve profiller", "Model and profiles")
    ChatMenuAction.Reasoning -> S.t2("Düşünme", "Thinking")
    ChatMenuAction.Intervene -> S.t2("Müdahale…", "Steer…")
    ChatMenuAction.Fork -> S.t2("Çatalla", "Fork")
    ChatMenuAction.Stop -> S.t2("Durdur", "Stop")
}

/** ⋯ menüsü ikonu — saf eşleme (dil bağımsız). */
private fun chatMenuIcon(action: ChatMenuAction) = when (action) {
    ChatMenuAction.Model -> Icons.Default.Tune
    ChatMenuAction.Reasoning -> Icons.Default.Psychology
    ChatMenuAction.Intervene -> Icons.Default.EditNote
    ChatMenuAction.Fork -> Icons.AutoMirrored.Filled.CallSplit
    ChatMenuAction.Stop -> Icons.Default.Stop
}

@Composable
private fun ChatHeader(
    state: ChatState,
    onNewSession: () -> Unit,
    onToggleHandsFree: () -> Unit,
    onOpenModelPicker: () -> Unit,
    onOpenCommands: () -> Unit,
    onOpenProfiles: () -> Unit,
    onOpenReasoning: () -> Unit,
    onIntervene: () -> Unit,
    onFork: () -> Unit,
    onStop: () -> Unit,
    activeProfileName: String,
    onOpenDrawer: () -> Unit = {},
    fullChatFlow: Boolean = true,
    onFullChatFlow: (Boolean) -> Unit = {},
    onContinueInCar: () -> Unit = {},
    onOpenTextTools: () -> Unit = {},
    onBackToFeed: (() -> Unit)? = null,
    onOpenWebDashboard: (() -> Unit)? = null,
    onMenuVisibility: (Boolean) -> Unit = {},
) {
    var menuOpen by remember { mutableStateOf(false) }
    LaunchedEffect(menuOpen) { onMenuVisibility(menuOpen) }
    // Tur-4 (P2 #7): model etiketi ve "bağlı" rozeti üst şeritten ÇIKTI.
    // Bağlantı yalnız KOPUNCA görünür (kırmızı "bağlantı yok"); sağlıklı
    // durumda sessiz — Telegram da "bağlıyım" demez.
    val problem = when (val c = state.connection) {
        is ConnectionState.Open -> null
        is ConnectionState.Error -> S.t2("Bağlantı yok", "Offline")
        is ConnectionState.Connecting -> null
        // B3 (v6.3): kopuş sonrası yeniden bağlanma — durum göstergesi.
        is ConnectionState.Reconnecting -> com.hermes.mobile.data.WsBackoff.describe(c.attempt)
        is ConnectionState.Closed -> S.t2("bağlantı yok", "no connection")
        ConnectionState.Idle -> S.t2("bağlantı yok", "no connection")
    }

    Column(Modifier.fillMaxWidth()) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 52.dp)
            .padding(start = 12.dp, end = 4.dp, top = 6.dp, bottom = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (onBackToFeed != null) {
            IconButton(
                onClick = onBackToFeed,
                modifier = Modifier
                    .testTag("btn_back_to_feed")
                    .requiredSize(48.dp),
            ) {
                Icon(
                    Icons.AutoMirrored.Filled.ArrowBack,
                    contentDescription = S.t2("Tüm Akış", "All Feeds"),
                    tint = HermesColors.Midground,
                )
            }
        }
        // Tur-16: ☰ — oturum çekmecesi (Claude/Grok/Gemini: menü solda).
        // tur22-r1 düzeltme: 48dp KESİN kutu (requiredSize) + testTag — kanıt
        // dökümü artık tıklanabilir düğüm üzerinden deterministik çekilir.
        IconButton(
            onClick = onOpenDrawer,
            modifier = Modifier
                .testTag("t22_btn_sessions")
                .requiredSize(48.dp),
        ) {
            Icon(
                Icons.Default.Menu,
                contentDescription = S.t2("Oturumlar", "Sessions"),
                tint = HermesColors.TextMuted,
            )
        }
        com.hermes.mobile.ui.bots.LocalChatBotLook.current?.let { (palette, wing) ->
            com.hermes.mobile.ui.bots.BotOrb(
                palette, wing, Modifier.size(44.dp),
                if (state.agentBusy) com.hermes.mobile.ui.bots.OrbState.Thinking else com.hermes.mobile.ui.bots.OrbState.Idle,
                calm = true,
            )
        }
        Column(
            Modifier
                .weight(1f)
                .heightIn(min = 44.dp)
                .clip(MaterialTheme.shapes.medium)
                .clickable(onClick = onOpenModelPicker)
        ) {
            // Tek satır KONU (P3 #8): chrome ince, model orada durmaz.
            Text(
                state.topic.takeIf { displayLabel(it) != "?" } ?: "Hermes",
                color = HermesColors.TextPrimary,
                style = MaterialTheme.typography.bodyLarge,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            val headerModel = state.currentModel?.takeIf { it.isNotBlank() }?.let { AgyModelDisplay.formatModelName(it) }
                ?: S.t2("Model seç ▾", "Choose model ▾")
            Text(
                headerModel,
                color = HermesColors.TextMuted,
                style = MaterialTheme.typography.labelSmall,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            problem?.let {
                Text(it, color = HermesColors.Danger, style = MaterialTheme.typography.labelSmall, maxLines = 1)
            }
        }

        // Model, düşünme ve (ajan çalışırken) müdahale/durdurma tek ⋯ menüsünde.
        // Etiketsiz ikon: iç terminoloji (model adı, profil adı) üst şeride yazılmaz.
        Box {
            // tur22-r1: 48dp kesin kutu + tag (kanıt deterministik).
            IconButton(
                onClick = { menuOpen = true },
                modifier = Modifier
                    .testTag("t22_btn_menu")
                    .requiredSize(48.dp),
            ) {
                Icon(
                    Icons.Default.MoreVert,
                    contentDescription = S.t2("Menü", "Menu"),
                    tint = HermesColors.TextMuted,
                )
            }
            DropdownMenu(
                expanded = menuOpen,
                onDismissRequest = { menuOpen = false },
                containerColor = HermesColors.Surface,
            ) {
                DropdownMenuItem(
                    text = { Text(S.t2("Web Konsolu (9120) ↗", "Web Console (9120) ↗")) },
                    onClick = { menuOpen = false; onOpenWebDashboard?.invoke() },
                )
                DropdownMenuItem(
                    text = { Text(S.t2("Ara, sabitlenenler ve dışa aktar", "Search, pins and export")) },
                    onClick = { menuOpen = false; onOpenTextTools() },
                )
                DropdownMenuItem(
                    text = { Text(if (fullChatFlow) S.t2("Sade sohbet görünümü", "Compact chat view") else S.t2("Tüm akışı göster", "Show full flow")) },
                    onClick = { menuOpen = false; onFullChatFlow(!fullChatFlow) },
                )
                DropdownMenuItem(
                    text = { Text(S.t2("Android Auto’da devam et", "Continue in Android Auto")) },
                    enabled = !state.sessionId.isNullOrBlank() && !state.agentBusy,
                    onClick = { menuOpen = false; onContinueInCar() },
                )
                chatMenuActions(state.agentBusy, canFork = state.storedSessionId != null).forEach { action ->
                    DropdownMenuItem(
                        text = {
                            Text(
                                chatMenuLabel(action),
                                color = if (action == ChatMenuAction.Stop)
                                    HermesColors.Danger else HermesColors.TextPrimary,
                                style = MaterialTheme.typography.bodyMedium,
                            )
                        },
                        leadingIcon = {
                            Icon(
                                chatMenuIcon(action),
                                contentDescription = null,
                                tint = if (action == ChatMenuAction.Stop)
                                    HermesColors.Danger else HermesColors.TextMuted,
                                modifier = Modifier.size(18.dp),
                            )
                        },
                        onClick = {
                            menuOpen = false
                            when (action) {
                                ChatMenuAction.Model -> onOpenModelPicker()
                                ChatMenuAction.Reasoning -> onOpenReasoning()
                                ChatMenuAction.Intervene -> onIntervene()
                                ChatMenuAction.Fork -> onFork()
                                ChatMenuAction.Stop -> onStop()
                            }
                        },
                    )
                }
            }
        }

        // Başlıkta yalnız iki ikon: ses + yeni oturum. Komut paleti composer'ın
        // "Ek" menüsünde (onOpenSnippets = onOpenCommands), profil ⋯ içinde.
        // tur22-r1: 48dp kesin kutu + tag.
        IconButton(
            onClick = onToggleHandsFree,
            modifier = Modifier
                .testTag("t22_btn_voice")
                .requiredSize(48.dp),
        ) {
            Icon(
                if (state.handsFree) Icons.Default.RecordVoiceOver else Icons.Default.Headphones,
                contentDescription = if (state.handsFree)
                    S.t2("Sesli kipi kapat", "Turn voice mode off")
                else S.t2("Sesli sohbet", "Voice chat"),
                tint = if (state.handsFree) HermesColors.Online else HermesColors.TextMuted,
            )
        }

        // tur22-r1: 48dp kesin kutu + tag.
        IconButton(
            onClick = onNewSession,
            modifier = Modifier
                .testTag("t22_btn_new")
                .requiredSize(48.dp),
        ) {
            Icon(
                Icons.Default.Add,
                contentDescription = S.t2("Yeni sohbet", "New chat"),
                tint = HermesColors.Midground,
            )
        }
    }

    if (state.handsFree) VoiceBanner(state.voiceMode)
    }
}

/** Sesli kip açıkken ne yapıldığını gösteren şerit. */
@Composable
private fun VoiceBanner(mode: VoiceController.Mode) {
    val (text, tint) = when (mode) {
        VoiceController.Mode.Listening -> S.t2("Dinliyorum — konuşun", "Listening — go ahead") to HermesColors.Online
        VoiceController.Mode.Thinking -> S.t2("Düşünüyor…", "Thinking…") to HermesColors.Busy
        VoiceController.Mode.Speaking -> S.t2("Yanıtlıyor — durdurmak için dokunun", "Replying — tap to stop") to HermesColors.Midground
        VoiceController.Mode.Off -> S.t2("Sesli kip hazır", "Voice mode ready") to HermesColors.TextMuted
    }
    Row(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = 14.dp, vertical = 2.dp)
            .background(HermesColors.SurfaceDim, MaterialTheme.shapes.medium)
            .padding(horizontal = 12.dp, vertical = 7.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        StatusDot(tint, size = 7)
        Spacer(Modifier.width(8.dp))
        Text(text, color = tint, style = MaterialTheme.typography.bodySmall)
    }
}

/** Ajana yönelik örnekler — dile göre. */
@Composable
private fun suggestions(): List<String> =
    if (S.lang == Lang.EN) listOf(
        "Summarize gateway status and recent errors",
        "Show today's cron job results",
        "Summarize the latest report file",
        "List the connected MCP tools",
    ) else listOf(
        "Gateway durumunu ve son hataları özetle",
        "Bugünkü cron işlerinin sonucunu göster",
        "Son rapor dosyasını özetle",
        "Hangi MCP araçları bağlı, listele",
    )

/** Telefon eylemi örnekleri — niyet çözümleyici iki dili de anlıyor. */
@Composable
private fun phoneExamples(): List<String> =
    if (S.lang == Lang.EN) listOf(
        "open WhatsApp",
        "directions to Berlin",
        "battery",
        "turn on the flashlight",
    ) else PhoneIntent.EXAMPLES

@Composable
@OptIn(ExperimentalLayoutApi::class)
private fun EmptyChatHint(
    modifier: Modifier,
    connection: ConnectionState,
    onSuggestion: (String) -> Unit,
    onUsePrompt: (String) -> Unit,
    savedPrompts: List<SavedPrompt>,
    onOpenPrompts: () -> Unit,
    onOpenServers: () -> Unit = {},
) {
    Column(modifier.padding(horizontal = 28.dp), horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(14.dp)) {
        Text(S.t2("Ne yapalım?", "How can I help?"), color = HermesColors.TextPrimary,
            style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Medium)
        if (connection !is ConnectionState.Open) {
            Text(S.t2("Sohbet için Hermes sunucuna bağlan.", "Connect to your Hermes server to chat."),
                color = HermesColors.TextMuted, style = MaterialTheme.typography.bodyMedium)
            OutlinedButton(onClick = onOpenServers) { Text(S.t2("Bağlantıyı ayarla", "Set up connection")) }
        } else {
            val prompts = if (savedPrompts.isNotEmpty()) savedPrompts.take(3).map { it.label to it.text }
                else listOf(S.t2("Günümü planla", "Plan my day") to S.t2("Bugünkü işlerimi birlikte planlayalım.", "Help me plan today's tasks."),
                    S.t2("Bir fikri geliştirelim", "Explore an idea") to S.t2("Bir fikrimi seninle geliştirmek istiyorum.", "I want to develop an idea with you."),
                    S.t2("Bir şey sor", "Ask a question") to S.t2("Bir konuda yardımına ihtiyacım var.", "I need your help with something."))
            prompts.forEach { (label,body) ->
                OutlinedButton(onClick = { onUsePrompt(body) }, modifier = Modifier.fillMaxWidth()) { Text(label) }
            }
        }
    }
}

/** Görüntüleme satırı — ya tek öğe ya da katlanmış araç dizisi. */
internal sealed interface ChatRow {
    val key: String

    data class Single(val item: ChatItem) : ChatRow {
        override val key: String get() = item.key
    }

    data class Tools(override val key: String, val entries: List<ToolEntry>) : ChatRow
}

/** "Ayrıntı" satırının etiketi — katlanmış ajan günlüğü (tur-4 H). */
const val DETAIL_ROW_TR = "Ayrıntı"
const val DETAIL_ROW_EN = "Details"

/**
 * Ray/sohbet kaydırıcısı: yerleşim değişiminde (klavye açılması) dibe yaslama
 * kararı — tur-8. Kullanıcı NİYETİ (dipte mi) korunur; kaydırma sürüyorsa ya
 * da liste boşsa dokunulmaz. Saf — JVM testi (ChatScrollTest).
 */
internal fun shouldPinToBottom(
    userPinnedBottom: Boolean,
    scrolling: Boolean,
    empty: Boolean,
): Boolean = userPinnedBottom && !scrolling && !empty

/**
 * Akış imzası (tur-2 K1) — sohbet kaydırıcısının "yeni içerik var" sinyalini
 * her mesaj türünde üretir. Eski efekt yalnız Thinking.text uzunluğuna
 * bakıyordu; akan Assistant metni ve biten araç satırları kaydırmayı
 * tetiklemiyordu → en alttaki balonun ilk satırı header altında kalıyordu.
 *
 * Biçim: `anahtar|uzunluk|durum` öğelerinin boşluksuz birleşimi. Uzunluk
 * YAKLAŞIK olabilir (uydurma değil, ama hassas değil); önemli olan akış
 * ilerledikçe DEĞİŞMESİ ve akış durunca SABİT kalmasıdır. Saf — JVM testi.
 */
internal fun streamSignature(items: List<ChatItem>): String =
    items.joinToString(";") { item ->
        when (item) {
            is ChatItem.User -> "U:${item.key}:${item.text.length}"
            is ChatItem.Assistant -> "A:${item.key}:${item.text.length}:${item.streaming}"
            is ChatItem.Thinking -> "T:${item.key}:${item.text.length}:${item.live}"
            is ChatItem.Tool -> "F:${item.key}:${item.state}:${item.detail?.length ?: -1}"
            is ChatItem.Notice -> "N:${item.key}:${item.text.length}"
            is ChatItem.Approval -> "K:${item.key}:${item.answered ?: ""}"
            is ChatItem.Clarify -> "Q:${item.key}:${item.answered ?: ""}:${item.sending}"
        }
    }

/**
 * TUR-31 + M8: "sona git" yüzen butonu — sağ alt köşede yuvarlak ↓.
 *
 * En altta değilken HER ZAMAN görünür/erişilebilir ([scrollButtonVisible]);
 * basınca animasyonlu sona kayar. Takip kapalıyken gelen yeni satır sayısı
 * rozettir (99+ tavan).
 */
@Composable
private fun ScrollToBottomButton(
    unread: Int,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    Box(
        modifier
            .size(44.dp)
            .clip(CircleShape)
            .background(HermesColors.Surface)
            .border(1.dp, HermesColors.BorderStrong, CircleShape)
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            Icons.Default.KeyboardArrowDown,
            contentDescription = S.t2("Sona git", "Scroll to bottom"),
            tint = HermesColors.TextSecondary,
            modifier = Modifier.size(24.dp),
        )
        if (unread > 0) {
            Box(
                Modifier
                    .align(Alignment.TopEnd)
                    .size(18.dp)
                    .clip(CircleShape)
                    .background(HermesColors.Busy),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    if (unread > 99) "99+" else unread.toString(),
                    color = HermesColors.TextPrimary,
                    fontSize = 9.sp,
                    style = MaterialTheme.typography.labelSmall,
                )
            }
        }
    }
}

// ── TUR-31 + M8: "sona git" yüzen butonu — saf kararlar (ChatScrollTest) ─────

/**
 * Buton görünür mü: kullanıcı en altta DEĞİL ve görülecek satır var.
 * (Liste boşken buton anlamsız; takip açıkken zaten en alttadır.)
 */
internal fun scrollButtonVisible(followBottom: Boolean, rowsEmpty: Boolean): Boolean =
    !followBottom && !rowsEmpty

/**
 * Okunmamış sayacı: takip KAPALIYKEN gelen yeni satır sayısı.
 * [seenRows] = son kez en altta görünürkenki satır sayısı; sayaç asla
 * negatif olmaz ve satır silinince kendiliğinden düşer.
 */
internal fun unreadRowCount(totalRows: Int, seenRows: Int): Int =
    (totalRows - seenRows).coerceAtLeast(0)

/** Satırın zaman damgası — User/Assistant dışında null (M8). */
internal fun chatRowTs(row: ChatRow): Double? =
    (row as? ChatRow.Single)?.item?.let {
        when (it) {
            is ChatItem.User -> it.ts
            is ChatItem.Assistant -> it.ts
            else -> null
        }
    }

/**
 * M8: İLK okunmamış satırın indeksi — [lastReadTs]'ten SONRAKI ilk damgalı
 * satır. Bulunamazsa null (davranış: en altta kal). Damgasız satırlar
 * atlanır; mesaj sayısı değişse de zamana göre karar SABİT kalır
 * (satır indeksiyle tutmanın aksine — patron ekinin kabul ölçütü).
 */
internal fun firstUnreadRowIndex(rowTimestamps: List<Double?>, lastReadTs: Double?): Int? {
    if (lastReadTs == null) return null
    val index = rowTimestamps.indexOfFirst { it != null && it > lastReadTs }
    return if (index < 0) null else index
}

/**
 * M8: okundu işareti güncellemesi — damgalı satırların EN YENİSİ ile mevcut
 * kaydın büyüğü. Okunmamış yoksa (tümü eski) kayıt GERİYE GİTMEZ.
 */
internal fun newestTsOf(rowTimestamps: List<Double?>, current: Double?): Double? {
    val enYeni = rowTimestamps.filterNotNull().maxOrNull() ?: return current
    return if (current == null || enYeni > current) enYeni else current
}

// ── Tur-14: tarih-saat ayraçları ─────────────────────────────────────────────
// Claude/ChatGPT/Grok düzeni: mesajlar gün bölümlerinde çizilir; gün içinde
// damga balonun altında küçük yazıyla durur.

/** Ayraç başlığı: bugün/dün → isim, daha eskisi tarih, saat dilimi safe. */
internal fun daySeparatorLabel(epochSeconds: Double?, nowMs: Long = System.currentTimeMillis()): String? {
    if (epochSeconds == null || epochSeconds <= 0) return null
    val d = java.time.Instant.ofEpochSecond(epochSeconds.toLong())
        .atZone(java.time.ZoneId.systemDefault()).toLocalDate()
    val today = java.time.Instant.ofEpochMilli(nowMs)
        .atZone(java.time.ZoneId.systemDefault()).toLocalDate()
    return when (d) {
        today -> tr("Bugün", "Today")
        today.minusDays(1) -> tr("Dün", "Yesterday")
        else -> "%02d.%02d.%04d".format(d.dayOfMonth, d.monthValue, d.year)
    }
}

/** Balon altı saat damgası — "14:32". */
internal fun clockLabel(epochSeconds: Double?): String? {
    if (epochSeconds == null || epochSeconds <= 0) return null
    val t = java.time.Instant.ofEpochSecond(epochSeconds.toLong())
        .atZone(java.time.ZoneId.systemDefault())
    return "%02d:%02d".format(t.hour, t.minute)
}

/**
 * Bu satırın üstüne GÜN ayırıcı çizilmeli mi? Sıralı listede gün değişimini
 * bulan saf geçit — kullanıcı/askistan bağımsız çalışır, ilk öğe daima ayracı alır.
 * Saf — JVM testi (ChatDaySeparatorTest).
 */
internal fun needsDaySeparator(prevTs: Double?, ts: Double?): Boolean {
    if (ts == null || ts <= 0) return false
    if (prevTs == null || prevTs <= 0) return true
    val zone: java.time.ZoneId = java.time.ZoneId.systemDefault()
    val a = java.time.Instant.ofEpochSecond(prevTs.toLong()).atZone(zone).toLocalDate()
    val b = java.time.Instant.ofEpochSecond(ts.toLong()).atZone(zone).toLocalDate()
    return a != b
}

/** Satır çiftleri: (önceki ts, öğe) — ayraç kararının girdisi. */
internal data class TimedRow(val item: ChatItem, val prevTs: Double?)

/** Gün ayırıcı satırı — "Bugün" / "Dün" / "12.09.2026" ortalanmış ince etiket. */
@Composable
internal fun DaySeparatorRow(label: String?) {
    if (label.isNullOrBlank()) return
    Row(
        Modifier.fillMaxWidth().padding(top = 4.dp, bottom = 1.dp),
        horizontalArrangement = Arrangement.Center,
    ) {
        Text(
            label,
            color = HermesColors.TextFaint,
            style = MaterialTheme.typography.labelSmall,
            fontWeight = FontWeight.Medium,
        )
    }
}

/**
 * Ajan günlüğünü tek satıra katlar (tur-4 H): ardışık `Tool` öğeleri + bitmiş
 * `Thinking` blokları TEK "Ayrıntı" satırına iner. Canlı (akan) düşünme bloğu
 * katlanmaz — kullanıcı yazarken görür (Telegram "yazıyor…" karşılığı);
 * asistanın metni her durumda öne çıkar (hiç katlanmaz).
 */
private fun foldToolRuns(items: List<ChatItem>): List<ChatRow> {
    val rows = mutableListOf<ChatRow>()
    val run = mutableListOf<ToolEntry>()
    var runKey: String? = null

    fun flush() {
        if (run.isEmpty()) return
        rows += ChatRow.Tools(key = "detail-$runKey", entries = run.toList())
        run.clear()
        runKey = null
    }

    fun detailOf(t: ChatItem.Tool) = ToolEntry(
        name = t.name,
        state = when (t.state) {
            ToolState.Running -> ToolEntryState.Running
            ToolState.Done -> ToolEntryState.Done
            ToolState.Failed -> ToolEntryState.Failed
        },
        detail = t.detail,
    )

    items.forEach { item ->
        when {
            item is ChatItem.Tool -> {
                if (runKey == null) runKey = item.key
                run += detailOf(item)
            }
            // Bitmiş düşünme bloğu da ayrıntıya katılır; canlı blok katlanmaz.
            item is ChatItem.Thinking && !item.live -> {
                if (runKey == null) runKey = item.key
                run += ToolEntry(name = "Düşünme", state = ToolEntryState.Done, detail = item.text)
            }
            else -> {
                flush()
                rows += ChatRow.Single(item)
            }
        }
    }
    flush()
    return rows
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun ChatItemView(
    item: ChatItem,
    onApproval: (String, Boolean) -> Unit,
    onOpenFile: (FileRef) -> Unit = {},
    /** V5-2: tıklanabilir bağlantı — onay penceresi çağırandadır. */
    onOpenLink: (String) -> Unit = {},
    onInspect: (ChatTextEntry) -> Unit = {},
    pinned: Boolean = false,
    onPin: ((ChatTextEntry) -> Unit)? = null,
    onOpenProfiles: () -> Unit = {},
    activeProfileName: String = "",
    /**
     * Seslendirme (tur-11): balona **uzun basma** ya da hoparlör ikonu
     * [onSpeak]'i çağırır; [speakKey] çalan/indirilen balonun anahtarıdır
     * (aynı balona ikinci dokunuş durdurur), [speakBusy] indirme sürüyor.
     */
    onSpeak: (String, String) -> Unit = { _, _ -> },
    speakKey: String? = null,
    speakBusy: Boolean = false,
    /** Uzun basma menüsü → sohbetin ortak slash hattı. */
    onBubbleAction: (BubbleAction, String) -> Unit = { _, _ -> },
    fullFlow: Boolean = false,
) {
    val noteText = when (item) { is ChatItem.User -> item.text; is ChatItem.Assistant -> item.text; else -> null }
    val noteKind = noteText?.let(::conversationNoteKind)
    if (noteKind != null && !fullFlow) {
        var expanded by rememberSaveable(item.key) { mutableStateOf(false) }
        val label = when (noteKind) {
            ConversationNoteKind.Context -> S.t2("Bağlam notu", "Context note")
            ConversationNoteKind.BackgroundTask -> S.t2("Arka plan görevi", "Background task")
        }
        // Tek ince satır: bu not bilgi amaçlıdır, sohbetten yer çalmamalı; dokununca açılır.
        Column(Modifier.fillMaxWidth()) {
            Text(
                (if (expanded) "▾ " else "▸ ") + label,
                color = HermesColors.TextFaint,
                style = MaterialTheme.typography.labelSmall,
                modifier = Modifier.fillMaxWidth().clickable { expanded = !expanded }.padding(vertical = 4.dp),
            )
            if (expanded) {
                MarkdownText(noteText, color = HermesColors.TextMuted, fontSize = MaterialTheme.typography.bodySmall.fontSize, onOpenLink = onOpenLink)
                val entry = ChatTextEntry(item.key, if (item is ChatItem.User) "user" else "assistant", noteText)
                MessageTextActions(noteText, onInspect = { onInspect(entry) }, pinned = pinned, onPin = onPin?.let { { it(entry) } })
            }
        }
        return
    }
    when (item) {
        is ChatItem.User -> Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.End) {
            Box(
                Modifier
                    .widthIn(max = 300.dp)
                    // tur-17 B rol-tuketici: bubbleUser = kullanici balonu zemini
                    // (§3; varsayilan surface — piksel ayni, semantik bag).
                    .background(HermesColors.BubbleUser, MaterialTheme.shapes.medium)
                    .border(1.dp, HermesColors.BorderStrong, MaterialTheme.shapes.medium)
                    .padding(horizontal = 12.dp, vertical = 9.dp)
            ) {
                MarkdownText(item.text, color = HermesColors.TextPrimary,
                    fontSize = MaterialTheme.typography.bodyMedium.fontSize, onOpenLink = onOpenLink)
            }
            val entry = ChatTextEntry(item.key, "user", item.text)
            MessageTextActions(item.text, onInspect = { onInspect(entry) }, pinned = pinned,
                onPin = onPin?.let { { it(entry) } })
        }

        is ChatItem.Assistant -> {
            var menu by remember(item.key) { mutableStateOf(false) }
            val clipboard = LocalClipboardManager.current
            Column(
                Modifier
                    .fillMaxWidth(),
            ) {
                Box {
                    MarkdownText(
                        markdown = item.text,
                        streaming = item.streaming,
                        modifier = Modifier.fillMaxWidth(),
                        onOpenLink = onOpenLink,
                    )
                    DropdownMenu(
                        expanded = menu,
                        onDismissRequest = { menu = false },
                        containerColor = HermesColors.Surface,
                    ) {
                        // PR 93508: mesaj eylemleri Kopyala/More erişimi — Kopyala
                        // panoya yazar, menüyü kapatır; sohbet ekranda kalır.
                        listOf(
                            BubbleAction.Copy to S.t2("Kopyala", "Copy"),
                            BubbleAction.Answer to S.t2("Buna cevap verme", "Answer this"),
                            BubbleAction.Branch to S.t2("Ayrı dal aç", "Branch this"),
                            BubbleAction.Speak to S.t2("Seslendir", "Read aloud"),
                        ).forEach { (action, label) ->
                            DropdownMenuItem(
                                text = { Text(label, color = HermesColors.TextPrimary, style = MaterialTheme.typography.bodyMedium) },
                                onClick = {
                                    menu = false
                                    when (action) {
                                        BubbleAction.Copy ->
                                            clipboard.setText(AnnotatedString(item.text))
                                        BubbleAction.Speak -> onSpeak(item.key, item.text)
                                        else -> onBubbleAction(action, item.text)
                                    }
                                },
                            )
                        }
                    }
                }
            // Ajan dosya ürettiyse altına indirilebilir kart koy — masaüstünde
            // tıklanabilir olan bağlantının mobil karşılığı.
            if (!item.streaming) {
                val entry = ChatTextEntry(item.key, "assistant", item.text)
                MessageTextActions(item.text, onInspect = { onInspect(entry) }, pinned = pinned,
                    onPin = onPin?.let { { it(entry) } }, onMore = { menu = true })
                FileRefRow(remember(item.text) { extractFileRefs(item.text) }, onOpenFile)
                // Sesli okuma satırı: hoparlör ikonu + motor bilgisi.
                val speaking = speakKey == item.key
                Row(
                    Modifier.padding(top = 2.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Box(
                        Modifier
                            // PR 93508: 44px dokunma hedefi — görsel ikon 16dp kalır,
                            // dokunma alanı en az 44dp (erişilebilirlik standardı).
                            .sizeIn(minWidth = 44.dp, minHeight = 44.dp)
                            .clip(MaterialTheme.shapes.medium)
                            .clickable { onSpeak(item.key, item.text) },
                        contentAlignment = Alignment.Center,
                    ) {
                        if (speaking && speakBusy) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(13.dp),
                                strokeWidth = 1.5.dp,
                                color = HermesColors.Busy,
                            )
                        } else {
                            Icon(
                                when {
                                    speaking -> Icons.Default.Stop
                                    else -> Icons.AutoMirrored.Filled.VolumeUp
                                },
                                contentDescription = if (speaking)
                                    S.t2("Sesi durdur", "Stop the audio")
                                else S.t2("Sesli oku", "Read aloud"),
                                tint = if (speaking) HermesColors.Midground else HermesColors.TextFaint,
                                modifier = Modifier.size(16.dp),
                            )
                        }
                    }
                    Text(
                        if (speaking) S.t2("Çalıyor", "Playing") else S.t2("Sesli oku", "Read aloud"),
                        color = HermesColors.TextFaint,
                        style = MaterialTheme.typography.labelSmall,
                    )
                }
            }
        }
        }

        is ChatItem.Thinking -> {
            // TUR-29A: blok ThinkingBlock'a taşındı — aynı davranış, tek kaynak.
            ThinkingBlock(
                text = item.text,
                live = item.live,
                stateKey = item.key,
                defaultExpanded = false,
                showFullLiveText = fullFlow,
            )
        }

        // Normalde `foldToolRuns` araçları gruplar; buraya yalnız tek başına
        // kalan bir araç düşer.
        is ChatItem.Tool -> ToolActivityRow(
            listOf(
                ToolEntry(
                    name = item.name,
                    state = when (item.state) {
                        ToolState.Running -> ToolEntryState.Running
                        ToolState.Done -> ToolEntryState.Done
                        ToolState.Failed -> ToolEntryState.Failed
                    },
                    detail = item.detail,
                )
            ),
            expandedByDefault = fullFlow,
        )

        is ChatItem.Notice -> Text(
            item.text,
            color = if (item.isError) HermesColors.Danger else HermesColors.TextMuted,
            style = MaterialTheme.typography.bodySmall,
            modifier = Modifier.fillMaxWidth(),
        )

        is ChatItem.Approval -> ApprovalCard(item, onApproval)
        is ChatItem.Clarify -> ClarifyCard(item, LocalClarifyResponder.current)
    }
}

/**
 * Onay kartı — Telegram'daki inline onay düğmelerinin karşılığı.
 *
 * Ajan tehlikeli bir komut çalıştırmadan önce durur; `/approve` ya da `/deny`
 * gönderilene kadar bekler.
 */
@Composable
private fun ApprovalCard(item: ChatItem.Approval, onApproval: (String, Boolean) -> Unit) {
    Column(
        Modifier
            .fillMaxWidth()
            .background(HermesColors.SurfaceDim, MaterialTheme.shapes.medium)
            .border(
                1.dp,
                if (item.answered == null) HermesColors.Busy else HermesColors.Border,
                MaterialTheme.shapes.medium,
            )
            .padding(12.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(
                Icons.Default.Warning,
                contentDescription = null,
                tint = HermesColors.Busy,
                modifier = Modifier.size(16.dp),
            )
            Spacer(Modifier.width(8.dp))
            Text(
                if (item.isSudo) S.t2("Yükseltilmiş izin isteniyor", "Elevated permission requested") else "Onay bekleniyor",
                color = HermesColors.TextPrimary,
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.Medium,
            )
        }
        Spacer(Modifier.height(7.dp))
        Text(
            item.text,
            style = MonoTextStyle,
            color = HermesColors.TextSecondary,
        )
        Spacer(Modifier.height(11.dp))

        if (item.answered != null) {
            Text(item.answered, color = HermesColors.TextMuted, style = MaterialTheme.typography.bodySmall)
        } else {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(
                    Modifier
                        .weight(1f)
                        .background(HermesColors.Midground, MaterialTheme.shapes.medium)
                        .clickable { onApproval(item.key, true) }
                        .padding(vertical = 10.dp),
                    horizontalArrangement = Arrangement.Center,
                ) {
                    Text("Onayla", color = HermesColors.OnAccent, style = MaterialTheme.typography.bodyMedium)
                }
                Row(
                    Modifier
                        .weight(1f)
                        .border(1.dp, HermesColors.Danger, MaterialTheme.shapes.medium)
                        .clickable { onApproval(item.key, false) }
                        .padding(vertical = 10.dp),
                    horizontalArrangement = Arrangement.Center,
                ) {
                    Text("Reddet", color = HermesColors.Danger, style = MaterialTheme.typography.bodyMedium)
                }
            }
        }
    }
}

/**
 * Yazma hızı satırı: giriş alanının üstünde tek satır —
 * `≈24 t/s · 1,2k token · 0:14` — altında 2dp akan shimmer çizgi.
 *
 * Ucuz tutuldu: StateFlow yalnız bu kompozablda toplanıyor, yani her 500 ms
 * pencere yalnız bu satırı yeniden derler; sohbet listesi etkilenmez. Metin
 * `Text` olarak tek defada yazılıyor (anlamsız parçalı recomposition yok).
 * Shimmer: `rememberInfiniteTransition` + `drawWithContent` yatay gradyan —
 * tek draw op, gradient brush `remember`'lanıyor.
 */
@Composable
private fun SpeedRow(speed: StateFlow<StreamMeter.Snapshot?>) {
    val snap by speed.collectAsState()
    val shown = snap?.takeIf { it.active }
    val tr = S.lang == Lang.TR
    val sep = if (tr) ',' else '.'
    val line = shown?.let {
        val rate = SpeedFormat.rate(it.tokensPerSecond, sep)
        val tokens = SpeedFormat.compactTokens(it.tokens, sep)
        val clock = SpeedFormat.clock(it.elapsedMs)
        // Faz etiketi: düşünce fazı "düşünüyor", yanıt fazı "yazıyor".
        // Aynı sayaç iki fazi de ölçüyor — sayı kesintisiz akıyor,
        // yalnız etiket geçişte değişiyor.
        val phaseLabel = when (it.phase) {
            StreamMeter.PHASE_THINKING ->
                if (tr) " · düşünüyor" else " · thinking"
            else -> if (tr) " · yazıyor" else " · writing"
        }
        S.t2(
            "≈$rate t/s · $tokens token · $clock$phaseLabel",
            "≈$rate t/s · $tokens tokens · $clock$phaseLabel"
        )
    }.orEmpty()

    var visible by remember { mutableStateOf(false) }
    LaunchedEffect(shown?.finished) {
        // finished=false iken akıyor; true olduğu an satır kalkmaya başlar —
        // 600 ms'lik fadeOut (exit animasyonu) sönüşü kendisi yapar.
        visible = shown != null && shown.active && !shown.finished
    }

    val reduced = LocalReducedMotion.current
    AnimatedVisibility(
        visible = visible && line.isNotBlank(),
        enter = HermesMotion.fadeSwap(reduced),
        // Akış bitişi sönüşü tur-13'den 600ms'ti — davranış korunur, yalnız
        // reduced-motion'da anlığa iner.
        exit = fadeOut(HermesMotion.tweenSpec(HermesMotion.FADE_OUT_SLOW_MS, reduced)),
    ) {
        // Donmuş (finished) anda shimmer dursun: çizgi tek tona döner.
        val frozen = snap?.finished == true
        val base = HermesColors.BorderStrong
        val hot = HermesColors.Midground
        // Tur22: shimmer kayması + reduced-motion saygısı merkezi Motion'dan.
        val shift = HermesMotion.shimmerShift(reduced = reduced, frozen = frozen)
        Column {
            Text(
                line,
                color = HermesColors.TextFaint,
                style = MaterialTheme.typography.labelSmall,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(horizontal = 18.dp),
            )
            Spacer(Modifier.height(3.dp))
            Spacer(
                Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 18.dp)
                    .height(2.dp)
                    .clip(MaterialTheme.shapes.extraSmall)
                    .drawWithContent {
                        // Ucuz: tek yatay gradyan, kayan parlak bant.
                        val mid = (0.3f + shift * 0.4f).coerceIn(0.05f, 0.95f)
                        drawRect(
                            brush = Brush.linearGradient(
                                0f to base,
                                mid to hot,
                                1f to base,
                                start = Offset(shift * size.width - size.width * 0.25f, 0f),
                                end = Offset(shift * size.width + size.width * 0.75f, 0f),
                            ),
                        )
                    }
            )
        }
    }
}

/**
 * Prompt sırasındaki bot (profil) ataması — SpeedLine'ın ÜSTÜNDE yatay çipler.
 *
 * Çipler: "Yönlendirici" (varsayılan, profile boş) + her profil bir çip
 * (`GET /api/profiles`). Liste boş/hatalıysa yalnız varsayılan çip kalır.
 *
 * Kilit: mevcut oturumda (`currentProfile != null`) çipler salt-okunur;
 * yalnız mevcut profil gösterilir (bilinmiyorsa "—"). YENİ sohbette
 * (`currentProfile == null`) çipler tıklanabilir; seçilen profil
 * `createSession(profile)` argümanı olur (varsayılan → null).
 */
@Composable
private fun ProfileChipsRow(
    profiles: List<HermesProfile>,
    selectedProfile: String,
    currentProfile: String?,
    onChipClick: (String) -> Unit,
) {
    val tr = S.lang == Lang.TR
    val locked = chipsLocked(currentProfile)
    // Tur-4 (kusur G): İÇ AD SIZMAZ. İnsan adı olmayan profil ("default", "ac",
    // "android") çip olarak ÇİZİLMEZ; kalan yoksa satır tamamen gizlenir.
    val visible = visibleProfileChips(profiles)

    if (locked) {
        val label = visible.firstOrNull { it.first.name == currentProfile }?.second
            ?: profiles.firstOrNull { it.name == currentProfile }
                ?.displayName?.takeIf { !isInternalProfileName(it) }
        if (label.isNullOrBlank()) return
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 18.dp, vertical = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            AssistChip(
                onClick = {},
                label = {
                    Text(label, color = HermesColors.TextMuted, style = MaterialTheme.typography.labelSmall)
                },
            )
        }
        return
    }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 18.dp, vertical = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        val routerSelected = selectedProfile.isEmpty() || selectedProfile == ROUTER_CHIP
        AssistChip(
            onClick = { onChipClick(ROUTER_CHIP) },
            label = {
                Text(
                    if (tr) ROUTER_LABEL_TR else ROUTER_LABEL_EN,
                    color = if (routerSelected) HermesColors.TextPrimary else HermesColors.TextMuted,
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = if (routerSelected) FontWeight.Medium else FontWeight.Normal,
                )
            },
        )
        visible.forEach { (profile, label) ->
            val sel = selectedProfile == profile.name
            AssistChip(
                onClick = { onChipClick(profile.name) },
                label = {
                    Text(
                        label,
                        color = if (sel) HermesColors.TextPrimary else HermesColors.TextMuted,
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = if (sel) FontWeight.Medium else FontWeight.Normal,
                    )
                },
            )
        }
    }
}

/**
 * Tur-13: telefon asistanı şeridi — bas-konuş öne çıkar, durum tek satırda.
 *
 * Şerit HİÇBİR ŞEYİ kendiliğinden başlatmaz: mikrofon yalnız kullanıcının
 * basışıyla açılır (asistan hareketi mikrofonu açmaz — yanlışlıkla kayıt
 * olmasın). "Yanıtı otomatik oku" anahtarı Ayarlar'daki aynı değeri yazar
 * (tek kaynak), böylece iki yerde ayrı doğruluk tutulmaz.
 */
@Composable
private fun JarvisVisualizerForBanner(
    phase: com.hermes.mobile.data.AssistantModeLogic.Phase,
    level: Float,
) {
    JarvisVisualizer(
        phase = com.hermes.mobile.data.JarvisVisualLogic.fromAssistantPhase(phase.name),
        level = level,
        scale = 0.16f,   // ~27dp — şerit içi küçük reaktör
    )
}

@Composable
private fun AssistantBanner(
    phase: com.hermes.mobile.data.AssistantModeLogic.Phase,
    level: Float,
    autoRead: Boolean,
    onToggleAutoRead: (Boolean) -> Unit,
    onExit: () -> Unit,
) {
    Column(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = 14.dp, vertical = 4.dp)
            .background(HermesColors.SurfaceDim, MaterialTheme.shapes.medium)
            .border(1.dp, HermesColors.BorderStrong, MaterialTheme.shapes.medium)
            .padding(horizontal = 12.dp, vertical = 10.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            // Tur-23: reaktör noktası — faz + seviye ile Jarvis animasyonu.
            JarvisVisualizerForBanner(phase, level)
            Spacer(Modifier.width(8.dp))
            Text(
                com.hermes.mobile.data.AssistantModeLogic.bannerText(phase, ::tr),
                color = HermesColors.TextPrimary,
                style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier.weight(1f),
            )
            Text(
                S.t2("Çık", "Exit"),
                color = HermesColors.TextMuted,
                style = MaterialTheme.typography.labelSmall,
                modifier = Modifier
                    .clickable(onClick = onExit)
                    .padding(horizontal = 6.dp, vertical = 2.dp),
            )
        }
        Spacer(Modifier.height(4.dp))
        Text(
            S.t2(
                "Yerel hat · voice_api · Google'a gitmez",
                "Local path · voice_api · never goes to Google",
            ),
            color = HermesColors.TextFaint,
            style = MaterialTheme.typography.labelSmall,
        )
        Spacer(Modifier.height(8.dp))
        Row(
            Modifier
                .background(HermesColors.Surface, MaterialTheme.shapes.large)
                .border(
                    1.dp,
                    if (autoRead) HermesColors.Midground else HermesColors.BorderStrong,
                    MaterialTheme.shapes.large,
                )
                .clickable { onToggleAutoRead(!autoRead) }
                .padding(horizontal = 12.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                Icons.AutoMirrored.Filled.VolumeUp,
                contentDescription = null,
                tint = if (autoRead) HermesColors.Midground else HermesColors.TextFaint,
                modifier = Modifier.size(14.dp),
            )
            Spacer(Modifier.width(7.dp))
            Text(
                if (autoRead) S.t2("Yanıtı otomatik oku ✓", "Auto-read reply ✓")
                else S.t2("Yanıtı otomatik oku", "Auto-read reply"),
                color = if (autoRead) HermesColors.TextSecondary else HermesColors.TextFaint,
                style = MaterialTheme.typography.labelSmall,
            )
        }
    }
}

/**
 * Her zaman görünür, ultra-kompakt Sohbet Üst Denetim Şeridi (v9.3.0):
 * - Sol: `☰` Oturum çekmecesi
 * - Orta: Canlı bağlantı noktası + temiz sohbet başlığı (model seçici alt composer'daki
 *   `AgyComposerModelBar`'da tek yerde yaşar — tekrar kalabalığı yok)
 * - Sağ: Canlı gecikme / RTT ms (kopukken tek dokunuşla **"↻ Bağlan"**) + `+` Yeni sohbet + `⋮` Araçlar
 */
@Composable
private fun ChatCompactTopBar(
    state: ChatState,
    latencyMs: Long?,
    onOpenDrawer: () -> Unit,
    onReconnect: () -> Unit,
    onNewSession: () -> Unit,
    onExpandTools: () -> Unit,
) {
    val isOnline = state.connection is ConnectionState.Open
    val isConnecting = state.connection is ConnectionState.Connecting || state.connection is ConnectionState.Reconnecting
    val dotColor = when {
        isOnline -> HermesColors.Online
        isConnecting -> HermesColors.Busy
        else -> HermesColors.Danger
    }
    val chatTitle = state.topic.trim()
        .takeIf { it.isNotBlank() && it != "?" }
        ?: S.t2("Yeni sohbet", "New chat")

    val drawerLabel = S.t2("Sohbetler", "Chats")
    val newChatLabel = S.t2("Yeni sohbet", "New chat")
    val toolsLabel = S.t2("Sohbet araçları", "Chat tools")
    val reconnectText = when (val c = state.connection) {
        is ConnectionState.Reconnecting -> S.t2("Bağlanıyor #${c.attempt} ↻", "Reconnecting #${c.attempt} ↻")
        is ConnectionState.Connecting -> S.t2("Bağlanıyor…", "Connecting…")
        else -> S.t2("↻ Bağlan", "↻ Connect")
    }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(HermesColors.Background)
            .padding(horizontal = 6.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(5.dp),
    ) {
        IconButton(
            onClick = onOpenDrawer,
            modifier = Modifier.size(36.dp),
        ) {
            Icon(
                Icons.Default.Menu,
                contentDescription = drawerLabel,
                tint = HermesColors.TextSecondary,
                modifier = Modifier.size(20.dp),
            )
        }

        // Canlı bağlantı durumu + temiz sohbet başlığı (dokununca sohbet çekmecesini açar)
        Row(
            modifier = Modifier
                .weight(1f)
                .clip(RoundedCornerShape(12.dp))
                .clickable(onClick = onOpenDrawer)
                .padding(horizontal = 6.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(7.dp),
        ) {
            Box(
                Modifier
                    .size(7.dp)
                    .clip(CircleShape)
                    .background(dotColor),
            )
            Text(
                text = chatTitle,
                color = HermesColors.TextPrimary,
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }

        // Canlı Gecikme (Online) veya Tek Dokunuş Anında Yeniden Bağlan (Kopuk/Yeniden Bağlanıyor)
        if (isOnline) {
            if (latencyMs != null && latencyMs > 0L) {
                Text(
                    text = "${latencyMs}ms",
                    color = HermesColors.TextMuted,
                    style = MaterialTheme.typography.labelSmall,
                    fontSize = 10.sp,
                    modifier = Modifier.padding(horizontal = 4.dp),
                )
            }
        } else {
            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(14.dp))
                    .background(if (isConnecting) HermesColors.Busy.copy(alpha = 0.16f) else HermesColors.Danger.copy(alpha = 0.18f))
                    .border(
                        1.dp,
                        if (isConnecting) HermesColors.Busy.copy(alpha = 0.5f) else HermesColors.Danger.copy(alpha = 0.6f),
                        RoundedCornerShape(14.dp),
                    )
                    .clickable(onClick = onReconnect)
                    .padding(horizontal = 8.dp, vertical = 4.dp),
            ) {
                Text(
                    text = reconnectText,
                    color = if (isConnecting) HermesColors.Busy else HermesColors.Danger,
                    style = MaterialTheme.typography.labelSmall,
                    fontSize = 10.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                )
            }
        }

        IconButton(
            onClick = onNewSession,
            modifier = Modifier.size(34.dp),
        ) {
            Icon(
                Icons.Default.Add,
                contentDescription = newChatLabel,
                tint = HermesColors.TextSecondary,
                modifier = Modifier.size(19.dp),
            )
        }

        IconButton(
            onClick = onExpandTools,
            modifier = Modifier.size(34.dp),
        ) {
            Icon(
                Icons.Default.MoreVert,
                contentDescription = toolsLabel,
                tint = HermesColors.Midground,
                modifier = Modifier.size(19.dp),
            )
        }
    }
}

/**
 * Antigravity (AGY) tarzı composer üstü model + düşünme şeridi.
 * Kullanıcı mesaj yazarken hangi model ve düşünme seviyesinde olduğunu göz ucuyla görür,
 * tek dokunuşla AGY model seçicisini açar.
 */
@Composable
private fun AgyComposerModelBar(
    currentModel: String?,
    currentProvider: String?,
    reasoningLevel: String?,
    online: Boolean,
    onOpenModelPicker: () -> Unit,
    onOpenReasoning: () -> Unit,
) {
    val en = S.lang == Lang.EN
    val formattedModel = currentModel?.takeIf { it.isNotBlank() }
        ?.let { AgyModelDisplay.formatModelName(it) }
        ?: S.t2("Model seç", "Select model")
    val formattedProvider = AgyModelDisplay.formatProviderName(currentProvider)
    val effort = AgyModelDisplay.compactEffortBadge(reasoningLevel, en)
    val isLocal = AgyModelDisplay.isLocalProvider(currentProvider, currentModel)

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Row(
            modifier = Modifier
                .weight(1f, fill = false)
                .clip(RoundedCornerShape(12.dp))
                .background(HermesColors.SurfaceDim)
                .border(1.dp, HermesColors.Border.copy(alpha = 0.7f), RoundedCornerShape(12.dp))
                .clickable(onClick = onOpenModelPicker)
                .padding(horizontal = 9.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(5.dp),
        ) {
            Text(
                text = "✦",
                color = if (online) HermesColors.Midground else HermesColors.TextFaint,
                fontSize = 11.sp,
                fontWeight = FontWeight.Bold,
            )
            Text(
                text = formattedModel,
                color = HermesColors.TextPrimary,
                style = MaterialTheme.typography.labelSmall,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.widthIn(max = 175.dp),
            )
            if (formattedProvider.isNotBlank()) {
                Text(
                    text = "· $formattedProvider",
                    color = if (isLocal) HermesColors.Online else HermesColors.TextFaint,
                    style = MaterialTheme.typography.labelSmall,
                    fontSize = 10.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.widthIn(max = 95.dp),
                )
            }
            Icon(
                Icons.Default.ExpandMore,
                contentDescription = null,
                tint = HermesColors.TextMuted,
                modifier = Modifier.size(14.dp),
            )
        }

        if (effort != null) {
            Row(
                modifier = Modifier
                    .clip(RoundedCornerShape(12.dp))
                    .background(HermesColors.Midground.copy(alpha = 0.12f))
                    .border(1.dp, HermesColors.Midground.copy(alpha = 0.3f), RoundedCornerShape(12.dp))
                    .clickable(onClick = onOpenReasoning)
                    .padding(horizontal = 8.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(3.dp),
            ) {
                Icon(
                    Icons.Default.Psychology,
                    contentDescription = null,
                    tint = HermesColors.Midground,
                    modifier = Modifier.size(12.dp),
                )
                Text(
                    text = effort,
                    color = HermesColors.Midground,
                    style = MaterialTheme.typography.labelSmall,
                    fontSize = 10.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                )
            }
        }
    }
}

/**
 * v9.3.0: Kalıcı çevrimdışı mesaj kuyruğu şeridi — bağlantı dönünce otomatik akar,
 * istenirse tek dokunuşla şimdi gönderilebilir veya temizlenebilir.
 */
@Composable
private fun OutboxQueueStrip(
    items: List<com.hermes.mobile.data.PersistedOutboxItem>,
    online: Boolean,
    onRetry: () -> Unit,
    onClear: () -> Unit,
) {
    val preview = items.firstOrNull()?.displayText.orEmpty().replace('\n', ' ').trim()
    Surface(
        color = HermesColors.Busy.copy(alpha = 0.12f),
        shape = RoundedCornerShape(10.dp),
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 3.dp)
            .border(1.dp, HermesColors.Busy.copy(alpha = 0.38f), RoundedCornerShape(10.dp)),
    ) {
        Row(
            modifier = Modifier.padding(start = 10.dp, end = 4.dp, top = 5.dp, bottom = 5.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Column(Modifier.weight(1f)) {
                Text(
                    text = S.t2(
                        "⏳ Kuyrukta ${items.size} mesaj (kalıcı)",
                        "⏳ ${items.size} queued message(s) (persisted)",
                    ),
                    color = HermesColors.Busy,
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                )
                if (preview.isNotBlank()) {
                    Text(
                        text = preview,
                        color = HermesColors.TextSecondary,
                        style = MaterialTheme.typography.labelSmall,
                        fontSize = 11.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            Text(
                text = if (online) S.t2("Gönder", "Send") else S.t2("Bağlan", "Retry"),
                color = HermesColors.Midground,
                style = MaterialTheme.typography.labelSmall,
                fontWeight = FontWeight.Bold,
                modifier = Modifier
                    .clip(RoundedCornerShape(8.dp))
                    .clickable(onClick = onRetry)
                    .padding(horizontal = 8.dp, vertical = 4.dp),
            )
            IconButton(
                onClick = onClear,
                modifier = Modifier.size(26.dp),
            ) {
                Icon(
                    Icons.Default.Close,
                    contentDescription = S.t2("Kuyruğu temizle", "Clear queue"),
                    tint = HermesColors.TextFaint,
                    modifier = Modifier.size(15.dp),
                )
            }
        }
    }
}

/** Son satırın en altı: liste kendi sonunu aşmaz, büyük değer "sona kadar" demektir. */
private const val LAST_ROW_END = 1_000_000
