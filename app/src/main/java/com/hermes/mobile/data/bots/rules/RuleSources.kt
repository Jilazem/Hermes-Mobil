package com.hermes.mobile.data.bots.rules

import android.app.Notification
import android.content.Context
import android.service.notification.StatusBarNotification
import androidx.core.app.NotificationCompat
import com.hermes.mobile.data.FeedRepository
import com.hermes.mobile.data.HermesNotificationListener
import com.hermes.mobile.data.MessageInbox
import com.hermes.mobile.data.PhoneRead
import com.hermes.mobile.data.ServerProfileStore
import com.hermes.mobile.data.SharedHttp
import com.hermes.mobile.data.UyapBridgeClient
import com.hermes.mobile.data.XFeedConnector
import com.hermes.mobile.data.db.HermesDatabase
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.Request
import org.xml.sax.InputSource
import java.io.IOException
import java.io.StringReader
import javax.xml.parsers.DocumentBuilderFactory

/** Kuralların okuduğu yerler. Hiçbiri saklamaz; süzgeçten geçmeyen satır dışarı çıkmaz. */
internal object RuleSources {
    private val SMS_APPS = setOf("com.google.android.apps.messaging", "com.samsung.android.messaging", "com.android.mms")
    private const val FRESH_MS = 10 * 60_000L

    private fun kind(pkg: String): TriggerKind = when (pkg) {
        in SMS_APPS -> TriggerKind.Sms
        in MessageInbox.MESSAGING_APPS -> TriggerKind.Chat
        else -> TriggerKind.Notification
    }

    private fun skip(context: Context, sbn: StatusBarNotification): Boolean {
        val f = sbn.notification.flags
        return sbn.packageName == context.packageName || f and Notification.FLAG_GROUP_SUMMARY != 0 || f and Notification.FLAG_ONGOING_EVENT != 0 || f and Notification.FLAG_FOREGROUND_SERVICE != 0
    }

    /**
     * Bildirimdeki yeni mesajlar. Sohbet bildirimi eski satırları da taşır: yalnız son on dakikanın
     * mesajları olay sayılır, aynı mesajın yinelenmesini motor eler. Kullanıcının kendi yanıtı atlanır.
     */
    fun events(context: Context, sbn: StatusBarNotification, now: Long): List<Incoming> {
        if (skip(context, sbn)) return emptyList()
        val n = sbn.notification
        val k = kind(sbn.packageName)
        val app = MessageInbox.MESSAGING_APPS[sbn.packageName] ?: HermesNotificationListener.appLabel(context, sbn.packageName)
        val style = NotificationCompat.MessagingStyle.extractMessagingStyleFromNotification(n)
        val title = (style?.conversationTitle ?: n.extras.getCharSequence(Notification.EXTRA_TITLE))?.toString()?.trim().orEmpty()
        val canReply = n.actions?.any { a -> a.remoteInputs?.any { it.allowFreeFormInput } == true } == true
        fun make(text: String, at: Long) = Incoming(k, sbn.packageName, app, title, text, at, sbn.key, style?.isGroupConversation == true, canReply)
        if (style != null && style.messages.isNotEmpty()) {
            return style.messages.filter { it.person != null && now - it.timestamp < FRESH_MS }.takeLast(5)
                .mapNotNull { m -> m.text?.toString()?.trim()?.takeIf(String::isNotEmpty)?.let { make(it, m.timestamp) } }
        }
        // Sohbet uygulamasının "yeni mesajlar denetleniyor" gibi kendi bildirimi mesaj değildir.
        if (k == TriggerKind.Chat) return emptyList()
        val text = body(n) ?: return emptyList()
        return listOf(make(text, 0L))
    }

    private fun body(n: Notification): String? =
        (n.extras.getCharSequence(Notification.EXTRA_BIG_TEXT) ?: n.extras.getCharSequence(Notification.EXTRA_TEXT))?.toString()?.trim()?.takeIf { it.isNotEmpty() }

