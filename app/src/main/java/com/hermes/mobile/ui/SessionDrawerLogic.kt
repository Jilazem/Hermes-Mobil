package com.hermes.mobile.ui

import com.hermes.mobile.data.HermesSession
import com.hermes.mobile.data.LiveSession
import com.hermes.mobile.data.SessionFlags
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import kotlin.math.floor

/**
 * Tur-16 — oturum çekmecesi karar mantığı (saf, Compose'suz, birim testli).
 *
 * Ekran kararları:
 *  - Liste = Tümü (oturumlar + hiç REST kaydı olmayan canlı oturumlar),
 *    Çalışanlar yalnız arama varken veya kullanıcı "Canlı" filtresini seçince.
 *  - Sıra: Sabitlenmiş → Bugün → Dün → Son 7 gün → Daha eski.
 *  - Arama başlık + son mesaj metninde anlılık (anlık) süzer; canlı
 *    oturumların REST kaydı varsa preview/sohbet eşlemesiyle aranır.
 *
 * Ham id yasağı (FR-001 tur-15 kalıbı): satırda gösterilecek her metin
 * [displayLabel] dan geçer — ham oturum id kalıbı çözülürse "? " düşer,
 * `20260913_184051_52f76a` / `cron_<hash>_...` ASLA başlık olmaz.
 */

/** Sohbette gösterilecek başlık — ham id sızıntısını "?" ile keser. */
fun displayLabel(title: String): String {
    val t = title.trim()
    if (t.isEmpty()) return "?"
    if (RAW_ID_LABEL.matches(t)) return "?"
    return t
}

/**
 * Ham süreç içi/cron/DB oturum kimliği kalıbı:
 * 20260913_184051_52f76a · 20260913_184051 · cron_&lt;hex&gt; ·
 * cron_&lt;hex&gt;_20260911_221601 · 8-32 karakterlik salt hex süreç içi id.
 */
private val RAW_ID_LABEL = Regex(
    """^(?:\d{8}_\d{6}(?:_[0-9a-f]+)?|cron_[0-9a-f]{4,}(?:_\d{8}_\d{6})?|[0-9a-f]{8,32})$""",
    RegexOption.IGNORE_CASE,
)

/** Çekmece çekirdek satırı — REST kaydı, canlı durum, çözümlenmiş başlık. */
data class DrawerRow(
    val key: String,
    val liveId: String,
    val dbId: String,
    val title: String,
    /** meaningfulPreview ile ayıklanmış tek satır (boş olabilir). */
    val preview: String,
    /** epoch saniye (sıralama/saat) — 0 bilinmiyor. */
    val epochSeconds: Double,
    /** boş · green · yellow · grey (çalışan/bekleyen/bitti). */
    val dot: String,
    val working: Boolean,
    val pinned: Boolean,
    val archived: Boolean,
    /** Satır şu an sohbette açık oturum mu. */
    val current: Boolean,
    /** Canlı liste kaydı (canlı sekmesi süzmesi için). */
    val liveSession: LiveSession?,
    /**
     * Tur-21 JEV ham alanı (REST `HermesSession.jev`) — boş = rozet yok.
     * Renk çözümü [com.hermes.mobile.data.JevBadgeLogic.parse] ile çizim tarafında.
     */
    val jev: String = "",
    val followed: Boolean = false,
    val parentId: String? = null,
    val isChild: Boolean = false,
    val childRows: List<DrawerRow> = emptyList(),
    val messageCount: Int? = null,
    val lineageRootId: String? = null,
    /** Oturumda çalışan ham model kimliği (`DeepSeek-V4.1-Flash-1214`, `qwen4-35b-a3b`, `gemini-4-neon` vb.). */
    val model: String = "",
)

/** Çekmece satırı türleri (LazyColumn key'leri çakışmasın diye ayrı önek). */
sealed interface DrawerItem {
    val key: String

    data class Header(override val key: String, val labelTr: String, val labelEn: String) : DrawerItem
    data class RowItem(override val key: String, val row: DrawerRow) : DrawerItem
}

/** Zaman grupları — sıra bu liste tertibinde. */
enum class DrawerGroup(val labelTr: String, val labelEn: String) {
    Pinned("Sabitlenmiş", "Pinned"),
    Today("Bugün", "Today"),
    Yesterday("Dün", "Yesterday"),
    Last7("Son 7 gün", "Previous 7 days"),
    Earlier("Daha eski", "Earlier"),
}

