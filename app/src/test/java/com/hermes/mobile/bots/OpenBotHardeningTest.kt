package com.hermes.mobile.bots

import com.hermes.mobile.data.bots.OpenBotCheckpoint
import com.hermes.mobile.data.bots.OpenBotPolicy
import com.hermes.mobile.data.bots.PhoneBot
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.file.Files

class OpenBotHardeningTest {
    private val workspaceBot = PhoneBot(
        id = "b1",
        name = "Test",
        computerUse = true,
        permissionMode = OpenBotPolicy.MODE_WORKSPACE,
    )

    @Test
    fun `OpenBotPolicy blocks destructive shell commands before network call regardless of mode`() {
        val fullBot = workspaceBot.copy(permissionMode = OpenBotPolicy.MODE_FULL)
        val d1 = OpenBotPolicy.checkBeforeExecute(fullBot, "computer_use", """{"target":"mac","action":"shell","command":"hermes update"}""")
        assertTrue(d1 is OpenBotPolicy.Decision.Deny)

        val d2 = OpenBotPolicy.checkBeforeExecute(fullBot, "computer_use", """{"target":"win11","action":"shell","command":"rm -rf /"}""")
        assertTrue(d2 is OpenBotPolicy.Decision.Deny)
    }

    @Test
    fun `OpenBotPolicy enforces reversibility axis across permission modes`() {
        assertEquals(
            OpenBotPolicy.Reversibility.Reversible,
            OpenBotPolicy.classify("computer_use", """{"target":"win11","action":"status"}"""),
        )
        assertEquals(
            OpenBotPolicy.Reversibility.Irreversible,
            OpenBotPolicy.classify("computer_use", """{"target":"win11","action":"shell","command":"echo hi"}"""),
        )
        assertTrue(
            OpenBotPolicy.checkBeforeExecute(workspaceBot, "computer_use", """{"target":"win11","action":"status"}""") is OpenBotPolicy.Decision.Allow,
        )
        assertTrue(
            OpenBotPolicy.checkBeforeExecute(workspaceBot, "computer_use", """{"target":"win11","action":"shell","command":"echo hi"}""") is OpenBotPolicy.Decision.RequireApproval,
        )
        assertTrue(
            OpenBotPolicy.checkBeforeExecute(workspaceBot.copy(permissionMode = OpenBotPolicy.MODE_FULL), "computer_use", """{"target":"win11","action":"shell","command":"echo hi"}""") is OpenBotPolicy.Decision.Allow,
        )
        val askFirstBot = workspaceBot.copy(permissionMode = OpenBotPolicy.MODE_ASK_FIRST)
        assertTrue(
            OpenBotPolicy.checkBeforeExecute(askFirstBot, "memory_delete", """{"query":"old"}""") is OpenBotPolicy.Decision.RequireApproval,
        )
    }

    @Test
    fun `OpenBotCheckpoint saves resumes fresh state and expires stale checkpoints`() {
        val dir = Files.createTempDirectory("ob-ckpt").toFile()
        try {
            val now = 1_000_000L
            OpenBotCheckpoint.save(
                dir,
                OpenBotCheckpoint.State("cid-1", "b1", "araştır", now, listOf("README okundu: MIT")),
            )
            val fresh = OpenBotCheckpoint.loadFresh(dir, "cid-1", "b1", "araştır", now + 60_000L)
            assertNotNull(fresh)
            assertTrue(OpenBotCheckpoint.formatResumeBlock(fresh!!).contains("README okundu: MIT"))

            // Kısa ve aynı görev devam eder; başka kısa mesaj veya bot/sohbet checkpoint'i kullanamaz.
            assertNull(OpenBotCheckpoint.loadFresh(dir, "cid-1", "b1", "selam", now + 60_000L))
            assertNull(OpenBotCheckpoint.loadFresh(dir, "cid-1", "b2", "araştır", now + 60_000L))
            assertNull(OpenBotCheckpoint.loadFresh(dir, "cid-2", "b1", "araştır", now + 60_000L))
            assertNull(OpenBotCheckpoint.loadFresh(dir, "cid-1", "b1", "araştır", now - 1L))

            // 31 dakika sonra bayat checkpoint otomatik temizlenir.
            val stale = OpenBotCheckpoint.loadFresh(dir, "cid-1", "b1", "araştır", now + 31 * 60_000L)
            assertNull(stale)
            assertTrue(!OpenBotCheckpoint.file(dir, "cid-1").exists())

            OpenBotCheckpoint.file(dir, "cid-1").writeText("{broken", Charsets.UTF_8)
            assertNull(OpenBotCheckpoint.loadFresh(dir, "cid-1", "b1", "araştır", now + 60_000L))
            assertTrue(!OpenBotCheckpoint.file(dir, "cid-1").exists())
        } finally {
            dir.deleteRecursively()
        }
    }
}
