package com.hermes.mobile

import com.hermes.mobile.data.emaEnabled
import kotlinx.coroutines.flow.collectLatest
import com.hermes.mobile.data.modelSwitchAccepted
import com.hermes.mobile.data.modelSwitchReply
import com.hermes.mobile.data.modelSwitchSavedGlobally
import com.hermes.mobile.data.ModelSwitchReply
import com.hermes.mobile.data.reasoningSwitchAccepted

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.hermes.mobile.data.ConnectionState
import com.hermes.mobile.data.ChatIsolation
import com.hermes.mobile.data.NoticeKind
import com.hermes.mobile.data.classifyNoticeKind
import com.hermes.mobile.data.foreignNoticeId
import com.hermes.mobile.data.isForeignSession
import com.hermes.mobile.data.isCzipReadRef
import com.hermes.mobile.data.CzipAutoLogic
import com.hermes.mobile.data.CzipAutoState
import com.hermes.mobile.data.AwaitReplyService
import com.hermes.mobile.data.AssistantModeLogic
import com.hermes.mobile.data.ApprovalCenter
import com.hermes.mobile.data.ApprovalEntry
import com.hermes.mobile.data.DiagLog
import com.hermes.mobile.data.GatewayLink
import com.hermes.mobile.data.GatewayWsClient
import com.hermes.mobile.data.JarvisIdentity
import com.hermes.mobile.data.JarvisLoopController
import com.hermes.mobile.data.JarvisLoopLogic
import com.hermes.mobile.data.LiveModelLogic
import com.hermes.mobile.data.LocalModelClient
import com.hermes.mobile.data.LocalModelException
import com.hermes.mobile.data.LocalModelLogic
import com.hermes.mobile.data.LocalTtsDownloader
import com.hermes.mobile.data.LocalTtsEngine
import com.hermes.mobile.data.LocalTtsLogic
import com.hermes.mobile.data.AndroidLocalSynth
import com.hermes.mobile.data.PhoneIntent
import com.hermes.mobile.data.PhoneTools
import com.hermes.mobile.data.ShizukuBridge
import com.hermes.mobile.data.Notifier
import com.hermes.mobile.data.HermesClient
import com.hermes.mobile.data.HermesSession
import com.hermes.mobile.data.ModelProvider
import com.hermes.mobile.data.ServerProfile
import com.hermes.mobile.data.ShareUploadPlan
import com.hermes.mobile.data.VoiceController
import com.hermes.mobile.data.AndroidVoicePlayer
import com.hermes.mobile.data.AndroidVoiceRecorder
import com.hermes.mobile.data.HttpVoiceTransport
import com.hermes.mobile.data.VoiceApiClient
import com.hermes.mobile.data.VoiceApiEndpoints
import com.hermes.mobile.data.VoiceMessageController
import com.hermes.mobile.data.VoicePrefs
import com.hermes.mobile.data.VoiceSpeakLogic
import com.hermes.mobile.data.VoiceStatusLogic
import com.hermes.mobile.data.VoiceTransport
import com.hermes.mobile.data.cleanupPaths
import com.hermes.mobile.data.planShareUpload
import com.hermes.mobile.data.settleShare
import com.hermes.mobile.data.resolveShareTarget
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import com.hermes.mobile.ui.createSessionProfileArg
import com.hermes.mobile.ui.ROUTER_CHIP
import com.hermes.mobile.ui.tr

/** Sohbet akışındaki tek bir görsel öğe. */
sealed interface ChatItem {
    val key: String

    data class User(override val key: String, val text: String, val ts: Double? = null) : ChatItem

    data class Assistant(
        override val key: String,
        val text: String,
        val streaming: Boolean = false,
        val ts: Double? = null,
    ) : ChatItem

    /**
     * Modelin düşünme metni.
     *
     * [live] = hâlâ akıyor: ekran bu bloğu katlanmadan gösterir ve metin
     * uzadıkça son satırları izler. Yanıtın ilk parçası, bir araç başlangıcı
     * ya da akışın bitişi bloğu kapatır ([live] = false) — katlanır hâle gelir.
     */
    data class Thinking(override val key: String, val text: String, val live: Boolean = false) :
        ChatItem

    data class Tool(
        override val key: String,
        val name: String,
        val state: ToolState,
        val detail: String? = null,
    ) : ChatItem

    data class Notice(override val key: String, val text: String, val isError: Boolean = false) :
        ChatItem

    /** Ajanın onay beklediği tehlikeli komut — onayla/reddet düğmeleriyle. */
    data class Approval(
        override val key: String,
        val text: String,
        val isSudo: Boolean = false,
        val answered: String? = null,
        /** Gateway `prompt_id` — `approval.settled` gelince kart da kapanır. */
        val promptId: String? = null,
    ) : ChatItem

    /** Ajanın çoktan seçmeli / açık sorusu (`clarify.request`) — masaüstündeki soru kartı. */
    data class Clarify(
        override val key: String,
        val prompt: com.hermes.mobile.data.ClarifyPrompt,
        val answered: String? = null,
        val sending: Boolean = false,
        /** Olayın geldiği oturum — cevap yalnız bu oturum hâlâ açıksa gider. */
        val sessionId: String? = null,
    ) : ChatItem
}

enum class ToolState { Running, Done, Failed }

/** Düşünce bloğu canlı görünümünde gösterilecek son dolu satır sayısı. */
const val LIVE_THINKING_TAIL_LINES = 4

/**
 * K18B-G3 denetim koşulu — onay kartını listeye TEK SEFERDE ekler.
 *
 * `ApprovalCenter.submitFromEvent` aynı `promptId` BEKLEMEDEyken MEVCUT kaydı
 * (aynı id) döndürür; kart koşulsuz eklenirse ChatScreen'in keyed listesi
 * (`itemsIndexed key = key`) duplicate key ile SERT çöker. Aynı anahtarlı
 * kart zaten varsa liste dokunulmadan döner — kartın mevcut answered/text
 * hâli korunur, yeni teslim kartı şişirmez.
 */
internal fun mergeApprovalCard(
    items: List<ChatItem>,
    entry: ApprovalEntry,
    isSudo: Boolean,
): List<ChatItem> =
    if (items.any { it.key == entry.id }) items
    else items + ChatItem.Approval(
        key = entry.id,
        text = entry.request,
        isSudo = isSudo,
        promptId = entry.promptId,
    )

/** Canlı görünümde uzun satırlar sondan en fazla bu kadar karakterle kırpılır. */
const val LIVE_THINKING_LINE_CLIP = 200

/**
 * Canlı düşünce metninden ekranda gösterilecek kuyruğu üretir.
 *
 * Kurallar: satırlara böl, boş satırları at, son [LIVE_THINKING_TAIL_LINES]
 * dolu satırı al; tek satır [LIVE_THINKING_LINE_CLIP] karakteri aşarsa
 * SONDAN kırp. Sonuç boşsa boş string döner (çağıran '…' önekini ekler).
 */
fun liveThinkingTail(text: String, maxLines: Int = LIVE_THINKING_TAIL_LINES): String {
    val filled = text.split('\n').map { it.trimEnd() }.filter { it.isNotBlank() }
    if (filled.isEmpty()) return ""
    return filled.takeLast(maxLines)
        .joinToString("\n") { line ->
            if (line.length > LIVE_THINKING_LINE_CLIP) line.takeLast(LIVE_THINKING_LINE_CLIP) else line
        }
}

/**
 * Gateway'in argümansız `/reasoning` çıktısını ayrıştırır.
 *
 * Beklenen satırlar: `Reasoning effort:  medium` ve `Reasoning display: on`.
 * Bilinmeyen/bozuk çıktıda effort `null` döner — çağıran paneli boş bırakır.
 */
data class ReasoningStatus(val effort: String?, val displayOn: Boolean?)

fun parseReasoningOutput(output: String): ReasoningStatus {
    var effort: String? = null
    var display: Boolean? = null
    for (rawLine in output.lineSequence()) {
        val line = rawLine.trim().replace("**", "").replace("`", "")
        if (line.startsWith("Reasoning effort:", ignoreCase = true)) {
            effort = line.substringAfter(':').trim().takeIf { it.isNotEmpty() }
        } else if (line.startsWith("Reasoning display:", ignoreCase = true)) {
            display = when (line.substringAfter(':').trim().lowercase()) {
                "on" -> true
                "off" -> false
                else -> null
            }
        } else if (line.startsWith("Effort:", ignoreCase = true) || line.startsWith("Güç:", ignoreCase = true)) {
            effort = line.substringAfter(':').trim().substringBefore(' ').takeIf { it.isNotEmpty() }
        } else if (line.startsWith("Display:", ignoreCase = true) || line.startsWith("Görüntüleme:", ignoreCase = true)) {
            display = when (line.substringAfter(':').trim().substringBefore(' ').lowercase()) {
                "on", "açık" -> true
                "off", "kapalı" -> false
                else -> null
            }
        } else {
            Regex("(?:Reasoning effort set to|Akıl yürütme gücü)\\s+(none|minimal|low|medium|high|xhigh|max|ultra)(?:\\s|$)",
                RegexOption.IGNORE_CASE).find(line)?.let { effort = it.groupValues[1].lowercase() }
        }
    }
    return ReasoningStatus(effort, display)
}

/** Terminal ekranındaki tek satır. */
data class TerminalLine(
    val text: String,
    val isCommand: Boolean = false,
    val isError: Boolean = false,
)

/**
 * Kuyruk bildirimi için sabit anahtar.
 *
 * Sabit olması gerekiyor: her yeni mesajda yeni bir not eklemek yerine tek
 * notun sayacını güncelliyoruz, kuyruk boşalınca da onu siliyoruz.
 */
private const val QUEUE_NOTICE_KEY = "queue-notice"


/** Aynı mesaj soket açıkken kendiliğinden en çok bu kadar denenir; sonrası bağlantıya ya da kullanıcıya kalır. */
private const val MAX_AUTO_SEND_ATTEMPTS = 2

/** Devam ettirilen oturumda geri yüklenecek azami mesaj sayısı. */

/**
 * Yerel modele (yerel düğüm) giden istekte taşınan azami ÖNCEKİ tur sayısı (tur-27).
 * Son N user/assistant balonu sohbet akışından kesilir; bu turun kendisi hariç.
 */
private const val LOCAL_HISTORY_LIMIT = 20

/** Gönderilmeyi bekleyen ek. */
/**
 * What the sender's own bubble shows right after sending. A photo appears as the photo itself
 * (an inline `data:` image from the bytes already on the phone) instead of `[name.png]`; other
 * files keep the `[name]` tag. The text sent to the gateway is built separately and unchanged.
 */
internal fun userBubbleText(attachments: List<PendingAttachment>, body: String): String = buildString {
    attachments.forEach { att ->
        val mime = att.mime.lowercase()
        val inlineB64 = att.contentBase64 ?: att.localPath?.let { p ->
            val f = java.io.File(p)
            if (att.kind == AttachmentKind.Image && f.isFile && f.length() in 1L..2_500_000L) {
                runCatching { android.util.Base64.encodeToString(f.readBytes(), android.util.Base64.NO_WRAP) }.getOrNull()
            } else null
        }
        if (att.kind == AttachmentKind.Image && !inlineB64.isNullOrBlank() &&
            mime in setOf("image/png", "image/jpeg", "image/jpg", "image/webp", "image/gif") &&
            inlineB64.length <= 11_000_000
        ) appendLine("![${att.label.replace("]", "")}](data:$mime;base64,$inlineB64)")
        else appendLine("[${att.label}]")
    }
    append(body)
}.trim()

data class PendingAttachment(
    val label: String,
    val kind: AttachmentKind,
    /** Sunucuya yüklendikten sonra dolar (eski HTTP yolu; artık boş). */
    val remotePath: String? = null,
    val uploading: Boolean = true,
    val error: String? = null,
    /**
     * V5-1B — içerik URI'sinden okunan ham baytların base64'ü. Küçük bellek-içi ekler için korunur;
     * büyük/çoklu WhatsApp ve UYAP dosyaları [localPath] üzerinden diske dayalı akışla gönderilir.
     */
    val contentBase64: String? = null,
    /** İçerik türü (`image/png`, `application/pdf`, `application/udf`…). */
    val mime: String = "application/octet-stream",
    /** Aynı adlı birden çok WhatsApp görseli/belgesini tekil silmek için benzersiz kimlik. */
    val id: String = java.util.UUID.randomUUID().toString(),
    /** Disk üzerindeki geçici staging dosyası (100 MB'a kadar OOM olmadan akışlı yükleme için). */
    val localPath: String? = null,
    /** Biliniyorsa bayt cinsinden dosya boyutu. */
    val sizeBytes: Long = -1L,
    /** Sihirli bayt inceleyicisinin ürettiği kısa tür/esas ipucu (`İmzalı UYAP UDF · Esas: 2026/12` vb.). */
    val contextHint: String? = null,
    /** Dosyaların sunucuda karışmadan toplanacağı dava/paket alt klasörü (`.hermes/mobile_uploads/<batchFolder>/`). */
    val batchFolder: String? = null,
) {
    /** Gönderime hazır mı: bellek veya disk kaynağı mevcut ve hata yok. */
    val ready: Boolean get() = (contentBase64 != null || localPath != null) && error == null && !uploading
}

enum class AttachmentKind { Image, File }

data class ChatState(
    val items: List<ChatItem> = emptyList(),
    val connection: ConnectionState = ConnectionState.Idle,
    val sessionId: String? = null,
    val storedSessionId: String? = null,
    val sending: Boolean = false,
    val agentBusy: Boolean = false,
    val statusLine: String? = null,
    val attachments: List<PendingAttachment> = emptyList(),
    val voiceMode: VoiceController.Mode = VoiceController.Mode.Off,
    val voicePartial: String = "",
    val handsFree: Boolean = false,
    val currentModel: String? = null,
    val currentProvider: String? = null,
    /**
     * Açık oturumun KONUSU (tur-4). Üst şerit artık model adını değil konuyu
     * gösterir (Telegram başlığı gibi); model seçimi ⋯ ikonuna taşındı.
     * Oturum yoksa boş — başlık "Sohbet" olur.
     */
    val topic: String = "",
    val notice: String? = null,
    /**
     * Geçmiş mesajlar sunucudan çekilirken true (KALAN-1).
     *
     * Boş sohbet ekranı ile "geçmiş yolda" durumunu ayırmak için: iskelet
     * balonlar yalnız bu bayrak açıkken ve hiç mesaj yokken çizilir.
     */
    val historyLoading: Boolean = false,
    /**
     * Telefon asistanı modu (tur-13).
     *
     * ASSIST hareketiyle (ya da canlı ses sheet'inden "Yerel (Kahya)" seçimiyle)
     * açılır: sohbet ekranı öne gelir, bas-konuş öne çıkar ve gönderilen sesli
     * mesajın yanıtı kendiliğinden seslendirilir. Normal sohbet davranışı
     * (metin önce girdiye düşer, ses kullanıcı dokununca başlar) DEĞİŞMEZ.
     */
    val assistantMode: Boolean = false,
    val steerQueued: Boolean = false,
    val subagents: List<com.hermes.mobile.data.SubagentActivity> = emptyList(),
    val telemetry: com.hermes.mobile.data.SessionTelemetrySnapshot = com.hermes.mobile.data.SessionTelemetrySnapshot(),
)

/**
 * V5-1B — `data:` URL'ini (mime, base64) çiftine ayrıştırır; saf fonksiyon
 * (JVM testi `V51BAttachmentTest`). Geçersizse null.
 */
fun splitDataUrl(dataUrl: String): Pair<String, String>? {
    if (!dataUrl.startsWith("data:")) return null
    val comma = dataUrl.indexOf(',')
    if (comma <= 5) return null
    val meta = dataUrl.substring(5, comma)
    val mime = meta.substringBefore(';').ifBlank { "application/octet-stream" }
    val b64 = dataUrl.substring(comma + 1)
    return if (b64.isBlank()) null else mime to b64
}

/** V5-1B — `file.attach` için veri URL'i (saf; test edilir). */
fun attachmentDataUrl(mime: String, base64: String): String =
    "data:${mime.ifBlank { "application/octet-stream" }};base64,$base64"

/**
 * K24 — steer durumundan çip kararı: yalnız `queued` kuyruğa alınmış sayılır
 * (saf fonksiyon, ForkSteerK24Test).
 */
fun steerQueuedAfter(status: String): Boolean = status == "queued"

/**
 * K24 — çatallama bildirimi (saf fonksiyon): yeni oturumun adıyla tek satır.
 */
fun forkNotice(title: String): String = tr("Çatallandı: $title", "Forked: $title")

/**
 * K24 — çatallama başarısızlık bildirimi (saf fonksiyon): sessiz başarısızlık yok.
 */
fun forkFailedNotice(reason: String): String =
    tr("Çatallanamadı ($reason)", "Could not fork ($reason)")

/**
 * Müdahale sonucu sohbete yazılan tek satır (KALAN-2) — saf fonksiyon
 * (`ChatMenuTest`). Sessiz başarısızlık yok: sunucu `queued` dışında bir şey
 * döndürdüyse kullanıcı bunu GÖRÜR.
 */
fun interventionNotice(kind: InterventionKind, status: String): String = when {
    status == "queued" && kind == InterventionKind.Redirect ->
        tr("Talimat iletildi — süren tur yönlendirildi", "Instruction sent — the running turn was redirected")
    status == "queued" ->
        tr("Talimat iletildi — ajan bir sonraki adımında görecek", "Instruction sent — the agent sees it on its next step")
    else ->
        tr("Talimat iletilemedi ($status)", "Instruction could not be sent ($status)")
}

data class PendingIncomingShare(
    val items: List<com.hermes.mobile.data.StagedIncomingItem> = emptyList(),
    val sharedText: String? = null,
    val fileNote: String? = null,
    val suggestedTitle: String = "",
)

/**
 * `/api/ws` JSON-RPC üzerinden canlı sohbet.
 *
 * Olay akışı dashboard'ın kullandığıyla aynı: `message.delta` parçaları biriktirilip
 * tek bir asistan baloncuğuna yazılır, `message.complete` onu dondurur, `tool.*`
 * olayları araç kartlarını günceller.
 */
class ChatViewModel(app: Application) : AndroidViewModel(app) {

    private val _state = MutableStateFlow(ChatState())
    val state: StateFlow<ChatState> = _state.asStateFlow()

    private var client: GatewayWsClient? = null

    /** v9: Mac Hermes `projects.*` RPC köprüsü (bağlıysa aktif, kapalıysa null). */
    val projectsPort: com.hermes.mobile.data.RemoteProjectsPort?
        get() = client

    /** Proje sohbeti başlatıldığında yeni oturuma geçirilecek Mac çalışma dizini (`cwd`). */
    @Volatile
    var pendingProjectCwd: String? = null

    /**
     * Başka uygulamadan paylaşılan metin.
     *
     * Taslak normalde `ChatScreen`'in kendi state'i; paylaşım dışarıdan geldiği
     * için buradan tek seferlik bir sinyal olarak yayınlanıyor. Ekran okuyunca
     * [consumeSharedText] ile temizliyor, böylece ekran döndürmede tekrar
     * yapışmıyor.
     */
    private val _sharedText = MutableStateFlow<String?>(null)
    val sharedText: StateFlow<String?> = _sharedText.asStateFlow()

    /**
     * Paylaşım hedefi geçici durumu — [pickShareTarget] tarafından doldurulur,
     * [consumePendingShare] ile temizlenir. Üç ayrı StateFlow: oturum, dosya adı,
     * metin. Hedef kararını [resolveShareTarget] saf fonksiyonu verir.
     */
    private val _pendingShareSession = MutableStateFlow<String?>(null)
    val pendingShareSession: StateFlow<String?> = _pendingShareSession.asStateFlow()

    private val _pendingShareFile = MutableStateFlow<String?>(null)
    val pendingShareFile: StateFlow<String?> = _pendingShareFile.asStateFlow()

    private val _pendingShareText = MutableStateFlow<String?>(null)
    val pendingShareText: StateFlow<String?> = _pendingShareText.asStateFlow()

    // Tur-16: sol ray (tur-8) KALDIRILDI — oturum listesi artık sohbetin sol
    // çekmecesinde (SessionDrawer); ray durum akışları ve helper'ları ölüydü.

    /**
     * Vekilin staging kopyasından türeyen YÜKLEME PLANI (HIGH-1 teli).
     * [pickShareTarget] her çağrıldığında (hedef seçimi dahil) güncellenir;
     * [consumePendingShare] planı UYGULAR: Upload → gerçek yükleme,
     * Unreadable → DiagLog uyarısı; her halde staging kopyası silinir.
     */
    private val _pendingSharePlan = MutableStateFlow<ShareUploadPlan>(ShareUploadPlan.None)
    private var pendingStagedPath: String? = null

    /**
     * Paylaşım akışının kullanıcıya GÖRÜNÜR uyarısı (denetmen YENI-2):
     * okunamayan dosya / staging hatası / profil yok — sessiz DiagLog değil.
     * Chat ekranının üstünde sarı şerit çizilir; [clearShareWarning] susturur.
     */
    private val _shareWarning = MutableStateFlow<String?>(null)
    val shareWarning: StateFlow<String?> = _shareWarning.asStateFlow()
    fun clearShareWarning() { _shareWarning.value = null }

    /**
     * Ekran "Hermes'e ilet" hedefi için hedef seçim sayfasını gösterir mi?
     * Yalnız [pickShareTarget] çağrıldıktan, [consumePendingShare] bitmeden evet.
     */
    private val _shareTargetVisible = MutableStateFlow(false)
    val shareTargetVisible: StateFlow<Boolean> = _shareTargetVisible.asStateFlow()

    /**
     * Evrensel paylaşım / Birlikte Aç bekleyen çoklu dosya + görsel + metin paketi (v9.0.3).
     * Açık oturumu ezmeden önce kullanıcıya "Yeni Başlık Aç" veya "Açık/Mevcut Oturuma Ekle"
     * seçimi sunar.
     */
    private val _pendingIncomingShare = MutableStateFlow<PendingIncomingShare?>(null)
    val pendingIncomingShare: StateFlow<PendingIncomingShare?> = _pendingIncomingShare.asStateFlow()

    /** Yeni oluşturulan veya başlıksız gönderilen dosya/resim oturumlarını sunucuda da adlandırmak için geri çağrı. */
    var onAutoTitleSession: ((sessionId: String, title: String) -> Unit)? = null

    /**
     * Paylaşım niyeti sonucunda hedef seçim ekranını açar.
     *
     * [sessionId] == null ise "Yeni konu" seçildi; oturum kimliği verilirse o
     * oturuma bağlanılır ve metin/dosya oraya düşürülür. Ekstra metin,
     * ShareTargetScreen gösterimi bittikten sonra taslağa gönderilir.
     */
    fun pickShareTarget(
        sessionId: String?,
        sharedText: String?,
        sharedFile: String?,
        stagedPath: String? = null,
    ) {
        _pendingShareSession.value = sessionId
        // Dosya adı yalnız gerçekten varsa tutulur; gerçek yükleme staging
        // kopyasından yapılır — hedef kararını [resolveShareTarget] saf
        // fonksiyonu, yükleme kararını [planShareUpload] saf fonksiyonu verir.
        val target = resolveShareTarget(sharedText, sharedFile, sessionId)
        if (target.hasFile && !sharedFile.isNullOrBlank()) {
            _pendingShareFile.value = sharedFile
        } else {
            _pendingShareFile.value = null
        }
        // stagedPath hedef seçimi sonrası tekrar gelen çağrıda null olur;
        // ilk el sıkışmada tutulan kopya yolu geçerliliğini korur.
        if (stagedPath != null) pendingStagedPath = stagedPath
        _pendingSharePlan.value = planShareUpload(pendingStagedPath, _pendingShareFile.value)
        _pendingShareText.value = sharedText
        // Hedef seçim ekranı yalnız gerçek bir paylaşım varsa açılır.
        _shareTargetVisible.value = target.wantsTargetPicker ||
            !sharedText.isNullOrBlank() || !sharedFile.isNullOrBlank()
    }

    /** Hedef seçim ekranı kapanınca metni taslağa, dosyaya yüklemeye geçirir.
     * YALNIZ hedef-onayı yolları (Yeni konu / oturum seçimi) bunu çağırır. */
    fun consumePendingShare() = settleShareIntent(applyUpload = true)

    /**
     * Vazgeç / Geri tuşu yolu (denetmen YENİ-1): plan ASLA uygulanmaz —
     * yüklenmez, metin taslağa DÜŞMEZ; yalnız staging kopyaları silinir ve
     * ekran kapanır. İptal, yüklemenin tersi bir niyettir.
     */
    fun cancelPendingShare() {
        _pendingIncomingShare.value?.items?.forEach { item ->
            runCatching { java.io.File(item.stagedPath).delete() }
        }
        _pendingIncomingShare.value = null
        settleShareIntent(applyUpload = false)
    }

    private fun settleShareIntent(applyUpload: Boolean) {
        val plan = _pendingSharePlan.value
        // Kararın TAMAMI saf settleShare'de (ShareUpload.kt — sözleşme testi
        // ShareUploadPlanTest); VM yalnız sonucu uygular.
        val out = settleShare(
            plan = plan,
            text = _pendingShareText.value,
            applyUpload = applyUpload,
            profilePresent = profile != null,
        )
        out.attachName?.let { name ->
            // attachShareFile staging dosyasını yükledikten SONRA siler —
            // burada silmek coroutine okumasıyla yarışa girerdi.
            if (plan is ShareUploadPlan.Upload) attachShareFile(plan)
            else DiagLog.w("ShareUpload", "tutarsız plan: attach istendi ama plan Upload değil: $name")
        }
        when (out.warnCase) {
            "unreadable" -> {
                DiagLog.w("ShareUpload", "dosya okunamadı, yüklenemedi: ${plan.unreadableName()}")
                _shareWarning.value = tr(
                    "Dosya okunamadı ve yüklenemedi: ", "Could not read file, not uploaded: ",
                ) + plan.unreadableName()
            }
            "not_connected" ->
                _shareWarning.value = tr(
                    "Sunucuya bağlı değil — dosya yüklenemedi: ",
                    "Not connected to server, file not uploaded: ",
                ) + (plan as? ShareUploadPlan.Upload)?.name.orEmpty()
        }
        out.cleanupPaths.forEach { p -> runCatching { java.io.File(p).delete() } }
        // Metin yalnız ONAY yolunda taslağa düşer; iptalde atılır.
        out.draftText?.takeIf { it.isNotBlank() }?.let { shareText(it) }
        _pendingSharePlan.value = ShareUploadPlan.None
        pendingStagedPath = null
        _pendingShareText.value = null
        _pendingShareFile.value = null
        _pendingShareSession.value = null
        _shareTargetVisible.value = false
    }

    /** Unreadable planının adı (uyarı mesajı için); diğer planlarda boş. */
    private fun ShareUploadPlan.unreadableName(): String =
        (this as? ShareUploadPlan.Unreadable)?.name.orEmpty()

    /**
     * Staging kopyasını disk-tabanlı ek olarak sohbete alır (100 MB'a kadar, sıfır Base64 OOM).
     */
    fun attachShareFile(plan: ShareUploadPlan.Upload) {
        val file = java.io.File(plan.stagedPath)
        if (!file.isFile) {
            DiagLog.w("ShareUpload", "staging kopyası yok: ${plan.stagedPath}")
            _shareWarning.value = tr("Dosya kopyası okunamadı: ", "File copy unreadable: ") + plan.name
            return
        }
        val maxStreamBytes = 100L * 1024L * 1024L
        if (file.length() <= 0L || file.length() > maxStreamBytes) {
            DiagLog.w("ShareUpload", "paylaşım dosyası sunucu sınırını aşıyor (${file.length()} B): ${plan.name}")
            _shareWarning.value = tr(
                "Dosya boyutu geçersiz veya 100 MB sınırını aşıyor: ",
                "File empty or exceeds 100 MB server limit: ",
            ) + plan.name
            runCatching { file.delete() }
            return
        }
        viewModelScope.launch {
            val inspected = withContext(Dispatchers.IO) {
                com.hermes.mobile.data.IncomingDocumentInspector.inspect(file, plan.name, null)
            }
            attachStagedItems(
                listOf(
                    com.hermes.mobile.data.StagedIncomingItem(
                        stagedPath = inspected.file.absolutePath,
                        displayName = inspected.displayName,
                        mimeType = inspected.mimeType,
                        sizeBytes = inspected.sizeBytes,
                        isVisionImage = com.hermes.mobile.data.IncomingDocumentInspector.shouldAttachAsVisionImage(inspected),
                        contextHint = inspected.contextHint,
                    )
                )
            )
        }
    }

    /**
     * WhatsApp, UYAP Plus, "Birlikte Aç" veya dosya seçiciden gelen 1..N adet diske hazırlanmış
     * dosyayı belleğe (`ByteArray`/Base64) yüklemeden doğrudan kompozitöre iliştirir.
     */
    fun attachStagedItems(items: List<com.hermes.mobile.data.StagedIncomingItem>) {
        if (items.isEmpty()) return
        val newAttachments = items.mapNotNull { item ->
            val f = java.io.File(item.stagedPath)
            if (!f.isFile || f.length() <= 0L) return@mapNotNull null
            PendingAttachment(
                label = item.displayName,
                kind = if (item.isVisionImage) AttachmentKind.Image else AttachmentKind.File,
                uploading = false,
                contentBase64 = null,
                mime = item.mimeType.ifBlank { guessMime(item.displayName) },
                localPath = f.absolutePath,
                sizeBytes = item.sizeBytes.takeIf { it > 0L } ?: f.length(),
                contextHint = item.contextHint,
            )
        }
        if (newAttachments.isNotEmpty()) {
            DiagLog.i("ShareUpload", "${newAttachments.size} dosya eklendi: ${newAttachments.joinToString { "${it.label} (${it.sizeBytes} B)" }}")
            _state.update { it.copy(attachments = it.attachments + newAttachments) }
        }
    }

