package com.hermes.mobile.data.bots

import android.content.Context
import com.hermes.mobile.data.FeedRepository
import com.hermes.mobile.data.HermesClient
import com.hermes.mobile.data.ServerProfileStore
import com.hermes.mobile.data.SharedHttp
import com.hermes.mobile.data.bots.rules.RulePrompts
import com.hermes.mobile.data.isPrivateHost
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException
import java.util.concurrent.TimeUnit

/**
 * 🛡️ Bağımsız Bot Harness (2. Göz & 2. Beyin Yürütme Çerçevesi):
 *
 * Hermes (1. Beyin — Mac Süper Güç + 62 MCP) ile telefon botlarının (2. Göz & 2. Beyin)
 * birbirinden bağımsız çalışıp birbirini denetleyebilmesini ve görev devredebilmesini sağlar:
 *
 * 1. **Pre-Turn Grounding (`buildGroundingContext`):** Bot turu başlamadan önce 2. Beyin kasasını
 *    (`BotSecondBrain`) güven eşiğiyle tarar; yalnız emin olduğu notları kaynak dosya adıyla ekler.
 * 2. **2. Göz Denetimi (`inspectHermesSessions`):** Mac Mini Hermes'in son oturumlarını ve son
 *    üretilen yanıtlarını salt-okunur çeker; telefon botu Hermes'in işindeki çelişki/eksikleri yakalar.
 * 3. **Bot → Hermes Görev Devri (`dispatchToHermes`):** Telefondaki CEO / yetkili bot, ağır Mac
 *    işlerini (kod, RaporPro 4, 62 MCP, uzun araştırma) Mac Mini Hermes API (`:8646`) üzerinden
 *    Hermes'e devredip sonucunu alır ve 2. Göz süzgecinden geçirir.
 * 4. **Post-Turn Kalite İzleme (`evaluateOutput`):** Çıktı kesilmesi, ham araç sızıntısı ve boş yanıt
 *    kusurlarını ölçer.
 */
internal object BotHarness {
    private val JSON_MEDIA = "application/json; charset=utf-8".toMediaType()

    data class QualityAudit(
        val ok: Boolean,
        val notes: List<String> = emptyList(),
    )

    /** 1. Pre-Turn Grounding: yalnız yüksek güvenli 2. Beyin notlarını döndürür. */
    fun buildGroundingContext(userQuery: String): String {
        if (userQuery.trim().length < 4) return ""
        return BotSecondBrain.groundingBlockFor(userQuery, limit = 3)
    }

    /** 4. Post-Turn Kalite Denetimi: boş, yarıda kesilmiş veya ham etiket sızmış çıktıları işaretler. */
    fun evaluateOutput(answer: String): QualityAudit {
        val clean = answer.trim()
        val notes = ArrayList<String>()
        if (clean.isBlank()) notes += "boş yanıt"
        if (clean.contains("<tool_call>", true) || clean.contains("<｜DSML｜", true)) notes += "ham araç etiketi sızıntısı"
        if (BotPoolRunner.looksTruncated(clean)) notes += "kelime ortasında kesilme riski"
        return QualityAudit(ok = notes.isEmpty(), notes = notes)
    }

