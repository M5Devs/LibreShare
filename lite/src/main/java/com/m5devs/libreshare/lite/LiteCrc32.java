package com.m5devs.libreshare.lite;

/** Table-driven IEEE 802.3 CRC32, matching crc32.js and shara-core. */
public final class LiteCrc32 {

    private static final int[] TABLE = new int[256];

    static {
        for (int i = 0; i < 256; i++) {
            int value = i;
            for (int bit = 0; bit < 8; bit++) {
                value = (value & 1) != 0 ? (value >>> 1) ^ 0xEDB88320 : value >>> 1;
            }
            TABLE[i] = value;
        }
    }

    private LiteCrc32() {
    }

    public static long compute(byte[] data) {
        return compute(data, 0, data.length);
    }

    public static long compute(byte[] data, int offset, int length) {
        int crc = 0xFFFFFFFF;
        int end = offset + length;
        for (int i = offset; i < end; i++) {
            crc = TABLE[(crc ^ data[i]) & 0xFF] ^ (crc >>> 8);
        }
        return (crc ^ 0xFFFFFFFFL) & 0xFFFFFFFFL;
    }

    public static String toHex(long crc) {
        String hex = Long.toHexString(crc & 0xFFFFFFFFL);
        while (hex.length() < 8) {
            hex = "0" + hex;
        }
        return hex;
    }
}
