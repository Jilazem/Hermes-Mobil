package com.hermes.mobile

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.hermes.mobile.data.DiagLog
import com.hermes.mobile.data.GatewayWsClient
import com.hermes.mobile.data.LiveSession
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class LiveState(
    val profileId: String? = null,
    val sessions: List<LiveSession> = emptyList(),
    val loading: Boolean = false,
    val error: String? = null,
    val notice: String? = null,
    /** Müdahale sayfası açık olan oturum. */
    val intervening: LiveSession? = null,
    /** Tur-19 FR-002: mini composer (hızlı yanıt) hedefi — intervening'den ayrı. */
    val quickReply: LiveSession? = null,
    val sending: Boolean = false,
    /**
     * `session.active_list` en az bir kez BAŞARIYLA geldi mi (tur-8).
     *
     * Ray "sunucuda görülmüş ama artık yok" hükmünü yalnız bu bayrak true
     * iken verir: ağ sarsıntısında liste boş/eksik gelirse açık oturumlar
     * ray'dan düşmesin (tur-7'de emülatör ağında yaşandı).
     */
    val fetched: Boolean = false,
)

/** Müdahale biçimi — sunucudaki iki ayrı RPC'ye karşılık gelir. */
enum class InterventionKind {
    /** `session.steer` — turu kesmeden ekle. */
    Add,

    /** `session.redirect` — süren turu yönlendir. */
    Redirect,
}

/**
 * Canlı oturumlar — Hermes'in en ayırt edici yeteneği.
 *
 * `session.active_list` gateway sürecinde bellekte ajanı olan oturumları döner:
 * Telegram'dan gelen bir mesaj, gece çalışan bir cron, açık bir CLI/TUI oturumu.
 * Bunlara telefondan müdahale edilebilir — turu kesmeden metin eklenebilir
 * (`steer`), süren tur yönlendirilebilir (`redirect`) ya da durdurulabilir.
 *
 * Bu ViewModel WS istemcisini `ChatViewModel` ile paylaşmaz; bağlayıcı
 * `MainActivity` aynı profil için tekil istemciyi geçirir.
 */
class LiveSessionsViewModel(app: Application) : AndroidViewModel(app) {

    private val _state = MutableStateFlow(LiveState())
    val state: StateFlow<LiveState> = _state.asStateFlow()

    private var client: GatewayWsClient? = null
    private var pollJob: Job? = null

    fun bind(gw: GatewayWsClient?, profileId: String? = null) {
        if (gw === client) return
        client = gw
        pollJob?.cancel()
        _state.value = LiveState(profileId = profileId)
        if (gw == null) {
            _state.value = LiveState()
            return
        }
        refresh()
        // Çalışan oturumların durumu hızlı değişiyor; 6 saniyede bir tazele.
        pollJob = viewModelScope.launch {
            while (true) {
                delay(6_000)
                if (_state.value.intervening == null && _state.value.quickReply == null) refresh(quiet = true)
            }
        }
    }

    fun refresh(quiet: Boolean = false) {
        val gw = client ?: return
        viewModelScope.launch {
            if (!quiet) _state.update { it.copy(loading = true, error = null) }
            runCatching { gw.activeSessions() }
                .onSuccess { list ->
                    if (gw !== client) return@onSuccess
                    // Tur-2 K3(b): yeniden bağlanmada gateway aynı oturumu iki
                    // süreç içi kayıtla bırakabiliyor — LazyColumn key={id}
                    // çakışması FATAL. liveFeed() dbId'de ayıklıyor; bu ekran
                    // ham id kullanıyor, burada süz.
                    val distinct = list.distinctBy { it.id }
                    if (distinct.size != list.size) {
                        DiagLog.w("live", "active_list tekrarli: ${list.size} -> ${distinct.size}")
                    }
                    _state.update {
                        it.copy(sessions = distinct, loading = false, error = null, fetched = true)
                    }
                    syncApprovals(gw, distinct)
                }
                .onFailure { e ->
                    if (gw !== client) return@onFailure
                    _state.update {
                        it.copy(loading = false, error = e.message ?: "Canlı oturumlar alınamadı")
                    }
                }
        }
    }

