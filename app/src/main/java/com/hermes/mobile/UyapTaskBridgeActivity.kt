package com.hermes.mobile

import android.app.Activity
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.OpenableColumns
import android.widget.Toast
import com.hermes.mobile.data.DiagLog
import com.hermes.mobile.data.UyapBridgeClient
import com.hermes.mobile.data.UyapBridgeContract
import com.hermes.mobile.data.UyapIncomingTask
import com.hermes.mobile.data.UyapStagedFile
import com.hermes.mobile.data.UyapTaskHandoff
import java.io.File
import java.io.FileOutputStream
import java.util.UUID

/**
 * UYAP Plus (`com.udfpro.mobil`) → Hermes Mobil görev ve dosya kabul vekili.
 *
 * Güvenlik ve bellek koruması:
 * - Yalnızca çekirdek doğrulamalı `com.udfpro.mobil` kaynağından gelen `ACTION_UYAP_TASK`
 *   niyetlerini kabul eder (`callingPackage` / `Activity.getReferrer()`).
 * - Gelen `content://` URI'larını boyut sınırıyla (`12 MB` / dosya, en fazla 10 dosya)
 *   özel `cacheDir/uyap_bridge_inbox` klasörüne akış kopyalar.
 * - `UyapTaskHandoff` tek kullanımlık kriptografik nonce ile `MainActivity`'ye devreder.
 */
