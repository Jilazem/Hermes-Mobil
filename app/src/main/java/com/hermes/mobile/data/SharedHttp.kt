package com.hermes.mobile.data

import okhttp3.ConnectionPool
import okhttp3.Dispatcher
import okhttp3.OkHttpClient
import java.util.concurrent.TimeUnit

/**
 * Process-wide shared OkHttpClient base.
 *
 * All HTTP/WebSocket clients should derive from [client.newBuilder] rather than
 * constructing standalone `OkHttpClient()` instances so they share a single
 * [Dispatcher] thread pool and [ConnectionPool], preventing thread/socket leaks
 * and preserving HTTP/2 & TLS keep-alive across requests.
 */
object SharedHttp {
    private val sharedDispatcher = Dispatcher().apply {
        maxRequests = 64
        maxRequestsPerHost = 12
    }

    private val sharedPool = ConnectionPool(12, 5, TimeUnit.MINUTES)

    val client: OkHttpClient = OkHttpClient.Builder()
        .dispatcher(sharedDispatcher)
        .connectionPool(sharedPool)
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(20, TimeUnit.SECONDS)
        .writeTimeout(20, TimeUnit.SECONDS)
        .retryOnConnectionFailure(true)
        .build()
}
