# Hermes Mobil v9.0 — Detaylı Teknik Yol Haritası ve Uygulama Planı

Tarih: 08.12.2026
Baz Sürüm: `origin/main` (`f83d0e8`, v8.0.0-preview, `versionCode 64`)
Çalışma Worktree'si: `/Volumes/EX/80-YEREL/hermes-workspace/wt-v9-sprint1` (`feat/v9-sprint1-temel`)
Hedef: Hermes Mobil'i teknik borçtan arındırıp Android 16/17 çağına tam uyumlu, 2026 açık kaynak ajan ekosisteminin (OpenClaw Android, OpenBot, Buddy Android, Zeruel, Skiff, PhoneHand, LUI) en güçlü desenlerini birleştiren birincil Android AI ajan istemcisine dönüştürmek.

---

## 0. Mevcut Durum ve Ölçülen Temel Metrikler (`origin/main`)

- Ana kod: 300 Kotlin dosyası, 70.825 satır (`app/src/main/java/com/hermes/mobile/`)
- Testler: 200 birim testi (`app/src/test`), 0 UI/instrumented test (`app/src/androidTest`)
- Derleme ortamı: `compileSdk = 35`, `targetSdk = 35`, `compose-bom = 2024.10.01`, Kotlin `2.0.21`, AGP `8.7.3`
- Yerel native paketler: `app/libs/sherpa-onnx-1.13.8.aar` (~50 MB), `onnxruntime-java-bridge-1.28.0.aar`, LiteRT WakeWord
- Tespit edilen God-File'lar (toplam >12.500 satır):
  1. `ChatViewModel.kt` — 3.548 satır
  2. `ui/SettingsScreen.kt` — 2.924 satır
  3. `MainActivity.kt` — 2.062 satır
  4. `ui/ChatScreen.kt` — 1.993 satır
  5. `ui/SessionDrawer.kt` — 1.969 satır
- Kritik kod kokuları:
  - `EncryptedSharedPreferences` (`androidx.security:security-crypto:1.1.0-alpha06` deprecated): 37 kullanım
  - `BitmapFactory` doğrudan decode: 14 kullanım (merkezi LRU / Coil yok)
  - `runBlocking`: 3 aktif çağrı (`PhoneTools.kt:541, 560, 585`)
  - `AndroidManifest.xml:84`: `android:appCategory="game"` gereksiz/yanlış kategori
  - Tek dosya JSON önbellek (`SessionCache.kt`, 32 MB limit) — Room / FTS5 / çevrimdışı Outbox yok

---

## 1. Sprint 1 — Sağlamlık, Güvenlik Kapısı ve Platform Hazırlığı (P0)

### Paket 1A: Donanım Kill Switch, Sert Onay Kapısı, Manifest, ANR ve 16 KB Denetimi (İLK AKTİF PAKET)
- **Hedefler:**
  1. Donanım **Acil Durdurma (Kill Switch)** çekirdeği (`data/AgentKillSwitch.kt`): çift Ses Kısma tuşu, bildirim aksiyonu veya sesli "DUR" komutuyla tüm aktif telefon otomasyonunu (`FullControl`, `PhoneTools`, `HermesAccessibilityService`) milisaniyede durduran, sıfır bağımlılıklı, birim testli güvenlik kapısı ekle ve `PhoneTools` / `FullControl` giriş noktalarına bağla.
  2. **Sert Android Onay Kapısı (`data/ActionSafetyGate.kt`) + Hash-Zincirli Güven Defteri (`data/TrustLedger.kt`):** Android katmanında "Gönder / Öde / Sil / Ara / Onayla" hassas aksiyonlarını ve `FLAG_SECURE` ekranlarını otomatik yakalayan kural motoru + SHA-256 hash zincirli denetim defteri (birim testli).
  3. `PhoneTools.kt` içindeki `runBlocking` çağrılarını (`541, 560, 585`) ana iş parçacığı koruması (Main-thread guard + timeout) veya `suspend` karşılıklarıyla güvenli hale getir.
  4. `app/src/main/AndroidManifest.xml:84` içindeki `android:appCategory="game"` etiketini `android:appCategory="productivity"` yap (veya kaldır).
  5. `app/libs/*.aar` içindeki tüm `.so` ikilileri için 16 KB ELF LOAD segment alignment denetimi yapan doğrulama betiği (`scripts/check_16kb_alignment.py`) yaz ve gerçek raporunu `docs/16KB-ALIGNMENT-REPORT.md` dosyasına kaydet.
