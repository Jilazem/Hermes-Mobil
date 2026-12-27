package com.hermes.mobile.data

/**
 * Bağlantı geri geldiğinde "Düşünüyor" göstergesinin ne yapacağına karar verir.
 *
 * Eski kural son asistan mesajını bulunca turu bitmiş sayıyordu; o mesaj çoğu
 * zaman ÖNCEKİ sorunun yanıtıydı ve süren iş bitmiş görünüyordu.
 */
object TurnRecovery {

    enum class Server { Running, Idle, Unknown }

    sealed interface Decision {
        /** Tur sürüyor (ya da bilinmiyor): göstergeye dokunma, sonra yeniden bak. */
        data object KeepWaiting : Decision

        /** Tur bitmiş ve yanıtı var. */
        data class Finished(val answer: String) : Decision

        /** Sunucuda süren iş yok, bu soruya yazılmış yanıt da yok. */
        data object Stopped : Decision
    }

    /** [rows] boş liste olabilir (oturum bellekte değil = boşta); alınamadıysa `null`. */
    fun server(rows: List<LiveSession>?, ids: Set<String>): Server {
        if (rows == null) return Server.Unknown
        val row = rows.firstOrNull { it.id in ids || it.dbId in ids } ?: return Server.Idle
        return if (row.status.isBlank() || row.status == "idle") Server.Idle else Server.Running
    }

    /** Son kullanıcı mesajından SONRA gelen son dolu asistan yanıtı. */
    fun answerAfterLastUser(history: List<SessionMessage>): String? {
        val lastUser = history.indexOfLast { it.isUser }
        return history.drop(lastUser + 1).lastOrNull { it.isAssistant && !it.content.isNullOrBlank() }?.content?.trim()
    }

    fun decide(server: Server, history: List<SessionMessage>?): Decision = when (server) {
        Server.Running -> Decision.KeepWaiting
        Server.Idle -> when {
            history == null -> Decision.KeepWaiting
            else -> answerAfterLastUser(history)?.let { Decision.Finished(it) } ?: Decision.Stopped
        }
        // Durum okunamadı: ara mesajlar da asistan satırıdır, bitti denemez.
        Server.Unknown -> Decision.KeepWaiting
    }
}
