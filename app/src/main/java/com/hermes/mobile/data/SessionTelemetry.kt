package com.hermes.mobile.data

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import java.util.Locale
import kotlin.math.roundToInt

/** Açık veya arka plan oturumunun anlık çalışma evresi. */
enum class LiveTurnPhase {
    Idle,
    Thinking,
    ToolRunning,
    Streaming,
}

/**
 * Orijinal Hermes (`tui_gateway` `session.usage`, `message.complete.usage`,
 * `GET /api/sessions`) ile birebir uyumlu oturum token ve işlem telemetrisi.
 */
data class SessionTelemetrySnapshot(
    val inputTokens: Long = 0L,
    val outputTokens: Long = 0L,
    val cacheReadTokens: Long = 0L,
    val cacheWriteTokens: Long = 0L,
    val reasoningTokens: Long = 0L,
    val totalTokensOverride: Long = 0L,
    val contextUsedTokens: Long = 0L,
    val contextMaxTokens: Long = 0L,
    val contextPercent: Int? = null,
    val cacheHitPercent: Int? = null,
    val toolCallCount: Int = 0,
    val apiCallCount: Int = 0,
    val costUsd: Double? = null,
    val avgTokensPerSec: Double? = null,
    val activeOperation: String? = null,
    val serverActivityDescription: String? = null,
    val livePhase: LiveTurnPhase = LiveTurnPhase.Idle,
) {
    val totalTokens: Long
        get() {
            val sum = inputTokens + outputTokens
            return if (sum > 0L) sum else totalTokensOverride.coerceAtLeast(0L)
        }

    val hasTokens: Boolean
        get() = totalTokens > 0L || cacheReadTokens > 0L || reasoningTokens > 0L

    val hasOperations: Boolean
        get() = toolCallCount > 0 || !activeOperation.isNullOrBlank() || !serverActivityDescription.isNullOrBlank()

    val hasAnyTelemetry: Boolean
        get() = hasTokens || hasOperations || (contextPercent != null && contextPercent > 0) || (costUsd != null && costUsd > 0.0)

    /**
     * REST `/api/sessions` yanıtındaki kümülatif sayaçları canlı durumu ezmeden birleştirir
     * (`maxOf` tabanı — canlı WS sayacı öndeyse geri düşmez).
     */
    fun mergeRestFloor(rest: SessionTelemetrySnapshot?): SessionTelemetrySnapshot {
        if (rest == null) return this
        val nextInput = maxOf(inputTokens, rest.inputTokens)
        val nextOutput = maxOf(outputTokens, rest.outputTokens)
        val nextCacheRead = maxOf(cacheReadTokens, rest.cacheReadTokens)
        val nextCacheWrite = maxOf(cacheWriteTokens, rest.cacheWriteTokens)
        val nextReasoning = maxOf(reasoningTokens, rest.reasoningTokens)
        val nextTools = maxOf(toolCallCount, rest.toolCallCount)
        val nextCalls = maxOf(apiCallCount, rest.apiCallCount)
        val computedCachePct = cacheHitPercent ?: rest.cacheHitPercent ?: computeCacheHitPct(nextInput, nextCacheRead)
        return copy(
            inputTokens = nextInput,
            outputTokens = nextOutput,
            cacheReadTokens = nextCacheRead,
            cacheWriteTokens = nextCacheWrite,
            reasoningTokens = nextReasoning,
            totalTokensOverride = maxOf(totalTokensOverride, rest.totalTokensOverride),
            toolCallCount = nextTools,
            apiCallCount = nextCalls,
            costUsd = rest.costUsd ?: costUsd,
            cacheHitPercent = computedCachePct,
            serverActivityDescription = rest.serverActivityDescription ?: serverActivityDescription,
        )
    }
}

private fun computeCacheHitPct(inputTokens: Long, cacheReadTokens: Long): Int? {
    if (cacheReadTokens <= 0L) return null
    val denom = if (inputTokens >= cacheReadTokens) inputTokens else (inputTokens + cacheReadTokens)
    if (denom <= 0L) return null
    return ((cacheReadTokens.toDouble() / denom.toDouble()) * 100.0).roundToInt().coerceIn(1, 100)
}

