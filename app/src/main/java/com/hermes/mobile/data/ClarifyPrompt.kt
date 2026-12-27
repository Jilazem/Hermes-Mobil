package com.hermes.mobile.data

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put

/**
 * A `clarify.request` card: the agent's multiple-choice (or open) question, as the desktop
 * shows it. Wire shape (gateway/session_pending_controls.py `register_clarify`):
 * `{kind:"clarify", prompt_id, execution_generation, question, choices[], multi_select, timeout_s?}`.
 * Answered with `clarify.respond {session_id, execution_generation, prompt_id, answer}`; a
 * multi-select answer is the picked labels joined with ", " (hermes_cli/gateway_agent.py).
 */
data class ClarifyPrompt(
    val promptId: String,
    val generation: Long,
    val question: String,
    val choices: List<String>,
    val multiSelect: Boolean,
    val timeoutS: Long? = null,
)

private const val MAX_CHOICES = 24
private const val MAX_LABEL = 500

/** Null when the payload cannot be answered (no prompt id / generation): keep the old notice. */
fun parseClarifyPrompt(payload: JsonObject?, fallbackText: String? = null): ClarifyPrompt? {
    payload ?: return null
    fun str(key: String) = (payload[key] as? JsonPrimitive)?.takeIf { it.isString }?.contentOrNull
    val promptId = str("prompt_id")?.trim()?.takeIf { it.isNotEmpty() && it.length <= 200 } ?: return null
    val generation = (payload["execution_generation"] as? JsonPrimitive)?.longOrNull ?: return null
    val question = (str("question") ?: fallbackText).orEmpty().trim().take(4000)
    val choices = (payload["choices"] as? JsonArray).orEmpty()
        .mapNotNull { (it as? JsonPrimitive)?.contentOrNull?.trim()?.take(MAX_LABEL) }
        .filter { it.isNotEmpty() }
        .distinct()
        .take(MAX_CHOICES)
    val multi = (payload["multi_select"] as? JsonPrimitive)?.contentOrNull == "true"
    val timeout = (payload["timeout_s"] as? JsonPrimitive)?.longOrNull?.takeIf { it > 0 }
    return ClarifyPrompt(promptId, generation, question.ifEmpty { "Ajan bir soru soruyor" }, choices, multi, timeout)
}

/**
 * The answer string the gateway expects, or null when nothing was chosen or typed.
 * Single choice: the picked label, or the typed text when "Diğer" is used.
 * Multi choice: picked labels in their on-screen order, then the typed text, joined by ", ".
 */
fun clarifyAnswer(prompt: ClarifyPrompt, picked: Set<String>, other: String): String? {
    val typed = other.trim().take(4000)
    val ordered = prompt.choices.filter { it in picked }
    return if (prompt.multiSelect) {
        (ordered + listOfNotNull(typed.takeIf { it.isNotEmpty() })).takeIf { it.isNotEmpty() }?.joinToString(", ")
    } else {
        typed.takeIf { it.isNotEmpty() } ?: ordered.firstOrNull()
    }
}

fun clarifyRespondParams(sessionId: String, prompt: ClarifyPrompt, answer: String): JsonObject = buildJsonObject {
    put("session_id", sessionId)
    if (prompt.generation == GatewayPrompts.UNKNOWN_GENERATION) {
        put("request_id", prompt.promptId)
    } else {
        put("execution_generation", prompt.generation)
        put("prompt_id", prompt.promptId)
    }
    put("answer", answer)
}
