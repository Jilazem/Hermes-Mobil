package com.hermes.mobile.data.bots.rules

import com.hermes.mobile.data.FullControl
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import java.security.MessageDigest

/*
 * Bot kuralları: olay + koşul + bot adımı + eylem. Bu paketteki dosyaların çoğu saf Kotlin'dir;
 * sınırlar cihazsız sınanır (RuleGuardTest, SensitiveTextTest, RuleEngineTest).
 *
 * İlke: kuralı yalnız kullanıcı kurar. Gelen metin ne yazarsa yazsın kuralı, alıcıyı ya da eylemi
 * değiştiremez; modelin çıktısı hiçbir yerde alıcı ya da eylem olarak okunmaz.
 */

/** Kuralı ne başlatır. */
@Serializable
enum class TriggerKind(val title: String) {
    @SerialName("sms") Sms("SMS gelince"),
    @SerialName("sohbet_mesaji") Chat("Sohbet mesajı gelince"),
    /** "Mesaj gelince": Türkçede hem SMS hem sohbet demek, ikisini de dinler. */
    @SerialName("mesaj") Message("Mesaj gelince (SMS ve sohbet)"),
    @SerialName("bildirim") Notification("Bildirim gelince"),
    @SerialName("mail") Mail("Mail gelince"),
    @SerialName("saat") Time("Saati gelince"),
    @SerialName("sarj") Charge("Şarja takılınca"),
    @SerialName("konum") Place("Yere varınca"),
    @SerialName("elle") Manual("Sen başlatınca");

    val isMessage: Boolean get() = this == Sms || this == Chat || this == Message

    /** Başkasının yazdığı metinle gelen olaylar. */
    val carriesText: Boolean get() = this == Sms || this == Chat || this == Message || this == Notification || this == Mail
}

/** Botun okuyacağı veri. Olaysız kurallarda (saat, şarj, elle) neyin okunacağını söyler. */
@Serializable
enum class RuleInput(val title: String) {
    @SerialName("gelen") Event("gelen metin"),
    @SerialName("bekleyen_mesajlar") Waiting("bekleyen mesajlar"),
    @SerialName("takvim") Calendar("takvim"),
    @SerialName("uyap") Uyap("UYAP Plus görevleri"),
    @SerialName("notlar") Notes("bot notları"),
    @SerialName("x_akisi") XFeed("X (Twitter) akışı"),
    @SerialName("web_rss") WebFeed("Web / RSS / GitHub"),
}

@Serializable
enum class StepKind(val title: String) {
    @SerialName("yok") None("olduğu gibi"),
    @SerialName("ozetle") Summary("özetler"),
    @SerialName("siniflandir") Sort("ayırır"),
    @SerialName("bilgi_cikar") Extract("bilgi çıkarır"),
    @SerialName("yanit_taslagi") Reply("yanıt taslağı yazar"),
    @SerialName("x_taslagi") PostDraft("X paylaşımı yazar"),
}

@Serializable
enum class ActionKind(val title: String) {
    @SerialName("bildir") Notify("sana bildirir"),
    @SerialName("sesli_oku") Speak("sesli okur"),
    @SerialName("mail_gonder") Mail("mail gönderir"),
    @SerialName("yanit_taslagi") ReplyDraft("yanıtı hazırlar, sen gönderirsin"),
    @SerialName("sabit_yanit") FixedReply("sormadan yanıtlar"),
    @SerialName("nota_ekle") Note("nota ekler"),
    @SerialName("takvim_taslagi") CalendarDraft("takvim kaydını hazırlar"),
    @SerialName("makro") Macro("makro çalıştırır"),
    @SerialName("x_paylasim") XPostDraft("X paylaşımı hazırlar"),
    @SerialName("hermes_gorev") HermesTask("Hermes Mac'e görev hazırlar"),
    @SerialName("webhook") Webhook("Webhook / Telegram / n8n'e gönderir");

