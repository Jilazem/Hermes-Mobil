package com.hermes.mobile

import java.io.DataInputStream
import java.io.OutputStream
import java.net.ServerSocket
import java.net.Socket
import java.security.MessageDigest
import java.util.Base64
import java.util.Collections
import kotlin.concurrent.thread
import kotlinx.serialization.json.*

/**
 * Testler için Hermes sohbet kapısının en küçük taklidi: gerçek bir WebSocket üzerinden
 * JSON-RPC konuşur, bağlantıyı istenen anda koparabilir. Yalnız bu bilgisayarda dinler.
 */
class MiniGateway(port: Int = 0) : AutoCloseable {
    private val server = ServerSocket(port, 20, java.net.InetAddress.getByName("127.0.0.1"))
    val port: Int get() = server.localPort
    val calls: MutableList<JsonObject> = Collections.synchronizedList(mutableListOf())

    /** Bu kadar `prompt.submit`, kaydedildikten sonra cevapsız kopar. */
    @Volatile var dropSubmits = 0
    @Volatile var submitError: String? = null
    @Volatile var status = "idle"
    @Volatile var history = "[]"
    private val sockets = Collections.synchronizedList(mutableListOf<Socket>())

    init {
        thread(isDaemon = true) {
            while (!server.isClosed) {
                val s = runCatching { server.accept() }.getOrNull() ?: break
                sockets += s
                thread(isDaemon = true) { runCatching { serve(s) }; runCatching { s.close() } }
            }
        }
    }

    fun methods(name: String) = synchronized(calls) { calls.filter { it["method"]?.jsonPrimitive?.content == name } }
    fun param(call: JsonObject, name: String) = call["params"]?.jsonObject?.get(name)?.jsonPrimitive?.content

    private fun serve(s: Socket) {
        val input = DataInputStream(s.getInputStream().buffered())
        val head = StringBuilder()
        while (!head.endsWith("\r\n\r\n")) { val b = input.read(); if (b < 0) return; head.append(b.toChar()) }
        val key = Regex("(?i)sec-websocket-key: *(\\S+)").find(head)?.groupValues?.get(1)
        val out = s.getOutputStream()
        if (key == null) {
            out.write("HTTP/1.1 404 Not Found\r\nContent-Length: 0\r\nConnection: close\r\n\r\n".toByteArray()); out.flush(); return
        }
        val accept = Base64.getEncoder().encodeToString(
            MessageDigest.getInstance("SHA-1").digest((key + "258EAFA5-E914-47DA-95CA-C5AB0DC85B11").toByteArray()))
        out.write("HTTP/1.1 101 Switching Protocols\r\nUpgrade: websocket\r\nConnection: Upgrade\r\nSec-WebSocket-Accept: $accept\r\n\r\n".toByteArray())
        out.flush()
        while (true) {
            val text = frame(input, out) ?: return
            val call = runCatching { Json.parseToJsonElement(text).jsonObject }.getOrNull() ?: continue
            calls += call
            if (call["method"]?.jsonPrimitive?.content == "prompt.submit" && dropSubmits > 0) { dropSubmits--; return }
            send(out, answer(call).toString())
        }
    }

    private fun answer(call: JsonObject) = buildJsonObject {
        put("jsonrpc", "2.0"); put("id", call.getValue("id"))
        val method = call["method"]!!.jsonPrimitive.content
        val sid = param(call, "session_id") ?: "sohbet-1"
        val bound = """{"session_id":"$sid","stored_session_id":"$sid","session_key":"$sid","info":{"desktop_protocol":"hermes-gateway-v1"}}"""
        if (method == "prompt.submit" && submitError != null) {
            put("error", buildJsonObject { put("code", 4001); put("message", submitError) }); return@buildJsonObject
        }
        put("result", Json.parseToJsonElement(when (method) {
            "session.create" -> bound.replace(sid, "sohbet-1")
            "session.resume", "session.activate" -> bound
            "session.active_list" -> """{"sessions":[{"id":"sohbet-1","session_key":"sohbet-1","status":"$status"}]}"""
            "session.history" -> """{"messages":$history}"""
            "image.attach_bytes" -> """{"attached":true,"path":"/srv/foto.png"}"""
            "file.attach" -> """{"attached":true,"name":"rapor.txt","path":"/srv/rapor.txt","ref_path":"/srv/rapor.txt","ref_text":"@file:/srv/rapor.txt"}"""
            else -> "{}"
        }))
    }

    private fun frame(input: DataInputStream, out: OutputStream): String? {
        val data = java.io.ByteArrayOutputStream()
        while (true) {
            val b0 = input.read(); if (b0 < 0) return null
            val b1 = input.read(); if (b1 < 0) return null
            var len = (b1 and 0x7f).toLong()
            if (len == 126L) len = input.readUnsignedShort().toLong() else if (len == 127L) len = input.readLong()
            val mask = ByteArray(4).also { if (b1 and 0x80 != 0) input.readFully(it) }
            val body = ByteArray(len.toInt()).also { input.readFully(it) }
            for (i in body.indices) body[i] = (body[i].toInt() xor mask[i % 4].toInt()).toByte()
            when (b0 and 0x0f) {
                8 -> return null
                9 -> { synchronized(out) { out.write(byteArrayOf(0x8A.toByte(), body.size.toByte())); out.write(body); out.flush() }; continue }
                10 -> continue
            }
            data.write(body)
            if (b0 and 0x80 != 0) return data.toString("UTF-8")
        }
    }

    private fun send(out: OutputStream, text: String) = synchronized(out) {
        val b = text.toByteArray()
        out.write(0x81)
        if (b.size < 126) out.write(b.size) else { out.write(126); out.write(b.size shr 8); out.write(b.size and 0xff) }
        out.write(b); out.flush()
    }

    override fun close() { runCatching { server.close() }; synchronized(sockets) { sockets.forEach { runCatching { it.close() } } } }
}
