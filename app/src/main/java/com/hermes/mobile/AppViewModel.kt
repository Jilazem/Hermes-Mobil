package com.hermes.mobile

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.hermes.mobile.data.GatewayWsClient
import com.hermes.mobile.data.HermesClient
import com.hermes.mobile.data.HermesProfile
import com.hermes.mobile.data.HermesSession
import com.hermes.mobile.data.HermesStatus
import com.hermes.mobile.data.ProbeResult
import com.hermes.mobile.data.BotRosterStore
import com.hermes.mobile.data.SavedPrompt
import com.hermes.mobile.data.SavedPromptsStore
import com.hermes.mobile.data.ProfilYedekBayraklari
import com.hermes.mobile.data.YedekDosya
import com.hermes.mobile.data.YedekMantik
import com.hermes.mobile.data.YedekModu
import com.hermes.mobile.data.ServerProfile
import com.hermes.mobile.data.ServerProfileStore
import com.hermes.mobile.data.SessionFlags
import com.hermes.mobile.data.SessionFlagsStore
import com.hermes.mobile.data.SettingsStore
import com.hermes.mobile.data.SessionMessage
import com.hermes.mobile.data.SystemStats
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import com.hermes.mobile.data.SessionCache
import com.hermes.mobile.data.SessionDeleteLogic
import com.hermes.mobile.data.SessionMergeState
import com.hermes.mobile.data.mergeSecilebilirMi

data class SessionDetailState(
    val sessionId: String = "",
    val session: HermesSession? = null,
    val messages: List<SessionMessage> = emptyList(),
    val loading: Boolean = true,
    val error: String? = null,
)

data class AppState(
    val profiles: List<ServerProfile> = emptyList(),
    val activeId: String? = null,
    val probes: Map<String, ProbeResult> = emptyMap(),
    val status: HermesStatus? = null,
    val stats: SystemStats? = null,
    val sessions: List<HermesSession> = emptyList(),
    /**
     * Liste sunucudan degil yerel onbellekten geliyorsa, alindigi an
     * (epoch ms). Bayat veriyi bayat oldugunu soylemeden gostermek,
     * hic gostermemekten daha kotu olurdu.
     */
    val sessionsCachedAt: Long? = null,
    val loading: Boolean = false,
    val error: String? = null,
    /**
     * Sabitle / arşivle / sil / yeniden adlandır bayrakları. Sunucuda mutation
     * ucu olmadığı için istemci-taraflı; polling listeyi ezse de bunlar kalır
     * (detay: SessionFlagsStore).
     */
    val flags: SessionFlags = SessionFlags(),
    /**
     * Cron iş id → iş adı. `cron_<hash>_<tarih>` oturumlarını okunabilir
     * isimlendirmek için; çekilemezse boş harita — liste yine çalışır.
     */
    val cronNames: Map<String, String> = emptyMap(),
    /** Pull-to-refresh spinner'ı — polling'in `loading`'ından ayrı bayrak. */
    val pullRefreshing: Boolean = false,
    /** Tek seferlik işlem bildirimi (ad değiştirme / silme yerel yedeği) — liste yükleme hatasını (`error`) kirletmez. */
    val actionNotice: String? = null,
) {
    val active: ServerProfile? get() = profiles.firstOrNull { it.id == activeId } ?: profiles.firstOrNull()
    val activeProbe: ProbeResult? get() = active?.let { probes[it.id] }
    val isConnected: Boolean get() = activeProbe is ProbeResult.Ok
}

class AppViewModel(app: Application) : AndroidViewModel(app) {

    /** Cevrimdisi oturum listesi -- ayrintisi SessionCache'te. */
    private val sessionCache = SessionCache(app)

    /** Sabitle/arşivle/gizle/yeniden adlandır bayrakları — SessionCache kalıbı. */
    private val flagsStore = SessionFlagsStore(app)

    /** Kayıtlı promptlar — SavedPromptsStore (SessionFlagsStore kalıbı, cihazda). */
    private val promptsStore = SavedPromptsStore(app)

    /** K22 — kalıcı bot kimlikleri: yedekleme toplama/geri yükleme için. */
    private val botStore = BotRosterStore(app)

    private val _savedPrompts = MutableStateFlow<List<SavedPrompt>>(emptyList())
    val savedPrompts: StateFlow<List<SavedPrompt>> = _savedPrompts.asStateFlow()

