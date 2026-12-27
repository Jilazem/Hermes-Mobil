package com.hermes.mobile.data

import android.content.Context
import com.hermes.mobile.data.db.FeedDao
import com.hermes.mobile.data.db.FeedItemEntity
import com.hermes.mobile.data.db.HermesDatabase
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import kotlinx.serialization.encodeToString
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.File

/**
 * Bağımsız Akış (X + Cron + Kaydedilenler) deposu (v9 Paket 1D).
 *
 * - Gateway WebSocket bağlantısından tamamen bağımsızdır (yalnız [SharedHttp.client] + Room).
 * - Sayfalı `feed-index.json` formatını destekler; yoksa statik `x-feed.json` / `cron-feed.json`
 *   uçlarına yumuşak düşüş yapar.
 * - Sunucudaki gerçek `cron` oturumlarını da yerel Room tablosuna köprüleyerek ilk günden
 *   canlı Cronlar akışı sunar.
 * - `savedIds` ve `dismissedIds` durumlarını hem yerel `feed-state.json` dosyasında hem de
 *   sunucu destekliyorsa `/api/feed/state` ucunda hafifçe eşitler.
 */
class FeedRepository(
    private val dao: FeedDao,
    private val stateFile: File,
    private val http: OkHttpClient = SharedHttp.client,
    private val nowMs: () -> Long = { System.currentTimeMillis() },
    private val xConfigStore: XFeedConfigStore? = null,
    private val xConnector: XFeedConnector = XFeedConnector(http, nowMs),
    private val xAnalyzer: XHistoryAiAnalyzer = XHistoryAiAnalyzer(http),
) {
    constructor(context: Context) : this(
        dao = HermesDatabase.get(context).feedDao(),
        stateFile = File(context.applicationContext.filesDir, "feed-state.json"),
        xConfigStore = XFeedConfigStore(context),
    ) {
        FeedDecisionStore.init(context)
    }

    data class RefreshResult(
        val fetchedItems: Int = 0,
        val pagesLoaded: Int = 0,
        val remoteSynced: Boolean = false,
        val summary: String = "",
        val error: String? = null,
    )

    fun loadXConfig(): XFeedConnectionConfig = xConfigStore?.load() ?: XFeedConnectionConfig()

    fun saveXConfig(config: XFeedConnectionConfig) {
        xConfigStore?.save(config)
    }

    /** Tek bir X/Twitter gönderi linkini (`api.fxtwitter.com`) hemen Room'a ekler. */
    suspend fun importXLink(rawUrl: String): Result<FeedCardItem> = withContext(Dispatchers.IO) {
        xConnector.fetchTweetByUrl(rawUrl).map { entity ->
            dao.upsertFreshItems(listOf(entity))
            entity.toCardItem()
        }
    }

    /**
     * `https://x.com/i/history` (veya `/i/bookmarks`) oturumlu WebView'dan çıkarılan gönderileri
     * işler:
     * 1. Daha önce incelenmiş (`processedHistoryIds`) kayıtları kesin olarak atlar (tekrar inceleme YOK).
     * 2. Kısaltılmış gönderileri `api.fxtwitter.com` ile tam metin + HD görsele zenginleştirir.
     * 3. `autoAnalyzeHistory` açıksa Mac/node1 yerel LLM (`/node-api/v1`) ile Türkçe triyaj yapar.
     * 4. Room'a kaydeder ve işlenen tweet ID'lerini kalıcı deftere yazar.
     */
    suspend fun ingestXHistoryPosts(
        extracted: List<XHistoryRawPost>,
        profile: ServerProfile?,
        onProgress: (XHistorySyncProgress) -> Unit = {},
    ): XHistorySyncOutcome = withContext(Dispatchers.IO) {
        val cfg = loadXConfig()
        val (fresh, skippedSeen) = XHistoryEngine.filterUnseenPosts(
            extracted = extracted,
            processedIds = cfg.processedHistoryIds,
            maxBatch = XHistoryEngine.MAX_IMPORT_PER_SYNC,
        )
        if (fresh.isEmpty()) {
            val outcome = XHistorySyncOutcome(
                scannedCount = extracted.size,
                skippedSeenCount = skippedSeen,
                importedCount = 0,
            )
            saveXConfig(
                cfg.copy(
                    lastHistorySyncAtMs = nowMs(),
                    lastSyncAtMs = nowMs(),
                    lastSyncSummary = outcome.summary(),
                )
            )
            return@withContext outcome
        }

        val aiEndpoint = if (cfg.autoAnalyzeHistory) {
            onProgress(XHistorySyncProgress("AI hazırlanıyor", "Yerel model keşfediliyor…", 0, fresh.size))
            xAnalyzer.discoverEndpoint(profile)
        } else null

        val importedIds = mutableListOf<String>()
        var analyzedCount = 0
        var workingProcessed = cfg.processedHistoryIds

        fresh.forEachIndexed { idx, post ->
            onProgress(
                XHistorySyncProgress(
                    stage = if (aiEndpoint != null) "İnceleniyor (${idx + 1}/${fresh.size})" else "Aktarılıyor (${idx + 1}/${fresh.size})",
                    detail = "@${post.cleanHandle.ifBlank { "x" }}",
                    processed = idx + 1,
                    total = fresh.size,
                )
            )
            val needsFxEnrich = post.text.isBlank() ||
                post.text.endsWith("…") ||
                post.text.endsWith("...") ||
                post.imageUrls.isEmpty()
            val fxEntity = if (needsFxEnrich) {
                xConnector.fetchTweetByUrl(post.canonicalUrl).getOrNull()
            } else null

            val triage = if (aiEndpoint != null) {
                xAnalyzer.analyzePost(
                    post = post,
                    endpoint = aiEndpoint,
                    authToken = profile?.token,
                    overrideText = fxEntity?.summary,
                    examples = FeedDecisionStore.examplesPrompt(),
                )
            } else null
            if (triage != null) analyzedCount++

            val entity = XHistoryEngine.toFeedEntity(
                post = post,
                triage = triage,
                enrichedFromFx = fxEntity,
                fallbackNowMs = nowMs(),
            )
            dao.upsertFreshItems(listOf(entity))
            importedIds += post.cleanId
            workingProcessed = XHistoryEngine.mergeProcessedIds(workingProcessed, listOf(post.cleanId))
            saveXConfig(
                cfg.copy(
                    processedHistoryIds = workingProcessed,
                    lastHistorySyncAtMs = nowMs(),
                    lastSyncAtMs = nowMs(),
                )
            )
        }

        val outcome = XHistorySyncOutcome(
            scannedCount = extracted.size,
            skippedSeenCount = skippedSeen,
            importedCount = importedIds.size,
            analyzedCount = analyzedCount,
            importedTweetIds = importedIds,
        )
        saveXConfig(
            loadXConfig().copy(
                processedHistoryIds = workingProcessed,
                lastHistorySyncAtMs = nowMs(),
                lastSyncAtMs = nowMs(),
                lastSyncSummary = outcome.summary(),
            )
        )
        persistLocalStateBackup()
        outcome
    }

    /** Akıştaki herhangi bir X kartını tek dokunuşla yerel AI triyajından geçirir. */
    suspend fun analyzeExistingCard(
        item: FeedCardItem,
        profile: ServerProfile?,
    ): Result<FeedCardItem> = withContext(Dispatchers.IO) {
        val endpoint = xAnalyzer.discoverEndpoint(profile)
            ?: return@withContext Result.failure(IllegalStateException("Yerel inceleme sunucusuna (/node-api) ulaşılamadı."))
        val post = XHistoryRawPost(
            tweetId = item.id.removePrefix("x-").filter { it.isDigit() }.ifBlank { "0" },
            handle = item.handle.removePrefix("@"),
            author = item.author,
            text = item.summary.ifBlank { item.title },
            quoteText = item.threadText,
            mediaType = item.mediaType,
            imageUrls = item.imageUrls,
            sourceUrl = item.sourceUrl,
            publishedAtMs = item.publishedAtMs,
        )
        val triage = xAnalyzer.analyzePost(post, endpoint, profile?.token, examples = FeedDecisionStore.examplesPrompt())
            ?: return@withContext Result.failure(IllegalStateException("Model inceleme yanıtı çözümlenemedi."))
        val updated = FeedItemEntity(
            id = item.id,
            source = item.source,
            author = item.author,
            handle = item.handle,
            title = triage.whatItDoes.ifBlank { item.title },
            summary = item.summary,
            threadText = XHistoryEngine.encodeThreadWithTriage(triage, item.threadText),
            mediaType = item.mediaType,
            imageUrlsJson = FeedJson.encodeToString(item.imageUrls),
            sourceUrl = item.sourceUrl,
            sessionId = item.sessionId,
            pageKey = item.pageKey.ifBlank { "x-history" },
            publishedAtMs = item.publishedAtMs,
            saved = item.saved,
            dismissed = item.dismissed,
            updatedAtMs = nowMs(),
        )
        dao.upsertFreshItems(listOf(updated))
        Result.success(updated.toCardItem())
    }

    /**
     * Gece işi: modele ulaşılamadığı için incelenmeden kalan X kartlarını sırayla inceler.
     * Model hiç yoksa (Mac ve Spark kapalı) 0 döner; kartlar bir sonraki gece yeniden denenir.
     */
    suspend fun analyzePendingX(profile: ServerProfile?, limit: Int = 30): Int = withContext(Dispatchers.IO) {
        val pending = dao.listBySource("x")
            .map { it.toCardItem() }
            .filter { !it.dismissed && it.aiTriage == null }
            .take(limit)
        if (pending.isEmpty()) return@withContext 0
        if (xAnalyzer.discoverEndpoint(profile) == null) return@withContext 0
        var done = 0
        for (item in pending) {
            if (analyzeExistingCard(item, profile).isSuccess) done++
        }
        done
    }

    /** Kullanıcının talebiyle kalıcı "incelendi" defterini sıfırlar (geçmişi baştan taramak için). */
    fun resetProcessedHistoryIds() {
        val cfg = loadXConfig()
        saveXConfig(
            cfg.copy(
                processedHistoryIds = emptyList(),
                lastSyncSummary = "İncelenen X geçmişi defteri sıfırlandı",
            )
        )
    }

    /** X'ten kaldırma tamamlandığında son özet metnini günceller. */
    fun recordHistorySyncSummary(summary: String) {
        val cfg = loadXConfig()
        saveXConfig(cfg.copy(lastSyncSummary = summary, lastHistorySyncAtMs = nowMs(), lastSyncAtMs = nowMs()))
    }

    fun observeX(): Flow<List<FeedCardItem>> =
        dao.observeBySource("x").map { list -> list.map { it.toCardItem() } }

    fun observeCron(): Flow<List<FeedCardItem>> =
        dao.observeBySource("cron").map { list -> list.map { it.toCardItem() } }

    fun observeSaved(): Flow<List<FeedCardItem>> =
        dao.observeSaved().map { list -> list.map { it.toCardItem() } }

    suspend fun searchOffline(query: String): List<FeedCardItem> = withContext(Dispatchers.IO) {
        val safe = sanitizeFtsQuery(query)
        if (safe.isBlank()) return@withContext emptyList()
        runCatching { dao.searchFts(safe).map { it.toCardItem() } }.getOrDefault(emptyList())
    }

    suspend fun toggleSaved(id: String, saved: Boolean, profile: ServerProfile? = null) =
        withContext(Dispatchers.IO) {
            dao.setSaved(id, saved, nowMs())
            persistAndPushState(profile)
        }

    suspend fun dismiss(id: String, profile: ServerProfile? = null) = withContext(Dispatchers.IO) {
        dao.dismiss(id, nowMs())
        persistAndPushState(profile)
    }

    suspend fun restore(id: String, profile: ServerProfile? = null) = withContext(Dispatchers.IO) {
        dao.restore(id, nowMs())
        persistAndPushState(profile)
    }

    /**
     * Sunucudan zaten gelen zamanlanmış (`cron`/`scheduled`) oturumları Cronlar akışına
     * aktarır; kullanıcı `saved`/`dismissed` bayrakları Room tarafından korunur.
     */
    suspend fun ingestCronSessions(sessions: List<HermesSession>): Int = withContext(Dispatchers.IO) {
        val cronItems = sessions.filter { s ->
            val src = s.source?.trim()?.lowercase().orEmpty()
            src in setOf("cron", "scheduled", "scheduler", "automation", "timer")
        }.map { s ->
            val rawTitle = s.serverTitle?.takeIf { it.isNotBlank() && it != s.id }
                ?: s.displayName?.takeIf { it.isNotBlank() }
                ?: "Zamanlanmış Görev · ${s.id.takeLast(6)}"
            val tsMs = (s.activityTime * 1000.0).toLong().takeIf { it > 0L } ?: nowMs()
            FeedItemEntity(
                id = "cron-sess-${s.id}",
                source = "cron",
                author = "Hermes Cron",
                handle = s.model?.takeIf { it.isNotBlank() }?.let { "@$it" } ?: "@cron",
                title = rawTitle,
                summary = s.preview?.trim().orEmpty().ifBlank {
                    s.lastActivityDescription?.trim().orEmpty()
                },
                threadText = "",
                mediaType = "none",
                imageUrlsJson = "[]",
                sourceUrl = "",
                sessionId = s.id,
                pageKey = "sessions-bridge",
                publishedAtMs = tsMs,
            )
        }
        if (cronItems.isNotEmpty()) {
            dao.upsertFreshItems(cronItems)
            applyLocalStateBackupIfPresent()
        }
        cronItems.size
    }

    /**
     * Bağımsız HTTP yenilemesi:
     * 1. Önce sayfalı `feed-index.json` (`/api/feed/index` veya `/feed/feed-index.json`),
     * 2. Yoksa statik `/feed/x-feed.json` ve `/feed/cron-feed.json`,
     * 3. Son olarak `/api/feed/state` ile hafif favori/gizli bayrak senkronu.
     */
    suspend fun refreshFromServer(
        profile: ServerProfile?,
        maxPages: Int = 4,
    ): RefreshResult = withContext(Dispatchers.IO) {
        applyLocalStateBackupIfPresent()
        val xCfg = loadXConfig()
        var fetched = 0
        var pagesLoaded = 0
        var remoteSynced = false
        val summaryParts = mutableListOf<String>()
        var firstError: String? = null

        // 1. Hermes Mac / Sunucu akışı (MAC_BRIDGE veya AUTO modunda)
        val baseUrl = resolveBaseUrl(profile)
        if (baseUrl != null && (xCfg.mode == XConnectionMode.AUTO || xCfg.mode == XConnectionMode.MAC_BRIDGE)) {
            val token = profile?.token.orEmpty()
            val indexBody = fetchString("$baseUrl/api/feed/index", token)
                ?: fetchString("$baseUrl/feed/feed-index.json", token)

            if (indexBody != null) {
                val index = runCatching { FeedJson.decodeFromString<FeedIndexResponse>(indexBody) }.getOrNull()
                val selectedPages = index?.pages
                    ?.sortedByDescending { it.updatedAtMs }
                    ?.take(maxPages)
                    .orEmpty()
                for (page in selectedPages) {
                    val pageUrl = resolveRelativeUrl(baseUrl, page.url)
                    val pageBody = fetchString(pageUrl, token) ?: continue
                    val entities = parseFeedItemsJson(pageBody, defaultSource = page.source, pageKey = page.key)
                    if (entities.isNotEmpty()) {
                        dao.upsertFreshItems(entities)
                        fetched += entities.size
                        pagesLoaded++
                    }
                }
                if (pagesLoaded > 0) summaryParts += "Mac Akışı ($fetched)"
            } else {
                val xBody = fetchString("$baseUrl/feed/x-feed.json", token)
                if (xBody != null) {
                    val entities = parseFeedItemsJson(xBody, defaultSource = "x", pageKey = "x-feed")
                    if (entities.isNotEmpty()) {
                        dao.upsertFreshItems(entities)
                        fetched += entities.size
                        pagesLoaded++
                    }
                }
                val cronBody = fetchString("$baseUrl/feed/cron-feed.json", token)
                if (cronBody != null) {
                    val entities = parseFeedItemsJson(cronBody, defaultSource = "cron", pageKey = "cron-feed")
                    if (entities.isNotEmpty()) {
                        dao.upsertFreshItems(entities)
                        fetched += entities.size
                        pagesLoaded++
                    }
                }
            }
            remoteSynced = pullRemoteState(baseUrl, token)
        }

        // 2. X Bağlayıcısı (X API v2 / RSS-RSSHub Köprüsü / Özel Akış URL'leri)
        if (xCfg.hasActiveSource && xCfg.mode != XConnectionMode.MAC_BRIDGE) {
            val (xEntities, xReport) = xConnector.fetchConfiguredSources(xCfg)
            if (xEntities.isNotEmpty()) {
                dao.upsertFreshItems(xEntities)
                fetched += xEntities.size
                pagesLoaded++
            }
            val repSummary = xReport.summary()
            if (repSummary.isNotBlank()) summaryParts += repSummary
            if (xEntities.isEmpty() && xReport.warnings.isNotEmpty()) {
                firstError = xReport.warnings.first()
            }
            saveXConfig(
                xCfg.copy(
                    lastSyncAtMs = nowMs(),
                    lastSyncSummary = repSummary,
                )
            )
        }

        persistLocalStateBackup()

        RefreshResult(
            fetchedItems = fetched,
            pagesLoaded = pagesLoaded,
            remoteSynced = remoteSynced,
            summary = summaryParts.joinToString(" · "),
            error = firstError,
        )
    }

    internal suspend fun parseAndStorePage(
        rawJson: String,
        defaultSource: String = "x",
        pageKey: String = "",
    ): Int = withContext(Dispatchers.IO) {
        val entities = parseFeedItemsJson(rawJson, defaultSource, pageKey)
        if (entities.isNotEmpty()) dao.upsertFreshItems(entities)
        entities.size
    }

    internal suspend fun exportStateSnapshot(): FeedStateSyncDto = withContext(Dispatchers.IO) {
        FeedStateSyncDto(
            savedIds = dao.savedIds(),
            dismissedIds = dao.dismissedIds(),
            updatedAtMs = nowMs(),
        )
    }

    internal suspend fun importStateSnapshot(dto: FeedStateSyncDto) = withContext(Dispatchers.IO) {
        dao.applyRemoteSyncFlags(
            savedIds = dto.savedIds.toSet(),
            dismissedIds = dto.dismissedIds.toSet(),
            nowMs = dto.updatedAtMs.takeIf { it > 0L } ?: nowMs(),
        )
    }

    private suspend fun persistAndPushState(profile: ServerProfile?) = withContext(Dispatchers.IO) {
        val snapshot = exportStateSnapshot()
        try {
            stateFile.parentFile?.mkdirs()
            stateFile.writeText(FeedJson.encodeToString(snapshot))
        } catch (c: kotlinx.coroutines.CancellationException) {
            throw c
        } catch (_: Exception) {
        }
        val baseUrl = resolveBaseUrl(profile) ?: return@withContext
        val token = profile?.token.orEmpty()
        try {
            val req = Request.Builder()
                .url("$baseUrl/api/feed/state")
                .applyAuth(token)
                .put(FeedJson.encodeToString(snapshot).toRequestBody("application/json; charset=utf-8".toMediaType()))
                .build()
            http.newCall(req).execute().use { /* 404/offline fail-soft */ }
        } catch (c: kotlinx.coroutines.CancellationException) {
            throw c
        } catch (_: Exception) {
        }
    }

    private suspend fun persistLocalStateBackup() = withContext(Dispatchers.IO) {
        val snapshot = exportStateSnapshot()
        try {
            stateFile.parentFile?.mkdirs()
            stateFile.writeText(FeedJson.encodeToString(snapshot))
        } catch (c: kotlinx.coroutines.CancellationException) {
            throw c
        } catch (_: Exception) {
        }
    }

    private suspend fun applyLocalStateBackupIfPresent() = withContext(Dispatchers.IO) {
        if (!stateFile.exists()) return@withContext
        val dto = runCatching { FeedJson.decodeFromString<FeedStateSyncDto>(stateFile.readText()) }.getOrNull()
            ?: return@withContext
        if (dto.savedIds.isNotEmpty() || dto.dismissedIds.isNotEmpty()) {
            importStateSnapshot(dto)
        }
    }

    private suspend fun pullRemoteState(baseUrl: String, token: String): Boolean {
        val body = fetchString("$baseUrl/api/feed/state", token) ?: return false
        val dto = runCatching { FeedJson.decodeFromString<FeedStateSyncDto>(body) }.getOrNull()
            ?: return false
        importStateSnapshot(dto)
        return true
    }

    private fun fetchString(url: String, token: String): String? = runCatching {
        val req = Request.Builder()
            .url(url)
            .applyAuth(token)
            .get()
            .build()
        http.newCall(req).execute().use { res ->
            if (!res.isSuccessful) return null
            res.body?.string()
        }
    }.getOrNull()

    private fun Request.Builder.applyAuth(token: String): Request.Builder {
        if (token.isNotBlank()) header("Authorization", "Bearer $token")
        return this
    }

    companion object {
        fun resolveBaseUrl(profile: ServerProfile?): String? {
            if (profile == null) return null
            val candidate = (profile.activeUrl ?: profile.normalizedUrl).trim().trimEnd('/')
            return candidate.takeIf { it.startsWith("http://") || it.startsWith("https://") }
        }

        fun resolveRelativeUrl(baseUrl: String, url: String): String {
            val trimmed = url.trim()
            if (trimmed.startsWith("http://") || trimmed.startsWith("https://")) return trimmed
            val cleanBase = baseUrl.trimEnd('/')
            val cleanPath = trimmed.trimStart('/')
            return "$cleanBase/$cleanPath"
        }

        /** Hem `{ items: [...] }` hem de doğrudan `[...]` JSON dizi biçimlerini destekler. */
        fun parseFeedItemsJson(
            rawJson: String,
            defaultSource: String = "x",
            pageKey: String = "",
        ): List<FeedItemEntity> {
            val trimmed = rawJson.trim()
            if (trimmed.isEmpty()) return emptyList()
            val dtos: List<FeedItemDto> = if (trimmed.startsWith("[")) {
                runCatching { FeedJson.decodeFromString<List<FeedItemDto>>(trimmed) }
                    .getOrDefault(emptyList())
            } else {
                val page = runCatching { FeedJson.decodeFromString<FeedPageResponse>(trimmed) }.getOrNull()
                page?.items.orEmpty()
            }
            return dtos
                .filter { it.id.isNotBlank() }
                .map { it.toEntity(defaultSource = defaultSource, pageKey = pageKey) }
        }
    }
}
