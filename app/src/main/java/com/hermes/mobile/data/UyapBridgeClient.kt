package com.hermes.mobile.data

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import java.io.ByteArrayOutputStream
import java.security.SecureRandom
import java.util.concurrent.ConcurrentHashMap

/**
 * UYAP Plus (`com.udfpro.mobil`) ↔ Hermes Mobil iki yönlü yerel köprü sözleşmesi ve istemcisi.
 *
 * - Yön 1 (Hermes → UYAP Plus): `content://com.udfpro.mobil.hermesbridge` üzerinden
 *   aktif bilirkişi görevlerini listeler, yönetilen dosyaları arar, salt-okunur baytlarını
 *   veya `.udf` metin önizlemesini çeker; yerel dosya yoksa UYAP Plus'ı ilgili davada açar.
 * - Yön 2 (UYAP Plus → Hermes): `UyapTaskBridgeActivity` üzerinden gelen görev + ekli dosyaları
 *   tek kullanımlık bellek-içi nonce ([UyapTaskHandoff]) ile güvenli biçimde `MainActivity`'ye aktarır.
 */
object UyapBridgeContract {
    const val UYAP_PACKAGE = "com.udfpro.mobil"
    const val BRIDGE_AUTHORITY = "com.udfpro.mobil.hermesbridge"
    val BRIDGE_URI: Uri = Uri.parse("content://$BRIDGE_AUTHORITY")

    const val METHOD_PING = "ping"
    const val METHOD_LIST_CASES = "list_cases"
    const val METHOD_LIST_FILES = "list_files"
    const val METHOD_READ_TEXT_PREVIEW = "read_text_preview"

    const val ACTION_UYAP_TASK = "com.hermes.mobile.ACTION_UYAP_TASK"
    const val ACTION_REQUEST_CASE_FILES = "com.udfpro.mobil.ACTION_REQUEST_CASE_FILES"

    const val EXTRA_TASK_ID = "uyap_task_id"
    const val EXTRA_TASK_TITLE = "uyap_task_title"
    const val EXTRA_TASK_PROMPT = "uyap_task_prompt"
    const val EXTRA_SESSION_TITLE = "uyap_session_title"
    const val EXTRA_CASE_ESAS = "uyap_case_esas"
    const val EXTRA_CASE_COURT = "uyap_case_court"
    const val EXTRA_TASK_TYPE = "uyap_task_type"
    const val EXTRA_PROJECT_DOMAIN = "uyap_project_domain"
    const val EXTRA_AUTO_SEND = "uyap_auto_send"
    const val EXTRA_DRIVE_PATH = "uyap_drive_path"
    const val EXTRA_CASE_FOLDER = "uyap_case_folder"
    const val EXTRA_FILE_URIS = "uyap_file_uris"
    const val EXTRA_REQUEST_NOTE = "uyap_request_note"

    const val EXTRA_HANDOFF_NONCE = "hermes_uyap_task_nonce"

    /** Mac Gateway `_MANAGED_FILE_MAX_BYTES = 100 MB` ile uyumlu dosya aktarım tavanı. */
    const val MAX_FILE_BYTES = 100L * 1024L * 1024L
    const val MAX_ATTACHED_FILES = 25

    /**
     * Her UYAP dava gönderimi veya toplu dosya paketi için çakışmasız, ASCII-güvenli
     * ve kronolojik sıralı klasör adı üretir (`20261211_2255_Antalya_19_AHM_2026_443`).
     */
    fun buildSafeFolderName(
        caseFolder: String = "",
        mahkeme: String = "",
        esasNo: String = "",
        title: String = "",
        fallbackHint: String = "dosyalar",
        nowEpochMs: Long = System.currentTimeMillis(),
    ): String {
        val stamp = java.text.SimpleDateFormat("yyyyMMdd_HHmmss", java.util.Locale.US)
            .format(java.util.Date(nowEpochMs))
        val rawBase = when {
            caseFolder.isNotBlank() -> caseFolder
            mahkeme.isNotBlank() || esasNo.isNotBlank() -> listOf(mahkeme, esasNo).filter { it.isNotBlank() }.joinToString("_")
            title.isNotBlank() -> title
            else -> fallbackHint
        }
        val ascii = rawBase
            .replace('ğ', 'g').replace('Ğ', 'G')
            .replace('ü', 'u').replace('Ü', 'U')
            .replace('ş', 's').replace('Ş', 'S')
            .replace('ı', 'i').replace('İ', 'I')
            .replace('ö', 'o').replace('Ö', 'O')
            .replace('ç', 'c').replace('Ç', 'C')
            .replace(Regex("[^A-Za-z0-9._-]+"), "_")
            .replace(Regex("_+"), "_")
            .trim('_', '.', '-')
            .take(56)
            .ifBlank { "paket" }
        return "${stamp}_$ascii"
    }
}

