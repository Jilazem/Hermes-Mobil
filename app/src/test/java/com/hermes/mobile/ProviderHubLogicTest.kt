package com.hermes.mobile

import com.hermes.mobile.data.ModelProvider
import com.hermes.mobile.data.ProviderAuth
import com.hermes.mobile.data.ProviderHubLogic
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ProviderHubLogicTest {

    private fun provider(
        slug: String,
        name: String,
        models: List<String> = emptyList(),
        unavailable: List<String> = emptyList(),
        current: Boolean = false,
    ) = ModelProvider(
        slug = slug,
        name = name,
        isCurrent = current,
        models = models,
        unavailableModels = unavailable,
    )

    @Test
    fun connectedProviderUsesCatalogAuthAndServerName() {
        val hub = ProviderHubLogic.build(
            listOf(
                provider("nous", "Nous Portal", models = listOf("m1", "m2"), current = true),
                provider("openai-codex", "Codex Hesabım", models = listOf("gpt-5"), unavailable = listOf("gpt-x")),
            )
        )
        assertEquals(2, hub.connected.size)
        val nous = hub.connected.first { it.slug == "nous" }
        assertEquals(ProviderAuth.ACCOUNT, nous.auth)
        assertEquals(2, nous.modelCount)
        assertTrue(nous.isCurrent)
        val codex = hub.connected.first { it.slug == "openai-codex" }
        assertEquals(ProviderAuth.ACCOUNT, codex.auth)
        assertEquals(1, codex.unavailableCount)
        assertEquals("Codex Hesabım", codex.name)
    }

    @Test
    fun unknownConnectedSlugFallsBackToServerAuth() {
        val hub = ProviderHubLogic.build(listOf(provider("custom-gateway", "", models = listOf("m"))))
        val item = hub.connected.single()
        assertEquals(ProviderAuth.SERVER, item.auth)
        assertEquals("custom-gateway", item.name)
    }

    @Test
    fun connectedSlugsAreRemovedFromOtherList() {
        val hub = ProviderHubLogic.build(
            listOf(
                provider("anthropic", "Anthropic", models = listOf("claude")),
                provider("openai", "OpenAI", models = listOf("gpt")),
            )
        )
        val otherIds = hub.other.map { it.id }
        assertTrue("anthropic" !in otherIds)
        assertTrue("openai" !in otherIds)
        assertTrue("nous" in otherIds)
        assertEquals(ProviderHubLogic.build(emptyList()).other.size - 2, hub.other.size)
    }

    @Test
    fun searchMatchesTurkishFoldedNameAndAuth() {
        val hub = ProviderHubLogic.build(emptyList(), query = "hesap")
        assertTrue(hub.connected.isEmpty())
        assertTrue(hub.other.any { it.id == "nous" })
        assertTrue(hub.other.any { it.id == "openai-codex" })
        assertTrue(hub.other.none { it.id == "deepseek" })
    }

    @Test
    fun searchMatchesSlugAndAccentlessTurkish() {
        val providers = listOf(
            provider("google-ai-studio", "Google AI Studio", models = listOf("gemini")),
            provider("deepseek", "DeepSeek", models = listOf("v4")),
        )
        assertEquals(1, ProviderHubLogic.build(providers, "google").connected.size)
        assertEquals(1, ProviderHubLogic.build(providers, "DEEPSEEK").connected.size)
        assertTrue(ProviderHubLogic.build(providers, "zzz").connected.isEmpty())
    }

    @Test
    fun catalogLookupIsExactAndCaseInsensitive() {
        val codex = com.hermes.mobile.data.ProviderCatalog.guides.first { it.id == "openai-codex" }
        assertFalse(codex.matchSlugs.contains("openai"))
        assertEquals("openai-codex", com.hermes.mobile.data.ProviderCatalog.guideFor("OpenAI_Codex")?.id)
        assertEquals("openai", com.hermes.mobile.data.ProviderCatalog.guideFor("openai")?.id)
        assertNull(com.hermes.mobile.data.ProviderCatalog.guideFor("bilinmeyen"))
    }

    @Test
    fun currentProviderSortsFirst() {
        val hub = ProviderHubLogic.build(
            listOf(
                provider("anthropic", "Anthropic", current = false),
                provider("deepseek", "DeepSeek", current = true),
            )
        )
        assertEquals("deepseek", hub.connected.first().slug)
    }
}
