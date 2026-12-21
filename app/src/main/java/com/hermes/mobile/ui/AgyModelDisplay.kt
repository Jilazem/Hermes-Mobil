package com.hermes.mobile.ui

import java.util.Locale

/**
 * Antigravity (AGY) tarzı model adı, sağlayıcı etiketi, düşünme kademesi ve hata metni
 * biçimlendiricisi (saf Kotlin — birim testli, Compose bağımlılığı yok).
 */
object AgyModelDisplay {

    private val UPPER_TOKENS = setOf("gpt", "ai", "pro", "max", "mini", "api", "oss", "vl", "hd", "r1", "v2", "v3", "v4", "v5")
    private val QUANT_SUFFIX = Regex("""[-_](?:nvfp4|fp8|fp16|bf16|int4|int8|awq|gptq|gguf|q4_k_m|q8_0)$""", RegexOption.IGNORE_CASE)
    private val DATE_TAG_SUFFIX = Regex("""-(?:20\d{6}|\d{4})$""")

    /**
     * Ham model kimliğini AGY arayüzündeki gibi temiz, okunabilir kısa ada çevirir:
     * - `gemini-4-neon` → `Gemini 4 Neon`
     * - `DeepSeek-V4.1-Flash-1214` → `DeepSeek V4.1 Flash`
     * - `openai/gpt-5.6-luna` → `GPT-5.6 Luna`
     * - `qwen4-35b-a3b` → `Qwen 4 35B`
     * - `claude-opus-5-5` → `Claude Opus 5.5`
     * - `/home/user/models/hf/Laguna-S-2.1-NVFP4` → `Laguna-S 2.1`
     */
    fun formatModelName(rawModel: String?): String {
        val raw = rawModel?.trim().orEmpty()
        if (raw.isEmpty()) return ""

        // Dosya yolu veya org/model önekini sadeleştir
        var core = raw.substringAfterLast('/').substringBefore(':').trim()
        if (core.isEmpty()) core = raw

        // Bilinen AGY / Hermes popüler modelleri için net biçim
        val lower = core.lowercase(Locale.ROOT)
        when {
            lower == "gemini-4-neon" -> return "Gemini 4 Neon"
            lower == "gemini-4-carbon" -> return "Gemini 4 Carbon"
            lower == "gemini-4-hydrogen" -> return "Gemini 4 Hydrogen"
            lower == "gemini-4-argon" -> return "Gemini 4 Argon"
            lower == "qwen4-35b-a3b" -> return "Qwen 4 35B"
            lower == "spark-birlesik" -> return "Spark Birleşik"
            lower == "yerel" -> return "Yerel Varsayılan"
        }

        // Quantization (-NVFP4) ve 4 haneli sürüm tarihi (-1214) eklerini temizle
        core = core.replace(QUANT_SUFFIX, "")
        if (core.length > 10) {
            core = core.replace(DATE_TAG_SUFFIX, "")
        }

        // Claude sürüm numaraları: claude-opus-5-5 -> Claude Opus 5.5, claude-fable-5-2 -> Claude Fable 5.2
        val claudeMatch = Regex("""^claude[-_]([a-z]+)[-_](\d+)[-_](\d+)(?:[-_](.+))?$""", RegexOption.IGNORE_CASE).matchEntire(core)
        if (claudeMatch != null) {
            val tier = claudeMatch.groupValues[1].replaceFirstChar { it.uppercase(Locale.ROOT) }
            val maj = claudeMatch.groupValues[2]
            val min = claudeMatch.groupValues[3]
            val tail = claudeMatch.groupValues[4].takeIf { it.isNotBlank() }?.let { " ${titleTokens(it)}" }.orEmpty()
            return "Claude $tier $maj.$min$tail"
        }

        // GPT sürüm numaraları: gpt-5.6-luna -> GPT-5.6 Luna, gpt-5-mini -> GPT-5 Mini
        val gptMatch = Regex("""^gpt[-_](\d+(?:\.\d+)?)(?:[-_](.+))?$""", RegexOption.IGNORE_CASE).matchEntire(core)
        if (gptMatch != null) {
            val ver = gptMatch.groupValues[1]
            val tail = gptMatch.groupValues[2].takeIf { it.isNotBlank() }?.let { " ${titleTokens(it)}" }.orEmpty()
            return "GPT-$ver$tail"
        }

        // DeepSeek V4.1 Flash vb.
        if (lower.startsWith("deepseek")) {
            val rest = core.removePrefix("DeepSeek").removePrefix("deepseek").trimStart('-', '_')
            return if (rest.isBlank()) "DeepSeek" else "DeepSeek ${titleTokens(rest)}"
        }

        // Laguna-S-2.1 gibi tireli adları koru
        val lagunaMatch = Regex("""^laguna[-_]s[-_](\d+(?:\.\d+)?)$""", RegexOption.IGNORE_CASE).matchEntire(core)
        if (lagunaMatch != null) {
            return "Laguna-S ${lagunaMatch.groupValues[1]}"
        }

        return titleTokens(core)
    }

    private fun titleTokens(input: String): String {
        val parts = input.split('-', '_', ' ').filter { it.isNotBlank() }
        if (parts.isEmpty()) return input
        return parts.joinToString(" ") { token ->
            val low = token.lowercase(Locale.ROOT)
            when {
                low in UPPER_TOKENS -> low.uppercase(Locale.ROOT)
                Regex("""^v\d+(\.\d+)*$""", RegexOption.IGNORE_CASE).matches(token) -> "V" + token.substring(1)
                Regex("""^\d+[bmk]$""", RegexOption.IGNORE_CASE).matches(token) -> token.uppercase(Locale.ROOT)
                Regex("""^a\d+b$""", RegexOption.IGNORE_CASE).matches(token) -> token.uppercase(Locale.ROOT)
                token.any { it.isUpperCase() } && token.any { it.isLowerCase() } -> token
                else -> low.replaceFirstChar { it.uppercase(Locale.ROOT) }
            }
        }
    }

