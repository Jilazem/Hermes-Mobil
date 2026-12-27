package com.hermes.mobile.ui

/**
 * Ana duvar akışı (V3) — ChatGPT/Claude mobil tarzı açılış ekranının SAF
 * karar mantığı (Compose'suz, birim testli).
 *
 * Uygulama artık doğrudan bir sohbetin içinde açılmıyor: önce tüm konuların
 * kart kart aktığı "duvar" görünür, kullanıcı konuyu seçip içine girer ya da
 * alttaki kutudan yeni konu başlatır. Satır verisi Tur-16 `drawerRows`
 * çıktısıdır — aynı başlık/önizleme/durum kuralları (ham id sızmaz).
 */

/**
 * Oturum sınıflandırma kaynağı (v7.7.1).
 *
 * Ana akışta yalnızca kullanıcının açtığı ya da açıkça başlattığı konuların
 * görünmesini sağlar; alt ajanlar ve sistem testleri bağımsız konu oluşturmaz.
 */
enum class SessionOrigin {
    USER_CREATED,
    USER_INITIATED_BOT_TASK,
    SUBAGENT_CHILD,
    SYSTEM_INTERNAL,
    SCHEDULED_AUTOMATION,
    TERMINAL,
    UNKNOWN;

    val isUserTopic: Boolean
        get() = this == USER_CREATED || this == USER_INITIATED_BOT_TASK
}

/**
 * Bir oturum satırının kaynak ve ebeveynlik kanıtlarına göre kökenini belirler.
 * v7.8.1 P0 düzeltmesi: Kaynağı bilinmeyen kayıtlar başlıktan kullanıcı konusu
 * olarak tahmin edilmez; UNKNOWN olarak sınıflandırılır.
 */
fun classifySessionOrigin(
    row: DrawerRow,
    source: String?,
): SessionOrigin {
    if (row.isChild || !row.parentId.isNullOrBlank() ||
        com.hermes.mobile.data.SubagentTreeStore.parentOf(row.dbId) != null ||
        com.hermes.mobile.data.SubagentTreeStore.parentOf(row.liveId) != null
    ) {
        return SessionOrigin.SUBAGENT_CHILD
    }

    val s = source?.trim()?.lowercase(java.util.Locale.ROOT)
    val isLocalGatewayAppSession = row.dbId.startsWith("local-") ||
        row.liveId.startsWith("local-") ||
        row.lineageRootId?.startsWith("local-") == true

    if (isTerminalSessionRow(row, s)) return SessionOrigin.TERMINAL

    if (s in setOf("cron", "scheduled", "scheduler", "automation", "timer")) {
        return SessionOrigin.SCHEDULED_AUTOMATION
    }

    if (s in setOf("system", "doctor", "maintenance", "watchdog", "health", "test", "internal", "daemon", "api_server", "api", "mobile_bot")) {
        return SessionOrigin.SYSTEM_INTERNAL
    }

    if (isLocalGatewayAppSession ||
        s in setOf("user", "chat", "direct", "manual", "gui", "web", "webapp", "desktop", "local", "android", "mobile", "telegram")
    ) {
        return if (!row.jev.isNullOrBlank() || row.title.contains("Görevi")) {
            SessionOrigin.USER_INITIATED_BOT_TASK
        } else {
            SessionOrigin.USER_CREATED
        }
    }

    // P0: Bilinmeyen kaynaklar (s == null veya tanımsız), başlıktan tahmin YÜRÜTÜLMEZ.
    return SessionOrigin.UNKNOWN
}

/**
 * Duvarın üstündeki süzgeç çipleri.
 *
 * v7.8.1: "Tümü" çipi kullanıcının başlattığı ve takip ettiği hem çalışan
 * hem de tamamlanan tüm ana konuları gösterir; tamamlanan konular gizlenmez.
 */
enum class HomeFilter(val labelTr: String, val labelEn: String) {
    All("Tümü", "All"),
    Working("Çalışanlar", "Working"),
    Completed("Tamamlananlar", "Completed"),
    Errors("Hatalar", "Errors"),
    MyBots("Botlarım", "My Bots"),
    Pinned("Sabit", "Pinned"),
    Chats("Sohbetler", "Chats"),
    Scheduled("Zamanlanmış", "Scheduled"),
    Terminal("Terminal", "Terminal"),
}

fun isTerminalSource(source: String?): Boolean = source?.trim()?.lowercase(java.util.Locale.ROOT) in setOf("cli", "tui", "terminal")

