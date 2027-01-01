package com.closetalker.core.crypto

/**
 * Base exception for Noise Protocol and OS-native cryptographic failures.
 * Exception messages intentionally omit all key material, shared secrets, and plaintext.
 */
open class NoiseCryptoException(message: String, cause: Throwable? = null) : RuntimeException(message, cause)

/**
 * Thrown when AEAD tag verification, handshake authentication, or peer key pinning fails.
 */
class NoiseAuthenticationException(message: String, cause: Throwable? = null) : NoiseCryptoException(message, cause)

/**
 * Thrown when a duplicate or out-of-order frame counter is detected.
 */
class NoiseReplayException(message: String) : NoiseCryptoException(message)

/**
 * Thrown when Noise handshake or transport state invariants are violated.
 */
class NoiseProtocolException(message: String) : NoiseCryptoException(message)
