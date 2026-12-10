package com.hermes.mobile

import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.OpenableColumns
import androidx.activity.ComponentActivity
import com.hermes.mobile.data.DiagLog
import com.hermes.mobile.data.IncomingDocumentInspector
import com.hermes.mobile.data.ShareBatchHandoff
import com.hermes.mobile.data.ShareHandoff
import com.hermes.mobile.data.ShareStaging
import com.hermes.mobile.data.StagedIncomingItem
import java.util.Locale
import java.util.UUID

/**
 * Şeffaf dış belge/mesaj/medya alım vekili.
 *
 * WhatsApp, WhatsApp Business, UYAP Plus, resmi UYAP, Dosyalar, E-posta ve Galeriden gelen:
 * - Tekli paylaşım (`Intent.ACTION_SEND`),
 * - Çoklu dosya/görsel paylaşımı (`Intent.ACTION_SEND_MULTIPLE`, 30 dosyaya kadar),
 * - "Birlikte Aç / Open with" (`Intent.ACTION_VIEW`, [DocumentViewProxyActivity] üzerinden)
 * niyetlerini yakalar.
 *
 * Her URI sabit bellekle `cacheDir/share_inbox` içine akış kopyalanır (100 MB/dosya),
 * [IncomingDocumentInspector] ile sihirli bayt taraması yapılarak WhatsApp'ın `.bin` /
 * `application/octet-stream` olarak ilettiği `.udf`, `.imzali.udf`, `.pdf`, `.docx`, `.xlsx`,
 * `.tif`, `.ogg`/`.opus` ses kaydı ve `.zip` sohbet arşivlerinin gerçek uzantısı ve Türkçe
 * dosya adı kurtarılır; eşlik eden mesaj/başlık metniyle birlikte `MainActivity`'ye devredilir.
 */
