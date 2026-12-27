package com.hermes.mobile.data

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put

/** Sunucuda bekleyen tek bir onay (`approval.pending` satırı). */
data class PendingApproval(
    val promptId: String,
    val command: String = "",
    val description: String = "",
    val choices: List<String> = emptyList(),
)

/** Onay cevabının sonucu. */
enum class ApprovalOutcome {
    /** Bu cevap isteği çözdü. */
    Resolved,

    /** İstek zaten kapanmıştı (başka kanal, zaman aşımı); hiçbir şey onaylanmadı. */
    AlreadyClosed,
}

/**
 * Onay ve soru isteklerinin sunucu sözleşmesi — saf Kotlin, birim testli.
 *
 * Kural: cevap HER ZAMAN isteğin kimliğini taşır. Kimliksiz `/approve` sıradaki
 * en eski isteği çözer; iki istek beklerken yanlış komutu onaylayabilir.
 */
object GatewayPrompts {

    data class Event(val type: String, val sessionId: String?, val payload: JsonObject)

    private fun JsonObject.str(key: String): String? =
        (this[key] as? JsonPrimitive)?.contentOrNull?.takeIf { it.isNotBlank() }

    /**
     * Gateway bu istemciyi "eski" sayarsa onay ve soruyu olay yerine JSON-RPC
     * İSTEĞİ olarak yollar (`{"id":…,"method":"approval","params":{…}}`).
     * Uygulamanın kalanı tek dil bilsin diye olaya çevrilir.
     */
    fun fromServerRequest(method: String, params: JsonObject): Event? {
        val sid = params.str("session_id")
        return when (method) {
            "approval" -> {
                val id = params.str("request_id") ?: return null
                Event("approval.request", sid, JsonObject(params + ("prompt_id" to JsonPrimitive(id))))
            }
            "clarify" -> {
                val first = (params["questions"] as? JsonArray)?.firstOrNull() as? JsonObject
                val id = first?.str("qid") ?: params.str("request_id") ?: return null
                Event(
                    "clarify.request",
                    sid,
                    buildJsonObject {
                        put("prompt_id", id)
                        // Nesil bilinmiyor: cevap `request_id` ile gider, aradaki katman tamamlar.
                        put("execution_generation", UNKNOWN_GENERATION)
                        (first?.str("question") ?: params.str("question"))?.let { put("question", it) }
                        (first?.get("choices") ?: params["choices"])?.let { put("choices", it) }
                        (first?.get("multi_select") ?: params["multi_select"])?.let { put("multi_select", it) }
                    },
                )
            }
            else -> null
        }
    }

    /** `request.cancel` — istek başka yerde kapandı. */
    fun fromCancel(sessionId: String?, payload: JsonObject): Event? {
        val id = payload.str("id") ?: return null
        val type = when (payload.str("method")) {
            "approval" -> "approval.settled"
            "clarify" -> "clarify.settled"
            else -> return null
        }
        return Event(type, sessionId, buildJsonObject { put("prompt_id", id.removePrefix(RELAY_PREFIX)) })
    }

    fun parsePending(result: JsonObject?): List<PendingApproval> =
        (result?.get("approvals") as? JsonArray).orEmpty().mapNotNull { row ->
            val o = row as? JsonObject ?: return@mapNotNull null
            PendingApproval(
                promptId = o.str("request_id") ?: o.str("prompt_id") ?: return@mapNotNull null,
                command = o.str("command").orEmpty(),
                description = o.str("description").orEmpty(),
                choices = choicesOf(o),
            )
        }

    /** `session.resume` anlık görüntüsündeki isteğin nesli; istek yoksa `null`. */
    fun generationInSnapshot(snapshot: JsonObject?, promptId: String): Long? =
        (snapshot?.get("prompts") as? JsonArray)
            ?.firstOrNull { (it as? JsonObject)?.str("prompt_id") == promptId }
            ?.let { ((it as JsonObject)["execution_generation"] as? JsonPrimitive)?.longOrNull }

    fun choicesOf(o: JsonObject?): List<String> =
        (o?.get("choices") as? JsonArray).orEmpty().mapNotNull { (it as? JsonPrimitive)?.contentOrNull }

    /**
     * Telefondaki "Onayla" yalnız BU komut içindir: `once`. Sunucu `once` sunmuyorsa
     * kalıcı izin (`always`) asla kendiliğinden seçilmez.
     */
    fun choiceFor(approve: Boolean, offered: List<String>): String? = when {
        !approve -> "deny"
        offered.isEmpty() || "once" in offered -> "once"
        "session" in offered -> "session"
        else -> null
    }

    /** [generation] biliniyorsa kanonik biçim; bilinmiyorsa istek kimliğiyle eski biçim. */
    fun respondParams(sessionId: String, promptId: String, choice: String, generation: Long?): JsonObject =
        buildJsonObject {
            put("session_id", sessionId)
            if (generation != null) {
                put("execution_generation", generation)
                put("prompt_id", promptId)
            } else {
                put("request_id", promptId)
            }
            put("choice", choice)
        }

    fun outcome(result: JsonObject?): ApprovalOutcome {
        val status = result?.str("status")
        val resolved = (result?.get("resolved") as? JsonPrimitive)?.intOrNull
        return if (status == "already_resolved" || status == "expired" || resolved == 0) ApprovalOutcome.AlreadyClosed
        else ApprovalOutcome.Resolved
    }

    const val UNKNOWN_GENERATION = -1L
    private const val RELAY_PREFIX = "relay-prompt-"
}
