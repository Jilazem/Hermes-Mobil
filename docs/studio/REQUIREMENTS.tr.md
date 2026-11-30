# Hermes Bots Studio 8.0 — Ürün Tanımı ve Uygulama Görevi

Tarih: 6 Kasım 2026  
Kaynaklar: https://github.com/Jilazem/Hermes-Mobil ve https://github.com/cobusgreyling/grok-bot-templates

## 1. Kesin ürün kararı

Hermes Mobil'in içinde bir **Bots Studio** yer alacak: Grok Bot benzeri kullanıcı tarafından oluşturulabilir/özelleştirilebilir botlar, Dots benzeri proaktif takip ve zamanlanmış rutinler, ortak Hermes altyapısı, özgün hareketli şeker karakterler. Çalışan sohbet, profil, ses, telefon köprüsü, Android Auto, MCP, skills ve oturum özellikleri korunacak. Bağımsız bir Hermes sunucusu kopyası ya da her bot için ayrı kurulum yapılmayacak.

### Sıfır kurulum modeli

- Uygulamaya 49 Grok Bot şablonu, 47 skill tanımı, 10 ekip tanımı ve desteklenen rutin örnekleri *kurulum kataloğu* olarak dahil edilsin. Katalog çevrimdışı görüntülenebilsin; ilk kurulum ağ gerektirmesin. Bunlar **49 çalışan botun otomatik başlatılması** anlamına gelmez. Bot yalnız kullanıcı `Oluştur` dediğinde kalıcı kimlik edinir.
- Bütün yeni botlarda `model_binding = "inherit"`; `provider_override = null`, `model_override = null` ve düşünme düzeyi Hermes oturum varsayılanından devralınır. Kullanıcının bot oluşturmadan önce model seçmesi istenmesin.
- Runtime, çağrının yapıldığı anda Hermes sunucusundaki **gerçek etkin varsayılan sağlayıcı/model** çiftini çözsün; `"local"` gibi geçici model adı veya dosyaya gömülü Qwen/DeepSeek varsayımı KULLANILMASIN.
- Kullanıcı daha sonra bot bazında model/sağlayıcı, düşünme seviyesi, yetki, araçlar, ses ve avatarı seçebilsin. `inherit` botları global değişiklikleri takip etmeli; `override` botları etkilenmemeli. `Sıfırla → Hermes varsayılanı` sunulsun.
- Başlangıçta ayarlar değiştirilmediği için hiçbir özelliğin çalışması kullanıcıdan yeni sağlayıcı eklemesini istemesin. Gerçek model servisinin erişilebilirliği, sunucu yetkisi ve kapasite şartı ayrı.

## 2. Doğrulanmış mevcut temel (ana dal, inceleme 06.11.2026)

- Android: Kotlin + Jetpack Compose, README 7.6.1 preview, Android 8.0+, minimum SDK 26.
- `app/src/main/java/com/hermes/mobile/data/BotRoster.kt`: kalıcı `BotCard` zaten `profile`, `provider`, `model` taşıyor.
- `app/src/main/java/com/hermes/mobile/ui/BotRosterScreen.kt`: her bot için model seçimi mevcut.
- `app/src/main/java/com/hermes/mobile/ui/bots/CompanionFace.kt`: Jetpack Compose Canvas ile küçük göz kırpan karakterler mevcut. Yeniden kullanılmalı, değiştirilmesi kırılma yaratmamalı.
- `app/src/main/java/com/hermes/mobile/ui/bots/BotWorkspaceScreen.kt`: özel ajanlar, görevler, cihazlar ve Hermes profilleri yüzeyi var.
- `backend/bot_framework/models.py`: `Bot` modeli `model`, `think_mode`, `profile`, `tools` tutuyor; **ayrı sağlayıcı alanı ve model devralma sözleşmesi bulunmuyor**.
- `backend/bot_framework/chat.py`: `OpenAIResponder` boş model için `"local"` kullanıyor; bu **Hermes varsayılan model mirası değildir**. `LocalResponder` test doubles'dır; canlı model yanıtı sanılmamalı.
- `backend/bot_framework/api.py`: mevcut `GET /api/templates`, `POST /api/bots/from-template`, `GET/POST /api/bots`, sohbet ve dışa/içe aktarma uçları var. Aynı işlevler tekrar yazılmasın.
- İki upstream depo MIT lisanslı; içerik, lisans, provenance, kaynak commit ve versiyon ayrı ayrı takip edilsin.

