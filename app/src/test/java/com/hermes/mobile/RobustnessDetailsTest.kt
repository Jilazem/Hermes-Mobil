package com.hermes.mobile

import com.hermes.mobile.data.FullControl
import com.hermes.mobile.data.WhatsAppExport
import com.hermes.mobile.ui.MdBlock
import com.hermes.mobile.ui.parseMarkdown
import com.hermes.mobile.ui.tableColumnWidths
import org.junit.Assert.*
import org.junit.Test

class RobustnessDetailsTest {
    @Test fun `report table becomes a table and text around it stays`() {
        val blocks = parseMarkdown("Özet:\n| Parsel | Değer |\n|---|---:|\n| 197/1 | 1.290.111 TL |\n| a\\|b |\n\nSonuç")
        assertEquals(MdBlock.Paragraph("Özet:"), blocks[0])
        val t = blocks[1] as MdBlock.Table
        assertEquals(listOf("Parsel", "Değer"), t.header)
        assertEquals(listOf(listOf("197/1", "1.290.111 TL"), listOf("a|b", "")), t.rows)
        assertEquals(MdBlock.Paragraph("Sonuç"), blocks[2])
        assertEquals(2, tableColumnWidths(t).size)
        assertTrue(tableColumnWidths(t).all { it in 56..240 })
    }

    @Test fun `half streamed or ordinary pipes are not tables`() {
        assertTrue(parseMarkdown("| Parsel | Değer |").single() is MdBlock.Paragraph)
        assertTrue(parseMarkdown("a | b\nc | d").none { it is MdBlock.Table })
        assertEquals(MdBlock.Rule, parseMarkdown("a\n\n---").last())
    }

    @Test fun `crowded screen keeps its tree`() {
        fun node(text: String, vararg kids: FullControl.UiNode) = FullControl.UiNode(text = text, bounds = FullControl.Bounds(0, 0, 100, 40), children = kids.toList())
        val root = node("", *Array(390) { i -> node("", node("Satır $i " + "x".repeat(60))) })
        val dump = FullControl.dump(root, "p", "a")
        assertTrue(dump.length <= FullControl.MAX_CHARS)
        assertTrue(dump.contains("\"tree\"")); assertTrue(dump.contains("Satır 20 "))
        assertTrue(dump.contains("\"truncated\":true"))
    }

    @Test fun `long archive sends the newest lines`() {
        val text = (1..5_000).joinToString("\n") { "satır $it" }
        val part = WhatsAppExport.newestPart(text)
        assertTrue(part.length <= 18_000); assertTrue(part.endsWith("satır 5000")); assertTrue(part.startsWith("satır "))
        assertEquals("kısa", WhatsAppExport.newestPart("kısa"))
    }
}
