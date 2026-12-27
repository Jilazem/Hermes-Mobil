package com.hermes.mobile.data.bots.rules

/**
 * Gizli içerik süzgeci: doğrulama kodu, parola, banka ve ödeme metni modele gitmez, aktarılmaz,
 * kayda yazılmaz. Kararsız kalınca gizler; yanlış gizlenen gönderen kullanıcı tarafından açılabilir,
 * ama kod ve parola hiçbir ayarla açılmaz.
 */
class SensitiveText(
    /** Banka, ödeme ve parola uygulamaları (projede PhoneUseWords.isClosedApp). */
    private val closedApp: (pkg: String, name: String) -> Boolean = { _, _ -> false },
) {
    enum class Why(val title: String, val canAllow: Boolean) {
        Code("doğrulama kodu", false), Password("parola", false), Hidden("telefonun gizlediği içerik", false),
        ClosedApp("banka ya da ödeme uygulaması", false), Bank("banka ya da ödeme metni", true),
    }

    /** Gizliyse nedeni; değilse null. [allowed]: kullanıcının açtığı gönderenler (katlanmış ad). */
    fun check(sender: String, text: String, pkg: String = "", app: String = "", allowed: Set<String> = emptySet()): Why? {
        if (pkg.isNotBlank() && closedApp(pkg, app)) return Why.ClosedApp
        val t = RuleText.fold(text)
        val s = RuleText.fold(sender)
        if (HIDDEN.any { t.contains(it) }) return Why.Hidden
        if (isPassword(t)) return Why.Password
        if (isCode(text, t)) return Why.Code
        if (isBank(s, text, t) && s !in allowed) return Why.Bank
        return null
    }

    fun check(e: Incoming, allowed: Set<String> = emptySet()): Why? = check(e.sender, e.text, e.pkg, e.app, allowed)

    private fun isPassword(t: String): Boolean = PASSWORD.any { it.containsMatchIn(t) }

    private fun isCode(raw: String, t: String): Boolean {
        if (CODE_STRONG.any { t.contains(it) }) return true
        // "G-482913", "482 913 kodunuz", "kodun: AB12CD"
        val word = CODE_WORD.containsMatchIn(t)
        return word && (DIGITS.containsMatchIn(raw) || MIXED.containsMatchIn(raw))
    }

    private fun isBank(sender: String, raw: String, t: String): Boolean {
        if (BANK_SENDERS.any { RuleText.hasWord(sender, it) } || BANK_JOINED.any { sender.replace(" ", "").contains(it) }) return true
        if (IBAN.containsMatchIn(raw) || CARD.findAll(raw).any { luhn(it.value.filter(Char::isDigit)) }) return true
        if (CARD_TAIL.containsMatchIn(t) || BANK_STRONG.any { RuleText.hasWord(t, it) }) return true
        return AMOUNT.containsMatchIn(raw) && MONEY_MOVE.any { RuleText.hasWord(t, it) }
    }

    private fun luhn(d: String): Boolean {
        if (d.length !in 13..19) return false
        var sum = 0
        d.reversed().forEachIndexed { i, c -> var n = c - '0'; if (i % 2 == 1) { n *= 2; if (n > 9) n -= 9 }; sum += n }
        return sum % 10 == 0
    }

    companion object {
        private val HIDDEN = listOf("sensitive notification content hidden", "hassas bildirim icerigi gizlendi", "hassas icerik gizlendi")
        private val PASSWORD = listOf(
            Regex("\\b(parola|sifre|password|passcode)(n|niz|m|miz|si|yi)?\\s*(is|:|olarak|=)?\\s*[a-z0-9]*\\d[a-z0-9]*\\b"),
            Regex("\\b(gecici|yeni|tek kullanimlik)\\s+(parola|sifre|password)"), Regex("\\b(sifre|parola|password)\\w*\\s+(sifirla|yenile|degistir|reset)"),
            Regex("\\breset your password\\b"), Regex("\\b(kurtarma|recovery)\\s+(kodu|ifadesi|phrase|code)"),
        )
        private val CODE_STRONG = listOf(
            "dogrulama kod", "onay kod", "guvenlik kod", "giris kod", "aktivasyon kod", "tek kullanimlik", "sms kod", "islem kod", "sms sifre", "3d secure",
            "verification code", "security code", "login code", "one time", "confirmation code", "kimseyle paylasma", "kimse ile paylasma", "do not share", "don t share",
        )
        private val CODE_WORD = Regex("\\b(kod|kodu|kodun|kodunuz|kodunu|code|otp|pin|pini|pininiz|sifre|sifren|sifreniz)\\b")
        private val DIGITS = Regex("(?<![\\d./:,-])\\d(?:[ -]?\\d){3,7}(?![\\d./:-])")
        private val MIXED = Regex("\\b(?=[A-Z0-9]{5,10}\\b)(?=[A-Z0-9]*\\d)(?=[A-Z0-9]*[A-Z])[A-Z0-9]+\\b")
        private val IBAN = Regex("(?i)\\bTR\\s?\\d{2}(?:\\s?\\d{4}){5}\\s?\\d{2}\\b")
        private val CARD = Regex("(?<!\\d)(?:\\d[ -]?){12,18}\\d(?!\\d)")
        private val CARD_TAIL = Regex("(\\d{4}|\\*{2,}\\d{2,4})\\s*(ile|la|le)?\\s*(biten|sonlanan|nolu kart|numarali kart)")
        private val AMOUNT = Regex("(?i)(₺\\s?\\d|\\d[\\d.,]*\\s?(tl|try|usd|eur|₺|\\$|€)\\b|\\d[\\d.,]*\\s?₺)")
        private val BANK_STRONG = listOf("iban", "kredi kartiniz", "banka kartiniz", "kartinizdan", "kartinizla", "ekstreniz", "hesap ozeti", "kullanilabilir limit", "kullanilabilir bakiye", "asgari odeme", "internet bankaciligi", "mobil bankacilik", "vadesiz hesab")
        private val MONEY_MOVE = listOf("havale", "eft", "fast", "hesabiniza", "hesabinizdan", "hesabina", "yatirildi", "yatirilmistir", "cekildi", "cekilmistir", "tahsil", "odemeniz", "odeme", "odendi", "odenmistir", "bakiye", "borcunuz", "harcama", "provizyon", "transfer", "para gonder", "para yolla")
        private val BANK_SENDERS = listOf("banka", "bank", "bankasi", "akbank", "garanti", "ziraat", "isbank", "isbankasi", "yapikredi", "yapi kredi", "ykb", "enpara", "qnb", "finansbank", "denizbank", "halkbank", "vakifbank", "vakif", "teb", "ing", "kuveytturk", "kuveyt turk", "albaraka", "fibabanka", "sekerbank", "odeabank", "papara", "ininal", "tosla", "paycell", "hopi", "binance", "btcturk", "paribu", "midas", "maximum", "bonus", "worldcard", "axess", "cardfinans", "troy")
        private val BANK_JOINED = listOf("yapikredi", "akbank", "garantibbva", "ziraatbank", "vakifbank", "halkbank", "denizbank", "kuveytturk", "isbankasi", "qnbfinans")
    }
}
