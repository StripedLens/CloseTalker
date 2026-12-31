package com.closetalker.core.identity

import com.closetalker.core.crypto.CryptoEncoding
import com.closetalker.core.crypto.Ed25519
import com.closetalker.core.crypto.Sha256
import com.closetalker.core.crypto.X25519

/**
 * Public-only cryptographic material for the local device identity.
 * Private keys are never held in this model or exposed outside [DeviceKeyStorage].
 */
data class DevicePublicKeys(
    val ed25519PublicKey: ByteArray,
    val x25519PublicKey: ByteArray,
    val hardwareBacked: Boolean,
) {
    init {
        require(ed25519PublicKey.size == Ed25519.PUBLIC_KEY_SIZE_BYTES) {
            "ed25519PublicKey must be 32 bytes"
        }
        require(x25519PublicKey.size == X25519.KEY_SIZE_BYTES) {
            "x25519PublicKey must be 32 bytes"
        }
    }

    val ed25519PublicKeyHex: String
        get() = CryptoEncoding.toHex(ed25519PublicKey)

    val x25519PublicKeyHex: String
        get() = CryptoEncoding.toHex(x25519PublicKey)

    /**
     * Stable SHA-256 fingerprint derived deterministically from both public keys.
     */
    val fingerprint: String
        get() {
            val combined = ByteArray(ed25519PublicKey.size + x25519PublicKey.size)
            ed25519PublicKey.copyInto(combined, destinationOffset = 0)
            x25519PublicKey.copyInto(combined, destinationOffset = ed25519PublicKey.size)
            val digest = Sha256.digest(combined)
            return "SHA256:${CryptoEncoding.toHex(digest.copyOfRange(0, 16)).uppercase()}"
        }

    /**
     * Stable local device identifier derived deterministically from the public keys.
     */
    val deviceId: String
        get() {
            val combined = ByteArray(ed25519PublicKey.size + x25519PublicKey.size)
            ed25519PublicKey.copyInto(combined, destinationOffset = 0)
            x25519PublicKey.copyInto(combined, destinationOffset = ed25519PublicKey.size)
            val digest = Sha256.digest(combined)
            return "ct-${CryptoEncoding.toHex(digest.copyOfRange(0, 12))}"
        }

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is DevicePublicKeys) return false
        return ed25519PublicKey.contentEquals(other.ed25519PublicKey) &&
            x25519PublicKey.contentEquals(other.x25519PublicKey) &&
            hardwareBacked == other.hardwareBacked
    }

    override fun hashCode(): Int {
        var result = ed25519PublicKey.contentHashCode()
        result = 31 * result + x25519PublicKey.contentHashCode()
        result = 31 * result + hardwareBacked.hashCode()
        return result
    }

    override fun toString(): String =
        "DevicePublicKeys(deviceId=$deviceId, fingerprint=$fingerprint, hardwareBacked=$hardwareBacked)"
}

/**
 * Platform-backed secure key storage contract.
 * Implementations persist private Ed25519 signing keys and X25519 key-agreement keys inside
 * Android Keystore (Android) or iOS Keychain (iOS) without ever exposing raw private key material
 * to UI layers, logs, crash reports, or cloud backups.
 */
interface DeviceKeyStorage {
    fun loadPublicKeys(): DevicePublicKeys?
    fun getOrCreateKeyPairs(): DevicePublicKeys
    fun signWithEd25519(message: ByteArray): ByteArray
    fun agreeX25519(peerPublicKey: ByteArray): ByteArray
    fun deleteKeys()
    fun hasKeys(): Boolean = loadPublicKeys() != null
    fun isHardwareBacked(): Boolean = loadPublicKeys()?.hardwareBacked ?: false
}

/**
 * In-memory implementation of [DeviceKeyStorage] for deterministic offline unit testing
 * and contract verification. Private seeds stay encapsulated inside this instance and are
 * zeroed upon [deleteKeys].
 */
class InMemoryDeviceKeyStorage(
    private val hardwareBackedFlag: Boolean = false,
) : DeviceKeyStorage {
    private var ed25519Seed: ByteArray? = null
    private var x25519Private: ByteArray? = null
    private var cachedPublicKeys: DevicePublicKeys? = null

    override fun loadPublicKeys(): DevicePublicKeys? = cachedPublicKeys

    override fun getOrCreateKeyPairs(): DevicePublicKeys {
        cachedPublicKeys?.let { return it }
        val newEdSeed = Ed25519.generateSeed()
        val newXPriv = X25519.generatePrivateKey()
        val edPub = Ed25519.publicFromSeed(newEdSeed)
        val xPub = X25519.publicFromPrivate(newXPriv)
        ed25519Seed = newEdSeed
        x25519Private = newXPriv
        return DevicePublicKeys(
            ed25519PublicKey = edPub,
            x25519PublicKey = xPub,
            hardwareBacked = hardwareBackedFlag,
        ).also { cachedPublicKeys = it }
    }

    override fun signWithEd25519(message: ByteArray): ByteArray {
        val seed = checkNotNull(ed25519Seed) { "No Ed25519 keypair initialized" }
        return Ed25519.sign(seed, message)
    }

    override fun agreeX25519(peerPublicKey: ByteArray): ByteArray {
        val priv = checkNotNull(x25519Private) { "No X25519 keypair initialized" }
        return X25519.sharedSecret(priv, peerPublicKey)
    }

    override fun deleteKeys() {
        ed25519Seed?.fill(0)
        x25519Private?.fill(0)
        ed25519Seed = null
        x25519Private = null
        cachedPublicKeys = null
    }

    override fun isHardwareBacked(): Boolean = hardwareBackedFlag
}
