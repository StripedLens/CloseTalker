package com.closetalker.core.crypto

import kotlinx.cinterop.CPointer
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.ObjCObjectVar
import kotlinx.cinterop.UByteVar
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.alloc
import kotlinx.cinterop.convert
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.ptr
import kotlinx.cinterop.reinterpret
import kotlinx.cinterop.usePinned
import kotlinx.cinterop.value
import platform.CoreCrypto.CCCrypt
import platform.CoreCrypto.CCHmac
import platform.CoreCrypto.CC_SHA256
import platform.CoreCrypto.CC_SHA256_DIGEST_LENGTH
import platform.CoreCrypto.kCCAlgorithmAES
import platform.CoreCrypto.kCCEncrypt
import platform.CoreCrypto.kCCHmacAlgSHA256
import platform.CoreCrypto.kCCKeySizeAES256
import platform.CoreCrypto.kCCOptionECBMode
import platform.CoreCrypto.kCCSuccess
import platform.CoreFoundation.CFDataRef
import platform.CoreFoundation.CFDictionaryRef
import platform.CoreFoundation.CFErrorRefVar
import platform.CoreFoundation.CFRelease
import platform.Foundation.CFBridgingRelease
import platform.Foundation.CFBridgingRetain
import platform.Foundation.NSData
import platform.Foundation.NSDictionary
import platform.Foundation.NSNumber
import platform.Foundation.create
import platform.Security.SecKeyCopyExternalRepresentation
import platform.Security.SecKeyCopyKeyExchangeResult
import platform.Security.SecKeyCopyPublicKey
import platform.Security.SecKeyCreateRandomKey
import platform.Security.SecKeyCreateWithData
import platform.Security.SecKeyRef
import platform.Security.kSecAttrKeyClass
import platform.Security.kSecAttrKeyClassPrivate
import platform.Security.kSecAttrKeyClassPublic
import platform.Security.kSecAttrKeySizeInBits
import platform.Security.kSecAttrKeyType
import platform.Security.kSecAttrKeyTypeECSECPrimeRandom
import platform.Security.kSecKeyAlgorithmECDHKeyExchangeStandard
import platform.posix.memcpy
import platform.posix.size_tVar

/**
 * Optional Swift `CryptoKit.AES.GCM` bridge registered by `iosApp` at startup so iOS production
 * builds execute AES-256-GCM directly through Apple's CryptoKit hardware-accelerated API.
 * When not registered (e.g., standalone Kotlin/Native test invocations), [PlatformCrypto] uses
 * Apple's CommonCrypto `CCCrypt(kCCAlgorithmAES, kCCOptionECBMode)` for AES-256 block operations
 * combined with RFC 5116 / NIST SP 800-38D CTR + GHASH.
 */
interface IosAesGcmBridge {
    fun encrypt(
        key: ByteArray,
        nonce12: ByteArray,
        associatedData: ByteArray,
        plaintext: ByteArray,
    ): ByteArray

    fun decrypt(
        key: ByteArray,
        nonce12: ByteArray,
        associatedData: ByteArray,
        ciphertextAndTag: ByteArray,
    ): ByteArray?
}

object IosPlatformCryptoBridge {
    var aesGcmBridge: IosAesGcmBridge? = null
}

