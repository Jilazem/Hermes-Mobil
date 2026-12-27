package com.hermes.mobile.data.bots

import android.content.Context
import com.hermes.mobile.data.SharedHttp
import com.hermes.mobile.data.bots.rules.ActionKind
import com.hermes.mobile.data.bots.rules.BotRule
import com.hermes.mobile.data.bots.rules.RuleAction
import com.hermes.mobile.data.bots.rules.RuleGuard
import com.hermes.mobile.data.bots.rules.RuleInput
import com.hermes.mobile.data.bots.rules.RulePrompts
import com.hermes.mobile.data.bots.rules.RuleSources
import com.hermes.mobile.data.bots.rules.RuleTrigger
import com.hermes.mobile.data.bots.rules.TriggerKind
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import okhttp3.Request
import java.io.IOException
import java.net.URLDecoder
import java.net.URLEncoder

/**
 * Bağımsız Open Bot v2 araç takımı (OpenBot + OpenClaw + browser-use + open_deep_research desenleri):
 * - Net: `web_search`, `fetch_x`, `fetch_url`, `read_x_feed`
 * - Tarayıcı (browser-use indeksli DOM): `browser_open` (`click_index`, `type_index`, `click_text`, `scroll_down`)
 * - Hafıza & Rapor (OpenBot / OpenClaw): `memory_save`, `memory_search`, `memory_delete`, `save_brief`
 * - Deterministik Hesap: `calc`
 * - Çoklu Bot İşbirliği (OpenBot Channel): `delegate_bot` (derinlik = 1 korumalı)
 * - Mobil Kullanım: `mobile_use` (`PhoneUseRunner` + onay kapısı)
 * - Bilgisayar Kullanımı: `computer_use` (Win11 / Mac Open Bot köprüsü)
 */
internal object OpenBotTools {
    data class SearchHit(val title: String, val url: String, val snippet: String)

    data class ExecutionResult(
        val label: String,
        val ok: Boolean,
        val output: String,
    )

