package com.hermes.mobile.ui

import com.hermes.mobile.data.SessionMessage
import com.hermes.mobile.data.StagedIncomingItem
import java.net.URI
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Oturum içerik, dosya eki, URL ve mesaj bağlamından insan-okur Türkçe başlık üreten saf iş mantığı.
 *
 * Çözülen gerçek saha sorunları:
 * 1. Ham URL başlıkları (`https://hermesagent.com/docs/user-guide/features…`) -> `Web · hermesagent.com — Özellikler`
 * 2. Ek dosya/görsel tesisat satırları (`📂 Gönderilen Dosya Klasörü:...`, `@image:/Users/...`) -> gerçek kullanıcı sorusu veya belge konusu
 * 3. Anlaşılmaz makine dosya adları (`IMG-20261220-WA0014.jpg`, `DOC-20261210-WA0099.udf`, `Archive file 21.10.2026.rar`) -> içerik özeti veya Türkçe tür/tarih başlığı
 * 4. Çok kısa/anlamsız başlıklar (`v`, `1`, `?`) -> içerikten anlamlı başlık tamamlama
 */
object SmartSessionTitle {

    private val GENERIC_TITLES = setOf(
        "sohbet", "chat", "?", "", "yeni sohbet", "new chat",
        "oturum", "session", "hermes", "hermes agent", "hermes mobil",
        "örnek kullanıcı", "ornek kullanici", "user", "kullanıcı", "default",
        "—", "-", "untitled", "adsız",
    )

    private val RAW_CAMERA_OR_WA_FILE = Regex(
        """^(?:IMG|VID|DOC|PTT|AUD|STK|Screenshot|Screen_Recording|WhatsApp[_\s]+(?:Image|Video|Audio|Document)|image|photo|file|paylasilan-dosya|uyap_evrak)[-_.\s0-9a-zA-Z]*$""",
        RegexOption.IGNORE_CASE,
    )

    private val RAW_FILE_ONLY_TITLE = Regex(
        """^[\w\-.,()\s]+\.(?:pdf|udf|docx?|xlsx?|pptx?|rar|zip|7z|jpg|jpeg|png|webp|gif|tif|tiff|ogg|opus|m4a|mp3|wav|mp4|bin|txt)$""",
        RegexOption.IGNORE_CASE,
    )

    private val ESAS_REGEX = Regex("""\b(20\d{2}\s*/\s*\d{1,6})\b""")

    private val URL_SLUG_TRANSLATIONS = mapOf(
        "docs" to "Doküman",
        "documentation" to "Doküman",
        "user-guide" to "Kullanım Rehberi",
        "guide" to "Rehber",
        "features" to "Özellikler",
        "getting-started" to "Başlangıç",
        "quickstart" to "Hızlı Başlangıç",
        "api" to "API",
        "releases" to "Sürümler",
        "issues" to "Sorunlar",
        "pull" to "PR",
        "pulls" to "PR",
        "history" to "Geçmiş",
        "settings" to "Ayarlar",
    )

    fun isGeneric(title: String?): Boolean {
        val t = title?.trim()?.lowercase(Locale.ROOT).orEmpty()
        if (t.isEmpty() || t in GENERIC_TITLES) return true
        if (t.none { it.isLetter() }) return true
        if (t.startsWith("sohbet ·") || t.startsWith("chat ·") || t.startsWith("oturum ·") || t.startsWith("session ·")) {
            return true
        }
        return false
    }

    /**
     * Sunucudan gelen bir başlığın kullanıcı açısından "ne olduğu anlaşılmayan" ham URL,
     * dosya yolu, makine dosya adı veya 1-2 harflik kırıntı olup olmadığını denetler.
     */
    fun isCrypticTitle(title: String?): Boolean {
        val t = title?.trim().orEmpty()
        if (isGeneric(t)) return true
        val lower = t.lowercase(Locale.ROOT)
        if (lower.startsWith("http://") || lower.startsWith("https://") || lower.startsWith("www.")) return true
        if (lower.startsWith("📂 gönderilen dosya") || lower.startsWith("📁 drive yolu") ||
            lower.startsWith("ek dosya:") || lower.startsWith("@image:") || lower.startsWith("@file:") ||
            lower.startsWith("/users/") || lower.startsWith("/volumes/") || lower.startsWith("c:\\") ||
            lower.startsWith("[uyap plus")
        ) return true
        if (lower.startsWith("archive file ") || lower.startsWith("image attachment") || lower.startsWith("file attachment")) return true
        if (RAW_CAMERA_OR_WA_FILE.matches(t)) return true
        if (RAW_FILE_ONLY_TITLE.matches(t)) return true
        // Tek/iki harfli ("v", "ok", "12") başlıklar içerik varsa zenginleştirilmeli
        if (t.count { it.isLetter() } <= 1 && t.length <= 3) return true
        return false
    }