    /**
     * Dış uygulamadan (Galeri, WhatsApp tekli/çoklu paylaşım, Birlikte Aç, UYAP, Dosyalar vb.)
     * gelen her türlü dosya, görsel ve metni mevcut açık oturumu EZMEDEN önce `ShareTargetScreen`
     * üzerinde karşılar: kullanıcı isterse yeni bir başlık adı vererek yeni konu açar, isterse
     * şu an açık oturuma ya da mevcut bir oturuma ekler.
     */
    fun ingestIncomingShare(
        sharedText: String?,
        sharedFileNote: String?,
        singleStagedPath: String?,
        batchItems: List<com.hermes.mobile.data.StagedIncomingItem>?,
    ) {
        viewModelScope.launch {
            val maxStreamBytes = 100L * 1024L * 1024L
            val resolvedItems: List<com.hermes.mobile.data.StagedIncomingItem> = when {
                !batchItems.isNullOrEmpty() -> batchItems
                !singleStagedPath.isNullOrBlank() -> {
                    val f = java.io.File(singleStagedPath)
                    if (!f.isFile || f.length() <= 0L || f.length() > maxStreamBytes) {
                        runCatching { f.delete() }
                        _shareWarning.value = tr(
                            "Dosya okunamadı veya 100 MB sınırını aşıyor: ",
                            "Could not read file or exceeds 100 MB: ",
                        ) + (sharedFileNote ?: f.name)
                        emptyList()
                    } else {
                        val inspected = withContext(Dispatchers.IO) {
                            com.hermes.mobile.data.IncomingDocumentInspector.inspect(
                                file = f,
                                rawDisplayName = sharedFileNote?.substringBefore(" (") ?: f.name,
                                declaredMime = null,
                            )
                        }
                        listOf(
                            com.hermes.mobile.data.StagedIncomingItem(
                                stagedPath = inspected.file.absolutePath,
                                displayName = inspected.displayName,
                                mimeType = inspected.mimeType,
                                sizeBytes = inspected.sizeBytes,
                                isVisionImage = com.hermes.mobile.data.IncomingDocumentInspector.shouldAttachAsVisionImage(inspected),
                                contextHint = inspected.contextHint,
                            )
                        )
                    }
                }
                else -> {
                    if (!sharedFileNote.isNullOrBlank()) {
                        _shareWarning.value = tr(
                            "Dosya okunamadı ve yüklenemedi: ",
                            "Could not read file, not uploaded: ",
                        ) + sharedFileNote
                    }
                    emptyList()
                }
            }

            if (resolvedItems.isEmpty() && sharedText.isNullOrBlank()) {
                return@launch
            }

            // Önceki tüketilmemiş geçici paylaşım kopyası varsa sızıntı olmasın
            val newPaths = resolvedItems.map { it.stagedPath }.toSet()
            _pendingIncomingShare.value?.items?.forEach { old ->
                if (old.stagedPath !in newPaths) {
                    runCatching { java.io.File(old.stagedPath).delete() }
                }
            }

            val suggested = com.hermes.mobile.ui.SmartSessionTitle.suggestTitleForIncomingShare(
                items = resolvedItems,
                sharedText = sharedText,
            )
            _pendingIncomingShare.value = PendingIncomingShare(
                items = resolvedItems,
                sharedText = sharedText,
                fileNote = sharedFileNote ?: resolvedItems.firstOrNull()?.displayName,
                suggestedTitle = suggested,
            )
            _pendingShareText.value = sharedText
            _pendingShareFile.value = sharedFileNote ?: resolvedItems.firstOrNull()?.displayName
            _pendingSharePlan.value = ShareUploadPlan.None
            pendingStagedPath = null
            _shareTargetVisible.value = true
        }
    }

    /**
     * `ShareTargetScreen` → "✨ Yeni Başlık Aç":
     * Kullanıcının verdiği (veya önerilen) başlıkla yepyeni bir oturum kurar, paylaşılan tüm
     * görsel/dosyaları yeni oturuma iliştirir, sunucu başlığını kaydeder ve seçime göre ya
     * taslakta hazır bekletir ya da anında gönderir.
     */
    fun confirmIncomingShareAsNewTopic(
        customTitle: String,
        promptNote: String?,
        sendImmediately: Boolean = false,
        workspaceCwd: String? = null,
        onSessionCreatedWithTitle: (sessionId: String, title: String) -> Unit = { _, _ -> },
    ) {
        val incoming = _pendingIncomingShare.value
        val legacyPlan = _pendingSharePlan.value
        val fallbackNote = promptNote ?: incoming?.sharedText ?: _pendingShareText.value
        val items = incoming?.items.orEmpty()
        val effectiveTitle = customTitle.trim().ifBlank {
            incoming?.suggestedTitle?.takeIf { it.isNotBlank() }
                ?: com.hermes.mobile.ui.SmartSessionTitle.suggestTitleForIncomingShare(items, fallbackNote)
        }

        _pendingIncomingShare.value = null
        _pendingSharePlan.value = ShareUploadPlan.None
        pendingStagedPath = null
        _pendingShareText.value = null
        _pendingShareFile.value = null
        _pendingShareSession.value = null
        _shareTargetVisible.value = false

        pendingProjectCwd = workspaceCwd?.trim()?.takeIf { it.isNotBlank() }
        newSession(
            onSessionCreated = { newSid ->
                onSessionCreatedWithTitle(newSid, effectiveTitle)
                onAutoTitleSession?.invoke(newSid, effectiveTitle)
            }
        )
        _state.update { it.copy(topic = effectiveTitle) }
        requestOpenChat()

        viewModelScope.launch {
            if (items.isNotEmpty()) {
                attachStagedItems(items)
            } else if (legacyPlan is ShareUploadPlan.Upload) {
                attachShareFile(legacyPlan)
            }
            newSessionJob?.join()
            val cleanNote = fallbackNote?.trim().orEmpty()
            if (sendImmediately) {
                send(cleanNote)
            } else if (cleanNote.isNotEmpty()) {
                shareText(cleanNote)
            }
        }
    }

    /**
     * `ShareTargetScreen` → "💬 Açık veya Mevcut Bir Oturuma Ekle":
     * Hedef oturum zaten ekranda açıksa geçmişini/eklerini SIFIRLAMADAN doğrudan üstüne ekler;
     * farklı bir oturumsa önce o oturumu yükler, ardından görsel/dosyaları iliştirir.
     */
    fun confirmIncomingShareToExistingSession(
        targetLiveId: String,
        targetDbId: String,
        targetTitle: String,
        promptNote: String?,
        sendImmediately: Boolean = false,
    ) {
        val incoming = _pendingIncomingShare.value
        val legacyPlan = _pendingSharePlan.value
        val fallbackNote = promptNote ?: incoming?.sharedText ?: _pendingShareText.value
        val items = incoming?.items.orEmpty()

        _pendingIncomingShare.value = null
        _pendingSharePlan.value = ShareUploadPlan.None
        pendingStagedPath = null
        _pendingShareText.value = null
        _pendingShareFile.value = null
        _pendingShareSession.value = null
        _shareTargetVisible.value = false

        val cur = _state.value
        val isAlreadyOpen =
            (targetLiveId.isNotBlank() && (cur.sessionId == targetLiveId || cur.storedSessionId == targetLiveId)) ||
                (targetDbId.isNotBlank() && (cur.storedSessionId == targetDbId || cur.sessionId == targetDbId))

        requestOpenChat()
        viewModelScope.launch {
            if (!isAlreadyOpen && (targetLiveId.isNotBlank() || targetDbId.isNotBlank())) {
                continueSession(
                    liveId = targetLiveId.ifBlank { targetDbId },
                    dbId = targetDbId.ifBlank { targetLiveId },
                    title = targetTitle,
                )
                sessionLoadJob?.join()
            }
            if (items.isNotEmpty()) {
                attachStagedItems(items)
            } else if (legacyPlan is ShareUploadPlan.Upload) {
                attachShareFile(legacyPlan)
            }
            val cleanNote = fallbackNote?.trim().orEmpty()
            if (sendImmediately) {
                send(cleanNote)
            } else if (cleanNote.isNotEmpty()) {
                shareText(cleanNote)
            }
        }
    }

    /** Ağ arayüzü değiştiğinde (Wi-Fi <-> 5G veya ekran uyanışı) WS'i beklemeden sağlıklı adrese taşır. */
    fun onNetworkChanged(isCellularOnly: Boolean) {
        com.hermes.mobile.data.AddressHealth.onNetworkInterfaceChanged(isCellularOnly)
        client?.onNetworkChanged()
    }

    /** Açık gateway WS'inin son ölçülen RTT gecikmesi (ms). */
    val gatewayLatencyMs: StateFlow<Long?>
        get() = client?.latencyMs ?: MutableStateFlow<Long?>(null)

    /** Dosya adından kaba MIME; sunucu içeriğe göre yine doğrular. */
    private fun guessMime(name: String): String =
        com.hermes.mobile.data.IncomingDocumentInspector.mimeFromExtension(
            name.substringAfterLast('.', "").lowercase(java.util.Locale.ROOT)
        )

    private val _openChatRequest = MutableStateFlow(0)
    /** Bumped when something outside the chat (a share) wants the chat screen in front. */
    val openChatRequest: StateFlow<Int> = _openChatRequest.asStateFlow()
    fun requestOpenChat() { _openChatRequest.value += 1 }

    fun shareText(text: String) {
        if (text.isBlank()) return
        DiagLog.i("ShareHandoff", "taslağa metin: ${text.length} kr")
        _sharedText.value = text
    }

    fun consumeSharedText() {
        _sharedText.value = null
    }

    /**
     * Canlı-oturum ekranı aynı sokete ihtiyaç duyuyor; her ikisi için ayrı WS
     * açmak gateway'de iki ayrı istemci gibi görünürdü. Bağlantı kurulduğunda
     * yayınlanır, `MainActivity` bunu `LiveSessionsViewModel`'e geçirir.
     */
    private val _gateway = MutableStateFlow<GatewayWsClient?>(null)
    val gateway: StateFlow<GatewayWsClient?> = _gateway.asStateFlow()

    /**
     * Yazma hızı göstergesi — ana `state`'ten AYRI yayın: her delta penceresi
     * tüm sohbet listesini yeniden derlemesin diye sürat StateFlow'u ayrı akıyor;
     * sadece hız satırı onu topluyor.
     */
    private val _speed = MutableStateFlow<StreamMeter.Snapshot?>(null)
    val speed: StateFlow<StreamMeter.Snapshot?> = _speed.asStateFlow()
    private val streamMeter = StreamMeter()

    /** Aynı gateway üzerindeki tüm canlı oturumların anlık token/işlem telemetrisi (Pano & Çekmece için). */
    private val _liveTelemetryBySession =
        MutableStateFlow<Map<String, com.hermes.mobile.data.SessionTelemetrySnapshot>>(emptyMap())
    val liveTelemetryBySession: StateFlow<Map<String, com.hermes.mobile.data.SessionTelemetrySnapshot>> =
        _liveTelemetryBySession.asStateFlow()

    private var profile: ServerProfile? = null
    private var profileId: String? = null
    private var eventJob: Job? = null
    private var stateJob: Job? = null
    private var sessionLoadJob: Job? = null
    /** M1c: "yeni sohbet" gerçek gateway oturumunu kurarken bu iş üzerinde koşar. */
    private var newSessionJob: Job? = null
    private var seq = 0
    private var streamingKey: String? = null
    private var thinkingKey: String? = null

    val voice = VoiceController(app)

    // ── Sesli mesaj (tur-11): kayıt → metin, metin → ses ──────────────
    private val voiceRecorder = AndroidVoiceRecorder(app)
    private val voicePlayer = AndroidVoicePlayer()
    private var voiceClient: VoiceApiClient? = null
    private var voiceClientKey = ""

    /**
     * Tur-21 yerel ses motoru + indirme yöneticisi (Piper/sherpa-onnx).
     * Motor TEMBEL: yalnız yerel sentez istenirse yüklenir (Dispatchers.IO).
     */
    private val localTtsEngine = LocalTtsEngine(app)

    /**
     * Tur-21 yerel LLM istemcisi — Ayarlar'daki adrese göre KURULUR (null =
     * adres yok). Sessiz geçiş yok: hata kullanıcıya gösterilir, Gemini'ye
     * düşmez (model kilidi).
     */
    @Volatile
    var localModelClient: LocalModelClient? = null

    /**
     * Tur-21: sesli asistanda seçili beyin (`AppSettings.liveProvider`
     * çözümlemesi). VARSAYILAN gemini — eski davranış bozulmaz.
     */
    @Volatile
    var liveProvider: LiveModelLogic.Provider = LiveModelLogic.Provider.GEMINI

    /** V3 Google Artemis ayarları (MainActivity settings'ten yazar). */
    @Volatile var artemisUrl: String = ""
    @Volatile var artemisToken: String = ""
    @Volatile var artemisProfile: String = "flash"
    @Volatile var artemisDevice: String = ""
    private var artemisTaskId: String? = null

    /** Son yerel sağlık okuması (Ayarlar durum noktası). */
    private val _liveLocalHealth = MutableStateFlow(LiveModelLogic.Health.Unknown)
    val liveLocalHealth: StateFlow<LiveModelLogic.Health> = _liveLocalHealth.asStateFlow()

    /** Yerel TTS indirme durum akışı (Ayarlar kartı). */
    private val _localTts = MutableStateFlow(LocalTtsLogic.State())
    val localTts: StateFlow<LocalTtsLogic.State> = _localTts.asStateFlow()

    /**
     * Ses hattı denetleyicisi — kayıt durum makinesi + sentez akışı.
     *
     * Taşıyıcı **lambda** olarak veriliyor: profil ya da adres ayarı
     * değiştiğinde istemci yeniden kurulur, ham soket yeniden bağlanmaz.
     */
    val voiceMsg = VoiceMessageController(
        transport = ::voiceTransport,
        cacheDir = { app.cacheDir },
        scope = viewModelScope,
        recorder = voiceRecorder,
        player = voicePlayer,
        localSynth = AndroidLocalSynth(localTtsEngine),
    )

    /**
     * Ayarlardan gelen ses tercihleri.
     *
     * "Otomatik gönder" varsayılan KAPALI: sesle yazılan metin önce sohbet
     * girdisine düşer, gönderimi kullanıcı yapar.
     */
    var voicePrefs: VoicePrefs = VoicePrefs()
        set(value) {
            field = value
            voiceMsg.autoSend = value.autoSend
            // emaEnabled also covers the on-phone (offline) EMA, whose emaUrl is blank; checking emaUrl
            // alone sent "Sesli oku" to the server voice endpoint even with EMA set to the phone.
            voiceMsg.engine = if (value.emaEnabled) VoiceSpeakLogic.Engine.EMA else value.engine
            jarvisLoop.setPreferredEngine(if (value.emaEnabled) "ema" else value.engine.id)
        }

    /**
     * Tur-13: asistan akışında yanıtı kendiliğinden oku (ayar, varsayılan açık).
     *
     * Ayrı tutuluyor çünkü [VoiceMessageController.autoSend]'ten farklı bir
     * karar: okuma yalnız asistan modunda etkili
     * ([AssistantModeLogic.shouldAutoRead]).
     */
    @Volatile
    var assistantAutoRead: Boolean = true

    // ── JARVIS-2 (tur24): sürekli sesli sohbet döngüsü ────────────────

    /**
     * `/health` motor haritası — 10 sn önbellek (görev 3). Döngü her yanıtta
     * motor durumunu sormasın; 10 sn içindeki tekrarlar önbellekten döner.
     * Hata = boş harita (fail-closed: hiçbir motor "açık" sayılmaz).
     */
    private var enginesCacheAtMs = 0L
    private var enginesCacheMap: Map<String, String> = emptyMap()

    private suspend fun loopEngines(): Map<String, String> {
        val t = System.currentTimeMillis()
        if (enginesCacheMap.isNotEmpty() && t - enginesCacheAtMs < JarvisLoopLogic.HEALTH_CACHE_MS) {
            return enginesCacheMap
        }
        val map = runCatching {
            voiceTransport()?.health()?.engines ?: emptyMap()
        }.getOrDefault(emptyMap())
        enginesCacheAtMs = t
        enginesCacheMap = map
        return map
    }

    /**
     * Döngü yürütücüsü. Mikrofon/çalma portları ChatViewModel'in TEK
     * örneklerini paylaşır — iki akış aynı anda çalamaz/yazamaz; bunu
     * karar katmanı engeller (döngü açıkken bas-konuş girdisi yutulur,
     * Speak fazında VAD kesmez — [com.hermes.mobile.data.JarvisLoopLogic]).
     */
    val jarvisLoop = JarvisLoopController(
        transport = ::voiceTransport,
        recorder = voiceRecorder,
        player = voicePlayer,
        cacheDir = { app.cacheDir },
        scope = viewModelScope,
        healthEngines = ::loopEngines,
        diag = { msg -> DiagLog.d("jarvis-loop", msg) },
    )

    /**
     * Tur24: tam ekran Jarvis açık/kapalı. Döngüyle TEK dokunuşta birlikte
     * açılır/kapanır (toggleJarvisLoop); geri hareketi closeJarvisMode ile
     * ikisini birden kapatır.
     */
    private val _jarvisMode = MutableStateFlow(false)
    val jarvisMode: StateFlow<Boolean> = _jarvisMode.asStateFlow()

    /** Tam ekran altyazısı — senkronize kayan çift rol (max 40, sonra budanır). */
    private val _captions = MutableStateFlow<List<JarvisLoopLogic.Caption>>(emptyList())
    val captions: StateFlow<List<JarvisLoopLogic.Caption>> = _captions.asStateFlow()

    fun addCaption(c: JarvisLoopLogic.Caption) {
        _captions.update { (it + c).takeLast(40) }
    }

    /** Döngüyü açar/kapatır; açarken tam ekranı da kaldırır (tek dokunuş). */
    fun toggleJarvisLoop() {
        if (jarvisLoop.state.value.phase == JarvisLoopLogic.Phase.Off) {
            // Döngü kendi motoruyla okur — eşzamanlı çalma + taze altyazı.
            voiceMsg.stopSpeaking()
            _captions.value = emptyList()
            _jarvisMode.value = true
            jarvisLoop.start()
            Notifier.jarvisListening(getApplication(), true)
            DiagLog.i("jarvis-loop", "dongu acildi")
        } else {
            closeJarvisMode()
        }
    }

    /** Tam mod + döngü birlikte kapanır (geri hareketi, Durdur düğmesi). */
    fun closeJarvisMode() {
        voiceRouteJob?.cancel()
        jarvisLoop.stop("kullanici")
        _jarvisMode.value = false
        Notifier.jarvisListening(getApplication(), false)
        DiagLog.i("jarvis-loop", "dongu kapandi (kullanici)")
    }

    // ── (eski) Ses tercihleri bağlantısı ─────────────────────────────

    /** Çalışan ses ucu adresi hatırlandı — MainActivity ayarlara yazar. */
    var onVoiceBase: (String) -> Unit = {}

    /** Sesle yazılan metin; ChatScreen taslağa aktarır ve tüketir. */
    private val _voicePrefill = MutableStateFlow<String?>(null)
    val voicePrefill: StateFlow<String?> = _voicePrefill.asStateFlow()

    private fun voiceTransport(): VoiceTransport? {
        val p = profile ?: return com.hermes.mobile.data.EmaConfig.from(getApplication())?.let {
            com.hermes.mobile.data.EmaVoiceTransport(null, it.client())
        }
        val candidates = VoiceApiEndpoints.candidates(p, voicePrefs.url, voicePrefs.lastOk)
        val key = "${p.id}|${p.token}|${candidates.joinToString(",")}"
        val existing = voiceClient?.takeIf { voiceClientKey == key }
        val client = existing ?: VoiceApiClient(candidates, p.token, p.id)
            .also { voiceClient = it; voiceClientKey = key }
        val stt = HttpVoiceTransport(client)
        return if (voicePrefs.emaEnabled) com.hermes.mobile.data.EmaVoiceTransport(stt,
            com.hermes.mobile.data.EmaConfig.from(getApplication())?.client() ?: throw java.io.IOException("EMA bağlantısını tamamla")) else stt
    }

    init {
        viewModelScope.launch {
            gateway.collectLatest { gw ->
                if (gw != null) {
                    gw.events.collect { event ->
                        com.hermes.mobile.data.LiveBotEventStore.processGatewayEvent(event)
                    }
                }
            }
        }
        voiceMsg.onTranscript = { text ->
            // Tur-13: asistan akışında metin doğrudan gönderilir (bas-konuş'un
            // amacı soruyu sormak). Normal sohbette karar kullanıcı ayarında.
            if (AssistantModeLogic.autoSendTranscript(_state.value.assistantMode, voiceMsg.autoSend)) {
                sendVoice(text)
            } else {
                _voicePrefill.value = text
            }
        }
        // Hata sessiz kalmasın: sohbet akışına bildirim düşer (DiagLog'a da
        // istemci içinden yazılıyor).
        voiceMsg.onNotice = { msg ->
            _state.update {
                it.copy(items = it.items + ChatItem.Notice(nextKey("v"), msg, isError = true))
            }
        }
        voiceMsg.onWorkingBase = { base -> onVoiceBase(base) }

        // ── JARVIS-2 (tur24): döngü callback'leri ─────────────────────
        jarvisLoop.onSend = { text -> sendVoice(text) }
        jarvisLoop.onNotice = { msg ->
            _state.update {
                it.copy(items = it.items + ChatItem.Notice(nextKey("jl"), msg, isError = true))
            }
        }
        jarvisLoop.onCaption = { role, text ->
            addCaption(JarvisLoopLogic.Caption(role, text))
        }
        jarvisLoop.onLoopClosed = { _ ->
            // Döngü kendi kendini kapattı (komut/hata/kullanici): tam ekran da
            // inerken altyazılar sonraki açılışa kadar korunur (bağlam hatırlansın).
            _jarvisMode.value = false
            Notifier.jarvisListening(getApplication(), false)
        }
    }

    /** Bas-konuş: parmak indi. */
    fun voiceHoldStart() = voiceMsg.holdStart()

    /** Bas-konuş: parmak kalktı (0,8 sn'den kısa basış atılır). */
    fun voiceHoldRelease() = voiceMsg.holdRelease()

    fun voiceCancel() = voiceMsg.cancelRecording()

    // ── Telefon asistanı (tur-13) ────────────────────────────────────

    /**
     * Asistan modunu açar — ASSIST hareketi ya da canlı ses sheet'indeki
     * "Yerel (Kahya)" seçimi buradan geçer.
     *
     * Kayıt KENDİLİĞİNDEN başlamaz: mod yalnız bas-konuş'u öne çıkarır ve
     * yanıt okumasını açar; mikrofonu kullanıcı basar. Mikrofon izni çağıran
     * taraf (Activity) ister — izin diyaloğu gerçekten gerekiyorsa.
     */
    fun enterAssistantMode() {
        _state.update { it.copy(assistantMode = true) }
        DiagLog.i("asistan", "mod acildi (yerel hat)")
    }

    /** Asistan modundan çık — normal sohbet davranışına dön. */
    fun exitAssistantMode() {
        voiceMsg.stopSpeaking()
        _state.update { it.copy(assistantMode = false) }
        DiagLog.i("asistan", "mod kapatildi")
    }

    /** Asistan balonunu seslendir/durdur (aynı balona ikinci dokunuş durdurur). */
    fun speak(key: String, text: String) = voiceMsg.speak(key, text)

    fun stopSpeaking() = voiceMsg.stopSpeaking()

    fun consumeVoicePrefill() {
        _voicePrefill.value = null
    }

    /** Ayarlar → Ses → "şimdi dene" satırı. */
    suspend fun voiceHealthLine(): String = voiceMsg.healthLine()

    /**
     * Tur-12: yapılandırılmış `/health` durumu (canlı satır + "Şimdi dene").
     * Hata fırlatmaz — [VoiceStatusLogic.Probe.error] doldurulur.
     */
    suspend fun voiceProbe(): VoiceStatusLogic.Probe = voiceMsg.probe()

    /** Tur-12: `Isıt` — seçili motoru kısa sabit cümleyle ön-yükler. */
    fun voiceWarm(engine: VoiceSpeakLogic.Engine) = voiceMsg.warmEngine(engine)

    /** Tur-12: motor seçimi değişti — eski "Hazır ✓" işareti sıfırlanır. */
    fun voiceWarmReset(engine: VoiceSpeakLogic.Engine) = voiceMsg.resetWarm(engine)

    /** Tur-12: `Isıt` durumu (bölümden çıkılsa da sürer). */
    val voiceWarmState: StateFlow<VoiceStatusLogic.WarmState> = voiceMsg.warm

    // ── Tur-21: yerel TTS + yerel asistan (yerel düğüm) ─────────────────────

    /**
     * Yerel TTS disk durumunu tarar ve indirme durum akışını günceller
     * (Ayarlar kartı açılırken çağrılır; hash taraması IO'da, ~1 sn).
     */
    fun refreshLocalTtsState() {
        viewModelScope.launch {
            val disk = withContext(Dispatchers.IO) {
                runCatching {
                    val dir = LocalTtsLogic.modelDir(getApplication<Application>().filesDir)
                    LocalTtsLogic.filesPresent(dir) &&
                        LocalTtsLogic.firstShaMismatch(dir) { sha ->
                            com.hermes.mobile.data.LocalTtsDownloader.Companion.sha256Of(sha)
                        } == null
                }.getOrDefault(false)
            }
            _localTts.value = LocalTtsLogic.startState(disk, _localTts.value.message.takeIf {
                _localTts.value.phase == LocalTtsLogic.Phase.Failed
            }.orEmpty())
        }
    }

    /** Yerel TTS modelini indirir (eksik parçalar); ilerleme StateFlow'a akar. */
    fun downloadLocalTts() {
        if (_localTts.value.phase == LocalTtsLogic.Phase.Downloading) {
            diagLocal("yerel tts indirme zaten suruyor - ikinci istek yok")
            return
        }
        _localTts.value = LocalTtsLogic.progress(0L, "hazirlaniyor")
        viewModelScope.launch {
            val app = getApplication<Application>()
            val downloader = LocalTtsDownloader(app) { done, cur ->
                _localTts.value = LocalTtsLogic.progress(done, cur)
            }
            runCatching { downloader.ensureModel() }
                .onSuccess {
                    diagLocal("yerel tts modeli tamam (63.4 MB, sha hepsi dogrulandi)")
                    _localTts.value = LocalTtsLogic.downloaded()
                }
                .onFailure { e ->
                    if (e is kotlinx.coroutines.CancellationException) throw e
                    diagLocal("yerel tts indirme hatasi: ${e.message}")
                    _localTts.value = LocalTtsLogic.failed(
                        e.message ?: tr("Yerel ses indirilemedi", "Local voice download failed"),
                    )
                }
        }
    }

    /** Yerel TTS dosyalarını Ayarlar'dan siler (spec: silme kapısı). */
    fun deleteLocalTts() {
        viewModelScope.launch {
            val n = withContext(Dispatchers.IO) {
                runCatching {
                    LocalTtsLogic.deleteModel(
                        LocalTtsLogic.modelDir(getApplication<Application>().filesDir),
                    )
                }.getOrDefault(0)
            }
            diagLocal("yerel tts silindi: $n dosya")
            _localTts.value = LocalTtsLogic.startState(false)
        }
    }

    private fun diagLocal(msg: String) = DiagLog.i("localtts", msg)

    /**
     * Yerel LLM sağlık kontrolü (Ayarlar durum noktası) — hata fırlatmaz,
     * [LiveModelLogic.Health] döner ve akışa yazılır.
     */
    suspend fun probeLocalHealth(): LiveModelLogic.Health {
        val c = localModelClient
        if (c == null || !c.isConfigured()) {
            _liveLocalHealth.value = LiveModelLogic.Health.Unknown
            return LiveModelLogic.Health.Unknown
        }
        return try {
            val ok = c.healthModel(settings_localModelName) != null
            _liveLocalHealth.value = if (ok) LiveModelLogic.Health.Ok else LiveModelLogic.Health.Down
            _liveLocalHealth.value
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            DiagLog.w("localllm", "saglik kontrolu: ${e.message}")
            _liveLocalHealth.value = LiveModelLogic.Health.Down
            LiveModelLogic.Health.Down
        }
    }

    /**
     * Yerel asistan turu (yerel düğüm) — mesaj göster, yanıtla, seslendir.
     *
     * Hata halinde: Notice (kırmızı) + Yerel'de kal; otomatik Gemini geçişi
     * YOK. Başarıda: asistan balonu + (asistan modu + otomatik okuma açıksa)
     * seslendirme mevcut yerel TTS zincirinden geçer.
     */
    private fun sendLocalAssistant(label: String) {
        val client = localModelClient
        // Tur-27 oturum sürekliliği: yerel model TURLER ARASI geçmişi görür.
        // Geçmiş YENİ kullanıcı turu EKLENMEDEN önce okunur (aksi halde bu tur
        // iki kez gider); sohbette çizilen User/Assistant balonlarından kurulur
        // (Notice/Tool/Thinking hariç), son [LOCAL_HISTORY_LIMIT] tur yeterli.
        val history = _state.value.items
            .mapNotNull { item ->
                when (item) {
                    is ChatItem.User -> "user" to item.text
                    is ChatItem.Assistant ->
                        if (item.text.isNotBlank()) "assistant" to item.text else null
                    else -> null
                }
            }
            .takeLast(LOCAL_HISTORY_LIMIT)
        _state.update {
            it.copy(
                items = it.items + ChatItem.User(nextKey("u"), label),
                sending = true,
                agentBusy = true,
                attachments = emptyList(),
            )
        }
        if (client == null || !client.isConfigured()) {
            _state.update {
                it.copy(
                    sending = false,
                    agentBusy = false,
                    items = it.items + ChatItem.Notice(
                        nextKey("n"),
                        LiveModelLogic.resolveActive(
                            LiveModelLogic.Provider.YEREL,
                            _liveLocalHealth.value,
                            false,
                            ::tr,
                        ).error.orEmpty(),
                        isError = true,
                    ),
                )
            }
            return
        }
        viewModelScope.launch {
            val started = System.currentTimeMillis()
            // Tur-23 r1 (KAPSAM-1): persona yönergesi gerçekten modele gider —
            // system mesajı JarvisIdentity.SYSTEM_PROMPT (ad, NAME'den türeme).
            runCatching {
                client.chat(
                    label,
                    settings_localModelName,
                    system = JarvisIdentity.SYSTEM_PROMPT,
                    history = history,
                )
            }
                .onSuccess { answer ->
                    DiagLog.i("localllm", "yanıt ${answer.length} kr · ${System.currentTimeMillis() - started} ms")
                    val key = nextKey("a")
                    _state.update {
                        it.copy(
                            sending = false,
                            agentBusy = false,
                            items = it.items + ChatItem.Assistant(key, answer, streaming = false),
                        )
                    }
                    Notifier.agentReply(getApplication(), answer, sessionId = _state.value.sessionId, profileId = profile?.id, title = _state.value.topic.orEmpty())
                    // Tur-27 (ses hattı): yerel yanıt da SESLENDİRİLİR —
                    // gateway yolundaki message.complete okuma kararının aynısı.
                    // Önceden bu yol hiç okumuyordu: asistan modunda/hands-free'de
                    // Jarvis döngüsünde cevap sessizce ekranda kalıyordu.
                    if (jarvisLoop.state.value.phase == JarvisLoopLogic.Phase.WaitReply) {
                        addCaption(JarvisLoopLogic.Caption("agent", answer))
                        jarvisLoop.onAgentReply(answer)
                    } else if (_state.value.handsFree && answer.isNotBlank()) {
                        voice.speak(answer)
                    } else if (
                        AssistantModeLogic.shouldAutoRead(
                            assistantMode = _state.value.assistantMode,
                            settingOn = assistantAutoRead,
                            reply = answer,
                        )
                    ) {
                        voiceMsg.speak(key, answer)
                    }
                }
                .onFailure { e ->
                    if (e is kotlinx.coroutines.CancellationException) throw e
                    DiagLog.e("localllm", "tur basarisiz: ${e.message}")
                    // K16 — patron önceliği: YEREL uç YOĞUNSA (429/502/503) patron
                    // beklemesin — tur uzak uçtan (gateway) sürdürülür ve kullanıcıya
                    // SEBEBİYLE bildirilir. Ölü uç/ağ hatasında YEREL'de kalınır
                    // (tur-21 kilidi yalnız erişilemezlik için korunur).
                    val busyCode = (e as? LocalModelException)?.busyCode
                    if (busyCode != null) {
                        val noticeText = LocalModelLogic.busyFallbackNotice(busyCode, ::tr)
                        // Bildirim ikiye karşı bir: hemen akışa yazilir VE kuyruga
                        // konur — yeni oturum acilinca gecmis yuklemesi items'i
                        // sıfırladığından bildirim silinir; kuyruktaki kopya
                        // gecmis yuklemesi bitince tekrar eklenir (K16).
                        pendingLocalBusyNotice = noticeText
                        _state.update {
                            val items = it.items.toMutableList()
                            // sendLocalAssistant'ın eklediği kullanıcı balonunu geri al;
                            // send() kendi balonunu ekler (çift balon olmasın).
                            val lastUser = items.indexOfLast { x -> x is ChatItem.User }
                            if (lastUser >= 0) items.removeAt(lastUser)
                            it.copy(
                                sending = false,
                                agentBusy = false,
                                items = items + ChatItem.Notice(nextKey("n"), noticeText),
                            )
                        }
                        _liveLocalHealth.value = LiveModelLogic.Health.Down
                        send(label, fromLocalBusy = true)
                        return@onFailure
                    }
                    _state.update {
                        it.copy(
                            sending = false,
                            agentBusy = false,
                            items = it.items + ChatItem.Notice(
                                nextKey("n"),
                                e.message ?: tr(
                                    "Yerel node yanıt vermedi",
                                    "The local node did not respond",
                                ),
                                isError = true,
                            ),
                        )
                    }
                    _liveLocalHealth.value = LiveModelLogic.Health.Down
                }
        }
    }