@OptIn(ExperimentalForeignApi::class)
actual object PlatformCrypto {

    actual fun sha256(data: ByteArray): ByteArray {
        val out = ByteArray(CC_SHA256_DIGEST_LENGTH)
        out.usePinned { outPinned ->
            if (data.isEmpty()) {
                CC_SHA256(null, 0u, outPinned.addressOf(0).reinterpret())
            } else {
                data.usePinned { inPinned ->
                    CC_SHA256(
                        inPinned.addressOf(0),
                        data.size.convert(),
                        outPinned.addressOf(0).reinterpret(),
                    )
                }
            }
        }
        return out
    }

    actual fun hmacSha256(key: ByteArray, data: ByteArray): ByteArray {
        val out = ByteArray(CC_SHA256_DIGEST_LENGTH)
        out.usePinned { outPinned ->
            val keyBuf = if (key.isEmpty()) ByteArray(1) else key
            val keyLen = key.size
            keyBuf.usePinned { keyPinned ->
                if (data.isEmpty()) {
                    CCHmac(
                        kCCHmacAlgSHA256,
                        keyPinned.addressOf(0),
                        keyLen.convert(),
                        null,
                        0u,
                        outPinned.addressOf(0),
                    )
                } else {
                    data.usePinned { dataPinned ->
                        CCHmac(
                            kCCHmacAlgSHA256,
                            keyPinned.addressOf(0),
                            keyLen.convert(),
                            dataPinned.addressOf(0),
                            data.size.convert(),
                            outPinned.addressOf(0),
                        )
                    }
                }
            }
        }
        return out
    }

    actual fun aes256GcmEncrypt(
        key: ByteArray,
        nonce12: ByteArray,
        associatedData: ByteArray,
        plaintext: ByteArray,
    ): ByteArray {
        require(key.size == NoiseCryptoHelpers.AES_KEY_SIZE) { "AES-256 key must be 32 bytes" }
        require(nonce12.size == NoiseCryptoHelpers.AES_GCM_NONCE_SIZE) { "AES-GCM nonce must be 12 bytes" }
        IosPlatformCryptoBridge.aesGcmBridge?.let { bridge ->
            return bridge.encrypt(key, nonce12, associatedData, plaintext)
        }
        return commonCryptoAes256GcmEncrypt(key, nonce12, associatedData, plaintext)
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
        IosPlatformCryptoBridge.aesGcmBridge?.let { bridge ->
            return bridge.decrypt(key, nonce12, associatedData, ciphertextAndTag)
                ?: throw NoiseAuthenticationException("AES-256-GCM authentication failed")
        }
        return commonCryptoAes256GcmDecrypt(key, nonce12, associatedData, ciphertextAndTag)
    }

    actual fun generateP256KeyPair(): P256KeyPair {
        val attrs = mapOf<Any?, Any?>(
            kSecAttrKeyType to kSecAttrKeyTypeECSECPrimeRandom,
            kSecAttrKeySizeInBits to NSNumber(256),
        )
        val attrsRef = CFBridgingRetain(attrs as NSDictionary)
        try {
            val privKey = memScoped {
                val err = alloc<CFErrorRefVar>()
                SecKeyCreateRandomKey(attrsRef as CFDictionaryRef, err.ptr)
                    ?: throw NoiseCryptoException("SecKeyCreateRandomKey failed for P-256")
            }
            try {
                // Apple SecKeyCopyExternalRepresentation for EC private key returns 97 bytes:
                // 0x04 || X (32B) || Y (32B) || K (32B private scalar)
                val rawPriv = copyExternalRepresentation(privKey)
                try {
                    if (rawPriv.size != 97 || rawPriv[0] != P256KeyPair.SEC1_UNCOMPRESSED_PREFIX) {
                        throw NoiseCryptoException("Unexpected Apple P-256 external key representation")
                    }
                    val pubBytes = rawPriv.copyOfRange(0, 65)
                    val privBytes = rawPriv.copyOfRange(65, 97)
                    return P256KeyPair(privateKey = privBytes, publicKey = pubBytes)
                } finally {
                    NoiseCryptoHelpers.secureZero(rawPriv)
                }
            } finally {
                CFRelease(privKey)
            }
        } finally {
            CFRelease(attrsRef)
        }
    }

    actual fun p256PublicKeyFromPrivate(privateKey: ByteArray): ByteArray {
        require(privateKey.size == P256KeyPair.P256_PRIVATE_KEY_SIZE) {
            "P-256 private key must be 32 bytes"
        }
        // Build a SecKey from scalar? Apple SecKeyCreateWithData for EC private keys expects
        // X9.63 (0x04 || X || Y || K), so derive X||Y via Security framework or NIST P-256 math.
        // We compute Q = d * G in pure P-256 modular arithmetic for deterministic test vectors,
        // and verify it imports cleanly into Apple Security SecKeyCreateWithData.
        val pub = IosP256ScalarMath.publicKeyFromPrivate(privateKey)
        if (!validateP256PublicKey(pub)) {
            throw NoiseCryptoException("Derived P-256 public key failed Apple Security validation")
        }
        return pub
    }

    actual fun p256Ecdh(privateKey: ByteArray, peerPublicKey: ByteArray): ByteArray {
        require(privateKey.size == P256KeyPair.P256_PRIVATE_KEY_SIZE) {
            "P-256 private key must be 32 bytes"
        }
        if (!validateP256PublicKey(peerPublicKey)) {
            throw NoiseAuthenticationException("Invalid peer P-256 public key")
        }
        val selfPub = p256PublicKeyFromPrivate(privateKey)
        val x963Private = ByteArray(97)
        selfPub.copyInto(x963Private, 0)
        privateKey.copyInto(x963Private, 65)

        try {
            val privKeyRef = createSecKeyFromData(x963Private, isPrivate = true)
            try {
                val peerPubRef = createSecKeyFromData(peerPublicKey, isPrivate = false)
                try {
                    return performSecKeyEcdh(privKeyRef, peerPubRef)
                } finally {
                    CFRelease(peerPubRef)
                }
            } finally {
                CFRelease(privKeyRef)
            }
        } finally {
            NoiseCryptoHelpers.secureZero(x963Private)
        }
    }

    actual fun validateP256PublicKey(publicKey: ByteArray): Boolean {
        if (publicKey.size != P256KeyPair.P256_PUBLIC_KEY_SIZE) return false
        if (publicKey[0] != P256KeyPair.SEC1_UNCOMPRESSED_PREFIX) return false
        return runCatching {
            val keyRef = createSecKeyFromData(publicKey, isPrivate = false)
            CFRelease(keyRef)
            true
        }.getOrDefault(false)
    }

    internal fun createSecKeyFromData(bytes: ByteArray, isPrivate: Boolean): SecKeyRef {
        val nsData = bytes.toNSData()
        val attrs = mapOf<Any?, Any?>(
            kSecAttrKeyType to kSecAttrKeyTypeECSECPrimeRandom,
            kSecAttrKeyClass to if (isPrivate) kSecAttrKeyClassPrivate else kSecAttrKeyClassPublic,
            kSecAttrKeySizeInBits to NSNumber(256),
        )
        val dataRef = CFBridgingRetain(nsData)
        val attrsRef = CFBridgingRetain(attrs as NSDictionary)
        try {
            return memScoped {
                val err = alloc<CFErrorRefVar>()
                SecKeyCreateWithData(
                    dataRef as CFDataRef,
                    attrsRef as CFDictionaryRef,
                    err.ptr,
                ) ?: throw NoiseAuthenticationException("SecKeyCreateWithData failed for P-256 key")
            }
        } finally {
            CFRelease(dataRef)
            CFRelease(attrsRef)
        }
    }

    internal fun copyExternalRepresentation(key: SecKeyRef): ByteArray {
        val cfData = memScoped {
            val err = alloc<CFErrorRefVar>()
            SecKeyCopyExternalRepresentation(key, err.ptr)
                ?: throw NoiseCryptoException("SecKeyCopyExternalRepresentation failed")
        }
        val nsData = CFBridgingRelease(cfData) as NSData
        return nsData.toByteArray()
    }

    internal fun performSecKeyEcdh(privateKey: SecKeyRef, peerPublicKey: SecKeyRef): ByteArray {
        val params = emptyMap<Any?, Any?>()
        val paramsRef = CFBridgingRetain(params as NSDictionary)
        try {
            val cfSecret = memScoped {
                val err = alloc<CFErrorRefVar>()
                SecKeyCopyKeyExchangeResult(
                    privateKey,
                    kSecKeyAlgorithmECDHKeyExchangeStandard,
                    peerPublicKey,
                    paramsRef as CFDictionaryRef,
                    err.ptr,
                ) ?: throw NoiseCryptoException("SecKeyCopyKeyExchangeResult failed")
            }
            val secret = (CFBridgingRelease(cfSecret) as NSData).toByteArray()
            if (secret.size != P256KeyPair.P256_SHARED_SECRET_SIZE || NoiseCryptoHelpers.isAllZero(secret)) {
                NoiseCryptoHelpers.secureZero(secret)
                throw NoiseAuthenticationException("ECDH produced invalid shared secret")
            }
            return secret
        } finally {
            CFRelease(paramsRef)
        }
    }

    internal fun ByteArray.toNSData(): NSData {
        if (isEmpty()) return NSData()
        return usePinned { pinned ->
            NSData.create(bytes = pinned.addressOf(0), length = size.convert())
        }
    }

    internal fun NSData.toByteArray(): ByteArray {
        val len = length.toInt()
        if (len == 0) return ByteArray(0)
        val out = ByteArray(len)
        out.usePinned { pinned ->
            memcpy(pinned.addressOf(0), bytes, len.convert())
        }
        return out
    }

    // --- CommonCrypto AES-256-ECB + NIST SP 800-38D GCM fallback when CryptoKit bridge is absent ---

    private fun aes256EcbBlock(key: ByteArray, block16: ByteArray): ByteArray {
        val out = ByteArray(16)
        memScoped {
            val moved = alloc<size_tVar>()
            val status = key.usePinned { kPin ->
                block16.usePinned { inPin ->
                    out.usePinned { outPin ->
                        CCCrypt(
                            kCCEncrypt,
                            kCCAlgorithmAES,
                            kCCOptionECBMode,
                            kPin.addressOf(0),
                            kCCKeySizeAES256.convert(),
                            null,
                            inPin.addressOf(0),
                            16u,
                            outPin.addressOf(0),
                            16u,
                            moved.ptr,
                        )
                    }
                }
            }
            if (status != kCCSuccess) {
                throw NoiseCryptoException("CommonCrypto AES-256 block encryption failed")
            }
        }
        return out
    }

    private fun commonCryptoAes256GcmEncrypt(
        key: ByteArray,
        nonce12: ByteArray,
        ad: ByteArray,
        plaintext: ByteArray,
    ): ByteArray {
        val h = aes256EcbBlock(key, ByteArray(16))
        val j0 = ByteArray(16)
        nonce12.copyInto(j0, 0)
        j0[15] = 1

        val ciphertext = gctr(key, inc32(j0), plaintext)
        val s = ghash(h, ad, ciphertext)
        val tagMask = aes256EcbBlock(key, j0)
        val tag = ByteArray(16) { i -> (s[i].toInt() xor tagMask[i].toInt()).toByte() }
        NoiseCryptoHelpers.secureZero(h)
        NoiseCryptoHelpers.secureZero(tagMask)

        val out = ByteArray(ciphertext.size + 16)
        ciphertext.copyInto(out, 0)
        tag.copyInto(out, ciphertext.size)
        return out
    }

    private fun commonCryptoAes256GcmDecrypt(
        key: ByteArray,
        nonce12: ByteArray,
        ad: ByteArray,
        ciphertextAndTag: ByteArray,
    ): ByteArray {
        val ctLen = ciphertextAndTag.size - 16
        val ciphertext = ciphertextAndTag.copyOfRange(0, ctLen)
        val providedTag = ciphertextAndTag.copyOfRange(ctLen, ciphertextAndTag.size)

        val h = aes256EcbBlock(key, ByteArray(16))
        val j0 = ByteArray(16)
        nonce12.copyInto(j0, 0)
        j0[15] = 1

        val s = ghash(h, ad, ciphertext)
        val tagMask = aes256EcbBlock(key, j0)
        val expectedTag = ByteArray(16) { i -> (s[i].toInt() xor tagMask[i].toInt()).toByte() }
        NoiseCryptoHelpers.secureZero(h)
        NoiseCryptoHelpers.secureZero(tagMask)

        if (!NoiseCryptoHelpers.constantTimeEquals(expectedTag, providedTag)) {
            throw NoiseAuthenticationException("AES-256-GCM authentication failed")
        }
        return gctr(key, inc32(j0), ciphertext)
    }

    private fun inc32(block: ByteArray): ByteArray {
        val next = block.copyOf()
        var carry = 1
        for (i in 15 downTo 12) {
            val sum = (next[i].toInt() and 0xff) + carry
            next[i] = (sum and 0xff).toByte()
            carry = sum ushr 8
        }
        return next
    }

    private fun gctr(key: ByteArray, icb: ByteArray, input: ByteArray): ByteArray {
        if (input.isEmpty()) return ByteArray(0)
        val out = ByteArray(input.size)
        var cb = icb
        var offset = 0
        while (offset < input.size) {
            val keystream = aes256EcbBlock(key, cb)
            val chunk = minOf(16, input.size - offset)
            for (i in 0 until chunk) {
                out[offset + i] = (input[offset + i].toInt() xor keystream[i].toInt()).toByte()
            }
            cb = inc32(cb)
            offset += chunk
        }
        return out
    }

    private fun ghash(h: ByteArray, ad: ByteArray, ct: ByteArray): ByteArray {
        var y = ByteArray(16)
        fun feedPadded(data: ByteArray) {
            var offset = 0
            while (offset < data.size) {
                val block = ByteArray(16)
                val len = minOf(16, data.size - offset)
                data.copyInto(block, 0, offset, offset + len)
                for (i in 0 until 16) y[i] = (y[i].toInt() xor block[i].toInt()).toByte()
                y = gf128Mul(y, h)
                offset += 16
            }
        }
        feedPadded(ad)
        feedPadded(ct)
        val lenBlock = ByteArray(16)
        val adBits = ad.size.toLong() * 8L
        val ctBits = ct.size.toLong() * 8L
        for (i in 0 until 8) {
            lenBlock[i] = ((adBits ushr (56 - i * 8)) and 0xffL).toByte()
            lenBlock[8 + i] = ((ctBits ushr (56 - i * 8)) and 0xffL).toByte()
        }
        for (i in 0 until 16) y[i] = (y[i].toInt() xor lenBlock[i].toInt()).toByte()
        return gf128Mul(y, h)
    }

    private fun gf128Mul(x: ByteArray, y: ByteArray): ByteArray {
        val z = ByteArray(16)
        val v = y.copyOf()
        for (i in 0 until 128) {
            val bit = ((x[i ushr 3].toInt() ushr (7 - (i and 7))) and 1) != 0
            if (bit) {
                for (j in 0 until 16) z[j] = (z[j].toInt() xor v[j].toInt()).toByte()
            }
            val lsb = (v[15].toInt() and 1) != 0
            for (j in 15 downTo 1) {
                v[j] = (((v[j].toInt() and 0xff) ushr 1) or ((v[j - 1].toInt() and 1) shl 7)).toByte()
            }
            v[0] = ((v[0].toInt() and 0xff) ushr 1).toByte()
            if (lsb) {
                v[0] = (v[0].toInt() xor 0xe1).toByte()
            }
        }
        return z
    }
}

