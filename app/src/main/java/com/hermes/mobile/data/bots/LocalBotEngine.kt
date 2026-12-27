package com.hermes.mobile.data.bots

import android.content.Context
import com.hermes.mobile.data.AwaitReplyService
import com.hermes.mobile.data.DiagLog
import com.hermes.mobile.data.FeedRepository
import com.hermes.mobile.data.ServerProfile
import com.hermes.mobile.data.ServerProfileStore
import com.hermes.mobile.data.SettingsStore
import com.hermes.mobile.data.SharedHttp
import com.hermes.mobile.data.XHistoryEngine
import com.hermes.mobile.data.isPrivateHost
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException
import java.util.concurrent.TimeUnit

/** Yerel model ucunun o anki durumu; ekranda aynen gösterilir. */
sealed interface LocalNode {
    data object Unknown : LocalNode
    data object Checking : LocalNode
    data class Up(val base: String, val models: List<String>) : LocalNode
    data class Down(val reason: String) : LocalNode
}

/** Akan yanıt. [text] boşken bot düşünüyor veya canlı araç adımı yürütüyordur. */
data class LiveTurn(
    val conversationId: String,
    val botId: String,
    val startedAt: Long,
    val text: String = "",
    val status: String = "",
    val steps: List<String> = emptyList(),
    val model: String = "",
    val tokensPerSec: Double = 0.0,
    val outputTokens: Int = 0,
)

data class TurnError(val message: String, val at: Long)

/** Stable turn boundary used by queued runs and by late response persistence. */
internal object BotTurnHistory {
    fun through(conversation: BotConversation, userAt: Long): BotConversation {
        val idx = conversation.messages.indexOfLast { it.role == "user" && it.at == userAt }
        return conversation.copy(messages = if (idx < 0) emptyList() else conversation.messages.take(idx + 1))
    }

    fun withAnswer(conversation: BotConversation, userAt: Long, answer: BotMessage): BotConversation? {
        val idx = conversation.messages.indexOfLast { it.role == "user" && it.at == userAt }
        if (idx < 0) return null
        val after = (idx + 1 until conversation.messages.size).takeWhile { conversation.messages[it].role != "user" }
        val updated = conversation.messages.toMutableList().apply {
            repeat(after.size) { removeAt(idx + 1) }
            add(idx + 1, answer)
        }
        return conversation.copy(updatedAt = maxOf(conversation.updatedAt, answer.at), messages = updated)
    }
}

/** SSE satırı → parça. OpenAI uyumlu uçların ortak alanları dışında bir şeye güvenmez. */
internal object BotSse {
    data class ToolCallDelta(val index: Int, val id: String = "", val name: String = "", val arguments: String = "")
    data class Piece(
        val content: String = "",
        val reasoning: Boolean = false,
        val done: Boolean = false,
        val error: String = "",
        val model: String = "",
        val toolCalls: List<ToolCallDelta> = emptyList(),
        val finishReason: String = "",
        val completionTokens: Int = 0,
    )

    fun parse(line: String): Piece? {
        val body = line.trim()
        if (!body.startsWith("data:")) return null
        val raw = body.removePrefix("data:").trim()
        if (raw == "[DONE]") return Piece(done = true)
        val o = runCatching { Json.parseToJsonElement(raw) as? JsonObject }.getOrNull() ?: return null
        (o["error"] as? JsonObject)?.let { return Piece(error = str(it, "message").ifBlank { "Model hata bildirdi" }) }
        (o["error"] as? JsonPrimitive)?.contentOrNull?.let { return Piece(error = it) }
        val usage = o["usage"] as? JsonObject
        val usageComp = usage?.let {
            (it["completion_tokens"] as? JsonPrimitive)?.contentOrNull?.toIntOrNull()
                ?: (it["output_tokens"] as? JsonPrimitive)?.contentOrNull?.toIntOrNull()
                ?: 0
        } ?: 0
        val choice = (o["choices"] as? JsonArray)?.firstOrNull() as? JsonObject ?: return Piece(model = str(o, "model"), completionTokens = usageComp)
        val part = choice["delta"] as? JsonObject ?: choice["message"] as? JsonObject
        val content = part?.let { str(it, "content") }.orEmpty()
        val thinking = part != null && (str(part, "reasoning_content").isNotEmpty() || str(part, "reasoning").isNotEmpty())
        val finishReason = str(choice, "finish_reason")
        val tcArray = part?.get("tool_calls") as? JsonArray
        val toolCalls = tcArray.orEmpty().mapIndexedNotNull { fallbackIdx, elem ->
            val tc = elem as? JsonObject ?: return@mapIndexedNotNull null
            val idx = (tc["index"] as? JsonPrimitive)?.contentOrNull?.toIntOrNull() ?: fallbackIdx
            val id = str(tc, "id")
            val fn = tc["function"] as? JsonObject
            val name = fn?.let { str(it, "name") }.orEmpty()
            val args = fn?.let { str(it, "arguments") }.orEmpty()
            if (id.isBlank() && name.isBlank() && args.isEmpty()) null else ToolCallDelta(idx, id, name, args)
        }
        return Piece(
            content = content,
            reasoning = thinking,
            model = str(o, "model"),
            toolCalls = toolCalls,
            finishReason = finishReason,
            completionTokens = usageComp,
        )
    }

    fun models(raw: String): List<String> {
        val o = runCatching { Json.parseToJsonElement(raw) as? JsonObject }.getOrNull() ?: return emptyList()
        return (o["data"] as? JsonArray).orEmpty().mapNotNull { (it as? JsonObject)?.let { m -> str(m, "id") }?.takeIf(String::isNotBlank) }
    }

    /** Bazı modeller düşünceyi (<think>) veya ham DSML araç bloklarını metnin içine sızdırır; ekrana ve kayda girmez. */
    fun visible(text: String): String {
        val start = text.indexOf("<think>")
        val withoutThink = if (start < 0) {
            text.substringAfter("</think>", text)
        } else {
            val end = text.indexOf("</think>", start)
            text.substring(0, start) + if (end < 0) "" else text.substring(end + 8)
        }
        return OpenBotDsmlParser.stripMarkup(withoutThink).trimStart()
    }

    private fun str(o: JsonObject, k: String) = (o[k] as? JsonPrimitive)?.contentOrNull.orEmpty()
}

/**
 * Yalnız sohbet eden botların motoru: telefon → yerel model (OpenAI uyumlu uç).
 *
 * Hermes oturumu açmaz, Mac'teki bot eklentisini kullanmaz, buluta geçmez: ulaşılamazsa hata
 * gösterir. Yanıt uygulama kapsamında üretilir; ekrandan çıkınca yarıda kalmaz.
 */
object LocalBotEngine {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val probeLock = Mutex()
    private val jobs = HashMap<String, Job>()
    private val poolJobs = HashMap<String, Job>()
    /** OpenBot FIFO kuyruğu: bot meşgulken gelen takip mesajları düşmez, sırayla işlenir. */
    private data class QueuedTurn(val bot: PhoneBot, val userAt: Long)
    private val pendingQueue = HashMap<String, ArrayDeque<QueuedTurn>>()
    private val json = "application/json; charset=utf-8".toMediaType()

    private val _node = MutableStateFlow<LocalNode>(LocalNode.Unknown)
    val node: StateFlow<LocalNode> = _node.asStateFlow()

    private val _live = MutableStateFlow<Map<String, LiveTurn>>(emptyMap())
    val live: StateFlow<Map<String, LiveTurn>> = _live.asStateFlow()

    private val _errors = MutableStateFlow<Map<String, TurnError>>(emptyMap())
    val errors: StateFlow<Map<String, TurnError>> = _errors.asStateFlow()

    private val _poolLiveStatus = MutableStateFlow<Map<String, String>>(emptyMap())
    val poolLiveStatus: StateFlow<Map<String, String>> = _poolLiveStatus.asStateFlow()

    /** Ekranda açık sohbet; yanıtı okunmuş sayılır. */
    @Volatile var visibleConversation: String? = null

