package com.hermes.mobile

import com.hermes.mobile.data.*
import kotlinx.coroutines.*
import okhttp3.*
import okio.ByteString
import org.junit.Assert.*
import org.junit.Test

class GatewayRequestRecoveryTest {
    private class Socket(val req:Request):WebSocket {
        val frames=mutableListOf<String>()
        override fun request()=req
        override fun queueSize()=0L
        override fun send(text:String):Boolean {frames.add(text);return true}
        override fun send(bytes:ByteString)=true
        override fun close(code:Int,reason:String?)=true
        override fun cancel()=Unit
    }
    @Test fun attachWaitsForTransportAndCancellationReleasesRequest()=runBlocking {
        val owner=CoroutineScope(SupervisorJob()+Dispatchers.Unconfined)
        lateinit var socket:Socket
        lateinit var listener:WebSocketListener
        val client=GatewayWsClient(ServerProfile(name="fixture",baseUrl="http://127.0.0.1:9",token="test"),scopeOverride=owner,
            webSocketFactory={req,l->listener=l;Socket(req).also{socket=it}})
        try {
            client.connect()
            val attaching=launch(start=CoroutineStart.UNDISPATCHED){client.attachSession("runtime","stored")}
            assertEquals(0,socket.frames.size)
            attaching.cancelAndJoin()
            listener.onOpen(socket,Response.Builder().request(socket.req).protocol(Protocol.HTTP_1_1).code(101).message("Open").build())
            val request=launch(start=CoroutineStart.UNDISPATCHED){client.request("fixture",timeoutMs=30_000)}
            assertEquals(1,client.pendingRequestCount)
            request.cancelAndJoin()
            assertEquals(0,client.pendingRequestCount)
        } finally {client.close();owner.cancel()}
    }
}