    /**
     * Sunucuda "bekliyor" görünen her oturumun onaylarını merkeze alır. Uygulama
     * kapalıyken gelen ya da hiç açılmamış bir sohbette bekleyen onay da böyle görünür.
     */
    private suspend fun syncApprovals(gw: GatewayWsClient, sessions: List<LiveSession>) {
        com.hermes.mobile.data.ApprovalCenter.sessionTitles =
            com.hermes.mobile.data.ApprovalCenter.sessionTitles +
                sessions.filter { it.title.isNotBlank() }.flatMap { listOf(it.id to it.title, it.dbId to it.title) }
        val center = com.hermes.mobile.data.ApprovalCenter
        val now = System.currentTimeMillis()
        sessions.filter { it.isWaiting }.forEach { session ->
            val waiting = runCatching { gw.pendingApprovals(session.id) }
                .onFailure {
                    if (it is kotlinx.coroutines.CancellationException) throw it
                    DiagLog.d("approval", "bekleyen onaylar okunamadı: ${it.message}")
                }
                .getOrNull() ?: return@forEach
            if (gw !== client) return
            waiting.forEach { item ->
                val known = center.entries.value.any { it.promptId == item.promptId }
                if (known) return@forEach
                val entry = center.submit(
                    sessionId = session.id,
                    sessionTitle = center.titleFor(session.id),
                    request = item.description.ifBlank { "Ajan bir komut için onay istiyor" },
                    tool = item.command.substringBefore(' ').takeIf { it.isNotBlank() },
                    argsSummary = item.command.substringAfter(' ', "").trim().take(140).takeIf { it.isNotBlank() },
                    promptId = item.promptId,
                    createdAt = now,
                )
                com.hermes.mobile.data.Notifier.approvalRequest(getApplication(), entry, _state.value.profileId)
            }
            closeStale(session.id, waiting.mapTo(HashSet()) { it.promptId }, now)
        }
        val waitingIds = sessions.filter { it.isWaiting }.flatMap { listOf(it.id, it.dbId) }.toSet()
        center.pending().mapNotNull { it.sessionId }.distinct().filter { it !in waitingIds }
            .forEach { closeStale(it, emptySet(), now) }
    }

    private fun closeStale(sessionId: String, live: Set<String>, now: Long) {
        com.hermes.mobile.data.ApprovalCenter.reconcile(sessionId, live, now)
            .forEach { com.hermes.mobile.data.Notifier.cancelApproval(getApplication(), it) }
    }

    fun openIntervention(session: LiveSession) {
        _state.update { it.copy(intervening = session) }
    }

    fun closeIntervention() {
        _state.update { it.copy(intervening = null) }
    }

    /**
     * Tur-19 FR-002: hızlı yanıt hedefi — çekmece akışından açılan mini
     * composer. Eski müdahale diyaloğundan AYRIZ (ikisi aynı anda açık olursa
     * sending bayrağı çakışırdı); arayüz aynı anda birini açık tutar.
     */
    fun openQuickReply(session: LiveSession) {
        _state.update { it.copy(quickReply = session) }
    }

    fun clearQuickReply() {
        _state.update { it.copy(quickReply = null) }
    }

    /**
     * Oturuma müdahale eder.
     *
     * `Redirect` ajan tarafından desteklenmiyorsa sunucu 4010 döner — bu durumda
     * sessizce `steer`e düşülür, çünkü kullanıcının niyeti her hâlükârda mesajı
     * ulaştırmak.
     */
    fun intervene(session: LiveSession, kind: InterventionKind, text: String) {
        val body = text.trim()
        if (body.isEmpty()) return
        // Bağlantı yokken sessizce dönmek hızlı yanıt sayfasını "Gönderiliyor"
        // fazında kilitli bırakıyordu (sending hiç true→false düşmüyordu).
        val gw = client ?: run {
            _state.update { it.copy(notice = "Bağlantı yok — mesaj gönderilemedi", quickReply = null) }
            return
        }

        viewModelScope.launch {
            _state.update { it.copy(sending = true) }
            val outcome = runCatching {
                // V5-1B: steer/redirect YALNIZ süren turda anlamlı. Boştaki
                // (Mac'te açık ama turu bitmiş) oturuma "ekle" isteği
                // `session.steer` ile `rejected` dönüyordu; doğru yol
                // saklı kimliği canlıya çevirip prompt.submit etmek.
                if (!session.canIntervene) {
                    gw.continueStoredSession(session.dbId, body) + " (devam)"
                } else when (kind) {
                    InterventionKind.Add -> gw.steer(session.id, body)
                    InterventionKind.Redirect -> gw.redirect(session.id, body)
                }
            }.recoverCatching { e ->
                if (kind == InterventionKind.Redirect &&
                    (e.message?.contains("4010") == true ||
                        e.message?.contains("does not support") == true)
                ) {
                    gw.steer(session.id, body) + " (yönlendirme desteklenmedi, eklendi)"
                } else throw e
            }

            outcome
                .onSuccess { status ->
                    _state.update {
                        it.copy(
                            sending = false,
                            intervening = null,
                            notice = when {
                                status.startsWith("queued") -> "Mesaj ajana iletildi"
                                status.startsWith("rejected") -> "Ajan şu an kabul etmedi"
                                else -> "Sonuç: $status"
                            },
                        )
                    }
                    refresh(quiet = true)
                }
                .onFailure { e ->
                    _state.update {
                        it.copy(sending = false, notice = e.message ?: "Müdahale başarısız")
                    }
                }
        }
    }

    fun interrupt(session: LiveSession) {
        val gw = client ?: return
        viewModelScope.launch {
            runCatching { gw.interrupt(session.id) }
                .onSuccess { _state.update { it.copy(notice = "Oturum durduruldu") } }
                .onFailure { e ->
                    _state.update { it.copy(notice = e.message ?: "Durdurulamadı") }
                }
            refresh(quiet = true)
        }
    }

    fun clearNotice() = _state.update { it.copy(notice = null) }
}
