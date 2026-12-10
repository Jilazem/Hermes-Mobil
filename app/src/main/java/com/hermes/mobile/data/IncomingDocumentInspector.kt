package com.hermes.mobile.data

import java.io.File
import java.io.FileInputStream
import java.util.Locale
import java.util.zip.ZipInputStream

/**
 * WhatsApp, UYAP, Dosyalar ve diğer uygulamalardan paylaşılan veya "Birlikte Aç" ile gelen
 * belgelerin sihirli bayt (magic-byte) + ZIP kapsayıcı yapısını diske akışlı okuyarak çözümleyen,
 * `.bin` / `DOC-YYYYMMDD-WAxxxx` / uzantısız dosyaların gerçek türünü ve Türkçe dosya adını
 * kurtaran saf JVM motoru (belleğe tüm dosyayı almaz).
 */
object IncomingDocumentInspector {

    enum class DetectedKind(
        val ext: String,
        val mimeType: String,
        val labelTr: String,
        val isVisionImage: Boolean = false,
    ) {
        SIGNED_UDF("udf", "application/udf", "İmzalı UYAP UDF"),
        UDF("udf", "application/udf", "UYAP UDF"),
        PDF("pdf", "application/pdf", "PDF Belgesi"),
        DOCX(
            "docx",
            "application/vnd.openxmlformats-officedocument.wordprocessingml.document",
            "Word Belgesi",
        ),
        XLSX(
            "xlsx",
            "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",
            "Excel Tablosu",
        ),
        PPTX(
            "pptx",
            "application/vnd.openxmlformats-officedocument.presentationml.presentation",
            "PowerPoint Sunumu",
        ),
        DOC("doc", "application/msword", "Word Belgesi (.doc)"),
        XLS("xls", "application/vnd.ms-excel", "Excel Tablosu (.xls)"),
        TIFF("tif", "image/tiff", "TIFF Tarama / Kroki"),
        JPEG("jpg", "image/jpeg", "JPEG Görsel", isVisionImage = true),
        PNG("png", "image/png", "PNG Görsel", isVisionImage = true),
        WEBP("webp", "image/webp", "WebP Görsel", isVisionImage = true),
        GIF("gif", "image/gif", "GIF Görsel", isVisionImage = true),
        WHATSAPP_ZIP("zip", "application/zip", "WhatsApp Sohbet Dışa Aktarımı (ZIP)"),
        ZIP("zip", "application/zip", "ZIP Arşivi"),
        RAR("rar", "application/vnd.rar", "RAR Arşivi"),
        SEVEN_Z("7z", "application/x-7z-compressed", "7z Arşivi"),
        WHATSAPP_TXT("txt", "text/plain", "WhatsApp Sohbet Dökümü"),
        TEXT("txt", "text/plain", "Metin Belgesi"),
        CSV("csv", "text/csv", "CSV Tablosu"),
        JSON("json", "application/json", "JSON Verisi"),
        XML("xml", "application/xml", "XML Belgesi"),
        OGG_OPUS("ogg", "audio/ogg", "WhatsApp Ses Kaydı / OGG"),
        M4A("m4a", "audio/mp4", "Ses Kaydı (.m4a)"),
        MP3("mp3", "audio/mpeg", "Ses Dosyası (.mp3)"),
        WAV("wav", "audio/wav", "Ses Dosyası (.wav)"),
        MP4("mp4", "video/mp4", "Video (.mp4)"),
        UNKNOWN("bin", "application/octet-stream", "Dosya"),
    }

    data class InspectedIncomingFile(
        val file: File,
        val displayName: String,
        val safeServerName: String,
        val mimeType: String,
        val kind: DetectedKind,
        val sizeBytes: Long,
        /** UDF veya WhatsApp dökümü ise tespit edilen kısa üst-veri ipucu (esas no, ileti sayısı vb.). */
        val contextHint: String? = null,
    )

    private val GENERIC_EXTENSIONS = setOf("", "bin", "dat", "tmp", "octet-stream", "attachment")
    private const val MAX_VISION_IMAGE_BYTES = 15L * 1024L * 1024L
    private const val MAX_ZIP_ENTRIES_SCAN = 200

