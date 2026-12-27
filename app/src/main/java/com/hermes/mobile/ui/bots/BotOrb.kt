package com.hermes.mobile.ui.bots

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Bitmap
import android.os.PowerManager
import android.os.SystemClock
import android.provider.Settings
import androidx.compose.foundation.Canvas
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.CanvasDrawScope
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.platform.LocalContext

import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

/**
 * Hermes'in bot kimliği: ışıktan bir küre, koyu cam vizör, vizörde yaşayan ışıklar ve botu
 * ötekilerden ayıran küçük bir "kanat". Tamamı kodla çizilir; dışarıdan görsel kullanılmaz.
 * Durum, vizördeki ışıklardan ve küçük hareketlerden okunur; hareketlerin hesabı [OrbMotion] içindedir.
 */
enum class OrbState(val title: String) {
    Idle("Hazır"), Thinking("Düşünüyor"), Speaking("Yanıtlıyor"), Waiting("Seni bekliyor"),
    Error("Sorun var"), Asleep("Uyuyor"), Happy("Tamamlandı"), Listening("Dinliyor")
}

data class OrbPalette(val glow: Color, val light: Color, val base: Color, val deep: Color, val spark: Color)

object OrbPalettes {
    private val map = mapOf(
        "safir" to OrbPalette(Color(0xFF4F7DFF), Color(0xFFB9CCFF), Color(0xFF4B6BFF), Color(0xFF1A1E8F), Color(0xFF7DE7FF)),
        "ametist" to OrbPalette(Color(0xFF9A6BFF), Color(0xFFE2D0FF), Color(0xFF8E5CF7), Color(0xFF3B1580), Color(0xFFFF9DF0)),
        "mercan" to OrbPalette(Color(0xFFFF6F61), Color(0xFFFFD3C4), Color(0xFFFF6B5E), Color(0xFF8E1638), Color(0xFFFFC46B)),
        "kehribar" to OrbPalette(Color(0xFFFFA62B), Color(0xFFFFE7B5), Color(0xFFFFA02E), Color(0xFF8A3A06), Color(0xFFFFF07A)),
        "zumrut" to OrbPalette(Color(0xFF21C685), Color(0xFFC0F7DD), Color(0xFF1DB87B), Color(0xFF06503F), Color(0xFFB4FF7A)),
        "turkuaz" to OrbPalette(Color(0xFF1FC8D8), Color(0xFFC4FAFB), Color(0xFF17B5C9), Color(0xFF07466B), Color(0xFF8CFFD2)),
        "gul" to OrbPalette(Color(0xFFFF6FAE), Color(0xFFFFD6E8), Color(0xFFF7609F), Color(0xFF7F1452), Color(0xFFFFB3A0)),
        "lav" to OrbPalette(Color(0xFFFF4B2B), Color(0xFFFFC199), Color(0xFFF2401F), Color(0xFF5A0A1E), Color(0xFFFFB02E)),
        "buz" to OrbPalette(Color(0xFFA9D4FF), Color(0xFFFFFFFF), Color(0xFFA8CDF2), Color(0xFF42618F), Color(0xFFD9C8FF)),
        "limon" to OrbPalette(Color(0xFFC7E13B), Color(0xFFF8FFC2), Color(0xFFB9D62F), Color(0xFF4A6410), Color(0xFFFFF27A)),
        "gece" to OrbPalette(Color(0xFF6C78B8), Color(0xFFB7C0EC), Color(0xFF454E86), Color(0xFF12152F), Color(0xFF9DB2FF)),
    )

    fun of(id: String): OrbPalette = map[id] ?: map.getValue("safir")
}

private val WaitGlow = Color(0xFFFFB84D)
private val ErrorGlow = Color(0xFFFF6B7A)
private val VisorTop = Color(0xFF1B2142)
private val VisorBottom = Color(0xFF05070F)

/** Testte ve ekran görüntüsünde sabit zaman (saniye); null = canlı. */
val LocalOrbStill = staticCompositionLocalOf<Float?> { null }

private fun orbNow() = (SystemClock.uptimeMillis() % 3_600_000L) / 1000f

