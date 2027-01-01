package com.closetalker.core

import android.os.Build
import java.security.SecureRandom

private val androidSecureRandom = SecureRandom()

actual fun platformName(): String = "Android (API ${Build.VERSION.SDK_INT})"

actual fun currentTimeEpochMs(): Long = System.currentTimeMillis()

actual fun secureRandomBytes(size: Int): ByteArray {
    require(size >= 0) { "size must be non-negative" }
    return ByteArray(size).also { androidSecureRandom.nextBytes(it) }
}