    /** K13c: birleştirme akışının durumu — çekmece toplar (içerik inmez). */
    private val _mergeDurum = MutableStateFlow(SessionMergeState())
    val mergeDurum: StateFlow<SessionMergeState> = _mergeDurum.asStateFlow()

    init {
        // Depo küçük; açılışta bir kez diskten okunur, sonrası mutasyonlarla gelir.
        _savedPrompts.value = promptsStore.yukle()
    }

    fun kaydetPrompt(etiket: String, metin: String): SavedPrompt {
        val p = promptsStore.kaydet(etiket, metin)
        _savedPrompts.value = promptsStore.yukle()
        return p
    }

    fun guncellePrompt(id: String, etiket: String, metin: String) {
        promptsStore.guncelle(id, etiket, metin)
        _savedPrompts.value = promptsStore.yukle()
    }

    fun silPrompt(id: String) {
        promptsStore.sil(id)
        _savedPrompts.value = promptsStore.yukle()
    }

    private val store = ServerProfileStore(app)

    val settingsStore = SettingsStore(app)
    private val _state = MutableStateFlow(AppState())
    val state: StateFlow<AppState> = _state.asStateFlow()

    private var pollJob: Job? = null

    private val _profiles = MutableStateFlow<List<HermesProfile>>(emptyList())
    val profiles: StateFlow<List<HermesProfile>> = _profiles.asStateFlow()

    private val _activeProfile = MutableStateFlow("")
    val activeProfile: StateFlow<String> = _activeProfile.asStateFlow()

    private val _profilesLoading = MutableStateFlow(false)
    val profilesLoading: StateFlow<Boolean> = _profilesLoading.asStateFlow()

    /** FR-002: profil yüklemesi hatası (ör. "HTTP 502 · /api/profiles") —
     *  Sheet'te gösterilir; boş liste sessizce "profil yok" gibi görünmez. */
    private val _profilesError = MutableStateFlow<String?>(null)
    val profilesError: StateFlow<String?> = _profilesError.asStateFlow()

    fun loadProfiles() {
        val p = _state.value.active ?: return
        viewModelScope.launch {
            _profilesLoading.value = true
            _profilesError.value = null
            val client = HermesClient(p)
            runCatching { client.profiles() }
                .onSuccess { _profiles.value = it }
                .onFailure { e -> _profilesError.value = e.message ?: "Profiller yüklenemedi" }
            runCatching { client.activeProfile() }
                .onSuccess { _activeProfile.value = it.active.ifBlank { it.current } }
            _profilesLoading.value = false
        }
    }

    /** Profili hem yönetim yüzeyinde hem yeni oturumlarda etkin yapar. */
    fun selectHermesProfile(name: String, onApplied: (String) -> Unit) {
        val p = _state.value.active ?: return
        viewModelScope.launch {
            runCatching { HermesClient(p).setActiveProfile(name) }
                .onSuccess {
                    _activeProfile.value = name
                    onApplied(name)
                    loadActiveDetails()
                }
                .onFailure { e ->
                    _state.update { it.copy(error = e.message ?: "Profil değiştirilemedi") }
                }
        }
    }

    private val _detail = MutableStateFlow<SessionDetailState?>(null)
    val detail: StateFlow<SessionDetailState?> = _detail.asStateFlow()

    /**
     * Canlı oturumların geçmişi gateway belleğinde durur ve REST'te görünmez;
     * `LiveSessionsViewModel` ile aynı soket buraya da geçirilir.
     */
    private var gateway: GatewayWsClient? = null

    fun bindGateway(gw: GatewayWsClient?) {
        gateway = gw
    }

    /**
     * Oturum eylem menüsündeki `Durdur` / `Buda` eylemleri — slashExec
     * üzerinden `/stop` ve `/compress` gönderir. Gateway bağlı değilse
     * sessizce döner (sohbet tarafında da aynı kural).
     */
    fun stopSession(id: String) {
        runSlashOnSession(id, "/stop")
    }

    fun compressSession(id: String) {
        runSlashOnSession(id, "/compress")
    }

