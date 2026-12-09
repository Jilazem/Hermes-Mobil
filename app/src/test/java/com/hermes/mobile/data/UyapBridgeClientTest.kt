package com.hermes.mobile.data

import android.net.Uri
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class UyapBridgeClientTest {

    @Test
    fun pingCasesVeFilesJsonlariDogruCozulur() {
        val ping = UyapBridgeClient.parsePingJson(
            """{"ok":true,"app":"UYAP Plus","version":"2.17.3","fileCount":14,"taskCount":9,"activeTaskCount":4}"""
        )
        assertTrue(ping.connected)
        assertEquals("2.17.3", ping.version)
        assertEquals(14, ping.fileCount)
        assertEquals(4, ping.activeTaskCount)

        val cases = UyapBridgeClient.parseCasesJson(
            """[{"id":"t1","mahkeme":"Antalya 12. AH","esasNo":"2025/167","gorevTuru":"Ek Rapor","durumLabel":"Rapor Hazırlanıyor","localFolder":"2025_167_12AH","localFileCount":5}]"""
        )
        assertEquals(1, cases.size)
        assertEquals("2025/167", cases[0].esasNo)
        assertTrue(UyapBridgeClient.formatCasesForAgent(cases).contains("5 yerel evrak"))

        val files = UyapBridgeClient.parseFilesJson(
            """[{"relPath":"indirilenler/2025_167/Kesif.udf","name":"Kesif.udf","caseFolder":"2025_167","kind":"UDF","sizeBytes":20480,"mimeType":"application/vnd.uyap.udf","contentUri":"content://com.udfpro.mobil.hermesbridge/file?path=indirilenler%2F2025_167%2FKesif.udf"}]"""
        )
        assertEquals(1, files.size)
        assertTrue(UyapBridgeClient.formatFilesForAgent(files).contains("rel_path=indirilenler/2025_167/Kesif.udf"))
    }

    @Test
    fun handoffNonceTekKullanimliktirVeSadeceUyapKaynagiKabulEdilir() {
        UyapTaskHandoff.clearForTests()
        val task = UyapIncomingTask(
            taskId = "task-1",
            title = "2025/167 Ek Rapor",
            prompt = "Ekli dosyaları incele",
            esasNo = "2025/167",
            autoSend = true,
        )
        val nonce = UyapTaskHandoff.issue(task)
        assertNotNull(UyapTaskHandoff.consume(nonce))
        // İkinci tüketim kesinlikle null dönmeli (replay koruması)
        assertNull(UyapTaskHandoff.consume(nonce))
        assertNull(UyapTaskHandoff.consume("sahte-nonce"))

        assertTrue(UyapBridgeClient.isTrustedCallerReferrer("com.udfpro.mobil", null))
        assertFalse(UyapBridgeClient.isTrustedCallerReferrer("com.evil.app", null))
        assertFalse(UyapBridgeClient.isTrustedCallerReferrer(null, null))
    }
}