- **Kabul Ölçütleri:**
  - `AgentKillSwitchTest`, `ActionSafetyGateTest`, `TrustLedgerTest` dahil tüm `./gradlew testDebugUnitTest` testleri %100 yeşil.
  - `scripts/check_16kb_alignment.py` çalıştırılmış ve `docs/16KB-ALIGNMENT-REPORT.md` gerçek ELF çıktısıyla oluşturulmuş.
  - `AndroidManifest.xml` temizlenmiş ve `git diff --stat` yalnız Paket 1A kapsamındaki dosyaları içeriyor.

### Paket 1B: Güvenlik Sertleştirme — SecretStore (Tink + DataStore) ve Zorunlu Onay Kapısı
- **Hedefler:**
  1. `EncryptedSharedPreferences` kullanımını tek bir `SecretStore` arayüzü arkasında topla; Google Tink AEAD + Android Keystore + bozuk anahtar kurtarma (AEADBadTagException / KeyStoreException recovery) ile güvenli geçiş katmanı kur.
  2. **Sert Android Onay Kapısı (`ActionSafetyGate`):** LLM kararına bırakmadan Android katmanında "Gönder / Öde / Sil / Ara" butonlarını ve `FLAG_SECURE` (bankacılık/şifre) yüzeylerini otomatik durdurup onay isteyen kural motoru + hash-zincirli **Güven Defteri (`TrustLedger`)** (Zeruel + PhoneHand + Buddy deseni).
- **Kabul Ölçütleri:**
  - Keystore bozulma simülasyonunda uygulama çökmeden kurtarılıyor (unit test).
  - `FLAG_SECURE` ve hassas aksiyon kuralları birim testleriyle kanıtlı.

### Paket 1C: SDK ve Bağımlılık Modernizasyonu
- **Hedefler:**
  - `compileSdk = 36`, `targetSdk = 36` (Android 16+), Compose BOM 2026 güncel sürüm, Kotlin / AGP uyumlu yükseltme; 16 KB page-size uyumlu `.aar` güncellemeleri.
  - Eski `wt-*` worktree'lerin güvenli temizlik listesi ve CI doğrulama iş akışı (`.github/workflows/android-ci.yml`).

---

## 2. Sprint 2 — Mimari Modülerleştirme ve Performans (P1)

### Paket 2A: God-File Parçalama ve İlk Çok-Modüllü Yapı
- `ChatViewModel.kt` (3.548 satır) -> `ChatStreamCoordinator`, `ChatMediaController`, `ChatVoiceBridge`, `ChatApprovalHandler` sınıflarına bölünür; ViewModel yalnızca state birleştirici olarak kalır (<800 satır).
- `SettingsScreen.kt` (2.924 satır) -> sekme/bölüm başına ayrı Composable dosyalarına ayrılır (`SettingsGatewaySection`, `SettingsVoiceSection`, `SettingsSafetySection`, `SettingsDiagnosticsSection`).
- İlk Gradle modülleri ayrıştırılır: `:core:model`, `:core:security`, `:core:network`.

### Paket 2B: Medya Pipeline, Markdown ve Compose Performansı
- 14 doğrudan `BitmapFactory` çağrısı merkezi `ImagePipeline` (Coil 3 veya OkHttp + bellek/disk LRU önbellek) arkasına taşınır.
- `Markdown.kt` (1.165 satır) için uzun mesajlarda ve düşünme bloklarında parçalı (chunked) LazyColumn render uygulanır.
- Compose Compiler Metrics + Baseline Profile (`androidx.profileinstaller`) eklenir.
- Kritik 5 kullanıcı akışı için `app/src/androidTest` Compose UI test paketi oluşturulur (mesaj + streaming/stop, ClarifyCard, ApprovalCenter, fotoğraf paylaşımı, ekran döndürme).

---

## 3. Sprint 3 — Hermes Ekosistem Gücü ve OpenClaw/OpenBot UX (P2)