    /** Ayarlardan gelen model adı (boşsa sözleşme varsayılanı). */
    @Volatile
    var settings_localModelName: String = ""

    /**
     * Açılışta geri dönülecek oturum. `MainActivity` kayıtlı değeri buraya
     * koyar; bağlantı kurulunca bir kez denenir ve temizlenir.
     */
    var restoreSessionId: String? = null

    /** Oturum değişince çağrılır — MainActivity kalıcı kayda yazar. */
    var onSessionChanged: ((String) -> Unit)? = null

    /**
     * K16: yerel asistan turu yoğunluktan uzak uca düşerken kullanıcıya
     * gösterilecek sebep bildirimi. Yeni oturumun geçmiş yüklemesi items'i
     * sıfırladığından bildirim burada kuyruklanır ve geçmiş yükleme bitince
     * akışa eklenir (kullanıcı "neden uzak uçta?" sorusunun cevabı kaybolmaz).
     */
    @Volatile
    private var pendingLocalBusyNotice: String? = null

    /**
     * Shizuku köprüsü tek örnek: hem yazarak verilen komutlar hem canlı ses
     * aynı bağlantıyı kullanıyor, iki ayrı dinleyici kaydı gereksiz olurdu.
     */
    val shizuku = ShizukuBridge()

    private val phoneTools = PhoneTools(app, shizuku)

    /**
     * Bağlantı kopukken yazılan mesajlar. Soket açılınca sırayla gönderilir.
     *
     * v9.3.0: Artık [persistentOutbox] (Tink SecretStore) ile diske de yazılır;
     * uygulama kapansa veya cihaz yeniden başlasa bile bekleyen mesajlar kaybolmaz.
     */
    private val outboxLock = Any()
    private val outbox = mutableListOf<com.hermes.mobile.data.OutboxEntry>()
    private val persistentOutbox = com.hermes.mobile.data.PersistentOutboxStore(app)
    private val _queuedOutbox = MutableStateFlow<List<com.hermes.mobile.data.PersistedOutboxItem>>(emptyList())
    val queuedOutbox: StateFlow<List<com.hermes.mobile.data.PersistedOutboxItem>> = _queuedOutbox.asStateFlow()

    private fun outboxSnapshot(): List<com.hermes.mobile.data.OutboxEntry> =
        synchronized(outboxLock) { outbox.toList() }

    private fun outboxCount(): Int =
        synchronized(outboxLock) { outbox.size }

    private fun clearOutboxMemory() {
        synchronized(outboxLock) { outbox.clear() }
    }

    private fun appendOutboxMemory(entry: com.hermes.mobile.data.OutboxEntry): Int =
        synchronized(outboxLock) {
            outbox += entry
            outbox.size
        }

    private fun syncVisibleOutbox() {
        val pid = profile?.id.orEmpty()
        if (pid.isBlank()) {
            _queuedOutbox.value = emptyList()
            return
        }
        val st = _state.value
        _queuedOutbox.value = waitingOutbox(pid, st)
    }

    /** Şu an gönderilmekte olanlar; "kuyrukta" gösterilmez ve ikinci kez gönderilmez. */
    private val inFlightOutbox: MutableSet<String> = java.util.concurrent.ConcurrentHashMap.newKeySet()

    /** Balonu ekranda olan kuyruk mesajı → hangi sohbet açılışında gösterildi. */
    private val shownOutbox = java.util.concurrent.ConcurrentHashMap<String, Long>()

    private fun waitingOutbox(pid: String, st: ChatState): List<com.hermes.mobile.data.PersistedOutboxItem> =
        persistentOutbox.forSession(pid, st.sessionId, st.storedSessionId).filterNot { it.id in inFlightOutbox }

    /**
     * Mesajı göndermeden ÖNCE diske yazar. Ağ koparsa ya da uygulama o anda
     * kapanırsa mesaj ve dosyaları kaybolmaz; `id` sunucuya giden kimliktir.
     */
    private fun saveOutgoing(
        id: String,
        text: String,
        target: String?,
        files: List<PendingAttachment> = emptyList(),
    ): com.hermes.mobile.data.PersistedOutboxItem? {
        val pid = profile?.id?.takeIf { it.isNotBlank() } ?: return null
        return runCatching {
            persistentOutbox.enqueue(
                profileId = pid,
                targetSessionId = target,
                requireFreshSession = target == null,
                text = text,
                id = id,
                files = files.map { a ->
                    com.hermes.mobile.data.OutboxFileSource(
                        label = a.label,
                        localPath = a.localPath,
                        contentBase64 = a.contentBase64,
                        isImage = a.kind == AttachmentKind.Image,
                        mime = a.mime,
                        contextHint = a.contextHint,
                        batchFolder = a.batchFolder,
                    )
                },
            )
        }.onFailure { DiagLog.w("chat", "mesaj kuyruğa yazılamadı: ${it.javaClass.simpleName}") }.getOrNull()
    }

    private fun queueInMemory(item: com.hermes.mobile.data.PersistedOutboxItem, generation: Long) {
        synchronized(outboxLock) {
            if (outbox.none { it.persistedId == item.id }) {
                outbox += com.hermes.mobile.data.OutboxEntry(
                    text = item.text,
                    targetSessionId = item.targetSessionId,
                    requireFreshSession = item.requireFreshSession,
                    generation = generation,
                    persistedId = item.id,
                )
            }
        }
    }

    private fun com.hermes.mobile.data.OutboxAttachment.toPending() = PendingAttachment(
        label = label,
        kind = if (isImage) AttachmentKind.Image else AttachmentKind.File,
        uploading = false,
        mime = mime,
        localPath = path,
        sizeBytes = sizeBytes,
        contextHint = contextHint,
        batchFolder = batchFolder,
    )

    /**
     * Gönderim yarım kaldı: mesaj zaten diskte. Açık ret değilse bağlantı gelince
     * aynı kimlikle yeniden denenir. Dönüş: ekrandaki açıklama.
     */
    private fun noteSendFailure(gw: GatewayWsClient, id: String, generation: Long, e: Throwable): String {
        val refused = e is com.hermes.mobile.data.GatewayRefusal
        val item = persistentOutbox.update(id) {
            it.copy(refusal = if (refused) e.message.orEmpty().take(300).ifBlank { "ret" } else null)
        }
        inFlightOutbox -= id
        if (item != null && sessionGeneration == generation) queueInMemory(item, generation)
        syncVisibleOutbox()
        val online = gw.connection.value is ConnectionState.Open
        val retrying = item != null && !refused && online && item.attempts <= MAX_AUTO_SEND_ATTEMPTS
        if (retrying && item != null) {
            // Yanıt gelmedi ama soket açık. Görsel yarım yüklenmiş olabilir: soketi yenile;
            // yeniden bağlanma kuyruğu kendisi gönderir. Aksi hâlde kısa süre sonra bir kez dene.
            if (item.attachments.any { it.isImage }) gw.reopen(item.targetSessionId)
            else viewModelScope.launch { delay(4_000); if (client === gw) flushOutbox() }
        }
        val why = com.hermes.mobile.data.RefusalText.of(e.message)
        return when {
            refused -> tr("Gönderilemedi: $why. Mesajın saklandı; alttaki şeritten yeniden gönderebilirsin.",
                "Not sent: $why. Your message is saved; resend it from the strip below.")
            retrying -> tr("Mesaj henüz ulaşmadı; saklandı ve yeniden deneniyor.", "Not delivered yet; saved and retrying.")
            online -> tr("Mesaj ulaşmadı ($why). Saklandı; alttaki şeritten yeniden gönderebilirsin.",
                "Not delivered ($why). It is saved; resend it from the strip below.")
            else -> tr("Bağlantı koptu. Mesajın saklandı; bağlantı gelince gönderilecek.",
                "Connection lost. Your message is saved and will be sent on reconnect.")
        }
    }

    private fun hydrateSessionOutbox(generation: Long) {
        val pid = profile?.id.orEmpty()
        if (pid.isBlank()) {
            clearOutboxMemory()
            _queuedOutbox.value = emptyList()
            return
        }
        val st = _state.value
        val persisted = waitingOutbox(pid, st)
        synchronized(outboxLock) {
            outbox.clear()
            for (item in persisted) {
                outbox += com.hermes.mobile.data.OutboxEntry(
                    text = item.text,
                    targetSessionId = item.targetSessionId,
                    requireFreshSession = item.requireFreshSession,
                    generation = generation,
                    persistedId = item.id,
                )
            }
        }
        _queuedOutbox.value = persisted
    }

    /** Kuyruktaki mesajları şimdi yeniden göndermeyi dener (bağlı değilse soketi açar). */
    fun retryOutboxNow() {
        val gw = client ?: return
        if (gw.connection.value is ConnectionState.Open) {
            viewModelScope.launch { flushOutbox(manual = true) }
        } else {
            gw.connect()
        }
    }

    /** Tek bir bekleyen outbox mesajını kuyruktan ve diskten siler. */
    fun removeOutboxItem(id: String) {
        synchronized(outboxLock) { outbox.removeAll { it.persistedId == id } }
        persistentOutbox.remove(id)
        syncVisibleOutbox()
        if (_queuedOutbox.value.isEmpty()) {
            _state.update { it.copy(items = it.items.filterNot { item -> item.key == QUEUE_NOTICE_KEY }) }
        }
    }

    /** Aktif sohbete ait tüm bekleyen outbox mesajlarını temizler. */
    fun clearSessionOutbox() {
        val pid = profile?.id.orEmpty()
        val st = _state.value
        clearOutboxMemory()
        if (pid.isNotBlank()) {
            persistentOutbox.clearForSession(pid, st.sessionId, st.storedSessionId)
        }
        syncVisibleOutbox()
        _state.update { it.copy(items = it.items.filterNot { item -> item.key == QUEUE_NOTICE_KEY }) }
    }

    /**
     * Oturum değişim nesli (v9 oturum yalıtım koruyucusu): her `newSession`,
     * `startNewChatAndSend` ve `continueSession` çağrısında artar. Eski neslin
     * asenkron `newSessionJob`, `send` veya `outbox` akışı asla yeni/farklı bir
     * sohbete mesaj yazamaz.
     */
    @Volatile
    private var sessionGeneration = 0L

    /** Yeni oluşturulan oturumun kimliği kesinleştiğinde bir kez çalışan nesil-bağlı geri çağrı. */
    @Volatile
    private var pendingCreatedCallback: Pair<Long, (String) -> Unit>? = null

    /**
     * Bot/ajan sohbeti: ajan ve model yalnız bu sohbete aittir. Genel ajan seçimi
     * ([selectedProfileValue]) ve kayıtlı model ([preferredModel]) değişmez.
     */
    data class BotLaunch(val profile: String = "", val provider: String = "", val model: String = "") {
        val modelRef: String get() = if (provider.isBlank() || model.isBlank()) "" else "$provider|$model"
    }

    @Volatile
    private var botLaunch: Pair<Long, BotLaunch>? = null
    private fun currentBotLaunch(): BotLaunch? = botLaunch?.takeIf { it.first == sessionGeneration }?.second

    /** Yeni oturumun ajanı: bot sohbetinde botunki, yoksa çipten seçilen, yoksa etkin profil. */
    private fun newSessionProfileArg(): String? {
        currentBotLaunch()?.let { return it.profile.ifBlank { activeProfile }.takeIf(String::isNotBlank) }
        return createSessionProfileArg(selectedProfileValue ?: ROUTER_CHIP) ?: activeProfile.takeIf { it.isNotBlank() }
    }

    private fun deliverSessionCreated(generation: Long, storedId: String) {
        if (storedId.isBlank()) return
        val cb = pendingCreatedCallback
        if (cb != null && cb.first == generation) {
            pendingCreatedCallback = null
            cb.second(storedId)
        }
    }

    /**
     * Kısayoldan/asistan hareketinden gelen eylem: "voice" | "driving" | "new".
     * ViewModel'de duruyor çünkü Activity kısayolla **yeniden** yaratılabiliyor;
     * Compose tarafı okuyup sıfırlıyor.
     */
    val pendingAction = MutableStateFlow<String?>(null)

    init {
        // Yanıt beklenirken süreç arka planda dondurulmasın; yanıt gelince
        // servis kapansın. Gerekçe AwaitReplyService'in başında.
        //
        // Tur-10 (F1): her state değişiminde start/stop çağırmak, sistemin
        // startForegroundService sayaçlarıyla yarışıyordu (gerçek cihazda
        // ForegroundServiceDidNotStartInTime). Artık YALNIZ `agentBusy`
        // değiştiğinde haber veriliyor; karar makinesi kalanı serileştiriyor.
        viewModelScope.launch {
            var lastBusy = false
            _state.collect { st ->
                if (st.agentBusy != lastBusy) {
                    lastBusy = st.agentBusy
                    AwaitReplyService.setAwaiting(getApplication(), lastBusy)
                }
            }
        }
        voice.initTts()
        viewModelScope.launch {
            voice.mode.collect { m -> _state.update { it.copy(voiceMode = m) } }
        }
        viewModelScope.launch {
            voice.partial.collect { p -> _state.update { it.copy(voicePartial = p) } }
        }
        viewModelScope.launch {
            voice.error.collect { e -> if (e != null) _state.update { it.copy(notice = e) } }
        }
        // v9.3.0: Bildirim çubuğundan veya Onay Kutusu'ndan verilen kararları
        // sohbet içindeki ChatItem.Approval kartına canlı yansıt.
        viewModelScope.launch {
            ApprovalCenter.entries.collect { entries ->
                if (entries.isEmpty()) return@collect
                val byId = entries.associateBy { it.id }
                _state.update { st ->
                    var changed = false
                    val nextItems = st.items.map { item ->
                        if (item is ChatItem.Approval) {
                            val entry = byId[item.key]
                            val nextAnswered = when (entry?.decision) {
                                is com.hermes.mobile.data.ApprovalDecision.Approved -> tr("Onaylandı", "Approved")
                                is com.hermes.mobile.data.ApprovalDecision.Denied -> tr("Reddedildi", "Denied")
                                is com.hermes.mobile.data.ApprovalDecision.SettledElsewhere -> tr("Başka kanaldan yanıtlandı", "Answered elsewhere")
                                is com.hermes.mobile.data.ApprovalDecision.Pending -> null
                                null -> item.answered
                            }
                            if (nextAnswered != item.answered) {
                                changed = true
                                item.copy(answered = nextAnswered)
                            } else item
                        } else item
                    }
                    if (changed) st.copy(items = nextItems) else st
                }
            }
        }
    }

    /** Aktif profil değiştiyse bağlantıyı yeniden kurar. */
    /**
     * V3 Jarvis "Sohbette aç": bağlantı hazırsa hemen bağlan, değilse (soğuk
     * açılış) bağlantı ilk açıldığında bağlanılsın.
     */
    private var pendingOpen: Triple<String, String, String?>? = null
    fun openSessionWhenReady(sid: String, title: String, targetProfileId: String? = null) {
        if (client != null && _state.value.connection is ConnectionState.Open &&
            (targetProfileId == null || profile?.id == targetProfileId)) continueSession(sid, sid, title)
        else pendingOpen = Triple(sid, title, targetProfileId)
    }

    fun bind(profile: ServerProfile?) {
        if (profile == null || profile.token.isBlank()) {
            teardown()
            _state.value = ChatState(
                // tr(): dil sızıntısı olmasın — hata metni arayüz dilinde.
                connection = ConnectionState.Error(
                    com.hermes.mobile.ui.tr(
                        "Sunucu bağlı değil — \"Sunucu ekle\" ile adres + token girin",
                        "No server connected — tap \"Add server\" and enter address + token",
                    )
                )
            )
            return
        }
        // Yalnız id karşılaştırmak yetmiyordu: kullanıcı tokeni/adresi
        // sonradan düzelttiğinde id aynı kalır ve bu ViewModel eski tokenli
        // eski soketle kalırdı — "Pano bağlı, Sohbet Token reddedildi" işte
        // böyle üretiliyordu. LiveVoiceViewModel'de aynı tuzak zaten düzeltildi.
        val sameProfile = profile.id == profileId && client != null &&
            profile.token == this.profile?.token &&
            profile.baseUrl == this.profile?.baseUrl &&
            profile.remoteUrl == this.profile?.remoteUrl &&
            profile.name == this.profile?.name
        if (sameProfile) return

        teardown()
        profileId = profile.id
        this.profile = profile
        val gw = GatewayWsClient(profile)
        client = gw
        _gateway.value = gw
        // İş #1021: Ayarlar ve sohbet aynı durumu okusun diye tek kaynağa bağla.
        GatewayLink.bind(gw)

        // Soket yenilendiğinde oturumu gateway'e yeniden bağla, kaçırılan yanıtı
        // tamamla, bekleyen mesajları gönder. Bu üçü olmadan "oturum koptu".
        gw.onReconnected = {
            viewModelScope.launch { reattach(gw) }
        }

        viewModelScope.launch {
            runCatching { HermesClient(profile).modelInfo() }
                .onSuccess { info ->
                    if (client === gw) _state.update {
                        if (it.sessionId != null || it.storedSessionId != null) it
                        else if (preferredModel.contains("|")) it.copy(
                            currentModel = preferredModel.substringAfter("|"),
                            currentProvider = preferredModel.substringBefore("|"),
                        ) else it.copy(currentModel = info.model, currentProvider = info.provider)
                    }
                }
        }

        stateJob = viewModelScope.launch {
            gw.connection.collect { conn ->
                _state.update { it.copy(connection = conn) }
                // Bağlantı ilk kez açıldığında kayıtlı oturuma dön. Tek deneme:
                // oturum gateway'de artık yoksa sessizce yeni oturumla devam.
                if (conn is ConnectionState.Open) {
                    val open = pendingOpen
                    if (open != null && (open.third == null || open.third == profile.id)) {
                        pendingOpen = null
                        restoreSessionId = null
                        continueSession(open.first, open.first, open.second)
                        return@collect
                    }
                    val restore = restoreSessionId
                    restoreSessionId = null
                    if (restore != null && _state.value.sessionId == null) {
                        continueSession(restore, restore, "önceki konuşma")
                    } else {
                        if (outboxCount() == 0) hydrateSessionOutbox(sessionGeneration)
                        if (outboxCount() > 0) flushOutbox()
                    }
                }
            }
        }
        hydrateSessionOutbox(sessionGeneration)
        viewModelScope.launch(Dispatchers.IO) { persistentOutbox.sweepOrphans() }
        eventJob = viewModelScope.launch {
            gw.events.collect { event ->
                handleEvent(event.type, if (event.type.startsWith("tool.")) event.toolDetail else event.text, event.toolName, event.sessionId, event.payload)
            }
        }
        gw.connect()
    }

    private fun teardown() {
        modelsLoadJob?.cancel()
        modelSelectionJob?.cancel()
        reasoningChoiceJob?.cancel()
        reasoningGeneration++
        modelsLoadGeneration++
        _modelProviders.value = emptyList()
        _modelsLoading.value = false
        _modelsError.value = null
        _modelSelecting.value = false
        voiceRouteJob?.cancel()
        sessionLoadJob?.cancel()
        eventJob?.cancel()
        stateJob?.cancel()
        client?.close()
        client?.let { GatewayLink.release(it) }
        client = null
        _gateway.value = null
        profileId = null
        profile = null
        streamingKey = null
        thinkingKey = null
        streamMeter.reset()
        _speed.value = null
        _liveTelemetryBySession.value = emptyMap()
        // Sesli mesaj: profil değişince/bağlantı düşünce çalan ses ve süren
        // kayıt kapatılır (yeni profile taşınan yarım kayıt olmasın).
        runCatching { voiceMsg.stopSpeaking() }
        runCatching { voiceMsg.cancelRecording() }
    }

    private fun nextKey(prefix: String) = "$prefix-${seq++}"

    /**
     * Yeni oturuma son seçilen modeli uygular.
     *
     * `/model` oturum kapsamlı olduğu için her yeni oturum sunucu varsayılanına
     * dönüyor; kullanıcı açısından "seçimim kayboldu" gibi görünüyordu.
     */
    private suspend fun applyPreferredModel(gw: GatewayWsClient, sid: String) {
        val launch = currentBotLaunch()
        // Bot sohbeti: telefonun kayıtlı model tercihi (bulut olabilir) uygulanmaz. Botun kendi
        // modeli yoksa Hermes'in varsayılanı kalır.
        val pref = if (launch == null) preferredModel else launch.modelRef
        if (pref.isBlank()) return
        val parts = pref.split("|", limit = 2)
        if (parts.size != 2 || parts[0].isBlank() || parts[1].isBlank()) return
        runCatching {
            val res = gw.switchSessionModel(sid, provider = parts[0], model = parts[1])
            _state.update { it.copy(currentModel = res.model, currentProvider = res.provider) }
        }.onFailure { e ->
            // Tercih edilen eski model artık sunucuda yoksa mesaj gönderimini ASLA kilitleme.
            DiagLog.w("model", "kayıtlı model uygulanamadı ($pref): ${e.message}")
        }
    }

    private suspend fun ensureConversation(gw: GatewayWsClient): String {
        val current = _state.value
        val existing = current.sessionId
        val sid = if (existing != null) {
            gw.attachSession(existing, current.storedSessionId ?: gw.storedSessionId(existing), profile?.let { sessionAgent(it.id, current.storedSessionId ?: gw.storedSessionId(existing)) })
        } else if (current.storedSessionId != null) {
            gw.resumeSession(current.storedSessionId, profile?.let { sessionAgent(it.id, current.storedSessionId) })
        } else {
            createSessionWithProfile(gw).also { applyPreferredModel(gw, it) }
        }
        kotlinx.coroutines.currentCoroutineContext().ensureActive()
        check(_state.value.sessionId == current.sessionId && _state.value.storedSessionId == current.storedSessionId) {
            "Gönderirken oturum değişti; mesajı seçtiğiniz konuşmada tekrar gönderin"
        }
        _state.update { it.copy(sessionId = sid, storedSessionId = gw.storedSessionId(sid)) }
        val stored = gw.storedSessionId(sid)
        onSessionChanged?.invoke(stored)
        if (existing == null && current.storedSessionId == null) {
            deliverSessionCreated(sessionGeneration, stored)
        }
        return sid
    }

    private val specialistStore by lazy { com.hermes.mobile.data.VoiceSpecialistSessions(getApplication()) }
    private val agentBindings by lazy { com.hermes.mobile.data.SessionAgentBindings(getApplication()) }
    private fun sessionAgent(server: String, stored: String): String? =
        agentBindings.profile(server, stored) ?: specialistStore.profileFor(server, stored)
    private var subagentRefreshJob: kotlinx.coroutines.Job? = null
    private var subagentRevision = 0L
    private var nextSubagentAttempt = 0L
    fun refreshSubagents() {
        if (subagentRefreshJob?.isActive == true) return
        if (android.os.SystemClock.elapsedRealtime() < nextSubagentAttempt) return
        val gw = client ?: return
        val sid = _state.value.sessionId ?: return
        if (_state.value.connection !is ConnectionState.Open) return
        val revision = subagentRevision
        subagentRefreshJob = viewModelScope.launch {
            try {
                val snapshot = gw.subagentList(sid) ?: return@launch
                if (client === gw && _state.value.sessionId == sid && subagentRevision == revision) {
                    _state.update { it.copy(subagents = com.hermes.mobile.data.mergeSubagentSnapshot(it.subagents, snapshot)) }
                }
            } catch (e: kotlinx.coroutines.CancellationException) { throw e }
            catch (_: Exception) { nextSubagentAttempt = android.os.SystemClock.elapsedRealtime() + 60_000 }
        }
    }

    /** V5-2: oturum başına model/düşünme hafızası — JSON defter ([SessionChoiceStore]). */
    private val sessionChoices by lazy { com.hermes.mobile.data.SessionChoiceStore(getApplication()) }
    private var voiceRouteJob: Job? = null

    /** Continuous microphone replies use a real isolated Hermes profile, with the current chat as context. */
    fun sendVoice(text: String) {
        if (liveProvider == LiveModelLogic.Provider.YEREL &&
            _state.value.sessionId == null && _state.value.storedSessionId == null) { send(text); return }
        if (com.hermes.mobile.data.PhoneCommandGate.isWaiting(phoneScope()) || PhoneIntent.parse(text) != null) { send(text); return }
        if (voiceRouteJob?.isActive == true) return
        val server = profile
        val gw = client
        if (server == null || gw == null || _state.value.connection !is ConnectionState.Open) {
            val error = tr("Sesli asistan için sunucu bağlantısı gerekli", "Connect to the server for the voice assistant")
            _state.update { it.copy(notice = error) }
            jarvisLoop.onAgentReply(error)
            return
        }
        val original = _state.value
        if (original.agentBusy || original.historyLoading) {
            jarvisLoop.onAgentReply(tr("Açık sohbetin yanıtını bekleyelim", "Wait for the current conversation to finish"))
            return
        }
        voiceRouteJob = viewModelScope.launch {
            try {
                val source = original.storedSessionId ?: original.sessionId?.let(gw::storedSessionId)
                val selected = specialistStore.select(gw, server, source)
                check(client === gw && profile?.id == server.id &&
                    _state.value.sessionId == original.sessionId && _state.value.storedSessionId == original.storedSessionId) {
                    "Konuşma değişti; sorunu seçtiğin sohbette tekrar söyle"
                }
                if (selected != null) {
                    if (_state.value.storedSessionId != selected.stored) {
                        continueSession(selected.runtime, selected.stored, "Sesli Asistan")
                        sessionLoadJob?.join()
                    }
                    check(client === gw && _state.value.storedSessionId == selected.stored) { "Sesli konuşma değişti" }
                    _sessionProfile.value = com.hermes.mobile.data.VoiceSpecialistLogic.PROFILE
                    _state.update { it.copy(currentModel = selected.model ?: it.currentModel) }
                }
                send(text)
            } catch (e: kotlinx.coroutines.CancellationException) { throw e }
            catch (e: Exception) {
                val error = tr("Sesli asistana bağlanılamadı; sohbetten tekrar dene", "Voice assistant unavailable; try from chat")
                _state.update { it.copy(notice = error) }
                jarvisLoop.onAgentReply(error)
            }
        }
    }

    /** @return `false`: bu kimlikli mesaj sunucuya daha önce ulaşmıştı, ikinci kez başlatılmadı. */
    private suspend fun submitConversationPrompt(
        gw: GatewayWsClient,
        sid: String,
        prompt: String,
        submissionId: String = java.util.UUID.randomUUID().toString(),
    ): Boolean {
        val server = profile ?: error("Sunucu profili yok")
        val stored = gw.storedSessionId(sid)
        val seed = specialistStore.pendingContext(server.id, stored)
        val admitted = gw.submitPrompt(sid, seed + prompt, submissionId)
        if (seed.isNotBlank()) specialistStore.submitted(server.id, stored)
        return admitted
    }

    /**
     * Ekleri iliştirir, metni kurar ve gönderir. İlk gönderim ile kuyruktan yeniden
     * gönderim aynı yolu kullanır; yeniden denemede dosyalar tekrar yüklenmez.
     */
    private suspend fun deliverMessage(
        gw: GatewayWsClient,
        sid: String,
        body: String,
        ready: List<PendingAttachment>,
        submissionId: String,
        savedId: String?,
        preparedPrompt: String? = null,
    ) {
        // V5-1B: görsel `image.attach_bytes` ile sunucunun kendi köküne, dosya `file.attach` ile
        // gerçek `@file:` referansına bağlanır. Görsel sokete bağlı olduğundan her denemede yeniden eklenir.
        if (savedId != null) persistentOutbox.update(savedId) { it.copy(attempts = it.attempts + 1, refusal = null) }
        ready.filter { it.kind == AttachmentKind.Image }.forEach { attachImageAttachmentToGateway(gw, sid, it) }
        val prompt = preparedPrompt ?: buildPromptWithFiles(gw, sid, body, ready)
        if (savedId != null && preparedPrompt == null) persistentOutbox.update(savedId) { it.copy(preparedPrompt = prompt) }
        val admitted = submitConversationPrompt(gw, sid, prompt, submissionId)
        archiveSentPhotos(gw, sid, prompt, ready)
        if (savedId != null) persistentOutbox.remove(savedId) else cleanupStagedAttachments(ready)
        if (!admitted && ready.any { it.kind == AttachmentKind.Image }) {
            // Önceki deneme ulaşmış; az önce eklenen görseller sonraki mesaja yapışmasın.
            gw.reopen(gw.storedSessionId(sid))
        }
    }