    private fun runSlashOnSession(id: String, command: String) {
        val gw = gateway ?: return
        viewModelScope.launch {
            runCatching { gw.slashExec(id, command) }
                .onSuccess {
                    // Durdurma/burada sonrası liste güncellemesi: sonlandırma
                    // zamanı değişmiş olabilir.
                    loadActiveDetails()
                }
        }
    }

    /** Bir oturumu açar ve mesaj dökümünü yükler. */
    fun openSession(session: HermesSession, liveId: String? = null) {
        // FR-001 + tur-4 (kusur C): detay başlığı `session.title`ı direkt
        // basıyordu; Telegram oturumlarında bir KİŞİ adı başlıkta kalıyordu.
        // Başlığı açılışta okunabilir zincirden (konu > sunucu başlığı > damga)
        // çöz ve displayName olarak giydir — ekranlar başlığı kendi üretmez.
        val resolved = com.hermes.mobile.ui.readableTitle(
            session, _state.value.flags, _state.value.cronNames,
        )
        val safe = session.copy(displayName = resolved)
        _detail.value = SessionDetailState(sessionId = safe.id, session = safe)
        val profile = _state.value.active ?: return
        viewModelScope.launch {
            runCatching {
                // Canlı oturumsa önce bellekteki geçmiş, yoksa veritabanı.
                val fromLive = liveId?.let { id ->
                    gateway?.let { gw -> runCatching { gw.sessionHistory(id) }.getOrNull() }
                }.orEmpty()
                fromLive.ifEmpty { HermesClient(profile).sessionMessages(session.id) }
            }
                .onSuccess { messages ->
                    _detail.update { current ->
                        if (current?.sessionId == safe.id) current.copy(messages = messages, loading = false) else current
                    }
                }
                .onFailure { e ->
                    _detail.update { current ->
                        if (current?.sessionId == safe.id) {
                            current.copy(loading = false, error = e.message ?: "Mesajlar okunamadı")
                        } else current
                    }
                }
        }
    }

    /** Yalnız id bilinen (canlı listeden gelen) bir oturumu açar. */
    fun openSessionById(id: String, title: String, liveId: String? = null) {
        openSession(HermesSession(id = id, displayName = title.ifBlank { null }), liveId)
    }

    fun closeSession() {
        _detail.value = null
    }

    init {
        seedDefaultProfileIfEmpty()
        reloadProfiles()
        refreshAll()
        startPolling()
    }

    /**
     * İlk açılışta the server profilini hazır getirir — token boş bırakılır,
     * kullanıcı QR okutarak veya elle girerek tamamlar.
     */
    private fun seedDefaultProfileIfEmpty() {
        if (store.list().isNotEmpty()) return
        // Ev ağı ve uzak adres koda yazılmaz: yerel derlemede ~/.gradle/gradle.properties
        // içindeki hermesDefaultLanUrl / hermesDefaultRemoteUrl ile gelir. İkisi de boşsa
        // hazır profil açılmaz; kullanıcı QR okutarak veya elle ekler.
        val lan = BuildConfig.DEFAULT_LAN_URL.trim()
        val remote = BuildConfig.DEFAULT_REMOTE_URL.trim()
        if (lan.isEmpty() && remote.isEmpty()) return
        val server = ServerProfile(
            name = "Hermes Mac",
            baseUrl = lan.ifEmpty { remote },
            remoteUrl = remote,
            token = "",
            note = "Token Ayarlar → Bağlantı'dan girilir.",
        )
        store.upsert(server)
        store.setActiveId(server.id)
    }

    private fun reloadProfiles() {
        _state.update { it.copy(profiles = store.list(), activeId = store.activeId()) }
        loadFlags()
    }

    /** Aktif profilin bayraklarını diskten geri yükler (profil değişince sıfırlanmaz). */
    private fun loadFlags() {
        val id = _state.value.active?.id ?: return
        _state.update { it.copy(flags = flagsStore.load(id)) }
    }

    /** Bir bayrak mutasyonunu diske yazar + state'e işler. */
    private fun mutateFlags(transform: (SessionFlags) -> SessionFlags) {
        val profileId = _state.value.active?.id ?: return
        val yeni = transform(_state.value.flags)
        flagsStore.save(profileId, yeni)
        _state.update { it.copy(flags = yeni) }
    }

    fun togglePin(id: String) = mutateFlags { f ->
        f.copy(pinned = if (id in f.pinned) f.pinned - id else f.pinned + id)
    }

