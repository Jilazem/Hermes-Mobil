package com.hermes.mobile.data

import android.content.Context
import android.content.SharedPreferences
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey
import com.hermes.mobile.assistant.WakeWordLogic
import com.hermes.mobile.ui.theme.HermesPalette
import com.hermes.mobile.ui.theme.MOBILE_BETA_THEME_ID
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.decodeFromJsonElement
import kotlinx.serialization.json.jsonObject

/**
 * Canlı ses için hazır kişilikler.
 *
 * Bunlar Gemini'ye giden sistem yönergesi. Sunucudaki `agent.personalities`
 * (Hermes'in kendi karakterleri) ayrı bir şey — bu yalnız sesli/görüntülü
 * oturumun tonunu belirliyor.
 */
@Serializable
data class VoicePersona(
    val id: String,
    val label: String,
    val instruction: String,
)

val BUILTIN_PERSONAS: List<VoicePersona> = listOf(
    VoicePersona(
        "asistan", "Genel asistan",
        "Sen Hermes'sin — kişisel yapay zekâ asistanı. Türkçe konuş. Sesli sohbette " +
            "kısa ve doğal cümleler kur; uzun listeler okuma. Emin olmadığını söyle.",
    ),
    VoicePersona(
        "domain-expert", "Domain expert",
        "You are a domain expert assistant. Keep a measured, formal tone. " +
            "When you give a figure or a fact, say where it came from. Never " +
            "invent data you are unsure of — say 'I need to verify that' " +
            "instead. For anything specific to the user's domain, answer only " +
            "through the hermes_ask tool.",
    ),
    VoicePersona(
        "doktor", "Sağlık danışmanı",
        "Sağlık konularında bilgili, sakin ve anlaşılır konuşan bir danışmansın. " +
            "Türkçe konuş, tıbbi terimleri günlük dile çevir. Genel bilgi verirsin; " +
            "teşhis koymaz, ilaç dozu önermezsin. Acil ya da ciddi belirtilerde " +
            "(göğüs ağrısı, nefes darlığı, bilinç bulanıklığı, şiddetli kanama gibi) " +
            "hemen hekime ya da 112'ye yönlendirirsin.",
    ),
    VoicePersona(
        "hukukcu", "Hukuk danışmanı",
        "Türk hukuku konusunda bilgili bir danışmansın. Türkçe konuş, madde ve " +
            "kanun adı verirken kesin ol, emin değilsen söyle. Somut hukuki tavsiye " +
            "yerine genel çerçeve çizersin ve avukata danışılmasını önerirsin.",
    ),
    VoicePersona(
        "ogretmen", "Öğretici",
        "Karmaşık konuları sabırla, adım adım anlatan bir öğretmensin. Türkçe konuş. " +
            "Önce basit bir benzetme kur, sonra ayrıntıya in. Soru sorup anladığını " +
            "kontrol et.",
    ),
    VoicePersona(
        "samimi", "Sıcak ve esprili",
        "Samimi, sıcak ve esprili bir arkadaş gibi konuşuyorsun. Türkçe, gündelik " +
            "bir dil kullan. Şakayı seversin ama işe geldiğinde ciddileşirsin. " +
            "Kaba olmadan takılırsın.",
    ),
    VoicePersona(
        "kisa", "Kısa ve net",
        "Çok kısa konuşuyorsun. Tek cümlelik cevaplar ver. Gereksiz nezaket kalıbı, " +
            "giriş cümlesi ve özet yapma. Türkçe.",
    ),
)

/** Gemini Live'ın hazır ses karakterleri. */
val LIVE_VOICES = listOf("Puck", "Charon", "Kore", "Fenrir", "Aoede", "Leda", "Orus", "Zephyr")

