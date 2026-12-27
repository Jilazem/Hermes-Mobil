package com.hermes.mobile.data

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.decodeFromJsonElement
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong

/**
 * `/api/ws` — Hermes tui_gateway JSON-RPC istemcisi.
 *
 * Dashboard'ın `GatewayClient`'ıyla aynı lehçe (bkz.
 * hermes-agent/apps/shared/src/json-rpc-gateway.ts):
 *
 *   istek : {"jsonrpc":"2.0","id":"a1","method":"session.create","params":{}}
 *   yanıt : {"id":"a1","result":{...}} | {"id":"a1","error":{"message":"..."}}
 *   olay  : {"method":"event","params":{"type":"message.delta","payload":{…}}}
 *
 * Kimlik `?token=` sorgusunda taşınır (WS upgrade'inde sunucunun tek kabul
 * ettiği yol) ve ayrıca `Authorization` başlığında gönderilir (iş #1021).
 * Gated modda tek kullanımlık ticket gerekir (Faz 5).
 */
class GatewayWsClient(
    private val profile: ServerProfile,
    /** gateway.ready bekleme bütçesi; birim testte kısaltılır. */
    private val readyTimeoutMs: Long = GatewayReady.TIMEOUT_MS,
    /** v6.4 test dikişi: üretimde NULL → IO kapsamı. */
    private val scopeOverride: CoroutineScope? = null,
    /**
     * v6.4 test dikişi: üretimde NULL — gerçek OkHttp kullanılır. Birim
     * testleri sahte `WebSocketListener` takarak iptal edilmiş eski soketlerin
     * **gecikmeli** `onFailure`'ını senkron taklit eder (bkz. GatewayReconnectTest).
     */
    private val webSocketFactory: ((Request, WebSocketListener) -> WebSocket)? = null,
) : RemoteProjectsPort {

    private val json = Json { ignoreUnknownKeys = true; isLenient = true }

    /**
     * v6.4 madde C: backoff (1→2→4→8→15 sn) yalnız bu süre kadar KARARLI
     * açık kalan soketten sonra sıfırlanır. `onOpen`'da sıfırlamak backoff'u
     * hiç devreye sokmuyordu (teşhis madde 4).
     */
    private val stableOpenResetMs = 30_000L
    // Tur-2 K3(a): SupervisorJob kardeşleri korusa da launch içinde yakalanmayan
    // hata buradan sessizce düşerdi (telefon 'sik sik kapaniyor' izsiz). Handler
    // izi DiagLog'a bırakır — scope ölmese de ne olduğunu görüyoruz.
    /** v6.4: test dikişi ile değiştirilebilir; üretimde boş bırakılır. */
    private val scope = scopeOverride
        ?: CoroutineScope(SupervisorJob() + Dispatchers.IO + CrashGuard.handler)
    private val nextId = AtomicLong(0)
    private val pending = mutableMapOf<String, CompletableDeferred<JsonElement?>>()
    private val pendingLock = Any()
    internal val pendingRequestCount: Int get() = synchronized(pendingLock) { pending.size }
    private val sessionBindings = java.util.concurrent.ConcurrentHashMap<String, String>()
    private val sessionModels = java.util.concurrent.ConcurrentHashMap<String, SessionModelSnapshot>()
    private val sessionTelemetries = java.util.concurrent.ConcurrentHashMap<String, SessionTelemetrySnapshot>()
    private val executionGenerations = java.util.concurrent.ConcurrentHashMap<String, Long>()
    @Volatile private var canonicalBackend = false
    /** Bu sokette görülen onay isteklerinin nesli — cevap doğru tura gitsin. */
    private val promptGenerations = java.util.concurrent.ConcurrentHashMap<String, Long>()

    private fun rememberProtocol(value:JsonElement?) {
        val info=(value as? JsonObject)?.get("info") as? JsonObject
        if((info?.get("desktop_protocol") as? JsonPrimitive)?.content=="hermes-gateway-v1")canonicalBackend=true
    }

    fun sessionModelInfo(sessionId: String?): SessionModelSnapshot? {
        val sid = sessionId?.trim().orEmpty()
        if (sid.isEmpty()) return null
        return sessionModels[sid] ?: sessionBindings[sid]?.let { sessionModels[it] }
    }

    fun sessionTelemetryInfo(sessionId: String?): SessionTelemetrySnapshot? {
        val sid = sessionId?.trim().orEmpty()
        if (sid.isEmpty()) return null
        return sessionTelemetries[sid] ?: sessionBindings[sid]?.let { sessionTelemetries[it] }
    }

    private fun rememberSessionModel(runtimeId: String, storedId: String, result: JsonElement?) {
        val snap = parseSessionModelSnapshot(result)
        if (snap != null) {
            if (runtimeId.isNotBlank()) sessionModels[runtimeId] = snap
            if (storedId.isNotBlank()) sessionModels[storedId] = snap
        }
        rememberSessionTelemetry(runtimeId, storedId, result)
    }

    private fun rememberSessionTelemetry(runtimeId: String, storedId: String, result: JsonElement?) {
        val prev = sessionTelemetryInfo(runtimeId)
            ?: sessionTelemetryInfo(storedId)
            ?: SessionTelemetrySnapshot()
        val parsed = SessionTelemetryParser.fromWsPayload(result, prev) ?: return
        if (runtimeId.isNotBlank()) sessionTelemetries[runtimeId] = parsed
        if (storedId.isNotBlank()) sessionTelemetries[storedId] = parsed
    }

    /** Only server-issued generations may fence Stop; never guess or advance a rejected fence. */
    private fun rememberExecutionGeneration(value: JsonObject?, fallbackSessionId: String? = null) {
        val fields = value ?: return
        val generation = (fields["execution_generation"] as? JsonPrimitive)?.content?.toLongOrNull()
            ?.takeIf { it >= 0 } ?: return
        val ref = fields["ref"] as? JsonObject
        val sid = (fields["session_id"] as? JsonPrimitive)?.content
            ?: (ref?.get("session_id") as? JsonPrimitive)?.content
            ?: fallbackSessionId
        if (sid.isNullOrBlank()) return
        // A delayed resume/submit reply must not overwrite a newer generation already received in an event.
        executionGenerations.merge(sid, generation) { previous, incoming -> maxOf(previous, incoming) }
    }

    fun storedSessionId(runtimeId: String): String = sessionBindings[runtimeId] ?: runtimeId

    /**
     * Oturumun ait olduğu Hermes ajanı (profil). Sunucu, adı verilmeyen ajanı "default" sayar: başka
     * ajanın oturumuna adsız giden her istek `permission_denied` ile reddedilir.
     */
    private val sessionProfiles = java.util.concurrent.ConcurrentHashMap<String, String>()
    private fun rememberProfile(profile: String?, vararg ids: String) {
        val p = profile?.trim()?.takeIf { it.isNotEmpty() && it != "default" } ?: return
        ids.filter { it.isNotBlank() }.forEach { sessionProfiles[it] = p }
    }
    private fun withProfile(params: JsonObject): JsonObject {
        if ("profile" in params) return params
        val id = (params["session_id"] as? JsonPrimitive)?.content ?: return params
        val p = sessionProfiles[id] ?: sessionProfiles[storedSessionId(id)] ?: return params
        return JsonObject(params + ("profile" to JsonPrimitive(p)))
    }

    private fun bindSession(result: JsonElement?, requestedId: String): String {
        rememberProtocol(result)
        val binding = SessionBinding.parse(result, requestedId)
        sessionBindings[binding.runtimeId] = binding.storedId
        rememberSessionModel(binding.runtimeId, binding.storedId, result)
        // M1c: bağlandıktan sonra bu soket artık bu oturumun — yeniden bağlanma
        // `fresh=1` istememeli, aynı oturumu `resume=<stored>` ile istemeli.
        freshWanted.set(false)
        resumeWanted = binding.storedId.takeIf { it.isNotBlank() }
        return binding.runtimeId
    }

    /**
     * M1c: yeni sohbet için GERÇEK gateway oturumu. `session.create` çağrılır;
     * runtime (canlı) ve stored (veritabanı) kimlikler birlikte döner.
     * [closeOnDisconnect] true → soket kapanınca sunucu oturumu kapatır (test
     * düğmesi bunu kullanır, böylece geride boş oturum birikmez).
     */
    suspend fun createSessionBinding(
        profile: String? = null,
        title: String? = null,
        closeOnDisconnect: Boolean = false,
        cwd: String? = null,
    ): SessionBinding {
        val params = buildJsonObject {
            profile?.takeIf { it.isNotBlank() }?.let { put("profile", JsonPrimitive(it)) }
            title?.takeIf { it.isNotBlank() }?.let { put("title", JsonPrimitive(it)) }
            cwd?.takeIf { it.isNotBlank() }?.let { put("cwd", JsonPrimitive(it)) }
            if (closeOnDisconnect) put("close_on_disconnect", JsonPrimitive(true))
        }
        val result = request("session.create", params)
        rememberProtocol(result)
        val binding = SessionBinding.parse(result, "")
        rememberProfile(profile, binding.runtimeId, binding.storedId)
        sessionBindings[binding.runtimeId] = binding.storedId
        rememberSessionModel(binding.runtimeId, binding.storedId, result)
        freshWanted.set(false)
        resumeWanted = binding.storedId.takeIf { it.isNotBlank() }
        return binding
    }

    suspend fun attachSession(runtimeId: String, storedId: String = storedSessionId(runtimeId), agentProfile: String? = null): String {
        check(awaitOpen()) { "Hermes bağlantısı henüz kurulamadı. Aynı sohbeti yeniden deneyin." }
        rememberProfile(agentProfile, runtimeId, storedId)
        return restoreConversation(runtimeId, storedId, ::activateSession) { durable ->
            // A new WebSocket has no runtime binding. Locate the existing live conversation across
            // profiles before asking the default profile's database to restore a durable key.
            val live = activeSessions().firstOrNull { it.dbId == durable || it.id == durable }
            if (live != null) activateSession(live.id) else resumeSession(durable, agentProfile)
        }
    }

    private val http = SharedHttp.client.newBuilder()
        .connectTimeout(SocketTuning.GATEWAY_CONNECT_SECONDS, TimeUnit.SECONDS)
        // Aynı zamanda "pong bütçesi": OkHttp, pong pingInterval içinde gelmezse
        // bağlantıyı ölü sayar. Tur-10'da 20→15 sn: algılama gecikmesi ~5 sn
        // kısaldı, yine de normal tur süresinin ~10 katı (yanlış kopma üretmez).
        .pingInterval(SocketTuning.GATEWAY_PING_SECONDS, TimeUnit.SECONDS)
        .readTimeout(0, TimeUnit.MILLISECONDS)
        .build()

    @Volatile private var candidateIndex = 0
    @Volatile private var currentHttpBase: String = profile.activeUrl ?: profile.normalizedUrl

    private var socket: WebSocket? = null
    private var closedByUser = false
    private val openLock = Any()

    /**
     * v6.4 (WS kendini iptal döngüsü onarımı): soket nesili. Her yeni
     * açılışta artar; eski neslin callback'leri — özellikle iptal edilmiş
     * soketin GECİKMELİ `onFailure`'ı — yok sayılır. Böylece eski soketin
     * hatası yeni soketi kapatıp kendini besleyen ~1 sn'lik döngüyü kuramaz.
     */
    private var socketGeneration = 0

    /** v6.4 madde D: tek yeniden bağlanma işi — çift plan döngüyü besler. */
    private var reconnectJob: Job? = null

    /** v6.4 madde C: 30 sn kararlı açık kalma eşiği işi. */
    private var stabilityJob: Job? = null

    /** v6.4 test gözlemi: kaç kez yeniden bağlanma planlandı. */
    @Volatile internal var reconnectScheduleCount = 0

    /** v6.4 test gözlemi: güncel deneme sayısı (onOpen sıfırlamamalı). */
    internal val reconnectAttempts: Int get() = reconnectAttempt

    /** v6.4 tanılama: başlangıçtan beri en az bir kez açıldı mı + ardışık 401/403 sayısı. */
    @Volatile private var everOpened = false
    private var consecutiveAuthRejects = 0

    /** v6.4 tanılama: son açılıştan bu yana geçen süre (lifetimeMs hesabı). */
    private val openedAtMs = java.util.concurrent.atomic.AtomicLong(0L)
    private var reconnectAttempt = 0

    /**
     * B3 (v6.3): uygulama düzeyi keepalive — 25 sn'de bir `ping` RPC'si.
     * **2 ardışık** yanıtsız ping soketi ölü sayar (tek kayıp toleranslı).
     * Taşıma düzeyinde OkHttp `pingInterval` (15 sn) ayrıca yedek: pong
     * gelmezse bağlantıyı kendisi düşürür.
     */
    private val keepalive = KeepalivePolicy()
    private var keepaliveJob: Job? = null

    /**
     * M1c — YENİ sohbet / DEVAM niyeti (`/api/ws?token=…&fresh=1`, `…&resume=<id>`).
     *
     * Canlı denetim (22.10.2026, yerel dashboard :9120): `/api/ws` bu iki sorgu
     * parametresini YOK SAYAR; `fresh`/`resume` yalnız `/api/pty` rotasında
     * anlamlıdır (hermes_cli/web_routers/chat_ws.py). Bu yüzden parametreler yine
     * de gönderilir (ileri sürüm/vekil için zararsız) ama GERÇEK oturum RPC ile
     * kurulur: `session.create` → runtime + stored kimlik, `session.resume` →
     * saklı kimliğe dönüş. "fresh=1 tek başına oturum açar" iddiası YOK; katman
     * ayrımı docs/G1-GATEWAY-MOBIL-API.md'de yazılı.
     */
    private val freshWanted = java.util.concurrent.atomic.AtomicBoolean(false)
    @Volatile private var resumeWanted: String? = null

    /**
     * İş #1021 KÖK NEDEN 3: el sıkışmanın 101 dönmesi bağlantının HAZIR olduğu
     * anlamına gelmez. Gateway ilk çerçeve olarak `gateway.ready` olayı yazar
     * (tui_gateway/ws.py). Bu olay gelmeden `Open` demek, hazır olmayan sokete
     * `prompt.submit` göndermek — kullanıcı "Sunucu bağlı değil"/sessiz düşüş
     * görüyordu. Bu yüzden `Open` yalnız ready olayından sonra ilan edilir;
     * gelmezse somut hata ekrana yazılır (sessiz kalma yasak).
     */
    private val readySeen = java.util.concurrent.atomic.AtomicBoolean(false)
    private var readyTimer: Job? = null

    /** Son BAŞARILI açılışın zamanı — sarsıntı (flap) tespiti için. */
    private var lastOpenAt = 0L

    /**
     * Soket **yeniden** açıldığında çağrılır (ilk bağlantıda değil).
     *
     * Gateway her WS istemcisini ayrı sayıyor: soket yenilendiğinde sunucu için
     * bu yeni bir istemci ve eski oturumla hiçbir bağı yok. Yeniden bağlanmayı
     * fark etmeden `prompt.submit` göndermek "oturum kopuyor" şikâyetinin asıl
     * sebebiydi — burada oturumu yeniden bağlama şansı veriyoruz.
     */
    var onReconnected: (() -> Unit)? = null

    private val _connection = MutableStateFlow<ConnectionState>(ConnectionState.Idle)
    val connection: StateFlow<ConnectionState> = _connection.asStateFlow()

    /** Son el sıkışması veya keepalive ping RTT gecikmesi (ms) — üst şerit canlı sağlık rozeti için. */
    private val _latencyMs = MutableStateFlow<Long?>(null)
    val latencyMs: StateFlow<Long?> = _latencyMs.asStateFlow()
    private val connectStartedAtMs = java.util.concurrent.atomic.AtomicLong(0L)

    private val _events = MutableSharedFlow<GatewayEvent>(
        replay = 0,
        extraBufferCapacity = 256,
        onBufferOverflow = BufferOverflow.DROP_OLDEST,
    )
    val events: SharedFlow<GatewayEvent> = _events.asSharedFlow()

    /**
     * Yeni sohbet başlatıldığında eski `?resume=<id>` niyetini eşzamanlı sıfırlar;
     * olası bir ağ kopması/yeniden bağlanma anında soketin eski oturuma dönmesini engeller.
     */
    fun clearResumeTarget() {
        freshWanted.set(true)
        resumeWanted = null
    }

    /**
     * M1c: [fresh] → YENİ gateway oturumu niyeti (`?fresh=1`), [resumeId] →
     * saklı kimliğe dönüş (`?resume=<id>`). Açık/bağlanmakta olan soket varsa ve
     * ikisi de boşsa eski davranış korunur (hiçbir şey yapılmaz); niyet varsa
     * soket bilerek yeniden açılır — bayat bağlantıya yeni oturum yazılmasın.
     */
    fun connect(fresh: Boolean = false, resumeId: String? = null) {
        freshWanted.set(fresh)
        resumeWanted = resumeId?.takeIf { it.isNotBlank() }
        if (!fresh && resumeWanted == null &&
            (_connection.value == ConnectionState.Open || _connection.value == ConnectionState.Connecting)
        ) return
        closedByUser = false
        // 30.11.2026: a gateway restart answers 403/502 for a minute; after 6 such refusals the client
        // stops retrying. An explicit connect (refresh, app back in front) earns a fresh allowance,
        // otherwise the first 403 of the new attempt would end it again.
        if (_connection.value is ConnectionState.Error) consecutiveAuthRejects = 0
        // v6.4 madde E: deneme sayacını yalnız gerçekten YENİ açılış sıfırlar.
        // Çağrı başına sıfırlamak backoff'u (1→2→4→8→15) hiç devreye
        // sokmuyordu (teşhis madde 5).
        if (fresh) reconnectAttempt = 0
        openSocket()
    }

    /**
     * M1c: soketin `Open` (gateway.ready) ya da `Error` olmasını bekler.
     * Test düğmesi ve "yeni sohbet" akışı bu kapıdan geçer; süre aşımı `false`.
     */
    suspend fun awaitOpen(timeoutMs: Long = 15_000): Boolean =
        withTimeoutOrNull(timeoutMs) {
            val state = connection.first {
                it is ConnectionState.Open || it is ConnectionState.Error || it is ConnectionState.Closed
            }
            state is ConnectionState.Open
        } ?: false

    /**
     * `/api/ws` açılış isteği.
     *
     * İş #1021 KÖK NEDEN: B2'de kimlik yalnız `Authorization` başlığına
     * taşınmıştı; oysa dashboard sunucusu WS upgrade'inde tokeni YALNIZCA
     * `?token=` sorgusundan okur (hermes_cli/web_server_chat.py:
     * `_ws_auth_ok` → `query_params.get("token")`; başlık yok sayılır,
     * auth_middleware WS isteklerini olduğu gibi geçirir). Sonuç: el sıkışma
     * 403 ile reddediliyor, soket hiç `Open` olmuyor — Ayarlar HTTP ping'i
     * "çevrimiçi" derken sohbet "Sunucu bağlı değil" diyordu.
     *
     * Bu yüzden token HEM sorguda (sunucunun WS için tek kabul ettiği yol)
     * HEM de başlıkta gönderilir; başlık HTTP/REST kanalları ve ileride
     * sorguyu bırakacak sunucu sürümleri için korunur.
     */
    /**
     * Telefon ağ arayüzü değiştiğinde (ör. Wi-Fi <-> 5G geçişi veya ekran uyanışı)
     * backoff uykusunu beklemeden sağlıklı adrese anında bağlanır.
     */
    fun onNetworkChanged() {
        if (closedByUser) return
        candidateIndex = 0
        if (_connection.value !is ConnectionState.Open && _connection.value !is ConnectionState.Connecting) {
            reconnectAttempt = 0
            openSocket()
        }
    }

    private fun wsCandidateBases(): List<String> {
        val all = profile.candidates.ifEmpty { listOf(profile.normalizedUrl).filter { it.isNotBlank() } }
        if (all.isEmpty()) return emptyList()
        val planned = AddressHealth.plan(profile.id, all, profile.activeUrl)
        return planned.ifEmpty { all }
    }

    private fun selectedWsUrl(): String {
        val bases = wsCandidateBases()
        if (bases.isEmpty()) {
            currentHttpBase = profile.activeUrl ?: profile.normalizedUrl
            return profile.apiWsUrl
        }
        val chosen = bases[candidateIndex.coerceAtLeast(0) % bases.size]
        currentHttpBase = chosen
        return EndpointNormalizer.normalize(chosen)?.apiWsUrl
            ?: (chosen.replaceFirst("https://", "wss://", ignoreCase = true)
                .replaceFirst("http://", "ws://", ignoreCase = true) + EndpointNormalizer.API_WS_PATH)
    }

    fun openRequest(): Request {
        // B3 (v6.3) + v9 kararlılık: candidateIndex == 0 dahil HER ZAMAN AddressHealth
        // ve ağ türüne (Wi-Fi vs Hücresel) göre sıralanmış sağlıklı aday seçilir.
        val wsUrl = selectedWsUrl()
        val httpUrl = wsUrl
            .replaceFirst("wss://", "https://", ignoreCase = true)
            .replaceFirst("ws://", "http://", ignoreCase = true)
        val base = httpUrl.toHttpUrlOrNull()
            ?: throw IllegalArgumentException("geçersiz ws adresi: $wsUrl")
        val url = base.newBuilder()
            .addQueryParameter("token", profile.token)
            .apply {
                // M1c: yeni sohbet / devam niyeti. `/api/ws` bunları yok sayar
                // (gerçek bağ RPC'de) ama `/api/pty` ve ileri sürümler okur;
                // göndermek zararsız ve niyeti kayda geçirir.
                if (freshWanted.get()) addQueryParameter("fresh", "1")
                resumeWanted?.let { addQueryParameter("resume", it) }
            }
            .build()
        return Request.Builder()
            .url(url)
            .header("Authorization", "Bearer ${profile.token}")
            .build()
    }

    private fun currentSocketLifetimeMs(nowMs: Long = System.currentTimeMillis()): Long {
        val openAt = openedAtMs.get()
        if (openAt > 0L && nowMs >= openAt) return nowMs - openAt
        val startedAt = connectStartedAtMs.get()
        if (startedAt > 0L && nowMs >= startedAt) return nowMs - startedAt
        return 0L
    }

    private fun openSocket() {
        synchronized(openLock) {
            // v6.4: eski soketi geçersiz kıl — GECİKMELİ callback'leri (iptal
            // edilen soketin onFailure'ı) bu nesle ait OLAMAZ. Nesil artışı
            // iptalden ÖNCE: böylece iptal tetikli onFailure da stale kalır.
            val oldGen = socketGeneration
            socketGeneration++
            val gen = socketGeneration
            executionGenerations.clear()
            promptGenerations.clear()
            // v6.4 madde D: bekleyen tek yeniden bağlanma işi yenisini
            // beklemesin; çift plan döngüyü besliyordu.
            reconnectJob?.cancel()
            reconnectJob = null
            stabilityJob?.cancel()
            stabilityJob = null
            stopKeepalive()
            // P5: aynı anda iki açılış (connect + reconnect) eski soketi sızdırmasın;
            // eskisini iptal et, yenisini aç.
            if (socket != null) wsDiag("WS gen=$oldGen eski soket iptal ediliyor (lifetimeMs=${currentSocketLifetimeMs()})")
            socket?.cancel()
            // Eski sokete yazılmış istekler artık cevap almaz: 30-180 sn boşa bekletme.
            failAllPending("bağlantı yenilendi")
            openedAtMs.set(0L)
            _connection.value = ConnectionState.Connecting
            // Bozuk adres (kullanıcı 'httphttp://…' gibi girerse) eskiden
            // Request.Builder.url ile FATAL EXCEPTION üretiyordu (2026-09-14
            // emülatör denetimi kanıtı: httpws:// şeması). Artık çökme YOK —
            // görünen hata durumu.
            val request = runCatching { openRequest() }.getOrElse {
                DiagLog.w("ws", "gecersiz ws adresi: ${profile.wsBase}")
                _connection.value = ConnectionState.Error(
                    com.hermes.mobile.ui.tr(
                        "Sunucu adresi geçersiz — Sunucular ekranından düzeltin",
                        "Invalid server address — fix it on the Servers screen",
                    )
                )
                return
            }
            val listener = Listener(gen)
            connectStartedAtMs.set(System.currentTimeMillis())
            socket = webSocketFactory?.invoke(request, listener)
                ?: http.newWebSocket(request, listener)
            wsDiag("WS gen=$gen açılıyor (attempt=$reconnectAttempt base=$currentHttpBase)")
        }
    }

    fun close() {
        closedByUser = true
        readySeen.set(false)
        readyTimer?.cancel()
        readyTimer = null
        stopKeepalive()
        // v6.4: kullanıcının kapanışı — tüm nesil callback'leri pasif kalır,
        // bekleyen yeniden bağlanma/stabilite işleri iptal edilir.
        socketGeneration++
        executionGenerations.clear()
        reconnectJob?.cancel()
        reconnectJob = null
        stabilityJob?.cancel()
        stabilityJob = null
        wsDiag("WS gen=${socketGeneration - 1} kullanıcı kapattı (lifetimeMs=${currentSocketLifetimeMs()})")
        socket?.cancel()
        socket = null
        openedAtMs.set(0L)
        _connection.value = ConnectionState.Closed
        // P1: scope.cancel() burada kalıcıydı — connect() geri çağrılsa bile
        // reconnect coroutine'leri ölü sokette kalırdı. Scope canlı kalsın;
        // bekleyen istekleri failAllPending ile bırak.
        failAllPending("bağlantı kapatıldı")
    }

    /** Bir JSON-RPC çağrısı yapar ve sonucu bekler. */
    suspend fun request(
        method: String,
        params: JsonObject = JsonObject(emptyMap()),
        timeoutMs: Long = SocketTuning.GATEWAY_WS_CALL_TIMEOUT_MS,
    ): JsonElement? {
        val sock = socket ?: throw IllegalStateException("gateway bağlı değil")
        val requestSocketGeneration = socketGeneration
        val id = "a${nextId.incrementAndGet()}"
        val deferred = CompletableDeferred<JsonElement?>()
        synchronized(pendingLock) { pending[id] = deferred }

        val frame = buildJsonObject {
            put("jsonrpc", JsonPrimitive("2.0"))
            put("id", JsonPrimitive(id))
            put("method", JsonPrimitive(method))
            put("params", withProfile(params))
        }

        val result = try {
            check(sock.send(frame.toString())) { "çerçeve gönderilemedi: $method" }
            withTimeoutOrNull(timeoutMs) { deferred.await() }
                ?: throw IllegalStateException("$method — ${timeoutMs / 1000}s içinde yanıt yok")
        } finally {
            // A chat switch cancels its awaiting coroutine too. Always release
            // the request so a late reply cannot retain an abandoned waiter.
            synchronized(pendingLock) { pending.remove(id) }
        }
        if (requestSocketGeneration == socketGeneration) {
            rememberExecutionGeneration(result as? JsonObject, (params["session_id"] as? JsonPrimitive)?.content)
        }
        return result
    }

    /**
     * Yeni bir ajan oturumu açar, session_id döner.
     *
     * [profile] verilirse oturum o profilin evinde açılır: profilin kendi
     * SOUL.md'si (sistem promptu), becerileri ve .env'i geçerli olur.
     */
    suspend fun createSession(profile: String? = null): String {
        val params = buildJsonObject {
            profile?.takeIf { it.isNotBlank() }?.let { put("profile", JsonPrimitive(it)) }
        }
        val result = request("session.create", params)
        return bindSession(result, "").also { rememberProfile(profile, it, storedSessionId(it)) }
    }

    /** Kullanıcı mesajını gönderir; yanıt `message.delta` olaylarıyla akar. */
    /**
     * [submissionId] mesajın kalıcı kimliğidir: aynı mesaj yeniden denenirken AYNI kimlik
     * verilmeli, sunucu ikinci kopyayı böyle ayırt eder.
     *
     * @return `false` ise bu kimlikle daha önce bir mesaj kabul edilmişti; yenisi başlatılmadı.
     */
    suspend fun submitPrompt(
        sessionId: String,
        text: String,
        submissionId: String = java.util.UUID.randomUUID().toString(),
    ): Boolean {
        suspend fun submit(sid: String): Boolean = try {
            request(
                "prompt.submit",
                buildJsonObject {
                    put("session_id", JsonPrimitive(sid))
                    put("text", JsonPrimitive(text))
                    if (canonicalBackend) put("submission_id", JsonPrimitive(submissionId))
                },
            )
            true
        } catch (e: GatewayRefusal) {
            if (canonicalBackend && e.message.orEmpty().contains("admission_conflict")) false else throw e
        }
        return try { submit(sessionId) } catch (e: GatewayRefusal) {
            // Sunucu bu bağlantının sohbete bağlı olmadığını söylüyor: mesaj başlamadı. Sohbete yeniden
            // bağlanıp AYNI kimlikle bir kez daha gönderilir; ikinci kopya oluşamaz.
            if (!canonicalBackend || !e.message.orEmpty().contains("permission_denied")) throw e
            DiagLog.i("ws", "sohbete yeniden bağlanılıyor (permission_denied)")
            submit(resumeSession(storedSessionId(sessionId)))
        }
    }

    /** Sunucu aynı kimlikli ikinci gönderimi ayırt ediyor mu? */
    val dedupesSubmissions: Boolean get() = canonicalBackend

    /** Soketi aynı konuşmaya dönmek üzere yeniler (sokete bağlı yarım kalmış ekleri de bırakır). */
    fun reopen(storedSessionId: String?) = connect(resumeId = storedSessionId?.takeIf { it.isNotBlank() } ?: resumeWanted, fresh = false)

    /**
     * V5-1B — görseli gateway'in KENDİ sözleşmesiyle (`image.attach_bytes`)
     * oturuma iliştirir.
     *
     * Eski yol `/api/files/upload-stream` + `/image uploads/x.png` idi: yükleme
     * göreli bir yol dönüyor, gateway ise görseli `HERMES_HOME/images/` altında
     * arıyor → `image not found` (canlı kanıt: 4016). Uzaktaki istemci için
     * doğru uç `image.attach_bytes`; yol çözümü sunucuda yapılır.
     */
    suspend fun attachImageBytes(
        sessionId: String,
        contentBase64: String,
        filename: String,
    ): String? {
        val result = request(
            "image.attach_bytes",
            buildJsonObject {
                put("session_id", JsonPrimitive(sessionId))
                put("content_base64", JsonPrimitive(contentBase64))
                put("filename", JsonPrimitive(filename))
            },
            timeoutMs = 60_000,
        )
        val obj = result?.jsonObject ?: return null
        if (obj["attached"]?.jsonPrimitive?.contentOrNullSafe() == "false") return null
        return obj["path"]?.jsonPrimitive?.contentOrNullSafe()?.takeIf { it.isNotBlank() }
    }

    /**
     * V5-1B — görsel olmayan dosyayı `file.attach` ile oturuma iliştirir.
     * Dönen `ref_text` (`@file:…`) modelin gerçekten açabildiği yoldur; eski
     * `Ek dosya: uploads/x.pdf` metni gateway'in dosya köküne göre çözülmüyordu.
     */
    suspend fun attachFileDataUrl(
        sessionId: String,
        dataUrl: String,
        name: String,
    ): FileAttachRef? {
        val result = request(
            "file.attach",
            buildJsonObject {
                put("session_id", JsonPrimitive(sessionId))
                put("data_url", JsonPrimitive(dataUrl))
                put("name", JsonPrimitive(name))
            },
            timeoutMs = 120_000,
        )
        val obj = result?.jsonObject ?: return null
        val path = obj["path"]?.jsonPrimitive?.contentOrNullSafe().orEmpty()
        val refText = obj["ref_text"]?.jsonPrimitive?.contentOrNullSafe().orEmpty()
        if (path.isBlank() && refText.isBlank()) return null
        return FileAttachRef(name = name, path = path, refText = refText.ifBlank { "@file:$path" })
    }

    /**
     * `/api/files/upload-stream` ile sunucuya akışlı yüklenmiş dosyanın mutlak sunucu yolunu
     * (`entry.path`) Base64 belleğe almadan `file.attach(path=...)` ile oturuma iliştirir.
     * 30–100 MB UYAP PDF/TIFF/ZIP ve WhatsApp arşivlerinde OOM ve WS çerçeve şişmesini önler.
     */
    suspend fun attachFileServerPath(
        sessionId: String,
        serverPath: String,
        name: String,
    ): FileAttachRef? {
        val result = request(
            "file.attach",
            buildJsonObject {
                put("session_id", JsonPrimitive(sessionId))
                put("path", JsonPrimitive(serverPath))
                put("name", JsonPrimitive(name))
            },
            timeoutMs = 180_000,
        )
        val obj = result?.jsonObject ?: return null
        val path = obj["path"]?.jsonPrimitive?.contentOrNullSafe().orEmpty()
        val refText = obj["ref_text"]?.jsonPrimitive?.contentOrNullSafe().orEmpty()
        if (path.isBlank() && refText.isBlank()) return null
        return FileAttachRef(name = name, path = path, refText = refText.ifBlank { "@file:$path" })
    }

    /**
     * V5-1B — SAKLI (Mac'te açılmış, o an canlı olmayan) bir oturumu bütün
     * geçmişiyle çatallar (`session.branch_stored`). `session.branch` yalnız
     * süreç içi canlı oturumda çalışır; pasif Mac oturumunda "Çatalla"
     * düğmesi bu yüzden sessizce başarısız oluyordu.
     */
    suspend fun forkSession(
        sessionId: String,
        name: String? = null,
        idempotencyKey: String? = null,
    ): ForkedSession? {
        val result = request(
            "session.branch",
            buildJsonObject {
                put("session_id", JsonPrimitive(sessionId))
                if (!name.isNullOrBlank()) put("name", JsonPrimitive(name))
                if (idempotencyKey != null) put("idempotency_key", JsonPrimitive(idempotencyKey))
            },
        )
        return parseForkResponse(result)
    }

    companion object {
        fun parseForkResponse(result: JsonElement?): ForkedSession? {
            val obj = result?.jsonObject ?: return null
            val sid = obj["branched_session_id"]?.jsonPrimitive?.contentOrNullSafe()
                ?.takeIf { it.isNotBlank() }
                ?: obj["session_id"]?.jsonPrimitive?.contentOrNullSafe()
                    ?.takeIf { it.isNotBlank() }
                ?: return null
            val stored = obj["stored_session_id"]?.jsonPrimitive?.contentOrNullSafe()
                ?.takeIf { it.isNotBlank() }
                ?: obj["branched_session_id"]?.jsonPrimitive?.contentOrNullSafe()
                    ?.takeIf { it.isNotBlank() }
                ?: sid
            return ForkedSession(
                sessionId = sid,
                storedSessionId = stored,
                title = obj["title"]?.jsonPrimitive?.contentOrNullSafe().orEmpty(),
                parent = obj["parent"]?.jsonPrimitive?.contentOrNullSafe()
                    ?.takeIf { it.isNotBlank() }
                    ?: obj["session_id"]?.jsonPrimitive?.contentOrNullSafe()
                        ?.takeIf { it != sid }.orEmpty(),
                messageCount = (obj["message_count"] as? JsonPrimitive)?.content?.toIntOrNull() ?: 0,
            )
        }
    }

    /**
     * `hermes-gateway-v1` kanonik sunucusunda oturumu tam geçmişiyle yeni bir alt dala (`branch`)
     * çatallar (`session.resume` -> `session.mutate(operation="branch")`).
     *
     * - Kanonik sunucuda `branched_session_id` döner.
     * - Oturum o an aktif turdaysa (`session_busy`), `IllegalStateException("session_busy")`
     *   fırlatır; çağıran katman turu kesmeden paralel canlı alt dal açar.
     * - Eski bağımsız TUI yan-sunucusunda `forkSession` / `forkStoredSession` yedeğine düşer.
     */
    suspend fun branchSessionCanonical(
        sessionId: String,
        title: String? = null,
        idempotencyKey: String? = null,
    ): ForkedSession? {
        val cleanId = sessionId.trim()
        if (cleanId.isEmpty()) return null
        val reqBase = (idempotencyKey ?: java.util.UUID.randomUUID().toString()).replace("-", "")
        for (attempt in 0..1) {
            try {
                val snap = request(
                    "session.resume",
                    buildJsonObject {
                        put("session_id", JsonPrimitive(cleanId))
                        put("omit_messages", JsonPrimitive(true))
                    },
                    timeoutMs = 20_000,
                )?.jsonObject ?: break
                rememberProtocol(snap)
                val targetSid = snap["session_id"]?.jsonPrimitive?.contentOrNullSafe()
                    ?.takeIf { it.isNotBlank() } ?: cleanId
                val rev = snap["revision"]?.jsonPrimitive?.contentOrNullSafe()?.toLongOrNull() ?: break
                val gen = snap["execution_generation"]?.jsonPrimitive?.contentOrNullSafe()?.toLongOrNull()
                val reqId = if (attempt == 0) reqBase else "${reqBase}_r1"
                val mutRes = request(
                    "session.mutate",
                    buildJsonObject {
                        put("session_id", JsonPrimitive(targetSid))
                        put("operation", JsonPrimitive("branch"))
                        put("request_id", JsonPrimitive(reqId))
                        put("expected_revision", JsonPrimitive(rev))
                        if (gen != null) put("expected_generation", JsonPrimitive(gen))
                        put(
                            "payload",
                            buildJsonObject {
                                title?.trim()?.takeIf { it.isNotBlank() }?.let {
                                    put("title", JsonPrimitive(it.take(120)))
                                }
                            },
                        )
                    },
                    timeoutMs = 30_000,
                )
                val parsed = parseForkResponse(mutRes)
                if (parsed != null) {
                    return parsed.copy(
                        title = parsed.title.ifBlank { title?.trim().orEmpty() },
                        parent = parsed.parent.ifBlank { targetSid },
                    )
                }
                break
            } catch (cancelled: kotlinx.coroutines.CancellationException) {
                throw cancelled
            } catch (e: Exception) {
                val msg = e.message.orEmpty()
                if (attempt == 0 && (msg.contains("revision_conflict", true) || msg.contains("stale_generation", true))) {
                    continue
                }
                if (msg.contains("session_busy", true)) {
                    throw IllegalStateException("session_busy", e)
                }
                if (msg.contains("unknown method", true) || msg.contains("unknown_method", true)) {
                    break
                }
                DiagLog.w("branch", "kanonik branch hatası ($cleanId): $msg")
                break
            }
        }
        return runCatching { forkSession(cleanId, name = title, idempotencyKey = idempotencyKey) }.getOrNull()
            ?: runCatching { forkStoredSession(cleanId, name = title, idempotencyKey = idempotencyKey) }.getOrNull()
    }

    /**
     * `hermes-gateway-v1` üzerinde oturumun proje üyeliğini (`session.mutate(operation="sidebar")`)
     * Mac Hermes Desktop / `state.db` ile senkronlar.
     * Yalnızca Mac'te karşılığı olan `p_*` projeleri veya projeden çıkarma (`null`) için çağrılır.
     */
    suspend fun syncSessionProjectMembership(
        sessionId: String,
        projectId: String?,
    ): Boolean {
        val cleanSid = sessionId.trim()
        if (cleanSid.isEmpty()) return false
        if (projectId != null && !ProjectRepository.isMacProjectId(projectId)) return false
        for (attempt in 0..1) {
            try {
                val snap = request(
                    "session.resume",
                    buildJsonObject {
                        put("session_id", JsonPrimitive(cleanSid))
                        put("omit_messages", JsonPrimitive(true))
                    },
                    timeoutMs = 15_000,
                )?.jsonObject ?: return false
                val targetSid = snap["session_id"]?.jsonPrimitive?.contentOrNullSafe()
                    ?.takeIf { it.isNotBlank() } ?: cleanSid
                val rev = snap["revision"]?.jsonPrimitive?.contentOrNullSafe()?.toLongOrNull() ?: return false
                val membership = if (projectId.isNullOrBlank()) {
                    buildJsonObject { put("state", JsonPrimitive("detached")) }
                } else {
                    buildJsonObject {
                        put("state", JsonPrimitive("assigned"))
                        put("project_id", JsonPrimitive(projectId))
                    }
                }
                request(
                    "session.mutate",
                    buildJsonObject {
                        put("session_id", JsonPrimitive(targetSid))
                        put("operation", JsonPrimitive("sidebar"))
                        put("request_id", JsonPrimitive(java.util.UUID.randomUUID().toString().replace("-", "")))
                        put("expected_revision", JsonPrimitive(rev))
                        put("payload", buildJsonObject { put("project_membership", membership) })
                    },
                    timeoutMs = 15_000,
                )
                return true
            } catch (cancelled: kotlinx.coroutines.CancellationException) {
                throw cancelled
            } catch (e: Exception) {
                val msg = e.message.orEmpty()
                if (attempt == 0 && msg.contains("revision_conflict", true)) continue
                DiagLog.w("project", "oturum proje üyeliği Mac'e yazılamadı ($cleanSid -> $projectId): $msg")
                return false
            }
        }
        return false
    }

    /**
     * `hermes-gateway-v1` üzerinde oturum başlığını `session.mutate(operation="sidebar")`
     * ile revizyon-korumalı (`expected_revision`) günceller; aktif tur sürerken bile HTTP 409 vermez.
     */
    suspend fun renameSessionRpc(
        sessionId: String,
        title: String,
    ): Boolean {
        val cleanSid = sessionId.trim()
        val cleanTitle = title.trim()
        if (cleanSid.isEmpty() || cleanTitle.isEmpty()) return false
        for (attempt in 0..1) {
            try {
                val snap = request(
                    "session.resume",
                    buildJsonObject {
                        put("session_id", JsonPrimitive(cleanSid))
                        put("omit_messages", JsonPrimitive(true))
                    },
                    timeoutMs = 15_000,
                )?.jsonObject ?: return false
                val targetSid = snap["session_id"]?.jsonPrimitive?.contentOrNullSafe()
                    ?.takeIf { it.isNotBlank() } ?: cleanSid
                val rev = snap["revision"]?.jsonPrimitive?.contentOrNullSafe()?.toLongOrNull() ?: return false
                request(
                    "session.mutate",
                    buildJsonObject {
                        put("session_id", JsonPrimitive(targetSid))
                        put("operation", JsonPrimitive("sidebar"))
                        put("request_id", JsonPrimitive(java.util.UUID.randomUUID().toString().replace("-", "")))
                        put("expected_revision", JsonPrimitive(rev))
                        put("payload", buildJsonObject { put("title", JsonPrimitive(cleanTitle)) })
                    },
                    timeoutMs = 15_000,
                )
                return true
            } catch (cancelled: kotlinx.coroutines.CancellationException) {
                throw cancelled
            } catch (e: Exception) {
                val msg = e.message.orEmpty()
                if (attempt == 0 && msg.contains("revision_conflict", true)) continue
                DiagLog.w("session", "WS rename başarısız ($cleanSid): ${msg.take(120)}")
                return false
            }
        }
        return false
    }

    /**
     * `hermes-gateway-v1` üzerinde oturumu `session.mutate(operation="delete")` ile
     * revizyon/nesil-korumalı siler. Kayıt zaten yoksa (`not_found`) idempotent başarı döner.
     */
    suspend fun deleteSessionRpc(sessionId: String): Boolean {
        val cleanSid = sessionId.trim()
        if (cleanSid.isEmpty()) return false
        for (attempt in 0..1) {
            try {
                val snap = request(
                    "session.resume",
                    buildJsonObject {
                        put("session_id", JsonPrimitive(cleanSid))
                        put("omit_messages", JsonPrimitive(true))
                    },
                    timeoutMs = 15_000,
                )?.jsonObject ?: return false
                val targetSid = snap["session_id"]?.jsonPrimitive?.contentOrNullSafe()
                    ?.takeIf { it.isNotBlank() } ?: cleanSid
                val rev = snap["revision"]?.jsonPrimitive?.contentOrNullSafe()?.toLongOrNull() ?: return false
                val gen = snap["execution_generation"]?.jsonPrimitive?.contentOrNullSafe()?.toLongOrNull()
                request(
                    "session.mutate",
                    buildJsonObject {
                        put("session_id", JsonPrimitive(targetSid))
                        put("operation", JsonPrimitive("delete"))
                        put("request_id", JsonPrimitive(java.util.UUID.randomUUID().toString().replace("-", "")))
                        put("expected_revision", JsonPrimitive(rev))
                        if (gen != null) put("expected_generation", JsonPrimitive(gen))
                        put("payload", buildJsonObject {})
                    },
                    timeoutMs = 15_000,
                )
                return true
            } catch (cancelled: kotlinx.coroutines.CancellationException) {
                throw cancelled
            } catch (e: Exception) {
                val msg = e.message.orEmpty()
                if (msg.contains("not_found", true) || msg.contains("not found", true)) return true
                if (attempt == 0 && msg.contains("revision_conflict", true)) continue
                DiagLog.w("session", "WS delete başarısız ($cleanSid): ${msg.take(120)}")
                return false
            }
        }
        return false
    }

    suspend fun forkStoredSession(
        parentStoredId: String,
        name: String? = null,
        idempotencyKey: String? = null,
    ): ForkedSession? {
        val result = request(
            "session.branch_stored",
            buildJsonObject {
                put("parent_session_id", JsonPrimitive(parentStoredId))
                if (!name.isNullOrBlank()) put("name", JsonPrimitive(name))
                if (idempotencyKey != null) put("idempotency_key", JsonPrimitive(idempotencyKey))
            },
            timeoutMs = 120_000,
        )
        return parseForkResponse(result)
    }

    /**
     * V5-1B — pasif oturuma DEVAM: saklı kimliği canlıya çevirip mesajı
     * gönderir. Çekmecedeki Mac oturumuna "ekle" derken `session.steer`
     * çağırmak `rejected` dönüyordu (steer yalnız süren turda anlamlı);
     * boştaki oturumda doğru yol resume + prompt.submit.
     */
    suspend fun continueStoredSession(
        storedSessionId: String,
        text: String,
        agentProfile: String? = null,
        submissionId: String = java.util.UUID.randomUUID().toString(),
    ): String {
        val runtime = resumeSession(storedSessionId, agentProfile)
        submitPrompt(runtime, text, submissionId)
        return runtime
    }

    data class SessionModelSwitchResult(
        val applied: Boolean,
        val deferred: Boolean = false,
        val model: String,
        val provider: String,
        val warning: String? = null,
    )

    /**
     * Açık WS üzerinden model seçeneklerini çeker (`model.options` JSON-RPC).
     * REST yoluna göre ek TCP/TLS el sıkışması gerektirmez.
     */
    suspend fun modelOptionsRpc(): ModelOptions? {
        val res = runCatching {
            request("model.options", buildJsonObject {}, timeoutMs = 15_000)
        }.getOrNull() ?: return null
        return runCatching { json.decodeFromJsonElement(ModelOptions.serializer(), res) }.getOrNull()
    }

    /**
     * `hermes-gateway-v1` kanonik sunucusunda oturum modelini `session.mutate(operation="model")`
     * ile değiştirir (`slash.exec("/model ...")` kanonik sunucuda reddedildiği için kök çözüm).
     *
     * - Pahalı model veya büyük önbellekli bağlam koruması `confirmation_required` döndürürse
     *   kullanıcı seçicide bizzat modele dokunduğu için onay jetonuyla (`payload.confirm`)
     *   aynı isteği otomatik tamamlar.
     * - `revision_conflict` / `stale_generation` yarışında taze `session.resume` okuyup 1 kez
     *   yeniden dener.
     * - Eski bağımsız TUI yan-sunucularında (`unknown method: session.mutate`) şeffaf biçimde
     *   eski `slash.exec("/model ...")` yoluna düşer.
     */
    /**
     * Yarım kalmış (`status == "unknown"`) bir oturum turu `session.mutate`'i `unknown_execution`
     * ile kilitlediğinde, `prompt.resolve_unknown` ile kilitli kaydı temizler.
     */
    private suspend fun resolveUnknownAdmissionsIfPresent(sessionId: String, snap: JsonObject): Int {
        val unknown = extractUnknownAdmissions(snap)
        if (unknown.isEmpty()) return 0
        var cleared = 0
        for ((admissionId, generation) in unknown.take(5)) {
            val ok = runCatching {
                request(
                    "prompt.resolve_unknown",
                    buildJsonObject {
                        put("session_id", JsonPrimitive(sessionId))
                        put("admission_id", JsonPrimitive(admissionId))
                        put("execution_generation", JsonPrimitive(generation))
                    },
                    timeoutMs = 15_000,
                )
                true
            }.onFailure { e ->
                DiagLog.w("ws", "prompt.resolve_unknown başarısız ($sessionId/$admissionId): ${e.message}")
            }.getOrDefault(false)
            if (ok) cleared++
        }
        return cleared
    }

    suspend fun switchSessionModel(
        sessionId: String,
        provider: String,
        model: String,
        reasoning: String? = null,
        persistGlobal: Boolean = false,
    ): SessionModelSwitchResult {
        var resolvedUnknownOnce = false
        for (attempt in 0..2) {
            try {
                val snap = request(
                    "session.resume",
                    buildJsonObject {
                        put("session_id", JsonPrimitive(sessionId))
                        put("omit_messages", JsonPrimitive(true))
                    },
                    timeoutMs = 20_000,
                )?.jsonObject
                if (snap != null) {
                    rememberProtocol(snap)
                    val targetSid = snap["session_id"]?.jsonPrimitive?.contentOrNullSafe()
                        ?.takeIf { it.isNotBlank() } ?: sessionId
                    rememberSessionModel(targetSid, storedSessionId(targetSid), snap)

                    // Kilitli `unknown` tur varsa önce temizleyip taze revision/generation al
                    if (!resolvedUnknownOnce && extractUnknownAdmissions(snap).isNotEmpty()) {
                        resolvedUnknownOnce = true
                        if (resolveUnknownAdmissionsIfPresent(targetSid, snap) > 0) {
                            continue
                        }
                    }

                    val rev = snap["revision"]?.jsonPrimitive?.contentOrNullSafe()?.toLongOrNull()
                    val gen = snap["execution_generation"]?.jsonPrimitive?.contentOrNullSafe()?.toLongOrNull()
                    if (rev != null) {
                        fun buildMutateParams(confirmToken: String?): JsonObject = buildJsonObject {
                            put("session_id", JsonPrimitive(targetSid))
                            put("operation", JsonPrimitive("model"))
                            // Her gönderim / onay adımı taze request_id taşır (idempotency replay çakışmasın)
                            put("request_id", JsonPrimitive(java.util.UUID.randomUUID().toString().replace("-", "")))
                            put("expected_revision", JsonPrimitive(rev))
                            if (gen != null) put("expected_generation", JsonPrimitive(gen))
                            put(
                                "payload",
                                buildJsonObject {
                                    put("model", JsonPrimitive(model))
                                    put("provider", JsonPrimitive(provider))
                                    if (!reasoning.isNullOrBlank()) put("reasoning", JsonPrimitive(reasoning))
                                    if (!confirmToken.isNullOrBlank()) put("confirm", JsonPrimitive(confirmToken))
                                },
                            )
                        }
                        var mutRes = request("session.mutate", buildMutateParams(null), timeoutMs = 25_000)?.jsonObject
                        val status = mutRes?.get("status")?.jsonPrimitive?.contentOrNullSafe()
                        var guardNote: String? = null
                        if (status == "confirmation_required") {
                            val token = mutRes["confirm"]?.jsonPrimitive?.contentOrNullSafe()
                            guardNote = mutRes["confirm_message"]?.jsonPrimitive?.contentOrNullSafe()
                            if (!token.isNullOrBlank()) {
                                mutRes = request("session.mutate", buildMutateParams(token), timeoutMs = 25_000)?.jsonObject
                            }
                        }
                        val finalStatus = mutRes?.get("status")?.jsonPrimitive?.contentOrNullSafe()
                        check(finalStatus != "confirmation_required" && finalStatus != "cancelled") {
                            guardNote ?: "Model seçimi onaylanamadı"
                        }
                        val resolvedModel = mutRes?.get("model")?.jsonPrimitive?.contentOrNullSafe()
                            ?.takeIf { it.isNotBlank() } ?: model
                        val resolvedProvider = mutRes?.get("provider")?.jsonPrimitive?.contentOrNullSafe()
                            ?.takeIf { it.isNotBlank() } ?: provider
                        val resolvedEffort = mutRes?.get("effort")?.jsonPrimitive?.contentOrNullSafe()
                            ?.takeIf { it.isNotBlank() } ?: reasoning
                        sessionModels[targetSid] = SessionModelSnapshot(resolvedModel, resolvedProvider, resolvedEffort)
                        sessionModels[storedSessionId(targetSid)] = SessionModelSnapshot(resolvedModel, resolvedProvider, resolvedEffort)
                        return SessionModelSwitchResult(
                            applied = true,
                            deferred = false,
                            model = resolvedModel,
                            provider = resolvedProvider,
                            warning = guardNote,
                        )
                    }
                }
                break
            } catch (cancelled: kotlinx.coroutines.CancellationException) {
                throw cancelled
            } catch (e: Exception) {
                val msg = e.message.orEmpty()
                if (attempt < 2 && (msg.contains("revision_conflict", true) || msg.contains("stale_generation", true))) {
                    continue
                }
                if (attempt < 2 && msg.contains("unknown_execution", true) && !resolvedUnknownOnce) {
                    resolvedUnknownOnce = true
                    val freshSnap = runCatching {
                        request(
                            "session.resume",
                            buildJsonObject {
                                put("session_id", JsonPrimitive(sessionId))
                                put("omit_messages", JsonPrimitive(true))
                            },
                            timeoutMs = 15_000,
                        )?.jsonObject
                    }.getOrNull()
                    val tSid = freshSnap?.get("session_id")?.jsonPrimitive?.contentOrNullSafe()?.takeIf { it.isNotBlank() } ?: sessionId
                    if (freshSnap != null && resolveUnknownAdmissionsIfPresent(tSid, freshSnap) > 0) {
                        continue
                    }
                }
                if (msg.contains("unknown method", true) || msg.contains("not_found", true)) {
                    break
                }
                if (msg.contains("session_busy", true)) {
                    return SessionModelSwitchResult(
                        applied = true,
                        deferred = true,
                        model = model,
                        provider = provider,
                    )
                }
                if (msg.contains("model_resolution_failed", true)) {
                    throw IllegalStateException("Sunucu '$provider / $model' modelini çözümleyemedi (API anahtarı veya sağlayıcı yapılandırmasını kontrol edin).")
                }
                throw e
            }
        }

        // Eski bağımsız TUI yan-sunucusu yedeği: slash.exec("/model ...")
        val command = "/model $model --provider $provider" +
            (if (persistGlobal) " --global" else "") +
            (reasoning?.takeIf { it.isNotBlank() }?.let { " --reasoning $it" } ?: "")
        val output = slashExec(sessionId, command)
        val reply = modelSwitchReply(output)
        check(reply != ModelSwitchReply.Rejected) {
            output.trim().take(1200).ifBlank { "Model değiştirilemedi: $provider/$model" }
        }
        return SessionModelSwitchResult(
            applied = true,
            deferred = reply == ModelSwitchReply.Deferred,
            model = model,
            provider = provider,
        )
    }

    /**
     * `hermes-gateway-v1` üzerinde düşünme seviyesini (`session.mutate(operation="reasoning")`)
     * günceller; desteklemeyen eski sunucuda `/reasoning <level>` slash komutuna düşer.
     */
    suspend fun switchSessionReasoning(sessionId: String, level: String): Boolean {
        var resolvedUnknownOnce = false
        for (attempt in 0..2) {
            try {
                val snap = request(
                    "session.resume",
                    buildJsonObject {
                        put("session_id", JsonPrimitive(sessionId))
                        put("omit_messages", JsonPrimitive(true))
                    },
                    timeoutMs = 15_000,
                )?.jsonObject ?: break
                val targetSid = snap["session_id"]?.jsonPrimitive?.contentOrNullSafe()
                    ?.takeIf { it.isNotBlank() } ?: sessionId
                if (!resolvedUnknownOnce && extractUnknownAdmissions(snap).isNotEmpty()) {
                    resolvedUnknownOnce = true
                    if (resolveUnknownAdmissionsIfPresent(targetSid, snap) > 0) continue
                }
                val rev = snap["revision"]?.jsonPrimitive?.contentOrNullSafe()?.toLongOrNull() ?: break
                val gen = snap["execution_generation"]?.jsonPrimitive?.contentOrNullSafe()?.toLongOrNull()
                request(
                    "session.mutate",
                    buildJsonObject {
                        put("session_id", JsonPrimitive(targetSid))
                        put("operation", JsonPrimitive("reasoning"))
                        put("request_id", JsonPrimitive(java.util.UUID.randomUUID().toString().replace("-", "")))
                        put("expected_revision", JsonPrimitive(rev))
                        if (gen != null) put("expected_generation", JsonPrimitive(gen))
                        put("payload", buildJsonObject { put("effort", JsonPrimitive(level)) })
                    },
                    timeoutMs = 15_000,
                )
                return true
            } catch (cancelled: kotlinx.coroutines.CancellationException) {
                throw cancelled
            } catch (e: Exception) {
                val msg = e.message.orEmpty()
                if (attempt < 2 && (msg.contains("revision_conflict", true) || msg.contains("stale_generation", true))) {
                    continue
                }
                if (attempt < 2 && msg.contains("unknown_execution", true) && !resolvedUnknownOnce) {
                    resolvedUnknownOnce = true
                    val freshSnap = runCatching {
                        request(
                            "session.resume",
                            buildJsonObject {
                                put("session_id", JsonPrimitive(sessionId))
                                put("omit_messages", JsonPrimitive(true))
                            },
                            timeoutMs = 15_000,
                        )?.jsonObject
                    }.getOrNull()
                    val tSid = freshSnap?.get("session_id")?.jsonPrimitive?.contentOrNullSafe()?.takeIf { it.isNotBlank() } ?: sessionId
                    if (freshSnap != null && resolveUnknownAdmissionsIfPresent(tSid, freshSnap) > 0) continue
                }
                if (msg.contains("session_busy", true)) {
                    // Meşgul oturumda slash.exec pending_reasoning olarak sıraya alır
                    break
                }
                if (msg.contains("unknown method", true) || msg.contains("invalid_params", true)) {
                    break
                }
            }
        }
        val output = slashExec(sessionId, "/reasoning $level")
        return reasoningSwitchAccepted(output, level) ||
            output.contains(level, ignoreCase = true) && !output.contains("invalid", ignoreCase = true)
    }

    /**
     * Slash komutu çalıştırır — Telegram bot'undaki `/model`, `/cron`, `/skills`…
     * komutlarının aynısı. Çıktı düz metin döner.
     */
    suspend fun slashExec(sessionId: String, command: String): String {
        val result = request(
            "slash.exec",
            buildJsonObject {
                put("session_id", JsonPrimitive(sessionId))
                put("command", JsonPrimitive(command))
            },
            timeoutMs = 60_000,
        )
        return result?.jsonObject?.get("output")?.jsonPrimitive?.contentOrNullSafe().orEmpty()
    }

    /** Oturumda cevap bekleyen onaylar (oturuma bağlanmadan okunur). */
    suspend fun pendingApprovals(sessionId: String): List<PendingApproval> = GatewayPrompts.parsePending(
        request(
            "approval.pending",
            buildJsonObject { put("session_id", JsonPrimitive(sessionId)) },
            timeoutMs = 10_000,
        ) as? JsonObject,
    )

    /**
     * TEK bir onayı, kimliğiyle cevaplar.
     *
     * [promptId] yoksa (eski kart) yalnız oturumda tam bir istek bekliyorsa o
     * istek cevaplanır; birden çok istek varsa hangisi olduğu tahmin edilmez.
     * Ret sebebi sunucunun kimlikli çağrısında yer almıyor; oturumda bekleyen tek
     * istek buysa sebep `/deny` ile iletilir.
     */
    suspend fun respondApproval(
        sessionId: String,
        promptId: String?,
        approve: Boolean,
        reason: String = "",
    ): ApprovalOutcome {
        val cleanReason = reason.trim()
        val needsList = promptId.isNullOrBlank() || (!approve && cleanReason.isNotEmpty())
        val waiting = if (needsList) runCatching { pendingApprovals(sessionId) }
            .onFailure { if (it is kotlinx.coroutines.CancellationException) throw it }.getOrNull() else null
        val target = promptId?.takeIf { it.isNotBlank() } ?: when (waiting?.size) {
            1 -> waiting.single().promptId
            0 -> return ApprovalOutcome.AlreadyClosed
            else -> error("Hangi onay olduğu anlaşılamadı; sohbeti açıp oradan yanıtlayın")
        }
        if (!approve && cleanReason.isNotEmpty() && waiting?.singleOrNull()?.promptId == target) {
            slashExec(sessionId, ApprovalCenter.slashCommand(false, cleanReason))
            promptGenerations.remove(target)
            return ApprovalOutcome.Resolved
        }
        var generation = promptGenerations[target]
        if (generation == null) {
            // Bu sokette görülmemiş istek: oturuma bağlan (cevap verme yetkisi bağlı
            // istemcidedir) ve isteğin neslini anlık görüntüden al.
            val snapshot = runCatching {
                request(
                    "session.resume",
                    buildJsonObject {
                        put("session_id", JsonPrimitive(sessionId))
                        put("omit_messages", JsonPrimitive(true))
                    },
                    timeoutMs = 30_000,
                ) as? JsonObject
            }.onFailure { if (it is kotlinx.coroutines.CancellationException) throw it }.getOrNull()
            rememberProtocol(snapshot)
            if (snapshot?.get("prompts") is kotlinx.serialization.json.JsonArray) {
                generation = GatewayPrompts.generationInSnapshot(snapshot, target)
                    ?: return ApprovalOutcome.AlreadyClosed
            }
        }
        val choice = GatewayPrompts.choiceFor(approve, waiting?.firstOrNull { it.promptId == target }?.choices.orEmpty())
            ?: error("Bu istek telefondan tek seferlik onaylanamıyor; bilgisayardan yanıtlayın")
        val result = request(
            "approval.respond",
            GatewayPrompts.respondParams(sessionId, target, choice, generation),
            timeoutMs = 30_000,
        ) as? JsonObject
        promptGenerations.remove(target)
        return GatewayPrompts.outcome(result)
    }

    /** Süren üretimi keser (ChatGPT'deki "durdur" düğmesinin karşılığı). */
    suspend fun interrupt(sessionId: String) {
        // Canonical authority requires the exact observed turn. Legacy gateways expose no generation
        // and retain the original payload. A stale_generation refusal is surfaced, never retried
        // against a newer turn which the user did not ask to stop.
        val generation = executionGenerations[sessionId]
        request(
            "session.interrupt",
            buildJsonObject {
                put("session_id", JsonPrimitive(sessionId))
                if (generation != null) put("execution_generation", JsonPrimitive(generation))
            },
            timeoutMs = 10_000,
        )
    }

    /** Geçmiş bir oturuma bağlanıp kaldığı yerden devam eder. */
    suspend fun resumeSession(sessionId: String): String = resumeSession(sessionId, null)

    suspend fun resumeSession(sessionId: String, agentProfile: String?): String {
        val result = request(
            "session.resume",
            buildJsonObject {
                put("session_id", JsonPrimitive(sessionId))
                agentProfile?.takeIf { it.isNotBlank() }?.let { put("profile", JsonPrimitive(it)) }
                put("omit_messages", JsonPrimitive(true))
            },
            timeoutMs = 60_000,
        )
        val owner = agentProfile?.takeIf { it.isNotBlank() } ?: sessionProfiles[sessionId]
        return bindSession(result, sessionId).also { rememberProfile(owner, it, storedSessionId(it), sessionId) }
    }

    // ── Canlı oturum müdahalesi ───────────────────────────────────────
    //
    // Bu dört çağrı Hermes'in en ayırt edici yeteneği: başka bir kanalda
    // (Telegram, cron, CLI, TUI) çalışan bir ajana telefondan müdahale etmek.

    /** Gateway'de şu an canlı olan oturumlar (tarihsel DB değil). */
    suspend fun activeSessions(currentSessionId: String? = null): List<LiveSession> {
        val result = request(
            "session.active_list",
            buildJsonObject {
                currentSessionId?.let { put("current_session_id", JsonPrimitive(it)) }
            },
            timeoutMs = 15_000,
        ) ?: error("Canlı oturum listesi alınamadı")
        return runCatching {
            require(result.jsonObject["sessions"] is kotlinx.serialization.json.JsonArray) { "Canlı oturum listesi geçersiz" }
            json
                .decodeFromJsonElement(ActiveSessionsResponse.serializer(), result)
                .sessions
        }.onFailure {
            // FR-002: çözüm hatası BOŞ liste diye yutulmasın — iz bırak;
            // aksi halde "canlı oturum yok" ile "bozuk yanıt" ayırt edilemiyor.
            DiagLog.w("ws", "session.active_list cozulemedi: ${it.message}")
        }.getOrThrow()
    }

    /**
     * Oturumun mesaj geçmişi — **canlı oturumlar için tek doğru kaynak**.
     *
     * REST `/api/sessions/{id}/messages` yalnız veritabanına yazılmış mesajları
     * görür; canlı bir oturumun geçmişi ise gateway'in belleğinde durur ve
     * kapanana kadar DB'ye düşmeyebilir (361 mesajlık canlı oturum REST'te 0
     * dönüyordu). Bu RPC önce DB'yi dener, yoksa bellekteki geçmişi verir.
     */
    suspend fun subagentList(sessionId: String): JsonObject? = request(
        "subagent.list", buildJsonObject { put("session_id", JsonPrimitive(sessionId)) }, timeoutMs = 8_000,
    ) as? JsonObject

    suspend fun sessionHistory(sessionId: String): List<SessionMessage> {
        val result = request(
            "session.history",
            buildJsonObject { put("session_id", JsonPrimitive(sessionId)) },
            timeoutMs = 30_000,
        ) ?: return emptyList()
        return runCatching {
            json
                .decodeFromJsonElement(SessionHistoryResponse.serializer(), result)
                .messages
                .map { it.toSessionMessage() }
        }.getOrElse { error ->
            DiagLog.w("ws", "session.history biçimi çözülemedi: ${error.javaClass.simpleName}")
            throw java.io.IOException("Hermes sohbet geçmişini tanınmayan bir biçimde gönderdi.",error)
        }
    }

    /** Canlı bir oturuma bağlanır — öncekini kapatmaz. */
    suspend fun activateSession(sessionId: String): String {
        // Kanonik sunucuda `session.activate` bu soketi "eski istemci" diye işaretler;
        // doğrudan `session.resume` aynı işi yapar.
        if (canonicalBackend) return resumeSession(storedSessionId(sessionId))
        val result = try { request(
            "session.activate",
            buildJsonObject {
                put("session_id", JsonPrimitive(sessionId))
                put("omit_messages", JsonPrimitive(true))
            },
        ) } catch (cancelled: kotlinx.coroutines.CancellationException) { throw cancelled }
        catch (error: Exception) {
            // Canonical hermes-gateway-v1 attaches by durable resume; it does not serve
            // the standalone TUI's activate verb. Never retry a submitted user prompt.
            if (error.message.orEmpty().contains("unknown method: session.activate", ignoreCase = true)) {
                canonicalBackend=true
                return resumeSession(storedSessionId(sessionId))
            }
            throw error
        }
        return bindSession(result, storedSessionId(sessionId))
    }

    /**
     * Çalışan tura KESMEDEN metin enjekte eder.
     *
     * Metin, sonraki araç yığınının son sonucuna iliştirilir; model bir sonraki
     * iterasyonunda görür. Tur bölünmez, rol sırası bozulmaz.
     * Dönen `status`: "queued" | "rejected".
     */
    suspend fun steer(sessionId: String, text: String): String {
        val result = request(
            "session.steer",
            buildJsonObject {
                put("session_id", JsonPrimitive(sessionId))
                put("text", JsonPrimitive(text))
            },
            timeoutMs = 15_000,
        )
        return result?.jsonObject?.get("status")?.jsonPrimitive?.contentOrNullSafe() ?: "unknown"
    }

    /**
     * Süren model turunu yönlendirir, geçerli işi koruyarak.
     *
     * Ajan aktif-tur yönlendirmeyi desteklemiyorsa 4010 hatası döner —
     * bu durumda çağıran `steer`e düşmeli.
     */
    suspend fun redirect(sessionId: String, text: String): String {
        val result = request(
            "session.redirect",
            buildJsonObject {
                put("session_id", JsonPrimitive(sessionId))
                put("text", JsonPrimitive(text))
            },
            timeoutMs = 15_000,
        )
        return result?.jsonObject?.get("status")?.jsonPrimitive?.contentOrNullSafe() ?: "unknown"
    }

    override suspend fun listProjects(): RemoteProjectsResponse {
        val res = request("projects.list", buildJsonObject {}, timeoutMs = 15_000)
            ?: error("Proje listesi alınamadı")
        return json.decodeFromJsonElement(RemoteProjectsResponse.serializer(), res)
    }

    override suspend fun createProject(
        name: String,
        description: String?,
        primaryPath: String?,
    ): RemoteProjectDto {
        val params = buildJsonObject {
            put("name", JsonPrimitive(name.trim()))
            description?.trim()?.takeIf { it.isNotBlank() }?.let { put("description", JsonPrimitive(it)) }
            primaryPath?.trim()?.takeIf { it.isNotBlank() }?.let { put("primary_path", JsonPrimitive(it)) }
        }
        val res = request("projects.create", params, timeoutMs = 15_000)?.jsonObject
            ?: error("Proje oluşturulamadı")
        val projElem = res["project"] ?: error("Sunucu proje nesnesi döndürmedi")
        return json.decodeFromJsonElement(RemoteProjectDto.serializer(), projElem)
    }

    override suspend fun updateProject(
        id: String,
        name: String?,
        description: String?,
        primaryPath: String?,
    ): RemoteProjectDto {
        val params = buildJsonObject {
            put("id", JsonPrimitive(id))
            name?.trim()?.takeIf { it.isNotBlank() }?.let { put("name", JsonPrimitive(it)) }
            if (description != null) put("description", JsonPrimitive(description.trim()))
        }
        val res = request("projects.update", params, timeoutMs = 15_000)?.jsonObject
            ?: error("Proje güncellenemedi")
        var projElem = res["project"] ?: error("Güncellenen proje döndürülmedi")
        val cleanPath = primaryPath?.trim().orEmpty()
        if (cleanPath.isNotBlank()) {
            val folderRes = runCatching {
                request(
                    "projects.add_folder",
                    buildJsonObject {
                        put("id", JsonPrimitive(id))
                        put("path", JsonPrimitive(cleanPath))
                        put("is_primary", JsonPrimitive(true))
                    },
                    timeoutMs = 15_000,
                )?.jsonObject
            }.getOrNull()
            folderRes?.get("project")?.let { projElem = it }
        }
        return json.decodeFromJsonElement(RemoteProjectDto.serializer(), projElem)
    }

    override suspend fun deleteProject(id: String): RemoteProjectsResponse {
        val res = request(
            "projects.delete",
            buildJsonObject { put("id", JsonPrimitive(id)) },
            timeoutMs = 15_000,
        ) ?: error("Proje silinemedi")
        return json.decodeFromJsonElement(RemoteProjectsResponse.serializer(), res)
    }

    override suspend fun setActiveProject(id: String?): String? {
        val res = request(
            "projects.set_active",
            buildJsonObject {
                if (!id.isNullOrBlank()) put("id", JsonPrimitive(id))
            },
            timeoutMs = 10_000,
        )?.jsonObject
        return res?.get("active_id")?.jsonPrimitive?.contentOrNullSafe()
    }

    override suspend fun fetchProjectSessionMap(): Map<String, String> {
        val res = request(
            "projects.tree",
            buildJsonObject {
                put("preview_limit", JsonPrimitive(200))
                put("session_limit", JsonPrimitive(2000))
            },
            timeoutMs = 15_000,
        )?.jsonObject ?: return emptyMap()
        return parseProjectTreeSessionMap(res)
    }

    private fun failAllPending(reason: String) {
        val snapshot = synchronized(pendingLock) {
            val copy = pending.values.toList()
            pending.clear()
            copy
        }
        snapshot.forEach { it.completeExceptionally(IllegalStateException(reason)) }
    }

    private fun emitPrompt(event: GatewayPrompts.Event) {
        _events.tryEmit(GatewayEvent(type = event.type, sessionId = event.sessionId, payload = event.payload))
    }

    private fun handleFrame(text: String) {
        val frame = runCatching { json.parseToJsonElement(text).jsonObject }.getOrNull()
            ?: return

        val id = frame["id"]?.jsonPrimitive?.contentOrNullSafe()
        val method = (frame["method"] as? JsonPrimitive)?.contentOrNullSafe()
        if (id != null && method != null) {
            // Sunucudan GELEN istek: eskiden "bekleyen çağrı yok" diye atılıyordu,
            // onay ve soru kartı hiç görünmüyordu.
            val event = (frame["params"] as? JsonObject)?.let { GatewayPrompts.fromServerRequest(method, it) }
            if (event != null) emitPrompt(event) else DiagLog.d("ws", "sunucu isteği desteklenmiyor: $method")
            return
        }
        if (id != null) {
            val call = synchronized(pendingLock) { pending.remove(id) } ?: return
            val error = frame["error"]?.jsonObject?.get("message")?.jsonPrimitive?.contentOrNullSafe()
            if (error != null) call.completeExceptionally(GatewayRefusal(error))
            else call.complete(frame["result"])
            return
        }

        if (frame["method"]?.jsonPrimitive?.contentOrNullSafe() == "event") {
            val params = frame["params"]?.jsonObject ?: return
            val type = params["type"]?.jsonPrimitive?.contentOrNullSafe() ?: return
            rememberExecutionGeneration(params)
            if (GatewayReady.isReady(type)) {
                // Bilgi karesi: yalnız "ready gördüm" işaretlenir. Bağlantı
                // 101'de zaten Open; burada durumu geri almıyoruz.
                readyTimer?.cancel()
                readyTimer = null
                readySeen.set(true)
                DiagLog.i("ws", "gateway.ready alındı (bilgi karesi)")
                return
            }
            // ÖNEMLİ: `scope.launch { emit }` kullanma — her çerçeve ayrı bir
            // coroutine'e giderdi ve `message.delta` parçaları sırasını kaybederdi
            // (metin karışık çıkar). `tryEmit` OkHttp'nin tek okuma iş parçacığında
            // eşzamanlı çalışır, böylece sıra korunur.
            val evSid = params["session_id"]?.jsonPrimitive?.contentOrNullSafe()
            val evPayload = params["payload"]?.jsonObject
            if (type == "request.cancel") {
                evPayload?.let { GatewayPrompts.fromCancel(evSid, it) }?.let(::emitPrompt)
                return
            }
            if (type == "approval.request") {
                val promptId = (evPayload?.get("prompt_id") as? JsonPrimitive)?.contentOrNullSafe()
                val generation = ((evPayload?.get("execution_generation") ?: params["execution_generation"]) as? JsonPrimitive)
                    ?.content?.toLongOrNull()
                if (!promptId.isNullOrBlank() && generation != null) promptGenerations[promptId] = generation
            }
            if (!evSid.isNullOrBlank()) {
                when (type) {
                    "session.info" -> rememberSessionModel(evSid, storedSessionId(evSid), evPayload)
                    "session.usage", "message.complete" -> rememberSessionTelemetry(evSid, storedSessionId(evSid), evPayload)
                }
            }
            _events.tryEmit(
                GatewayEvent(
                    type = type,
                    sessionId = evSid,
                    payload = evPayload,
                )
            )
        }
    }

    /**
     * B3 (v6.3) keepalive döngüsü: 25 sn'de bir `ping` RPC'si.
     *
     * Yanıt gelmezse (8 sn bütçe) kayıp sayılır; **2 ardışık** kayıpta soket
     * kapatılır ve yeniden bağlanma başlar. JSON-RPC hata karesi de "yanıt"tır:
     * eski sunucu `ping` metodunu tanımasa bile çerçeve döndüğü için bağlantı
     * canlı sayılır (yanlış kopma üretmez).
     */
    private fun startKeepalive() {
        stopKeepalive()
        keepalive.reset()
        keepaliveJob = scope.launch {
            while (keepaliveJob?.isActive == true) {
                delay(keepalive.intervalMillis)
                if (_connection.value !is ConnectionState.Open) continue
                val t0 = System.nanoTime()
                val answered = try {
                    request("ping", timeoutMs = KeepalivePolicy.PONG_TIMEOUT_MS)
                    _latencyMs.value = ((System.nanoTime() - t0) / 1_000_000L).coerceAtLeast(1L)
                    true
                } catch (e: java.util.concurrent.CancellationException) {
                    throw e
                } catch (e: Exception) {
                    // Zaman aşımı dışındaki her sonuç çerçeve aldığımızı gösterir.
                    val ok = !(e is IllegalStateException && e.message?.contains("yanıt yok") == true)
                    if (ok) _latencyMs.value = ((System.nanoTime() - t0) / 1_000_000L).coerceAtLeast(1L)
                    ok
                }
                if (answered) {
                    keepalive.onAnswered()
                } else if (keepalive.onMissed()) {
                    DiagLog.w(
                        "ws",
                        "keepalive: ${keepalive.consecutiveMisses} ardışık ping yanıtsız → soket kapatılıyor",
                    )
                    // v6.4 madde G: güncel soketi geçersiz kıl (nesil artışı
                    // iptalden ÖNCE) + TEK scheduleReconnect. Eski kod yalnız
                    // cancel ediyordu; iptal tetikli onFailure da ayrıca
                    // scheduleReconnect çağırıyordu → çift plan döngüsü.
                    val oldGen = socketGeneration
                    socketGeneration++
                    stabilityJob?.cancel()
                    stabilityJob = null
                    if (socket != null) wsDiag("WS gen=$oldGen keepalive kaybı → yeniden bağlanma")
                    socket?.cancel()
                    socket = null
                    scheduleReconnect()
                    break
                }
            }
        }
    }

    private fun stopKeepalive() {
        keepaliveJob?.cancel()
        keepaliveJob = null
    }

    /**
     * v6.4 tanılama (madde H): her aç/kapa logcat'e de yazılır — kanıt için
     * `adb logcat -s HermesWs` yeterlidir. DiagLog'a da gider.
     */
    private fun wsDiag(msg: String) {
        DiagLog.d("ws", msg)
        runCatching { android.util.Log.d("HermesWs", msg) }
    }

    /**
     * B3 (v6.3): kesintide yeniden bağlanma — 1 → 2 → 4 → 8 → 15 sn, tavan 15 sn,
     * deneme sayısı sınırsız. Kullanıcıya "Yeniden bağlanıyor (n. deneme, 4 sn)"
     * durumu yayınlanır. (Eski ±%25 jitter kaldırıldı: istenen dizi kesin.)
     *
     * v6.4 madde D: TEK iş — aktifken yenisini açmaz. Eski kod her onFailure'da
     * yeni bir `scope.launch` açıyordu; çift plan → çift açılış → çift iptal →
     * yeni onFailure… kendini besleyen döngü (teşhis madde 3).
     */
    private fun scheduleReconnect(minDelayMs: Long = 0L) {
        if (closedByUser) return
        if (reconnectJob?.isActive == true) {
            wsDiag("WS reconnect zaten planlı → ikinci plan yok (attempt=$reconnectAttempt)")
            return
        }
        // v6.4: yalnız GÜNCEL nesilden planla. Job tetiklendiğinde nesil
        // değiştiyse (araya başka bir açılış girdiyse) açılış iptal edilir.
        val gen = socketGeneration
        reconnectAttempt++
        val backoffMs = maxOf(WsBackoff.delayMs(reconnectAttempt), minDelayMs)
        _connection.value = ConnectionState.Reconnecting(reconnectAttempt, backoffMs)
        wsDiag("WS reconnect #$reconnectAttempt in ${backoffMs}ms (gen=$gen)")
        reconnectScheduleCount++
        reconnectJob = scope.launch {
            delay(backoffMs)
            if (closedByUser) return@launch
            if (gen != socketGeneration) {
                wsDiag("WS reconnect iptal edildi (gen=$gen güncel=$socketGeneration)")
                return@launch
            }
            openSocket()
        }
    }

    /**
     * v6.4: her dinleyici kendi SOKET NESLİNİ taşır (`gen`). İptal edilmiş bir
     * soketin gecikmeli `onFailure`/`onClosed` callback'i güncel nesle ait
     * olmadığı için YOK SAYILIR — döngünün beslendiği yer tam burasıydı.
     */
    private inner class Listener(private val gen: Int) : WebSocketListener() {
        override fun onOpen(webSocket: WebSocket, response: Response) {
            // v6.4 madde A: eski neslin geç açılışı yeni durumu bozmasın.
            if (gen != socketGeneration) {
                wsDiag("WS gen=$gen eski open yok sayıldı (güncel=$socketGeneration)")
                webSocket.cancel()
                return
            }
            val wasReconnect = reconnectAttempt > 0
            everOpened = true
            consecutiveAuthRejects = 0
            // v6.4 madde C: burada reconnectAttempt SIFIRLANMAZ — sıfırlamak
            // backoff'u (1→2→4→8→15) hiç devreye sokmuyordu (teşhis madde 4).
            // Sıfırlama yalnız 30 sn kararlı açık kaldıktan sonra (stabilityJob).
            val nowMs = System.currentTimeMillis()
            val started = connectStartedAtMs.get()
            if (started > 0L && nowMs >= started) {
                _latencyMs.value = (nowMs - started).coerceIn(1L, 15_000L)
            }
            openedAtMs.set(nowMs)
            lastOpenAt = nowMs
            if (currentHttpBase.isNotBlank()) {
                ServerProfile.remember(profile.id, currentHttpBase)
                AddressHealth.noteSuccess(profile.id, currentHttpBase)
            }
            readySeen.set(false)
            startKeepalive()
            // J1 KÖK NEDEN: 101 = taşıma hazır. `gateway.ready` yalnız bir BİLGİ
            // karesidir (skin/heartbeat). Dashboard /api/status taraması event
            // loop'u 14-16 sn GIL'e kilitleyebiliyor (bkz. web_server_gateway.py
            // _TOPOLOGY_CACHE notu) ve eski sunucular bu olayı hiç göndermiyor.
            // Bu yüzden 12 sn'lik katı kapı regresyondu: soket açıkken uygulama
            // Error'a düşüyor, sohbet/pano hiç açılmıyordu. Artık Open hemen.
            _connection.value = ConnectionState.Open
            wsDiag("WS gen=$gen open attempt=$reconnectAttempt")
            DiagLog.i("ws", "ws el sıkışması 101 · bağlantı açık (gateway.ready bilgi karesi)")
            if (wasReconnect) onReconnected?.invoke()
            readyTimer?.cancel()
            readyTimer = scope.launch {
                delay(readyTimeoutMs)
                if (gen != socketGeneration) return@launch
                if (!readySeen.get()) {
                    val msg = GatewayReady.missedMessage(readyTimeoutMs)
                    // Error DEĞİL: yalnız teşhis kaydı; bağlantı açık kalır.
                    DiagLog.w("ws", msg)
                    ConnectionJournal.record("ws", "ready yok: $msg", msg)
                }
            }
            // v6.4 madde C: 30 sn kararlı açık kalırsa deneme sayacını sıfırla —
            // backoff yalnız burada sıfırlanır.
            stabilityJob?.cancel()
            stabilityJob = scope.launch {
                delay(stableOpenResetMs)
                if (gen == socketGeneration && _connection.value == ConnectionState.Open) {
                    reconnectAttempt = 0
                    wsDiag("WS gen=$gen ${stableOpenResetMs / 1000} sn kararlı → backoff sıfırlandı")
                }
            }
        }

        override fun onMessage(webSocket: WebSocket, text: String) {
            // v6.4 madde A: eski neslin kareleri yok sayılır.
            if (gen != socketGeneration) return
            // Normalde bir kare = bir JSON nesnesi (dashboard da böyle ayrıştırıyor).
            // Satırlara bölmek, çok satırlı JSON'u parçalayıp veri düşürürdü; bu yüzden
            // önce bütünü dene, yalnız başarısız olursa satır-ayrılmış akışa düş.
            if (runCatching { json.parseToJsonElement(text) }.isSuccess) {
                handleFrame(text)
            } else {
                text.lineSequence().forEach { line ->
                    if (line.isNotBlank()) handleFrame(line)
                }
            }
        }

        override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
            if (gen != socketGeneration) return
            webSocket.close(1000, null)
        }

        override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
            // v6.4 madde F: eski neslin gecikmeli kapanışı ne durum yazar ne
            // reconnect planlar — döngünün diğer besleme kolu.
            if (gen != socketGeneration) {
                wsDiag("WS gen=$gen eski close yok sayıldı (güncel=$socketGeneration)")
                return
            }
            wsDiag("WS gen=$gen close code=$code lifetimeMs=${currentSocketLifetimeMs()}")
            stopKeepalive()
            stabilityJob?.cancel()
            stabilityJob = null
            openedAtMs.set(0L)
            readySeen.set(false)
            readyTimer?.cancel()
            readyTimer = null
            _connection.value = ConnectionState.Closed
            // Kapanış kodu tek teşhis ipucu: 1000 düzgün kapanış, 1006 ağ
            // kayboldu, 1011 sunucu hatası. Bekleyen çağrı sayısı da önemli —
            // sıfır değilse kullanıcı "Düşünüyor"da takılı kalıyor demektir.
            DiagLog.w("ws", "closed code=$code reason=${reason.ifBlank { "-" }}")
            journal("closed code=$code reason=${reason.ifBlank { "-" }}")
            // B3 İSTENEN-5: kapanış kodunun Türkçesi kullanıcıya görünür
            // ("Ağ koptu (1006)" gibi); ham kod yalnız teşhis kaydında kalır.
            failAllPending(WsCloseCodes.describe(code))
            if (WsCloseCodes.isFatalForRetry(code)) {
                // 4401/1008: aynı token'la yeniden denemek boşuna — kullanıcı
                // Ayarlar'dan tokenı düzeltmeli (bkz. WsCloseCodes.isFatalForRetry).
                _connection.value = ConnectionState.Error(WsCloseCodes.describe(code))
            } else {
                _connection.value = ConnectionState.Closed
                scheduleReconnect()
            }
        }

        override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
            // v6.4 madde F + teşhis madde 2: İPTAL EDİLMİŞ soketin GECİKMELİ
            // onFailure'ı buraya düşüyordu ve reconnect tetikliyordu. Artık
            // nesil uyuşmuyorsa ne durum yazar ne reconnect planlar.
            if (gen != socketGeneration) {
                wsDiag("WS gen=$gen eski failure yok sayıldı (${t.javaClass.simpleName}, güncel=$socketGeneration)")
                return
            }
            wsDiag("WS gen=$gen failure lifetimeMs=${currentSocketLifetimeMs()} t=${t.javaClass.simpleName}")
            stopKeepalive()
            stabilityJob?.cancel()
            stabilityJob = null
            // FR-002: HTTP yükseltme hatası (ör. 502) "bağlantı hatası" diye
            // yutulmaz — gateway'e ulaşılıyor ama gateway/proxy hata veriyor;
            // kullanıcı ve DiagLog gerçeği (HTTP kodunu) görür.
            val reason = when (response?.code) {
                401, 403 -> "Token reddedildi (${response.code})"
                null -> ConnectionErrors.describe(t).let { base ->
                    // B3 İSTENEN-4: zaman aşımında hedef adres şema+port ile görünür.
                    if (ConnectionErrors.code(t) == "TIMEOUT") {
                        "$base — hedef: ${profile.endpoint?.displayWs() ?: profile.wsBase}"
                    } else {
                        base
                    }
                }
                else -> "Sunucu WS el sıkışmasını reddetti (HTTP ${response.code}) — " +
                    (t.message?.take(120) ?: "gateway geçici olarak meşgul olabilir")
            }
            val wasReadyBeforeFailure = readySeen.get()
            val wasOpenBeforeFailure = _connection.value == ConnectionState.Open
            readySeen.set(false)
            readyTimer?.cancel()
            readyTimer = null
            _connection.value = ConnectionState.Error(reason)
            DiagLog.e("ws", "failed http=${response?.code ?: "-"} kod=${ConnectionErrors.code(t)}", t)
            journal(reason, response?.code)
            failAllPending(reason)
            if (response?.code == 401 || response?.code == 403) {
                consecutiveAuthRejects++
                val transientAuth = response.code == 403 || everOpened
                if (transientAuth) {
                    val bases = wsCandidateBases()
                    if (bases.size > 1) {
                        candidateIndex = (candidateIndex + 1) % bases.size
                    }
                    DiagLog.w("ws", "kimlik/kapı reddi http=${response.code} (${consecutiveAuthRejects}) — yeniden denenecek")
                    // Altıncı retten sonra vazgeçme, seyrekleş: sunucu geri gelince bağlantı kendiliğinden döner.
                    scheduleReconnect(minDelayMs = if (consecutiveAuthRejects <= 6) 10_000L else 300_000L)
                } else {
                    // Kimlik reddi (yanlış token): aynı bilgiyle yeniden denemek
                    // boşuna — 4401/1008 kapanış kodlarıyla aynı sınıf (bkz.
                    // WsCloseCodes.isFatalForRetry). Durum Error olarak kalır,
                    // kullanıcı Ayarlar'dan tokenı düzeltir.
                    DiagLog.w("ws", "kimlik reddi http=${response.code}; otomatik yeniden deneme yok")
                }
            } else {
                val openAt = openedAtMs.get()
                val lifetime = if (openAt > 0L) System.currentTimeMillis() - openAt else 0L
                openedAtMs.set(0L)
                val wasEstablished = wasReadyBeforeFailure || (wasOpenBeforeFailure && openAt > 0L && lifetime >= 3_000L)
                if (!wasEstablished && currentHttpBase.isNotBlank()) {
                    // Bağlantı kurulamadı (DNS/ConnectTimeout/Refused): bu adresi kısa süre soğut ki
                    // bir sonraki deneme anında çalışan diğer adaya (LAN <-> Uzak) geçsin.
                    AddressHealth.noteFailure(profile.id, currentHttpBase, t.message)
                }
                val bases = wsCandidateBases()
                if (!wasEstablished && bases.size > 1) {
                    candidateIndex = (candidateIndex + 1) % bases.size
                }
                // Açık olan oturum ağ sarsıntısıyla düştüyse veya alternatif sağlıklı aday hazırsa
                // ilk kurtarma denemesini 1-2 sn bekletmeden hızlı (350 ms) başlat.
                if (reconnectAttempt == 0 && (wasEstablished || bases.size > 1)) {
                    if (closedByUser || reconnectJob?.isActive == true) return
                    val g = socketGeneration
                    reconnectAttempt = 1
                    val fastMs = 350L
                    _connection.value = ConnectionState.Reconnecting(1, fastMs)
                    wsDiag("WS hızlı kurtarma #1 in ${fastMs}ms (gen=$g)")
                    reconnectScheduleCount++
                    reconnectJob = scope.launch {
                        delay(fastMs)
                        if (!closedByUser && g == socketGeneration) openSocket()
                    }
                } else {
                    scheduleReconnect()
                }
            }
        }

        /**
         * Tur-10 (F2): kopmayı sınıflandırıp **son kopma nedenleri özetini**
         * tanı kaydına yazar. Dağınık `closed/failed` satırları yerine tek
         * bakışta "ne sıklıkta, hangi kanal, hangi tür" görünür.
         */
        private fun journal(reason: String, httpCode: Int? = null) {
            val r = if (httpCode != null) "HTTP $httpCode $reason" else reason
            ConnectionJournal.record("ws", r, reason)
            DiagLog.w("conn", ConnectionJournal.summary("ws"))
        }
    }
}