object SessionTelemetryParser {

    private val relativeTimeNoiseRegex = Regex(
        pattern = "^(\\d+\\s*(sn|dk|sa|g|hf|ay|yıl|s|m|h|d|w|mo|yr|sec|min|hr|day|ago|önce)\\b.*|az önce|just now|dün|yesterday)$",
        option = RegexOption.IGNORE_CASE,
    )

    private val priorityArgKeys = listOf(
        "command", "cmd", "CommandLine", "path", "file_path", "filepath",
        "target", "query", "q", "url", "pattern", "skill", "goal", "prompt", "name",
    )

    fun fromRestSession(session: HermesSession?): SessionTelemetrySnapshot? {
        if (session == null) return null
        val cleanActivity = cleanServerActivityDescription(session.lastActivityDescription)
        val cachePct = computeCacheHitPct(session.inputTokens, session.cacheReadTokens)
        val snap = SessionTelemetrySnapshot(
            inputTokens = session.inputTokens.coerceAtLeast(0L),
            outputTokens = session.outputTokens.coerceAtLeast(0L),
            cacheReadTokens = session.cacheReadTokens.coerceAtLeast(0L),
            cacheWriteTokens = session.cacheWriteTokens.coerceAtLeast(0L),
            reasoningTokens = session.reasoningTokens.coerceAtLeast(0L),
            toolCallCount = session.toolCallCount.coerceAtLeast(0),
            apiCallCount = session.apiCallCount.coerceAtLeast(0),
            costUsd = session.effectiveCostUsd,
            cacheHitPercent = cachePct,
            serverActivityDescription = cleanActivity,
        )
        return snap.takeIf { it.hasAnyTelemetry }
    }