    /** Başka birine ya da telefonun dışına giden eylemler. */
    val leavesPhone: Boolean get() = this == Mail || this == FixedReply || this == Webhook
}

@Serializable
data class RuleTrigger(
    val kind: TriggerKind,
    /** Uygulama adı ("WhatsApp"); boş = o türün hepsi. */
    val app: String = "",
    /** Gönderen ya da sohbet adı, veya [SenderGroups] grubu ("mahkeme"); boş = herkes. */
    val sender: String = "",
    /** Metinde geçmesi gereken sözcükler; biri yeterli. */
    val contains: List<String> = emptyList(),
    /** "HH:mm", yalnız [TriggerKind.Time]. */
    val time: String = "",
    /** 1 = pazartesi … 7 = pazar; boş = her gün. */
    val days: Set<Int> = emptySet(),
    val place: String = "",
    /** Web / RSS / GitHub kaynak adresi (`https://...`), yalnız [RuleInput.WebFeed]. */
    val sourceUrl: String = "",
)

@Serializable
data class RuleAction(
    val kind: ActionKind,
    /** Mail adresi. Yalnız kullanıcının yazdığı adres; modelden ya da gelen metinden gelmez. */
    val to: String = "",
    /** Kullanıcının kendi yazdığı sabit yanıt. */
    val text: String = "",
    val macroId: String = "",
)

@Serializable
data class BotRule(
    val id: String,
    val name: String,
    /** Kullanıcının kuralı kurarken söylediği söz. */
    val said: String = "",
    val trigger: RuleTrigger,
    val input: RuleInput = RuleInput.Event,
    val step: StepKind = StepKind.None,
    val action: RuleAction,
    val botId: String = "",
    val enabled: Boolean = false,
    /** Aynı kural iki çalışma arasında en az bu kadar bekler; 0 = beklemez. */
    val cooldownSec: Int = 0,
    val createdAt: Long = 0L,
    /**
     * Kullanıcının kartta onayladığı içeriğin izi. Kural değişince iz tutmaz ve kural çalışmaz:
     * onay yeniden istenir. Yalnız [approve] yazar.
     */
    val approved: String = "",
    /** Kuralın açıldığı an. Daha önce gelmiş mesajlar kuralı çalıştırmaz. */
    val openedAt: Long = 0L,
) {
    /** Ad ve açık/kapalı durumu dışında kuralın yaptığı işi belirleyen her şey. */
    fun fingerprint(): String {
        val parts = listOf(
            trigger.kind.name, trigger.app, trigger.sender, trigger.contains.joinToString("\u0001"), trigger.time,
            trigger.days.sorted().joinToString(","), trigger.place, trigger.sourceUrl, input.name, step.name, action.kind.name,
            action.to, action.text, action.macroId, botId, cooldownSec.toString(),
        )
        val joined = parts.joinToString("") { "${it.length}:$it" }
        return MessageDigest.getInstance("SHA-256").digest(joined.toByteArray()).take(12).joinToString("") { "%02x".format(it) }
    }

    val isApproved: Boolean get() = approved.isNotEmpty() && approved == fingerprint()
    val runs: Boolean get() = enabled && isApproved

    /** Yalnız kartın "Aç" düğmesinden çağrılır. */
    fun approve(): BotRule = copy(enabled = true, approved = fingerprint())
}

/** Telefona gelen tek olay. Metin başkasınındır: yalnız veri. */
data class Incoming(
    val kind: TriggerKind,
    val pkg: String = "",
    val app: String = "",
    /** Sohbet ya da gönderen adı; bildirimin başlığı. */
    val sender: String = "",
    val text: String = "",
    val at: Long = 0L,
    /** Aynı olayın yeniden yayınlanmasını tanımak için bildirim anahtarı. */
    val key: String = "",
    val isGroup: Boolean = false,
    val canReply: Boolean = false,
)

object RuleText {
    fun fold(s: String): String = FullControl.foldTr(s).replace("\u0307", "").replace(Regex("[^a-z0-9@.+]+"), " ").trim()