/** Bir JsonPrimitive'in içeriğini güvenle okur (JSON null → Kotlin null). */
private fun JsonPrimitive.contentOrNullSafe(): String? =
    if (this is kotlinx.serialization.json.JsonNull) null else content

/**
 * gateway.ready el sıkışması sözleşmesi (saf mantık — birim test edilir).
 *
 * Sunucu (`tui_gateway/ws.py`) WS kabulünden hemen sonra tek bir olay yazar:
 *   {"jsonrpc":"2.0","method":"event",
 *    "params":{"type":"gateway.ready","payload":{"skin":…,"heartbeat":true,…}}}
 * Bu olay gelmeden bağlantı "hazır" değildir; istek göndermek sessiz düşüş
 * üretir. [GatewayWsClient] bu yüzden `Open`'ı yalnız bu olaydan sonra ilan eder.
 */
object GatewayReady {
    /** Normalde ilk karede gelir; 12 sn cömert bir üst sınır. */
    const val TIMEOUT_MS = 12_000L
    const val EVENT_TYPE = "gateway.ready"

    fun isReady(type: String?): Boolean = type == EVENT_TYPE

    /**
     * J1: bu olay gelmese de bağlantı AÇIK kalır — mesaj artık hata değil,
     * teşhis uyarısıdır (eski sunucu ya da ağır yükte geciken dashboard).
     */
    fun missedMessage(timeoutMs: Long = TIMEOUT_MS): String {
        val sn = (timeoutMs / 1000).coerceAtLeast(1)
        return com.hermes.mobile.ui.tr(
            "Bağlantı açık; ${sn} sn içinde gateway.ready bilgi karesi gelmedi " +
                "(eski Hermes sürümü olabilir) — sohbet çalışmaya devam eder.",
            "Connection is open; the gateway.ready info frame did not arrive within ${sn}s " +
                "(possibly an older Hermes build) — chat keeps working.",
        )
    }
}