    private suspend fun buildPromptWithFiles(
        gw: GatewayWsClient,
        sid: String,
        body: String,
        ready: List<PendingAttachment>,
    ): String {
        val fileAttachments = ready.filter { it.kind == AttachmentKind.File }
        val batchFolder = if (fileAttachments.isNotEmpty()) {
            fileAttachments.firstNotNullOfOrNull { it.batchFolder?.takeIf(String::isNotBlank) }
                ?: com.hermes.mobile.data.UyapBridgeContract.buildSafeFolderName(
                    title = body.lineSequence().firstOrNull().orEmpty().take(48),
                    fallbackHint = "sohbet_dosyalari",
                )
        } else ""
        val usedBatchNames = HashSet<String>()
        var resolvedServerDir: String? = null
        val fileLines = fileAttachments.map { att ->
            val uniqueLabel = deduplicateBatchFilename(att.label, usedBatchNames)
            val ref = attachFileAttachmentToGateway(
                gw = gw,
                sid = sid,
                att = att,
                uploadFolderSlug = batchFolder,
                overrideFilename = uniqueLabel,
            )
            if (resolvedServerDir == null && ref.path.contains('/')) {
                resolvedServerDir = ref.path.substringBeforeLast('/')
            }
            val hintSuffix = att.contextHint?.takeIf { it.isNotBlank() }?.let { " ($it)" }.orEmpty()
            "Ek dosya: $uniqueLabel$hintSuffix → ${ref.refText}"
        }
        val folderHeader = resolvedServerDir?.let { dir ->
            "📂 Gönderilen Dosya Klasörü: $dir (${fileLines.size} dosya)"
        }
        val fileNote = (listOfNotNull(folderHeader) + fileLines).joinToString("\n")
        // Kullanıcının gerçek mesajı ÖNCE yazılır ki sunucu otomatik başlığı ve önizlemeler
        // klasör tesisat satırını (`📂 Gönderilen Dosya Klasörü:...`) başlık sanmasın.
        return listOf(body, fileNote).filter { it.isNotBlank() }.joinToString("\n\n").ifBlank {
            tr("Ekli görseli/belgeyi incele ve özetle.", "Inspect and summarize the attached media/document.")
        }
    }

    fun send(text: String) {
        send(text, fromLocalBusy = false)
    }

    /**
     * @param fromLocalBusy K16: yerel asistan turu YOĞUNLUK (429/502/503)
     *   yüzünden uzak uca düşerken true — bu çağrı tekrar yerel asistana
     *   yönlendirilmesin (sonsuz döngü), doğrudan gateway'e gitsin.
     */
    private fun send(text: String, fromLocalBusy: Boolean, skipPhone: Boolean = false) {
        if (_state.value.historyLoading) {
            _state.update { it.copy(notice = tr("Oturum yükleniyor; birkaç saniye bekleyin", "Session is loading; please wait")) }
            return
        }
        val body = text.trim()
        val ready = _state.value.attachments.filter { it.ready }
        if (body.isEmpty() && ready.isEmpty()) return
        // V5-3: araç sohbeti açıkken telefon tarafının mesajı da AA akışına düşsün.
        com.hermes.mobile.data.Notifier.carFlow(
            getApplication(), body,
            _state.value.storedSessionId ?: _state.value.sessionId,
            profileId, isUser = true,
        )

        // Telefon eylemi mi? Ajan sunucuda koşuyor, telefona ulaşamaz; bu işleri
        // cihazın kendisi yapmalı. Eşleşme yoksa mesaj olduğu gibi ajana gider.
        //
        // Ayardan bağımsız çalışıyor: "WhatsApp aç" diye **yazmak** zaten açık
        // rızadır. Ayar, modelin kendiliğinden telefonu kullanabildiği canlı ses
        // yolunu denetliyor — orada kararı kullanıcı değil model veriyor.
        // V3: "/telefon <görev>" → Google Artemis (sunucuda, telefonu ADB ile
        // kullanır). Ajan sohbetine gitmez; sonuç sohbete yazılır.
        if (ready.isEmpty()) {
            com.hermes.mobile.data.ArtemisLogic.parseCommand(body)?.let { goal ->
                runArtemis(goal, body)
                return
            }
        }
        if (ready.isEmpty() && !skipPhone) {
            when (val r = com.hermes.mobile.data.PhoneCommandGate.resolve(phoneScope(), body)) {
                com.hermes.mobile.data.PhoneCommandGate.Result.None -> Unit
                is com.hermes.mobile.data.PhoneCommandGate.Result.Run -> {
                    closePhoneConfirms("Gönder")
                    runPhoneAction(body, r.action)
                    return
                }
                is com.hermes.mobile.data.PhoneCommandGate.Result.Ask -> {
                    askBeforePhoneMessage(body, r)
                    return
                }
                is com.hermes.mobile.data.PhoneCommandGate.Result.Dropped -> {
                    closePhoneConfirms("Vazgeç")
                    _state.update { it.copy(items = it.items + ChatItem.User(nextKey("u"), body) + ChatItem.Notice(nextKey("n"), r.message)) }
                    return
                }
            }
        }

        val gw = client
        val online = gw != null && _state.value.connection is ConnectionState.Open

        // K12b: çıplak czip okuma referansı (paket/görev) sohbete İÇERİK
        // dökmez — K6 sözleşmesi: okuma masaüstünde, görünmez tek seferlik
        // oturumda yapılır; sohbete yalnız referans + kısa özet notu düşer.
        // Çevrimdışıysa normal kuyruk akışına düşer (mesaj kaybolmasın).
        if (ready.isEmpty() && online && isCzipReadRef(body)) {
            sendCzipRead(gw!!, body)
            return
        }

        val label = buildString {
            ready.forEach { appendLine("[${it.label}]") }
            append(body)
        }.trim()
        // The bubble shows photos as photos; `label` (sent to the gateway / queued) is unchanged.
        val bubble = userBubbleText(ready, body)

        // ── Tur-21: yerel asistan (yerel düğüm) — model kilidi ─────────────────
        // Kullanıcı Ayarlar'da "Yerel düğüm"ü seçtiği sürece her tur yerel
        // uçtan geçer. Hata olursa AÇIK gösterilir ve YEREL'de kalınır —
        // sessiz Gemini'ye geçiş YOK (kullanıcı onaylı geçiş, D-04/d-06
        // disiplini: hata yutulmaz, kullanıcı formatlı mesaj üretilir).
        if (!fromLocalBusy &&
            liveProvider == LiveModelLogic.Provider.YEREL &&
            _state.value.sessionId == null && _state.value.storedSessionId == null) {
            sendLocalAssistant(label)
            return
        }

        val sendGeneration = sessionGeneration
        // Bağlantı yoksa mesajı kaybetme: ekranda göster, kuyruğa al, bağlanınca
        // gönder. Yeniden bağlanma zaten kendiliğinden deneniyor.
        if (!online) {
            val targetSid = _state.value.storedSessionId ?: _state.value.sessionId
            val saved = saveOutgoing(java.util.UUID.randomUUID().toString(), body, targetSid, ready)
            if (saved == null && ready.isNotEmpty()) {
                // Dosyalar saklanamadı: mesajı dosyasız göndermek yerine olduğu gibi yazma alanında bırak.
                shareText(body)
                _state.update { it.copy(notice = tr(
                    "Bağlantı yok ve ekler saklanamadı; mesaj yazma alanında duruyor.",
                    "Offline and the attachments could not be saved; your message is still in the composer.")) }
                gw?.connect()
                return
            }
            val queuedNow = if (saved != null) {
                shownOutbox[saved.id] = sendGeneration
                queueInMemory(saved, sendGeneration)
                outboxCount()
            } else appendOutboxMemory(
                com.hermes.mobile.data.OutboxEntry(
                    text = body,
                    targetSessionId = targetSid,
                    requireFreshSession = targetSid == null,
                    generation = sendGeneration,
                ),
            )
            syncVisibleOutbox()
            _state.update {
                // Not tek: her mesajda yenisini eklemek yerine sayacı güncelle.
                it.copy(
                    items = it.items.filterNot { item -> item.key == QUEUE_NOTICE_KEY } +
                        ChatItem.User(nextKey("u"), bubble) +
                        ChatItem.Notice(
                            QUEUE_NOTICE_KEY,
                            tr(
                                "Bağlantı yok — bağlanınca gönderilecek ($queuedNow bekliyor)",
                                "Offline — will send on reconnect ($queuedNow queued)",
                            ),
                        ),
                    attachments = emptyList(),
                )
            }
            gw?.connect()
            return
        }

        _state.update {
            it.copy(
                items = it.items + ChatItem.User(nextKey("u"), bubble),
                sending = true,
                agentBusy = true,
                attachments = emptyList(),
            )
        }

        val sendTarget = _state.value.storedSessionId ?: _state.value.sessionId
        val sendId = java.util.UUID.randomUUID().toString()
        inFlightOutbox += sendId
        viewModelScope.launch {
            val saved = withContext(Dispatchers.IO) { saveOutgoing(sendId, body, sendTarget, ready) }
            shownOutbox[sendId] = sendGeneration
            val outgoing = saved?.attachments?.map { it.toPending() } ?: ready
            try {
                // `newSession()` sürüyorsa önce bitmesini bekle; çift session.create yarışını önle.
                newSessionJob?.join()
                val sid = when {
                    sessionGeneration == sendGeneration -> ensureConversation(gw)
                    // Kullanıcı bu arada başka sohbete geçti: mesaj yazıldığı sohbete gider.
                    sendTarget != null -> gw.resumeSession(sendTarget, profile?.let { sessionAgent(it.id, sendTarget) })
                    else -> error("Gönderirken oturum değişti")
                }
                if (saved != null) {
                    persistentOutbox.update(sendId) { it.copy(targetSessionId = gw.storedSessionId(sid), requireFreshSession = false) }
                }
                if (outgoing.isNotEmpty() && sessionGeneration == sendGeneration) suggestTitleFromAttachments(gw, sid, body, outgoing)
                deliverMessage(gw, sid, body, outgoing, sendId, savedId = saved?.id)
                inFlightOutbox -= sendId
            } catch (e: kotlinx.coroutines.CancellationException) {
                inFlightOutbox -= sendId
                throw e
            } catch (e: Exception) {
                if (jarvisLoop.state.value.phase == JarvisLoopLogic.Phase.WaitReply) {
                    jarvisLoop.onAgentReply(tr("Mesaj gönderilemedi; bağlantıyı denetle", "Message failed; check the connection"))
                }
                DiagLog.w("chat", "mesaj gönderilemedi: ${e.message}")
                val explanation = if (saved != null) noteSendFailure(gw, sendId, sendGeneration, e) else {
                    inFlightOutbox -= sendId
                    e.message ?: tr("Gönderilemedi", "Not sent")
                }
                if (sessionGeneration == sendGeneration) {
                    _state.update {
                        it.copy(
                            items = it.items.filterNot { item -> item.key == QUEUE_NOTICE_KEY } + ChatItem.Notice(
                                if (saved != null) QUEUE_NOTICE_KEY else nextKey("n"),
                                explanation,
                                isError = saved == null || e is com.hermes.mobile.data.GatewayRefusal,
                            ),
                            agentBusy = false,
                            attachments = if (saved == null) it.attachments + ready else it.attachments,
                        )
                    }
                } else {
                    _state.update { it.copy(notice = tr("Önceki sohbetteki mesaj gönderilemedi. ", "The message in the previous chat was not sent. ") + explanation) }
                }
            }
            if (sessionGeneration == sendGeneration) _state.update { it.copy(sending = false) }
        }
    }

    /** Başlığı olmayan sohbete gönderilen dosyadan başlık önerir. */
    private fun suggestTitleFromAttachments(gw: GatewayWsClient, sid: String, body: String, ready: List<PendingAttachment>) {
        if (!com.hermes.mobile.ui.SmartSessionTitle.isGeneric(_state.value.topic)) return
        val autoTitle = com.hermes.mobile.ui.SmartSessionTitle.suggestTitleForIncomingShare(
            items = ready.map { att ->
                com.hermes.mobile.data.StagedIncomingItem(
                    stagedPath = att.localPath.orEmpty(),
                    displayName = att.label,
                    mimeType = att.mime,
                    sizeBytes = att.sizeBytes,
                    isVisionImage = att.kind == AttachmentKind.Image,
                    contextHint = att.contextHint,
                )
            },
            sharedText = body.takeIf { it.isNotBlank() },
        )
        if (com.hermes.mobile.ui.SmartSessionTitle.isGeneric(autoTitle)) return
        _state.update { st ->
            if (com.hermes.mobile.ui.SmartSessionTitle.isGeneric(st.topic)) st.copy(topic = autoTitle) else st
        }
        onAutoTitleSession?.invoke(gw.storedSessionId(sid), autoTitle)
    }

    /**
     * K12b: çıplak czip okuma referansını çalıştırır — paket/görev İÇERİĞİ
     * bu sohbete mesaj olarak DÜŞMEZ. Okuma, [improvePrompt] ile aynı
     * kalıpta görünmez tek seferlik oturumda yapılır (iki yönlü yalıtım:
     * `invisibleSessions` + aktif-oturum filtresi); sohbete yalnız
     * referans + kısa özet notu yazılır. Okuma sürerken kullanıcı başka
     * sohbete geçtiyse not O sohbete düşmez.
     */
    private fun sendCzipRead(gw: GatewayWsClient, ref: String) {
        val sidAtStart = _state.value.sessionId
        _state.update {
            it.copy(
                items = it.items + ChatItem.User(nextKey("u"), ref),
                agentBusy = true,
            )
        }
        viewModelScope.launch {
            val sonuc = runCatching { runCzipRead(gw, ref) }
            _state.update { st ->
                if (st.sessionId != sidAtStart) st // ara sohbete içerik sızmasın
                else st.copy(
                    agentBusy = false,
                    items = st.items + sonuc.fold(
                        onSuccess = { cevap ->
                            val ozet = com.hermes.mobile.data.czipReadOzet(cevap)
                            ChatItem.Notice(
                                nextKey("n"),
                                if (ozet.isBlank()) tr(
                                    "czip okundu — içerik sohbete dökülmedi (masaüstünde okundu)",
                                    "czip read done — content not dumped into the chat (read on desktop)",
                                ) else tr(
                                    "czip okundu — içerik sohbete dökülmedi (masaüstünde okundu):\n",
                                    "czip read done — content not dumped into the chat (read on desktop):\n",
                                ) + ozet,
                            )
                        },
                        onFailure = { e ->
                            ChatItem.Notice(
                                nextKey("n"),
                                tr("czip okunamadı: ", "czip read failed: ") + (e.message ?: ""),
                                isError = true,
                            )
                        },
                    ),
                )
            }
        }
    }

    /** Görünmez oturumda czip okur; yanıtı döndürür (içerik sohbete girmez). */
    private suspend fun runCzipRead(gw: GatewayWsClient, ref: String, timeoutMs: Long = 180_000): String {
        val sid = gw.createSession(activeProfile)
        invisibleSessions += sid
        try {
            val birikim = StringBuilder()
            val tamam = CompletableDeferred<String>()
            val job = viewModelScope.launch {
                gw.events.collect { e ->
                    if (e.sessionId != sid) return@collect
                    when (e.type) {
                        "message.delta" -> birikim.append(e.text.orEmpty())
                        "message.complete" ->
                            tamam.complete(birikim.toString().ifBlank { e.text.orEmpty() })
                        "error" ->
                            tamam.completeExceptionally(
                                IllegalStateException(e.text ?: tr("AI hatası", "AI error")),
                            )
                    }
                }
            }
            try {
                gw.submitPrompt(sid, ref)
                return withTimeoutOrNull(timeoutMs) { tamam.await() }
                    ?: run {
                        runCatching { gw.interrupt(sid) }
                        throw IllegalStateException(tr("czip okuma zaman aşımı", "czip read timed out"))
                    }
            } finally {
                job.cancel()
            }
        } finally {
            invisibleSessions -= sid
        }
    }

    /**
     * Slash komutu çalıştırır — Telegram bot'undaki komutların aynısı.
     *
     * Kullanıcı ne yazdığını görsün diye komut sohbete kullanıcı mesajı gibi
     * düşer, çıktı da altına gelir. `/new` ve `/clear` yerel akışı da temizler,
     * yoksa ekranda eski oturumun mesajları kalırdı.
     */
    fun runSlash(command: String) {
        if (com.hermes.mobile.data.ArtemisLogic.parseCommand(command) != null) {
            send(command)
            return
        }
        val gw = client ?: return
        // UI-2: slash komutu uzun sürebilir; bittiğinde gerçek meşgul durumunu
        // ezmesin (koşulsuz false yerine işaretleme öncesi değeri koru).
        val wasBusy = _state.value.agentBusy
        _state.update {
            it.copy(items = it.items + ChatItem.User(nextKey("u"), command), agentBusy = true)
        }
        viewModelScope.launch {
            runCatching {
                val sid = ensureConversation(gw)
                gw.slashExec(sid, command)
            }
                .onSuccess { output ->
                    val base = command.removePrefix("/").substringBefore(' ').lowercase()
                    if (base == "new" || base == "clear") {
                        streamingKey = null
                        thinkingKey = null
                        _state.update {
                            // P6: sıfırlamada mod/etkileşim bayraklarını koru —
                            // tam ChatState sıfırlaması onları kaybediyordu.
                            ChatState(
                                connection = it.connection,
                                currentModel = it.currentModel,
                                assistantMode = it.assistantMode,
                                handsFree = it.handsFree,
                                voiceMode = it.voiceMode,
                                items = listOf(
                                    ChatItem.Notice(nextKey("n"), output.ifBlank { "Yeni oturum" })
                                ),
                            )
                        }
                    } else {
                        _state.update {
                            it.copy(
                                items = it.items + ChatItem.Assistant(
                                    nextKey("a"),
                                    output.ifBlank { "(çıktı yok)" },
                                ),
                                agentBusy = wasBusy,
                            )
                        }
                    }
                }
                .onFailure { e ->
                    _state.update {
                        it.copy(
                            items = it.items + ChatItem.Notice(
                                nextKey("n"),
                                e.message ?: "Komut çalıştırılamadı",
                                isError = true,
                            ),
                            agentBusy = wasBusy,
                        )
                    }
                }
        }
    }

    /**
     * Bir promptu AI ile iyileştirir — **aktif sohbete düşmeyen** görünmez
     * tek kullanımlık oturumda.
     *
     * Akış: `session.create` (kendi sid'miz) → tek `prompt.submit` →
     * `message.complete` bekle (30 sn) → kimliği görünmez listeden çıkar.
     *
     * Aktif sohbetin akışından iki yönde yalıtılır:
     *  · `invisibleSessions` — o oturumun olayları `handleEvent`'e giremez;
     *  · `_state.sessionId`/`onSessionChanged` hiçe dokunmaz, UI listesi
     *    (canlı oturumlar) açılan oturumu aktif saymaz.
     *
     * Hata/zaman aşımında exception fırlatır; çağıran sheet "AI şu anda
     * kullanılamıyor" gösterir — akış kilitlenmez, metin olduğu gibi
     * kaydedilebilir.
     */
    suspend fun improvePrompt(metin: String): String {
        val gw = client ?: throw IllegalStateException(tr("Bağlantı yok", "No connection"))
        val istek = tr(
            "Şu komutu net, eksiksiz ve tekrar kullanılabilir hale getir. " +
                "Sadece düzeltilmiş metni dön, açıklama yazma:",
            "Rewrite the following prompt to be clear, complete and reusable. " +
                "Return only the corrected text, no explanation:",
        ) + "\n\n" + metin

        val sid = gw.createSession(activeProfile)
        invisibleSessions += sid

        val birikim = StringBuilder()
        val tamam = CompletableDeferred<String>()
        val job = viewModelScope.launch {
            gw.events.collect { e ->
                if (e.sessionId != sid) return@collect
                when (e.type) {
                    "message.delta" -> birikim.append(e.text.orEmpty())
                    "message.complete" ->
                        tamam.complete(birikim.toString().ifBlank { e.text.orEmpty() })
                    "error" ->
                        tamam.completeExceptionally(
                            IllegalStateException(e.text ?: tr("AI hatası", "AI error")),
                        )
                }
            }
        }
        try {
            gw.submitPrompt(sid, istek)
            val cevap = withTimeoutOrNull(30_000) { tamam.await() }
                ?: run {
                    // Üretimi sunucuda boşuna sürmesin; sonra hata metniyle dön.
                    runCatching { gw.interrupt(sid) }
                    throw IllegalStateException(tr("AI yanıt vermedi", "AI did not reply"))
                }
            return cevap.trim()
        } finally {
            job.cancel()
            invisibleSessions -= sid
        }
    }

    /**
     * Bekleyen onayı yanıtlar — Telegram'daki inline düğmelerin karşılığı.
     *
     * K18B-G3: sohbet kartı ve MERKEZİ onay kutusu aynı yolu kullanır.
     * `sessionId` verilirse (kutudan) O oturuma yanıt gider; verilmezse açık
     * oturum. Kayıt zaten kapandıysa ikinci komut GİTMEZ (çift dokunuş/çift kanal).
     */
    /**
     * Soru kartının cevabı → `clarify.respond`. Gönderim başarısızsa kart yeniden
     * cevaplanabilir hâle döner ve hata satırı eklenir; çift dokunuş ikinci kez göndermez.
     */
    fun answerClarify(key: String, answer: String) {
        if (phoneConfirms.containsKey(key)) { answerPhoneConfirm(key, answer); return }
        val gw = client ?: return
        val sid = _state.value.sessionId ?: return
        val card = _state.value.items.firstOrNull { it is ChatItem.Clarify && it.key == key } as? ChatItem.Clarify ?: return
        if (card.answered != null || card.sending || answer.isBlank()) return
        if (card.sessionId != null && isForeignSession(card.sessionId, sid, _state.value.storedSessionId)) {
            _state.update { it.copy(items = it.items + ChatItem.Notice(nextKey("n"),
                tr("Bu soru başka bir sohbete ait; yanıt gönderilmedi.", "This question belongs to another chat; not sent."), isError = true)) }
            return
        }
        fun mark(transform: (ChatItem.Clarify) -> ChatItem.Clarify) = _state.update { st ->
            st.copy(items = st.items.map { if (it is ChatItem.Clarify && it.key == key) transform(it) else it })
        }
        mark { it.copy(sending = true) }
        viewModelScope.launch {
            runCatching {
                gw.request("clarify.respond", com.hermes.mobile.data.clarifyRespondParams(sid, card.prompt, answer), timeoutMs = 30_000)
            }.onSuccess {
                mark { it.copy(answered = answer, sending = false) }
            }.onFailure { e ->
                if (e is kotlinx.coroutines.CancellationException) throw e
                mark { it.copy(sending = false) }
                _state.update { it.copy(items = it.items + ChatItem.Notice(nextKey("n"),
                    tr("Yanıt iletilemedi: ", "Answer not delivered: ") + (e.message ?: ""), isError = true)) }
            }
        }
    }

    fun answerApproval(key: String, approve: Boolean, reason: String = "", sessionId: String? = null) {
        val gw = client ?: return
        val entry = ApprovalCenter.entries.value.firstOrNull { it.id == key }
        // Kart başka bir sohbete aitse cevap O sohbete gider, ekranda açık olana değil.
        val sid = entry?.sessionId?.takeIf { it.isNotBlank() } ?: sessionId ?: _state.value.sessionId ?: return
        if (!ApprovalCenter.decide(key, approve, reason)) return
        Notifier.cancelApproval(getApplication(), key)

        _state.update { st ->
            st.copy(
                items = st.items.map {
                    if (it is ChatItem.Approval && it.key == key)
                        it.copy(answered = if (approve) "Onaylandı" else "Reddedildi")
                    else it
                }
            )
        }

        viewModelScope.launch {
            runCatching { gw.respondApproval(sid, entry?.promptId, approve, reason) }.onSuccess { outcome ->
                if (outcome == com.hermes.mobile.data.ApprovalOutcome.AlreadyClosed) {
                    ApprovalCenter.markSettledElsewhere(key)
                    _state.update {
                        it.copy(notice = tr("Bu onay zaten kapanmıştı; başka bir komut onaylanmadı.",
                            "This approval was already closed; no other command was approved."))
                    }
                }
            }.onFailure { e ->
                // K18B-G3 (güçlü öneri): gönderim BAŞARISIZ — kararı geri al,
                // kartı yeniden cevaplanabilir yap. Aksi hâlde kayıt kilitli
                // kalır, ikinci dokunuş sessizce yutulur ve karar ASLA
                // iletilmez. (Kayıt Pending'e döner → `decide` tekrar kabul
                // eder, kart answered'sız kalır.)
                ApprovalCenter.reopen(key)
                _state.update {
                    it.copy(
                        items = it.items.map { item ->
                            if (item is ChatItem.Approval && item.key == key)
                                item.copy(answered = null)
                            else item
                        } + ChatItem.Notice(
                            nextKey("n"),
                            e.message ?: "Yanıt iletilemedi",
                            isError = true,
                        ),
                    )
                }
            }
        }
    }

    /**
     * Modeli gerçekten çalışıyor mu diye dener.
     *
     * Gateway'in "✓ switched" yanıtı yalnız yapılandırmanın yazıldığını söylüyor;
     * modelin ayakta olup olmadığını söylemiyor. LM Studio kapalıyken ya da
     * sağlayıcı erişilemezken ilk gerçek mesajda çöküyor. Küçük bir istemle
     * önceden deniyoruz; başarısızsa eski modele dönüyoruz.
     */
    private fun verifyModel(provider: String, model: String, previous: String?) {
        val gw = client ?: return
        val sid = _state.value.sessionId ?: return
        viewModelScope.launch {
            _modelCheck.value = model
            val started = System.currentTimeMillis()
            val ok = runCatching {
                withTimeoutOrNull(45_000) { probeModel(gw, sid) } == true
            }.getOrDefault(false)
            _modelCheck.value = null

            if (ok) {
                onModelChosen?.invoke(provider, model)
                val secs = (System.currentTimeMillis() - started) / 1000.0
                _state.update {
                    it.copy(
                        items = it.items + ChatItem.Notice(
                            nextKey("n"),
                            "✓ $model hazır (${"%.1f".format(secs)} sn)",
                        ),
                    )
                }
                return@launch
            }

            onModelBroken?.invoke("$provider/$model")
            // Eski modele dön ki sohbet kullanılabilir kalsın.
            previous?.let { runCatching { gw.slashExec(sid, "/model $it") } }
            _state.update {
                it.copy(
                    currentModel = previous ?: it.currentModel,
                    items = it.items + ChatItem.Notice(
                        nextKey("n"),
                        "$model yanıt vermedi — listeden gizlendi" +
                            (previous?.let { p -> ", $p modeline dönüldü" } ?: ""),
                        isError = true,
                    ),
                )
            }
        }
    }

    /** Tek turluk minik istem; yanıt gelirse model ayakta demektir. */
    private suspend fun probeModel(gw: GatewayWsClient, sid: String): Boolean {
        var done = false
        val job = viewModelScope.launch {
            gw.events.collect { e ->
                if (ChatIsolation.foreignEvent(e.sessionId, sid)) return@collect
                when (e.type) {
                    "message.complete" -> { done = true }
                    "error" -> { done = false; throw kotlinx.coroutines.CancellationException() }
                }
            }
        }
        return try {
            gw.submitPrompt(sid, "Sadece: OK")
            var waited = 0
            while (!done && waited < 45_000) {
                kotlinx.coroutines.delay(250)
                waited += 250
            }
            done
        } catch (e: Exception) {
            false
        } finally {
            job.cancel()
        }
    }

    /** Süren üretimi keser. */
    fun stopGeneration() {
        if (stopArtemis()) {
            _state.update { it.copy(statusLine = tr("📱 Artemis durduruluyor…", "📱 Stopping Artemis…")) }
            return
        }
        val gw = client
        val sid = _state.value.sessionId
        if (gw == null || sid == null) {
            _state.update { it.copy(notice = tr("Durdurulamadı: sunucuya bağlı bir sohbet yok", "Could not stop: no connected conversation")) }
            return
        }
        voice.stopSpeaking()
        viewModelScope.launch {
            try {
                gw.interrupt(sid)
            } catch (e: kotlinx.coroutines.CancellationException) { throw e }
            catch (e: Exception) {
                if (client === gw && _state.value.sessionId == sid) _state.update {
                    it.copy(notice = tr("Durdurma isteği iletilemedi: ", "Could not send stop request: ") + (e.message ?: "?"))
                }
                return@launch
            }
            if (client !== gw || _state.value.sessionId != sid) return@launch
            streamingKey = null
            streamMeter.reset()
            _speed.value = null
            _state.update { st ->
                st.copy(
                    agentBusy = false,
                    items = st.items.map {
                        if (it is ChatItem.Assistant && it.streaming) it.copy(streaming = false)
                        else it
                    },
                )
            }
        }
    }

    /**
     * ⋯ → "Müdahale" (KALAN-2): ÇALIŞAN ajana açık sohbetten talimat iletir.
     *
     * Canlı sekmesindeki müdahale ile aynı sözleşme: `Ekle` (`session.steer`)
     * turu kesmez, ajan bir sonraki adımında görür; `Yönlendir`
     * (`session.redirect`) süren turu çevirir. Yönlendirmeyi desteklemeyen
     * ajanlarda sunucu `queued` dışında bir durum döner — o zaman sessizce
     * `steer`e düşülür (kullanıcının niyeti her hâlükârda mesajı ulaştırmak).
     *
     * Sonuç, sohbete tek satır not olarak yazılır: kullanıcı talimatının
     * gerçekten gittiğini görür (sessiz başarısızlık yok).
     */
    fun intervene(kind: InterventionKind, text: String) {
        val gw = client ?: return
        val sid = _state.value.sessionId ?: return
        val body = text.trim()
        if (body.isEmpty()) return

        viewModelScope.launch {
            val primary = runCatching {
                if (kind == InterventionKind.Redirect) gw.redirect(sid, body)
                else gw.steer(sid, body)
            }.getOrElse { "error" }

            val finalStatus =
                if (kind == InterventionKind.Redirect && primary != "queued") {
                    runCatching { gw.steer(sid, body) }.getOrElse { "error" }
                } else {
                    primary
                }

            _state.update { st ->
                st.copy(
                    items = st.items +
                        ChatItem.Notice(nextKey("n"), interventionNotice(kind, finalStatus)),
                    steerQueued = steerQueuedAfter(finalStatus),
                )
            }
        }
    }