    fun toggleFollow(id: String) {
        if (id.isBlank()) return
        mutateFlags { f -> f.copy(followed = if (id in f.followed) f.followed - id else f.followed + id) }
    }

    fun setArchived(id: String, archived: Boolean) = mutateFlags { f ->
        f.copy(archived = if (archived) f.archived + id else f.archived - id)
    }

    fun consumeActionNotice() {
        _state.update { if (it.actionNotice == null) it else it.copy(actionNotice = null) }
    }

    fun renameSession(id: String, title: String) {
        val temiz = title.trim().take(60)
        if (temiz.isEmpty()) return
        mutateFlags { f -> f.copy(renames = f.renames + (id to temiz)) }
        val profile = _state.value.active ?: return
        if (profile.token.isBlank()) return
        val knownRev = _state.value.sessions.firstOrNull { it.id == id }?.runtimeRevision
        viewModelScope.launch {
            val wsClient = com.hermes.mobile.data.GatewayLink.client
                ?.takeIf { it.connection.value is com.hermes.mobile.data.ConnectionState.Open }
            val wsOk = wsClient?.renameSessionRpc(id, temiz) == true
            val ok = wsOk || runCatching {
                HermesClient(profile).renameSession(id, temiz, expectedRevision = knownRev)
            }.onFailure { err ->
                if (err is kotlinx.coroutines.CancellationException) throw err
                com.hermes.mobile.data.DiagLog.w("session", "rename sunucuda başarısız: ${err.message?.take(120)}")
            }.isSuccess
            if (ok) {
                loadActiveDetails()
            } else {
                _state.update {
                    it.copy(
                        actionNotice = com.hermes.mobile.ui.tr(
                            "Ad sunucuda değiştirilemedi — yalnızca bu cihazda değişti",
                            "Rename failed on the server — changed on this device only",
                        ),
                    )
                }
            }
        }
    }

    /**
     * Oturumun gerçek mesaj geçmişini (`user` + `assistant`) sunucudan okuyup içerik odaklı
     * Türkçe bir başlık üretir ve hem telefona hem Mac sunucusuna kaydeder.
     */
    fun autoNameSessionFromContent(
        sessionId: String,
        fallbackTitle: String = "",
        onResolved: (String) -> Unit = {},
    ) {
        if (sessionId.isBlank()) return
        val profile = _state.value.active
        if (profile == null || profile.token.isBlank()) {
            val localGuess = com.hermes.mobile.ui.SmartSessionTitle.humanizeIfCryptic(fallbackTitle, null)
                ?: fallbackTitle.ifBlank { "Sohbet" }
            renameSession(sessionId, localGuess)
            onResolved(localGuess)
            return
        }
        viewModelScope.launch {
            val msgs = runCatching { HermesClient(profile).sessionMessages(sessionId) }.getOrDefault(emptyList())
            val generated = com.hermes.mobile.ui.SmartSessionTitle.summarizeTitleFromMessages(
                messages = msgs,
                fallbackTitle = fallbackTitle,
            ).trim().take(60)
            if (generated.isNotBlank()) {
                renameSession(sessionId, generated)
                onResolved(generated)
            }
        }
    }

    /**
     * K10c — onaylı sohbet silme. Önce sunucudaki oturum kaydı silinir
     * (DELETE /api/sessions/{id}); başarılıysa id'ye ait tüm yerel bayraklar
     * da temizlenir ve liste tazelenir. Sunucuya ulaşılamazsa eski davranış —
     * yalnız yerel gizleme — uygulanır ve kullanıcı hata bandıyla
     * bilgilendirilir (sessiz veri kaybı yok: silme YAPILMADIĞI söylenir).
     * Onay diyalogu SessionDrawer'dadır; burada otomatik (onaysız) silme yok.
     */
    fun deleteSession(id: String) {
        val profile = _state.value.active
        if (profile == null || profile.token.isBlank()) {
            mutateFlags { SessionDeleteLogic.flagsAfterLocalHide(it, id) }
            return
        }
        val knownRow = _state.value.sessions.firstOrNull { it.id == id }
        viewModelScope.launch {
            val wsClient = com.hermes.mobile.data.GatewayLink.client
                ?.takeIf { it.connection.value is com.hermes.mobile.data.ConnectionState.Open }
            val wsOk = wsClient?.deleteSessionRpc(id) == true
            val silindi = wsOk || runCatching {
                HermesClient(profile).deleteSession(
                    id = id,
                    expectedRevision = knownRow?.runtimeRevision,
                    expectedGeneration = knownRow?.runtimeGeneration,
                )
            }.onFailure { err ->
                if (err is kotlinx.coroutines.CancellationException) throw err
            }.isSuccess
            if (silindi) {
                mutateFlags { SessionDeleteLogic.flagsAfterServerDelete(it, id) }
                loadActiveDetails()
            } else {
                mutateFlags { SessionDeleteLogic.flagsAfterLocalHide(it, id) }
                _state.update {
                    it.copy(
                        actionNotice = com.hermes.mobile.ui.tr(
                            "Sunucudan silinemedi — oturum yalnızca bu cihazda gizlendi",
                            "Server delete failed — session hidden on this device only",
                        ),
                    )
                }
            }
        }
    }

