package com.closetalker.core.crypto

import com.closetalker.core.crypto.PlatformCrypto.toNSData
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.alloc
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.ptr
import kotlinx.cinterop.value
import platform.CoreFoundation.CFDictionaryRef
import platform.CoreFoundation.CFErrorRefVar
import platform.CoreFoundation.CFRelease
import platform.CoreFoundation.CFTypeRefVar
import platform.CoreFoundation.kCFBooleanFalse
import platform.CoreFoundation.kCFBooleanTrue
import platform.Foundation.CFBridgingRetain
import platform.Foundation.NSDictionary
import platform.Foundation.NSNumber
import platform.Security.SecItemCopyMatching
import platform.Security.SecItemDelete
import platform.Security.SecKeyCopyPublicKey
import platform.Security.SecKeyCreateRandomKey
import platform.Security.SecKeyRef
import platform.Security.errSecSuccess
import platform.Security.kSecAttrAccessible
import platform.Security.kSecAttrAccessibleAfterFirstUnlockThisDeviceOnly
import platform.Security.kSecAttrApplicationTag
import platform.Security.kSecAttrIsPermanent
import platform.Security.kSecAttrKeyClass
import platform.Security.kSecAttrKeyClassPrivate
import platform.Security.kSecAttrKeySizeInBits
import platform.Security.kSecAttrKeyType
import platform.Security.kSecAttrKeyTypeECSECPrimeRandom
import platform.Security.kSecAttrSynchronizable
import platform.Security.kSecClass
import platform.Security.kSecClassKey
import platform.Security.kSecPrivateKeyAttrs
import platform.Security.kSecReturnRef

/**
 * iOS Keychain-backed [NoiseIdentityKeyStorage] for static NIST P-256 identity keys.
 *
 * Stores the permanent P-256 private key directly in iOS Keychain with
 * `kSecAttrAccessibleAfterFirstUnlockThisDeviceOnly` and `kSecAttrSynchronizable = false`
 * (never synced to iCloud Keychain). ECDH is performed via Apple `Security`
 * (`SecKeyCopyKeyExchangeResult`) so the static private scalar never leaves Keychain.
 */
@OptIn(ExperimentalForeignApi::class)
class IosKeychainNoiseKeyStorage(
    private val keyTag: String = DEFAULT_KEY_TAG,
) : NoiseIdentityKeyStorage {

    private var cachedPublicKey: ByteArray? = null

    override fun loadStaticPublicKey(): ByteArray? {
        cachedPublicKey?.let { return it.copyOf() }
        val privRef = loadPrivateKeyRef() ?: return null
        try {
            val pubRef = SecKeyCopyPublicKey(privRef) ?: return null
            try {
                val pub = PlatformCrypto.copyExternalRepresentation(pubRef)
                if (!PlatformCrypto.validateP256PublicKey(pub)) return null
                cachedPublicKey = pub
                return pub.copyOf()
            } finally {
                CFRelease(pubRef)
            }
        } finally {
            CFRelease(privRef)
        }
    }

    override fun getOrCreateStaticPublicKey(): ByteArray {
        loadStaticPublicKey()?.let { return it }

        val tagData = keyTag.encodeToByteArray().toNSData()
        val privateKeyAttrs = mapOf<Any?, Any?>(
            kSecAttrIsPermanent to kCFBooleanTrue,
            kSecAttrApplicationTag to tagData,
            kSecAttrAccessible to kSecAttrAccessibleAfterFirstUnlockThisDeviceOnly,
            kSecAttrSynchronizable to kCFBooleanFalse,
        )
        val keyAttrs = mapOf<Any?, Any?>(
            kSecAttrKeyType to kSecAttrKeyTypeECSECPrimeRandom,
            kSecAttrKeySizeInBits to NSNumber(256),
            kSecPrivateKeyAttrs to (privateKeyAttrs as NSDictionary),
        )
        val attrsRef = CFBridgingRetain(keyAttrs as NSDictionary)
        try {
            val privRef = memScoped {
                val err = alloc<CFErrorRefVar>()
                SecKeyCreateRandomKey(attrsRef as CFDictionaryRef, err.ptr)
                    ?: throw NoiseCryptoException("Failed to create P-256 static key in iOS Keychain")
            }
            try {
                val pubRef = SecKeyCopyPublicKey(privRef)
                    ?: throw NoiseCryptoException("Failed to derive P-256 public key from iOS Keychain")
                try {
                    val pub = PlatformCrypto.copyExternalRepresentation(pubRef)
                    cachedPublicKey = pub
                    return pub.copyOf()
                } finally {
                    CFRelease(pubRef)
                }
            } finally {
                CFRelease(privRef)
            }
        } finally {
            CFRelease(attrsRef)
        }
    }

    override fun agreeStaticP256(peerPublicKey: ByteArray): ByteArray {
        if (!PlatformCrypto.validateP256PublicKey(peerPublicKey)) {
            throw NoiseAuthenticationException("Invalid peer P-256 public key")
        }
        val privRef = loadPrivateKeyRef()
            ?: throw NoiseProtocolException("Static P-256 keypair not initialized in iOS Keychain")
        try {
            val peerPubRef = PlatformCrypto.createSecKeyFromData(peerPublicKey, isPrivate = false)
            try {
                return PlatformCrypto.performSecKeyEcdh(privRef, peerPubRef)
            } finally {
                CFRelease(peerPubRef)
            }
        } finally {
            CFRelease(privRef)
        }
    }

    override fun deleteStaticKey() {
        cachedPublicKey = null
        val tagData = keyTag.encodeToByteArray().toNSData()
        val query = mapOf<Any?, Any?>(
            kSecClass to kSecClassKey,
            kSecAttrKeyType to kSecAttrKeyTypeECSECPrimeRandom,
            kSecAttrKeyClass to kSecAttrKeyClassPrivate,
            kSecAttrApplicationTag to tagData,
        )
        val queryRef = CFBridgingRetain(query as NSDictionary)
        try {
            SecItemDelete(queryRef as CFDictionaryRef)
        } finally {
            CFRelease(queryRef)
        }
    }

    override fun isHardwareBacked(): Boolean = true

    private fun loadPrivateKeyRef(): SecKeyRef? {
        val tagData = keyTag.encodeToByteArray().toNSData()
        val query = mapOf<Any?, Any?>(
            kSecClass to kSecClassKey,
            kSecAttrKeyType to kSecAttrKeyTypeECSECPrimeRandom,
            kSecAttrKeyClass to kSecAttrKeyClassPrivate,
            kSecAttrApplicationTag to tagData,
            kSecReturnRef to kCFBooleanTrue,
        )
        val queryRef = CFBridgingRetain(query as NSDictionary)
        try {
            return memScoped {
                val result = alloc<CFTypeRefVar>()
                val status = SecItemCopyMatching(queryRef as CFDictionaryRef, result.ptr)
                if (status != errSecSuccess) return null
                @Suppress("UNCHECKED_CAST")
                result.value as? SecKeyRef
            }
        } finally {
            CFRelease(queryRef)
        }
    }

    companion object {
        const val DEFAULT_KEY_TAG: String = "com.closetalker.ios.noise.p256.static.v1"
    }
}
