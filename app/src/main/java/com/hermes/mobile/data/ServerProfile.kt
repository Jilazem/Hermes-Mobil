package com.hermes.mobile.data

import android.content.Context
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.util.UUID

/**
 * Bir Hermes sunucusu. Token gizli veri olduğu için tüm liste
 * EncryptedSharedPreferences içinde saklanır — düz dosyaya asla yazılmaz.
 */
private fun String.toWs(): String = this
    .replaceFirst("https://", "wss://", ignoreCase = true)
    .replaceFirst("http://", "ws://", ignoreCase = true)

@Serializable
data class ServerProfile(
    val id: String = UUID.randomUUID().toString(),
    val name: String,
    /** Örn. "http://192.168.140.20:9150" — sondaki eğik çizgi olmadan. */
    val baseUrl: String,
    /** HERMES_DASHBOARD_SESSION_TOKEN (token modu). */
    val token: String,
    val note: String = "",
    /**
     * Ev ağı dışından erişim adresi (Tailscale, Cloudflare tüneli, DDNS…).
     *
     * `baseUrl` genelde özel ağ (LAN) adresi; mobil veriden
     * erişilemiyor ("failed to connect ... after 15000ms"). Bu alan doluysa
     * LAN'a ulaşılamadığında otomatik olarak buraya düşülür.
     */
    val remoteUrl: String = "",
    /**
     * Gemini Live rölesi. Boşsa Hermes adresinin host'u + 9170 varsayılır —
     * röle sunucuda Hermes'le aynı makinede koşuyor.
     */
    val relayUrl: String = "",
    /**
     * Telefon köprüsü (WS). Boşsa Hermes adresinin host'u + 9180 varsayılır.
     *
     * Neden gerekli: köprü portu sabit 9180'e gömülüydü, yani profildeki
     * adres portu yok sayılıyordu — 9280'deki bir sandbox köprüye (ya da
     * taşınmış gerçek porta) hiç ulaşılamıyor, sessizce canlı 9180'e
     * gidiliyordu. Açık verilen adres her şeyi ezer (relayUrl ile aynı kural).
     */
    val bridgeUrl: String = "",
    /**
     * Kullanıcının kendi Gemini anahtarı (isteğe bağlı). Boşsa röle sunucudaki
     * anahtarı kullanır; dolu olması anahtarın telefonda durması demektir.
     */
    val geminiApiKey: String = "",
    /**
     * Açık Dashboard URL yapılandırması (v7.8.1). Boşsa taban adresin host'u + 9120 kullanılır.
     * Şema (http/https) asla zorla düşürülmez.
     */
    val dashboardUrl: String = "",
    /**
     * Açık Webapp URL yapılandırması (v7.8.1). Boşsa taban adresin portu ya da 9150 kullanılır.
     */
    val webappUrlConfig: String = "",
) {
    val webDashboardUrl: String
        get() {
            val explicit = dashboardUrl.trim().trimEnd('/')
            if (explicit.isNotBlank()) {
                return if (explicit.endsWith("/#/")) explicit
                else if (explicit.endsWith("/#")) "$explicit/"
                else if (explicit.endsWith("/")) "$explicit#/"
                else "$explicit/#/"
            }
            val base = activeUrl ?: normalizedUrl
            val uri = runCatching { java.net.URI(base) }.getOrNull()
            val scheme = if (isHttps) "https" else (uri?.scheme?.takeIf { it.isNotBlank() } ?: "http")
            val host = uri?.host?.takeIf(String::isNotBlank) ?: "192.168.1.101"
            return "$scheme://$host:9120/#/"
        }

    val webappUrl: String
        get() {
            val explicit = webappUrlConfig.trim().trimEnd('/')
            if (explicit.isNotBlank()) {
                return if (explicit.endsWith("/#/")) explicit
                else if (explicit.endsWith("/#")) "$explicit/"
                else if (explicit.endsWith("/")) "$explicit#/"
                else "$explicit/#/"
            }
            val base = activeUrl ?: normalizedUrl
            val uri = runCatching { java.net.URI(base) }.getOrNull()
            val scheme = if (isHttps) "https" else (uri?.scheme?.takeIf { it.isNotBlank() } ?: "http")
            val host = uri?.host?.takeIf(String::isNotBlank) ?: "192.168.1.101"
            val port=if(isPrivateHost(host)) (uri?.port?.takeIf{it>0 && it!=9120} ?: 9150) else (uri?.port ?: -1)
            val path=uri?.path.orEmpty().trimEnd('/')
            return java.net.URI(scheme,null,host,port,path,null,null).toString().trimEnd('/')+"/#/"
        }

    val effectiveRelayUrl: String
        get() = relayUrl.trim().trimEnd('/').ifBlank {
            val base = activeUrl ?: normalizedUrl
            val uri = runCatching { java.net.URI(base) }.getOrNull()
            val host = uri?.host
            when {
                host.isNullOrBlank() -> ""
                // Ev ağında röleye doğrudan gidiyoruz — vekile gerek yok.
                isPrivateHost(host) -> "ws://$host:9170"
                // Dışarıdan yalnız 443 açık: 9170 yönlendirilmiş değil ve
                // yönlendirilemez de (alan adı yönlendiricinin bulut vekiline
                // çözülüyor, WAN'da ayrı port açılamıyor). Bunun yerine röle
                // Hermes'in kendi ters vekilinde bir yol olarak duruyor:
                // Caddy `:9150` bloğunda `handle_path /live-relay/*` →
                // `127.0.0.1:9170`. TLS'i bulut vekili sonlandırdığı için
                // şema `wss`; port yazmıyoruz, 443 zaten varsayılan.
                else -> {
                    val port = uri.port.takeIf { it > 0 }?.let { ":$it" }.orEmpty()
                    "wss://$host$port/live-relay"
                }
            }
        }

    /** RFC1918 + localhost + .local — "aynı ağdayım" denebilecek adresler. */
    private fun isPrivateHost(host: String): Boolean = com.hermes.mobile.data.isPrivateHost(host)

    /**
     * Sondaki eğik çizgileri temizlenmiş taban adres.
     *
     * Kullanıcı şemasız yazabilir ("10.0.2.2:9199") — dialog'ın önerisi de
     * "http://" ile başlıyor ama kullanıcı yazmayabiliyor. Semasız adres
     * OkHttp'de FATAL EXCEPTION üretiyor (GatewayWsClient.openSocket,
     * 260913 emülatör kanıtı); burada http:// ekleyerek çökme sınıfını
     * kapatıyoruz. https kullanıcısı şemayı zaten kendisi yazar.
     */
    val normalizedUrl: String
        get() = baseUrl.trim().let { raw ->
            var it = raw.trimEnd('/', ':')
            // Kirli sema temizliği (2026-09-14 emülatör kanıtı): alan
            // "http://" önyüklüydü ve kullanıcı adresi başına yazınca
            // "httphttp://host" oluşuyor; toWs() ortadaki 'http://'yi
            // eşleştirip 'httpws://' üretiyor ve okhttp FATAL çökertiyordu.
            // Son "://" esas alınır; temiz sema ('http', 'https' — büyük/küçük
            // harf korunur, downgrade YOK) aynen bırakılır.
            val idx = it.lastIndexOf("://")
            if (idx > 0) {
                val schemeRaw = it.substring(0, idx)
                val scheme = when {
                    schemeRaw.equals("https", ignoreCase = true) ||
                        schemeRaw.equals("http", ignoreCase = true) -> schemeRaw
                    schemeRaw.endsWith("https", ignoreCase = true) -> "https"
                    schemeRaw.endsWith("http", ignoreCase = true) -> "http"
                    else -> schemeRaw
                }
                it = scheme + "://" + it.substring(idx + 3)
            }
            if (it.isNotEmpty() && !it.contains("://")) it = "http://$it"
            forceTlsOutsideLan(stripQueryAndFragment(it))
        }

    val isHttps: Boolean get() = normalizedUrl.startsWith("https://", ignoreCase = true)

    /**
     * Köprü WebSocket adresi. Açık adres verilmişse o; yoksa etkin host +
     * [PHONE_BRIDGE_LAN_PORT]. Token burada eklenmez — çağıran kendi
     * kaçışlamasını yapar.
     */
    val effectiveBridgeUrl: String
        get() {
            val explicit = bridgeUrl.trim().trimEnd('/')
            if (explicit.isNotBlank()) return explicit
            val base = activeUrl ?: normalizedUrl
            val uri = runCatching { java.net.URI(base) }.getOrNull() ?: return ""
            val host = uri.host ?: return ""
            return base.trimEnd('/').toWs() + "/phone-bridge/phone"
        }

    /** Röle adresi — açık verilmemişse etkin host'tan türetilir. */

    /**
     * Dış adres — taban adresle AYNI temizlikten geçer. Önceden yalnız sondaki
     * "/" kırpılıyordu: web arayüzünden kopyalanan
     * "https://host/?profile=default" olduğu gibi kalıyor, istekler
     * "https://host/?profile=default/api/sessions" oluyordu → sunucu API
     * yerine web sayfasını döndürüyor, uygulama "sunucu hatası" veriyordu.
     */
    val normalizedRemote: String
        get() = remoteUrl.trim().takeIf { it.isNotEmpty() }
            ?.let { copy(baseUrl = it, remoteUrl = "").normalizedUrl }
            .orEmpty()

    /**
     * Denenecek adresler, sırayla. LAN önce çünkü hızlı ve tünel kotası yakmıyor.
     * Çalışan adres [activeUrl] ile hatırlanır.
     */
    val candidates: List<String>
        get() = listOfNotNull(
            normalizedUrl.takeIf { it.isNotBlank() },
            normalizedRemote.takeIf { it.isNotBlank() },
        )

    /** ws:// veya wss:// karşılığı. */
    val wsBase: String get() = (activeUrl ?: normalizedUrl).toWs()

    /**
     * B3 (v6.3): adresin tek saf normalizasyonu ([EndpointNormalizer]).
     * Şema yükseltmesi, port varsayılanı, sondaki "/" ve `/api/ws` tekrarı
     * burada karara bağlanır — soket ve ekran aynı sonucu okur.
     */
    val endpoint: Endpoint?
        get() = EndpointNormalizer.normalize(activeUrl ?: normalizedUrl)

    /** Soket adresi: `wss://host/api/ws` (yol zaten `/api/ws` ile bitiyorsa tekrar eklenmez). */
    val apiWsUrl: String
        get() = endpoint?.apiWsUrl ?: "$wsBase${EndpointNormalizer.API_WS_PATH}"

    /** Profil gerçekten örnek mi? "Örnek profil" uyarısı yalnız böyleyse gösterilir. */
    val isSample: Boolean get() = note.startsWith("Örnek profil")

    companion object {
        /**
         * Son başarılı adres — profil kimliğine göre.
         *
         * Kalıcı değil: ağ değişince (evden çıkınca) yeniden keşfedilmeli.
         * Süreç boyunca tutmak, her istekte LAN zaman aşımını beklememizi önlüyor.
         */
        private val working = mutableMapOf<String, String>()

        fun remember(profileId: String, url: String) { working[profileId] = url }
        fun forget(profileId: String) { working.remove(profileId) }
        fun recall(profileId: String): String? = working[profileId]
    }

    val activeUrl: String? get() = recall(id)?.takeIf { it in candidates }
}

