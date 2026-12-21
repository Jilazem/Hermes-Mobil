package com.hermes.mobile.data

/**
 * Oturum yalıtım koruyucusu (v9):
 * Çevrimdışı kuyruk (`outbox`), yeniden bağlanma (`reattach`) ve "yeni sohbet + hemen gönder"
 * yarışlarında bir mesajın YANLIŞ / ESKİ oturuma (ör. açık bir bilirkişi raporu sohbetine)
 * sızmasını matematiksel olarak engeller.
 */
data class OutboxEntry(
    val text: String,
    val targetSessionId: String?,
    val requireFreshSession: Boolean,
    val generation: Long,
    val persistedId: String? = null,
)

object SessionSendGuard {

    /**
     * Kuyruktaki bir mesajın şu anki ekranda açık oturuma gönderilip gönderilemeyeceğini
     * denetler. Oturum nesli değiştiyse veya yeni-oturum isteyen bir mesaj mevcut bir
     * oturumla karşılaştıysa KESİNLİKLE `false` döner.
     */
    fun canFlushOutboxEntry(
        entry: OutboxEntry,
        currentGeneration: Long,
        currentSessionId: String?,
        currentStoredSessionId: String?,
    ): Boolean {
        if (entry.generation != currentGeneration) return false
        if (entry.requireFreshSession) {
            return currentSessionId.isNullOrBlank() && currentStoredSessionId.isNullOrBlank()
        }
        val expected = entry.targetSessionId?.takeIf { it.isNotBlank() } ?: return true
        return currentSessionId == expected || currentStoredSessionId == expected
    }

    /**
     * `startNewChatAndSend` ile açılan yeni oturum kimliklerinin önceki oturumla
     * kesinlikle çakışmadığını doğrular.
     */
    fun isIsolatedFreshSession(
        newRuntimeId: String,
        newStoredId: String,
        forbiddenIds: Set<String>,
    ): Boolean {
        if (newRuntimeId.isBlank() || newStoredId.isBlank()) return false
        return newRuntimeId !in forbiddenIds && newStoredId !in forbiddenIds
    }
}