    @Volatile private var candidates: List<String> = emptyList()
    private var checkedAt = 0L
    /** Uçtan uca sonuç tabanlı sağlık izleme (K=3 ardışık başarısızlıkta uç bozuk işaretlenir). */
    private val healthLock = Any()
    @Volatile private var consecutiveFailures = 0
    @Volatile var lastRealReplyAtMs = 0L
        private set

    private val probeHttp: OkHttpClient by lazy {
        SharedHttp.client.newBuilder().connectTimeout(3, TimeUnit.SECONDS).readTimeout(5, TimeUnit.SECONDS)
            .callTimeout(7, TimeUnit.SECONDS).followRedirects(false).build()
    }
    private val chatHttp: OkHttpClient by lazy {
        SharedHttp.client.newBuilder().connectTimeout(8, TimeUnit.SECONDS).readTimeout(180, TimeUnit.SECONDS)
            .callTimeout(12, TimeUnit.MINUTES).pingInterval(20, TimeUnit.SECONDS)
            .followRedirects(false).retryOnConnectionFailure(true).build()
    }
    /** Telefon adımı kısa sürer: askıda kalan istek bütün işi bekletmesin. */
    private val stepHttp: OkHttpClient by lazy {
        SharedHttp.client.newBuilder().connectTimeout(8, TimeUnit.SECONDS).readTimeout(STEP_SECONDS, TimeUnit.SECONDS)
            .callTimeout(STEP_SECONDS, TimeUnit.SECONDS).followRedirects(false).retryOnConnectionFailure(true).build()
    }
    /** Arka plan bot kuralları için geniş okuma penceresi (yerel model düşünme süresi). */
    private val ruleHttp: OkHttpClient by lazy {
        SharedHttp.client.newBuilder().connectTimeout(8, TimeUnit.SECONDS).readTimeout(90, TimeUnit.SECONDS)
            .callTimeout(95, TimeUnit.SECONDS).followRedirects(false).retryOnConnectionFailure(true).build()
    }

    /**
     * Denenecek uçlar: Ayarlar'daki yerel adres, Hermes makinesinin 8888 kapısı (yalnız ev ağı
     * adreslerinde), Hermes adresinin `/node-api` yolu (dışarıdayken). Hiçbiri bulut değildir.
     */
    fun candidateBases(profile: ServerProfile?, settingsUrl: String): List<String> {
        val out = LinkedHashSet<String>()
        // Ayardaki adres ev ağında değilse kullanılmaz: bu botlar "Yerel" diye gösteriliyor.
        XHistoryEngine.directLocalLlmBase(settingsUrl)
            ?.takeIf { u -> runCatching { java.net.URI(u).host }.getOrNull()?.let(::isPrivateHost) == true }?.let { out += it }
        val hosts = buildList {
            profile?.activeUrl?.let(::add)
            profile?.candidates?.let(::addAll)
        }
        hosts.forEach { h ->
            val host = runCatching { java.net.URI(h.trim()).host }.getOrNull() ?: return@forEach
            if (isPrivateHost(host)) out += "http://$host:8888/v1"
        }
        if (profile != null) {
            FeedRepository.resolveBaseUrl(profile)?.let { out += it.trimEnd('/') + "/node-api/v1" }
            hosts.map { it.trim().trimEnd('/') }.filter { it.startsWith("http") }.forEach { out += "$it/node-api/v1" }
        }
        return out.toList()
    }

    fun configure(profile: ServerProfile?, settingsUrl: String) {
        val next = candidateBases(profile, settingsUrl)
        if (next == candidates) return
        candidates = next
        checkedAt = 0L
        refresh()
    }

    fun refresh() { scope.launch { probe(force = true) } }

    fun refreshIfStale(maxAgeMs: Long = 60_000L) {
        if (System.currentTimeMillis() - checkedAt > maxAgeMs) scope.launch { probe(force = false, maxAgeMs = maxAgeMs) }
    }

    private suspend fun probe(force: Boolean, maxAgeMs: Long = 60_000L): LocalNode = probeLock.withLock {
        val current = _node.value
        val fresh = System.currentTimeMillis() - checkedAt < maxAgeMs
        if (!force && fresh && current is LocalNode.Up) return current
        if (current !is LocalNode.Up) _node.value = LocalNode.Checking
        // Soğuk/arka plan başlatmasında configure() henüz çağrılmadıysa kayıtlı sunucu ayarlarını kendisi yükle.
        if (candidates.isEmpty()) {
            appContext?.let { ctx ->
                val hydrated = runCatching {
                    candidateBases(ServerProfileStore(ctx).active(), SettingsStore(ctx).current().localLlmUrl)
                }.getOrDefault(emptyList())
                if (hydrated.isNotEmpty()) candidates = hydrated
            }
        }
        val list = (listOfNotNull((current as? LocalNode.Up)?.base) + candidates).distinct()
        var found: LocalNode? = null
        for (base in list) {
            val models = withContext(Dispatchers.IO) {
                runCatching {
                    probeHttp.newCall(Request.Builder().url("$base/models").build()).execute().use { r ->
                        if (r.isSuccessful) BotSse.models(r.body?.string().orEmpty()) else emptyList()
                    }
                }.getOrDefault(emptyList())
            }
            currentCoroutineContext().ensureActive()
            if (models.isNotEmpty()) { found = LocalNode.Up(base, models); break }
        }
        val result = found ?: LocalNode.Down(
            if (list.isEmpty()) "Yerel model adresi ayarlı değil. Ayarlar'dan ekleyebilirsin."
            else "Yerel modele ulaşılamadı. Spark kapalı ya da telefon ev ağının dışında olabilir.",
        )
        _node.value = result
        checkedAt = System.currentTimeMillis()
        DiagLog.i("bots", if (result is LocalNode.Up) "yerel model hazır: ${result.models.first()}" else "yerel model yok (${list.size} aday denendi)")
        result
    }

    /** İletiyi kaydeder ve yanıtı başlatır. Dönen değer sohbet kimliği. */
    fun send(bot: PhoneBot, conversationId: String?, text: String, mark: String = ""): String {
        synchronized(jobs) {
            val now = System.currentTimeMillis()
            val clean = text.trim().take(PhoneBotLogic2.MAX_INPUT)
            val base = conversationId?.let(PhoneBotStore::conversation)
                ?: BotConversation(id = conversationId ?: PhoneBotStore.newId(), botId = bot.id, createdAt = now)
            val messageAt = maxOf(now, (base.messages.lastOrNull()?.at ?: 0L) + 1L)
            val next = base.copy(
                title = base.title.ifBlank { PhoneBotLogic2.titleFrom(clean) },
                updatedAt = messageAt, messages = base.messages + BotMessage("user", clean, messageAt, mark),
            )
            if (!PhoneBotStore.putConversation(next, seen = true)) {
                _errors.update { it + (next.id to TurnError("İleti telefona kaydedilemedi; gönderilmedi.", now)) }
                return next.id
            }
            if (jobs.containsKey(next.id)) {
                pendingQueue.getOrPut(next.id) { ArrayDeque() }.addLast(QueuedTurn(bot, messageAt))
            } else startLocked(bot, next, messageAt)
            return next.id
        }
    }

    /** Son kullanıcı iletisine yeniden yanıt ister; önceki yanıt varsa yenisi onun yerine geçer. */
    fun retry(bot: PhoneBot, conversationId: String) {
        val c = PhoneBotStore.conversation(conversationId) ?: return
        val trimmed = c.copy(messages = c.messages.dropLastWhile { it.role != "user" })
        if (trimmed.messages.isEmpty()) return
        start(bot, trimmed)
    }

    fun stop(conversationId: String) {
        synchronized(jobs) {
            pendingQueue.remove(conversationId)
            jobs[conversationId]
        }?.cancel()
    }

