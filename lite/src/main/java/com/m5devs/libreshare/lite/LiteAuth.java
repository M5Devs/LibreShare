package com.m5devs.libreshare.lite;

import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.Collections;
import java.util.HashSet;
import java.util.Set;

/** Lightweight PIN / open-mode auth for the shared browser UI. */
public final class LiteAuth {

    public enum PinResult {
        SUCCESS,
        INVALID,
        DISABLED
    }

    private volatile boolean open;
    private volatile String pin;
    private final Set<String> sessions = Collections.synchronizedSet(new HashSet<String>());

    public LiteAuth(boolean open, String pin) {
        this.open = open;
        this.pin = isValidPin(pin) ? pin : randomPin();
    }

    public boolean isOpen() {
        return open;
    }

    public void setOpen(boolean open) {
        this.open = open;
        sessions.clear();
    }

    public String getPin() {
        return pin;
    }

    public void setPin(String pin) {
        if (!isValidPin(pin)) {
            throw new IllegalArgumentException("PIN must be six digits");
        }
        this.pin = pin;
        sessions.clear();
    }

    public PinResult validatePin(String candidate) {
        if (open) {
            return PinResult.DISABLED;
        }
        if (candidate == null || !constantTimeEquals(candidate, pin)) {
            return PinResult.INVALID;
        }
        return PinResult.SUCCESS;
    }

    public String newSession() {
        byte[] bytes = new byte[24];
        new SecureRandom().nextBytes(bytes);
        StringBuilder token = new StringBuilder(48);
        for (byte value : bytes) {
            String hex = Integer.toHexString(value & 0xFF);
            if (hex.length() < 2) {
                token.append('0');
            }
            token.append(hex);
        }
        String value = token.toString();
        sessions.add(value);
        return value;
    }

    public boolean validateSession(String token) {
        return token != null && sessions.contains(token);
    }

    public void revokeSession(String token) {
        if (token != null) {
            sessions.remove(token);
        }
    }

    public void revokeAll() {
        sessions.clear();
    }

    public static String randomPin() {
        int value = new SecureRandom().nextInt(1000000);
        String text = Integer.toString(value);
        while (text.length() < 6) {
            text = "0" + text;
        }
        return text;
    }

    private static boolean isValidPin(String value) {
        if (value == null || value.length() != 6) {
            return false;
        }
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            if (c < '0' || c > '9') {
                return false;
            }
        }
        return true;
    }

    private static boolean constantTimeEquals(String left, String right) {
        try {
            return MessageDigest.isEqual(left.getBytes("UTF-8"), right.getBytes("UTF-8"));
        } catch (Exception e) {
            return left.equals(right);
        }
    }
}
