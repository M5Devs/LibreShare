package com.m5devs.libreshare.qr

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class QrPayloadParserTest {

    @Test
    fun parsesHostAndDefaultPort() {
        val payload = QrPayloadParser.parse("192.168.1.10:8080") as QrPayload.ServerUrl

        assertEquals("192.168.1.10", payload.host)
        assertEquals(8080, payload.port)
        assertEquals("http://192.168.1.10:8080/", payload.url)
    }

    @Test
    fun addsDefaultPortForBareAddress() {
        val payload = QrPayloadParser.parse("192.168.1.10") as QrPayload.ServerUrl

        assertEquals(8080, payload.port)
        assertEquals("http://192.168.1.10:8080/", payload.url)
    }

    @Test
    fun parsesPairingUrlAndPreservesToken() {
        val payload = QrPayloadParser.parse("https://192.168.49.1:8443/?t=abc_DEF-123") as QrPayload.Pairing

        assertEquals("abc_DEF-123", payload.token)
        assertEquals("https://192.168.49.1:8443/?t=abc_DEF-123", payload.url)
        assertEquals(payload.url, QrPayloadParser.normalizeUrl("https://192.168.49.1:8443/?t=abc_DEF-123"))
    }

    @Test
    fun parsesWifiQrWithEscapedCharacters() {
        val payload = QrPayloadParser.parse(
            "WIFI:T:WPA;S:My\\;Net;P:p\\:a\\,s\\;s;H:true;;",
        ) as QrPayload.Wifi

        assertEquals("My;Net", payload.ssid)
        assertEquals("p:a,s;s", payload.passphrase)
        assertEquals("WPA", payload.security)
        assertTrue(payload.hidden)
        assertNull(QrPayloadParser.normalizeUrl("WIFI:T:WPA;S:My\\;Net;P:secret;;"))
    }

    @Test
    fun defaultsToOpenWifiWhenNoPassword() {
        val payload = QrPayloadParser.parse("WIFI:S:Open Network;;") as QrPayload.Wifi

        assertEquals("Open Network", payload.ssid)
        assertEquals("", payload.passphrase)
        assertEquals("nopass", payload.security)
    }


    @Test
    fun acceptsNativeLibreshareScheme() {
        val payload = QrPayloadParser.parse("libreshare://192.168.1.10:8080/?t=token") as QrPayload.Pairing

        assertEquals("token", payload.token)
        assertEquals("http://192.168.1.10:8080/?t=token", payload.url)
    }

    @Test
    fun rejectsArbitraryQrTextAndInvalidAddresses() {
        assertNull(QrPayloadParser.parse("mailto:user@example.com"))
        assertNull(QrPayloadParser.parse("http://999.1.1.1:8080"))
        assertNull(QrPayloadParser.parse("http://bad host:8080"))
    }

    @Test
    fun rejectsInvalidInput() {
        assertNull(QrPayloadParser.parse(""))
        assertNull(QrPayloadParser.parse("ftp://example.com/file"))
        assertNull(QrPayloadParser.parse("WIFI:T:WPA;P:only-password;;"))
    }
}