    /**
     * K24 — "Çatalla": süren oturumu o ana kadarki bağlamıyla YENİ bir saklı
     * oturuma dallandırır (gateway `session.branch`). Orijinal oturum
     * etkilenmez — sunucuda canlılığını ve süren turunu korur; mobil yeni
     * çatala geçer ve tek satır bildirim yazar. Çatal, listede normal bir
     * oturum olarak görünür (kanonik DB satırı server tarafında açılır).
     */
    fun forkSession() {
        val gw = client ?: return
        val st = _state.value
        val live = st.sessionId
        val stored = st.storedSessionId ?: live?.let { gw.storedSessionId(it) }
        val baseId = stored ?: live
        if (baseId == null) {
            _state.update {
                it.copy(items = it.items + ChatItem.Notice(nextKey("n"), forkFailedNotice("oturum yok"), isError = true))
            }
            return
        }

        val suggestedTitle = st.topic.trim().takeIf { it.isNotBlank() }?.let { "$it · Alt Dal" } ?: "Alt Dal"
        createSubBranchFromSession(
            parentLiveId = live.orEmpty(),
            parentDbId = stored.orEmpty(),
            parentTitle = st.topic.ifBlank { "Ana Oturum" },
            branchTitle = suggestedTitle,
            initialCommand = "",
            openInChat = true,
        ) { _, notice ->
            if (notice.startsWith("Hata:")) {
                _state.update {
                    it.copy(
                        items = it.items + ChatItem.Notice(
                            nextKey("n"),
                            forkFailedNotice(notice.removePrefix("Hata:").trim()),
                            isError = true,
                        ),
                    )
                }
            }
        }
    }

    private val userBranchStore by lazy { com.hermes.mobile.data.SessionBranchStore(getApplication()) }

    /** Oturumun proje atamasını Mac Gateway `state.db` ile arka planda eşitler (`p_*` projeleri). */
    fun syncProjectMembershipToGateway(sessionId: String, projectId: String?) {
        val gw = client ?: return
        if (sessionId.isBlank()) return
        viewModelScope.launch {
            runCatching { gw.syncSessionProjectMembership(sessionId, projectId) }
        }
    }

    /** Ana komuta ekranından seçilen herhangi bir oturumun aktif turunu durdurur. */
    fun interruptSessionById(sessionId: String, onDone: (String) -> Unit = {}) {
        val clean = sessionId.trim()
        if (clean.isEmpty()) return
        if (_state.value.sessionId == clean || _state.value.storedSessionId == clean) {
            stopGeneration()
            onDone(tr("⏹ Oturum durduruldu", "⏹ Session stopped"))
            return
        }
        val gw = client ?: return
        viewModelScope.launch {
            runCatching { gw.interrupt(clean) }
                .onSuccess { onDone(tr("⏹ Oturum durduruldu", "⏹ Session stopped")) }
                .onFailure { e -> onDone(tr("Durdurulamadı: ", "Could not stop: ") + (e.message ?: "").take(80)) }
        }
    }

    /**
     * Ana komuta ekranından (`⚡ Canlı`, `🗂 Projeler`, `📋 Konular`) bir oturuma doğrudan
     * emir/talimat gönderir veya süren turu yönlendirir (`steer` / `redirect` / `continueStoredSession`).
     *
     * [openInChat] `false` ise kullanıcı panodan ayrılmadan arka planda çalışmaya başlar;
     * `true` ise ilgili oturum ekranda açılıp mesaj canlı akışla gönderilir.
     */
    fun dispatchQuickCommandToSession(
        liveId: String,
        dbId: String,
        title: String,
        commandText: String,
        isCurrentlyRunning: Boolean,
        interventionKind: InterventionKind = InterventionKind.Add,
        openInChat: Boolean = false,
        onCompleted: (String) -> Unit = {},
    ) {
        val cleanCmd = commandText.trim()
        if (cleanCmd.isEmpty()) return
        val gw = client ?: run {
            onCompleted(tr("Sunucu bağlantısı yok — emir gönderilemedi", "Not connected — command not sent"))
            return
        }
        val targetLive = liveId.ifBlank { dbId }
        val targetDb = dbId.ifBlank { liveId }
        if (targetLive.isBlank() && targetDb.isBlank()) return

        if (openInChat && !isCurrentlyRunning) {
            viewModelScope.launch {
                continueSession(
                    liveId = targetLive,
                    dbId = targetDb,
                    title = title,
                )
                sessionLoadJob?.join()
                send(cleanCmd)
                onCompleted(tr("Emir gönderildi: $title", "Command sent: $title"))
            }
            return
        }

        // Yedek yol aynı mesajı ikinci kez denerse sunucu bu kimlikle ayırt eder.
        val submissionId = java.util.UUID.randomUUID().toString()
        viewModelScope.launch {
            val outcome = runCatching {
                if (isCurrentlyRunning && targetLive.isNotBlank()) {
                    when (interventionKind) {
                        InterventionKind.Add -> gw.steer(targetLive, cleanCmd)
                        InterventionKind.Redirect -> runCatching { gw.redirect(targetLive, cleanCmd) }
                            .getOrElse { gw.steer(targetLive, cleanCmd) }
                    }
                } else {
                    val agentProf = profile?.let { sessionAgent(it.id, targetDb) }
                    gw.continueStoredSession(targetDb, cleanCmd, agentProf, submissionId)
                    "started"
                }
            }
            outcome.onSuccess { status ->
                if (openInChat) {
                    continueSession(liveId = targetLive, dbId = targetDb, title = title)
                }
                val msg = when {
                    status == "started" -> tr("⚡ Emir başlatıldı: $title", "⚡ Command started: $title")
                    status.startsWith("queued") -> tr("⚡ Emir çalışan tura eklendi: $title", "⚡ Steered running turn: $title")
                    else -> tr("⚡ İletildi ($status): $title", "⚡ Dispatched ($status): $title")
                }
                onCompleted(msg)
            }.onFailure { e ->
                // `session.steer` oturum az önce bittiyse reddedilebilir -> otomatik continueStoredSession yedeği
                val fallback = runCatching {
                    val agentProf = profile?.let { sessionAgent(it.id, targetDb) }
                    gw.continueStoredSession(targetDb, cleanCmd, agentProf, submissionId)
                }
                if (fallback.isSuccess) {
                    if (openInChat) continueSession(liveId = targetLive, dbId = targetDb, title = title)
                    onCompleted(tr("⚡ Emir başlatıldı: $title", "⚡ Command started: $title"))
                } else {
                    onCompleted(
                        tr("Emir gönderilemedi: ", "Command failed: ") +
                            (e.message ?: "bilinmeyen hata").take(120),
                    )
                }
            }
        }
    }

    /**
     * Aktif veya geçmiş bir işten **Alt Dal (`🌿 Alt Dal`)** açar:
     * 1. Oturum uygunsa kanonik `session.mutate(operation="branch")` ile sunucudaki tam geçmişi çatallar.
     * 2. Ana oturum o an harıl harıl çalışıyorsa (`session_busy`), ana işi KESMEDEN son mesajların
     *    özet bağlamını taşıyan paralel bir çocuk oturum (`createSessionWithProfile`) oluşturur.
     * 3. Ebeveyn -> Alt Dal bağını [com.hermes.mobile.data.SessionBranchStore] içine yazar ve
     *    varsa ilk talimatı ([initialCommand]) hemen ateşler.
     */
    fun createSubBranchFromSession(
        parentLiveId: String,
        parentDbId: String,
        parentTitle: String,
        branchTitle: String,
        initialCommand: String = "",
        workspaceCwd: String? = null,
        projectIdForRecord: String? = null,
        openInChat: Boolean = true,
        onBranchCreated: (newSessionId: String, notice: String) -> Unit = { _, _ -> },
    ) {
        val gw = client ?: run {
            onBranchCreated("", "Hata: Sunucu bağlantısı açık değil")
            return
        }
        val cleanParentDb = parentDbId.ifBlank { parentLiveId }.trim()
        val cleanParentLive = parentLiveId.ifBlank { parentDbId }.trim()
        if (cleanParentDb.isEmpty() && cleanParentLive.isEmpty()) {
            onBranchCreated("", "Hata: Kaynak oturum kimliği bulunamadı")
            return
        }
        val cleanBranchTitle = branchTitle.trim().ifBlank {
            "${parentTitle.trim().ifBlank { "İş" }} · Alt Dal"
        }.take(80)
        val cleanCmd = initialCommand.trim()

        viewModelScope.launch {
            val idem = java.util.UUID.randomUUID().toString()
            var busyFallbackUsed = false
            var branchErr: String? = null

            val forked = runCatching {
                gw.branchSessionCanonical(
                    sessionId = cleanParentDb.ifBlank { cleanParentLive },
                    title = cleanBranchTitle,
                    idempotencyKey = idem,
                )
            }.onFailure { e ->
                branchErr = e.message
            }.getOrNull()

            var childRuntimeId = forked?.sessionId.orEmpty()
            var childStoredId = forked?.storedSessionId?.ifBlank { childRuntimeId }.orEmpty()
            var parallelContextPrefix = ""

            if (childRuntimeId.isBlank()) {
                // Çalışan oturumda (`session_busy`) veya eski oturumda ana işi durdurmadan paralel alt dal kur!
                busyFallbackUsed = true
                val contextSnippet = runCatching {
                    val msgs = runCatching {
                        if (cleanParentLive.isNotBlank()) gw.sessionHistory(cleanParentLive) else emptyList()
                    }.getOrNull().orEmpty().ifEmpty {
                        profile?.let { p -> HermesClient(p).sessionMessages(cleanParentDb) }.orEmpty()
                    }
                    msgs.filter { it.role == "user" || it.role == "assistant" }
                        .takeLast(6)
                        .joinToString("\n") { m ->
                            val who = if (m.role == "user") "Kullanıcı" else "Asistan"
                            "- $who: ${m.content?.trim().orEmpty().replace(Regex("\\s+"), " ").take(260)}"
                        }
                }.getOrDefault("")

                val created = runCatching {
                    if (!workspaceCwd.isNullOrBlank()) pendingProjectCwd = workspaceCwd
                    val rt = createSessionWithProfile(gw)
                    applyPreferredModel(gw, rt)
                    rt
                }.getOrElse { e ->
                    onBranchCreated("", "Hata: ${(e.message ?: branchErr ?: "alt dal açılamadı").take(120)}")
                    return@launch
                }
                childRuntimeId = created
                childStoredId = gw.storedSessionId(created).ifBlank { created }
                parallelContextPrefix = buildString {
                    append("[🌿 ALT DAL — Ana İş: \"${parentTitle.trim()}\" (#${cleanParentDb.take(8)})]")
                    if (contextSnippet.isNotBlank()) {
                        append("\nAna işteki son bağlam özeti:\n")
                        append(contextSnippet)
                    }
                    append("\nAlt dal başlığı: \"$cleanBranchTitle\". Ana işi bozmadan yalnız bu alt dal görevine odaklan.")
                }
            }

            // Sunucudaki başlığı da anlamlı kıl (ham ID görünmesin)
            profile?.takeIf { it.token.isNotBlank() }?.let { p ->
                runCatching { HermesClient(p).renameSession(childStoredId, cleanBranchTitle) }
            }

            // Kullanıcı alt dal ağacına kaydet
            userBranchStore.rememberBranch(
                com.hermes.mobile.data.SessionBranchRecord(
                    childSessionId = childStoredId,
                    parentSessionId = cleanParentDb.ifBlank { cleanParentLive },
                    parentTitle = parentTitle.trim(),
                    branchTitle = cleanBranchTitle,
                    projectId = projectIdForRecord,
                ),
            )
            if (!projectIdForRecord.isNullOrBlank()) {
                runCatching { gw.syncSessionProjectMembership(childStoredId, projectIdForRecord) }
            }

            val promptToSubmit = when {
                cleanCmd.isNotBlank() && parallelContextPrefix.isNotBlank() -> "$parallelContextPrefix\n\nGörev / Emir:\n$cleanCmd"
                cleanCmd.isNotBlank() -> cleanCmd
                else -> ""
            }

            val modeNote = if (busyFallbackUsed) {
                tr("🌿 Paralel alt dal açıldı: $cleanBranchTitle", "🌿 Parallel branch opened: $cleanBranchTitle")
            } else {
                forkNotice(cleanBranchTitle)
            }

            if (openInChat) {
                continueSession(
                    liveId = childRuntimeId,
                    dbId = childStoredId,
                    title = cleanBranchTitle,
                    banner = modeNote,
                )
                if (promptToSubmit.isNotBlank()) {
                    sessionLoadJob?.join()
                    send(promptToSubmit)
                }
            } else if (promptToSubmit.isNotBlank()) {
                val submissionId = java.util.UUID.randomUUID().toString()
                runCatching { gw.submitPrompt(childRuntimeId, promptToSubmit, submissionId); Unit }
                    .recoverCatching { gw.continueStoredSession(childStoredId, promptToSubmit, submissionId = submissionId); Unit }
            }

            onBranchCreated(childStoredId, modeNote)
        }
    }

    /**
     * V5-1B — ek seçici hatasını görünür kılar. Eskiden `runCatching` hatayı
     * yutuyordu: kullanıcı "foto/dosya bulunamadı" görüyor, nedenini görmüyordu.
     */
    fun reportAttachmentError(reason: String) {
        _state.update {
            it.copy(
                items = it.items + ChatItem.Notice(
                    nextKey("n"),
                    tr("Ek okunamadı: $reason", "Could not read attachment: $reason"),
                    isError = true,
                ),
            )
        }
    }

    /**
     * Telefon eylemini çalıştırır ve sonucu sohbete araç kartı olarak yazar.
     *
     * Sunucuya hiç gitmiyor — bu yüzden çevrimdışı da çalışıyor ve anında.
     */
    /** Soru ve cevabı aynı sohbette olmalı; başka sohbette yazılan "evet" mesaj göndermez. */
    private fun phoneScope(): String = "chat:" + (_state.value.storedSessionId ?: _state.value.sessionId ?: "yeni")

    /** Onay bekleyen telefon mesajları: kart anahtarı → (kullanıcının cümlesi, komut). */
    private val phoneConfirms = java.util.concurrent.ConcurrentHashMap<String, Pair<String, PhoneIntent.Action>>()

    private fun askBeforePhoneMessage(userText: String, ask: com.hermes.mobile.data.PhoneCommandGate.Result.Ask) {
        closePhoneConfirms("Vazgeç")
        val key = nextKey("pc")
        phoneConfirms[key] = userText to ask.action
        _state.update {
            it.copy(items = it.items + ChatItem.User(nextKey("u"), userText) + ChatItem.Clarify(
                key = key,
                prompt = com.hermes.mobile.data.ClarifyPrompt(
                    promptId = key,
                    generation = com.hermes.mobile.data.GatewayPrompts.UNKNOWN_GENERATION,
                    question = ask.question,
                    choices = listOf("Gönder", "Hermes'e ilet", "Vazgeç"),
                    multiSelect = false,
                ),
            ))
        }
        if (jarvisLoop.state.value.phase == JarvisLoopLogic.Phase.WaitReply) {
            jarvisLoop.onAgentReply(ask.question + " " + tr("Göndermek için \"evet gönder\" de.", "Say \"yes\" to send."))
        }
    }

    private fun closePhoneConfirms(answer: String) {
        val keys = phoneConfirms.keys.toSet()
        if (keys.isEmpty()) return
        phoneConfirms.clear()
        _state.update { st ->
            st.copy(items = st.items.map { if (it is ChatItem.Clarify && it.key in keys && it.answered == null) it.copy(answered = answer) else it })
        }
    }

    /** Onay kartının düğmesi. Kart bu sohbete ait değilse (oturum değişti) kayıt da yoktur. */
    private fun answerPhoneConfirm(key: String, answer: String) {
        val (userText, action) = phoneConfirms.remove(key) ?: return
        com.hermes.mobile.data.PhoneCommandGate.clear(phoneScope())
        _state.update { st ->
            st.copy(items = st.items.map { if (it is ChatItem.Clarify && it.key == key) it.copy(answered = answer) else it })
        }
        when (answer) {
            "Gönder" -> runPhoneAction(null, action)
            "Hermes'e ilet" -> {
                _state.update { st -> st.copy(items = st.items.filterNot { it.key == key }.dropLastWhile { it is ChatItem.User && it.text == userText }) }
                send(userText, fromLocalBusy = false, skipPhone = true)
            }
            else -> _state.update { it.copy(items = it.items + ChatItem.Notice(nextKey("n"), tr("Mesaj gönderilmedi.", "Message not sent."))) }
        }
    }

    private fun runPhoneAction(userText: String?, intent: PhoneIntent.Action) {
        val result = phoneTools.execute(intent.tool, intent.toJson())
        _state.update {
            it.copy(
                items = it.items +
                    listOfNotNull(userText?.let { said -> ChatItem.User(nextKey("u"), said) }) +
                    ChatItem.Tool(nextKey("t"), intent.tool, ToolState.Done, result) +
                    // Okuma araçlarında cevabın **kendisi** istenen şey. Araç
                    // kartı içeriği katlayıp yalnız uzunluğunu gösteriyor
                    // ("88 krkt"), yani "neredeyim" sorusunun karşılığı
                    // görünmüyordu. Yazma araçlarında ("feneri aç") kart
                    // yeterli — eylem zaten göz önünde gerçekleşiyor.
                    listOfNotNull(
                        result
                            .takeIf { PhoneTools.isReadTool(intent.tool) && it.isNotBlank() }
                            ?.let { text -> ChatItem.Assistant(nextKey("a"), text) },
                    ),
            )
        }
    }

    // ── Ekler ─────────────────────────────────────────────────────────

    /**
     * V5-1B — görseli yerelde base64 olarak tutar; gönderim anında
     * `image.attach_bytes` ile gateway'e iliştirilir. Eski HTTP yükleme yolu
     * göreli `uploads/…` döndürüyordu ve `/image uploads/x.png` sunucuda
     * `image not found` (4016) veriyordu — canlı kanıtla doğrulandı.
     */
    fun attachImage(dataUrl: String, filename: String) {
        val parsed = splitDataUrl(dataUrl)
            ?: run { reportAttachmentError(filename); return }
        val (mime, b64) = parsed
        if (b64.isBlank()) { reportAttachmentError(filename); return }
        val item = PendingAttachment(
            label = filename,
            kind = AttachmentKind.Image,
            uploading = false,
            contentBase64 = b64,
            mime = mime,
        )
        _state.update { it.copy(attachments = it.attachments + item) }
    }

    fun attachFile(bytes: ByteArray, filename: String, mime: String = "application/octet-stream") {
        if (bytes.isEmpty()) { reportAttachmentError(filename); return }
        val item = PendingAttachment(
            label = filename,
            kind = AttachmentKind.File,
            uploading = false,
            contentBase64 = android.util.Base64.encodeToString(bytes, android.util.Base64.NO_WRAP),
            mime = mime,
        )
        _state.update { it.copy(attachments = it.attachments + item) }
    }

    private fun markAttachment(label: String, path: String?, error: String?) {
        _state.update { st ->
            st.copy(
                attachments = st.attachments.map {
                    if (it.label == label) it.copy(remotePath = path, uploading = false, error = error)
                    else it
                }
            )
        }
    }

    fun removeAttachment(idOrLabel: String) {
        val removed = _state.value.attachments.filter { it.id == idOrLabel || it.label == idOrLabel }
        _state.update {
            val targetId = removed.firstOrNull()?.id
            it.copy(
                attachments = if (targetId != null) it.attachments.filterNot { a -> a.id == targetId }
                else it.attachments.filterNot { a -> a.label == idOrLabel }
            )
        }
        removed.firstOrNull()?.localPath?.let { p -> runCatching { java.io.File(p).delete() } }
    }

    private suspend fun attachImageAttachmentToGateway(gw: GatewayWsClient, sid: String, att: PendingAttachment) {
        val b64 = att.contentBase64 ?: withContext(Dispatchers.IO) {
            val p = att.localPath ?: error("Görsel içeriği boş: ${att.label}")
            val f = java.io.File(p)
            require(f.isFile && f.length() > 0L) { "Görsel dosyası bulunamadı: ${att.label}" }
            android.util.Base64.encodeToString(f.readBytes(), android.util.Base64.NO_WRAP)
        }
        gw.attachImageBytes(sid, b64, att.label)
            ?: error(tr("Görsel eklenemedi: ", "Could not attach image: ") + att.label)
    }

    /**
     * Disk-tabanlı dosyaları önce `/api/files/upload-stream` + `file.attach(path=...)` ile sabit
     * bellekte (100 MB'a kadar, sıfır Base64 şişmesiyle) sunucuya iliştirir; uzak kapsayıcı vb.
     * nedeniyle doğrudan yol çözülmezse ≤16 MB dosyalar için otomatik `data_url` yedeğine düşer.
     */
    private fun deduplicateBatchFilename(rawName: String, usedLower: MutableSet<String>): String {
        val clean = rawName.ifBlank { "dosya.bin" }
        if (usedLower.add(clean.lowercase())) return clean
        val dot = clean.lastIndexOf('.')
        val stem = if (dot > 0) clean.substring(0, dot) else clean
        val ext = if (dot > 0) clean.substring(dot) else ""
        var n = 2
        while (true) {
            val candidate = "${stem}_$n$ext"
            if (usedLower.add(candidate.lowercase())) return candidate
            n++
        }
    }

    private suspend fun attachFileAttachmentToGateway(
        gw: GatewayWsClient,
        sid: String,
        att: PendingAttachment,
        uploadFolderSlug: String = "",
        overrideFilename: String = att.label,
    ): com.hermes.mobile.data.FileAttachRef {
        val effectiveName = overrideFilename.ifBlank { att.label }
        val targetDir = uploadFolderSlug.trim().takeIf { it.isNotBlank() }
            ?.let { ".hermes/mobile_uploads/$it" }
            ?: ".hermes/mobile_uploads"
        val diskPath = att.localPath
        if (!diskPath.isNullOrBlank()) {
            val file = java.io.File(diskPath)
            require(file.isFile && file.length() > 0L) {
                tr("Ek dosya okunamadı: ", "Attachment file unreadable: ") + effectiveName
            }
            val activeProf = profile
            if (activeProf != null) {
                val streamedRef = runCatching {
                    val uploaded = com.hermes.mobile.data.HermesClient(activeProf)
                        .uploadManagedFileDetailed(
                            file = file,
                            filename = effectiveName,
                            targetDir = targetDir,
                            preserveFilename = uploadFolderSlug.isNotBlank(),
                        )
                    gw.attachFileServerPath(sid, uploaded.absolutePath, effectiveName)
                        ?: gw.attachFileServerPath(sid, uploaded.displayPath, effectiveName)
                }.onFailure { e ->
                    DiagLog.w("Attach", "akışlı yükleme yedeğe düşüyor ($effectiveName): ${e.message}")
                }.getOrNull()
                if (streamedRef != null) return streamedRef
            }
            val inlineCap = 16L * 1024L * 1024L
            require(file.length() <= inlineCap) {
                tr(
                    "Büyük dosya akışlı yüklenemedi (${file.length() / (1024 * 1024)} MB): ",
                    "Large file stream upload failed: ",
                ) + effectiveName
            }
            val dataUrl = withContext(Dispatchers.IO) {
                val b64 = android.util.Base64.encodeToString(file.readBytes(), android.util.Base64.NO_WRAP)
                "data:${att.mime};base64,$b64"
            }
            return gw.attachFileDataUrl(sid, dataUrl, effectiveName)
                ?: error(tr("Dosya eklenemedi: ", "Could not attach file: ") + effectiveName)
        }

        val b64 = att.contentBase64 ?: error("Dosya içeriği boş: $effectiveName")
        return gw.attachFileDataUrl(sid, "data:${att.mime};base64,$b64", effectiveName)
            ?: error(tr("Dosya eklenemedi: ", "Could not attach file: ") + effectiveName)
    }

    private fun cleanupStagedAttachments(sent: List<PendingAttachment>) {
        val parents = HashSet<java.io.File>()
        sent.forEach { att ->
            att.localPath?.let { p ->
                val f = java.io.File(p)
                f.parentFile?.let { parents.add(it) }
                runCatching { f.delete() }
            }
        }
        parents.forEach { dir ->
            if (dir.parentFile?.name == "uyap_bridge_inbox" && dir.listFiles().isNullOrEmpty()) {
                runCatching { dir.delete() }
            }
        }
    }

    // ── Ses ───────────────────────────────────────────────────────────

    /** Tek seferlik dikte: konuş, metin kutusuna değil doğrudan gönderilir. */
    fun startDictation() {
        voice.startListening { text -> send(text) }
    }

    fun stopDictation() = voice.stopListening()

    /** Eller-serbest sesli sohbet: yanıt bitince kendiliğinden yeniden dinler. */
    fun toggleHandsFree() {
        val next = !_state.value.handsFree
        _state.update { it.copy(handsFree = next) }
        voice.setHandsFree(next) { text -> send(text) }
    }

    // ── Model ─────────────────────────────────────────────────────────

    private val _modelProviders = MutableStateFlow<List<ModelProvider>>(emptyList())
    val modelProviders: StateFlow<List<ModelProvider>> = _modelProviders.asStateFlow()

    private val _modelsLoading = MutableStateFlow(false)
    val modelsLoading: StateFlow<Boolean> = _modelsLoading.asStateFlow()

    private val _modelsError = MutableStateFlow<String?>(null)
    val modelsError: StateFlow<String?> = _modelsError.asStateFlow()
    private val _modelSelecting = MutableStateFlow(false)
    val modelSelecting: StateFlow<Boolean> = _modelSelecting.asStateFlow()
    private var modelsLoadJob: Job? = null
    private var modelSelectionJob: Job? = null
    private var modelsLoadGeneration = 0

    /** Refresh when opening the picker; retain cached rows when the refresh fails. */
    fun loadModels(force: Boolean = true) {
        val p = profile
        if (p == null) {
            _modelsError.value = tr("Model listesi için sunucuya bağlanın", "Connect to the server to load models")
            return
        }
        if (modelsLoadJob?.isActive == true || (!force && _modelProviders.value.isNotEmpty())) return
        val generation = ++modelsLoadGeneration
        _modelsLoading.value = true
        _modelsError.value = null
        modelsLoadJob = viewModelScope.launch {
            try {
                // Önce açık WS üzerinden hızlı `model.options` dene, olmazsa REST `/api/model/options`'a düş.
                val wsOptions = if (_state.value.connection is ConnectionState.Open) {
                    client?.modelOptionsRpc()?.takeIf { opt -> opt.providers.any { it.models.isNotEmpty() } }
                } else null
                val options = wsOptions ?: HermesClient(p).modelOptions()
                if (this@ChatViewModel.profile == p && generation == modelsLoadGeneration) {
                    _modelProviders.value = options.providers
                    _modelsError.value = options.notice
                    val fallbackModel = options.resolvedCurrentModel
                    val fallbackProvider = options.resolvedCurrentProvider
                    if (_state.value.currentModel.isNullOrBlank() && !fallbackModel.isNullOrBlank()) {
                        _state.update {
                            if (it.currentModel.isNullOrBlank()) {
                                it.copy(
                                    currentModel = fallbackModel,
                                    currentProvider = fallbackProvider ?: it.currentProvider,
                                )
                            } else it
                        }
                    } else if (_state.value.currentModel.isNullOrBlank()) {
                        // Sunucu `model.options` içinde aktif modeli dönmediyse `/api/model/info` ile tamamla
                        runCatching { HermesClient(p).modelInfo() }.getOrNull()?.let { info ->
                            if (!info.model.isNullOrBlank()) {
                                _state.update {
                                    if (it.currentModel.isNullOrBlank()) {
                                        it.copy(
                                            currentModel = info.model,
                                            currentProvider = info.provider ?: fallbackProvider ?: it.currentProvider,
                                        )
                                    } else it
                                }
                            }
                        }
                    }
                    if (options.providers.none { it.models.isNotEmpty() })
                        _modelsError.value = tr("Sunucu kullanılabilir model listesi göndermedi", "The server returned no models")
                }
            } catch (e: kotlinx.coroutines.CancellationException) { throw e }
            catch (e: Exception) {
                DiagLog.w("model", "modeller alınamadı: ${e.message}")
                if (generation == modelsLoadGeneration) _modelsError.value =
                    tr("Modeller alınamadı: ", "Could not load models: ") + (e.message ?: "?")
            } finally {
                if (generation == modelsLoadGeneration) _modelsLoading.value = false
            }
        }
    }

    /**
     * Modeli değiştirir.
     *
     * REST `/api/model/set` yalnız **config'i** yazıyor; çalışan oturum eski
     * modelde kalıyordu (kullanıcı "model değişmiyor, Agnes kalıyor" dedi).
     * Gateway'in `/model` slash komutu ise oturum kapsamlı ve anında etkili
     * (`_session_model_overrides`). Bu yüzden asıl geçiş slash ile yapılıyor;
     * [persist] verilirse `--global` eklenerek varsayılan da güncellenir.
     */
    /** Model doğrulama sonucu — UI'ın geri bildirim verebilmesi için. */
    private val _modelCheck = MutableStateFlow<String?>(null)
    val modelCheck: StateFlow<String?> = _modelCheck.asStateFlow()

    /**
     * Bot (profil) ataması: YENİ sohbet başlatırken `createSession(profile)`
     * argümanını belirler — Composer üstündeki çipten seçilen profil.
     *
     * - `selectedProfile == null` (varsayılan "Yönlendirici") → profil
     *   gönderilmez, sunucunun aktif yönlendirmesi (activeProfile) işler.
     * - Profil adı seçilirse → o profilin SOUL.md'si + beceri seti açılır.
     */
    private suspend fun createSessionWithProfile(gw: GatewayWsClient): String {
        val profileArg = newSessionProfileArg()
        return gw.createSession(profileArg).also { id ->
            profileArg?.let { agent -> profile?.let { agentBindings.remember(it.id, gw.storedSessionId(id), agent) } }
            _sessionProfile.value = profileArg
            onSessionChanged?.invoke(id)
            ensureCzipAuto(gw, id)
        }
    }

    /**
     * V5-4 CZIP AUTO tercihi — ayarlardan gelir ([AppSettings.czipAuto]),
     * varsayılan AÇIK (AGENTS.md: czip-auto her oturumda açık başlar).
     * Kapatılırsa uygulama sunucu czip ayarına dokunmaz.
     */
    var czipAutoEnabled: Boolean = true

    /** V5-4: ekrandaki czip-auto kanıt satırı bu oturum yaşamında en az bir kez yazıldı mı. */
    private var czipAutoBildirildi = false

    /**
     * V5-4 CZIP AUTO: yeni oturum açıldığında arka plan paketlemesinin
     * (czip auto) açık olduğunu doğrular; kapalıysa/tanınmıysa `oto aç` ile
     * açar ve sonucu ekranda tek satır bildirimle kanıtlar.
     *
     * Sunucu tarafı kalıcıdır (czip/ayar.json `oto=true` + czip-auto
     * `on_session_start` hook'u); bu güvence yalnız ayar sürüklenmişse
     * devreye girer. Gönderimi engellemez: ilk mesaj yola çıkarken arka
     * planda koşar ([GatewayWsClient.slashExec] bloklamaz, kendi coroutine'i).
     * Açık durumda bildirim yalnız ilk kez yazılır; sonraki oturumlarda
     * garanti sessizdir.
     */
    private fun ensureCzipAuto(gw: GatewayWsClient, sid: String) {
        if (!czipAutoEnabled) return
        viewModelScope.launch {
            val status = runCatching { gw.slashExec(sid, CzipAutoLogic.STATUS_COMMAND) }.getOrDefault("")
            var on = CzipAutoLogic.state(status) == CzipAutoState.ON
            for (command in CzipAutoLogic.ensureCommands(status)) {
                val output = runCatching { gw.slashExec(sid, command) }.getOrDefault("")
                on = CzipAutoLogic.state(output) == CzipAutoState.ON
            }
            if (on && czipAutoBildirildi) return@launch
            czipAutoBildirildi = true
            _state.update {
                it.copy(
                    items = it.items + ChatItem.Notice(
                        nextKey("n"),
                        tr(CzipAutoLogic.noticeTr(on), CzipAutoLogic.noticeEn(on)),
                    ),
                )
            }
        }
    }