/** Telefonun güç tasarrufu açık mı; açılıp kapanınca değişir. */
@Composable
private fun rememberPowerSaving(): Boolean {
    val context = LocalContext.current
    val power = remember(context) { context.getSystemService(Context.POWER_SERVICE) as? PowerManager }
    var saving by remember { mutableStateOf(power?.isPowerSaveMode == true) }
    DisposableEffect(context) {
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(c: Context?, i: Intent?) { saving = power?.isPowerSaveMode == true }
        }
        ContextCompat.registerReceiver(context, receiver, IntentFilter(PowerManager.ACTION_POWER_SAVE_MODE_CHANGED), ContextCompat.RECEIVER_NOT_EXPORTED)
        onDispose { runCatching { context.unregisterReceiver(receiver) } }
    }
    return saving
}

/** Kürenin saati: zaman ile son durum değişikliğinin anı. Yalnız çizim okur, yeniden kurulum olmaz. */
private class OrbClock(start: Float) {
    var t by mutableFloatStateOf(start)
    var changed by mutableFloatStateOf(-100f)
}

/**
 * Botu çizen ve yaşatan tek bileşen; hazır, kütüphane ve kullanıcı botlarının hepsi bunu kullanır.
 *
 * Kare sayısı harekete göre değişir: göz kırpma, bakış ve sıçrama sırasında sık, aradaki nefes için
 * seyrek. Ekran önde değilken ve kaydırırken durur, telefonun "animasyonları kaldır" ayarına uyar.
 * Güç tasarrufunda nefes ve süsler durur; yalnız kısa göz kırpma ve bakış kalır.
 *
 * @param seed ritmin tohumu; 0 = görünüşten türetilir, böylece aynı bot her yerde aynı davranır.
 * @param calm liste satırları için: seyrek kare, pil dostu.
 * @param pokes her artışta bot bir an sevinir (dokunma tepkisi).
 */
@Composable
fun BotOrb(
    palette: String,
    wing: String,
    modifier: Modifier = Modifier,
    state: OrbState = OrbState.Idle,
    seed: Int = 0,
    calm: Boolean = false,
    pokes: Int = 0,
) {
    val fixed = LocalOrbStill.current
    val rhythm = remember(seed, palette, wing) { if (seed != 0) seed else (palette + wing).hashCode() }
    val clock = remember { OrbClock(fixed ?: 0.6f) }
    val last = remember { arrayOf(state) }
    var cheer by remember { mutableStateOf(false) }
    val shown = if (cheer && state == OrbState.Idle) OrbState.Happy else state
    val saving = if (fixed == null) rememberPowerSaving() else false

    if (fixed == null) {
        LaunchedEffect(state) {
            val was = last[0]
            if (was == state) return@LaunchedEffect
            last[0] = state
            clock.changed = orbNow()
            // İş bitti: bir an sevinir, sonra dinlenir.
            if ((was == OrbState.Thinking || was == OrbState.Speaking) && state == OrbState.Idle) {
                try { cheer = true; delay(1700) } finally { cheer = false }
            }
        }
        LaunchedEffect(pokes) {
            if (pokes == 0) return@LaunchedEffect
            clock.changed = orbNow()
            try { cheer = true; delay(1500) } finally { cheer = false }
        }
        val context = LocalContext.current
        val owner = LocalLifecycleOwner.current
        LaunchedEffect(shown, saving, calm, rhythm, owner) {
            owner.lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
                if (Settings.Global.getFloat(context.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) == 0f) return@repeatOnLifecycle
                while (isActive) {
                    if (OrbPause.active) { delay(120); continue }
                    val t = orbNow()
                    clock.t = t
                    val busy = OrbMotion.busy(shown, t, rhythm, t - clock.changed, calm && saving)
                    val gap = when {
                        busy -> if (calm) 50L else if (saving) 25L else 1L
                        saving -> (OrbMotion.untilNext(shown, t, rhythm, calm) * 1000).toLong().coerceIn(25L, 2000L)
                        else -> if (calm) 150L else 50L
                    }
                    // Bütün botlar ortak ızgarada uyanır: sekiz bot sekiz ayrı kare değil, aynı kareyi çizer.
                    delay(if (saving && !busy) gap else gap - SystemClock.uptimeMillis() % gap)
                    withFrameNanos { }
                }
            }
        }
    }
    val colors = remember(palette) { OrbPalettes.of(palette) }
    Canvas(modifier.semantics { stateDescription = state.title }) {
        val t = clock.t
        val phase = (rhythm and 0xFF) * 0.37f
        val since = if (fixed != null) 100f else (t - clock.changed).let { if (it < 0f) 100f else it }
        val working = shown == OrbState.Thinking || shown == OrbState.Speaking || shown == OrbState.Waiting
        drawBotOrb(colors, wing, shown, (if (saving && !working) 0.6f else t) + phase, OrbMotion.pose(shown, t, rhythm, since, calm && saving))
    }
}

