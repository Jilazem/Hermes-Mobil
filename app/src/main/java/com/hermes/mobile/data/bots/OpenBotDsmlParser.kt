package com.hermes.mobile.data.bots

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put

/**
 * DeepSeek V4.1 / Qwen / yerel OpenAI-uyumlu sunucuların uzun komut veya özel karakterlerde
 * `delta.tool_calls` yerine düz `content` içine sızdırdığı `<｜DSML｜...>` ve `<tool_call>`
 * araç çağrılarını kurtarır ve kullanıcı ekranından temizler.
 */
internal object OpenBotDsmlParser {
    private val DSML_MARKER_RX = Regex("""<[｜|]DSML[｜|]""", RegexOption.IGNORE_CASE)
    private val DSML_BLOCK_RX = Regex(
        """<[｜|]DSML[｜|]\s*(?:function_)?calls\b[^>]*>.*?(?:</[｜|]DSML[｜|]\s*(?:function_)?calls\s*>|$)""",
        setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE),
    )
    private val DSML_INVOKE_RX = Regex(
        """<[｜|]DSML[｜|]\s*invoke\s+name="([^"]+)"[^>]*>(.*?)</[｜|]DSML[｜|]\s*invoke\s*>""",
        setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE),
    )
    private val DSML_PARAM_RX = Regex(
        """<[｜|]DSML[｜|]\s*parameter\s+name="([^"]+)"[^>]*>(.*?)</[｜|]DSML[｜|]\s*parameter\s*>""",
        setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE),
    )
    private val TOOL_CALL_XML_RX = Regex(
        """<tool_call>\s*(\{.*?\})\s*</tool_call>""",
        setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE),
    )
    private val TOOL_CALL_OPEN_RX = Regex("""<tool_call>.*$""", setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE))

    /** Ham metin içinde sızmış DSML veya `<tool_call>` çağrılarını gerçek [OpenBotRuntime.ToolCall] listesine çevirir. */
    fun extractToolCalls(content: String, idPrefix: String = "dsml"): List<OpenBotRuntime.ToolCall> {
        if (content.isBlank()) return emptyList()
        val out = ArrayList<OpenBotRuntime.ToolCall>()
        var seq = 0

        if (DSML_MARKER_RX.containsMatchIn(content)) {
            for (inv in DSML_INVOKE_RX.findAll(content)) {
                val name = inv.groupValues[1].trim()
                val body = inv.groupValues[2]
                if (name.isBlank()) continue
                val argsObj = buildJsonObject {
                    for (p in DSML_PARAM_RX.findAll(body)) {
                        val k = p.groupValues[1].trim()
                        val v = p.groupValues[2]
                        if (k.isNotBlank()) put(k, v)
                    }
                }
                out += OpenBotRuntime.ToolCall(
                    id = "${idPrefix}_${++seq}",
                    name = name,
                    arguments = argsObj.toString(),
                )
            }
        }

        if (out.isEmpty() && content.contains("<tool_call>", ignoreCase = true)) {
            for (m in TOOL_CALL_XML_RX.findAll(content)) {
                val obj = runCatching { Json.parseToJsonElement(m.groupValues[1]) as? JsonObject }.getOrNull() ?: continue
                val name = (obj["name"] as? JsonPrimitive)?.contentOrNull?.trim().orEmpty()
                if (name.isBlank()) continue
                val argsEl = obj["arguments"]
                val argsStr = when (argsEl) {
                    is JsonObject -> argsEl.toString()
                    is JsonPrimitive -> argsEl.contentOrNull.orEmpty().ifBlank { "{}" }
                    else -> "{}"
                }
                out += OpenBotRuntime.ToolCall(
                    id = "${idPrefix}_${++seq}",
                    name = name,
                    arguments = argsStr,
                )
            }
        }
        return out
    }

    /** Akış sırasında veya kayıtta ham DSML / `<tool_call>` bloklarını ekrandan temizler. */
    fun stripMarkup(text: String): String {
        if (text.isEmpty()) return text
        var s = text
        if (DSML_MARKER_RX.containsMatchIn(s)) {
            s = DSML_BLOCK_RX.replace(s, "")
            val partial = DSML_MARKER_RX.find(s)
            if (partial != null) s = s.substring(0, partial.range.first)
        }
        if (s.contains("<tool_call>", ignoreCase = true)) {
            s = TOOL_CALL_XML_RX.replace(s, "")
            s = TOOL_CALL_OPEN_RX.replace(s, "")
        }
        return s.trimEnd()
    }
}
