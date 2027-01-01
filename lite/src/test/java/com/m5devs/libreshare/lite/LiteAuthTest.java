package com.m5devs.libreshare.lite;

import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class LiteAuthTest {

    @Test
    public void pinModeRejectsWrongPinAndCreatesSessionForCorrectPin() {
        LiteAuth auth = new LiteAuth(false, "123456");
        assertEquals(LiteAuth.PinResult.INVALID, auth.validatePin("000000"));
        assertEquals(LiteAuth.PinResult.SUCCESS, auth.validatePin("123456"));
        String token = auth.newSession();
        assertTrue(auth.validateSession(token));
        auth.revokeSession(token);
        assertFalse(auth.validateSession(token));
    }

    @Test
    public void openModeDisablesPin() {
        LiteAuth auth = new LiteAuth(true, "123456");
        assertEquals(LiteAuth.PinResult.DISABLED, auth.validatePin("123456"));
    }

    @Test
    public void invalidLiteralPinIsReplacedBySixDigits() {
        LiteAuth auth = new LiteAuth(false, "not-a-pin");
        assertEquals(6, auth.getPin().length());
        assertEquals(LiteAuth.PinResult.SUCCESS, auth.validatePin(auth.getPin()));
    }

    @Test
    public void fiveFailuresLockOnlyTheOffendingIpForSixtySeconds() {
        MutableClock clock = new MutableClock(1_000_000L);
        LiteAuth auth = new LiteAuth(false, "123456", clock);

        for (int i = 0; i < LiteAuth.MAX_FAILED_ATTEMPTS - 1; i++) {
            assertEquals(LiteAuth.PinResult.INVALID,
                auth.validatePin("000000", "192.168.49.10"));
        }
        assertEquals(LiteAuth.PinResult.LOCKED,
            auth.validatePin("000000", "192.168.49.10"));
        assertEquals(LiteAuth.PinResult.LOCKED,
            auth.validatePin("123456", "192.168.49.10"));
        assertEquals(60, auth.retryAfterSeconds("192.168.49.10"));
        assertEquals(LiteAuth.PinResult.SUCCESS,
            auth.validatePin("123456", "192.168.49.11"));

        clock.advance(LiteAuth.LOCKOUT_MS + 1L);
        assertEquals(0, auth.retryAfterSeconds("192.168.49.10"));
        assertEquals(LiteAuth.PinResult.SUCCESS,
            auth.validatePin("123456", "192.168.49.10"));
    }

    @Test
    public void sessionsExpireAfterTwentyFourHours() {
        MutableClock clock = new MutableClock(5_000_000L);
        LiteAuth auth = new LiteAuth(false, "123456", clock);
        String token = auth.newSession();

        assertTrue(auth.validateSession(token));
        assertEquals(1, auth.activeSessionCount());
        clock.advance(LiteAuth.SESSION_TTL_MS - 1L);
        assertTrue(auth.validateSession(token));
        clock.advance(2L);
        assertFalse(auth.validateSession(token));
        assertEquals(0, auth.activeSessionCount());
    }

    @Test
    public void revokeAllSessionsClearsEveryBrowserSession() {
        LiteAuth auth = new LiteAuth(false, "123456");
        assertTrue(auth.validateSession(auth.newSession()));
        assertTrue(auth.validateSession(auth.newSession()));
        assertEquals(2, auth.activeSessionCount());

        auth.revokeAllSessions();

        assertEquals(0, auth.activeSessionCount());
    }

    private static final class MutableClock implements LiteAuth.Clock {
        private long now;

        MutableClock(long now) {
            this.now = now;
        }

        void advance(long millis) {
            now += millis;
        }

        @Override
        public long nowMillis() {
            return now;
        }
    }
}
