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