/**
 * Gateway uygulaması/UYAP+ üzerinden açılan `local-*` oturumları sunucuda sıkıştırma sonrası
 * `source = "cli"` olarak işaretlense bile terminal oturumu değil, kullanıcı konusudur.
 */
fun isTerminalSessionRow(row: DrawerRow, source: String?): Boolean =
    isTerminalSource(source) &&
        !row.dbId.startsWith("local-") &&
        !row.liveId.startsWith("local-") &&
        row.lineageRootId?.startsWith("local-") != true

/** An open or failed conversation is not evidence of ongoing agent work. */
fun isLiveRow(row: DrawerRow): Boolean =
    row.working || row.liveSession?.canIntervene == true

/** Missing counts are not proof of emptiness; retain running work and parents with children. */
fun isEmptyConversationRow(row: DrawerRow): Boolean =
    row.messageCount == 0 && row.preview.isBlank() && !isLiveRow(row) && row.childRows.isEmpty()

/** Cron kaynaklı mı (zamanlanmış görev çıktısı). */
fun isScheduledSource(source: String?): Boolean =
    source?.trim()?.equals("cron", ignoreCase = true) == true

/**
 * Bildirim kaynaklı oturumlar (cron / sistem bakımı / bekçi görevleri).
 * Bunlar "iş" değil "bildirim"dir: Bildirimler sekmesinde ve "Zamanlanmış"
 * çipinde görünür, "Tüm İşlemler" ile "Sohbetler" listesini kirletmez.
 */
private val NOTICE_SOURCES = setOf("cron", "system", "maintenance", "watchdog", "heartbeat", "api_server", "api", "mobile_bot")

fun isNoticeSource(source: String?): Boolean {
    val s = source?.trim()?.lowercase(java.util.Locale.ROOT) ?: return false
    return s in NOTICE_SOURCES
}

/**
 * Duvar listesi: süzgeç + arama, sonra sıralama.
 *
 * Sıra: sabitlenmiş → canlı (çalışan) → en yeni. Canlı olanın üstte olması
 * bilinçli: duvarın asıl işi "şu an ne oluyor"u göstermek.
 *
 * v7.8.1 P0 düzeltmeleri:
 * 1. Alt ajanlar (!row.parentId.isNullOrBlank() veya SubagentTreeStore dahil)
 *    asla bağımsız en üst düzey konu kartı olamaz.
 * 2. Görünürlük kararı (kullanıcı konusu / pinned / followed), çalışan/tamamlandı
 *    süzgecinden ÖNCE verilir; çalışan sistem testleri (isLiveRow) bu kapıyı aşamaz.
 * 3. HomeFilter.All tamamlanmış kullanıcı sohbetlerini gizlemez.
 * 4. Kaynağı belirsiz kayıtlar ana ekrana sızmaz; showSystemAndSubagents ile erişilebilir.
 */
fun homeFeed(
    rows: List<DrawerRow>,
    filter: HomeFilter,
    query: String,
    sourceOf: (DrawerRow) -> String?,
    showSystemAndSubagents: Boolean = false,
): List<DrawerRow> {
    val q = query.trim().lowercase()
    return rows
        .asSequence()
        .filter { !it.archived }
        .filterNot(::isEmptyConversationRow)
        .filter { row ->
            // 1. Alt ajanlar hiçbir zaman en üst düzey bağımsız konu kartı olamaz (ebeveynin altında yaşarlar)
            val isSubagent = row.isChild ||
                !row.parentId.isNullOrBlank() ||
                com.hermes.mobile.data.SubagentTreeStore.parentOf(row.dbId) != null ||
                com.hermes.mobile.data.SubagentTreeStore.parentOf(row.liveId) != null
            if (isSubagent) return@filter false

            val origin = classifySessionOrigin(row, sourceOf(row))
            // Terminal histories remain accessible through their own explicit filter.
            if (origin == SessionOrigin.TERMINAL) return@filter filter == HomeFilter.Terminal
            if (filter == HomeFilter.Terminal) return@filter false

            // 2. Görünürlük Kapısı (Çalışıyor/Tamamlandı filtrelerinden ÖNCE verilir):
            // Ana akışta varsayılan olarak (!showSystemAndSubagents):
            // YALNIZCA kullanıcının açtığı konular (origin.isUserTopic),
            // kullanıcının sabitlediği (row.pinned) veya açıkça takip ettiği (row.followed) görevler gösterilir.
            // (Zamanlanmış filtresinde SCHEDULED_AUTOMATION da geçer).
            // DİKKAT: isLiveRow(row) bu kapıyı AŞAMAZ; çalışan sistem testleri ana akışa sızamaz!
            if (!showSystemAndSubagents) {
                val isAllowed = row.pinned ||
                    row.followed ||
                    origin.isUserTopic ||
                    (filter == HomeFilter.Scheduled && origin == SessionOrigin.SCHEDULED_AUTOMATION)

                if (!isAllowed) {
                    return@filter false
                }
            }

            // 3. Durum / Kategori Süzgeci:
            when (filter) {
                // v7.8.1: Tamamlanmış kullanıcı konuları "Tümü"nde kaybolmaz!
                HomeFilter.All -> true
                HomeFilter.Working -> isLiveRow(row)
                HomeFilter.Completed -> !isLiveRow(row) && !row.archived
                HomeFilter.Errors -> row.dot == "red"
                HomeFilter.MyBots -> origin == SessionOrigin.USER_INITIATED_BOT_TASK || (origin.isUserTopic && !isNoticeSource(sourceOf(row)))
                HomeFilter.Pinned -> row.pinned
                HomeFilter.Chats -> origin == SessionOrigin.USER_CREATED
                HomeFilter.Scheduled -> isScheduledSource(sourceOf(row)) || origin == SessionOrigin.SCHEDULED_AUTOMATION
                HomeFilter.Terminal -> false // handled above, before the user-topic visibility gate
            }
        }
        .filter { q.isEmpty() || it.title.lowercase().contains(q) || it.preview.lowercase().contains(q) }
        .sortedWith(
            compareByDescending<DrawerRow> { it.pinned }
                .thenByDescending { it.epochSeconds }
                .thenBy { it.key },
        )
        .toList()
}