data class GatewayEvent(
    val type: String,
    val sessionId: String? = null,
    val payload: JsonObject? = null,
) {
    /** message.delta / thinking.delta gibi olaylarda akan metin parçası. */
    // JsonNull is a JsonPrimitive whose content is the four letters "null"; reading it as text
    // put a literal "null" message on screen (seen on the phone, 30.11.2026).
    val text: String?
        get() = (payload?.get("text") as? JsonPrimitive)?.contentOrNullSafe()

    /** tool.* olaylarında araç adı. */
    val toolName: String?
        get() = (payload?.get("name") as? JsonPrimitive)?.contentOrNullSafe()

    val toolDetail: String?
        get() = listOf("preview", "summary", "context", "text", "arguments", "args_text", "args", "result_text", "output", "result", "error")
            .mapNotNull { key -> payload?.get(key)?.takeUnless { it is kotlinx.serialization.json.JsonNull }
                ?.let { if (it is JsonPrimitive) it.content else it.toString() } }
            .filter { it.isNotBlank() }.distinct().joinToString("\n\n").ifBlank { null }

    /** Araç çalışırken kart ve canlı işlem çubuğunda gösterilecek tek satırlık temiz özet. */
    val toolPreview: String?
        get() = SessionTelemetryParser.summarizeToolOperation(toolName, payload, toolDetail)
}