/** Açık Hermes sohbeti bir bota ya da ajana aitse görünümü (palet, kanat); başlık küreyi çizer. */
val LocalChatBotLook = staticCompositionLocalOf<Pair<String, String>?> { null }

private const val TAU = (PI * 2).toFloat()

internal fun DrawScope.drawBotOrb(p: OrbPalette, wing: String, state: OrbState, t: Float, pose: OrbPose = OrbPose()) {
    val s = min(size.width, size.height)
    if (s <= 0f) return
    val c = Offset(size.width / 2f, size.height / 2f)
    val asleep = state == OrbState.Asleep
    val work = state == OrbState.Thinking || state == OrbState.Speaking
    val tone = when (state) { OrbState.Waiting -> WaitGlow; OrbState.Error -> ErrorGlow; else -> p.spark }
    val glow = when (state) { OrbState.Waiting -> WaitGlow; OrbState.Error -> ErrorGlow; else -> p.glow }
    val breathe = sin(t * if (work) 3.4f else 1.5f)
    val r = s * 0.315f * (1f + (if (work) 0.022f else 0.014f) * breathe)
    val lift = if (asleep) 0f else sin(t * 1.1f) * s * 0.010f
    val o = Offset(c.x + pose.shake * s, c.y + s * 0.02f - lift - pose.hop * s)

    // Hale
    val haloR = s * 0.5f
    drawCircle(
        Brush.radialGradient(
            0f to glow.copy(alpha = if (asleep) 0.14f else 0.46f + 0.10f * breathe),
            0.62f to glow.copy(alpha = if (asleep) 0.06f else 0.20f),
            1f to Color.Transparent, center = o, radius = haloR,
        ), haloR, o,
    )

    val foot = Offset(o.x, o.y + r)
    withTransform({
        rotate(pose.tilt, foot)
        scale(1f + pose.squash, 1f - pose.squash, foot)
    }) {
        wings(p, wing, o, r, t, state, front = false)
        sphere(p, o, r, t, asleep)
        visor(o, r, t, if (pose.smile) OrbState.Happy else state, tone, pose)
        wings(p, wing, o, r, t, state, front = true)
    }
}

private fun DrawScope.sphere(p: OrbPalette, o: Offset, r: Float, t: Float, asleep: Boolean) {
    fun tint(c: Color) = if (asleep) lerp(c, Color(0xFF2A2E48), 0.45f) else c
    val light = Offset(o.x - r * 0.38f + r * 0.05f * sin(t * 0.7f), o.y - r * 0.52f)
    drawCircle(
        Brush.radialGradient(
            0f to tint(p.light), 0.34f to tint(lerp(p.light, p.base, 0.72f)), 0.62f to tint(p.base), 1f to tint(p.deep),
            center = light, radius = r * 1.95f,
        ), r, o,
    )
    // Kürenin içinde yavaşça dolaşan ikinci ışık. Işıma kürenin kendi dairesine boyanır: kırpma maskesi gerekmez.
    val a = t * 0.55f
    val swirl = Offset(o.x + cos(a) * r * 0.55f, o.y + r * 0.45f + sin(a * 1.3f) * r * 0.22f)
    drawCircle(Brush.radialGradient(listOf(p.spark.copy(alpha = if (asleep) 0.15f else 0.62f), Color.Transparent), swirl, r * 0.95f), r, o)
    // Alt kenarda sıçrayan ışık
    drawCircle(
        Brush.radialGradient(0.80f to Color.Transparent, 0.97f to p.light.copy(alpha = 0.42f), 1f to p.light.copy(alpha = 0.10f), center = Offset(o.x, o.y - r * 0.06f), radius = r * 1.06f),
        r, o,
    )
    // Üstte cam parlaması
    rotate(-24f, Offset(o.x - r * 0.34f, o.y - r * 0.66f)) {
        drawOval(
            Brush.verticalGradient(listOf(Color.White.copy(alpha = if (asleep) 0.25f else 0.78f), Color.White.copy(alpha = 0.02f)), startY = o.y - r * 0.86f, endY = o.y - r * 0.42f),
            Offset(o.x - r * 0.74f, o.y - r * 0.86f), Size(r * 0.80f, r * 0.40f),
        )
    }
}