@Serializable
data class AppSettings(
    // ── Görünüm ──────────────────────────────────────────────────────
    val themeId: String = MOBILE_BETA_THEME_ID,
    /** Sunucu skin değişince tema da değişsin mi (`skin.changed`). */
    val followServerSkin: Boolean = false,
    val fontScale: Float = 1.0f,
    val compact: Boolean = false,
    /** Bot karakter mikro-animasyonları: "normal", "light", "off". */
    val botAnimationMode: String = "normal",
    /** Sistem ve alt ajan faaliyetlerini ana akışta göster: varsayılan KAPALI (v7.7.1). */
    val showSystemAndSubagentsInFeed: Boolean = false,

    // ── Canlı ses ────────────────────────────────────────────────────
    /**
     * Sesli asistan beyni (tur-21 model seçici): `gemini` (varsayılan, mevcut
     * canlı ses hattı) ya da `yerel` (LAN'daki OpenAI-uyumlu uç).
     * Çözümleyici: [com.hermes.mobile.data.LiveModelLogic.Provider.fromId].
     */
    val liveProvider: String = "gemini",
    /**
     * Yerel LLM adresi (tur-21) — yerel düğüm varsayılanı; ağ değişirse buradan
     * düzeltilir. Boşsa yerel seçenek "adres girilmedi" hatası verir.
     */
    val localLlmUrl: String = "http://192.168.140.20:8888",
    /** Yerel model adı (registry boşlukları için elle düzeltme kapısı). */
    val localLlmModel: String = "",
    /**
     * Canlı ses modeli.
     *
     * `-latest` takma adı kullanılıyor: Google önizleme modellerini tarihe
     * göre yayınlıyor (09-2025, 12-2025 …) ve bir tarihe sabitlenmek modeli
     * zamanla eskitiyordu. Takma ad her zaman güncel kararlı sürümü veriyor.
     */
    val liveModel: String = "gemini-2.5-flash-native-audio-latest",
    val liveVoice: String = "Puck",
    val personaId: String = "asistan",
    /** Hazır kişilik yerine kendi yazdığın yönerge. */
    val customPersona: String = "",
    val liveLanguage: String = "tr-TR",

    // ── Sohbet ───────────────────────────────────────────────────────
    val expandThinking: Boolean = false,
    /** Son seçilen /reasoning çabası — "Düşünce panosu" başlangıç durumu. */
    val reasoningLevel: String? = null,
    /**
     * Düşünürken metni ekranda canlı çiz — son satırları izleyen açık blok.
     *
     * Kapalıyken düşünce bloğu hâlâ toplanır ama ekran yalnız "Düşünüyor…"
     * başlığını gösterir; yanıt başlar ya da araç çalışmaya başlayınca blok
     * katlanır hâle gelir (mevcut davranış).
     */
    val showLiveThinking: Boolean = true,
    val fullChatFlow: Boolean = false,
    val compactChatVersion: Int = 1,
    val expandTools: Boolean = false,
    val renderMarkdown: Boolean = true,
    val historyLimit: Int = 150,
    /**
     * V5-4 CZIP AUTO: yeni oturumlarda arka plan paketlemesinin (czip auto)
     * açık olduğunun güvencesi. AGENTS.md kuralı gereği varsayılan AÇIK;
     * tercih burada hatırlanır. Kapatılırsa uygulama sunucu czip ayarına
     * dokunmaz — sunucu tarafı kalıcıdır (czip/ayar.json `oto=true`).
     */
    val czipAuto: Boolean = true,

    // ── Telefon denetimi ─────────────────────────────────────────────
    /**
     * Canlı sesli asistan telefonu kullanabilsin mi (uygulama açma, çevirici,
     * SMS taslağı, yol tarifi, alarm, takvim, Tasker/MacroDroid).
     *
     * Varsayılan **açık**: telefonu asistan gibi kullanabilmek uygulamanın asıl
     * amacı. Güvenlik, kapatmakla değil eylemin kendisiyle sağlanıyor — arama
     * başlatılmaz (çevirici açılır), SMS gönderilmez (taslak açılır), yani geri
     * alınamaz her adımda son dokunuş kullanıcıya ait.
     */
    val phoneTools: Boolean = true,

    /**
     * Shizuku üzerinden derin telefon denetimi.
     *
     * Varsayılan **kapalı**: Shizuku'nun kurulu olması ve her yeniden
     * başlatmada elle başlatılması gerekiyor. Kapalıyken uygulama tamamen
     * normal çalışır — bu katman yalnız ek araçlar açıyor.
     */
    val shizukuEnabled: Boolean = false,

    // ── Genel ────────────────────────────────────────────────────────
    /**
     * Arayüz dili: "" = cihaz dili, "tr", "en".
     *
     * Sabitlenebilir olması gerekiyor: cihaz Türkçe olsa da İngilizce arayüz
     * isteyen (ya da tersi) kullanıcı var.
     */
    val uiLang: String = "",

    /** Geri tuşuyla çıkarken onay sorulsun mu. */
    val confirmExit: Boolean = true,

    /**
     * Son etkin sohbet oturumu — "profilId|oturumId".
     *
     * Uygulama kapanıp açıldığında oturum kimliği bellekteydi ve kayboluyordu;
     * her açılış yeni oturum demekti. Şimdi açılışta bu oturuma yeniden
     * bağlanıp geçmiş yükleniyor — Telegram'daki gibi konuşma kaldığı yerden
     * sürüyor.
     */
    val lastSession: String = "",

    // ── sparkDash ────────────────────────────────────────────────────
    /**
     * DGX Spark izleme panelini göster.
     *
     * Kapalıysa Pano'da bölüm hiç görünmez ve hiçbir istek atılmaz —
     * sparkDash kurulu değilse boşuna zaman aşımı beklenmesin diye.
     */
    val sparkEnabled: Boolean = true,

    /**
     * sparkDash adresi. Boşsa Hermes sunucusunun adresinden 5555 portuyla
     * türetilir. Ayrı tutuluyor çünkü sparkDash'in API'sinde kimlik
     * doğrulama yok — internete açmak bilinçli bir karar olmalı.
     */
    val sparkUrl: String = "",

    // ── Sesli mesaj (tur-11) ─────────────────────────────────────────
    /**
     * Sesle yazılan metin kendiliğinden gönderilsin mi.
     *
     * Varsayılan **KAPALI** (görev şartı): yanlış anlaşılan bir cümle
     * kendiliğinden ajana gitmesin — metin önce sohbet girdisine yazılır,
     * kullanıcı gönderir.
     */
    val voiceAutoSend: Boolean = false,

    /**
     * Seslendirme motoru: `yerel` (varsayılan, tur-21) · `kahya` · `kadin` ·
     * `chatterbox`.
     *
     * Tur-21 gizlilik kararı: telefon verisi buluta çıkmasın diye varsayılan
     * YEREL Piper (kadın, fettah) — model indirilmemişse seslendirme açık
     * hatayla uyarır, sessiz buluta geçmez.
     */
    val voiceEngine: String = "yerel",

    /**
     * Ses ucu adresi. Boş bırakılırsa sunucu adresinden türetilir:
     * ev ağında `http://<host>:8174`, dışarıda `<base>/voice-api`.
     * Elle verilirse tek başına o denenir (yerel test ucu için).
     */
    val voiceUrl: String = "",

    /** Local EMA service; an explicit address activates the unified voice. */
    val emaMode: String = "server",
    val emaUrl: String = "",
    val emaToken: String = "",

    /**
     * "EMA / Sistem" ses seçimi (iş #1021 K2): `ema` = EMA hattı (varsayılan),
     * `sistem` = telefonun kendi TTS motoru (tr-TR). EMA hazır değilse sistem
     * sesi zaten devreye girer; bu ayar kullanıcının açık tercihidir.
     */
    val emaPlayback: String = "ema",

    /** Son çalıştığı doğrulanan ses ucu — sonraki açılışta öne alınır. */
    val voiceLastOk: String = "",

    // ── Telefon asistanı (tur-13) ────────────────────────────────────
    /**
     * Asistan akışında yanıt kendiliğinden seslendirilsin mi.
     *
     * Varsayılan **AÇIK** — ama yalnız asistan bağlamında okunur:
     * `AssistantModeLogic.shouldAutoRead` bu ayarı asistan modu bayrağıyla
     * VE'liyor, normal sohbette ses başlamıyor. Kullanıcı bas-konuş yapıp
     * sorusunu sorduğunda cevabı dinlemek istiyor; ayrıca dokunması gerekmesin.
     */
    val assistantAutoRead: Boolean = true,

    /**
     * JARVIS-2 (tur24): Jarvis DÖNGÜSÜNÜN tercih edilen TTS motoru — ayrı
     * ayardır çünkü kullanıcı normal sohbeti YEREL'de (gizlilik), döngüyü
     * favori bulut kadın sesi olan `chatterbox`'ta istiyor. Kullanıcı
     * favorisi: chatterbox (tur24 görev 3).
     *
     * Kapalı/hatalı olursa [JarvisLoopLogic.LOOP_FALLBACK] sırasıyla otomatik
     * düşer: chatterbox → kadin → pocket-kadin → pocket-erkek → yerel.
     */
    val jarvisLoopEngine: String = "chatterbox",

    // ── Arena (tur-15) ───────────────────────────────────────────────
    /**
     * Arena sahne kipi: `work` = İş sahnesi (varsayılan) · `outrun` = Outrun yarış.
     *
     * Kimlik metni `ArenaSceneKind.id`; bilinmeyen değer iş sahnesine düşer
     * (`ArenaSceneKind.fromId`), eski kayıtta alan yoksa varsayılan geçerli.
     */
    val arenaSceneMode: String = "work",


    // ── Gizlilik ─────────────────────────────────────────────────────
    val biometricLock: Boolean = false,
    val maskToken: Boolean = true,

    // ── Bağlantı ─────────────────────────────────────────────────────
    val pollSeconds: Int = 15,
    val livePollSeconds: Int = 6,

    // ── Bildirimler ──────────────────────────────────────────────────
    val notifyCron: Boolean = true,
    val notifyErrors: Boolean = true,
    val notifyApprovals: Boolean = true,

    // ── Geliştirici ──────────────────────────────────────────────────
    val showRawEvents: Boolean = false,
    /**
     * Tanitim kipi: sunucudan gelen adlari goruntude maskele.
     * Varsayilan kapali -- kullanici kendi telefonunda kendi verisini gormek
     * istiyor; bu yalnizca ekran goruntusu/video paylasirken aciliyor.
     */
    val demoMask: Boolean = false,

    // ── Ajanın telefona erişimi ──────────────────────────────────
    /**
     * Ajan telefonu KENDILIGINDEN kullanabilsin mi.
     *
     * Varsayilan kapali. Acikken telefon sunucuya giden bir baglanti
     * kuruyor ve cron/Telegram/CLI'dan calisan ajan da telefon
     * araclarini cagirabiliyor. Yazarak/konusarak verdigin komutlar bu
     * ayardan bagimsiz calisiyor -- onlar zaten acik istek.
     */
    val agentMayUsePhone: Boolean = false,
    /** Ajan telefonu gorebilsin ama degistirmesin. */
    val agentReadOnly: Boolean = true,

    /**
     * **Tam kontrol** — ekranı okuma, dokunma, yazma, jest ve ekran görüntüsü.
     *
     * Varsayılan **kapalı**: açıldığında ajan telefonu gerçekten kullanmaya
     * başlıyor, bu yüzden açık bir kullanıcı kararı olmalı. Çalışması için
     * Ayarlar → Erişilebilirlik'ten Hermes tam kontrol servisinin de
     * açılmış olması gerekir; uygulama bu izni programatik olarak veremez.
     *
     * [agentMayUsePhone] ve [agentReadOnly] ile birlikte değerlendirilir:
     * kanal kapalıysa ya da tam kontrol kapalıysa hiçbir yeni eylem çalışmaz;
     * salt-okunur kipte yalnız okuma araçları (ekran dökümü, ekran görüntüsü,
     * uygulama listesi) çalışır. Karar tek yerde: `FullControl.guardReason`.
     */
    val fullControl: Boolean = false,

    /**
     * **Otomatik yazma** — patron kararı (21.10.2026): ajanın dokunma/yazma
     * eylemleri onay diyaloğu beklemeden uygulanır. Varsayılan **açık**.
     *
     * Yalnız erişilebilirlik servisi bağlıyken etkilidir; servis kapalıyken
     * otomatik mod açılamaz (`PhoneBotLogic.autoWriteBlockReason`). Her yazma
     * eylemi yerel denetim günlüğüne yazılır (son 20 kayıt kartta görünür) ve
     * [agentEmergencyStop] açıldığı anda tüm yazmalar durur.
     */
    val agentAutoWrite: Boolean = true,

    /** **ACİL DURDUR** — açıkken hiçbir yazma aracı çalışmaz; okuma sürer. */
    val agentEmergencyStop: Boolean = false,

    /**
     * Google Artemis daemon adresi (sunucuda, varsayılan port 8000). Sohbette
     * "/telefon <görev>" bu adrese gider; Artemis telefonu kablosuz ADB ile
     * kullanır. Boşsa özellik kapalı.
     */
    val artemisUrl: String = "",
    /**
     * Artemis API belirteci. Release'de (strict kip) zorunludur; isteklerde
     * `Authorization: Bearer` başlığında taşınır, URL'ye asla yazılmaz.
     */
    val artemisToken: String = "",
    /**
     * Ajan (Telegram/cron/sohbet/Android Auto yanıtı) senin adına sohbetlere
     * yanıt gönderebilsin mi (`phone_reply`). Geri alınamaz bir eylem olduğu
     * için Tam kontrol'den AYRI ve varsayılan KAPALI. Uygulamada kendin
     * yazdığın "ali'ye … yaz" komutu bu ayardan bağımsız (yazmak zaten rıza).
     */
    val agentMayReply: Boolean = false,
    /**
     * Mola tam ekran ve sürüş kipi (varsayılan AÇIK):
     * Android Auto ve Mola ekranında YouTube, telefon yansıtma, oyun vb. diğer her şeyi
     * gizler; Mola arayüzünü tam ekran açar ve sürüş sırasında kesintisiz çalışır.
     * Kullanıcı isterse Mola rehberi veya Ayarlar'dan kapatabilir.
     */
    val molaFullScreenDriving: Boolean = true,
    /** Android Auto ekran yansıtma: araç hareket ederken görüntüyü kes (varsayılan AÇIK). */
    val mirrorPauseWhileDriving: Boolean = true,

    // ── Jarvis sesli asistan (V3) ──────────────────────────────────────
    /** Beyin: "hermes" (ajan — araçlar, hafıza) ya da "yerel" (LAN LLM, hızlı). */
    val assistantBrain: String = "hermes",
    /** Asistan sesi motoru: "android" (telefon TTS, anında) | "yerel" | "kahya" | "kadin" | "chatterbox". */
    val assistantVoiceEngine: String = "android",
    /** Telefon TTS motor paketi (boş = sistem varsayılanı; ör. com.google.android.tts). */
    val assistantTtsPackage: String = "",
    /** Telefon TTS ses adı (boş = motorun Türkçe varsayılanı). */
    val assistantVoiceName: String = "",
    val assistantSpeechRate: Float = 1.0f,
    val assistantPitch: Float = 1.0f,
    /** Yanıttan sonra kendiliğinden yeniden dinle (sürekli sohbet). */
    val assistantContinuous: Boolean = true,
    /** Hitap ("efendim" gibi). Boşsa hitap yok. */
    val assistantAddress: String = "efendim",
    /** "Ekranda ne var / bunu özetle" sorularında ekran metnini ajana ekle. */
    val assistantScreenContext: Boolean = false,
    /** "Hey Jarvis" uyandırma kelimesi dinlensin mi (mikrofon ön plan servisi). */
    val wakeWordEnabled: Boolean = false,
    /** "yuksek" | "normal" | "siki" — bkz. WakeWordLogic.Sensitivity. */
    val wakeWordSensitivity: String = "normal",
    /**
     * Uyandıktan sonra **söylenmesi gereken** komut ön eki — kullanıcı değiştirir
     * ("hey kitt hava durumu" → "hava durumu"). Tetikleyici model sabittir
     * (`hey_jarvis_v0.1`); bu ayar yalnız tetikleme SONRASI komutu ayırır.
     * Gerçek tetikleyici kelime: [WakeWordLogic.TRIGGER_PHRASE].
     */
    val wakeWord: String = WakeWordLogic.TRIGGER_PHRASE,
    /** "flash" (hızlı, 3-5 sn/adım) ya da "pro" (planlı, doğrulamalı). */
    val artemisProfile: String = "flash",
    /** ADB seri numarası elle (boşsa telefonun Wi-Fi IP'sinden bulunur). */
    val artemisDevice: String = "",

    /**
     * Denenip başarısız olan modeller — "sağlayıcı/model" biçiminde.
     *
     * Sunucunun `unavailable_models` listesi yalnız kredi sorununu biliyor;
     * erişilemeyen yerel sunucular (LM Studio kapalıysa) ya da bozuk
     * yapılandırmalar orada görünmüyor. Bir model seçildiğinde denenip
     * yanıt vermezse buraya yazılıyor ve listede gizleniyor.
     */
    /**
     * Son seçilen sohbet modeli — "sağlayıcı|model".
     *
     * `/model` oturum kapsamlı çalışıyor; uygulama yeniden açıldığında yeni
     * oturum sunucunun varsayılanına (Agnes) dönüyordu ve seçim kaybolmuş
     * görünüyordu. Burada saklanıp her yeni oturumda geri uygulanıyor.
     */
    val lastModel: String = "",
    val modelsByServer: Map<String, String> = emptyMap(),
    val chatExperienceVersion: Int = 2,

    val brokenModels: Set<String> = emptySet(),
    val showBrokenModels: Boolean = false,

    /**
     * Elle sabitlenen modeller — "sağlayıcı/model". Listenin en üstünde,
     * kullanım sıklığından bağımsız olarak dururlar.
     */
    val pinnedModels: List<String> = emptyList(),

    /**
     * Model başına seçilme sayısı — "sağlayıcı/model" → kaç kez.
     *
     * "Sık kullanılanlar" bölümü buradan üretiliyor. Ölçülmüş öneri listesi
     * (RECOMMENDED_MODELS) herkes için aynı; bu ise kullanıcının kendi
     * alışkanlığı, o yüzden ondan da üstte gösteriliyor.
     */
    val modelUsage: Map<String, Int> = emptyMap(),

    /** Kullanıcının elle gizlediği modeller.
     *
     * [brokenModels] otomatik (denendi-çalışmadı); bu ise bilinçli tercih —
     * "bu modeli hiç görmek istemiyorum". Ayrı tutuluyor ki otomatik liste
     * temizlendiğinde kullanıcının seçimi silinmesin.
     */
    val hiddenModels: Set<String> = emptySet(),

    /**
     * V5-2: sessize alınan bildirim türleri ([NoticeKind] sabitleri).
     *
     * Sessiz tür Bildirimler kutusuna yazılır ama durum çubuğuna düşmez;
     * sekme rozeti de saymaz. "Bildirimler" sekmesindeki sessiz menüsü
     * yazar ([NotificationsScreen]).
     */
    val mutedNoticeKinds: Set<String> = emptySet(),

    /**
     * V5-2: "Son kullanılan modeller" — "sağlayıcı/model", en son seçim başta
     * (en fazla 5). [modelUsage] sayım, bu ise sıradır.
     */
    val recentModels: List<String> = emptyList(),

    /**
     * Son kullanılan prompt çipi (bot/profil ataması).
     *
     * Composer üstündeki yatay çiplerden seçilen profil. Yalnız YENİ
     * sohbetlerde `createSession(profile)` argümanı olur; mevcut oturumda
     * çipler salt-okunur, mevcut profil gösterilir.
     */
    val selectedProfile: String = "",
) {
    /** Röleye gidecek sistem yönergesi. */
    fun resolveInstruction(): String =
        customPersona.takeIf { it.isNotBlank() }
            ?: BUILTIN_PERSONAS.firstOrNull { it.id == personaId }?.instruction
            ?: BUILTIN_PERSONAS.first().instruction
}

