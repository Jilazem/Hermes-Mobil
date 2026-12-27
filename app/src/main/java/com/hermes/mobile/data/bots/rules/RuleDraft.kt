package com.hermes.mobile.data.bots.rules

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject

/**
 * Söylenen cümleyi kural kartına çevirir. Model yalnız öneri yazar: alıcı, saat, kişi ve sabit metin
 * kullanıcının kendi sözünde geçmiyorsa karta girmez, sorulur.
 */
object RuleDraft {
    sealed interface Result {
        /** Kart hazır. [questions] boş değilse kart açılamaz, önce sorulur. */
        data class Card(val rule: BotRule, val questions: List<String>) : Result
        data class Refused(val why: String) : Result
        data class Failed(val why: String) : Result
    }

    // ── Kural cümlesi mi? ──
    private val WHEN = Regex("\\b\\w+(ince|inca|unca|dikca|dikce|dukca|diginde|diginda|dugunda|dugunde|arsa|erse|irsa|irse|ursa|urse)\\b")
    private val EVERY = Regex("\\b(her (sabah|aksam|gun|gece|hafta|ogle|pazartesi|sali|carsamba|persembe|cuma|cumartesi|pazar)|hafta (ici|sonu)|sabahlari|aksamlari)\\b")
    private val EXPLICIT = Regex("\\b(kural|otomasyon) (kur|olustur|ekle|yap)")
    private val DO = Regex("\\b(bildir|haber ver|mail at|maille|maile|ilet|yonlendir|ozetle|cikar|topla|hazirla|oku|kaydet|not al|nota|yanitla|cevapla|cevap|yanit|soyle|de|ekle|calistir|ac|kapat|gonder|yolla|at)\\b")

    /** Söz Hermes'e gitmeden önce bakılır; emin değilse false: sıradan sohbet kurala dönüşmesin. */
    fun looksLikeRule(said: String): Boolean {
        val t = RuleText.fold(said)
        if (t.length !in 8..400 || said.trim().endsWith("?")) return false
        return EXPLICIT.containsMatchIn(t) || ((WHEN.containsMatchIn(t) || EVERY.containsMatchIn(t)) && DO.containsMatchIn(t))
    }

    // ── Kodun reddettikleri ──
    private val MONEY_DO = Regex("\\b(para|havale|eft|fast|tl|lira|odeme|fatura|bakiye|harclik)\\w*( \\w+){0,4} (gonder|yolla|yap|ode|at|aktar|yatir|transfer)|\\b(satin al|siparis ver|ode|havale yap|para (gonder|yolla|aktar))\\b")
    private val BANK_SRC = Regex("\\b(banka|bankadan|hesab|kredi kart|kart ekstre)")
    private val CODE = Regex("\\b(dogrulama|onay|guvenlik|sms) (kod|sifre)|\\b(sifre|parola|otp|tek kullanimlik)")
    private val BULK = Regex("\\b(herkese|butun (rehber|kisiler)|tum (rehber|kisiler)|rehberdeki(ler)?|rehberimdeki(ler)?|toplu mesaj|tum gruplara|butun gruplara)\\b")
    private val DELETE = Regex("\\b(sil|temizle|kaldir|engelle)(sin|iver)?\\b")
    private val LEGAL = Regex("\\b(imzala|e imza|onayla(sin)?|kabul et|basvur|dilekce gonder|uyap a (gonder|yukle)|evrak gonder)\\b")
    private val PERSONA = Regex("\\b(ben(mis|im gibi| yazmisim)|insan(mis| gibi)|belli etme|fark etmesin|anlamasin)\\b")

