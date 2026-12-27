package com.hermes.mobile.data.bots

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/** Telefonun kendisi. Gerçeği [com.hermes.mobile.data.AccessibilityPhone], testte sahte telefon. */
interface PhoneDevice {
    data class Result(val ok: Boolean, val text: String)
    data class App(val pkg: String, val name: String)

    /** Çalışmaya engel varsa insan dilinde sebebi; yoksa null. Her adımdan önce sorulur. */
    fun problem(): String?
    suspend fun screen(): BotScreen?
    /** Uygulamayı ada göre bulur; açmaz. */
    fun findApp(name: String): List<App>
    /** Modele gösterilen uygulama adları; kapalı olanlar (banka, parola) listede yoktur. */
    fun appNames(): List<String> = emptyList()
    suspend fun open(app: App): Result
    suspend fun tap(item: ScreenItem, long: Boolean): Result
    suspend fun type(item: ScreenItem, text: String): Result
    suspend fun submit(item: ScreenItem): Result
    suspend fun scroll(down: Boolean): Result
    suspend fun back(): Result
    suspend fun home(): Result
}

/** Kullanıcıya o anda sorulan adım. */
data class PhoneAsk(val id: Long, val kind: AskKind, val what: String)

/** Çalışan işin canlı görünümü; sohbet ekranı ve telefonun üstündeki kart bunu çizer. */
data class PhoneRun(
    val runId: String,
    val bot: PhoneBot,
    val conversationId: String,
    val task: String,
    val steps: List<RunStep> = emptyList(),
    /** O an ne yapıyor: "Ekranı okuyor", "Düşünüyor", "\"Kaydet\" düğmesine dokunuyor". */
    val now: String = "",
    val ask: PhoneAsk? = null,
    /** Doluysa iş bitti ve sonuç bu. */
    val result: String? = null,
)

/** Tek telefon, tek iş: aynı anda bir bot çalışır. Onay yalnız buradaki [answer] ile verilir. */
object PhoneUseLive {
    private val _run = MutableStateFlow<PhoneRun?>(null)
    val run: StateFlow<PhoneRun?> = _run.asStateFlow()
    private var pending: Pair<Long, CompletableDeferred<Boolean>>? = null
    private var seq = 0L

    /** Onay beklerken hiçbir otomatik dokunuş yapılmaz: bot kendi sorusuna "Evet" diyemesin. */
    val asking: Boolean get() = _run.value?.ask != null

    @Synchronized
    fun begin(r: PhoneRun): Boolean {
        if (_run.value?.let { it.result == null } == true) return false
        _run.value = r
        return true
    }

    fun now(text: String) = _run.update { it?.copy(now = text) }
    fun step(s: RunStep) = _run.update { it?.copy(steps = it.steps + s) }
    fun finish(runId: String, result: String) = _run.update { if (it?.runId == runId) it.copy(result = result, ask = null, now = "") else it }
    fun dismiss(runId: String) = _run.update { if (it?.runId == runId && it.result != null) null else it }

    /** Onay penceresi insan ölçeğindedir (>= 300 sn); cevapsızlık = red. */
    suspend fun ask(kind: AskKind, what: String, timeoutMs: Long = 300_000L): Boolean? {
        val d = CompletableDeferred<Boolean>()
        val a = synchronized(this) { PhoneAsk(++seq, kind, what).also { pending = it.id to d } }
        _run.update { it?.copy(ask = a, now = "Seni bekliyor") }
        try {
            return withTimeoutOrNull(timeoutMs) { d.await() }
        } finally {
            synchronized(this) { if (pending?.first == a.id) pending = null }
            _run.update { if (it?.ask?.id == a.id) it.copy(ask = null) else it }
        }
    }

    /** Yalnız kullanıcının düğmesinden çağrılır; soru değiştiyse eski düğme işe yaramaz. */
    @Synchronized
    fun answer(askId: Long, yes: Boolean) { pending?.takeIf { it.first == askId }?.second?.complete(yes) }
}

/**
 * Ekranı oku → modele sor → kapıdan geçir → gerekirse kullanıcıya sor → yap döngüsü.
 * Telefonda çalışır; Hermes'e, Mac'teki eklentiye ya da buluta uğramaz.
 */
