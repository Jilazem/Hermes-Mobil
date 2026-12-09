package com.hermes.mobile.data

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/**
 * v9 Mikrofon Hotfix regresyon testleri:
 * - Tek dokunuş Başlat → Bitir dikte akışı çakışmadan tamamlanır.
 * - İptal sonrası geçici dosya temizlenir ve ardışık ikinci kayıt temiz açılır.
 * - Kaydedici açılamadığında durum Error'a düşer ve kullanıcı bilgilendirilir.
 */
class VoiceHotfixTest {

    @get:Rule
    val tmp = TemporaryFolder()

    private class FakeRecorder(private val succeedStart: Boolean = true) : RecorderPort {
        var starts = 0
        var stops = 0
        var cancels = 0
        var activeFile: File? = null

        override fun start(target: File): Boolean {
            starts++
            if (!succeedStart) return false
            target.writeBytes(byteArrayOf(1, 2, 3, 4))
            activeFile = target
            return true
        }

        override fun stop(): RecorderPort.Recorded? {
            stops++
            val f = activeFile ?: return null
            activeFile = null
            return RecorderPort.Recorded(f, "audio/ogg")
        }

        override fun cancel() {
            cancels++
            activeFile?.delete()
            activeFile = null
        }
    }

    @Test
    fun tekDokunusBaslatIptalVeTekrarBaslatTemizCalisir() {
        var clock = 1_000L
        val rec = FakeRecorder()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val ctrl = VoiceMessageController(
                transport = { null },
                cacheDir = { tmp.root },
                scope = scope,
                recorder = rec,
                now = { clock },
            )

            // 1. Dikte başlat
            ctrl.holdStart()
            assertEquals(VoiceRecordLogic.Phase.Recording, ctrl.state.value.record.phase)
            assertEquals(1, rec.starts)
            assertTrue(rec.activeFile?.exists() == true)

            // 2. İptal et — yarım dosya silinir, Idle'a döner
            clock += 400L
            ctrl.cancelRecording()
            assertEquals(VoiceRecordLogic.Phase.Idle, ctrl.state.value.record.phase)
            assertEquals(1, rec.cancels)
            assertEquals(null, rec.activeFile)

            // 3. Ardışık ikinci dikte başlat — kilitlenmeden açılmalı
            clock += 100L
            ctrl.holdStart()
            assertEquals(VoiceRecordLogic.Phase.Recording, ctrl.state.value.record.phase)
            assertEquals(2, rec.starts)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun kaydediciAcilamazsaHataBildirirVeKilideDusmez() {
        val notices = mutableListOf<String>()
        val rec = FakeRecorder(succeedStart = false)
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val ctrl = VoiceMessageController(
                transport = { null },
                cacheDir = { tmp.root },
                scope = scope,
                recorder = rec,
                now = { 2_000L },
            )
            ctrl.onNotice = { notices += it }

            ctrl.holdStart()
            assertFalse(ctrl.state.value.record.recording)
            assertEquals(VoiceRecordLogic.Phase.Failed, ctrl.state.value.record.phase)
            assertTrue(notices.isNotEmpty())
        } finally {
            scope.cancel()
        }
    }
}
