package com.hermes.mobile.data.bots.rules

import java.time.LocalDate
import java.time.LocalTime

/** Kuralın kartta okunan hâli. Çalışan koşulla aynı alanlardan üretilir, modelin sözü değildir. */
object RuleWords {
    private val DAYS = listOf("pazartesi", "salı", "çarşamba", "perşembe", "cuma", "cumartesi", "pazar")

    fun whenText(r: BotRule): String {
        val t = r.trigger
        return when (t.kind) {
            TriggerKind.Time -> days(t.days) + if (t.time.isBlank()) "" else ", saat ${t.time}"
            TriggerKind.Sms -> "SMS gelince"
            TriggerKind.Chat -> if (t.app.isBlank()) "Sohbet mesajı gelince" else "${t.app} mesajı gelince"
            TriggerKind.Notification -> if (t.app.isBlank()) "Bildirim gelince" else "${t.app} bildirimi gelince"
            else -> t.kind.title
        }
    }

    fun days(d: Set<Int>): String = when (d.sorted()) {
        emptyList<Int>(), (1..7).toList() -> "Her gün"
        (1..5).toList() -> "Hafta içi her gün"
        listOf(6, 7) -> "Hafta sonu"
        else -> "Her " + d.sorted().mapNotNull { DAYS.getOrNull(it - 1) }.joinToString(", ")
    }

    /** Kimin ya da neyin seçildiği; koşul yoksa bunu açıkça söyler. */
    fun whoText(r: BotRule): String {
        val t = r.trigger
        if (!t.kind.carriesText && r.input != RuleInput.Waiting && r.input != RuleInput.XFeed && r.input != RuleInput.WebFeed) return ""
        if (r.input == RuleInput.XFeed) {
            val base = t.sender.ifBlank { "Tüm bağlı X akışı" }
            return base + if (t.contains.isEmpty()) "" else "; içinde " + t.contains.joinToString(" ya da ") + " geçen"
        }
        if (r.input == RuleInput.WebFeed) {
            val base = t.sourceUrl.ifBlank { "Seçilecek web / RSS adresi" }
            return base + if (t.contains.isEmpty()) "" else "; içinde " + t.contains.joinToString(" ya da ") + " geçen"
        }
        val g = SenderGroups.of(t.sender)
        val who = when {
            g != null -> "${g.title} (${g.shown})"
            t.sender.isNotBlank() -> t.sender
            else -> "Herkes"
        }
        return who + if (t.contains.isEmpty()) "" else "; içinde " + t.contains.joinToString(" ya da ") + " geçen"
    }

    fun readText(r: BotRule): String = if (r.trigger.kind.carriesText) "Yalnız gelen mesajı" else when (r.input) {
        RuleInput.Event -> "Hiçbir şey"
        RuleInput.Waiting -> "Bildirimi duran mesajları"
        RuleInput.Calendar -> "Takvimin önündeki 24 saati"
        RuleInput.Uyap -> "UYAP Plus'taki görev ve tarihleri"
        RuleInput.Notes -> "Son bir günün bot notlarını"
        RuleInput.XFeed -> "Bağlı X (Twitter) akışı ve takip hesaplarını"
        RuleInput.WebFeed -> if (r.trigger.sourceUrl.isBlank()) "Seçilen web / RSS / GitHub adresini" else r.trigger.sourceUrl
    }

    fun thenText(r: BotRule, macroName: String = ""): String {
        val step = when (r.step) {
            StepKind.None -> ""; StepKind.Summary -> "Özetler, "; StepKind.Sort -> "Yanıt bekleyenleri ayırır, "
            StepKind.Extract -> "Tarih, saat ve işleri çıkarır, "; StepKind.Reply -> ""; StepKind.PostDraft -> "X paylaşımı yazar, "
        }
        val act = when (r.action.kind) {
            ActionKind.Notify -> "sana bildirir"
            ActionKind.Speak -> "sesli okur"
            ActionKind.Mail -> "${r.action.to.ifBlank { "…" }} adresine mail gönderir"
            ActionKind.ReplyDraft -> "yanıtı hazırlar; sen Gönder'e basmadan gitmez"
            ActionKind.FixedReply -> if (r.step == StepKind.None) "sana sormadan şunu yanıtlar: \"${r.action.text}\"" else "sana sormadan, asistandan geldiğini yazarak yanıtlar"
            ActionKind.Note -> "bot notlarına ekler"
            ActionKind.CalendarDraft -> "takvim kaydını hazırlar; sen kaydedersin"
            ActionKind.Macro -> "\"${macroName.ifBlank { "…" }}\" makrosunu çalıştırır"
            ActionKind.XPostDraft -> "X'te paylaşım taslağını açmaya hazır bırakır"
            ActionKind.HermesTask -> "Hermes Mac ajanına tam görev olarak hazırlar"
            ActionKind.Webhook -> if (r.action.to.isBlank()) "seçilen webhook adresine gönderir" else "${r.action.to} adresine webhook gönderir"
        }
        // Mail adresinin ilk harfi büyütülmez.
        if (step.isEmpty() && r.action.kind == ActionKind.Mail) return act
        return (step + act).replaceFirstChar { if (it == 's') 'S' else if (it == 'i') 'İ' else it.uppercaseChar() }
    }

    fun line(r: BotRule): String = whenText(r) + " → " + thenText(r).replaceFirstChar { if (it == 'İ') 'i' else if (it == 'I') 'ı' else it.lowercaseChar() }

    fun stateText(r: BotRule): String = when {
        r.runs -> "Açık"
        r.isApproved -> "Kapalı"
        else -> "Onay bekliyor"
    }
}

/** Metindeki ilk açık tarih ve saat. Göreli sözler ("yarın") tahmin edilmez; kullanıcı takvimde düzeltir. */
object RuleDates {
    private val MONTHS = listOf("ocak", "subat", "mart", "nisan", "mayis", "haziran", "temmuz", "agustos", "eylul", "ekim", "kasim", "aralik")
    private val NUMERIC = Regex("(?<!\\d)(\\d{1,2})[./-](\\d{1,2})[./-](\\d{4})(?!\\d)")
    private val NAMED = Regex("\\b(\\d{1,2}) (${MONTHS.joinToString("|")})\\w* (\\d{4})\\b")
    private val CLOCK = Regex("(?<![\\d.:/])([01]?\\d|2[0-3])[:.]([0-5]\\d)(?![\\d.:/])")

    fun find(text: String): Pair<LocalDate, LocalTime?>? {
        val n = NUMERIC.find(text)
        val date = n?.let { m -> date(m.groupValues[3], m.groupValues[2].toInt(), m.groupValues[1]) }
            ?: NAMED.find(RuleText.fold(text))?.let { m -> date(m.groupValues[3], MONTHS.indexOf(m.groupValues[2]) + 1, m.groupValues[1]) }
            ?: return null
        val rest = if (n == null) text else text.replace(n.value, " ")
        val time = CLOCK.find(rest)?.let { LocalTime.of(it.groupValues[1].toInt(), it.groupValues[2].toInt()) }
        return date to time
    }

    private fun date(y: String, m: Int, d: String): LocalDate? = runCatching { LocalDate.of(y.toInt(), m, d.toInt()) }.getOrNull()
}

/** Yerel uçta sunulan modellerden seçim. Köprü bulut modellerini de listeleyebilir; adı bulut olan hiç seçilmez. */
object RuleModels {
    fun pick(served: List<String>, wanted: String, isCloud: (String) -> Boolean): String? {
        val local = served.filterNot(isCloud)
        return if (wanted.isBlank()) local.firstOrNull() else wanted.takeIf { it in local }
    }
}
