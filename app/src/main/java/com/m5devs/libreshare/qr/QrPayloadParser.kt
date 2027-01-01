package com.m5devs.libreshare.qr

import android.net.Uri

sealed interface QrPayload {
    data class Pairing(val url: String, val token: String) : QrPayload
    data class ServerUrl(val url: String, val host: String, val port: Int) : QrPayload
    data class Wifi(
        val ssid: String,
        val passphrase: String,
        val security: String,
        val hidden: Boolean,
    ) : QrPayload
}

/**
 * Parses the QR payloads LibreShare accepts. The parser is deliberately
 * permissive about the transport prefix (http vs https, missing port) while
 * rejecting anything that cannot produce a safe host.
 */
object QrPayloadParser {

    private const val DEFAULT_PORT = 8080

    fun parse(raw: String): QrPayload? {
        val value = raw.trim()
        if (value.isEmpty()) return null
        if (value.startsWith("WIFI:", ignoreCase = true)) return parseWifi(value)
        if (value.contains("://") &&
            !value.startsWith("http://", ignoreCase = true) &&
            !value.startsWith("https://", ignoreCase = true)
        ) {
            return null
        }

        val withScheme = when {
            value.startsWith("http://", ignoreCase = true) ||
                value.startsWith("https://", ignoreCase = true) -> value
            else -> "http://$value"
        }
        val uri = runCatching { Uri.parse(withScheme) }.getOrNull() ?: return null
        val scheme = uri.scheme?.lowercase() ?: return null
        if (scheme != "http" && scheme != "https") return null
        val host = uri.host?.trim().orEmpty()
        if (host.isEmpty()) return null
        val port = when {
            uri.port in 1..65535 -> uri.port
            scheme == "https" -> 443
            else -> DEFAULT_PORT
        }
        val url = buildUrl(uri, scheme, host, port)
        val token = uri.getQueryParameter("t")?.trim().orEmpty()
        return if (token.isNotEmpty()) {
            QrPayload.Pairing(url = url, token = token)
        } else {
            QrPayload.ServerUrl(url = url, host = host, port = port)
        }
    }

    fun parseWifi(raw: String): QrPayload.Wifi? {
        if (!raw.startsWith("WIFI:", ignoreCase = true)) return null
        val fields = splitWifiFields(raw.removePrefix("WIFI:"))
        if (fields.isEmpty()) return null
        var ssid: String? = null
        var passphrase = ""
        var security = ""
        var hidden = false
        for (field in fields) {
            val separator = field.indexOf(':')
            if (separator <= 0) continue
            val key = field.substring(0, separator).uppercase()
            val value = unescape(field.substring(separator + 1))
            when (key) {
                "S" -> ssid = value
                "P" -> passphrase = value
                "T" -> security = value
                "H" -> hidden = value.equals("true", ignoreCase = true)
            }
        }
        val name = ssid?.takeIf { it.isNotEmpty() } ?: return null
        return QrPayload.Wifi(
            ssid = name,
            passphrase = passphrase,
            security = security.ifEmpty { if (passphrase.isEmpty()) "nopass" else "WPA" },
            hidden = hidden,
        )
    }

    fun normalizeUrl(raw: String): String? = when (val payload = parse(raw)) {
        is QrPayload.Pairing -> payload.url
        is QrPayload.ServerUrl -> payload.url
        else -> null
    }

    private fun buildUrl(uri: Uri, scheme: String, host: String, port: Int): String {
        val authorityHost = if (':' in host && !host.startsWith("[")) "[$host]" else host
        val defaultPort = (scheme == "http" && port == 80) || (scheme == "https" && port == 443)
        val path = uri.encodedPath.orEmpty().ifEmpty { "/" }
        val query = uri.encodedQuery?.takeIf { it.isNotEmpty() }?.let { "?$it" }.orEmpty()
        return "$scheme://$authorityHost${if (defaultPort) "" else ":$port"}$path$query"
    }

    private fun splitWifiFields(value: String): List<String> {
        val fields = mutableListOf<String>()
        val current = StringBuilder()
        var escaped = false
        for (char in value) {
            when {
                escaped -> {
                    current.append('\\').append(char)
                    escaped = false
                }
                char == '\\' -> escaped = true
                char == ';' -> {
                    if (current.isNotEmpty()) fields += current.toString()
                    current.setLength(0)
                }
                else -> current.append(char)
            }
        }
        if (current.isNotEmpty()) fields += current.toString()
        return fields
    }

    private fun unescape(value: String): String {
        val result = StringBuilder(value.length)
        var escaped = false
        for (char in value) {
            if (escaped) {
                result.append(char)
                escaped = false
            } else if (char == '\\') {
                escaped = true
            } else {
                result.append(char)
            }
        }
        if (escaped) result.append('\\')
        return result.toString()
    }
}
