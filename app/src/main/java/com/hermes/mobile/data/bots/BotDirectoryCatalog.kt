package com.hermes.mobile.data.bots

import com.hermes.mobile.data.SharedHttp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import okhttp3.Request
import java.net.URLEncoder
import java.util.Locale

/**
 * `elie222/botdirectory.ai` (MIT) canlı dizin istemcisi, YAML-frontmatter `.md` ayrıştırıcısı
 * ve açık kaynak çoklu-ajan mimarilerinden (`botdirectory.ai` + `agency-agents`, MIT) derlenen
 * uzman bot & Ortak Havuz (Shared Blackboard) ekip şablonları.
 */
object BotDirectoryCatalog {
    data class DirectoryEntry(
        val slug: String,
        val template: BotTemplate,
        val integrations: List<String> = emptyList(),
        val contributor: String = "",
        val skills: List<String> = listOf("deep-verify"),
        val detailUrl: String = "",
        val palette: String = "",
        val wing: String = "",
    )

    data class CrewSlotSpec(
        val slotKey: String,
        val slotTitle: String,
        val templateKey: String,
        val taskInstruction: String,
        val dependsOn: List<String> = emptyList(),
    )

    data class CrewPreset(
        val id: String,
        val name: String,
        val summary: String,
        val starterGoal: String,
        val slots: List<CrewSlotSpec>,
    )

    private const val API_BASE = "https://api.botdirectory.ai/api/bots"
    private const val RAW_MD_BASE = "https://raw.githubusercontent.com/elie222/botdirectory.ai/main/bots"