    /** Arayüzden tek dokunuşla hazır ekip Ortak Havuzu oluşturur ve arka planda başlatır. */
    fun createAndRunPresetPool(presetId: String, goal: String, customTitle: String = ""): BotPool {
        val cleanGoal = goal.trim().take(4_000)
        val master = PhoneBotStore.bot(BuiltinBots.MASTER_ID) ?: BuiltinBots.all.first { it.isMaster }
        val slots = MasterBotActions.buildSlotsFromPreset(master, presetId)
        val now = System.currentTimeMillis()
        val presetName = BotDirectoryCatalog.CREW_PRESETS.firstOrNull { it.id == presetId }?.name
            ?.replace(Regex("^[^A-Za-zÇĞİÖŞÜçğıöşü0-9]+"), "")?.trim().orEmpty()
        val title = customTitle.trim().ifBlank {
            val shortGoal = PhoneBotLogic2.titleFrom(cleanGoal)
            if (presetName.isNotBlank()) "$shortGoal" else shortGoal
        }
        val pool = BotPoolStore.savePool(
            BotPool(
                id = "pool-${PhoneBotStore.newId().take(12)}",
                title = title,
                goal = cleanGoal,
                leaderBotId = master.id,
                slots = slots,
                status = BotPool.STATUS_IDLE,
                createdAt = now,
                updatedAt = now,
            ),
        )
        runPoolFromUi(pool.id)
        return pool
    }

    /** Arayüzden mevcut bir Ortak Havuzu çalıştırır veya revize eder. */
    fun runPoolFromUi(poolId: String, reviseInstruction: String = "", onlySlotKey: String? = null) {
        synchronized(poolJobs) {
            if (poolJobs.containsKey(poolId)) return
            val job = scope.launch {
                _poolLiveStatus.update { it + (poolId to "Ortak havuz hazırlanıyor…") }
                try {
                    val master = PhoneBotStore.bot(BuiltinBots.MASTER_ID) ?: BuiltinBots.all.first { it.isMaster }
                    BotPoolRunner.runPool(
                        poolId = poolId,
                        resolveBot = { slot -> PhoneBotStore.bot(slot.botId) ?: MasterBotActions.findInstalledBot(slot.botName) },
                        runSpecialist = { target, slot, prompt, stCb ->
                            runSpecialistSlotTurn(target, slot, prompt, stCb)
                        },
                        masterTakeover = { slot, prompt, stCb ->
                            runMasterTakeoverTurn(master, slot, prompt, stCb)
                        },
                        synthesize = { completedPool ->
                            runMasterPoolSynthesis(master, completedPool) { st ->
                                _poolLiveStatus.update { it + (poolId to st) }
                            }
                        },
                        reviseInstruction = reviseInstruction,
                        onlySlotKey = onlySlotKey,
                        onProgress = { progress ->
                            _poolLiveStatus.update { it + (poolId to progress) }
                        },
                    )
                    if (OpenBotProviders.isLocal(master.openProvider)) recordLocalSuccess()
                } catch (ce: CancellationException) {
                    throw ce
                } catch (e: Exception) {
                    val msg = describe(e)
                    BotPoolStore.appendEvent(poolId, "CEO", "error", msg)
                    BotPoolStore.setStatus(poolId, BotPool.STATUS_FAILED)
                } finally {
                    synchronized(poolJobs) { poolJobs.remove(poolId) }
                    _poolLiveStatus.update { it - poolId }
                    syncBackgroundKeepAlive()
                }
            }
            poolJobs[poolId] = job
            syncBackgroundKeepAlive(summary = "Ortak Havuz arka planda çalışıyor…")
        }
    }

    fun stopPool(poolId: String) {
        synchronized(poolJobs) { poolJobs[poolId] }?.cancel()
    }

    private suspend fun runSpecialistSlotTurn(
        target: PhoneBot,
        slot: PoolSlot,
        prompt: String,
        onStatus: (String) -> Unit,
    ): BotPoolRunner.SlotTurnResult {
        // Yaratıcı/metin ağırlıklı havuz uzmanları (ör. Sinema & Video) 18 araç şeması ve uzun
        // <think> bloklarıyla tıkanmasın: doğrudan araçsız ve `thinking=false` ile hızlı, eksiksiz yazar.
        val isCreativeSlot = "cinema-crew" in target.skills ||
            slot.key in setOf("hikaye", "senaryo", "cekim_teknikleri", "sahne_gorsel", "kurgu_ses")
        val focusedBot = if (isCreativeSlot) {
            target.copy(
                netAccess = false,
                browserUse = false,
                deepDive = false,
                computerUse = false,
                phoneUse = false,
                isMaster = false,
            )
        } else {
            target.copy(deepDive = false, browserUse = false, computerUse = false, phoneUse = false, isMaster = false)
        }
        val subEp = resolveEndpoint(focusedBot)
        val subConvo = BotConversation(
            id = "poolslot-${slot.key}-${PhoneBotStore.newId().take(8)}",
            botId = focusedBot.id,
            messages = listOf(BotMessage("user", prompt, System.currentTimeMillis())),
        )
        val subOut = OpenBotRuntime.run(
            context = appContext,
            bot = focusedBot,
            conversation = subConvo,
            initialModel = subEp.model,
            streamCall = { reqJson, _ -> streamRaw(subEp.base, reqJson, subEp.bearerToken, onTextDelta = {}, sparkFallback = OpenBotProviders.isLocal(focusedBot.openProvider)) },
            onStatus = onStatus,
            onStepsChanged = {},
            onVisibleText = {},
            runMobileTask = null,
            delegateBot = null,
            runPoolTurn = null,
            allowDelegation = false,
            enableThinking = !isCreativeSlot,
        )
        return BotPoolRunner.SlotTurnResult(
            content = subOut.answer.trim(),
            model = subOut.model.ifBlank { subEp.model },
            tokensPerSec = subOut.tokensPerSec,
            outputTokens = subOut.outputTokens,
        )
    }

    /** Uzman bot başarısız olursa Başmimar o slotu araçsız & thinking=false ile bizzat devralıp tamamlar. */
    private suspend fun runMasterTakeoverTurn(
        master: PhoneBot,
        slot: PoolSlot,
        prompt: String,
        onStatus: (String) -> Unit,
    ): BotPoolRunner.SlotTurnResult {
        val directMaster = master.copy(
            deepDive = false,
            netAccess = false,
            browserUse = false,
            computerUse = false,
            phoneUse = false,
            isMaster = false,
        )
        val ep = resolveEndpoint(directMaster)
        val convo = BotConversation(
            id = "poolheal-${slot.key}-${PhoneBotStore.newId().take(8)}",
            botId = directMaster.id,
            messages = listOf(BotMessage("user", prompt, System.currentTimeMillis())),
        )
        val out = OpenBotRuntime.run(
            context = appContext,
            bot = directMaster,
            conversation = convo,
            initialModel = ep.model,
            streamCall = { reqJson, _ -> streamRaw(ep.base, reqJson, ep.bearerToken, onTextDelta = {}, sparkFallback = OpenBotProviders.isLocal(directMaster.openProvider)) },
            onStatus = onStatus,
            onStepsChanged = {},
            onVisibleText = {},
            allowDelegation = false,
            enableThinking = false,
        )
        return BotPoolRunner.SlotTurnResult(
            content = out.answer.trim(),
            model = out.model.ifBlank { ep.model },
            tokensPerSec = out.tokensPerSec,
            outputTokens = out.outputTokens,
        )
    }

