package com.hermes.mobile.data.bots.rules

import org.junit.Assert.*
import org.junit.Test

class SensitiveTextTest {
    private val s = SensitiveText { pkg, _ -> pkg.contains("bank") }

    @Test fun kodlarVeParolalarGizlenir() {
        listOf(
            "Doğrulama kodunuz: 482913", "G-482913 Google doğrulama kodunuz", "Your verification code is 1234", "Kodunuz 482 913. Kimseyle paylaşmayın.",
            "Onay kodu 7781", "WhatsApp code: 123-456", "Teslimat kodun 4821", "Şifreniz: Ab12cd", "Geçici şifre: 99281", "Giriş kodun AB12CD, kod 5 dakika geçerli",
            "SMS ŞİFRENİZ 123456", "İşlem şifreniz 8841", "Tek kullanımlık parolanız 550912", "Sensitive notification content hidden", "OTP 009812", "wifi şifresi evde12345",
        ).forEach { assertNotNull(it, s.check("Bilinmeyen", it)) }
    }

    @Test fun bankaVeOdemeGizlenir() {
        listOf(
            "YAPI KREDI" to "Kampanyamıza katılın", "Bilgi" to "1234 ile biten kartınızdan 250,00 TL harcama yapıldı", "Ali" to "IBAN TR12 0001 0002 0003 0004 0005 06",
            "Ali" to "Sana 500 TL havale yaptım", "X" to "Hesabınıza 1.250,00 TL yatırılmıştır", "X" to "4539 1488 0343 6467", "GARANTI BBVA" to "merhaba", "Papara" to "x",
        ).forEach { (a, b) -> assertEquals(b, SensitiveText.Why.Bank, s.check(a, b)) }
        assertEquals(SensitiveText.Why.ClosedApp, s.check("x", "y", "com.ornekbank.mobil", "Örnek"))
    }

    @Test fun siradanMetinGecer() {
        listOf(
            "UYAP" to "2026/123 Esas sayılı dosyanızda duruşma 14.02.2027 saat 10:20'ye bırakılmıştır.", "ADALET BAK." to "Örnek 4. Asliye Hukuk Mahkemesi 2026/38 E. sayılı dosyada bilirkişi olarak görevlendirildiniz.",
            "Ayşe" to "Yarın 10'da buluşuyor muyuz?", "Kargo" to "123456789012 takip numaralı gönderiniz yarın 14:00-16:00 arası teslim edilecek", "Usta" to "Toplam 3 parsel, 1250 m2, 14.30 da geliyorum",
            "Ali" to "Barkod okuyucu 2 adet geldi", "Ali" to "kodlama işi 2026 da biter", "Ali" to "0532 000 00 00 numarayı ara", "Ali" to "Adres: Atatürk Cad. No 12 Daire 34, 07100",
        ).forEach { (a, b) -> assertNull(b, s.check(a, b)) }
    }

    @Test fun izinYalnizBankaTuruIcinCalisir() {
        val pay = "Bilirkişi ücretiniz 5.000 TL hesabınıza yatırılmıştır"
        assertEquals(SensitiveText.Why.Bank, s.check("UYAP", pay))
        assertNull(s.check("UYAP", pay, allowed = setOf("uyap")))
        assertEquals(SensitiveText.Why.Code, s.check("UYAP", "Doğrulama kodunuz 482913", allowed = setOf("uyap")))
    }
}