## 3. Gereken mimari

```text
Hermes Mobile (Android / Jetpack Compose)
  ├─ Ana Asistan / Sohbet
  ├─ Bots Studio (hazır katalog, botlar, ekipler, ses/karakter)
  ├─ Görevler / Dots tarzı rutin merkezi
  ├─ Telefon / cihaz eylemleri / Android Auto
  └─ Ayarlar / izinler / model politikası
       │ HTTPS + Dashboard oturumu
       ▼
Hermes Gateway (tek otorite)
  ├─ Canonical server profiles / sessions / tools / subagents
  ├─ Bot catalog + template importer + bot registry
  ├─ Model policy resolver (inherit ↔ override)
  ├─ Capability + approval enforcement
  ├─ Job scheduler / event subscriptions / task journal
  └─ Notification delivery / sync / provenance
       │
       ├─ Local DGX/Spark modelleri (mevcut Hermes yapılandırması)
       └─ Hermes'te tanımlı diğer sağlayıcılar
```

**Otorite:** Bot/persona kaydı ve uygulama ekranında görülen izinler, gerçek çalıştırma izinlerinin yerine geçmez. Yürütme yetkisi sunucuda kontrol edilmelidir. Android telefon eylemlerinde cihazın bağımsız izin ve rıza denetimi korunmalıdır.

## 4. Grok şablon aktarımı

`grok-bot-templates/templates/**/template.yaml` dosyaları build-time Python/Node importer ile JSON kataloğuna dönüştürülsün. İçe aktarılan YAML şeması `schema/template.schema.json` ile doğrulansın. Kaynakta 49 template, 47 `skills/*/SKILL.md`, 10 `teams/*/team.yaml` tespit edildi. `routines/` ve `patterns/` ayrı indekslenerek gerçek sayıları otomatik hesaplanmalı; sabit sayı yazılmamalı.

Örnek alan eşlemesi:

| Grok alanı | Hermes alanı |
|---|---|
| `id`, `version`, `category` | `template_source_id`, `template_version`, `category` |
| `name`, `title`, `tagline` | `name`, `display_title`, `short_description` |
| `job`, `soul`, `working_style`, `never` | versiyonlu `system_instructions` bileşenleri |
| `sources`, `deliverable`, `first_task`, `no_data` | `input_contract`, `output_contract`, `first_run`, `no_data_policy` |
| `autonomy` | `desired_autonomy` (sunucu politikasınca daraltılır) |
| `approval_never`, `approval_ask` | sunucu tarafında enforce edilen yasak ve onay politikası |
| `plugins`, `skills` | Hermes capability / skill eşleme tablosu; karşılığı yoksa pasif uyarı |
| `routine`, `handoffs`, `team_role` | scheduler kuralı, kontrollü devretme ve ekip rolü |
| Grok'ta bulunmayan model alanı | `model_binding: inherit` |

İlk katalog açılışında tüm şablonlar salt okunur kalır; kurulunca kullanıcıya ait versiyonlu bot tanımı yaratılır. Upstream güncellemeler kullanıcı değişikliklerini ezmez. `share_safe` güvenilirlik garantisi DEĞİLDİR. Dış şablonların prompt/instruction içeriği kullanıcı denetiminde ve sınırlı yetkiyle kullanılmalı; template içine gömülmüş bağlantı, token, gizli anahtar veya beklenmeyen tool erişimi otomatik etkinleşmemeli. Katalog imzalanmış/commit-SHA ile sabitlenmiş build asset olmalı; güncelleme opsiyonel ve onaylı olsun.

## 5. Model yönlendirme sözleşmesi

Her botun ayarlarında:

```json
{
  "model_binding": "inherit",
  "provider_override": null,
  "model_override": null,
  "reasoning_override": null,
  "fallback_policy": "hermes_default",
  "effective_model": "server-resolved-read-only"
}
```

