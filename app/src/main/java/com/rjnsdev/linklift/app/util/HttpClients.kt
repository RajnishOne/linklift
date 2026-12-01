package com.rjnsdev.linklift.app.util

import okhttp3.OkHttpClient

/**
 * App-wide HTTP client. Each [OkHttpClient] owns a connection pool and dispatcher threads,
 * so callers share this instance and derive variants via [OkHttpClient.newBuilder], which
 * reuses the same pool and dispatcher.
 */
internal object HttpClients {
    val shared: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .followRedirects(true)
            .followSslRedirects(true)
            .build()
    }
}
