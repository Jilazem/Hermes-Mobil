package com.hermes.mobile.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ActionSafetyGateTest {

    private val gate = ActionSafetyGate()

    // ── FLAG_SECURE → daima BLOCK ─────────────────────────────────────

    @Test
    fun guvenliYuzeyHerDurumdaEngellenir(): Unit {
        val decision = gate.evaluate(
            SafetyAction(packageName = "com.akbank.android", targetText = "Öde", isSecureSurface = true),
        )
        assertEquals(SafetyDecision.BLOCK("FLAG_SECURE korumalı ekran"), decision)
    }

    @Test
    fun guvenliYuzeyBosMetinleDeEngellenir(): Unit {
        val decision = gate.evaluate(SafetyAction(isSecureSurface = true))
        assertTrue(decision is SafetyDecision.BLOCK)
        assertEquals("FLAG_SECURE korumalı ekran", (decision as SafetyDecision.BLOCK).reason)
    }

    // ── Engelli paket listesi ─────────────────────────────────────────

    @Test
    fun engelliPaketEngellenir(): Unit {
        val decision = gate.evaluate(
            SafetyAction(packageName = "com.google.android.apps.authenticator2", targetText = "Aç"),
        )
        assertTrue(decision is SafetyDecision.BLOCK)
        assertTrue((decision as SafetyDecision.BLOCK).reason.contains("engelli"))
    }

    // ── Hassas hedef metinleri ────────────────────────────────────────

    @Test
    fun gonderButonuOnayGerektirir(): Unit {
        val decision = gate.evaluate(
            SafetyAction(packageName = "com.whatsapp", targetText = "Gönder"),
        )
        assertTrue(decision is SafetyDecision.REQUIRE_CONFIRMATION)
        assertEquals(RiskLevel.HIGH, (decision as SafetyDecision.REQUIRE_CONFIRMATION).riskLevel)
    }

    @Test
    fun odeEmriBankadaYuksekRiskOnayIster(): Unit {
        val decision = gate.evaluate(
            SafetyAction(packageName = "com.akbank.android", targetText = "ÖDE"),
        )
        assertTrue(decision is SafetyDecision.REQUIRE_CONFIRMATION)
        assertEquals(RiskLevel.HIGH, (decision as SafetyDecision.REQUIRE_CONFIRMATION).riskLevel)
    }

    @Test
    fun satınAlButonuOnayGerektirir(): Unit {
        val decision = gate.evaluate(
            SafetyAction(packageName = "com.example.shop", targetText = "Satın Al"),
        )
        assertTrue(decision is SafetyDecision.REQUIRE_CONFIRMATION)
        assertEquals(RiskLevel.MEDIUM, (decision as SafetyDecision.REQUIRE_CONFIRMATION).riskLevel)
    }

    @Test
    fun ingilizceHassasMetinlerOnayGerektirir(): Unit {
        for (text in listOf("Send", "Pay now", "Buy", "Delete", "Call", "EFT", "Havale", "Onayla")) {
            val decision = gate.evaluate(SafetyAction(packageName = "com.example.app", targetText = text))
            assertTrue("beklenen onay: $text -> $decision", decision is SafetyDecision.REQUIRE_CONFIRMATION)
        }
    }

    @Test
    fun silKaldirButonlariOnayGerektirir(): Unit {
        for (text in listOf("Sil", "Delete", "Kaldır")) {
            val decision = gate.evaluate(SafetyAction(packageName = "com.example.app", targetText = text))
            assertTrue("beklenen onay: $text", decision is SafetyDecision.REQUIRE_CONFIRMATION)
        }
    }

    @Test
    fun hassasMetinKelimeSinirindadir(): Unit {
        // "arac" "ara" değildir — kelime sınırı kuralı
        val decision = gate.evaluate(
            SafetyAction(packageName = "com.example.app", targetText = "Araçlarım"),
        )
        assertEquals(SafetyDecision.ALLOW, decision)
    }

    // ── Hassas uygulama paketleri ─────────────────────────────────────

    @Test
    fun ayarlarPaketiOnayGerektirir(): Unit {
        val decision = gate.evaluate(
            SafetyAction(packageName = "com.android.settings", targetText = ""),
        )
        assertTrue(decision is SafetyDecision.REQUIRE_CONFIRMATION)
        assertEquals(RiskLevel.HIGH, (decision as SafetyDecision.REQUIRE_CONFIRMATION).riskLevel)
        assertTrue(decision.reason.contains("Hassas uygulama"))
    }

    @Test
    fun sifreYoneticisiOnayGerektirir(): Unit {
        val decision = gate.evaluate(
            SafetyAction(packageName = "com.x8bit.bitwarden", targetText = ""),
        )
        assertTrue(decision is SafetyDecision.REQUIRE_CONFIRMATION)
    }

    // ── Varsayılan izin + genişletilebilirlik ─────────────────────────

    @Test
    fun normalAksiyonaIzinVerilir(): Unit {
        val decision = gate.evaluate(
            SafetyAction(packageName = "com.example.notes", targetText = "Ana sayfa"),
        )
        assertEquals(SafetyDecision.ALLOW, decision)
    }

    @Test
    fun onayGourunmeyenMetinIzinVerilir(): Unit {
        val decision = gate.evaluate(
            SafetyAction(packageName = "com.example.notes", targetText = "Kaydet"),
        )
        assertEquals(SafetyDecision.ALLOW, decision)
    }

    @Test
    fun listelerGenisletilebilir(): Unit {
        val extended = gate.withLists(extraSensitive = setOf("com.example.kendibankam"))
        val decision = extended.evaluate(
            SafetyAction(packageName = "com.example.kendibankam", targetText = ""),
        )
        assertTrue(decision is SafetyDecision.REQUIRE_CONFIRMATION)
        // Varsayılan kapı yeni paketi tanımıyor
        assertEquals(
            SafetyDecision.ALLOW,
            gate.evaluate(SafetyAction(packageName = "com.example.kendibankam", targetText = "")),
        )
    }

    @Test
    fun detailAlanindaDaHassasMetinYakalanir(): Unit {
        val decision = gate.evaluate(
            SafetyAction(packageName = "com.example.app", targetText = "Onay", detail = "havale 5000 TL"),
        )
        assertTrue(decision is SafetyDecision.REQUIRE_CONFIRMATION)
    }

    @Test
    fun gpayPackageNormalizasyonuCalisir(): Unit {
        val decision = gate.evaluate(
            SafetyAction(packageName = "COM.AKBANK.ANDROID", targetText = "havale"),
        )
        assertTrue(decision is SafetyDecision.REQUIRE_CONFIRMATION)
        assertEquals(RiskLevel.HIGH, (decision as SafetyDecision.REQUIRE_CONFIRMATION).riskLevel)
    }
}