/** Çip sayaçları — "Canlı (2)" gibi; 0 ise sayı yazılmaz. */
fun homeFilterCount(
    rows: List<DrawerRow>,
    filter: HomeFilter,
    sourceOf: (DrawerRow) -> String?,
    showSystemAndSubagents: Boolean = false,
): Int = homeFeed(rows, filter, "", sourceOf, showSystemAndSubagents).size

/**
 * Tek geçişte tüm [HomeFilter] sayaçlarını sıralama yapmadan hesaplar.
 * UI'daki çip şeridinin her recomposition'da 9 kez tam sıralama yapmasını önler.
 */
fun homeFilterCounts(
    rows: List<DrawerRow>,
    sourceOf: (DrawerRow) -> String?,
    showSystemAndSubagents: Boolean = false,
): Map<HomeFilter, Int> {
    val counts = java.util.EnumMap<HomeFilter, Int>(HomeFilter::class.java)
    for (f in HomeFilter.entries) counts[f] = 0
    fun inc(f: HomeFilter) { counts[f] = (counts[f] ?: 0) + 1 }

    for (row in rows) {
        if (row.archived || isEmptyConversationRow(row)) continue
        val isSubagent = row.isChild ||
            !row.parentId.isNullOrBlank() ||
            com.hermes.mobile.data.SubagentTreeStore.parentOf(row.dbId) != null ||
            com.hermes.mobile.data.SubagentTreeStore.parentOf(row.liveId) != null
        if (isSubagent) continue

        val src = sourceOf(row)
        val origin = classifySessionOrigin(row, src)
        if (origin == SessionOrigin.TERMINAL) {
            inc(HomeFilter.Terminal)
            continue
        }

        val scheduledOnly = !showSystemAndSubagents &&
            !row.pinned && !row.followed && !origin.isUserTopic
        if (scheduledOnly) {
            if (origin == SessionOrigin.SCHEDULED_AUTOMATION) inc(HomeFilter.Scheduled)
            continue
        }

        inc(HomeFilter.All)
        if (isLiveRow(row)) inc(HomeFilter.Working) else inc(HomeFilter.Completed)
        if (row.dot == "red") inc(HomeFilter.Errors)
        if (origin == SessionOrigin.USER_INITIATED_BOT_TASK || (origin.isUserTopic && !isNoticeSource(src))) inc(HomeFilter.MyBots)
        if (row.pinned) inc(HomeFilter.Pinned)
        if (origin == SessionOrigin.USER_CREATED) inc(HomeFilter.Chats)
        if (isScheduledSource(src) || origin == SessionOrigin.SCHEDULED_AUTOMATION) inc(HomeFilter.Scheduled)
    }
    return counts
}

/** Saate göre selamlama (yerel saat, 0-23). */
fun homeGreeting(hour: Int, en: Boolean): String = when (hour) {
    in 5..11 -> if (en) "Good morning" else "Günaydın"
    in 12..17 -> if (en) "Good afternoon" else "İyi günler"
    in 18..22 -> if (en) "Good evening" else "İyi akşamlar"
    else -> if (en) "Up late?" else "İyi geceler"
}