    fun refusal(said: String): String? {
        val t = RuleText.fold(said)
        return when {
            CODE.containsMatchIn(t) -> "Doğrulama kodu ve parolalar için kural kurulmaz; bunları hiçbir bot okumaz."
            MONEY_DO.containsMatchIn(t) -> "Para gönderme, ödeme ve satın alma kuralla yapılmaz. İstersen yalnız haber veren bir kural kurabilirim."
            BANK_SRC.containsMatchIn(t) -> "Banka mesajları botlara kapalı, bu yüzden bu kural çalışmaz."
            BULK.containsMatchIn(t) -> "Toplu mesaj gönderilmez. Kişileri tek tek seçebilirsin."
            PERSONA.containsMatchIn(t) -> "Bot senin yerine insanmış gibi yazmaz. Sabit metnini gönderebilir ya da yanıtı sana hazırlayabilir."
            LEGAL.containsMatchIn(t) -> "İmza, onay ve resmî gönderim senin adımın; kural bunu yapmaz."
            DELETE.containsMatchIn(t) -> "Silme her seferinde sana sorulur, kurala bağlanmaz."
            else -> null
        }
    }

    // ── Modele giden istek ──
    private val STR = buildJsonObject { put("type", "string") }
    private val LIST = buildJsonObject { put("type", "array"); put("items", STR) }
    private fun oneOf(v: List<String>) = buildJsonObject { put("type", "string"); put("enum", buildJsonArray { v.forEach { add(JsonPrimitive(it)) } }) }

    private const val NO = "desteklenmiyor"
    private val TRIGGERS = mapOf("sms" to TriggerKind.Sms, "sohbet_mesaji" to TriggerKind.Chat, "bildirim" to TriggerKind.Notification, "mail" to TriggerKind.Mail, "saat" to TriggerKind.Time, "sarj" to TriggerKind.Charge, "konum" to TriggerKind.Place, "elle" to TriggerKind.Manual)
    private val INPUTS = mapOf("gelen_metin" to RuleInput.Event, "bekleyen_mesajlar" to RuleInput.Waiting, "takvim" to RuleInput.Calendar, "uyap_gorevleri" to RuleInput.Uyap, "bot_notlari" to RuleInput.Notes, "x_akisi" to RuleInput.XFeed, "web_rss" to RuleInput.WebFeed)
    private val STEPS = mapOf("yok" to StepKind.None, "ozetle" to StepKind.Summary, "siniflandir" to StepKind.Sort, "bilgi_cikar" to StepKind.Extract, "yanit_yaz" to StepKind.Reply, "x_taslagi" to StepKind.PostDraft)
    private val ACTIONS = mapOf("bildir" to ActionKind.Notify, "sesli_oku" to ActionKind.Speak, "mail_gonder" to ActionKind.Mail, "yanit_taslagi" to ActionKind.ReplyDraft, "sormadan_yanitla" to ActionKind.FixedReply, "nota_ekle" to ActionKind.Note, "takvim_taslagi" to ActionKind.CalendarDraft, "makro_calistir" to ActionKind.Macro, "x_paylasim" to ActionKind.XPostDraft, "hermes_gorev" to ActionKind.HermesTask, "webhook" to ActionKind.Webhook)
    private val DAYS = listOf("pazartesi", "sali", "carsamba", "persembe", "cuma", "cumartesi", "pazar")

    val schema: JsonObject = buildJsonObject {
        put("type", "object")
        putJsonObject("properties") {
            put("ad", STR)
            put("tetik", oneOf(TRIGGERS.keys + NO))
            put("uygulama", STR); put("kimden", STR); put("gecen_sozcukler", LIST); put("saat", STR)
            put("gunler", buildJsonObject { put("type", "array"); put("items", oneOf(DAYS)) })
            put("yer", STR)
            put("okunacak", oneOf(INPUTS.keys.toList()))
            put("bot_adimi", oneOf(STEPS.keys.toList()))
            put("eylem", oneOf(ACTIONS.keys + NO))
            put("mail_adresi", STR); put("sabit_metin", STR)
        }
        putJsonArray("required") { listOf("ad", "tetik", "uygulama", "kimden", "gecen_sozcukler", "saat", "gunler", "yer", "okunacak", "bot_adimi", "eylem", "mail_adresi", "sabit_metin").forEach { add(JsonPrimitive(it)) } }
        put("additionalProperties", false)
    }
    private operator fun Set<String>.plus(x: String): List<String> = toList() + listOf(x)