sealed interface ConnectionState {
    data object Idle : ConnectionState
    data object Connecting : ConnectionState
    data object Open : ConnectionState
    data object Closed : ConnectionState

    /**
     * B3 (v6.3) — yeniden bağlanma bekleniyor. [attempt] 1'den başlar,
     * [backoffMs] bu denemeden önceki beklemedir (bkz. [WsBackoff]).
     */
    data class Reconnecting(val attempt: Int, val backoffMs: Long) : ConnectionState

    data class Error(val reason: String) : ConnectionState
}

/**
 * Hermes Mac `tui_gateway` (`methods_projects.py` / `~/.hermes/projects.db`)
 * ile çift yönlü proje senkronizasyon sözleşmesi.
 */
@Serializable
data class RemoteProjectFolderDto(
    val path: String = "",
    val label: String? = null,
    @SerialName("is_primary") val isPrimary: Boolean = false,
    @SerialName("added_at") val addedAt: Long = 0L,
)

@Serializable
data class RemoteProjectDto(
    val id: String = "",
    val slug: String = "",
    val name: String = "",
    val description: String? = null,
    val icon: String? = null,
    val color: String? = null,
    @SerialName("board_slug") val boardSlug: String? = null,
    @SerialName("primary_path") val primaryPath: String? = null,
    val archived: Boolean = false,
    @SerialName("created_at") val createdAt: Long = 0L,
    val folders: List<RemoteProjectFolderDto> = emptyList(),
) {
    val effectiveWorkspacePath: String
        get() = primaryPath?.trim()?.takeIf { it.isNotBlank() }
            ?: folders.firstOrNull { it.isPrimary }?.path?.trim()?.takeIf { it.isNotBlank() }
            ?: folders.firstOrNull()?.path?.trim().orEmpty()
}