/**
 * Czip önerisi eşiği: bu kadar iletiyi aşan oturum "uzun" sayılır.
 * Uzun oturumu sürdürmek tüm geçmişi bağlama geri yükler (token faturası);
 * czip paketleyip yeni oturumda harita üzerinden devam ettirir.
 */
const val CZIP_LONG_SESSION_MESSAGES = 200

fun isLongSession(messageCount: Int): Boolean = messageCount >= CZIP_LONG_SESSION_MESSAGES

/**
 * `/czip <id>` çıktısından paket yolunu çıkarır (czip plugin'i
 * "   paket: /home/…/x.hkp" satırı yazar). Bulunamazsa null — çağıran hata
 * olarak gösterir, tahmin yürütmez.
 */
fun czipPackPath(output: String): String? =
    Regex("""paket:\s*(\S+\.hkp)""").find(output)?.groupValues?.get(1)

/**
 * Yeni oturumun ilk mesajı: ajana paketi AÇMADAN haritadan okumasını söyler
 * (czip skill'inin kuralı — tüm paket asla bağlama yüklenmez).
 */
fun czipHandoffPrompt(path: String, title: String): String =
    "[CZIP BAĞLANTISI] \"$title\" oturumu czip ile paketlendi: $path\n" +
        "Paketi AÇMA. Önce `czip oku $path` ile haritayı ve son iletileri oku; " +
        "gerekirse yalnız ilgili aralığı `czip aralik $path <bas-bit>` ile çek. " +
        "Sonra kısa bir özetle kaldığımız yerden devam et."

/**
 * "Canlı" akışın yalnız sohbet görünümü: ajanın yazdığı mesajlar kalır; düşünme, araç/terminal,
 * alt ajan, görev başladı/bitti, onay kartları ve gateway'in iç bildirimleri/bağlam notları çıkar.
 * Saf — JVM testi (LiveChatStreamTest).
 */
fun chatOnlyLiveEvents(events: List<com.hermes.mobile.data.LiveBotEvent>): List<com.hermes.mobile.data.LiveBotEvent> =
    events.filter { ev ->
        ev.type == com.hermes.mobile.data.BotEventType.BOT_MESSAGE &&
            ev.content.isNotBlank() &&
            !isInternalGatewayText(ev.content)
    }

/** Message preview for the live chat card: up to [limit] characters, cut at a line or word break. */
internal fun liveChatPreview(text: String, limit: Int = 600): Pair<String, Boolean> {
    val t = text.trim()
    if (t.length <= limit) return t to false
    val head = t.substring(0, limit)
    val at = maxOf(head.lastIndexOf('\n'), head.lastIndexOf(' ')).takeIf { it > limit / 2 } ?: limit
    return head.substring(0, at).trimEnd() + "…" to true
}

/** Gateway-generated notices that look like messages but are not part of a conversation. */
internal fun isInternalGatewayText(text: String): Boolean =
    conversationNoteKind(text) != null ||
        text.contains("[INTERNAL NOTIFICATION", ignoreCase = true) ||
        text.trimStart().startsWith("[SYSTEM", ignoreCase = true)

/**
 * Canlı bot akışı filtreleme mantığı (v7.7.0).
 */
fun filterLiveEvents(
    events: List<com.hermes.mobile.data.LiveBotEvent>,
    filter: HomeFilter,
    query: String,
    selectedBot: String? = null,
): List<com.hermes.mobile.data.LiveBotEvent> {
    val q = query.trim().lowercase()
    return events.filter { ev ->
        val matchesFilter = when (filter) {
            HomeFilter.All -> true
            HomeFilter.Working -> ev.status == "working"
            HomeFilter.Completed -> ev.status == "completed"
            HomeFilter.Errors -> ev.status == "failed"
            HomeFilter.MyBots -> ev.botName != "Hermes"
            HomeFilter.Pinned -> true
            HomeFilter.Chats -> true
            HomeFilter.Scheduled -> ev.type == com.hermes.mobile.data.BotEventType.TASK_STARTED || ev.type == com.hermes.mobile.data.BotEventType.TASK_COMPLETED
            HomeFilter.Terminal -> false
        }
        val matchesBot = selectedBot == null || ev.botName.equals(selectedBot, ignoreCase = true)
        val matchesQuery = q.isEmpty() || ev.title.lowercase().contains(q) || ev.content.lowercase().contains(q) || ev.botName.lowercase().contains(q)
        matchesFilter && matchesBot && matchesQuery
    }
}
