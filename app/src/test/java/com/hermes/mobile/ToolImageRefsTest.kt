package com.hermes.mobile

import com.hermes.mobile.ui.toolImageRefs
import org.junit.Assert.*
import org.junit.Test

import kotlinx.serialization.json.Json

class ToolImageRefsTest {
    private val json = Json { ignoreUnknownKeys = true }
    @Test fun visionAnalyzeArgumentsShowTheImage() {
        val args = """{"image_url": "/Users/u/hermes-home/cache/screens/page_1.png", "question": "ne var?"}"""
        assertEquals(listOf("/Users/u/hermes-home/cache/screens/page_1.png"), toolImageRefs(listOf(args)))
    }

    @Test fun webImageLinksAreKeptWholeAndNotSplitIntoPaths() {
        val out = """Görsel: https://cdn.example.com/a/b/foto.jpg?w=800, kaynak https://example.com/sayfa"""
        assertEquals(listOf("https://cdn.example.com/a/b/foto.jpg?w=800"), toolImageRefs(listOf(out)))
    }

    @Test fun escapedJsonSlashesAndDuplicatesAreHandled() {
        val a = """{"path":"\/tmp\/shot.png"}"""
        val b = """saved /tmp/shot.png"""
        assertEquals(listOf("/tmp/shot.png"), toolImageRefs(listOf(a, b)))
    }

    @Test fun liveHistoryToolRowCarriesItsArgumentsAndTheImage() {
        val payload = """{"count":1,"messages":[{"role":"tool","name":"vision_analyze","context":"Görseldeki yazıyı aynen oku.",
            "args":{"image_url":"/Users/u/hermes-home/cache/images/upload_05rys8lx.png","question":"Görseldeki yazıyı aynen oku."}}]}"""
        val m = json
            .decodeFromString<com.hermes.mobile.data.SessionHistoryResponse>(payload).messages.single().toSessionMessage()
        assertTrue(m.content!!.startsWith("Görseldeki yazıyı aynen oku."))
        assertEquals(listOf("/Users/u/hermes-home/cache/images/upload_05rys8lx.png"), toolImageRefs(listOf(m.content!!)))
    }

    @Test fun relativeAndNonImagePathsAreIgnoredAndTheListIsCapped() {
        assertTrue(toolImageRefs(listOf("kanit/blender/s12.png and /tmp/rapor.pdf")).isEmpty())
        val many = (1..9).joinToString(" ") { "/tmp/k$it.png" }
        assertEquals(4, toolImageRefs(listOf(many)).size)
    }

    @Test fun slashHeavyAndBase64OutputsFinishLinearWithoutBacktrackingFreeze() {
        // Regression for live main-thread freeze (2^N backtracking when inner segment matched '/'):
        val deepNonImage = "/" + (1..80).joinToString("/") { "seg_$it" } + "/not_an_image.txt with hint foo.png"
        val slashHeavyBase64 = "data:image/png;base64," + "iVBORw0KGgoAAAANSUhEUgAA/9j/4AAQSkZJRgABAQ/".repeat(4_000) + " tail /var/tmp/ok.webp"
        val startNs = System.nanoTime()
        val refs = toolImageRefs(listOf(deepNonImage, slashHeavyBase64))
        val elapsedMs = (System.nanoTime() - startNs) / 1_000_000
        assertEquals(listOf("/var/tmp/ok.webp"), refs)
        assertTrue("Expected linear <150ms execution, took ${elapsedMs}ms", elapsedMs < 150)
    }
}