    /** 2. 2. Göz Aracı: Mac Mini Hermes'in son oturumlarını ve son yanıtını salt-okunur incele. */
    suspend fun inspectHermesSessions(
        context: Context?,
        query: String,
        limit: Int = 6,
        onStatus: (String) -> Unit,
    ): OpenBotTools.ExecutionResult {
        if (context == null) return OpenBotTools.ExecutionResult("Hermes 2. Göz", false, "Sunucu bağlantısı bu ortamda hazır değil.")
        val profile = runCatching { ServerProfileStore(context).active() }.getOrNull()
            ?: return OpenBotTools.ExecutionResult("Hermes 2. Göz", false, "Aktif Hermes sunucu profili bulunamadı.")
        onStatus("👁️ 2. Göz: Hermes oturumları okunuyor…")
        return try {
            val client = HermesClient(profile)
            val sessions = client.sessions()
            val q = query.trim().lowercase()
            val filtered = if (q.isBlank()) sessions.take(limit.coerceIn(1, 12))
            else sessions.filter { s ->
                s.title.orEmpty().lowercase().contains(q) || s.id.lowercase().contains(q) || s.model.orEmpty().lowercase().contains(q)
            }.take(limit.coerceIn(1, 12))

            if (filtered.isEmpty()) {
                return OpenBotTools.ExecutionResult("Hermes 2. Göz", true, "Eşleşen Hermes oturumu bulunamadı (sorgu: '$query').")
            }

            // En güncel (veya sorguyla eşleşen ilk) oturumun son 4 mesajını 2. Göz denetimi için çek.
            val top = filtered.first()
            val topMessages = runCatching { client.sessionMessages(top.id) }.getOrDefault(emptyList()).takeLast(4)

            val out = buildString {
                append("[👁️ HERMES 2. GÖZ İNCELEMESİ — ").append(filtered.size).append(" oturum]\n")
                filtered.forEachIndexed { i, s ->
                    append("${i + 1}. **").append(s.title.orEmpty().ifBlank { s.id }).append("** (id=`").append(s.id).append('`')
                    if (!s.model.isNullOrBlank()) append(" · model: ").append(s.model)
                    append(")\n")
                }
                if (topMessages.isNotEmpty()) {
                    append("\n### En Güncel Oturumun Son Mesajları (`").append(top.id).append("`)\n")
                    topMessages.forEach { m ->
                        val who = if (m.role.equals("user", true)) "Kullanıcı" else "Hermes"
                        append("- **").append(who).append("**: ")
                            .append(OpenBotImporter.redactSecrets(m.content.orEmpty()).replace(Regex("\\s+"), " ").take(750))
                            .append('\n')
                    }
                }
                append("\n2. Göz Görevi: Hermes'in yukarıdaki çıktısındaki eksik, çelişki, doğrulanmamış sayı veya 2. Beyin notlarıyla uyuşmayan noktaları net belirt.")
            }.trim()
            OpenBotTools.ExecutionResult("2. Göz: ${filtered.size} Hermes oturumu incelendi", true, RulePrompts.wrap(out))
        } catch (e: Exception) {
            OpenBotTools.ExecutionResult("Hermes 2. Göz", false, "Hermes oturumları okunamadı: ${e.message?.take(160) ?: e.javaClass.simpleName}")
        }
    }

