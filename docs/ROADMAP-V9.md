# Hermes Mobil v9.0 — Revize Teknik Yol Haritası ve Uygulama Planı

Tarih: 09.12.2026 (Mimari İnceleme Sonrası Revize)
Baz Sürüm: `origin/main` (`f83d0e8`, v8.0.0-preview, `versionCode 64`)
Aktif Dal: `feat/v9-sprint1-temel`
Hedef: Hermes Mobil'i teknik borçtan arındırıp Android 16/17 çağına uyumlu, 4 sekmeli (`Sohbet | Akış | Asistanlar | Kontrol`) modern, yüksek performanslı birincil Android AI ajan istemcisine dönüştürmek.

---

## 0. Revize Uygulama Sırası (Rework Önleme & Atomik İş Kuralı)

Önceki sıralamada `Paket 1D` (Akış) ve `Paket 1F` (Proje Ağacı) Room ve Coil 3 olmadan JSON/`BitmapFactory` üzerine yazılacaktı; bu da 2 hafta içinde çifte göçe yol açacaktı. Yeni kesin sıra:

| Aşama | Kapsam | Durum |
| :--- | :--- | :--- |
| **Adım 0** | Paket 1A (`effd844`) doğrulama + `HermesAccessibilityService.onKeyEvent` (`canRequestFilterKeyEvents=true`) Kill Switch bağlantısı + `ROADMAP-V9.md` revizyonu | ✅ Tamamlanıyor |
| **Adım 1 (`1-HOTFIX`)** | Mikrofon kesin çözümü: Tek dokunuş `onClick` Dikte + ayrı Canlı Jarvis (`GraphicEq`) düğmesi + `AndroidVoiceRecorder` `synchronized`/`r.release()` sızıntı onarımı + `MainActivity` izin kapısı + Android Auto/Bluetooth ses korunumu | 🔄 Sırada |
| **Adım 2 (`2B+3A` Çekirdek)** | **Temel Altyapı:** Room + FTS4 veritabanı (`HermesDatabase`) ve Coil 3 (`ImagePipeline` + `SharedHttp`) entegrasyonu | 📋 Planlandı |
| **Adım 3 (`1D`)** | **Bağımsız Akış Sekmesi:** `X Akışı | Cronlar | Kaydedilenler`, sayfalı `feed-index.json`, `mediaType` (`photo/video/gif`), `threadText`, kalıcı `saved`/`dismissed` + Mac durum senkronu (Room & Coil 3 üstüne) | 📋 Planlandı |
| **Adım 4 (`1F` + `1E` + Kabuk)** | **2+1 Proje Ağacı** (Üstte yatay Alan Çipleri + Proje + opsiyonel 1 Alt-Proje + Breadcrumb) + **4 Sekmeli Alt Bar** (`Sohbet | Akış | Asistanlar | Kontrol`) + Asistanlar v2 | 📋 Planlandı |
| **Adım 5 (`1B` + `1C`)** | `SecretStore` (Tink AEAD + DataStore) göçü + `android-36` hedef yükseltme & Edge-to-Edge/FGS doğrulaması | 📋 Planlandı |
| **Adım 6 (`2A` + `2B` Kalan)** | Önce `:app` içi `ChatViewModel`/`SettingsScreen` bölünmesi → sonra çoklu Gradle modülleri + parçalı Markdown + 5 Compose UI testi | 📋 Planlandı |
| **Adım 7 (`3B-4B`)** | Outbox kuyruğu, Snooze, Live Updates, QR eşleştirme, Push onayları, HODOOR sekmesi, Offline STT ve `VirtualDisplay` Ar-Ge | 📋 Planlandı |

---

## 1. İcra ve Görev Dilimleme Kuralları (ZORUNLU)

1. **Atomik Görev Limiti (GX10/Yerel Model Güvenliği):** Her `kod-gelistirme` işi tek seferde **en fazla 2–3 hedef dosya** ve **tek doğrulama komutu** içerecek şekilde bölünür; geniş 10 dosyalık paketler tek işte verilmez.
2. **Durum Doğrulama Zorunluluğu:** Yeni iş açmadan önce `gorev_durum` + `git log -n 5` + `git status -s` her zaman kontrol edilir.
3. **Android Auto / Mola Regresyon Koruması:** Ses kaydedici, `AudioFocus` ve `SecretStore` değişikliklerinde `CarVoiceSession` / `HermesPanelScreen` ve Bluetooth SCO/HFP akışı doğrulanır.
4. **Test ve Derleme Kapısı:** Her adım `./gradlew testDebugUnitTest` (0 hata) + bağlı telefon (`adb install -r`) canlı kontrolüyle kapatılır.