private const val PREFS_FILE = "hermes_profiles"

/**
 * Tarayıcıdan kopyalanan adresteki sorgu (`?profile=default`) ve parça
 * (`#/chat`) kısmını atar; sondaki eğik çizgileri kırpar. API yolları bu
 * tabana eklendiği için sorgu kısmı kalırsa bütün istekler bozulur.
 */
internal fun stripQueryAndFragment(url: String): String {
    val cut = url.indexOfAny(charArrayOf('?', '#'))
    return (if (cut >= 0) url.substring(0, cut) else url).trimEnd('/')
}

/**
 * RFC1918 + localhost + .local — "aynı ağdayım" denebilecek adresler.
 *
 * Tek kaynak: [ServerProfile] ve [SparkEndpoints] aynı kuralı kullanmalı,
 * yoksa biri "LAN" derken diğeri "dış" der ve Spark yanlış porta gider.
 */
/**
 * M1c: özel ağ DIŞINDA cleartext yasak.
 *
 * Android ağ güvenliği yapılandırması CIDR ifade edemez (`<domain>` yalnız tam
 * host eşler, `192.168.0.0/16` yazılamaz). Bu yüzden cleartext izni
 * yapılandırmada genel açılır ve gerçek kapı BURASI olur: RFC1918 / localhost /
 * .local dışındaki bir host'a `http://` verilirse `https://`'e yükseltilir.
 * Sonuç: ev sunucusu düz HTTP ile çalışırken dış adres asla düz metin gitmez.
 * `ws://` de aynı kurala tabidir (`toWs()` bu adresten türetilir).
 */