    /** K21: sağa çekme ile yerel gizleme — 5 sn Geri Al bandıyla tamamen geri alınabilir. */
    fun hideSessionLocally(id: String) = mutateFlags {
        SessionDeleteLogic.flagsAfterLocalHide(it, id)
    }

    /** K21: yerel gizlemeyi geri al — hidden'dan çıkarır (sunucuya gitmez). */
    fun restoreSession(id: String) = mutateFlags { f ->
        f.copy(hidden = f.hidden - id)
    }


    /**
     * K13c — çoklu seçilen oturumları sunucuda birleştirir. Kaynaklar sunucuda
     * OKUNUR, birleşik içerik telefona inmez; başarılıysa liste tazelenir ve
     * birleşik oturum KENDİ session_id'siyle listede görünür (K12b izolasyonu
     * korunur). Sunucuya ulaşılamazsa hata durumu çekmecede gösterilir —
     * sessiz başarısızlık yok, kaynaklara hiçbir şey olmaz.
     */
    fun mergeSessions(ids: List<String>, title: String?) {
        if (!mergeSecilebilirMi(ids)) return
        val profile = _state.value.active
        if (profile == null || profile.token.isBlank()) {
            _mergeDurum.value = SessionMergeState(
                hata = com.hermes.mobile.ui.tr(
                    "Sunucu bağlı değil — birleştirme yapılamadı",
                    "Not connected — merge failed",
                ),
            )
            return
        }
        _mergeDurum.value = SessionMergeState(calisiyor = true)
        viewModelScope.launch {
            runCatching { HermesClient(profile).mergeSessions(ids, title) }
                .onSuccess { sonuc ->
                    _mergeDurum.value = SessionMergeState(sonuc = sonuc)
                    loadActiveDetails()
                }
                .onFailure { e ->
                    _mergeDurum.value = SessionMergeState(
                        hata = com.hermes.mobile.ui.tr(
                            "Birleştirilemedi: ", "Merge failed: ",
                        ) + (e.message ?: "").take(140),
                    )
                }
        }
    }

    /** Birleştirme bildirimini temizler (çekmece satırı otomatik kalkar). */
    fun mergeBildiriminiTuket() {
        _mergeDurum.value = SessionMergeState()
    }

    /**
     * K29-b: oturumu YENİYE taşı — tek-kaynak birleştirme
     * (`POST /api/czip/merge`, sources=[id]) yeni oturumu kurar; kaynak
     * oturum sunucuda DOKUNULMADIĞI için cihazda ARŞİV bayrağıyla pasife
     * alınır (yerel karar, sunucu sözleşmesi korunur). Durum çekmecede
     * birleştirme satırıyla gösterilir.
     */
    fun moveSessionToNew(id: String) {
        if (id.isBlank()) return
        val profile = _state.value.active
        if (profile == null || profile.token.isBlank()) {
            _mergeDurum.value = SessionMergeState(
                hata = com.hermes.mobile.ui.tr(
                    "Sunucu bağlı değil — taşıma yapılamadı",
                    "Not connected — move failed",
                ),
            )
            return
        }
        _mergeDurum.value = SessionMergeState(calisiyor = true)
        viewModelScope.launch {
            runCatching { HermesClient(profile).mergeSessions(listOf(id), null) }
                .onSuccess { sonuc ->
                    _mergeDurum.value = SessionMergeState(sonuc = sonuc)
                    mutateFlags { it.copy(archived = it.archived + id, pinned = it.pinned - id) }
                    loadActiveDetails()
                }
                .onFailure { e ->
                    _mergeDurum.value = SessionMergeState(
                        hata = com.hermes.mobile.ui.tr(
                            "Taşınamadı: ", "Move failed: ",
                        ) + (e.message ?: "").take(140),
                    )
                }
        }
    }

