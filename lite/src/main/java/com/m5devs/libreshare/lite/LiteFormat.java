package com.m5devs.libreshare.lite;

import java.util.Locale;

/** Tiny byte formatter so the Lite UI needs no AndroidX helpers. */
public final class LiteFormat {

    private LiteFormat() {
    }

    public static String bytes(long value) {
        if (value < 1024L) {
            return value + " B";
        }
        double scaled = value;
        String[] units = {"KB", "MB", "GB", "TB"};
        int unit = -1;
        while (scaled >= 1024d && unit < units.length - 1) {
            scaled /= 1024d;
            unit++;
        }
        return String.format(Locale.US, "%.1f %s", scaled, units[unit]);
    }
}
