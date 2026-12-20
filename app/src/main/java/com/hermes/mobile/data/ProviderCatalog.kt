package com.hermes.mobile.data

import java.util.Locale

/** Sağlayıcı hesabının nasıl bağlandığını gösteren rozet türü. */
enum class ProviderAuth(val labelTr: String, val labelEn: String) {
    ACCOUNT("Hesap", "Account"),
    API_KEY("API anahtarı", "API key"),
    SERVER("Sunucu", "Server"),
}

/** Sunucuda henüz bağlı olmayan sağlayıcı için yönlendirme satırı. */
data class ProviderGuide(
    val id: String,
    val name: String,
    val auth: ProviderAuth,
    val hintTr: String,
    val hintEn: String,
    val matchSlugs: List<String>,
)

/** Bağlı sağlayıcının ekranda gösterilen özeti. */
data class ConnectedProvider(
    val slug: String,
    val name: String,
    val auth: ProviderAuth,
    val modelCount: Int,
    val unavailableCount: Int,
    val isCurrent: Boolean,
)

/** Sağlayıcı merkezinin hesaplanmış görünümü — UI yalnız bunu çizer. */
data class ProviderHub(
    val connected: List<ConnectedProvider>,
    val other: List<ProviderGuide>,
    val query: String,
)

/**
 * Resmî Hermes mobil uygulamasındaki Sağlayıcılar ekranının karşılığı.
 *
 * Sunucu hangi sağlayıcıları kullanabildiğini `/api/model/options` ile
 * bildirir; bu katalog yalnız "bağlı olmayan" sağlayıcılar için hesap/API
 * anahtarı bilgisini ve kısa yönlendirmeyi taşır. Bağlı sağlayıcının adı ve
 * model sayısı daima sunucudan gelir, katalogdan değil.
 */
object ProviderCatalog {
    val guides: List<ProviderGuide> = listOf(
        ProviderGuide(
            id = "nous",
            name = "Nous Portal",
            auth = ProviderAuth.ACCOUNT,
            hintTr = "Portal hesabıyla bağlanır; hesap bilgisi sunucu yapılandırmasında tutulur.",
            hintEn = "Connects with a portal account; account details live in the server configuration.",
            matchSlugs = listOf("nous", "nous-portal", "nous_portal"),
        ),
        ProviderGuide(
            id = "openai-codex",
            name = "OpenAI Codex",
            auth = ProviderAuth.ACCOUNT,
            hintTr = "ChatGPT hesabıyla bağlanır; oturum sunucu tarafında açılır.",
            hintEn = "Connects with a ChatGPT account; the session is opened on the server.",
            matchSlugs = listOf("openai-codex", "openai_codex", "codex"),
        ),
        ProviderGuide(
            id = "anthropic",
            name = "Anthropic",
            auth = ProviderAuth.API_KEY,
            hintTr = "API anahtarı sunucu yapılandırmasına eklenir.",
            hintEn = "Add the API key to the server configuration.",
            matchSlugs = listOf("anthropic", "claude"),
        ),
        ProviderGuide(
            id = "deepseek",
            name = "DeepSeek",
            auth = ProviderAuth.API_KEY,
            hintTr = "API anahtarı sunucu yapılandırmasına eklenir.",
            hintEn = "Add the API key to the server configuration.",
            matchSlugs = listOf("deepseek"),
        ),
        ProviderGuide(
            id = "google-ai-studio",
            name = "Google AI Studio",
            auth = ProviderAuth.API_KEY,
            hintTr = "API anahtarı sunucu yapılandırmasına eklenir.",
            hintEn = "Add the API key to the server configuration.",
            matchSlugs = listOf("google", "gemini", "google-ai-studio", "google_ai_studio", "ai-studio"),
        ),
        ProviderGuide(
            id = "ollama-cloud",
            name = "Ollama Cloud",
            auth = ProviderAuth.API_KEY,
            hintTr = "Ollama Cloud API anahtarı sunucu yapılandırmasına eklenir.",
            hintEn = "Add the Ollama Cloud API key to the server configuration.",
            matchSlugs = listOf("ollama-cloud", "ollama_cloud"),
        ),
        ProviderGuide(
            id = "minimax",
            name = "MiniMax",
            auth = ProviderAuth.API_KEY,
            hintTr = "API anahtarı sunucu yapılandırmasına eklenir.",
            hintEn = "Add the API key to the server configuration.",
            matchSlugs = listOf("minimax", "mini-max", "mini_max"),
        ),
        ProviderGuide(
            id = "zai",
            name = "Z.AI",
            auth = ProviderAuth.API_KEY,
            hintTr = "API anahtarı sunucu yapılandırmasına eklenir.",
            hintEn = "Add the API key to the server configuration.",
            matchSlugs = listOf("zai", "z-ai", "z_ai", "glm"),
        ),
        ProviderGuide(
            id = "openai",
            name = "OpenAI",
            auth = ProviderAuth.API_KEY,
            hintTr = "API anahtarı sunucu yapılandırmasına eklenir.",
            hintEn = "Add the API key to the server configuration.",
            matchSlugs = listOf("openai", "open-ai", "open_ai"),
        ),
    )

