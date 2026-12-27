package com.hermes.mobile.data.bots

import android.content.Context
import com.hermes.mobile.data.DiagLog
import com.hermes.mobile.data.SecretStore
import com.hermes.mobile.data.SharedHttp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import okhttp3.Request
import java.io.File
import java.util.concurrent.TimeUnit

/**
 * Bağımsız Open Bot model sağlayıcıları:
 * - Yerel (Spark / GX10)
 * - Google Gemini (Resmî AI Studio / OpenAI-uyumlu uç: `generativelanguage.googleapis.com/v1beta/openai`)
 * - Agnes AI (Resmî TokenPlan / OpenAI-uyumlu uç: `apihub.agnes-ai.com/v1`)
 * - xAI Grok (`api.x.ai/v1`)
 * - OpenAI (`api.openai.com/v1`)
 * - Özel OpenAI-uyumlu uç (Ollama, LM Studio, OpenRouter vb.)
 *
 * Tüm API anahtarları ve özel adresler yalnızca Tink AEAD [SecretStore] içinde şifreli saklanır;
 * kaynak koda, APK içine veya loglara asla yazılmaz.
 */
object OpenBotProviders {
    const val SPARK = "spark"
    const val HERMES_HUB = "hermes"
    const val GEMINI = "gemini"
    const val AGNES = "agnes"
    const val GROK = "grok"
    const val OPENAI = "openai"
    const val CUSTOM = "custom"

    private const val NAMESPACE = "open_bot_providers"

    data class Spec(
        val id: String,
        val title: String,
        val subtitle: String,
        val defaultBaseUrl: String,
        val defaultModel: String,
        val suggestedModels: List<String>,
        val needsKey: Boolean,
        val keyHint: String = "sk-...",
    )

    data class ProbeResult(
        val ok: Boolean,
        val models: List<String> = emptyList(),
        val message: String = "",
        val httpCode: Int = 0,
        val latencyMs: Long = 0L,
    )

    val ALL: List<Spec> = listOf(
        Spec(
            id = SPARK,
            title = "Yerel (Spark)",
            subtitle = "Evdeki yerel GX10 / OpenAI ucu — ücretsiz, buluta çıkmaz",
            defaultBaseUrl = "",
            defaultModel = "",
            suggestedModels = emptyList(),
            needsKey = false,
            keyHint = "",
        ),
        Spec(
            id = HERMES_HUB,
            title = "Hermes (Tüm Modeller)",
            subtitle = "Hermes hesabındaki tüm modeller: Gemini 4 Neon/Carbon, Agnes 3.0, Claude, Grok, GPT",
            defaultBaseUrl = "",
            defaultModel = "google-ai-ultra/gemini-4-neon",
            suggestedModels = listOf(
                "google-ai-ultra/gemini-4-neon",
                "google-ai-ultra/gemini-4-carbon",
                "google-ai-ultra/gemini-4-hydrogen",
                "agnes-tokenplan/agnes-3.0-flash",
                "agnes-tokenplan/agnes-2.5-flash",
                "anthropic/claude-sonnet-5-5",
                "xai-oauth/grok-4.7",
                "openai-codex/gpt-5.6-sol",
            ),
            needsKey = true,
            keyHint = "Hermes API anahtarı",
        ),
        Spec(
            id = GEMINI,
            title = "Google Gemini",
            subtitle = "generativelanguage.googleapis.com — Gemini 4 / 3.5 / 2.5 (Resmî API)",
            defaultBaseUrl = "https://generativelanguage.googleapis.com/v1beta/openai",
            defaultModel = "gemini-4-hydrogen",
            suggestedModels = listOf(
                "gemini-4-hydrogen",
                "gemini-3.5-flash-lite",
                "gemini-4-neon",
                "gemini-4-carbon",
                "gemini-3.5-flash",
                "gemini-2.5-pro",
            ),
            needsKey = true,
            keyHint = "AIza... (Google AI Studio)",
        ),
        Spec(
            id = AGNES,
            title = "Agnes AI",
            subtitle = "apihub.agnes-ai.com/v1 — Agnes 3.0 / 2.5 Flash & Pro (TokenPlan)",
            defaultBaseUrl = "https://apihub.agnes-ai.com/v1",
            defaultModel = "agnes-3.0-flash",
            suggestedModels = listOf(
                "agnes-3.0-flash",
                "agnes-2.5-flash",
                "agnes-3.0-pro",
                "agnes-2.5-pro",
                "agnes-2.0-flash",
            ),
            needsKey = true,
            keyHint = "cpk-... / agnes-... (Agnes API)",
        ),
        Spec(
            id = GROK,
            title = "xAI Grok",
            subtitle = "api.x.ai/v1 — Grok 4 / Grok 3 modelleri (BYOK)",
            defaultBaseUrl = "https://api.x.ai/v1",
            defaultModel = "grok-4",
            suggestedModels = listOf("grok-4", "grok-3", "grok-3-fast", "grok-3-mini"),
            needsKey = true,
            keyHint = "xai-...",
        ),
        Spec(
            id = OPENAI,
            title = "OpenAI (Dots / GPT)",
            subtitle = "api.openai.com/v1 — GPT / Dots sınıfı modeller (BYOK)",
            defaultBaseUrl = "https://api.openai.com/v1",
            defaultModel = "gpt-5-mini",
            suggestedModels = listOf("gpt-5-mini", "gpt-5.4", "o3", "gpt-4.1"),
            needsKey = true,
            keyHint = "sk-...",
        ),
        Spec(
            id = CUSTOM,
            title = "Özel OpenAI Ucu",
            subtitle = "Ollama, LM Studio, OpenRouter veya başka OpenAI-uyumlu uç",
            defaultBaseUrl = "",
            defaultModel = "",
            suggestedModels = emptyList(),
            needsKey = false,
            keyHint = "İsteğe bağlı API anahtarı",
        ),
    )