    private suspend fun runMasterPoolSynthesis(
        master: PhoneBot,
        pool: BotPool,
        onStatus: (String) -> Unit,
    ): String {
        onStatus("👑 CEO ortak havuzu birleştiriyor…")
        val ep = resolveEndpoint(master)
        val synthPrompt = buildString {
            append(pool.formatBlackboard(maxCharsPerSlot = 2_600))
            append("\n\n[CEO SENTEZ GÖREVİ]\n")
            append("Yukarıdaki uzman ekibin tüm çıktılarını süreklilik, karakter/isim/sayı tutarlılığı ve uygulanabilirlik açısından denetle.\n")
            append("1. Varsa çelişki veya eksik halkayı kapat.\n")
            append("2. Kullanıcının hemen uygulayabileceği net, bütünleşik CEO / Yönetmen Final Paketini (Özet + Sıralı Uygulama Akışı + Kalite Kontrolü) Türkçe Markdown olarak yaz.")
        }
        val convo = BotConversation(
            id = "poolsynth-${pool.id}",
            botId = master.id,
            messages = listOf(BotMessage("user", synthPrompt, System.currentTimeMillis())),
        )
        val out = OpenBotRuntime.run(
            context = appContext,
            bot = master.copy(deepDive = false, netAccess = false, browserUse = false, computerUse = false, phoneUse = false, isMaster = false),
            conversation = convo,
            initialModel = ep.model,
            streamCall = { reqJson, _ -> streamRaw(ep.base, reqJson, ep.bearerToken, onTextDelta = {}, sparkFallback = OpenBotProviders.isLocal(master.openProvider)) },
            onStatus = onStatus,
            onStepsChanged = {},
            onVisibleText = {},
            allowDelegation = false,
            enableThinking = false,
        )
        return out.answer.trim()
    }

    private fun start(bot: PhoneBot, conversation: BotConversation, targetUserAt: Long? = null) {
        val cid = conversation.id
        synchronized(jobs) {
            if (jobs.containsKey(cid)) return
            startLocked(bot, conversation, targetUserAt)
        }
    }

    /** Caller holds jobs. Reserve the next job before releasing the lock, so a concurrent send cannot overtake it. */
    private fun startLocked(bot: PhoneBot, conversation: BotConversation, targetUserAt: Long?) {
        val cid = conversation.id
        val bounded = targetUserAt?.let { at -> BotTurnHistory.through(conversation, at) } ?: conversation
        _errors.update { it - cid }
        _live.update { it + (cid to LiveTurn(cid, bot.id, System.currentTimeMillis())) }
        val job = scope.launch(start = kotlinx.coroutines.CoroutineStart.LAZY) { run(bot, bounded) }
        jobs[cid] = job
        syncBackgroundKeepAlive(summary = "${bot.name} arka planda yanıtlıyor…")
        job.invokeOnCompletion {
            synchronized(jobs) {
                if (jobs[cid] !== job) return@synchronized
                val q = pendingQueue[cid]
                val next = q?.removeFirstOrNull()
                if (q != null && q.isEmpty()) pendingQueue.remove(cid)
                if (next == null) {
                    jobs.remove(cid)
                    _live.update { m -> m - cid }
                } else {
                    val latest = PhoneBotStore.conversation(cid)
                    if (latest != null) startLocked(next.bot, latest, next.userAt)
                    else { jobs.remove(cid); _live.update { m -> m - cid } }
                }
            }
            syncBackgroundKeepAlive()
        }
        job.start()
    }

    /**
     * Bot veya Ortak Havuz çalışırken Android 14/15/16'nın süreci ve açık soketleri
     * arka planda dondurmasını önlemek için `AwaitReplyService` ön plan korumasını tutar.
     */
    private fun syncBackgroundKeepAlive(summary: String = "") {
        val ctx = appContext ?: return
        val hasChatJobs = synchronized(jobs) { jobs.isNotEmpty() }
        val hasPoolJobs = synchronized(poolJobs) { poolJobs.isNotEmpty() }
        val active = hasChatJobs || hasPoolJobs
        val text = when {
            summary.isNotBlank() -> summary
            hasPoolJobs -> "Ortak Havuz arka planda çalışıyor…"
            hasChatJobs -> "Bot arka planda yanıtlıyor…"
            else -> ""
        }
        runCatching { AwaitReplyService.setHolder(ctx, AwaitReplyService.HOLDER_LOCAL_BOT, active, text) }
    }

    /** Telefonu kullanan bot: uygulama bağlamı [com.hermes.mobile.data.AccessibilityPhone] için gerekir. */
    @Volatile private var phone: PhoneDevice? = null
    @Volatile private var appContext: Context? = null
    fun attachPhone(device: PhoneDevice) { if (phone == null) phone = device }
    fun attachContext(context: Context) { appContext = context.applicationContext }

    private fun isCloud(model: String) = BotPlaces.of(null, model) == BotPlace.Cloud
    private fun firstLocal(served: List<String>): String? = com.hermes.mobile.data.bots.rules.RuleModels.pick(served, "", ::isCloud)

    /** Kuralların araçsız tek soruluk isteği: yalnız yerel uç, yalnız bulut adı taşımayan model. */
    internal suspend fun askLocal(wanted: String, body: (String) -> kotlinx.serialization.json.JsonObject): String {
        val node = probe(force = false)
        if (node !is LocalNode.Up) throw IOException((node as? LocalNode.Down)?.reason ?: "Yerel model hazır değil.")
        val model = com.hermes.mobile.data.bots.rules.RuleModels.pick(node.models, wanted, ::isCloud)
            ?: throw IOException(if (wanted.isBlank()) "Yerel model hazır değil." else "Botun seçili modeli şu an çalışmıyor.")
        return post(node.base, body(model).toString(), client = ruleHttp)
    }

    private data class ResolvedEndpoint(
        val base: String,
        val model: String,
        val bearerToken: String? = null,
        val extraHeaders: Map<String, String> = emptyMap(),
    )

    private suspend fun resolveEndpoint(bot: PhoneBot): ResolvedEndpoint {
        val spec = OpenBotProviders.spec(bot.openProvider)
        if (spec.id == OpenBotProviders.SPARK) {
            val (base, model) = pickModel(bot)
            return ResolvedEndpoint(base = base, model = model, bearerToken = null)
        }
        val base = when (spec.id) {
            OpenBotProviders.HERMES_HUB -> resolveHermesApiBase()
            OpenBotProviders.CUSTOM -> OpenBotProviders.normalizeBaseUrl(OpenBotProviders.loadCustomBaseUrl(appContext))
            else -> spec.defaultBaseUrl
        }
        if (base.isBlank()) throw IOException("${spec.title} adresi ayarlı değil. Sunucu bağlantısını veya Bot düzenle → Sağlayıcı alanını kontrol et.")
        val token = OpenBotProviders.loadApiKey(appContext, spec.id).takeIf { it.isNotBlank() }
        if (spec.needsKey && token == null) {
            throw IOException("${spec.title} API anahtarı ayarlı değil. Bot düzenle → Sağlayıcı alanından ekle.")
        }
        val rawModel = bot.localModel.ifBlank { spec.defaultModel }.ifBlank {
            throw IOException("${spec.title} için model adı boş.")
        }
        val model = if (spec.id == OpenBotProviders.GEMINI) rawModel.removePrefix("models/") else rawModel
        val headers = if (spec.id == OpenBotProviders.HERMES_HUB) {
            mapOf(
                "X-Hermes-Session-Key" to "mobile-bot:${bot.id}",
                "X-Hermes-Peer-Principal" to "mobile-bot:${bot.id}",
            )
        } else emptyMap()
        return ResolvedEndpoint(base = base, model = model, bearerToken = token, extraHeaders = headers)
    }

    private fun resolveHermesApiBase(): String {
        val ctx = appContext ?: return ""
        val profile = runCatching { ServerProfileStore(ctx).active() }.getOrNull() ?: return ""
        val hosts = buildList {
            profile.activeUrl?.let(::add)
            addAll(profile.candidates)
        }
        // Ev ağındaki Mac Mini Hermes API sunucusu (:8646 /v1) — tüm Hermes modellerini (Gemini 4 Neon, Agnes, Claude, Grok, GPT) sunar.
        for (h in hosts) {
            val host = runCatching { java.net.URI(h.trim()).host }.getOrNull() ?: continue
            if (isPrivateHost(host)) return "http://$host:8646/v1"
        }
        val remote = FeedRepository.resolveBaseUrl(profile)?.trimEnd('/').orEmpty()
        return if (remote.isNotBlank()) "$remote/hermes-v1" else ""
    }

