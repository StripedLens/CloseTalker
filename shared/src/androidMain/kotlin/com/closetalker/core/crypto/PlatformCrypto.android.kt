package com.closetalker.core.crypto

import java.math.BigInteger
import java.security.AlgorithmParameters
import java.security.GeneralSecurityException
import java.security.KeyFactory
import java.security.KeyPairGenerator
import java.security.MessageDigest
import java.security.SecureRandom
import java.security.interfaces.ECPrivateKey
import java.security.interfaces.ECPublicKey
import java.security.spec.ECGenParameterSpec
import java.security.spec.ECParameterSpec
import java.security.spec.ECPoint
import java.security.spec.ECPrivateKeySpec
import java.security.spec.ECPublicKeySpec
import javax.crypto.Cipher
import javax.crypto.KeyAgreement
import javax.crypto.Mac
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

actual object PlatformCrypto {
    private val secureRandom = SecureRandom()

    // NIST P-256 (secp256r1) domain parameters
    internal val P256_P = BigInteger("ffffffff00000001000000000000000000000000ffffffffffffffffffffffff", 16)
    internal val P256_A = BigInteger("ffffffff00000001000000000000000000000000fffffffffffffffffffffffc", 16)
    internal val P256_B = BigInteger("5ac635d8aa3a93e7b3ebbd55769886bc651d06b0cc53b0f63bce3c3e27d2604b", 16)
    internal val P256_N = BigInteger("ffffffff00000000ffffffffffffffffbce6faada7179e84f3b9cac2fc632551", 16)
    private val P256_GX = BigInteger("6b17d1f2e12c4247f8bce6e563a440f277037d812deb33a0f4a13945d898c296", 16)
    private val P256_GY = BigInteger("4fe342e2fe1a7f9b8ee7eb4a7c0f9e162bce33576b315ececbb6406837bf51f5", 16)
    private val THREE = BigInteger.valueOf(3L)

    internal val p256ParameterSpec: ECParameterSpec by lazy {
        val params = AlgorithmParameters.getInstance("EC")
        params.init(ECGenParameterSpec("secp256r1"))
        params.getParameterSpec(ECParameterSpec::class.java)
    }

    actual fun sha256(data: ByteArray): ByteArray {
        val md = MessageDigest.getInstance("SHA-256")
        return md.digest(data)
    }

    actual fun hmacSha256(key: ByteArray, data: ByteArray): ByteArray {
        val mac = Mac.getInstance("HmacSHA256")
        // JCA SecretKeySpec rejects zero-length keys; RFC 2104 pads a 0-byte key to 64 zero bytes,
        // which is equivalent to a 1-byte zero key.
        val effectiveKey = if (key.isEmpty()) ByteArray(1) else key
        mac.init(SecretKeySpec(effectiveKey, "HmacSHA256"))
        return mac.doFinal(data)
    }

    actual fun aes256GcmEncrypt(
        key: ByteArray,
        nonce12: ByteArray,
        associatedData: ByteArray,
        plaintext: ByteArray,
    ): ByteArray {
        require(key.size == NoiseCryptoHelpers.AES_KEY_SIZE) { "AES-256 key must be 32 bytes" }
        require(nonce12.size == NoiseCryptoHelpers.AES_GCM_NONCE_SIZE) { "AES-GCM nonce must be 12 bytes" }
        try {
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            val keySpec = SecretKeySpec(key, "AES")
            val gcmSpec = GCMParameterSpec(NoiseCryptoHelpers.AES_GCM_TAG_SIZE * 8, nonce12)
            cipher.init(Cipher.ENCRYPT_MODE, keySpec, gcmSpec)
            if (associatedData.isNotEmpty()) {
                cipher.updateAAD(associatedData)
            }
            return cipher.doFinal(plaintext)
        } catch (e: GeneralSecurityException) {
            throw NoiseCryptoException("AES-256-GCM encryption failed", e)
        }
    }

    actual fun aes256GcmDecrypt(
        key: ByteArray,
        nonce12: ByteArray,
        associatedData: ByteArray,
        ciphertextAndTag: ByteArray,
    ): ByteArray {
        require(key.size == NoiseCryptoHelpers.AES_KEY_SIZE) { "AES-256 key must be 32 bytes" }
        require(nonce12.size == NoiseCryptoHelpers.AES_GCM_NONCE_SIZE) { "AES-GCM nonce must be 12 bytes" }
        if (ciphertextAndTag.size < NoiseCryptoHelpers.AES_GCM_TAG_SIZE) {
            throw NoiseAuthenticationException("Ciphertext shorter than AES-GCM authentication tag")
        }
        try {
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            val keySpec = SecretKeySpec(key, "AES")
            val gcmSpec = GCMParameterSpec(NoiseCryptoHelpers.AES_GCM_TAG_SIZE * 8, nonce12)
            cipher.init(Cipher.DECRYPT_MODE, keySpec, gcmSpec)
            if (associatedData.isNotEmpty()) {
                cipher.updateAAD(associatedData)
            }
            return cipher.doFinal(ciphertextAndTag)
        } catch (e: GeneralSecurityException) {
            throw NoiseAuthenticationException("AES-256-GCM authentication failed", e)
        }
    }

    actual fun generateP256KeyPair(): P256KeyPair {
        val generator = KeyPairGenerator.getInstance("EC")
        generator.initialize(ECGenParameterSpec("secp256r1"), secureRandom)
        val kp = generator.generateKeyPair()
        val priv = kp.private as ECPrivateKey
        val pub = kp.public as ECPublicKey
        val privBytes = toFixedUnsignedBytes(priv.s, P256KeyPair.P256_PRIVATE_KEY_SIZE)
        val pubBytes = encodeUncompressedSec1(pub.w.affineX, pub.w.affineY)
        return P256KeyPair(privateKey = privBytes, publicKey = pubBytes)
    }

    actual fun p256PublicKeyFromPrivate(privateKey: ByteArray): ByteArray {
        require(privateKey.size == P256KeyPair.P256_PRIVATE_KEY_SIZE) {
            "P-256 private key must be 32 bytes"
        }
        val d = BigInteger(1, privateKey)
        require(d >= BigInteger.ONE && d < P256_N) { "P-256 private scalar out of range" }
        val point = scalarMultiply(d, P256_GX, P256_GY)
            ?: throw NoiseCryptoException("Invalid P-256 scalar multiplication result")
        return encodeUncompressedSec1(point.first, point.second)
    }

    actual fun p256Ecdh(privateKey: ByteArray, peerPublicKey: ByteArray): ByteArray {
        require(privateKey.size == P256KeyPair.P256_PRIVATE_KEY_SIZE) {
            "P-256 private key must be 32 bytes"
        }
        if (!validateP256PublicKey(peerPublicKey)) {
            throw NoiseAuthenticationException("Invalid peer P-256 public key")
        }
        val d = BigInteger(1, privateKey)
        require(d >= BigInteger.ONE && d < P256_N) { "P-256 private scalar out of range" }
        try {
            val keyFactory = KeyFactory.getInstance("EC")
            val ecPrivate = keyFactory.generatePrivate(ECPrivateKeySpec(d, p256ParameterSpec))
            val ecPublic = decodeUncompressedSec1ToPublicKey(peerPublicKey)
            val agreement = KeyAgreement.getInstance("ECDH")
            agreement.init(ecPrivate)
            agreement.doPhase(ecPublic, true)
            val secret = normalizeSharedSecret(agreement.generateSecret())
            if (NoiseCryptoHelpers.isAllZero(secret)) {
                throw NoiseAuthenticationException("ECDH produced all-zero shared secret")
            }
            return secret
        } catch (e: NoiseCryptoException) {
            throw e
        } catch (e: GeneralSecurityException) {
            throw NoiseCryptoException("P-256 ECDH key agreement failed", e)
        }
    }

    actual fun validateP256PublicKey(publicKey: ByteArray): Boolean {
        if (publicKey.size != P256KeyPair.P256_PUBLIC_KEY_SIZE) return false
        if (publicKey[0] != P256KeyPair.SEC1_UNCOMPRESSED_PREFIX) return false
        val x = BigInteger(1, publicKey.copyOfRange(1, 33))
        val y = BigInteger(1, publicKey.copyOfRange(33, 65))
        if (x < BigInteger.ZERO || x >= P256_P || y < BigInteger.ZERO || y >= P256_P) {
            return false
        }
        // Check y^2 ≡ x^3 + a*x + b (mod p)
        val lhs = y.multiply(y).mod(P256_P)
        val rhs = x.pow(3).add(P256_A.multiply(x)).add(P256_B).mod(P256_P)
        return lhs == rhs
    }

    internal fun encodeUncompressedSec1(x: BigInteger, y: BigInteger): ByteArray {
        val out = ByteArray(P256KeyPair.P256_PUBLIC_KEY_SIZE)
        out[0] = P256KeyPair.SEC1_UNCOMPRESSED_PREFIX
        val xBytes = toFixedUnsignedBytes(x, 32)
        val yBytes = toFixedUnsignedBytes(y, 32)
        xBytes.copyInto(out, destinationOffset = 1)
        yBytes.copyInto(out, destinationOffset = 33)
        return out
    }

    internal fun decodeUncompressedSec1ToPublicKey(publicKey: ByteArray): ECPublicKey {
        if (!validateP256PublicKey(publicKey)) {
            throw NoiseAuthenticationException("Invalid P-256 uncompressed SEC1 public key")
        }
        val x = BigInteger(1, publicKey.copyOfRange(1, 33))
        val y = BigInteger(1, publicKey.copyOfRange(33, 65))
        val keyFactory = KeyFactory.getInstance("EC")
        return keyFactory.generatePublic(ECPublicKeySpec(ECPoint(x, y), p256ParameterSpec)) as ECPublicKey
    }

    internal fun normalizeSharedSecret(raw: ByteArray): ByteArray {
        if (raw.size == P256KeyPair.P256_SHARED_SECRET_SIZE) return raw
        return toFixedUnsignedBytes(BigInteger(1, raw), P256KeyPair.P256_SHARED_SECRET_SIZE)
    }

    internal fun toFixedUnsignedBytes(value: BigInteger, length: Int): ByteArray {
        val raw = value.toByteArray()
        val out = ByteArray(length)
        val srcPos = if (raw.size > length) raw.size - length else 0
        val copyLen = minOf(raw.size, length)
        val dstPos = length - copyLen
        raw.copyInto(out, destinationOffset = dstPos, startIndex = srcPos, endIndex = srcPos + copyLen)
        return out
    }

    // Affine point addition & scalar multiplication over NIST P-256 for deterministic public key derivation
    private fun pointAdd(
        p1: Pair<BigInteger, BigInteger>?,
        p2: Pair<BigInteger, BigInteger>?,
    ): Pair<BigInteger, BigInteger>? {
        if (p1 == null) return p2
        if (p2 == null) return p1
        val (x1, y1) = p1
        val (x2, y2) = p2
        if (x1 == x2) {
            if (y1.add(y2).mod(P256_P) == BigInteger.ZERO) return null
            return pointDouble(p1)
        }
        val num = y2.subtract(y1).mod(P256_P)
        val den = x2.subtract(x1).mod(P256_P).modInverse(P256_P)
        val lambda = num.multiply(den).mod(P256_P)
        val x3 = lambda.multiply(lambda).subtract(x1).subtract(x2).mod(P256_P)
        val y3 = lambda.multiply(x1.subtract(x3)).subtract(y1).mod(P256_P)
        return x3 to y3
    }

    private fun pointDouble(p: Pair<BigInteger, BigInteger>?): Pair<BigInteger, BigInteger>? {
        if (p == null) return null
        val (x1, y1) = p
        if (y1 == BigInteger.ZERO) return null
        val num = THREE.multiply(x1.multiply(x1)).add(P256_A).mod(P256_P)
        val den = y1.shiftLeft(1).mod(P256_P).modInverse(P256_P)
        val lambda = num.multiply(den).mod(P256_P)
        val x3 = lambda.multiply(lambda).subtract(x1.shiftLeft(1)).mod(P256_P)
        val y3 = lambda.multiply(x1.subtract(x3)).subtract(y1).mod(P256_P)
        return x3 to y3
    }

    private fun scalarMultiply(
        scalar: BigInteger,
        gx: BigInteger,
        gy: BigInteger,
    ): Pair<BigInteger, BigInteger>? {
        var result: Pair<BigInteger, BigInteger>? = null
        var addend: Pair<BigInteger, BigInteger>? = gx to gy
        val bitLength = scalar.bitLength()
        for (i in 0 until bitLength) {
            if (scalar.testBit(i)) {
                result = pointAdd(result, addend)
            }
            addend = pointDouble(addend)
        }
        return result
    }
}