### Paket 3A: Room + FTS5 Yerel Bellek ve Çevrimdışı Outbox Kuyruğu
- `SessionCache.kt` tek-dosya 32 MB JSON yerine Room + FTS5 tablosu: anlık çevrimdışı tam metin arama, hızlı soğuk açılış.
- **Çevrimdışı Mesaj Kuyruğu (Outbox):** Bağlantı koptuğunda mesaj ve ekler yerel kuyruğa alınır, WebSocket geri geldiğinde sırayla gönderilir.
- **Gateway ve Oturum Bazlı Kalıcı Taslak (Draft):** Gateway veya sohbet değiştirirken yarım kalan metin ve ekler silinmez.

### Paket 3B: Akıllı Oturum Yönetimi ve Android 16/17 Live Updates
- **Oturum Erteleme (Snooze):** Uzun bas -> 1 saat / Bu akşam 18:00 / Yarın 09:00 / Gelecek hafta; gerçek yanıt veya süre bitiminde geri uyanır (OpenClaw deseni).
- **Otomasyon / Cron İzolasyonu:** Cron ve sistem oturumlarını normal sohbetlerden ayırıp "Otomasyonlar" görünümünde toplama.
- **Android 16/17 Live Updates (`ProgressStyle` / `MetricStyle`):** Görev Hattı işlerini (rapor-destek, ek-rapor, video render) kilit ekranında ve durum çubuğu çipinde canlı ilerleme + semantic color (güvenli/uyarı/onay bekliyor) ile gösterme.
- **Doze Dayanıklı Push / Bildirimden Onay:** UnifiedPush / ntfy (veya self-hosted köprü) ile arka planda uyanıp bildirimden tek dokunuşla "Onayla / Reddet".

### Paket 3C: Sıfır Ayarlı QR Eşleştirme ve OpenRPC Kontrat El Sıkışması
- 2 dakikalık tek seferlik QR kod ile Gateway URL + token + Tailscale adresini tek adımda ekleme + Mac'ten cihaz erişimini anında iptal edebilme (OpenBot / OpenClaw deseni).
- Çoklu Gateway eşzamanlı bağlantı + "Yalnız odaklanmış Gateway cihaz komutlarına sahiptir" kuralı.
- `gateway-contract.openrpc.json` sürüm/uyumluluk el sıkışması.

---

## 4. Sprint 4 — Süper Ajan Katmanı ve Dağıtım (P2/P3)

### Paket 4A: VirtualDisplay Arka Plan Ajanı, Yüzen Baloncuk ve "Göstererek Öğretme"
- Shizuku / Wireless Debugging üzerinden görünmez `VirtualDisplay` üzerinde ajan çalıştırma (kullanıcı kendi ekranını kullanmaya devam eder — Buddy Android deseni).
- Yüzen durum baloncuğu + yan tuş (`ACTION_ASSIST`) kilit ekranı asistan kartı (Skiff deseni).
- "Göstererek Öğretme" (Shows You How) overlay modu: hassas uygulamalarda ajanın tıklamak yerine adım adım hedefi vurgulaması.
- Android 16/17 **AppFunctions** 1. kademe entegrasyonu (3 kademeli aksiyon merdiveni: AppFunctions -> Accessibility -> Vision).

### Paket 4B: Native Hermes Kontrol Merkezi, Offline STT ve Uygulama İçi Güncelleyici
- Native **HODOOR / Bellek / Görev Hattı** sekmesi: açık MCP'leri tek tuşla uyutma, MEMORY görüntüleme/düzenleme, canlı Görev Hattı kartları.
- Sherpa-ONNX offline Türkçe STT (mevcut TTS motorunun yanına çevrimdışı dikte) + RTT tabanlı otomatik Mac (:8174) <-> yerel EMA geçişi.
- SHA-256 doğrulamalı tek tık uygulama içi APK güncelleyici + sürüm geri alma (Ares / OpenClaw deseni) + opsiyonel Wear OS eşlikçi modülü.

---

## 5. İzleme ve İcra Kuralı
- Her paket izole git dalında/worktree'de yürütülür.
- Her pakette `./gradlew testDebugUnitTest` + ilgili yeni birim/UI testleri ve lint kapısı geçmeden birleştirilmez.
- Büyük kodlama paketleri İki-Beyin protokolüyle `kod-gelistirme` uzmanına devredilir; teslim sonrası `default` (Planlayıcı & Denetçi) gerçek Gradle derleme/test çıktısını bizzat doğrular.