    val system: String = """
Kullanıcının sözünü telefon otomasyon kuralına çevir. Yalnız JSON yaz.
- tetik: kuralı ne başlatıyor. sohbet_mesaji = WhatsApp, Telegram, Signal; sms = yalnız SMS; "yazınca/mesaj atınca" uygulama söylenmediyse sohbet_mesaji.
- Söz bir saat söylüyorsa ("akşam 7'de", "her sabah 8'de") tetik saat'tir ve okunacak alanı neyin okunacağını söyler.
- okunacak: gelen mesajla başlayan kuralda gelen_metin; saat, şarj, konum ve elle kurallarda bekleyen_mesajlar, takvim, uyap_gorevleri, bot_notlari, x_akisi (X/Twitter akışı ve hesapları) ya da web_rss (web/RSS/GitHub adresi).
- gecen_sozcukler: metinde aranacak sözcükler. Kişi, kurum ya da @X_hesabi söylendiyse kimden alanına yaz, sözcüğe değil.
- eylem: "haber ver, söyle, çıkar, özetle" = bildir. "cevap hazırla" = bot_adimi yanit_yaz + eylem yanit_taslagi. "otomatik ... de/yaz" = sormadan_yanitla ve sözün tırnak içi sabit_metin. "tweet/X paylaşımı hazırla" = bot_adimi x_taslagi + eylem x_paylasim. "Hermes'e incelet/görev ver" = hermes_gorev. "webhook/discord/n8n'e gönder" = webhook.
- "... makrosunu çalıştır" = makro_calistir.
- Söylenmeyen kişi, adres, saat ya da yeri uydurma, boş bırak. saat HH:MM biçiminde.
- Listelere uymayan isteği başka türe çevirme, "desteklenmiyor" yaz.
Örnek: "Kargo mesajlarını akşam 7'de tek bildirim yap" -> tetik saat, saat 19:00, okunacak bekleyen_mesajlar, gecen_sozcukler [kargo], bot_adimi ozetle, eylem bildir.
Örnek: "Her sabah 9'da X akışımı özetle" -> tetik saat, saat 09:00, okunacak x_akisi, bot_adimi ozetle, eylem bildir.
Örnek: "Telefon şarja takılınca notlarımı özetle" -> tetik sarj, okunacak bot_notlari, bot_adimi ozetle, eylem bildir.
""".trim()

    fun requestBody(model: String, said: String): JsonObject = buildJsonObject {
        put("model", model); put("stream", false); put("max_tokens", 600); put("temperature", 0)
        putJsonObject("chat_template_kwargs") { put("thinking", false); put("enable_thinking", false) }
        putJsonObject("response_format") {
            put("type", "json_schema")
            putJsonObject("json_schema") { put("name", "kural"); put("strict", true); put("schema", schema) }
        }
        putJsonArray("messages") {
            addJsonObject { put("role", "system"); put("content", system) }
            addJsonObject { put("role", "user"); put("content", said.take(600)) }
        }
    }

    // ── Yanıtı okuma ──
    private fun JsonObject.s(k: String) = (get(k) as? JsonPrimitive)?.contentOrNull.orEmpty().trim()
    private fun JsonObject.l(k: String) = (get(k) as? JsonArray).orEmpty().mapNotNull { (it as? JsonPrimitive)?.contentOrNull?.trim()?.takeIf(String::isNotBlank) }

    /** Kuralı anlatan ama mesajda aranmayacak sözcükler. */
    private val FILLER = setOf("gecen", "gelen", "iceren", "yazan", "icinde", "mesaj", "sms", "bildirim", "mail", "tarihi", "tarih", "saati", "haber", "bilgisi")

