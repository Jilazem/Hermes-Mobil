package com.hermes.mobile.data

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import java.net.URI
import java.net.URLDecoder
import java.nio.charset.StandardCharsets
import java.util.Base64

/**
 * QR kod / eşleştirme bağlantısı çözümleyici (v9.3.0 — saf Kotlin, birim testli).
 *
 * Desteklenen biçimler:
 * 1. `hermes://pair?url=http://192.168.1.101:9120&token=...&name=Mac+Mini&remote=https://...`
 * 2. JSON: `{"name":"Mac Mini","url":"http://192.168.1.101:9120","token":"...","remoteUrl":"https://..."}`
 * 3. Kısa hat: `http://192.168.1.101:9120|<token>|<ad>|<uzak-adres>`
 * 4. Base64 sarmalı: `hermes-qr:<base64(json veya uri)>`
 */
data class QrPairingPayload(
    val name: String,
    val baseUrl: String,
    val token: String,
    val remoteUrl: String = "",
    val note: String = "",
) {
    fun toServerProfile(): ServerProfile = ServerProfile(
        name = name,
        baseUrl = baseUrl,
        token = token,
        note = note,
        remoteUrl = remoteUrl,
    )
}

sealed interface QrParseResult {
    data class Ok(val payload: QrPairingPayload) : QrParseResult
    data class Error(val messageTr: String, val messageEn: String) : QrParseResult
}

object QrPairingLogic {

    private val json = Json { ignoreUnknownKeys = true }

    fun parse(rawInput: String): QrParseResult {
        val trimmed = rawInput.trim()
        if (trimmed.isEmpty()) {
            return QrParseResult.Error(
                "Eşleştirme kodu boş.",
                "Pairing payload is empty.",
            )
        }

        // `hermes-qr:<base64>` sarmalını aç
        val unwrapped = if (trimmed.startsWith("hermes-qr:", ignoreCase = true)) {
            val b64 = trimmed.substringAfter(":").trim()
            runCatching {
                String(Base64.getDecoder().decode(b64), StandardCharsets.UTF_8).trim()
            }.getOrElse {
                return QrParseResult.Error(
                    "Base64 QR verisi okunamadı.",
                    "Could not decode Base64 QR payload.",
                )
            }
        } else trimmed

        return when {
            unwrapped.startsWith("{") -> parseJson(unwrapped)
            unwrapped.startsWith("hermes://", ignoreCase = true) -> parseUri(unwrapped)
            '|' in unwrapped -> parsePipe(unwrapped)
            else -> QrParseResult.Error(
                "Tanınmayan QR biçimi. hermes://pair?..., JSON veya adres|token biçimi kullanın.",
                "Unrecognized QR format. Use hermes://pair?..., JSON, or url|token.",
            )
        }
    }

    private fun parseUri(raw: String): QrParseResult {
        val query = raw.substringAfter('?', "")
        if (query.isBlank()) {
            return QrParseResult.Error(
                "Eşleştirme bağlantısında parametre yok.",
                "Pairing URI has no query parameters.",
            )
        }
        val params = LinkedHashMap<String, String>()
        for (pair in query.split('&')) {
            if (pair.isBlank()) continue
            val k = decode(pair.substringBefore('=')).trim().lowercase()
            val v = decode(pair.substringAfter('=', "")).trim()
            if (k.isNotEmpty()) params[k] = v
        }
        val url = params["url"] ?: params["baseurl"] ?: params["base_url"] ?: params["endpoint"] ?: ""
        val token = params["token"] ?: params["session_token"] ?: params["sessiontoken"] ?: ""
        val remote = params["remote"] ?: params["remoteurl"] ?: params["remote_url"] ?: ""
        val name = params["name"] ?: params["label"] ?: ""
        val note = params["note"] ?: ""
        return validate(name = name, baseUrl = url, token = token, remoteUrl = remote, note = note)
    }

    private fun parseJson(raw: String): QrParseResult {
        val obj = runCatching { json.parseToJsonElement(raw) as? JsonObject }.getOrNull()
            ?: return QrParseResult.Error(
                "Geçersiz JSON QR verisi.",
                "Invalid JSON QR payload.",
            )
        fun str(vararg keys: String): String {
            for (k in keys) {
                val v = (obj[k] as? JsonPrimitive)?.content?.trim()
                if (!v.isNullOrBlank()) return v
            }
            return ""
        }
        return validate(
            name = str("name", "label"),
            baseUrl = str("url", "baseUrl", "base_url", "endpoint"),
            token = str("token", "sessionToken", "session_token"),
            remoteUrl = str("remoteUrl", "remote_url", "remote"),
            note = str("note"),
        )
    }

    private fun parsePipe(raw: String): QrParseResult {
        val parts = raw.split('|').map { it.trim() }
        val url = parts.getOrNull(0).orEmpty()
        val token = parts.getOrNull(1).orEmpty()
        val name = parts.getOrNull(2).orEmpty()
        val remote = parts.getOrNull(3).orEmpty()
        return validate(name = name, baseUrl = url, token = token, remoteUrl = remote, note = "")
    }

    private fun validate(
        name: String,
        baseUrl: String,
        token: String,
        remoteUrl: String,
        note: String,
    ): QrParseResult {
        val cleanUrl = baseUrl.trim().trimEnd('/')
        if (!isValidHttpUrl(cleanUrl)) {
            return QrParseResult.Error(
                "Geçerli bir http:// veya https:// sunucu adresi gerekli.",
                "A valid http:// or https:// server URL is required.",
            )
        }
        val cleanRemote = remoteUrl.trim().trimEnd('/')
        if (cleanRemote.isNotEmpty() && !isValidHttpUrl(cleanRemote)) {
            return QrParseResult.Error(
                "Uzak adres http:// veya https:// ile başlamalı.",
                "Remote URL must start with http:// or https://.",
            )
        }
        val cleanToken = token.trim()
        if (cleanToken.isEmpty() || cleanToken.any { it.isISOControl() }) {
            return QrParseResult.Error(
                "Geçerli bir oturum anahtarı (token) gerekli.",
                "A valid session token is required.",
            )
        }
        val host = runCatching { URI(cleanUrl).host.orEmpty() }.getOrDefault("")
        val resolvedName = name.trim().take(48).ifBlank {
            if (host.isNotBlank()) "Hermes ($host)" else "Hermes"
        }
        return QrParseResult.Ok(
            QrPairingPayload(
                name = resolvedName,
                baseUrl = cleanUrl,
                token = cleanToken,
                remoteUrl = cleanRemote,
                note = note.trim().take(120),
            ),
        )
    }

    private fun isValidHttpUrl(url: String): Boolean {
        if (!url.startsWith("http://", ignoreCase = true) &&
            !url.startsWith("https://", ignoreCase = true)
        ) return false
        val uri = runCatching { URI(url) }.getOrNull() ?: return false
        return !uri.host.isNullOrBlank()
    }

    private fun decode(raw: String): String =
        runCatching { URLDecoder.decode(raw, StandardCharsets.UTF_8.name()) }.getOrDefault(raw)

    /** Tokenı önizlemede güvenli biçimde maskeler. */
    fun maskToken(token: String): String {
        val clean = token.trim()
        return when {
            clean.length <= 4 -> "••••"
            clean.length <= 10 -> "••••" + clean.takeLast(3)
            else -> clean.take(4) + "••••" + clean.takeLast(4)
        }
    }
}
