package com.hermes.mobile

import com.hermes.mobile.data.*
import com.hermes.mobile.ui.*
import kotlinx.serialization.json.Json
import org.junit.Assert.*
import org.junit.Test

class EveningSessionRegressionTest {
    @Test fun confirmedEmptyRowsAreHiddenWithoutDeletingOrGuessingMissingCounts() {
        val empty=Json.decodeFromString<HermesSession>("""{"id":"empty","source":"cli","message_count":0,"started_at":100}""")
        val original=listOf(empty)
        val list=rows(original)
        assertTrue(homeFeed(list,HomeFilter.Terminal,"",{"cli"}).isEmpty())
        assertEquals(1,original.size)
        assertFalse(isEmptyConversationRow(list.single().copy(messageCount=null)))
        assertFalse(isEmptyConversationRow(list.single().copy(messageCount=1)))
        assertFalse(isEmptyConversationRow(list.single().copy(working=true)))
        assertFalse(isEmptyConversationRow(list.single().copy(preview="An actual message")))
    }
    private fun rows(sessions:List<HermesSession>,flags:SessionFlags=SessionFlags()) =
        drawerRows(sessions,emptyList(),emptyMap(),flags,emptyMap())

    @Test fun lastMessageTimeWinsOverCreationPinsAndWorkingStatus() {
        val old=Json.decodeFromString<HermesSession>("""{"id":"old","source":"desktop","started_at":100,"last_activity_at":900}""")
        val recent=HermesSession(id="new",source="local",startedAt=500.0,lastActivityAt=600.0)
        val list=rows(listOf(recent,old),SessionFlags(pinned=setOf("new")))
        assertEquals(listOf("old","new"),list.map{it.dbId})
        // v8.0.0 (telefon sürümü): ana akış sabitlenmişi üste alır; çekmece ve oturum listesi son etkinliğe göre kalır.
        assertEquals(listOf("new","old"),homeFeed(list,HomeFilter.All,"",{"desktop"}).map{it.dbId})
        assertEquals(listOf("old","new"),homeFeed(rows(listOf(recent,old)),HomeFilter.All,"",{"desktop"}).map{it.dbId})
        assertEquals(listOf("old","new"),visibleSessions(listOf(recent,old),SessionFlags(pinned=setOf("new")),false).map{it.id})
    }

    @Test fun desktopAndLocalChatsAreVisibleWithoutPinning() {
        for(source in listOf("desktop","local","webapp")) {
            val list=rows(listOf(HermesSession(id=source,source=source,startedAt=10.0)))
            assertEquals(1,homeFeed(list,HomeFilter.All,"",{source}).size)
        }
    }

    @Test fun terminalHistoriesHaveTheirOwnFilterEvenWhenPinnedOrWorking() {
        val list=rows(listOf(HermesSession(id="term",source="cli",startedAt=100.0)),SessionFlags(pinned=setOf("term")))
        val busy=list.map{it.copy(working=true)}
        assertTrue(homeFeed(busy,HomeFilter.All,"",{"cli"},true).isEmpty())
        assertEquals(1,homeFeed(busy,HomeFilter.Terminal,"",{"cli"}).size)
        assertTrue(visibleDrawerRows(busy,0,{"cli"}).isEmpty())
        assertEquals(1,visibleDrawerRows(busy,4,{"cli"}).size)
        assertEquals(1,visibleDrawerRows(busy,2,{"cli"}).size)
        assertFalse(isTerminalSource("desktop"))
    }

    @Test fun oldFullFlowPreferenceUpgradesOnceAndCanBeReenabled() {
        val old=decodeAppSettings("""{"chatExperienceVersion":2,"fullChatFlow":true,"themeId":"midnight"}""")
        val compact=migrateChatExperience(old)
        assertFalse(compact.fullChatFlow)
        assertEquals("midnight",compact.themeId)
        assertEquals(1,compact.compactChatVersion)
        val explicit=compact.copy(fullChatFlow=true)
        assertTrue(migrateChatExperience(explicit).fullChatFlow)
    }

    @Test fun customHttpsEntryKeepsConfiguredLanRecoveryAvailable() {
        val profile=ServerProfile(name="Test",baseUrl="http://192.168.1.101:9120",token="",webappUrlConfig="https://example.com")
        assertTrue(webCandidates(profile).any{webOrigin(it)=="https://example.com:443"})
        assertTrue(webCandidates(profile).any{webOrigin(it)=="http://192.168.1.101:9150"})
    }

    @Test fun backCannotReturnToAFailedConnectionOrAuthenticationHistory() {
        val entries=listOf("http://192.168.1.101:9150/#/","https://example.com/#/")
        assertFalse(webCanReturnTo("https://example.com/#/","http://192.168.1.101:9150/#/",entries))
        assertFalse(webCanReturnTo("https://example.com/login","https://example.com/#/",entries))
        assertFalse(webCanReturnTo(null,"https://example.com/#/",entries))
        assertTrue(webCanReturnTo("https://example.com/#/","https://example.com/#/local-0123456789abcdef",entries))
    }

    @Test fun protocolFramesAreRecognizedWithoutFoldingOrdinaryConversation() {
        assertEquals(ConversationNoteKind.Context,conversationNoteKind("[PRIOR CONTEXT — for reference only; not a new message]\nsummary"))
        assertEquals(ConversationNoteKind.Context,conversationNoteKind("[CONTEXT COMPACTION — REFERENCE ONLY]\nsummary"))
        assertEquals(ConversationNoteKind.BackgroundTask,conversationNoteKind("[ASYNC DELEGATION COMPLETE — task]\nresult"))
        assertNull(conversationNoteKind("Bu belgede [PRIOR CONTEXT] ifadesi ne demek?"))
        assertNull(conversationNoteKind("```\n[CONTEXT COMPACTION]\n```"))
        assertNull(conversationNoteKind("https://example.com/video.mp4"))
    }
}
