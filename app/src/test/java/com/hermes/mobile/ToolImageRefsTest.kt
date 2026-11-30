package com.hermes.mobile

import com.hermes.mobile.ui.toolImageRefs
import org.junit.Assert.*
import org.junit.Test

class ToolImageRefsTest {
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
        val json = """{"count":1,"messages":[{"role":"tool","name":"vision_analyze","context":"Görseldeki yazıyı aynen oku.",
            "args":{"image_url":"/Users/u/hermes-home/cache/images/upload_05rys8lx.png","question":"Görseldeki yazıyı aynen oku."}}]}"""
        val m = kotlinx.serialization.json.Json { ignoreUnknownKeys = true }
            .decodeFromString<com.hermes.mobile.data.SessionHistoryResponse>(json).messages.single().toSessionMessage()
        assertTrue(m.content!!.startsWith("Görseldeki yazıyı aynen oku."))
        assertEquals(listOf("/Users/u/hermes-home/cache/images/upload_05rys8lx.png"), toolImageRefs(listOf(m.content!!)))
    }

    @Test fun relativeAndNonImagePathsAreIgnoredAndTheListIsCapped() {
        assertTrue(toolImageRefs(listOf("kanit/blender/s12.png and /tmp/rapor.pdf")).isEmpty())
        val many = (1..9).joinToString(" ") { "/tmp/k$it.png" }
        assertEquals(4, toolImageRefs(listOf(many)).size)
    }
}
