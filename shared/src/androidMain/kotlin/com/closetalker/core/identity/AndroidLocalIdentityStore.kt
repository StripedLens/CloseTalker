package com.closetalker.core.identity

import android.content.Context

/**
 * Offline-only Android [LocalIdentityStore] persisting public profile metadata and
 * onboarding completion state in private app SharedPreferences (`allowBackup="false"`).
 */
class AndroidLocalIdentityStore(
    context: Context,
    prefsName: String = DEFAULT_PREFS_NAME,
) : LocalIdentityStore {

    private val prefs = context.applicationContext.getSharedPreferences(prefsName, Context.MODE_PRIVATE)

    override fun getIdentity(): LocalIdentity? {
        val deviceId = prefs.getString(KEY_DEVICE_ID, null)?.takeIf { it.isNotBlank() } ?: return null
        val displayName = prefs.getString(KEY_DISPLAY_NAME, null)?.takeIf { it.isNotBlank() } ?: return null
        val fingerprint = prefs.getString(KEY_FINGERPRINT, null)?.takeIf { it.isNotBlank() } ?: return null
        val createdAt = prefs.getLong(KEY_CREATED_AT, -1L)
        if (createdAt < 0L) return null

        return LocalIdentity(
            deviceId = deviceId,
            displayName = displayName,
            publicKeyFingerprint = fingerprint,
            createdAtEpochMs = createdAt,
            ed25519PublicKeyHex = prefs.getString(KEY_ED25519_PUB_HEX, "").orEmpty(),
            x25519PublicKeyHex = prefs.getString(KEY_X25519_PUB_HEX, "").orEmpty(),
            peerCode = prefs.getString(KEY_PEER_CODE, "").orEmpty(),
            hardwareBacked = prefs.getBoolean(KEY_HARDWARE_BACKED, false),
            onboardingCompleted = prefs.getBoolean(KEY_ONBOARDING_COMPLETED, false),
        )
    }

    override fun saveIdentity(identity: LocalIdentity) {
        prefs.edit()
            .putString(KEY_DEVICE_ID, identity.deviceId)
            .putString(KEY_DISPLAY_NAME, identity.displayName)
            .putString(KEY_FINGERPRINT, identity.publicKeyFingerprint)
            .putLong(KEY_CREATED_AT, identity.createdAtEpochMs)
            .putString(KEY_ED25519_PUB_HEX, identity.ed25519PublicKeyHex)
            .putString(KEY_X25519_PUB_HEX, identity.x25519PublicKeyHex)
            .putString(KEY_PEER_CODE, identity.peerCode)
            .putBoolean(KEY_HARDWARE_BACKED, identity.hardwareBacked)
            .putBoolean(KEY_ONBOARDING_COMPLETED, identity.onboardingCompleted)
            .apply()
    }

    override fun clearIdentity() {
        prefs.edit().clear().apply()
    }

    companion object {
        private const val DEFAULT_PREFS_NAME = "closetalker_local_identity_profile"
        private const val KEY_DEVICE_ID = "device_id"
        private const val KEY_DISPLAY_NAME = "display_name"
        private const val KEY_FINGERPRINT = "public_key_fingerprint"
        private const val KEY_CREATED_AT = "created_at_epoch_ms"
        private const val KEY_ED25519_PUB_HEX = "ed25519_pub_hex"
        private const val KEY_X25519_PUB_HEX = "x25519_pub_hex"
        private const val KEY_PEER_CODE = "peer_code"
        private const val KEY_HARDWARE_BACKED = "hardware_backed"
        private const val KEY_ONBOARDING_COMPLETED = "onboarding_completed"
    }
}
