# Hermes Mobil kod 60 — 12.11.2026

Kaynak proje: `<workspace>/hermes-bots-studio-v8`.
APK: `<outputs>/HermesMobil-v8-v60.apk`.
Telefona aynı uygulama/sertifika üzerinden `install -r` ile yüklendi; veri silinmedi.
Telefon İndirilenler: `HermesMobil-v8-v60.apk`.

SHA-256: `4eebdb7ee01ce1951273246cc33bc84f3ea40fd0f418b36dc10fa90aa3edf35f`.
Sertifika SHA-256: `c22b26996797c11316c81fd292a83764ce2879adce9eb424bad586ab054ed34f`.

## Mesaj hatasının gerçek nedenleri ve düzeltmeler

1. Fiziksel cihazda `unknown method: session.activate` tekrarlandı. Canonical
   Hermes backend bu TUI yöntemini sunmuyor. Yalnız açık unsupported-method
   cevabında aynı kalıcı oturum `session.resume` ile bağlanıyor; kullanıcı mesajı
   tekrar gönderilmiyor.
2. Sonraki gerçek cihaz testinde `invalid_params` tekrarlandı. Canonical
   `prompt.submit` zorunlu tekil `submission_id` bekliyor. Protokol canonical
   snapshot veya açık unsupported-activate cevabından tanınıyor; eski standalone
   backend'e bilinmeyen ek parametre gönderilmiyor.
3. Sunucuda yanıt oluşmasına rağmen ekran boş kalabiliyordu. Runtime kimliğinden
   farklı kalıcı kimlikle gelen doğru sohbet olayının elenmesi düzeltildi.
   Final yanıtı, eksik akış parçasını tamamlıyor; yalnız `message.complete` gelirse
   balon oluşturuluyor. Aynı finalin tekrarında ikinci balon eklenmiyor.

## Medya ve görünüm

- Görsel, ses, video, HTML ve belge bağlantıları aynı mesaj görüntüleyicisine bağlı.
  Normal `[Video](...)`, `[PDF](...)` ve `![Ses](...)` biçimleri de türüne göre kart olur.
- Aynı kökenden gelen göreli `/api/media` ve dosya indirme yollarındaki çift
  kodlama düzeltildi. Yetki başlıkları başka kökene/yönlendirmeye taşınmıyor.
- Kart başlığı/tür simgesi, yükleme durumu, alınan bayt sayısı, tekrar deneme,
  oynat/duraklat ve kaydet kontrolleri mevcut. Dikey görsel önizlemesi küçültüldü;
  dokununca büyütme ve yakınlaştırma korunuyor.
- PDF sayfaları uygulama içinde açılıyor; sayfa geçişi var. Word/Excel vb. belgeler
  uygun MIME ve FileProvider okuma izniyle kurulu görüntüleyiciye açılıyor; Kaydet
  alternatifi var. Fiziksel Word görüntüleyici testi yapılmadı.
- Önceki görevde yarım kalan belge kartının eksik `TextButton` importu düzeltildi.
  Önceden yumuşatılan sistem çubukları ve küçük kalıcı sohbet menüsü korundu.

## Telefon botları

Botlar → **Bu telefonda**: Piko, Mırmır, Çıtır.
Tanımlar ve geçmiş telefondaki şifreli depoda tutulur; bu ekran Hermes Bot API'ında
bot/sohbet kaydı oluşturmaz veya gruplara eşitlemez. Çıkarım, Motor bölümünde
seçilen yerel AI düğümünde yapılır; telefon üzerinde LLM çalıştığı iddia edilmez.
Mevcut global model/provider tercihleri değiştirilmedi.

**Bir Hermes sohbetini ekle** kullanıcı eyleminden sonra yalnız seçilen konuşma
okunur. Son 16 kullanıcı/asistan iletisi, en çok 16.000 karakter, tek tur bağlamıdır.
Araç/sistem içeriği eklenmez. Bağlam sonraki turda kendiliğinden yenilenmez;
**Erişimi kaldır** ile anında temizlenir. Tüm sohbetleri arka planda tarama yok.

## Doğrulama

- Son kaynaklarda **1.674 test, 0 başarısız/hata/atlanan**.
- Android lint **0 hata, 92 uyarı**. Uyarılar sıfırmış gibi sunulmadı.
- APK imzası doğrulandı; fiziksel Samsung SM-S918B üzerinde kod 60 doğrulandı.
- Kullanıcının açık izniyle yalnız ayrı test sohbetinde **evren /
  deepseek-v4.1-flash** kullanıldı. Genel Hermes modeli değiştirilmedi.
- Telefonda gönderilen kısa mesaja **LIVE-OK** yanıtı klasik ekranda görüldü.
- Evren'in gerçek yanıtındaki kendi test medyalarımızdan görsel açıldı; PDF 1/1
  sayfası çizildi; ses/video kartları yüklendi, oynatma kontrolü çağrıldı ve
  oynatma hatası görülmedi. Bu, insanın tüm sesi dinleyerek kalite kabulü değildir.
- Test dosyaları mevcut yetkili Hermes dosya kanalında HTTP 200 verdi.
- Geçici `stay_on_while_plugged_in` ayarı test sonunda eski **0** değerine döndürüldü.
- Kanıtlar: `MOBILE_V60_TESTS.json`; `outputs/mobile-v60-*.xml/png`.

## Araç kullanımı ve kalan kabul sınırı

Sürüş güvenliği kilidi kaldırılmadı. Mevcut sesli araç oturumu korunuyor; görsel,
video ve belgeyi hareket halinde sürücüye açan bypass eklenmedi. Gerçek araçta
Android Auto ve sürüşte sesli akış bu turda fiziksel olarak sınanmadı.
Temel ayrım resmi [Android for Cars uygulama türleri](https://developers.google.com/cars/design/create-apps/app-types/overview)
ve [video uygulamalarının park/ses kuralları](https://developer.android.com/training/cars/parked/video)
ile kontrol edildi; AAOS ile Android Auto aynı özellikmiş gibi gösterilmedi.

## Koruma ve devam

Yalnız kaynak katmanına dokunuldu; gateway restart, Hermes update/pm/plugin,
model kurulumu veya GitHub yayını yapılmadı. Değişen dosyaların önceki kopyaları
`outputs/mobile-baseline-v60` altında. Kaynakta mevcut diğer değişiklikler korunur.
Video panelindeki çalışan görev alanına hareketli gösterge ve sıradaki aşama
vurgusu ayrıca uygulandı. Mac'te başka motor kaynakları değişmiş olduğundan
yalnız iki web dosyası kontrollü güncellendi; motor değişiklikleri ezilmedi.