    private suspend fun pickModel(bot: PhoneBot): Pair<String, String> {
        val node = probe(force = false)
        if (node !is LocalNode.Up) throw IOException((node as? LocalNode.Down)?.reason ?: "Yerel model hazır değil.")
        // Seçili model artık sunulmuyorsa sessizce başkasına geçilmez.
        val model = bot.localModel.ifBlank { firstLocal(node.models) ?: throw IOException("Yerel uçta yalnız bulut modeli görünüyor, kullanmadım.") }
        if (model !in node.models) throw IOException("Seçtiğin model (${BotPlaces.shortModel(model)}) şu an çalışmıyor. Botun ayarından \"O an çalışan model\"i seçebilirsin.")
        return node.base to model
    }

    private suspend fun runOnPhone(bot: PhoneBot, conversation: BotConversation, device: PhoneDevice) {
        val cid = conversation.id
        val runId = PhoneBotStore.newId()
        val task = conversation.messages.last { it.role == "user" }.text
        val began = System.currentTimeMillis()
        val done = ArrayList<RunStep>()
        var model = ""
        fun close(text: String, stopped: Boolean) {
            val at = System.currentTimeMillis()
            if (done.isNotEmpty()) PhoneBotStore.saveRun(RunLog(runId, bot.id, cid, task, began, at, text, done.toList()))
            appendAssistant(conversation, text, at, model, stopped, if (done.isEmpty()) "" else runId, done.size)
            PhoneUseLive.finish(runId, text)
            if (done.isEmpty()) PhoneUseLive.dismiss(runId)
            DiagLog.i("bots", "telefon işi bitti: ${done.size} adım, ${(at - began) / 1000} sn")
        }
        if (!PhoneUseLive.begin(PhoneRun(runId, bot, cid, task))) throw IOException("Başka bir bot şu an telefonu kullanıyor. Önce onu durdur ya da bitmesini bekle.")
        try {
            val (base, m) = pickModel(bot)
            model = m
            // Kuralın yazdığı ya da ekrandan alınan metin başkasının sözüdür: o sohbetten yalnız kullanıcının kendi yazdığı bağlam olur.
            val mark = com.hermes.mobile.data.bots.rules.RuleRuntime.RULE_MARK
            val earlier = conversation.messages.dropLast(1).let { m -> if (m.any { it.model == mark }) m.filter { it.role == "user" && it.model != mark } else m }
            val context = PhoneBotLogic2.historyWindow(earlier.takeLast(6), 4000)
                .joinToString("\n") { (if (it.role == "user") "Kullanıcı: " else "Sen: ") + it.text.take(800) }
            val out = PhoneUseRunner(
                device = device, think = { system, turn -> complete(base, m, system, turn) }, ask = { k, w -> PhoneUseLive.ask(k, w) },
                allowed = { PhoneBotStore.bot(bot.id)?.mayUsePhone == true },
                onStep = { done += it; PhoneUseLive.step(it) }, onNow = { PhoneUseLive.now(it) },
            ).run(bot, task, context)
            recordLocalSuccess()
            close(out.text, stopped = false)
        } catch (e: CancellationException) {
            close(if (PhoneBotStore.bot(bot.id)?.mayUsePhone == true) "Durdurdun. Buraya kadar yaptıklarım kayıtta." else "Telefon yetkisi kapatıldı, durdum.", stopped = true)
            throw e
        } catch (e: Exception) {
            if (done.isNotEmpty()) close("Yarıda kaldı: ${describe(e)}", stopped = true) else { PhoneUseLive.finish(runId, ""); PhoneUseLive.dismiss(runId) }
            throw e
        }
    }

    /** Tek parça yanıt: telefon adımları için. Düşünme metni istenmez, adım başına süre kısalır. */
    private suspend fun complete(base: String, model: String, system: String, user: String): String {
        val body = buildJsonObject {
            put("model", model); put("stream", false); put("max_tokens", 1500); put("temperature", 0.2)
            put("chat_template_kwargs", buildJsonObject { put("thinking", PHONE_THINKING); put("enable_thinking", PHONE_THINKING) })
            putJsonArray("messages") {
                addJsonObject { put("role", "system"); put("content", system) }
                addJsonObject { put("role", "user"); put("content", user) }
            }
        }.toString()
        return post(base, body)
    }

    private suspend fun post(base: String, body: String, client: OkHttpClient = stepHttp): String = coroutineScope {
        // Bu istek telefonda hiçbir şey yapmaz, yalnız sıradaki adımı sorar; yanıt gelmezse yeniden sormak güvenlidir.
        var tries = 0
        while (true) {
            val call = client.newCall(Request.Builder().url("$base/chat/completions").post(body.toRequestBody(json)).build())
            val guard = launch { try { awaitCancellation() } finally { call.cancel() } }
            try {
                return@coroutineScope call.execute().use { r ->
                    if (!r.isSuccessful) throw IOException(httpMessage(r.code))
                    BotSse.parse("data: " + r.body?.string().orEmpty().replace("\n", " "))?.content.orEmpty()
                }
            } catch (e: IOException) {
                coroutineContext.ensureActive()
                if (++tries >= 3 || !isTransientSocketError(e)) throw e
                DiagLog.w("bots", "istek koptu, yeniden soruluyor ($tries): ${e.javaClass.simpleName}")
                client.connectionPool.evictAll()
                delay(1_000L)
            } finally { guard.cancel() }
        }
        @Suppress("UNREACHABLE_CODE") ""
    }

    private const val PHONE_THINKING = false
    private const val STEP_SECONDS = 30L

    private suspend fun runMobileSubtask(bot: PhoneBot, conversation: BotConversation, device: PhoneDevice, subTask: String): String {
        val cid = conversation.id
        val runId = PhoneBotStore.newId()
        val done = ArrayList<RunStep>()
        if (!PhoneUseLive.begin(PhoneRun(runId, bot, cid, subTask))) {
            return "Başka bir bot şu an telefonu kullanıyor; önce bitmesini bekle."
        }
        return try {
            val (base, m) = pickModel(bot)
            val out = PhoneUseRunner(
                device = device,
                think = { system, turn -> complete(base, m, system, turn) },
                ask = { k, w -> PhoneUseLive.ask(k, w) },
                allowed = { PhoneBotStore.bot(bot.id)?.mayUsePhone == true },
                onStep = { done += it; PhoneUseLive.step(it) },
                onNow = { PhoneUseLive.now(it) },
            ).run(bot, subTask, "")
            PhoneUseLive.finish(runId, out.text)
            if (done.isEmpty()) PhoneUseLive.dismiss(runId)
            out.text + if (done.isNotEmpty()) "\n(${done.size} mobil adım tamamlandı)" else ""
        } catch (e: CancellationException) {
            PhoneUseLive.finish(runId, "Durduruldu")
            PhoneUseLive.dismiss(runId)
            throw e
        } catch (e: Exception) {
            PhoneUseLive.finish(runId, "")
            PhoneUseLive.dismiss(runId)
            "Mobil görev yarıda kaldı: ${describe(e)}"
        }
    }

