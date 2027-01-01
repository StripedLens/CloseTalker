package com.closetalker.core.crypto

/**
 * Canonical NIST P-256 (secp256r1) keypair representation.
 *
 * Wire encoding contract (identical on Android JCA and Apple Security/CryptoKit):
 * - [publicKey]: 65-byte uncompressed SEC1 encoding `0x04 || X (32 bytes BE) || Y (32 bytes BE)`.
 * - [privateKey]: 32-byte unsigned big-endian scalar `d` in `[1, n - 1]`.
 */
class P256KeyPair(
    val privateKey: ByteArray,
    val publicKey: ByteArray,
) {
    init {
        require(privateKey.size == P256_PRIVATE_KEY_SIZE) {
            "P-256 private key must be $P256_PRIVATE_KEY_SIZE bytes"
        }
        require(publicKey.size == P256_PUBLIC_KEY_SIZE && publicKey[0] == SEC1_UNCOMPRESSED_PREFIX) {
            "P-256 public key must be $P256_PUBLIC_KEY_SIZE-byte uncompressed SEC1 (0x04 || X || Y)"
        }
    }

    /**
     * Overwrites the private scalar buffer in place.
     */
    fun zeroize() {
        PlatformCrypto.secureZero(privateKey)
    }

    override fun toString(): String = "P256KeyPair(publicKeyLen=${publicKey.size})"

    companion object {
        const val P256_PRIVATE_KEY_SIZE: Int = 32
        const val P256_PUBLIC_KEY_SIZE: Int = 65
        const val P256_SHARED_SECRET_SIZE: Int = 32
        const val SEC1_UNCOMPRESSED_PREFIX: Byte = 0x04
    }
}

/**
 * Platform-native cryptographic primitives (`P-256` + `AES-256-GCM` + `SHA-256` + `HMAC/HKDF-SHA256`)
 * backed exclusively by OS APIs with zero third-party crypto dependencies:
 * - Android (`minSdk 26`): JCA (`MessageDigest`, `Mac`, `Cipher("AES/GCM/NoPadding")`, `KeyPairGenerator("EC")`, `KeyAgreement("ECDH")`, `SecureRandom`).
 * - iOS (iOS 16+): Apple `Security` (`SecKey*`), `CryptoKit` (`AES.GCM`), and `CommonCrypto` (`CC_SHA256`, `CCHmac`, `CCCrypt`).
 */
expect object PlatformCrypto {
    /**
     * Computes the 32-byte SHA-256 digest of [data].
     */
    fun sha256(data: ByteArray): ByteArray

    /**
     * Computes the 32-byte HMAC-SHA256 of [data] under [key].
     */
    fun hmacSha256(key: ByteArray, data: ByteArray): ByteArray

    /**
     * Encrypts [plaintext] with AES-256-GCM using a 32-byte [key], 12-byte [nonce12],
     * and [associatedData]. Returns `ciphertext || 16-byte authentication tag`.
     */
    fun aes256GcmEncrypt(
        key: ByteArray,
        nonce12: ByteArray,
        associatedData: ByteArray,
        plaintext: ByteArray,
    ): ByteArray

    /**
     * Decrypts and authenticates `ciphertext || 16-byte tag` with AES-256-GCM.
     * Throws [NoiseAuthenticationException] if authentication fails.
     */
    fun aes256GcmDecrypt(
        key: ByteArray,
        nonce12: ByteArray,
        associatedData: ByteArray,
        ciphertextAndTag: ByteArray,
    ): ByteArray

    /**
     * Generates a fresh ephemeral NIST P-256 keypair using the host OS CSPRNG.
     */
    fun generateP256KeyPair(): P256KeyPair

    /**
     * Deterministically derives the canonical 65-byte uncompressed SEC1 P-256 public key
     * (`0x04 || X || Y`) from a 32-byte big-endian private scalar.
     */
    fun p256PublicKeyFromPrivate(privateKey: ByteArray): ByteArray

    /**
     * Performs NIST P-256 ECDH key agreement between a 32-byte private scalar and a canonical
     * 65-byte uncompressed SEC1 peer public key, returning the 32-byte big-endian X-coordinate.
     */
    fun p256Ecdh(privateKey: ByteArray, peerPublicKey: ByteArray): ByteArray

    /**
     * Validates that [publicKey] is a canonical 65-byte uncompressed SEC1 point lying on NIST P-256
     * (and not the point at infinity).
     */
    fun validateP256PublicKey(publicKey: ByteArray): Boolean
}

/**
 * Shared Noise-spec cryptographic helpers built on top of [PlatformCrypto].
 */
object NoiseCryptoHelpers {
    const val AES_KEY_SIZE: Int = 32
    const val AES_GCM_NONCE_SIZE: Int = 12
    const val AES_GCM_TAG_SIZE: Int = 16
    const val HASH_LEN: Int = 32

    /**
     * Noise Protocol Framework Section 4.3 HKDF-SHA256 returning 2 or 3 32-byte outputs.
     */
    fun hkdfSha256(
        chainingKey: ByteArray,
        inputKeyMaterial: ByteArray,
        numOutputs: Int,
    ): List<ByteArray> {
        require(numOutputs == 2 || numOutputs == 3) { "Noise HKDF supports 2 or 3 outputs" }
        val tempKey = PlatformCrypto.hmacSha256(chainingKey, inputKeyMaterial)
        try {
            val output1 = PlatformCrypto.hmacSha256(tempKey, byteArrayOf(0x01))
            val output2Input = ByteArray(output1.size + 1)
            output1.copyInto(output2Input, 0)
            output2Input[output1.size] = 0x02
            val output2 = PlatformCrypto.hmacSha256(tempKey, output2Input)
            secureZero(output2Input)

            if (numOutputs == 2) {
                return listOf(output1, output2)
            }

            val output3Input = ByteArray(output2.size + 1)
            output2.copyInto(output3Input, 0)
            output3Input[output2.size] = 0x03
            val output3 = PlatformCrypto.hmacSha256(tempKey, output3Input)
            secureZero(output3Input)
            return listOf(output1, output2, output3)
        } finally {
            secureZero(tempKey)
        }
    }

    /**
     * Encodes a 64-bit unsigned Noise nonce as the 12-byte AES-GCM IV defined in Noise Section 4.1:
     * 4 zero bytes followed by 8-byte big-endian unsigned integer.
     */
    fun encodeNoiseAesGcmNonce(nonce: ULong): ByteArray {
        val iv = ByteArray(AES_GCM_NONCE_SIZE)
        for (i in 0 until 8) {
            iv[4 + i] = ((nonce shr (56 - i * 8)) and 0xffuL).toByte()
        }
        return iv
    }

    fun secureZero(bytes: ByteArray) {
        bytes.fill(0)
    }

    fun constantTimeEquals(a: ByteArray, b: ByteArray): Boolean {
        if (a.size != b.size) return false
        var diff = 0
        for (i in a.indices) {
            diff = diff or ((a[i].toInt() xor b[i].toInt()) and 0xff)
        }
        return diff == 0
    }

    fun isAllZero(bytes: ByteArray): Boolean {
        var acc = 0
        for (b in bytes) {
            acc = acc or (b.toInt() and 0xff)
        }
        return acc == 0
    }
}

fun PlatformCrypto.secureZero(bytes: ByteArray) = NoiseCryptoHelpers.secureZero(bytes)
fun PlatformCrypto.constantTimeEquals(a: ByteArray, b: ByteArray): Boolean =
    NoiseCryptoHelpers.constantTimeEquals(a, b)