    /**
     * Başlık kriptik/ham ise (URL, ham dosya adı, `@image:...` vb.) içerik ve önizlemeden
     * anlaşılır Türkçe bir başlığa dönüştürür; başlık zaten temiz bir insan konusuysa AYNEN korur.
     */
    fun humanizeIfCryptic(rawTitle: String?, preview: String?): String? {
        val t = rawTitle?.trim().orEmpty()
        if (t.isNotEmpty() && !isCrypticTitle(t)) {
            // Satır içi @image:/... sızmışsa yalnız onu temizle ("AI izlerini yok et @image:..." -> "AI izlerini yok et")
            return stripInlinePaths(t).ifBlank { t }
        }

        // 0. UYAP+ / Adliye yapılandırılmış içerik başlığı ("📁 Drive Yolu:", "[UYAP Plus → ...]", "Mahkeme: / Esas No:")
        val combinedUyap = listOf(t, preview.orEmpty()).filter { it.isNotBlank() }.joinToString("\n")
        if (looksLikeUyapText(combinedUyap)) {
            buildUyapCaseTitleOrNull(prompt = combinedUyap, fallbackTitle = t.takeUnless { isCrypticTitle(it) })
                ?.let { return it }
        }

        // 1. Önce önizlemede gerçek insan sorusu / konusu var mı bak
        val fromPreview = extractTopicFromText(preview.orEmpty())
        val esasInPreview = ESAS_REGEX.find(preview.orEmpty())?.groupValues?.get(1)?.replace(" ", "")

        // 2. Ham URL ise: varsa insan sorusunu, yoksa okunaklı site + konu başlığını üret
        if (t.startsWith("http://", true) || t.startsWith("https://", true) || t.startsWith("www.", true)) {
            if (fromPreview != null && !fromPreview.startsWith("http", true)) return fromPreview
            return humanizeUrl(t)
        }

        // 3. "Archive file 21.10.2026.rar" gibi sunucu İngilizce taslağı
        if (t.startsWith("Archive file ", ignoreCase = true)) {
            val fname = t.substringAfter("Archive file ", "").trim()
            if (fromPreview != null && !fromPreview.equals(fname, ignoreCase = true)) return fromPreview
            return if (fname.isNotBlank()) "📦 Arşiv · $fname" else "📦 Arşiv İncelemesi"
        }

        // 4. Dosya eki tesisat satırları
        val lower = t.lowercase(Locale.ROOT)
        if (lower.startsWith("📂 gönderilen dosya") || lower.startsWith("ek dosya:") ||
            lower.startsWith("@image:") || lower.startsWith("@file:")
        ) {
            if (fromPreview != null) return fromPreview
            if (esasInPreview != null) return "⚖️ $esasInPreview E. Dosya İncelemesi"
            val extractedFile = extractFilenameFromPlumbing(t) ?: extractFilenameFromPlumbing(preview.orEmpty())
            if (extractedFile != null) return humanizeFilename(extractedFile, esasInPreview)
            return if (lower.contains("@image:")) "🖼 Görsel İncelemesi" else "📄 Belge İncelemesi"
        }

        // 5. Doğrudan makine dosya adı veya salt dosya adı ("IMG-20261220-WA0014.jpg", "21.10.2026.rar", "Tapu_Kaydi.pdf")
        if (t.isNotEmpty() && (RAW_CAMERA_OR_WA_FILE.matches(t) || RAW_FILE_ONLY_TITLE.matches(t))) {
            if (fromPreview != null && !fromPreview.equals(t, ignoreCase = true)) return fromPreview
            return humanizeFilename(t, esasInPreview)
        }

        // 6. 1 harflik kısa başlık ("v") -> önizlemede anlamlı konu varsa onu kullan
        if (fromPreview != null) return fromPreview
        return t.takeIf { it.isNotBlank() && !isGeneric(it) }
    }

    /**
     * Oturumun önizlemesi, ilk mesajı, bot adı veya zaman damgasından anlamlı Türkçe başlık türetir.
     */
    fun deriveTitle(
        rawTitle: String?,
        preview: String?,
        isSubagent: Boolean = false,
        subagentTarget: String? = null,
        botName: String? = null,
        epochSeconds: Double = 0.0,
        sessionId: String = "",
    ): String {
        humanizeIfCryptic(rawTitle, preview)?.let { clean ->
            return if (isSubagent && !clean.startsWith("Alt ")) "Alt Görev — $clean" else clean
        }

        if (isSubagent) {
            if (!subagentTarget.isNullOrBlank() && !isGeneric(subagentTarget)) {
                return "Alt Görev — $subagentTarget"
            }
            val shortId = sessionId.takeLast(6).ifBlank { "İşlem" }
            return "Alt Görev · $shortId"
        }

        if (!botName.isNullOrBlank() && !isGeneric(botName)) {
            return "$botName Görevi"
        }

        if (epochSeconds > 0) {
            val date = Date((epochSeconds * 1000).toLong())
            val sdf = SimpleDateFormat("dd.MM HH:mm", Locale.getDefault())
            return "Oturum · ${sdf.format(date)}"
        }

        val shortId = sessionId.takeLast(6).ifBlank { "Yeni" }
        return "Görev · #$shortId"
    }