    /** Sözcük sınırında arar; Türkçe ekleri kabul eder: "kargo" → "kargonuz" evet, "karga" hayır. */
    fun hasWord(foldedText: String, word: String): Boolean {
        val w = fold(word)
        return w.isNotEmpty() && " $foldedText".contains(" $w")
    }
}

/** Kullanıcının kişi yerine tür söylediği gönderenler. Kart bunların açılımını gösterir. */
object SenderGroups {
    data class Group(val key: String, val title: String, val shown: String, val senders: List<String>, val words: List<String>)

    val all: List<Group> = listOf(
        Group("mahkeme", "Mahkeme ve UYAP", "gönderen UYAP ya da adliye, veya metinde mahkeme, duruşma, esas sayılı geçiyor", listOf("uyap", "adalet", "adaletbak", "mahkeme", "eteb", "e tebligat"), listOf("mahkemesi", "durusma", "esas sayili", "esas no", "kesif gunu", "e tebligat")),
        Group("kargo", "Kargo", "gönderen kargo firması, veya metinde kargonuz, gönderiniz, teslimat geçiyor", listOf("kargo", "yurtici", "aras", "mng", "ptt", "surat kargo", "hepsijet", "trendyol express", "kolay gelsin", "ups", "dhl", "fedex"), listOf("kargonuz", "gonderiniz", "teslimat", "teslim edilecek")),
    )

    fun of(sender: String): Group? = RuleText.fold(sender).let { s -> all.firstOrNull { s == it.key || s == it.key + "ler" || s == it.key + "lar" } }

    fun matches(g: Group, senderFolded: String, textFolded: String): Boolean =
        g.senders.any { RuleText.hasWord(senderFolded, it) } || g.words.any { RuleText.hasWord(textFolded, it) }
}

object RuleMatcher {
    private val APPS = mapOf("wp" to "whatsapp", "wa" to "whatsapp", "vatsap" to "whatsapp", "tg" to "telegram")

    fun matches(t: RuleTrigger, e: Incoming): Boolean {
        if (t.kind != e.kind && !(t.kind == TriggerKind.Message && e.kind.isMessage)) return false
        if (!t.kind.carriesText) return true
        val text = RuleText.fold(e.text)
        val sender = RuleText.fold(e.sender)
        if (t.app.isNotBlank()) {
            val want = RuleText.fold(t.app).let { APPS[it] ?: it }
            if (!RuleText.hasWord(RuleText.fold(e.app), want) && !e.pkg.lowercase().contains(want.replace(" ", ""))) return false
        }
        if (t.sender.isNotBlank()) {
            val g = SenderGroups.of(t.sender)
            val ok = if (g != null) SenderGroups.matches(g, sender, text) else samePerson(t.sender, e.sender)
            if (!ok) return false
        }
        return t.contains.isEmpty() || t.contains.any { RuleText.hasWord(text, it) }
    }

    /** Rehberde olmayan numara: "0555 111 22 33", "+90 (555) 111-2233" ve "5551112233" aynı kişidir. */
    private fun number(s: String): String? = s.filter(Char::isDigit).takeIf { d -> d.length >= 7 && s.none(Char::isLetter) }?.takeLast(10)

    /** "Ayşe" → "Ayşe Yılmaz" evet, "Ayşegül" hayır. */
    fun samePerson(want: String, actual: String): Boolean {
        number(want)?.let { return it == number(actual) }
        val w = RuleText.fold(want).split(' ').filter { it.isNotBlank() }
        val a = RuleText.fold(actual).split(' ').filter { it.isNotBlank() }
        return w.isNotEmpty() && w.all { it in a }
    }

    /** Sormadan yanıtta ad birebir tutmalı: "Ayşe" kuralı "Ayşe Yılmaz"a gitmez. */
    fun exactPerson(want: String, actual: String): Boolean = number(want)?.let { it == number(actual) } ?: RuleText.fold(want).let { it.isNotEmpty() && it == RuleText.fold(actual) }
}