    fun selectProfile(id: String) {
        store.setActiveId(id)
        _state.update {
            it.copy(
                status = null,
                stats = null,
                sessions = emptyList(),
                sessionsCachedAt = null,
                error = null,
            )
        }
        reloadProfiles()
        refreshAll()
    }

    fun saveProfile(profile: ServerProfile) {
        store.upsert(profile)
        if (store.activeId() == null) store.setActiveId(profile.id)
        reloadProfiles()
        viewModelScope.launch { probe(profile) }
    }

    fun deleteProfile(id: String) {
        store.delete(id)
        reloadProfiles()
    }

    private suspend fun probe(profile: ServerProfile) {
        val result = if (profile.token.isBlank()) {
            ProbeResult.Fail(com.hermes.mobile.ui.tr("Token girilmemiş", "No token entered"))
        } else {
            HermesClient(profile).probe()
        }
        _state.update { it.copy(probes = it.probes + (profile.id to result)) }
    }

    fun refreshAll() {
        viewModelScope.launch {
            _state.update { it.copy(loading = true, error = null) }
            _state.value.profiles.forEach { probe(it) }
            loadActiveDetails()
            _state.update { it.copy(loading = false) }
        }
    }

    /**
     * Pull-to-refresh: hafif yenileme. refreshAll tüm profilleri probe eder ve
     * `loading`'i yakar; çekiştirme yalnız aktif profilin detayını çeker.
     * Spinner bayrağı polling'den ayrı (`pullRefreshing`) — yoksa 15 sn'lik
     * polling her turda spinner tetikler gibi karışır.
     */
    fun refreshSessions() {
        if (_state.value.pullRefreshing) return
        viewModelScope.launch {
            _state.update { it.copy(pullRefreshing = true) }
            loadActiveDetails()
            _state.update { it.copy(pullRefreshing = false) }
        }
    }

    private suspend fun loadActiveDetails(includeSessionHistory: Boolean = true) {
        val profile = _state.value.active ?: return
        if (profile.token.isBlank()) return
        val client = HermesClient(profile)
        runCatching {
            coroutineScope {
                // Cron iş adları oturumlarla PARALEL çekilir; isimlendirme bir
                // süs, veri değil — hata boş haritaya iner, liste yine çalışır.
                val cronNamesDeferred: Deferred<Map<String, String>> = async {
                    runCatching { client.cronJobs() }
                        .getOrDefault(emptyList())
                        .associate { it.id to it.name }
                        .filterValues { it.isNotBlank() }
                }
                val status = client.status()
                val stats = runCatching { client.systemStats() }.getOrNull()
                val sessions = if(includeSessionHistory) client.sessions() else null
                if(sessions!=null) sessionCache.save(profile.id, sessions)
                _state.update {
                    it.copy(
                        status = status, stats = stats ?: it.stats, sessions = sessions ?: it.sessions,
                        error = null, sessionsCachedAt = if(sessions!=null) null else it.sessionsCachedAt,
                        cronNames = cronNamesDeferred.await(),
                    )
                }
            }
        }.onFailure { e ->
            if (e is kotlinx.coroutines.CancellationException) throw e
            // Sunucuya ulasilamiyor: elde ne varsa goster. Onceden liste
            // tamamen bosaliyordu ve kullanici "hangi konusmalarim vardi"
            // sorusuna bile cevap alamiyordu.
            val cached = sessionCache.load(profile.id)
            _state.update {
                if (cached != null && it.sessions.isEmpty()) {
                    it.copy(
                        sessions = cached.sessions,
                        sessionsCachedAt = cached.fetchedAt,
                        error = e.message ?: "Veri alınamadı",
                    )
                } else {
                    it.copy(error = e.message ?: "Veri alınamadı")
                }
            }
        }
    }