/**
 * Zaman grubu (bugün/dün/eşikleri) — testte `today` sabitlenerek deterministik
 * kılınır. Üretimde `today = LocalDate.now()`.
 */
fun drawerTimeGroup(
    epochSeconds: Double,
    today: LocalDate = LocalDate.now(),
): DrawerGroup {
    if (epochSeconds <= 0) return DrawerGroup.Earlier
    val day = Instant.ofEpochSecond(floor(epochSeconds).toLong())
        .atZone(ZoneId.systemDefault()).toLocalDate()
    return when {
        day == today -> DrawerGroup.Today
        day == today.minusDays(1) -> DrawerGroup.Yesterday
        // Dünden 6 gün öncesine kadar = son 7 gün (bugün dâhil 7 günlük pencere).
        day.isAfter(today.minusDays(7)) -> DrawerGroup.Last7
        else -> DrawerGroup.Earlier
    }
}

/**
 * Kalıcı durum noktası kararı (renk adı; UI palet eşlemesi SessionDrawer'da):
 *  - boş: bayraksız, kaydı hiç olmamış gibi (boş id) — çizilmez
 *  - green: çalışıyor / bekliyor / REST'te açık
 *  - yellow: bekliyor ama REST açık değil (istemek yerine ayrım)
 *  - grey: sonlanmış
 */
fun drawerStatusDot(
    working: Boolean,
    waitingOrStarting: Boolean,
    sessionActive: Boolean,
    sessionRecord: Boolean,
): String = when {
    working -> "green"
    waitingOrStarting && !sessionActive -> "yellow"
    waitingOrStarting || sessionActive -> "green"
    !sessionRecord -> ""
    else -> "grey"
}

/**
 * Çekmece satırlarını üretir.
 *
 * @param sessions REST kayıtları (AppViewModel.sessions — polling ezer, bayrak
 *   mapper'ı burada uygulanır: hidden her zaman düşer, archived tercih).
 * @param live gateway açık listesi; REST eşi olmayan kayıtlar da satır olur.
 * @param liveByDbId REST id → canlı kayıt eşlemesi.
 * @param currentSessionId sohbetteki oturum (süreç içi id ya da dbId).
 *
 * Sıra: Sabitlenmiş → Bugün → Dün → Son 7 gün → Daha eski; grup içinde en
 * yeni önce, sabitlenmiş grup içinde sabitlenme sırası korunur (giriş sırası).
 * Arşiv tercihi: `showArchived=false` iken arşivli satırlar çizilmez (tur-14
 * SessionsScreen davranışıyla tutarlı — FR-009 regresyon yok).
 */