    /**
     * `session.usage`, `message.complete`, `session.resume` ve `session.info` karelerinden
     * kısmi (partial) güncellemeleri güvenli biçimde birleştirir (`apps/shared/src/usage-tick.ts` eşleniği).
     */
    fun fromWsPayload(
        element: JsonElement?,
        previous: SessionTelemetrySnapshot = SessionTelemetrySnapshot(),
    ): SessionTelemetrySnapshot? {
        val root = element as? JsonObject ?: return null
        val info = root["info"] as? JsonObject
        val usage = (root["usage"] as? JsonObject) ?: (info?.get("usage") as? JsonObject)
        val stats = (root["stats"] as? JsonObject) ?: (info?.get("stats") as? JsonObject)

        fun longOf(vararg keys: String): Long? {
            for (src in listOfNotNull(usage, root, info, stats)) {
                for (k in keys) {
                    val v = src.optLong(k)
                    if (v != null && v >= 0L) return v
                }
            }
            return null
        }

        fun nonZeroOrFirstLong(vararg keys: String): Long? {
            var seenZero: Long? = null
            for (src in listOfNotNull(usage, root, info, stats)) {
                for (k in keys) {
                    val v = src.optLong(k) ?: continue
                    if (v > 0L) return v
                    if (v == 0L && seenZero == null) seenZero = 0L
                }
            }
            return seenZero
        }

        fun intOf(vararg keys: String): Int? = longOf(*keys)?.toInt()

        fun doubleOf(vararg keys: String): Double? {
            for (src in listOfNotNull(usage, root, info, stats)) {
                for (k in keys) {
                    val v = src.optDouble(k)
                    if (v != null && v.isFinite() && v >= 0.0) return v
                }
            }
            return null
        }

        val inTok = nonZeroOrFirstLong("input_tokens", "input", "prompt_tokens", "prompt")
        val outTok = nonZeroOrFirstLong("output_tokens", "output", "completion_tokens", "completion")
        val cacheRead = nonZeroOrFirstLong("cache_read_tokens", "cache_read")
        val cacheWrite = nonZeroOrFirstLong("cache_write_tokens", "cache_write")
        val reasoning = nonZeroOrFirstLong("reasoning_tokens", "reasoning")
        val totalTok = nonZeroOrFirstLong("total_tokens", "total")
        val ctxUsed = nonZeroOrFirstLong("context_used", "last_prompt_tokens", "context_tokens")
        val ctxMax = nonZeroOrFirstLong("context_max", "context_length", "config_context_length")
        val explicitCtxPct = intOf("context_percent")
        val explicitCachePct = intOf("cache_hit_pct")
        val tools = intOf("tool_call_count", "tool_calls")
        val calls = intOf("api_calls", "api_call_count", "calls")
        val tps = doubleOf("avg_tps", "tokens_per_s")
        val cost = doubleOf("actual_cost_usd", "estimated_cost_usd", "cost_usd")?.takeIf { it > 0.0 }
        val activityDesc = cleanServerActivityDescription(
            root.optString("last_activity_description") ?: info?.optString("last_activity_description"),
        )

        val anyFound = listOf<Any?>(
            inTok, outTok, cacheRead, cacheWrite, reasoning, totalTok,
            ctxUsed, ctxMax, explicitCtxPct, explicitCachePct, tools, calls, tps, cost, activityDesc,
        ).any { it != null }
        if (!anyFound) return null

        val mergedInput = inTok?.let { maxOf(it, if (it == 0L) previous.inputTokens else it) } ?: previous.inputTokens
        val mergedOutput = outTok?.let { maxOf(it, if (it == 0L) previous.outputTokens else it) } ?: previous.outputTokens
        val mergedCacheRead = cacheRead?.let { maxOf(it, if (it == 0L) previous.cacheReadTokens else it) } ?: previous.cacheReadTokens
        val mergedCacheWrite = cacheWrite?.let { maxOf(it, if (it == 0L) previous.cacheWriteTokens else it) } ?: previous.cacheWriteTokens
        val mergedReasoning = reasoning?.let { maxOf(it, if (it == 0L) previous.reasoningTokens else it) } ?: previous.reasoningTokens
        val mergedCtxUsed = ctxUsed ?: previous.contextUsedTokens
        val mergedCtxMax = ctxMax ?: previous.contextMaxTokens
        val computedCtxPct = explicitCtxPct ?: if (mergedCtxUsed > 0L && mergedCtxMax > 0L) {
            ((mergedCtxUsed.coerceAtMost(mergedCtxMax).toDouble() / mergedCtxMax.toDouble()) * 100.0)
                .roundToInt()
                .coerceIn(0, 100)
        } else previous.contextPercent
        val computedCachePct = explicitCachePct
            ?: computeCacheHitPct(mergedInput, mergedCacheRead)
            ?: previous.cacheHitPercent

        return previous.copy(
            inputTokens = mergedInput,
            outputTokens = mergedOutput,
            cacheReadTokens = mergedCacheRead,
            cacheWriteTokens = mergedCacheWrite,
            reasoningTokens = mergedReasoning,
            totalTokensOverride = totalTok?.let { maxOf(it, previous.totalTokensOverride) } ?: previous.totalTokensOverride,
            contextUsedTokens = mergedCtxUsed,
            contextMaxTokens = mergedCtxMax,
            contextPercent = computedCtxPct,
            cacheHitPercent = computedCachePct,
            toolCallCount = tools?.let { maxOf(it, previous.toolCallCount) } ?: previous.toolCallCount,
            apiCallCount = calls?.let { maxOf(it, previous.apiCallCount) } ?: previous.apiCallCount,
            costUsd = cost ?: previous.costUsd,
            avgTokensPerSec = tps?.takeIf { it > 0.0 } ?: previous.avgTokensPerSec,
            serverActivityDescription = activityDesc ?: previous.serverActivityDescription,
        )
    }

    /**
     * `last_activity_description` alanından gerçek canlı işlem metnini ayıklar
     * (ör. `"terminal command running (40s elapsed)"`). Salt zaman damgalarını eler.
     */
    fun cleanServerActivityDescription(desc: String?): String? {
        val clean = desc?.trim()?.replace(Regex("\\s+"), " ").orEmpty()
        if (clean.isEmpty() || clean.equals("null", ignoreCase = true)) return null
        if (relativeTimeNoiseRegex.matches(clean)) return null
        return clean.take(90)
    }

