package com.hermes.mobile

import com.hermes.mobile.data.*
import org.junit.Assert.*
import org.junit.Test

class HermesWebConnectionTest {
    private val remote="https://example.com/#/"
    @Test fun switchingOriginPreservesTheObservedSessionRoute(){
        val route="/local-0123456789abcdef0123456789abcdef"
        assertEquals("https://example.com/#$route",webConnectionTarget("http://192.168.1.2:9150/#$route",remote))
    }
    @Test fun loginQueryAndOAuthFragmentsNeverCrossOrigins(){
        assertEquals(remote,webConnectionTarget("http://192.168.1.2:9150/login?code=private#/local-0123456789abcdef",remote))
        assertEquals(remote,webConnectionTarget("http://192.168.1.2:9150/#/callback?token=private",remote))
    }
    @Test fun mountedWebAppsAndInvalidCredentialUrlsKeepTheirExplicitEntry(){
        val source="http://192.168.1.2:9150/#/local-0123456789abcdef"
        assertEquals("https://example.com/app/#/",webConnectionTarget(source,"https://example.com/app/#/"))
        assertEquals(remote,webConnectionTarget("http://user:password@192.168.1.2:9150/#/local-0123456789abcdef",remote))
    }
    @Test fun emptyDraftRouteIsPreservedWithoutCarryingArbitraryPageRoutes(){
        assertEquals(remote,webConnectionTarget("http://192.168.1.2:9150/#/",remote))
        assertNull(webSessionFragment("http://192.168.1.2:9150/#/settings"))
    }
}