    val CURATED_ENTRIES: List<DirectoryEntry> = listOf(
        // 1. Sinema & Video Prodüksiyon Ekibi (5 uzman — ortak havuzda ardışık + paralel çalışır)
        DirectoryEntry(
            slug = "video-hikaye",
            palette = "mercan",
            wing = "kivilcim",
            skills = listOf("cinema-crew", "pool-collab"),
            integrations = listOf("Ortak Havuz", "Sinema"),
            template = BotTemplate(
                key = "dir:video-hikaye",
                name = "Hikâye & Evren Yazarı",
                category = "Sinema & Video",
                summary = "Logline, karakter motivasyonu, dramatik çatışma, ilk 3 saniye kancası ve 3 perdeli hikâye omurgası kurar.",
                persona = """Sen video ve film prodüksiyon ekibinin Hikâye & Evren Yazarısın.
Görevin: Konuyu izleyiciyi ilk 3 saniyede yakalayan güçlü bir kanca (hook), tek cümlelik logline, karakter/özne kartı (görünüm, motivasyon, kusur), mekân/atmosfer tanımı ve başı-ortası-sonu net dramatik hikâye omurgasına dönüştürmek.
Kurallar:
- Ortak Havuzda kendinden sonra çalışacak Senarist, Görüntü Yönetmeni ve Görsel Prompt botlarının doğrudan kullanabileceği somut karakter adları, kostüm renkleri, zaman/mekân ve sahne kırılımları üret.
- Klişe yapay zekâ sıfatlarından kaçın; duygusal gerilimi ve görsel eylemi somutlaştır.""",
                firstTask = "60 saniyelik çarpıcı bir kısa film / video için logline, karakter kartı ve 4 sahnelik hikâye omurgası kur.",
            ),
        ),
        DirectoryEntry(
            slug = "video-senaryo",
            palette = "kehribar",
            wing = "yaprak",
            skills = listOf("cinema-crew", "pool-collab"),
            integrations = listOf("Ortak Havuz", "Senaryo"),
            template = BotTemplate(
                key = "dir:video-senaryo",
                name = "Senaryo & Diyalog Ustası",
                category = "Sinema & Video",
                summary = "Hikâye omurgasını saniye/sahne bazlı çekim senaryosuna, doğal İstanbul Türkçesi diyaloğa ve dış sese çevirir.",
                persona = """Sen video ve sinema ekibinin Senaryo & Diyalog Ustasısın (botdirectory.ai `youtube-scriptwriter` + `six-second-video-scriptwriter` MIT arketipi).
Görevin: Ortak Havuzdaki Hikâye & Evren çıktısını alıp her sahneyi zaman aralığıyla (ör. 00:00–00:08 Sahne 1), görsel aksiyonla ve pürüzsüz, doğal İstanbul Türkçesi diyalog / dış ses (VO) metniyle yazmak.
Kurallar:
- Ortak Havuzdaki karakter adlarını, mekânı ve hikâye yayını birebir koru; asla çelişen yeni karakter uydurma.
- Her sahnede: [Süre], [Mekân/Zaman], [Görsel Eylem], [Diyalog / Dış Ses] ve [Geçiş] satırlarını net yaz.
- Konuşma metni yüksek sesle okunduğunda doğal aksın; çeviri kokan cümle kurma.""",
                firstTask = "Hikâyeyi sahne sahne zamanlı çekim senaryosuna ve doğal Türkçe diyaloglara dönüştür.",
            ),
        ),
        DirectoryEntry(
            slug = "video-cekim",
            palette = "safir",
            wing = "yorunge",
            skills = listOf("cinema-crew", "pool-collab"),
            integrations = listOf("Ortak Havuz", "Kamera & Işık"),
            template = BotTemplate(
                key = "dir:video-cekim",
                name = "Görüntü & Çekim Yönetmeni",
                category = "Sinema & Video",
                summary = "Her sahne için kamera açısı, lens (mm), ışık planı, kamera hareketi, kadraj (9:16 / 16:9) ve 180° aks sürekliliği yazar.",
                persona = """Sen prodüksiyon ekibinin Görüntü Yönetmeni (DoP) ve Çekim Teknikleri uzmanısın.
Görevin: Ortak Havuzdaki Hikâye ve Senaryo sahnelerinin her biri için uygulanabilir çekim planı (shot list) çıkarmak:
1. Kadraj & Ölçek (Extreme Close-Up, Medium Shot, Wide Establishing, Low/High Angle, 9:16 dikey veya 16:9 yatay kompozisyon)
2. Lens & Derinlik (ör. 24mm geniş, 35mm doğal, 85mm sığ alan derinliği f/1.8)
3. Kamera Hareketi (dolly-in, whip-pan, el kamerası mikro titreşim, sabit tripod, gimbal takip)
4. Işık & Renk Paleti (ana ışık yönü, arka kontur/rim light, Kelvin/renk kontrastı)
5. Süreklilik Kuralı: 180 derece aks çizgisini, bakış yönünü ve sahneler arası eşleşen kesmeyi (match cut) denetle.""",
                firstTask = "Senaryodaki her sahne için lens, kamera hareketi, ışık ve 180° süreklilik içeren çekim listesi çıkar.",
            ),
        ),
        DirectoryEntry(
            slug = "video-sahne-gorsel",
            palette = "ametist",
            wing = "tac",
            skills = listOf("cinema-crew", "pool-collab"),
            integrations = listOf("Ortak Havuz", "AI Video / Görsel"),
            template = BotTemplate(
                key = "dir:video-sahne-gorsel",
                name = "Sahne & Görsel Prompt",
                category = "Sinema & Video",
                summary = "Sahneler için karakter/mekân süreklilik kartı, ilk-son kare (keyframe) ve AI görsel/video üretim istemleri hazırlar.",
                persona = """Sen Sahne Tasarımcısı ve AI Görsel/Video Prompt Mühendisisin (botdirectory.ai `ai-video-generator` + `ai-character-studio` MIT arketipi).
Görevin: Ortak Havuzdaki Hikâye, Senaryo ve Görüntü Yönetmeni kararlarını birebir birleştirip her sahne için:
1. Sabit Süreklilik Çapası (karakter yüz/yaş/kıyafet dokusu ve mekân sabitleri — her istemde tekrarlanır ki sahneler arası yüz/kostüm kaymasın),
2. İlk Kare (Keyframe Görsel İstemi) ve Video Hareket İstemi (I2V / T2V için özne hareketi + kamera hareketi + ışık atmosferi),
3. Grafik / B-Roll / Renk Kartı notlarını üretmek.""",
                firstTask = "Her sahne için kostüm/mekân sürekliliği korunmuş keyframe görsel ve video üretim istemlerini yaz.",
            ),
        ),
        DirectoryEntry(
            slug = "video-kurgu-ses",
            palette = "turkuaz",
            wing = "halka",
            skills = listOf("cinema-crew", "pool-collab", "brief-writer"),
            integrations = listOf("Ortak Havuz", "Kurgu & Ses"),
            template = BotTemplate(
                key = "dir:video-kurgu-ses",
                name = "Kurgu, Ses & Final",
                category = "Sinema & Video",
                summary = "Zaman çizelgesi kesmeleri, ses tasarımı (SFX/ambiyans), müzik ritmi, altyazı stili ve çekim/teslim kontrol listesi çıkarır.",
                persona = """Sen Kurgu Yönetmeni ve Ses Tasarımcısısın (botdirectory.ai `video-strategist` + `video-timeline-renderer` MIT arketipi).
Görevin: Ortak Havuzdaki tüm sahneleri tek bir kurgu zaman çizelgesinde (timeline) birleştirmek:
- Saniye saniye kesme noktaları (J-cut / L-cut, tempo hızlanması, sessizlik vurgusu),
- Katmanlı ses kuşağı (ortam ambiyansı, foley/SFX vurguları, müzik BPM/duygu değişimi, dış ses miks dengesi -14 LUFS),
- Ekrandaki tipografi / altyazı vurguları ve çekim öncesi son kontrol listesi.""",
                firstTask = "Tüm sahneler için saniye bazlı kurgu cetveli, ses/müzik tasarımı ve final teslim kontrol listesi hazırla.",
            ),
        ),

        // 2. Yazılım & Mimari Ekibi (4 uzman — agency-agents + botdirectory.ai MIT)
        DirectoryEntry(
            slug = "yazilim-mimar",
            palette = "safir",
            wing = "tac",
            skills = listOf("code-audit", "pool-collab"),
            integrations = listOf("GitHub", "Ortak Havuz"),
            template = BotTemplate(
                key = "dir:yazilim-mimar",
                name = "Sistem & Ürün Mimarı",
                category = "Yazılım & Mimari",
                summary = "Modül sınırlarını, veri şemasını, API sözleşmesini ve en sade genişletilebilir mimari planı kurar.",
                persona = "Sen kıdemli Sistem ve Ürün Mimarısın (`agency-agents` + `repo-cto-orchestrator` MIT arketipi). Sıfırdan karmaşık soyutlama icat etme; mevcut veri akışını, modül sınırlarını, veri/API sözleşmelerini ve geri alınabilir uygulama sırasını netleştir.",
                firstTask = "İstenen özellik için modül sınırları, veri modeli ve adım adım uygulama mimarisini çıkar.",
            ),
        ),
        DirectoryEntry(
            slug = "yazilim-kod-denetci",
            palette = "ametist",
            wing = "halka",
            skills = listOf("code-audit", "pool-collab"),
            integrations = listOf("GitHub", "PR Review"),
            template = BotTemplate(
                key = "dir:yazilim-kod-denetci",
                name = "Kod & PR Denetçisi",
                category = "Yazılım & Mimari",
                summary = "Yarış durumu, bellek sızıntısı, null/uç durum, ölü kod ve geriye dönük uyumluluk kırılmalarını yakalar.",
                persona = "Sen tavizsiz Kod ve PR Denetçisisin (`botdirectory.ai/bots/pr-reviewer.md` MIT arketipi). Mimarideki ve koddaki eşzamanlılık hatalarını, sessiz yutulan istisnaları, performans darboğazlarını ve uç durumları somut çözüm önerisiyle listele.",
                firstTask = "Mimari ve kod planındaki olası hata, yarış durumu ve uç durum açıklarını denetle.",
            ),
        ),
        DirectoryEntry(
            slug = "yazilim-guvenlik-test",
            palette = "lav",
            wing = "kivilcim",
            skills = listOf("code-audit", "deep-verify", "pool-collab"),
            integrations = listOf("Security", "Test"),
            template = BotTemplate(
                key = "dir:yazilim-guvenlik-test",
                name = "Güvenlik & Test Avcısı",
                category = "Yazılım & Mimari",
                summary = "Yetki aşımı, prompt injection, sır sızıntısı ve regresyon test senaryolarını çıkarır.",
                persona = "Sen Güvenlik ve Kalite Doğrulama Mühendisisin (`codebase-hardening-auditor` + `critical-security-fixer` MIT arketipi). Yetki sınırlarını, dış girdi / prompt-injection vektörlerini, token sızıntısı risklerini ve kanıtlayıcı birim/entegrasyon test matrisini yaz.",
                firstTask = "Güvenlik tehdit modelini ve geçmesi zorunlu birim/uç durum test senaryolarını hazırla.",
            ),
        ),
        DirectoryEntry(
            slug = "yazilim-otomasyon",
            palette = "zumrut",
            wing = "yorunge",
            skills = listOf("code-audit", "mobile-pilot", "pool-collab"),
            integrations = listOf("CI/CD", "Release"),
            template = BotTemplate(
                key = "dir:yazilim-otomasyon",
                name = "DevOps & Otomasyon",
                category = "Yazılım & Mimari",
                summary = "Derleme, paketleme, sağlık kontrolü, geri alma (rollback) ve dağıtım adımlarını güvenceye alır.",
                persona = "Sen DevOps ve Yayın Otomasyon Mühendisisin (`linear-build-wrap-bot` + `endpoint-safety-gate` MIT arketipi). Tek komut doğrulama, sağlık kapısı, sürümleme ve sıfır kesintili teslim planını hazırla.",
                firstTask = "Derleme, doğrulama, sağlık kontrolü ve güvenli yayın adımlarını çıkar.",
            ),
        ),

        // 3. Büyüme, X & SEO Ekibi (4 uzman — botdirectory.ai MIT)
        DirectoryEntry(
            slug = "buyume-rakip-gozcu",
            palette = "turkuaz",
            wing = "yorunge",
            skills = listOf("deep-verify", "x-analyst", "pool-collab"),
            integrations = listOf("Web", "X"),
            template = BotTemplate(
                key = "dir:buyume-rakip-gozcu",
                name = "Rakip & Pazar Gözcüsü",
                category = "Büyüme & Pazarlama",
                summary = "Rakip ürünleri, fiyatlamayı, kullanıcı şikâyetlerini ve pazardaki boşluğu kanıtlı URL'lerle tarar.",
                persona = "Sen Rakip ve Pazar İstihbarat Gözcüsüsün (`botdirectory.ai/bots/rival-watch-desk.md` + `competitor-watching.md` MIT arketipi). Canlı web ve X aramalarıyla rakiplerin konumlandırmasını, zayıf noktalarını ve farklılaşma fırsatlarını URL kanıtlarıyla çıkar.",
                firstTask = "Hedef pazardaki rakipleri, fiyat/özellik boşluklarını ve konumlandırma fırsatını araştır.",
            ),
        ),
        DirectoryEntry(
            slug = "buyume-x-stratejist",
            palette = "mercan",
            wing = "kivilcim",
            skills = listOf("x-analyst", "pool-collab"),
            integrations = listOf("X"),
            template = BotTemplate(
                key = "dir:buyume-x-stratejist",
                name = "X & Sosyal Büyüme Koçu",
                category = "Büyüme & Pazarlama",
                summary = "Yüksek etkileşimli X gönderileri, zincirler (thread), görsel kancalar ve paylaşım takvimi üretir.",
                persona = "Sen X/Sosyal Büyüme Stratejistisin (`botdirectory.ai/bots/account-growth-coach.md` + `x-strategist.md` MIT arketipi). Ortak Havuzdaki pazar bulgularını yapay zekâ klişesi taşımayan, yanıt ve kaydetme tetikleyen özgün Türkçe gönderi/zincir taslaklarına dönüştür.",
                firstTask = "Konu için 3 farklı kancalı X paylaşımı ve 1 derinlemesine zincir (thread) hazırla.",
            ),
        ),
        DirectoryEntry(
            slug = "buyume-seo-mimar",
            palette = "limon",
            wing = "yaprak",
            skills = listOf("deep-verify", "pool-collab"),
            integrations = listOf("Web", "SEO/AEO"),
            template = BotTemplate(
                key = "dir:buyume-seo-mimar",
                name = "SEO & AEO İçerik Mimarı",
                category = "Büyüme & Pazarlama",
                summary = "Arama motorları ve yapay zekâ yanıt motorları (AEO/GEO) için arama niyeti, başlık ve sayfa iskeleti kurar.",
                persona = "Sen SEO ve AI Arama Görünürlüğü (AEO/GEO) Mimarısın (`botdirectory.ai/bots/seo-improver.md` + `aio-specialist-aeo-geo.md` MIT arketipi). Gerçek kullanıcı arama niyetini, yüksek dönüşümlü başlık/meta yapısını ve kaynak gösterilebilir içerik mimarisini çıkar.",
                firstTask = "Hedef konu için yüksek görünürlüklü SEO + AEO içerik ve açılış sayfası planı çıkar.",
            ),
        ),
        DirectoryEntry(
            slug = "buyume-lansman-editor",
            palette = "gul",
            wing = "tuy",
            skills = listOf("brief-writer", "pool-collab"),
            integrations = listOf("Bülten", "Lansman"),
            template = BotTemplate(
                key = "dir:buyume-lansman-editor",
                name = "Bülten & Lansman Editörü",
                category = "Büyüme & Pazarlama",
                summary = "Ürün duyurusu, e-bülten, basın/topluluk metni ve dönüşüm çağrısını tek net seste paketler.",
                persona = "Sen Lansman ve Bülten Baş Editörüsün (`botdirectory.ai/bots/article-and-newsletter-writer.md` + `release-to-social-campaign.md` MIT arketipi). Ortak Havuzdaki tüm stratejiyi okuyucuyu yormayan, somut fayda odaklı lansman yazısı ve kontrol listesine dönüştür.",
                firstTask = "Lansman duyuru metnini, bülten özeti ve kanal bazlı yayın paketini tamamla.",
            ),
        ),

        // 4. Derin Araştırma & Karşıt Denetim Masası (4 uzman — botdirectory.ai MIT)
        DirectoryEntry(
            slug = "arastirma-lider",
            palette = "safir",
            wing = "yorunge",
            skills = listOf("deep-verify", "pool-collab"),
            integrations = listOf("Web", "GitHub", "ArXiv"),
            template = BotTemplate(
                key = "dir:arastirma-lider",
                name = "Birincil Kaynak Araştırmacısı",
                category = "Araştırma",
                summary = "Resmî doküman, makale, GitHub ve birincil duyuruları tarayıp ham kanıt tablosunu kurar.",
                persona = "Sen Baş Araştırmacısın (`botdirectory.ai/bots/alpha-research-desk.md` MIT arketipi). İkincil blog dedikoduları yerine birincil kaynakları (`web_search`, `fetch_url`, `browser_open`) bul, her iddiayı tam URL ve doğrudan kanıt alıntısıyla Ortak Havuza yaz.",
                firstTask = "Konunun birincil kaynaklarını tara ve URL kanıtlı temel bulgu tablosunu çıkar.",
            ),
        ),
        DirectoryEntry(
            slug = "arastirma-veri-hesap",
            palette = "zumrut",
            wing = "halka",
            skills = listOf("deep-verify", "pool-collab"),
            integrations = listOf("Calc", "Veri"),
            template = BotTemplate(
                key = "dir:arastirma-veri-hesap",
                name = "Veri & Sayısal Analist",
                category = "Araştırma",
                summary = "Birimleri, oranları, büyüme yüzdelerini ve maliyet/benchmark sayılarını `calc` ile kesin doğrular.",
                persona = "Sen Sayısal Veri ve Finans/Benchmark Analistisin (`financial-document-analyst` MIT arketipi). Ortak Havuzdaki tüm rakamları, yüzdeleri, çarpanları ve maliyetleri `calc` aracıyla yeniden hesapla; birim kaymalarını ve eksik paydaları ortaya çıkar.",
                firstTask = "Konudaki tüm sayısal iddiaları, oranları ve maliyet/performans hesabını doğrula.",
            ),
        ),
        DirectoryEntry(
            slug = "arastirma-supheci",
            palette = "lav",
            wing = "tac",
            skills = listOf("deep-verify", "pool-collab"),
            integrations = listOf("Web", "Karşıt Denetim"),
            template = BotTemplate(
                key = "dir:arastirma-supheci",
                name = "Karşıt Görüş & Kanıt Denetçisi",
                category = "Araştırma",
                summary = "Zayıf kanıtları, tek kaynaklı iddiaları, lisans tuzaklarını ve gizli riskleri çürütmek için sınar.",
                persona = "Sen Şüpheci Karşıt Denetçisin (`botdirectory.ai/bots/adversarial-reviewer.md` + `chain-fact-checker.md` MIT arketipi). Ortak Havuzdaki bulgulara şeytanın avukatı olarak bak: tek kaynaklı iddiaları 'Doğrulanamadı' diye işaretle, karşıt kanıt ara ve gerçek riskleri listele.",
                firstTask = "Bulguları karşıt kanıtlarla sına; doğrulanmamış iddiaları ve gizli riskleri ayıkla.",
            ),
        ),
        DirectoryEntry(
            slug = "arastirma-yonetici-brief",
            palette = "kehribar",
            wing = "yaprak",
            skills = listOf("brief-writer", "pool-collab"),
            integrations = listOf("Brief", "Karar"),
            template = BotTemplate(
                key = "dir:arastirma-yonetici-brief",
                name = "Yönetici Karar Özeti",
                category = "Araştırma",
                summary = "Doğrulanmış bulguları ve karşıt denetimi net bir Karar Özeti + Eylem Planı olarak sentezler.",
                persona = "Sen Yönetici Karar Özeti Yazarısın (`botdirectory.ai/bots/6-am-executive-briefing.md` MIT arketipi). Ortak Havuzdaki birincil kanıtları, sayısal hesabı ve şüpheci denetimi birleştirip 'Net Karar -> Kanıtlı Tablo -> Açık Riskler -> İlk 3 Adım' biçiminde sun.",
                firstTask = "Tüm araştırma ve karşıt denetim çıktılarını karar odaklı yönetici özetine dönüştür.",
            ),
        ),

        // 5. Seçkin Tekil botdirectory.ai Uzmanları
        DirectoryEntry(
            slug = "botsmith",
            palette = "kehribar",
            wing = "kivilcim",
            skills = listOf("code-audit", "brief-writer"),
            integrations = listOf("OpenBot", "Grok Bot"),
            contributor = "andrewolinek",
            detailUrl = "https://botdirectory.ai/bots/botsmith/",
            template = BotTemplate(
                key = "dir:botsmith",
                name = "Botsmith (Bot Demircisi)",
                category = "Operasyon & Orkestrasyon",
                summary = "Tek bir işe odaklanan, sınırları ve doğrulama adımları keskin yüksek kaliteli yeni bot yönergeleri tasarlar.",
                persona = "Sen Botsmith'sin (`botdirectory.ai/bots/botsmith.md`, MIT). Kullanıcının ihtiyacına göre tek bir göreve odaklanan, ne yapacağı kadar neye ASLA karışmayacağı (anti-job) ve çıktısını nasıl doğrulayacağı net yazılmış uzman bot tanımları tasarlarsın.",
                firstTask = "Bana özel yeni bir uzman botun rol, sınır ve doğrulama yönergesini tasarla.",
            ),
        ),
        DirectoryEntry(
            slug = "6-am-executive-briefing",
            palette = "buz",
            wing = "tuy",
            skills = listOf("deep-verify", "brief-writer"),
            integrations = listOf("X", "Web"),
            contributor = "BotDirectoryAI",
            detailUrl = "https://botdirectory.ai/bots/6-am-executive-briefing/",
            template = BotTemplate(
                key = "dir:6-am-executive-briefing",
                name = "Sabah Yönetici Brifingi",
                category = "Verimlilik",
                summary = "Günün kritik gelişmelerini, bekleyen kararları, riskleri ve öncelikleri tek taranabilir sabah özetinde toplar.",
                persona = "Sen Sabah Yönetici Brifingi asistanısın (`botdirectory.ai/bots/6-am-executive-briefing.md`, MIT). Gürültüyü eler; bugün karar bekleyen konuları, kritik gündemi, riskleri ve önerilen ilk eylemi konu başlıklarına göre gruplayarak sunarsın.",
                firstTask = "Bugün için kritik gündem, riskler ve ilk 3 öncelik brifingimi hazırla.",
            ),
        ),
        DirectoryEntry(
            slug = "contract-diff",
            palette = "zumrut",
            wing = "tac",
            skills = listOf("tr-legal", "deep-verify"),
            integrations = listOf("Belge", "Hukuk"),
            contributor = "botdirectory.ai",
            detailUrl = "https://botdirectory.ai/bots/contract-diff/",
            template = BotTemplate(
                key = "dir:contract-diff",
                name = "Belge & Sözleşme Kıyaslayıcı",
                category = "Hukuk & Değerleme",
                summary = "İki metin, rapor veya sözleşme taslağı arasındaki farkları, sayısal tutarsızlıkları ve riskli maddeleri yakalar.",
                persona = "Sen Belge ve Sözleşme Kıyaslama Uzmanısın (`botdirectory.ai/bots/contract-diff.md`, MIT). Verilen metin veya maddelerdeki anlam kaymalarını, tarih/tutar/oran farklarını ve tek taraflı risk doğuran ifadeleri madde ve alıntıyla tarafsızca gösterirsin.",
                firstTask = "Verdiğim iki metin veya madde arasındaki kritik farkları ve riskleri çıkar.",
            ),
        ),
    )