    /** Bir model başarısız olduğunda çağrılır; ayarlara "bozuk" diye yazılır. */
    var onModelBroken: ((String) -> Unit)? = null

    /**
     * Bot (profil) ataması — Composer üstündeki yatay çiplerden seçilen
     * profil. `null` = varsayılan "Yönlendirici" (profil gönderilmez,
     * sunucunun aktif yönlendirmesi). YENİ sohbetlerde createSession
     * argümanı olur; mevcut oturumda çipler salt-okunur kalır.
     *
     * Kalıcılık: `onProfileChipSelected` (settings deposu) yazdırır.
     */
    private val _selectedProfile = MutableStateFlow<String?>(null)
    /**
     * Bot (profil) ataması — Composer üstündeki yatay çiplerden seçilen
     * profil. `null` = varsayılan "Yönlendirici" (profil gönderilmez,
     * sunucunun aktif yönlendirmesi). YENİ sohbetlerde createSession
     * argümanı olur; mevcut oturumda çipler salt-okunur kalır.
     *
     * Kalıcılık: [onProfileChipSelected] (settings deposu) yazdırır;
     * [selectedProfileValue] muter üzerinden değişir.
     */
    val selectedProfile: StateFlow<String?> = _selectedProfile.asStateFlow()
    var selectedProfileValue: String?
        get() = _selectedProfile.value
        set(value) {
            _selectedProfile.value = value
            onProfileChipSelected?.invoke(value)
        }

    /** Kalıcı yazım — ayarlar deposu (settings). */
    var onProfileChipSelected: ((String?) -> Unit)? = null

    /** Doğrulanmış model seçimini kalıcı yapmak için (ayarlar deposuna yazar). */
    var onModelChosen: ((provider: String, model: String) -> Unit)? = null

    /** Uygulama açılışında ayarlardan yüklenen son seçim — "sağlayıcı|model". */
    var preferredModel: String = ""
        set(value) {
            field = value
            if (_state.value.sessionId == null && value.contains("|"))
                _state.update { it.copy(currentModel = value.substringAfter("|"), currentProvider = value.substringBefore("|")) }
        }

    /** Yeni oturumların açılacağı Hermes profili; boşsa varsayılan. */
    var activeProfile: String = ""

    /**
     * Mevcut oturumun profili (session.create'de gönderilen; sunucudan
     * dönmiyorsa ayarlanan). `null` = oturum yok / profil bilinmiyor.
     * Composer üstündeki çipler bu değerle kilitlenir: mevcut oturumda
     * salt-okunur ve bu profil (bilinmiyorsa "—") gösterilir.
     */
    private val _sessionProfile = MutableStateFlow<String?>(null)
    val sessionProfile: StateFlow<String?> = _sessionProfile.asStateFlow()

    private val _terminal = MutableStateFlow<List<TerminalLine>>(emptyList())
    val terminal: StateFlow<List<TerminalLine>> = _terminal.asStateFlow()

    private val _terminalBusy = MutableStateFlow(false)
    val terminalBusy: StateFlow<Boolean> = _terminalBusy.asStateFlow()

    fun clearTerminal() { _terminal.value = emptyList() }

    /**
     * Terminal komutu çalıştırır.
     *
     * `/` ile başlıyorsa slash komutu; değilse ajana görev olarak gönderilir
     * (ajan kendi araçlarıyla, onay kapıları dahil çalıştırır).
     */
    fun runTerminal(input: String) {
        val cmd = input.trim()
        if (cmd.isEmpty()) return
        val gw = client ?: return

        _terminal.update { it + TerminalLine(cmd, isCommand = true) }
        _terminalBusy.value = true

        viewModelScope.launch {
            runCatching {
                val sid = _state.value.sessionId ?: createSessionWithProfile(gw).also { id ->
                    _state.update { it.copy(sessionId = id) }
                }
                if (cmd.startsWith("/")) {
                    gw.slashExec(sid, cmd)
                } else {
                    // Düz metin: ajana görev ver, yanıtını topla.
                    gw.submitPrompt(sid, cmd)
                    "(ajana iletildi — yanıt Sohbet sekmesinde)"
                }
            }
                .onSuccess { out ->
                    _terminal.update {
                        it + TerminalLine(out.ifBlank { "(çıktı yok)" })
                    }
                }
                .onFailure { e ->
                    _terminal.update {
                        it + TerminalLine(e.message ?: "komut başarısız", isError = true)
                    }
                }
            _terminalBusy.value = false
        }
    }


    fun selectModel(
        provider: String,
        model: String,
        persist: Boolean = false,
        think: String? = null,
        onResult: (Boolean) -> Unit = {},
    ) {
        if (_modelSelecting.value) { onResult(false); return }
        val gw = client
        if (gw == null) {
            _state.update { it.copy(notice = tr("Model değişmedi: önce sunucuya bağlanın", "Model unchanged: connect to the server first")) }
            onResult(false)
            return
        }
        _modelSelecting.value = true
        reasoningGeneration++
        _modelsError.value = null
        modelSelectionJob = viewModelScope.launch {
            var accepted = false
            try {
                require(provider.isNotBlank() && model.isNotBlank() &&
                    !provider.startsWith("-") && !model.startsWith("-") &&
                    provider.none { it.isWhitespace() || it == '\'' || it == '"' } &&
                    model.none { it.isWhitespace() || it == '\'' || it == '"' }) {
                    tr("Geçersiz sağlayıcı veya model kimliği", "Invalid provider or model id")
                }
                newSessionJob?.join()
                reasoningChoiceJob?.join()
                if (gw.connection.value !is ConnectionState.Open) {
                    gw.connect()
                }
                check(client === gw && gw.awaitOpen(10_000)) { tr("Gateway bağlı değil", "Gateway is disconnected") }
                val before = _state.value
                val sid = if (before.sessionId == null && before.storedSessionId == null) {
                    // Validate the pick on the real session, even before its first prompt.
                    createSessionWithProfile(gw).also { id ->
                        check(client === gw && _state.value.sessionId == before.sessionId &&
                            _state.value.storedSessionId == before.storedSessionId) { "Konuşma değişti; modeli yeniden seçin" }
                        _state.update { it.copy(sessionId = id, storedSessionId = gw.storedSessionId(id)) }
                        onSessionChanged?.invoke(gw.storedSessionId(id))
                    }
                } else ensureConversation(gw)
                val validThink = think?.takeIf { com.hermes.mobile.data.thinkSupported(model, it) }
                val switchRes = gw.switchSessionModel(
                    sessionId = sid,
                    provider = provider,
                    model = model,
                    reasoning = validThink,
                    persistGlobal = persist,
                )
                var globalSaved = false
                if (persist) {
                    globalSaved = runCatching {
                        profile?.let { HermesClient(it).setModel(switchRes.provider, switchRes.model) }
                        true
                    }.onFailure { e ->
                        DiagLog.w("model", "sunucu varsayılan modeli kaydedilemedi: ${e.message}")
                    }.getOrDefault(false)
                }
                check(client === gw && _state.value.sessionId == sid) { "Konuşma değişti; seçimi açık sohbette kontrol edin" }
                preferredModel = "${switchRes.provider}|${switchRes.model}"
                val prettyModel = com.hermes.mobile.ui.AgyModelDisplay.formatModelName(switchRes.model)
                    .ifBlank { switchRes.model }
                val message = if (switchRes.deferred)
                    tr("$prettyModel seçildi; bir sonraki mesajdan itibaren uygulanacak", "$prettyModel selected; applies from your next message")
                else tr("Model: $prettyModel", "Model: $prettyModel")
                _state.update { it.copy(
                    currentModel = switchRes.model,
                    currentProvider = switchRes.provider,
                    notice = message + if (persist && !globalSaved)
                        tr(". Sunucu varsayılanı kaydedilemedi; seçim yalnız bu oturumda", ". Server default was not saved; this session only") else "",
                ) }
                sessionChoices.put(_state.value.storedSessionId ?: sid,
                    com.hermes.mobile.data.SessionChoice(switchRes.provider, switchRes.model, validThink))
                if (validThink != null) {
                    _reasoningStatus.value = ReasoningStatus(validThink, _reasoningStatus.value.displayOn)
                }
                onModelChosen?.invoke(switchRes.provider, switchRes.model)
                DiagLog.i("model", "model seçildi: ${switchRes.provider}/${switchRes.model} (persist=$persist, think=$validThink)")
                accepted = true
            } catch (e: kotlinx.coroutines.CancellationException) { throw e }
            catch (e: Exception) {
                DiagLog.w("model", "model seçilemedi ($provider/$model): ${e.message}")
                if (client === gw) {
                    val error = com.hermes.mobile.ui.AgyModelDisplay.friendlySwitchError(
                        rawError = e.message,
                        provider = provider,
                        model = model,
                        en = tr("tr", "en") == "en",
                    )
                    _modelsError.value = error
                    _state.update { it.copy(notice = error) }
                }
            } finally {
                _modelSelecting.value = false
                onResult(accepted)
            }
        }
    }

    /**
     * V5-2: oturum bazlı model/düşünme hafızası — oturum açılırken kayıtlı
     * seçim geri gelir. Kayıt YOKSA hiçbir şey olmaz; sessiz varsayılan yok.
     * Düşünme kademesi `/reasoning`'den, model [selectModel] yolundan geçer.
     */
    private fun restoreSessionChoice(storedId: String) {
        val saved = sessionChoices.get(storedId) ?: return
        val think = saved.think
        val model = saved.model
        val provider = saved.provider
        if (!model.isNullOrBlank() && !provider.isNullOrBlank() &&
            (model != _state.value.currentModel || provider != _state.value.currentProvider ||
                (think != null && think != reasoningStatus.value.effort))) {
            selectModel(provider, model, persist = false, think = think)
        } else if (model.isNullOrBlank() && think != null && think != reasoningStatus.value.effort) setReasoningEffort(think)
    }

    fun clearNotice() = _state.update { it.copy(notice = null) }

    /**
     * Argümansız `/reasoning` çalıştırıp çıktıyı ayrıştırır — "Düşünce panosu".
     *
     * Sonuç ekrana düz metin değil yapı olarak düşer: [reasoningStatus] akışı
     * güncellenir, panel çiplerini buna göre seçili gösterir. `/reasoning`
     * argümanla da (`/reasoning high`) aynı yoldan geçer; argümanlı çağrıda
     * sunucu yeni çabayı onaylar, ayrıştırıcı satırı okuyamazsa `null` kalır
     * ve panel seçimi boşa düşürür (SAF: asla varsayılanı uydurmaz).
     */
    private val _reasoningStatus = MutableStateFlow(ReasoningStatus(null, null))
    val reasoningStatus: StateFlow<ReasoningStatus> = _reasoningStatus.asStateFlow()
    private var reasoningChoiceJob: Job? = null
    private var reasoningGeneration = 0

    fun refreshReasoning() {
        val gw = client ?: return
        val generation = reasoningGeneration
        viewModelScope.launch {
            runCatching {
                newSessionJob?.join()
                check(client === gw && gw.awaitOpen()) { "Gateway bağlı değil" }
                val sid = ensureConversation(gw)
                val out = gw.slashExec(sid, "/reasoning")
                if (client === gw && _state.value.sessionId == sid && generation == reasoningGeneration)
                    _reasoningStatus.value = parseReasoningOutput(out)
            }.onFailure { e ->
                // Bağlantı düşerse paneli boşaltma — son bilineni göster;
                // yalnız gerçek parse boşluğunda null döner.
                DiagLog.w("chat", "refreshReasoning failed: ${e.message}")
            }
        }
    }

    /**
     * Düşünce çabasını yer, panelin çipleri argümansız komutu çağıran
     * [refreshReasoning] ile okunur; buradan yalnız "yazma" yarı yolu.
     */
    fun setReasoningEffort(level: String, onResult: (Boolean) -> Unit = {}) {
        val gw = client
        if (gw == null) {
            _state.update { it.copy(notice = tr("Düşünme seviyesi değişmedi: sunucuya bağlanın", "Reasoning unchanged: connect to the server")) }
            onResult(false)
            return
        }
        if (_modelSelecting.value || reasoningChoiceJob?.isActive == true) {
            _state.update { it.copy(notice = tr("Önceki model/düşünme seçiminin sonucunu bekleyin", "Wait for the previous model/reasoning selection")) }
            onResult(false)
            return
        }
        val generation = ++reasoningGeneration
        reasoningChoiceJob = viewModelScope.launch {
            var accepted = false
            try {
                require(level in listOf("none", "minimal", "low", "medium", "high", "xhigh", "max", "ultra")) {
                    tr("Geçersiz düşünme seviyesi", "Invalid reasoning level")
                }
                newSessionJob?.join()
                check(client === gw && gw.awaitOpen()) { "Gateway bağlı değil" }
                val sid = ensureConversation(gw)
                check(gw.switchSessionReasoning(sid, level)) { "Düşünme seviyesi doğrulanamadı" }
                check(client === gw && _state.value.sessionId == sid && generation == reasoningGeneration) {
                    "Konuşma değişti; düşünme seviyesini açık sohbette kontrol edin"
                }
                _reasoningStatus.value = ReasoningStatus(level, _reasoningStatus.value.displayOn)
                val stored = _state.value.storedSessionId ?: sid
                val old = sessionChoices.get(stored) ?: com.hermes.mobile.data.SessionChoice()
                sessionChoices.put(stored, old.copy(think = level))
                _state.update { it.copy(notice = tr("Düşünme seviyesi $level; sonraki mesajda etkili", "Reasoning $level; applies from your next message")) }
                accepted = true
            } catch (e: kotlinx.coroutines.CancellationException) { throw e }
            catch (e: Exception) {
                if (client === gw && generation == reasoningGeneration) _state.update {
                    it.copy(notice = tr("Düşünme seviyesi değiştirilemedi: ", "Could not change reasoning: ") + (e.message ?: "?"))
                }
            } finally { onResult(accepted) }
        }
    }

    /**
     * Yeniden bağlandıktan sonra oturumu toparlar.
     *
     * Sıra önemli: önce oturumu gateway'e bağla (yoksa `prompt.submit` boşa
     * gider), sonra kaçırılan yanıtı çek, en son bekleyen mesajları gönder.
     */
    private suspend fun reattach(gw: GatewayWsClient) {
        val sid = _state.value.sessionId
        DiagLog.i("chat", "post-reconnect recovery · session=${sid ?: "none"} · queued=${outboxCount()}")
        // `sid?.let { }` yazmıyoruz: `recoverCatching`'in lambda parametresi de
        // `it` ve dıştakini gölgeliyor — oturum kimliği yerine istisna geçerdi.
        if (sid != null) {
            runCatching { gw.activateSession(sid) }
                .recoverCatching { gw.resumeSession(_state.value.storedSessionId ?: gw.storedSessionId(sid)) }
                .onSuccess { runtimeId ->
                    if (_state.value.sessionId == sid) {
                        _state.update { it.copy(sessionId = runtimeId, storedSessionId = gw.storedSessionId(runtimeId)) }
                        onSessionChanged?.invoke(gw.storedSessionId(runtimeId))
                    }
                }
                // Bu sessizce başarısız olursa `prompt.submit` boşa gidiyor ve
                // kullanıcı sonsuza kadar "Düşünüyor" görüyor — hiçbir yerde iz
                // kalmadığı için tam olarak bu, teşhis edilemeyen şikayetti.
                .onFailure { e ->
                    DiagLog.e("chat", "could not re-attach to session", e)
                    _state.update { it.copy(notice = tr("Oturuma yeniden bağlanılamadı: ", "Could not reconnect to session: ") + e.message) }
                }
        }
        syncPending()
        flushOutbox()
    }

    /** Bağlantı kopukken birikenleri sırayla gönderir — yalnız hedef oturumu eşleşenleri. */
    private suspend fun flushOutbox(manual: Boolean = false) {
        val gw = client ?: return
        // Sohbet yüklenirken gönderme: oturum bağı henüz kurulmadı. Yükleme bitince yeniden çağrılır.
        if (_state.value.historyLoading) return
        val queued = synchronized(outboxLock) {
            if (outbox.isEmpty()) return
            outbox.toList().also { outbox.clear() }
        }
        for (i in queued.indices) {
            val entry = queued[i]
            val st = _state.value
            if (!com.hermes.mobile.data.SessionSendGuard.canFlushOutboxEntry(
                    entry = entry,
                    currentGeneration = sessionGeneration,
                    currentSessionId = st.sessionId,
                    currentStoredSessionId = st.storedSessionId,
                )
            ) {
                DiagLog.w(
                    "chat",
                    "outbox oturum yalıtım engeli: eski/farklı oturuma mesaj sızması önlendi " +
                        "(entryGen=${entry.generation}, curGen=$sessionGeneration, fresh=${entry.requireFreshSession})",
                )
                continue
            }
            val id = entry.persistedId
            val item = id?.let { persistentOutbox.get(it) ?: return@let null }
            if (id != null && item == null) continue // bu arada silindi ya da gönderildi
            if (id != null && !inFlightOutbox.add(id)) continue
            fun putBack(from: Int) = synchronized(outboxLock) {
                val known = outbox.mapNotNullTo(HashSet()) { it.persistedId }
                outbox.addAll(0, queued.subList(from, queued.size).filter { it.persistedId == null || it.persistedId !in known })
            }
            try {
                val sid = if (entry.requireFreshSession) {
                    val profileArg = newSessionProfileArg()
                    val cwdArg = pendingProjectCwd?.trim()?.takeIf { it.isNotBlank() }
                    pendingProjectCwd = null
                    val binding = gw.createSessionBinding(profile = profileArg, cwd = cwdArg)
                    check(sessionGeneration == entry.generation) { "Oturum değişti" }
                    profileArg?.let { agent -> profile?.let { agentBindings.remember(it.id, binding.storedId, agent) } }
                    _sessionProfile.value = profileArg
                    _state.update { it.copy(sessionId = binding.runtimeId, storedSessionId = binding.storedId) }
                    onSessionChanged?.invoke(binding.storedId)
                    deliverSessionCreated(entry.generation, binding.storedId)
                    applyPreferredModel(gw, binding.runtimeId)
                    binding.runtimeId
                } else {
                    ensureConversation(gw)
                }
                check(sessionGeneration == entry.generation) { "Oturum değişti" }
                if (item != null && !manual && !item.autoSendable(gw.dedupesSubmissions)) {
                    // Daha önce denenmiş ve sunucu tekrarı ayırt edemiyor ya da reddetmiş: karar kullanıcının.
                    inFlightOutbox -= item.id
                    synchronized(outboxLock) { outbox += entry }
                    syncVisibleOutbox()
                    continue
                }
                if (item != null) {
                    persistentOutbox.update(item.id) { it.copy(targetSessionId = gw.storedSessionId(sid), requireFreshSession = false) }
                    val files = item.attachments.map { it.toPending() }
                    if (shownOutbox[item.id] != entry.generation) {
                        // Uygulama yeniden açıldı: gönderilen mesaj ekranda da görünsün.
                        val bubble = withContext(Dispatchers.IO) { userBubbleText(files, item.text) }
                        _state.update { it.copy(items = it.items + ChatItem.User(nextKey("u"), bubble)) }
                        shownOutbox[item.id] = entry.generation
                    }
                    deliverMessage(gw, sid, item.text, files, item.id, savedId = item.id, preparedPrompt = item.preparedPrompt)
                } else {
                    deliverMessage(gw, sid, entry.text, emptyList(), java.util.UUID.randomUUID().toString(), savedId = null)
                }
                id?.let { inFlightOutbox -= it }
                _state.update { s ->
                    s.copy(items = s.items.filterNot { it.key == QUEUE_NOTICE_KEY }, agentBusy = true)
                }
            } catch (e: kotlinx.coroutines.CancellationException) {
                id?.let { inFlightOutbox -= it }
                throw e
            } catch (e: Exception) {
                DiagLog.w("chat", "kuyruktaki mesaj gönderilemedi (${queued.size - i} bekliyor): ${e.message}")
                val refused = e is com.hermes.mobile.data.GatewayRefusal
                // Ret yalnız bu mesajı durdurur; bağlantı hatası hepsini bekletir.
                if (refused) synchronized(outboxLock) { outbox += entry } else putBack(i)
                val explanation = if (item != null) noteSendFailure(gw, item.id, entry.generation, e) else e.message.orEmpty()
                if (sessionGeneration == entry.generation) _state.update {
                    it.copy(items = it.items.filterNot { n -> n.key == QUEUE_NOTICE_KEY } +
                        ChatItem.Notice(QUEUE_NOTICE_KEY, explanation, isError = refused))
                }
                if (!refused) {
                    syncVisibleOutbox()
                    return
                }
            }
        }
        syncVisibleOutbox()
    }

    /**
     * Öne dönüldüğünde kaçırılan yanıtı sunucudan tamamlar.
     *
     * Arka planda soket dondurulup ölebiliyor; ajan yanıtı sunucuda üretiliyor
     * ama `message.complete` bize hiç ulaşmıyor ve ekranda "Düşünüyor" asılı
     * kalıyor. Ölçtük: sunucuda 2 mesajlık tamamlanmış oturum vardı, telefon
     * hâlâ bekliyordu. Burada geçmişi çekip son asistan mesajını yerine koyuyoruz.
     */
    /**
     * Reopens the socket when it gave up with an error, e.g. after a gateway restart answered 403/502.
     * A deliberately closed socket (profile switch, sign-out) stays closed; a live one is untouched.
     */
    fun reconnectIfFailed() {
        val gw = client ?: return
        if (gw.connection.value is ConnectionState.Error) gw.connect()
    }

    /**
     * Keeps a downscaled copy of each photo just sent, filed under this conversation and the
     * message text, so a reloaded history can show it again (the gateway keeps only the text).
     * Best effort: a failure here never affects the message that was sent.
     */
    private suspend fun archiveSentPhotos(gw: GatewayWsClient, sid: String, text: String, sent: List<PendingAttachment>) {
        val photos = sent.filter { it.kind == AttachmentKind.Image && (!it.contentBase64.isNullOrBlank() || !it.localPath.isNullOrBlank()) }
        if (photos.isEmpty()) return
        runCatching {
            withContext(Dispatchers.IO) {
                val jpegs = photos.mapNotNull { att ->
                    val b64 = att.contentBase64 ?: att.localPath?.let { p ->
                        val f = java.io.File(p)
                        if (f.isFile) android.util.Base64.encodeToString(f.readBytes(), android.util.Base64.NO_WRAP) else null
                    }
                    b64?.let(::downscaledJpeg)
                }
                val ids = listOfNotNull(sid, runCatching { gw.storedSessionId(sid) }.getOrNull())
                com.hermes.mobile.data.SentImageStore.save(getApplication<android.app.Application>().filesDir, ids, text, jpegs)
            }
        }.onFailure { if (it is kotlinx.coroutines.CancellationException) throw it; DiagLog.w("photo", "gönderilen görsel arşivlenemedi: ${it.javaClass.simpleName}") }
    }

    private fun downscaledJpeg(b64: String, maxSide: Int = 1280): ByteArray? {
        val bytes = android.util.Base64.decode(b64, android.util.Base64.NO_WRAP)
        val bounds = android.graphics.BitmapFactory.Options().apply { inJustDecodeBounds = true }
        android.graphics.BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
        var sample = 1
        while (maxOf(bounds.outWidth, bounds.outHeight) / (sample * 2) >= maxSide) sample *= 2
        val decoded = android.graphics.BitmapFactory.decodeByteArray(bytes, 0, bytes.size,
            android.graphics.BitmapFactory.Options().apply { inSampleSize = sample }) ?: return null
        val scale = maxSide.toFloat() / maxOf(decoded.width, decoded.height)
        val bitmap = if (scale < 1f) android.graphics.Bitmap.createScaledBitmap(decoded,
            (decoded.width * scale).toInt().coerceAtLeast(1), (decoded.height * scale).toInt().coerceAtLeast(1), true) else decoded
        return java.io.ByteArrayOutputStream().use { out ->
            bitmap.compress(android.graphics.Bitmap.CompressFormat.JPEG, 82, out); out.toByteArray()
        }.also { if (bitmap !== decoded) decoded.recycle(); bitmap.recycle() }
    }

    fun syncPending() {
        if (!_state.value.agentBusy) return
        val sid = _state.value.sessionId ?: return
        val gw = client ?: return
        val p = profile ?: return
        turnCheckJob?.cancel()
        turnCheckJob = viewModelScope.launch {
            var idleReads = 0
            while (true) {
                val st = _state.value
                if (client !== gw || st.sessionId != sid || !st.agentBusy) return@launch
                if (gw.connection.value !is ConnectionState.Open) return@launch // yeniden bağlanınca tekrar çağrılır
                if (st.sending) { delay(3_000); continue }
                val stored = st.storedSessionId ?: gw.storedSessionId(sid)
                val rows = runCatching { gw.activeSessions(sid) }.getOrNull()
                val server = com.hermes.mobile.data.TurnRecovery.server(rows, setOf(sid, stored))
                val history = if (server != com.hermes.mobile.data.TurnRecovery.Server.Idle) null else
                    runCatching { gw.sessionHistory(sid) }.getOrNull()?.takeIf { it.isNotEmpty() }
                        ?: runCatching { HermesClient(p).sessionMessages(stored) }.getOrNull()
                if (client !== gw || _state.value.sessionId != sid || !_state.value.agentBusy) return@launch
                when (val d = com.hermes.mobile.data.TurnRecovery.decide(server, history)) {
                    com.hermes.mobile.data.TurnRecovery.Decision.KeepWaiting -> { idleReads = 0; delay(30_000) }
                    com.hermes.mobile.data.TurnRecovery.Decision.Stopped -> {
                        // Yeni gönderilmiş mesaj listeye saniyeler sonra düşebilir: iki kez bak.
                        if (++idleReads < 2) { delay(4_000); continue }
                        finishRecoveredTurn(null)
                        return@launch
                    }
                    is com.hermes.mobile.data.TurnRecovery.Decision.Finished -> {
                        finishRecoveredTurn(d.answer)
                        return@launch
                    }
                }
            }
        }
    }

    private var turnCheckJob: Job? = null

    private fun finishRecoveredTurn(answer: String?) {
        val before = _state.value
        val shown = answer == null || before.items.any {
            it is ChatItem.Assistant && !it.streaming && it.text.trim() == answer
        }
        streamingKey = null
        thinkingKey = null
        _state.update { st ->
            st.copy(
                items = when {
                    answer == null || shown -> st.items.map { if (it is ChatItem.Assistant && it.streaming) it.copy(streaming = false) else it }
                    else -> st.items.filterNot { it is ChatItem.Assistant && it.streaming } + ChatItem.Assistant(nextKey("a"), answer)
                },
                agentBusy = false,
                statusLine = null,
            )
        }
        if (answer != null && !shown) {
            Notifier.agentReply(getApplication(), answer, sessionId = before.sessionId, profileId = profile?.id, title = before.topic.orEmpty())
        }
    }

    /** Yeni bir oturum başlatır — mevcut akışı temizler. */
    /**
     * V3 czip taşıma: uzun oturumu (tüm geçmişi bağlama geri yüklemek yerine)
     * czip ile paketler ve YENİ oturumda harita üzerinden sürdürür.
     *
     * Akış: yeni oturum → `/czip <dbId>` (sunucudaki czip plugin'i) → çıktıdan
     * paket yolu → ilk mesaj olarak [czipHandoffPrompt]. Eski oturuma dokunulmaz.
     * Plugin yoksa/çıktıda paket yolu yoksa açık hata gösterilir, sessiz geçiş yok.
     */
    fun czipContinue(dbId: String, title: String) {
        val gw = client
        if (gw == null || _state.value.connection !is ConnectionState.Open) {
            _state.update { it.copy(notice = tr("Czip için sunucu bağlantısı gerekli", "Czip needs a server connection")) }
            return
        }
        newSession()
        _state.update {
            it.copy(
                topic = "$title · czip",
                agentBusy = true,
                items = listOf(
                    ChatItem.Notice(nextKey("n"), tr("Czip: \"$title\" paketleniyor…", "Czip: packing \"$title\"…")),
                ),
            )
        }
        viewModelScope.launch {
            runCatching {
                val sid = createSessionWithProfile(gw).also { id ->
                    _state.update { it.copy(sessionId = id) }
                    onSessionChanged?.invoke(id)
                }
                gw.slashExec(sid, "/czip $dbId")
            }.onSuccess { output ->
                val path = com.hermes.mobile.ui.czipPackPath(output)
                _state.update {
                    it.copy(
                        items = it.items + ChatItem.Assistant(nextKey("a"), output.ifBlank { "(çıktı yok)" }),
                        agentBusy = false,
                    )
                }
                if (path == null) {
                    _state.update {
                        it.copy(
                            items = it.items + ChatItem.Notice(
                                nextKey("n"),
                                tr(
                                    "Czip paket yolu bulunamadı — sunucuda czip plugin'i kurulu mu? (./install.sh, sonra Hermes'i yeniden başlat)",
                                    "Czip pack path not found — is the czip plugin installed on the server?",
                                ),
                                isError = true,
                            ),
                        )
                    }
                } else {
                    send(com.hermes.mobile.ui.czipHandoffPrompt(path, title))
                }
            }.onFailure { e ->
                _state.update {
                    it.copy(
                        items = it.items + ChatItem.Notice(
                            nextKey("n"),
                            tr("Czip çalıştırılamadı: ", "Czip failed: ") + (e.message ?: ""),
                            isError = true,
                        ),
                        agentBusy = false,
                    )
                }
            }
        }
    }