    /** Aktif profil çevrimiçiyken kullanıcı ayarındaki aralıkla durumu tazeler (arka planda bekler). */
    private fun startPolling() {
        pollJob?.cancel()
        pollJob = viewModelScope.launch {
            var tick = 0
            while (true) {
                val intervalMs = settingsStore.settings.value.pollSeconds.coerceIn(5, 300) * 1000L
                delay(intervalMs)
                if (!com.hermes.mobile.data.Notifier.appVisible) continue
                val profile = _state.value.active ?: continue
                if (profile.token.isBlank()) continue
                probe(profile)
                // Full archive metadata once a minute; manual refresh always reloads it.
                loadActiveDetails(includeSessionHistory = tick++ % 4 == 0)
            }
        }
    }

    fun gatewayAction(action: GatewayAction) {
        val profile = _state.value.active ?: return
        viewModelScope.launch {
            val client = HermesClient(profile)
            runCatching {
                when (action) {
                    GatewayAction.Start -> client.startGateway()
                    GatewayAction.Stop -> client.stopGateway()
                    GatewayAction.Restart -> client.restartGateway()
                }
            }.onFailure { e ->
                _state.update { it.copy(error = e.message ?: "İşlem başarısız") }
            }
            loadActiveDetails()
        }
    }

    fun clearError() = _state.update { it.copy(error = null) }

    // ── K22 — kişisel veri yedekleme (export/import, tokensız) ────────

    /**
     * Cihazdaki yedeklenebilir veriyi toplar. Token'lı ALANLAR DAHİL gelir;
     * export [YedekStore.serialize] içinde gizsizleştirilir. Geri yükleme
     * birleştirme kararını da cihaz gerçeği üzerinden kurabilmek için
     * burada sırlar tutulur.
     */
    fun yedekVerisi(): YedekDosya {
        val profiles = store.list()
        return YedekDosya(
            schemaVersion = com.hermes.mobile.data.YEDEK_SCHEMA_VERSION,
            exportedAt = System.currentTimeMillis(),
            botlar = botStore.yukle(),
            promptlar = promptsStore.yukle(),
            profiller = profiles,
            aktifProfilId = store.activeId(),
            oturumBayraklari = profiles.map {
                ProfilYedekBayraklari(it.id, flagsStore.load(it.id))
            },
            ayarlar = settingsStore.settings.value,
            ozelTemalar = settingsStore.customThemes.value,
        )
    }

    /**
     * Yedeği cihaza uygular: botlar + promptlar + profiller + bayraklar
     * tercihler + özel temalar. Sonuç her depoya diske yazılır ve state
     * tazelenir (reloadProfiles → bayraklar + oturum listesi).
     */
    fun yedekUygula(yedek: YedekDosya, mod: YedekModu) {
        val mevcut = yedekVerisi()
        val hedef = when (mod) {
            YedekModu.Birlestir -> YedekMantik.birlestir(mevcut, yedek)
            YedekModu.UzerineYaz -> YedekMantik.uzerineYaz(mevcut, yedek)
        }
        botStore.degistir(hedef.botlar)
        promptsStore.degistir(hedef.promptlar)
        _savedPrompts.value = hedef.promptlar
        // Profil token'ları: birleştirmede cihazdaki korunur (aynı id'de
        // cihaz kazanır), üzerine-yazda yedek sırsız gelir — kullanıcı girer.
        store.save(hedef.profiller)
        val aktif = hedef.aktifProfilId
        if (aktif != null && hedef.profiller.any { it.id == aktif }) {
            store.setActiveId(aktif)
        }
        hedef.oturumBayraklari.forEach { flagsStore.save(it.profileId, it.flags) }
        settingsStore.update { hedef.ayarlar }
        if (mod == YedekModu.UzerineYaz) {
            // Üzerine-yaz: yedekte olmayan cihaz temaları silinir.
            val yedekTemalar = hedef.ozelTemalar.map { it.id }.toSet()
            mevcut.ozelTemalar.filter { it.id !in yedekTemalar }
                .forEach { settingsStore.deleteTheme(it.id) }
        }
        hedef.ozelTemalar.forEach { settingsStore.saveTheme(it) }
        reloadProfiles()
    }
}

enum class GatewayAction { Start, Stop, Restart }