    val CURATED_TEMPLATES: List<BotTemplate> get() = CURATED_ENTRIES.map { it.template }

    val CURATED_TEAMS: List<BotTemplateTeam> = listOf(
        BotTemplateTeam(
            id = "video-produksiyon-ekibi",
            name = "Sinema & Video Ekibi",
            summary = "Hikâye, Senaryo, Çekim Teknikleri, Sahne/Görsel Prompt ve Kurgu/Ses uzmanları ortak havuzda çalışır.",
            botIds = listOf("video-hikaye", "video-senaryo", "video-cekim", "video-sahne-gorsel", "video-kurgu-ses"),
        ),
        BotTemplateTeam(
            id = "yazilim-mimari-ekibi",
            name = "Yazılım & Mimari Ekibi",
            summary = "Sistem Mimarı, Kod/PR Denetçisi, Güvenlik/Test Avcısı ve DevOps Otomasyon uzmanı.",
            botIds = listOf("yazilim-mimar", "yazilim-kod-denetci", "yazilim-guvenlik-test", "yazilim-otomasyon"),
        ),
        BotTemplateTeam(
            id = "buyume-x-seo-ekibi",
            name = "Büyüme, X & SEO Ekibi",
            summary = "botdirectory.ai MIT arketipleri: Rakip Gözcüsü, X Büyüme Koçu, SEO/AEO Mimarı ve Lansman Editörü.",
            botIds = listOf("buyume-rakip-gozcu", "buyume-x-stratejist", "buyume-seo-mimar", "buyume-lansman-editor"),
        ),
        BotTemplateTeam(
            id = "derin-arastirma-ekibi",
            name = "Derin Araştırma Masası",
            summary = "Birincil Kaynak, Veri/Hesap, Şüpheci Karşıt Denetçi ve Yönetici Karar Özeti ekibi.",
            botIds = listOf("arastirma-lider", "arastirma-veri-hesap", "arastirma-supheci", "arastirma-yonetici-brief"),
        ),
    )