    /**
     * Artemis görevi: gönder → 1.5 sn aralıkla izle (en çok 30 dk) → sonucu yaz.
     * Durum satırı adım sayısını gösterir; "Durdur" [stopArtemis] ile iptal.
     */
    private fun runArtemis(goal: String, typed: String) {
        val url = artemisUrl
        if (url.isBlank()) {
            _state.update {
                it.copy(items = it.items + ChatItem.Notice(nextKey("n"),
                    tr("Artemis adresi boş — Ayarlar → Artemis", "Artemis address empty — Settings → Artemis"), isError = true))
            }
            return
        }
        val en = com.hermes.mobile.ui.serviceLang == com.hermes.mobile.ui.Lang.EN
        _state.update {
            it.copy(
                items = it.items + ChatItem.User(nextKey("u"), typed),
                agentBusy = true,
                statusLine = tr("📱 Artemis telefonu kullanıyor…", "📱 Artemis is using the phone…"),
            )
        }
        viewModelScope.launch {
            val client = com.hermes.mobile.data.ArtemisClient(url, artemisToken)
            runCatching {
                val devices = runCatching { client.devices() }.getOrDefault(emptyList())
                val serial = com.hermes.mobile.data.ArtemisLogic.pickDevice(devices, artemisDevice, phoneWifiIp())
                val id = client.submit(goal, artemisProfile, serial)
                artemisTaskId = id
                val deadline = System.currentTimeMillis() + 30 * 60_000L
                var task = client.task(id)
                while (!task.done && System.currentTimeMillis() < deadline) {
                    _state.update {
                        it.copy(statusLine = tr("📱 Artemis çalışıyor", "📱 Artemis working") +
                            (task.turns?.let { n -> tr(" · $n adım", " · step $n") } ?: ""))
                    }
                    kotlinx.coroutines.delay(1_500)
                    task = client.task(id)
                }
                task
            }.onSuccess { task ->
                _state.update {
                    it.copy(
                        items = it.items + ChatItem.Assistant(nextKey("a"),
                            if (task.done) com.hermes.mobile.data.ArtemisLogic.resultText(task, en)
                            else tr("📱 Artemis 30 dk içinde bitmedi (sunucuda sürüyor olabilir)", "📱 Artemis did not finish in 30 min")),
                        agentBusy = false,
                        statusLine = null,
                        steerQueued = false,
                    )
                }
            }.onFailure { e ->
                if (e is kotlinx.coroutines.CancellationException) throw e
                _state.update {
                    it.copy(
                        items = it.items + ChatItem.Notice(nextKey("n"),
                            tr("Artemis'e ulaşılamadı ($url): ", "Could not reach Artemis ($url): ") + (e.message ?: ""),
                            isError = true),
                        agentBusy = false,
                        statusLine = null,
                        steerQueued = false,
                    )
                }
            }
            artemisTaskId = null
        }
    }

    /** Süren Artemis görevini iptal eder (Durdur düğmesi). */
    private fun stopArtemis(): Boolean {
        val id = artemisTaskId ?: return false
        val url = artemisUrl
        viewModelScope.launch { runCatching { com.hermes.mobile.data.ArtemisClient(url, artemisToken).stop(id) } }
        return true
    }

    /** Telefonun Wi-Fi IPv4 adresi — kablosuz ADB serisini ("ip:port") eşlemek için. */
    private fun phoneWifiIp(): String? = runCatching {
        val cm = getApplication<Application>().getSystemService(android.net.ConnectivityManager::class.java)
        cm.getLinkProperties(cm.activeNetwork)?.linkAddresses
            ?.map { it.address }
            ?.firstOrNull { it is java.net.Inet4Address && !it.isLoopbackAddress }
            ?.hostAddress
    }.getOrNull()

    /**
     * M1c: YENİ sohbet — ekranı temizler VE gerçek gateway oturumunu
     * `?fresh=1` niyetiyle kurar (`session.create`).
     *
     * Eski davranış yalnız yerel durumu temizliyordu; gerçek oturum ilk mesajda
     * açılıyor ve yeni sohbet ile önceki oturumun soket bağı karışabiliyordu.
     * Artık yeni sohbet ANINDA kendi runtime + stored kimliğine sahip olur
     * (`?fresh=1` parametresi `/api/ws`'te yok sayılır — bağ RPC ile kurulur;
     * ayrıntı docs/G1-GATEWAY-MOBIL-API.md).
     *
     * Bağlantı yoksa ekran temiz kalır (ilk gönderim oturumu yine kurar) ama
     * kullanıcıya sessiz kalmak yasak: hata notice olarak yazılır.
     */
    fun newSession(onSessionCreated: ((String) -> Unit)? = null) {
        val wasBusy = _state.value.agentBusy
        sessionGeneration++
        val myGen = sessionGeneration
        pendingCreatedCallback = onSessionCreated?.let { myGen to it }
        clearOutboxMemory()
        modelSelectionJob?.cancel()
        reasoningChoiceJob?.cancel()
        reasoningGeneration++
        sessionLoadJob?.cancel()
        newSessionJob?.cancel()
        _state.update { ChatState(
            connection = it.connection,
            currentModel = preferredModel.substringAfter("|", "").takeIf { m -> m.isNotBlank() } ?: it.currentModel,
            currentProvider = preferredModel.substringBefore("|", "").takeIf { p -> p.isNotBlank() } ?: it.currentProvider,
        ) }
        hydrateSessionOutbox(myGen)
        streamingKey = null
        thinkingKey = null
        streamMeter.reset()
        _speed.value = null
        _liveTelemetryBySession.value = emptyMap()
        _sessionProfile.value = null
        onSessionChanged?.invoke("")
        val gw = client ?: return
        // Eski `?resume=<id>` niyetini eşzamanlı temizle: kopma anında eski oturuma dönmesin.
        gw.clearResumeTarget()
        if (profile == null) return
        // Üretim sürerken soketi yeniden açmak yanıtı koparır: yeni sohbet
        // ekranı temiz kalır, gerçek oturum ilk gönderimde kurulur.
        if (wasBusy && gw.connection.value !is ConnectionState.Open) return
        newSessionJob = viewModelScope.launch {
            val started = System.currentTimeMillis()
            try {
                // Canlı ve sağlıklı WS açıksa gereksiz yere kapatıp yeniden açma (kopma ve RPC iptali kök nedeni);
                // yalnız soket açık değilse yeni bağlantı kur.
                if (gw.connection.value !is ConnectionState.Open) {
                    gw.connect(fresh = true)
                    if (!gw.awaitOpen()) {
                        if (sessionGeneration != myGen) return@launch
                        val hedef = profile?.endpoint?.displayWs() ?: profile?.wsBase ?: "?"
                        _state.update {
                            it.copy(
                                notice = tr(
                                    "Yeni oturum açılamadı: gateway hazır değil (zaman aşımı) — hedef: $hedef",
                                    "Could not open a new session: gateway not ready (timeout) — target: $hedef",
                                ),
                            )
                        }
                        return@launch
                    }
                }
                if (sessionGeneration != myGen) return@launch
                val profileArg = createSessionProfileArg(selectedProfileValue ?: ROUTER_CHIP)
                    ?: activeProfile.takeIf { it.isNotBlank() }
                val cwdArg = pendingProjectCwd?.trim()?.takeIf { it.isNotBlank() }
                pendingProjectCwd = null
                val binding = gw.createSessionBinding(profile = profileArg, cwd = cwdArg)
                if (sessionGeneration != myGen) return@launch
                profileArg?.let { agent -> profile?.let { agentBindings.remember(it.id, binding.storedId, agent) } }
                _sessionProfile.value = profileArg
                val createdInfo = gw.sessionModelInfo(binding.runtimeId) ?: gw.sessionModelInfo(binding.storedId)
                _state.update { st ->
                    st.copy(
                        sessionId = binding.runtimeId,
                        storedSessionId = binding.storedId,
                        currentModel = createdInfo?.model?.takeIf { it.isNotBlank() } ?: st.currentModel,
                        currentProvider = createdInfo?.provider?.takeIf { it.isNotBlank() } ?: st.currentProvider,
                    )
                }
                createdInfo?.reasoningEffort?.takeIf { it.isNotBlank() }?.let { eff ->
                    _reasoningStatus.value = ReasoningStatus(eff, _reasoningStatus.value.displayOn)
                }
                onSessionChanged?.invoke(binding.storedId)
                deliverSessionCreated(myGen, binding.storedId)
                DiagLog.i(
                    "ws",
                    "yeni oturum hazır: runtime=${binding.runtimeId} stored=${binding.storedId} " +
                        "(${System.currentTimeMillis() - started} ms, fresh=1)",
                )
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                if (sessionGeneration != myGen) return@launch
                _state.update {
                    it.copy(notice = tr("Yeni oturum açılamadı: ", "Could not open a new session: ") + (e.message ?: "?"))
                }
                DiagLog.w("ws", "yeni oturum açılamadı: ${e.message}")
            }
        }
    }

    /**
     * Atomik ve kesin yalıtımlı "Yeni Sohbet Aç + İlk Mesajı Gönder" akışı (v9):
     * Akış sekmesinden ("Hermes'e X Özeti Çektir" / "Sohbete Aktar") veya ana ekrandan
     * başlatılan yeni bir konunun önceki açık oturuma (ör. aktif bilirkişi raporu) sızmasını
     * tamamen engeller. Önce taze `session.create` tamamlanır, yeni kimliğin eski oturumla
     * çakışmadığı doğrulanır, mesaj YALNIZCA yeni oturuma gönderilir.
     */
    fun startNewChatAndSend(
        text: String,
        onSessionCreated: ((String) -> Unit)? = null,
        /** Bot sohbeti: bu oturuma özel ajan ve model. */
        launch: BotLaunch? = null,
        /** Balonda görünecek metin; boşsa gönderilen metnin kendisi. */
        bubble: String? = null,
    ) {
        val body = text.trim()
        if (body.isEmpty()) {
            newSession(onSessionCreated)
            return
        }
        val forbiddenIds = setOfNotNull(_state.value.sessionId, _state.value.storedSessionId)
        sessionGeneration++
        val myGen = sessionGeneration
        botLaunch = launch?.let { myGen to it }
        val modelSeed = if (launch == null) preferredModel else launch.modelRef
        pendingCreatedCallback = onSessionCreated?.let { myGen to it }
        clearOutboxMemory()
        modelSelectionJob?.cancel()
        reasoningChoiceJob?.cancel()
        reasoningGeneration++
        sessionLoadJob?.cancel()
        newSessionJob?.cancel()
        streamingKey = null
        thinkingKey = null
        streamMeter.reset()
        _speed.value = null
        _liveTelemetryBySession.value = emptyMap()
        _sessionProfile.value = null
        onSessionChanged?.invoke("")

        _state.update {
            ChatState(
                connection = it.connection,
                currentModel = modelSeed.substringAfter("|", "").takeIf { m -> m.isNotBlank() },
                currentProvider = modelSeed.substringBefore("|", "").takeIf { p -> p.isNotBlank() },
                items = listOf(ChatItem.User(nextKey("u"), bubble?.trim()?.ifBlank { null } ?: body)),
                sending = true,
                agentBusy = true,
            )
        }

        val gw = client
        val sendId = java.util.UUID.randomUUID().toString()
        val saved = saveOutgoing(sendId, body, target = null)
        shownOutbox[sendId] = myGen
        fun queueForReconnect() {
            if (saved != null) queueInMemory(saved, myGen)
            else appendOutboxMemory(
                com.hermes.mobile.data.OutboxEntry(
                    text = body,
                    targetSessionId = null,
                    requireFreshSession = true,
                    generation = myGen,
                ),
            )
            inFlightOutbox -= sendId
            syncVisibleOutbox()
        }
        if (gw == null || profile == null) {
            queueForReconnect()
            _state.update {
                it.copy(
                    sending = false,
                    agentBusy = false,
                    items = it.items + ChatItem.Notice(
                        QUEUE_NOTICE_KEY,
                        tr("Bağlantı yok — bağlanınca yeni sohbette gönderilecek", "Offline — will send in a new chat on reconnect"),
                    ),
                )
            }
            return
        }

        inFlightOutbox += sendId
        gw.clearResumeTarget()
        newSessionJob = viewModelScope.launch {
            try {
                // Soket zaten açıksa yeniden koparmadan taze session.create çağır; kapalıysa fresh=1 ile aç.
                if (gw.connection.value !is ConnectionState.Open) {
                    gw.connect(fresh = true)
                    if (!gw.awaitOpen()) {
                        if (sessionGeneration != myGen) return@launch
                        queueForReconnect()
                        _state.update {
                            it.copy(
                                sending = false,
                                agentBusy = false,
                                items = it.items.filterNot { item -> item.key == QUEUE_NOTICE_KEY } + ChatItem.Notice(
                                    QUEUE_NOTICE_KEY,
                                    tr("Bağlantı bekleniyor — açılınca YENİ sohbette gönderilecek", "Waiting for connection — will send in a NEW chat"),
                                ),
                            )
                        }
                        return@launch
                    }
                }
                if (sessionGeneration != myGen) return@launch

                // Bot sohbeti açık projenin klasörünü devralmaz.
                val profileArg = newSessionProfileArg()
                val cwdArg = pendingProjectCwd?.trim()?.takeIf { it.isNotBlank() }?.takeIf { launch == null }
                pendingProjectCwd = null
                val binding = gw.createSessionBinding(profile = profileArg, cwd = cwdArg)

                check(sessionGeneration == myGen) { "Oturum değişti; gönderim iptal edildi" }
                check(
                    com.hermes.mobile.data.SessionSendGuard.isIsolatedFreshSession(
                        binding.runtimeId,
                        binding.storedId,
                        forbiddenIds,
                    )
                ) { "Yeni oturum yalıtımı doğrulanamadı; eski oturuma gönderim engellendi" }

                profileArg?.let { agent -> profile?.let { agentBindings.remember(it.id, binding.storedId, agent) } }
                _sessionProfile.value = profileArg
                val createdInfo = gw.sessionModelInfo(binding.runtimeId) ?: gw.sessionModelInfo(binding.storedId)
                _state.update { st ->
                    st.copy(
                        sessionId = binding.runtimeId,
                        storedSessionId = binding.storedId,
                        currentModel = createdInfo?.model?.takeIf { it.isNotBlank() } ?: st.currentModel,
                        currentProvider = createdInfo?.provider?.takeIf { it.isNotBlank() } ?: st.currentProvider,
                    )
                }
                createdInfo?.reasoningEffort?.takeIf { it.isNotBlank() }?.let { eff ->
                    _reasoningStatus.value = ReasoningStatus(eff, _reasoningStatus.value.displayOn)
                }
                onSessionChanged?.invoke(binding.storedId)
                deliverSessionCreated(myGen, binding.storedId)
                applyPreferredModel(gw, binding.runtimeId)
                if (saved != null) persistentOutbox.update(sendId) { it.copy(targetSessionId = binding.storedId, requireFreshSession = false) }
                deliverMessage(gw, binding.runtimeId, body, emptyList(), sendId, savedId = saved?.id)
                DiagLog.i("ws", "izole yeni sohbet gönderildi: runtime=${binding.runtimeId} stored=${binding.storedId}")
                inFlightOutbox -= sendId
            } catch (e: kotlinx.coroutines.CancellationException) {
                inFlightOutbox -= sendId
                throw e
            } catch (e: Exception) {
                val explanation = if (saved != null) noteSendFailure(gw, sendId, myGen, e) else {
                    inFlightOutbox -= sendId
                    e.message ?: tr("Yeni sohbet başlatılamadı", "Could not start new chat")
                }
                if (sessionGeneration != myGen) return@launch
                _state.update {
                    it.copy(
                        items = it.items + ChatItem.Notice(
                            if (saved != null) QUEUE_NOTICE_KEY else nextKey("n"),
                            explanation,
                            isError = saved == null || e is com.hermes.mobile.data.GatewayRefusal,
                        ),
                        agentBusy = false,
                    )
                }
            } finally {
                if (sessionGeneration == myGen) {
                    _state.update { it.copy(sending = false) }
                }
            }
        }
    }

    /**
     * UYAP Plus (`com.udfpro.mobil`) üzerinden gönderilen görev ve ekli dosyaları yalıtılmış
     * yeni bir sohbette başlatır.
     * - `autoSend=false`: yeni oturum açar, tüm ekli dosyaları iliştirir ve taslak metni doldurur.
     * - `autoSend=true`: önce tüm ekleri taze oturuma `file.attach` ile yükler, ardından görevi gönderir.
     */
    fun startUyapIncomingTask(
        task: com.hermes.mobile.data.UyapIncomingTask,
        titleOverride: String? = null,
        onSessionCreated: ((String) -> Unit)? = null,
    ) {
        viewModelScope.launch {
            val smartTitle = titleOverride?.trim()?.takeIf { it.isNotBlank() }
                ?: com.hermes.mobile.ui.SmartSessionTitle.buildUyapCaseTitle(
                    mahkeme = task.mahkeme,
                    esasNo = task.esasNo,
                    taskType = task.taskType,
                    drivePath = task.drivePath.ifBlank { task.caseFolder },
                    prompt = task.prompt,
                    fallbackTitle = task.title,
                )
            val taskFolderSlug = task.caseFolder.takeIf { it.isNotBlank() }
                ?: com.hermes.mobile.data.UyapBridgeContract.buildSafeFolderName(
                    mahkeme = task.mahkeme,
                    esasNo = task.esasNo,
                    title = task.title,
                    fallbackHint = task.taskType.ifBlank { "uyap_evrak" },
                )
            val loadedAttachments = withContext(Dispatchers.IO) {
                task.stagedFiles.mapNotNull { sf ->
                    val file = java.io.File(sf.stagedPath)
                    if (!file.isFile || file.length() <= 0L) return@mapNotNull null
                    val inspected = com.hermes.mobile.data.IncomingDocumentInspector.inspect(file, sf.name, sf.mimeType)
                    PendingAttachment(
                        label = inspected.displayName,
                        kind = if (com.hermes.mobile.data.IncomingDocumentInspector.shouldAttachAsVisionImage(inspected))
                            AttachmentKind.Image else AttachmentKind.File,
                        uploading = false,
                        contentBase64 = null,
                        mime = inspected.mimeType,
                        localPath = inspected.file.absolutePath,
                        sizeBytes = inspected.sizeBytes,
                        contextHint = inspected.contextHint,
                        batchFolder = taskFolderSlug,
                    )
                }
            }

            val body = task.prompt.trim()
            requestOpenChat()
            if (!task.autoSend || (body.isBlank() && loadedAttachments.isNotEmpty())) {
                newSession(onSessionCreated)
                if (loadedAttachments.isNotEmpty()) {
                    _state.update { it.copy(attachments = it.attachments + loadedAttachments, topic = smartTitle) }
                } else {
                    _state.update { it.copy(topic = smartTitle) }
                }
                // `SaveableStateProvider` anahtarı ("draft" -> runtimeId) oturum açılınca değiştiği için
                // taslak metni oturum kimliği oturduktan sonra yaz (silinmesini önler).
                newSessionJob?.join()
                if (body.isNotBlank()) shareText(body)
                return@launch
            }

            if (loadedAttachments.isEmpty()) {
                startNewChatAndSend(body, onSessionCreated = onSessionCreated)
                _state.update { it.copy(topic = smartTitle) }
                return@launch
            }

            val forbiddenIds = setOfNotNull(_state.value.sessionId, _state.value.storedSessionId)
            sessionGeneration++
            val myGen = sessionGeneration
            pendingCreatedCallback = onSessionCreated?.let { myGen to it }
            outbox.clear()
            modelSelectionJob?.cancel()
            reasoningChoiceJob?.cancel()
            reasoningGeneration++
            sessionLoadJob?.cancel()
            newSessionJob?.cancel()
            streamingKey = null
            thinkingKey = null
            streamMeter.reset()
            _speed.value = null
            _sessionProfile.value = null
            onSessionChanged?.invoke("")

            val bubble = userBubbleText(loadedAttachments, body)
            val gw = client
            if (gw == null || profile == null) {
                _state.update {
                    ChatState(
                        connection = it.connection,
                        attachments = loadedAttachments,
                        items = listOf(
                            ChatItem.Notice(
                                nextKey("n"),
                                tr(
                                    "Sunucu bağlantısı yok — UYAP dosyaları ve görev taslağa eklendi, bağlanınca gönder.",
                                    "Offline — UYAP files and task placed in draft; send when connected.",
                                ),
                            )
                        ),
                    )
                }
                if (body.isNotBlank()) shareText(body)
                return@launch
            }

            _state.update {
                ChatState(
                    connection = it.connection,
                    topic = smartTitle,
                    currentModel = preferredModel.substringAfter("|", "").takeIf { m -> m.isNotBlank() },
                    currentProvider = preferredModel.substringBefore("|", "").takeIf { p -> p.isNotBlank() },
                    items = listOf(ChatItem.User(nextKey("u"), bubble)),
                    sending = true,
                    agentBusy = true,
                )
            }

            gw.clearResumeTarget()
            newSessionJob = viewModelScope.launch {
                try {
                    if (gw.connection.value !is ConnectionState.Open) {
                        gw.connect(fresh = true)
                        if (!gw.awaitOpen()) error(tr("Sunucu bağlantısı kurulamadı; dosyalar taslağa alındı.", "Server unavailable; files kept in draft."))
                    }
                    if (sessionGeneration != myGen) return@launch
                    val profileArg = createSessionProfileArg(selectedProfileValue ?: ROUTER_CHIP)
                        ?: activeProfile.takeIf { it.isNotBlank() }
                    val cwdArg = pendingProjectCwd?.trim()?.takeIf { it.isNotBlank() }
                    pendingProjectCwd = null
                    val binding = gw.createSessionBinding(profile = profileArg, title = smartTitle, cwd = cwdArg)
                    check(sessionGeneration == myGen) { "Oturum değişti; gönderim iptal edildi" }
                    check(
                        com.hermes.mobile.data.SessionSendGuard.isIsolatedFreshSession(
                            binding.runtimeId,
                            binding.storedId,
                            forbiddenIds,
                        )
                    ) { "Yeni oturum yalıtımı doğrulanamadı" }

                    profileArg?.let { agent -> profile?.let { agentBindings.remember(it.id, binding.storedId, agent) } }
                    _sessionProfile.value = profileArg
                    _state.update { it.copy(sessionId = binding.runtimeId, storedSessionId = binding.storedId) }
                    onSessionChanged?.invoke(binding.storedId)
                    deliverSessionCreated(myGen, binding.storedId)
                    applyPreferredModel(gw, binding.runtimeId)

                    loadedAttachments.filter { it.kind == AttachmentKind.Image }.forEach { att ->
                        attachImageAttachmentToGateway(gw, binding.runtimeId, att)
                    }
                    val usedTaskNames = HashSet<String>()
                    var resolvedTaskDir: String? = null
                    val fileLines = loadedAttachments.filter { it.kind == AttachmentKind.File }.map { att ->
                        val uniqueLabel = deduplicateBatchFilename(att.label, usedTaskNames)
                        val ref = attachFileAttachmentToGateway(
                            gw = gw,
                            sid = binding.runtimeId,
                            att = att,
                            uploadFolderSlug = taskFolderSlug,
                            overrideFilename = uniqueLabel,
                        )
                        if (resolvedTaskDir == null && ref.path.contains('/')) {
                            resolvedTaskDir = ref.path.substringBeforeLast('/')
                        }
                        val hintSuffix = att.contextHint?.takeIf { it.isNotBlank() }?.let { " ($it)" }.orEmpty()
                        "Ek dosya: $uniqueLabel$hintSuffix → ${ref.refText}"
                    }
                    val folderHeader = resolvedTaskDir?.let { dir ->
                        "📂 Gönderilen Dosya Klasörü: $dir (${fileLines.size} dosya)"
                    }
                    val fileNote = (listOfNotNull(folderHeader) + fileLines).joinToString("\n")
                    val fullPrompt = listOf(fileNote, body).filter { it.isNotBlank() }.joinToString("\n\n")
                        .ifBlank { "Ekli UYAP evraklarını incele." }
                    submitConversationPrompt(gw, binding.runtimeId, fullPrompt)
                    cleanupStagedAttachments(loadedAttachments)
                    DiagLog.i("UyapBridge", "UYAP görevi gönderildi: runtime=${binding.runtimeId} ek=${loadedAttachments.size}")
                } catch (e: kotlinx.coroutines.CancellationException) {
                    throw e
                } catch (e: Exception) {
                    if (sessionGeneration != myGen) return@launch
                    _state.update {
                        it.copy(
                            attachments = loadedAttachments,
                            items = it.items + ChatItem.Notice(
                                nextKey("n"),
                                e.message ?: tr("UYAP görevi başlatılamadı", "Could not start UYAP task"),
                                isError = true,
                            ),
                            agentBusy = false,
                        )
                    }
                    if (body.isNotBlank()) shareText(body)
                } finally {
                    if (sessionGeneration == myGen) {
                        _state.update { it.copy(sending = false) }
                    }
                }
            }
        }
    }

    /**
     * Var olan bir oturuma bağlanıp konuşmaya kaldığı yerden devam eder.
     *
     * @param liveId gateway'in süreç içi kimliği — `prompt.submit` bunu bekler
     * @param dbId veritabanı kimliği — geçmiş mesajlar REST'ten bununla çekilir
     *
     * Telegram'dan, cron'dan ya da CLI'dan başlamış bir konuşma böylece
     * telefondan sürdürülebilir.
     */
    fun continueSession(
        liveId: String,
        dbId: String,
        title: String,
        banner: String? = null,
        agentProfile: String? = null,
        initialModel: String? = null,
        initialTelemetry: com.hermes.mobile.data.SessionTelemetrySnapshot? = null,
    ) {
        sessionGeneration++
        pendingCreatedCallback = null
        clearOutboxMemory()
        newSessionJob?.cancel()
        modelSelectionJob?.cancel()
        reasoningChoiceJob?.cancel()
        reasoningGeneration++
        _reasoningStatus.value = ReasoningStatus(null, null)
        val p = profile ?: return
        agentProfile?.let { agentBindings.remember(p.id, dbId.ifBlank { liveId }, it) }
        val gw = client ?: return
        // M1c: soket kapalıysa devam eden konuşma `?resume=<stored>` niyetiyle
        // açılır. Soket zaten açıksa İKİNCİ soket açılmaz — gerçek devam
        // `session.resume`/`attachSession` RPC'siyle olur (tek soket ilkesi).
        if (_state.value.connection !is ConnectionState.Open) {
            gw.connect(resumeId = dbId.ifBlank { liveId })
        }
        sessionLoadJob?.cancel()
        onSessionChanged?.invoke(dbId.ifBlank { liveId })
        // Tur-16: sol ray kaldırıldı — son açık oturum kalıcılığı artık
        // settings.lastSession + çekmece (lastSessionToRestore) üzerinden.

        streamingKey = null
        thinkingKey = null
        streamMeter.reset()
        _speed.value = null
        _liveTelemetryBySession.value = emptyMap()
        // B4: tek satır görünür bildirim (ör. "«X» süresi doldu, son oturum
        // açıldı") — geçmiş yüklenirken de sonrasında da görünür kalır;
        // sessiz fallback yok. Banner, tarihsel döküm listeyi yeniden
        // kurduğunda da korunur (aşağıdaki body+footer bileşimi).
        val bannerItems = if (banner.isNullOrBlank()) {
            emptyList()
        } else {
            listOf(ChatItem.Notice(nextKey("n"), banner))
        }
        // Mevcut oturuma bağlanıldı → çipler kilitlenir; profil sunucudan
        // bilinmiyor (canlı oturumlarda profili öğrenmek yok), bu yüzden
        // null ("—"). Oturum düşerse sessizce yeni oturum açılır ve profil
        // seçimi yeniden serbestleşir.
        val canonicalKey = dbId.ifBlank { liveId }
        val cachedChoice = sessionChoices.get(canonicalKey)
        val cachedGwModel = gw.sessionModelInfo(canonicalKey) ?: gw.sessionModelInfo(liveId)
        val seedModel = cachedGwModel?.model?.takeIf { it.isNotBlank() }
            ?: cachedChoice?.model?.takeIf { it.isNotBlank() }
            ?: initialModel?.takeIf { it.isNotBlank() }
            ?: preferredModel.substringAfter("|", "").takeIf { it.isNotBlank() }
        val seedProvider = cachedGwModel?.provider?.takeIf { it.isNotBlank() }
            ?: cachedChoice?.provider?.takeIf { it.isNotBlank() }
            ?: preferredModel.substringBefore("|", "").takeIf { it.isNotBlank() && seedModel == preferredModel.substringAfter("|", "") }
        val seedTelemetry = (
            gw.sessionTelemetryInfo(canonicalKey)
                ?: gw.sessionTelemetryInfo(liveId)
                ?: _liveTelemetryBySession.value[canonicalKey]
                ?: _liveTelemetryBySession.value[liveId]
                ?: com.hermes.mobile.data.SessionTelemetrySnapshot()
            ).mergeRestFloor(initialTelemetry)
        _sessionProfile.value = agentProfile ?: sessionAgent(p.id, canonicalKey)
        _state.update {
            ChatState(
                connection = it.connection,
                currentModel = seedModel,
                currentProvider = seedProvider,
                sessionId = liveId,
                storedSessionId = canonicalKey,
                // Tur-4 (P3 #8): üst şerit KONUYU gösterir — model orada durmaz.
                topic = title,
                // KALAN-1: geçmiş gelene kadar iskelet balonlar (aşağıda
                // item'lar yazılınca/boş çıkınca kapanır).
                historyLoading = true,
                telemetry = seedTelemetry,
                items = listOf(
                    ChatItem.Notice(nextKey("n"), "\"$title\" konuşmasına bağlanıldı")
                ) + bannerItems,
            )
        }

        // V5-2: oturum bazlı model/düşünme hafızası — kayıt varsa geri gelir.
        restoreSessionChoice(canonicalKey)
        // v9.3.0: bu oturumda bekleyen çevrimdışı mesajlar varsa geri yükle.
        hydrateSessionOutbox(sessionGeneration)

        sessionLoadJob = viewModelScope.launch {
            // Oturum gateway'in belleğinde hâlâ duruyor mu? Duruyorsa tam
            // süreklilik (aynı bağlam); durmuyorsa geçmişi yine gösteririz ama
            // sonraki mesaj yeni oturum açmalı — ölü kimliğe prompt göndermek
            // sessizce başarısız olurdu.
            val attached = runCatching { gw.attachSession(liveId, dbId.ifBlank { gw.storedSessionId(liveId) }, agentProfile ?: sessionAgent(p.id, dbId.ifBlank { gw.storedSessionId(liveId) })) }
            if (attached.exceptionOrNull() is kotlinx.coroutines.CancellationException) throw attached.exceptionOrNull()!!
            kotlinx.coroutines.currentCoroutineContext().ensureActive()
            val runtimeId = attached.getOrNull()
            val alive = runtimeId != null
            if (runtimeId != null) {
                val stored = gw.storedSessionId(runtimeId)
                val liveInfo = gw.sessionModelInfo(runtimeId) ?: gw.sessionModelInfo(stored)
                val liveTelem = gw.sessionTelemetryInfo(runtimeId) ?: gw.sessionTelemetryInfo(stored)
                _state.update { st ->
                    st.copy(
                        sessionId = runtimeId,
                        storedSessionId = stored,
                        currentModel = liveInfo?.model?.takeIf { it.isNotBlank() } ?: st.currentModel,
                        currentProvider = liveInfo?.provider?.takeIf { it.isNotBlank() } ?: st.currentProvider,
                        telemetry = st.telemetry.mergeRestFloor(liveTelem),
                    )
                }
                liveInfo?.reasoningEffort?.takeIf { it.isNotBlank() }?.let { eff ->
                    _reasoningStatus.value = ReasoningStatus(eff, _reasoningStatus.value.displayOn)
                }
                onSessionChanged?.invoke(stored)
            }
            if (_state.value.currentModel.isNullOrBlank()) {
                runCatching { HermesClient(p).modelInfo() }.getOrNull()?.let { info ->
                    if (!info.model.isNullOrBlank()) {
                        _state.update { st ->
                            if (st.currentModel.isNullOrBlank()) {
                                st.copy(currentModel = info.model, currentProvider = info.provider ?: st.currentProvider)
                            } else st
                        }
                    }
                }
            }

            // Canlı oturumun geçmişi gateway belleğinde; REST'te görünmüyor.
            // Oturum düştüyse veritabanına düşüyoruz.
            val fromLive = if (runtimeId != null) runCatching { gw.sessionHistory(runtimeId) } else null
            kotlinx.coroutines.currentCoroutineContext().ensureActive()
            val durableId=dbId.ifBlank { gw.storedSessionId(runtimeId ?: liveId) }
            val fromStored=if(fromLive?.getOrNull().isNullOrEmpty())
                runCatching { HermesClient(p).sessionMessages(durableId,agentProfile ?: sessionAgent(p.id,durableId)) } else null
            val history=com.hermes.mobile.data.conversationHistoryLoad(fromLive,fromStored)
            val all=history.messages

            kotlinx.coroutines.currentCoroutineContext().ensureActive()
            if (all.isEmpty()) {
                // Ne canlı ne veritabanı — kullanıcıyı hata metniyle karşılamak
                // yerine temiz bir sohbetle başlat.
                _state.update { st ->
                    st.copy(
                        items = st.items + if(history.failure!=null) listOf(ChatItem.Notice(nextKey("n"),
                            tr("Sohbet geçmişi yüklenemedi. Mesajların silindiği anlamına gelmez. Yeniden açmayı deneyin: ","Could not load this conversation. This does not mean its messages were deleted. Try opening it again: ")+
                                (history.failure.message ?: tr("Bağlantı hatası","Connection error")),isError=true))
                        else if (!alive) listOf(ChatItem.Notice(nextKey("n"),
                            tr("Bu oturum geri yüklenemedi: ", "Could not restore this session: ") +
                                (attached.exceptionOrNull()?.message ?: ""), isError = true)) else emptyList(),
                        historyLoading = false,
                    )
                }
                return@launch
            }

            val photoIds = listOfNotNull(durableId, runtimeId, liveId)
            val photoRoot = getApplication<android.app.Application>().filesDir
            // Files are read off the main thread; items (and their keys) are still built here.
            val photoLines = withContext(Dispatchers.IO) {
                all.mapNotNull { m -> m.content?.takeIf { m.isUser && it.isNotBlank() } }.distinct().associateWith { text ->
                    com.hermes.mobile.data.SentImageStore.lookup(photoRoot, photoIds, text).mapNotNull { file ->
                        runCatching { "![foto](data:image/jpeg;base64," + android.util.Base64.encodeToString(file.readBytes(), android.util.Base64.NO_WRAP) + ")" }.getOrNull()
                    }
                }.filterValues { it.isNotEmpty() }
            }
            val restored = restoreChatHistory(all, sentPhotos = { text -> photoLines[text].orEmpty() }, nextKey = ::nextKey)
            // Filtreden sonra hiç konuşma kalmadıysa ekran bomboş kalmasın:
            // sebebini tek satır söyle (kullanıcı "mesajlarım nerede" demesin).
            val body = if (restored.isEmpty()) {
                listOf(
                    ChatItem.Notice(
                        nextKey("n"),
                        tr(
                            "Bu oturumda gösterilecek sohbet mesajı yok — yalnız sistem/araç kayıtları var.",
                            "Nothing to show in this session — only system/tool records.",
                        ),
                    )
                )
            } else {
                restored
            }
            val footer = ChatItem.Notice(
                nextKey("n"),
                if (alive) tr("— buradan devam —", "— continue here —")
                else tr(
                    "— oturuma bağlanılamadı; yanıt gönderirken aynı oturum tekrar denenecek —",
                    "— session unavailable; replying retries this same conversation —",
                ),
            )

            // B4: banner (tek satır bildirim) tarihsel dökümle birlikte korunur.
            val historyToolFloor = maxOf(
                all.count { it.isTool },
                all.sumOf { it.toolCalls.size },
            )
            _state.update { st ->
                // K16: yoğunluk düşüş bildirimi kuyruktaysa geçmiş yüklendikten
                // sonra akışa ekle — oturum açılışı items'i sıfırladığı için
                // düşüş anında yazılan kopya silinmişti.
                val queuedNotice = pendingLocalBusyNotice
                if (queuedNotice != null) pendingLocalBusyNotice = null
                val base = bannerItems + body + footer
                val nextTelem = if (historyToolFloor > st.telemetry.toolCallCount) {
                    st.telemetry.copy(toolCallCount = historyToolFloor)
                } else st.telemetry
                st.copy(
                    items = if (queuedNotice == null) base else base + ChatItem.Notice(
                        nextKey("n"),
                        queuedNotice,
                    ),
                    historyLoading = false,
                    telemetry = nextTelem,
                )
            }
        }
        sessionLoadJob?.invokeOnCompletion { cause ->
            if (cause == null) viewModelScope.launch {
                if (client !== gw) return@launch
                showRunningTurnIfAny(gw)
                flushOutbox() // bu sohbette bekleyen mesaj varsa şimdi gitsin
            }
        }
    }