/**
 * Minimal NIST P-256 base-point scalar multiplication for deterministic test vectors on iOS
 * (where Apple's `SecKeyCreateWithData` requires X9.63 `0x04 || X || Y || K`).
 */
internal object IosP256ScalarMath {
    private val P = uint256FromHex("ffffffff00000001000000000000000000000000ffffffffffffffffffffffff")
    private val A = uint256FromHex("ffffffff00000001000000000000000000000000fffffffffffffffffffffffc")
    private val GX = uint256FromHex("6b17d1f2e12c4247f8bce6e563a440f277037d812deb33a0f4a13945d898c296")
    private val GY = uint256FromHex("4fe342e2fe1a7f9b8ee7eb4a7c0f9e162bce33576b315ececbb6406837bf51f5")
    private val P_MINUS_2 = uint256FromHex("ffffffff00000001000000000000000000000000fffffffffffffffffffffffd")

    fun publicKeyFromPrivate(privateKey: ByteArray): ByteArray {
        var rx: LongArray? = null
        var ry: LongArray? = null
        var ax: LongArray? = GX.copyOf()
        var ay: LongArray? = GY.copyOf()

        for (byteIdx in 31 downTo 0) {
            val b = privateKey[byteIdx].toInt() and 0xff
            for (bit in 0 until 8) {
                if (((b ushr bit) and 1) != 0) {
                    val sum = pointAdd(rx, ry, ax, ay)
                    rx = sum?.first
                    ry = sum?.second
                }
                val dbl = pointDouble(ax, ay)
                ax = dbl?.first
                ay = dbl?.second
            }
        }
        val x = rx ?: throw NoiseCryptoException("Invalid P-256 scalar")
        val y = ry ?: throw NoiseCryptoException("Invalid P-256 scalar")
        val out = ByteArray(65)
        out[0] = P256KeyPair.SEC1_UNCOMPRESSED_PREFIX
        toBytes32(x).copyInto(out, 1)
        toBytes32(y).copyInto(out, 33)
        return out
    }