    /** Bildirimi duran mesajlar, sohbet başına bir kayıt; gizli satırlar tek tek düşer. */
    fun waiting(context: Context, secret: SensitiveText, allowed: Set<String>): List<Incoming> {
        val active = HermesNotificationListener.activeOrNull() ?: throw IOException("Bildirim erişimi kapalı, mesajlar okunamadı")
        return active.filter { kind(it.packageName).isMessage && !skip(context, it) }.sortedByDescending { it.postTime }.take(30).mapNotNull { sbn ->
            val n = sbn.notification
            val style = NotificationCompat.MessagingStyle.extractMessagingStyleFromNotification(n)
            val app = MessageInbox.MESSAGING_APPS[sbn.packageName].orEmpty()
            val title = (style?.conversationTitle ?: n.extras.getCharSequence(Notification.EXTRA_TITLE))?.toString()?.trim().orEmpty()
            val lines = style?.messages.orEmpty().takeLast(8).mapNotNull { m ->
                val t = m.text?.toString()?.trim().orEmpty()
                if (t.isEmpty()) null else t to ((if (m.person == null) "Sen" else m.person?.name?.toString().orEmpty()).takeIf { it.isNotBlank() && it != title })
            }.ifEmpty { if (kind(sbn.packageName) == TriggerKind.Chat) emptyList() else listOfNotNull(body(n)?.let { it to null }) }
            val clean = lines.filter { (t, _) -> secret.check(title, t, sbn.packageName, app, allowed) == null }
            if (clean.isEmpty()) null else Incoming(kind(sbn.packageName), sbn.packageName, app, title, clean.joinToString("\n") { (t, who) -> if (who == null) t else "$who: $t" }, sbn.postTime, sbn.key)
        }
    }

    fun calendar(context: Context): List<Incoming> {
        if (androidx.core.content.ContextCompat.checkSelfPermission(context, android.Manifest.permission.READ_CALENDAR) != android.content.pm.PackageManager.PERMISSION_GRANTED) throw IOException("Takvim izni kapalı")
        return listOf(Incoming(TriggerKind.Manual, app = "Takvim", text = PhoneRead(context).upcomingEvents(hours = 24, limit = 20)))
    }

    /** Yalnız adı, durumu ve tarihleri: dosya içeriği ve taraf adı okunmaz. */
    fun uyap(context: Context): List<Incoming> {
        val cases = UyapBridgeClient(context).listCases(limit = 60).getOrElse { throw IOException("UYAP Plus görev listesi okunamadı") }
        val rows = cases.filter { it.teslimTarihiIso.isNotBlank() || it.durusmaTarihiIso.isNotBlank() }
            .sortedBy { listOf(it.teslimTarihiIso, it.durusmaTarihiIso).filter(String::isNotBlank).min() }.take(25)
            .joinToString("\n") { c ->
                listOf("${c.mahkeme} ${c.esasNo}".trim(), c.durumLabel, c.teslimTarihiIso.take(10).let { if (it.isBlank()) "" else "teslim $it" }, c.durusmaTarihiIso.take(16).let { if (it.isBlank()) "" else "duruşma $it" })
                    .filter(String::isNotBlank).joinToString(" · ")
            }
        return if (rows.isBlank()) emptyList() else listOf(Incoming(TriggerKind.Manual, app = "UYAP Plus", text = rows))
    }