private fun DrawScope.visor(o: Offset, r: Float, t: Float, state: OrbState, tone: Color, pose: OrbPose) {
    val asleep = state == OrbState.Asleep
    // Baş bakışın ardından gider: vizör az, gözler çok kayar.
    val gx = if (asleep || state == OrbState.Error) 0f else pose.lookX * r * 0.085f + sin(t * 0.45f) * r * 0.02f
    val gy = pose.lookY * r * 0.06f
    val w = r * 1.36f
    val h = r * 0.78f
    val tl = Offset(o.x - w / 2 + gx, o.y - h * 0.40f + gy)
    val cr = CornerRadius(h * 0.5f)
    drawRoundRect(Brush.verticalGradient(listOf(VisorTop, VisorBottom), tl.y, tl.y + h), tl, Size(w, h), cr)
    drawRoundRect(
        Brush.verticalGradient(listOf(Color.White.copy(alpha = 0.34f), Color.White.copy(alpha = 0.04f)), tl.y, tl.y + h),
        tl, Size(w, h), cr, style = Stroke(max(1f, r * 0.028f)),
    )
    // Vizörün üst kavisindeki yansıma
    drawRoundRect(Color.White.copy(alpha = 0.10f), Offset(tl.x + w * 0.12f, tl.y + h * 0.09f), Size(w * 0.50f, h * 0.13f), CornerRadius(h * 0.07f))

    val m = Offset(tl.x + w / 2, tl.y + h * 0.53f)
    val gap = r * 0.31f
    val lit = lerp(Color.White, tone, 0.22f)
    fun halo(at: Offset, rad: Float, a: Float = 0.55f) =
        drawCircle(Brush.radialGradient(listOf(tone.copy(alpha = a), Color.Transparent), at, rad), rad, at)

    when (state) {
        OrbState.Idle, OrbState.Waiting, OrbState.Listening -> {
            val pulse = pose.wide * if (state == OrbState.Waiting) 0.92f + 0.10f * sin(t * 4f) else 1f
            for (sx in intArrayOf(-1, 1)) {
                val open = if (sx < 0) pose.left else pose.right
                val e = Offset(m.x + sx * gap + pose.lookX * r * 0.155f, m.y + pose.lookY * r * 0.095f)
                halo(e, r * 0.34f * pulse, 0.55f * (0.45f + 0.55f * open))
                val ew = r * 0.185f * pulse * (1f - 0.10f * pose.lookX * sx) * (1f + 0.18f * (1f - open))
                val eh = r * 0.285f * pulse * open
                drawRoundRect(lit, Offset(e.x - ew / 2, e.y - eh / 2), Size(ew, eh), CornerRadius(min(ew, eh) / 2))
            }
        }
        OrbState.Thinking -> for (i in 0..2) {
            val k = (sin(t * 5.2f - i * 0.95f) + 1f) / 2f
            val e = Offset(m.x + (i - 1) * r * 0.32f + pose.lookX * r * 0.06f, m.y + r * 0.10f - k * r * 0.20f)
            halo(e, r * 0.26f, 0.25f + 0.45f * k)
            drawCircle(lit.copy(alpha = 0.50f + 0.50f * k), r * (0.070f + 0.035f * k), e)
        }
        OrbState.Speaking -> for (i in 0..4) {
            val k = abs(sin(t * (5.0f + i * 0.7f) + i * 1.7f))
            val bh = r * (0.12f + 0.34f * k)
            val x = m.x + (i - 2) * r * 0.205f
            halo(Offset(x, m.y), r * 0.24f, 0.30f)
            drawRoundRect(lit, Offset(x - r * 0.048f, m.y - bh / 2), Size(r * 0.096f, bh), CornerRadius(r * 0.05f))
        }
        OrbState.Error -> for (sx in intArrayOf(-1, 1)) {
            val e = Offset(m.x + sx * gap, m.y)
            halo(e, r * 0.30f)
            drawRoundRect(lit, Offset(e.x - r * 0.14f, e.y - r * 0.038f), Size(r * 0.28f, r * 0.076f), CornerRadius(r * 0.04f))
        }
        OrbState.Asleep, OrbState.Happy -> for (sx in intArrayOf(-1, 1)) {
            val e = Offset(m.x + sx * gap, m.y)
            val up = state == OrbState.Happy
            if (up) halo(e, r * 0.34f)
            drawArc(
                if (up) lit else lit.copy(alpha = 0.55f), if (up) 200f else 20f, 140f, false,
                Offset(e.x - r * 0.15f, e.y - r * (if (up) 0.08f else 0.18f)), Size(r * 0.30f, r * 0.26f),
                style = Stroke(r * 0.075f, cap = StrokeCap.Round),
            )
        }
    }
}

