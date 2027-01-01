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
    private val schemePrefix = Regex("^([a-zA-Z][a-zA-Z0-9+.\\-]*):")
    private val validHost = Regex(
        "^(?:\\[[0-9a-fA-F:.]+\\]|(?:\\d{1,3}\\.){3}\\d{1,3}|" +
            "[a-zA-Z0-9](?:[a-zA-Z0-9\\-_]*[a-zA-Z0-9])?" +
            "(?:\\.[a-zA-Z0-9](?:[a-zA-Z0-9\\-_]*[a-zA-Z0-9])?)*)$",
    )

    fun parse(raw: String): QrPayload? {
        val value = raw.trim()
        if (value.isEmpty()) return null
        if (value.startsWith("WIFI:", ignoreCase = true)) return parseWifi(value)

        var candidate = value
        var explicitScheme: String? = null
        val match = schemePrefix.find(value)
        if (match != null) {
            val scheme = match.groupValues[1].lowercase()
            val rest = value.substring(match.range.last + 1)
            val hostPort = Regex("^\\d+(/|$)").containsMatchIn(rest)
            if (hostPort) {
                candidate = "http://$value"
            } else {
                if (scheme !in setOf("http", "https", "libreshare")) return null
                explicitScheme = scheme
                candidate = if (scheme == "libreshare") "http:${rest}" else value
            }
        } else {
            candidate = "http://$value"
        }

        val uri = runCatching { Uri.parse(candidate) }.getOrNull() ?: return null
        val scheme = uri.scheme?.lowercase() ?: return null
        if (scheme != "http" && scheme != "https") return null
        val host = uri.host?.trim().orEmpty()
        if (host.isEmpty() || !validHost.matches(host)) return null
        if (isInvalidIpv4(host)) return null
        val port = when {
            uri.port in 1..65535 -> uri.port
            explicitScheme == null || explicitScheme == "libreshare" -> DEFAULT_PORT
            scheme == "https" -> 443
            else -> 80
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

    private fun isInvalidIpv4(host: String): Boolean {
        if (!Regex("^[\\d.]+$").matches(host)) return false
        return host.split('.').any { it.toIntOrNull()?.let { part -> part > 255 } ?: true }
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
