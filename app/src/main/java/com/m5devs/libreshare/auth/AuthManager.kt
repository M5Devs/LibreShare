package com.m5devs.libreshare.auth

import android.util.Base64
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Locale

/**
 * Thread-safe access control for the local web server.
 *
 * The PIN and sessions live for the lifetime of this manager (one server
 * session). Only the selected mode is persisted by [AuthSettings].
 */
class AuthManager(
    private val settings: AuthSettings,
    private val clock: () -> Long = System::currentTimeMillis,
) {

    private class PinAttempt(val failures: Int, val lockedUntil: Long)

    private val lock = Any()
    private val random = SecureRandom()
    private var currentMode = settings.mode
    private var currentPin = generatePin()
    private val sessions = linkedMapOf<String, AuthSession>()
    private val requests = linkedMapOf<String, JoinRequest>()
    private val attempts = mutableMapOf<String, PinAttempt>()
    private val pairingTokens = linkedMapOf<String, PairingTicket>()

    private val _state = MutableStateFlow(buildSnapshotLocked())
    val state: StateFlow<AuthSnapshot> = _state.asStateFlow()

    val mode: AuthMode
        get() = state.value.mode

    val pin: String
        get() = synchronized(lock) { currentPin }

    val isOpen: Boolean
        get() = mode == AuthMode.OPEN

    fun setMode(mode: AuthMode) {
        synchronized(lock) {
            if (currentMode == mode) return
            currentMode = mode
            settings.mode = mode
            sessions.clear()
            requests.clear()
            attempts.clear()
            pairingTokens.clear()
            if (mode == AuthMode.PIN) currentPin = generateDifferentPin(currentPin)
            publishLocked()
        }
    }

    fun regeneratePin() {
        synchronized(lock) {
            currentPin = generateDifferentPin(currentPin)
            revokeAllLocked()
            publishLocked()
        }
    }

    fun validatePin(pin: String, clientIp: String): PinResult {
        synchronized(lock) {
            if (currentMode != AuthMode.PIN) return PinResult.Disabled
            val now = clock()
            val attempt = attempts[clientIp]
            if (attempt != null && attempt.lockedUntil > now) {
                return PinResult.Locked(secondsUntil(attempt.lockedUntil, now))
            }
            if (attempt != null && attempt.lockedUntil > 0L) attempts.remove(clientIp)

            val valid = MessageDigest.isEqual(
                pin.toByteArray(Charsets.UTF_8),
                currentPin.toByteArray(Charsets.UTF_8),
            )
            if (!valid) {
                val failures = (attempt?.failures ?: 0) + 1
                if (failures >= MAX_FAILED_ATTEMPTS) {
                    attempts[clientIp] = PinAttempt(0, now + LOCKOUT_MS)
                    return PinResult.Locked(LOCKOUT_SECONDS)
                }
                attempts[clientIp] = PinAttempt(failures, 0L)
                return PinResult.Invalid
            }

            attempts.remove(clientIp)
            val token = newToken()
            sessions[token] = AuthSession(
                token = token,
                clientLabel = "PIN client",
                clientIp = clientIp,
                createdAt = now,
                lastSeenAt = now,
            )
            publishLocked()
            return PinResult.Success(token)
        }
    }

    fun requestApproval(
        deviceLabel: String,
        clientIp: String,
        userAgent: String,
    ): ApprovalRequestResult {
        synchronized(lock) {
            if (currentMode != AuthMode.APPROVAL) return ApprovalRequestResult.Disabled
            val now = clock()
            val pruned = pruneExpiredRequestsLocked(now)
            if (requests.values.count { it.status == JoinRequestStatus.PENDING } >= MAX_PENDING_REQUESTS) {
                if (pruned) publishLocked()
                return ApprovalRequestResult.TooMany
            }
            val request = JoinRequest(
                id = newToken(),
                deviceLabel = deviceLabel.trim().take(80).ifEmpty { "Browser client" },
                clientIp = clientIp,
                userAgent = userAgent.take(200),
                createdAt = now,
                status = JoinRequestStatus.PENDING,
            )
            requests[request.id] = request
            publishLocked()
            return ApprovalRequestResult.Pending(request.id)
        }
    }

    fun pollApproval(requestId: String): ApprovalPollResult {
        synchronized(lock) {
            val request = requests[requestId] ?: return ApprovalPollResult.Rejected
            val now = clock()
            if (request.status == JoinRequestStatus.PENDING &&
                now - request.createdAt > APPROVAL_TTL_MS
            ) {
                requests[requestId] = request.copy(status = JoinRequestStatus.DENIED)
                publishLocked()
                return ApprovalPollResult.Rejected
            }
            return when (request.status) {
                JoinRequestStatus.PENDING -> ApprovalPollResult.Pending
                JoinRequestStatus.DENIED -> ApprovalPollResult.Rejected
                JoinRequestStatus.APPROVED -> {
                    val token = request.sessionToken
                    if (token == null || !sessions.containsKey(token)) {
                        requests[requestId] = request.copy(
                            status = JoinRequestStatus.DENIED,
                            sessionToken = null,
                        )
                        publishLocked()
                        ApprovalPollResult.Rejected
                    } else {
                        ApprovalPollResult.Approved(token)
                    }
                }
            }
        }
    }

    fun approve(requestId: String): Boolean {
        synchronized(lock) {
            val request = requests[requestId] ?: return false
            if (request.status != JoinRequestStatus.PENDING) return false
            val now = clock()
            if (now - request.createdAt > APPROVAL_TTL_MS) {
                requests[requestId] = request.copy(status = JoinRequestStatus.DENIED)
                publishLocked()
                return false
            }
            val token = newToken()
            sessions[token] = AuthSession(
                token = token,
                clientLabel = request.deviceLabel,
                clientIp = request.clientIp,
                createdAt = now,
                lastSeenAt = now,
            )
            requests[requestId] = request.copy(
                status = JoinRequestStatus.APPROVED,
                sessionToken = token,
            )
            publishLocked()
            return true
        }
    }

    fun deny(requestId: String): Boolean {
        synchronized(lock) {
            val request = requests[requestId] ?: return false
            if (request.status != JoinRequestStatus.PENDING) return false
            requests[requestId] = request.copy(status = JoinRequestStatus.DENIED)
            publishLocked()
            return true
        }
    }

    /**
     * Creates a session for an in-process feature such as the Shara self-test.
     * This is never reachable over HTTP and is revoked by the caller.
     */
    fun issueLocalSession(clientLabel: String, clientIp: String): AuthSession {
        synchronized(lock) {
            val now = clock()
            val token = newToken()
            val session = AuthSession(
                token = token,
                clientLabel = clientLabel,
                clientIp = clientIp,
                createdAt = now,
                lastSeenAt = now,
            )
            sessions[token] = session
            publishLocked()
            return session
        }
    }

    /**
     * Issues a short-lived token for the QR login URL. The token can log in
     * more than one device until it expires, while only a small number can be
     * outstanding and all are dropped when auth state changes.
     */
    fun issuePairingToken(ttlMs: Long = PAIRING_TTL_MS): PairingTicket {
        synchronized(lock) {
            val now = clock()
            prunePairingTokensLocked(now)
            val token = newToken()
            val ticket = PairingTicket(token = token, expiresAt = now + ttlMs)
            pairingTokens[token] = ticket
            while (pairingTokens.size > MAX_PAIRING_TOKENS) {
                pairingTokens.remove(pairingTokens.keys.first())
            }
            return ticket
        }
    }

    fun consumePairingToken(
        token: String,
        clientIp: String,
        userAgent: String,
    ): PairingResult {
        synchronized(lock) {
            val now = clock()
            prunePairingTokensLocked(now)
            val ticket = pairingTokens[token] ?: return PairingResult.Invalid
            if (ticket.expiresAt <= now) {
                pairingTokens.remove(token)
                return PairingResult.Invalid
            }

            val sessionToken = newToken()
            sessions[sessionToken] = AuthSession(
                token = sessionToken,
                clientLabel = "QR pairing",
                clientIp = clientIp,
                createdAt = now,
                lastSeenAt = now,
            )
            publishLocked()
            return PairingResult.Success(sessionToken)
        }
    }

    fun revokePairingTokens() {
        synchronized(lock) { pairingTokens.clear() }
    }

    fun validateSession(token: String): AuthSession? {
        synchronized(lock) {
            val session = sessions[token] ?: return null
            val now = clock()
            if (now - session.lastSeenAt > SESSION_IDLE_TIMEOUT_MS) {
                sessions.remove(token)
                publishLocked()
                return null
            }
            val refreshed = session.copy(lastSeenAt = now)
            sessions[token] = refreshed
            return refreshed
        }
    }

    fun revokeSession(token: String) {
        synchronized(lock) {
            sessions.remove(token)
            markRequestsForTokenLocked(token)
            publishLocked()
        }
    }

    fun revokeAll() {
        synchronized(lock) {
            revokeAllLocked()
            publishLocked()
        }
    }

    private fun revokeAllLocked() {
        sessions.clear()
        pairingTokens.clear()
        requests.entries.forEach { (id, request) ->
            if (request.status == JoinRequestStatus.APPROVED) {
                requests[id] = request.copy(
                    status = JoinRequestStatus.DENIED,
                    sessionToken = null,
                )
            }
        }
    }

    private fun markRequestsForTokenLocked(token: String) {
        requests.entries.forEach { (id, request) ->
            if (request.sessionToken == token) {
                requests[id] = request.copy(
                    status = JoinRequestStatus.DENIED,
                    sessionToken = null,
                )
            }
        }
    }

    private fun pruneExpiredRequestsLocked(now: Long): Boolean {
        var removed = false
        val iterator = requests.entries.iterator()
        while (iterator.hasNext()) {
            val request = iterator.next().value
            if (request.status == JoinRequestStatus.PENDING &&
                now - request.createdAt > APPROVAL_TTL_MS
            ) {
                iterator.remove()
                removed = true
            }
        }
        return removed
    }

    private fun prunePairingTokensLocked(now: Long) {
        pairingTokens.entries.removeAll { it.value.expiresAt <= now }
    }

    private fun buildSnapshotLocked(): AuthSnapshot = AuthSnapshot(
        mode = currentMode,
        pin = currentPin,
        pendingRequests = requests.values
            .filter { it.status == JoinRequestStatus.PENDING }
            .sortedByDescending { it.createdAt },
        sessions = sessions.values.sortedByDescending { it.createdAt },
    )

    private fun publishLocked() {
        _state.value = buildSnapshotLocked()
    }

    private fun generatePin(): String =
        String.format(Locale.US, "%06d", random.nextInt(1_000_000))

    private fun generateDifferentPin(previous: String): String {
        var next = generatePin()
        while (next == previous) next = generatePin()
        return next
    }

    private fun newToken(): String {
        val bytes = ByteArray(TOKEN_BYTES).also { random.nextBytes(it) }
        return Base64.encodeToString(
            bytes,
            Base64.URL_SAFE or Base64.NO_PADDING or Base64.NO_WRAP,
        )
    }

    private fun secondsUntil(until: Long, now: Long): Int =
        ((until - now + 999L) / 1000L).toInt().coerceAtLeast(1)

    private companion object {
        const val TOKEN_BYTES = 32
        const val MAX_FAILED_ATTEMPTS = 5
        const val LOCKOUT_SECONDS = 60
        const val LOCKOUT_MS = LOCKOUT_SECONDS * 1000L
        const val MAX_PENDING_REQUESTS = 10
        const val APPROVAL_TTL_MS = 5 * 60 * 1000L
        const val PAIRING_TTL_MS = 5 * 60 * 1000L
        const val MAX_PAIRING_TOKENS = 8
        const val SESSION_IDLE_TIMEOUT_MS = 24 * 60 * 60 * 1000L
    }
}
