# Hermes Mobil `v10.3.1` Devir & Mimari Özeti (27 Aralık 2026)

Bu belge, **Hermes Mobil** (`com.hermes.mobile.v3`, `versionCode = 95`, `versionName = 10.3.1`) üzerinde yapılan **Open Bot Ekosistemi + CEO Yaşayan Beyin + 2. Göz / 2. Beyin (AvenoxBeyin) + Çoklu Model & `t/s` Telemetri + Hermes Sohbet İzolasyonu** çalışmalarının tam devir kaydıdır.

---

## 1. Üst Mimari — Çift Beyin & Kesin İzolasyon

| Katman | Rol & Yetki | Veri Konumu | Hermes Sohbetle İlişkisi |
| :--- | :--- | :--- | :--- |
| **1. Beyin — Mac Mini Hermes** | Ağır işler, 62 MCP sunucusu, RaporPro 4, kodlama, uzun oturumlar | Mac Mini `~/.hermes` (`:9150` / `:8646`) | **Sohbet** sekmesinin tek sahibidir. |
| **2. Beyin & 2. Göz — Telefon Botları & CEO** | Bağımsız yerel/bulut Open Bot filosu, **CEO Yaşayan Beyni**, **AvenoxBeyin Markdown Kasası**, **Ortak Havuzlar (Shared Pools)**, **Görev Panosu**, SMS/Mail/UYAP radarı | Yalnız telefonda `files/phone-bots/` + Tink AEAD `SecretStore` | **Tamamen ayrıdır.** Bot/API (`api_server` / `mobile_bot`) oturumları Hermes Sohbet duvarına/çekmecesine sızmaz; botlar kendiliğinden Hermes'e müdahale edemez. Yalnız kullanıcı açıkça isterse (`user_requested='true'`) müdahale/görev devri yapılır. |

---

## 2. Tamamlanan Ana Özellikler (`v10.0.0` → `v10.3.1`)

### A. 👑 CEO (Başmimar → CEO) & 5 Katmanlı Yaşayan Bilişsel Beyin (`v10.2.0`)
- **`CeoBrainStore.kt` (`files/phone-bots/ceo-brain.json` + okunabilir `CEO-BRAIN.md`):**
  1. **İlkeler & Patron Profili (`principles`)** — tekrar doğrulandıkça güçlenir (`×2`, `×3`...).
  2. **Açık Döngüler (`openLoops`)** — cevapsız SMS/mail, yaklaşan UYAP/takvim teslimi kapanana kadar unutulmaz.
  3. **Öğrenilmiş Dersler / Hata Aşısı (`lessons`)** — hatalardan ve filo denetimlerinden kalıcı kural çıkarır.
  4. **Önemli Kişiler (`contacts`)** — VIP kişi/kurum bağlamı.
  5. **Bot Filosu Karnesi (`botMetrics`)** — her botun çalışma, başarı, hata, son model, son `t/s` ve ortalama `t/s` hızı.