    /**
     * Bağlı X (Twitter) akışını okur:
     * 1. Mac Köprüsü + X API v2 + RSS/Nitter kaynaklarından taze gönderileri çeker (hata varsa önbellekle sürer).
     * 2. Kuralda `@hesap` (`trigger.sender`) yazılıysa o hesaplara özel RSS/API çekimini de ekler ve filtreler.
     * 3. Kuralda anahtar sözcük (`trigger.contains`) varsa yalnız eşleşen gönderileri döndürür.
     */
    suspend fun xFeed(context: Context, rule: BotRule?): List<Incoming> = withContext(Dispatchers.IO) {
        val repo = FeedRepository(context)
        val profile = runCatching { ServerProfileStore(context).active() }.getOrNull()
        runCatching { repo.refreshFromServer(profile, maxPages = 2) }

        val wantedHandles = rule?.trigger?.sender.orEmpty()
            .split(',', ' ', '\n')
            .mapNotNull(XFeedConnector::normalizeXHandle)
            .distinct()
        if (wantedHandles.isNotEmpty()) {
            val cfg = repo.loadXConfig()
            val merged = cfg.copy(handles = (cfg.handles + wantedHandles).distinct())
            runCatching {
                val (extra, _) = XFeedConnector(SharedHttp.client).fetchConfiguredSources(merged)
                if (extra.isNotEmpty()) HermesDatabase.get(context).feedDao().upsertFreshItems(extra)
            }
        }

        val keywords = rule?.trigger?.contains.orEmpty().filter { it.isNotBlank() }
        val cutoff = System.currentTimeMillis() - 7 * 86_400_000L
        val rawItems = HermesDatabase.get(context).feedDao().listBySource("x")
            .filter { !it.dismissed }
            .sortedByDescending { it.publishedAtMs.takeIf { ts -> ts > 0L } ?: it.updatedAtMs }
        val freshOrRecent = rawItems.filter { (it.publishedAtMs.takeIf { ts -> ts > 0L } ?: it.updatedAtMs) >= cutoff }
            .ifEmpty { rawItems }

        freshOrRecent
            .filter { item ->
                val itemHandle = XFeedConnector.normalizeXHandle(item.handle) ?: XFeedConnector.normalizeXHandle(item.author)
                val handleOk = wantedHandles.isEmpty() || (itemHandle != null && wantedHandles.any { it.equals(itemHandle, ignoreCase = true) })
                if (!handleOk) return@filter false
                if (keywords.isEmpty()) return@filter true
                val hay = RuleText.fold("${item.title} ${item.summary} ${item.author} ${item.handle}")
                keywords.any { RuleText.hasWord(hay, it) }
            }
            .take(15)
            .map { item ->
                val who = item.handle.takeIf { it.isNotBlank() } ?: item.author.ifBlank { "X" }
                val body = listOf(item.title, item.summary, item.sourceUrl)
                    .map { it.trim() }
                    .filter { it.isNotBlank() }
                    .distinct()
                    .joinToString("\n")
                Incoming(
                    kind = TriggerKind.Manual,
                    app = "X",
                    sender = who,
                    text = body.take(800),
                    at = item.publishedAtMs.takeIf { it > 0L } ?: item.updatedAtMs,
                )
            }
    }

    /**
     * Güvenli HTTPS Web / RSS / Atom / GitHub beslemesi okuyucu (en çok 512 KB).
     */
    suspend fun webFeed(url: String, contains: List<String> = emptyList()): List<Incoming> = withContext(Dispatchers.IO) {
        if (!RuleGuard.isHttpsUrl(url)) throw IOException("Geçersiz web/RSS adresi (https:// gerekli)")
        val req = Request.Builder()
            .url(url)
            .header("User-Agent", "HermesMobilBot/9.6")
            .header("Accept", "application/rss+xml, application/atom+xml, application/xml, text/xml, text/html, text/plain, */*")
            .build()
        val body = SharedHttp.client.newCall(req).execute().use { res ->
            if (!res.isSuccessful) throw IOException("Web kaynağı HTTP ${res.code} döndü")
            val bytes = res.body?.byteStream()?.use { stream ->
                val buf = ByteArray(512 * 1024)
                var total = 0
                while (total < buf.size) {
                    val n = stream.read(buf, total, buf.size - total)
                    if (n < 0) break
                    total += n
                }
                buf.copyOf(total)
            } ?: ByteArray(0)
            bytes.toString(Charsets.UTF_8)
        }
        parseWebFeedBody(body, url, contains)
    }