    /**
     * Android'den Hermes Mobil'e paylaşılan herhangi bir dosya/resim/metin için
     * "Yeni Başlık Aç" kutusuna ön-doldurulacak anlamlı, düzenlenebilir başlık önerir.
     */
    fun suggestTitleForIncomingShare(
        items: List<StagedIncomingItem>,
        sharedText: String?,
        nowMs: Long = System.currentTimeMillis(),
    ): String {
        val stamp = SimpleDateFormat("dd.MM HH:mm", Locale.getDefault()).format(Date(nowMs))
        val text = sharedText?.trim().orEmpty()

        // 0. UYAP+ / Adliye yapılandırılmış görev metni ise Esas · Mahkeme · Tür başlığı kur
        //    (yalnız tek Esas no içeren yalın .udf dosyası aşağıdaki "⚖️ 2026/418 E. UYAP Evrakı" kuralına düşer).
        val contextHintsCombined = items.mapNotNull { it.contextHint?.takeIf { h -> h.isNotBlank() } }.joinToString("\n")
        val combinedMeta = listOf(text, contextHintsCombined).filter { it.isNotBlank() }.joinToString("\n")
        if (isUyapPayload(items, text)) {
            buildUyapCaseTitleOrNull(
                prompt = combinedMeta,
                drivePath = combinedMeta,
                fallbackTitle = null,
            )?.takeIf { it.contains(" · ") }?.let { return it }
        }

        // 1. Eşlik eden metin varsa (ve sadece ham URL değilse) ondan anlamlı başlık çıkar
        if (text.isNotEmpty()) {
            if (text.startsWith("http://", true) || text.startsWith("https://", true)) {
                if (items.isEmpty()) return humanizeUrl(text)
            } else {
                extractTopicFromText(text)?.let { return it }
            }
        }

        if (items.isEmpty()) {
            return if (text.startsWith("http", true)) humanizeUrl(text) else "Yeni Konu · $stamp"
        }

        // 2. UYAP Esas No varsa ("Esas: 2026/455") doğrudan başlığa taşı
        val firstEsas = items.firstNotNullOfOrNull { item ->
            ESAS_REGEX.find(item.contextHint.orEmpty())?.groupValues?.get(1)?.replace(" ", "")
        }
        if (firstEsas != null) {
            return if (items.size == 1) "⚖️ $firstEsas E. UYAP Evrakı"
            else "⚖️ $firstEsas E. (${items.size} Evrak)"
        }

        // 3. Tek dosya / görsel paylaşımı
        if (items.size == 1) {
            val item = items.first()
            return humanizeFilename(item.displayName, esasNo = null, isVisionHint = item.isVisionImage, fallbackStamp = stamp)
        }

        // 4. Çoklu dosya / görsel paylaşımı
        val allImages = items.all { it.isVisionImage || it.mimeType.startsWith("image/") }
        if (allImages) {
            return "🖼 ${items.size} Görsel İncelemesi · $stamp"
        }
        val firstClean = cleanReadableStem(items.first().displayName)
        return if (firstClean != null) {
            "📎 $firstClean + ${items.size - 1} Dosya"
        } else {
            "📎 ${items.size} Dosya İncelemesi · $stamp"
        }
    }

    /**
     * Bir oturumun tam mesaj geçmişinden (`user` + `assistant` yanıtları) içerik odaklı
     * özet başlık üretir ("✨ İçerikten Otomatik Adlandır").
     */
    fun summarizeTitleFromMessages(
        messages: List<SessionMessage>,
        fallbackTitle: String = "",
    ): String {
        // 1. Önce kullanıcının mesajlarındaki gerçek soru/talimat cümlesini ara
        for (msg in messages) {
            if (msg.role != "user") continue
            val content = msg.content?.trim().orEmpty()
            if (content.isEmpty()) continue
            extractTopicFromText(content)?.let { topic ->
                if (!isCrypticTitle(topic)) return topic
            }
            // Eğer kullanıcı sadece URL attıysa asistanın ilk başlığına bakmak daha açıklayıcıdır;
            // aşağıda asistan yanıtından bulamazsak humanizeUrl'e düşeriz.
        }

        // 2. Asistanın ilk mesajındaki Markdown başlığını (`# ...` veya `**...**`) ya da ilk özet cümlesini oku
        for (msg in messages) {
            if (msg.role != "assistant") continue
            val content = msg.content?.trim().orEmpty()
            if (content.isEmpty() || isMachineNoise(content)) continue
            val heading = content.lineSequence()
                .map { it.trim() }
                .firstOrNull { it.startsWith("#") && it.length > 4 }
                ?.replace(Regex("""^#+\s*"""), "")
                ?.replace(Regex("""[*`_]"""), "")
                ?.trim()
            if (!heading.isNullOrBlank() && heading.length in 4..64 && !isGeneric(heading)) {
                return cutAtWord(heading, 44)
            }
            extractTopicFromText(content)?.let { topic ->
                if (!isCrypticTitle(topic)) return topic
            }
        }

        // 3. Kullanıcı URL veya dosya gönderdiyse onu insan-okur başlığa çevir
        for (msg in messages) {
            if (msg.role == "user") {
                val c = msg.content?.trim().orEmpty()
                humanizeIfCryptic(c.lineSequence().firstOrNull(), c)?.let { return it }
            }
        }

        return humanizeIfCryptic(fallbackTitle, null) ?: fallbackTitle.ifBlank { "Sohbet" }
    }