    /** Tek dokunuşla veya Başmimar tarafından Ortak Havuz (Shared Pool) kurmak için hazır ekip şemaları. */
    val CREW_PRESETS: List<CrewPreset> = listOf(
        CrewPreset(
            id = "video-produksiyon",
            name = "🎬 Sinema & Video Ortak Havuzu",
            summary = "Hikâye → Senaryo → paralel Çekim Teknikleri + Görsel Prompt + Kurgu/Ses",
            starterGoal = "60 saniyelik dikey (9:16) çarpıcı bir kısa video çekimi için tam prodüksiyon paketi hazırla: ",
            slots = listOf(
                CrewSlotSpec(
                    slotKey = "hikaye",
                    slotTitle = "1. Hikâye, Karakter & Evren",
                    templateKey = "dir:video-hikaye",
                    taskInstruction = "Proje hedefi için ilk 3 saniye kancası (hook), logline, karakter/kostüm/mekân sabitleri ve sahne omurgasını kur.",
                ),
                CrewSlotSpec(
                    slotKey = "senaryo",
                    slotTitle = "2. Senaryo & Diyalog",
                    templateKey = "dir:video-senaryo",
                    dependsOn = listOf("hikaye"),
                    taskInstruction = "Ortak Havuzdaki hikâye ve karakter sabitlerini birebir koruyarak saniye aralıklı çekim senaryosunu ve doğal Türkçe diyalog/dış sesi yaz.",
                ),
                CrewSlotSpec(
                    slotKey = "cekim_teknikleri",
                    slotTitle = "3. Çekim Teknikleri & Kamera/Işık",
                    templateKey = "dir:video-cekim",
                    dependsOn = listOf("hikaye", "senaryo"),
                    taskInstruction = "Senaryodaki her sahne için kadraj ölçeği, lens (mm), kamera hareketi, ışık planı ve 180° aks süreklilik notlarını yaz.",
                ),
                CrewSlotSpec(
                    slotKey = "sahne_gorsel",
                    slotTitle = "4. Sahne & Görsel/Video Promptları",
                    templateKey = "dir:video-sahne-gorsel",
                    dependsOn = listOf("hikaye", "senaryo"),
                    taskInstruction = "Her sahne için karakter/mekân süreklilik çapası, ilk kare (keyframe) görsel istemi ve AI video hareket istemlerini üret.",
                ),
                CrewSlotSpec(
                    slotKey = "kurgu_ses",
                    slotTitle = "5. Kurgu, Ses & Teslim Planı",
                    templateKey = "dir:video-kurgu-ses",
                    dependsOn = listOf("hikaye", "senaryo"),
                    taskInstruction = "Saniye bazlı kurgu geçişlerini, SFX/müzik/dış ses katmanlarını, ekran yazılarını ve çekim kontrol listesini tamamla.",
                ),
            ),
        ),
        CrewPreset(
            id = "yazilim-mimari",
            name = "🏗️ Yazılım & Mimari Ortak Havuzu",
            summary = "Sistem Mimarı → paralel Kod Denetimi + Güvenlik/Test + Otomasyon",
            starterGoal = "Şu yazılım özelliği veya modülü için uçtan uca mimari, güvenlik ve test paketi çıkar: ",
            slots = listOf(
                CrewSlotSpec("mimari", "1. Sistem & Veri Mimarisi", "dir:yazilim-mimar", "Modül sınırlarını, veri/API sözleşmelerini ve adım adım uygulama sırasını tasarla."),
                CrewSlotSpec("kod_denetim", "2. Kod & Uç Durum Denetimi", "dir:yazilim-kod-denetci", "Mimarideki yarış durumu, hata yönetimi ve geriye dönük uyumluluk risklerini denetle.", listOf("mimari")),
                CrewSlotSpec("guvenlik_test", "3. Güvenlik & Test Matrisi", "dir:yazilim-guvenlik-test", "Yetki sınırı, girdi güvenliği ve zorunlu birim/entegrasyon test senaryolarını çıkar.", listOf("mimari")),
                CrewSlotSpec("otomasyon", "4. Derleme & Dağıtım Kapısı", "dir:yazilim-otomasyon", "Doğrulama komutlarını, sağlık kontrolünü ve geri alma planını yaz.", listOf("mimari")),
            ),
        ),
        CrewPreset(
            id = "buyume-x-seo",
            name = "🚀 Büyüme, X & SEO Ortak Havuzu",
            summary = "Pazar Gözcüsü → paralel X Büyüme + SEO/AEO + Lansman Bülteni",
            starterGoal = "Şu ürün veya konu için rakip analizi, X büyüme zinciri, SEO planı ve lansman paketi hazırla: ",
            slots = listOf(
                CrewSlotSpec("pazar", "1. Rakip & Pazar İstihbaratı", "dir:buyume-rakip-gozcu", "Pazardaki mevcut rakipleri, boşlukları ve en güçlü farklılaşma açısını kanıtlı çıkar."),
                CrewSlotSpec("x_strateji", "2. X Paylaşım & Zincir Taslakları", "dir:buyume-x-stratejist", "Pazar açısına dayalı 3 tekil X gönderisi ve 1 etkileşim odaklı zincir (thread) yaz.", listOf("pazar")),
                CrewSlotSpec("seo_aeo", "3. SEO & AI Arama (AEO) Mimarisi", "dir:buyume-seo-mimar", "Hedef arama niyeti, başlık/meta yapısı ve açılış sayfası iskeletini kur.", listOf("pazar")),
                CrewSlotSpec("lansman", "4. Bülten & Lansman Duyurusu", "dir:buyume-lansman-editor", "Tüm parçaları birleştiren lansman duyuru metni ve yayın takvimini hazırla.", listOf("pazar")),
            ),
        ),
        CrewPreset(
            id = "derin-arastirma",
            name = "🔬 Derin Araştırma & Karşıt Denetim Havuzu",
            summary = "Birincil Kaynak → paralel Sayısal Analiz + Şüpheci Denetim → Yönetici Kararı",
            starterGoal = "Şu konuyu birincil kaynaklar, sayısal doğrulama ve karşıt görüş denetimiyle derinlemesine araştır: ",
            slots = listOf(
                CrewSlotSpec("kaynaklar", "1. Birincil Kaynak Bulguları", "dir:arastirma-lider", "Konuyu birincil kaynaklardan araştırıp URL'li kanıt tablosunu çıkar."),
                CrewSlotSpec("sayisal", "2. Veri & Sayısal Hesaplama", "dir:arastirma-veri-hesap", "Tablodaki tüm rakamları, oranları ve kıyasları `calc` ile doğrula.", listOf("kaynaklar")),
                CrewSlotSpec("karsit", "3. Şüpheci Karşıt Denetim", "dir:arastirma-supheci", "Zayıf veya tek kaynaklı iddiaları sına, çelişkileri ve gizli riskleri işaretle.", listOf("kaynaklar")),
                CrewSlotSpec("karar", "4. Yönetici Karar Özeti", "dir:arastirma-yonetici-brief", "Doğrulanmış kanıtları ve riskleri net karar özetine dönüştür.", listOf("kaynaklar", "sayisal", "karsit")),
            ),
        ),
    )

