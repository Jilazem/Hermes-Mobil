package com.hermes.mobile.data

import com.hermes.mobile.ui.tr

/**
 * Yazılan ya da söylenen cümlenin telefonda ne yapacağına karar verir.
 *
 * Başka birine mesaj gönderen tek komut `phone_reply`: geri alınamaz, bu yüzden
 * hiçbir yoldan (sohbet, sesli asistan, bildirim yanıtı, araç) sormadan çalışmaz.
 */
object PhoneCommandGate {

    sealed interface Result {
        /** Telefon komutu değil; ajana git. */
        data object None : Result
        data class Run(val action: PhoneIntent.Action) : Result
        /** Önce sor. [action] ancak kullanıcı onaylarsa çalışır. */
        data class Ask(val action: PhoneIntent.Action, val question: String) : Result
        /** Kullanıcı bekleyen gönderimden vazgeçti. */
        data class Dropped(val message: String) : Result
    }

    private data class Waiting(val action: PhoneIntent.Action, val atMs: Long)

    private val waiting = java.util.concurrent.ConcurrentHashMap<String, Waiting>()
    private const val TTL_MS = 90_000L
    private val YES = setOf("evet", "evet gönder", "gönder", "gonder", "evet gonder", "onaylıyorum", "onayla", "yolla", "yes", "send", "send it", "yes send it")
    private val NO = setOf("hayır", "hayir", "vazgeç", "vazgec", "iptal", "gönderme", "gonderme", "no", "cancel")

    /** [scope]: soru ile cevabın aynı yerden gelmesi için (sohbet, asistan, bildirim oturumu). */
    fun resolve(scope: String, raw: String, nowMs: Long = System.currentTimeMillis()): Result {
        val pending = waiting.remove(scope)?.takeIf { nowMs - it.atMs in 0..TTL_MS }
        val said = raw.trim().trimEnd('.', '!', '?').lowercase(java.util.Locale.forLanguageTag("tr-TR"))
        if (pending != null) {
            if (said in YES) return Result.Run(pending.action)
            if (said in NO) return Result.Dropped(tr("Mesaj gönderilmedi.", "Message not sent."))
        }
        val notRule = plain != null && plain == raw.trim()
        if (notRule) plain = null
        else if (!scope.startsWith("reply:") && scope != "brain" && isPhoneRule(raw)) return Result.Run(PhoneIntent.Action("rule_open", mapOf("text" to raw.trim())))
        val action = PhoneIntent.parse(raw) ?: return Result.None
        if (action.tool != "phone_reply") return Result.Run(action)
        waiting[scope] = Waiting(action, nowMs)
        return Result.Ask(action, question(action))
    }

    /** Kullanıcı "kural değil" dediği cümle bir kez olduğu gibi Hermes'e gider. */
    @Volatile private var plain: String? = null
    fun sendAsPlain(text: String) { plain = text.trim() }

    /**
     * Telefon kuralı cümlesi ("mahkemeden SMS gelince mailime gönder"). Mac'teki işler (cron, Hermes)
     * ve emin olunamayan cümleler Hermes'e gider; yalnız kart açılır, kendiliğinden bir şey kurulmaz.
     */
    internal fun isPhoneRule(raw: String): Boolean {
        val t = com.hermes.mobile.data.bots.rules.RuleText.fold(raw)
        return PHONE_WORD.containsMatchIn(t) && !MAC_WORD.containsMatchIn(t) && com.hermes.mobile.data.bots.rules.RuleDraft.looksLikeRule(raw)
    }
    private val PHONE_WORD = Regex("\\b(sms|mesaj|whatsapp|vatsap|bildirim|sarj|takvim|telegram)")
    private val MAC_WORD = Regex("\\b(hermes|cron|mac|spark|sunucu|kod|proje|dosya)")

    fun clear(scope: String) { waiting.remove(scope) }

    fun isWaiting(scope: String, nowMs: Long = System.currentTimeMillis()): Boolean =
        waiting[scope]?.let { nowMs - it.atMs in 0..TTL_MS } == true

    fun question(a: PhoneIntent.Action): String {
        val app = a.args["app"].orEmpty().ifBlank { null }
        val chat = a.args["chat"].orEmpty()
        val text = a.args["text"].orEmpty()
        val where = if (app != null) " ($app)" else ""
        return tr("$chat$where kişisine şu mesaj gönderilsin mi? \"$text\"", "Send this message to $chat$where? \"$text\"")
    }
}