- **`CeoActions.kt` & `CeoDashboardScreen.kt`:**
  - `ceo_radar_scan`: SMS, WhatsApp/Telegram, Gmail/Outlook/Samsung Mail (OTP/şifre/banka satırları `RuleRuntime.secret` + `OpenBotImporter.redactSecrets` ile sansürlenir), UYAP Plus, 48s Takvim, Görev Panosu, Ortak Havuzlar, X Akışı ve açık döngüleri tek seferde tarar.
  - `ceo_brain_learn`, `ceo_fleet_audit`, `ceo_retire_bot` (arşive alır, geçmişi silmez, CEO'yu kaldıramaz, sabitli botları korur), `ceo_evolve_bot` (yönerge ve beceri geliştirir).
  - Eski `Başmimar` kaydı (`id = "basmimar"`) geçmişi korunarak otomatik `CEO` kimliğine yükseltilir.

### B. Ortak Havuzlar (Shared Blackboard) & CEO Otonom Problem Çözme (`v10.0.0` – `v10.1.1`)
- **`BotDirectoryCatalog.kt` & `BotPool.kt` & `MasterBotActions.kt` & `BotPoolScreen.kt`:**
  - Canlı `api.botdirectory.ai/api/bots` (955+ MIT bot) arama + tek dokunuş içe aktarma ve 4 hazır ekip şablonu (*Sinema & Video Prodüksiyon*, *Yazılım Mimarisi*, *Büyüme/X/SEO*, *Derin Araştırma*).
  - **Boş yanıt / yarım kalma kesin çözümü:** `max_tokens` `12_000`'e çıkarıldı; yaratıcı havuz slotları araçsız ve `thinking=false` koşar; boş görünür yanıt gelirse 1x otomatik kurtarma turu yapılır.
  - **CEO Otonom Onarım Döngüsü:** Boş/hatalı veya kelime ortasında kesilmiş (`looksTruncated`) slotları yakalayıp önce uzmanı kurtarma istemiyle yeniden çalıştırır; yine olmazsa CEO o dilimi bizzat devralıp tamamlar.

### C. Arka Plan Dayanıklılığı & Açık Kaynak Ekosistem Desenleri (`v10.0.1` – `v10.1.0`)
- **`AwaitReplyService.kt` + `LocalBotEngine.kt`:** `ECONNABORTED` arka plan soket kopması çözüldü — çoklu tutucu (`HOLDER_HERMES` / `HOLDER_LOCAL_BOT`), `PARTIAL_WAKE_LOCK`, `WifiLock (LOW_LATENCY)`, `pingInterval(20s)`, 3x akış-ortası yeniden bağlanma (`RESET_STREAM_MARKER`).
- **`OpenBotWorkspace.kt`, `OpenBotCompactor.kt`, `OpenBotSkillStore.kt`, `BotTaskBoard.kt`, `BotTaskBoardScreen.kt`:**
  - `Anil-matcha/suparagent` (Apache-2.0) + `HKUDS/nanobot` (MIT) uyarlaması: ortak çalışma alanı (`workspace/`), konu bazlı hafıza (`topics/*.md`), Dream sıkıştırma (`archive.md`), botlar arası gelen kutusu, otomatik bağlam sıkıştırma, `/` özel beceri seçici, Kanban görev panosu ve varsayılan kapalı `routine_draft`.

### D. Çoklu Model Sağlayıcıları + Canlı Model & `t/s` Hız Telemetrisi (`v10.2.1` – `v10.2.3`)
- **`OpenBotProviders.kt` & `BotPages.kt`:**
  - 6 sağlayıcı: **Yerel (Spark)** · **Hermes (Tüm Modeller)** (`:8646` canlı `/api/model/options` listesi) · **Google Gemini** (`generativelanguage.googleapis.com/v1beta/openai`) · **Agnes AI** (`apihub.agnes-ai.com/v1`) · **xAI Grok** · **OpenAI** · **Özel OpenAI Ucu**.
  - Tüm API anahtarları yalnızca telefonun **Tink AES256-GCM `SecretStore`** kasasında saklanır (kaynak kodda/APK'da/Git'te 0 anahtar).
  - Gemini HTTP 400 önlemi (`chat_template_kwargs` yalnız Spark/Agnes için gönderilir), canlı **"Bağlantıyı Test Et & Modelleri Çek"** düğmesi ve CEO panosunda tek dokunuş motor geçişi.
  - **Canlı `t/s` Hız Göstergesi:** `BotTalkScreen` (üst çubuk + her yanıt altı), `BotHubScreen` (kahraman kart + tüm bot satırları), `BotPoolScreen` (her uzman dilimi) ve `CeoDashboardScreen` (Filo Karnesi) ekranlarında model + canlı/ortalama `t/s` + token sayısı görünür.

### E. Bağımsız 2. Beyin Kasası (AvenoxBeyin MIT) + Bot Harness + Kesin Hermes İzolasyonu (`v10.3.0` – `v10.3.1`)
- **`BotSecondBrain.kt` & `SecondBrainScreen.kt` (`avenoxai/avenoxbeyin` MIT v3.40.0):**
  - Obsidian uyumlu gerçek `.md` klasörleri (`000-Inbox`, `100-Command-Center`, `300-Projects`, `500-Knowledge`, `daily`, `900-Archive`), YAML frontmatter, `[[wikilink]]` grafiği, güven eşikli Türkçe + esas no (`2025/733`) araması, `visibility: private` gizlilik kalkanı, `brain_today` ve `brain_doctor`.
- **`BotHarness.kt`:**
  - Pre-Turn Grounding (yalnız `≥%35` güvenli 2. Beyin notu bağlanır), Post-Turn kalite denetimi, **👁️ 2. Göz (`hermes_inspect_sessions`)** ve **🚀 İsteğe Bağlı Bot → Hermes Görev Devri / Müdahale (`hermes_dispatch_task`, opsiyonel `session_id`)**.
- **Kesin İzolasyon (`v10.3.1`):**
  - Hermes Sohbet ekranından `BotStrip` kaldırıldı; `api_server` / `mobile_bot` oturumları Hermes Sohbet duvarı ve çekmecesinden gizlendi; `:8646` çağrıları `X-Hermes-Session-Key: mobile-bot:<id>` ile izole edildi; Botlar sekmesindeki "Hermes ajanları" varsayılan kapalı katlanır satıra alındı; `hermes_dispatch_task` politika kapısıyla `user_requested='true'` olmadan kilitlendi.

---

## 3. Cihaz, Derleme ve Doğrulama Durumu (27.12.2026)

- **Kilitli Paket (Tek Uygulama Kuralı):** Yalnız `com.hermes.mobile.v3` (`versionCode = 95`, `versionName = 10.3.1-preview`, `targetSdk = 36`).
- **Kurulu Cihaz:** Galaxy S23 Ultra (`SM-S918B`, `R5CW92BA41B`) — canlı çalışıyor (`RUNNING_PID = 30895`, `HERMES_CRASHES = NONE`).
- **Tink Kasası (Yalnız Cihazda):** Agnes TokenPlan, Hermes API ve aktif resmî Gemini API anahtarları telefona şifreli aktarıldı; `.provider-seed.json` silindi.
- **Google Drive APK Yedeği:** `G:\Drive'ım\007-HERMES\05-RAPORLAR-CIKTILAR\hermes-mobil-apk\Hermes-Mobil-v10.3.1-bot-hermes-izolasyon-arm64-debug.apk` (`64.8 MB`, anahtarsız temiz derleme).
- **Testler:** `com.hermes.mobile.bots.*`, `PhoneBotsTest`, `AwaitLifecycleTest`, `EkranProbuTest`, `HomeFeedLogicTest` — **tamamı geçti (0 hata)**.

---

## 4. Sonraki Oturum İçin Devam Önerileri

1. **2. Beyin (AvenoxBeyin) ↔ Drive / Mac Opsiyonel Yedekleme:** Telefon kasasındaki `files/phone-bots/beyin/*.md` notlarının kullanıcı isteğiyle ZIP veya Drive/Obsidian klasörüne tek dokunuş dışa aktarımı.
2. **Dış Ağ (4G/5G) `Hermes (Tüm Modeller)` Erişimi:** Ev ağı dışındayken de `:8646` kullanılmak istenirse patron onayıyla Mac Mini Caddy (`srv9`) içine `/hermes-v1/* -> 127.0.0.1:8646` rotası eklenebilir (şu an doğrudan `Agnes AI` ve `Google Gemini API` 4G/5G'de zaten çalışıyor).
3. **Kablosuz ADB İpucu:** Windows `adb mdns services` boş dönerse Mac Mini üzerinden `dns-sd -L adb-R5CW92BA41B-AUJw4A _adb-tls-connect._tcp local` ile S23 Ultra'nın güncel TLS portu ~1 saniyede bulunup `adb connect 192.168.1.146:<port>` ile bağlanabilir.
4. **Arka Plan Köprü Servisi:** Win11'de `C:\Users\gokha\.claude-mobil-kapi\tunnel_supervisor.py` (Hermes Mobil Kapı MCP + OpenBot Computer Use) çalışır durumda bırakıldı.
