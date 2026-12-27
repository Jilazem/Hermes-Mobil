package com.hermes.mobile

import com.hermes.mobile.ui.bots.OrbMotion
import com.hermes.mobile.ui.bots.OrbPose
import com.hermes.mobile.ui.bots.OrbState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

/** Botların küçük hareketleri: ritimler ayrı, abartısız ve pil dostu. */
class OrbMotionTest {
    private val seeds = listOf("piko", "mirmir", "citir", "kalem", "terazi", "pusula").map { it.hashCode() }
    private fun times(sec: Int, step: Float = 0.02f) = generateSequence(0f) { it + step }.takeWhile { it < sec }
    private fun same(a: OrbPose, b: OrbPose) = a.smile == b.smile && listOf(a.lookX - b.lookX, a.lookY - b.lookY, a.left - b.left, a.right - b.right, a.tilt - b.tilt, a.hop - b.hop, a.squash - b.squash).all { abs(it) < 0.002f }
    private fun closed(p: OrbPose) = p.left < 0.3f && p.right < 0.3f

    @Test fun `ayni tohum ayni hareket`() = times(20).forEach { assertEquals(OrbMotion.pose(OrbState.Idle, it, 7), OrbMotion.pose(OrbState.Idle, it, 7)) }

    @Test fun `hepsi kirpar ama ayni anda degil`() {
        val blinks = seeds.map { s -> times(60).filter { closed(OrbMotion.pose(OrbState.Idle, it, s)) }.toSet() }
        blinks.forEach { assertTrue("${it.size}", it.size in 40..260) }
        val together = times(60).count { t -> blinks.count { t in it } >= 3 }
        assertTrue("$together", together < 15)
        assertNotEquals(OrbMotion.blinkPeriod(seeds[0]), OrbMotion.blinkPeriod(seeds[1]))
    }

    @Test fun `bakis gezer ama sinirda kalir`() {
        for (s in seeds) for (state in OrbState.entries) for (since in listOf(0.1f, 0.5f, 100f)) times(40, 0.05f).forEach { t ->
            val p = OrbMotion.pose(state, t, s, since)
            assertTrue("$state $p", abs(p.lookX) <= 1f && abs(p.lookY) <= 1f && abs(p.tilt) <= 15f && p.hop in 0f..0.12f && abs(p.squash) <= 0.1f && p.left in 0f..1f && p.right in 0f..1f)
        }
        val xs = times(60, 0.1f).map { OrbMotion.pose(OrbState.Idle, it, seeds[0]).lookX }.toList()
        assertTrue(xs.max() > 0.3f && xs.min() < -0.3f)
    }

    /** Sakin anlarda kare atlanır; atlanan hiçbir anda duruş değişmemeli, yoksa hareket takılır. */
    @Test fun `hareket olmayan anda durus sabittir`() {
        for (s in seeds) {
            var quiet = 0; var prev: Pair<Float, OrbPose>? = null
            for (t in times(90, 0.01f)) {
                val busy = OrbMotion.busy(OrbState.Idle, t, s, 100f)
                val p = OrbMotion.pose(OrbState.Idle, t, s)
                if (!busy) { quiet++; prev?.let { assertTrue("t=$t", same(it.second, p)) } }
                prev = if (busy) null else t to p
            }
            assertTrue("sakin pay ${quiet / 9000f}", quiet / 9000f > 0.55f)
        }
    }

    @Test fun `siradaki hareket kacirilmaz`() {
        for (s in seeds) for (t in times(60, 0.37f)) {
            if (OrbMotion.busy(OrbState.Idle, t, s, 100f)) continue
            val n = OrbMotion.untilNext(OrbState.Idle, t, s)
            assertTrue(n > 0f)
            assertTrue("t=$t n=$n", OrbMotion.busy(OrbState.Idle, t + n + 0.02f, s, 100f))
            assertFalse(OrbMotion.busy(OrbState.Idle, t + n * 0.9f, s, 100f))
        }
    }

    @Test fun `duruma gore tepki verir`() {
        assertTrue(OrbMotion.pose(OrbState.Happy, 5f, 1, 0.3f).hop > 0.02f)
        assertEquals(0f, OrbMotion.pose(OrbState.Happy, 5f, 1, 9f).hop, 0f)
        assertTrue((0..20).any { abs(OrbMotion.pose(OrbState.Error, 5f, 1, it * 0.03f).shake) > 0.01f })
        assertEquals(0f, OrbMotion.pose(OrbState.Error, 5f, 1, 9f).shake, 0f)
        assertTrue("dinlerken aşağıya, yazıya bakar", OrbMotion.pose(OrbState.Listening, 5f, 1).lookY > 0.4f)
        assertTrue("düşünürken yukarı bakar", OrbMotion.pose(OrbState.Thinking, 5f, 1).lookY < 0f)
    }
}
