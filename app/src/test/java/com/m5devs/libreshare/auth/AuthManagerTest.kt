package com.m5devs.libreshare.auth

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class AuthManagerTest {

    private var now = 1_000_000L
    private val settings = InMemoryAuthSettings(AuthMode.PIN)
    private val auth = AuthManager(settings, clock = { now })

    @Test
    fun validatesPinAndCreatesSession() {
        val wrong = wrongPin()

        assertEquals(PinResult.Invalid, auth.validatePin(wrong, "10.0.0.1"))
        val success = auth.validatePin(auth.pin, "10.0.0.1")

        assertTrue(success is PinResult.Success)
        val token = (success as PinResult.Success).token
        assertTrue(token.matches(Regex("[A-Za-z0-9_-]{43}")))
        assertTrue(auth.pin.matches(Regex("\\d{6}")))
        assertNotNull(auth.validateSession(token))
        assertEquals(1, auth.state.value.sessions.size)
    }

    @Test
    fun regeneratingPinInvalidatesOldPinAndSessions() {
        val oldPin = auth.pin
        val success = auth.validatePin(oldPin, "10.0.0.2") as PinResult.Success

        auth.regeneratePin()

        assertNotEquals(oldPin, auth.pin)
        assertNull(auth.validateSession(success.token))
        assertEquals(PinResult.Invalid, auth.validatePin(oldPin, "10.0.0.3"))
        assertTrue(auth.validatePin(auth.pin, "10.0.0.3") is PinResult.Success)
    }

    @Test
    fun locksIpAfterFiveFailedAttempts() {
        repeat(4) {
            assertEquals(PinResult.Invalid, auth.validatePin(wrongPin(), "10.0.0.4"))
        }

        val locked = auth.validatePin(wrongPin(), "10.0.0.4")
        assertTrue(locked is PinResult.Locked)
        assertTrue((locked as PinResult.Locked).retryAfterSeconds > 0)
        assertTrue(auth.validatePin(auth.pin, "10.0.0.4") is PinResult.Locked)

        now += 61_000L
        assertTrue(auth.validatePin(auth.pin, "10.0.0.4") is PinResult.Success)
    }

    @Test
    fun approvedRequestCreatesValidSession() {
        auth.setMode(AuthMode.APPROVAL)
        val request = auth.requestApproval("Pixel", "10.0.0.5", "TestBrowser") as ApprovalRequestResult.Pending

        assertEquals(ApprovalPollResult.Pending, auth.pollApproval(request.requestId))
        assertTrue(auth.approve(request.requestId))
        val approved = auth.pollApproval(request.requestId)

        assertTrue(approved is ApprovalPollResult.Approved)
        assertNotNull(auth.validateSession((approved as ApprovalPollResult.Approved).token))
        assertEquals(1, auth.state.value.sessions.size)
    }

    @Test
    fun deniedRequestIsRejected() {
        auth.setMode(AuthMode.APPROVAL)
        val request = auth.requestApproval("Tablet", "10.0.0.6", "TestBrowser") as ApprovalRequestResult.Pending

        assertTrue(auth.deny(request.requestId))

        assertEquals(ApprovalPollResult.Rejected, auth.pollApproval(request.requestId))
        assertTrue(auth.state.value.sessions.isEmpty())
    }

    @Test
    fun revokesSingleSessionAndAllSessions() {
        auth.setMode(AuthMode.APPROVAL)
        val first = auth.requestApproval("First", "10.0.0.7", "UA") as ApprovalRequestResult.Pending
        auth.approve(first.requestId)
        val firstToken = (auth.pollApproval(first.requestId) as ApprovalPollResult.Approved).token

        val second = auth.requestApproval("Second", "10.0.0.8", "UA") as ApprovalRequestResult.Pending
        auth.approve(second.requestId)
        val secondToken = (auth.pollApproval(second.requestId) as ApprovalPollResult.Approved).token

        auth.revokeSession(firstToken)
        assertNull(auth.validateSession(firstToken))
        assertNotNull(auth.validateSession(secondToken))

        auth.revokeAll()
        assertNull(auth.validateSession(secondToken))
        assertTrue(auth.state.value.sessions.isEmpty())
    }

    @Test
    fun localSessionIsValidAndRevocable() {
        val session = auth.issueLocalSession("Shara self-test", "127.0.0.1")

        assertNotNull(auth.validateSession(session.token))
        assertEquals("Shara self-test", session.clientLabel)

        auth.revokeSession(session.token)
        assertNull(auth.validateSession(session.token))
    }

    @Test
    fun changingModeInvalidatesSessions() {
        val token = (auth.validatePin(auth.pin, "10.0.0.9") as PinResult.Success).token

        auth.setMode(AuthMode.OPEN)

        assertTrue(auth.isOpen)
        assertNull(auth.validateSession(token))
    }

    @Test
    fun persistsSelectedMode() {
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        context.getSharedPreferences("libreshare_auth", android.content.Context.MODE_PRIVATE)
            .edit().clear().commit()

        val first = SharedPreferencesAuthSettings(context)
        first.mode = AuthMode.APPROVAL
        val second = SharedPreferencesAuthSettings(context)

        assertEquals(AuthMode.APPROVAL, second.mode)
        context.getSharedPreferences("libreshare_auth", android.content.Context.MODE_PRIVATE)
            .edit().clear().commit()
    }

    @Test
    fun pinIsDisabledOutsidePinMode() {
        auth.setMode(AuthMode.OPEN)

        assertEquals(PinResult.Disabled, auth.validatePin(auth.pin, "10.0.0.10"))
    }


    @Test
    fun pairingTokenCreatesSessionAndExpires() {
        val ticket = auth.issuePairingToken(ttlMs = 60_000L)
        assertTrue(ticket.token.matches(Regex("[A-Za-z0-9_-]{43}")))

        val result = auth.consumePairingToken(ticket.token, "10.0.0.11", "TestBrowser")
        assertTrue(result is PairingResult.Success)
        assertNotNull(auth.validateSession((result as PairingResult.Success).sessionToken))

        now += 61_000L
        assertEquals(
            PairingResult.Invalid,
            auth.consumePairingToken(ticket.token, "10.0.0.12", "TestBrowser"),
        )
    }

    @Test
    fun pairingTokenIsInvalidatedByPinRegenerationAndModeChange() {
        val afterPin = auth.issuePairingToken()
        auth.regeneratePin()
        assertEquals(
            PairingResult.Invalid,
            auth.consumePairingToken(afterPin.token, "10.0.0.13", "UA"),
        )

        val afterMode = auth.issuePairingToken()
        auth.setMode(AuthMode.APPROVAL)
        assertEquals(
            PairingResult.Invalid,
            auth.consumePairingToken(afterMode.token, "10.0.0.14", "UA"),
        )
    }

    @Test
    fun pairingTokenIsInvalidatedByRevoke() {
        val ticket = auth.issuePairingToken()
        auth.revokePairingTokens()

        assertEquals(
            PairingResult.Invalid,
            auth.consumePairingToken(ticket.token, "10.0.0.15", "UA"),
        )
    }

    @Test
    fun pairingTokenCountIsBounded() {
        val tickets = (1..10).map { auth.issuePairingToken() }

        assertEquals(
            PairingResult.Invalid,
            auth.consumePairingToken(tickets.first().token, "10.0.0.16", "UA"),
        )
        assertTrue(
            auth.consumePairingToken(tickets.last().token, "10.0.0.17", "UA") is PairingResult.Success,
        )
    }

    private fun wrongPin(): String = if (auth.pin == "000000") "000001" else "000000"
}
