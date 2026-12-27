package com.hermes.mobile.data

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.decodeFromJsonElement
import kotlinx.serialization.json.JsonElement
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.RequestBody.Companion.asRequestBody
import java.io.IOException
import java.util.concurrent.TimeUnit

/**
 * Hermes dashboard REST istemcisi.
 *
 * Kimlik doğrulama, Hermes Desktop'ın kullandığı sözleşmenin aynısı:
 * her isteğe `X-Hermes-Session-Token: <token>` başlığı eklenir
 * (bkz. ~/.hermes/CANONICAL-PORTS.lock.md). Token asla loglanmaz.
 */
class HermesClient(
    private val profile: ServerProfile,
    httpOverride: OkHttpClient? = null,
) {

    private val json = Json { ignoreUnknownKeys = true; isLenient = true }

    private val http = httpOverride ?: SharedHttp.client.newBuilder()
        .connectTimeout(8, TimeUnit.SECONDS)
        .readTimeout(20, TimeUnit.SECONDS)
        .callTimeout(30, TimeUnit.SECONDS)
        .retryOnConnectionFailure(true)
        .build()

    /**
     * Denenecek adresler: son çalışan önce, sonra kalanlar — **ama artık
     * sağlık süzgecinden geçerek**.
     *
     * Tur-10 (F3): eskiden her istek tüm adayları deniyordu; ölü LAN adresi
     * (`192.168.1.20`, `192.168.1.20`) yüzünden saha logunda 140 kez
     * "unreachable" + her seferinde 8 sn bekleme vardı. Artık art arda
     * başarısız olan adres [AddressHealth] tarafından kısa süre devre dışı
     * bırakılıyor ve deneme **tek sağlıklı adres** üzerinden yapılıyor.
     * Kullanıcı adresleri silinmez — yalnızca akıllı sıralama.
     */
    private fun urlOrder(): List<String> {
        val plan = AddressHealth.plan(profile.id, profile.candidates, profile.activeUrl)
        if (plan.isEmpty()) {
            DiagLog.w("http", "denenecek adres yok - profil adresleri bos")
        } else if (plan.size == 1 && profile.candidates.size > 1) {
            DiagLog.d("http", "tek saglikli adres secildi: ${plan.first()} (atlanan: ${profile.candidates.size - 1})")
        }
        return plan
    }

    /** Başarısız adresi işaretler ve nedeni okunur biçimde kaydeder. */
    private fun noteUnreachable(path: String, base: String, e: IOException) {
        val st = AddressHealth.noteFailure(profile.id, base, e.message)
        DiagLog.w(
            "http",
            "GET $path · $base unreachable (${st.failures}. kez - ${AddressHealth.cooldownMs(st.failures) / 1000}sn devre disi): ${e.message}",
        )
    }

    private fun request(base: String, path: String): Request.Builder =
        Request.Builder()
            .url(base + path)
            .header(SESSION_HEADER, profile.token)
            .header("Accept", "application/json")

    private suspend fun getRaw(path: String): String = withContext(Dispatchers.IO) {
        var lastError: Exception? = null
        var busyError: HermesApiException? = null
        for (base in urlOrder()) {
            try {
                http.newCall(request(base, path).get().build()).execute().use { res ->
                    val body = res.body?.string().orEmpty()
                    // HTTP hatası adresin yanlış olduğu anlamına gelmez (401 gibi) —
                    // ulaşabildiysek bu adres çalışıyordur, diğerini denemeye gerek yok.
                    if (res.isSuccessful) AddressHealth.noteSuccess(profile.id, base)
                    ServerProfile.remember(profile.id, base)
                    if (!res.isSuccessful) {
                        DiagLog.w("http", "GET $path -> ${res.code} · ${body.take(160)}")
                        throw HermesApiException(res.code, path, body.take(300))
                    }
                    return@withContext body
                }
            } catch (e: HermesApiException) {
                // K16: doygunluk (429/502/503) adresin ölü olduğu anlamına gelmez —
                // patron beklemesin: sıradaki (uzak) adrese düş, AddressHealth'i
                // zehirleme. Diğer kodlar (401/404/500) eskisi gibi anında fırlar.
                if (!e.isBusy) throw e
                DiagLog.w("http", "GET $path · $base YOGUN (${e.code}) — siradaki adres deneniyor")
                busyError = e
            } catch (e: IOException) {
                // Hangi adresin denendiğini bilmek şart: LAN mı uzak mı
                // düştüğünü ayırt etmenin başka yolu yok.
                noteUnreachable(path, base, e)
                lastError = e
            }
        }
        // Tüm adresler YOĞUN döndüyse sunucu ulaşılabilir demektir — profil
        // adresini unutma, "yoğunluk" hatasını olduğu gibi yukarı taşı.
        busyError?.let {
            DiagLog.e("http", "GET $path - tüm adresler yogun (${it.code})")
            throw it
        }
        ServerProfile.forget(profile.id)
        DiagLog.e("http", "GET $path - no address reachable")
        throw lastError ?: IOException("Ulaşılabilir adres yok")
    }

    private suspend fun putRaw(path: String, jsonBody: String): String =
        withContext(Dispatchers.IO) {
            var lastError: Exception? = null
            var busyError: HermesApiException? = null
            for (base in urlOrder()) {
                try {
                    val req = request(base, path)
                        .put(jsonBody.toRequestBody("application/json".toMediaType()))
                        .build()
                    http.newCall(req).execute().use { res ->
                        val body = res.body?.string().orEmpty()
                        if (res.isSuccessful) AddressHealth.noteSuccess(profile.id, base)
                        ServerProfile.remember(profile.id, base)
                        if (!res.isSuccessful) throw HermesApiException(res.code, path, body.take(300))
                        return@withContext body
                    }
                } catch (e: HermesApiException) {
                    // K16: yoğunluk (429/502/503) → sıradaki (uzak) adres;
                    // AddressHealth zehirlenmez, diğer kodlar anında fırlar.
                    if (!e.isBusy) throw e
                    DiagLog.w("http", "PUT $path · $base YOGUN (${e.code}) — siradaki adres deneniyor")
                    busyError = e
                } catch (e: IOException) {
                    lastError = e
                    AddressHealth.noteFailure(profile.id, base, e.message)
                }
            }
            busyError?.let {
                DiagLog.e("http", "PUT $path - tüm adresler yogun (${it.code})")
                throw it
            }
            throw lastError ?: IOException("sunucuya ulaşılamadı")
        }

    private suspend fun postRaw(path: String, jsonBody: String = "{}"): String =
        withContext(Dispatchers.IO) {
            var lastError: Exception? = null
            var busyError: HermesApiException? = null
            for (base in urlOrder()) {
                try {
                    val body = jsonBody.toRequestBody(JSON_MEDIA)
                    http.newCall(request(base, path).post(body).build()).execute().use { res ->
                        val text = res.body?.string().orEmpty()
                        if (res.isSuccessful) AddressHealth.noteSuccess(profile.id, base)
                        ServerProfile.remember(profile.id, base)
                        if (!res.isSuccessful) {
                            throw HermesApiException(res.code, path, text.take(300))
                        }
                        return@withContext text
                    }
                } catch (e: HermesApiException) {
                    // K16: yoğunluk (429/502/503) → sıradaki (uzak) adres;
                    // AddressHealth zehirlenmez, diğer kodlar anında fırlar.
                    if (!e.isBusy) throw e
                    DiagLog.w("http", "POST $path · $base YOGUN (${e.code}) — siradaki adres deneniyor")
                    busyError = e
                } catch (e: IOException) {
                    lastError = e
                    AddressHealth.noteFailure(profile.id, base, e.message)
                }
            }
            busyError?.let {
                DiagLog.e("http", "POST $path - tüm adresler yogun (${it.code})")
                throw it
            }
            ServerProfile.forget(profile.id)
            throw lastError ?: IOException("Ulaşılabilir adres yok")
        }

    /** DELETE — postRaw ile aynı adres sırası ve hata işleyişi (K10c). */
    private suspend fun deleteRaw(path: String): String = methodRaw("DELETE", path, null)

    /** DELETE / PATCH — postRaw ile aynı adres sırası ve hata işleyişi. */
    private suspend fun methodRaw(method: String, path: String, jsonBody: String?): String =
        withContext(Dispatchers.IO) {
            var lastError: Exception? = null
            var busyError: HermesApiException? = null
            for (base in urlOrder()) {
                try {
                    http.newCall(request(base, path).method(method, jsonBody?.toRequestBody(JSON_MEDIA)).build()).execute().use { res ->
                        val text = res.body?.string().orEmpty()
                        if (res.isSuccessful) AddressHealth.noteSuccess(profile.id, base)
                        ServerProfile.remember(profile.id, base)
                        if (!res.isSuccessful) throw HermesApiException(res.code, path, text.take(300))
                        return@withContext text
                    }
                } catch (e: HermesApiException) {
                    // K16: yoğunluk (429/502/503) → sıradaki (uzak) adres.
                    if (!e.isBusy) throw e
                    DiagLog.w("http", "$method $path · $base YOGUN (${e.code}) — siradaki adres deneniyor")
                    busyError = e
                } catch (e: IOException) {
                    lastError = e
                    AddressHealth.noteFailure(profile.id, base, e.message)
                }
            }
            busyError?.let {
                DiagLog.e("http", "$method $path - tüm adresler yogun (${it.code})")
                throw it
            }
            ServerProfile.forget(profile.id)
            throw lastError ?: IOException("Ulaşılabilir adres yok")
        }

    suspend fun status(): HermesStatus = json.decodeFromString(getRaw("/api/status"))

    suspend fun systemStats(): SystemStats = json.decodeFromString(getRaw("/api/system/stats"))

    suspend fun sessions(): List<HermesSession> = collectSessionPages { offset ->
        json.decodeFromString<SessionsResponse>(getRaw("/api/sessions?limit=100&offset=$offset&archived=include"))
    }

    suspend fun sessionStats(): SessionStats = json.decodeFromString(getRaw("/api/sessions/stats"))

    /**
     * K10c + v9.3.1: sunucudaki oturum kaydını siler (`DELETE /api/sessions/{id}`).
     * `hermes-gateway-v1` revizyon çiti (`request_id`, `expected_revision`, `expected_generation`)
     * ister; verilmemişse ve sunucu `HTTP 409` dönerse güncel revizyonu çekip korumalı siler.
     * `404` = kayıt zaten yok (idempotent başarı).
     */
    suspend fun deleteSession(
        id: String,
        expectedRevision: Long? = null,
        expectedGeneration: Long? = null,
    ) {
        val encoded = java.net.URLEncoder.encode(id, "UTF-8")
        fun buildDeletePath(rev: Long?, gen: Long?): String {
            if (rev == null) return "/api/sessions/$encoded"
            val reqId = java.util.UUID.randomUUID().toString().replace("-", "")
            val genPart = if (gen != null) "&expected_generation=$gen" else ""
            return "/api/sessions/$encoded?request_id=$reqId&expected_revision=$rev$genPart"
        }
        try {
            deleteRaw(buildDeletePath(expectedRevision, expectedGeneration))
        } catch (e: HermesApiException) {
            if (e.code == 404) return
            if (e.code == 409 && expectedRevision == null) {
                val found = runCatching { sessions().firstOrNull { it.id == id } }.getOrNull()
                val rev = found?.runtimeRevision ?: throw e
                try {
                    deleteRaw(buildDeletePath(rev, found.runtimeGeneration))
                    return
                } catch (retryErr: HermesApiException) {
                    if (retryErr.code == 404) return
                    throw retryErr
                }
            }
            throw e
        }
    }

    /**
     * Oturum başlığını sunucuda değiştirir (`PATCH /api/sessions/{id}`).
     * `hermes-gateway-v1` revizyon çiti (`request_id` + `expected_revision`) ister;
     * eski/test sunucularla uyum korunur ve `409` alınırsa revizyon çekilip tek seferde tamamlanır.
     */
    suspend fun renameSession(
        id: String,
        title: String,
        expectedRevision: Long? = null,
    ) {
        val encoded = java.net.URLEncoder.encode(id, "UTF-8")
        fun buildBody(rev: Long?): String = kotlinx.serialization.json.buildJsonObject {
            put("title", kotlinx.serialization.json.JsonPrimitive(title))
            if (rev != null) {
                put("request_id", kotlinx.serialization.json.JsonPrimitive(java.util.UUID.randomUUID().toString().replace("-", "")))
                put("expected_revision", kotlinx.serialization.json.JsonPrimitive(rev))
            }
        }.toString()
        try {
            methodRaw("PATCH", "/api/sessions/$encoded", buildBody(expectedRevision))
        } catch (e: HermesApiException) {
            if (e.code == 409 && expectedRevision == null) {
                val rev = runCatching { sessions().firstOrNull { it.id == id }?.runtimeRevision }.getOrNull()
                    ?: throw e
                methodRaw("PATCH", "/api/sessions/$encoded", buildBody(rev))
            } else {
                throw e
            }
        }
    }

    /**
     * K13c: iki+ oturumu sunucuda TEK yeni oturumda birleştirir
     * (POST /api/czip/merge). Birleştirme sunucu tarafında; yanıt yalnız üst
     * veridir — birleşik İÇERİK telefona inmez (gateway sözleşmesi).
     * Kaynak oturumlar sunucuda dokunulmadan kalır.
     */
    suspend fun mergeSessions(ids: List<String>, title: String?): MergeSonuc {
        val text = postRaw("/api/czip/merge", mergeGovdesi(ids, title))
        return parseMergeSonuc(text) ?: throw IOException("Birleştirme yanıtı çözülemedi")
    }

    /**
     * K6/K29: son czip paketleri + kayıtlı görevler — YALNIZ üst veri
     * (GET /api/czip/packages). Paket İÇERİĞİ telefona gelmez; birleştirme
     * ÖNERİSİ bu üst veriyle kurulur (CzipLogic.parseCzipCatalog).
     */
    suspend fun czipCatalog(): CzipCatalog {
        val text = getRaw("/api/czip/packages")
        return parseCzipCatalog(text)
    }

    /** Bir oturumun mesaj dökümü. Uzun oturumlarda ağır olabilir. */
    suspend fun sessionMessages(id: String, agentProfile: String? = null): List<SessionMessage> {
        val encoded = java.net.URLEncoder.encode(id, "UTF-8")
        val query = agentProfile?.let { "?profile=" + java.net.URLEncoder.encode(it, "UTF-8") }.orEmpty()
        return json.decodeFromString<SessionMessagesResponse>(
            getRaw("/api/sessions/$encoded/messages$query")
        ).messages
    }

    suspend fun profiles(): List<HermesProfile> =
        json.decodeFromString<ProfilesResponse>(getRaw("/api/profiles")).profiles

    suspend fun profileSessions(name: String): List<HermesSession> = collectSessionPages { offset ->
        profileSessionPage(name, offset)
    }

    suspend fun profileSessionPage(name: String, offset: Int, limit: Int = 100): SessionsResponse {
        val encoded = java.net.URLEncoder.encode(name, "UTF-8")
        return json.decodeFromString(getRaw("/api/profiles/sessions?profile=$encoded&archived=include&limit=$limit&offset=$offset"))
    }

    suspend fun activeProfile(): ActiveProfile =
        json.decodeFromString(getRaw("/api/profiles/active"))

    /** Yönetim profilini değiştirir — listeler ve ayarlar bu profile bakar. */
    suspend fun setActiveProfile(name: String) {
        val body = kotlinx.serialization.json.buildJsonObject {
            put("name", kotlinx.serialization.json.JsonPrimitive(name))
        }.toString()
        postRaw("/api/profiles/active", body)
    }

    suspend fun modelOptions(): ModelOptions = try {
        json.decodeFromString(getRaw("/api/model/options"))
    } catch (e: HermesApiException) {
        if (e.code !in listOf(404, 503)) throw e
        // Read-only inventory bridge; never synthesize models from recommendations.
        json.decodeFromString(getRaw("/mobile-api/models"))
    }

    suspend fun modelInfo(): ModelInfo = json.decodeFromString(getRaw("/api/model/info"))

    /**
     * J1: Ayarlar > Bağlantı'daki "Bağlantıyı test et" düğmesi.
     *
     * Gerçek bir HTTP çağrısı yapar (`/api/model/info` — Hermes panosunun
     * model bilgisi ucu), gecikmeyi ölçer ve başarısızlığı [ConnectionErrors]
     * ile sınıflandırır: token mı, adres mi, DNS mi, meşgul mü? Token loglanmaz.
     */
    suspend fun testConnection(): ConnectionTest {
        val t0 = System.nanoTime()
        fun ms() = (System.nanoTime() - t0) / 1_000_000
        return try {
            val raw = getRaw("/api/model/info")
            val model = runCatching {
                val o = json.parseToJsonElement(raw).let { it as? JsonObject }
                val el = o?.get("model") ?: o?.get("current") ?: o?.get("model_name")
                (el as? kotlinx.serialization.json.JsonPrimitive)
                    ?.takeIf { it !is kotlinx.serialization.json.JsonNull }?.content
            }.getOrNull()
            val detay = com.hermes.mobile.ui.tr("Bağlantı sağlam", "Connection healthy") +
                (model?.let { " · model: $it" } ?: "")
            ConnectionTest(ok = true, httpCode = 200, latencyMs = ms(), detail = detay, technical = "HTTP 200")
        } catch (e: HermesApiException) {
            ConnectionTest(
                ok = false,
                httpCode = e.code,
                latencyMs = ms(),
                detail = ConnectionErrors.describe(e),
                technical = ConnectionErrors.code(e),
            )
        } catch (e: IOException) {
            ConnectionTest(
                ok = false,
                httpCode = null,
                latencyMs = ms(),
                detail = ConnectionErrors.describe(e),
                technical = ConnectionErrors.code(e),
            )
        }
    }

    suspend fun setModel(provider: String, model: String) {
        val raw = postRaw(
            "/api/model/set",
            json.encodeToString(
                ModelSetRequest.serializer(),
                ModelSetRequest(provider = provider, model = model, confirm = true),
            ),
        )
        val parsed = runCatching { json.parseToJsonElement(raw) as? JsonObject }.getOrNull()
        val okField = (parsed?.get("ok") as? kotlinx.serialization.json.JsonPrimitive)?.content
        if (okField == "false") {
            val detail = (parsed["confirm_message"] as? kotlinx.serialization.json.JsonPrimitive)?.content
                ?: (parsed["detail"] as? kotlinx.serialization.json.JsonPrimitive)?.content
                ?: "Sunucu varsayılan modeli kaydedemedi"
            throw IOException(detail)
        }
    }

    /**
     * Görseli gateway'in okuyabildiği `HERMES_HOME/images/` altına yazar.
     *
     * Dönen yol daha sonra `/image <path>` komutuyla ajana verilir — dashboard'ın
     * yapıştırma akışının aynısı (`web/src/lib/chatImagePaste.ts`).
     */
    suspend fun uploadChatImage(dataUrl: String, filename: String): ChatImageUploadResult =
        json.decodeFromString(
            postRaw(
                "/api/chat/image-upload",
                json.encodeToString(
                    ChatImageUploadRequest.serializer(),
                    ChatImageUploadRequest(dataUrl = dataUrl, filename = filename),
                ),
            )
        )

    /** Görsel olmayan dosyaları yönetilen dosya alanına yükler. */
    suspend fun uploadManagedFile(
        bytes: ByteArray,
        filename: String,
        targetDir: String = "uploads",
    ): String = withContext(Dispatchers.IO) {
        uploadManagedFileBlocking(bytes, filename, targetDir)
    }

    data class ManagedStreamUploadResult(
        val displayPath: String,
        val absolutePath: String,
    )

    /**
     * Dosyayı DISKTEN sabit bellekle akıtarak yükler (`/api/files/upload-stream`, 100 MB'a kadar)
     * ve sunucunun döndürdüğü gerçek mutlak yolu (`entry.path`) + görünen yolu çözer.
     * Bu mutlak yol `GatewayWsClient.attachFileServerPath` (`file.attach(path=...)`) ile
     * Base64 şişmesi ve OOM olmadan doğrudan oturuma iliştirilir.
     */
    suspend fun uploadManagedFileDetailed(
        file: java.io.File,
        filename: String,
        targetDir: String = ".hermes/mobile_uploads",
        preserveFilename: Boolean = false,
    ): ManagedStreamUploadResult = withContext(Dispatchers.IO) {
        val asciiName = IncomingDocumentInspector.toAsciiServerFilename(filename)
        val cleanDir = targetDir.trim().trimEnd('/').ifBlank { ".hermes/mobile_uploads" }
        val target = if (preserveFilename) {
            "$cleanDir/$asciiName"
        } else {
            val uniquePrefix = java.util.UUID.randomUUID().toString().replace("-", "").take(10)
            "$cleanDir/${uniquePrefix}_$asciiName"
        }
        fun buildMultipart(): okhttp3.MultipartBody = okhttp3.MultipartBody.Builder()
            .setType(okhttp3.MultipartBody.FORM)
            .addFormDataPart("path", target)
            .addFormDataPart("overwrite", "true")
            .addFormDataPart(
                "file",
                asciiName,
                file.asRequestBody("application/octet-stream".toMediaType()),
            )
            .build()
        var lastError: Exception? = null
        var busyError: HermesApiException? = null
        for (base in urlOrder()) {
            try {
                http.newCall(request(base, "/api/files/upload-stream").post(buildMultipart()).build()).execute().use { res ->
                    val text = res.body?.string().orEmpty()
                    if (res.isSuccessful) AddressHealth.noteSuccess(profile.id, base)
                    ServerProfile.remember(profile.id, base)
                    if (!res.isSuccessful) throw HermesApiException(res.code, "/api/files/upload-stream", text.take(300))
                    val parsed = runCatching { json.parseToJsonElement(text) as? kotlinx.serialization.json.JsonObject }.getOrNull()
                    val entryObj = parsed?.get("entry") as? kotlinx.serialization.json.JsonObject
                    val absPath = (entryObj?.get("path") as? kotlinx.serialization.json.JsonPrimitive)?.content
                        ?.takeIf { it.isNotBlank() }
                    val dispPath = (parsed?.get("path") as? kotlinx.serialization.json.JsonPrimitive)?.content
                        ?.takeIf { it.isNotBlank() } ?: target
                    return@withContext ManagedStreamUploadResult(
                        displayPath = dispPath,
                        absolutePath = absPath ?: dispPath,
                    )
                }
            } catch (e: HermesApiException) {
                if (!e.isBusy) throw e
                DiagLog.w("http", "POST /api/files/upload-stream · $base YOGUN (${e.code}) — siradaki adres deneniyor")
                busyError = e
            } catch (e: IOException) {
                lastError = e
                AddressHealth.noteFailure(profile.id, base, e.message)
            }
        }
        busyError?.let { throw it }
        ServerProfile.forget(profile.id)
        throw lastError ?: IOException("Dosya yüklemek için ulaşılabilir sunucu adresi yok")
    }

    /**
     * Dosyayı DISKTEN yükler (HIGH-1 teli): paylaşım staging kopyası gibi
     * büyük içeriklerde readBytes ile belleğe almak OOM riski (denetmen #5);
     * OkHttp asRequestBody dosyayı parça parça akıtır.
     */
    suspend fun uploadManagedFile(file: java.io.File, filename: String, targetDir: String = "uploads"): String =
        uploadManagedFileDetailed(file, filename, targetDir).displayPath

    private fun uploadManagedFileBlocking(bytes: ByteArray, filename: String, targetDir: String): String {
        val safeName = filename.replace(Regex("""[^A-Za-z0-9._-]+"""), "_")
        val target = "$targetDir/$safeName"
        fun buildMultipart(): okhttp3.MultipartBody = okhttp3.MultipartBody.Builder()
            .setType(okhttp3.MultipartBody.FORM)
            .addFormDataPart("path", target)
            .addFormDataPart("overwrite", "true")
            .addFormDataPart(
                "file",
                safeName,
                bytes.toRequestBody("application/octet-stream".toMediaType()),
            )
            .build()
        var lastError: Exception? = null
        var busyError: HermesApiException? = null
        for (base in urlOrder()) {
            try {
                http.newCall(request(base, "/api/files/upload-stream").post(buildMultipart()).build()).execute().use { res ->
                    val text = res.body?.string().orEmpty()
                    if (res.isSuccessful) AddressHealth.noteSuccess(profile.id, base)
                    ServerProfile.remember(profile.id, base)
                    if (!res.isSuccessful) throw HermesApiException(res.code, "/api/files/upload-stream", text.take(300))
                    return target
                }
            } catch (e: HermesApiException) {
                if (!e.isBusy) throw e
                busyError = e
            } catch (e: IOException) {
                lastError = e
                AddressHealth.noteFailure(profile.id, base, e.message)
            }
        }
        busyError?.let { throw it }
        ServerProfile.forget(profile.id)
        throw lastError ?: IOException("Dosya yüklemek için ulaşılabilir sunucu adresi yok")
    }

    // ── Pano bölümleri ────────────────────────────────────────────────

    /**
     * Yönetilen kök altındaki dizin listesi.
     *
     * `path` boşsa sunucu kökten başlıyor. Kök dışına çıkan yollar 403 dönüyor —
     * bu kasıtlı, sunucu dosya sistemini olduğu gibi açmıyor.
     */
    suspend fun files(path: String? = null): FileListing {
        val q = path?.takeIf { it.isNotBlank() }
            ?.let { "?path=" + java.net.URLEncoder.encode(it, "UTF-8") } ?: ""
        return json.decodeFromString(getRaw("/api/files$q"))
    }

    suspend fun logs(file: String = "agent", lines: Int = 200): LogResponse {
        val encodedFile = java.net.URLEncoder.encode(file, "UTF-8")
        return json.decodeFromString(getRaw("/api/logs?file=$encodedFile&lines=$lines"))
    }

    // ── Bakım (maintenance): detached `hermes doctor` / `hermes update` ──

    /**
     * `hermes doctor` (ve `--fix`) detached olarak başlatır. `fix = true`
     * sunucuya `{"fix": true}` olarak gider ve `hermes doctor --fix` çalışır.
     *
     * @return çocuk sürecin PID'si / "zaten çalışıyor" durumu — bitiş kodu
     *   için [maintenanceStatus] ile yoklama gerekir.
     */
    suspend fun maintenanceDoctor(fix: Boolean = false): MaintenanceStartResponse =
        json.decodeFromString(postRaw("/api/maintenance/doctor", """{"fix":$fix}"""))

    /** `hermes update` detached olarak başlatır. Aynı yoklama sözleşmesi. */
    suspend fun maintenanceUpdate(): MaintenanceStartResponse =
        json.decodeFromString(postRaw("/api/maintenance/update"))

    /** Son bakım çalıştırmasının durumu: `running`, `lastKind`, `exitCode`… */
    suspend fun maintenanceStatus(): MaintenanceStatusResponse =
        json.decodeFromString(getRaw("/api/maintenance/status"))

    /**
     * Bakım logunun son `lines` satırı. `logPath` sunucunun kaydettiği
     * dosya; yol yerine `GET /api/maintenance/log` uçtan okunur — mobil
     * tarafın sunucu dosya sistemine erişimi olmadığı için bu zorunlu.
     */
    suspend fun maintenanceLog(lines: Int = 200): LogResponse =
        json.decodeFromString(getRaw("/api/maintenance/log?lines=$lines"))

    /** Panel'in tam cron listesi (prompt, durum, zamanlama alanlarıyla). */
    suspend fun cronJobsFull(): List<CronJob> = decodeCronJobs(getRaw("/api/cron/jobs"))

    /**
     * Cron işlerinin kimlik+isim özü — oturum isimlendirmesi için. Sunucu
     * bu ucu ya düz dizi ya da `{"jobs":[...]}` nesnesi olarak döndürüyor;
     * iki shape de tolere edilir, tek bozuk kayıt listenin tamamını düşürmez.
     */
    suspend fun cronJobs(): List<CronJobInfo> {
        val element: JsonElement = Json.parseToJsonElement(getRaw("/api/cron/jobs"))
        val arr = when (element) {
            is JsonArray -> element
            // Sarmalı nesne: "jobs" anahtarı esas, yedek anahtarlara da bakılır.
            is JsonObject -> element["jobs"] as? JsonArray
                ?: element["data"] as? JsonArray
                ?: return emptyList()
            else -> return emptyList()
        }
        return arr.mapNotNull {
            runCatching { json.decodeFromJsonElement<CronJobInfo>(it) }.getOrNull()
        }.filter { it.id.isNotBlank() }
    }

    /**
     * Zamanlanmış işi duraklat / devam ettir.
     *
     * Yalnız bu ikisi var: `run` ve `toggle` uçları 405 dönüyor, `PUT` ise
     * tam gövde istiyor. Zamanlama düzenlemek için panoyu kullanmak gerekiyor —
     * telefondan yarım bir gövde göndermek işi bozabilirdi.
     */
    suspend fun cronPause(id: String) {
        postRaw("/api/cron/jobs/${java.net.URLEncoder.encode(id, "UTF-8")}/pause")
    }

    suspend fun cronResume(id: String) {
        postRaw("/api/cron/jobs/${java.net.URLEncoder.encode(id, "UTF-8")}/resume")
    }

    /**
     * İşi hemen çalıştırır.
     *
     * Uç adı `trigger` — `run` değil (o 405 dönüyor). Gerçekten iş başlatıyor,
     * bu yüzden arayüz önce onay soruyor: bir cron işi pahalı olabilir.
     */
    suspend fun cronTrigger(id: String) {
        postRaw("/api/cron/jobs/${java.net.URLEncoder.encode(id, "UTF-8")}/trigger")
    }

    /**
     * Zamanlamayı değiştirir.
     *
     * Gövde şeması sunucu kaynağından okundu (`CronJobUpdate { updates: dict }`),
     * deneme yanılmayla değil: canlı bir işe yarım gövde göndermek onu bozardı.
     * Yalnız `schedule` alanını yolluyoruz; kalan alanlar sunucuda korunuyor.
     */
    suspend fun cronSetSchedule(id: String, schedule: String) {
        val body = json.encodeToString(
            kotlinx.serialization.json.JsonObject.serializer(),
            kotlinx.serialization.json.buildJsonObject {
                put(
                    "updates",
                    kotlinx.serialization.json.buildJsonObject {
                        put("schedule", kotlinx.serialization.json.JsonPrimitive(schedule))
                    },
                )
            },
        )
        putRaw("/api/cron/jobs/${java.net.URLEncoder.encode(id, "UTF-8")}", body)
    }

    suspend fun skills(): List<SkillEntry> = json.decodeFromString(getRaw("/api/skills"))

    suspend fun mcpServers(): List<McpServer> =
        json.decodeFromString<McpServersResponse>(getRaw("/api/mcp/servers")).servers

    suspend fun webhooks(): WebhookInfo = json.decodeFromString(getRaw("/api/webhooks"))

    suspend fun pairing(): PairingInfo = json.decodeFromString(getRaw("/api/pairing"))

    /** Ham yapılandırma — düzenleme yok, yalnız okuma. */
    suspend fun configRaw(): String = getRaw("/api/config")

    suspend fun restartGateway(): String = postRaw("/api/gateway/restart")

    suspend fun startGateway(): String = postRaw("/api/gateway/start")

    suspend fun stopGateway(): String = postRaw("/api/gateway/stop")

    /**
     * Profilin ulaşılabilirliğini VE tokenin geçerliliğini ölçer.
     *
     * `/api/status` herkese açık olduğu için tek başına yeterli değil —
     * yanlış tokenle de 200 döner. Bu yüzden ardından token isteyen
     * `/api/sessions/stats` çağrılır; asıl kimlik kararını o verir.
     */
    suspend fun probe(): ProbeResult = try {
        val started = System.currentTimeMillis()
        val st = status()
        sessionStats()
        ProbeResult.Ok(st, System.currentTimeMillis() - started)
    } catch (e: HermesApiException) {
        ProbeResult.Fail(
            when (e.code) {
                401, 403 -> com.hermes.mobile.ui.tr("Token reddedildi (${e.code})", "Token rejected (${e.code})")
                404 -> com.hermes.mobile.ui.tr(
                    "Adres bulunamadı — dashboard portu doğru mu?",
                    "Address not found — is the dashboard port correct?",
                )
                else -> com.hermes.mobile.ui.tr("Sunucu hatası ${e.code}", "Server error ${e.code}")
            }
        )
    } catch (e: IOException) {
        val hint = if (profile.normalizedRemote.isBlank())
            com.hermes.mobile.ui.tr(
                " (ev ağı dışındaysan Sunucular'dan uzak adres ekle)",
                " (off the home network? add a remote address under Servers)",
            ) else ""
        ProbeResult.Fail(
            com.hermes.mobile.ui.tr("Ulaşılamıyor", "Unreachable") + hint
        )
    } catch (e: Exception) {
        ProbeResult.Fail(
            com.hermes.mobile.ui.tr(
                "Beklenmeyen yanıt", "Unexpected response",
            ) + " — ${e.message ?: e::class.simpleName}"
        )
    }

    companion object {
        const val SESSION_HEADER = "X-Hermes-Session-Token"
        private val JSON_MEDIA = "application/json; charset=utf-8".toMediaType()
    }
}

/**
 * HTTP "yoğun" kodları — adresin ÖLÜ olduğu anlamına GELMEZ (K16).
 * 429 (rate limit) / 502 / 503 (doygun) → adres çalışıyordur, sıradaki adrese
 * düşülür (uzak uç), AddressHealth zehirlenmez.
 */
fun isBusyCode(code: Int): Boolean = code == 429 || code == 502 || code == 503

class HermesApiException(val code: Int, val path: String, val bodySnippet: String) :
    IOException("HTTP $code · $path") {
    /** K16: doygunluk kodu — istemci sıradaki (uzak) adrese düşebilir. */
    val isBusy: Boolean get() = isBusyCode(code)
}

sealed interface ProbeResult {
    data class Ok(val status: HermesStatus, val latencyMs: Long) : ProbeResult
    data class Fail(val reason: String) : ProbeResult
}
