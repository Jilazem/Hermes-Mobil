package com.hermes.mobile.data.bots

import android.content.Context
import com.hermes.mobile.data.BotRosterStore
import com.hermes.mobile.data.DiagLog
import com.hermes.mobile.data.PhoneCompanionStore
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File
import java.util.UUID

@Serializable
internal data class BotIndexFile(
    val version: Int = 1,
    val bots: List<PhoneBot> = emptyList(),
    val conversations: List<BotConversationMeta> = emptyList(),
    /** Hermes ajanlarına telefonda verilen görünüm: profil adı → "palet|kanat". */
    val agentLooks: Map<String, String> = emptyMap(),
    val importedCards: Boolean = false,
    val importedCompanionKeys: Set<String> = emptySet(),
)

/**
 * Telefon botlarının deposu: `files/phone-bots/`.
 *
 * - `dizin.json`: botlar ve sohbet özetleri. `sohbet/<id>.json`: iletiler.
 * - Yazım önce geçici dosyaya; bozuk dosya silinmez, `.bozuk-<an>` adıyla kenara alınır.
 * - Hiçbir yol veri silmez: "kaldır" botu arşive alır. Eski bot kartları ve eski
 *   "Bu telefonda" sohbetleri kopyalanır, kaynakları yerinde kalır.
 * - Klasör bulut yedeğine girmez (data_extraction_rules tüm dosyaları dışlıyor).
 */
object PhoneBotStore {
    private val json = Json { ignoreUnknownKeys = true; isLenient = true; encodeDefaults = true }

    private val _bots = MutableStateFlow<List<PhoneBot>>(emptyList())
    val bots: StateFlow<List<PhoneBot>> = _bots.asStateFlow()

    private val _conversations = MutableStateFlow<List<BotConversationMeta>>(emptyList())
    val conversations: StateFlow<List<BotConversationMeta>> = _conversations.asStateFlow()

    private val _agentLooks = MutableStateFlow<Map<String, String>>(emptyMap())
    val agentLooks: StateFlow<Map<String, String>> = _agentLooks.asStateFlow()

    private var state = BotIndexFile()
    @Volatile private var dir: File? = null

    private val indexFile get() = File(requireNotNull(dir), "dizin.json")
    private fun chatFile(id: String): File {
        require(id.matches(Regex("[A-Za-z0-9-]{1,64}"))) { "Geçersiz sohbet kimliği" }
        return File(File(requireNotNull(dir), "sohbet"), "$id.json")
    }

    @Synchronized
    fun init(context: Context) {
        if (dir != null) return
        val app = context.applicationContext ?: context
        dir = File(app.filesDir, "phone-bots").apply { File(this, "sohbet").mkdirs() }
        BotPoolStore.initDir(requireNotNull(dir))
        BotTaskStore.initDir(requireNotNull(dir))
        CeoBrainStore.initDir(requireNotNull(dir))
        BotSecondBrain.initDir(File(requireNotNull(dir), "beyin"))
        OpenBotProviders.ingestPrivateSeedIfPresent(app)
        val f = indexFile
        val loaded = if (!f.exists()) null else runCatching {
            json.decodeFromString(BotIndexFile.serializer(), f.readText())
        }.getOrElse {
            DiagLog.w("bots", "bot dizini okunamadı; dosya kenara alındı")
            runCatching { f.copyTo(File(f.parentFile, "dizin.json.bozuk-${System.currentTimeMillis()}"), overwrite = false) }
            null
        }
        val now = System.currentTimeMillis()
        val seeded = withBuiltins(loaded ?: BotIndexFile(), now)
        state = if (seeded.importedCards) seeded else importCards(app, seeded, now)
        if (state != loaded) save()
        publish()
        DiagLog.i("bots", "telefon botları: ${state.bots.size} bot, ${state.conversations.size} sohbet")
    }