fun drawerRows(
    sessions: List<HermesSession>,
    live: List<LiveSession>,
    liveByDbId: Map<String, LiveSession>,
    flags: SessionFlags,
    cronNames: Map<String, String>,
    showArchived: Boolean = false,
    currentSessionId: String? = null,
): List<DrawerRow> {
    val used = HashSet<String>()
    val out = ArrayList<DrawerRow>()

    sessions
        .filter { it.id !in flags.hidden }
        .filter { showArchived || it.id !in flags.archived }
        .forEach { s ->
            val l = liveByDbId[s.id]
            l?.id?.let { used.add(it) }
            used.add(s.id)
            val rawTitle = readableTitle(s, flags, cronNames)
            val title = displayLabel(
                if (SmartSessionTitle.isGeneric(rawTitle)) {
                    SmartSessionTitle.deriveTitle(
                        rawTitle = rawTitle,
                        preview = s.preview,
                        isSubagent = s.effectiveParentId != null || com.hermes.mobile.data.SubagentTreeStore.parentOf(s.id) != null,
                        epochSeconds = s.startedAt ?: 0.0,
                        sessionId = s.id,
                    )
                } else rawTitle
            )
            val pv = meaningfulPreview(s.preview, 80)
            out.add(
                DrawerRow(
                    key = s.id,
                    liveId = l?.id.orEmpty(),
                    dbId = s.id,
                    title = title,
                    // Başlık zaten önizlemeden türediyse satırda yinelenmesin
                    // (tur-4 SessionRow kuralı).
                    preview = if (pv.isNotBlank() && pv != title) pv else "",
                    epochSeconds = maxOf(
                        s.activityTime,
                        l?.let { maxOf(it.lastActive, it.startedAt) } ?: 0.0,
                    ),
                    dot = drawerStatusDot(
                        working = l?.isWorking == true,
                        waitingOrStarting = l?.isWaiting == true || l?.isStarting == true,
                        sessionActive = s.isActive || l != null,
                        sessionRecord = true,
                    ),
                    working = l?.isWorking == true,
                    pinned = s.id in flags.pinned,
                    archived = s.id in flags.archived,
                    current = currentSessionId != null &&
                        (currentSessionId == s.id || currentSessionId == l?.id),
                    liveSession = l,
                    // Tur-21: gateway alanı göndermiyorsa null/boş kalır →
                    // rozet çizilmez (uydurma yok).
                    jev = s.jev.orEmpty(),
                    followed = s.id in flags.followed || l?.id in flags.followed,
                    messageCount = s.messageCount.takeIf { s.messageCountKnown },
                    lineageRootId = s.lineageRootId?.takeIf { it.isNotBlank() },
                    model = s.model?.trim()?.takeIf { it.isNotBlank() }
                        ?: l?.model?.trim()?.takeIf { it.isNotBlank() }
                        ?: "",
                ),
            )
        }

    // REST eşi olmayan canlı kayıtlar (gateway belleğinde, DB'siz oturumlar).
    live.forEach { l ->
        if (l.id in used || l.dbId in used) return@forEach
        if (l.id in flags.hidden || l.dbId in flags.hidden) return@forEach
        if (!showArchived && (l.id in flags.archived || l.dbId in flags.archived)) return@forEach
        if (l.id.isNotBlank()) used.add(l.id)
        used.add(l.dbId)
        val rawTitle = liveSessionTitle(l, null, flags, cronNames)
        val title = displayLabel(
            if (SmartSessionTitle.isGeneric(rawTitle)) {
                SmartSessionTitle.deriveTitle(
                    rawTitle = rawTitle,
                    preview = l.preview,
                    isSubagent = com.hermes.mobile.data.SubagentTreeStore.parentOf(l.dbId.ifBlank { l.id }) != null,
                    botName = null,
                    epochSeconds = maxOf(l.lastActive, l.startedAt),
                    sessionId = l.dbId.ifBlank { l.id },
                )
            } else rawTitle
        )
        val pv = meaningfulPreview(l.preview, 80)
        out.add(
            DrawerRow(
                key = "live-${l.dbId.ifBlank { l.id }}",
                liveId = l.id,
                dbId = l.dbId,
                title = title,
                preview = if (pv.isNotBlank() && pv != title) pv else "",
                epochSeconds = maxOf(l.lastActive, l.startedAt),
                dot = drawerStatusDot(
                    working = l.isWorking,
                    waitingOrStarting = l.isWaiting || l.isStarting,
                    sessionActive = true,
                    sessionRecord = true,
                ),
                working = l.isWorking,
                pinned = l.dbId in flags.pinned,
                archived = l.id in flags.archived || l.dbId in flags.archived,
                current = currentSessionId != null &&
                    (currentSessionId == l.dbId || currentSessionId == l.id),
                liveSession = l,
                followed = l.dbId in flags.followed || l.id in flags.followed,
                model = l.model.trim(),
            ),
        )
    }

    // Mükerrer oturumları tekilleştir (REST + Canlı çakışması veya aynı dbId/liveId)
    val seenCanonical = mutableSetOf<String>()
    val dedupedOut = mutableListOf<DrawerRow>()
    for (row in out) {
        val canonical = row.dbId.ifBlank { row.liveId }.trim()
        if (canonical.isNotBlank()) {
            if (!seenCanonical.add(canonical)) continue
        }
        dedupedOut.add(row)
    }

    // Sıra: grup tertibi, grup içinde en yeni önce (sabitlenmiş: giriş sırası).
    val sorted = dedupedOut.sortedWith(
        compareByDescending<DrawerRow> { it.epochSeconds }.thenBy { it.key },
    )
    if (sorted.isEmpty()) return emptyList()

    // Çatal ağaç gruplaması (9120 web konsolu uyumlu):
    // Alt ajan / çocuk oturumlar ana oturumun altında ağaç dalı olarak toplanır.
    val bindings = com.hermes.mobile.data.SubagentTreeStore.allBindings()
    val sessionParentMap = sessions.mapNotNull { s ->
        s.effectiveParentId?.let { s.id to it }
    }.toMap()

    val parentToChildren = mutableMapOf<String, MutableList<DrawerRow>>()
    val childKeys = mutableSetOf<String>()

    sorted.forEach { row ->
        val userBranchRec = com.hermes.mobile.data.SessionBranchStore.recordFor(row.dbId)
            ?: com.hermes.mobile.data.SessionBranchStore.recordFor(row.liveId)
        val parent = row.parentId
            ?: userBranchRec?.parentSessionId
            ?: bindings[row.dbId]
            ?: bindings[row.liveId]
            ?: sessionParentMap[row.dbId]

        if (!parent.isNullOrBlank() && parent != row.dbId && parent != row.liveId) {
            val parentRow = sorted.firstOrNull { it.dbId == parent || it.liveId == parent || it.key == parent }
            if (parentRow != null) {
                childKeys.add(row.key)
                val preferredBranchTitle = userBranchRec?.branchTitle?.takeIf { it.isNotBlank() }
                val cleanChildTitle = when {
                    preferredBranchTitle != null && SmartSessionTitle.isGeneric(row.title) -> preferredBranchTitle
                    SmartSessionTitle.isGeneric(row.title) -> SmartSessionTitle.deriveTitle(
                        rawTitle = row.title,
                        preview = row.preview,
                        isSubagent = userBranchRec == null,
                        subagentTarget = parentRow.title,
                        epochSeconds = row.epochSeconds,
                        sessionId = row.dbId.ifBlank { row.liveId },
                    )
                    else -> row.title
                }
                val childRow = row.copy(
                    title = cleanChildTitle,
                    parentId = parent,
                    isChild = true,
                )
                parentToChildren.getOrPut(parentRow.key) { mutableListOf() }.add(childRow)
            } else if (row.title.lowercase() in setOf("sohbet", "chat", "?", "", "yeni sohbet")) {
                // Ebeveyni listede olmayan çocuk oturum: "sohbet" yerine belirgin alt görev adı
                parentToChildren.getOrPut(row.key) { mutableListOf() } // no-op marker
            }
        }
    }

    if (childKeys.isEmpty()) {
        return sorted.map { row ->
            if ((bindings.containsKey(row.dbId) || bindings.containsKey(row.liveId) || sessionParentMap.containsKey(row.dbId))
                && row.title.lowercase() in setOf("sohbet", "chat", "?", "", "yeni sohbet")) {
                row.copy(title = SmartSessionTitle.deriveTitle(row.title, row.preview, isSubagent = true, epochSeconds = row.epochSeconds, sessionId = row.dbId.ifBlank { row.liveId }), isChild = true)
            } else {
                row
            }
        }
    }

    return sorted.mapNotNull { row ->
        if (row.key in childKeys) {
            null // Ana oturumun altında dal olarak yer alır
        } else {
            val children = parentToChildren[row.key]
            if (!children.isNullOrEmpty()) {
                row.copy(childRows = children)
            } else if ((bindings.containsKey(row.dbId) || bindings.containsKey(row.liveId) || sessionParentMap.containsKey(row.dbId))
                && row.title.lowercase() in setOf("sohbet", "chat", "?", "", "yeni sohbet")) {
                row.copy(title = SmartSessionTitle.deriveTitle(row.title, row.preview, isSubagent = true, epochSeconds = row.epochSeconds, sessionId = row.dbId.ifBlank { row.liveId }), isChild = true)
            } else {
                row
            }
        }
    }
}

