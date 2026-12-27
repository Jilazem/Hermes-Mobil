package com.hermes.mobile.ui.bots

import android.os.SystemClock
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.sin

/** Botun o anki duruşu. Bakış -1..1, kapak 0 (kapalı)..1 (açık), sıçrama ve sallanma kürenin boyuna oranla. */
data class OrbPose(
    val lookX: Float = 0f,
    val lookY: Float = 0f,
    val left: Float = 1f,
    val right: Float = 1f,
    val tilt: Float = 0f,
    val hop: Float = 0f,
    val squash: Float = 0f,
    val shake: Float = 0f,
    /** Dinlerken gözler biraz büyür. */
    val wide: Float = 1f,
    /** Kıpırdanırken bir an gülümser. */
    val smile: Boolean = false,
)

/**
 * Botların bütün küçük hareketleri: göz kırpma, bakışın gezinmesi, kıpırdanma ve duruma göre tepki.
 * Saf hesaptır: aynı tohum ve zaman aynı duruşu verir. Rastgelelik tohumdan gelir, bu yüzden her
 * botun ritmi başkadır ve hepsi aynı anda kırpmaz. Çizim [drawBotOrb] içinde, saat [BotOrb] içinde.
 */
object OrbMotion {
    private const val TAU = (PI * 2).toFloat()
    private const val BLINK = 0.21f
    private const val GLANCE = 0.17f
    private const val LEAN = 0.50f
    private const val FIDGET = 0.95f

    /** Tohum + sıra → 0..1; durumsuz ve her cihazda aynı. */
    internal fun noise(seed: Int, k: Int, salt: Int): Float {
        var h = seed * 374761393 + k * 668265263 + salt * 1274126177
        h = (h xor (h ushr 13)) * 1274126177
        h = h xor (h ushr 16)
        return (h and 0x7FFFFFFF) / 2147483647f
    }

    internal fun blinkPeriod(seed: Int) = 2.9f + 2.3f * noise(seed, 0, 1)
    private fun glancePeriod(seed: Int) = 1.8f + 1.5f * noise(seed, 0, 5)
    private fun fidgetPeriod(seed: Int) = 9f + 8f * noise(seed, 0, 7)

    private fun slot(t: Float, period: Float) = floor(t / period).toInt()
    /** [period] uzunluğundaki dilimin içinde olayın başladığı an. */
    private fun startOf(seed: Int, k: Int, period: Float, salt: Int, len: Float) = k * period + noise(seed, k, salt) * (period - len).coerceAtLeast(0f)

    private fun lid(x: Float): Float = when {
        x < 0f || x > BLINK -> 1f
        x < 0.07f -> 1f - x / 0.07f
        x < 0.10f -> 0f
        else -> (x - 0.10f) / (BLINK - 0.10f)
    }.coerceAtLeast(0.07f)

    private fun ease(x: Float): Float { val v = x.coerceIn(0f, 1f); return v * v * (3f - 2f * v) }

    private fun target(seed: Int, k: Int): Pair<Float, Float> =
        if (noise(seed, k, 11) < 0.36f) 0f to 0f
        else (noise(seed, k, 12) * 2f - 1f) to (noise(seed, k, 13) * 2f - 1f) * 0.75f

    private fun lids(t: Float, seed: Int): Pair<Float, Float> {
        val p = blinkPeriod(seed); val k = slot(t, p); val s = t - startOf(seed, k, p, 2, 0.6f)
        var v = lid(s)
        if (noise(seed, k, 3) < 0.22f) v = minOf(v, lid(s - 0.30f))
        // Arada bir tek göz.
        return if (noise(seed, k, 4) < 0.07f) 1f to v else v to v
    }