    fun spec(id: String?): Spec = ALL.firstOrNull { it.id == id?.trim()?.lowercase() } ?: ALL.first()

    fun isLocal(id: String?): Boolean = spec(id).id == SPARK

    fun shortTag(id: String?): String = when (spec(id).id) {
        HERMES_HUB -> "Hermes"
        GEMINI -> "Gemini"
        AGNES -> "Agnes"
        GROK -> "Grok"
        OPENAI -> "OpenAI"
        CUSTOM -> "Özel"
        else -> "Spark"
    }

    /** Botun o an seçili sağlayıcı + model + (varsa) son t/s hızını tek kompakt satırda özetler. */
    fun displayModelAndSpeed(
        bot: PhoneBot,
        node: LocalNode = LocalNode.Unknown,
        metric: BotMetric? = null,
        live: LiveTurn? = null,
    ): String {
        val modelRaw = when {
            live != null && live.model.isNotBlank() -> live.model
            bot.usesHermes -> bot.model.ifBlank { "Hermes varsayılan" }
            bot.localModel.isNotBlank() -> bot.localModel
            !isLocal(bot.openProvider) -> spec(bot.openProvider).defaultModel
            metric != null && metric.lastModel.isNotBlank() -> metric.lastModel
            node is LocalNode.Up && node.models.isNotEmpty() -> node.models.first()
            else -> "Otomatik"
        }
        val prefix = if (bot.usesHermes) "Hermes" else shortTag(bot.openProvider)
        val modelShort = BotPlaces.shortModel(modelRaw)
        val tps = when {
            live != null && live.tokensPerSec > 0.0 -> live.tokensPerSec
            metric != null && metric.lastTokensPerSec > 0.0 -> metric.lastTokensPerSec
            else -> 0.0
        }
        val spd = BotTelemetry.formatSpeed(tps)
        return buildString {
            append(prefix)
            if (modelShort.isNotBlank() && !modelShort.equals(prefix, ignoreCase = true)) {
                append(" · ").append(modelShort)
            }
            if (spd.isNotBlank()) append(" · ").append(spd)
            if (live != null && live.outputTokens > 0) append(" (${live.outputTokens} tok)")
        }
    }