    private suspend fun run(bot: PhoneBot, conversation: BotConversation) {
        val cid = conversation.id
        val device = phone
        // Yalnız telefon kullanımı açık, diğer Open Bot araçları kapalıysa doğrudan telefon döngüsünü çalıştır.
        if (bot.mayUsePhone && !bot.mayUseNet && !bot.mayUseBrowser && !bot.mayUseComputer && device != null) {
            try { runOnPhone(bot, conversation, device) } catch (e: CancellationException) { throw e } catch (e: Exception) {
                _errors.update { it + (cid to TurnError(describe(e), System.currentTimeMillis())) }
            }
            return
        }
        val raw = StringBuilder()
        var model = ""
        val startedAt = System.currentTimeMillis()
        var firstTokenAt = 0L
        var measuredTps = 0.0
        var measuredTokens = 0
        fun finish(
            stopped: Boolean,
            steps: List<RunStep> = emptyList(),
            explicitAnswer: String? = null,
            tps: Double = measuredTps,
            outToks: Int = measuredTokens,
        ) {
            val answer = (explicitAnswer ?: BotSse.visible(raw.toString())).trim()
            if (answer.isEmpty()) return
            val at = System.currentTimeMillis()
            val finalToks = if (outToks > 0) outToks else BotTelemetry.estimateTokens(answer)
            val finalTps = if (tps > 0.0) tps else BotTelemetry.computeTps(finalToks, at - (if (firstTokenAt > 0L) firstTokenAt else startedAt))
            val runId = if (steps.isNotEmpty()) {
                val rid = PhoneBotStore.newId()
                val task = conversation.messages.lastOrNull { it.role == "user" }?.text.orEmpty()
                PhoneBotStore.saveRun(RunLog(rid, bot.id, cid, task, startedAt, at, answer, steps))
                rid
            } else ""
            appendAssistant(conversation, answer, at, model, stopped, runId, steps.size, finalTps, finalToks)
        }
        try {
            val ep = resolveEndpoint(bot)
            val base = ep.base
            model = ep.model
            _live.update { m -> m[cid]?.let { m + (cid to it.copy(model = model)) } ?: m }
            if (bot.hasOpenTools) {
                val mobileRunner: (suspend (String) -> String)? = if (bot.mayUsePhone && device != null) {
                    { task -> runMobileSubtask(bot, conversation, device, task) }
                } else null
                val delegator: suspend (String, String) -> String = { targetName, subTask ->
                    val target = PhoneBotStore.bots.value.firstOrNull { b ->
                        !b.archived && !b.usesHermes && b.id != bot.id &&
                            (b.name.equals(targetName.trim(), ignoreCase = true) || b.id.equals(targetName.trim(), ignoreCase = true))
                    } ?: PhoneBotStore.bots.value.firstOrNull { b ->
                        !b.archived && !b.usesHermes && b.id != bot.id &&
                            b.name.contains(targetName.trim(), ignoreCase = true)
                    }
                    if (target == null) {
                        val avail = PhoneBotStore.bots.value.filter { !it.archived && !it.usesHermes && it.id != bot.id }.joinToString(", ") { it.name }
                        "\"$targetName\" adlı yerel Open Bot bulunamadı. Mevcut botlar: $avail"
                    } else {
                        val subEp = resolveEndpoint(target)
                        val subConvo = BotConversation(
                            id = "sub-${PhoneBotStore.newId()}",
                            botId = target.id,
                            messages = listOf(BotMessage("user", subTask, System.currentTimeMillis())),
                        )
                        val subOut = OpenBotRuntime.run(
                            context = appContext,
                            bot = target,
                            conversation = subConvo,
                            initialModel = subEp.model,
                            streamCall = { reqJson, _ -> streamRaw(subEp.base, reqJson, subEp.bearerToken, onTextDelta = {}, sparkFallback = OpenBotProviders.isLocal(target.openProvider)) },
                            onStatus = { st -> _live.update { m -> m[cid]?.let { m + (cid to it.copy(status = "🤝 ${target.name}: $st")) } ?: m } },
                            onStepsChanged = {},
                            onVisibleText = {},
                            runMobileTask = null,
                            delegateBot = null,
                            allowDelegation = false,
                        )
                        subOut.answer.ifBlank { "${target.name} boş yanıt verdi." }
                    }
                }
                val poolRunner: (suspend (MasterBotActions.PoolTurnRequest) -> BotPoolRunner.SlotTurnResult)? =
                    if (bot.mayOrchestrate) {
                        { req ->
                            runSpecialistSlotTurn(req.bot, req.slot, req.prompt, req.onStatus)
                        }
                    } else null
                val outcome = OpenBotRuntime.run(
                    context = appContext,
                    bot = bot,
                    conversation = conversation,
                    initialModel = model,
                    streamCall = { reqJson, onTextDelta ->
                        streamRaw(
                            base = base,
                            requestJson = reqJson,
                            bearerToken = ep.bearerToken,
                            extraHeaders = ep.extraHeaders,
                            onTextDelta = onTextDelta,
                            sparkFallback = OpenBotProviders.isLocal(bot.openProvider),
                            onRetryStatus = { msg ->
                                _live.update { m -> m[cid]?.let { m + (cid to it.copy(status = msg)) } ?: m }
                            },
                        )
                    },
                    onStatus = { status ->
                        _live.update { m -> m[cid]?.let { m + (cid to it.copy(status = status)) } ?: m }
                    },
                    onStepsChanged = { labels ->
                        _live.update { m -> m[cid]?.let { m + (cid to it.copy(steps = labels)) } ?: m }
                    },
                    onVisibleText = { shown ->
                        if (firstTokenAt == 0L && shown.isNotBlank()) firstTokenAt = System.currentTimeMillis()
                        raw.setLength(0)
                        raw.append(shown)
                        val est = BotTelemetry.estimateTokens(shown)
                        val liveTps = if (firstTokenAt > 0L) BotTelemetry.computeTps(est, System.currentTimeMillis() - firstTokenAt) else 0.0
                        measuredTokens = est
                        measuredTps = liveTps
                        _live.update { m ->
                            m[cid]?.let { m + (cid to it.copy(text = shown, status = "", model = model, tokensPerSec = liveTps, outputTokens = est)) } ?: m
                        }
                    },
                    runMobileTask = mobileRunner,
                    delegateBot = delegator,
                    runPoolTurn = poolRunner,
                    allowDelegation = true,
                )
                if (outcome.model.isNotBlank()) model = outcome.model
                if (outcome.answer.isBlank()) throw IOException("Model boş yanıt verdi. Yeniden deneyebilirsin.")
                val finalToks = if (outcome.outputTokens > 0) outcome.outputTokens else BotTelemetry.estimateTokens(outcome.answer)
                val finalTps = if (outcome.tokensPerSec > 0.0) outcome.tokensPerSec else measuredTps
                if (OpenBotProviders.isLocal(bot.openProvider)) recordLocalSuccess()
                CeoBrainStore.recordBotOutcome(bot.id, ok = true, model = model, tokensPerSec = finalTps)
                finish(stopped = false, steps = outcome.steps, explicitAnswer = outcome.answer, tps = finalTps, outToks = finalToks)
                return
            }
            val lastUser = conversation.messages.lastOrNull { it.role == "user" }?.text.orEmpty()
            val enriched = if (bot.mayUseNet && lastUser.isNotBlank()) {
                BotLinkFetcher.enrichConversation(
                    context = appContext,
                    bot = bot,
                    messages = conversation.messages,
                    onStatus = { status ->
                        _live.update { m -> m[cid]?.let { m + (cid to it.copy(status = status)) } ?: m }
                    },
                )
            } else lastUser
            _live.update { m -> m[cid]?.let { m + (cid to it.copy(status = "")) } ?: m }
            var usageTokens = 0
            stream(
                base = base,
                model = model,
                bot = bot,
                conversation = conversation,
                enrichedLastUserText = enriched.takeIf { it != lastUser },
                bearerToken = ep.bearerToken,
                onReset = { raw.setLength(0); firstTokenAt = 0L },
                onRetryStatus = { msg -> _live.update { m -> m[cid]?.let { m + (cid to it.copy(status = msg)) } ?: m } },
            ) { piece ->
                if (piece.model.isNotBlank()) model = piece.model
                if (piece.completionTokens > 0) usageTokens = piece.completionTokens
                if (piece.content.isNotEmpty()) {
                    if (firstTokenAt == 0L) firstTokenAt = System.currentTimeMillis()
                    raw.append(piece.content)
                    val shown = BotSse.visible(raw.toString())
                    val est = maxOf(usageTokens, BotTelemetry.estimateTokens(shown))
                    val liveTps = BotTelemetry.computeTps(est, System.currentTimeMillis() - firstTokenAt)
                    measuredTokens = est
                    measuredTps = liveTps
                    _live.update { m ->
                        m[cid]?.let { m + (cid to it.copy(text = shown, status = "", model = model, tokensPerSec = liveTps, outputTokens = est)) } ?: m
                    }
                }
            }
            if (BotSse.visible(raw.toString()).isBlank()) {
                // Düşünme bloğu tüm bütçeyi yiyip görünür metin bırakmadıysa `thinking=false` ile 1 kez kurtar.
                raw.setLength(0)
                firstTokenAt = 0L
                stream(
                    base = base,
                    model = model,
                    bot = bot,
                    conversation = conversation,
                    enrichedLastUserText = enriched.takeIf { it != lastUser },
                    bearerToken = ep.bearerToken,
                    enableThinking = false,
                    onReset = { raw.setLength(0); firstTokenAt = 0L },
                    onRetryStatus = { msg -> _live.update { m -> m[cid]?.let { m + (cid to it.copy(status = msg)) } ?: m } },
                ) { piece ->
                    if (piece.model.isNotBlank()) model = piece.model
                    if (piece.completionTokens > 0) usageTokens = piece.completionTokens
                    if (piece.content.isNotEmpty()) {
                        if (firstTokenAt == 0L) firstTokenAt = System.currentTimeMillis()
                        raw.append(piece.content)
                        val shown = BotSse.visible(raw.toString())
                        val est = maxOf(usageTokens, BotTelemetry.estimateTokens(shown))
                        val liveTps = BotTelemetry.computeTps(est, System.currentTimeMillis() - firstTokenAt)
                        measuredTokens = est
                        measuredTps = liveTps
                        _live.update { m ->
                            m[cid]?.let { m + (cid to it.copy(text = shown, status = "", model = model, tokensPerSec = liveTps, outputTokens = est)) } ?: m
                        }
                    }
                }
            }
            val finalVis = BotSse.visible(raw.toString())
            if (finalVis.isBlank()) throw IOException("Model boş yanıt verdi. Yeniden deneyebilirsin.")
            val finalToks = maxOf(usageTokens, BotTelemetry.estimateTokens(finalVis))
            val finalTps = BotTelemetry.computeTps(finalToks, System.currentTimeMillis() - (if (firstTokenAt > 0L) firstTokenAt else startedAt))
            if (OpenBotProviders.isLocal(bot.openProvider)) recordLocalSuccess()
            CeoBrainStore.recordBotOutcome(bot.id, ok = true, model = model, tokensPerSec = finalTps)
            finish(stopped = false, tps = finalTps, outToks = finalToks)
        } catch (e: CancellationException) {
            finish(stopped = true)
            throw e
        } catch (e: Exception) {
            finish(stopped = true)
            if (OpenBotProviders.isLocal(bot.openProvider)) recordLocalFailure()
            CeoBrainStore.recordBotOutcome(bot.id, ok = false, errorNote = describe(e))
            DiagLog.w("bots", "yanıt alınamadı: ${e.javaClass.simpleName} (ardışık=$consecutiveFailures)")
            _errors.update { it + (cid to TurnError(describe(e), System.currentTimeMillis())) }
        }
    }