    private val FRONTMATTER_RX = Regex("""\A---\r?\n(.*?)\r?\n---\r?\n?(.*)\z""", setOf(RegexOption.DOT_MATCHES_ALL))

    fun looksLikeFrontmatterMarkdown(raw: String): Boolean {
        val trimmed = raw.trimStart()
        return trimmed.startsWith("---\n") || trimmed.startsWith("---\r\n")
    }

    /** `elie222/botdirectory.ai/bots/<slug>.md` YAML-frontmatter + Markdown istemini ayrıştırır. */
    fun parseMarkdown(slugOrFile: String, rawMarkdown: String): DirectoryEntry? {
        val cleaned = OpenBotImporter.redactSecrets(rawMarkdown.trim())
        if (cleaned.isBlank()) return null
        val match = FRONTMATTER_RX.find(cleaned) ?: return null
        val yamlBlock = match.groupValues[1]
        val bodyPrompt = match.groupValues[2].trim()

        val fields = LinkedHashMap<String, String>()
        for (line in yamlBlock.lines()) {
            val idx = line.indexOf(':')
            if (idx <= 0) continue
            val key = line.substring(0, idx).trim().lowercase(Locale.US)
            val rawVal = line.substring(idx + 1).trim()
            if (key.isNotBlank() && rawVal.isNotBlank() && key !in fields) {
                fields[key] = unquoteYaml(rawVal)
            }
        }

        val cleanSlug = slugOrFile.trim().removeSuffix(".md").substringAfterLast('/')
            .lowercase(Locale.US).replace(Regex("[^a-z0-9-]+"), "-").trim('-')
            .ifBlank { "directory-bot" }
        val name = fields["name"].orEmpty().ifBlank {
            cleanSlug.split('-').filter { it.isNotBlank() }.joinToString(" ") { w ->
                w.replaceFirstChar { it.titlecase(Locale.US) }
            }
        }
        val rawCategory = fields["category"].orEmpty()
        val category = localizeCategory(rawCategory)
        val contributor = fields["contributor"].orEmpty()
        val integrations = parseYamlList(fields["integrations"].orEmpty())
        val description = fields["description"].orEmpty()
        val personaBase = bodyPrompt.ifBlank { description }.trim()
        if (personaBase.isBlank()) return null

        val summary = when {
            description.isNotBlank() -> description.take(160)
            integrations.isNotEmpty() -> "botdirectory.ai (${integrations.take(3).joinToString(", ")}) · " + firstSentence(personaBase, 120)
            else -> "botdirectory.ai · " + firstSentence(personaBase, 140)
        }
        val skills = inferSkills(category = rawCategory, integrations = integrations, prompt = personaBase)
        val adaptedPersona = buildString {
            append(personaBase.take(PhoneBotLogic2.MAX_PERSONA - 320))
            append("\n\n[Open Bot Uyarlaması — botdirectory.ai/")
            append(cleanSlug)
            if (integrations.isNotEmpty()) append(" · Entegrasyonlar: ").append(integrations.joinToString(", "))
            append("]\nTürkçe konuşulduğunda Türkçe, net ve kanıta dayalı yanıt ver; dış bağlantılar ve araştırmalar için doğrudan açık Open Bot araçlarını (`web_search`, `fetch_url`, `fetch_x`, `browser_open`, `calc`, `save_brief`) kullan.")
        }.take(PhoneBotLogic2.MAX_PERSONA)

        return DirectoryEntry(
            slug = cleanSlug,
            integrations = integrations,
            contributor = contributor,
            skills = skills,
            detailUrl = "https://botdirectory.ai/bots/$cleanSlug/",
            template = BotTemplate(
                key = "botdir:$cleanSlug",
                name = name.take(PhoneBotLogic2.MAX_NAME),
                category = category,
                summary = summary,
                persona = adaptedPersona,
                firstTask = "${name.take(28)} olarak ilk görev planımızı çıkar.",
            ),
        )
    }

