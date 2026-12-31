package com.closetalker.core.identity

import android.content.Context
import android.os.Build
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyInfo
import android.security.keystore.KeyProperties
import android.util.Base64
import com.closetalker.core.crypto.Ed25519
import com.closetalker.core.crypto.X25519
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec

/**
 * Android Keystore-backed [DeviceKeyStorage].
 *
 * Generates a non-exportable AES-256-GCM master wrapping key inside `AndroidKeyStore`
 * (preferring StrongBox hardware security module on API 28+ with automatic TEE fallback).
 * The 32-byte Ed25519 signing seed and 32-byte X25519 private key are encrypted under this
 * hardware-backed master key and stored in private app storage (`allowBackup="false"`).
 * Plaintext secret buffers are zeroed immediately after use and never logged or exposed.
 */
class AndroidKeystoreDeviceKeyStorage(
    context: Context,
    private val keyAlias: String = DEFAULT_KEY_ALIAS,
    prefsName: String = DEFAULT_PREFS_NAME,
) : DeviceKeyStorage {

    private val appContext = context.applicationContext
    private val prefs = appContext.getSharedPreferences(prefsName, Context.MODE_PRIVATE)

    @Volatile
    private var cachedPublicKeys: DevicePublicKeys? = null

    override fun loadPublicKeys(): DevicePublicKeys? {
        cachedPublicKeys?.let { return it }
        val edPubB64 = prefs.getString(KEY_ED25519_PUB, null) ?: return null
        val xPubB64 = prefs.getString(KEY_X25519_PUB, null) ?: return null
        val hasSealed = prefs.contains(KEY_ED25519_SEALED) && prefs.contains(KEY_X25519_SEALED)
        if (!hasSealed) return null

        val edPub = runCatching { Base64.decode(edPubB64, Base64.NO_WRAP) }.getOrNull() ?: return null
        val xPub = runCatching { Base64.decode(xPubB64, Base64.NO_WRAP) }.getOrNull() ?: return null
        if (edPub.size != Ed25519.PUBLIC_KEY_SIZE_BYTES || xPub.size != X25519.KEY_SIZE_BYTES) {
            return null
        }

        val hardwareBacked = prefs.getBoolean(KEY_HARDWARE_BACKED, checkMasterKeyHardwareBacked())
        return DevicePublicKeys(
            ed25519PublicKey = edPub,
            x25519PublicKey = xPub,
            hardwareBacked = hardwareBacked,
        ).also { cachedPublicKeys = it }
    }

    @Synchronized
    override fun getOrCreateKeyPairs(): DevicePublicKeys {
        loadPublicKeys()?.let { return it }

        val masterKey = getOrCreateMasterKey()
        val hardwareBacked = isKeyHardwareBacked(masterKey)
        val edSeed = Ed25519.generateSeed()
        val xPrivate = X25519.generatePrivateKey()
        try {
            val edPub = Ed25519.publicFromSeed(edSeed)
            val xPub = X25519.publicFromPrivate(xPrivate)

            val sealedEd = seal(masterKey, edSeed)
            val sealedX = seal(masterKey, xPrivate)

            prefs.edit()
                .putString(KEY_ED25519_PUB, Base64.encodeToString(edPub, Base64.NO_WRAP))
                .putString(KEY_X25519_PUB, Base64.encodeToString(xPub, Base64.NO_WRAP))
                .putString(KEY_ED25519_SEALED, sealedEd)
                .putString(KEY_X25519_SEALED, sealedX)
                .putBoolean(KEY_HARDWARE_BACKED, hardwareBacked)
                .apply()

            return DevicePublicKeys(
                ed25519PublicKey = edPub,
                x25519PublicKey = xPub,
                hardwareBacked = hardwareBacked,
            ).also { cachedPublicKeys = it }
        } finally {
            edSeed.fill(0)
            xPrivate.fill(0)
        }
    }

    override fun signWithEd25519(message: ByteArray): ByteArray {
        val sealed = checkNotNull(prefs.getString(KEY_ED25519_SEALED, null)) {
            "Ed25519 keypair has not been initialized"
        }
        val masterKey = getOrCreateMasterKey()
        val seed = unseal(masterKey, sealed)
        return try {
            Ed25519.sign(seed, message)
        } finally {
            seed.fill(0)
        }
    }

    override fun agreeX25519(peerPublicKey: ByteArray): ByteArray {
        val sealed = checkNotNull(prefs.getString(KEY_X25519_SEALED, null)) {
            "X25519 keypair has not been initialized"
        }
        val masterKey = getOrCreateMasterKey()
        val privateKey = unseal(masterKey, sealed)
        return try {
            X25519.sharedSecret(privateKey, peerPublicKey)
        } finally {
            privateKey.fill(0)
        }
    }

    @Synchronized
    override fun deleteKeys() {
        cachedPublicKeys = null
        prefs.edit().clear().apply()
        runCatching {
            val ks = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
            if (ks.containsAlias(keyAlias)) {
                ks.deleteEntry(keyAlias)
            }
        }
    }

    override fun isHardwareBacked(): Boolean =
        loadPublicKeys()?.hardwareBacked ?: checkMasterKeyHardwareBacked()

    private fun getOrCreateMasterKey(): SecretKey {
        val ks = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
        val existing = ks.getKey(keyAlias, null) as? SecretKey
        if (existing != null) return existing

        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEYSTORE)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            val strongBoxKey = runCatching {
                generator.init(buildKeyGenSpec(useStrongBox = true))
                generator.generateKey()
            }.getOrNull()
            if (strongBoxKey != null) return strongBoxKey
        }

        generator.init(buildKeyGenSpec(useStrongBox = false))
        return generator.generateKey()
    }

    private fun buildKeyGenSpec(useStrongBox: Boolean): KeyGenParameterSpec {
        val builder = KeyGenParameterSpec.Builder(
            keyAlias,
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
        require(combined.size > 2) { "Corrupted encrypted key payload" }
        val ivLen = combined[0].toInt() and 0xff
        require(combined.size > 1 + ivLen) { "Corrupted encrypted key IV" }
        val iv = combined.copyOfRange(1, 1 + ivLen)
        val ciphertext = combined.copyOfRange(1 + ivLen, combined.size)
        val cipher = Cipher.getInstance(AES_GCM_TRANSFORMATION)
        cipher.init(Cipher.DECRYPT_MODE, masterKey, GCMParameterSpec(GCM_TAG_BITS, iv))
        return cipher.doFinal(ciphertext)
    }

    private fun checkMasterKeyHardwareBacked(): Boolean {
        return runCatching {
            val ks = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
            val key = ks.getKey(keyAlias, null) as? SecretKey ?: return false
            isKeyHardwareBacked(key)
        }.getOrDefault(false)
    }

    private fun isKeyHardwareBacked(key: SecretKey): Boolean {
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
        private const val DEFAULT_KEY_ALIAS = "closetalker.identity.masterkey.v1"
        private const val DEFAULT_PREFS_NAME = "closetalker_secure_key_blobs"
        private const val KEY_ED25519_PUB = "ed25519_pub"
        private const val KEY_X25519_PUB = "x25519_pub"
        private const val KEY_ED25519_SEALED = "ed25519_sealed"
        private const val KEY_X25519_SEALED = "x25519_sealed"
        private const val KEY_HARDWARE_BACKED = "hardware_backed"
    }
}