    /**
     * `chat_template_kwargs` alanını yalnızca vLLM / yerel Spark ve Agnes API kabul eder;
     * Google Gemini, OpenAI ve Grok bu özel alanı reddedip HTTP 400 döner.
     */
    fun supportsChatTemplateKwargs(id: String?): Boolean = when (spec(id).id) {
        SPARK, AGNES -> true
        else -> false
    }

    fun hasApiKey(context: Context?, providerId: String): Boolean = loadApiKey(context, providerId).isNotBlank()

    fun loadApiKey(context: Context?, providerId: String): String {
        if (context == null) return ""
        val key = "key_${spec(providerId).id}"
        return runCatching { SecretStore.shared(context).getString(NAMESPACE, key).orEmpty() }.getOrDefault("")
    }

    fun saveApiKey(context: Context, providerId: String, apiKey: String) {
        val key = "key_${spec(providerId).id}"
        val clean = apiKey.trim()
        val store = SecretStore.shared(context)
        if (clean.isBlank()) store.remove(NAMESPACE, key) else store.putString(NAMESPACE, key, clean)
    }

    fun loadCustomBaseUrl(context: Context?): String {
        if (context == null) return ""
        return runCatching { SecretStore.shared(context).getString(NAMESPACE, "custom_base_url").orEmpty() }.getOrDefault("")
    }

    fun saveCustomBaseUrl(context: Context, url: String) {
        val clean = url.trim().trimEnd('/')
        val store = SecretStore.shared(context)
        if (clean.isBlank()) store.remove(NAMESPACE, "custom_base_url") else store.putString(NAMESPACE, "custom_base_url", clean)
    }

    /** Sağlayıcı için gerçek taban URL'i normalize eder (`/v1` veya `/openai` son ekini korur). */
    fun normalizeBaseUrl(raw: String): String {
        val clean = raw.trim().trimEnd('/')
        if (clean.isBlank()) return ""
        return when {
            clean.endsWith("/chat/completions", ignoreCase = true) -> clean.dropLast("/chat/completions".length)
            clean.endsWith("/v1", ignoreCase = true) -> clean
            clean.endsWith("/openai", ignoreCase = true) -> clean
            else -> "$clean/v1"
        }
    }

    /** `/models` JSON yanıtından okunabilir sohbet modeli listesini çıkarır (`models/` önekini temizler). */
    fun parseModelIds(rawJson: String, providerId: String): List<String> {
        val obj = runCatching { Json.parseToJsonElement(rawJson) as? JsonObject }.getOrNull() ?: return emptyList()
        val arr = obj["data"] as? JsonArray ?: return emptyList()
        val ids = arr.mapNotNull { el ->
            val id = ((el as? JsonObject)?.get("id") as? JsonPrimitive)?.contentOrNull?.trim().orEmpty()
            if (id.isBlank()) null else id.removePrefix("models/")
        }
        return if (spec(providerId).id == GEMINI) {
            ids.filter { id ->
                val low = id.lowercase()
                ("gemini" in low || "gemma" in low) &&
                    "embed" !in low && "tts" !in low && "image" !in low && "audio" !in low && "transcribe" !in low && "live" !in low
            }.distinct()
        } else {
            ids.filterNot { id ->
                val low = id.lowercase()
                "embed" in low || "image" in low || "video" in low
            }.distinct()
        }
    }