open class ShareProxyActivity : ComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val source = intent

        ShareStaging.purgeStale(ShareStaging.inboxDir(cacheDir), olderThanMs = 3_600_000L)

        val action = source?.action.orEmpty()
        val isSupportedAction = action == Intent.ACTION_SEND ||
            action == Intent.ACTION_SEND_MULTIPLE ||
            action == Intent.ACTION_VIEW

        if (!isSupportedAction) {
            finish()
            return
        }

        val uris = collectIncomingUris(source)
        val sharedText = extractCombinedSharedText(source, hasFiles = uris.isNotEmpty())
        val inbox = ShareStaging.inboxDir(cacheDir)

        val stagedItems = mutableListOf<StagedIncomingItem>()
        var rejectedInternal = false
        var unreadableCount = 0
        var oversizedLabel: String? = null

        for ((index, uri) in uris.withIndex()) {
            if (!isSafeExternalShareUri(uri, packageName)) {
                DiagLog.w(TAG, "güvensiz veya dahili paylaşım URI reddedildi: scheme=${uri.scheme} authority=${uri.authority}")
                rejectedInternal = true
                continue
            }
            val (rawName, queriedBytes) = queryMeta(uri)
            if (queriedBytes > MAX_SINGLE_FILE_BYTES) {
                oversizedLabel = "$rawName (${formatBytes(queriedBytes)} > 100 MB sınırı)"
                DiagLog.w(TAG, "paylaşım dosyası 100 MB sunucu sınırını aşıyor: $oversizedLabel")
                continue
            }
            val rawMime = runCatching { contentResolver.getType(uri) }.getOrNull()
            val token = "${UUID.randomUUID().toString().take(8)}_$index"
            val stagedFile = runCatching {
                ShareStaging.stage(
                    input = contentResolver.openInputStream(uri),
                    dir = inbox,
                    token = token,
                    displayName = IncomingDocumentInspector.toAsciiServerFilename(rawName),
                    maxBytes = MAX_SINGLE_FILE_BYTES,
                )
            }.getOrNull()

            if (stagedFile == null || !stagedFile.isFile) {
                unreadableCount++
                DiagLog.w(TAG, "paylaşım staging başarısız: $rawName (${formatBytes(queriedBytes)})")
                continue
            }

            val inspected = IncomingDocumentInspector.inspect(
                file = stagedFile,
                rawDisplayName = rawName,
                declaredMime = rawMime,
            )
            stagedItems += StagedIncomingItem(
                stagedPath = inspected.file.absolutePath,
                displayName = inspected.displayName,
                mimeType = inspected.mimeType,
                sizeBytes = inspected.sizeBytes,
                isVisionImage = IncomingDocumentInspector.shouldAttachAsVisionImage(inspected),
                contextHint = inspected.contextHint,
            )
        }

        val firstItem = stagedItems.firstOrNull()
        val fileNote: String? = when {
            stagedItems.size == 1 -> "${firstItem!!.displayName} (${formatBytes(firstItem.sizeBytes)})"
            stagedItems.size > 1 -> {
                val totalBytes = stagedItems.sumOf { it.sizeBytes }
                "${stagedItems.size} dosya (${formatBytes(totalBytes)}): " +
                    stagedItems.take(3).joinToString(", ") { it.displayName }
            }
            rejectedInternal -> "Güvenlik nedeniyle dahili dosya paylaşımı reddedildi"
            oversizedLabel != null -> oversizedLabel
            unreadableCount > 0 -> "paylasilan-dosya (okunamadı)"
            else -> null
        }

        // UDF esas no veya WhatsApp ZIP/ses kaydı ipucu varsa ve kullanıcı metni boşsa bağlam notu üretmez,
        // ek üst verisini yalnız DiagLog'da ve gerekirse ek etiketinde tutar; var olan mesaj metni aynen korunur.
        val batchId = if (stagedItems.isNotEmpty()) ShareBatchHandoff.issue(stagedItems) else null

        val handoff = Intent(this, MainActivity::class.java).apply {
            putExtra(ShareHandoff.EXTRA_IS_SHARE, true)
            putExtra(ShareHandoff.EXTRA_SHARED_TEXT, sharedText)
            putExtra(ShareHandoff.EXTRA_SHARED_FILE, fileNote)
            putExtra(ShareHandoff.EXTRA_SHARE_TOKEN, ShareHandoff.secret)
            firstItem?.stagedPath?.let { putExtra(ShareHandoff.EXTRA_STAGED_FILE, it) }
            batchId?.let { putExtra(ShareHandoff.EXTRA_SHARE_BATCH_ID, it) }
            addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        }
        startActivity(handoff)
        finish()
    }

    private fun collectIncomingUris(source: Intent?): List<Uri> {
        if (source == null) return emptyList()
        val found = LinkedHashSet<Uri>()
        when (source.action) {
            Intent.ACTION_SEND -> {
                val single: Uri? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    source.getParcelableExtra(Intent.EXTRA_STREAM, Uri::class.java)
                } else {
                    @Suppress("DEPRECATION")
                    source.getParcelableExtra(Intent.EXTRA_STREAM)
                }
                if (single != null) found.add(single)
            }
            Intent.ACTION_SEND_MULTIPLE -> {
                val list: ArrayList<Uri>? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    source.getParcelableArrayListExtra(Intent.EXTRA_STREAM, Uri::class.java)
                } else {
                    @Suppress("DEPRECATION")
                    source.getParcelableArrayListExtra(Intent.EXTRA_STREAM)
                }
                list?.forEach { found.add(it) }
            }
            Intent.ACTION_VIEW -> {
                source.data?.let { found.add(it) }
            }
        }
        source.clipData?.let { cd ->
            for (i in 0 until cd.itemCount) {
                cd.getItemAt(i)?.uri?.let { found.add(it) }
            }
        }
        return found.take(MAX_SHARED_FILES)
    }

    /**
     * WhatsApp / E-posta / UYAP paylaşımlarında `EXTRA_SUBJECT`, `EXTRA_TEXT` ve `ClipData`
     * içindeki açıklama veya iletilen mesaj metinlerini hiçbirini düşürmeden, kopya tekrarı
     * yapmadan birleştirir.
     */
    private fun extractCombinedSharedText(source: Intent?, hasFiles: Boolean): String? {
        if (source == null) return null
        val parts = LinkedHashSet<String>()
        val subject = source.getStringExtra(Intent.EXTRA_SUBJECT)?.trim().orEmpty()
        val extraText = source.getStringExtra(Intent.EXTRA_TEXT)?.trim()
            ?: source.getCharSequenceExtra(Intent.EXTRA_TEXT)?.toString()?.trim()
            ?: ""

        if (subject.isNotBlank() && !extraText.contains(subject, ignoreCase = true)) {
            parts.add(subject)
        }
        if (extraText.isNotBlank()) {
            parts.add(extraText)
        }

        // Bazı uygulamalar metni yalnız ClipData içine koyar (veya dosya açıklamasıyla birlikte verir).
        source.clipData?.let { cd ->
            for (i in 0 until cd.itemCount) {
                val item = cd.getItemAt(i) ?: continue
                if (item.uri != null && hasFiles) {
                    // URI öğesinin yanındaki metin varsa al, URI string'inin kendisini metin sanma.
                    val t = item.text?.toString()?.trim().orEmpty()
                    if (t.isNotBlank() && !t.startsWith("content://") && !t.startsWith("file://")) {
                        parts.add(t)
                    }
                } else if (item.uri == null) {
                    val t = item.text?.toString()?.trim().orEmpty()
                    if (t.isNotBlank()) parts.add(t)
                }
            }
        }
        return parts.joinToString("\n\n").trim().takeIf { it.isNotBlank() }
    }

    /** İçerik sağlayıcıdan ad + boyut sorar (OpenableColumns; yedek AFD). */
    private fun queryMeta(uri: Uri): Pair<String, Long> {
        var name = uri.lastPathSegment ?: "paylasilan-dosya"
        var bytes = -1L
        runCatching {
            contentResolver.query(uri, null, null, null, null)?.use { c ->
                val nameIdx = c.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                val sizeIdx = c.getColumnIndex(OpenableColumns.SIZE)
                if (c.moveToFirst()) {
                    if (nameIdx >= 0 && !c.isNull(nameIdx)) name = c.getString(nameIdx)
                    if (sizeIdx >= 0 && !c.isNull(sizeIdx)) bytes = c.getLong(sizeIdx)
                }
            }
        }
        if (bytes < 0L) {
            runCatching {
                contentResolver.openAssetFileDescriptor(uri, "r")?.use { fd ->
                    if (fd.declaredLength >= 0) bytes = fd.declaredLength
                }
            }
        }
        return name to bytes
    }

    private fun formatBytes(bytes: Long): String {
        if (bytes <= 0L) return "boyut bilinmiyor"
        val kb = bytes / 1024.0
        return if (kb < 1024) String.format(Locale.US, "%.0f KB", kb)
        else String.format(Locale.US, "%.1f MB", kb / 1024.0)
    }

    companion object {
        private const val TAG = "ShareProxy"
        const val MAX_SHARED_FILES = 30
        /** Mac Gateway `_MANAGED_FILE_MAX_BYTES = 100 MB` ile birebir uyumlu tek dosya üst sınırı. */
        const val MAX_SINGLE_FILE_BYTES = 100L * 1024L * 1024L

        /**
         * Rejects file:// URIs and Hermes's own FileProvider/content authorities to prevent
         * intent-redirection exfiltration of private app data via exported ShareProxyActivity.
         */
        internal fun isSafeExternalShareUri(uri: Uri, ownPackageName: String): Boolean {
            if (uri.scheme != android.content.ContentResolver.SCHEME_CONTENT) return false
            val authority = uri.authority?.lowercase(Locale.ROOT).orEmpty()
            val pkg = ownPackageName.lowercase(Locale.ROOT)
            if (authority.isBlank() || authority == pkg || authority.startsWith("$pkg.")) return false
            return true
        }
    }
}

/**
 * WhatsApp, Dosyalar ve E-posta uygulamalarında belgeye dokunulduğunda çıkan
 * **"Birlikte Aç / Open with"** seçicisinde `"Hermes ile İncele"` seçeneğini sunan vekil.
 */
class DocumentViewProxyActivity : ShareProxyActivity()
