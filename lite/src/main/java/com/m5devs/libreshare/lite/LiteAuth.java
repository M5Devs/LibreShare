package com.m5devs.libreshare.lite;

import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.HashMap;
import java.util.Iterator;
import java.util.Map;

/** Lightweight PIN / open-mode auth for the shared browser UI. */
public final class LiteAuth {

    public enum PinResult {
        SUCCESS,
        INVALID,
        DISABLED,
        LOCKED
    }

    public interface Clock {
        long nowMillis();
    }

    public static final int MAX_FAILED_ATTEMPTS = 5;
    public static final long LOCKOUT_MS = 60_000L;
    public static final long SESSION_TTL_MS = 24L * 60L * 60L * 1000L;

    private static final Clock SYSTEM_CLOCK = new Clock() {
        @Override
        public long nowMillis() {
            return System.currentTimeMillis();
        }
    };

    private final Object lock = new Object();
    private final Clock clock;
    private final Map<String, Long> sessions = new HashMap<String, Long>();
    private final Map<String, AttemptState> attempts = new HashMap<String, AttemptState>();
    private final SecureRandom random = new SecureRandom();
    private volatile boolean open;
    private volatile String pin;

    public LiteAuth(boolean open, String pin) {
        this(open, pin, SYSTEM_CLOCK);
    }

    public LiteAuth(boolean open, String pin, Clock clock) {
        this.open = open;
        this.pin = isValidPin(pin) ? pin : randomPin();
        this.clock = clock == null ? SYSTEM_CLOCK : clock;
    }

    public boolean isOpen() {
        return open;
    }

    public void setOpen(boolean open) {
        synchronized (lock) {
            this.open = open;
            sessions.clear();
            attempts.clear();
        }
    }

    public String getPin() {
        return pin;
    }

    public void setPin(String pin) {
        if (!isValidPin(pin)) {
            throw new IllegalArgumentException("PIN must be six digits");
        }
        synchronized (lock) {
            this.pin = pin;
            sessions.clear();
            attempts.clear();
        }
    }

    /** Kept for callers that do not have a remote address. */
    public PinResult validatePin(String candidate) {
        return validatePin(candidate, null);
    }

    /**
     * Validates a PIN for one client. Five failures from the same IP lock that
     * IP for 60 seconds; correct PINs from other clients keep working.
     */
    public PinResult validatePin(String candidate, String clientIp) {
        synchronized (lock) {
            if (open) {
                return PinResult.DISABLED;
            }
            long now = clock.nowMillis();
            pruneExpiredSessionsLocked(now);
            String key = normalizeClient(clientIp);
            AttemptState state = attempts.get(key);
            if (state != null && state.lockedUntil > now) {
                return PinResult.LOCKED;
            }
            if (state != null && state.lockedUntil != 0L) {
                state.lockedUntil = 0L;
                state.failures = 0;
            }
            if (candidate == null || !constantTimeEquals(candidate, pin)) {
                if (state == null) {
                    if (attempts.size() >= 1024) {
                        pruneExpiredAttemptsLocked(now);
                        if (attempts.size() >= 1024 && !attempts.isEmpty()) {
                            attempts.remove(attempts.keySet().iterator().next());
                        }
                    }
                    state = new AttemptState();
                    attempts.put(key, state);
                }
                state.failures++;
                if (state.failures >= MAX_FAILED_ATTEMPTS) {
                    state.lockedUntil = now + LOCKOUT_MS;
                    return PinResult.LOCKED;
                }
                return PinResult.INVALID;
            }
            if (state != null) {
                attempts.remove(key);
            }
            return PinResult.SUCCESS;
        }
    }

    /** Remaining lockout seconds for [clientIp], or 0 when not locked. */
    public int retryAfterSeconds(String clientIp) {
        synchronized (lock) {
            AttemptState state = attempts.get(normalizeClient(clientIp));
            if (state == null) {
                return 0;
            }
            long remaining = state.lockedUntil - clock.nowMillis();
            if (remaining <= 0L) {
                return 0;
            }
            return (int) ((remaining + 999L) / 1000L);
        }
    }

    public String newSession() {
        synchronized (lock) {
            long now = clock.nowMillis();
            pruneExpiredSessionsLocked(now);
            byte[] bytes = new byte[24];
            random.nextBytes(bytes);
            StringBuilder token = new StringBuilder(48);
            for (byte value : bytes) {
                String hex = Integer.toHexString(value & 0xFF);
                if (hex.length() < 2) {
                    token.append('0');
                }
                token.append(hex);
            }
            String value = token.toString();
            sessions.put(value, now + SESSION_TTL_MS);
            return value;
        }
    }

    public boolean validateSession(String token) {
        if (token == null) {
            return false;
        }
        synchronized (lock) {
            long now = clock.nowMillis();
            pruneExpiredSessionsLocked(now);
            Long expiresAt = sessions.get(token);
            return expiresAt != null && expiresAt > now;
        }
    }

    public int activeSessionCount() {
        synchronized (lock) {
            pruneExpiredSessionsLocked(clock.nowMillis());
            return sessions.size();
        }
    }

    public void revokeSession(String token) {
        if (token == null) {
            return;
        }
        synchronized (lock) {
            sessions.remove(token);
        }
    }

    /** Revokes every browser session and returns how many were removed. */
    public int revokeAllSessions() {
        synchronized (lock) {
            int removed = sessions.size();
            sessions.clear();
            return removed;
        }
    }

    /** Backwards-compatible alias used by the previous UI. */
    public void revokeAll() {
        revokeAllSessions();
    }

    public static String randomPin() {
        int value = new SecureRandom().nextInt(1000000);
        String text = Integer.toString(value);
        while (text.length() < 6) {
            text = "0" + text;
        }
        return text;
    }

    private void pruneExpiredSessionsLocked(long now) {
        Iterator<Map.Entry<String, Long>> iterator = sessions.entrySet().iterator();
        while (iterator.hasNext()) {
            if (iterator.next().getValue() <= now) {
                iterator.remove();
            }
        }
    }

    private void pruneExpiredAttemptsLocked(long now) {
        Iterator<Map.Entry<String, AttemptState>> iterator = attempts.entrySet().iterator();
        while (iterator.hasNext()) {
            AttemptState state = iterator.next().getValue();
            if (state.lockedUntil != 0L && state.lockedUntil <= now) {
                iterator.remove();
            }
        }
    }

    private static String normalizeClient(String clientIp) {
        return clientIp == null || clientIp.length() == 0 ? "unknown" : clientIp;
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

    private static final class AttemptState {
        int failures;
        long lockedUntil;
    }
}
