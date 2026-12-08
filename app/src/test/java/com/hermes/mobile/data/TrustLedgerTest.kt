package com.hermes.mobile.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.assertFalse
import org.junit.Test
import java.io.File

class TrustLedgerTest {

    private fun tempLedgerFile(): File =
        File.createTempFile("trust-ledger-test", ".jsonl").apply { deleteOnExit() }

    @Test
    fun zincirDogrulanabilir(): Unit {
        val ledger = TrustLedger()
        ledger.record(actor = "agent", action = "open_app", target = "com.example", decision = "ALLOW")
        ledger.record(actor = "agent", action = "tap", target = "buton: Gonder", decision = "REQUIRE_CONFIRMATION")
        ledger.record(actor = "user", action = "confirm", target = "buton: Gonder", decision = "ALLOW")

        val result = ledger.verifyChain()
        assertTrue(result.valid)
        assertNull(result.brokenIndex)
        assertEquals(3, result.entriesChecked)
    }

    @Test
    fun hashZinciriBirbirineBagli(): Unit {
        val ledger = TrustLedger()
        val first = ledger.record(actor = "a", action = "act1", target = "t1", decision = "ALLOW", timestampMs = 1000L)
        val second = ledger.record(actor = "a", action = "act2", target = "t2", decision = "BLOCK", timestampMs = 2000L)
        val third = ledger.record(actor = "a", action = "act3", target = "t3", decision = "ALLOW", timestampMs = 3000L)

        assertEquals(TrustLedger.GENESIS_HASH, first.prevHash)
        assertEquals(first.entryHash, second.prevHash)
        assertEquals(second.entryHash, third.prevHash)
        assertNotEquals(first.entryHash, second.entryHash)
    }

    @Test
    fun kayitDosyayaKaliciYazilirVeDogrulanir(): Unit {
        val file = tempLedgerFile()
        val ledger = TrustLedger(file)
        ledger.record(actor = "agent", action = "open_app", target = "com.example", decision = "ALLOW", timestampMs = 42L)
        ledger.record(actor = "agent", action = "send", target = "whatsapp", decision = "REQUIRE_CONFIRMATION", timestampMs = 43L)

        assertTrue(file.exists())
        assertEquals(2, file.readLines().count { it.isNotBlank() })

        // Dosyadan yeniden yükleyerek doğrulama
        val reloaded = TrustLedger(file)
        val result = reloaded.verifyChain()
        assertTrue(result.valid)
        assertEquals(2, result.entriesChecked)
        assertEquals(2, reloaded.size())
    }

    @Test
    fun satirTahrifatiTespitEdilir(): Unit {
        val file = tempLedgerFile()
        val ledger = TrustLedger(file)
        ledger.record(actor = "agent", action = "open_app", target = "com.example", decision = "ALLOW", timestampMs = 1000L)
        ledger.record(actor = "agent", action = "tap", target = "buton: Sil", decision = "REQUIRE_CONFIRMATION", timestampMs = 2000L)
        ledger.record(actor = "user", action = "confirm", target = "buton: Sil", decision = "ALLOW", timestampMs = 3000L)

        // Ortadaki satırı tahrif et: karar alanını değiştir, hash'i olduğu gibi bırak
        val lines = file.readLines().filter { it.isNotBlank() }.toMutableList()
        lines[1] = lines[1].replace("REQUIRE_CONFIRMATION", "ALLOW              ")
        file.writeText(lines.joinToString("\n") + "\n")

        val result = TrustLedger(file).verifyChain()
        assertFalse(result.valid)
        assertEquals(1, result.brokenIndex)
    }

    @Test
    fun aradanSatirSilinirseZincirKopar(): Unit {
        val file = tempLedgerFile()
        val ledger = TrustLedger(file)
        ledger.record(actor = "agent", action = "open_app", target = "t1", decision = "ALLOW", timestampMs = 1000L)
        ledger.record(actor = "agent", action = "tap", target = "t2", decision = "ALLOW", timestampMs = 2000L)
        ledger.record(actor = "agent", action = "send", target = "t3", decision = "ALLOW", timestampMs = 3000L)

        // Ortadaki satırı sil
        val lines = file.readLines().filter { it.isNotBlank() }.toMutableList()
        lines.removeAt(1)
        file.writeText(lines.joinToString("\n") + "\n")

        val result = TrustLedger(file).verifyChain()
        assertFalse(result.valid)
        assertEquals(1, result.brokenIndex)
    }

    @Test
    fun ilkSatirTahrifEdilirseEnBastaYakalanir(): Unit {
        val file = tempLedgerFile()
        val ledger = TrustLedger(file)
        ledger.record(actor = "agent", action = "open_app", target = "t1", decision = "ALLOW", timestampMs = 1000L)
        ledger.record(actor = "agent", action = "tap", target = "t2", decision = "ALLOW", timestampMs = 2000L)

        val lines = file.readLines().filter { it.isNotBlank() }.toMutableList()
        lines[0] = lines[0].replace("open_app", "open_doc")
        file.writeText(lines.joinToString("\n") + "\n")

        val result = TrustLedger(file).verifyChain()
        assertFalse(result.valid)
        assertEquals(0, result.brokenIndex)
    }

    @Test
    fun bosDefterGecerlidir(): Unit {
        val result = TrustLedger().verifyChain()
        assertTrue(result.valid)
        assertEquals(0, result.entriesChecked)
    }

    @Test
    fun bellekIcindenDogrulamaCalisir(): Unit {
        val ledger = TrustLedger()
        repeat(5) { i ->
            ledger.record(actor = "agent", action = "act$i", target = "t$i", decision = "ALLOW", timestampMs = 1000L + i)
        }
        assertTrue(ledger.verifyChain().valid)
        assertEquals(5, ledger.size())
    }

    @Test
    fun sha256BilinenVektorleUyumlu(): Unit {
        // SHA-256("") = e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855
        assertEquals(
            "e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855",
            TrustLedger.sha256Hex(""),
        )
    }

    @Test
    fun farkliGirdiFarkliHash(): Unit {
        assertNotEquals(
            TrustLedger.computeEntryHash(TrustLedger.GENESIS_HASH, 1L, "a", "b", "c", "d"),
            TrustLedger.computeEntryHash(TrustLedger.GENESIS_HASH, 2L, "a", "b", "c", "d"),
        )
    }
}