    /**
     * Disk üzerindeki staging kopyasını yalnızca başlık ve ZIP dizin girdilerini tarayarak inceler;
     * 100 MB'lık PDF veya ZIP dosyasında dahi birkaç KB bellek kullanır.
     */
    fun inspect(
        file: File,
        rawDisplayName: String?,
        declaredMime: String? = null,
    ): InspectedIncomingFile {
        val size = if (file.isFile) file.length() else 0L
        val cleanedDisplay = cleanTurkishDisplayName(rawDisplayName)
        val rawExt = extractExtension(cleanedDisplay)

        val header = ByteArray(4096)
        val headerRead = if (file.isFile && size > 0L) {
            runCatching {
                FileInputStream(file).use { fis -> fis.read(header) }.coerceAtLeast(0)
            }.getOrDefault(0)
        } else 0

        val (detected, hint) = detectFromContent(file, header, headerRead, rawExt, declaredMime)
        val resolvedName = resolveFinalDisplayName(cleanedDisplay, rawExt, detected)
        val resolvedMime = when {
            detected != DetectedKind.UNKNOWN -> detected.mimeType
            !declaredMime.isNullOrBlank() && declaredMime != "application/octet-stream" && declaredMime != "*/*" ->
                declaredMime
            else -> mimeFromExtension(extractExtension(resolvedName))
        }
        return InspectedIncomingFile(
            file = file,
            displayName = resolvedName,
            safeServerName = toAsciiServerFilename(resolvedName),
            mimeType = resolvedMime,
            kind = detected,
            sizeBytes = size,
            contextHint = hint,
        )
    }

    /** Görsel modeline doğrudan `image.attach_bytes` ile gönderilebilecek makul boyutlu görsel mi? */
    fun shouldAttachAsVisionImage(inspected: InspectedIncomingFile): Boolean =
        inspected.kind.isVisionImage && inspected.sizeBytes in 1L..MAX_VISION_IMAGE_BYTES

    /** Türkçe harfleri koruyarak yol enjeksiyonunu ve kontrol karakterlerini temizler. */
    fun cleanTurkishDisplayName(raw: String?): String {
        val leaf = raw.orEmpty()
            .substringAfterLast('/')
            .substringAfterLast('\\')
            .replace(Regex("[\\u0000-\\u001F\\u007F]"), "")
            .replace(Regex("""[<>:"|?*]"""), "_")
            .trim()
        // Parantez ve Türkçe harfleri koru, yalnız ardışık boşlukları tekleştir.
        val normalized = leaf.replace(Regex("\\s+"), " ").take(120).trim('.', ' ')
        return normalized.ifBlank { "paylasilan_belge" }
    }

    /** Sunucu yükleme yolu için Türkçe harfleri okunaklı ASCII'ye çevirir (`Bilirkişi` -> `Bilirkisi`). */
    fun toAsciiServerFilename(name: String): String {
        val map = mapOf(
            'ğ' to 'g', 'Ğ' to 'G',
            'ü' to 'u', 'Ü' to 'U',
            'ş' to 's', 'Ş' to 'S',
            'ı' to 'i', 'İ' to 'I',
            'ö' to 'o', 'Ö' to 'O',
            'ç' to 'c', 'Ç' to 'C',
        )
        val sb = StringBuilder(name.length)
        for (ch in name) {
            sb.append(map[ch] ?: ch)
        }
        return sb.toString()
            .substringAfterLast('/')
            .substringAfterLast('\\')
            .replace(Regex("""[^A-Za-z0-9._-]+"""), "_")
            .trim('_')
            .take(110)
            .ifBlank { "belge.bin" }
    }

    private fun extractExtension(name: String): String {
        val dot = name.lastIndexOf('.')
        if (dot <= 0 || dot == name.length - 1) return ""
        return name.substring(dot + 1).lowercase(Locale.ROOT)
    }