private fun DrawScope.wings(p: OrbPalette, wing: String, o: Offset, r: Float, t: Float, state: OrbState, front: Boolean) {
    val asleep = state == OrbState.Asleep
    val live = if (asleep) 0f else 1f
    val fast = if (state == OrbState.Thinking || state == OrbState.Speaking) 2.2f else 1f
    val soft = if (asleep) 0.45f else 1f
    when (wing) {
        "halka" -> {
            // Eğik halka: arka yarısı kürenin ardında, ön yarısı önünde
            val tilt = -20f + sin(t * 0.8f) * 4f * live
            rotate(tilt, o) {
                val rx = r * 1.46f
                val ry = r * 0.36f
                val tl = Offset(o.x - rx, o.y - ry + r * 0.30f)
                val brush = Brush.horizontalGradient(
                    listOf(p.spark.copy(alpha = 0.15f * soft), p.light.copy(alpha = 0.95f * soft), p.spark.copy(alpha = 0.95f * soft), p.light.copy(alpha = 0.15f * soft)),
                    o.x - rx, o.x + rx,
                )
                drawArc(brush, if (front) 8f else 188f, 164f, false, tl, Size(rx * 2, ry * 2), style = Stroke(r * 0.075f, cap = StrokeCap.Round))
                if (front) {
                    val a = (t * 0.9f * fast) % TAU
                    val vis = sin(a)
                    if (vis > 0.05f) drawCircle(Color.White.copy(alpha = vis * soft), r * 0.065f, Offset(o.x + cos(a) * rx, tl.y + ry + sin(a) * ry))
                }
            }
        }
        "yorunge" -> for (i in 0..1) {
            val a = t * (0.9f + i * 0.35f) * fast * live + i * PI.toFloat() + 0.7f
            val isFront = sin(a) > 0f
            if (isFront != front) continue
            rotate(if (i == 0) -22f else 26f, o) {
                // Ön geçiş vizörün altından: ışıkları kapatmaz.
                val at = Offset(o.x + cos(a) * r * 1.38f, o.y + r * 0.34f + sin(a) * r * 0.42f)
                drawCircle(Brush.radialGradient(listOf(p.spark.copy(alpha = 0.7f * soft), Color.Transparent), at, r * 0.30f), r * 0.30f, at)
                drawCircle(Brush.radialGradient(listOf(Color.White, p.spark), at, r * 0.13f), r * (if (i == 0) 0.115f else 0.085f), at, alpha = soft)
            }
        }
        "kivilcim" -> if (!front) for (i in 0..2) {
            val tw = 0.65f + 0.35f * sin(t * 2.4f * fast * live + i * 2.1f)
            val ang = floatArrayOf(-0.95f, -2.32f, -0.42f)[i]
            val far = floatArrayOf(1.26f, 1.22f, 1.40f)[i]
            star(Offset(o.x + cos(ang) * r * far, o.y + sin(ang) * r * far), r * floatArrayOf(0.25f, 0.17f, 0.12f)[i] * tw, lerp(p.spark, Color.White, 0.35f).copy(alpha = soft * (0.55f + 0.45f * tw)))
        }
        "yaprak" -> if (!front) {
            val sway = sin(t * 1.4f * fast) * 6f * live
            val root = Offset(o.x + r * 0.02f, o.y - r * 0.90f)
            for (sx in intArrayOf(-1, 1)) rotate(sx * (if (sx > 0) 48f else 40f) + sway, root) {
                val k = if (sx > 0) 1f else 0.78f
                petal(root, r * 0.60f * k, r * 0.20f * k, Brush.verticalGradient(listOf(p.light, p.base), root.y - r * 0.6f, root.y), soft)
            }
        }
        "tac" -> if (!front) for (i in -1..1) {
            val hover = sin(t * 1.8f * fast + i * 0.9f) * r * 0.035f * live
            val ang = i * 30f
            rotate(ang, o) {
                val base = Offset(o.x, o.y - r * 1.12f - hover)
                val hh = r * if (i == 0) 0.34f else 0.25f
                val ww = r * 0.105f
                val path = Path().apply { moveTo(base.x, base.y - hh); lineTo(base.x + ww, base.y - hh * 0.32f); lineTo(base.x, base.y); lineTo(base.x - ww, base.y - hh * 0.32f); close() }
                drawPath(path, Brush.verticalGradient(listOf(Color.White, p.spark), base.y - hh, base.y), alpha = soft)
            }
        }
        else -> if (!front) {
            // Kanat: Hermes'in tüyleri. Her yanda üç tüy, hafifçe çırpar.
            val flap = (sin(t * 2.0f * fast) * 7f) * live - if (asleep) 26f else 0f
            for (sx in intArrayOf(-1, 1)) {
                val root = Offset(o.x + sx * r * 0.80f, o.y - r * 0.18f)
                for (i in 2 downTo 0) rotate(sx * (52f + i * 25f - flap * (1f - i * 0.2f)), root) {
                    petal(
                        root, r * (0.86f - i * 0.15f), r * 0.15f,
                        Brush.verticalGradient(listOf(Color.White.copy(alpha = 0.95f), lerp(p.light, p.base, 0.35f)), root.y - r * 0.86f, root.y),
                        soft * (0.95f - i * 0.14f),
                    )
                }
            }
        }
    }
}

