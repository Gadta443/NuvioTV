package com.nuvio.tv.core.auth

internal fun isInvalidRemoteSessionResponse(
    statusCode: Int?,
    message: String
): Boolean {
    if (statusCode == 401) return true
    val normalizedMessage = message.lowercase()
    return INVALID_REMOTE_SESSION_MARKERS.any(normalizedMessage::contains)
}

private val INVALID_REMOTE_SESSION_MARKERS = listOf(
    "session not found",
    "session_not_found",
    "invalid session",
    "invalid token",
    "invalid jwt",
    "jwt expired",
    "user not found",
    "user does not exist"
)

internal fun Throwable.isJwtExpiredAuthError(): Boolean {
    var current: Throwable? = this
    while (current != null) {
        if (current.message.isJwtExpiredMessage()) return true
        current = current.cause
    }
    return false
}

// Self-hosted GoTrue words an expired access token as
// "invalid JWT: ... token has invalid claims: token is expired" (403 bad_jwt).
// It must count as expired (refresh) before the "invalid jwt" marker signs the user out.
internal fun String?.isJwtExpiredMessage(): Boolean =
    this != null && (contains("jwt expired", ignoreCase = true) || contains("token is expired", ignoreCase = true))