    private fun resolveFinalDisplayName(
        cleanedDisplay: String,
        rawExt: String,
        detected: DetectedKind,
    ): String {
        if (detected == DetectedKind.UNKNOWN) {
            return if (rawExt.isEmpty()) "$cleanedDisplay.bin" else cleanedDisplay
        }
        // Uzantı zaten doğruysa veya eşanlamlıysa dokunma (.jpeg / .jpg, .tiff / .tif, .opus / .ogg).
        val equivalent = when (detected) {
            DetectedKind.JPEG -> setOf("jpg", "jpeg")
            DetectedKind.TIFF -> setOf("tif", "tiff")
            DetectedKind.OGG_OPUS -> setOf("ogg", "opus", "oga")
            DetectedKind.SIGNED_UDF, DetectedKind.UDF -> setOf("udf")
            else -> setOf(detected.ext)
        }
        if (rawExt in equivalent) return cleanedDisplay

        // WhatsApp/UYAP genel uzantısı (.bin, .dat, uzantısız) ise gerçek uzantıyı tak.
        if (rawExt in GENERIC_EXTENSIONS) {
            val stem = if (rawExt.isEmpty()) cleanedDisplay else cleanedDisplay.substringBeforeLast('.')
            return "${stem.ifBlank { "belge" }}.${detected.ext}"
        }

        // Bilinen kapsayıcı sihirli baytı kesin konuşuyorsa (ör. .zip uzantılı ama gerçekte .udf)
        if ((detected == DetectedKind.UDF || detected == DetectedKind.SIGNED_UDF) && rawExt == "zip") {
            return "${cleanedDisplay.substringBeforeLast('.')}.udf"
        }
        return cleanedDisplay
    }

