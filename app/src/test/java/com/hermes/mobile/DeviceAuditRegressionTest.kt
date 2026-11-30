package com.hermes.mobile

import com.hermes.mobile.data.*
import com.hermes.mobile.ui.*
import org.junit.Assert.*
import org.junit.Test

class DeviceAuditRegressionTest {
    private fun row(dot:String,working:Boolean=false,live:LiveSession?=null)=DrawerRow(
        key="one",liveId="live",dbId="db",title="Topic",preview="",epochSeconds=0.0,dot=dot,working=working,pinned=false,archived=false,current=false,liveSession=live)
    @Test fun idleAndFailedOpenConversationsDoNotInflateLiveCount(){
        assertFalse(isLiveRow(row("green",live=LiveSession(status="idle"))))
        assertFalse(isLiveRow(row("red")))
        assertFalse(isLiveRow(row("green")))
        assertTrue(isLiveRow(row("green",working=true)))
        assertTrue(isLiveRow(row("yellow",live=LiveSession(status="waiting"))))
    }
    @Test fun workingFilterIgnoresDecorativeStatusDots(){
        val rows=listOf(row("green"),row("red").copy(key="failed",dbId="failed"),row("green",true).copy(key="busy",dbId="busy"))
        assertEquals(listOf("busy"),homeFeed(rows,HomeFilter.Working,"",{"user"}).map{it.key})
    }
    private val origins=listOf("https://example.com/#/","http://192.168.1.2:9150/#/")
    @Test fun forbiddenWorkspaceBootstrapHasActionableError(){
        val message=webHttpFailure(403,"https://example.com/api/webapp/socket-ticket",false,origins)
        assertNotNull(message);assertTrue(message!!.contains("403"));assertTrue(message.contains("bağlantı"))
    }
    @Test fun assetAndPasswordFormFailuresDoNotHijackWorkspace(){
        assertNull(webHttpFailure(403,"https://example.com/image.png",false,origins))
        assertNull(webHttpFailure(401,"https://example.com/auth/password-login",false,origins))
        assertNull(webHttpFailure(403,"https://other.example/api/webapp/socket-ticket",true,origins))
        assertNull(webHttpFailure(200,"https://example.com/api/webapp/socket-ticket",false,origins))
    }
    @Test fun webHandoffTargetsTheSelectedConversationOnly(){
        val id="local-0123456789abcdef0123456789abcdef"
        assertEquals("https://example.com/#/$id",webSessionTarget("https://example.com/#/",id))
        assertNull(webSessionTarget("https://example.com/#/","settings?token=private"))
        assertNull(webSessionTarget("https://example.com/app/#/",id))
    }
    @Test fun webAddressSettingRejectsCredentialsAndPublicCleartext(){
        assertTrue(webEntrySettingIsValid(""));assertTrue(webEntrySettingIsValid("https://example.com/#/"))
        assertTrue(webEntrySettingIsValid("http://192.168.1.2:9150/"))
        assertFalse(webEntrySettingIsValid("https://user:secret@example.com/"))
        assertFalse(webEntrySettingIsValid("https://example.com/?token=private"))
        assertFalse(webEntrySettingIsValid("http://example.com/"))
    }
}