    internal fun humanizeUrl(rawUrl: String): String {
        val cleaned = rawUrl.trim().trimEnd('…', '.', ',', ')', ']')
        val withScheme = if (cleaned.startsWith("www.", true)) "https://$cleaned" else cleaned
        val uri = runCatching { URI(withScheme.split(Regex("\\s+")).first()) }.getOrNull()
        val host = uri?.host?.lowercase(Locale.ROOT)?.removePrefix("www.").orEmpty()
        val pathParts = uri?.path?.split('/')?.filter { it.isNotBlank() }.orEmpty()

        if (host.isEmpty()) return "🔗 Web Bağlantısı İncelemesi"

        return when {
            host == "github.com" && pathParts.size >= 2 -> {
                val repo = pathParts[1]
                val extra = when {
                    pathParts.size >= 4 && pathParts[2] == "pull" -> " (PR #${pathParts[3]})"
                    pathParts.size >= 4 && pathParts[2] == "issues" -> " (#${pathParts[3]})"
                    else -> ""
                }
                "GitHub · $repo$extra"
            }
            (host == "x.com" || host == "twitter.com") -> {
                if (pathParts.getOrNull(0) == "i" && pathParts.getOrNull(1) == "history") {
                    "X Geçmiş Akışı"
                } else if (pathParts.isNotEmpty() && pathParts[0] != "i") {
                    "X Gönderisi · @${pathParts[0]}"
                } else {
                    "X Bağlantısı İncelemesi"
                }
            }
            host == "hermesagent.com" || host.endsWith(".hermesagent.com") -> {
                val brand = if (pathParts.firstOrNull()?.equals("docs", true) == true) "Hermes Docs" else "Hermes Agent"
                val subSlugs = pathParts
                    .drop(if (pathParts.firstOrNull()?.equals("docs", true) == true) 1 else 0)
                    .filter { it.length > 1 && !it.all(Char::isDigit) }
                    .takeLast(2)
                    .map { slug ->
                        val key = slug.lowercase(Locale.ROOT).substringBeforeLast('.')
                        URL_SLUG_TRANSLATIONS[key]
                            ?: key.replace('-', ' ').replace('_', ' ')
                                .split(' ')
                                .filter { it.isNotBlank() }
                                .joinToString(" ") { w ->
                                    w.replaceFirstChar { c -> if (c.isLowerCase()) c.titlecase(Locale.getDefault()) else c.toString() }
                                }
                    }
                if (subSlugs.isNotEmpty()) cutAtWord("$brand · ${subSlugs.joinToString(" — ")}", 48)
                else brand
            }
            host.contains("youtube.com") || host == "youtu.be" -> "YouTube Video İncelemesi"
            host.contains("drive.google.com") || host.contains("docs.google.com") -> "Google Drive Belgesi"
            else -> {
                val brand = host.substringBefore('.')
                    .replace('-', ' ')
                    .replaceFirstChar { if (it.isLowerCase()) it.titlecase(Locale.getDefault()) else it.toString() }
                val meaningfulSlugs = pathParts
                    .filter { it.length > 1 && !it.all(Char::isDigit) }
                    .takeLast(2)
                    .map { slug ->
                        val key = slug.lowercase(Locale.ROOT).substringBeforeLast('.')
                        URL_SLUG_TRANSLATIONS[key]
                            ?: key.replace('-', ' ').replace('_', ' ')
                                .split(' ')
                                .filter { it.isNotBlank() }
                                .joinToString(" ") { w ->
                                    w.replaceFirstChar { c -> if (c.isLowerCase()) c.titlecase(Locale.getDefault()) else c.toString() }
                                }
                    }
                if (meaningfulSlugs.isNotEmpty()) {
                    cutAtWord("$brand · ${meaningfulSlugs.joinToString(" / ")}", 46)
                } else {
                    "Web · $host"
                }
            }
        }
    }