    /**
     * 3. Bot → Hermes Görev Devri: Telefondaki CEO / Open Bot ağır işi Mac Mini Hermes'e gönderir,
     * sonucu alır ve telefon tarafında 2. Göz denetimine hazır hâle getirir.
     */
    suspend fun dispatchToHermes(
        context: Context?,
        fromBot: PhoneBot,
        task: String,
        modelOverride: String = "",
        targetSessionId: String = "",
        onStatus: (String) -> Unit,
    ): OpenBotTools.ExecutionResult = withContext(Dispatchers.IO) {
        val cleanTask = task.trim()
        if (cleanTask.isBlank()) return@withContext OpenBotTools.ExecutionResult("Hermes görev devri", false, "Gönderilecek görev metni boş.")
        if (context == null) return@withContext OpenBotTools.ExecutionResult("Hermes görev devri", false, "Sunucu bağlantısı bu ortamda hazır değil.")

        val apiKey = OpenBotProviders.loadApiKey(context, OpenBotProviders.HERMES_HUB)
        if (apiKey.isBlank()) {
            return@withContext OpenBotTools.ExecutionResult(
                "Hermes görev devri",
                false,
                "Hermes API anahtarı kayıtlı değil. Bot Düzenle → Hermes (Tüm Modeller) alanından ekle.",
            )
        }
        val base = resolveHermesApiBase(context)
        if (base.isBlank()) {
            return@withContext OpenBotTools.ExecutionResult("Hermes görev devri", false, "Hermes sunucu adresi bulunamadı (ev ağı veya profil ayarını kontrol et).")
        }

        val chosenModel = modelOverride.trim().ifBlank { "hermes-agent" }
        onStatus("🚀 ${fromBot.name} → Hermes'e isteğe bağlı görev gönderiyor ($chosenModel)…")

        val bodyJson = buildJsonObject {
            put("model", chosenModel)
            put("stream", false)
            putJsonArray("messages") {
                addJsonObject {
                    put("role", "system")
                    put("content", "Bu görev kullanıcının açık onayıyla telefonundaki bağımsız '${fromBot.name}' (2. Göz / 2. Beyin) botu tarafından iletildi. Net, kanıtlı ve kısa Türkçe sonuç döndür.")
                }
                addJsonObject {
                    put("role", "user")
                    put("content", cleanTask.take(8_000))
                }
            }
        }.toString()

        val client = SharedHttp.client.newBuilder()
            .connectTimeout(10, TimeUnit.SECONDS)
            .readTimeout(150, TimeUnit.SECONDS)
            .callTimeout(180, TimeUnit.SECONDS)
            .build()
        val req = Request.Builder()
            .url("$base/chat/completions")
            .header("Authorization", "Bearer $apiKey")
            .header("Content-Type", "application/json")
            .header("X-Hermes-Peer-Principal", "mobile-bot:${fromBot.id}")
            .apply {
                val sid = targetSessionId.trim()
                if (sid.isNotBlank()) header("X-Hermes-Session-Id", sid)
                else header("X-Hermes-Session-Key", "mobile-bot-dispatch:${fromBot.id}")
            }
            .post(bodyJson.toRequestBody(JSON_MEDIA))
            .build()

        try {
            val t0 = System.currentTimeMillis()
            client.newCall(req).execute().use { res ->
                val raw = res.body?.string().orEmpty()
                if (!res.isSuccessful) {
                    throw IOException("Hermes HTTP ${res.code}: ${raw.take(180)}")
                }
                val parsed = Json.parseToJsonElement(raw) as? JsonObject
                val usedModel = (parsed?.get("model") as? JsonPrimitive)?.contentOrNull.orEmpty().ifBlank { chosenModel }
                val choices = parsed?.get("choices") as? JsonArray
                val firstMsg = (choices?.firstOrNull() as? JsonObject)?.get("message") as? JsonObject
                val content = (firstMsg?.get("content") as? JsonPrimitive)?.contentOrNull.orEmpty().trim()
                val sec = ((System.currentTimeMillis() - t0) / 1000.0)
                if (content.isBlank()) {
                    return@withContext OpenBotTools.ExecutionResult("Hermes görevi (boş yanıt)", false, "Hermes görevi çalıştırdı ancak boş metin döndürdü.")
                }
                val formatted = buildString {
                    append("[🚀 HERMES GÖREV SONUCU · model: ").append(usedModel)
                        .append(" · ").append(String.format(java.util.Locale.US, "%.1f sn", sec)).append("]\n\n")
                    append(content.take(5_000))
                }
                OpenBotTools.ExecutionResult("Hermes görevi tamamlandı ($usedModel)", true, RulePrompts.wrap(formatted))
            }
        } catch (e: Exception) {
            OpenBotTools.ExecutionResult("Hermes görev devri", false, "Hermes'e ulaşılamadı: ${e.message?.take(180) ?: e.javaClass.simpleName}")
        }
    }

    private fun resolveHermesApiBase(context: Context): String {
        val profile = runCatching { ServerProfileStore(context).active() }.getOrNull() ?: return ""
        val hosts = buildList {
            profile.activeUrl?.let(::add)
            addAll(profile.candidates)
        }
        for (h in hosts) {
            val host = runCatching { java.net.URI(h.trim()).host }.getOrNull() ?: continue
            if (isPrivateHost(host)) return "http://$host:8646/v1"
        }
        val remote = FeedRepository.resolveBaseUrl(profile)?.trimEnd('/').orEmpty()
        return if (remote.isNotBlank()) "$remote/hermes-v1" else ""
    }
}