class UyapTaskBridgeActivity : Activity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        handleIncomingTask(intent)
        finish()
    }

    private fun handleIncomingTask(incoming: Intent?) {
        if (incoming == null || incoming.action != UyapBridgeContract.ACTION_UYAP_TASK) {
            DiagLog.w("UyapBridge", "geçersiz aksiyon reddedildi: ${incoming?.action}")
            return
        }
        val ref = referrer
        if (!UyapBridgeClient.isTrustedCallerReferrer(callingPackage, ref)) {
            DiagLog.w("UyapBridge", "yetkisiz kaynak reddedildi: calling=$callingPackage referrer=$ref")
            Toast.makeText(this, "Yetkisiz görev kaynağı reddedildi.", Toast.LENGTH_SHORT).show()
            return
        }

        val prompt = incoming.getStringExtra(UyapBridgeContract.EXTRA_TASK_PROMPT)?.trim().orEmpty()
        val title = incoming.getStringExtra(UyapBridgeContract.EXTRA_TASK_TITLE)?.trim().orEmpty()
        val esasNo = incoming.getStringExtra(UyapBridgeContract.EXTRA_CASE_ESAS)?.trim().orEmpty()
        val mahkeme = incoming.getStringExtra(UyapBridgeContract.EXTRA_CASE_COURT)?.trim().orEmpty()
        val taskType = incoming.getStringExtra(UyapBridgeContract.EXTRA_TASK_TYPE)?.trim().orEmpty().ifBlank { "serbest" }
        val domain = incoming.getStringExtra(UyapBridgeContract.EXTRA_PROJECT_DOMAIN)?.trim().orEmpty().ifBlank { "Adliye" }
        val drivePath = incoming.getStringExtra(UyapBridgeContract.EXTRA_DRIVE_PATH)?.trim().orEmpty()
        val rawCaseFolder = incoming.getStringExtra(UyapBridgeContract.EXTRA_CASE_FOLDER)?.trim().orEmpty()
        val folderSlug = UyapBridgeContract.buildSafeFolderName(
            caseFolder = rawCaseFolder,
            mahkeme = mahkeme,
            esasNo = esasNo,
            title = title,
            fallbackHint = taskType.ifBlank { "uyap_evrak" },
        )
        val autoSend = incoming.getBooleanExtra(UyapBridgeContract.EXTRA_AUTO_SEND, true)
        val taskId = incoming.getStringExtra(UyapBridgeContract.EXTRA_TASK_ID)?.trim().orEmpty()
            .ifBlank { UUID.randomUUID().toString() }

        val uris = collectIncomingUris(incoming)
        val stagedFiles = stageIncomingUris(uris, folderSlug)
        if (prompt.isBlank() && stagedFiles.isEmpty()) {
            DiagLog.w("UyapBridge", "boş UYAP görevi atlandı")
            return
        }

        val task = UyapIncomingTask(
            sessionTitle = incoming.getStringExtra(UyapBridgeContract.EXTRA_SESSION_TITLE)?.trim().orEmpty(),
            taskId = taskId,
            title = title.ifBlank { esasNo.ifBlank { "UYAP Görevi" } },
            prompt = prompt,
            esasNo = esasNo,
            mahkeme = mahkeme,
            taskType = taskType,
            projectDomain = domain,
            drivePath = drivePath,
            caseFolder = folderSlug,
            autoSend = autoSend,
            stagedFiles = stagedFiles,
        )
        val nonce = UyapTaskHandoff.issue(task)
        DiagLog.i("UyapBridge", "görev alındı: esas=$esasNo dosyalar=${stagedFiles.size} autoSend=$autoSend")

        val forward = Intent(this, MainActivity::class.java).apply {
            action = UyapBridgeContract.ACTION_UYAP_TASK
            putExtra(UyapBridgeContract.EXTRA_HANDOFF_NONCE, nonce)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        }
        startActivity(forward)
    }

    private fun collectIncomingUris(intent: Intent): List<Uri> {
        val out = LinkedHashSet<Uri>()
        val extraList: ArrayList<Uri>? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            intent.getParcelableArrayListExtra(UyapBridgeContract.EXTRA_FILE_URIS, Uri::class.java)
        } else {
            @Suppress("DEPRECATION")
            intent.getParcelableArrayListExtra(UyapBridgeContract.EXTRA_FILE_URIS)
        }
        extraList?.forEach { out.add(it) }
        intent.clipData?.let { cd ->
            for (i in 0 until cd.itemCount) {
                cd.getItemAt(i)?.uri?.let { out.add(it) }
            }
        }
        return out.take(UyapBridgeContract.MAX_ATTACHED_FILES)
    }

    private fun stageIncomingUris(uris: List<Uri>, folderSlug: String): List<UyapStagedFile> {
        if (uris.isEmpty()) return emptyList()
        val inbox = File(cacheDir, "uyap_bridge_inbox").apply { mkdirs() }
        // Eski tek kullanımlık önbellek artıklarını temizle (1 saatten eski dosya ve klasörler)
        val cutoff = System.currentTimeMillis() - 3_600_000L
        inbox.listFiles()?.forEach { f ->
            if (f.lastModified() < cutoff) {
                runCatching { if (f.isDirectory) f.deleteRecursively() else f.delete() }
            }
        }
        val taskDir = File(inbox, folderSlug).apply { mkdirs() }
        val usedNames = HashSet<String>()

        val out = mutableListOf<UyapStagedFile>()
        for (uri in uris) {
            runCatching {
                val rawName = queryDisplayName(uri)
                val safeName = rawName.substringAfterLast('/').substringAfterLast('\\')
                    .replace(Regex("[^0-9A-Za-z._\\-ğüşöçıİĞÜŞÖÇ +]"), "_")
                    .trim('_', ' ', '.')
                    .ifBlank { "uyap_evrak_${out.size + 1}.bin" }
                    .take(110)
                val uniqueName = deduplicateFileName(safeName, usedNames)
                val mime = contentResolver.getType(uri) ?: "application/octet-stream"
                val dest = File(taskDir, uniqueName)
                var total = 0L
                contentResolver.openInputStream(uri)?.use { input ->
                    FileOutputStream(dest).use { fos ->
                        val buf = ByteArray(16 * 1024)
                        while (true) {
                            val n = input.read(buf)
                            if (n <= 0) break
                            total += n
                            if (total > UyapBridgeContract.MAX_FILE_BYTES) {
                                error("Dosya ${UyapBridgeContract.MAX_FILE_BYTES / (1024 * 1024)} MB sınırını aşıyor: $safeName")
                            }
                            fos.write(buf, 0, n)
                        }
                    }
                } ?: error("URI açılamadı: $uri")
                if (total <= 0L) {
                    runCatching { dest.delete() }
                    error("Boş dosya: $safeName")
                }
                out += UyapStagedFile(
                    stagedPath = dest.absolutePath,
                    name = uniqueName,
                    mimeType = mime,
                    sizeBytes = total,
                )
            }.onFailure { err ->
                DiagLog.w("UyapBridge", "ek kopyalanamadı ($uri): ${err.message}")
            }
        }
        return out
    }

    private fun deduplicateFileName(name: String, usedLower: MutableSet<String>): String {
        if (usedLower.add(name.lowercase())) return name
        val dot = name.lastIndexOf('.')
        val stem = if (dot > 0) name.substring(0, dot) else name
        val ext = if (dot > 0) name.substring(dot) else ""
        var n = 2
        while (true) {
            val candidate = "${stem}_$n$ext"
            if (usedLower.add(candidate.lowercase())) return candidate
            n++
        }
    }

    private fun queryDisplayName(uri: Uri): String =
        runCatching {
            contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                val idx = c.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                if (idx >= 0 && c.moveToFirst()) c.getString(idx) else null
            }
        }.getOrNull() ?: uri.lastPathSegment ?: "uyap_belge.bin"
}