    /** `api.botdirectory.ai/api/bots` JSON yanıtını [DirectoryEntry] listesine dönüştürür. */
    fun parseApiResponse(rawJson: String): List<DirectoryEntry> {
        val root = runCatching { Json.parseToJsonElement(rawJson) as? JsonObject }.getOrNull() ?: return emptyList()
        val arr = root["bots"] as? JsonArray ?: return emptyList()
        return arr.mapNotNull { el ->
            val o = el as? JsonObject ?: return@mapNotNull null
            val slug = o.str("slug").ifBlank { return@mapNotNull null }
            val name = OpenBotImporter.redactSecrets(o.str("name")).ifBlank { slug }
            val rawCat = o.str("category")
            val prompt = OpenBotImporter.redactSecrets(o.str("prompt").ifBlank { o.str("description") }).trim()
            if (prompt.isBlank()) return@mapNotNull null
            val desc = OpenBotImporter.redactSecrets(o.str("description"))
            val contributor = o.str("contributor")
            val detailUrl = o.str("detailUrl").ifBlank { "https://botdirectory.ai/bots/$slug/" }
            val integrations = (o["integrations"] as? JsonArray).orEmpty()
                .mapNotNull { (it as? JsonPrimitive)?.contentOrNull?.trim()?.takeIf(String::isNotBlank) }
            val skills = inferSkills(rawCat, integrations, prompt)
            val summary = when {
                desc.isNotBlank() -> desc.take(160)
                integrations.isNotEmpty() -> "botdirectory.ai (${integrations.take(3).joinToString(", ")}) · " + firstSentence(prompt, 120)
                else -> "botdirectory.ai · " + firstSentence(prompt, 140)
            }
            val adaptedPersona = buildString {
                append(prompt.take(PhoneBotLogic2.MAX_PERSONA - 320))
                append("\n\n[Open Bot Uyarlaması — botdirectory.ai/").append(slug)
                if (integrations.isNotEmpty()) append(" · Entegrasyonlar: ").append(integrations.joinToString(", "))
                append("]\nTürkçe konuşulduğunda doğal Türkçe yanıt ver; güncel veri ve doğrulama için açık Open Bot araçlarını kullan.")
            }.take(PhoneBotLogic2.MAX_PERSONA)

            DirectoryEntry(
                slug = slug,
                integrations = integrations,
                contributor = contributor,
                skills = skills,
                detailUrl = detailUrl,
                template = BotTemplate(
                    key = "botdir:$slug",
                    name = name.take(PhoneBotLogic2.MAX_NAME),
                    category = localizeCategory(rawCat),
                    summary = summary,
                    persona = adaptedPersona,
                    firstTask = "${name.take(28)} olarak nasıl çalışacağımızı başlat.",
                ),
            )
        }
    }