class PhoneUseRunner(
    private val device: PhoneDevice,
    /** (sistem, tur) → modelin yanıtı. */
    private val think: suspend (String, String) -> String,
    /** true/false: kullanıcının yanıtı; null: süre doldu. */
    private val ask: suspend (AskKind, String) -> Boolean?,
    /** Yetki hâlâ açık mı; her eylemden hemen önce yeniden bakılır. */
    private val allowed: () -> Boolean,
    private val guard: PhoneUseGuard = PhoneUseGuard(),
    private val onStep: (RunStep) -> Unit = {},
    private val onNow: (String) -> Unit = {},
    private val settleMs: Long = 700L,
    private val maxSteps: Int = 40,
    private val maxMs: Long = 15 * 60_000L,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    data class Outcome(val text: String, val ok: Boolean, val steps: List<RunStep>, val turns: Int)

    private val steps = ArrayList<RunStep>()
    private val memo = ArrayList<String>()
    /** Modelin son "durum" cümlesi: bulduğu değerler sonraki turlarda unutulmasın. Yalnız bellekte, kayda girmez. */
    private var status = ""
    private val refused = HashSet<String>()
    /** Aynı ekranda aynı adım kaç kez yapıldı: iki adım arasında gidip gelmeyi de yakalar. */
    private val seen = HashMap<String, Int>()

    private fun log(app: String, text: String, ok: Boolean = true, asked: String = "") {
        val s = RunStep(clock(), app, text, ok, asked)
        steps += s; memo += (if (ok) "" else "OLMADI: ") + text + (if (app.isBlank()) "" else " [$app]") + (if (asked == "hayır") " (kullanıcı HAYIR dedi, bunu yapma)" else "") + (if (status.isBlank()) "" else " | durum: $status")
        onStep(s)
    }

    private fun end(text: String, ok: Boolean, turns: Int) = Outcome(text, ok, steps.toList(), turns)

    suspend fun run(bot: PhoneBot, task: String, context: String = ""): Outcome {
        val system = PhoneUsePrompt.system(bot)
        val started = clock()
        var note = ""
        var invalid = 0
        var stuck = 0
        var lastKey = ""
        var closedHits = 0
        var turn = 0
        val apps = device.appNames()
        while (true) {
            currentCoroutineContext().ensureActive()
            if (!allowed()) return end("Telefon yetkisi kapatıldı, durdum.", false, turn)
            device.problem()?.let { return end(it, false, turn) }
            if (turn >= maxSteps) return end("$maxSteps adımda bitiremedim ve durdum. Yaptıklarım aşağıda; istersen kaldığım yerden sürdürebilirim.", false, turn)
            if (clock() - started > maxMs) return end("Bu iş çok uzadı, durdum. Yaptıklarım aşağıda.", false, turn)
            turn++

            onNow("Ekranı okuyor")
            var look = settled()
            if (look == null) {
                // Android bazı pencereleri (uygulama izinleri gibi) erişilebilirliğe kapatır: orası kullanıcının.
                repeat(3) { if (look == null) { delay(settleMs); look = device.screen() } }
                if (look == null) {
                    if (!handOver()) return end("Göremediğim bir ekranda durdum. Büyük olasılıkla bir izin penceresiydi; onu geçince işi yeniden isteyebilirsin.", false, turn)
                    log("", "Göremediğim ekranı sen geçtin"); turn--; continue
                }
            }
            val screen = look!!
            val own = guard.isOwn(screen.pkg)
            val closed = guard.closed(screen.pkg, screen.app)
            if (closed) {
                // Kapalı uygulamanın içeriği modele hiç gitmez; hemen ana ekrana dönülür.
                closedHits++
                log(screen.app, "Bana kapalı bir uygulama açıldı, okumadan çıktım", ok = false)
                device.home(); delay(settleMs)
                if (closedHits >= 2) return end("Bu iş ${screen.app} gibi bana kapalı bir uygulama gerektiriyor. Banka, ödeme ve parola uygulamalarında işi sen yapmalısın.", false, turn)
                note = "${screen.app} sana kapalı. Ana ekrana dönüldü."
                continue
            }
            val shown = when {
                own -> "Uygulama: Hermes Mobil (kendi uygulaman, burada işlem yapamazsın; işe \"ac\" ya da \"ana_ekran\" ile başla)\n"
                else -> ScreenReader.render(screen)
            }

            onNow("Düşünüyor")
            val reply = think(system, PhoneUsePrompt.turn(context, task, memo, shown, note, apps))
            currentCoroutineContext().ensureActive()
            val action = PhoneActionParser.parse(reply)
            status = PhoneActionParser.status(reply)
            note = ""

            when (action) {
                is PhoneAction.Invalid -> {
                    if (++invalid >= 4) return end("Model anlaşılır bir adım üretemedi, durdum.", false, turn)
                    note = action.why + " Yalnız tek JSON nesnesi yaz."; continue
                }
                is PhoneAction.Done -> return end(action.text, true, turn)
                is PhoneAction.AskUser -> return end(action.text, true, turn)
                is PhoneAction.GiveUp -> return end(action.text, false, turn)
                else -> invalid = 0
            }

            // Aynı ekranda aynı adımı yineleyen döngü.
            val key = "${screen?.pkg}|${describe(action, screen)}|${screen?.allText?.hashCode()}|${screen?.fields?.joinToString { it.value }}"
            stuck = if (key == lastKey && action != PhoneAction.Wait) stuck + 1 else 0
            lastKey = key
            if (stuck >= 3) return end("Aynı adımda takıldım (${describe(action, screen)}), durdum.", false, turn)
            if (stuck >= 1) note = "Bu adım ekranı değiştirmedi. Başka yol dene. "
            val times = if (action == PhoneAction.Wait) 0 else (seen[key] ?: 0) + 1
            if (times > 0) seen[key] = times
            if (times >= 5) return end("Aynı adımlar arasında gidip geldim (${describe(action, screen)}), durdum.", false, turn)
            if (times >= 2) note = "DÖNGÜDESİN: bu ekranda bu adımı $times. kez yapıyorsun. Ekrandaki değerler istendiği gibiyse onaylayan düğmeye (Tamam, Kaydet, Bitti) bas; değilse bambaşka bir yol seç. "

            // Uygulama adı önce çözülür: kapı gerçek paketi görür.
            var app: PhoneDevice.App? = null
            if (action is PhoneAction.OpenApp) {
                val found = device.findApp(action.name)
                if (found.isEmpty()) { log("", "\"${action.name}\" adlı uygulamayı bulamadım", ok = false); continue }
                if (found.size > 1) { note += "Birden çok uygulama uyuyor: ${found.take(6).joinToString { it.name }}. Tam adını yaz."; continue }
                app = found.first()
            }

            // Model düşünürken ekran değişmiş olabilir: karar taze ekranda verilir, eski yere dokunulmaz.
            val wanted = screen?.let { s -> numberOf(action)?.let(s::item) }
            var stage = screen
            var step = action
            if (wanted != null) {
                val fresh = device.screen()
                val same = fresh?.takeIf { it.pkg == screen.pkg }?.let { twin(it, wanted) }
                if (same == null) { note = "Sen düşünürken ekran değişti; adım yapılmadı. Ekrana yeniden bak."; stuck = 0; lastKey = ""; continue }
                stage = fresh
                step = when (action) { is PhoneAction.Tap -> action.copy(no = same.no); is PhoneAction.Type -> action.copy(no = same.no); is PhoneAction.Submit -> action.copy(no = same.no); else -> action }
            }
            val verdict = if (app != null) guard.checkOpen(app.pkg, app.name) else guard.check(step, stage, task)
            val target = stage?.let { s -> numberOf(step)?.let(s::item) }
            val what = describe(step, stage, app)
            var asked = ""
            if (verdict is Verdict.Block) { log(screen?.app.orEmpty(), "$what: ${verdict.why}", ok = false); continue }
            if (verdict is Verdict.Ask) {
                val sign = "${screen?.pkg}|${verdict.kind}|${target?.label}|${target?.id}"
                if (sign in refused) { log(screen?.app.orEmpty(), "$what: bu adıma daha önce hayır dedin", ok = false, asked = "hayır"); continue }
                val yes = ask(verdict.kind, verdict.what)
                currentCoroutineContext().ensureActive()
                if (yes == null) { log(screen?.app.orEmpty(), "$what: yanıt gelmedi", ok = false); return end("\"${verdict.kind.title}\" adımı için onayını bekledim, yanıt gelmeyince durdum. Bu adım yapılmadı.", false, turn) }
                if (!yes) { refused += sign; log(screen.app, "$what: yapmadım", ok = false, asked = "hayır"); continue }
                asked = "evet"
            }

            // Son bakış: yetki, engel ve (sorulduysa) onaylanan ekranın hâlâ aynı olması.
            if (!allowed()) return end("Telefon yetkisi kapatıldı, durdum.", false, turn)
            device.problem()?.let { return end(it, false, turn) }
            var live = target
            if (verdict is Verdict.Ask && stage != null && target != null) {
                val again = device.screen()
                live = again?.takeIf { sameScene(stage, it) }?.let { twin(it, target) }?.takeIf { it.value == target.value }
                if (live == null || screen == null) { note = "Onay beklerken ekran değişti; adım yapılmadı. Ekrana yeniden bak."; log(stage.app, "$what: ekran değiştiği için yapmadım", ok = false); continue }
            }

            onNow(what)
            val r = when (action) {
                is PhoneAction.OpenApp -> device.open(app!!)
                is PhoneAction.Tap -> device.tap(live!!, action.long)
                is PhoneAction.Type -> device.type(live!!, action.text)
                is PhoneAction.Submit -> device.submit(live!!)
                is PhoneAction.Scroll -> device.scroll(action.down)
                PhoneAction.Back -> device.back()
                PhoneAction.Home -> device.home()
                PhoneAction.Wait -> { delay(settleMs * 2); PhoneDevice.Result(true, "") }
                else -> PhoneDevice.Result(false, "")
            }
            log(screen?.app.orEmpty(), if (r.ok) what else "$what: ${r.text}", r.ok, asked)
            delay(settleMs)
        }
    }

    /** Geçiş canlandırması sürerken okunan ekran eskidir: art arda iki okuma aynı olana kadar kısa kısa bakar. */
    private suspend fun settled(): BotScreen? {
        var a = device.screen()
        repeat(4) {
            delay(settleMs / 3)
            val b = device.screen()
            if (a != null && b != null && a!!.pkg == b.pkg && ScreenReader.render(a!!) == ScreenReader.render(b)) return b
            a = b
        }
        return a
    }

    /** Kullanıcı ekranı geçene kadar bekler; ekran yeniden okunur olunca düğmeye basmadan da sürer. */
    private suspend fun handOver(): Boolean = coroutineScope {
        val q = async { ask(AskKind.Hands, "Bu ekranı göremiyorum, büyük olasılıkla bir izin penceresi. Onu sen yanıtla, ben kaldığım yerden sürdürürüm") == true }
        val watch = launch { while (true) { delay(settleMs); if (device.screen() != null) { q.cancel(); break } } }
        try { q.await() } catch (e: CancellationException) { currentCoroutineContext().ensureActive(); true } finally { watch.cancel() }
    }

    /** Aynı öğe: ad, kimlik ve tür aynı; birden çoksa eski yerine en yakını. */
    private fun twin(s: BotScreen, i: ScreenItem): ScreenItem? {
        val same = s.items.filter { it.label == i.label && it.id == i.id && it.kind == i.kind }
        val b = i.node?.bounds ?: return same.firstOrNull { it.no == i.no } ?: same.firstOrNull()
        return same.minByOrNull { x -> x.node?.bounds?.let { kotlin.math.abs(it.centerX - b.centerX) + kotlin.math.abs(it.centerY - b.centerY) } ?: Int.MAX_VALUE }
    }

    private fun numberOf(a: PhoneAction): Int? = when (a) { is PhoneAction.Tap -> a.no; is PhoneAction.Type -> a.no; is PhoneAction.Submit -> a.no; else -> null }

    /** Aynı uygulama, aynı yazılmış metinler ve büyük ölçüde aynı yazılar. Saat gibi küçük değişimler sayılmaz. */
    private fun sameScene(a: BotScreen, b: BotScreen): Boolean {
        if (a.pkg != b.pkg || a.fields.map { it.value } != b.fields.map { it.value }) return false
        val x = (a.texts + a.items.map { it.label }).filter { it.isNotBlank() }.toSet()
        if (x.isEmpty()) return true
        val y = (b.texts + b.items.map { it.label }).toSet()
        return x.count { it in y } >= x.size * 0.8
    }

    private fun describe(a: PhoneAction, s: BotScreen?, app: PhoneDevice.App? = null): String {
        // Kayda yalnız düğmenin adı girer: uzun satırın (ileti, posta) içeriği ve kodlar saklanmaz.
        fun brief(t: String) = PhoneUseWords.hideCodes(t).let { x -> if (PhoneUseWords.isShort(x)) x.take(60) else x.split(' ').take(4).joinToString(" ") + "…" }
        fun name(no: Int): String = s?.item(no)?.let { it.label.ifBlank { it.id.substringAfterLast('/').replace('_', ' ') } }?.ifBlank { null }?.let { "\"${brief(it)}\"" } ?: "etiketsiz öğe"
        return when (a) {
            is PhoneAction.OpenApp -> "${app?.name ?: a.name} uygulamasını açtı"
            is PhoneAction.Tap -> name(a.no) + if (a.long) " öğesine basılı tuttu" else " öğesine dokundu"
            is PhoneAction.Type -> "${name(a.no)} alanına \"${PhoneUseWords.hideCodes(a.text).take(80)}\" yazdı"
            is PhoneAction.Submit -> "${name(a.no)} alanında Enter'a bastı"
            is PhoneAction.Scroll -> if (a.down) "Aşağı kaydırdı" else "Yukarı kaydırdı"
            PhoneAction.Back -> "Geri gitti"
            PhoneAction.Home -> "Ana ekrana döndü"
            PhoneAction.Wait -> "Bekledi"
            else -> ""
        }
    }
}