    /** Sağlayıcı anahtarını ve canlı model listesini gerçek HTTP `GET /models` çağrısıyla doğrular. */
    suspend fun testConnectionAndModels(
        providerId: String,
        apiKey: String,
        customBaseUrl: String = "",
    ): ProbeResult = withContext(Dispatchers.IO) {
        val sp = spec(providerId)
        val base = when (sp.id) {
            SPARK -> return@withContext ProbeResult(false, message = "Yerel Spark için bağlantı otomatik yoklanır.")
            CUSTOM -> normalizeBaseUrl(customBaseUrl)
            else -> sp.defaultBaseUrl
        }
        if (base.isBlank()) return@withContext ProbeResult(false, message = "Özel uç adresi boş.")
        val token = apiKey.trim()
        if (sp.needsKey && token.isBlank()) {
            return@withContext ProbeResult(false, message = "${sp.title} API anahtarı boş.")
        }
        val t0 = System.nanoTime()
        val client = SharedHttp.client.newBuilder()
            .connectTimeout(8, TimeUnit.SECONDS)
            .readTimeout(12, TimeUnit.SECONDS)
            .callTimeout(15, TimeUnit.SECONDS)
            .build()
        val req = Request.Builder()
            .url("$base/models")
            .apply { if (token.isNotBlank()) header("Authorization", "Bearer $token") }
            .header("Accept", "application/json")
            .get()
            .build()
        try {
            client.newCall(req).execute().use { res ->
                val ms = (System.nanoTime() - t0) / 1_000_000
                val body = res.body?.string().orEmpty()
                if (!res.isSuccessful) {
                    val hint = when (res.code) {
                        401, 403 -> "Anahtar geçersiz veya yetkisiz (HTTP ${res.code})."
                        402 -> "Hesap kredisi/bakiyesi tükenmiş (HTTP 402)."
                        429 -> "Kota/hız sınırına ulaşıldı (HTTP 429)."
                        else -> "Sunucu HTTP ${res.code} döndü."
                    }
                    return@withContext ProbeResult(false, message = hint, httpCode = res.code, latencyMs = ms)
                }
                val models = parseModelIds(body, sp.id)
                val msg = if (models.isNotEmpty()) {
                    "✓ ${sp.title} bağlı · ${models.size} model (${ms} ms)"
                } else {
                    "✓ ${sp.title} bağlı (${ms} ms)"
                }
                ProbeResult(ok = true, models = models, message = msg, httpCode = res.code, latencyMs = ms)
            }
        } catch (e: Exception) {
            ProbeResult(false, message = "Bağlantı hatası: ${e.message?.take(120) ?: e.javaClass.simpleName}")
        }
    }

    /**
     * Yalnız uygulamanın özel iç deposundaki (`files/phone-bots/.provider-seed.json`) tek seferlik
     * anahtar dosyasını Tink AEAD [SecretStore]'a aktarır ve kaynak dosyayı derhâl siler.
     * Anahtarlar asla APK, Git veya dış depolamada tutulmaz.
     */
    @Synchronized
    fun ingestPrivateSeedIfPresent(context: Context): Int {
        val seedFile = File(File(context.filesDir, "phone-bots"), ".provider-seed.json")
        if (!seedFile.exists()) return 0
        var imported = 0
        try {
            val root = Json.parseToJsonElement(seedFile.readText()) as? JsonObject ?: return 0
            for (providerId in listOf(HERMES_HUB, GEMINI, AGNES, GROK, OPENAI, CUSTOM)) {
                val v = (root[providerId] as? JsonPrimitive)?.contentOrNull?.trim().orEmpty()
                if (v.isNotBlank()) {
                    saveApiKey(context, providerId, v)
                    imported++
                }
            }
            val customUrl = (root["custom_base_url"] as? JsonPrimitive)?.contentOrNull?.trim().orEmpty()
            if (customUrl.isNotBlank()) saveCustomBaseUrl(context, customUrl)
            if (imported > 0) DiagLog.i("bots", "$imported sağlayıcı anahtarı Tink kasasına aktarıldı")
        } catch (e: Exception) {
            DiagLog.w("bots", "sağlayıcı aktarım dosyası okunamadı: ${e.javaClass.simpleName}")
        } finally {
            runCatching { seedFile.delete() }
        }
        return imported
    }
}