    /** Hazır botlardan eksik olanı ekler; mevcut "Başmimar" kaydını kimliğini ve geçmişini koruyarak "CEO"ya yükseltir. */
    internal fun withBuiltins(s: BotIndexFile, now: Long): BotIndexFile {
        val ceoTemplate = BuiltinBots.all.firstOrNull { it.id == BuiltinBots.MASTER_ID }
        val migrated = if (ceoTemplate != null) {
            s.bots.map { b ->
                if (b.id == BuiltinBots.MASTER_ID && b.name.equals("Başmimar", ignoreCase = true)) {
                    b.copy(
                        name = ceoTemplate.name,
                        role = ceoTemplate.role,
                        persona = ceoTemplate.persona,
                        starters = ceoTemplate.starters,
                        isMaster = true,
                    )
                } else b
            }
        } else s.bots
        val have = migrated.mapTo(HashSet()) { it.id }
        val add = BuiltinBots.all.filter { it.id !in have }.map { it.copy(createdAt = now) }
        val nextBots = if (add.isEmpty()) migrated else migrated + add
        return if (nextBots == s.bots) s else s.copy(bots = nextBots)
    }

    /** Ayarlar'daki eski bot kartları: Hermes'li bot olarak kopyalanır, kart yerinde kalır. */
    private fun importCards(context: Context, s: BotIndexFile, now: Long): BotIndexFile {
        val cards = runCatching { BotRosterStore(context).yukle() }.getOrDefault(emptyList())
        val have = s.bots.mapTo(HashSet()) { it.source }
        val fresh = cards.filter { "kart:${it.id}" !in have }.map { c ->
            PhoneBot(
                id = UUID.randomUUID().toString(), name = c.name.trim().take(PhoneBotLogic2.MAX_NAME).ifBlank { "Bot" },
                role = c.personality.take(80), persona = c.personality.ifBlank { "Kullanıcının işine kısa ve doğru yanıt ver." },
                engine = BotEngineKind.HERMES, hermesProfile = c.profile, provider = c.provider, model = c.model,
                pinned = c.pinned, source = "kart:${c.id}", createdAt = now,
            )
        }
        if (fresh.isNotEmpty()) DiagLog.i("bots", "${fresh.size} eski bot kartı telefona kopyalandı")
        return s.copy(bots = s.bots + fresh, importedCards = true)
    }

    /** Eski "Bu telefonda" sohbetleri (Piko, Mırmır, Çıtır) — hesap anahtarı başına bir kez kopyalanır. */
    @Synchronized
    internal fun importCompanions(context: Context, accountScope: String) {
        if (dir == null) return
        val store by lazy { PhoneCompanionStore(context.applicationContext ?: context) }
        for (id in listOf("piko", "mirmir", "citir")) {
            val key = "$id-$accountScope"
            if (key in state.importedCompanionKeys) continue
            val old = runCatching { store.messages(key) }.getOrNull() ?: continue
            if (old.isNotEmpty()) {
                val now = System.currentTimeMillis()
                val conv = BotConversation(
                    id = UUID.randomUUID().toString(), botId = id,
                    title = PhoneBotLogic2.titleFrom(old.firstOrNull { it.role == "user" }?.text ?: "Eski sohbet"),
                    createdAt = now, updatedAt = now, messages = old.map { BotMessage(it.role, it.text) },
                )
                if (!writeChat(conv)) continue
                state = state.copy(conversations = state.conversations + PhoneBotLogic2.metaOf(conv, seenAt = now))
                DiagLog.i("bots", "$id: eski sohbet kopyalandı (${old.size} ileti)")
            }
            state = state.copy(importedCompanionKeys = state.importedCompanionKeys + key)
            save()
        }
        publish()
    }

    fun bot(id: String): PhoneBot? = _bots.value.firstOrNull { it.id == id }

    @Synchronized
    fun saveBot(bot: PhoneBot): PhoneBot {
        val clean = bot.copy(name = bot.name.trim(), persona = bot.persona.trim(), role = bot.role.trim())
        val exists = state.bots.any { it.id == clean.id }
        state = state.copy(bots = if (exists) state.bots.map { if (it.id == clean.id) clean else it } else state.bots + clean)
        save(); publish()
        // Yetki kapatıldıysa (ya da bot arşivlendiyse) çalışan telefon işi hemen biter.
        if (!clean.mayUsePhone) PhoneUseLive.run.value?.takeIf { it.result == null && it.bot.id == clean.id }?.let { LocalBotEngine.stop(it.conversationId) }
        return clean
    }

    fun newId(): String = UUID.randomUUID().toString()

    fun setPinned(id: String, on: Boolean) { bot(id)?.let { saveBot(it.copy(pinned = on)) } }

    /** Kaldırma = arşiv. Geçmiş durur, geri alınabilir. */
    fun setArchived(id: String, on: Boolean) { bot(id)?.let { saveBot(it.copy(archived = on, pinned = it.pinned && !on)) } }