    private val DDG_BLOCK_RX = Regex(
        """<a[^>]*class="result__a"[^>]*href="([^"]+)"[^>]*>(.*?)</a>(?:.*?<a[^>]*class="result__snippet"[^>]*>(.*?)</a>)?""",
        setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE),
    )
    private val BING_ITEM_RX = Regex(
        """<item>\s*<title>(.*?)</title>\s*<link>(.*?)</link>.*?<description>(.*?)</description>""",
        setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE),
    )
    private val HTML_TAG_RX = Regex("<[^>]+>")

    /** Botun açık yeteneklerine göre OpenAI `tools` dizisini üretir. */
    fun toolSpecs(bot: PhoneBot, allowDelegation: Boolean = true): JsonArray = buildJsonArray {
        if (bot.mayUseNet) {
            add(
                fnSpec(
                    name = "web_search",
                    description = "İnternette güncel arama yapar; başlık, gerçek URL ve kısa özetleri döndürür. İddiaları doğrulamak, birincil kaynak/makale/GitHub/HuggingFace sayfası bulmak ve çelişkileri kontrol etmek için kullan.",
                    props = mapOf("query" to "Arama sorgusu (Türkçe veya İngilizce, net anahtar sözcüklerle)"),
                    required = listOf("query"),
                ),
            )
            add(
                fnSpec(
                    name = "fetch_x",
                    description = "Bir X (Twitter) gönderi linkini (x.com/.../status/...) oturum gerektirmeden canlı okur; yazar, tam metin, alıntı, X Article gövdesi ve içindeki bağlantıları döndürür.",
                    props = mapOf("url" to "X/Twitter gönderi adresi"),
                    required = listOf("url"),
                ),
            )
            add(
                fnSpec(
                    name = "fetch_url",
                    description = "Verilen HTTPS web sayfası, RSS/Atom, GitHub, HuggingFace veya ArXiv adresinin metin içeriğini hızlıca okur.",
                    props = mapOf("url" to "Açılacak https:// adresi"),
                    required = listOf("url"),
                ),
            )
            add(
                fnSpec(
                    name = "read_x_feed",
                    description = "Telefona eşitlenmiş X Akışı / X History gönderilerini okur. İsteğe bağlı @hesap veya anahtar sözcükle filtreleyebilirsin.",
                    props = mapOf(
                        "handle" to "İsteğe bağlı X kullanıcı adı (@ olmadan)",
                        "query" to "İsteğe bağlı filtre anahtar sözcüğü",
                    ),
                    required = emptyList(),
                ),
            )
        }
        if (bot.mayUseBrowser) {
            add(
                fnSpec(
                    name = "browser_open",
                    description = "JavaScript/SPA web sayfalarını gömülü canlı tarayıcıda (WebView) açar; görünür metni ve [1], [2], [3] indeksli etkileşimli öğe haritasını döndürür. Öğelere indeksle (`click_index`, `type_index`) veya metinle (`click_text`) tıklayıp yazabilir, aşağı kaydırabilirsin.",
                    props = mapOf(
                        "url" to "Tarayıcıda açılacak https:// adresi",
                        "click_index" to "İsteğe bağlı: önceki haritadaki [N] öğe numarası (ör. 3)",
                        "click_text" to "İsteğe bağlı: tıklanacak düğme/bağlantı metni",
                        "type_index" to "İsteğe bağlı: metin yazılacak [N] giriş kutusu numarası",
                        "type_text" to "type_index kutusuna yazılacak metin",
                        "scroll_down" to "İsteğe bağlı: 'true' ise sayfayı aşağı kaydırıp yeniden okur",
                    ),
                    required = listOf("url"),
                ),
            )
        }
        // OpenBot / OpenClaw kalıcı hafıza + brief + hesaplama araçları (tüm Open Bot'lara açık)
        if (bot.hasOpenTools) {
            add(
                fnSpec(
                    name = "memory_save",
                    description = "Kullanıcının tercihini, süren projesini veya doğrulanmış önemli bir bilgiyi bu botun kalıcı MEMORY.md hafızasına kaydeder.",
                    props = mapOf(
                        "fact" to "Kaydedilecek kısa, net tek satırlık bilgi",
                        "tag" to "İsteğe bağlı etiket (ör. tercih, kaynak, proje)",
                    ),
                    required = listOf("fact"),
                ),
            )
            add(
                fnSpec(
                    name = "memory_search",
                    description = "Bu botun kalıcı MEMORY.md hafızasında anahtar sözcükle arama yapar.",
                    props = mapOf("query" to "Aranacak sözcük (boşsa son kayıtlar)"),
                    required = emptyList(),
                ),
            )
            add(
                fnSpec(
                    name = "memory_delete",
                    description = "Eskimiş veya yanlış bir bilgiyi botun kalıcı hafızasından siler.",
                    props = mapOf("query" to "Silinecek satırda geçen ayırt edici metin"),
                    required = listOf("query"),
                ),
            )
            add(
                fnSpec(
                    name = "save_brief",
                    description = "Kapsamlı araştırma özetini veya raporu telefonda kalıcı Markdown dosyası olarak kaydeder.",
                    props = mapOf(
                        "title" to "Kısa rapor başlığı",
                        "content" to "Kaydedilecek Markdown içerik",
                    ),
                    required = listOf("title", "content"),
                ),
            )
            add(
                fnSpec(
                    name = "calc",
                    description = "Kesin aritmetik, yüzde ve oran hesaplar (ör. '(41 - 30) / 30 * 100'). Sayısal fark ve oranlarda tahmin etme, bunu kullan.",
                    props = mapOf("expression" to "Matematiksel ifade (+ - * / ^ ( ) %)"),
                    required = listOf("expression"),
                ),
            )
            add(
                fnSpec(
                    name = "workspace_write",
                    description = "Tüm Open Botların ortak görebildiği paylaşımlı çalışma alanına dosya yazar (Grok Bots shared workspace). Senaryo, araştırma, kod veya proje çıktısını ekipteki diğer botlarla paylaşmak için kullan.",
                    props = mapOf(
                        "path" to "Göreli dosya yolu (ör. 'video/senaryo.md' veya 'proje/ozet.md')",
                        "content" to "Yazılacak Markdown veya metin içeriği",
                    ),
                    required = listOf("path", "content"),
                ),
            )
            add(
                fnSpec(
                    name = "workspace_read",
                    description = "Ortak bot çalışma alanındaki bir dosyayı okur (başka bir botun bıraktığı çıktıyı almak için).",
                    props = mapOf("path" to "Okunacak göreli dosya yolu"),
                    required = listOf("path"),
                ),
            )
            add(
                fnSpec(
                    name = "workspace_list",
                    description = "Ortak bot çalışma alanındaki tüm paylaşımlı dosyaları listeler.",
                    props = emptyMap(),
                    required = emptyList(),
                ),
            )
            add(
                fnSpec(
                    name = "memory_topic_write",
                    description = "MEMORY.md'yi şişirmeden uzun konu bazlı kalıcı not yazar (Suparagent memory/<konu>.md deseni).",
                    props = mapOf(
                        "topic" to "Kısa konu adı (ör. 'proje-video', 'musteri-notlari')",
                        "content" to "Konu notunun içeriği",
                        "append" to "İsteğe bağlı: 'true' ise mevcut konu notunun sonuna ekler",
                    ),
                    required = listOf("topic", "content"),
                ),
            )
            add(
                fnSpec(
                    name = "memory_topic_read",
                    description = "Konu bazlı kalıcı notu okur; 'topic' boşsa mevcut tüm konu başlıklarını listeler.",
                    props = mapOf("topic" to "İsteğe bağlı konu adı"),
                    required = emptyList(),
                ),
            )
            add(
                fnSpec(
                    name = "memory_consolidate",
                    description = "Dream hafıza sıkıştırması: MEMORY.md içindeki yinelenen kayıtları ayıklar, eski satırları archive.md'ye taşır.",
                    props = emptyMap(),
                    required = emptyList(),
                ),
            )
            add(
                fnSpec(
                    name = "skill_save",
                    description = "Tekrar kullanılabilir yeni bir beceri (SKILL.md) kaydeder; kullanıcı sohbette '/' yazarak bu beceriyi herhangi bir bota tek dokunuşla takabilir.",
                    props = mapOf(
                        "slug" to "Kısa kimlik (ör. 'haftalik-x-ozet')",
                        "name" to "Becerinin görünen adı",
                        "summary" to "Tek satırlık özet",
                        "instructions" to "Adım adım çalışma kuralları",
                        "triggers" to "İsteğe bağlı virgülle ayrılmış tetikleyici sözcükler",
                    ),
                    required = listOf("name", "instructions"),
                ),
            )
            add(
                fnSpec(
                    name = "bot_send_message",
                    description = "Telefondaki başka bir bota asenkron ekip mesajı/devir notu bırakır; hedef bot sonraki çalışmasında bu mesajı okur.",
                    props = mapOf(
                        "to_bot" to "Hedef botun adı veya kimliği",
                        "subject" to "Kısa konu başlığı",
                        "message" to "Bırakılacak devir/bulgu mesajı",
                    ),
                    required = listOf("to_bot", "message"),
                ),
            )
            add(
                fnSpec(
                    name = "task_manage",
                    description = "Kalıcı Bot Görev Panosu (Kanban): görevleri listeler, yeni görev ekler, durumunu günceller veya tamamlandı işaretler.",
                    props = mapOf(
                        "action" to "Eylem: list | create | update | done",
                        "task_id" to "update veya done için görev kimliği (ör. tsk-...)",
                        "title" to "create/update için görev başlığı",
                        "details" to "İsteğe bağlı açıklama",
                        "status" to "İsteğe bağlı durum: todo | doing | review | done",
                        "priority" to "İsteğe bağlı öncelik: high | normal | low",
                        "assign_bot" to "İsteğe bağlı sorumlu bot adı",
                        "due" to "İsteğe bağlı son tarih/zaman metni (ör. 'Yarın 18:00')",
                    ),
                    required = listOf("action"),
                ),
            )
            add(
                fnSpec(
                    name = "routine_draft",
                    description = "Zamanlanmış rutin taslağı oluşturur ve kuru prova (rehearsal) yapar. Güvenlik gereği taslak KAPALI (duraklatılmış) kaydedilir; kullanıcı Kurallar ekranından onaylayıp açmadan çalışmaz.",
                    props = mapOf(
                        "name" to "Rutin adı (ör. 'Sabah X ve gündem brifingi')",
                        "time_hhmm" to "Saat (HH:mm biçiminde, ör. '08:30')",
                        "prompt" to "Rutinin yapacağı görev/özet açıklaması",
                        "source" to "İsteğe bağlı veri kaynağı: notes | xfeed | waiting | calendar | uyap",
                        "target_bot" to "İsteğe bağlı rutini yürütecek bot adı",
                    ),
                    required = listOf("name", "time_hhmm"),
                ),
            )
            add(
                fnSpec(
                    name = "brain_search",
                    description = "Telefonun bağımsız 2. Beyin (AvenoxBeyin Markdown kasası) içinde yüksek güvenli arama yapar (kararlar, projeler, esas no '2025/733', kişiler). Yalnız emin olduğu notları dosya adıyla döndürür.",
                    props = mapOf(
                        "query" to "Aranacak soru, konu, kişi adı veya esas numarası",
                        "folder" to "İsteğe bağlı klasör: 000-Inbox | 100-Command-Center | 300-Projects | 500-Knowledge | daily | 900-Archive",
                    ),
                    required = listOf("query"),
                ),
            )
            add(
                fnSpec(
                    name = "brain_save",
                    description = "Kalıcı olmasını istediğin bir bilgi, karar, proje notu veya yakalanan kaynağı 2. Beyin Markdown kasasına (Obsidian uyumlu YAML + [[wikilink]]) kaydeder. Sohbet çöplerini değil yalnız kalıcı değeri olan notları kaydet.",
                    props = mapOf(
                        "title" to "Not başlığı (ör. 'Kundu 2025/420 Karar Özeti')",
                        "content" to "Markdown not içeriği (gerekiyorsa [[Bağlı Not]] ekle)",
                        "folder" to "Hedef klasör: 000-Inbox (yakala) | 100-Command-Center (karar) | 300-Projects (proje/dava) | 500-Knowledge (bilgi) | daily",
                        "tags" to "İsteğe bağlı virgülle ayrılmış etiketler (ör. 'karar,uyap,oncelik')",
                        "links" to "İsteğe bağlı virgülle ayrılmış [[wikilink]] hedef adları",
                        "visibility" to "İsteğe bağlı: 'private' ise otomatik aramaya girmez (varsayılan 'normal')",
                        "append" to "İsteğe bağlı: 'true' ise mevcut aynı başlıklı notun sonuna ekler",
                    ),
                    required = listOf("title", "content"),
                ),
            )
            add(
                fnSpec(
                    name = "brain_today",
                    description = "2. Beyin günlük özeti ('bugün'): son 24 saatte işlenen notlar, 000-Inbox bekleyenler, CEO açık döngüleri ve görev panosu.",
                    props = emptyMap(),
                    required = emptyList(),
                ),
            )
            add(
                fnSpec(
                    name = "brain_doctor",
                    description = "2. Beyin kasa sağlık denetimi ('doktor'): toplam not sayısı, klasör dağılımı, kopuk [[wikilink]] bağlantıları ve Inbox doluluğu.",
                    props = emptyMap(),
                    required = emptyList(),
                ),
            )
            add(
                fnSpec(
                    name = "hermes_inspect_sessions",
                    description = "2. Göz Denetim Aracı: Mac Mini'deki Hermes'in son oturumlarını ve son yanıtını salt-okunur okur. Hermes'in ürettiği rapor, kod veya planı bağımsız 2. Göz olarak denetlemek için kullan.",
                    props = mapOf(
                        "query" to "İsteğe bağlı oturum başlığı/konu filtresi",
                        "limit" to "İsteğe bağlı en fazla oturum sayısı (varsayılan 6)",
                    ),
                    required = emptyList(),
                ),
            )
            if (allowDelegation) {
                add(
                    fnSpec(
                        name = "hermes_dispatch_task",
                        description = "İsteğe Bağlı Bot → Hermes Görev Devri / Müdahale: YALNIZ kullanıcı açıkça istediğinde Mac Mini'deki Hermes'e görev verir veya belirli bir oturuma müdahale eder. Kullanıcı istemedikçe kendiliğinden çağırma.",
                        props = mapOf(
                            "task" to "Mac Mini Hermes'in yürüteceği net görev veya müdahale talimatı",
                            "user_requested" to "Kullanıcı bu turda Hermes'e görev/müdahale edilmesini açıkça istediyse 'true' yaz",
                            "session_id" to "İsteğe bağlı: belirli bir Hermes oturumuna müdahale edilecekse oturum kimliği",
                            "model" to "İsteğe bağlı Hermes modeli (ör. 'google-ai-ultra/gemini-4-neon', 'agnes-tokenplan/agnes-3.0-flash'; boş = Hermes varsayılanı)",
                        ),
                        required = listOf("task", "user_requested"),
                    ),
                )
            }
            if (allowDelegation) {
                add(
                    fnSpec(
                        name = "delegate_bot",
                        description = "Telefondaki başka bir uzman Open Bot'a (ör. Gözcü, Araştırma Masası, Yayıncı, Kâşif) alt görev verip sonucunu alır.",
                        props = mapOf(
                            "bot_name" to "Hedef botun adı (ör. Gözcü veya Araştırma Masası)",
                            "task" to "Alt bota verilecek net görev",
                        ),
                        required = listOf("bot_name", "task"),
                    ),
                )
            }
        }
        if (bot.mayUsePhone) {
            add(
                fnSpec(
                    name = "mobile_use",
                    description = "Telefonun ekranını okuyup uygulama açma, dokunma, yazma ve çok adımlı mobil görevleri çalıştırır. Önemli adımlarda kullanıcıdan onay ister.",
                    props = mapOf("task" to "Telefonda yapılacak net görev açıklaması"),
                    required = listOf("task"),
                ),
            )
        }
        if (bot.mayUseComputer) {
            add(
                fnSpec(
                    name = "computer_use",
                    description = "Kullanıcının Win11 veya Mac bilgisayarına bağlı Open Bot köprüsü üzerinden güvenli komut çalıştırır, dosya okur, açık pencereleri listeler veya masaüstü tarayıcıda URL açar.",
                    props = mapOf(
                        "target" to "Hedef bilgisayar: win11 veya mac",
                        "action" to "Eylem: status | shell | read_file | list_dir | open_url | windows",
                        "command" to "action=shell için çalıştırılacak komut",
                        "path" to "action=read_file veya list_dir için dosya/klasör yolu",
                        "url" to "action=open_url için masaüstü tarayıcıda açılacak https:// adresi",
                    ),
                    required = listOf("target", "action"),
                ),
            )
        }
        if (bot.mayOrchestrate && allowDelegation) {
            add(
                fnSpec(
                    name = "master_list_bots",
                    description = "Telefondaki kurulu tüm botları, yetkilerini, becerilerini, aktif Ortak Havuzları ve hazır ekip şablonlarını listeler.",
                    props = mapOf(
                        "filter" to "İsteğe bağlı arama filtresi (bot adı, rol veya kategori)",
                        "include_catalog" to "İsteğe bağlı: 'true' (varsayılan) ise hazır ekip ve kütüphane şablonlarını da gösterir",
                    ),
                    required = emptyList(),
                ),
            )
            add(
                fnSpec(
                    name = "master_fetch_directory",
                    description = "Açık kaynak botdirectory.ai (955+ MIT bot) dizininde canlı arama yapar veya 'import_slug' verilirse o botu anında telefona indirip kurar.",
                    props = mapOf(
                        "query" to "Aranacak görev, konu veya slug (ör. 'video', 'seo-improver', 'pr-reviewer', 'botsmith')",
                        "category" to "İsteğe bağlı kategori (Marketing, Productivity, Engineering, Ops, Research, Personal)",
                        "import_slug" to "İsteğe bağlı: doğrudan kurulacak botdirectory.ai slug'ı (ör. 'seo-improver' veya 'youtube-scriptwriter')",
                    ),
                    required = emptyList(),
                ),
            )
            add(
                fnSpec(
                    name = "master_create_bot",
                    description = "Sıfırdan veya botdirectory.ai / kütüphane şablonundan ('template_key') yeni bir uzman Open Bot oluşturur ve yetkilerini ayarlar.",
                    props = mapOf(
                        "name" to "Yeni botun adı (template_key verilmediyse zorunlu)",
                        "role" to "Botun kısa tek satırlık görevi",
                        "persona" to "Botun ayrıntılı sistem yönergesi, çalışma kuralları ve sınırları",
                        "template_key" to "İsteğe bağlı şablon anahtarı veya botdirectory.ai slug'ı (ör. 'dir:video-cekim', 'botdir:seo-improver')",
                        "skills" to "İsteğe bağlı virgülle ayrılmış beceriler: deep-verify, x-analyst, code-audit, tr-legal, brief-writer, mobile-pilot, cinema-crew, pool-collab",
                        "net_access" to "İnternet/X erişimi ('true'/'false', varsayılan 'true')",
                        "browser_use" to "Canlı tarayıcı erişimi ('true'/'false', varsayılan 'true')",
                        "deep_dive" to "Çok adımlı derin dalış ('true'/'false', varsayılan 'true')",
                        "computer_use" to "Bilgisayar köprüsü yetkisi ('true'/'false', varsayılan 'false')",
                        "permission_mode" to "İzin kademesi: ask_first | workspace",
                    ),
                    required = emptyList(),
                ),
            )
            add(
                fnSpec(
                    name = "master_authorize_bot",
                    description = "Mevcut bir botun yetkilerini (internet, tarayıcı, derin dalış, bilgisayar, izin kademesi, beceriler, rol/yönerge) verir, günceller veya daraltır.",
                    props = mapOf(
                        "bot" to "Yetkilendirilecek botun adı veya kimliği",
                        "net_access" to "İsteğe bağlı: 'true' veya 'false'",
                        "browser_use" to "İsteğe bağlı: 'true' veya 'false'",
                        "deep_dive" to "İsteğe bağlı: 'true' veya 'false'",
                        "computer_use" to "İsteğe bağlı: 'true' veya 'false'",
                        "phone_use" to "İsteğe bağlı: 'false' ile telefon yetkisini kapatır ('true' kullanıcı onayı gerektirir)",
                        "permission_mode" to "İsteğe bağlı izin kademesi: ask_first | workspace",
                        "skills" to "İsteğe bağlı beceri listesi (eklemek için başına '+' koy, ör. '+cinema-crew,pool-collab')",
                        "open_provider" to "İsteğe bağlı sağlayıcı: spark | hermes | gemini | agnes | grok | openai | custom",
                        "model" to "İsteğe bağlı model adı (ör. 'google-ai-ultra/gemini-4-neon', 'agnes-3.0-flash', 'gemini-4-hydrogen', 'anthropic/claude-sonnet-5-5')",
                        "role" to "İsteğe bağlı yeni kısa görev tanımı",
                        "persona" to "İsteğe bağlı güncellenmiş sistem yönergesi",
                    ),
                    required = listOf("bot"),
                ),
            )
            add(
                fnSpec(
                    name = "master_run_pool",
                    description = "Birden fazla uzman botu tek bir Ortak Havuzda (Shared Blackboard) ekip olarak çalıştırır. Örneğin video çekimi için preset_id='video-produksiyon' ile Hikâye -> Senaryo -> (Çekim Teknikleri + Görsel Prompt + Kurgu/Ses) botları birbirinin çıktısını görerek aynı havuza yazar.",
                    props = mapOf(
                        "pool_title" to "Ortak havuzun kısa başlığı (ör. 'Kısa Film Prodüksiyon Havuzu')",
                        "goal" to "Tüm ekibin ortak proje hedefi ve kullanıcı brifi",
                        "preset_id" to "Hazır ekip şablonu: 'video-produksiyon' | 'yazilim-mimari' | 'buyume-x-seo' | 'derin-arastirma' (özel ekip kuracaksan boş bırakıp assignments_json ver)",
                        "assignments_json" to "Özel ekip için JSON dizisi: [{\"slot\":\"hikaye\",\"title\":\"Hikâye\",\"bot\":\"Hikâye & Evren Yazarı\",\"template\":\"dir:video-hikaye\",\"task\":\"...\",\"depends_on\":[]}, ...]",
                        "execution_mode" to "Yürütme modu: 'staged' (varsayılan, bağımlılık dalgaları) | 'sequential' | 'parallel'",
                        "pool_id" to "İsteğe bağlı: mevcut bir ortak havuzu revize etmek için havuz kimliği",
                        "revise_instruction" to "İsteğe bağlı: mevcut havuz için revizyon talimatı",
                    ),
                    required = listOf("goal"),
                ),
            )
            add(
                fnSpec(
                    name = "ceo_radar_scan",
                    description = "Patronun gözden kaçırdıklarını bulmak için SMS, WhatsApp/Telegram, Gmail/Outlook/Samsung Mail bildirimleri, UYAP Plus tarihleri, 48 saatlik takvim, Görev Panosu, Ortak Havuzlar, X Akışı ve CEO Beynindeki açık döngüleri tek seferde tarar (OTP ve banka kodları otomatik gizlenir).",
                    props = mapOf(
                        "scope" to "İsteğe bağlı kapsam: 'all' (varsayılan) veya virgülle ayrılmış 'sms,mail,uyap,takvim,gorev,x'",
                    ),
                    required = emptyList(),
                ),
            )
            add(
                fnSpec(
                    name = "ceo_brain_learn",
                    description = "CEO'nun kalıcı 5 katmanlı Yaşayan Beynine yeni ilke, açık döngü (takip), öğrenilmiş ders veya önemli kişi (VIP) kaydeder ya da kapanan döngüyü kapatır.",
                    props = mapOf(
                        "kind" to "Kayıt türü: principle | open_loop | resolve_loop | lesson | contact",
                        "content" to "İlke metni, açık döngü başlığı, ders kuralı veya kişi adı",
                        "detail" to "İsteğe bağlı ayrıntı, hata açıklaması veya kişi notu",
                        "category" to "İsteğe bağlı alan/kaynak/ilişki (ör. 'uyap', 'sms', 'mail', 'filo', 'patron')",
                        "urgency" to "open_loop için aciliyet: critical | high | normal",
                        "vip" to "contact için 'true' ise VIP kişi olarak işaretlenir",
                        "id" to "resolve_loop için kapatılacak döngü kimliği (ör. lp-...) veya başlık parçası",
                    ),
                    required = listOf("kind"),
                ),
            )
            add(
                fnSpec(
                    name = "ceo_fleet_audit",
                    description = "Telefondaki tüm bot filosunu kullanım sıklığı, başarı/hata karnesi, yinelenen isimler ve boşta kalan adaylar açısından denetler; kaldırma, geliştirme ve yeni bot üretme kararlarına kanıt sunar.",
                    props = emptyMap(),
                    required = emptyList(),
                ),
            )
            add(
                fnSpec(
                    name = "ceo_retire_bot",
                    description = "Gereksiz, kullanılmayan veya yinelenen bir botu güvenli biçimde arşive kaldırır (geçmiş silinmez, geri getirilebilir). CEO'yu asla kaldırmaz.",
                    props = mapOf(
                        "bot" to "Kaldırılacak botun adı veya kimliği",
                        "reason" to "İsteğe bağlı kaldırma gerekçesi (CEO beynine ders olarak kaydedilir)",
                        "force_pinned" to "Sabitlenmiş bir botu gerçekten kaldırmak için 'true' (varsayılan 'false')",
                    ),
                    required = listOf("bot"),
                ),
            )
            add(
                fnSpec(
                    name = "ceo_evolve_bot",
                    description = "Zayıf veya hata yapan bir botun yönergesini geliştirir, yeni kural/iyileştirme ekler, rolünü günceller veya eksik becerilerini (skills) takar; yapılan evrimi CEO beynine kalıcı ders olarak işler.",
                    props = mapOf(
                        "bot" to "Geliştirilecek botun adı veya kimliği",
                        "improvement" to "Botun yönergesine kalıcı olarak eklenecek geliştirme/kural metni",
                        "new_persona" to "İsteğe bağlı: yönergeyi tamamen yenilemek için tam sistem metni",
                        "new_role" to "İsteğe bağlı: güncellenmiş tek satırlık görev tanımı",
                        "add_skills" to "İsteğe bağlı: eklenecek virgülle ayrılmış beceriler (ör. 'deep-verify,brief-writer')",
                    ),
                    required = listOf("bot"),
                ),
            )
        }
    }

    private fun fnSpec(
        name: String,
        description: String,
        props: Map<String, String>,
        required: List<String>,
    ): JsonObject = buildJsonObject {
        put("type", "function")
        putJsonObject("function") {
            put("name", name)
            put("description", description)
            putJsonObject("parameters") {
                put("type", "object")
                putJsonObject("properties") {
                    props.forEach { (k, desc) ->
                        putJsonObject(k) {
                            put("type", "string")
                            put("description", desc)
                        }
                    }
                }
                if (required.isNotEmpty()) {
                    putJsonArray("required") { required.forEach { add(it) } }
                }
            }
        }
    }

    /** Tek bir araç çağrısını yürütür; dış veriyi prompt-injection korumalı döndürür. */
    suspend fun execute(
        context: Context?,
        bot: PhoneBot,
        name: String,
        argsJson: String,
        onStatus: (String) -> Unit,
        runMobileTask: (suspend (String) -> String)? = null,
        delegateBot: (suspend (String, String) -> String)? = null,
        runPoolTurn: (suspend (MasterBotActions.PoolTurnRequest) -> BotPoolRunner.SlotTurnResult)? = null,
        directoryHttpGet: ((String) -> String)? = null,
        searchFn: suspend (String) -> List<SearchHit> = ::liveWebSearch,
        fetchTweetFn: suspend (String) -> Result<com.hermes.mobile.data.db.FeedItemEntity> = ::liveFetchTweet,
        fetchUrlFn: suspend (String) -> String = ::liveFetchUrl,
        browserFn: suspend (Context?, String, String, Int?, Int?, String, Boolean) -> OpenBotBrowser.PageSnapshot = OpenBotBrowser::open,
        computerFn: suspend (Context?, String, String, String, String, String) -> String = OpenBotComputerClient::execute,
    ): ExecutionResult {
        val args = runCatching { Json.parseToJsonElement(argsJson) as? JsonObject }.getOrNull() ?: JsonObject(emptyMap())
        fun arg(k: String): String = (args[k] as? JsonPrimitive)?.contentOrNull?.trim().orEmpty()

        return try {
            when (name) {
                "web_search" -> {
                    if (!bot.mayUseNet) return ExecutionResult("web_search (kapalı)", false, "Bu botta internet yetkisi kapalı.")
                    val q = arg("query")
                    if (q.isBlank()) return ExecutionResult("web_search", false, "Arama sorgusu boş.")
                    val label = "Web araması: ${q.take(60)}"
                    onStatus("🔍 $label")
                    val hits = searchFn(q)
                    if (hits.isEmpty()) {
                        ExecutionResult(label, true, "Sonuç bulunamadı (sorgu: $q). Farklı anahtar sözcüklerle yeniden deneyebilirsin.")
                    } else {
                        val formatted = hits.mapIndexed { i, h ->
                            "${i + 1}. ${h.title}\n   URL: ${h.url}" + if (h.snippet.isNotBlank()) "\n   Özet: ${h.snippet}" else ""
                        }.joinToString("\n\n")
                        ExecutionResult(label, true, RulePrompts.wrap("[Web Arama Sonuçları: $q]\n$formatted"))
                    }
                }
                "fetch_x" -> {
                    if (!bot.mayUseNet) return ExecutionResult("fetch_x (kapalı)", false, "Bu botta internet yetkisi kapalı.")
                    val url = BotLinkFetcher.normalizeXUrl(arg("url"))
                    val label = "X gönderisi: ${url.substringAfterLast('/').take(24)}"
                    onStatus("𝕏 Gönderi okunuyor…")
                    val res = fetchTweetFn(url)
                    res.fold(
                        onSuccess = { item ->
                            ExecutionResult(label, true, RulePrompts.wrap("[X Gönderisi]\n" + BotLinkFetcher.formatFeedItem(item)))
                        },
                        onFailure = { err ->
                            ExecutionResult(label, false, "X gönderisi çekilemedi: ${err.message ?: "erişilemedi"}")
                        },
                    )
                }
                "fetch_url" -> {
                    if (!bot.mayUseNet) return ExecutionResult("fetch_url (kapalı)", false, "Bu botta internet yetkisi kapalı.")
                    val url = arg("url")
                    if (!RuleGuard.isHttpsUrl(url)) return ExecutionResult("fetch_url", false, "Geçersiz https:// adresi: $url")
                    val host = runCatching { java.net.URI(url).host.orEmpty() }.getOrDefault(url.take(36))
                    val label = "Sayfa okuma: $host"
                    onStatus("📄 $label")
                    val text = fetchUrlFn(url)
                    if (text.isBlank()) ExecutionResult(label, false, "Sayfadan metin çıkarılamadı (JS gerektiriyorsa browser_open deneyebilirsin).")
                    else ExecutionResult(label, true, RulePrompts.wrap("[Sayfa İçeriği: $url]\n$text"))
                }
                "read_x_feed" -> {
                    if (!bot.mayUseNet) return ExecutionResult("read_x_feed (kapalı)", false, "Bu botta internet yetkisi kapalı.")
                    if (context == null) return ExecutionResult("read_x_feed", false, "Bağlı X akışı bu ortamda hazır değil.")
                    val handle = arg("handle").removePrefix("@")
                    val q = arg("query")
                    val label = if (handle.isNotBlank()) "X Akışı (@$handle)" else "Bağlı X Akışı"
                    onStatus("𝕏 $label okunuyor…")
                    val rule = if (handle.isNotBlank() || q.isNotBlank()) {
                        BotRule(
                            id = "openbot-xfeed",
                            botId = bot.id,
                            name = "X",
                            trigger = RuleTrigger(kind = TriggerKind.Manual, sender = handle, contains = if (q.isNotBlank()) listOf(q) else emptyList()),
                            input = RuleInput.XFeed,
                            action = RuleAction(kind = ActionKind.Note),
                        )
                    } else null
                    val items = RuleSources.xFeed(context, rule)
                    if (items.isEmpty()) ExecutionResult(label, true, "Bağlı X akışında eşleşen güncel gönderi yok.")
                    else {
                        val body = items.take(10).mapIndexed { i, itm -> "${i + 1}. ${itm.sender}: ${itm.text.take(450)}" }.joinToString("\n\n")
                        ExecutionResult(label, true, RulePrompts.wrap("[$label]\n$body"))
                    }
                }
                "browser_open" -> {
                    if (!bot.mayUseBrowser) return ExecutionResult("browser_open (kapalı)", false, "Bu botta tarayıcı yetkisi kapalı.")
                    val url = arg("url")
                    val click = arg("click_text")
                    val clickIdx = arg("click_index").toIntOrNull()
                    val typeIdx = arg("type_index").toIntOrNull()
                    val typeTxt = arg("type_text")
                    val scroll = arg("scroll_down").equals("true", ignoreCase = true)
                    if (!RuleGuard.isHttpsUrl(url)) return ExecutionResult("browser_open", false, "Tarayıcı yalnızca https:// adresi açar: $url")
                    val host = runCatching { java.net.URI(url).host.orEmpty() }.getOrDefault(url.take(36))
                    val label = when {
                        clickIdx != null -> "Tarayıcı ($host · [$clickIdx])"
                        click.isNotBlank() -> "Tarayıcı ($host · \"$click\")"
                        typeIdx != null -> "Tarayıcı ($host · yaz [$typeIdx])"
                        else -> "Tarayıcı: $host"
                    }
                    onStatus("🌐 $label")
                    val snap = browserFn(context, url, click, clickIdx, typeIdx, typeTxt, scroll)
                    val summary = buildString {
                        append("[Canlı Tarayıcı Sayfası]\n")
                        append("Başlık: ").append(snap.title).append('\n')
                        append("URL: ").append(snap.url).append('\n')
                        if (snap.actionNote.isNotBlank()) append("Eylem: ").append(snap.actionNote).append('\n')
                        append("\nMetin:\n").append(snap.text.ifBlank { "(görünür metin boş)" })
                        if (snap.elements.isNotEmpty()) {
                            append("\n\nEtkileşimli DOM Haritası:\n")
                            snap.elements.take(25).forEach { el ->
                                append('[').append(el.index).append("] ").append(el.kind).append(": ").append(el.label)
                                if (el.href.isNotBlank()) append(" -> ").append(el.href)
                                append('\n')
                            }
                        } else if (snap.links.isNotEmpty()) {
                            append("\n\nSayfadaki Bağlantılar:\n")
                            snap.links.take(15).forEach { (t, u) -> append("- ").append(t).append(" -> ").append(u).append('\n') }
                        }
                    }
                    ExecutionResult(label, true, RulePrompts.wrap(summary))
                }
                "memory_save" -> {
                    val fact = arg("fact")
                    val tag = arg("tag")
                    if (context == null) return ExecutionResult("Hafıza", false, "Hafıza deposu bu ortamda kapalı.")
                    val ok = OpenBotMemoryStore.addEntry(context, bot.id, fact, tag)
                    val label = "Hafızaya kaydedildi: ${fact.take(45)}"
                    onStatus("🧠 $label")
                    ExecutionResult(label, ok, if (ok) "MEMORY.md içine kaydedildi: $fact" else "Boş metin kaydedilmedi.")
                }
                "memory_search" -> {
                    val q = arg("query")
                    if (context == null) return ExecutionResult("Hafıza araması", false, "Hafıza deposu bu ortamda kapalı.")
                    val hits = OpenBotMemoryStore.search(context, bot.id, q)
                    val label = if (q.isBlank()) "Hafıza okundu" else "Hafıza araması: ${q.take(40)}"
                    onStatus("🧠 $label")
                    ExecutionResult(label, true, if (hits.isEmpty()) "Eşleşen hafıza kaydı yok." else hits.joinToString("\n") { "- $it" })
                }
                "memory_delete" -> {
                    val q = arg("query")
                    if (context == null) return ExecutionResult("Hafıza silme", false, "Hafıza deposu bu ortamda kapalı.")
                    val n = OpenBotMemoryStore.deleteMatching(context, bot.id, q)
                    ExecutionResult("Hafızadan silindi ($n)", n > 0, if (n > 0) "$n kayıt silindi." else "Eşleşen kayıt bulunamadı.")
                }
                "save_brief" -> {
                    val title = arg("title").ifBlank { "Araştırma Raporu" }
                    val content = arg("content")
                    if (context == null || content.isBlank()) return ExecutionResult("Rapor kaydı", false, "Kaydedilecek içerik boş.")
                    val meta = OpenBotMemoryStore.saveBrief(context, bot.id, title, content)
                    val label = "Rapor kaydedildi: ${meta.title.take(45)}"
                    onStatus("📝 $label")
                    ExecutionResult(label, true, "Kalıcı rapor kaydedildi: ${meta.fileName} (Bot profilindeki 'Kayıtlı Raporlar' bölümünden paylaşılabilir).")
                }
                "calc" -> {
                    val expr = arg("expression")
                    val res = OpenBotMath.eval(expr)
                    ExecutionResult("Hesap: $expr = $res", true, "$expr = $res")
                }
                "workspace_write" -> {
                    if (context == null) return ExecutionResult("Ortak alan", false, "Çalışma alanı bu ortamda hazır değil.")
                    val path = arg("path")
                    val content = arg("content")
                    val meta = OpenBotWorkspace.writeFile(context, path, content, bot.name)
                        ?: return ExecutionResult("Ortak alan", false, "Geçersiz dosya yolu veya sınır aşıldı: $path")
                    onStatus("📁 Ortak alana yazıldı: ${meta.path}")
                    ExecutionResult("Ortak dosya: ${meta.path}", true, "✓ Ortak çalışma alanına yazıldı: ${meta.path} (${meta.sizeBytes} bayt). Diğer tüm botlar `workspace_read(\"${meta.path}\")` ile okuyabilir.")
                }
                "workspace_read" -> {
                    if (context == null) return ExecutionResult("Ortak alan", false, "Çalışma alanı bu ortamda hazır değil.")
                    val path = arg("path")
                    val body = OpenBotWorkspace.readFile(context, path)
                        ?: return ExecutionResult("Ortak dosya okuma", false, "Dosya bulunamadı: $path")
                    ExecutionResult("Ortak dosya okundu: $path", true, RulePrompts.wrap("[Ortak Çalışma Alanı: $path]\n$body"))
                }
                "workspace_list" -> {
                    if (context == null) return ExecutionResult("Ortak alan", false, "Çalışma alanı bu ortamda hazır değil.")
                    val files = OpenBotWorkspace.listFiles(context)
                    if (files.isEmpty()) ExecutionResult("Ortak alan boş", true, "Ortak çalışma alanında henüz dosya yok.")
                    else ExecutionResult("Ortak alan (${files.size} dosya)", true, files.joinToString("\n") { "- ${it.path} (${it.sizeBytes} B)" })
                }
                "memory_topic_write" -> {
                    if (context == null) return ExecutionResult("Konu hafızası", false, "Hafıza deposu bu ortamda hazır değil.")
                    val topic = arg("topic")
                    val content = arg("content")
                    if (topic.isBlank() || content.isBlank()) return ExecutionResult("Konu hafızası", false, "Konu adı ve içerik gerekli.")
                    val append = arg("append").equals("true", ignoreCase = true)
                    val slug = OpenBotWorkspace.writeTopic(context, bot.id, topic, content, append)
                    ExecutionResult("Konu notu: $slug.md", true, "✓ Konu notu kaydedildi: memory/$slug.md")
                }
                "memory_topic_read" -> {
                    if (context == null) return ExecutionResult("Konu hafızası", false, "Hafıza deposu bu ortamda hazır değil.")
                    val topic = arg("topic")
                    if (topic.isBlank()) {
                        val topics = OpenBotWorkspace.listTopics(context, bot.id)
                        ExecutionResult("Konu listesi (${topics.size})", true, if (topics.isEmpty()) "Kayıtlı konu notu yok." else "Konular: ${topics.joinToString(", ")}")
                    } else {
                        val body = OpenBotWorkspace.readTopic(context, bot.id, topic)
                            ?: return ExecutionResult("Konu okuma", false, "Konu notu bulunamadı: $topic")
                        ExecutionResult("Konu okundu: $topic", true, body)
                    }
                }
                "memory_consolidate" -> {
                    if (context == null) return ExecutionResult("Dream sıkıştırma", false, "Hafıza deposu bu ortamda hazır değil.")
                    val rep = OpenBotWorkspace.consolidateMemory(context, bot.id)
                    ExecutionResult("Hafıza sıkıştırıldı", true, "✓ Dream hafıza bakımı tamam: ${rep.kept} aktif kayıt korundu, ${rep.archived} eski kayıt archive.md'ye taşındı, ${rep.deduped} yineleme temizlendi.")
                }
                "skill_save" -> {
                    if (context == null) return ExecutionResult("Beceri kaydı", false, "Beceri deposu bu ortamda hazır değil.")
                    val name = arg("name")
                    val slug = arg("slug").ifBlank { name }
                    val summary = arg("summary")
                    val instructions = arg("instructions")
                    val triggers = arg("triggers").split(',', '|').map { it.trim() }.filter { it.isNotBlank() }
                    val saved = OpenBotSkillStore.saveCustomSkill(context, slug, name, summary, instructions, triggers)
                        ?: return ExecutionResult("Beceri kaydı", false, "Beceri kaydedilemedi (geçersiz ad, yerleşik çakışma veya boş talimat).")
                    ExecutionResult("Beceri kaydedildi: /${saved.id}", true, "✓ Özel beceri kaydedildi: **${saved.name}** (`/${saved.id}`). Sohbette `/` yazarak tek dokunuşla seçilebilir.")
                }
                "bot_send_message" -> {
                    if (context == null) return ExecutionResult("Bot mesajı", false, "Gelen kutusu bu ortamda hazır değil.")
                    val targetRef = arg("to_bot")
                    val body = arg("message")
                    val subject = arg("subject").ifBlank { "Ekip Devri" }
                    val target = MasterBotActions.findInstalledBot(targetRef)
                        ?: return ExecutionResult("Bot mesajı", false, "'$targetRef' adlı hedef bot bulunamadı.")
                    val sent = OpenBotWorkspace.sendBotMessage(context, bot.name, target.id, subject, body)
                    ExecutionResult("Bot mesajı → ${target.name}", true, "✓ ${target.name} botunun gelen kutusuna bırakıldı [${sent.subject}]. Bir sonraki çalışmasında bu notu doğrudan görecek.")
                }
                "task_manage" -> {
                    val action = arg("action").lowercase().ifBlank { "list" }
                    when (action) {
                        "list" -> {
                            val items = BotTaskStore.tasks.value
                            if (items.isEmpty()) ExecutionResult("Görev panosu boş", true, "Görev panosunda henüz kayıt yok.")
                            else {
                                val text = items.take(25).joinToString("\n") { t ->
                                    "- [${t.id}] (${BotTask.statusLabel(t.status)} · ${BotTask.priorityLabel(t.priority)}) ${t.title}" +
                                        (if (t.botName.isNotBlank()) " · Bot: ${t.botName}" else "") +
                                        (if (t.dueText.isNotBlank()) " · Tarih: ${t.dueText}" else "")
                                }
                                ExecutionResult("Görev panosu (${items.size})", true, text)
                            }
                        }
                        "create" -> {
                            val title = arg("title")
                            if (title.isBlank()) return ExecutionResult("Görev ekle", false, "Görev başlığı ('title') gerekli.")
                            val assigned = arg("assign_bot").takeIf { it.isNotBlank() }?.let(MasterBotActions::findInstalledBot)
                            val created = BotTaskStore.createTask(
                                title = title,
                                details = arg("details"),
                                priority = arg("priority"),
                                botId = assigned?.id ?: bot.id,
                                botName = assigned?.name ?: arg("assign_bot").ifBlank { bot.name },
                                dueText = arg("due"),
                                status = arg("status").ifBlank { BotTask.STATUS_TODO },
                            )
                            ExecutionResult("Görev eklendi: ${created.title.take(36)}", true, "✓ Görev panosuna eklendi: [${created.id}] ${created.title} (${BotTask.statusLabel(created.status)} · Sorumlu: ${created.botName}).")
                        }
                        "update", "done" -> {
                            val tid = arg("task_id")
                            val targetId = tid.ifBlank {
                                val needle = arg("title").lowercase()
                                if (needle.isNotBlank()) BotTaskStore.tasks.value.firstOrNull { it.title.lowercase().contains(needle) }?.id.orEmpty() else ""
                            }
                            if (targetId.isBlank()) return ExecutionResult("Görev güncelle", false, "Güncellenecek 'task_id' gerekli.")
                            val assigned = arg("assign_bot").takeIf { it.isNotBlank() }?.let(MasterBotActions::findInstalledBot)
                            val updated = BotTaskStore.updateTask(
                                id = targetId,
                                title = arg("title").ifBlank { null },
                                details = arg("details").ifBlank { null },
                                status = if (action == "done") BotTask.STATUS_DONE else arg("status").ifBlank { null },
                                priority = arg("priority").ifBlank { null },
                                botId = assigned?.id,
                                botName = assigned?.name ?: arg("assign_bot").ifBlank { null },
                                dueText = arg("due").ifBlank { null },
                            ) ?: return ExecutionResult("Görev güncelle", false, "Görev bulunamadı: $targetId")
                            ExecutionResult("Görev güncellendi: ${updated.title.take(36)}", true, "✓ [${updated.id}] ${updated.title} → ${BotTask.statusLabel(updated.status)}.")
                        }
                        else -> ExecutionResult("task_manage", false, "Geçersiz eylem: $action (list | create | update | done)")
                    }
                }
                "routine_draft" -> {
                    if (context == null) return ExecutionResult("Rutin taslağı", false, "Kural deposu bu ortamda hazır değil.")
                    val name = arg("name").ifBlank { "Zamanlı Bot Rutini" }.take(60)
                    val hhmm = arg("time_hhmm")
                    if (!hhmm.matches(Regex("""([01]\d|2[0-3]):[0-5]\d"""))) {
                        return ExecutionResult("Rutin taslağı", false, "Saat HH:mm biçiminde olmalı (ör. '08:30').")
                    }
                    val targetBot = arg("target_bot").takeIf { it.isNotBlank() }?.let(MasterBotActions::findInstalledBot) ?: bot
                    val inputKind = when (arg("source").lowercase()) {
                        "xfeed", "x" -> RuleInput.XFeed
                        "waiting", "mesaj" -> RuleInput.Waiting
                        "calendar", "takvim" -> RuleInput.Calendar
                        "uyap" -> RuleInput.Uyap
                        else -> RuleInput.Notes
                    }
                    val now = System.currentTimeMillis()
                    val rule = BotRule(
                        id = "rtn-${PhoneBotStore.newId().take(10)}",
                        name = name,
                        said = arg("prompt").ifBlank { name }.take(400),
                        trigger = RuleTrigger(kind = TriggerKind.Time, time = hhmm),
                        input = inputKind,
                        step = com.hermes.mobile.data.bots.rules.StepKind.Summary,
                        action = RuleAction(kind = ActionKind.Notify, text = arg("prompt").take(400)),
                        botId = targetBot.id,
                        createdAt = now,
                    )
                    // Güvenlik sözleşmesi (Suparagent ROUTINES.md + routine_rehearsal): taslak KAPALI kaydedilir;
                    // kullanıcı Kurallar ekranından onaylayıp açmadan kendiliğinden tetiklenmez.
                    val savedOk = com.hermes.mobile.data.bots.rules.RuleRuntime.store(context).save(rule)
                    val nextTime = com.hermes.mobile.data.bots.rules.RuleClock.next(listOf(rule.approve()), now, java.time.ZoneId.systemDefault())?.second
                    val nextFormatted = if (nextTime != null) {
                        java.text.SimpleDateFormat("dd.MM HH:mm", java.util.Locale.forLanguageTag("tr")).format(java.util.Date(nextTime))
                    } else hhmm
                    ExecutionResult(
                        "Rutin taslağı (prova): $name",
                        savedOk,
                        if (savedOk) "✓ Rutin taslağı güvenli biçimde KAPALI (duraklatılmış) olarak kaydedildi.\n- Ad: $name\n- Bot: ${targetBot.name}\n- Kuru Prova (Rehearsal) Sonraki Çalışma: $nextFormatted\n- Etkinleştirmek için: Botlar → Kurallar ekranından taslağı inceleyip 'Aç' dokun."
                        else "Rutin taslağı kaydedilemedi.",
                    )
                }
                "delegate_bot" -> {
                    val targetName = arg("bot_name")
                    val subTask = arg("task")
                    if (targetName.isBlank() || subTask.isBlank()) return ExecutionResult("Alt bot", false, "Hedef bot adı ve görev gerekli.")
                    val runner = delegateBot ?: return ExecutionResult("Alt bot", false, "Bu oturumda alt bot delegasyonu kapalı (döngü koruması).")
                    val label = "Alt bot ($targetName): ${subTask.take(45)}"
                    onStatus("🤝 $targetName botuna soruluyor…")
                    val out = runner(targetName, subTask)
                    ExecutionResult(label, true, RulePrompts.wrap("[$targetName Yanıtı]\n$out"))
                }
                "mobile_use" -> {
                    if (!bot.mayUsePhone) return ExecutionResult("mobile_use (kapalı)", false, "Bu botta telefon kullanımı yetkisi kapalı.")
                    val task = arg("task")
                    if (task.isBlank()) return ExecutionResult("mobile_use", false, "Telefon görevi boş.")
                    val label = "Mobil görev: ${task.take(50)}"
                    onStatus("📱 $label")
                    val runner = runMobileTask ?: return ExecutionResult(label, false, "Telefon denetleyicisi bu oturumda bağlı değil.")
                    val out = runner(task)
                    ExecutionResult(label, true, out)
                }
                "computer_use" -> {
                    if (!bot.mayUseComputer) return ExecutionResult("computer_use (kapalı)", false, "Bu botta bilgisayar kullanımı yetkisi kapalı.")
                    val target = arg("target").ifBlank { "win11" }
                    val action = arg("action").ifBlank { "status" }
                    val command = arg("command")
                    val path = arg("path")
                    val url = arg("url")
                    val label = "Bilgisayar ($target · $action)"
                    onStatus("🖥️ $label")
                    val out = computerFn(context, target, action, command, path, url)
                    ExecutionResult(label, true, RulePrompts.wrap("[$label]\n$out"))
                }
                "master_list_bots" -> {
                    if (!bot.mayOrchestrate) return ExecutionResult("master_list_bots (kapalı)", false, "Yalnız CEO bu aracı kullanabilir.")
                    val includeCat = !arg("include_catalog").equals("false", ignoreCase = true)
                    MasterBotActions.listBotsAndCatalog(context, arg("filter"), includeCat)
                }
                "master_fetch_directory" -> {
                    if (!bot.mayOrchestrate) return ExecutionResult("master_fetch_directory (kapalı)", false, "Yalnız CEO bu aracı kullanabilir.")
                    MasterBotActions.fetchDirectory(
                        masterBot = bot,
                        query = arg("query"),
                        category = arg("category"),
                        importSlug = arg("import_slug"),
                        onStatus = onStatus,
                        httpGet = directoryHttpGet,
                    )
                }
                "master_create_bot" -> {
                    if (!bot.mayOrchestrate) return ExecutionResult("master_create_bot (kapalı)", false, "Yalnız CEO bu aracı kullanabilir.")
                    MasterBotActions.createBot(context, bot, args, onStatus, directoryHttpGet)
                }
                "master_authorize_bot" -> {
                    if (!bot.mayOrchestrate) return ExecutionResult("master_authorize_bot (kapalı)", false, "Yalnız CEO bu aracı kullanabilir.")
                    MasterBotActions.authorizeBot(bot, args)
                }
                "master_run_pool" -> {
                    if (!bot.mayOrchestrate) return ExecutionResult("master_run_pool (kapalı)", false, "Yalnız CEO bu aracı kullanabilir.")
                    MasterBotActions.runPoolTool(context, bot, args, onStatus, runPoolTurn, directoryHttpGet)
                }
                "ceo_radar_scan" -> {
                    if (!bot.mayOrchestrate) return ExecutionResult("ceo_radar_scan (kapalı)", false, "Yalnız CEO bu aracı kullanabilir.")
                    CeoActions.radarScan(context, arg("scope"), onStatus)
                }
                "ceo_brain_learn" -> {
                    if (!bot.mayOrchestrate) return ExecutionResult("ceo_brain_learn (kapalı)", false, "Yalnız CEO bu aracı kullanabilir.")
                    CeoActions.brainLearn(args)
                }
                "ceo_fleet_audit" -> {
                    if (!bot.mayOrchestrate) return ExecutionResult("ceo_fleet_audit (kapalı)", false, "Yalnız CEO bu aracı kullanabilir.")
                    CeoActions.fleetAudit()
                }
                "ceo_retire_bot" -> {
                    if (!bot.mayOrchestrate) return ExecutionResult("ceo_retire_bot (kapalı)", false, "Yalnız CEO bu aracı kullanabilir.")
                    CeoActions.retireBot(bot, args)
                }
                "ceo_evolve_bot" -> {
                    if (!bot.mayOrchestrate) return ExecutionResult("ceo_evolve_bot (kapalı)", false, "Yalnız CEO bu aracı kullanabilir.")
                    CeoActions.evolveBot(bot, args)
                }
                "brain_search" -> {
                    val q = arg("query")
                    val folder = arg("folder")
                    val hits = BotSecondBrain.search(q, folderFilter = folder, limit = 6, minConfidence = 0.25)
                    val label = "2. Beyin arama: ${q.take(40)}"
                    onStatus("🧠 $label")
                    if (hits.isEmpty()) {
                        ExecutionResult(label, true, "2. Beyin kasasında '$q' için yüksek güvenli eşleşme bulunamadı.")
                    } else {
                        val txt = hits.mapIndexed { i, h ->
                            val pct = (h.confidence * 100).toInt()
                            "${i + 1}. **${h.note.title}** (`${h.note.relativePath}` · güven %$pct)\n   ${h.snippet}"
                        }.joinToString("\n\n")
                        ExecutionResult("2. Beyin (${hits.size} not)", true, txt)
                    }
                }
                "brain_save" -> {
                    val title = arg("title")
                    val content = arg("content")
                    val folder = arg("folder").ifBlank { BotSecondBrain.FOLDER_KNOWLEDGE }
                    val tags = arg("tags").split(',', ';').map { it.trim() }.filter { it.isNotBlank() }
                    val links = arg("links").split(',', ';').map { it.trim() }.filter { it.isNotBlank() }
                    val visibility = arg("visibility").ifBlank { "normal" }
                    val append = arg("append").equals("true", ignoreCase = true)
                    val saved = BotSecondBrain.saveNote(
                        title = title,
                        content = content,
                        folder = folder,
                        tags = tags,
                        links = links,
                        visibility = visibility,
                        author = bot.name,
                        append = append,
                    ) ?: return ExecutionResult("2. Beyin kaydı", false, "Başlık veya içerik boş; not kaydedilemedi.")
                    onStatus("🧠 2. Beyne kaydedildi: ${saved.relativePath}")
                    ExecutionResult("2. Beyin: ${saved.title.take(36)}", true, "✓ 2. Beyin kasasına kaydedildi: `${saved.relativePath}` (${saved.tags.joinToString(", ").ifBlank { "etiketsiz" }}).")
                }
                "brain_today" -> {
                    onStatus("📅 2. Beyin günlük özeti hazırlanıyor…")
                    ExecutionResult("2. Beyin · Bugün", true, BotSecondBrain.todayRecap())
                }
                "brain_doctor" -> {
                    val rep = BotSecondBrain.doctor()
                    val summary = buildString {
                        append("[🩺 2. BEYİN DOKTOR RAPORU — ").append(if (rep.healthy) "SAĞLIKLI ✓" else "DİKKAT ⚠").append("]\n")
                        append("- Toplam not: ").append(rep.totalNotes).append(" (Gizli: ").append(rep.privateCount).append(")\n")
                        append("- Gelen Kutusu (000-Inbox): ").append(rep.inboxCount).append(" bekleyen\n")
                        append("- Toplam [[wikilink]]: ").append(rep.totalLinks).append('\n')
                        if (rep.folderCounts.isNotEmpty()) {
                            append("- Klasörler: ").append(rep.folderCounts.entries.joinToString(", ") { "${it.key}=${it.value}" }).append('\n')
                        }
                        if (rep.brokenLinks.isNotEmpty()) {
                            append("- Kopuk bağlantılar (${rep.brokenLinks.size}): ").append(rep.brokenLinks.joinToString("; ")).append('\n')
                        } else {
                            append("- Kopuk bağlantı yok ✓\n")
                        }
                    }.trim()
                    ExecutionResult("2. Beyin Doktoru", true, summary)
                }
                "hermes_inspect_sessions" -> {
                    val limit = arg("limit").toIntOrNull() ?: 6
                    BotHarness.inspectHermesSessions(context, arg("query"), limit, onStatus)
                }
                "hermes_dispatch_task" -> {
                    BotHarness.dispatchToHermes(context, bot, arg("task"), arg("model"), arg("session_id"), onStatus)
                }
                else -> ExecutionResult(name, false, "Bilinmeyen araç: $name")
            }
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            ExecutionResult(name, false, "Araç hatası (${e.javaClass.simpleName}): ${e.message?.take(220) ?: "bilinmiyor"}")
        }
    }

    /** Canlı DuckDuckGo HTML + Bing RSS yedekli internet araması (API anahtarı gerekmez). */
    suspend fun liveWebSearch(query: String): List<SearchHit> = withContext(Dispatchers.IO) {
        val encoded = URLEncoder.encode(query.trim(), "UTF-8")
        val ddgUrl = "https://html.duckduckgo.com/html/?q=$encoded"
        val ddgHtml = runCatching { fetchRawText(ddgUrl) }.getOrNull().orEmpty()
        val ddgHits = parseDuckDuckGoHtml(ddgHtml)
        if (ddgHits.isNotEmpty()) return@withContext ddgHits

        val bingUrl = "https://www.bing.com/search?format=rss&q=$encoded"
        val bingXml = runCatching { fetchRawText(bingUrl) }.getOrNull().orEmpty()
        parseBingRss(bingXml)
    }

    private fun fetchRawText(url: String): String {
        val req = Request.Builder()
            .url(url)
            .header("User-Agent", "Mozilla/5.0 (Linux; Android 14; SM-S918B) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/126.0.0.0 Mobile Safari/537.36")
            .header("Accept-Language", "tr-TR,tr;q=0.9,en-US;q=0.8,en;q=0.7")
            .get()
            .build()
        SharedHttp.client.newCall(req).execute().use { res ->
            if (!res.isSuccessful) throw IOException("Arama motoru HTTP ${res.code} döndü")
            return res.body?.string().orEmpty()
        }
    }

    internal fun parseDuckDuckGoHtml(html: String): List<SearchHit> {
        if (html.isBlank()) return emptyList()
        val out = ArrayList<SearchHit>()
        val seen = HashSet<String>()
        for (m in DDG_BLOCK_RX.findAll(html)) {
            val rawHref = decodeHtmlEntities(m.groupValues[1])
            val resolved = unwrapDuckDuckGoHref(rawHref)
            if (!resolved.startsWith("https://") && !resolved.startsWith("http://")) continue
            if (!seen.add(resolved)) continue
            val title = cleanHtml(m.groupValues[2]).take(140)
            val snippet = cleanHtml(m.groupValues[3]).take(280)
            if (title.isBlank()) continue
            out += SearchHit(title = title, url = resolved, snippet = snippet)
            if (out.size >= 8) break
        }
        return out
    }

    internal fun unwrapDuckDuckGoHref(href: String): String {
        val trimmed = href.trim()
        val uddgIdx = trimmed.indexOf("uddg=")
        if (uddgIdx >= 0) {
            val part = trimmed.substring(uddgIdx + 5).substringBefore('&')
            return runCatching { URLDecoder.decode(part, "UTF-8") }.getOrDefault(trimmed)
        }
        return if (trimmed.startsWith("//")) "https:$trimmed" else trimmed
    }

    internal fun parseBingRss(xml: String): List<SearchHit> {
        if (xml.isBlank()) return emptyList()
        val out = ArrayList<SearchHit>()
        val seen = HashSet<String>()
        for (m in BING_ITEM_RX.findAll(xml)) {
            val title = cleanHtml(m.groupValues[1]).take(140)
            val link = decodeHtmlEntities(m.groupValues[2]).trim()
            val desc = cleanHtml(m.groupValues[3]).take(280)
            if (!link.startsWith("http") || !seen.add(link) || title.isBlank()) continue
            out += SearchHit(title = title, url = link, snippet = desc)
            if (out.size >= 8) break
        }
        return out
    }

    private suspend fun liveFetchTweet(url: String) =
        withContext(Dispatchers.IO) {
            val primary = com.hermes.mobile.data.XFeedConnector(SharedHttp.client).fetchTweetByUrl(url)
            if (primary.isSuccess) return@withContext primary
            val ref = com.hermes.mobile.data.XFeedConnector.extractXStatusRef(url) ?: return@withContext primary
            val encoded = URLEncoder.encode(ref.canonicalUrl, "UTF-8")
            runCatching {
                val req = Request.Builder()
                    .url("https://publish.twitter.com/oembed?omit_script=1&url=$encoded")
                    .header("User-Agent", "HermesMobile/9.8")
                    .get()
                    .build()
                SharedHttp.client.newCall(req).execute().use { res ->
                    if (!res.isSuccessful) null else BotLinkFetcher.parseOEmbedJson(res.body?.string().orEmpty(), ref)
                }
            }.getOrNull()?.let { Result.success(it) } ?: primary
        }

    private suspend fun liveFetchUrl(url: String): String =
        RuleSources.webFeed(url).joinToString("\n\n") { it.text }.take(4_500)

    private fun cleanHtml(raw: String): String = decodeHtmlEntities(raw.replace(HTML_TAG_RX, " "))
        .replace(Regex("\\s+"), " ")
        .trim()

    private fun decodeHtmlEntities(s: String): String = s
        .replace("&amp;", "&")
        .replace("&lt;", "<")
        .replace("&gt;", ">")
        .replace("&quot;", "\"")
        .replace("&#39;", "'")
        .replace("&#x27;", "'")
        .replace("&nbsp;", " ")
}
