package com.hermes.mobile.data.bots

/**
 * Sıfır-Unutkanlık Otomatik Bağlam Sıkıştırıcısı (`HKUDS/nanobot` `autocompact.py` MIT deseni).
 *
 * Uzun bot sohbetleri `PhoneBotLogic2.HISTORY_CHARS` bütçesini aştığında eski iletileri körü körüne
 * silmek yerine deterministik bir `[ÖNCEKİ KONUŞMA ÖZETİ]` bloğu üretir:
 * - Erken kullanıcı hedefleri ve karar cümleleri
 * - Geçmişte paylaşılan kritik URL'ler
 * - Öne çıkan başlık/sonuç satırları
 * Böylece çok günlük bot sohbetleri erken kararları ve dosya/link referanslarını kaybetmez.
 */
object OpenBotCompactor {
    private const val SUMMARY_BUDGET_CHARS = 3_200
    private val URL_RX = Regex("""https?://[^\s<>)"'\]]+""")

    data class CompactedHistory(
        val summaryHeader: String,
        val recentMessages: List<BotMessage>,
        val compactedCount: Int,
    )

    fun compact(messages: List<BotMessage>, budgetChars: Int = PhoneBotLogic2.HISTORY_CHARS): CompactedHistory {
        val nonBlank = messages.filter { it.text.isNotBlank() }
        if (nonBlank.isEmpty()) return CompactedHistory("", emptyList(), 0)

        val totalChars = nonBlank.sumOf { it.text.length }
        if (totalChars <= budgetChars) {
            return CompactedHistory("", PhoneBotLogic2.historyWindow(nonBlank, budgetChars), 0)
        }

        val recentBudget = (budgetChars - SUMMARY_BUDGET_CHARS).coerceAtLeast(4_000)
        val recent = PhoneBotLogic2.historyWindow(nonBlank, recentBudget)
        val dropCount = (nonBlank.size - recent.size).coerceAtLeast(0)
        if (dropCount == 0) {
            return CompactedHistory("", recent, 0)
        }

        val dropped = nonBlank.take(dropCount)
        val urls = LinkedHashSet<String>()
        val userHighlights = ArrayList<String>()
        val assistantHighlights = ArrayList<String>()

        for (m in dropped) {
            URL_RX.findAll(m.text).forEach { match ->
                val u = match.value.trimEnd('.', ',', ';', ')', ']')
                if (urls.size < 10) urls += u
            }
            val firstMeaningful = m.text.lines()
                .map { it.trim().removePrefix("#").removePrefix("-").removePrefix("*").trim() }
                .firstOrNull { it.length >= 8 }
                .orEmpty()
                .replace(Regex("\\s+"), " ")
                .take(160)
            if (firstMeaningful.isNotBlank()) {
                if (m.role == "user") userHighlights += firstMeaningful
                else assistantHighlights += firstMeaningful
            }
        }

        val header = buildString {
            append("[ÖNCEKİ KONUŞMA ÖZETİ — Sıkıştırılmış Bağlam ($dropCount önceki ileti)]\n")
            if (userHighlights.isNotEmpty()) {
                append("Kullanıcı istekleri / hedefler:\n")
                userHighlights.distinct().takeLast(8).forEach { append("- ").append(it).append('\n') }
            }
            if (assistantHighlights.isNotEmpty()) {
                append("Önceki kararlar / bulgular:\n")
                assistantHighlights.distinct().takeLast(8).forEach { append("- ").append(it).append('\n') }
            }
            if (urls.isNotEmpty()) {
                append("Geçmişte anılan bağlantılar:\n")
                urls.forEach { append("- ").append(it).append('\n') }
            }
        }.trim().take(SUMMARY_BUDGET_CHARS)

        return CompactedHistory(
            summaryHeader = header,
            recentMessages = recent,
            compactedCount = dropCount,
        )
    }
}
