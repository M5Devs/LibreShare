package com.m5devs.libreshare.lite;

import org.junit.Test;

import java.nio.charset.StandardCharsets;

import static org.junit.Assert.assertEquals;

public class LiteCrc32Test {

    @Test
    public void matchesKnownCrc32Vectors() {
        assertEquals("00000000", LiteCrc32.toHex(LiteCrc32.compute(bytes(""))));
        assertEquals("cbf43926", LiteCrc32.toHex(LiteCrc32.compute(bytes("123456789"))));
        assertEquals("3610a686", LiteCrc32.toHex(LiteCrc32.compute(bytes("hello"))));
        assertEquals("414fa339", LiteCrc32.toHex(LiteCrc32.compute(
            bytes("The quick brown fox jumps over the lazy dog"))));
    }

    private static byte[] bytes(String text) {
        return text.getBytes(StandardCharsets.UTF_8);
    }
}
