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
}