@Serializable
data class UyapBridgeStatus(
    val installed: Boolean = false,
    val connected: Boolean = false,
    val app: String = "UYAP Plus",
    val version: String = "",
    val fileCount: Int = 0,
    val taskCount: Int = 0,
    val activeTaskCount: Int = 0,
    val error: String? = null,
)

@Serializable
data class UyapBridgeCase(
    val id: String = "",
    val mahkeme: String = "",
    val esasNo: String = "",
    val gorevTuru: String = "",
    val durum: String = "",
    val durumLabel: String = "",
    val teslimTarihiIso: String = "",
    val durusmaTarihiIso: String = "",
    val driveFolderPath: String = "",
    val notlar: String = "",
    val heyet: List<String> = emptyList(),
    val localFolder: String = "",
    val localFileCount: Int = 0,
)

@Serializable
data class UyapBridgeFile(
    val relPath: String = "",
    val name: String = "",
    val caseFolder: String = "",
    val root: String = "",
    val kind: String = "",
    val sizeBytes: Long = 0L,
    val lastModifiedMs: Long = 0L,
    val mimeType: String = "application/octet-stream",
    val contentUri: String = "",
)

data class UyapStagedFile(
    val stagedPath: String,
    val name: String,
    val mimeType: String,
    val sizeBytes: Long,
)

data class UyapIncomingTask(
    /** UYAP+'ın gönderilen dosyadan ürettiği oturum adı (`7ah-2026-601-kamulaştırma`); eski sürümde boş. */
    val sessionTitle: String = "",
    val taskId: String,
    val title: String,
    val prompt: String,
    val esasNo: String = "",
    val mahkeme: String = "",
    val taskType: String = "serbest",
    val projectDomain: String = "Adliye",
    val drivePath: String = "",
    val caseFolder: String = "",
    val autoSend: Boolean = true,
    val stagedFiles: List<UyapStagedFile> = emptyList(),
)

/**
 * Süreç içi tek kullanımlık kriptografik nonce el sıkışması.
 * `UyapTaskBridgeActivity` doğrulanan UYAP Plus görevini buraya koyar; `MainActivity`
 * yalnızca geçerli nonce ile bir kez tüketebilir (harici uygulama enjeksiyonu kapalı).
 */
object UyapTaskHandoff {
    private val rng = SecureRandom()
    private val pending = ConcurrentHashMap<String, UyapIncomingTask>()

    fun issue(task: UyapIncomingTask): String {
        val bytes = ByteArray(16)
        rng.nextBytes(bytes)
        val nonce = bytes.joinToString("") { "%02x".format(it) }
        pending[nonce] = task
        return nonce
    }

    fun consume(nonce: String?): UyapIncomingTask? {
        if (nonce.isNullOrBlank()) return null
        return pending.remove(nonce)
    }

    internal fun clearForTests() {
        pending.clear()
    }
}

class UyapBridgeClient(private val context: Context) {