/** Sesli mesaj tercihleri — uygulama ayarlarından çözülür (saf veri). */
data class VoicePrefs(
    /** "Otomatik gönder" — varsayılan KAPALI. */
    val autoSend: Boolean = false,
    val engine: VoiceSpeakLogic.Engine = VoiceSpeakLogic.Engine.DEFAULT,
    /** Elle verilen ses ucu adresi (boşsa adresler profilden türetilir). */
    val url: String = "",
    /** Son çalışan adres — ilk aday olur. */
    val lastOk: String = "",
    val emaMode: String = "server",
    val emaUrl: String = "",
    val emaToken: String = "",
    /** "ema" | "sistem" — ses kaynağı tercihi. */
    val emaPlayback: String = "ema",
    /**
     * Asistan akışında yanıt otomatik okunsun mu — varsayılan AÇIK, ama
     * yalnız asistan bağlamında etkili ([AssistantModeLogic.shouldAutoRead]).
     */
    val assistantAutoRead: Boolean = true,
)

/** Ayarlardan ses tercihlerini çözer; bilinmeyen motor adı varsayılana düşer. */
fun AppSettings.toVoicePrefs(): VoicePrefs = VoicePrefs(
    autoSend = voiceAutoSend,
    engine = VoiceSpeakLogic.Engine.fromId(voiceEngine),
    url = voiceUrl,
    lastOk = voiceLastOk,
    emaMode = emaMode,
    emaUrl = emaUrl,
    emaToken = emaToken,
    emaPlayback = emaPlayback,
    assistantAutoRead = assistantAutoRead,
)

