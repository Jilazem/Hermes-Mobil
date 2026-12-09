package com.hermes.mobile.data

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Oturum sızması regresyon testleri (v9):
 * - Akış/Yeni Sohbet'ten gelen `requireFreshSession=true` mesajı ASLA mevcut bir
 *   dava/rapor oturumuna boşaltılamaz.
 * - Oturum nesli (`generation`) değişmişse kuyruktaki mesaj farklı sohbete sızamaz.
 * - `startNewChatAndSend` ile açılan oturum eski oturum kimliğiyle çakışıyorsa reddedilir.
 */
class SessionSendGuardTest {

    @Test
    fun yeniOturumIsteyenMesajMevcutOturumaSizamaz() {
        val xDigestEntry = OutboxEntry(
            text = "Şu X hesaplarını özetle: @gokhanuzman",
            targetSessionId = null,
            requireFreshSession = true,
            generation = 5L,
        )

        // Eski 7AH-2026-526 oturumu yeniden bağlandıysa gönderim KESİNLİKLE engellenir
        assertFalse(
            SessionSendGuard.canFlushOutboxEntry(
                entry = xDigestEntry,
                currentGeneration = 5L,
                currentSessionId = "local-d609dac9",
                currentStoredSessionId = "local-d609dac9",
            )
        )

        // Yalnız nesil eşleşir VE aktif oturum boşsa yeni oturum açarak gönderilebilir
        assertTrue(
            SessionSendGuard.canFlushOutboxEntry(
                entry = xDigestEntry,
                currentGeneration = 5L,
                currentSessionId = null,
                currentStoredSessionId = null,
            )
        )
    }

    @Test
    fun farkliNesilVeyaHedefOturumMesajiEngellenir() {
        val reportEntry = OutboxEntry(
            text = "raporu revize et",
            targetSessionId = "local-d609dac9",
            requireFreshSession = false,
            generation = 3L,
        )

        // Kullanıcı başka sohbete geçti (generation arttı) -> engelle
        assertFalse(
            SessionSendGuard.canFlushOutboxEntry(
                entry = reportEntry,
                currentGeneration = 4L,
                currentSessionId = "local-d609dac9",
                currentStoredSessionId = "local-d609dac9",
            )
        )

        // Aynı nesil ama farklı oturum ID -> engelle
        assertFalse(
            SessionSendGuard.canFlushOutboxEntry(
                entry = reportEntry,
                currentGeneration = 3L,
                currentSessionId = "local-other",
                currentStoredSessionId = "local-other",
            )
        )

        // Aynı nesil ve aynı hedef oturum -> izin ver
        assertTrue(
            SessionSendGuard.canFlushOutboxEntry(
                entry = reportEntry,
                currentGeneration = 3L,
                currentSessionId = "local-d609dac9",
                currentStoredSessionId = "local-d609dac9",
            )
        )
    }

    @Test
    fun izoleYeniOturumEskiOturumKimliginiReddeder() {
        val prev = setOf("local-d609dac9")
        assertFalse(SessionSendGuard.isIsolatedFreshSession("local-d609dac9", "local-new", prev))
        assertFalse(SessionSendGuard.isIsolatedFreshSession("local-new", "local-d609dac9", prev))
        assertFalse(SessionSendGuard.isIsolatedFreshSession("", "local-new", prev))
        assertTrue(SessionSendGuard.isIsolatedFreshSession("local-new-rt", "local-new-db", prev))
    }
}
