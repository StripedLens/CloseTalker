package com.closetalker.core.identity

/**
 * Local device identity stored strictly on-device without any remote account or server registration.
 */
data class LocalIdentity(
    val deviceId: String,
    val displayName: String,
    val publicKeyFingerprint: String,
    val createdAtEpochMs: Long,
) {
    init {
        require(deviceId.isNotBlank()) { "deviceId must not be blank" }
        require(displayName.isNotBlank()) { "displayName must not be blank" }
        require(publicKeyFingerprint.isNotBlank()) { "publicKeyFingerprint must not be blank" }
        require(createdAtEpochMs >= 0L) { "createdAtEpochMs must be non-negative" }
    }
}

/**
 * Platform-neutral interface for persisting and loading the local device identity offline.
 */
interface LocalIdentityStore {
    fun getIdentity(): LocalIdentity?
    fun saveIdentity(identity: LocalIdentity)
    fun clearIdentity()
    fun hasIdentity(): Boolean = getIdentity() != null
}

/**
 * In-memory stub implementation of [LocalIdentityStore] suitable for foundation testing
 * and shell bootstrapping before platform-backed encrypted storage is added.
 */
class InMemoryIdentityStore(
    initialIdentity: LocalIdentity? = null,
) : LocalIdentityStore {
    private var current: LocalIdentity? = initialIdentity

    override fun getIdentity(): LocalIdentity? = current

    override fun saveIdentity(identity: LocalIdentity) {
        current = identity
    }

    override fun clearIdentity() {
        current = null
    }
}