    /**
     * `tool.start` / `tool.progress` / `tool.generating` olaylarından tek satırlık
     * okunabilir işlem özeti üretir (ör. `"terminal · pytest -q"`, `"read_file · Models.kt"`).
     */
    fun summarizeToolOperation(
        toolName: String?,
        payload: JsonObject?,
        fallbackText: String? = null,
        maxSnippetLen: Int = 54,
    ): String? {
        val cleanName = toolName?.trim()?.takeIf { it.isNotBlank() && !it.equals("null", true) }
        val progressPct = payload?.optLong("percent")?.toInt()?.takeIf { it in 0..100 }
        val progressMsg = payload?.optString("message")?.takeIf { it.isNotBlank() }
        val explicitPreview = payload?.optString("preview")?.takeIf { it.isNotBlank() }
            ?: payload?.optString("context")?.takeIf { it.isNotBlank() }
            ?: payload?.optString("summary")?.takeIf { it.isNotBlank() }

        val argSnippet = when {
            !progressMsg.isNullOrBlank() -> if (progressPct != null) "%$progressPct · $progressMsg" else progressMsg
            progressPct != null -> "%$progressPct"
            !explicitPreview.isNullOrBlank() -> explicitPreview
            payload?.get("args") is JsonObject -> extractObjectPreview(payload["args"] as JsonObject)
            !payload?.optString("args_text").isNullOrBlank() -> compactDetailPreview(payload?.optString("args_text"), maxSnippetLen)
            !fallbackText.isNullOrBlank() -> compactDetailPreview(fallbackText, maxSnippetLen)
            else -> null
        }?.let { singleLineClip(it, maxSnippetLen) }

        return when {
            cleanName != null && !argSnippet.isNullOrBlank() && !argSnippet.equals(cleanName, ignoreCase = true) ->
                "$cleanName · $argSnippet"
            cleanName != null -> cleanName
            !argSnippet.isNullOrBlank() -> argSnippet
            else -> null
        }
    }

    /**
     * Araç detay gövdesinden (JSON argümanlar veya çok satırlı çıktı) katlanmış satırda
     * gösterilecek temiz, parantezsiz tek satır önizleme çıkarır.
     */
    fun compactDetailPreview(detail: String?, maxLen: Int = 52): String? {
        val raw = detail?.trim().orEmpty()
        if (raw.isEmpty() || raw == "{}" || raw == "[]") return null
        val firstBlock = raw.lineSequence().map { it.trim() }.firstOrNull { it.isNotBlank() } ?: return null
        if (firstBlock.startsWith("{")) {
            // Hızlı anahtar yakalama ("command":"...", "path":"...", "query":"...")
            for (key in priorityArgKeys) {
                val m = Regex("\"$key\"\\s*:\\s*\"([^\"]{1,140})\"").find(raw)
                val captured = m?.groupValues?.getOrNull(1)?.trim()
                if (!captured.isNullOrBlank()) {
                    val prettyVal = shortenFilePathIfLong(captured.replace("\\\"", "\"").replace("\\n", " "))
                    return singleLineClip(prettyVal, maxLen)
                }
            }
            val anyPair = Regex("\"([a-zA-Z0-9_]+)\"\\s*:\\s*\"([^\"]{1,100})\"").find(raw)
            if (anyPair != null) {
                val k = anyPair.groupValues[1]
                val v = shortenFilePathIfLong(anyPair.groupValues[2].replace("\\n", " "))
                return singleLineClip("$k=$v", maxLen)
            }
            return null
        }
        return singleLineClip(shortenFilePathIfLong(firstBlock), maxLen)
    }

    private fun extractObjectPreview(obj: JsonObject): String? {
        for (key in priorityArgKeys) {
            val v = obj.optString(key)?.trim()
            if (!v.isNullOrEmpty()) return shortenFilePathIfLong(v)
        }
        for ((k, v) in obj.entries) {
            when (v) {
                is JsonPrimitive -> {
                    val s = v.optCleanString()
                    if (!s.isNullOrBlank() && s != "true" && s != "false") {
                        return "$k=${shortenFilePathIfLong(s)}"
                    }
                }
                is JsonArray -> if (v.isNotEmpty()) return "$k[${v.size}]"
                else -> Unit
            }
        }
        return null
    }