    private fun detectFromContent(
        file: File,
        h: ByteArray,
        n: Int,
        rawExt: String,
        declaredMime: String?,
    ): Pair<DetectedKind, String?> {
        if (n >= 4) {
            // 1. PDF (%PDF) — bazı tarayıcılar başında birkaç bayt boşluk bırakabilir
            val pdfIdx = indexOfAscii(h, minOf(n, 64), "%PDF-")
            if (pdfIdx >= 0) return DetectedKind.PDF to null

            // 2. ZIP tabanlı kapsayıcılar (UDF, İmzalı UDF, DOCX, XLSX, PPTX, WhatsApp ZIP, genel ZIP)
            if (h[0] == 'P'.code.toByte() && h[1] == 'K'.code.toByte() &&
                (h[2] == 3.toByte() || h[2] == 5.toByte()) &&
                (h[3] == 4.toByte() || h[3] == 6.toByte())
            ) {
                return inspectZipContainer(file)
            }

            // 2b. RAR (Rar!\x1A\x07) ve 7z (7z\xBC\xAF\x27\x1C)
            if (n >= 6 && h[0] == 'R'.code.toByte() && h[1] == 'a'.code.toByte() &&
                h[2] == 'r'.code.toByte() && h[3] == '!'.code.toByte() && h[4] == 0x1A.toByte()
            ) {
                return DetectedKind.RAR to null
            }
            if (n >= 6 && h[0] == '7'.code.toByte() && h[1] == 'z'.code.toByte() &&
                h[2] == 0xBC.toByte() && h[3] == 0xAF.toByte()
            ) {
                return DetectedKind.SEVEN_Z to null
            }

            // 3. Eski MS Office OLE2 Compound File (D0 CF 11 E0)
            if (n >= 8 && h[0] == 0xD0.toByte() && h[1] == 0xCF.toByte() &&
                h[2] == 0x11.toByte() && h[3] == 0xE0.toByte()
            ) {
                return when (rawExt) {
                    "xls" -> DetectedKind.XLS to null
                    else -> DetectedKind.DOC to null
                }
            }

            // 4. TIFF (II*\0 veya MM\0*)
            if ((h[0] == 'I'.code.toByte() && h[1] == 'I'.code.toByte() && h[2] == 42.toByte() && h[3] == 0.toByte()) ||
                (h[0] == 'M'.code.toByte() && h[1] == 'M'.code.toByte() && h[2] == 0.toByte() && h[3] == 42.toByte())
            ) {
                return DetectedKind.TIFF to null
            }

            // 5. PNG (\x89PNG\r\n\x1A\n)
            if (n >= 8 && h[0] == 0x89.toByte() && h[1] == 0x50.toByte() &&
                h[2] == 0x4E.toByte() && h[3] == 0x47.toByte()
            ) {
                return DetectedKind.PNG to null
            }

            // 6. JPEG (\xFF\xD8\xFF)
            if (h[0] == 0xFF.toByte() && h[1] == 0xD8.toByte() && h[2] == 0xFF.toByte()) {
                return DetectedKind.JPEG to null
            }

            // 7. GIF (GIF87a / GIF89a)
            if (n >= 6 && h[0] == 'G'.code.toByte() && h[1] == 'I'.code.toByte() && h[2] == 'F'.code.toByte()) {
                return DetectedKind.GIF to null
            }

            // 8. RIFF kapsayıcıları (WEBP / WAV)
            if (n >= 12 && h[0] == 'R'.code.toByte() && h[1] == 'I'.code.toByte() &&
                h[2] == 'F'.code.toByte() && h[3] == 'F'.code.toByte()
            ) {
                if (h[8] == 'W'.code.toByte() && h[9] == 'E'.code.toByte() &&
                    h[10] == 'B'.code.toByte() && h[11] == 'P'.code.toByte()
                ) return DetectedKind.WEBP to null
                if (h[8] == 'W'.code.toByte() && h[9] == 'A'.code.toByte() &&
                    h[10] == 'V'.code.toByte() && h[11] == 'E'.code.toByte()
                ) return DetectedKind.WAV to null
            }

            // 9. Ogg / Opus (WhatsApp PTT sesli mesajları: "OggS")
            if (h[0] == 'O'.code.toByte() && h[1] == 'g'.code.toByte() &&
                h[2] == 'g'.code.toByte() && h[3] == 'S'.code.toByte()
            ) {
                return DetectedKind.OGG_OPUS to "WhatsApp/OGG ses kaydı"
            }

            // 10. ISO BMFF (ftyp -> M4A veya MP4)
            if (n >= 12 && h[4] == 'f'.code.toByte() && h[5] == 't'.code.toByte() &&
                h[6] == 'y'.code.toByte() && h[7] == 'p'.code.toByte()
            ) {
                val brand = String(h, 8, 4, Charsets.US_ASCII)
                return if (brand.startsWith("M4A", ignoreCase = true) || rawExt == "m4a" ||
                    declaredMime?.startsWith("audio/") == true
                ) {
                    DetectedKind.M4A to null
                } else {
                    DetectedKind.MP4 to null
                }
            }

            // 11. MP3 (ID3 veya MPEG frame sync)
            if ((h[0] == 'I'.code.toByte() && h[1] == 'D'.code.toByte() && h[2] == '3'.code.toByte()) ||
                (h[0] == 0xFF.toByte() && (h[1].toInt() and 0xE0) == 0xE0 && rawExt == "mp3")
            ) {
                return DetectedKind.MP3 to null
            }
        }

        // 12. Metin tabanlı biçimler (WhatsApp .txt dökümü, XML, JSON, CSV, düz metin)
        if (n > 0 && looksLikeUtf8Text(h, n)) {
            val sample = String(h, 0, n, Charsets.UTF_8)
            val trimmed = sample.removePrefix("\uFEFF").trimStart()
            if (looksLikeWhatsAppChatSample(trimmed)) {
                return DetectedKind.WHATSAPP_TXT to "WhatsApp sohbet dışa aktarımı"
            }
            if (trimmed.startsWith("<?xml", ignoreCase = true) || trimmed.startsWith("<template", ignoreCase = true)) {
                return DetectedKind.XML to null
            }
            if ((trimmed.startsWith("{") || trimmed.startsWith("[")) && (rawExt == "json" || declaredMime == "application/json")) {
                return DetectedKind.JSON to null
            }
            if (rawExt == "csv" || declaredMime == "text/csv") {
                return DetectedKind.CSV to null
            }
            if (rawExt in GENERIC_EXTENSIONS || rawExt in setOf("txt", "md", "log")) {
                return DetectedKind.TEXT to null
            }
        }

        // 13. Uzantı / MIME yedeği
        return kindFromExtensionOrMime(rawExt, declaredMime) to null
    }