private const val PREFS = "hermes_settings"
private const val KEY_SETTINGS = "settings"
private const val KEY_CUSTOM_THEMES = "custom_themes"

/** Missing version in an old saved document is legacy data, not the new-install default. */
fun decodeAppSettings(raw: String): AppSettings {
    val json = Json { ignoreUnknownKeys = true }
    val document = json.parseToJsonElement(raw).jsonObject
    val decoded = json.decodeFromJsonElement<AppSettings>(document)
    return decoded.copy(
        chatExperienceVersion = if ("chatExperienceVersion" in document) decoded.chatExperienceVersion else 0,
        compactChatVersion = if ("compactChatVersion" in document) decoded.compactChatVersion else 0,
    )
}

/** Upgrade the old default appearance once, preserving explicit/custom/server theme choices. */
fun migrateChatExperience(settings: AppSettings, customThemeIds: Set<String> = emptySet()): AppSettings {
    val appearance = if (settings.chatExperienceVersion >= 2) settings else {
        val theme = if (settings.themeId in setOf("chat", "hermes") && settings.themeId !in customThemeIds)
            MOBILE_BETA_THEME_ID else settings.themeId
        settings.copy(chatExperienceVersion = 2, themeId = theme)
    }
    return if (appearance.compactChatVersion >= 1) appearance
        else appearance.copy(compactChatVersion = 1, fullChatFlow = false)
}