    private fun shortenFilePathIfLong(value: String): String {
        val trimmed = value.trim()
        if ((trimmed.startsWith("/") || trimmed.contains(":\\")) && trimmed.length > 38 && !trimmed.contains(' ')) {
            val sep = if (trimmed.contains('\\')) '\\' else '/'
            val parts = trimmed.split(sep).filter { it.isNotBlank() }
            if (parts.size >= 2) {
                return "…/$sep${parts.takeLast(2).joinToString("/")}".replace("/\\", "/")
            }
        }
        return trimmed
    }

    private fun singleLineClip(text: String, maxLen: Int): String {
        val oneLine = text.replace(Regex("\\s+"), " ").trim()
        return if (oneLine.length <= maxLen) oneLine else oneLine.take((maxLen - 1).coerceAtLeast(8)).trimEnd() + "…"
    }
}

object SessionTelemetryFormat {

    /**
     * Kompakt token biçimlendirici:
     * - TR: `840`, `64,3k`, `1,1M`
     * - EN: `840`, `64.3k`, `1.1M`
     */
    fun compactTokens(count: Long, en: Boolean = false): String {
        val safe = count.coerceAtLeast(0L)
        if (safe < 1_000L) return safe.toString()
        val sep = if (en) '.' else ','
        return when {
            safe < 100_000L -> formatOneDecimal(safe / 1_000.0, sep) + "k"
            safe < 1_000_000L -> "${(safe / 1_000.0).roundToInt()}k"
            safe < 100_000_000L -> formatOneDecimal(safe / 1_000_000.0, sep) + "M"
            else -> "${(safe / 1_000_000.0).roundToInt()}M"
        }
    }

    /** Tam binlik ayraçlı sayı (`225.869` TR / `225,869` EN). */
    fun exactTokens(count: Long, en: Boolean = false): String {
        val safe = count.coerceAtLeast(0L)
        val groupSep = if (en) ',' else '.'
        val digits = safe.toString()
        val sb = StringBuilder(digits.length + digits.length / 3)
        digits.forEachIndexed { idx, ch ->
            if (idx > 0 && (digits.length - idx) % 3 == 0) sb.append(groupSep)
            sb.append(ch)
        }
        return sb.toString()
    }

    fun formatCostUsd(cost: Double?): String? {
        val v = cost?.takeIf { it.isFinite() && it > 0.0 } ?: return null
        return when {
            v < 0.005 -> "<$0.01"
            v < 10.0 -> "$" + String.format(Locale.US, "%.2f", v)
            else -> "$" + String.format(Locale.US, "%.1f", v)
        }
    }

    /**
     * Oturum kartları ve çekmece satırları için kompakt token akışı:
     * `↑64,3k ↓6,5k` (+ önbellek varsa `⚡1,1M`).
     */
    fun rowTokenBadge(snap: SessionTelemetrySnapshot?, en: Boolean = false): String? {
        val s = snap ?: return null
        if (!s.hasTokens) return null
        val parts = ArrayList<String>(3)
        if (s.inputTokens > 0L || s.outputTokens > 0L) {
            parts += "↑${compactTokens(s.inputTokens, en)} ↓${compactTokens(s.outputTokens, en)}"
        } else if (s.totalTokens > 0L) {
            parts += "${compactTokens(s.totalTokens, en)} tok"
        }
        if (s.cacheReadTokens > 0L) {
            parts += "⚡${compactTokens(s.cacheReadTokens, en)}"
        }
        if (s.reasoningTokens > 0L && s.inputTokens == 0L && s.outputTokens == 0L) {
            parts += "🧠${compactTokens(s.reasoningTokens, en)}"
        }
        return parts.joinToString(" · ").ifBlank { null }
    }

