package com.closetalker.core

/**
 * Returns the host platform identifier (e.g., "Android 35" or "iOS 18.0")
 * without making any network or external service calls.
 */
expect fun platformName(): String

/**
 * Returns the current wall-clock time in milliseconds since the Unix epoch.
 */
expect fun currentTimeEpochMs(): Long

/**
 * Generates [size] cryptographically secure random bytes using the host OS CSPRNG.
 */
expect fun secureRandomBytes(size: Int): ByteArray