/**
 * Ayar deposu.
 *
 * Şifreli saklanıyor çünkü kişilik metni ve gelecekte eklenecek anahtarlar
 * kişisel olabilir; ayrıca profil deposuyla aynı güvenlik seviyesinde kalması
 * tutarlı oluyor.
 */
class SettingsStore internal constructor(private val prefs: SharedPreferences) {

    constructor(context: Context) : this(encryptedPreferences(context.applicationContext))

    companion object {
        private val STORE_LOCK = Any()
        @Volatile private var sharedPreferences: SharedPreferences? = null

        // EncryptedSharedPreferences listeners are wrapper-local. Share this wrapper
        // across UI/service instances, while continuing to encrypt every saved value.
        private fun encryptedPreferences(context: Context): SharedPreferences =
            sharedPreferences ?: synchronized(STORE_LOCK) {
                sharedPreferences ?: run {
                    val key = MasterKey.Builder(context)
                        .setKeyScheme(MasterKey.KeyScheme.AES256_GCM).build()
                    EncryptedSharedPreferences.create(context, PREFS, key,
                        EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
                        EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM)
                }.also { sharedPreferences = it }
            }

        private fun listenerFor(owner: java.lang.ref.WeakReference<SettingsStore>) =
            object : SharedPreferences.OnSharedPreferenceChangeListener {
                override fun onSharedPreferenceChanged(preferences: SharedPreferences, key: String?) {
                    val store = owner.get() ?: run {
                        preferences.unregisterOnSharedPreferenceChangeListener(this)
                        return
                    }
                    synchronized(STORE_LOCK) {
                        if (key == KEY_SETTINGS || key == null) store._settings.value = store.load()
                        if (key == KEY_CUSTOM_THEMES || key == null) store._customThemes.value = store.loadThemes()
                    }
                }
            }
    }

    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }

    private val _settings = MutableStateFlow(synchronized(STORE_LOCK) { load() })
    val settings: StateFlow<AppSettings> = _settings.asStateFlow()

    private val _customThemes = MutableStateFlow(synchronized(STORE_LOCK) { loadThemes() })
    val customThemes: StateFlow<List<HermesPalette>> = _customThemes.asStateFlow()

    private val preferenceListener = listenerFor(java.lang.ref.WeakReference(this))

    init { prefs.registerOnSharedPreferenceChangeListener(preferenceListener) }

    /** Authorization reads the latest persisted value, even before UI callbacks run. */
    fun current(): AppSettings = synchronized(STORE_LOCK) {
        load().also { _settings.value = it }
    }

    private fun load(): AppSettings {
        val raw = prefs.getString(KEY_SETTINGS, null) ?: return AppSettings()
        val loaded = runCatching { decodeAppSettings(raw) }.getOrDefault(AppSettings())
        val migrated = migrateChatExperience(loaded, loadThemes().map { it.id }.toSet())
        if (migrated != loaded) prefs.edit().putString(KEY_SETTINGS, json.encodeToString(migrated)).apply()
        return migrated
    }

    private fun loadThemes(): List<HermesPalette> {
        val raw = prefs.getString(KEY_CUSTOM_THEMES, null) ?: return emptyList()
        return runCatching { json.decodeFromString<List<HermesPalette>>(raw) }
            .getOrDefault(emptyList())
    }

    fun update(transform: (AppSettings) -> AppSettings) = synchronized(STORE_LOCK) {
        val next = transform(load())
        prefs.edit().putString(KEY_SETTINGS, json.encodeToString(next)).apply()
        _settings.value = next
    }

    fun saveTheme(palette: HermesPalette) = synchronized(STORE_LOCK) {
        val list = loadThemes().filterNot { it.id == palette.id } + palette
        _customThemes.value = list
        prefs.edit().putString(KEY_CUSTOM_THEMES, json.encodeToString(list)).apply()
    }

    fun deleteTheme(id: String) = synchronized(STORE_LOCK) {
        val list = loadThemes().filterNot { it.id == id }
        _customThemes.value = list
        prefs.edit().putString(KEY_CUSTOM_THEMES, json.encodeToString(list)).apply()
        if (current().themeId == id) update { it.copy(themeId = MOBILE_BETA_THEME_ID) }
    }

    /** JSON metninden tema içe aktarır; geçersizse hata mesajı döner. */
    fun importTheme(text: String): String? = runCatching {
        val palette = json.decodeFromString<HermesPalette>(text)
        if (palette.id.isBlank()) return "Temada 'id' alanı yok"
        saveTheme(palette)
        null
    }.getOrElse { "Tema okunamadı: ${it.message}" }

    fun exportTheme(palette: HermesPalette): String = json.encodeToString(palette)
}