    private fun appendAssistant(
        turn: BotConversation,
        answer: String,
        at: Long,
        model: String,
        stopped: Boolean,
        runId: String,
        steps: Int,
        tokensPerSec: Double = 0.0,
        outputTokens: Int = 0,
    ) {
        synchronized(jobs) {
            val latest = PhoneBotStore.conversation(turn.id) ?: return
            val targetAt = turn.messages.lastOrNull { it.role == "user" }?.at ?: return
            val result = BotTurnHistory.withAnswer(
                latest,
                targetAt,
                BotMessage("assistant", answer, maxOf(at, targetAt + 1), model, stopped, runId, steps, tokensPerSec, outputTokens),
            ) ?: return
            PhoneBotStore.putConversation(result, seen = visibleConversation == turn.id)
        }
    }

    internal fun recordLocalSuccess() = synchronized(healthLock) {
        consecutiveFailures = 0
        lastRealReplyAtMs = System.currentTimeMillis()
    }

    internal fun recordLocalFailure(): Int = synchronized(healthLock) {
        consecutiveFailures++
        if (consecutiveFailures >= 3) {
            checkedAt = 0L
            _node.value = LocalNode.Down("Yerel model art arda 3 kez yanıt veremedi (uçtan uca sağlık uyarısı). Yeniden yoklayabilirsin.")
        }
        consecutiveFailures
    }

    internal fun describe(e: Throwable): String = when (e) {
        is java.net.SocketTimeoutException -> "Yerel model zamanında yanıt vermedi. Meşgul olabilir; biraz sonra yeniden dene."
        is java.net.UnknownHostException, is java.net.ConnectException, is java.net.NoRouteToHostException ->
            "Yerel modele ulaşılamadı. Spark kapalı ya da telefon ev ağının dışında olabilir."
        is java.net.SocketException, is java.io.EOFException ->
            "Arka planda veya ağ geçişinde bağlantı kesildi. Yeniden deneyebilirsin."
        is IOException -> {
            val m = e.message.orEmpty()
            if (isTransientSocketError(e)) "Arka planda veya ağ geçişinde bağlantı kesildi. Yeniden deneyebilirsin."
            else m.takeIf { it.isNotBlank() && it.length < 300 } ?: "Bağlantı koptu."
        }
        else -> "Yanıt okunamadı. Sunucu güncellenmiş olabilir; yeniden dene."
    }

    internal fun httpMessage(code: Int): String = when (code) {
        402 -> "Bu API hesabının kredisi/bakiyesi tükenmiş (402). Sağlayıcı panelinden bakiye ekle ya da başka model/sağlayıcı seç."
        429, 503 -> "Model şu an dolu veya kota sınırında ($code). Biraz sonra yeniden dene ya da başka sağlayıcı seç."
        401, 403 -> "API anahtarı geçersiz veya yetkisiz ($code). Bot düzenle → Model Sağlayıcısı bölümünden anahtarı kontrol et."
        404, 405 -> "Seçili model veya uç bu hesapta bulunamadı ($code). Bot düzenle ekranından güncel bir model seç."
        in 500..599 -> "Model sunucusu hata verdi ($code)."
        else -> "Model isteği reddetti ($code)."
    }

    internal fun chatRequest(
        url: String,
        requestJson: String,
        bearerToken: String?,
        eventStream: Boolean,
        extraHeaders: Map<String, String> = emptyMap(),
    ): Request =
        Request.Builder().url(url).apply {
            if (eventStream) header("Accept", "text/event-stream")
            if (!bearerToken.isNullOrBlank()) header("Authorization", "Bearer $bearerToken")
            extraHeaders.forEach { (k, v) -> if (k.isNotBlank() && v.isNotBlank()) header(k, v) }
        }.post(requestJson.toRequestBody(json)).build()

    internal fun requestBody(
        model: String,
        bot: PhoneBot,
        conversation: BotConversation,
        enrichedLastUserText: String? = null,
        enableThinking: Boolean = true,
    ): String = buildJsonObject {
        put("model", model)
        put("stream", true)
        put("max_tokens", 12_000)
        if (!enableThinking && OpenBotProviders.supportsChatTemplateKwargs(bot.openProvider)) {
            put("chat_template_kwargs", buildJsonObject {
                put("thinking", false)
                put("enable_thinking", false)
            })
        }
        putJsonArray("messages") {
            addJsonObject { put("role", "system"); put("content", PhoneBotLogic2.systemPrompt(bot)) }
            val window = PhoneBotLogic2.historyWindow(conversation.messages)
            val lastUserIdx = if (enrichedLastUserText != null) window.indexOfLast { it.role == "user" } else -1
            window.forEachIndexed { idx, m ->
                val content = if (idx == lastUserIdx && enrichedLastUserText != null) enrichedLastUserText else m.text
                addJsonObject { put("role", if (m.role == "user") "user" else "assistant"); put("content", content) }
            }
        }
    }.toString()

    internal fun isTransientSocketError(e: IOException): Boolean = when (e) {
        is java.net.SocketException,
        is java.io.EOFException,
        is java.io.InterruptedIOException,
        is java.net.UnknownHostException,
        is java.net.ConnectException,
        is java.net.NoRouteToHostException,
        -> true
        else -> {
            val msg = e.message.orEmpty().lowercase()
            "abort" in msg || "reset" in msg || "closed" in msg || "broken pipe" in msg || "timeout" in msg
        }
    }

