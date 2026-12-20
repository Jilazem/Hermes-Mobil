# Hermes Mobil — Resmî Uygulama Paritesi: Kilit ve Sağlayıcı Merkezi (20.12.2026)

Bu çalışma resmî Hermes mobil uygulamasındaki iki güçlü davranışı kendi Android uygulamamıza taşıdı: cihaz kilidiyle uygulama koruması ve salt okunur Sağlayıcılar merkezi.

## 1. Biyometrik / cihaz kilidi kapısı (`AppLockGate.kt`)

- `MainActivity`, `HermesApp` içeriğini `AppLockGate(enabled = settings.biometricLock)` ile sarar; ayar açıkken içerik cihaz kimlik doğrulaması olmadan çizilmez.
- Doğrulama `KeyguardManager.createConfirmDeviceCredentialIntent` üzerinden yapılır; PIN/desen/parmak izi/yüz aynı sistem ekranıyla sorulur.
- `AppLockLogic.GRACE_MS = 20.000 ms`: uygulama kısa sistem pencerelerine (izin, paylaşım) döndüğünde hemen kilitlenmez; arka planda bu süreyi aşan dönüşte yeniden kimlik ister. Bu süre resmî uygulamadan ölçülmedi; izin/paylaşım penceresi dönüşlerini kilitlememek için seçilmiş kullanıcı deneyimi değeridir ve `AppLockLogic.GRACE_MS` tek yerden değiştirilebilir.
- Cihazda güvenlik ayarı yoksa kilit ekranı açık yönlendirme verir: "Cihaz güvenliği ayarları" veya "Kilidi kapat ve devam et". Cihaz güvenliği olan cihazda kilitli ekrandan çıkış yolu yoktur; iptal sonrası otomatik döngüye girmek yerine "Kilidi aç" düğmesiyle yeniden dener.
- Ayar açıkken pencere `FLAG_SECURE` ile korunur (ekran görüntüsü ve son uygulamalar önizlemesi engellenir); ayar kapanınca bayrak kaldırılır.
- İptal/başarısızlık, `ActivityResultContracts.StartActivityForResult` sonucuna göre `denied` durumuna yazılır; hata loglanır, sessiz yutma yoktur.

## 2. Sağlayıcı merkezi (`ProviderCatalog.kt` + `ProvidersScreen.kt`)

- Ayarlar > Bağlantı grubuna yeni `Sağlayıcılar` kategorisi eklendi (`SettingsGroups.kt`, `SettingsScreen.kt`).
- Bağlı sağlayıcılar sunucudan gelen `ModelProvider` listesinden çizilir: aktif sağlayıcı en üstte, yeşil durum noktası, hesap/API anahtarı/sunucu rozeti, model sayısı ve kullanılamaz model sayısı.
- Bağlı olmayan sağlayıcılar katalogdan gelir: Nous Portal, OpenAI Codex, Anthropic, DeepSeek, Google AI Studio, Ollama Cloud, MiniMax, Z.AI, OpenAI; her biri hesap mı API anahtarı mı gerektirdiğini ve kısa yönlendirmeyi gösterir.
- Arama, Türkçe karakter katlamalı (`İ/I/ı`, `Ş/Ğ/Ü/Ö/Ç`) ad, slug ve rozet etiketi üzerinde çalışır. Eşleşen bağlı sağlayıcı "Diğer sağlayıcılar" listesinden çıkarılır.
- Ekran salt okunurdur; hesap ekleme sunucu yapılandırmasında yapılır. Liste boşsa "Modelleri yükle" düğmesi mevcut `onBotModelsLoad` akışını tetikler.
- Bilinmeyen ama bağlı bir slug varsa `Sunucu` rozetiyle gösterilir, katalogdaki bir sağlayıcıyla yanlış eşleştirilmez.

## 3. Değişen / eklenen dosyalar

- `app/src/main/java/com/hermes/mobile/ui/AppLockGate.kt` (yeni)
- `app/src/main/java/com/hermes/mobile/data/ProviderCatalog.kt` (yeni)
- `app/src/main/java/com/hermes/mobile/ui/ProvidersScreen.kt` (yeni)
- `app/src/main/java/com/hermes/mobile/MainActivity.kt`
- `app/src/main/java/com/hermes/mobile/ui/SettingsGroups.kt`
- `app/src/main/java/com/hermes/mobile/ui/SettingsScreen.kt`
- `app/src/test/java/com/hermes/mobile/AppLockLogicTest.kt` (yeni)
- `app/src/test/java/com/hermes/mobile/ProviderHubLogicTest.kt` (yeni)

## 4. Doğrulama kanıtı

- `./gradlew :app:compileDebugKotlin` → exit 0.
- Yeni testler: `AppLockLogicTest` 3/3, `ProviderHubLogicTest` 7/7, hata 0.
- Tam birim test paketi: `./gradlew :app:testDebugUnitTest` → 217 XML dosyası, 1824 test, 0 failure, 0 error, 0 skipped, exit 0. Rapor dizini: `app/build/test-results/testDebugUnitTest/` (ör. `TEST-com.hermes.mobile.AppLockLogicTest.xml`, `TEST-com.hermes.mobile.ProviderHubLogicTest.xml`).
- `./gradlew :app:assembleDebug` imza aşamasında durdu: `keystore/hermes-debug.jks` repoda yok (`validateSigningDebug`). APK bu oturumda üretilmedi; imza anahtarı eklenmeden bu adım çalışmaz.
- Cihaz/emülatör bağlı olmadığından ekranın canlı görsel kontrolü yapılmadı; derleme ve birim testleri doğrulama kanıtıdır.

## 5. Not

- Kilit, Android sistem kimlik doğrulama ekranına (`KeyguardManager.createConfirmDeviceCredentialIntent`) dayanır; bu sürümde ayrı `androidx.biometric` bağımlılığı veya uygulama içi BiometricPrompt ekranı kullanılmadı. Cihazın ayarladığı PIN/desen/parmak izi/yüz aynı sistem ekranıyla sorulur.
- Sağlayıcı kataloğu statik yönlendirme tablosudur; gerçek hesap/anahtar değerleri mobilde tutulmaz, sunucuda kalır.