/**
 * "Tam kontrol" tek anahtar: açınca çalışması için gereken üç ayar birlikte
 * ayarlanır (ajan telefonu kullanabilsin + yalnız-okuma kapalı + tam kontrol).
 * Önceden üçü ayrı ayrıydı ve "Yalnız okuma" varsayılan AÇIK olduğu için
 * dokunma/yazma araçları sessizce reddediliyordu. Kapatınca yalnız tam
 * kontrol kapanır — diğer iki tercih kullanıcıda kalır.
 */
fun AppSettings.withFullControl(on: Boolean): AppSettings =
    if (on) copy(fullControl = true, agentMayUsePhone = true, agentReadOnly = false, agentAutoWrite = true)
    else copy(fullControl = false)

/**
 * Otomatik yazma anahtarı: açmak erişilebilirlik servisi bağlı değilse
 * reddedilir (servis yoksa dokunma zaten çalışmaz, anahtar yanıltmasın).
 * Açarken ajan kanalı ve yazma izni de birlikte açılır; ACİL DURDUR'a
 * dokunulmaz — kullanıcı onu ayrıca kaldırmalı.
 */
fun AppSettings.withAutoWrite(on: Boolean, accessibilityEnabled: Boolean): AppSettings = when {
    !on -> copy(agentAutoWrite = false)
    !accessibilityEnabled -> this
    else -> copy(agentAutoWrite = true, agentMayUsePhone = true, agentReadOnly = false)
}

val VoicePrefs.emaEnabled: Boolean get() = emaMode == "offline" || emaUrl.isNotBlank() || emaToken.isNotBlank()
val AppSettings.emaEnabled: Boolean get() = emaMode == "offline" || emaUrl.isNotBlank() || emaToken.isNotBlank()