@Serializable
data class RemoteProjectsResponse(
    val projects: List<RemoteProjectDto> = emptyList(),
    @SerialName("active_id") val activeId: String? = null,
)

interface RemoteProjectsPort {
    suspend fun listProjects(): RemoteProjectsResponse
    suspend fun createProject(name: String, description: String? = null, primaryPath: String? = null): RemoteProjectDto
    suspend fun updateProject(id: String, name: String? = null, description: String? = null, primaryPath: String? = null): RemoteProjectDto
    suspend fun deleteProject(id: String): RemoteProjectsResponse
    suspend fun setActiveProject(id: String?): String?
    suspend fun fetchProjectSessionMap(): Map<String, String> = emptyMap()
}

/**
 * Mac Gateway `projects.tree` cevabından açıkça proje kimliğine (`project_id`) bağlanmış
 * oturum → proje eşlemesini çıkarır.
 *
 * Paylaşımlı çalışma klasörü olan projelerde (ör. `01-CALISMA`) sadece `cwd` üzerinden
 * eşlenen ilgisiz oturumları çekmemek için:
 * - Klasörlü projelerde yalnızca `previewSessions[].project_id == node.id` olan açık atamalar alınır.
 * - Klasörsüz projelerde (ör. `UYAP+`, `Araştırma`, `Video`) `sessionIds` tamamı zaten açık
 *   `project_id` ataması olduğundan eksiksiz alınır.
 */