internal fun forceTlsOutsideLan(url: String): String {
    if (!url.startsWith("http://", ignoreCase = true)) return url
    val rest = url.substring("http://".length)
    val authority = rest.substringBefore('/').substringBefore('?').substringBefore('#')
    val host = authority.substringAfter('@').substringBefore(':')
    if (host.isBlank() || isPrivateHost(host)) return url
    return "https://" + rest
}

internal fun isPrivateHost(host: String): Boolean {
    if (host.equals("localhost", true) || host.endsWith(".local", true)) return true
    val o = host.split(".").mapNotNull { it.toIntOrNull() }
    if (o.size != 4) return false
    return o[0] == 10 || o[0] == 127 ||
        (o[0] == 192 && o[1] == 168) ||
        (o[0] == 172 && o[1] in 16..31)
}

private const val KEY_PROFILES = "profiles"
private const val KEY_ACTIVE = "active_id"

/**
 * Köprünün ev ağındaki varsayılan WS portu (`phone_bridge.py` →
 * `PHONE_BRIDGE_PORT`, HTTP ucu port+1). Sunucuda başka bir porta alınırsa
 * profildeki `bridgeUrl` ile ezilir.
 */
const val PHONE_BRIDGE_LAN_PORT = 9180

class ServerProfileStore(
    private val secrets: SecretStore,
) {
    constructor(context: Context) : this(
        secrets = SecretStore.shared(context).also { store ->
            // Yükseltmede mevcut telefon profili ve token'ı kayıpsız olarak Tink+DataStore'a taşınır.
            store.migrateLegacyEncryptedPrefs(
                context = context,
                legacyPrefsName = PREFS_FILE,
                namespace = SECRET_NAMESPACE,
                keys = listOf(KEY_PROFILES, KEY_ACTIVE),
            )
        },
    )

    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }

    fun list(): List<ServerProfile> {
        val raw = secrets.getString(SECRET_NAMESPACE, KEY_PROFILES) ?: return emptyList()
        return runCatching { json.decodeFromString<List<ServerProfile>>(raw) }.getOrDefault(emptyList())
    }

    fun save(profiles: List<ServerProfile>) {
        secrets.putString(SECRET_NAMESPACE, KEY_PROFILES, json.encodeToString(profiles))
    }

    fun upsert(profile: ServerProfile) {
        val current = list().toMutableList()
        val idx = current.indexOfFirst { it.id == profile.id }
        if (idx >= 0 && serverConnectionChanged(current[idx], profile)) {
            ServerProfile.forget(profile.id)
            AddressHealth.reset(profile.id)
        }
        if (idx >= 0) current[idx] = profile else current.add(profile)
        save(current)
    }

    fun delete(id: String) {
        save(list().filterNot { it.id == id })
        if (activeId() == id) setActiveId(list().firstOrNull()?.id)
    }

    fun activeId(): String? = secrets.getString(SECRET_NAMESPACE, KEY_ACTIVE)

    fun setActiveId(id: String?) {
        if (id == null) secrets.remove(SECRET_NAMESPACE, KEY_ACTIVE)
        else secrets.putString(SECRET_NAMESPACE, KEY_ACTIVE, id)
    }

    fun active(): ServerProfile? {
        val profiles = list()
        return profiles.firstOrNull { it.id == activeId() } ?: profiles.firstOrNull()
    }

    companion object {
        private const val SECRET_NAMESPACE = "server_profiles"
    }
}

/** A corrected address must not keep selecting the old healthy fallback. Name edits do not reconnect. */
internal fun serverConnectionChanged(before: ServerProfile, after: ServerProfile): Boolean =
    before.candidates != after.candidates || before.token != after.token ||
        before.dashboardUrl != after.dashboardUrl || before.webappUrlConfig != after.webappUrlConfig ||
        before.bridgeUrl != after.bridgeUrl || before.relayUrl != after.relayUrl