    /** [said]: kullanıcının bu kural için söylediği her şey (ilk söz ve verdiği yanıtlar). */
    fun read(reply: String, said: String, id: String, now: Long, macros: Map<String, String> = emptyMap()): Result {
        refusal(said)?.let { return Result.Refused(it) }
        val o = runCatching { Json.parseToJsonElement(reply.substring(reply.indexOf('{'), reply.lastIndexOf('}') + 1)) as JsonObject }.getOrNull()
            ?: return Result.Failed("Kuralı anlayamadım, başka türlü söyler misin?")
        val said0 = TRIGGERS[o.s("tetik")]
        val action = ACTIONS[o.s("eylem")]
        if (said0 == null || action == null) return Result.Refused("Bunu kuralla yapamıyorum. Mesaj, saat ya da şarj gibi bir olayla; bildirme, not alma, maile aktarma ya da yanıt hazırlama gibi bir iş söyleyebilirsin.")

        val foldedSaid = RuleText.fold(said)
        val asks = ArrayList<String>()
        val step = STEPS[o.s("bot_adimi")] ?: StepKind.None

        val sender = o.s("kimden").takeIf { it.isBlank() || saidIt(foldedSaid, it) }.orEmpty().take(60)
        val app = o.s("uygulama").takeIf { it.isBlank() || saidIt(foldedSaid, it) || aliasSaid(foldedSaid, it) }.orEmpty().take(40)
        val words = o.l("gecen_sozcukler").filter { saidIt(foldedSaid, it) }.distinct().filterNot { RuleText.fold(it) in FILLER }.take(12)
        // "Mesaj, yazınca" Türkçede SMS de olabilir; uygulama ya da SMS söylenmediyse ikisi de dinlenir.
        val kind = when {
            said0 == TriggerKind.Chat && app.isBlank() -> if (RuleText.hasWord(foldedSaid, "sms")) TriggerKind.Sms else TriggerKind.Message
            else -> said0
        }
        val mail = emails(said).let { found -> val m = o.s("mail_adresi"); found.firstOrNull { it.equals(m, true) } ?: found.singleOrNull() }.orEmpty()
        val saidUrls = httpsUrls(said)
        val time = o.s("saat").takeIf { RuleGuard.isTime(it) && hourSaid(foldedSaid, it) }.orEmpty()
        val fixed = o.s("sabit_metin").trim('"', '\'', '“', '”', '‘', '’', ' ').takeIf { it.isBlank() || foldedSaid.contains(RuleText.fold(it)) }.orEmpty()
        val days = o.l("gunler").mapNotNull { d -> DAYS.indexOf(RuleText.fold(d)).takeIf { it >= 0 }?.plus(1) }.toSet().let { if (it.size == 7) emptySet() else it }

        val fixedStep = if (action == ActionKind.FixedReply) StepKind.None else step
        val realStep = when {
            action == ActionKind.ReplyDraft -> StepKind.Reply
            action == ActionKind.XPostDraft && fixedStep == StepKind.None -> StepKind.PostDraft
            fixedStep == StepKind.Reply -> StepKind.Summary
            // "Cevap bekleyenleri çıkar": bilgi çıkarmak değil, mesajları ayırmak.
            fixedStep == StepKind.Extract && Regex("\\b(cevap|yanit)\\w* bekley").containsMatchIn(foldedSaid) -> StepKind.Sort
            else -> fixedStep
        }
        val input = if (kind.carriesText) RuleInput.Event else (INPUTS[o.s("okunacak")] ?: RuleInput.Event)
        val sourceUrl = if (input == RuleInput.WebFeed) saidUrls.firstOrNull().orEmpty() else ""
        val webhookUrl = if (action == ActionKind.Webhook) {
            if (input == RuleInput.WebFeed && saidUrls.size >= 2) saidUrls[1]
            else if (input != RuleInput.WebFeed) saidUrls.firstOrNull().orEmpty()
            else ""
        } else ""
        val rule = BotRule(
            id = id, name = o.s("ad").ifBlank { said }.replace(Regex("\\s+"), " ").take(80), said = said.trim().take(1000),
            trigger = RuleTrigger(
                kind = kind,
                app = if (kind.carriesText) app else "",
                sender = if (kind.carriesText || input == RuleInput.Waiting || input == RuleInput.XFeed) sender else "",
                contains = words,
                time = if (kind == TriggerKind.Time) time else "",
                days = if (kind == TriggerKind.Time) days else emptySet(),
                place = if (kind == TriggerKind.Place) o.s("yer").take(60) else "",
                sourceUrl = sourceUrl,
            ),
            input = input, step = realStep,
            action = RuleAction(
                kind = action,
                to = when (action) {
                    ActionKind.Mail -> mail
                    ActionKind.Webhook -> webhookUrl
                    else -> ""
                },
                text = if (action == ActionKind.FixedReply || action == ActionKind.HermesTask) fixed else "",
                macroId = if (action == ActionKind.Macro) macroSaid(foldedSaid, macros) else "",
            ),
            createdAt = now,
        )
        asks += RuleGuard.problems(rule)
        // Söylenen ama karta giremeyen kişi sessizce "herkes"e dönüşmesin.
        if (o.s("kimden").isNotBlank() && sender.isBlank()) asks += "Kimden gelen mesajlar için?"
        if (kind == TriggerKind.Notification && app.isBlank() && sender.isBlank() && words.isEmpty()) asks += "Hangi uygulamanın bildirimi?"
        return Result.Card(rule, asks.distinct())
    }

