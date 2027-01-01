package com.m5devs.libreshare.auth

enum class AuthMode {
    PIN,
    APPROVAL,
    OPEN,
}

enum class JoinRequestStatus {
    PENDING,
    APPROVED,
    DENIED,
}

data class AuthSession(
    val token: String,
    val clientLabel: String,
    val clientIp: String,
    val createdAt: Long,
    val lastSeenAt: Long,
)

data class JoinRequest(
    val id: String,
    val deviceLabel: String,
    val clientIp: String,
    val userAgent: String,
    val createdAt: Long,
    val status: JoinRequestStatus,
    val sessionToken: String? = null,
)

data class AuthSnapshot(
    val mode: AuthMode,
    val pin: String,
    val pendingRequests: List<JoinRequest>,
    val sessions: List<AuthSession>,
) {
    val pendingCount: Int
        get() = pendingRequests.count { it.status == JoinRequestStatus.PENDING }

    companion object {
        fun empty(): AuthSnapshot = AuthSnapshot(
            mode = AuthMode.PIN,
            pin = "",
            pendingRequests = emptyList(),
            sessions = emptyList(),
        )
    }
}

sealed interface PinResult {
    data class Success(val token: String) : PinResult
    data object Invalid : PinResult
    data class Locked(val retryAfterSeconds: Int) : PinResult
    data object Disabled : PinResult
}

sealed interface ApprovalRequestResult {
    data class Pending(val requestId: String) : ApprovalRequestResult
    data object TooMany : ApprovalRequestResult
    data object Disabled : ApprovalRequestResult
}

sealed interface ApprovalPollResult {
    data object Pending : ApprovalPollResult
    data class Approved(val token: String) : ApprovalPollResult
    data object Rejected : ApprovalPollResult
}

data class PairingTicket(
    val token: String,
    val expiresAt: Long,
)

sealed interface PairingResult {
    data class Success(val sessionToken: String) : PairingResult
    data object Invalid : PairingResult
}
