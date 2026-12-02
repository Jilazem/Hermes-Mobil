package com.hermes.mobile.data

import java.net.URI
import java.net.URLEncoder

internal fun conversationFileName(raw: String): String {
    val uri=runCatching{URI(raw)}.getOrNull()
    val encoded=uri?.rawQuery?.split('&')?.firstOrNull{it.startsWith("path=")}?.substringAfter('=')
    val path=encoded?.let{runCatching{java.net.URLDecoder.decode(it,"UTF-8")}.getOrNull()} ?: uri?.path ?: raw
    return path.substringAfterLast('/').substringAfterLast('\\').replace(Regex("[^\\p{L}\\p{N}._ -]"),"_").take(128).ifBlank{"dosya"}
}

internal fun isConversationDocument(raw: String): Boolean = conversationFileName(raw).substringAfterLast('.',"").lowercase(java.util.Locale.ROOT) in
    setOf("pdf","doc","docx","xls","xlsx","ppt","pptx","odt","ods","odp","rtf","txt","md","csv","json","zip","udf")

internal fun isInlineConversationImage(raw: String): Boolean {
    if (raw.length > 11_184_850) return false
    val comma = raw.indexOf(',')
    if (comma < 0 || raw.substring(0, comma).lowercase(java.util.Locale.ROOT) !in setOf("data:image/png;base64", "data:image/jpeg;base64", "data:image/jpg;base64", "data:image/webp;base64", "data:image/gif;base64")) return false
    return raw.length > comma + 1 && raw.substring(comma + 1).all { it in 'a'..'z' || it in 'A'..'Z' || it in '0'..'9' || it in "+/=" }
}

/**
 * The file a whole line points at in the forms Hermes writes into a transcript, or null:
 * - `@file:/abs/path` and `@file:`/abs path with spaces`` (attachments), optionally after
 *   `📎 ` or `Ek dosya: <name> → `,
 * - `MEDIA:/abs/path` (the agent's media delivery line),
 * - a line that is only a backticked absolute path.
 * Only absolute server paths with a media/document extension qualify; relative paths cannot be
 * resolved and stay text.
 */
internal fun mediaReferenceTarget(line: String): String? {
    var s = line.trim()
    // Leading emoji/bullets the gateway puts before references (📎, 📄, 🖼️, •, -).
    s = s.replace(Regex("""^[^\p{L}\p{N}@`/\[]+"""), "")
    Regex("""^Ek dosya:.*?→\s*""").find(s)?.let { s = s.substring(it.range.last + 1) }
    s = when {
        s.startsWith("@file:") -> s.removePrefix("@file:")
        s.startsWith("MEDIA:") -> s.removePrefix("MEDIA:")
        s.startsWith("`") && s.endsWith("`") && s.length > 2 -> s
        else -> return null
    }.trim()
    if (s.length > 2 && s.startsWith("`") && s.endsWith("`")) s = s.substring(1, s.length - 1).trim()
    return s.takeIf { isServerMediaPath(it) }
}

/**
 * A photo sent from a client is stored in the transcript as the gateway's vision envelope:
 * `[The user sent an image~ Here's what I can see …: <description>]` followed by
 * `[If you need a closer look, use vision_analyze with image_url: /abs/file.jpg ~]`.
 * Shown verbatim it is a wall of text and the photo itself needs a download. Each envelope
 * becomes a `MEDIA:/abs/file.jpg` line (rendered inline); the description is dropped from the
 * view only — the stored message is untouched.
 */
private val IMAGE_ENVELOPE = Regex(
    """\[The user sent an image[~:]?[\s\S]*?]\s*\[If you need a closer look, use vision_analyze with image_url: (\S+?)\s*~?]""",
)

internal fun expandImageEnvelopes(text: String): String {
    if (!text.contains("[The user sent an image") || !text.contains("vision_analyze with image_url:")) return text
    return IMAGE_ENVELOPE.replace(text) { m ->
        val path = m.groupValues[1]
        if (isServerMediaPath(path)) "\nMEDIA:$path\n" else m.value
    }.trim()
}

/** Server file paths are read through the existing authenticated, root-checked media endpoint. */
internal fun isServerMediaPath(raw: String): Boolean = raw.startsWith('/') && !raw.startsWith("//") &&
    raw.length <= 8192 && raw.none { it.isISOControl() || it == '\\' } &&
    raw.split('/').none { it == ".." } && (mediaKindOf(raw) != MediaKind.NONE || isConversationDocument(raw))

internal fun serverMediaUrl(raw: String, server: ServerProfile): String? {
    val base = safeExternalUrl(server.activeUrl ?: server.normalizedUrl)?.trimEnd('/') ?: return null
    val apiPath = raw.substringBefore('?') in setOf("/api/media", "/api/files/download", "/api/files/stream")
    if (!apiPath && isServerMediaPath(raw)) return "$base/api/files/download?path=${URLEncoder.encode(raw, "UTF-8") }"
    val safe = safeExternalUrl(if(apiPath) base + raw else raw) ?: return null
    val origin = URI(base); val target = URI(safe)
    fun port(uri: URI) = if (uri.port >= 0) uri.port else if (uri.scheme.equals("https", true)) 443 else 80
    if (!origin.scheme.equals(target.scheme, true) || !origin.host.equals(target.host, true) || port(origin) != port(target)) return null
    if (target.path == "/api/media") {
        // /api/media returns a JSON data_url envelope, not file bytes.
        val path = target.rawQuery?.split('&')?.firstOrNull { it.startsWith("path=") }?.substringAfter('=') ?: return null
        val decoded = runCatching { java.net.URLDecoder.decode(path, "UTF-8") }.getOrNull() ?: return null
        return "$base/api/files/download?path=${URLEncoder.encode(decoded, "UTF-8") }"
    }
    return safe.takeIf { target.path in setOf("/api/files/download", "/api/files/stream") }
}

internal fun conversationMediaKind(raw: String): MediaKind {
    val direct = mediaKindOf(raw)
    if (direct != MediaKind.NONE) return direct
    val uri = runCatching { URI(raw) }.getOrNull() ?: return MediaKind.NONE
    if (uri.path !in setOf("/api/media", "/api/files/download", "/api/files/stream")) return MediaKind.NONE
    val path = uri.rawQuery?.split('&')?.firstOrNull { it.startsWith("path=") }?.substringAfter('=') ?: return MediaKind.NONE
    return mediaKindOf(runCatching { java.net.URLDecoder.decode(path, "UTF-8") }.getOrNull())
}
