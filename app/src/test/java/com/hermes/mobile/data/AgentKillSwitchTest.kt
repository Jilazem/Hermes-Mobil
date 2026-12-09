package com.hermes.mobile.data

import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.assertThrows
import org.junit.Assert.assertNull
import org.junit.Test

class AgentKillSwitchTest {

    // ── Ses kısma çift basış ──────────────────────────────────────────

    @Test
    fun ciftSesKisia600msPenceresindeTetikler(): Unit {
        val killSwitch = AgentKillSwitch()
        assertFalse(killSwitch.onVolumeDownKey(1_000L))
        assertTrue(killSwitch.onVolumeDownKey(1_500L))
        assertTrue(killSwitch.isTripped)
        val state = killSwitch.state.value
        assertEquals(KillSwitchSource.VOLUME_DOWN_DOUBLE_TAP, state.source)
        assertEquals(1_500L, state.trippedAtMs)
    }

    @Test
    fun tekBasistaTetiklemez(): Unit {
        val killSwitch = AgentKillSwitch()
        assertFalse(killSwitch.onVolumeDownKey(1_000L))
        assertFalse(killSwitch.isTripped)
        assertNull(killSwitch.state.value.source)
    }

    @Test
    fun pencereDisiIkinciBasisTetiklemez(): Unit {
        val killSwitch = AgentKillSwitch()
        assertFalse(killSwitch.onVolumeDownKey(1_000L))
        // 700 ms sonra — 600 ms penceresinin dışında kalır
        assertFalse(killSwitch.onVolumeDownKey(1_700L))
        assertFalse(killSwitch.isTripped)
    }

    @Test
    fun stateFlowDanaGuncelDurumYayinlanir(): Unit = runBlocking {
        val killSwitch = AgentKillSwitch()
        killSwitch.onVolumeDownKey(10_000L)
        assertFalse(killSwitch.state.first().tripped)
        killSwitch.onVolumeDownKey(10_400L)
        assertTrue(killSwitch.state.first().tripped)
    }

    // ── Sesli komutlar ────────────────────────────────────────────────

    @Test
    fun turkceAcilKomutlarTetikler(): Unit {
        for (text in listOf("dur", "durdur", "Lütfen iptal et", "DUR", "Durdur şunu")) {
            val killSwitch = AgentKillSwitch()
            assertTrue("beklenmedik: $text", killSwitch.onVoiceTranscript(text))
            assertTrue(killSwitch.isTripped)
            assertEquals(KillSwitchSource.VOICE_COMMAND, killSwitch.state.value.source)
        }
    }

    @Test
    fun ingilizceAcilKomutlarTetikler(): Unit {
        for (text in listOf("stop", "abort", "kill switch", "STOP NOW", "Please abort the task")) {
            val killSwitch = AgentKillSwitch()
            assertTrue("beklenmedik: $text", killSwitch.onVoiceTranscript(text))
            assertTrue(killSwitch.isTripped)
        }
    }

    @Test
    fun ilgisizMetinTetiklemez(): Unit {
        val killSwitch = AgentKillSwitch()
        assertFalse(killSwitch.onVoiceTranscript("merhaba dünya"))
        assertFalse(killSwitch.onVoiceTranscript("durum nedir")) // "dur" kelime sınırı dışı
        assertFalse(killSwitch.isTripped)
    }

    // ── trip / reset / assertNotTripped ───────────────────────────────

    @Test
    fun tripAcikKaynakVeSebepKaydeder(): Unit {
        val killSwitch = AgentKillSwitch()
        assertTrue(killSwitch.trip(KillSwitchSource.UI_BUTTON, "Kullanıcı durdurdu", 1234L))
        val state = killSwitch.state.value
        assertEquals("Kullanıcı durdurdu", state.reason)
        assertEquals(KillSwitchSource.UI_BUTTON, state.source)
        assertEquals(1234L, state.trippedAtMs)
    }

    @Test
    fun resetTetikDurumunuTemizler(): Unit {
        val killSwitch = AgentKillSwitch()
        killSwitch.trip(KillSwitchSource.SAFETY_GATE, "kapı engelledi")
        assertTrue(killSwitch.isTripped)
        killSwitch.reset()
        assertFalse(killSwitch.isTripped)
        val state = killSwitch.state.value
        assertFalse(state.tripped)
        assertNull(state.source)
        assertNull(state.reason)
        assertNull(state.trippedAtMs)
        // Reset sonrası yeni çift basış yine tetikleyebilmeli
        assertFalse(killSwitch.onVolumeDownKey(5_000L))
        assertTrue(killSwitch.onVolumeDownKey(5_300L))
    }