    internal fun humanizeFilename(
        rawFilename: String,
        esasNo: String? = null,
        isVisionHint: Boolean = false,
        fallbackStamp: String? = null,
    ): String {
        val name = rawFilename.trim().substringAfterLast('/').substringAfterLast('\\')
        val ext = name.substringAfterLast('.', "").lowercase(Locale.ROOT)
        val lower = name.lowercase(Locale.ROOT)
        val dateHint = extractDateFromFilename(name) ?: fallbackStamp?.substringBefore(' ')

        if (!esasNo.isNullOrBlank() && ext == "udf") {
            return "⚖️ $esasNo E. UYAP Evrakı"
        }

        // Makine tarafından üretilmiş kamera / WhatsApp / ekran görüntüsü adları
        if (lower.startsWith("screenshot") || lower.contains("ekran")) {
            val appHint = name.substringBeforeLast('.')
                .split('_', '-')
                .lastOrNull { it.length >= 3 && it.all(Char::isLetter) && !it.equals("Screenshot", true) }
            return buildString {
                append("📱 Ekran Görüntüsü")
                if (!appHint.isNullOrBlank()) append(" · $appHint")
                else if (!dateHint.isNullOrBlank()) append(" · $dateHint")
            }
        }

        if (RAW_CAMERA_OR_WA_FILE.matches(name)) {
            val suffix = dateHint?.let { " · $it" }.orEmpty()
            return when {
                ext == "udf" -> "⚖️ UYAP Evrakı$suffix"
                ext == "pdf" -> "📄 PDF Belgesi$suffix"
                ext in setOf("ogg", "opus", "m4a", "mp3", "wav") || lower.startsWith("ptt") || lower.startsWith("aud") ->
                    "🎙 Ses Kaydı$suffix"
                ext in setOf("mp4", "mov", "mkv") || lower.startsWith("vid") ->
                    "🎬 Video İncelemesi$suffix"
                ext in setOf("rar", "zip", "7z") ->
                    "📦 Arşiv Paketi$suffix"
                isVisionHint || ext in setOf("jpg", "jpeg", "png", "webp", "gif", "heic") || lower.startsWith("img") ->
                    "🖼 Fotoğraf$suffix"
                else -> "📎 Paylaşılan Dosya$suffix"
            }
        }

        // Gerçek insan dosya adı ("Tapu_Kaydi_Antalya.pdf", "21.10.2026.rar", "Kira_Sozlesmesi.docx")
        val cleanStem = cleanReadableStem(name)
        val icon = when (ext) {
            "udf" -> "⚖️ "
            "pdf" -> "📄 "
            "doc", "docx" -> "📝 "
            "xls", "xlsx", "csv" -> "📊 "
            "rar", "zip", "7z" -> "📦 "
            "jpg", "jpeg", "png", "webp", "gif", "tif", "tiff" -> "🖼 "
            "ogg", "opus", "m4a", "mp3", "wav" -> "🎙 "
            else -> ""
        }
        return if (cleanStem != null) {
            cutAtWord("$icon$cleanStem", 46)
        } else {
            val label = when (ext) {
                "rar", "zip", "7z" -> "📦 Arşiv · $name"
                "udf" -> "⚖️ UYAP Evrakı · $name"
                "pdf" -> "📄 PDF · $name"
                else -> "📎 $name"
            }
            cutAtWord(label, 46)
        }
    }

    private fun cleanReadableStem(filename: String): String? {
        val stem = filename.substringBeforeLast('.', filename)
            .replace(Regex("""_evrak_\d+$""", RegexOption.IGNORE_CASE), "")
            .replace('_', ' ')
            .replace('-', ' ')
            .replace(Regex("""\s+"""), " ")
            .trim()
        if (stem.length < 3 || stem.none { it.isLetter() }) return null
        if (RAW_CAMERA_OR_WA_FILE.matches(filename)) return null
        return stem.replaceFirstChar { if (it.isLowerCase()) it.titlecase(Locale.getDefault()) else it.toString() }
    }

    private fun extractDateFromFilename(name: String): String? {
        // IMG-20261220-WA0014 veya Screenshot_20261220_2105
        Regex("""(20\d{2})(\d{2})(\d{2})""").find(name)?.let { m ->
            val yyyy = m.groupValues[1]
            val mm = m.groupValues[2].toIntOrNull() ?: return@let
            val dd = m.groupValues[3].toIntOrNull() ?: return@let
            if (mm in 1..12 && dd in 1..31) return "%02d.%02d.%s".format(dd, mm, yyyy)
        }
        // 21.10.2026.rar
        Regex("""(\d{2}\.\d{2}\.20\d{2})""").find(name)?.let { return it.groupValues[1] }
        return null
    }

    private fun extractFilenameFromPlumbing(text: String): String? {
        // "Ek dosya: Tapu_Kaydi.pdf (PDF) → @file:..."
        Regex("""Ek dosya:\s*([^\n(→]+)""", RegexOption.IGNORE_CASE).find(text)?.let { m ->
            val candidate = m.groupValues[1].trim()
            if (candidate.isNotBlank()) return candidate
        }
        // "@file:/Users/.../Tapu_Kaydi.pdf" veya "@image:/Users/.../foto.jpg"
        Regex("""@(?:file|image):([^\s]+)""").find(text)?.let { m ->
            val fname = m.groupValues[1].substringAfterLast('/').substringAfterLast('\\')
                .replace(Regex("""^[0-9a-f]{10}_"""), "")
            if (fname.isNotBlank()) return fname
        }
        return null
    }

    private fun stripInlinePaths(text: String): String =
        text.replace(Regex("""@(?:image|file):[^\s]+"""), "")
            .replace(Regex("""\s+"""), " ")
            .trim()

