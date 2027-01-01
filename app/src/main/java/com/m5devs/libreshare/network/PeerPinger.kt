package com.m5devs.libreshare.network

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.net.HttpURLConnection
import java.net.URL

object PeerPinger {

    suspend fun ping(url: String, timeoutMs: Int = 2_500): Boolean = withContext(Dispatchers.IO) {
        val endpoint = url.substringBefore('?').trimEnd('/') + "/api/ping"
        runCatching {
            val connection = URL(endpoint).openConnection() as HttpURLConnection
            try {
                connection.requestMethod = "GET"
                connection.connectTimeout = timeoutMs
                connection.readTimeout = timeoutMs
                connection.instanceFollowRedirects = false
                connection.setRequestProperty("Accept", "application/json")
                if (connection.responseCode != HttpURLConnection.HTTP_OK) return@runCatching false
                val body = connection.inputStream.bufferedReader().use { it.readText() }
                body.contains("LibreShare") || body.contains("alive")
            } finally {
                connection.disconnect()
            }
        }.getOrDefault(false)
    }
}