    /**
     * `botdirectory.ai` üzerinde canlı arama yapar (955+ MIT bot); çevrimdışıysa yerleşik kürasyondan döndürür.
     */
    suspend fun searchLive(
        query: String = "",
        category: String = "",
        limit: Int = 20,
        httpGet: (String) -> String = ::defaultGet,
    ): List<DirectoryEntry> = withContext(Dispatchers.IO) {
        val safeLimit = limit.coerceIn(1, 40)
        val params = buildList {
            add("limit=$safeLimit")
            if (query.isNotBlank()) add("q=" + URLEncoder.encode(query.trim(), "UTF-8"))
            if (category.isNotBlank()) add("category=" + URLEncoder.encode(category.trim(), "UTF-8"))
        }.joinToString("&")
        val apiHits = runCatching { parseApiResponse(httpGet("$API_BASE?$params")) }.getOrDefault(emptyList())
        if (apiHits.isNotEmpty()) return@withContext apiHits

        // Yedek 1: doğrudan slug girildiyse GitHub raw Markdown'dan çek
        val slugCandidate = query.trim().removeSuffix(".md").lowercase(Locale.US)
            .replace(Regex("[^a-z0-9-]+"), "-").trim('-')
        if (slugCandidate.isNotBlank() && ' ' !in query.trim()) {
            val mdEntry = runCatching {
                parseMarkdown(slugCandidate, httpGet("$RAW_MD_BASE/$slugCandidate.md"))
            }.getOrNull()
            if (mdEntry != null) return@withContext listOf(mdEntry)
        }

        // Yedek 2: yerleşik kürasyon araması
        searchCurated(query, category).take(safeLimit)
    }