    private fun inspectZipContainer(file: File): Pair<DetectedKind, String?> {
        var hasContentXml = false
        var hasSignSgn = false
        var hasWordDoc = false
        var hasExcelWb = false
        var hasPptPres = false
        var whatsAppTxtName: String? = null
        var entryCount = 0
        var udfSampleHint: String? = null

        runCatching {
            FileInputStream(file).use { fis ->
                ZipInputStream(fis).use { zis ->
                    while (entryCount < MAX_ZIP_ENTRIES_SCAN) {
                        val entry = zis.nextEntry ?: break
                        entryCount++
                        val norm = entry.name.replace('\\', '/').trimStart('/')
                        val low = norm.lowercase(Locale.ROOT)
                        when {
                            low == "content.xml" || low.endsWith("/content.xml") -> {
                                hasContentXml = true
                                val buf = ByteArray(6144)
                                val r = readUpTo(zis, buf)
                                if (r > 0) {
                                    udfSampleHint = extractUdfCourtHint(String(buf, 0, r, Charsets.UTF_8))
                                }
                            }
                            low == "sign.sgn" || low.endsWith(".sgn") || low.endsWith(".p7s") -> {
                                hasSignSgn = true
                            }
                            low == "word/document.xml" -> hasWordDoc = true
                            low == "xl/workbook.xml" -> hasExcelWb = true
                            low == "ppt/presentation.xml" -> hasPptPres = true
                            low.endsWith(".txt") && whatsAppTxtName == null -> {
                                val buf = ByteArray(3072)
                                val r = readUpTo(zis, buf)
                                if (r > 0) {
                                    val txt = String(buf, 0, r, Charsets.UTF_8).removePrefix("\uFEFF").trimStart()
                                    if (looksLikeWhatsAppChatSample(txt)) {
                                        whatsAppTxtName = norm.substringAfterLast('/')
                                    }
                                }
                            }
                        }
                        zis.closeEntry()
                    }
                }
            }
        }

        return when {
            hasContentXml && hasSignSgn -> {
                val tag = listOfNotNull("İmzalı UYAP UDF", udfSampleHint).joinToString(" · ")
                DetectedKind.SIGNED_UDF to tag
            }
            hasContentXml -> {
                val tag = listOfNotNull("UYAP UDF", udfSampleHint).joinToString(" · ")
                DetectedKind.UDF to tag
            }
            hasWordDoc -> DetectedKind.DOCX to null
            hasExcelWb -> DetectedKind.XLSX to null
            hasPptPres -> DetectedKind.PPTX to null
            whatsAppTxtName != null -> {
                val mediaCount = (entryCount - 1).coerceAtLeast(0)
                DetectedKind.WHATSAPP_ZIP to "WhatsApp sohbet arşivi ($whatsAppTxtName + $mediaCount ek dosya)"
            }
            else -> DetectedKind.ZIP to if (entryCount > 0) "ZIP ($entryCount öğe)" else null
        }
    }

    private fun readUpTo(input: ZipInputStream, target: ByteArray): Int {
        var total = 0
        while (total < target.size) {
            val r = input.read(target, total, target.size - total)
            if (r <= 0) break
            total += r
        }
        return total
    }

    private fun extractUdfCourtHint(xmlSample: String): String? {
        val cdataStart = xmlSample.indexOf("<![CDATA[")
        val text = if (cdataStart >= 0) {
            xmlSample.substring(cdataStart + 9).substringBefore("]]>")
        } else {
            xmlSample.replace(Regex("<[^>]+>"), " ")
        }
        val esas = Regex("((?:19|20)\\d{2})\\s*[/\\-]\\s*(\\d{1,6})").find(text)
            ?.let { "${it.groupValues[1]}/${it.groupValues[2]}" }
        return esas?.let { "Esas: $it" }
    }

    private val WA_LINE_REGEX = Regex(
        """^(?:\[\d{1,4}[./-]\d{1,2}[./-]\d{1,4}[^\]]*\d{1,2}:\d{2}(?::\d{2})?[^\]]*]\s*|\d{1,4}[./-]\d{1,2}[./-]\d{1,4}[^\r\n]{0,20}\d{1,2}:\d{2}(?::\d{2})?(?:\s*[AaPp][Mm])?\s*-\s*).+""",
    )