    private fun normalize(slug: String): String =
        slug.trim().lowercase(Locale.ROOT).replace('_', '-').replace(' ', '-')

    /** Bağlı sağlayıcı slug'ına katalog eşleşmesi; yoksa null. */
    fun guideFor(slug: String): ProviderGuide? {
        val key = normalize(slug)
        if (key.isEmpty()) return null
        return guides.firstOrNull { guide ->
            guide.matchSlugs.any { normalize(it) == key }
        }
    }
}

/** Sağlayıcı listesini bağlı / diğer olarak ayırır ve arama süzgecini uygular. */
object ProviderHubLogic {

    private fun fold(text: String): String =
        text.trim()
            .replace('İ', 'i').replace('I', 'ı').replace('ı', 'i')
            .replace('Ş', 'ş').replace('Ğ', 'ğ').replace('Ü', 'ü')
            .replace('Ö', 'ö').replace('Ç', 'ç')
            .lowercase(Locale.forLanguageTag("tr"))

    private fun matches(query: String, vararg fields: String): Boolean {
        val q = fold(query)
        if (q.isEmpty()) return true
        return fields.any { fold(it).contains(q) }
    }

    fun build(providers: List<ModelProvider>, query: String = ""): ProviderHub {
        val cleanQuery = query.trim()
        val connected = providers
            .filter { it.slug.isNotBlank() || it.name.isNotBlank() }
            .map { provider ->
                val guide = ProviderCatalog.guideFor(provider.slug)
                ConnectedProvider(
                    slug = provider.slug,
                    name = provider.name.ifBlank { guide?.name ?: provider.slug },
                    auth = guide?.auth ?: ProviderAuth.SERVER,
                    modelCount = provider.models.size,
                    unavailableCount = provider.unavailableModels.size,
                    isCurrent = provider.isCurrent,
                )
            }
            .filter { item ->
                matches(cleanQuery, item.name, item.slug, item.auth.labelTr, item.auth.labelEn)
            }
            .sortedWith(compareByDescending<ConnectedProvider> { it.isCurrent }.thenBy { fold(it.name) })

        val connectedSlugs = providers.map { ProviderCatalog.normalizeSlug(it.slug) }.toSet()
        val other = ProviderCatalog.guides
            .filter { guide -> guide.matchSlugs.none { ProviderCatalog.normalizeSlug(it) in connectedSlugs } }
            .filter { guide -> matches(cleanQuery, guide.name, guide.id, guide.auth.labelTr, guide.auth.labelEn) }

        return ProviderHub(connected = connected, other = other, query = cleanQuery)
    }
}

/** Katalog eşleştirmesinde kullanılan normalize yardımcı (testler ve UI için tek kaynak). */
internal fun ProviderCatalog.normalizeSlug(slug: String): String =
    slug.trim().lowercase(Locale.ROOT).replace('_', '-').replace(' ', '-')