    /**
     * Önizleme veya mesaj metnindeki belirgin eylemleri ve hedefleri yakalar.
     */
    private fun extractTopicFromText(raw: String, maxLen: Int = 52): String? {
        if (raw.isBlank()) return null

        val clean = raw.lines()
            .map { stripInlinePaths(it).trim() }
            .firstOrNull { line ->
                line.isNotBlank() &&
                    !isMachineNoise(line) &&
                    !line.startsWith("{") &&
                    !line.startsWith("[") &&
                    !line.startsWith("📂 Gönderilen Dosya", ignoreCase = true) &&
                    !line.startsWith("Ek dosya:", ignoreCase = true) &&
                    !line.startsWith("http://", ignoreCase = true) &&
                    !line.startsWith("https://", ignoreCase = true)
            }
            ?.replace(Regex("""^[#*\->`\s]+"""), "")
            ?.trim() ?: return null

        val lower = clean.lowercase(Locale.ROOT)

        if (lower.contains("raporpro") && (lower.contains("denetim") || lower.contains("incele"))) {
            return "RaporPro Kod Denetimi"
        }
        if (lower.contains("video studio") || (lower.contains("video") && lower.contains("render"))) {
            return "Video Studio Render Görevi"
        }
        if (lower.contains("hermes mobil") && (lower.contains("derle") || lower.contains("build") || lower.contains("apk"))) {
            return "Hermes Mobil Android Derleme"
        }
        if (lower.contains("bot") && (lower.contains("oluştur") || lower.contains("yarat") || lower.contains("ekle"))) {
            return "Bot Oluşturma"
        }
        if (lower.contains("arayüz") && (lower.contains("test") || lower.contains("kontrol"))) {
            return "Alt Görev — Arayüz Testi"
        }

        // Anlamlı ilk cümleden temiz, içerik odaklı başlık
        val firstSentence = clean.split(Regex("""[.!?\n]""")).firstOrNull()?.trim() ?: clean
        if (firstSentence.length >= 4 && firstSentence.any { it.isLetter() }) {
            val formatted = firstSentence.replaceFirstChar {
                if (it.isLowerCase()) it.titlecase(Locale.getDefault()) else it.toString()
            }
            return if (formatted.length <= maxLen) formatted else cutAtWord(formatted, maxLen - 2)
        }

        return null
    }

    fun statusLabel(working: Boolean, dot: String): String = when {
        working || dot == "green" -> "Çalışıyor"
        dot == "yellow" -> "Bekliyor"
        dot == "red" -> "Hata"
        else -> "Tamamlandı"
    }

    /**
     * Paylaşılan dosya veya metnin UYAP / Adliye bilirkişi görevi olup olmadığını denetler.
     * `ShareTargetScreen` bu işaret varsa hedef proje olarak otomatik `UYAP+` seçer.
     */
    fun isUyapPayload(items: List<StagedIncomingItem>, sharedText: String?): Boolean {
        if (looksLikeUyapText(sharedText.orEmpty())) return true
        return items.any { item ->
            item.displayName.endsWith(".udf", ignoreCase = true) ||
                item.contextHint.orEmpty().contains("UYAP", ignoreCase = true) ||
                item.contextHint.orEmpty().contains("Esas:", ignoreCase = true)
        }
    }

    private fun looksLikeUyapText(text: String): Boolean {
        if (text.isBlank()) return false
        val lower = text.lowercase(Locale.forLanguageTag("tr-TR"))
        return "[uyap plus" in lower ||
            "uyap plus →" in lower ||
            "0-adliye" in lower ||
            ("mahkeme:" in lower && ("esas no:" in lower || "görev türü:" in lower)) ||
            ("📁 drive yolu:" in lower && ("adliye" in lower || "ahm" in lower || "shm" in lower || "bam" in lower))
    }

