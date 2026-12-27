package com.hermes.mobile.data.bots.rules

import org.junit.Assert.*
import org.junit.Test
import java.net.ServerSocket
import java.net.Socket
import java.util.Base64
import kotlin.concurrent.thread

class MailSenderTest {
    private val acc = MailAccount("ben@example.com", "gizli-sifre")

    /** Tek bağlantılık sahte sunucu. [auth]: giriş yanıtı; [cut]: metinden sonra yanıtsız kapat. */
    private fun with(auth: String = "235 ok", rcpt: String = "250 ok", cut: Boolean = false, block: (MailSender) -> Unit): List<String> {
        val got = ArrayList<String>(); val ss = ServerSocket(0)
        val t = thread {
            ss.accept().use { s ->
                val r = s.getInputStream().bufferedReader(); val o = s.getOutputStream()
                fun say(x: String) { o.write("$x\r\n".toByteArray()); o.flush() }
                say("220 hazir")
                while (true) {
                    val l = r.readLine() ?: break; got += l
                    when {
                        l.startsWith("EHLO") -> { say("250-sunucu"); say("250 AUTH PLAIN") }
                        l.startsWith("AUTH") -> say(auth)
                        l.startsWith("RCPT") -> say(rcpt)
                        l == "DATA" -> { say("354 yaz"); while (true) { val d = r.readLine() ?: break; got += d; if (d == ".") break }; if (cut) return@use; say("250 alindi") }
                        l == "QUIT" -> { say("221"); break }
                        else -> say("250 ok")
                    }
                }
            }
        }
        try { block(MailSender { Socket("127.0.0.1", ss.localPort) }) } finally { t.join(3000); ss.close() }
        return got
    }

    @Test fun turkceMailDogruGider() {
        val body = "Duruşma günü değişti.\n.tek nokta satırı\nşğüöçıİ"
        val g = with { it.send(acc, "alici@example.com", "Mahkeme SMS'i · Şöyle uzun bir başlık, ğüşiöç harfleriyle", body, 1_800_000_000_000L) }
        assertTrue("RCPT TO:<alici@example.com>" in g); assertEquals(1, g.count { it.startsWith("RCPT") }); assertTrue(g.any { it == "To: <alici@example.com>" })
        val start = g.indexOf(""); val b64 = g.subList(start + 1, g.indexOf(".")).joinToString("")
        assertEquals(body.replace("\n", "\r\n"), String(Base64.getMimeDecoder().decode(b64)))
        val sub = g.dropWhile { !it.startsWith("Subject:") }.takeWhile { it.startsWith("Subject:") || it.startsWith(" ") }.joinToString("") { it.removePrefix("Subject:").trim().removePrefix("=?UTF-8?B?").removeSuffix("?=").let { x -> String(Base64.getDecoder().decode(x)) } }
        assertEquals("Mahkeme SMS'i · Şöyle uzun bir başlık, ğüşiöç harfleriyle", sub)
        assertTrue(g.all { it.length < 200 })
    }

    @Test fun basligaSatirEklenemez() {
        val g = with { it.send(acc, "alici@example.com", "x\r\nBcc: kotu@example.com", "b") }
        assertFalse(g.any { it.startsWith("Bcc") })
        try { MailSender { fail(); throw Error() }.send(acc, "a@b.com>\r\nRCPT TO:<c@d.com", "x", "y"); fail() } catch (e: MailSender.Rejected) { }
    }

    @Test fun hatalarAyrilir() {
        with(auth = "535 5.7.8 gizli-sifre") { try { it.send(acc, "a@example.com", "x", "y"); fail() } catch (e: MailSender.Rejected) { assertFalse(e.message!!.contains("gizli-sifre")) } }
        with(rcpt = "550 yok") { try { it.send(acc, "a@example.com", "x", "y"); fail() } catch (e: MailSender.Rejected) { } }
        with(cut = true) { try { it.send(acc, "a@example.com", "x", "y"); fail() } catch (e: MailSender.Rejected) { fail("belirsiz olmalıydı") } catch (e: java.io.IOException) { } }
        assertFalse(acc.toString().contains("gizli"))
    }
}
