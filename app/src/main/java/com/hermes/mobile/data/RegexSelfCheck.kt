package com.hermes.mobile.data

/**
 * Debug derlemede açılışta bir kez koşan regex denetimi.
 *
 * Android'in regex motoru (ICU) JVM'den katıdır: JVM birim testinde geçen bir
 * desen telefonda PatternSyntaxException ile uygulamayı kapatabilir. Bu denetim
 * süslü parantez içeren desenleri gerçek cihazda derler ve sonucu tanı günlüğüne
 * yazar (`[regex]` etiketi). Uygulamayı asla düşürmez.
 */
object RegexSelfCheck {

    /** Cihazda derlenip denenecek desenler: ad → desen. */
    private val PATTERNS: List<Pair<String, String>> = listOf(
        "eski-sondaki-virgul (kacissiz })" to ",\\s*}",
        "yeni-sondaki-virgul" to XHistoryEngine.TRAILING_COMMA.pattern,
        "jarvis-isaret-sinifi" to "[#*_`|<>\\[\\]{}]",
        "fts-ayirac-sinifi" to "[\\s\"'()*:@/\\\\.,;!?\\[\\]{}+\\-]+",
        "json-baslangic" to "^\\s*[\\[{]",
        "jarvis-emoji" to "[\\x{1F000}-\\x{1FAFF}\\x{2600}-\\x{27BF}\\x{FE0F}\\x{200D}]",
    )

    fun run(): String {
        val parts = PATTERNS.map { (name, pattern) ->
            val ok = runCatching { Regex(pattern) }.isSuccess
            "$name=${if (ok) "ok" else "HATA"}"
        }.toMutableList()
        val triage = runCatching {
            XHistoryEngine.parseTriageResponse(
                """{"ne_yapiyor":"deneme","isimize_yarar":"EVET","yorum":"y","aksiyon":"z","konu":"yerel_yz",}""",
            )
        }
        parts += "triyaj-cozumleme=" + when {
            triage.isFailure -> "HATA ${triage.exceptionOrNull()?.javaClass?.simpleName}"
            triage.getOrNull()?.topic == "yerel_yz" -> "ok"
            else -> "bos"
        }
        val phone = runCatching {
            listOf(
                "feneri aç" to "phone_flashlight", "pil ne kadar" to "phone_status", "sesi kıs" to "phone_volume",
                "bildirimler" to "phone_notifications", "yarın ne var" to "phone_calendar", "neredeyim" to "phone_location",
                "07:30 alarm" to "phone_set_alarm", "Ali'ye tamam yaz" to "phone_reply",
                "Hermes mobilde bildirim gelmiyor, düzelt" to null, "Testleri çalıştır" to null,
            ).filter { (said, tool) -> PhoneIntent.parse(said)?.tool != tool }.map { it.first }
        }
        parts += "telefon-komutlari=" + phone.fold(
            { wrong -> if (wrong.isEmpty()) "ok" else "HATA $wrong" },
            { "HATA ${it.javaClass.simpleName}" },
        )
        return parts.joinToString(" · ")
    }
}
