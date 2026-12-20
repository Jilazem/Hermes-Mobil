package com.hermes.mobile

import com.hermes.mobile.data.HermesSession
import com.hermes.mobile.data.SessionFlags
import com.hermes.mobile.data.SessionMessage
import com.hermes.mobile.data.StagedIncomingItem
import com.hermes.mobile.ui.SmartSessionTitle
import com.hermes.mobile.ui.meaningfulPreview
import com.hermes.mobile.ui.readableTitle
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SmartTitleAndUniversalShareTargetTest {

    @Test
    fun `cryptic raw URL session title is humanized into readable domain and topic`() {
        val s = HermesSession(
            id = "sess_url_1",
            serverTitle = "https://hermesagent.com/docs/user-guide/features…",
            preview = "https://hermesagent.com/docs/user-guide/features",
        )
        val resolved = readableTitle(s, SessionFlags(), emptyMap())
        assertFalse("Raw https:// must not remain as session title: $resolved", resolved.startsWith("http"))
        assertTrue("Expected Hermes Docs topic, got: $resolved", resolved.contains("Hermes Docs"))
        assertTrue("Expected Turkish section name, got: $resolved", resolved.contains("Özellikler"))
    }

    @Test
    fun `URL session title prefers real user prompt from preview when available`() {
        val s = HermesSession(
            id = "sess_url_2",
            serverTitle = "https://github.com/Jilazem/Hermes-Mobil/pull/42",
            preview = "https://github.com/Jilazem/Hermes-Mobil/pull/42\nBu PR'daki bellek sızıntısını incele",
        )
        val resolved = readableTitle(s, SessionFlags(), emptyMap())
        assertEquals("Bu PR'daki bellek sızıntısını incele", resolved)
    }

    @Test
    fun `inline image path and attachment folder plumbing are stripped from title and preview`() {
        val rawPreview = """
            📂 Gönderilen Dosya Klasörü: /Users/gokhanuzman/.hermes/mobile_uploads/sohbet_dosyalari (2 dosya)
            Ek dosya: Bilirkisi_Raporu.udf (İmzalı UYAP UDF · Esas: 2026/312) → @file:/Users/gokhanuzman/.hermes/mobile_uploads/Bilirkisi_Raporu.udf
            Ai izlerini yok et ve adli dili düzelt @image:/Users/gokhanuzman/HERMES-DAHILI/hermes-img.png
        """.trimIndent()

        val cleanPrev = meaningfulPreview(rawPreview)
        assertFalse("Preview must not contain folder plumbing: $cleanPrev", cleanPrev.contains("Gönderilen Dosya Klasörü"))
        assertFalse("Preview must not contain @image path: $cleanPrev", cleanPrev.contains("@image:"))
        assertEquals("Ai izlerini yok et ve adli dili düzelt", cleanPrev)

        val s = HermesSession(
            id = "sess_plumbing_1",
            serverTitle = "📂 Gönderilen Dosya Klasörü: /Users/gokhanuzman/.hermes/mobile_uploads/sohbet",
            preview = rawPreview,
        )
        assertEquals("Ai izlerini yok et ve adli dili düzelt", readableTitle(s, SessionFlags(), emptyMap()))
    }

    @Test
    fun `server English archive stub and raw WhatsApp filenames become readable Turkish titles`() {
        val archiveSession = HermesSession(
            id = "sess_rar_1",
            serverTitle = "Archive file 21.10.2026.rar",
            preview = "",
        )
        val archiveTitle = readableTitle(archiveSession, SessionFlags(), emptyMap())
        assertEquals("📦 Arşiv · 21.10.2026.rar", archiveTitle)

        val waImageSession = HermesSession(
            id = "sess_img_1",
            serverTitle = "IMG-20261220-WA0014.jpg",
            preview = "",
        )
        val waTitle = readableTitle(waImageSession, SessionFlags(), emptyMap())
        assertTrue("Expected Turkish photo title with date, got: $waTitle", waTitle.contains("Fotoğraf") && waTitle.contains("20.12.2026"))

        val manualRenamed = readableTitle(
            waImageSession,
            SessionFlags(renames = mapOf("sess_img_1" to "Korkuteli Keşif Fotoğrafları")),
            emptyMap(),
        )
        assertEquals("Korkuteli Keşif Fotoğrafları", manualRenamed)
    }

    @Test
    fun `incoming share suggests meaningful editable titles for images, UYAP UDFs, PDFs and multi-file batches`() {
        val singleImage = listOf(
            StagedIncomingItem(
                stagedPath = "/tmp/IMG-20261220-WA0009.jpg",
                displayName = "IMG-20261220-WA0009.jpg",
                mimeType = "image/jpeg",
                sizeBytes = 240_000L,
                isVisionImage = true,
            )
        )
        val imgSuggested = SmartSessionTitle.suggestTitleForIncomingShare(singleImage, sharedText = null)
        assertTrue("Image share should get clean Turkish photo title: $imgSuggested", imgSuggested.contains("Fotoğraf"))
        assertFalse("Raw WA filename must not leak as suggested title: $imgSuggested", imgSuggested.contains("WA0009"))

        val imgWithNote = SmartSessionTitle.suggestTitleForIncomingShare(
            singleImage,
            sharedText = "Tapu krokisindeki parsel sınırlarını çıkar",
        )
        assertEquals("Tapu krokisindeki parsel sınırlarını çıkar", imgWithNote)

        val uyapDoc = listOf(
            StagedIncomingItem(
                stagedPath = "/tmp/DOC-20261210-WA0099.udf",
                displayName = "DOC-20261210-WA0099.udf",
                mimeType = "application/udf",
                sizeBytes = 84_000L,
                isVisionImage = false,
                contextHint = "İmzalı UYAP UDF · Esas: 2026/418",
            )
        )
        assertEquals("⚖️ 2026/418 E. UYAP Evrakı", SmartSessionTitle.suggestTitleForIncomingShare(uyapDoc, null))

        val namedPdf = listOf(
            StagedIncomingItem(
                stagedPath = "/tmp/Antalya_Muratpasa_Kira_Emsal_Listesi.pdf",
                displayName = "Antalya_Muratpasa_Kira_Emsal_Listesi.pdf",
                mimeType = "application/pdf",
                sizeBytes = 512_000L,
                isVisionImage = false,
            )
        )
        val pdfSuggested = SmartSessionTitle.suggestTitleForIncomingShare(namedPdf, null)
        assertTrue("Named PDF should preserve readable stem: $pdfSuggested", pdfSuggested.contains("Antalya Muratpasa Kira Emsal Listesi"))

        val multiImages = listOf(
            singleImage.first(),
            singleImage.first().copy(displayName = "IMG-20261220-WA0010.jpg"),
            singleImage.first().copy(displayName = "IMG-20261220-WA0011.jpg"),
        )
        val batchSuggested = SmartSessionTitle.suggestTitleForIncomingShare(multiImages, null)
        assertTrue("Multi-image batch title expected: $batchSuggested", batchSuggested.startsWith("🖼 3 Görsel İncelemesi"))
    }

    @Test
    fun `summarizeTitleFromMessages derives clean topic from user prompt or assistant heading`() {
        val urlOnlyUserThenHeading = listOf(
            SessionMessage(role = "user", content = "https://hermesagent.com/docs/user-guide/features"),
            SessionMessage(role = "assistant", content = "# Hermes Ajan Özellikleri ve Mimari Özeti\n\nBu belgede tüm yetenekler özetlenmiştir."),
        )
        val derivedFromHeading = SmartSessionTitle.summarizeTitleFromMessages(urlOnlyUserThenHeading)
        assertTrue(
            "Expected assistant heading summary when user only pasted a URL, got: $derivedFromHeading",
            derivedFromHeading.startsWith("Hermes Ajan Özellikleri"),
        )

        val fileAttachmentThenQuestion = listOf(
            SessionMessage(
                role = "user",
                content = "📂 Gönderilen Dosya Klasörü: /Users/test/.hermes/mobile_uploads/x (1 dosya)\n" +
                    "Ek dosya: rapor.udf → @file:/Users/test/rapor.udf\n\n" +
                    "Kök rapordaki %25 kira artış tavanını kontrol et",
            ),
            SessionMessage(role = "assistant", content = "İnceleme tamamlandı."),
        )
        assertEquals(
            "Kök rapordaki %25 kira artış tavanını kontrol et",
            SmartSessionTitle.summarizeTitleFromMessages(fileAttachmentThenQuestion),
        )
    }
}