    private suspend fun streamRaw(
        base: String,
        requestJson: String,
        bearerToken: String? = null,
        extraHeaders: Map<String, String> = emptyMap(),
        onTextDelta: (String) -> Unit,
        sparkFallback: Boolean = false,
        onRetryStatus: (String) -> Unit = {},
    ): OpenBotRuntime.StreamOutcome {
        var currentBase = base
        var attempt = 0
        while (true) {
            try {
                return streamRawOnce(currentBase, requestJson, bearerToken, extraHeaders, onTextDelta)
            } catch (e: IOException) {
                currentCoroutineContext().ensureActive()
                // Arka plan/ekran geçişinde `Software caused connection abort` akış ortasında da gelebilir:
                // bu tur henüz tamamlanmadığından tamponu sıfırlayıp temiz bağlantı ile 3 kez yeniden dene.
                if (attempt >= 3 || !isTransientSocketError(e)) throw e
                attempt++
                DiagLog.w("bots", "arka plan/ağ soketi koptu, tur yeniden bağlanıyor ($attempt/3): ${e.javaClass.simpleName}: ${e.message?.take(80)}")
                onTextDelta(OpenBotRuntime.RESET_STREAM_MARKER)
                onRetryStatus("Bağlantı yenileniyor ($attempt/3)…")
                chatHttp.connectionPool.evictAll()
                delay(1_500L * attempt)
                if (sparkFallback) {
                    val freshNode = runCatching { probe(force = true) }.getOrNull()
                    if (freshNode is LocalNode.Up) currentBase = freshNode.base
                }
            }
        }
    }

    private suspend fun streamRawOnce(
        base: String,
        requestJson: String,
        bearerToken: String? = null,
        extraHeaders: Map<String, String> = emptyMap(),
        onTextDelta: (String) -> Unit,
    ): OpenBotRuntime.StreamOutcome = coroutineScope {
        val ctx = coroutineContext
        val call = chatHttp.newCall(chatRequest("$base/chat/completions", requestJson, bearerToken, eventStream = true, extraHeaders = extraHeaders))
        val guard = launch { try { awaitCancellation() } finally { call.cancel() } }
        val contentBuf = StringBuilder()
        var modelSeen = ""
        var finishReason = ""
        var usageCompTokens = 0
        var firstChunkAt = 0L
        val reqStartAt = System.currentTimeMillis()
        val tcIds = LinkedHashMap<Int, String>()
        val tcNames = LinkedHashMap<Int, String>()
        val tcArgs = LinkedHashMap<Int, StringBuilder>()
        try {
            call.execute().use { r ->
                if (!r.isSuccessful) throw IOException(httpMessage(r.code))
                val src = r.body?.source() ?: throw IOException("Model boş yanıt verdi.")
                while (true) {
                    ctx.ensureActive()
                    val line = src.readUtf8Line() ?: break
                    val piece = BotSse.parse(line) ?: continue
                    if (piece.error.isNotBlank()) throw IOException(piece.error.take(200))
                    if (piece.model.isNotBlank()) modelSeen = piece.model
                    if (piece.finishReason.isNotBlank()) finishReason = piece.finishReason
                    if (piece.completionTokens > 0) usageCompTokens = piece.completionTokens
                    if (piece.content.isNotEmpty()) {
                        if (firstChunkAt == 0L) firstChunkAt = System.currentTimeMillis()
                        contentBuf.append(piece.content)
                        onTextDelta(piece.content)
                    }
                    piece.toolCalls.forEach { tc ->
                        if (firstChunkAt == 0L) firstChunkAt = System.currentTimeMillis()
                        if (tc.id.isNotBlank()) tcIds[tc.index] = tc.id
                        if (tc.name.isNotBlank()) tcNames[tc.index] = (tcNames[tc.index].orEmpty() + tc.name)
                        if (tc.arguments.isNotEmpty()) tcArgs.getOrPut(tc.index) { StringBuilder() }.append(tc.arguments)
                    }
                    if (piece.done) break
                }
            }
        } catch (e: IOException) {
            ctx.ensureActive()
            throw e
        } finally {
            guard.cancel()
        }
        val mergedCalls = tcNames.keys.sorted().mapNotNull { idx ->
            val name = tcNames[idx].orEmpty().trim()
            if (name.isBlank()) null
            else OpenBotRuntime.ToolCall(
                id = tcIds[idx].orEmpty().ifBlank { "call_$idx" },
                name = name,
                arguments = tcArgs[idx]?.toString().orEmpty().ifBlank { "{}" },
            )
        }
        val rawContent = contentBuf.toString()
        val estTokens = maxOf(usageCompTokens, BotTelemetry.estimateTokens(BotSse.visible(rawContent)))
        val tps = BotTelemetry.computeTps(estTokens, System.currentTimeMillis() - (if (firstChunkAt > 0L) firstChunkAt else reqStartAt))
        OpenBotRuntime.StreamOutcome(
            content = rawContent,
            toolCalls = mergedCalls,
            model = modelSeen,
            finishReason = finishReason,
            outputTokens = estTokens,
            tokensPerSec = tps,
        )
    }

    private suspend fun stream(
        base: String,
        model: String,
        bot: PhoneBot,
        conversation: BotConversation,
        enrichedLastUserText: String? = null,
        bearerToken: String? = null,
        enableThinking: Boolean = true,
        onReset: () -> Unit = {},
        onRetryStatus: (String) -> Unit = {},
        onPiece: (BotSse.Piece) -> Unit,
    ) {
        var currentBase = base
        var attempt = 0
        while (true) {
            try {
                streamOnce(currentBase, model, bot, conversation, enrichedLastUserText, bearerToken, enableThinking, onPiece)
                return
            } catch (e: IOException) {
                currentCoroutineContext().ensureActive()
                if (attempt >= 3 || !isTransientSocketError(e)) throw e
                attempt++
                DiagLog.w("bots", "sohbet soketi koptu, yeniden bağlanılıyor ($attempt/3): ${e.javaClass.simpleName}: ${e.message?.take(80)}")
                onReset()
                onRetryStatus("Bağlantı yenileniyor ($attempt/3)…")
                chatHttp.connectionPool.evictAll()
                delay(1_500L * attempt)
                if (OpenBotProviders.isLocal(bot.openProvider)) {
                    val freshNode = runCatching { probe(force = true) }.getOrNull()
                    if (freshNode is LocalNode.Up) currentBase = freshNode.base
                }
            }
        }
    }

    private suspend fun streamOnce(
        base: String,
        model: String,
        bot: PhoneBot,
        conversation: BotConversation,
        enrichedLastUserText: String? = null,
        bearerToken: String? = null,
        enableThinking: Boolean = true,
        onPiece: (BotSse.Piece) -> Unit,
    ) = coroutineScope {
        val ctx = coroutineContext
        val call = chatHttp.newCall(chatRequest("$base/chat/completions", requestBody(model, bot, conversation, enrichedLastUserText, enableThinking), bearerToken, eventStream = true))
        // İptalde soketi hemen kapat: "Dur" modeli boşuna çalıştırmasın.
        val guard = launch { try { awaitCancellation() } finally { call.cancel() } }
        try {
            call.execute().use { r ->
                if (!r.isSuccessful) throw IOException(httpMessage(r.code))
                val src = r.body?.source() ?: throw IOException("Model boş yanıt verdi.")
                while (true) {
                    ctx.ensureActive()
                    val line = src.readUtf8Line() ?: break
                    val piece = BotSse.parse(line) ?: continue
                    if (piece.error.isNotBlank()) throw IOException(piece.error.take(200))
                    if (piece.done) break
                    onPiece(piece)
                }
            }
        } catch (e: IOException) {
            ctx.ensureActive()
            throw e
        } finally {
            guard.cancel()
        }
    }
}