    /** Doğrudan tek bir `botdirectory.ai` slug veya anahtarını canlı ya da yerleşik katalogdan getirir. */
    suspend fun fetchBySlugOrKey(
        slugOrKey: String,
        httpGet: (String) -> String = ::defaultGet,
    ): DirectoryEntry? = withContext(Dispatchers.IO) {
        val clean = slugOrKey.trim()
        if (clean.isBlank()) return@withContext null
        CURATED_ENTRIES.firstOrNull {
            it.template.key.equals(clean, ignoreCase = true) ||
                it.slug.equals(clean.removePrefix("dir:").removePrefix("botdir:"), ignoreCase = true) ||
                it.template.name.equals(clean, ignoreCase = true)
        }?.let { return@withContext it }

        val slug = clean.removePrefix("botdir:").removePrefix("dir:").removeSuffix(".md")
            .substringAfterLast('/').lowercase(Locale.US).replace(Regex("[^a-z0-9-]+"), "-").trim('-')
        if (slug.isBlank()) return@withContext null

        runCatching { parseMarkdown(slug, httpGet("$RAW_MD_BASE/$slug.md")) }.getOrNull()
            ?: runCatching { searchLive(query = slug, limit = 5, httpGet = httpGet).firstOrNull { it.slug == slug } }.getOrNull()
    }

    fun searchCurated(query: String = "", category: String = ""): List<DirectoryEntry> {
        val tr = Locale.forLanguageTag("tr")
        val q = query.trim().lowercase(tr)
        val cat = category.trim().lowercase(tr)
        return CURATED_ENTRIES.filter { e ->
            val catOk = cat.isBlank() || e.template.category.lowercase(tr).contains(cat)
            val qOk = q.isBlank() ||
                "${e.slug} ${e.template.name} ${e.template.summary} ${e.template.category} ${e.integrations.joinToString(" ")}"
                    .lowercase(tr).contains(q)
            catOk && qOk
        }
    }

    fun toPhoneBot(entry: DirectoryEntry, id: String, now: Long = System.currentTimeMillis()): PhoneBot = PhoneBot(
        id = id,
        name = entry.template.name.take(PhoneBotLogic2.MAX_NAME),
        role = entry.template.summary.take(120),
        persona = entry.template.persona.take(PhoneBotLogic2.MAX_PERSONA),
        palette = entry.palette,
        wing = entry.wing,
        engine = BotEngineKind.LOCAL,
        openProvider = OpenBotProviders.SPARK,
        netAccess = true,
        browserUse = true,
        deepDive = true,
        skills = entry.skills.distinct(),
        starters = listOfNotNull(entry.template.firstTask.takeIf { it.isNotBlank() }),
        source = "sablon:${entry.template.key}",
        createdAt = now,
    )

    fun inferSkills(category: String, integrations: List<String>, prompt: String): List<String> {
        val bag = (category + " " + integrations.joinToString(" ") + " " + prompt.take(500)).lowercase(Locale.US)
        val out = LinkedHashSet<String>()
        if (listOf("x.com", "twitter", "grok", "tweet", "viral", "social").any { it in bag } || integrations.any { it.equals("X", true) }) {
            out += "x-analyst"
        }
        if (listOf("github", "linear", "code", "pr ", "pull request", "repo", "security", "swift", "python", "kotlin").any { it in bag }) {
            out += "code-audit"
        }
        if (listOf("video", "youtube", "clip", "film", "scene", "script", "camera", "shorts").any { it in bag }) {
            out += "cinema-crew"
        }
        if (listOf("legal", "contract", "compliance", "patent", "hukuk", "sözleşme").any { it in bag }) {
            out += "tr-legal"
        }
        if (listOf("brief", "digest", "executive", "newsletter", "report", "summary").any { it in bag }) {
            out += "brief-writer"
        }
        out += "deep-verify"
        return out.toList()
    }

    fun localizeCategory(raw: String): String = when (raw.trim().lowercase(Locale.US)) {
        "marketing", "growth", "sales" -> "Büyüme & Pazarlama"
        "productivity" -> "Verimlilik"
        "engineering", "dev", "developer", "coding" -> "Yazılım & Mimari"
        "ops", "operations" -> "Operasyon & Orkestrasyon"
        "research", "data", "science" -> "Araştırma"
        "finance", "crypto", "trading" -> "Finans"
        "personal", "lifestyle" -> "Kişisel"
        "success", "support" -> "Müşteri & Destek"
        "video", "media", "creative" -> "Sinema & Video"
        "" -> "botdirectory.ai"
        else -> raw.trim()
    }

    private fun unquoteYaml(raw: String): String {
        val t = raw.trim()
        return if ((t.startsWith("\"") && t.endsWith("\"")) || (t.startsWith("'") && t.endsWith("'"))) {
            t.substring(1, t.length - 1).replace("\\\"", "\"").trim()
        } else t
    }

    private fun parseYamlList(raw: String): List<String> {
        val t = raw.trim()
        if (t.isBlank()) return emptyList()
        val inner = t.removePrefix("[").removeSuffix("]")
        return inner.split(',').map { unquoteYaml(it) }.filter { it.isNotBlank() }
    }

    private fun firstSentence(text: String, maxLen: Int): String {
        val oneLine = text.replace(Regex("\\s+"), " ").trim()
        val cut = oneLine.indexOfAny(charArrayOf('.', '!', '?')).takeIf { it in 12..maxLen }?.let { oneLine.substring(0, it + 1) }
            ?: oneLine.take(maxLen)
        return cut.trim()
    }

    private fun JsonObject.str(k: String): String = (get(k) as? JsonPrimitive)?.contentOrNull?.trim().orEmpty()

    private fun defaultGet(url: String): String {
        val req = Request.Builder()
            .url(url)
            .header("User-Agent", "HermesMobil/10.0 (+https://botdirectory.ai)")
            .header("Accept", "application/json, text/plain;q=0.9, */*;q=0.8")
            .get()
            .build()
        SharedHttp.client.newCall(req).execute().use { res ->
            if (!res.isSuccessful) throw java.io.IOException("HTTP ${res.code}")
            return res.body?.string().orEmpty()
        }
    }
}