    private fun pointAdd(
        x1: LongArray?,
        y1: LongArray?,
        x2: LongArray?,
        y2: LongArray?,
    ): Pair<LongArray, LongArray>? {
        if (x1 == null || y1 == null) return if (x2 != null && y2 != null) x2 to y2 else null
        if (x2 == null || y2 == null) return x1 to y1
        if (eq(x1, x2)) {
            if (isZero(modAdd(y1, y2))) return null
            return pointDouble(x1, y1)
        }
        val lambda = modMul(modSub(y2, y1), modInv(modSub(x2, x1)))
        val x3 = modSub(modSub(modMul(lambda, lambda), x1), x2)
        val y3 = modSub(modMul(lambda, modSub(x1, x3)), y1)
        return x3 to y3
    }

    private fun pointDouble(x1: LongArray?, y1: LongArray?): Pair<LongArray, LongArray>? {
        if (x1 == null || y1 == null || isZero(y1)) return null
        val x1Sq = modMul(x1, x1)
        val threeX1Sq = modAdd(modAdd(x1Sq, x1Sq), x1Sq)
        val lambda = modMul(modAdd(threeX1Sq, A), modInv(modAdd(y1, y1)))
        val x3 = modSub(modMul(lambda, lambda), modAdd(x1, x1))
        val y3 = modSub(modMul(lambda, modSub(x1, x3)), y1)
        return x3 to y3
    }

