package com.hermes.mobile

import com.hermes.mobile.data.SentImageStore
import com.hermes.mobile.data.SessionMessage
import kotlinx.serialization.json.Json
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class SentImageStoreTest {
    @get:Rule val tmp = TemporaryFolder()
    private val json = Json { ignoreUnknownKeys = true }

    @Test fun photosComeBackForTheSameConversationAndText() {
        val root = tmp.root
        SentImageStore.save(root, listOf("runtime-1", "local-abc"), "Test 2. Sadece tamam yaz.", listOf(byteArrayOf(1), byteArrayOf(2)))
        // The reload may know only the durable id; trailing whitespace does not matter.
        val back = SentImageStore.lookup(root, listOf("local-abc"), "Test 2. Sadece tamam yaz.  ")
        assertEquals(2, back.size)
        assertArrayEquals(byteArrayOf(1), back[0].readBytes())
        assertArrayEquals(byteArrayOf(2), back[1].readBytes())
    }

    @Test fun otherConversationsAndTextsGetNothing() {
        val root = tmp.root
        SentImageStore.save(root, listOf("local-abc"), "tamam", listOf(byteArrayOf(1)))
        assertTrue(SentImageStore.lookup(root, listOf("local-other"), "tamam").isEmpty())
        assertTrue(SentImageStore.lookup(root, listOf("local-abc"), "başka").isEmpty())
        SentImageStore.save(root, listOf("local-abc"), "   ", listOf(byteArrayOf(9)))
        assertTrue(SentImageStore.lookup(root, listOf("local-abc"), "").isEmpty())
    }

    @Test fun oldCopiesArePruned() {
        val root = tmp.root
        SentImageStore.save(root, listOf("s"), "eski", listOf(byteArrayOf(1)))
        SentImageStore.lookup(root, listOf("s"), "eski").single().setLastModified(1_000L)
        SentImageStore.prune(root, now = 1_000L + SentImageStore.MAX_AGE_MS + 1)
        assertTrue(SentImageStore.lookup(root, listOf("s"), "eski").isEmpty())
    }

    @Test fun restoredUserMessageCarriesItsPhotoAboveTheText() {
        val messages = json.decodeFromString<List<SessionMessage>>(
            """[{"role":"user","content":"Test 2. Sadece tamam yaz."},{"role":"assistant","content":"Tamam"}]""")
        var n = 0
        val items = restoreChatHistory(messages, nextKey = { p -> "$p-${n++}" }, sentPhotos = { text ->
            if (text == "Test 2. Sadece tamam yaz.") listOf("![foto](data:image/jpeg;base64,AAAA)") else emptyList()
        })
        val user = items.filterIsInstance<ChatItem.User>().single()
        assertEquals("![foto](data:image/jpeg;base64,AAAA)\nTest 2. Sadece tamam yaz.", user.text)
        assertEquals("Tamam", items.filterIsInstance<ChatItem.Assistant>().single().text)
    }
}