    fun isInstalled(): Boolean = runCatching {
        val pm = context.packageManager
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            pm.getPackageInfo(UyapBridgeContract.UYAP_PACKAGE, PackageManager.PackageInfoFlags.of(0))
        } else {
            @Suppress("DEPRECATION")
            pm.getPackageInfo(UyapBridgeContract.UYAP_PACKAGE, 0)
        }
        true
    }.getOrDefault(false)

    fun ping(): UyapBridgeStatus {
        if (!isInstalled()) {
            return UyapBridgeStatus(
                installed = false,
                connected = false,
                error = "UYAP Plus (com.udfpro.mobil) bu telefonda yüklü değil.",
            )
        }
        return runCatching {
            val res = context.contentResolver.call(
                UyapBridgeContract.BRIDGE_URI,
                UyapBridgeContract.METHOD_PING,
                null,
                null,
            ) ?: return UyapBridgeStatus(
                installed = true,
                connected = false,
                error = "UYAP Plus köprü yanıt vermedi — UYAP Plus'ı v2.17.3+ sürümüne güncelleyin.",
            )
            val json = res.getString("json").orEmpty()
            parsePingJson(json)
        }.getOrElse { e ->
            UyapBridgeStatus(
                installed = true,
                connected = false,
                error = e.message ?: "UYAP Plus köprüsüne bağlanılamadı.",
            )
        }
    }

    fun listCases(query: String = "", limit: Int = 40): Result<List<UyapBridgeCase>> = runCatching {
        val extras = Bundle().apply {
            putString("query", query)
            putInt("limit", limit.coerceIn(1, 200))
        }
        val res = context.contentResolver.call(
            UyapBridgeContract.BRIDGE_URI,
            UyapBridgeContract.METHOD_LIST_CASES,
            query,
            extras,
        ) ?: error("UYAP Plus görev listesi alınamadı.")
        if (!res.getBoolean("ok", false)) error(res.getString("error") ?: "UYAP Plus görev listesi hatası.")
        parseCasesJson(res.getString("json").orEmpty())
    }

    fun listFiles(query: String = "", caseFolder: String = "", limit: Int = 80): Result<List<UyapBridgeFile>> = runCatching {
        val extras = Bundle().apply {
            putString("query", query)
            putString("case_folder", caseFolder)
            putInt("limit", limit.coerceIn(1, 250))
        }
        val res = context.contentResolver.call(
            UyapBridgeContract.BRIDGE_URI,
            UyapBridgeContract.METHOD_LIST_FILES,
            query,
            extras,
        ) ?: error("UYAP Plus dosya listesi alınamadı.")
        if (!res.getBoolean("ok", false)) error(res.getString("error") ?: "UYAP Plus dosya listesi hatası.")
        parseFilesJson(res.getString("json").orEmpty())
    }

    fun readTextPreview(relPath: String, maxChars: Int = 14_000): Result<String> = runCatching {
        val extras = Bundle().apply {
            putString("rel_path", relPath)
            putInt("max_chars", maxChars.coerceIn(500, 48_000))
        }
        val res = context.contentResolver.call(
            UyapBridgeContract.BRIDGE_URI,
            UyapBridgeContract.METHOD_READ_TEXT_PREVIEW,
            relPath,
            extras,
        ) ?: error("UYAP Plus dosya önizlemesi alınamadı.")
        if (!res.getBoolean("ok", false)) error(res.getString("error") ?: "Metin okunamadı.")
        res.getString("text").orEmpty()
    }

    /**
     * Büyük UYAP PDF/TIFF/UDF/ZIP dosyalarını (100 MB'a kadar) belleğe (`ByteArray`) almadan
     * doğrudan diske akış kopyalar ve sihirli bayt incelemesiyle üst verisini döndürür.
     */
    fun stageFileToDisk(
        file: UyapBridgeFile,
        destDir: java.io.File,
        maxBytes: Long = UyapBridgeContract.MAX_FILE_BYTES,
    ): Result<StagedIncomingItem> = runCatching {
        require(file.contentUri.startsWith("content://${UyapBridgeContract.BRIDGE_AUTHORITY}/")) {
            "Geçersiz UYAP dosya adresi"
        }
        destDir.mkdirs()
        val uri = Uri.parse(file.contentUri)
        val staged = ShareStaging.stage(
            input = context.contentResolver.openInputStream(uri),
            dir = destDir,
            token = java.util.UUID.randomUUID().toString().take(8),
            displayName = IncomingDocumentInspector.toAsciiServerFilename(file.name),
            maxBytes = maxBytes,
        ) ?: error("Dosya okunamadı veya ${maxBytes / (1024 * 1024)} MB sınırını aşıyor: ${file.name}")
        val inspected = IncomingDocumentInspector.inspect(staged, file.name, file.mimeType)
        StagedIncomingItem(
            stagedPath = inspected.file.absolutePath,
            displayName = inspected.displayName,
            mimeType = inspected.mimeType,
            sizeBytes = inspected.sizeBytes,
            isVisionImage = IncomingDocumentInspector.shouldAttachAsVisionImage(inspected),
            contextHint = inspected.contextHint,
        )
    }

    fun fetchFileBytes(file: UyapBridgeFile, maxBytes: Long = UyapBridgeContract.MAX_FILE_BYTES): Result<ByteArray> = runCatching {
        require(file.contentUri.startsWith("content://${UyapBridgeContract.BRIDGE_AUTHORITY}/")) {
            "Geçersiz UYAP dosya adresi"
        }
        val uri = Uri.parse(file.contentUri)
        val input = context.contentResolver.openInputStream(uri)
            ?: error("Dosya açılamadı: ${file.name}")
        input.use { stream ->
            val out = ByteArrayOutputStream()
            val buf = ByteArray(16 * 1024)
            var total = 0L
            while (true) {
                val n = stream.read(buf)
                if (n <= 0) break
                total += n
                if (total > maxBytes) {
                    error("Dosya boyut sınırını aşıyor (${maxBytes / (1024 * 1024)} MB): ${file.name}")
                }
                out.write(buf, 0, n)
            }
            out.toByteArray()
        }
    }

    /** UYAP Plus'ı ilgili dava klasörü veya Dosya Yöneticisi ile açarak kullanıcıdan belge ister. */
    fun openUyapToRequestFiles(esasNo: String = "", note: String = ""): Result<Unit> = runCatching {
        require(isInstalled()) { "UYAP Plus yüklü değil." }
        val intent = Intent(UyapBridgeContract.ACTION_REQUEST_CASE_FILES).apply {
            setPackage(UyapBridgeContract.UYAP_PACKAGE)
            putExtra(UyapBridgeContract.EXTRA_CASE_ESAS, esasNo.trim())
            putExtra(UyapBridgeContract.EXTRA_REQUEST_NOTE, note.trim())
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(intent)
    }

    companion object {
        fun parsePingJson(raw: String): UyapBridgeStatus {
            if (raw.isBlank()) return UyapBridgeStatus(installed = true, connected = false, error = "Boş köprü yanıtı")
            val parsed = runCatching { FeedJson.decodeFromString<UyapPingPayload>(raw) }.getOrNull()
                ?: return UyapBridgeStatus(installed = true, connected = false, error = "Köprü yanıtı çözümlenemedi")
            return UyapBridgeStatus(
                installed = true,
                connected = parsed.ok,
                app = parsed.app.ifBlank { "UYAP Plus" },
                version = parsed.version,
                fileCount = parsed.fileCount,
                taskCount = parsed.taskCount,
                activeTaskCount = parsed.activeTaskCount,
            )
        }

        fun parseCasesJson(raw: String): List<UyapBridgeCase> {
            if (raw.isBlank()) return emptyList()
            return runCatching { FeedJson.decodeFromString<List<UyapBridgeCase>>(raw) }.getOrDefault(emptyList())
        }

        fun parseFilesJson(raw: String): List<UyapBridgeFile> {
            if (raw.isBlank()) return emptyList()
            return runCatching { FeedJson.decodeFromString<List<UyapBridgeFile>>(raw) }.getOrDefault(emptyList())
        }

        fun isTrustedCallerReferrer(callingPackage: String?, referrer: Uri?): Boolean {
            if (callingPackage == UyapBridgeContract.UYAP_PACKAGE) return true
            if (referrer != null &&
                referrer.scheme.equals("android-app", ignoreCase = true) &&
                referrer.host == UyapBridgeContract.UYAP_PACKAGE
            ) {
                return true
            }
            return false
        }

        fun formatCasesForAgent(cases: List<UyapBridgeCase>): String {
            if (cases.isEmpty()) return "UYAP Plus üzerinde eşleşen bilirkişi dosyası bulunamadı."
            return buildString {
                appendLine("UYAP Plus Dosyaları (${cases.size}):")
                cases.forEachIndexed { idx, c ->
                    append("${idx + 1}. ${c.mahkeme} · ${c.esasNo} [${c.gorevTuru} · ${c.durumLabel}]")
                    if (c.teslimTarihiIso.isNotBlank()) append(" · Teslim: ${c.teslimTarihiIso}")
                    if (c.localFileCount > 0) append(" · ${c.localFileCount} yerel evrak (${c.localFolder})")
                    if (c.driveFolderPath.isNotBlank()) append(" · Drive: ${c.driveFolderPath}")
                    appendLine()
                }
            }.trim()
        }

        fun formatFilesForAgent(files: List<UyapBridgeFile>): String {
            if (files.isEmpty()) return "UYAP Plus üzerinde eşleşen yerel dosya bulunamadı."
            return buildString {
                appendLine("UYAP Plus Yönetilen Dosyalar (${files.size}):")
                files.forEachIndexed { idx, f ->
                    val kb = (f.sizeBytes / 1024L).coerceAtLeast(1L)
                    appendLine("${idx + 1}. ${f.name} [${f.kind}, ${kb} KB] · Klasör: ${f.caseFolder} · rel_path=${f.relPath}")
                }
            }.trim()
        }

        fun formatSize(bytes: Long): String = when {
            bytes < 1024L -> "$bytes B"
            bytes < 1024L * 1024L -> "${bytes / 1024L} KB"
            else -> String.format(java.util.Locale.US, "%.1f MB", bytes / (1024.0 * 1024.0))
        }
    }
}

@Serializable
private data class UyapPingPayload(
    val ok: Boolean = false,
    val app: String = "UYAP Plus",
    val version: String = "",
    @SerialName("fileCount") val fileCount: Int = 0,
    @SerialName("taskCount") val taskCount: Int = 0,
    @SerialName("activeTaskCount") val activeTaskCount: Int = 0,
)
