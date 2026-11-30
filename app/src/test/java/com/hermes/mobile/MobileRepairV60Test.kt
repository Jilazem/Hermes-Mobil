package com.hermes.mobile

import com.hermes.mobile.data.*
import kotlinx.coroutines.*
import kotlinx.serialization.json.*
import okhttp3.*
import okio.ByteString
import org.junit.Assert.*
import org.junit.Test

class MobileRepairV60Test {
    private class Socket(val req:Request,val reply:(String)->Unit):WebSocket {
        val frames=mutableListOf<String>()
        override fun request()=req
        override fun queueSize()=0L
        override fun send(text:String):Boolean{frames.add(text);reply(text);return true}
        override fun send(bytes:ByteString)=true
        override fun close(code:Int,reason:String?)=true
        override fun cancel()=Unit
    }
    @Test fun canonicalActivateResumesDurableSessionThenSubmitsOnlyOnce()=runBlocking {
        val owner=CoroutineScope(SupervisorJob()+Dispatchers.Unconfined)
        lateinit var socket:Socket;lateinit var listener:WebSocketListener
        val client=GatewayWsClient(ServerProfile(name="fixture",baseUrl="http://127.0.0.1:9",token="test"),scopeOverride=owner,
            webSocketFactory={req,l->listener=l;Socket(req){frame->
                val j=Json.parseToJsonElement(frame).jsonObject
                val result=when(j["method"]!!.jsonPrimitive.content){
                    "session.activate"->"\"error\":{\"code\":-32601,\"message\":\"unknown method: session.activate — not available on this Hermes backend\"}"
                    "session.resume"->"\"result\":{\"session_id\":\"runtime-new\",\"stored_session_id\":\"stored-original\"}"
                    else->"\"result\":{\"status\":\"queued\"}"
                }
                listener.onMessage(socket,"{\"jsonrpc\":\"2.0\",\"id\":${j["id"]},$result}")
            }.also{socket=it}})
        try {
            client.connect();listener.onOpen(socket,Response.Builder().request(socket.req).protocol(Protocol.HTTP_1_1).code(101).message("Open").build())
            val sid=client.activateSession("stored-original")
            assertEquals("runtime-new",sid);assertEquals("stored-original",client.storedSessionId(sid))
            client.submitPrompt(sid,"fixture")
            val calls=socket.frames.map{Json.parseToJsonElement(it).jsonObject["method"]!!.jsonPrimitive.content}
            assertEquals(listOf("session.activate","session.resume","prompt.submit"),calls)
            val sent=Json.parseToJsonElement(socket.frames.last()).jsonObject["params"]!!.jsonObject
            assertTrue(sent["submission_id"]!!.jsonPrimitive.content.isNotBlank())
        }finally{client.close();owner.cancel()}
    }
    @Test fun relativeAuthenticatedMediaDoesNotDoubleEncodeApiPath() {
        val profile=ServerProfile(name="fixture",baseUrl="http://127.0.0.1:9150",token="test")
        val media=serverMediaUrl("/api/media?path=%2Ftmp%2Fhello.png",profile)!!
        assertTrue(media.contains("/api/files/download?path=%2Ftmp%2Fhello.png"))
        assertFalse(media.contains("%2Fapi%2F"))
        assertNotNull(serverMediaUrl("/api/files/download?path=%2Ftmp%2Freport.pdf",profile))
        assertNull(serverMediaUrl("https://example.org/api/files/download?path=x.pdf",profile))
    }
    @Test fun contextIsExplicitBoundedAndExcludesToolAndSystemData() {
        val result=companionContext(listOf(SessionMessage("system","secret system"),SessionMessage("tool","private tool"),SessionMessage("user","chosen text")))
        assertTrue(result.contains("chosen text"));assertFalse(result.contains("secret"));assertFalse(result.contains("private"))
        assertTrue(companionContext((0..99).map{SessionMessage("user","x".repeat(6000))}).length<=16000)
        assertEquals("video/mp4",ServerFileDownload.mimeFor("test.mp4"))
        assertEquals("audio/mpeg",ServerFileDownload.mimeFor("test.mp3"))
    }
    @Test fun completeOnlyReplyAndTruncatedStreamShowFullTextOnce() {
        val user=ChatItem.User("u","hello")
        val first=settleAssistantText(listOf(user),null,"final","a").first
        assertEquals("final",(first.last() as ChatItem.Assistant).text)
        assertEquals(first,settleAssistantText(first,null,"final","b").first)
        val streamed=settleAssistantText(listOf(user,ChatItem.Assistant("s","par",streaming=true)),"s","complete","b").first
        assertEquals("complete",(streamed.last() as ChatItem.Assistant).text)
        assertFalse(isForeignSession("stored","runtime","stored"))
        assertTrue(isForeignSession("other","runtime","stored"))
    }
    @Test fun ordinaryMarkdownLinksAndImageSyntaxBecomeMediaCards() {
        val input="[Audio](/tmp/test.wav)\n\n[Video](/tmp/test.mp4)\n\n[PDF](/tmp/test.pdf)\n\n![Clip](/tmp/clip.mp4)"
        val blocks=com.hermes.mobile.ui.parseMarkdown(input)
        assertEquals(1,blocks.filterIsInstance<com.hermes.mobile.ui.MdBlock.Audio>().size)
        assertEquals(2,blocks.filterIsInstance<com.hermes.mobile.ui.MdBlock.Video>().size)
        assertEquals(1,blocks.filterIsInstance<com.hermes.mobile.ui.MdBlock.Document>().size)
        assertTrue(com.hermes.mobile.ui.parseMarkdown("[Bad](javascript:alert)").none{it is com.hermes.mobile.ui.MdBlock.Document})
    }
}
