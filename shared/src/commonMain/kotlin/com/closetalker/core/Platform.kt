package com.closetalker.core

/**
 * Returns the host platform identifier (e.g., "Android 35" or "iOS 18.0")
 * without making any network or external service calls.
 */
expect fun platformName(): String