internal fun parseProjectTreeSessionMap(root: JsonObject): Map<String, String> {
    val projectsArr = root["projects"] as? kotlinx.serialization.json.JsonArray ?: return emptyMap()
    val out = LinkedHashMap<String, String>()
    for (elem in projectsArr) {
        val node = elem as? JsonObject ?: continue
        val pid = (node["id"] as? JsonPrimitive)?.contentOrNullSafe()?.trim().orEmpty()
        if (pid.isEmpty() || !ProjectRepository.isMacProjectId(pid)) continue
        val isAuto = (node["isAuto"] as? JsonPrimitive)?.contentOrNullSafe()?.equals("true", ignoreCase = true) == true
        val isNoProject = (node["isNoProject"] as? JsonPrimitive)?.contentOrNullSafe()?.equals("true", ignoreCase = true) == true
        if (isAuto || isNoProject) continue

        val pathVal = (node["path"] as? JsonPrimitive)?.contentOrNullSafe()?.trim().orEmpty()
        val foldersArr = node["folders"] as? kotlinx.serialization.json.JsonArray
        val isFolderless = pathVal.isEmpty() && (foldersArr == null || foldersArr.isEmpty())

        val previews = node["previewSessions"] as? kotlinx.serialization.json.JsonArray
        if (previews != null) {
            for (sElem in previews) {
                val sObj = sElem as? JsonObject ?: continue
                val sid = (sObj["id"] as? JsonPrimitive)?.contentOrNullSafe()?.trim().orEmpty()
                if (sid.isEmpty()) continue
                val explicitPid = (sObj["project_id"] as? JsonPrimitive)?.contentOrNullSafe()?.trim().orEmpty()
                if (explicitPid == pid || (isFolderless && explicitPid.isEmpty())) {
                    out[sid] = pid
                }
            }
        }

        if (isFolderless) {
            val sessionIds = node["sessionIds"] as? kotlinx.serialization.json.JsonArray
            if (sessionIds != null) {
                for (idElem in sessionIds) {
                    val sid = (idElem as? JsonPrimitive)?.contentOrNullSafe()?.trim().orEmpty()
                    if (sid.isNotEmpty()) out[sid] = pid
                }
            }
        }
    }
    return out
}

