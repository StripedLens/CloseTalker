package com.closetalker.core.crypto

/**
 * Platform-backed secure storage contract for the local device's static NIST P-256 identity key
 * used by Noise Protocol (`Noise_XX` and `Noise_IK`) handshakes.
 *
 * Implementations keep the static P-256 private key inside hardware-backed/non-exportable
 * platform storage (AndroidKeyStore on Android, iOS Keychain `ThisDeviceOnly` on iOS) so the
 * private scalar never leaves secure storage in plaintext and is never logged.
 */
interface NoiseIdentityKeyStorage {
    /**
     * Loads the canonical 65-byte uncompressed SEC1 P-256 public key if already initialized,
     * or returns null if no static key exists yet.
     */
    fun loadStaticPublicKey(): ByteArray?

    /**
     * Returns the existing canonical 65-byte uncompressed SEC1 P-256 public key, or generates
     * and persists a new P-256 identity keypair inside platform secure storage.
     */
    fun getOrCreateStaticPublicKey(): ByteArray

    /**
     * Performs P-256 ECDH with the stored static private key and a peer's canonical 65-byte
     * uncompressed SEC1 P-256 public key, returning the 32-byte big-endian X-coordinate.
     */
    fun agreeStaticP256(peerPublicKey: ByteArray): ByteArray

    /**
     * Permanently deletes the stored static P-256 identity keypair.
     */
    fun deleteStaticKey()

    fun isHardwareBacked(): Boolean
}

/**
 * In-memory [NoiseIdentityKeyStorage] for deterministic offline unit tests and contract verification.
 * Encapsulates the private scalar and zeroes it on [deleteStaticKey].
 */
class InMemoryNoiseKeyStorage(
    private val hardwareBackedFlag: Boolean = false,
    initialPrivateKey: ByteArray? = null,
) : NoiseIdentityKeyStorage {
    private var keyPair: P256KeyPair? = initialPrivateKey?.let { priv ->
        val copy = priv.copyOf()
        P256KeyPair(
            privateKey = copy,
            publicKey = PlatformCrypto.p256PublicKeyFromPrivate(copy),
        )
    }

    override fun loadStaticPublicKey(): ByteArray? = keyPair?.publicKey?.copyOf()

    override fun getOrCreateStaticPublicKey(): ByteArray {
        val current = keyPair ?: PlatformCrypto.generateP256KeyPair().also { keyPair = it }
        return current.publicKey.copyOf()
    }

    override fun agreeStaticP256(peerPublicKey: ByteArray): ByteArray {
        val current = keyPair ?: throw NoiseProtocolException("Static P-256 identity key not initialized")
        return PlatformCrypto.p256Ecdh(current.privateKey, peerPublicKey)
    }

    override fun deleteStaticKey() {
        keyPair?.zeroize()
        keyPair = null
    }

    override fun isHardwareBacked(): Boolean = hardwareBackedFlag
}