    /**
     * @param since durum değişeli kaç saniye oldu (tepkiler buna göre söner).
     * @param light yalnız göz kırpma: güç tasarrufunda liste satırları.
     */
    fun pose(state: OrbState, t: Float, seed: Int, since: Float = 100f, light: Boolean = false): OrbPose {
        val (l, r) = if (state == OrbState.Idle || state == OrbState.Waiting || state == OrbState.Listening) lids(t, seed) else 1f to 1f
        // Yeni duruma geçerken küçük bir irkilme: botun fark ettiği hissedilir.
        val notice = if (since in 0f..0.35f) sin(since / 0.35f * PI.toFloat()) * 0.035f else 0f
        return when (state) {
            OrbState.Idle -> if (light) OrbPose(left = l, right = r, hop = notice) else {
                val p = glancePeriod(seed); val k = slot(t, p); val s = t - startOf(seed, k, p, 6, 0.8f)
                val a = target(seed, k - 1); val b = target(seed, k)
                val e = ease(s / GLANCE); val body = ease(s / LEAN)
                val x = a.first + (b.first - a.first) * e
                val y = a.second + (b.second - a.second) * e
                val lean = (a.first + (b.first - a.first) * body) * 3.2f
                val fp = fidgetPeriod(seed); val fk = slot(t, fp); val f = (t - startOf(seed, fk, fp, 8, 1.2f)) / FIDGET
                if (f in 0f..1f) {
                    val fade = 1f - f
                    val wave = abs(sin(f * TAU))
                    OrbPose(x * 0.4f, y * 0.4f, l, r, lean + sin(f * TAU * 1.5f) * 6f * fade, wave * 0.045f * (0.45f + 0.55f * fade), (0.5f - wave) * 0.07f * fade, smile = noise(seed, fk, 9) < 0.6f)
                } else OrbPose(x, y, l, r, lean, notice)
            }
            OrbState.Listening -> OrbPose(0.18f * sin(t * 0.9f), 0.62f, l, r, 3f * sin(t * 1.3f), notice, wide = 1.10f)
            OrbState.Waiting -> {
                val c = (t % 2.6f) / 0.7f
                val up = if (c < 1f) sin(c * PI.toFloat()) else 0f
                OrbPose(0.35f * sin(t * 0.8f), -0.35f, l, r, 6f + 2f * sin(t * 1.6f), up * 0.040f + notice, (0.4f - up) * 0.05f * (if (c < 1f) 1f else 0f), wide = 1.05f)
            }
            OrbState.Thinking -> OrbPose(0.55f * sin(t * 1.15f), -0.40f + 0.15f * sin(t * 0.8f), tilt = 5f * sin(t * 1.15f), hop = notice)
            OrbState.Speaking -> OrbPose(0.25f * sin(t * 1.4f), 0f, tilt = 2.5f * sin(t * 2.6f), hop = abs(sin(t * 3.9f)) * 0.012f + notice)
            OrbState.Happy -> {
                val x = since / 1.25f
                if (x in 0f..1f) {
                    val fade = 1f - x; val wave = abs(sin(x * TAU))
                    OrbPose(tilt = sin(x * TAU * 1.5f) * 8f * fade, hop = wave * 0.075f * (0.4f + 0.6f * fade), squash = (0.5f - wave) * 0.10f * fade)
                } else OrbPose(tilt = 2.5f * sin(t * 1.7f))
            }
            OrbState.Error -> OrbPose(tilt = -5f * ease(since / 0.6f), shake = if (since in 0f..0.9f) sin(since * 34f) * exp(-since * 4.5f) * 0.045f else 0f)
            OrbState.Asleep -> OrbPose(tilt = 5f)
        }
    }

    /** Hızlı bir hareket sürüyor mu: yalnız o sırada sık kare çizilir. */
    fun busy(state: OrbState, t: Float, seed: Int, since: Float, light: Boolean = false): Boolean {
        if (since in 0f..1.4f) return true
        if (state == OrbState.Thinking || state == OrbState.Speaking || state == OrbState.Waiting) return true
        if (state == OrbState.Error || state == OrbState.Asleep || state == OrbState.Happy) return false
        val b = blinkPeriod(seed); val bk = slot(t, b)
        if (t - startOf(seed, bk, b, 2, 0.6f) in 0f..(BLINK + if (noise(seed, bk, 3) < 0.22f) 0.32f else 0.02f)) return true
        if (state != OrbState.Idle || light) return false
        val g = glancePeriod(seed)
        if (t - startOf(seed, slot(t, g), g, 6, 0.8f) in 0f..LEAN) return true
        val f = fidgetPeriod(seed)
        return t - startOf(seed, slot(t, f), f, 8, 1.2f) in 0f..FIDGET
    }

    /** Sıradaki hızlı hareketin başlamasına kalan saniye; pil tasarrufunda o ana kadar hiç çizilmez. */
    fun untilNext(state: OrbState, t: Float, seed: Int, light: Boolean = false): Float {
        fun next(period: Float, salt: Int, len: Float): Float {
            val k = slot(t, period); val a = startOf(seed, k, period, salt, len)
            return (if (a > t) a else startOf(seed, k + 1, period, salt, len)) - t
        }
        return when (state) {
            OrbState.Idle -> if (light) next(blinkPeriod(seed), 2, 0.6f) else minOf(next(blinkPeriod(seed), 2, 0.6f), next(glancePeriod(seed), 6, 0.8f), next(fidgetPeriod(seed), 8, 1.2f))
            OrbState.Listening -> next(blinkPeriod(seed), 2, 0.6f)
            else -> 2f
        }
    }
}

/** Kaydırma sırasında botlar durur: kareler listeye kalır. Uygulamanın köküne bir kez bağlanır. */
object OrbPause : NestedScrollConnection {
    @Volatile private var until = 0L
    val active: Boolean get() = SystemClock.uptimeMillis() < until

    override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset {
        if (available != Offset.Zero) until = SystemClock.uptimeMillis() + 140L
        return Offset.Zero
    }
}