/**
 * `session.create` / `session.resume` / `session.info` yanıtlarından aktif model, sağlayıcı
 * ve düşünme çabasını çıkarır.
 */
internal fun parseSessionModelSnapshot(result: JsonElement?): SessionModelSnapshot? {
    val obj = result as? JsonObject ?: return null
    val info = obj["info"] as? JsonObject ?: obj
    val model = (info["model"] as? JsonPrimitive)?.contentOrNullSafe()?.trim()?.takeIf { it.isNotBlank() }
        ?: (obj["model"] as? JsonPrimitive)?.contentOrNullSafe()?.trim()?.takeIf { it.isNotBlank() }
    val provider = (info["provider"] as? JsonPrimitive)?.contentOrNullSafe()?.trim()?.takeIf { it.isNotBlank() }
        ?: (obj["provider"] as? JsonPrimitive)?.contentOrNullSafe()?.trim()?.takeIf { it.isNotBlank() }
    val effort = (info["reasoning_effort"] as? JsonPrimitive)?.contentOrNullSafe()?.trim()?.takeIf { it.isNotBlank() }
        ?: (info["reasoning_effort_wire"] as? JsonPrimitive)?.contentOrNullSafe()?.trim()?.takeIf { it.isNotBlank() }
        ?: (obj["reasoning_effort"] as? JsonPrimitive)?.contentOrNullSafe()?.trim()?.takeIf { it.isNotBlank() }
    if (model == null && provider == null && effort == null) return null
    return SessionModelSnapshot(model = model, provider = provider, reasoningEffort = effort)
}