    // 8 x 32-bit little-endian limbs stored in LongArray
    private fun uint256FromHex(hex: String): LongArray {
        val bytes = CryptoEncoding.fromHex(hex)
        val limbs = LongArray(8)
        for (i in 0 until 8) {
            val base = (7 - i) * 4
            limbs[i] = ((bytes[base].toLong() and 0xffL) shl 24) or
                ((bytes[base + 1].toLong() and 0xffL) shl 16) or
                ((bytes[base + 2].toLong() and 0xffL) shl 8) or
                (bytes[base + 3].toLong() and 0xffL)
        }
        return limbs
    }

    private fun toBytes32(limbs: LongArray): ByteArray {
        val out = ByteArray(32)
        for (i in 0 until 8) {
            val v = limbs[7 - i]
            out[i * 4] = ((v ushr 24) and 0xffL).toByte()
            out[i * 4 + 1] = ((v ushr 16) and 0xffL).toByte()
            out[i * 4 + 2] = ((v ushr 8) and 0xffL).toByte()
            out[i * 4 + 3] = (v and 0xffL).toByte()
        }
        return out
    }

    private fun isZero(a: LongArray): Boolean = a.all { it == 0L }

    private fun eq(a: LongArray, b: LongArray): Boolean {
        for (i in 0 until 8) if (a[i] != b[i]) return false
        return true
    }

