package com.hermes.mobile.data

import java.util.Locale

/** Güvenlik aksiyonu — kapının değerlendirdiği birim. */
data class SafetyAction(
    /** Hedef uygulamanın paket adı (örn. com.akbank.android). Boş olabilir. */
    val packageName: String = "",
    /** Ekrandaki hedef metni / buton etiketi (örn. "Gönder", "Öde"). */
    val targetText: String = "",
    /** Ek bağlam (örn. alan adı, içerik özeti). Değerlendirmede kullanılabilir. */
    val detail: String = "",
    /** Ekran FLAG_SECURE ise true (banka/şifre/ödeme yüzeyi). */
    val isSecureSurface: Boolean = false,
)

/** Risk seviyesi. */
enum class RiskLevel { LOW, MEDIUM, HIGH, CRITICAL }

/** Kapı kararları. */
sealed class SafetyDecision {
    /** Aksiyona izin ver. */
    object ALLOW : SafetyDecision() {
        override fun toString() = "ALLOW"
    }

    /** Kullanıcı onayı olmadan çalıştırma; onay gerekçesi + risk seviyesi taşır. */
    data class REQUIRE_CONFIRMATION(val reason: String, val riskLevel: RiskLevel) : SafetyDecision()

    /** Aksiyonu kesin olarak engelle. */
    data class BLOCK(val reason: String) : SafetyDecision()
}

/**
 * Sert Android onay kapısı — LLM kararına bırakılmadan çalışan deterministik
 * güvenlik kapısı.
 *
 * Kural sırası:
 *  1. `isSecureSurface == true` (FLAG_SECURE) → daima [SafetyDecision.BLOCK].
 *  2. Engelli paket listesi (`blockedPackages`) → [SafetyDecision.BLOCK].
 *  3. Hassas hedef metinleri/butonları → [SafetyDecision.REQUIRE_CONFIRMATION]
 *     (finans/mesajlaşma paketlerinde HIGH, aksi halde MEDIUM).
 *  4. Hassas uygulama paketleri (`sensitivePackages`) → [SafetyDecision.REQUIRE_CONFIRMATION(HIGH)].
 *  5. Aksi halde [SafetyDecision.ALLOW].
 *
 * Listeler genişletilebilir: constructor'a ek liste geçilebilir ya da
 * [withLists] ile yeni kapı türetilebilir.
 */
