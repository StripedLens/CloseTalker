package com.closetalker.core.crypto

import android.content.Context
import android.os.Build
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyInfo
import android.security.keystore.KeyProperties
import android.util.Base64
import java.security.KeyFactory
import java.security.KeyPairGenerator
import java.security.KeyStore
import java.security.PrivateKey
import java.security.interfaces.ECPublicKey
import java.security.spec.ECGenParameterSpec
import javax.crypto.Cipher
import javax.crypto.KeyAgreement
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec

/**
 * Android Keystore-backed [NoiseIdentityKeyStorage] for static NIST P-256 identity keys.
 *
 * - On Android 12+ (API 31+): generates a non-exportable P-256 keypair directly inside
 *   `AndroidKeyStore` with `PURPOSE_AGREE_KEY` (preferring StrongBox with automatic TEE fallback)
 *   and executes ECDH inside the Keystore provider so the private scalar never leaves hardware.
 * - On Android 8.0–11 (API 26–30) or devices lacking hardware ECDH support: wraps the 32-byte
 *   P-256 private scalar under a non-exportable `AndroidKeyStore` AES-256-GCM master key in
 *   private app SharedPreferences (`allowBackup="false"`), zeroing the plaintext scalar immediately
 *   after each ECDH operation.
 */
class AndroidKeystoreNoiseKeyStorage(
    context: Context,
    private val ecKeyAlias: String = DEFAULT_EC_KEY_ALIAS,
    private val masterWrapAlias: String = DEFAULT_WRAP_KEY_ALIAS,
    prefsName: String = DEFAULT_PREFS_NAME,
) : NoiseIdentityKeyStorage {

    private val appContext = context.applicationContext
    private val prefs = appContext.getSharedPreferences(prefsName, Context.MODE_PRIVATE)

    @Volatile
    private var cachedPublicKey: ByteArray? = null

    override fun loadStaticPublicKey(): ByteArray? {
        cachedPublicKey?.let { return it.copyOf() }

        // 1. Check native AndroidKeyStore P-256 ECDH key (API 31+)
        val keystorePub = loadKeystoreEcPublicKey()
        if (keystorePub != null) {
            cachedPublicKey = keystorePub
            return keystorePub.copyOf()
        }

        // 2. Check AES-GCM wrapped P-256 key (API 26-30 / fallback)
        val pubB64 = prefs.getString(KEY_P256_PUB, null) ?: return null
        if (!prefs.contains(KEY_P256_SEALED)) return null
        val pub = runCatching { Base64.decode(pubB64, Base64.NO_WRAP) }.getOrNull() ?: return null
        if (!PlatformCrypto.validateP256PublicKey(pub)) return null
        cachedPublicKey = pub
        return pub.copyOf()
    }

    @Synchronized
    override fun getOrCreateStaticPublicKey(): ByteArray {
        loadStaticPublicKey()?.let { return it }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            val nativePub = runCatching { generateNativeKeystoreEcKeyPair() }.getOrNull()
            if (nativePub != null) {
                cachedPublicKey = nativePub
                return nativePub.copyOf()
            }
        }

        // API 26-30 (or fallback): seal 32-byte P-256 private scalar under AndroidKeyStore AES-256-GCM master key
        val masterKey = getOrCreateMasterWrapKey()
        val hardwareBacked = isSecretKeyHardwareBacked(masterKey)
        val kp = PlatformCrypto.generateP256KeyPair()
        try {
            val sealedPriv = seal(masterKey, kp.privateKey)
            prefs.edit()
                .putString(KEY_P256_PUB, Base64.encodeToString(kp.publicKey, Base64.NO_WRAP))
                .putString(KEY_P256_SEALED, sealedPriv)
                .putBoolean(KEY_HARDWARE_BACKED, hardwareBacked)
                .apply()
            cachedPublicKey = kp.publicKey.copyOf()
            return kp.publicKey.copyOf()
        } finally {
            kp.zeroize()
        }
    }

    override fun agreeStaticP256(peerPublicKey: ByteArray): ByteArray {
        if (!PlatformCrypto.validateP256PublicKey(peerPublicKey)) {
            throw NoiseAuthenticationException("Invalid peer P-256 public key")
        }

        // 1. Native AndroidKeyStore ECDH (API 31+)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            val ks = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
            val privateKey = ks.getKey(ecKeyAlias, null) as? PrivateKey
            if (privateKey != null) {
                val peerEcPub = PlatformCrypto.decodeUncompressedSec1ToPublicKey(peerPublicKey)
                val agreement = KeyAgreement.getInstance("ECDH", ANDROID_KEYSTORE)
                agreement.init(privateKey)
                agreement.doPhase(peerEcPub, true)
                val secret = PlatformCrypto.normalizeSharedSecret(agreement.generateSecret())
                if (NoiseCryptoHelpers.isAllZero(secret)) {
                    throw NoiseAuthenticationException("ECDH produced all-zero shared secret")
                }
                return secret
            }
        }

        // 2. Wrapped scalar ECDH (API 26-30 / fallback)
        val sealed = prefs.getString(KEY_P256_SEALED, null)
            ?: throw NoiseProtocolException("Static P-256 keypair has not been initialized")
        val masterKey = getOrCreateMasterWrapKey()
        val privateScalar = unseal(masterKey, sealed)
        return try {
            PlatformCrypto.p256Ecdh(privateScalar, peerPublicKey)
        } finally {
            NoiseCryptoHelpers.secureZero(privateScalar)
        }
    }

    @Synchronized
    override fun deleteStaticKey() {
        cachedPublicKey = null
        prefs.edit().clear().apply()
        runCatching {
            val ks = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
            if (ks.containsAlias(ecKeyAlias)) {
                ks.deleteEntry(ecKeyAlias)
            }
            if (ks.containsAlias(masterWrapAlias)) {
                ks.deleteEntry(masterWrapAlias)
            }
        }
    }

    override fun isHardwareBacked(): Boolean {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            val nativeBacked = runCatching {
                val ks = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
                val priv = ks.getKey(ecKeyAlias, null) as? PrivateKey ?: return@runCatching null
                val factory = KeyFactory.getInstance(priv.algorithm, ANDROID_KEYSTORE)
                val info = factory.getKeySpec(priv, KeyInfo::class.java) as KeyInfo
                info.securityLevel == KeyProperties.SECURITY_LEVEL_TRUSTED_ENVIRONMENT ||
                    info.securityLevel == KeyProperties.SECURITY_LEVEL_STRONGBOX
            }.getOrNull()
            if (nativeBacked != null) return nativeBacked
        }
        return prefs.getBoolean(KEY_HARDWARE_BACKED, false)
    }

    private fun loadKeystoreEcPublicKey(): ByteArray? {
        return runCatching {
            val ks = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
            val cert = ks.getCertificate(ecKeyAlias) ?: return null
            val ecPub = cert.publicKey as? ECPublicKey ?: return null
            PlatformCrypto.encodeUncompressedSec1(ecPub.w.affineX, ecPub.w.affineY)
        }.getOrNull()
    }

    private fun generateNativeKeystoreEcKeyPair(): ByteArray {
        val kpg = KeyPairGenerator.getInstance(KeyProperties.KEY_ALGORITHM_EC, ANDROID_KEYSTORE)
        val strongBoxPair = runCatching {
            kpg.initialize(buildEcKeyGenSpec(useStrongBox = true))
            kpg.generateKeyPair()
        }.getOrNull()
        val kp = strongBoxPair ?: run {
            kpg.initialize(buildEcKeyGenSpec(useStrongBox = false))
            kpg.generateKeyPair()
        }
        val ecPub = kp.public as ECPublicKey
        return PlatformCrypto.encodeUncompressedSec1(ecPub.w.affineX, ecPub.w.affineY)
    }

    private fun buildEcKeyGenSpec(useStrongBox: Boolean): KeyGenParameterSpec {
        val builder = KeyGenParameterSpec.Builder(
            ecKeyAlias,
            KeyProperties.PURPOSE_AGREE_KEY,
        )
            .setAlgorithmParameterSpec(ECGenParameterSpec("secp256r1"))
            .setDigests(KeyProperties.DIGEST_NONE, KeyProperties.DIGEST_SHA256)

        if (useStrongBox && Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            builder.setIsStrongBoxBacked(true)
        }
        return builder.build()
    }

    private fun getOrCreateMasterWrapKey(): SecretKey {
        val ks = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
        val existing = ks.getKey(masterWrapAlias, null) as? SecretKey
        if (existing != null) return existing

        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEYSTORE)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            val strongBoxKey = runCatching {
                generator.init(buildWrapKeyGenSpec(useStrongBox = true))
                generator.generateKey()
            }.getOrNull()
            if (strongBoxKey != null) return strongBoxKey
        }
        generator.init(buildWrapKeyGenSpec(useStrongBox = false))
        return generator.generateKey()
    }

    private fun buildWrapKeyGenSpec(useStrongBox: Boolean): KeyGenParameterSpec {
        val builder = KeyGenParameterSpec.Builder(
            masterWrapAlias,
            KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT,
        )
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(256)
            .setRandomizedEncryptionRequired(true)

        if (useStrongBox && Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            builder.setIsStrongBoxBacked(true)
        }
        return builder.build()
    }

    private fun seal(masterKey: SecretKey, plaintext: ByteArray): String {
        val cipher = Cipher.getInstance(AES_GCM_TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, masterKey)
        val iv = cipher.iv
        val ciphertext = cipher.doFinal(plaintext)
        val combined = ByteArray(1 + iv.size + ciphertext.size)
        combined[0] = iv.size.toByte()
        iv.copyInto(combined, destinationOffset = 1)
        ciphertext.copyInto(combined, destinationOffset = 1 + iv.size)
        return Base64.encodeToString(combined, Base64.NO_WRAP)
    }

    private fun unseal(masterKey: SecretKey, encoded: String): ByteArray {
        val combined = Base64.decode(encoded, Base64.NO_WRAP)
        require(combined.size > 2) { "Corrupted sealed P-256 key payload" }
        val ivLen = combined[0].toInt() and 0xff
        require(combined.size > 1 + ivLen) { "Corrupted sealed P-256 key IV" }
        val iv = combined.copyOfRange(1, 1 + ivLen)
        val ciphertext = combined.copyOfRange(1 + ivLen, combined.size)
        val cipher = Cipher.getInstance(AES_GCM_TRANSFORMATION)
        cipher.init(Cipher.DECRYPT_MODE, masterKey, GCMParameterSpec(GCM_TAG_BITS, iv))
        return cipher.doFinal(ciphertext)
    }

    private fun isSecretKeyHardwareBacked(key: SecretKey): Boolean {
        return runCatching {
            val factory = SecretKeyFactory.getInstance(key.algorithm, ANDROID_KEYSTORE)
            val keyInfo = factory.getKeySpec(key, KeyInfo::class.java) as KeyInfo
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                keyInfo.securityLevel == KeyProperties.SECURITY_LEVEL_TRUSTED_ENVIRONMENT ||
                    keyInfo.securityLevel == KeyProperties.SECURITY_LEVEL_STRONGBOX
            } else {
                @Suppress("DEPRECATION")
                keyInfo.isInsideSecureHardware
            }
        }.getOrDefault(false)
    }

    companion object {
        private const val ANDROID_KEYSTORE = "AndroidKeyStore"
        private const val AES_GCM_TRANSFORMATION = "AES/GCM/NoPadding"
        private const val GCM_TAG_BITS = 128
        private const val DEFAULT_EC_KEY_ALIAS = "closetalker.noise.p256.static.v1"
        private const val DEFAULT_WRAP_KEY_ALIAS = "closetalker.noise.p256.wrap.v1"
        private const val DEFAULT_PREFS_NAME = "closetalker_noise_key_blobs"
        private const val KEY_P256_PUB = "p256_pub"
        private const val KEY_P256_SEALED = "p256_sealed"
        private const val KEY_HARDWARE_BACKED = "hardware_backed"
    }
}