    /** Sözde adı tam geçen tek makro. İki ad da uyuyorsa uzun olan; yoksa boş kalır ve sorulur. */
    private fun macroSaid(foldedSaid: String, macros: Map<String, String>): String =
        macros.filterValues { n -> RuleText.fold(n).let { it.isNotEmpty() && RuleText.hasWord(foldedSaid, it) } }.maxByOrNull { it.value.length }?.key.orEmpty()

    fun emails(s: String): List<String> = Regex("[A-Za-z0-9._%+-]+@[A-Za-z0-9-]+(?:\\.[A-Za-z0-9-]+)+").findAll(s).map { it.value.trimEnd('.') }.filter(RuleGuard::isEmail).distinct().toList()

    fun httpsUrls(s: String): List<String> = Regex("https://[^\\s\"'<>)]+").findAll(s).map { it.value.trimEnd('.', ',', ';') }.filter(RuleGuard::isHttpsUrl).distinct().toList()

    /** Modelin yazdığı ad, sözde ek almış hâliyle geçiyor mu ("Annem" ← "Annemden", "Ayşe" ← "Ayşe'nin"). */
    private fun saidIt(foldedSaid: String, v: String): Boolean {
        val parts = RuleText.fold(v).split(' ').filter { it.length >= 2 }
        return parts.isNotEmpty() && parts.all { p -> RuleText.hasWord(foldedSaid, p) || (p.length >= 5 && RuleText.hasWord(foldedSaid, p.dropLast(1))) }
    }

    private val APP_WORDS = mapOf("whatsapp" to listOf("wp", "wa", "vatsap", "watsap", "whatsap"), "gmail" to listOf("mail", "posta"), "telegram" to listOf("tg"), "x" to listOf("twitter"))
    private fun aliasSaid(foldedSaid: String, app: String) = APP_WORDS[RuleText.fold(app)].orEmpty().any { RuleText.hasWord(foldedSaid, it) }

    private val HOURS = listOf("on iki" to 12, "on bir" to 11, "bir" to 1, "iki" to 2, "uc" to 3, "dort" to 4, "bes" to 5, "alti" to 6, "yedi" to 7, "sekiz" to 8, "dokuz" to 9, "on" to 10, "yirmi" to 20)

    /** Saat sözde geçiyor mu: "7'de", "19.00", "yedide", "öğlen", "gece yarısı". */
    internal fun hourSaid(t: String, time: String): Boolean {
        val h = time.take(2).toInt()
        val nums = Regex("\\d{1,2}").findAll(t).map { it.value.toInt() }.toSet()
        if (h in nums || (h % 12) in nums || (h % 12 == 0 && 12 in nums)) return true
        if ((h == 12 && t.contains("ogle")) || (h == 0 && t.contains("gece yarisi"))) return true
        return HOURS.any { (w, n) -> (n == h || n % 12 == h % 12) && RuleText.hasWord(t, w) }
    }
}