    /** Sağlayıcı slug ve uzun sunucu adını AGY çipinde temiz, kısa marka adına çevirir. */
    fun formatProviderName(slug: String?, serverName: String? = null): String {
        val s = slug?.trim()?.lowercase(Locale.ROOT).orEmpty()
        return when {
            s == "google-ai-ultra" -> "Google Ultra"
            s == "gemini" || s == "google" || s == "google-ai-studio" -> "Google Gemini"
            s == "antigravity" || s == "agy" -> "Antigravity"
            s == "node-local-models" || s == "hermesyerel" -> "Yerel GX10"
            s == "qwen4-spark" -> "Qwen4 Spark"
            s == "spark-birlesik" -> "Spark Birleşik"
            s == "custom" -> "Yerel / Özel"
            s == "ollama" -> "Ollama"
            s == "lmstudio" || s == "lm-studio" -> "LM Studio"
            s == "anthropic" -> "Anthropic"
            s == "openai" -> "OpenAI"
            s == "openai-codex" -> "OpenAI Codex"
            s == "nous" || s == "nous-portal" -> "Nous Portal"
            s == "agnes" || s == "agnes-ai" -> "Agnes AI"
            s == "xai" || s == "grok" -> "xAI Grok"
            s == "deepseek" -> "DeepSeek"
            s == "openrouter" -> "OpenRouter"
            s == "cli-bridge" -> "CLI Köprüsü"
            !serverName.isNullOrBlank() -> serverName
                .replace(Regex("""^[📁🔌🤖⚡\s]+"""), "")
                .substringBefore('(')
                .trim()
                .take(22)
                .ifBlank { slug.orEmpty() }
            s.isNotBlank() -> titleTokens(s)
            else -> ""
        }
    }

    fun isLocalProvider(slug: String?, model: String? = null): Boolean {
        val s = slug?.trim()?.lowercase(Locale.ROOT).orEmpty()
        val m = model?.trim()?.lowercase(Locale.ROOT).orEmpty()
        return s in setOf("node-local-models", "qwen4-spark", "local", "custom", "ollama", "lmstudio", "lm-studio", "hermesyerel", "laguna-local-2") ||
            "local" in s ||
            m.startsWith("/home/") ||
            m.startsWith("/volumes/")
    }

    /** Üst çubuk ve composer AGY çipi için kısa düşünme etiketi. */
    fun compactEffortBadge(level: String?, en: Boolean = false): String? = when (level?.trim()?.lowercase(Locale.ROOT)) {
        "none", "off" -> if (en) "Off" else "Kapalı"
        "low", "minimal" -> if (en) "Low" else "Düşük"
        "medium", "med" -> if (en) "Med" else "Orta"
        "high" -> if (en) "High" else "Yüksek"
        "xhigh", "max" -> if (en) "Max" else "Maks"
        else -> null
    }

    /** Sunucu model değiştirme hata kodlarını anlaşılır Türkçe/İngilizce açıklamaya çevirir. */
    fun friendlySwitchError(
        rawError: String?,
        provider: String,
        model: String,
        en: Boolean = false,
    ): String {
        val msg = rawError?.trim().orEmpty()
        val low = msg.lowercase(Locale.ROOT)
        val prettyModel = formatModelName(model).ifBlank { model }
        return when {
            "unknown_execution" in low -> if (en) {
                "Previous interrupted turn blocked switching on this session. Retry or open a fresh chat."
            } else {
                "Bu oturumda yarım kalmış eski bir işlem model değişimini engelledi. Tekrar deneyin veya yeni sohbet açın."
            }
            "provider_reauth_required" in low -> if (en) {
                "Provider '$provider' needs re-authentication on the Mac server."
            } else {
                "'${formatProviderName(provider)}' sağlayıcısının oturumu Mac sunucusunda yenilenmeli."
            }
            "model_resolution_failed" in low -> if (en) {
                "Server could not resolve $prettyModel ($provider). Check API key or local node status."
            } else {
                "Sunucu $prettyModel (${formatProviderName(provider)}) modeline erişemedi; yerel düğüm veya API anahtarını kontrol edin."
            }
            "session_busy" in low -> if (en) {
                "$prettyModel queued — it will apply right after the current reply."
            } else {
                "$prettyModel sıraya alındı — mevcut yanıt bitince otomatik uygulanacak."
            }
            "revision_conflict" in low || "stale_generation" in low -> if (en) {
                "Session updated while switching model; tap again to apply $prettyModel."
            } else {
                "Oturum aynı anda güncellendi; $prettyModel için tekrar dokunun."
            }
            "gateway" in low && ("bağlı değil" in low || "disconnected" in low || "timed out" in low) -> if (en) {
                "Connection to Hermes server dropped; reconnect and pick $prettyModel again."
            } else {
                "Hermes sunucu bağlantısı kesildi; bağlanınca $prettyModel seçimini tekrarlayın."
            }
            msg.isNotBlank() -> if (en) "Could not switch to $prettyModel: $msg" else "$prettyModel seçilemedi: $msg"
            else -> if (en) "Could not switch to $prettyModel" else "$prettyModel seçilemedi"
        }
    }
}