    private fun cmp(a: LongArray, b: LongArray): Int {
        for (i in 7 downTo 0) {
            if (a[i] != b[i]) return if (a[i] < b[i]) -1 else 1
        }
        return 0
    }

    private fun subRaw(a: LongArray, b: LongArray): LongArray {
        val out = LongArray(8)
        var borrow = 0L
        for (i in 0 until 8) {
            val diff = a[i] - b[i] - borrow
            if (diff < 0L) {
                out[i] = diff + (1L shl 32)
                borrow = 1L
            } else {
                out[i] = diff
                borrow = 0L
            }
        }
        return out
    }

    private fun modAdd(a: LongArray, b: LongArray): LongArray {
        val out = LongArray(8)
        var carry = 0L
        for (i in 0 until 8) {
            val sum = a[i] + b[i] + carry
            out[i] = sum and 0xffffffffL
            carry = sum ushr 32
        }
        return if (carry != 0L || cmp(out, P) >= 0) subRaw(out, P) else out
    }

    private fun modSub(a: LongArray, b: LongArray): LongArray {
        return if (cmp(a, b) >= 0) {
            subRaw(a, b)
        } else {
            subRaw(modAddNoReduce(a, P), b)
        }
    }

    private fun modAddNoReduce(a: LongArray, b: LongArray): LongArray {
        val out = LongArray(8)
        var carry = 0L
        for (i in 0 until 8) {
            val sum = a[i] + b[i] + carry
            out[i] = sum and 0xffffffffL
            carry = sum ushr 32
        }
        return out
    }

    private fun modMul(a: LongArray, b: LongArray): LongArray {
        var res = LongArray(8)
        var cur = a.copyOf()
        for (i in 0 until 8) {
            val limb = b[i]
            for (bit in 0 until 32) {
                if (((limb ushr bit) and 1L) != 0L) {
                    res = modAdd(res, cur)
                }
                cur = modAdd(cur, cur)
            }
        }
        return res
    }

    private fun modInv(a: LongArray): LongArray {
        var res = LongArray(8).apply { this[0] = 1L }
        var base = a.copyOf()
        for (i in 0 until 8) {
            val limb = P_MINUS_2[i]
            for (bit in 0 until 32) {
                if (((limb ushr bit) and 1L) != 0L) {
                    res = modMul(res, base)
                }
                base = modMul(base, base)
            }
        }
        return res
    }
}