`effective_model` bir **sunucu yanıtı** olarak yalnız okumaya açık gösterilir; botun kalıcı depolama verisi olarak dondurulmaz. Hermes tarafında etkin global model değişince `inherit` botlar çağrı anında yeni modelde çalışır. Override'lı botlar ayrı tutulur. Botun model ID'si veya sağlayıcısı kaldırılmışsa `unavailable` göster, nedenini açıkla ve **izinsiz başka modele geçme**; fallback ancak açık politikayla. Model bilgisi unavailable olduğunda `local` gibi uydurma model adı gösterme. Eski `model` alanındaki boş değerleri `inherit`e migrate et; dolu değerleri sağlayıcı çözümlemesi mümkünse override olarak taşı; belirsizleri sessizce yanlış modele bağlama.

Özel bot backend'in `OpenAIResponder(bot.model or "local")` davranışı değiştirilmelidir. Hermes gateway ile model çözümleme API'si / adaptörü kurularak canonical Hermes session, tools ve izin sistemine bağlanmalı. Hem `BotCard` hem bot framework tanımı tek kimlik/policy resolver üzerinden temsil edilmeli; iki ayrı bot oluşturup geçmişi bölme.

## 6. Dots benzeri görev deneyimi

- Kullanıcı sorusundan `rutin oluştur`, `günlük özet`, `yanıt gelince bildir`, `dosya değişince karşılaştır` gibi eylemler önerilsin, **otomatik başlamasın**.
- Uygulamadan rutin adı, bot sahibi, olay/zaman/kriter, model politikası, kullanabileceği kaynaklar, bildirim türü, onay sınırı, iptal/duraklat ayarlansın.
- Scheduler sunucu tarafında kalıcı kuyruk kullansın: benzersiz görev anahtarı, `next_run_at`, çalışma denemeleri, idempotency, süre sınırı, sonuç/kanıt bağlantısı, retry sayısı ve kullanıcı denetimi.
- Telefon kapalıyken veya uygulama arka plandayken de sunucu görevi işleyebilir; bildirim gelmesi telefon bağlantısı, OS bildirim izni ve push altyapısına bağlıdır. Android'de sınırsız arka plan çalışması iddia edilmesin.
- E-posta gönderme, dosya silme, satın alma, üretim dağıtımı, ekran kontrolü gibi işlemler için ayrı onay; istenirse belirli izin kapsamlarında kalıcı politika. Android Accessibility/Shizuku ancak açık yetki verilmişse.
- Hafıza kullanımı kaynak, zaman, doğrulama düzeyi, kullanıcı seçimi ve silme politikasına tabi olsun; ayrı botların hafızası varsayılan olarak birleştirilmesin.

## 7. Marshmallow karakterler

- Haribo/Grok logoları ve birebir tasarımları kopyalanmasın. Özgün pastel, jelibon/marshmallow yüzlere sahip `CompanionFace` tasarım sistemi kurulsun.
- Compose Canvas/Rive veya eşdeğer düşük enerji tüketimli animasyon: `idle`, `listening`, `thinking`, `speaking`, `working`, `approval_wait`, `success`, `error`, `sleep`.
- Gözler dokunma konumu ve mesaj odaklarına kayar; düzenli göz kırpma; konuşurken mouth-open ses seviyesi ile; düşünürken hafif esneme/zıplama; onay beklerken durup bakma.
- Her bot için özgün renk, aksesuar, animasyon parametresi, TTS sesi; sabit kimlik tohumu ile cihazlar arası aynı görünüm.
- `reduce motion`, pil tasarrufu, low-power modu, 60 Hz/30 Hz adaptif render, konuşma/çalışma durumunda gerçek telemetry, sistem yetkileri açıkça görünür.

## 8. Minimum navigasyon

Alt navigasyon: **Asistan · Botlar · Görevler · Telefon · Ayarlar**. Tablet için Navigation Rail. Botlarda **Kütüphane · Benim botlarım · Ekipler**. Bot detayında tek sayfalık `Konuş / Çalıştır`, `Görevler`, `Model (Hermes varsayılanı)`, `Beceriler`, `İzinler`, `Ses ve yüz`, `Bellek/Geçmiş` sekmeleri. Kullanıcı tüm bilgileri ilk ekranda doldurmaz. `Şablondan bot oluştur` tek dokunuş; isteğe bağlı detaylar sonradan değiştirilir. Güçlü UI amaçları: dokunma alanı ≥48dp, Dynamic Type, TalkBack, 360dp telefonda taşma yok, landscape ve dark/light.

## 9. Uygulama sırası ve test kapıları

