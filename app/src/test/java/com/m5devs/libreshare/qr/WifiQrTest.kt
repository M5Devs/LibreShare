package com.m5devs.libreshare.qr

import org.junit.Assert.assertEquals
import org.junit.Test

class WifiQrTest {

    @Test
    fun escapesReservedCharacters() {
        assertEquals(
            "a\\;b\\,c\\:d\\\"e\\\\f",
            WifiQr.escape("a;b,c:d\"e\\f"),
        )
    }

    @Test
    fun buildsWpaPayloadWithEscapedFields() {
        assertEquals(
            "WIFI:T:WPA;S:My\\;Net;P:p\\:a\\,s\\\\s\\\";;",
            WifiQr.payload("My;Net", "p:a,s\\s\""),
        )
    }

    @Test
    fun buildsOpenNetworkPayload() {
        assertEquals("WIFI:T:nopass;S:Open Net;;", WifiQr.payload("Open Net", ""))
    }

    @Test
    fun keepsUnicodeAndSpaces() {
        assertEquals("WIFI:T:WPA;S:Café ☕;P:päss word;;", WifiQr.payload("Café ☕", "päss word"))
    }
}