class ActionSafetyGate(
    sensitivePackages: Set<String> = DEFAULT_SENSITIVE_PACKAGES,
    blockedPackages: Set<String> = DEFAULT_BLOCKED_PACKAGES,
    financialOrMessagingPackages: Set<String> = DEFAULT_FINANCIAL_OR_MESSAGING_PACKAGES,
) {
    /** Kopyaları tutulur; çağıran sonradan değiştirse bile kapı etkilenmez. */
    val sensitivePackages: Set<String> = sensitivePackages.toSet()
    val blockedPackages: Set<String> = blockedPackages.toSet()
    val financialOrMessagingPackages: Set<String> = financialOrMessagingPackages.toSet()

    /** [otherPackages] vb. ekleyerek türetilmiş kapı üretir. */
    fun withLists(
        extraSensitive: Set<String> = emptySet(),
        extraBlocked: Set<String> = emptySet(),
        extraFinancialOrMessaging: Set<String> = emptySet(),
    ): ActionSafetyGate = ActionSafetyGate(
        sensitivePackages + extraSensitive,
        blockedPackages + extraBlocked,
        financialOrMessagingPackages + extraFinancialOrMessaging,
    )

    fun evaluate(action: SafetyAction): SafetyDecision {
        // 1. FLAG_SECURE korumalı yüzey — hiçbir koşulda izin yok.
        if (action.isSecureSurface) {
            return SafetyDecision.BLOCK("FLAG_SECURE korumalı ekran")
        }

        val pkg = normalizePackage(action.packageName)
        val text = normalizeText(action.targetText)
        val detail = normalizeText(action.detail)
        val haystack = if (detail.isBlank()) text else "$text $detail"

        // 2. Engelli paket listesi.
        if (pkg.isNotBlank() && pkg in blockedPackages) {
            return SafetyDecision.BLOCK("Paket engelli listesinde: $pkg")
        }

        // 3. Hassas hedef metinleri / buton etiketleri.
        val matchedPhrase = SENSITIVE_TARGET_PHRASES.firstOrNull { phrase ->
            containsPhrase(haystack, phrase)
        }
        if (matchedPhrase != null) {
            val inSensitiveContext = pkg.isNotBlank() &&
                (pkg in financialOrMessagingPackages || pkg in sensitivePackages)
            val risk = if (inSensitiveContext) RiskLevel.HIGH else RiskLevel.MEDIUM
            return SafetyDecision.REQUIRE_CONFIRMATION(
                "Hassas hedef metni: \"$matchedPhrase\"" +
                    if (inSensitiveContext) " (finans/mesajlaşma yüzeyi: $pkg)" else "",
                risk,
            )
        }

        // 4. Hassas uygulama paketleri (bankacılık/ayarlar/şifre yöneticileri).
        if (pkg.isNotBlank() && pkg in sensitivePackages) {
            return SafetyDecision.REQUIRE_CONFIRMATION(
                "Hassas uygulama: $pkg",
                RiskLevel.HIGH,
            )
        }

        // 5. Varsayılan: izin.
        return SafetyDecision.ALLOW
    }

    private fun normalizePackage(pkg: String): String =
        // Paket adları ASCII — Türkçe locale 'I'→'ı' bozması yapmasın
        pkg.trim().lowercase(Locale.ROOT)

    private fun normalizeText(text: String): String =
        // 'İ' ROOT lowercase'de "i"+U+0307 üretir; önce düz 'i'ye çevrilir,
        // geri kalan harfler (ö, ğ, ş, ü, ı, ç…) zaten doğru küçültülür.
        text.replace('İ', 'i')
            .lowercase(Locale.ROOT)
            .replace(Regex("\\s+"), " ")
            .trim()

    private fun containsPhrase(haystack: String, phrase: String): Boolean {
        if (haystack.isBlank()) return false
        return if (' ' in phrase) {
            haystack.contains(phrase)
        } else {
            Regex("(^|[^\\p{L}0-9])${Regex.escape(phrase)}([^\\p{L}0-9]|$)")
                .containsMatchIn(haystack)
        }
    }

    companion object {
        /** Hassas hedef metinleri / buton etiketleri (TR + EN). */
        val SENSITIVE_TARGET_PHRASES: List<String> = listOf(
            "gönder", "send",
            "öde", "pay",
            "satın al", "buy",
            "sil", "delete",
            "kaldır",
            "ara", "call",
            "havale", "eft", "onayla",
        )

        /** Varsayılan hassas paketler: bankacılık, ayarlar, şifre yöneticileri vb. */
        val DEFAULT_SENSITIVE_PACKAGES: Set<String> = setOf(
            // Sistem/ayarlar
            "com.android.settings",
            "com.android.systemui",
            "com.google.android.settings.intelligence",
            // Bankacılık (TR + genel)
            "com.akbank.android",
            "com.akbank.tianium",
            "com.garanti.cepbank",
            "com.tmobtech.halkbank",
            "com.vakifbank.mobile",
            "com.ziraatbankasi.mobile",
            "com.iscep",
            "com.qnbfinansbank.mobile",
            "com.denizbank.mobile",
            "com.teb.khod",
            "com.ykb.android",
            "com.ingbanktr.ingmobil",
            "com.kuveytturk.mobil",
            "com.albaraka.android",
            "com.fibabanka.mobile",
            "com.sekerbank.android",
            "com.odeabank.mobile",
            "com.aktifbank.nkolay",
            "com.tcmb.android",
            // Şifre yöneticileri
            "com.bitwarden.authenticator",
            "com.x8bit.bitwarden",
            "com.onepassword.android",
            "com.dashlane",
            "com.lastpass.lpandroid",
            "me.proton.pass",
            // Ödeme / finans
            "com.google.android.apps.walletnfcrel",
            "com.google.android.apps.nbu.paisa.user",
        )

        /** Varsayılan engelli paketler (yüksek riskli, otomasyona kapalı). */
        val DEFAULT_BLOCKED_PACKAGES: Set<String> = setOf(
            "com.google.android.apps.authenticator2", // 2FA üreteci — onaysız dokunma yasak
        )

        /** Finans / mesajlaşma paketleri — hassas metin kuralı bunlarda HIGH risk. */
        val DEFAULT_FINANCIAL_OR_MESSAGING_PACKAGES: Set<String> = setOf(
            "com.whatsapp",
            "com.whatsapp.w4b",
            "org.telegram.messenger",
            "org.telegram.plus",
            "com.instagram.android",
            "com.google.android.apps.messaging",
            "com.samsung.android.messaging",
            "com.android.mms",
            "com.akbank.android",
            "com.akbank.tianium",
            "com.garanti.cepbank",
            "com.vakifbank.mobile",
            "com.ziraatbankasi.mobile",
            "com.iscep",
            "com.qnbfinansbank.mobile",
            "com.denizbank.mobile",
            "com.teb.khod",
            "com.ykb.android",
            "com.ingbanktr.ingmobil",
            "com.kuveytturk.mobil",
            "com.albaraka.android",
        )
    }
}
