package com.m5devs.libreshare.qr

/** Builds the payload of a standard Wi-Fi joining QR code. */
object WifiQr {

    fun payload(ssid: String, passphrase: String): String = buildString {
        append("WIFI:T:")
        append(if (passphrase.isEmpty()) "nopass" else "WPA")
        append(";S:").append(escape(ssid)).append(';')
        if (passphrase.isNotEmpty()) {
            append("P:").append(escape(passphrase)).append(';')
        }
        append(';')
    }

    fun escape(value: String): String = buildString(value.length) {
        for (char in value) {
            if (char == '\\' || char == ';' || char == ',' || char == ':' || char == '"') {
                append('\\')
            }
            append(char)
        }
    }
}