    fun rowOpsBadge(snap: SessionTelemetrySnapshot?, en: Boolean = false, shortLabel: Boolean = false): String? {
        val count = snap?.toolCallCount ?: 0
        if (count <= 0) return null
        return when {
            shortLabel -> "🔧$count"
            en -> "🔧 $count ${if (count == 1) "op" else "ops"}"
            else -> "🔧 $count işlem"
        }
    }

    /**
     * Oturum listesi satırlarında tek satırda taranabilir birleşik telemetri şeridi:
     * `🪙 ↑64,3k ↓6,5k · ⚡1,1M · 🔧 35 işlem · $1.10`
     */
    fun rowCompactMeta(
        snap: SessionTelemetrySnapshot?,
        en: Boolean = false,
        includeCost: Boolean = true,
        shortOps: Boolean = false,
    ): String? {
        val s = snap ?: return null
        val parts = ArrayList<String>(4)
        rowTokenBadge(s, en)?.let { parts += "🪙 $it" }
        rowOpsBadge(s, en = en, shortLabel = shortOps)?.let { parts += it }
        if (s.contextPercent != null && s.contextPercent > 0) {
            parts += "%${s.contextPercent}"
        }
        if (includeCost) {
            formatCostUsd(s.costUsd)?.let { parts += it }
        }
        return parts.joinToString(" · ").ifBlank { null }
    }

    /**
     * Oturumda o an yürütülen işlemi döndürür:
     * 1. Canlı WS aracı / düşünme evresi (`⚙ terminal · pytest -q`, `💭 Düşünüyor…`)
     * 2. Sunucunun `last_activity_description` canlı işlem satırı (`terminal command running (40s elapsed)`)
     */
    fun activeOperationText(
        snap: SessionTelemetrySnapshot?,
        busy: Boolean,
        en: Boolean = false,
    ): String? {
        val s = snap ?: return null
        val wsOp = s.activeOperation?.trim()?.takeIf { it.isNotBlank() }
        if (wsOp != null) {
            return when (s.livePhase) {
                LiveTurnPhase.Thinking -> "💭 $wsOp"
                LiveTurnPhase.ToolRunning -> "⚙ $wsOp"
                LiveTurnPhase.Streaming -> "✍ $wsOp"
                LiveTurnPhase.Idle -> if (busy) "⚙ $wsOp" else null
            }
        }
        if (busy && s.livePhase == LiveTurnPhase.Thinking) {
            return if (en) "💭 Thinking…" else "💭 Düşünüyor…"
        }
        val srvOp = s.serverActivityDescription?.trim()?.takeIf { it.isNotBlank() }
        if (srvOp != null && (busy || looksLikeRunningOperation(srvOp))) {
            return "⚙ $srvOp"
        }
        return null
    }

    private fun looksLikeRunningOperation(desc: String): Boolean {
        val lower = desc.lowercase(Locale.ROOT)
        return lower.contains("running") ||
            lower.contains("elapsed") ||
            lower.contains("çalışıyor") ||
            lower.contains("executing") ||
            lower.contains("waiting for approval")
    }

    private fun formatOneDecimal(value: Double, sep: Char): String {
        val tenths = (value * 10.0).roundToInt()
        val whole = tenths / 10
        val frac = tenths % 10
        return if (frac == 0) whole.toString() else "$whole$sep$frac"
    }
}

private fun JsonPrimitive.optCleanString(): String? =
    if (this is JsonNull) null else content

private fun JsonObject.optString(key: String): String? =
    (this[key] as? JsonPrimitive)?.optCleanString()?.trim()?.takeIf { it.isNotEmpty() }

private fun JsonObject.optLong(key: String): Long? {
    val prim = this[key] as? JsonPrimitive ?: return null
    val raw = prim.optCleanString()?.trim() ?: return null
    return raw.toLongOrNull() ?: raw.toDoubleOrNull()?.takeIf { it.isFinite() }?.toLong()
}

private fun JsonObject.optDouble(key: String): Double? {
    val prim = this[key] as? JsonPrimitive ?: return null
    val raw = prim.optCleanString()?.trim() ?: return null
    return raw.toDoubleOrNull()?.takeIf { it.isFinite() }
}
