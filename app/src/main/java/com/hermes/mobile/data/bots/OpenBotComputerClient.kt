package com.hermes.mobile.data.bots

import android.content.Context
import com.hermes.mobile.data.SecretStore
import com.hermes.mobile.data.SharedHttp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException
import java.util.concurrent.TimeUnit

/**
 * Bağımsız Open Bot Bilgisayar Kullanımı (Computer Use) istemcisi.
 *
 * Adres ve gizli anahtar yalnızca Tink AEAD [SecretStore] içinde tutulur; düz dosyaya yazılmaz.
 * Win11/Mac üzerindeki Open Bot Computer köprüsüne (`/openbot/computer`) bağlanır.
 */
object OpenBotComputerClient {
    private const val NAMESPACE = "open_bot_computer"
    private const val KEY_URL = "endpoint_url"
    private const val KEY_TOKEN = "bearer_token"
    private val JSON_MEDIA = "application/json; charset=utf-8".toMediaType()

    private val http by lazy {
        SharedHttp.client.newBuilder()
            .connectTimeout(10, TimeUnit.SECONDS)
            .readTimeout(180, TimeUnit.SECONDS)
            .callTimeout(200, TimeUnit.SECONDS)
            .build()
    }

    /** Kullanıcının yapıştırdığı `/mcp` veya kök kapı adresini `/openbot/computer` ucuna çevirir. */
    fun normalizeEndpoint(rawUrl: String): String {
        val clean = rawUrl.trim().trimEnd('/')
        if (clean.isBlank()) return ""
        return when {
            clean.endsWith("/openbot/computer", ignoreCase = true) -> clean
            clean.endsWith("/mcp", ignoreCase = true) -> clean.dropLast(4) + "/openbot/computer"
            clean.endsWith("/health", ignoreCase = true) -> clean.dropLast(7) + "/openbot/computer"
            else -> "$clean/openbot/computer"
        }
    }

    fun loadEndpoint(context: Context): String =
        runCatching { SecretStore.shared(context).getString(NAMESPACE, KEY_URL).orEmpty() }.getOrDefault("")

    fun loadToken(context: Context): String =
        runCatching { SecretStore.shared(context).getString(NAMESPACE, KEY_TOKEN).orEmpty() }.getOrDefault("")

    fun saveConfig(context: Context, rawUrl: String, token: String = "") {
        val store = SecretStore.shared(context)
        val norm = normalizeEndpoint(rawUrl)
        if (norm.isBlank()) store.remove(NAMESPACE, KEY_URL) else store.putString(NAMESPACE, KEY_URL, norm)
        val cleanToken = token.trim()
        if (cleanToken.isBlank()) store.remove(NAMESPACE, KEY_TOKEN) else store.putString(NAMESPACE, KEY_TOKEN, cleanToken)
    }

    fun isConfigured(context: Context?): Boolean = context != null && loadEndpoint(context).isNotBlank()

    suspend fun execute(
        context: Context?,
        target: String,
        action: String,
        command: String = "",
        path: String = "",
        url: String = "",
    ): String = withContext(Dispatchers.IO) {
        if (context == null) throw IOException("Bilgisayar köprüsü bağlamı hazır değil.")
        val endpoint = loadEndpoint(context)
        if (endpoint.isBlank()) {
            throw IOException("Bilgisayar köprüsü adresi ayarlı değil. Botu düzenle → Bilgisayar Kullanımı alanına köprü adresini yapıştır.")
        }
        val token = loadToken(context)
        val body = buildJsonObject {
            put("target", target.trim().lowercase().ifBlank { "win11" })
            put("action", action.trim().lowercase().ifBlank { "status" })
            if (command.isNotBlank()) put("command", command.trim().take(2000))
            if (path.isNotBlank()) put("path", path.trim().take(600))
            if (url.isNotBlank()) put("url", url.trim().take(1000))
        }.toString()

        val req = Request.Builder()
            .url(endpoint)
            .header("Accept", "application/json")
            .apply {
                if (token.isNotBlank()) header("Authorization", "Bearer $token")
            }
            .post(body.toRequestBody(JSON_MEDIA))
            .build()

        http.newCall(req).execute().use { res ->
            val raw = res.body?.string().orEmpty()
            if (!res.isSuccessful) {
                val errMsg = runCatching {
                    (Json.parseToJsonElement(raw) as? JsonObject)?.get("error")?.let { (it as? JsonPrimitive)?.contentOrNull }
                }.getOrNull()
                throw IOException(errMsg?.ifBlank { null } ?: "Bilgisayar köprüsü HTTP ${res.code} döndü.")
            }
            val obj = runCatching { Json.parseToJsonElement(raw) as? JsonObject }.getOrNull()
            val out = (obj?.get("output") as? JsonPrimitive)?.contentOrNull
                ?: (obj?.get("result") as? JsonPrimitive)?.contentOrNull
                ?: raw
            out.trim().take(5000).ifBlank { "(boş çıktı)" }
        }
    }
}
