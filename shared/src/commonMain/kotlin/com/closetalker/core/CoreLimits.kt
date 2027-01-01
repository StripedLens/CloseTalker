package com.closetalker.core

/**
 * Centralized input validation bounds and in-memory table caps for the CloseTalker shared core.
 * Enforced in commonMain across Android and iOS to protect devices from malformed radio frames,
 * oversized identifiers, invalid signal metrics, and unbounded memory growth.
 */
object CoreLimits {
    /** Maximum allowed payload size in bytes for a single-hop transport frame (64 KiB). */
    const val MAX_PAYLOAD_BYTES: Int = 65_536

    /** Maximum allowed character length for core identifiers (sessionId, peerId, deviceId, etc.). */
    const val MAX_IDENTIFIER_LENGTH: Int = 128

    /** Maximum allowed character length for peer display names. */
    const val MAX_DISPLAY_NAME_LENGTH: Int = 64

    /** Minimum realistic local radio signal strength (RSSI) in dBm. */
    const val MIN_RSSI_DBM: Int = -130

    /** Maximum realistic local radio signal strength (RSSI) in dBm. */
    const val MAX_RSSI_DBM: Int = 20

    /** Maximum number of discovered peers retained in discovery tables before LRU eviction. */
    const val MAX_DISCOVERED_PEERS: Int = 256

    /** Maximum number of concurrent active (CONNECTING/CONNECTED) single-hop sessions. */
    const val MAX_ACTIVE_SESSIONS: Int = 64

    /**
     * Validates that [value] is a non-blank identifier within [MAX_IDENTIFIER_LENGTH]
     * containing only safe printable ASCII identifier characters (alphanumeric, `-`, `_`, `.`, `:`).
     */
    fun requireValidIdentifier(value: String, fieldName: String) {
        require(value.isNotBlank()) { "$fieldName must not be blank" }
        require(value.length <= MAX_IDENTIFIER_LENGTH) {
            "$fieldName length (${value.length}) exceeds maximum of $MAX_IDENTIFIER_LENGTH characters"
        }
        require(value.all(::isAllowedIdentifierChar)) {
            "$fieldName contains disallowed characters; only ASCII letters, digits, '-', '_', '.', and ':' are permitted"
        }
    }

    /**
     * Validates that [value] is a non-blank display name within [MAX_DISPLAY_NAME_LENGTH]
     * and contains no ISO control characters.
     */
    fun requireValidDisplayName(value: String, fieldName: String = "displayName") {
        require(value.isNotBlank()) { "$fieldName must not be blank" }
        require(value.length <= MAX_DISPLAY_NAME_LENGTH) {
            "$fieldName length (${value.length}) exceeds maximum of $MAX_DISPLAY_NAME_LENGTH characters"
        }
        require(value.none { it.isISOControl() }) {
            "$fieldName must not contain control characters"
        }
    }

    private fun isAllowedIdentifierChar(ch: Char): Boolean =
        ch in 'a'..'z' ||
            ch in 'A'..'Z' ||
            ch in '0'..'9' ||
            ch == '-' ||
            ch == '_' ||
            ch == '.' ||
            ch == ':'
}