    /**
     * Uzun Türk mahkeme adlarını kompakt okunabilir biçime kısaltır:
     * - `Antalya 7. Asliye Hukuk Mahkemesi` → `Antalya 7. AHM`
     * - `Antalya Bölge Adliye Mahkemesi 5. Hukuk Dairesi` → `Antalya BAM 5. HD`
     * - `Antalya 1. Tüketici Mahkemesi` → `Antalya 1. TM`
     * - `Korkuteli 2. Asliye Hukuk Mahkemesi` → `Korkuteli 2. AHM`
     */
    fun abbreviateCourtName(raw: String): String {
        var s = raw.trim().replace(Regex("""\s+"""), " ")
        if (s.isEmpty()) return ""
        s = s.replace(Regex("""Bölge\s+Adliye\s+Mahkemesi\s+(\d+)\.\s*Hukuk\s+Dairesi""", RegexOption.IGNORE_CASE), "BAM $1. HD")
        s = s.replace(Regex("""Bölge\s+Adliye\s+Mahkemesi\s+(\d+)\.\s*Ceza\s+Dairesi""", RegexOption.IGNORE_CASE), "BAM $1. CD")
        s = s.replace(Regex("""Bölge\s+Adliye\s+Mahkemesi""", RegexOption.IGNORE_CASE), "BAM")
        s = s.replace(Regex("""Asliye\s+Hukuk\s+Mahkemesi""", RegexOption.IGNORE_CASE), "AHM")
        s = s.replace(Regex("""Asliye\s+Ticaret\s+Mahkemesi""", RegexOption.IGNORE_CASE), "ATM")
        s = s.replace(Regex("""Asliye\s+Ceza\s+Mahkemesi""", RegexOption.IGNORE_CASE), "ACM")
        s = s.replace(Regex("""Sulh\s+Hukuk\s+Mahkemesi""", RegexOption.IGNORE_CASE), "SHM")
        s = s.replace(Regex("""Sulh\s+Ceza\s+Hakimliği""", RegexOption.IGNORE_CASE), "SCH")
        s = s.replace(Regex("""Tüketici\s+Mahkemesi""", RegexOption.IGNORE_CASE), "TM")
        s = s.replace(Regex("""İcra\s+Hukuk\s+Mahkemesi""", RegexOption.IGNORE_CASE), "İHM")
        s = s.replace(Regex("""İş\s+Mahkemesi""", RegexOption.IGNORE_CASE), "İş M.")
        s = s.replace(Regex("""Aile\s+Mahkemesi""", RegexOption.IGNORE_CASE), "Aile M.")
        s = s.replace(Regex("""Kadastro\s+Mahkemesi""", RegexOption.IGNORE_CASE), "KM")
        s = s.replace(Regex("""İdare\s+Mahkemesi""", RegexOption.IGNORE_CASE), "İdare M.")
        s = s.replace(Regex("""Gayrimenkul\s+Satış\s+İcra\s+Dairesi""", RegexOption.IGNORE_CASE), "GSİD")
        s = s.replace(Regex("""İcra\s+(?:Dairesi|Müdürlüğü)""", RegexOption.IGNORE_CASE), "İD")
        s = s.replace(Regex("""\s+"""), " ").trim()
        return s
    }

    /**
     * UYAP+ görev türü kodu veya metninden içerik odaklı kısa görev etiketi üretir.
     */
    fun normalizeUyapTaskLabel(
        taskType: String?,
        prompt: String? = null,
        title: String? = null,
    ): String {
        val tr = Locale.forLanguageTag("tr-TR")
        val rawType = taskType?.trim().orEmpty()
        val hay = listOf(rawType, title.orEmpty(), prompt.orEmpty()).joinToString(" ").lowercase(tr)
        val hasZarar = "zarar tespit" in hay || "zarar_tespit" in hay
        val base = when {
            rawType.equals("ek_rapor", ignoreCase = true) || "ek rapor" in hay -> "Ek Rapor"
            rawType.equals("kok_rapor", ignoreCase = true) || "kök rapor" in hay || "kok rapor" in hay -> "Kök Rapor"
            rawType.equals("delil_tespiti", ignoreCase = true) || "delil tespit" in hay -> "Delil Tespiti"
            rawType.equals("kiymet_takdiri", ignoreCase = true) || "kıymet takdir" in hay -> "Kıymet Takdiri"
            rawType.equals("kira_tespiti", ignoreCase = true) || "kira tespit" in hay -> "Kira Tespiti"
            rawType.equals("kamulastirma", ignoreCase = true) || "kamulaştırma" in hay -> "Kamulaştırma"
            rawType.equals("ortaklik", ignoreCase = true) || "ortaklığın gideril" in hay || "izale" in hay -> "Ortaklığın Giderilmesi"
            rawType.equals("tapu_iptal", ignoreCase = true) || "tapu iptal" in hay -> "Tapu İptali"
            rawType.equals("itiraz", ignoreCase = true) || "itiraz incele" in hay -> "İtiraz İncelemesi"
            rawType.equals("incele", ignoreCase = true) || "dosya incele" in hay || "dosya özet" in hay -> "Dosya İnceleme"
            hasZarar -> "Zarar Tespiti"
            rawType.isNotBlank() && !rawType.equals("serbest", ignoreCase = true) ->
                rawType.replace('_', ' ').replaceFirstChar { if (it.isLowerCase()) it.titlecase(tr) else it.toString() }
            else -> ""
        }
        if (base.isEmpty()) return ""
        return if (hasZarar && !base.contains("Zarar", ignoreCase = true) && (base == "Ek Rapor" || base == "Kök Rapor")) {
            "$base (Zarar Tespiti)"
        } else {
            base
        }
    }

    /**
     * UYAP Mobil (`UYAP+`) görevinden veya dosya/Drive meta bilgisinden içerik odaklı
     * standart oturum başlığı kurar:
     * `2026/375 · Antalya 7. AHM · Ek Rapor`
     */
    fun buildUyapCaseTitle(
        mahkeme: String? = null,
        esasNo: String? = null,
        taskType: String? = null,
        drivePath: String? = null,
        prompt: String? = null,
        fallbackTitle: String? = null,
    ): String {
        buildUyapCaseTitleOrNull(
            mahkeme = mahkeme,
            esasNo = esasNo,
            taskType = taskType,
            drivePath = drivePath,
            prompt = prompt,
            fallbackTitle = fallbackTitle,
        )?.let { return it }
        return fallbackTitle?.trim()?.takeIf { it.isNotBlank() && !isCrypticTitle(it) }
            ?: "UYAP+ Dosya İnceleme"
    }

