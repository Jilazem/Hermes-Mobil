package com.hermes.mobile.data.bots.rules

import java.io.BufferedReader
import java.io.IOException
import java.io.InputStreamReader
import java.io.OutputStream
import java.net.InetSocketAddress
import java.net.Socket
import java.text.SimpleDateFormat
import java.util.Base64
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import java.util.UUID
import javax.net.ssl.SSLSocket
import javax.net.ssl.SSLSocketFactory

/** Gönderim hesabı. Şifre SecretStore'da durur; kayda, hataya ve [toString]'e yazılmaz. */
class MailAccount(val address: String, val password: String, val host: String = "smtp.gmail.com", val port: Int = 465) {
    override fun toString() = "MailAccount(***)"
}

/**
 * Tek iş yapan SMTP istemcisi: tek alıcıya düz metin mail. Bağlantı baştan TLS'tir (465) ve
 * sunucu adı doğrulanır; düz bağlantıya düşmez.
 */
class MailSender(private val connect: (MailAccount) -> Socket = ::tls) {
    /** Sunucu maili kabul etmedi: gitmediği kesindir, yeniden denenebilir. */
    class Rejected(message: String) : IOException(message)

    fun send(account: MailAccount, to: String, subject: String, body: String, now: Long = System.currentTimeMillis()) {
        if (!RuleGuard.isEmail(to) || !RuleGuard.isEmail(account.address)) throw Rejected("Mail adresi geçersiz")
        val socket = try { connect(account) } catch (e: IOException) { throw Rejected("Mail sunucusuna bağlanılamadı") }
        socket.use { s ->
            s.soTimeout = 20_000
            val input = BufferedReader(InputStreamReader(s.getInputStream(), Charsets.US_ASCII))
            val out = s.getOutputStream()
            fun ask(line: String?, ok: Int, fail: String) {
                if (line != null) out.line(line)
                val code = try { reply(input) } catch (e: IOException) { throw Rejected("Mail sunucusu yanıt vermedi") }
                if (code != ok) throw Rejected(fail)
            }
            ask(null, 220, "Mail sunucusu hazır değil")
            ask("EHLO hermes.local", 250, "Mail sunucusu bağlantıyı kabul etmedi")
            val login = Base64.getEncoder().encodeToString("\u0000${account.address}\u0000${account.password}".toByteArray())
            ask("AUTH PLAIN $login", 235, "Mail hesabı girişi kabul edilmedi. Uygulama şifresini yenile.")
            ask("MAIL FROM:<${account.address}>", 250, "Gönderen adresi kabul edilmedi")
            ask("RCPT TO:<$to>", 250, "Alıcı adresi kabul edilmedi")
            ask("DATA", 354, "Mail sunucusu metni kabul etmedi")
            out.write(message(account.address, to, subject, body, now).toByteArray(Charsets.US_ASCII))
            out.write("\r\n.\r\n".toByteArray(Charsets.US_ASCII)); out.flush()
            // Buradan sonra kopan bağlantı "gitmedi" demek değildir: IOException olarak çıkar, yinelenmez.
            val code = reply(input)
            if (code != 250) throw Rejected("Mail sunucusu maili reddetti")
            runCatching { out.line("QUIT") }
        }
    }

    private fun OutputStream.line(s: String) { require('\r' !in s && '\n' !in s); write((s + "\r\n").toByteArray(Charsets.US_ASCII)); flush() }

    private fun reply(r: BufferedReader): Int {
        repeat(100) {
            val l = r.readLine() ?: throw IOException("Bağlantı kapandı")
            if (l.length < 3) throw IOException("Yanıt anlaşılmadı")
            if (l.length == 3 || l[3] == ' ') return l.take(3).toIntOrNull() ?: throw IOException("Yanıt anlaşılmadı")
        }
        throw IOException("Yanıt bitmedi")
    }

    companion object {
        /** Başlık ve gövde base64: Türkçe bozulmaz, satır başı noktası ve başlık ekleme (CRLF) etkisizdir. */
        internal fun message(from: String, to: String, subject: String, body: String, now: Long): String {
            val date = SimpleDateFormat("EEE, d MMM yyyy HH:mm:ss Z", Locale.US).apply { timeZone = TimeZone.getDefault() }.format(Date(now))
            val text = Base64.getMimeEncoder(76, "\r\n".toByteArray()).encodeToString(body.replace("\r\n", "\n").replace("\n", "\r\n").toByteArray())
            return listOf(
                "From: <$from>", "To: <$to>", "Subject: ${encoded(subject)}", "Date: $date", "Message-ID: <${UUID.randomUUID()}@hermes.local>",
                "Auto-Submitted: auto-generated", "MIME-Version: 1.0", "Content-Type: text/plain; charset=UTF-8", "Content-Transfer-Encoding: base64", "", text,
            ).joinToString("\r\n")
        }

        private fun encoded(s: String): String {
            val clean = s.replace(Regex("[\\r\\n\\t]+"), " ").trim()
            val out = ArrayList<String>(); val cur = StringBuilder()
            clean.codePoints().forEach { cp ->
                val ch = String(Character.toChars(cp))
                if ((cur.toString() + ch).toByteArray().size > 42) { out += cur.toString(); cur.clear() }
                cur.append(ch)
            }
            out += cur.toString()
            return out.joinToString("\r\n ") { "=?UTF-8?B?" + Base64.getEncoder().encodeToString(it.toByteArray()) + "?=" }
        }

        private fun tls(a: MailAccount): Socket {
            val s = SSLSocketFactory.getDefault().createSocket() as SSLSocket
            try {
                s.connect(InetSocketAddress(a.host, a.port), 10_000)
                s.soTimeout = 20_000
                s.sslParameters = s.sslParameters.apply { endpointIdentificationAlgorithm = "HTTPS"; serverNames = listOf(javax.net.ssl.SNIHostName(a.host)) }
                s.startHandshake()
                return s
            } catch (e: Exception) { runCatching { s.close() }; throw if (e is IOException) e else IOException(e) }
        }
    }
}
