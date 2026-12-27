package com.hermes.mobile

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.filled.WbSunny
import androidx.compose.material.icons.filled.SmartToy
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.DynamicFeed
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.automirrored.filled.Message
import androidx.compose.ui.unit.dp
import android.graphics.Bitmap
import android.graphics.Canvas
import android.os.Looper
import android.util.Base64
import android.view.View
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.ViewRootForTest
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.text.TextLayoutResult
import com.hermes.mobile.data.ConnectionState
import com.hermes.mobile.data.db.ProjectEntity
import com.hermes.mobile.ui.DrawerRow
import com.hermes.mobile.ui.HomeFeedScreen
import com.hermes.mobile.ui.HomeViewMode
import com.hermes.mobile.ui.MeScreen
import com.hermes.mobile.ui.MeSubHeader
import com.hermes.mobile.ui.TodayScreen
import com.hermes.mobile.ui.theme.HermesTheme
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

/**
 * Sanal telefon ekranı (360x780 dp) üzerinde yeni sekmeleri çizer, düzeni ölçer:
 * taşan ya da kesilen yazı, ekrandan taşan öğe, küçük dokunma alanı, üst üste binen
 * düğmeler. Sonuçlar build/ekran/rapor.txt dosyasına yazılır; ekran resimleri de
 * oraya düşer. Test yalnız çizimin çökmediğini doğrular, bulgular rapordadır.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w360dp-h780dp-hdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class EkranProbuTest {
    private val density = 1.5f
    private val w = (360 * density).toInt()
    private val h = (780 * density).toInt()
    private val outDir = File("build/ekran").apply { mkdirs() }
    private val allB64 = StringBuilder()

    private fun row(
        key: String,
        title: String,
        preview: String = "",
        working: Boolean = false,
        pinned: Boolean = false,
        dot: String = "",
        ageMin: Int = 5,
    ) = DrawerRow(
        key = key, liveId = "", dbId = key, title = title, preview = preview,
        epochSeconds = System.currentTimeMillis() / 1000.0 - ageMin * 60, dot = dot,
        working = working, pinned = pinned, archived = false, current = false, liveSession = null,
    )

    private val rows = listOf(
        row("s1", "Korkuteli 2026/38 ek rapor ve kal değeri hesabının yeniden kontrolü", "Kal masrafı çift düşülmüş, düzelttim; tablo hazır", pinned = true),
        row("s2", "Hermes Akış gece toplaması", "Spark'taki Qwen4 ile 15 gönderi değerlendirildi", working = true, dot = "green"),
        row("s3", "UYAP evrak indir", "Onay bekliyor: dosyaları Drive'a kopyalayayım mı?", dot = "yellow", ageMin = 40),
        row("s4", "Kısa", "", ageMin = 60 * 26),
        row("s5", "Banka ekstresi özetle", "Bitti", dot = "grey", ageMin = 60 * 24 * 5),
    )
    private val now = System.currentTimeMillis()
    private val projects = listOf(
        ProjectEntity(id = "p1", domain = "Adliye", name = "Korkuteli 4. Asliye Hukuk 2026/38 elatma kal ecrimisil", pinned = true,
            caseCourt = "Korkuteli 4. AHM", caseNumber = "2026/38 E", hearingAtMs = now + 5L * 86_400_000L, updatedAtMs = now),
        ProjectEntity(id = "p2", domain = "Yazılım", name = "Hermes Mobil", updatedAtMs = now - 3_600_000L),
        ProjectEntity(id = "p3", domain = "Yazılım", parentProjectId = "p2", name = "Akış", updatedAtMs = now),
        ProjectEntity(id = "p4", domain = "Kişisel", name = "Ev", updatedAtMs = now - 86_400_000L),
    )
    private val map = mapOf("s1" to "p1", "s2" to "p3", "s3" to "p1")

    private val report = StringBuilder()

    private fun shot(name: String, content: @Composable () -> Unit) {
        val controller = Robolectric.buildActivity(ComponentActivity::class.java).setup()
        val activity = controller.get()
        activity.setContent { HermesTheme { content() } }
        repeat(3) { shadowOf(Looper.getMainLooper()).idle() }
        val root = activity.window.decorView
        root.measure(View.MeasureSpec.makeMeasureSpec(w, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(h, View.MeasureSpec.EXACTLY))
        root.layout(0, 0, w, h)
        repeat(3) { shadowOf(Looper.getMainLooper()).idle() }
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        root.draw(Canvas(bmp))
        val jpg = File(outDir, "$name.jpg")
        jpg.outputStream().use { bmp.compress(Bitmap.CompressFormat.JPEG, 62, it) }
        val b64 = Base64.encodeToString(jpg.readBytes(), Base64.NO_WRAP)
        allB64.append("### $name\n").append(b64.chunked(1500).joinToString("\n")).append("\n")

        fun compose(v: View): ComposeView? = v as? ComposeView
            ?: (v as? android.view.ViewGroup)?.let { g -> (0 until g.childCount).firstNotNullOfOrNull { compose(g.getChildAt(it)) } }
        val cv = compose(root)
        assertTrue("$name çizilmedi", cv != null && cv.height > 0)
        val owner = (cv!!.getChildAt(0) as ViewRootForTest).semanticsOwner
        val all = mutableListOf<SemanticsNode>()
        fun walk(n: SemanticsNode) { all += n; n.children.forEach(::walk) }
        walk(owner.unmergedRootSemanticsNode)

        report.append("== $name (${jpg.length()} bayt) ==\n")
        val screen = Rect(0f, 0f, w.toFloat(), h.toFloat())
        val texts = mutableListOf<String>()
        fun dp(v: Float) = (v / density).toInt()
        all.forEach { n ->
            val text = n.config.getOrNull(SemanticsProperties.Text)?.joinToString(" ") { it.text }.orEmpty()
            val b = n.boundsInRoot
            if (text.isNotBlank() && b.top < h) {
                texts += text.take(40)
                val results = mutableListOf<TextLayoutResult>()
                n.config.getOrNull(SemanticsActions.GetTextLayoutResult)?.action?.invoke(results)
                results.firstOrNull()?.let { r ->
                    val ellipsized = (0 until r.lineCount).any { r.isLineEllipsized(it) }
                    if (ellipsized) report.append("  ÜÇ NOKTA: \"${text.take(60)}\" genişlik=${dp(b.width)}dp\n")
                    if (r.didOverflowWidth) report.append("  YANA TAŞAN: \"${text.take(60)}\" genişlik=${dp(b.width)}dp\n")
                }
                if (text.length > 2 && b.width < 12f * density) {
                    report.append("  SIKIŞAN: \"${text.take(40)}\" genişlik=${dp(b.width)}dp\n")
                }
                if (b.width > 0 && (b.left < -1f || b.right > w + 1f)) {
                    report.append("  EKRANDAN TAŞAN: \"${text.take(40)}\" [${dp(b.left)},${dp(b.right)}]dp\n")
                }
            }
        }
        val clickables = all.filter { it.config.getOrNull(SemanticsActions.OnClick) != null && it.boundsInRoot.overlaps(screen) && it.boundsInRoot.width > 0 }
        clickables.forEach { n ->
            val b = n.boundsInRoot
            if (b.width < 40f * density || b.height < 40f * density) {
                val label = labelOf(n)
                report.append("  KÜÇÜK DOKUNMA: \"$label\" ${dp(b.width)}x${dp(b.height)}dp\n")
            }
        }
        for (i in clickables.indices) for (j in i + 1 until clickables.size) {
            val a = clickables[i].boundsInRoot
            val c = clickables[j].boundsInRoot
            val inter = a.intersect(c)
            if (inter.width <= 0f || inter.height <= 0f) continue
            val contains = (a.left <= c.left && a.top <= c.top && a.right >= c.right && a.bottom >= c.bottom) ||
                (c.left <= a.left && c.top <= a.top && c.right >= a.right && c.bottom >= a.bottom)
            if (contains) continue
            val smaller = minOf(a.width * a.height, c.width * c.height)
            if (inter.width * inter.height > smaller * 0.2f) {
                report.append("  ÜST ÜSTE: \"${labelOf(clickables[i])}\" ile \"${labelOf(clickables[j])}\"\n")
            }
        }
        report.append("  görünen yazılar: ${texts.distinct().take(40).joinToString(" | ")}\n")
        controller.pause().stop().destroy()
    }

    private fun labelOf(n: SemanticsNode): String {
        fun find(x: SemanticsNode): String? =
            x.config.getOrNull(SemanticsProperties.Text)?.joinToString(" ") { it.text }
                ?: x.config.getOrNull(SemanticsProperties.ContentDescription)?.joinToString(" ")
                ?: x.children.firstNotNullOfOrNull { find(it) }
        return find(n)?.take(30) ?: "(adsız)"
    }

    /** Örnek veriyle bot ekranları: sunucuya ve modele gitmez. */
    private fun botlar() {
        val bots = com.hermes.mobile.data.bots.BuiltinBots.all.mapIndexed { i, b -> b.copy(createdAt = i + 1L) } +
            com.hermes.mobile.data.bots.PhoneBot(id = "usta", name = "Usta", role = "Dosyaları düzenler", persona = "Klasörü düzenli tut.", engine = "hermes", palette = "gul", wing = "tac", createdAt = 20)
        fun meta(id: String, title: String, snippet: String, min: Int, seen: Boolean = true) =
            com.hermes.mobile.data.bots.BotConversationMeta(id = "c-$id", botId = id, title = title, snippet = snippet, count = 2, updatedAt = now - min * 60_000L, seenAt = if (seen) now else 0)
        val metas = listOf(
            meta("piko", "Hafta sonu planı", "Önce alışveriş listesini çıkar, kalan iki iş yarım saat sürer.", 3, seen = false),
            meta("mirmir", "Sunum metni", "İkinci paragraftaki tarih ilk sayfayla uyuşmuyor.", 42),
            meta("citir", "Proje adı", "Benim seçimim Rüzgârgülü, çünkü akılda kalıyor.", 60 * 26),
        )
        val agents = com.hermes.mobile.ui.bots.agentCards(
            listOf("default", "rapor-destek", "kod-gelistirme", "video-uretim", "omh-tui").map { com.hermes.mobile.data.HermesProfile(name = it) }, emptyMap(),
            mapOf(
                "default" to com.hermes.mobile.ui.bots.AgentDirectory.Entry(listOf(com.hermes.mobile.data.HermesSession(id = "a", model = "DeepSeek-V4.1-Flash-1214", serverTitle = "Haftalık bakım", startedAt = now / 1000.0 - 1800))),
                "kod-gelistirme" to com.hermes.mobile.ui.bots.AgentDirectory.Entry(listOf(com.hermes.mobile.data.HermesSession(id = "b", model = "gemini-4-neon", serverTitle = "Test düzeltmesi", startedAt = now / 1000.0 - 86400 * 3))),
                "video-uretim" to com.hermes.mobile.ui.bots.AgentDirectory.Entry(emptyList()),
            ),
        )
        val up = com.hermes.mobile.data.bots.LocalNode.Up("u", listOf("DeepSeek-V4.1-Flash-1214"))
        val state = com.hermes.mobile.ui.bots.BotHubState(bots, metas, node = up, hermesOpen = true, agents = agents, librarySize = 49, teamCount = 10, now = now,
            live = mapOf("c-citir" to com.hermes.mobile.data.bots.LiveTurn("c-citir", "citir", now)))
        fun bot(id: String) = bots.first { it.id == id }
        val still: @Composable (Float, @Composable () -> Unit) -> Unit = { t, c ->
            androidx.compose.runtime.CompositionLocalProvider(com.hermes.mobile.ui.bots.LocalOrbStill provides t) { c() }
        }
        val bar: @Composable () -> Unit = {
            val icons = androidx.compose.material.icons.Icons.Default
            com.hermes.mobile.ui.HermesBottomBar(listOf(
                com.hermes.mobile.ui.BottomBarItem("Bugün", icons.WbSunny, false, 2) {},
                com.hermes.mobile.ui.BottomBarItem("Sohbet", androidx.compose.material.icons.Icons.AutoMirrored.Filled.Message, false) {},
                com.hermes.mobile.ui.BottomBarItem("Botlar", icons.SmartToy, true, 1, Triple("ametist", "tuy", com.hermes.mobile.ui.bots.OrbState.Idle)) {},
                com.hermes.mobile.ui.BottomBarItem("Projeler", icons.Folder, false) {},
                com.hermes.mobile.ui.BottomBarItem("Akış", icons.DynamicFeed, false) {},
                com.hermes.mobile.ui.BottomBarItem("Ben", icons.Person, false, 12) {},
            ))
        }
        shot("b0-orblar") {
            still(0.9f) {
                Column(Modifier.fillMaxSize().background(com.hermes.mobile.ui.theme.HermesColors.Background)) {
                    val pals = com.hermes.mobile.data.bots.BotLooks.palettes
                    val wings = com.hermes.mobile.data.bots.BotLooks.wings
                    val states = com.hermes.mobile.ui.bots.OrbState.entries
                    for (r in 0 until 6) androidx.compose.foundation.layout.Row {
                        for (c in 0 until 3) { val i = r * 3 + c; com.hermes.mobile.ui.bots.BotOrb(pals[i % pals.size], wings[i % wings.size], Modifier.size(120.dp), states[i % states.size]) }
                    }
                }
            }
        }
        // Hareket şeridi: satır = bot, sütun = zaman. Botlar aynı anda kırpmaz, bakışları ayrıdır.
        shot("b10-hareket") {
            Column(Modifier.fillMaxSize().background(com.hermes.mobile.ui.theme.HermesColors.Background)) {
                for (b in com.hermes.mobile.data.bots.BuiltinBots.all) { val (p, w) = b.palette to b.wing
                    androidx.compose.foundation.layout.Row { for (c in 0 until 6) still(1.3f + c * 1.17f) { com.hermes.mobile.ui.bots.BotOrb(p, w, Modifier.size(64.dp), seed = b.id.hashCode()) } }
                }
                androidx.compose.foundation.layout.Row { for (st in listOf("Listening", "Thinking", "Speaking", "Happy", "Error", "Asleep")) still(2.2f) { com.hermes.mobile.ui.bots.BotOrb("safir", "tuy", Modifier.size(64.dp), com.hermes.mobile.ui.bots.OrbState.valueOf(st)) } }
            }
        }
        shot("b1-botlar") { still(0.9f) { Column(Modifier.fillMaxSize()) {
            androidx.compose.foundation.layout.Box(Modifier.weight(1f)) { com.hermes.mobile.ui.bots.BotHubScreen(state, {}, { _, _ -> }, {}, {}, {}, {}, {}, {}, {}) }
            bar()
        } } }
        shot("b2-acilis") { still(0.9f) { Column(Modifier.fillMaxSize()) {
            androidx.compose.foundation.layout.Box(Modifier.weight(1f)) {
                HomeFeedScreen(rows = rows.filter { it.key == "s4" || it.key == "s2" }, loading = false, refreshing = false, connection = ConnectionState.Open, serverName = "Mac mini", sourceOf = { "web" }, messageCountOf = { 4 },
                    onOpen = {}, onNewChat = {}, onVoice = {}, onRefresh = {}, onOpenServers = {}, onTogglePin = {}, onArchive = {}, onCzip = {}, requestedViewMode = HomeViewMode.Cards,
                    botStrip = { com.hermes.mobile.ui.bots.BotStrip(state, {}, {}) })
            }
            bar()
        } } }
        val talk = listOf(
            com.hermes.mobile.data.bots.BotMessage("user", "Yarım saatim var, masamı toplamak istiyorum. Nereden başlayayım?", now),
            com.hermes.mobile.data.bots.BotMessage("assistant", "**İlk adım:** masadaki her şeyi üç yığına ayır.\n\n1. Kalacaklar\n2. Başka yere gidecekler\n3. Atılacaklar\n\nBu on dakika sürer. Sonra yalnız ikinci yığını yerine götür.", now, "DeepSeek"),
            com.hermes.mobile.data.bots.BotMessage("user", "Peki kablolar?", now),
        )
        shot("b3-sohbet") { still(1.3f) { com.hermes.mobile.ui.bots.BotTalkScreen(bot("piko"), "c", talk, com.hermes.mobile.data.bots.LiveTurn("c", "piko", now, "Kabloları tek tek çek, kullanmadığını kutuya koy. Kalanları"), null, up, {}, {}, {}, {}, {}, {}, {}) } }
        shot("b3b-bitti") { still(0.6f) { com.hermes.mobile.ui.bots.BotTalkScreen(bot("piko"), "c", talk.dropLast(1), null, null, up, {}, {}, {}, {}, {}, {}, {}) } }
        shot("b4-bos") { still(0.6f) { com.hermes.mobile.ui.bots.BotTalkScreen(bot("citir"), "c", emptyList(), null, null, up, {}, {}, {}, {}, {}, {}, {}) } }
        shot("b5-hata") { still(0.6f) { com.hermes.mobile.ui.bots.BotTalkScreen(bot("terazi"), "c", talk.take(1), null, "Yerel modele ulaşılamadı. Spark kapalı ya da telefon ev ağının dışında olabilir.", com.hermes.mobile.data.bots.LocalNode.Down("x"), {}, {}, {}, {}, {}, {}, {}) } }
        shot("b6-sayfa") { still(0.6f) { com.hermes.mobile.ui.bots.BotProfileScreen(bot("mirmir"), com.hermes.mobile.ui.bots.OrbState.Idle, metas.filter { it.botId == "mirmir" }, now, true, "", {}, {}, {}, {}, {}, {}, {}, {}) } }
        shot("b6b-aracli") { still(0.6f) { com.hermes.mobile.ui.bots.BotProfileScreen(bot("usta"), com.hermes.mobile.ui.bots.OrbState.Idle, emptyList(), now, true, "", {}, {}, {}, {}, {}, {}, {}, {}) } }
        shot("b7-duzenle") { still(0.6f) { com.hermes.mobile.ui.bots.BotEditorScreen(com.hermes.mobile.data.bots.PhoneBot(id = "yeni", name = "", palette = "lav", wing = "kivilcim"), true, up, agents, emptyList(), {}, {}, {}) } }
        shot("b8-ajan") { still(0.6f) { com.hermes.mobile.ui.bots.AgentPageScreen(agents.first { it.profile == "kod-gelistirme" }, true, listOf(com.hermes.mobile.data.HermesSession(id = "b", model = "gemini-4-neon", serverTitle = "Test düzeltmesi", startedAt = now / 1000.0 - 86400 * 3)), null, now, {}, {}, {}, { _, _ -> }, {}) } }
        val app = org.robolectric.RuntimeEnvironment.getApplication()
        val (tpl, teams) = com.hermes.mobile.data.bots.BotLibrary.parse(app.assets.open("bots/studio-catalog.json").bufferedReader().use { it.readText() })
        shot("b9-kutuphane") { still(0.6f) { com.hermes.mobile.ui.bots.BotLibraryScreen(tpl, teams, bots, {}, {}, {}, {}) } }
    }

    @Test fun `yeni sekmeler sanal telefonda cizilir ve olculur`() {
        // Uygulamadaki gibi satır durumları: çalışan, senden bekleyen, okunmamış.
        com.hermes.mobile.ui.ChatRowStates.resolver = { r ->
            com.hermes.mobile.ui.chatRowState(
                working = r.working, error = false, needsYou = r.dot == "yellow",
                unread = r.key == "s5", unreadNotices = if (r.key == "s5") 3 else 0,
            )
        }
        val app = org.robolectric.RuntimeEnvironment.getApplication()
        kotlinx.coroutines.runBlocking {
            val dao = com.hermes.mobile.data.db.HermesDatabase.get(app).projectDao()
            projects.forEach { dao.upsert(it) }
        }
        shot("1-bugun") {
            TodayScreen(rows = rows, connection = ConnectionState.Open, serverName = "Mac mini",
                onOpenRow = {}, onOpenSession = { _, _ -> }, onApprovalAnswer = { _, _, _, _ -> }, onOpenChats = {},
                onSearch = {})
        }
        val home: @Composable (HomeViewMode) -> Unit = { mode ->
            HomeFeedScreen(
                rows = rows, loading = false, refreshing = false, connection = ConnectionState.Open,
                serverName = "Mac mini", sourceOf = { "web" }, messageCountOf = { 4 },
                onOpen = {}, onNewChat = {}, onVoice = {}, onRefresh = {}, onOpenServers = {},
                onTogglePin = {}, onArchive = {}, onCzip = {},
                projects = projects, sessionProjectMap = map, requestedViewMode = mode,
            )
        }
        shot("2-sohbet") { home(HomeViewMode.Cards) }
        shot("3-projeler") { home(HomeViewMode.Projects) }
        shot("3b-takipte") { home(HomeViewMode.Tracked) }
        shot("4-akis") {
            com.hermes.mobile.ui.FeedScreen(profile = null, cronSessions = emptyList(), onTransferToChat = {}, onOpenCronSession = { _, _ -> })
        }
        shot("5-ben") {
            MeScreen(serverName = "Mac mini (ev)", unreadNotifications = 12, onOpen = {},
                morningBriefOn = false, onToggleMorningBrief = {})
        }
        shot("7-arama") {
            com.hermes.mobile.ui.GlobalSearchScreen(
                rows = rows, projects = projects,
                todos = listOf(com.hermes.mobile.data.TodoItem(text = "Korkuteli kal değeri tablosunu UDF'ye çevir")),
                sessionProjectMap = map, onClose = {}, onOpenSession = {}, onOpenProject = {}, onOpenToday = {},
                initialQuery = "korkuteli",
            )
        }
        shot("6-ben-alt") {
            Column(Modifier.fillMaxSize()) { MeSubHeader(title = "Telefon ve makrolar", onBack = {}) }
        }
        botlar()
        File(outDir, "rapor.txt").writeText(report.toString())
        File(outDir, "hepsi.b64.txt").writeText(allB64.toString())
    }
}