/** Kökü [root]'ta, yukarı bakan yaprak/tüy. */
private fun DrawScope.petal(root: Offset, len: Float, half: Float, brush: Brush, alpha: Float) {
    val path = Path().apply {
        moveTo(root.x, root.y)
        cubicTo(root.x + half * 1.5f, root.y - len * 0.28f, root.x + half * 1.2f, root.y - len * 0.78f, root.x, root.y - len)
        cubicTo(root.x - half * 1.2f, root.y - len * 0.78f, root.x - half * 1.5f, root.y - len * 0.28f, root.x, root.y)
        close()
    }
    drawPath(path, brush, alpha = alpha.coerceIn(0f, 1f))
}

private fun DrawScope.star(at: Offset, r: Float, color: Color) {
    drawCircle(Brush.radialGradient(listOf(color.copy(alpha = color.alpha * 0.5f), Color.Transparent), at, r * 1.7f), r * 1.7f, at)
    val k = r * 0.16f
    val path = Path().apply {
        moveTo(at.x, at.y - r); quadraticTo(at.x + k, at.y - k, at.x + r, at.y)
        quadraticTo(at.x + k, at.y + k, at.x, at.y + r); quadraticTo(at.x - k, at.y + k, at.x - r, at.y)
        quadraticTo(at.x - k, at.y - k, at.x, at.y - r); close()
    }
    drawPath(path, color)
}

/** Telefon ana ekranı kısayolu için durağan ikon (uyarlanabilir ikon ölçüsünde). */
fun botOrbBitmap(palette: String, wing: String, px: Int = 432, plain: Boolean = false, waiting: Boolean = false): Bitmap {
    val bmp = Bitmap.createBitmap(px, px, Bitmap.Config.ARGB_8888)
    val canvas = androidx.compose.ui.graphics.Canvas(bmp.asImageBitmap())
    val pal = OrbPalettes.of(palette)
    CanvasDrawScope().draw(Density(1f), LayoutDirection.Ltr, canvas, Size(px.toFloat(), px.toFloat())) {
        if (plain) { drawBotOrb(pal, wing, if (waiting) OrbState.Waiting else OrbState.Thinking, 0.9f); return@draw }
        drawRect(Brush.radialGradient(listOf(lerp(pal.deep, Color.Black, 0.35f), Color(0xFF04050F)), center, px * 0.62f))
        // Uyarlanabilir ikonun görünen alanı ortadaki üçte ikilik dairedir.
        val inner = px * 0.74f
        translate((px - inner) / 2f, (px - inner) / 2f) {
            CanvasDrawScope().draw(Density(1f), LayoutDirection.Ltr, drawContext.canvas, Size(inner, inner)) {
                drawBotOrb(pal, wing, OrbState.Idle, 0.6f)
            }
        }
    }
    return bmp
}