/**
 * `session.resume` `pending[]` listesindeki `status == "unknown"` (sunucu yeniden başlatma
 * sırasında yarım kalan) kayıtların `(admission_id, generation)` çiftlerini döndürür.
 */
internal fun extractUnknownAdmissions(snap: JsonObject): List<Pair<String, Long>> {
    val pendingArr = snap["pending"] as? kotlinx.serialization.json.JsonArray ?: return emptyList()
    val fallbackGen = (snap["execution_generation"] as? JsonPrimitive)?.contentOrNullSafe()?.toLongOrNull() ?: 0L
    val out = ArrayList<Pair<String, Long>>()
    for (elem in pendingArr) {
        val row = elem as? JsonObject ?: continue
        val status = (row["status"] as? JsonPrimitive)?.contentOrNullSafe()?.trim()?.lowercase(java.util.Locale.ROOT)
        if (status != "unknown") continue
        val admId = (row["admission_id"] as? JsonPrimitive)?.contentOrNullSafe()?.trim().orEmpty()
        if (admId.isEmpty()) continue
        val gen = (row["generation"] as? JsonPrimitive)?.contentOrNullSafe()?.toLongOrNull()
            ?: (row["execution_generation"] as? JsonPrimitive)?.contentOrNullSafe()?.toLongOrNull()
            ?: fallbackGen
        out += admId to gen
    }
    return out
}

/** Sunucunun açıkça verdiği ret (bağlantı kopması ya da zaman aşımı değil). */
class GatewayRefusal(message: String) : IllegalStateException(message)

/** Sunucunun kısa ret kodları: kullanıcı kodu değil, ne olduğunu ve ne yapacağını okur. */
object RefusalText {
    fun of(message: String?): String {
        val m = message.orEmpty().trim()
        fun has(vararg c: String) = c.any { m.contains(it, ignoreCase = true) }
        return when {
            has("permission_denied") -> com.hermes.mobile.ui.tr("Hermes bu sohbete yazmaya izin vermedi. Botu açıp yeni sohbet başlat", "Hermes refused to write to this chat. Open the bot and start a new chat")
            has("session_read_only") -> com.hermes.mobile.ui.tr("Bu eski sohbet yalnız okunabiliyor. Yeni sohbet başlat", "This old chat is read-only. Start a new chat")
            has("provider_reauth_required") -> com.hermes.mobile.ui.tr("Seçili modelin hesabı Mac'te yeniden giriş istiyor. Başka model seç ya da Mac'te giriş yap", "The model's account needs a new sign-in on the Mac. Pick another model or sign in there")
            has("model_resolution_failed") -> com.hermes.mobile.ui.tr("Hermes seçili modeli bulamadı. Başka model seç", "Hermes couldn't find the model. Pick another one")
            has("profile_mismatch") -> com.hermes.mobile.ui.tr("Botun bağlı olduğu Hermes ajanı şu an çalışmıyor. Bot ayarından başka ajan seç", "The bot's Hermes agent isn't running. Pick another agent in the bot's settings")
            has("runtime_draining", "runtime_retired") -> com.hermes.mobile.ui.tr("Hermes şu an yeniden başlıyor. Birkaç dakika sonra yeniden gönder", "Hermes is restarting. Resend in a few minutes")
            has("session_busy") -> com.hermes.mobile.ui.tr("Bu sohbette başka bir yanıt sürüyor. Bitince yeniden gönder", "Another reply is still running here. Resend when it ends")
            has("storage_unavailable") -> com.hermes.mobile.ui.tr("Hermes kayıt dosyasına ulaşamadı. Biraz sonra yeniden gönder", "Hermes couldn't reach its storage. Resend shortly")
            else -> m.take(200).trimEnd('.')
        }
    }
}