    /** Sunucuda oturum adları tekildir: ad kullanılıyorsa Hermes'in düzeniyle ` #2`, ` #3` ekler. */
    fun uniqueTitle(title: String, taken: Collection<String?>): String {
        if (title !in taken) return title
        return generateSequence(2) { it + 1 }.map { "$title #$it" }.first { it !in taken }
    }

    internal fun buildUyapCaseTitleOrNull(
        mahkeme: String? = null,
        esasNo: String? = null,
        taskType: String? = null,
        drivePath: String? = null,
        prompt: String? = null,
        fallbackTitle: String? = null,
    ): String? {
        val text = prompt.orEmpty()
        val pathHay = listOf(drivePath.orEmpty(), text).joinToString("\n")

        // 1. Esas No: açık alan > "Esas No:" satırı > "Esas:" > Drive klasör slug'ı (2026_375_Antalya_7_AHM)
        var resolvedEsas = esasNo?.trim()?.takeIf { it.isNotBlank() }?.replace('_', '/')?.replace(" ", "")
        if (resolvedEsas.isNullOrBlank()) {
            resolvedEsas = Regex("""Esas(?:\s+No)?\s*[:：]\s*(20\d{2}\s*[/_\-]\s*\d{1,6})""", RegexOption.IGNORE_CASE)
                .find(text)?.groupValues?.get(1)?.replace('_', '/')?.replace('-', '/')?.replace(" ", "")
        }
        if (resolvedEsas.isNullOrBlank()) {
            resolvedEsas = ESAS_REGEX.find(text)?.groupValues?.get(1)?.replace(" ", "")
        }
        var courtFromSlug: String? = null
        val slugMatch = Regex("""(?:^|[\\/])(20\d{2})_(\d{1,6})_([A-Za-zÇĞİÖŞÜçğıöşü0-9_]+)""").find(pathHay)
        if (slugMatch != null) {
            if (resolvedEsas.isNullOrBlank()) {
                resolvedEsas = "${slugMatch.groupValues[1]}/${slugMatch.groupValues[2]}"
            }
            val rawSlugCourt = slugMatch.groupValues[3]
                .replace(Regex("""_(?:Ek_?Rapor|Kok_?Rapor|Delil_?Tespiti|Zarar_?Tespiti).*$""", RegexOption.IGNORE_CASE), "")
                .replace('_', ' ')
                .replace(Regex("""\b(\d+)\s+(AHM|SHM|TM|İHM|ATM|ACM|HD|CD|KM)\b""", RegexOption.IGNORE_CASE), "$1. $2")
                .trim()
            if (rawSlugCourt.length >= 3) courtFromSlug = rawSlugCourt
        }

        // 2. Mahkeme: açık alan > "Mahkeme:" satırı > Drive klasör slug'ı
        var resolvedCourt = mahkeme?.trim()?.takeIf { it.isNotBlank() }
        if (resolvedCourt.isNullOrBlank()) {
            resolvedCourt = Regex("""Mahkeme\s*[:：]\s*([^\n|]+)""", RegexOption.IGNORE_CASE)
                .find(text)?.groupValues?.get(1)?.trim()?.takeIf { it.isNotBlank() }
        }
        if (resolvedCourt.isNullOrBlank()) {
            resolvedCourt = courtFromSlug
        }
        val shortCourt = resolvedCourt?.let(::abbreviateCourtName)?.takeIf { it.isNotBlank() }

        // 3. Görev Türü: açık alan > "Görev Türü:" satırı > "[UYAP Plus → ...]" > metin içeriği
        val explicitTypeLine = Regex("""Görev\s+Türü\s*[:：]\s*([^\n|]+)""", RegexOption.IGNORE_CASE)
            .find(text)?.groupValues?.get(1)?.trim()
        val headerBracketType = Regex("""\[UYAP\s+Plus\s*→\s*([^\]]+)\]""", RegexOption.IGNORE_CASE)
            .find(text)?.groupValues?.get(1)?.trim()
        val taskLabel = normalizeUyapTaskLabel(
            taskType = taskType?.takeIf { it.isNotBlank() && !it.equals("serbest", ignoreCase = true) }
                ?: explicitTypeLine
                ?: headerBracketType,
            prompt = text,
            title = fallbackTitle,
        )

        val parts = buildList {
            if (!resolvedEsas.isNullOrBlank()) add(resolvedEsas)
            if (!shortCourt.isNullOrBlank()) add(shortCourt)
            if (taskLabel.isNotBlank()) add(taskLabel)
        }
        if (parts.isEmpty()) return null
        // En az esas no veya mahkeme varsa içerik odaklı UYAP başlığı geçerlidir
        if (resolvedEsas.isNullOrBlank() && shortCourt.isNullOrBlank()) return null
        return cutAtWord(parts.joinToString(" · "), 68)
    }
}