    /** Açılan sohbette sunucuda süren iş varsa "çalışıyor" göster; bitince [syncPending] kapatır. */
    private suspend fun showRunningTurnIfAny(gw: GatewayWsClient) {
        val st = _state.value
        val sid = st.sessionId ?: return
        if (st.agentBusy || gw.connection.value !is ConnectionState.Open) return
        val rows = runCatching { gw.activeSessions(sid) }.getOrNull()
        val ids = setOf(sid, st.storedSessionId ?: gw.storedSessionId(sid))
        if (com.hermes.mobile.data.TurnRecovery.server(rows, ids) != com.hermes.mobile.data.TurnRecovery.Server.Running) return
        if (client !== gw || _state.value.sessionId != sid) return
        _state.update { it.copy(agentBusy = true) }
        syncPending()
    }

    /**
     * Bir olayın **görünmez** oturuma ait olup olmadığını söyler.
     *
     * [improvePrompt] kendi session_id'siyle çalışır; o oturumun
     * message.delta / message.complete olayları aktif sohbetin akışına
     * DÜŞMEMELİ — yoksa kullanıcı kendi mesajının altında AI iyileştirme
     * metnini görürdü. [invisibleSessions] görünmez oturumların kimliklerini
     * tutar; bu kümedeki bir oturumdan gelen olay atlanır.
     */
    private val invisibleSessions = mutableSetOf<String>()

    private fun isFromInvisibleSession(sessionId: String?): Boolean =
        sessionId != null && sessionId in invisibleSessions

    /** REST `/api/sessions` yenilendiğinde açık oturumun token/maliyet/araç tabanını canlı akışı ezmeden eşitler. */
    fun syncOpenSessionRestTelemetry(session: HermesSession?) {
        if (session == null) return
        val cur = _state.value
        val matches = (cur.storedSessionId != null && cur.storedSessionId == session.id) ||
            (cur.sessionId != null && cur.sessionId == session.id)
        if (!matches) return
        val restSnap = com.hermes.mobile.data.SessionTelemetryParser.fromRestSession(session) ?: return
        _state.update { st ->
            val merged = st.telemetry.mergeRestFloor(restSnap)
            if (merged == st.telemetry) st else st.copy(telemetry = merged)
        }
    }

    private fun recordLiveSessionTelemetryEvent(
        type: String,
        text: String?,
        toolName: String?,
        sessionId: String?,
        payload: kotlinx.serialization.json.JsonObject?,
    ) {
        val rawSid = sessionId?.trim().orEmpty()
        if (rawSid.isEmpty()) return
        val storedSid = client?.storedSessionId(rawSid)?.takeIf { it.isNotBlank() } ?: rawSid
        val prev = _liveTelemetryBySession.value[storedSid]
            ?: _liveTelemetryBySession.value[rawSid]
            ?: com.hermes.mobile.data.SessionTelemetrySnapshot()
        val updated = when (type) {
            "session.usage", "session.info" ->
                com.hermes.mobile.data.SessionTelemetryParser.fromWsPayload(payload, prev) ?: return
            "thinking.delta", "reasoning.delta" -> {
                if (prev.livePhase == com.hermes.mobile.data.LiveTurnPhase.Thinking) return
                prev.copy(
                    livePhase = com.hermes.mobile.data.LiveTurnPhase.Thinking,
                    activeOperation = tr("Düşünüyor…", "Thinking…"),
                )
            }
            "tool.generating", "tool.progress" -> {
                val op = com.hermes.mobile.data.SessionTelemetryParser.summarizeToolOperation(toolName, payload, text)
                    ?: toolName ?: prev.activeOperation
                prev.copy(
                    livePhase = com.hermes.mobile.data.LiveTurnPhase.ToolRunning,
                    activeOperation = op,
                )
            }
            "tool.start" -> {
                val op = com.hermes.mobile.data.SessionTelemetryParser.summarizeToolOperation(toolName, payload, text)
                    ?: toolName ?: "araç"
                prev.copy(
                    toolCallCount = prev.toolCallCount + 1,
                    livePhase = com.hermes.mobile.data.LiveTurnPhase.ToolRunning,
                    activeOperation = op,
                )
            }
            "tool.complete", "tool.error" -> prev.copy(
                livePhase = com.hermes.mobile.data.LiveTurnPhase.Idle,
                activeOperation = null,
            )
            "message.start", "message.delta" -> {
                if (prev.livePhase == com.hermes.mobile.data.LiveTurnPhase.Streaming && prev.activeOperation == null) return
                prev.copy(
                    livePhase = com.hermes.mobile.data.LiveTurnPhase.Streaming,
                    activeOperation = null,
                )
            }
            "message.complete" -> {
                val withUsage = com.hermes.mobile.data.SessionTelemetryParser.fromWsPayload(payload, prev) ?: prev
                withUsage.copy(
                    livePhase = com.hermes.mobile.data.LiveTurnPhase.Idle,
                    activeOperation = null,
                    serverActivityDescription = null,
                )
            }
            "error" -> prev.copy(
                livePhase = com.hermes.mobile.data.LiveTurnPhase.Idle,
                activeOperation = null,
            )
            else -> return
        }
        if (updated == prev) return
        _liveTelemetryBySession.update { map ->
            val next = LinkedHashMap(map)
            next[storedSid] = updated
            if (rawSid != storedSid) next[rawSid] = updated
            next
        }
    }

    /** Ekranda açık olmayan sohbetin onayı: Bugün listesi, rozet ve bildirim için merkeze düşer. */
    private fun handleForeignApproval(
        type: String,
        text: String?,
        toolName: String?,
        sessionId: String?,
        payload: kotlinx.serialization.json.JsonObject?,
    ) {
        when (type) {
            "approval.request", "sudo.request" -> {
                val entry = ApprovalCenter.submitFromEvent(
                    type = type,
                    sessionId = sessionId,
                    sessionTitle = ApprovalCenter.titleFor(sessionId),
                    text = text,
                    toolName = toolName,
                    payload = payload,
                    createdAt = System.currentTimeMillis(),
                )
                if (entry.decision == com.hermes.mobile.data.ApprovalDecision.Pending) {
                    Notifier.approvalRequest(getApplication(), entry, profile?.id)
                }
            }
            "approval.settled" -> {
                val promptId = (payload?.get("prompt_id") as? kotlinx.serialization.json.JsonPrimitive)?.content ?: return
                val ids = ApprovalCenter.entries.value.filter { it.promptId == promptId }.map { it.id }
                if (ApprovalCenter.settleByPrompt(promptId)) ids.forEach { Notifier.cancelApproval(getApplication(), it) }
            }
        }
    }

    private fun handleEvent(
        type: String,
        text: String?,
        toolName: String?,
        sessionId: String? = null,
        // K18B-G3: approval.request/sudo.request payload alanları (description,
        // command, prompt_id) — GatewayEvent.payload köprülenir.
        payload: kotlinx.serialization.json.JsonObject? = null,
    ) {
        if (isFromInvisibleSession(sessionId)) return
        recordLiveSessionTelemetryEvent(type, text, toolName, sessionId, payload)
        if (auxiliaryTitleFailure(type, text)) {
            DiagLog.w("title", "Başlık yardımcı işlemi tamamlanamadı; sohbet yanıtı korunuyor")
            _state.update { current ->
                if (current.topic.isNotBlank()) current else current.copy(topic =
                    current.items.filterIsInstance<ChatItem.User>().firstOrNull()?.text?.lineSequence()?.firstOrNull()?.take(60).orEmpty())
            }
            return
        }
        // V5-2 madde 6: başka oturumdan gelen TAMAMLANMIŞ mesajlar (cron,
        // Telegram, CLI konuşmaları) sohbet akışına KARIŞMAZ — bildirim
        // kutusuna tür sınıflandırmasıyla düşer. Akış parçaları (delta) zaten
        // yalnız aktif oturumda anlam taşır; onlar sessizce atılır.
        if (type == "message.complete" &&
            isForeignSession(sessionId, _state.value.sessionId, _state.value.storedSessionId)
        ) {
            val body = text.orEmpty().trim()
            if (body.isNotBlank()) {
                val kind = classifyNoticeKind(null, "", body)
                Notifier.agentMessage(
                    getApplication(),
                    title = when (kind) {
                        NoticeKind.CRON -> tr("Zamanlanmış görev", "Scheduled job")
                        NoticeKind.SYSTEM -> tr("Sistem bildirimi", "System notice")
                        else -> tr("Başka oturum", "Another session")
                    },
                    text = body,
                    kind = kind,
                    sessionId = sessionId,
                    profileId = profile?.id,
                    id = foreignNoticeId(sessionId, body),
                )
            }
            return
        }
        // K12b: oturum izolasyonu — gateway aynı sokete birden çok oturumun
        // olayını `session_id` etiketiyle basar (activate aboneleri yerinden
        // etmez). Etiketi yok saymak bir sohbetin yanıtını DİĞER sohbete
        // döküyordu; etiketli olay yalnız aktif sohbetin oturumundan geçer.
        if (isForeignSession(sessionId, _state.value.sessionId, _state.value.storedSessionId)) {
            // Onaylar istisna: ajan seni bekliyorsa hangi sohbet açık olursa olsun görünür.
            handleForeignApproval(type, text, toolName, sessionId, payload)
            return
        }
        if (type.startsWith("subagent.")) {
            subagentRevision++
            _state.update { it.copy(subagents = com.hermes.mobile.data.mergeSubagentActivity(it.subagents, type, payload)) }
            return
        }
        when (type) {
            "session.usage" -> {
                _state.update { st ->
                    val merged = com.hermes.mobile.data.SessionTelemetryParser.fromWsPayload(payload, st.telemetry)
                        ?: return@update st
                    st.copy(telemetry = merged)
                }
            }

            "session.info" -> {
                val snap = com.hermes.mobile.data.parseSessionModelSnapshot(payload)
                _state.update { st ->
                    val nextTelem = com.hermes.mobile.data.SessionTelemetryParser.fromWsPayload(payload, st.telemetry)
                        ?: st.telemetry
                    st.copy(
                        currentModel = snap?.model?.takeIf { it.isNotBlank() } ?: st.currentModel,
                        currentProvider = snap?.provider?.takeIf { it.isNotBlank() } ?: st.currentProvider,
                        telemetry = nextTelem,
                    )
                }
                snap?.reasoningEffort?.takeIf { it.isNotBlank() }?.let { eff ->
                    _reasoningStatus.value = ReasoningStatus(eff, _reasoningStatus.value.displayOn)
                }
            }

            "message.start" -> {
                // Yeni yanıt: saat sıfırdan başlar, göstergenin donmuş hali düşer.
                streamMeter.reset()
                _speed.value = null
                streamingKey = nextKey("a")
                _state.update {
                    it.copy(
                        items = it.items + ChatItem.Assistant(streamingKey!!, "", streaming = true),
                        agentBusy = true,
                        telemetry = it.telemetry.copy(
                            livePhase = com.hermes.mobile.data.LiveTurnPhase.Streaming,
                            activeOperation = null,
                        ),
                    )
                }
            }

            "message.delta" -> {
                // Yanıtın ilk parçası: canlı düşünce bloğu kapanır (katlanır),
                // hız aynı StreamMeter'da kesintisiz sürer.
                sealLiveThinking()
                if (_state.value.telemetry.livePhase != com.hermes.mobile.data.LiveTurnPhase.Streaming ||
                    _state.value.telemetry.activeOperation != null
                ) {
                    _state.update { st ->
                        st.copy(
                            telemetry = st.telemetry.copy(
                                livePhase = com.hermes.mobile.data.LiveTurnPhase.Streaming,
                                activeOperation = null,
                            ),
                        )
                    }
                }
                appendToStream(text.orEmpty())
            }

            "message.complete" -> {
                // Hız göstergesi burada DONAR: son anlık değer ekranda kalır,
                // UI 600 ms sönüşle kaldırır (ChatScreen tarafında).
                val frozenSpeed = streamMeter.finish(System.nanoTime())
                if (frozenSpeed.active) _speed.value = frozenSpeed
                val key = streamingKey
                streamingKey = null
                thinkingKey = null
                var spoken = ""
                _state.update { st ->
                    val settled = settleAssistantText(st.items, key, text, nextKey("a"))
                    spoken = settled.second
                    val mergedUsage = com.hermes.mobile.data.SessionTelemetryParser.fromWsPayload(payload, st.telemetry)
                        ?: st.telemetry
                    val finalTelem = mergedUsage.copy(
                        livePhase = com.hermes.mobile.data.LiveTurnPhase.Idle,
                        activeOperation = null,
                        serverActivityDescription = null,
                    )
                    st.copy(
                        items = settled.first,
                        agentBusy = false,
                        statusLine = null,
                        steerQueued = false,
                        telemetry = finalTelem,
                    )
                }
                // JARVIS-2 (tur24): döngü WaitReply'de ise yanıt ONA gider —
                // okuma + altyazı + (okuma bitince) otomatik dinleme döngü
                // içinde çözülür. Tek ses yolu: çift eşzamanlı TTS engellenir.
                if (jarvisLoop.state.value.phase == JarvisLoopLogic.Phase.WaitReply) {
                    addCaption(JarvisLoopLogic.Caption("agent", spoken))
                    jarvisLoop.onAgentReply(spoken)
                } else if (_state.value.handsFree && spoken.isNotBlank()) {
                    voice.speak(spoken)
                } else if (
                    AssistantModeLogic.shouldAutoRead(
                        assistantMode = _state.value.assistantMode,
                        settingOn = assistantAutoRead,
                        reply = spoken,
                    )
                ) {
                    voiceMsg.speak(key.orEmpty(), spoken)
                }
                // Kullanıcı uygulamadan çıktıysa yanıtı bildirim olarak göster.
                if (spoken.isNotBlank()) {
                    Notifier.agentReply(
                        getApplication(),
                        spoken,
                        sessionId = _state.value.sessionId,
                        profileId = profile?.id,
                        title = _state.value.topic.orEmpty(),
                    )
                }
            }

            "thinking.delta", "reasoning.delta" -> {
                if (_state.value.telemetry.livePhase != com.hermes.mobile.data.LiveTurnPhase.Thinking) {
                    _state.update { st ->
                        st.copy(
                            telemetry = st.telemetry.copy(
                                livePhase = com.hermes.mobile.data.LiveTurnPhase.Thinking,
                                activeOperation = tr("Düşünüyor…", "Thinking…"),
                            ),
                        )
                    }
                }
                appendToThinking(text.orEmpty())
            }

            "status.update" -> _state.update { st ->
                val message = text?.takeIf { it.isNotBlank() }
                val duplicate = (st.items.lastOrNull() as? ChatItem.Notice)?.text == message
                st.copy(statusLine = text, items = if (message == null || duplicate) st.items
                    else st.items + ChatItem.Notice(nextKey("status"), message))
            }

            "tool.generating" -> _state.update { st ->
                val op = com.hermes.mobile.data.SessionTelemetryParser.summarizeToolOperation(toolName, payload, text)
                    ?: toolName
                st.copy(
                    agentBusy = true,
                    telemetry = st.telemetry.copy(
                        livePhase = com.hermes.mobile.data.LiveTurnPhase.ToolRunning,
                        activeOperation = op,
                    ),
                )
            }

            "tool.progress" -> _state.update { st ->
                val op = com.hermes.mobile.data.SessionTelemetryParser.summarizeToolOperation(toolName, payload, text)
                    ?: st.telemetry.activeOperation
                st.copy(
                    telemetry = st.telemetry.copy(
                        livePhase = com.hermes.mobile.data.LiveTurnPhase.ToolRunning,
                        activeOperation = op,
                    ),
                )
            }

            "tool.start" -> {
                // Araç çalışmaya başladı: canlı düşünce bloğu dışarıda kapatılır (iç içe _state.update CAS mutasyonu yok).
                sealLiveThinking()
                val opSummary = com.hermes.mobile.data.SessionTelemetryParser.summarizeToolOperation(toolName, payload, text)
                    ?: (toolName ?: "araç")
                _state.update {
                    it.copy(
                        items = it.items + ChatItem.Tool(
                            nextKey("t"),
                            toolName ?: "araç",
                            ToolState.Running,
                            detail = text,
                        ),
                        agentBusy = true,
                        telemetry = it.telemetry.copy(
                            toolCallCount = it.telemetry.toolCallCount + 1,
                            livePhase = com.hermes.mobile.data.LiveTurnPhase.ToolRunning,
                            activeOperation = opSummary,
                        ),
                    )
                }
            }

            "tool.complete" -> updateLastTool(toolName, ToolState.Done, text)
            "tool.error" -> updateLastTool(toolName, ToolState.Failed, text)

            "error" -> {
                streamingKey = null
                // Akış hatayla kesildi: ölçer donsun, UI sönüşle kaldırsın.
                streamMeter.reset()
                _speed.value = null
                sealLiveThinking()
                val errText = text ?: "Ajan hatası"
                _state.update {
                    it.copy(
                        items = it.items + ChatItem.Notice(
                            nextKey("n"),
                            errText,
                            isError = true,
                        ),
                        agentBusy = false,
                        telemetry = it.telemetry.copy(
                            livePhase = com.hermes.mobile.data.LiveTurnPhase.Idle,
                            activeOperation = null,
                        ),
                    )
                }
                if (jarvisLoop.state.value.phase == JarvisLoopLogic.Phase.WaitReply) {
                    jarvisLoop.onAgentReply(errText)
                }
            }

            // Telegram'da bunlar inline düğmeyle yanıtlanıyor; burada da
            // onayla/reddet düğmeleri gösterilir (`/approve`, `/deny`).
            // K18B-G3: aynı istek MERKEZİ onay kutusuna da düşer — kart ile
            // kutu aynı kaydı paylaşır (id ortak), çift cevap engellenir.
            "approval.request", "sudo.request" -> {
                val entry = ApprovalCenter.submitFromEvent(
                    type = type,
                    sessionId = sessionId,
                    // D-05: ham süreç içi id etiket OLMAZ — konu yoksa "Sohbet".
                    sessionTitle = _state.value.topic.ifBlank { tr("Sohbet", "Chat") },
                    text = text,
                    toolName = toolName,
                    payload = payload,
                    createdAt = System.currentTimeMillis(),
                )
                Notifier.approvalRequest(getApplication(), entry, profile?.id)
                _state.update {
                    it.copy(
                        // Yeniden teslim: ApprovalCenter aynı promptId için MEVCUT
                        // entry'yi (aynı id) döndürür — kartı koşulsuz eklemek keyed
                        // listede duplicate-key çökmesidir (K18B-G3 denetim koşulu).
                        items = mergeApprovalCard(
                            it.items,
                            entry,
                            isSudo = type == "sudo.request",
                        ),
                        agentBusy = false,
                    )
                }
            }

            // K18B-G3: başka kanaldan (Telegram/TUI) yanıtlandı — merkezi
            // kutudaki kayıt ve sohbet kartı birlikte kapanır.
            "approval.settled" -> {
                val promptId = (payload?.get("prompt_id") as? kotlinx.serialization.json.JsonPrimitive)
                    ?.content?.takeIf { it.isNotBlank() }
                val matchingIds = if (promptId != null) {
                    ApprovalCenter.entries.value.filter { it.promptId == promptId }.map { it.id }
                } else emptyList()
                if (promptId != null && ApprovalCenter.settleByPrompt(promptId)) {
                    matchingIds.forEach { Notifier.cancelApproval(getApplication(), it) }
                    _state.update {
                        it.copy(
                            items = it.items.map { item ->
                                if (item is ChatItem.Approval &&
                                    item.promptId == promptId && item.answered == null
                                ) {
                                    item.copy(answered = tr("Başka kanaldan yanıtlandı", "Answered elsewhere"))
                                } else item
                            }
                        )
                    }
                }
            }

            "clarify.request" -> {
                val prompt = com.hermes.mobile.data.parseClarifyPrompt(payload, text)
                _state.update {
                    it.copy(
                        items = if (prompt == null) it.items + ChatItem.Notice(
                            nextKey("n"),
                            text ?: "Ajan ek bilgi istiyor — yanıtı yazıp gönderin",
                        ) else if (it.items.any { item -> item is ChatItem.Clarify && item.prompt.promptId == prompt.promptId }) {
                            it.items // yeniden teslim: aynı kart ikinci kez eklenmez (keyed liste)
                        } else it.items + ChatItem.Clarify("q:${prompt.promptId}", prompt, sessionId = sessionId),
                        agentBusy = false,
                    )
                }
            }

            "clarify.settled" -> {
                val promptId = (payload?.get("prompt_id") as? kotlinx.serialization.json.JsonPrimitive)?.content
                if (!promptId.isNullOrBlank()) _state.update {
                    it.copy(items = it.items.map { item ->
                        if (item is ChatItem.Clarify && item.prompt.promptId == promptId && item.answered == null)
                            item.copy(answered = tr("Yanıtlandı", "Answered"), sending = false)
                        else item
                    })
                }
            }

            "secret.request" -> _state.update {
                it.copy(
                    items = it.items + ChatItem.Notice(
                        nextKey("n"),
                        text ?: "Ajan ek bilgi istiyor — yanıtı yazıp gönderin",
                    ),
                    agentBusy = false,
                )
            }
        }
    }

    private fun appendToStream(chunk: String) {
        if (chunk.isEmpty()) return
        streamMeter.delta(chunk, System.nanoTime(), StreamMeter.PHASE_WRITING)
            ?.let { _speed.value = it }

        val key = streamingKey ?: nextKey("a").also { newKey ->
            streamingKey = newKey
            _state.update {
                it.copy(items = it.items + ChatItem.Assistant(newKey, "", streaming = true))
            }
        }
        _state.update { st ->
            st.copy(
                items = st.items.map { item ->
                    if (item is ChatItem.Assistant && item.key == key) {
                        item.copy(text = item.text + chunk)
                    } else item
                }
            )
        }
    }

    private fun appendToThinking(chunk: String) {
        if (chunk.isEmpty()) return
        // Düşünme fazı da aynı StreamMeter'ı besler: kaynak farksız, tek hız
        // sayacı hem thinking.delta hem message.delta ile akar; faz geçişinde
        // reset yok, meter akışı kendinden devam ettirir. Faz etiketi bu
        // çağrıların hangi fazda olduğunu bildiklerinden ViewModel'dedir.
        streamMeter.delta(chunk, System.nanoTime(), StreamMeter.PHASE_THINKING)
            ?.let { _speed.value = it }
        val key = thinkingKey ?: nextKey("th").also { newKey ->
            thinkingKey = newKey
            _state.update {
                it.copy(items = it.items + ChatItem.Thinking(newKey, "", live = true))
            }
        }
        _state.update { st ->
            st.copy(
                items = st.items.map { item ->
                    if (item is ChatItem.Thinking && item.key == key) {
                        // Mevcut canlı öğeye ekleniyor — live=true kalır.
                        item.copy(text = item.text + chunk, live = true)
                    } else item
                }
            )
        }
    }

    /**
     * Canlı düşünce bloğunu kapatır: [live] = false + thinkingKey sıfırlanır.
     *
     * Çağrı noktaları: ilk `message.delta` (yanıt başladı), `tool.start`
     * (araç çalıştı) ve `message.complete`/hata (akış bitti). Kapatılan blok
     * katlanır; sonraki `thinking.delta` yeni bir canlı öğe açar.
     */
    private fun sealLiveThinking() {
        val key = thinkingKey ?: return
        thinkingKey = null
        _state.update { st ->
            st.copy(
                items = st.items.map { item ->
                    if (item is ChatItem.Thinking && item.key == key) {
                        item.copy(live = false)
                    } else item
                }
            )
        }
    }

    private fun updateLastTool(name: String?, newState: ToolState, detail: String? = null) {
        _state.update { st ->
            val idx = st.items.indexOfLast {
                it is ChatItem.Tool && it.state == ToolState.Running &&
                    (name == null || it.name == name)
            }
            if (idx < 0) {
                return@update st.copy(
                    telemetry = st.telemetry.copy(
                        livePhase = if (st.agentBusy) com.hermes.mobile.data.LiveTurnPhase.Thinking else com.hermes.mobile.data.LiveTurnPhase.Idle,
                        activeOperation = null,
                    ),
                )
            }
            val updated = st.items.toMutableList()
            val old = updated[idx] as ChatItem.Tool
            updated[idx] = old.copy(state = newState, detail = listOfNotNull(old.detail, detail).distinct().joinToString("\n\n").ifBlank { null })
            val stillRunning = updated.lastOrNull { it is ChatItem.Tool && it.state == ToolState.Running } as? ChatItem.Tool
            val nextTelem = if (stillRunning != null) {
                st.telemetry.copy(
                    livePhase = com.hermes.mobile.data.LiveTurnPhase.ToolRunning,
                    activeOperation = com.hermes.mobile.data.SessionTelemetryParser.summarizeToolOperation(
                        stillRunning.name,
                        null,
                        stillRunning.detail,
                    ) ?: stillRunning.name,
                )
            } else {
                st.telemetry.copy(
                    livePhase = if (st.agentBusy) com.hermes.mobile.data.LiveTurnPhase.Thinking else com.hermes.mobile.data.LiveTurnPhase.Idle,
                    activeOperation = null,
                )
            }
            st.copy(items = updated, telemetry = nextTelem)
        }
    }

    override fun onCleared() {
        runCatching { jarvisLoop.stop("cleared") }
        runCatching { Notifier.jarvisListening(getApplication(), false) }
        runCatching { voiceMsg.stopSpeaking() }
        runCatching { voiceRecorder.cancel() }
        runCatching { voicePlayer.stop() }
        runCatching { localTtsEngine.release() }
        runCatching { AwaitReplyService.stop(getApplication()) }
        voice.release()
        teardown()
        super.onCleared()
    }
}