/**
 * Liste + arama + sekme süzmesi + grup başlıkları.
 *
 *  - `query` boş değilken: düz liste (başlıksız), başlık + önizleme + model +
 *    kaynakta anlılık arama.
 *  - `liveOnly` (Canlı sekmesi): yalnız çalışan/bekleyen/REST-açık satırlar.
 *  - Tümü sekmesi ve `rows.size < GROUPING_MIN`: başlıksız düz liste
 *    (tur-14 GROUPING_MIN eşiği korunur).
 *  - Aksi: Sabitlenmiş / Bugün / Dün / Son 7 gün / Daha eski başlıkları
 *    (yalnız dolu gruplar çizilir).
 */
fun drawerListItems(
    rows: List<DrawerRow>,
    query: String,
    liveOnly: Boolean,
    grouping: Boolean,
    today: LocalDate = LocalDate.now(),
): List<DrawerItem> {
    val q = query.trim()
    var list = rows.sortedWith(compareByDescending<DrawerRow> { it.epochSeconds }.thenBy { it.key })
    if (liveOnly) {
        list = list.filter { it.working || it.dot.isNotEmpty() && it.dot != "grey" }
    }
    if (q.isNotBlank()) {
        val ql = q.lowercase()
        list = list.filter {
            it.title.lowercase().contains(ql) ||
                it.preview.lowercase().contains(ql)
        }
    }
    if (!grouping || q.isNotBlank() || list.size < GROUPING_MIN) {
        return list.map { DrawerItem.RowItem("r-${it.key}", it) }
    }
    val out = ArrayList<DrawerItem>()
    val rest = list
    for (g in listOf(DrawerGroup.Today, DrawerGroup.Yesterday, DrawerGroup.Last7, DrawerGroup.Earlier)) {
        val items = rest.filter { drawerTimeGroup(it.epochSeconds, today) == g }
        if (items.isNotEmpty()) {
            out += DrawerItem.Header("hdr-${g.name}", g.labelTr, g.labelEn)
            items.forEach { out += DrawerItem.RowItem("r-${it.key}", it) }
        }
    }
    return out
}

