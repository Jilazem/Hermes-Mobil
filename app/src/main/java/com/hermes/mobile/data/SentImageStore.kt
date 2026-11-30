package com.hermes.mobile.data

import java.io.File
import java.security.MessageDigest

/**
 * Photos the user sent, kept on the phone so they reappear when a conversation is reloaded.
 *
 * The gateway does not tie a sent photo to the stored user message (the message row holds only
 * the text; the image sits in a server cache), so after a reload the photo would be gone. A
 * downscaled JPEG copy is filed under the conversation's ids and the message text, and is put
 * back above that message when the history is restored. App-private storage only; nothing
 * leaves the phone. Copies older than [MAX_AGE_MS] are pruned on every save.
 */
object SentImageStore {
    const val MAX_AGE_MS = 90L * 24 * 60 * 60 * 1000
    private const val DIR = "sent-images"

    private fun sha(value: String): String =
        MessageDigest.getInstance("SHA-256").digest(value.toByteArray()).joinToString("") { "%02x".format(it) }.take(32)

    /** The key a user message is filed under; the same normalisation on save and on restore. */
    fun textKey(text: String): String? = text.trim().takeIf { it.isNotEmpty() }?.let(::sha)

    private fun sessionDir(root: File, sessionId: String) = File(File(root, DIR), sha(sessionId))

    /** Files [jpegs] under every id in [sessionIds] for the message [text]. Blank text is not filed. */
    fun save(root: File, sessionIds: Collection<String>, text: String, jpegs: List<ByteArray>, now: Long = System.currentTimeMillis()) {
        val key = textKey(text) ?: return
        if (jpegs.isEmpty()) return
        prune(root, now)
        sessionIds.filter { it.isNotBlank() }.distinct().forEach { id ->
            val dir = sessionDir(root, id).apply { mkdirs() }
            jpegs.forEachIndexed { i, bytes -> File(dir, "$key-$i.jpg").writeBytes(bytes) }
        }
    }

    /** The saved photos for [text] in the first of [sessionIds] that has any, in sending order. */
    fun lookup(root: File, sessionIds: Collection<String>, text: String): List<File> {
        val key = textKey(text) ?: return emptyList()
        for (id in sessionIds.filter { it.isNotBlank() }.distinct()) {
            val files = sessionDir(root, id).listFiles { f -> f.name.startsWith("$key-") && f.name.endsWith(".jpg") }
                ?.sortedBy { it.name.substringAfterLast('-').substringBefore('.').toIntOrNull() ?: 0 }
                .orEmpty()
            if (files.isNotEmpty()) return files
        }
        return emptyList()
    }

    fun prune(root: File, now: Long = System.currentTimeMillis()) {
        File(root, DIR).listFiles()?.forEach { dir ->
            dir.listFiles()?.filter { now - it.lastModified() > MAX_AGE_MS }?.forEach { it.delete() }
            if (dir.listFiles().isNullOrEmpty()) dir.delete()
        }
    }
}