    internal fun looksLikeWhatsAppChatSample(sample: String): Boolean {
        val dirStrip = Regex("[\\u200e\\u200f\\u202a-\\u202e\\u2066-\\u2069]")
        var matched = 0
        for (rawLine in sample.lineSequence().take(12)) {
            val line = rawLine.replace(dirStrip, "").trim()
            if (line.isNotEmpty() && WA_LINE_REGEX.matches(line)) {
                matched++
                if (matched >= 1) return true
            }
        }
        return false
    }

    private fun looksLikeUtf8Text(buf: ByteArray, len: Int): Boolean {
        var controlCount = 0
        val checkLen = minOf(len, 1024)
        for (i in 0 until checkLen) {
            val b = buf[i].toInt() and 0xFF
            if (b == 0) return false // NUL byte = binary
            if (b < 0x09 || (b in 0x0E..0x1F && b != 0x1B)) controlCount++
        }
        return controlCount * 20 <= checkLen
    }

    private fun indexOfAscii(buf: ByteArray, limit: Int, needle: String): Int {
        val target = needle.toByteArray(Charsets.US_ASCII)
        if (limit < target.size) return -1
        outer@ for (i in 0..(limit - target.size)) {
            for (j in target.indices) {
                if (buf[i + j] != target[j]) continue@outer
            }
            return i
        }
        return -1
    }

    private fun kindFromExtensionOrMime(ext: String, mime: String?): DetectedKind = when (ext) {
        "udf" -> DetectedKind.UDF
        "pdf" -> DetectedKind.PDF
        "docx" -> DetectedKind.DOCX
        "doc" -> DetectedKind.DOC
        "xlsx" -> DetectedKind.XLSX
        "xls" -> DetectedKind.XLS
        "pptx" -> DetectedKind.PPTX
        "tif", "tiff" -> DetectedKind.TIFF
        "jpg", "jpeg" -> DetectedKind.JPEG
        "png" -> DetectedKind.PNG
        "webp" -> DetectedKind.WEBP
        "gif" -> DetectedKind.GIF
        "zip" -> DetectedKind.ZIP
        "rar" -> DetectedKind.RAR
        "7z" -> DetectedKind.SEVEN_Z
        "txt", "md", "log" -> DetectedKind.TEXT
        "csv" -> DetectedKind.CSV
        "json" -> DetectedKind.JSON
        "xml" -> DetectedKind.XML
        "ogg", "opus", "oga" -> DetectedKind.OGG_OPUS
        "m4a", "aac" -> DetectedKind.M4A
        "mp3" -> DetectedKind.MP3
        "wav" -> DetectedKind.WAV
        "mp4", "3gp", "mov" -> DetectedKind.MP4
        else -> when (mime?.lowercase(Locale.ROOT)?.substringBefore(';')?.trim()) {
            "application/udf", "application/x-udf" -> DetectedKind.UDF
            "application/pdf" -> DetectedKind.PDF
            "image/tiff", "image/x-tiff" -> DetectedKind.TIFF
            "image/jpeg", "image/jpg" -> DetectedKind.JPEG
            "image/png" -> DetectedKind.PNG
            "image/webp" -> DetectedKind.WEBP
            "image/gif" -> DetectedKind.GIF
            "audio/ogg", "audio/opus" -> DetectedKind.OGG_OPUS
            "audio/mp4", "audio/m4a", "audio/aac" -> DetectedKind.M4A
            "audio/mpeg", "audio/mp3" -> DetectedKind.MP3
            "audio/wav", "audio/x-wav" -> DetectedKind.WAV
            "video/mp4" -> DetectedKind.MP4
            "application/zip", "application/x-zip-compressed" -> DetectedKind.ZIP
            "application/vnd.rar", "application/x-rar-compressed", "application/x-rar" -> DetectedKind.RAR
            "application/x-7z-compressed" -> DetectedKind.SEVEN_Z
            "text/plain" -> DetectedKind.TEXT
            "text/csv" -> DetectedKind.CSV
            "application/json" -> DetectedKind.JSON
            else -> DetectedKind.UNKNOWN
        }
    }

    fun mimeFromExtension(ext: String): String = kindFromExtensionOrMime(ext, null).mimeType
}