/**
 * Son oturumu hatırlama — geri yükleme kararı (saf):
 *  - kayıt boş → null (yeni sohbet kalsın)
 *  - kayıt sohbette zaten açıksa → null (gereksiz yeniden bağlanma yok)
 *  - kayıt listede VARSA ya da canlıysa → bağlan
 *  - kayıt listede YOKSA (silinen/arşivlenmiş/eşleşmeyen) → null
 */
fun lastSessionToRestore(
    lastId: String,
    rows: List<DrawerRow>,
    currentSessionId: String?,
): DrawerRow? {
    if (lastId.isBlank()) return null
    if (currentSessionId == lastId) return null
    val row = rows.firstOrNull { it.dbId == lastId || it.liveId == lastId || it.key == lastId }
        ?: return null
    if (currentSessionId != null && row.current) return null
    return row
}

/**
 * B4 — süre dolan/kaybolan oturumda sessiz fallback YOK (CEO kararı,
 * 16.10.2026): en güncel oturuma geçilir ve bu TEK SATIR bildirimle
 * duyurulur. phone-harness kuralıyla ("does not hand you another phone
 * silently") aynı doğrultuda; kullanıcı hangi oturuma düştüğünü görür.
 */
data class RestoreFallback(val row: DrawerRow, val notice: String)

/**
 * Kayıtlı son oturum geri yüklenemiyorsa (sunucu süresini doldurmuş ya da
 * silmiş) fallback kararı. `null` = fallback yok.
 *
 * Kurallar:
 *  - kayıtlı kimlik listede VARSA normal geri yükleme yolu ilgilenir;
 *  - sohbette bir oturum AÇIKSA asla devralınmaz;
 *  - hedef: zamanı en yeni satır — hangi oturuma düşüldüğü bildirimden ve
 *    üst şeritteki başlıktan görülür (ham kimlik gösterilmez).
 */
fun restoreFallback(
    savedId: String,
    rows: List<DrawerRow>,
    currentSessionId: String?,
): RestoreFallback? {
    if (savedId.isBlank() || currentSessionId != null) return null
    val listed = rows.any { it.dbId == savedId || it.liveId == savedId || it.key == savedId }
    if (listed) return null
    val target = rows.filter { !it.archived }.maxByOrNull { it.epochSeconds } ?: return null
    return RestoreFallback(target, sessionExpiredNotice(tr("Önceki oturum", "Previous session")))
}

/** B4 bildirimi — "«X» süresi doldu, son oturum açıldı" (CEO şablonu). */
fun sessionExpiredNotice(expiredTitle: String): String =
    tr(
        "«$expiredTitle» süresi doldu, son oturum açıldı",
        "«$expiredTitle» expired — opened the last session",
    )

