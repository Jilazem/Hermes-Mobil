package com.hermes.mobile.data.bots.rules

import android.app.Notification
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Process
import android.service.notification.StatusBarNotification
import androidx.core.app.NotificationCompat
import androidx.core.app.Person
import androidx.core.app.RemoteInput
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Uydurma WhatsApp bildirimleri: hangi satır olay sayılır, hangisi sayılmaz. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class RuleSourcesTest {
    private val c: Context = org.robolectric.RuntimeEnvironment.getApplication()
    private val now = 1_800_000_000_000L
    private val ayse = Person.Builder().setName("Ayşe Örnek").build()

    private fun sbn(pkg: String, n: Notification) = StatusBarNotification(pkg, pkg, 1, "t", 10, 0, 0, n, Process.myUserHandle(), now)
    private fun chat(group: Boolean = false, title: String? = null, reply: Boolean = true, fill: NotificationCompat.MessagingStyle.() -> Unit): Notification {
        val style = NotificationCompat.MessagingStyle(Person.Builder().setName("Sen").build()).setGroupConversation(group)
        if (title != null) style.setConversationTitle(title)
        val b = NotificationCompat.Builder(c, "x").setSmallIcon(android.R.drawable.ic_dialog_info).setContentTitle(title ?: "Ayşe Örnek").setStyle(style.apply(fill))
        if (reply) b.addAction(NotificationCompat.Action.Builder(0, "Yanıtla", PendingIntent.getBroadcast(c, 1, Intent("x"), PendingIntent.FLAG_MUTABLE)).addRemoteInput(RemoteInput.Builder("r").build()).build())
        return b.build()
    }

    @Test fun yalnizYeniVeKarsidanGelenMesajOlayOlur() {
        val n = chat { addMessage("dünkü mesaj", now - 86_400_000L, ayse); addMessage("benim yanıtım", now - 2000, null as Person?); addMessage("neredesin", now - 1000, ayse) }
        val e = RuleSources.events(c, sbn("com.whatsapp", n), now)
        assertEquals(listOf("neredesin"), e.map { it.text })
        assertEquals("Ayşe Örnek", e[0].sender); assertEquals("WhatsApp", e[0].app); assertEquals(TriggerKind.Chat, e[0].kind); assertTrue(e[0].canReply); assertFalse(e[0].isGroup)
    }

    @Test fun grupVeYanitsizBildirimIsaretlenir() {
        val e = RuleSources.events(c, sbn("com.whatsapp", chat(group = true, title = "Mahalle", reply = false) { addMessage("selam", now, ayse) }), now).single()
        assertTrue(e.isGroup); assertFalse(e.canReply); assertEquals("Mahalle", e.sender)
    }

    @Test fun ozetSuregelenVeUygulamaNotuAtlanir() {
        val plain = { f: Int -> NotificationCompat.Builder(c, "x").setSmallIcon(android.R.drawable.ic_dialog_info).setContentTitle("WhatsApp").setContentText("Yeni mesajlar denetleniyor").build().apply { flags = flags or f } }
        assertTrue(RuleSources.events(c, sbn("com.whatsapp", plain(0)), now).isEmpty())
        listOf(Notification.FLAG_GROUP_SUMMARY, Notification.FLAG_ONGOING_EVENT, Notification.FLAG_FOREGROUND_SERVICE).forEach { assertTrue(RuleSources.events(c, sbn("com.ornek", plain(it)), now).isEmpty()) }
        assertTrue("kendi bildirimimiz kuralı tetiklemez", RuleSources.events(c, sbn(c.packageName, plain(0)), now).isEmpty())
        assertEquals(TriggerKind.Notification, RuleSources.events(c, sbn("com.ornek", plain(0)), now).single().kind)
    }

    @Test fun dinleyiciYoksaYanitGitmez() = assertFalse(com.hermes.mobile.data.MessageInbox.replyToKey(c, "anahtar", "Ayşe Örnek", "selam"))
}