    @Test
    fun assertNotTrippedTetikliykenFirlatir(): Unit {
        val killSwitch = AgentKillSwitch()
        killSwitch.assertNotTripped() // tetikli değil — sessiz döner
        killSwitch.trip(KillSwitchSource.NOTIFICATION_ACTION, "bildirimden durduruldu")
        assertThrows(IllegalStateException::class.java) { killSwitch.assertNotTripped() }
    }

    @Test
    fun ikinciTripIlkTetikKaydınıKorur(): Unit {
        val killSwitch = AgentKillSwitch()
        killSwitch.trip(KillSwitchSource.VOICE_COMMAND, "ilk", 100L)
        assertFalse(killSwitch.trip(KillSwitchSource.UI_BUTTON, "ikinci", 200L))
        assertEquals("ilk", killSwitch.state.value.reason)
        assertEquals(100L, killSwitch.state.value.trippedAtMs)
    }

    // ── Thread-safety ─────────────────────────────────────────────────

    @Test
    fun esZamanliBasislarGuvenlidir(): Unit {
        val killSwitch = AgentKillSwitch()
        val errors = java.util.concurrent.ConcurrentLinkedQueue<Throwable>()
        val threads = (1..20).map { t ->
            Thread {
                try {
                    // Tümü aynı 600 ms penceresi içinde basar
                    repeat(5) { killSwitch.onVolumeDownKey(1_000L + t) }
                } catch (e: Throwable) {
                    errors.add(e)
                }
            }.apply { start() }
        }
        threads.forEach { it.join() }
        assertTrue("thread hataları: $errors", errors.isEmpty())
        assertTrue(killSwitch.isTripped)
    }

    @Test
    fun esZamanliTripCagriTekTetikKaydeder(): Unit {
        val killSwitch = AgentKillSwitch()
        val threads = (1..16).map { t ->
            Thread { killSwitch.trip(KillSwitchSource.values()[t % KillSwitchSource.values().size], "eşzamanlı-$t") }
                .apply { start() }
        }
        threads.forEach { it.join() }
        assertTrue(killSwitch.isTripped)
    }

    // ── Erişilebilirlik onKeyEvent donanım filtresi ───────────────────

    @Test
    fun donanimTusBasiliTutmaTekrarlariYanlisliklaTetiklemez() {
        val ks = AgentKillSwitch()
        assertFalse(ks.onHardwareKeyEvent(AgentKillSwitch.KEYCODE_VOLUME_DOWN, AgentKillSwitch.KEY_ACTION_DOWN, repeatCount = 0, nowMs = 1_000L))
        // Sesi kısmak için basılı tutma repeatCount >= 1 üretir — tetiklememeli!
        assertFalse(ks.onHardwareKeyEvent(AgentKillSwitch.KEYCODE_VOLUME_DOWN, AgentKillSwitch.KEY_ACTION_DOWN, repeatCount = 1, nowMs = 1_100L))
        assertFalse(ks.onHardwareKeyEvent(AgentKillSwitch.KEYCODE_VOLUME_DOWN, AgentKillSwitch.KEY_ACTION_DOWN, repeatCount = 2, nowMs = 1_200L))
        // ACTION_UP (1) ve farklı tuşlar (24 = VOLUME_UP) tetiklememeli
        assertFalse(ks.onHardwareKeyEvent(AgentKillSwitch.KEYCODE_VOLUME_DOWN, action = 1, repeatCount = 0, nowMs = 1_250L))
        assertFalse(ks.onHardwareKeyEvent(keyCode = 24, action = AgentKillSwitch.KEY_ACTION_DOWN, repeatCount = 0, nowMs = 1_300L))
        assertFalse(ks.isTripped)
        // 600 ms penceresi içinde ikinci gerçek ACTION_DOWN (repeatCount=0) tetiklemeli
        assertTrue(ks.onHardwareKeyEvent(AgentKillSwitch.KEYCODE_VOLUME_DOWN, AgentKillSwitch.KEY_ACTION_DOWN, repeatCount = 0, nowMs = 1_450L))
        assertTrue(ks.isTripped)
        assertEquals(KillSwitchSource.VOLUME_DOWN_DOUBLE_TAP, ks.state.value.source)
    }
}