/**
 * K21 — oturum satırı sağa-çek İKİ AŞAMALI SİL: saf durum makinesi
 * (Compose'suz, birim testli).
 *
 * Konumlar satır genişliğinin kesri: 0 = yerinde, +1 = tam sağa, -1 = tam
 * sola. Silme kararı bırakma eşiğine (konum) bağlıdır — brief:
 * "bırakma eşiği geçilirse".
 *
 * Fazlar:
 *  - [Phase.Idle]: sağa ilk çekim ARM eşikini geçerse satır [Target.Stuck]
 *    (yarıda takılır) ve Armed olur — bırakınca geri toplanmaz. Sola tam
 *    çekim arşivler.
 *  - [Phase.Armed]: ikinci sağa çekim DELETE eşikini geçerse silme uygulanır
 *    ve faz Idle'a döner; sola geri çekim / ARM altına düşüş takılmayı
 *    SIFIRLAR (brief: "satır sola geri çekilirse ... normal duruma döner").
 *
 * Armed fazda sola çekim ASLA arşivlemesin: brief sıfırlama yolunu tek
 * tanımlar; arşiv yalnız Idle'daki sola çekimdir.
 */
object SwipeDeleteLogic {
    enum class Phase { Idle, Armed }

    /** Bırakışta satırın toplanacağı konum. */
    enum class Target { Settled, Stuck }

    /** 1. çekimde (Idle) satırı takılı konuma bırakan en düşük kesir. */
    const val ARM_THRESHOLD = 0.25f

    /** Armed fazda ikinci çekimin sileceği en düşük kesir. */
    const val DELETE_THRESHOLD = 0.75f

    /** Idle fazda sola çekimin arşivleyeceği en düşük kesir (negatif). */
    const val ARCHIVE_THRESHOLD = -0.5f

    /** Takılı satırın kalıcı konumu — satır genişliğinin yarısı. */
    const val STUCK_FRACTION = 0.5f

    data class Decision(
        val phase: Phase,
        val target: Target,
        /** Satır bu bırakışta takılı konuma geçiyor (1. çekim). */
        val arm: Boolean = false,
        /** Yerel gizleme (sil) uygulanacak. */
        val delete: Boolean = false,
        /** Arşivleme uygulanacak (sola tam çekim). */
        val archive: Boolean = false,
        /** Takılı faz sıfırlandı (başka eşik geçilmedi). */
        val reset: Boolean = false,
    )

    /**
     * Bırakış kararı. `positionFraction` = satırın o anki yatay konumu
     * (satır genişliğinin kesri).
     */
    fun onRelease(phase: Phase, positionFraction: Float): Decision = when {
        phase == Phase.Idle && positionFraction <= ARCHIVE_THRESHOLD ->
            Decision(Phase.Idle, Target.Settled, archive = true)
        positionFraction < ARM_THRESHOLD ->
            Decision(Phase.Idle, Target.Settled, reset = phase == Phase.Armed)
        phase == Phase.Idle ->
            // 1. çekim: uzaklık fark etmez — satır YARIDA TAKILIR (brief).
            Decision(Phase.Armed, Target.Stuck, arm = true)
        positionFraction > DELETE_THRESHOLD ->
            Decision(Phase.Idle, Target.Settled, delete = true)
        else ->
            // Armed + ARM..DELETE arası: takılı kaldığı yerde kalır.
            Decision(Phase.Armed, Target.Stuck)
    }
}

/**
 * J2 (patron): çekmece "Tümü" listesi.
 *
 * Bitmiş bildirim kaynaklı oturumlar (cron / sistem bakımı / bekçi) burada
 * gösterilmez — onların yeri Bildirimler sekmesi ve duvardaki "Zamanlanmış"
 * çipidir. Devam eden (RUNNING) cron işi ise "iş"tir, listede kalır.
 * Arşiv sekmesi (tab == 2) kullanıcının bilinçli görünümüdür, filtrelenmez.
 */
fun visibleDrawerRows(
    rows: List<DrawerRow>,
    tab: Int,
    sourceOf: (DrawerRow) -> String?,
): List<DrawerRow> {
    if (tab == 2) return rows
    if (tab == 4) return rows.filter { !isEmptyConversationRow(it) && isTerminalSessionRow(it, sourceOf(it)) }
    return rows.filter { !isEmptyConversationRow(it) && !isTerminalSessionRow(it, sourceOf(it)) && (isLiveRow(it) || !isNoticeSource(sourceOf(it))) }
}
