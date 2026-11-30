package com.hermes.mobile

import com.hermes.mobile.data.*
import org.junit.Assert.*
import org.junit.Test

class HermesWebPolicyTest {
    @Test fun localDashboardMapsToWebappAndPublicTlsOriginIsPreserved(){
        val local=ServerProfile(name="test",baseUrl="http://192.168.1.101:9120",token="unit")
        assertEquals("http://192.168.1.101:9150/#/",local.webappUrl)
        assertEquals("https://example.org/#/",local.copy(baseUrl="https://example.org").webappUrl)
        assertEquals("https://example.org:8443/#/",local.copy(baseUrl="https://example.org:8443").webappUrl)
    }
    @Test fun sameOriginNavigationKeepsLoginAndConversationsInside(){
        val entries=listOf("https://example.org/#/")
        assertTrue(webAllows("https://example.org/login?next=%2F",entries))
        assertTrue(webAllows("https://example.org/#/sessions/one",entries))
        assertFalse(webAllows("https://example.org.evil.test",entries))
        assertFalse(webAllows("https://example.org:8443/",entries))
        assertFalse(webAllows("https://user:password@example.org/",entries))
    }
    @Test fun nousSignInPageIsNavigableButNotTrustedAsWorkspace(){
        val entries=listOf("http://192.168.1.101:9150/#/","https://example.org/#/")
        val portal="https://portal.nousresearch.com/oauth/authorize?response_type=code&state=x"
        assertTrue(webAllowsNavigation(portal,entries))
        assertTrue(webAllowsNavigation("https://portal.nousresearch.com/login",entries))
        // Giriş sayfası çalışma alanı sayılmaz: dosya, medya izni, indirme ve betik yok.
        assertFalse(webAllows(portal,entries))
        // Yalnız tam origin: alt alan, benzer ad, düz HTTP, başka port, userinfo reddedilir.
        for(url in listOf(
            "https://evil.portal.nousresearch.com/",
            "https://portal.nousresearch.com.evil.test/",
            "http://portal.nousresearch.com/",
            "https://portal.nousresearch.com:8443/",
            "https://user:pw@portal.nousresearch.com/",
            "https://accounts.google.com/o/oauth2/auth",
        ))assertFalse(url,webAllowsNavigation(url,entries))
        // Sunucu adresleri gezinmede de izinli kalır.
        assertTrue(webAllowsNavigation("https://example.org/auth/callback?code=c",entries))
    }
    @Test fun unsafeSchemesAndPublicCleartextAreRejected(){
        for(url in listOf("javascript:alert(1)","file:///sdcard/file","content://private/item","http://example.org/"))assertNull(webOrigin(url))
        assertNotNull(webOrigin("http://192.168.1.101:9150/"))
    }
    @Test fun protocolFallbackDoesNotHideOtherErrors(){
        assertTrue(unsupportedConversationProtocol("unknown method: session.activate — not available"))
        assertFalse(unsupportedConversationProtocol("HTTP 403"))
        assertFalse(unsupportedConversationProtocol("unknown method: unrelated.plugin"))
    }
}