    @Synchronized
    fun setAgentLook(profile: String, palette: String, wing: String) {
        state = state.copy(agentLooks = state.agentLooks + (profile to "$palette|$wing"))
        save(); publish()
    }

    @Synchronized
    fun conversation(id: String): BotConversation? {
        if (dir == null) return null
        val f = chatFile(id)
        if (!f.exists()) return null
        return runCatching { json.decodeFromString(BotConversation.serializer(), f.readText()) }
            .onFailure { DiagLog.w("bots", "sohbet okunamadı: ${it.javaClass.simpleName}") }.getOrNull()
    }

    fun latest(botId: String): BotConversationMeta? =
        _conversations.value.filter { it.botId == botId }.maxByOrNull { it.updatedAt }

    /** Sohbeti yazar, özetini günceller. [seen] false ise botun yeni yanıtı okunmamış görünür. */
    @Synchronized
    fun putConversation(c: BotConversation, seen: Boolean): Boolean {
        if (!writeChat(c)) return false
        val oldSeen = state.conversations.firstOrNull { it.id == c.id }?.seenAt ?: 0L
        val meta = PhoneBotLogic2.metaOf(c, if (seen) maxOf(c.updatedAt, oldSeen) else oldSeen)
        state = state.copy(conversations = state.conversations.filterNot { it.id == c.id } + meta)
        save(); publish()
        return true
    }

    private fun runFile(id: String): File {
        require(id.matches(Regex("[A-Za-z0-9-]{1,64}"))) { "Geçersiz kayıt kimliği" }
        return File(File(requireNotNull(dir), "calisma"), "$id.json")
    }

    /** Botun telefonda yaptıklarının kaydı: yalnız cihazda, silinmez. */
    @Synchronized
    fun saveRun(r: RunLog): Boolean = dir != null && writeAtomic(runFile(r.id), json.encodeToString(RunLog.serializer(), r))

    @Synchronized
    fun run(id: String): RunLog? = if (dir == null) null else runCatching { json.decodeFromString(RunLog.serializer(), runFile(id).readText()) }.getOrNull()

    @Synchronized
    fun markSeen(conversationId: String) {
        val m = state.conversations.firstOrNull { it.id == conversationId } ?: return
        if (!m.unread) return
        state = state.copy(conversations = state.conversations.map { if (it.id == conversationId) it.copy(seenAt = it.updatedAt) else it })
        save(); publish()
    }

    /** Araçlı botun Hermes'te açılan sohbeti: yalnız bağlantı kaydı tutulur. */
    @Synchronized
    fun linkHermesSession(botId: String, storedId: String, title: String) {
        if (storedId.isBlank() || state.conversations.any { it.hermesSession == storedId }) return
        val now = System.currentTimeMillis()
        state = state.copy(
            conversations = state.conversations + BotConversationMeta(
                id = newId(), botId = botId, title = PhoneBotLogic2.titleFrom(title), snippet = PhoneBotLogic2.snippet(title),
                count = 1, createdAt = now, updatedAt = now, seenAt = now, hermesSession = storedId,
            ),
        )
        save(); publish()
    }

    private fun publish() {
        _bots.value = state.bots
        _conversations.value = state.conversations
        _agentLooks.value = state.agentLooks
    }

    private fun save() {
        if (!writeAtomic(indexFile, json.encodeToString(BotIndexFile.serializer(), state))) DiagLog.w("bots", "bot dizini yazılamadı")
    }

    private fun writeChat(c: BotConversation): Boolean =
        dir != null && writeAtomic(chatFile(c.id), json.encodeToString(BotConversation.serializer(), c))

    private fun writeAtomic(f: File, text: String): Boolean = runCatching {
        f.parentFile?.mkdirs()
        val tmp = File(f.parentFile, "${f.name}.tmp")
        tmp.writeText(text)
        if (!tmp.renameTo(f)) { f.writeText(text); tmp.delete() }
        true
    }.getOrDefault(false)

    /** Yalnız test: tekil deponun durumunu sıfırlar, dosyalara dokunmaz. */
    @Synchronized
    internal fun resetForTest() {
        dir = null; state = BotIndexFile(); publish()
        BotPoolStore.resetForTest()
        BotTaskStore.resetForTest()
        CeoBrainStore.resetForTest()
        BotSecondBrain.resetForTest()
    }
}