1. Ana dalın temiz durumunu ve 7.6.1 gerçek build/test bazını kaydet. Çalışma ayrı feature branch/worktree'de olsun.
2. İçe aktarma/validasyon CLI'ı, katalog, lisans ve kaynak provenansı. Altında 49 bot, 47 skill, 10 team kanıtı. Bilinmeyen skill veya plugin no-op + uyarı; sessiz yetki verme yok.
3. Mevcut bot depolarını inceleyip migration ile canonical bot identity ve `model_binding` uygulaması. Tüm yeni botlarda `inherit` testleri.
4. Sunucu model resolver ve API. Hem yerel hem bulut sağlayıcı, global model değişimi, override/fallback, invalid model, model offline ve eşzamanlı iki bot testleri.
5. Jetpack Compose Bot Studio UX; kurulum, arama, düzenleme, klonlama, kaldırma, model ayarları, oturum geçmişi ve ekipler. Android otomasyon ve ses özellikleri regresyonu.
6. Scheduler + görev journal + bildirim/izinler; yinelenen çalışma engeli, reboot ve bağlantı kopması senaryoları.
7. Original Candy Companion animasyonları; düşük güç ve erişilebilirlik testleri.
8. Gerçek telefon üzerinde end-to-end kabul; APK imzalama, gizlilik/izin denetimi, belge güncelleme. **Testler geçmeden dağıtım yapılmaz.**

### Kesin kabul senaryoları

- T01: Uygulamayı kur; Hermes bağlantısı hazır; model ayarı yapmadan `Araştırma` şablonundan bot oluştur → `inherit`, sunucunun gerçek varsayılan modeli ile yanıt.
- T02: Hermes global modelini değiştir → inherit bot yeni modelde, override bot eski seçili modelde kalır; aktif oturum davranışı belirlenmiş ve görünür.
- T03: Bir botta model override, diğer botta inherit; iki eşzamanlı konuşmada sağlayıcı/model karışmaz; profil/oturum izolasyonu.
- T04: 49 şablon çevrimdışı görünür, offline kurulum ön izlemesi çalışır; ağ gerekliyse çalıştırma için anlaşılır hata.
- T05: Şablondaki `approval_never` kuralı sunucuda uygulanır; prompt değişikliğiyle aşılmaz; araç yetkisi olmayan bot eylemi yapamaz.
- T06: Rutin oluştur/askıya al/iptal et, cihaz uygulaması kapanınca sunucu kuyruğu ve bildirim/teslim durumları ayrılır.
- T07: Model uç noktası yok → başarısızlık görünür, `LocalResponder` hayali başarı yanıtı canlı ekranda çıkmaz.
- T08: 360dp, geniş ekran, TalkBack ve reduced-motion senaryolarında UI çalışır.
- T09: Android Auto, mevcut Hermes sohbet, canlı ses, telefon köprüsü, yerel makrolar ve token saklama davranışı bozulmaz.
- T10: Şablon kaynağı ile kullanıcı tarafından değiştirilmiş bot sürümleri ayrılır; upgrade kullanıcı değişikliklerini ezmez; silmede önce onay alır.

## 10. Geliştirme ajanına görev metni

Hermes-Mobil'in `main` dalını ve iki upstream kaynağını incele. Amaç Grok Bot ve Dots kullanım alışkanlıklarını Hermes'in mevcut uygulama ve sunucu mimarisine uyarlamak; birebir marka/arayüz kopyası yapmak değil. Bu belgedeki bütün kabulleri sırayla uygula. **En önemli koşul:** hiçbir şablon veya bot oluşturma akışı kullanıcıdan model seçmesini istemeyecek; etkin Hermes varsayılanı runtime'da devralınacak. Zaten mevcut `BotRosterScreen`, `BotWorkspaceScreen`, `CompanionFace` ve bot-framework API tekrar yazılmayacak; çalışır kod korunup sağlamlaştırılacak. Kod tesliminde değiştirdiğin dosyaları, migration'ı, test sayılarını, gerçek cihaz kanıtını, uygulanamayan işleri ve son commit'i raporla. Model/fallback geçişlerinde yapılan gerçek çağrıları kanıtla. Eksik upstream özellikleri varmış gibi gösterme. Canlı `main` dalına otomatik merge/dağıtım yapma.
