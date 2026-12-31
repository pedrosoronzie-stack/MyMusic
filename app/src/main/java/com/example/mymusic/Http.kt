package com.example.mymusic

import okhttp3.ConnectionPool
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import java.util.concurrent.TimeUnit

/**
 * The one OkHttpClient for the whole app.
 * NewPipe, ExoPlayer and the downloader all use it, so they share one connection pool
 * (HTTP/2, kept-alive connections) instead of each paying for its own TLS handshakes.
 * Need a different timeout? Use `Http.client.newBuilder()`: it still shares the pool.
 */
object Http {
    val client: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .protocols(listOf(Protocol.HTTP_2, Protocol.HTTP_1_1))
            .connectionPool(ConnectionPool(8, 5, TimeUnit.MINUTES))
            .connectTimeout(10, TimeUnit.SECONDS)
            .readTimeout(15, TimeUnit.SECONDS)
            .retryOnConnectionFailure(true)
            .build()
    }

    /** Opens the connection NewPipe will use (every lookup goes to www.youtube.com), so the first song skips that handshake. */
    fun warmUp() {
        Thread {
            runCatching {
                client.newCall(Request.Builder().url("https://www.youtube.com/generate_204").head().build()).execute().close()
            }
        }.apply { isDaemon = true }.start()
    }
}