    /** RSS/Atom XML veya düz HTML sayfayı temiz [Incoming] satırlarına çevirir (JVM testli). */
    internal fun parseWebFeedBody(body: String, url: String, contains: List<String> = emptyList()): List<Incoming> {
        val trimmed = body.trim()
        if (trimmed.isBlank()) return emptyList()
        val host = runCatching { java.net.URI(url).host.orEmpty() }.getOrDefault("Web").removePrefix("www.")
        val items = ArrayList<Incoming>()

        if (trimmed.contains("<rss", ignoreCase = true) || trimmed.contains("<feed", ignoreCase = true) || trimmed.contains("<item>", ignoreCase = true) || trimmed.contains("<entry>", ignoreCase = true)) {
            runCatching {
                val dbf = DocumentBuilderFactory.newInstance().apply {
                    runCatching { setFeature("http://apache.org/xml/features/disallow-doctype-decl", true) }
                    runCatching { setFeature("http://xml.org/sax/features/external-general-entities", false) }
                    runCatching { setFeature("http://xml.org/sax/features/external-parameter-entities", false) }
                    isExpandEntityReferences = false
                }
                val doc = dbf.newDocumentBuilder().parse(InputSource(StringReader(trimmed)))
                val rssNodes = doc.getElementsByTagName("item")
                val atomNodes = if (rssNodes.length > 0) rssNodes else doc.getElementsByTagName("entry")
                for (i in 0 until minOf(atomNodes.length, 15)) {
                    val el = atomNodes.item(i) as? org.w3c.dom.Element ?: continue
                    val title = el.getElementsByTagName("title").item(0)?.textContent.orEmpty().trim()
                    val desc = (el.getElementsByTagName("description").item(0)
                        ?: el.getElementsByTagName("summary").item(0)
                        ?: el.getElementsByTagName("content").item(0))?.textContent.orEmpty()
                    val linkEl = el.getElementsByTagName("link").item(0) as? org.w3c.dom.Element
                    val link = linkEl?.getAttribute("href")?.takeIf { it.isNotBlank() } ?: linkEl?.textContent.orEmpty().trim()
                    val clean = stripHtml(desc).take(400)
                    val joined = listOf(title, clean, link).filter { it.isNotBlank() }.joinToString("\n")
                    if (joined.isNotBlank()) {
                        items += Incoming(TriggerKind.Manual, app = host, sender = title.take(80), text = joined)
                    }
                }
            }
        }

        if (items.isEmpty()) {
            val plain = stripHtml(trimmed).take(4000)
            if (plain.isNotBlank()) {
                items += Incoming(TriggerKind.Manual, app = host, sender = host, text = "$url\n$plain")
            }
        }

        val keywords = contains.filter { it.isNotBlank() }
        return if (keywords.isEmpty()) items
        else items.filter { itm ->
            val hay = RuleText.fold("${itm.sender} ${itm.text}")
            keywords.any { RuleText.hasWord(hay, it) }
        }
    }

    private val SCRIPT_STYLE_RX = Regex("(?is)<(script|style|noscript)[^>]*>.*?</\\1>")
    private val HTML_TAG_RX = Regex("<[^>]+>")

    private fun stripHtml(raw: String): String = raw
        .replace(SCRIPT_STYLE_RX, " ")
        .replace(Regex("(?i)<br\\s*/?>|</p>|</li>"), "\n")
        .replace(HTML_TAG_RX, " ")
        .replace("&amp;", "&").replace("&lt;", "<").replace("&gt;", ">").replace("&quot;", "\"").replace("&#39;", "'").replace("&nbsp;", " ")
        .replace(Regex("[ \\t]+"), " ")
        .replace(Regex("\\n{3,}"), "\n\n")
        .trim()
}
