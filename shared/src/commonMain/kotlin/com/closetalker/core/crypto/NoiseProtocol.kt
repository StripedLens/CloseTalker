package com.closetalker.core.crypto

import com.closetalker.core.transport.TransportFrame

/**
 * Supported Noise Protocol Framework patterns parameterized over OS-native
 * `P-256` + `AES-256-GCM` + `SHA-256`.
 */
enum class NoisePattern(val protocolName: String, val messageCount: Int) {
    /**
     * First-contact / unknown peer handshake: mutual authentication, forward secrecy,
     * and static identity hiding.
     */
    XX("Noise_XX_P256_AESGCM_SHA256", 3),

    /**
     * Low-latency reconnection handshake using a previously pinned peer static P-256 public key.
     */
    IK("Noise_IK_P256_AESGCM_SHA256", 2),
}

/**
 * Noise Protocol Framework Section 5.1 `CipherState` for `AESGCM` (AES-256-GCM).
 *
 * Nonce format: 4 zero bytes followed by 8-byte big-endian unsigned 64-bit counter `n`.
 * Nonce only increments after successful encryption or authenticated decryption.
 */
class NoiseCipherState internal constructor(
    initialKey: ByteArray? = null,
    initialNonce: ULong = 0uL,
) {
    private var key: ByteArray? = initialKey?.copyOf()
    private var nonce: ULong = initialNonce

    init {
        key?.let {
            require(it.size == NoiseCryptoHelpers.AES_KEY_SIZE) {
                "Noise CipherState key must be 32 bytes"
            }
        }
    }

    fun initializeKey(newKey: ByteArray?) {
        key?.let { NoiseCryptoHelpers.secureZero(it) }
        if (newKey == null) {
            key = null
        } else {
            require(newKey.size == NoiseCryptoHelpers.AES_KEY_SIZE) {
                "Noise CipherState key must be 32 bytes"
            }
            key = newKey.copyOf()
        }
        nonce = 0uL
    }

    fun hasKey(): Boolean = key != null

    fun currentNonce(): ULong = nonce

    fun setNonce(newNonce: ULong) {
        nonce = newNonce
    }

    fun encryptWithAd(ad: ByteArray, plaintext: ByteArray): ByteArray {
        val k = key ?: return plaintext.copyOf()
        if (nonce == ULong.MAX_VALUE) {
            throw NoiseCryptoException("Noise CipherState nonce exhausted")
        }
        val iv = NoiseCryptoHelpers.encodeNoiseAesGcmNonce(nonce)
        val ciphertext = PlatformCrypto.aes256GcmEncrypt(k, iv, ad, plaintext)
        nonce += 1uL
        return ciphertext
    }

    fun decryptWithAd(ad: ByteArray, ciphertext: ByteArray): ByteArray {
        val k = key ?: return ciphertext.copyOf()
        if (nonce == ULong.MAX_VALUE) {
            throw NoiseCryptoException("Noise CipherState nonce exhausted")
        }
        val iv = NoiseCryptoHelpers.encodeNoiseAesGcmNonce(nonce)
        // Only increment nonce if AEAD authentication succeeds.
        val plaintext = PlatformCrypto.aes256GcmDecrypt(k, iv, ad, ciphertext)
        nonce += 1uL
        return plaintext
    }

    /**
     * Noise Protocol Framework Section 4.2 `REKEY(k)`:
     * `AES-256-GCM-Encrypt(k, maxnonce = 2^64 - 1, ad = empty, plaintext = 32 zero bytes)[0..31]`.
     */
    fun rekey() {
        val k = key ?: throw NoiseProtocolException("Cannot rekey CipherState without an active key")
        val maxNonceIv = NoiseCryptoHelpers.encodeNoiseAesGcmNonce(ULong.MAX_VALUE)
        val zeros = ByteArray(NoiseCryptoHelpers.AES_KEY_SIZE)
        val output = PlatformCrypto.aes256GcmEncrypt(k, maxNonceIv, ByteArray(0), zeros)
        val nextKey = output.copyOfRange(0, NoiseCryptoHelpers.AES_KEY_SIZE)
        NoiseCryptoHelpers.secureZero(k)
        NoiseCryptoHelpers.secureZero(output)
        key = nextKey
    }

    internal fun copy(): NoiseCipherState = NoiseCipherState(
        initialKey = key?.copyOf(),
        initialNonce = nonce,
    )

    fun zeroize() {
        key?.let { NoiseCryptoHelpers.secureZero(it) }
        key = null
        nonce = 0uL
    }
}

/**
 * Noise Protocol Framework Section 5.2 `SymmetricState` for `SHA256` + `AESGCM`.
 */
class NoiseSymmetricState(protocolName: String) {
    private val cipherState = NoiseCipherState()
    private var chainingKey: ByteArray
    private var handshakeHash: ByteArray

    init {
        val nameBytes = protocolName.encodeToByteArray()
        handshakeHash = if (nameBytes.size <= NoiseCryptoHelpers.HASH_LEN) {
            ByteArray(NoiseCryptoHelpers.HASH_LEN).also { padded ->
                nameBytes.copyInto(padded, 0)
            }
        } else {
            PlatformCrypto.sha256(nameBytes)
        }
        chainingKey = handshakeHash.copyOf()
        cipherState.initializeKey(null)
    }

    fun hasKey(): Boolean = cipherState.hasKey()

    fun mixKey(inputKeyMaterial: ByteArray) {
        val outputs = NoiseCryptoHelpers.hkdfSha256(chainingKey, inputKeyMaterial, 2)
        NoiseCryptoHelpers.secureZero(chainingKey)
        chainingKey = outputs[0]
        cipherState.initializeKey(outputs[1])
        NoiseCryptoHelpers.secureZero(outputs[1])
    }

    fun mixHash(data: ByteArray) {
        val combined = ByteArray(handshakeHash.size + data.size)
        handshakeHash.copyInto(combined, 0)
        data.copyInto(combined, handshakeHash.size)
        handshakeHash = PlatformCrypto.sha256(combined)
    }

    fun encryptAndHash(plaintext: ByteArray): ByteArray {
        val ciphertext = cipherState.encryptWithAd(handshakeHash, plaintext)
        mixHash(ciphertext)
        return ciphertext
    }

    fun decryptAndHash(ciphertext: ByteArray): ByteArray {
        val plaintext = cipherState.decryptWithAd(handshakeHash, ciphertext)
        mixHash(ciphertext)
        return plaintext
    }

    fun split(): Pair<NoiseCipherState, NoiseCipherState> {
        val outputs = NoiseCryptoHelpers.hkdfSha256(chainingKey, ByteArray(0), 2)
        val c1 = NoiseCipherState(initialKey = outputs[0])
        val c2 = NoiseCipherState(initialKey = outputs[1])
        NoiseCryptoHelpers.secureZero(outputs[0])
        NoiseCryptoHelpers.secureZero(outputs[1])
        NoiseCryptoHelpers.secureZero(chainingKey)
        cipherState.zeroize()
        return c1 to c2
    }

    fun getHandshakeHash(): ByteArray = handshakeHash.copyOf()

    fun getChainingKeyForTest(): ByteArray = chainingKey.copyOf()

    fun zeroize() {
        cipherState.zeroize()
        NoiseCryptoHelpers.secureZero(chainingKey)
        NoiseCryptoHelpers.secureZero(handshakeHash)
    }
}

/**
 * Result returned by [NoiseHandshakeState.writeMessage] or [NoiseHandshakeState.readMessage].
 */
data class HandshakeStepResult(
    val bytes: ByteArray,
    val transportSession: NoiseTransportSession? = null,
) {
    val isComplete: Boolean
        get() = transportSession != null

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is HandshakeStepResult) return false
        return bytes.contentEquals(other.bytes) && transportSession === other.transportSession
    }

    override fun hashCode(): Int {
        var result = bytes.contentHashCode()
        result = 31 * result + (transportSession?.hashCode() ?: 0)
        return result
    }
}

/**
 * Noise Protocol Framework Section 5.3 `HandshakeState` implementing:
 * - `Noise_XX_P256_AESGCM_SHA256` (first-contact mutual auth + static key hiding)
 * - `Noise_IK_P256_AESGCM_SHA256` (low-latency reconnection with pinned peer static key)
 *
 * Static identity private keys stay encapsulated inside [localStaticKeys] (AndroidKeyStore / iOS Keychain)
 * and are never exported into handshake memory. Ephemeral private keys are zeroized upon completion
 * or failure.
 */
class NoiseHandshakeState(
    val pattern: NoisePattern,
    val isInitiator: Boolean,
    private val localStaticKeys: NoiseIdentityKeyStorage,
    prologue: ByteArray = DEFAULT_SINGLE_HOP_PROLOGUE,
    remoteStaticPublicKey: ByteArray? = null,
    private val ephemeralKeyGenerator: () -> P256KeyPair = PlatformCrypto::generateP256KeyPair,
    private val rekeyInterval: Long = NoiseTransportSession.DEFAULT_REKEY_INTERVAL,
) {
    private val symmetricState = NoiseSymmetricState(pattern.protocolName)
    private val localStaticPublicKey: ByteArray = localStaticKeys.getOrCreateStaticPublicKey()
    private var localEphemeral: P256KeyPair? = null
    private var remoteEphemeralPublicKey: ByteArray? = null
    private var remoteStaticKey: ByteArray? = remoteStaticPublicKey?.copyOf()
    private var messageIndex: Int = 0
    private var completed: Boolean = false

    init {
        require(rekeyInterval > 0L) { "rekeyInterval must be positive" }
        symmetricState.mixHash(prologue)
        when (pattern) {
            NoisePattern.XX -> {
                // No pre-messages
            }

            NoisePattern.IK -> {
                // Pre-message: <- s (responder's static key is known to both sides)
                if (isInitiator) {
                    val rs = remoteStaticKey
                        ?: throw NoiseProtocolException("Noise_IK initiator requires pinned remote static P-256 public key")
                    if (!PlatformCrypto.validateP256PublicKey(rs)) {
                        throw NoiseAuthenticationException("Pinned remote static P-256 public key is invalid")
                    }
                    symmetricState.mixHash(rs)
                } else {
                    symmetricState.mixHash(localStaticPublicKey)
                }
            }
        }
    }

    fun isComplete(): Boolean = completed

    fun currentMessageIndex(): Int = messageIndex

    fun isMyTurnToWrite(): Boolean {
        if (completed) return false
        return if (isInitiator) (messageIndex % 2 == 0) else (messageIndex % 2 == 1)
    }

    fun writeMessage(payload: ByteArray = ByteArray(0)): HandshakeStepResult {
        if (completed) throw NoiseProtocolException("Noise handshake already completed")
        if (!isMyTurnToWrite()) throw NoiseProtocolException("Not this peer's turn to write handshake message $messageIndex")

        val tokens = messageTokens(pattern, messageIndex)
        val out = ArrayList<Byte>(256 + payload.size)

        for (token in tokens) {
            when (token) {
                Token.E -> {
                    val eph = ephemeralKeyGenerator()
                    localEphemeral?.zeroize()
                    localEphemeral = eph
                    appendBytes(out, eph.publicKey)
                    symmetricState.mixHash(eph.publicKey)
                }

                Token.S -> {
                    val encryptedS = symmetricState.encryptAndHash(localStaticPublicKey)
                    appendBytes(out, encryptedS)
                }

                Token.EE -> mixDhEphemeralToRemoteEphemeral()
                Token.ES -> mixDhEs()
                Token.SE -> mixDhSe()
                Token.SS -> mixDhSs()
            }
        }

        val encryptedPayload = symmetricState.encryptAndHash(payload)
        appendBytes(out, encryptedPayload)

        messageIndex += 1
        val transport = if (messageIndex == pattern.messageCount) finalizeHandshake() else null
        return HandshakeStepResult(
            bytes = out.toByteArray(),
            transportSession = transport,
        )
    }

    fun readMessage(message: ByteArray): HandshakeStepResult {
        if (completed) throw NoiseProtocolException("Noise handshake already completed")
        if (isMyTurnToWrite()) throw NoiseProtocolException("Not this peer's turn to read handshake message $messageIndex")

        val tokens = messageTokens(pattern, messageIndex)
        var offset = 0

        for (token in tokens) {
            when (token) {
                Token.E -> {
                    val end = offset + P256KeyPair.P256_PUBLIC_KEY_SIZE
                    if (end > message.size) {
                        throw NoiseAuthenticationException("Truncated Noise ephemeral public key")
                    }
                    val re = message.copyOfRange(offset, end)
                    if (!PlatformCrypto.validateP256PublicKey(re)) {
                        throw NoiseAuthenticationException("Invalid remote ephemeral P-256 public key")
                    }
                    remoteEphemeralPublicKey = re
                    symmetricState.mixHash(re)
                    offset = end
                }

                Token.S -> {
                    val len = P256KeyPair.P256_PUBLIC_KEY_SIZE +
                        if (symmetricState.hasKey()) NoiseCryptoHelpers.AES_GCM_TAG_SIZE else 0
                    val end = offset + len
                    if (end > message.size) {
                        throw NoiseAuthenticationException("Truncated Noise static public key")
                    }
                    val encryptedS = message.copyOfRange(offset, end)
                    val rs = symmetricState.decryptAndHash(encryptedS)
                    if (!PlatformCrypto.validateP256PublicKey(rs)) {
                        throw NoiseAuthenticationException("Invalid remote static P-256 public key")
                    }
                    remoteStaticKey = rs
                    offset = end
                }

                Token.EE -> mixDhEphemeralToRemoteEphemeral()
                Token.ES -> mixDhEs()
                Token.SE -> mixDhSe()
                Token.SS -> mixDhSs()
            }
        }

        val remaining = message.copyOfRange(offset, message.size)
        val decryptedPayload = symmetricState.decryptAndHash(remaining)

        messageIndex += 1
        val transport = if (messageIndex == pattern.messageCount) finalizeHandshake() else null
        return HandshakeStepResult(
            bytes = decryptedPayload,
            transportSession = transport,
        )
    }

    fun zeroize() {
        localEphemeral?.zeroize()
        localEphemeral = null
        symmetricState.zeroize()
    }

    private fun finalizeHandshake(): NoiseTransportSession {
        completed = true
        val h = symmetricState.getHandshakeHash()
        val (c1, c2) = symmetricState.split()
        val sendCipher = if (isInitiator) c1 else c2
        val recvCipher = if (isInitiator) c2 else c1
        val rs = remoteStaticKey
            ?: throw NoiseProtocolException("Handshake completed without remote static public key")

        // Immediately zeroize ephemeral private key material upon handshake completion
        localEphemeral?.zeroize()
        localEphemeral = null

        return NoiseTransportSession(
            pattern = pattern,
            isInitiator = isInitiator,
            handshakeHash = h,
            remoteStaticPublicKey = rs.copyOf(),
            sendCipher = sendCipher,
            recvCipher = recvCipher,
            rekeyInterval = rekeyInterval.toULong(),
        )
    }

    private fun mixDhEphemeralToRemoteEphemeral() {
        val e = localEphemeral ?: throw NoiseProtocolException("Missing local ephemeral key for ee")
        val re = remoteEphemeralPublicKey ?: throw NoiseProtocolException("Missing remote ephemeral key for ee")
        val shared = PlatformCrypto.p256Ecdh(e.privateKey, re)
        try {
            symmetricState.mixKey(shared)
        } finally {
            NoiseCryptoHelpers.secureZero(shared)
        }
    }

    private fun mixDhEs() {
        val shared = if (isInitiator) {
            val e = localEphemeral ?: throw NoiseProtocolException("Missing local ephemeral key for es")
            val rs = remoteStaticKey ?: throw NoiseProtocolException("Missing remote static key for es")
            PlatformCrypto.p256Ecdh(e.privateKey, rs)
        } else {
            val re = remoteEphemeralPublicKey ?: throw NoiseProtocolException("Missing remote ephemeral key for es")
            localStaticKeys.agreeStaticP256(re)
        }
        try {
            symmetricState.mixKey(shared)
        } finally {
            NoiseCryptoHelpers.secureZero(shared)
        }
    }

    private fun mixDhSe() {
        val shared = if (isInitiator) {
            val re = remoteEphemeralPublicKey ?: throw NoiseProtocolException("Missing remote ephemeral key for se")
            localStaticKeys.agreeStaticP256(re)
        } else {
            val e = localEphemeral ?: throw NoiseProtocolException("Missing local ephemeral key for se")
            val rs = remoteStaticKey ?: throw NoiseProtocolException("Missing remote static key for se")
            PlatformCrypto.p256Ecdh(e.privateKey, rs)
        }
        try {
            symmetricState.mixKey(shared)
        } finally {
            NoiseCryptoHelpers.secureZero(shared)
        }
    }

    private fun mixDhSs() {
        val rs = remoteStaticKey ?: throw NoiseProtocolException("Missing remote static key for ss")
        val shared = localStaticKeys.agreeStaticP256(rs)
        try {
            symmetricState.mixKey(shared)
        } finally {
            NoiseCryptoHelpers.secureZero(shared)
        }
    }

    private enum class Token { E, S, EE, ES, SE, SS }

    private fun messageTokens(pattern: NoisePattern, index: Int): List<Token> = when (pattern) {
        NoisePattern.XX -> when (index) {
            0 -> listOf(Token.E)
            1 -> listOf(Token.E, Token.EE, Token.S, Token.ES)
            2 -> listOf(Token.S, Token.SE)
            else -> throw NoiseProtocolException("Invalid XX message index: $index")
        }

        NoisePattern.IK -> when (index) {
            0 -> listOf(Token.E, Token.ES, Token.S, Token.SS)
            1 -> listOf(Token.E, Token.EE, Token.SE)
            else -> throw NoiseProtocolException("Invalid IK message index: $index")
        }
    }

    private fun appendBytes(target: MutableList<Byte>, bytes: ByteArray) {
        for (b in bytes) target.add(b)
    }

    companion object {
        /**
         * Canonical single-hop prologue bound into every Noise handshake transcript.
         * Any peer with mismatched hop invariants fails handshake authentication.
         */
        val DEFAULT_SINGLE_HOP_PROLOGUE: ByteArray =
            "CloseTalker-v1|hopCount=1|maxHops=1".encodeToByteArray()

        fun singleHopPrologue(hopCount: Int = 1, maxHops: Int = 1): ByteArray =
            "CloseTalker-v1|hopCount=$hopCount|maxHops=$maxHops".encodeToByteArray()
    }
}

/**
 * Post-handshake bidirectional Noise transport session providing:
 * - Unpredictable [sessionId] cryptographically bound to the Noise handshake hash `h`.
 * - Authenticated encryption (AES-256-GCM) of all payloads with single-hop AEAD associated data
 *   (`sessionId`, `senderId`, `recipientId`, `maxHops=1`, `hopCount=1`, `counter`).
 * - Strict monotonic per-direction replay protection (rejects duplicates and out-of-order replays).
 * - Deterministic periodic Noise `rekey()` after [rekeyInterval] frames.
 * - Complete key material zeroization on [close].
 */
class NoiseTransportSession internal constructor(
    val pattern: NoisePattern,
    val isInitiator: Boolean,
    private val handshakeHash: ByteArray,
    private val remoteStaticPublicKey: ByteArray,
    private var sendCipher: NoiseCipherState,
    private var recvCipher: NoiseCipherState,
    private val rekeyInterval: ULong = DEFAULT_REKEY_INTERVAL.toULong(),
) {
    /**
     * Cryptographic session ID bound directly to the Noise handshake hash `h` (128-bit hex).
     */
    val sessionId: String = deriveSessionId(handshakeHash)

    val handshakeHashHex: String
        get() = CryptoEncoding.toHex(handshakeHash)

    private var sendCounter: ULong = 0uL
    private var sendEpoch: ULong = 0uL
    private var nextExpectedRecvCounter: ULong = 0uL
    private var recvEpoch: ULong = 0uL
    private var closed: Boolean = false

    fun getHandshakeHash(): ByteArray = handshakeHash.copyOf()

    fun getRemoteStaticPublicKey(): ByteArray = remoteStaticPublicKey.copyOf()

    fun currentSendCounter(): Long = sendCounter.toLong()

    fun currentRecvNextExpectedCounter(): Long = nextExpectedRecvCounter.toLong()

    fun currentSendEpoch(): Long = sendEpoch.toLong()

    fun currentRecvEpoch(): Long = recvEpoch.toLong()

    fun isClosed(): Boolean = closed

    /**
     * Encrypts [plaintext] into an authenticated single-hop [TransportFrame].
     */
    fun encryptFrame(
        senderId: String,
        recipientId: String,
        plaintext: ByteArray,
        maxHops: Int = 1,
    ): TransportFrame {
        checkOpen()
        require(maxHops == 1) { "Single-hop invariant violated: maxHops must be 1" }
        if (sendCounter == ULong.MAX_VALUE) {
            throw NoiseCryptoException("Transport send counter exhausted")
        }

        val counter = sendCounter
        val targetEpoch = counter / rekeyInterval
        while (sendEpoch < targetEpoch) {
            sendCipher.rekey()
            sendEpoch += 1uL
        }

        sendCipher.setNonce(counter)
        val ad = buildTransportAssociatedData(
            sessionId = sessionId,
            senderId = senderId,
            recipientId = recipientId,
            maxHops = maxHops,
            counter = counter,
        )
        val ciphertext = sendCipher.encryptWithAd(ad, plaintext)
        sendCounter = counter + 1uL

        return TransportFrame(
            sessionId = sessionId,
            senderId = senderId,
            recipientId = recipientId,
            payload = NoiseWireCodec.encodeTransportPayload(counter, ciphertext),
            maxHops = 1,
        )
    }

    /**
     * Authenticates and decrypts an incoming single-hop [TransportFrame].
     * Rejects wrong sessionId, tampered metadata/AD/ciphertext/tag, and duplicate or out-of-order replays.
     */
    fun decryptFrame(frame: TransportFrame): ByteArray {
        checkOpen()
        if (frame.maxHops != 1) {
            throw NoiseAuthenticationException("Rejected non-single-hop frame (maxHops=${frame.maxHops})")
        }
        if (frame.sessionId != sessionId) {
            throw NoiseAuthenticationException("Frame sessionId mismatch")
        }

        val parsed = NoiseWireCodec.decodeTransportPayload(frame.payload)
        val counter = parsed.counter
        if (counter < nextExpectedRecvCounter) {
            throw NoiseReplayException("Rejected replayed or out-of-order frame counter")
        }

        val counterSkip = counter - nextExpectedRecvCounter
        if (counterSkip > MAX_COUNTER_SKIP.toULong()) {
            throw NoiseAuthenticationException("Rejected transport frame with excessive counter skip")
        }

        val targetEpoch = counter / rekeyInterval
        if (targetEpoch > recvEpoch && (targetEpoch - recvEpoch) > MAX_EPOCH_SKIP.toULong()) {
            throw NoiseAuthenticationException("Rejected transport frame with excessive rekey epoch skip")
        }

        // Validate on a working copy before mutating epoch/key state so tampered packets at a
        // rekey boundary cannot desynchronize or corrupt the active cipher state.
        val candidateCipher = if (targetEpoch > recvEpoch) {
            val copy = recvCipher.copy()
            var ep = recvEpoch
            while (ep < targetEpoch) {
                copy.rekey()
                ep += 1uL
            }
            copy
        } else {
            recvCipher
        }

        val ad = buildTransportAssociatedData(
            sessionId = frame.sessionId,
            senderId = frame.senderId,
            recipientId = frame.recipientId,
            maxHops = frame.maxHops,
            counter = counter,
        )

        candidateCipher.setNonce(counter)
        val plaintext = try {
            candidateCipher.decryptWithAd(ad, parsed.ciphertextAndTag)
        } catch (e: NoiseCryptoException) {
            if (candidateCipher !== recvCipher) {
                candidateCipher.zeroize()
            }
            throw e
        }

        // Authentication succeeded: commit epoch & monotonic counter advancement
        if (candidateCipher !== recvCipher) {
            recvCipher.zeroize()
            recvCipher = candidateCipher
            recvEpoch = targetEpoch
        }
        nextExpectedRecvCounter = counter + 1uL
        return plaintext
    }

    /**
     * Manually triggers a Noise `rekey()` on the send cipher (exposed for explicit testing).
     */
    fun forceRekeySendForTest() {
        checkOpen()
        sendCipher.rekey()
    }

    /**
     * Closes the session and zeroes all symmetric keys and handshake hash material.
     */
    fun close() {
        if (closed) return
        closed = true
        sendCipher.zeroize()
        recvCipher.zeroize()
        NoiseCryptoHelpers.secureZero(handshakeHash)
    }

    private fun checkOpen() {
        if (closed) throw NoiseProtocolException("NoiseTransportSession is closed")
    }

    companion object {
        const val DEFAULT_REKEY_INTERVAL: Long = 1_000L
        const val MAX_COUNTER_SKIP: Long = 10_000L
        const val MAX_EPOCH_SKIP: Long = 8L

        fun deriveSessionId(handshakeHash: ByteArray): String {
            require(handshakeHash.size >= 16) { "Handshake hash must be at least 16 bytes" }
            return "ct-${CryptoEncoding.toHex(handshakeHash.copyOfRange(0, 16))}"
        }

        /**
         * Canonical length-prefixed AEAD associated data binding single-hop invariants and
         * frame envelope headers to every encrypted transport frame.
         */
        fun buildTransportAssociatedData(
            sessionId: String,
            senderId: String,
            recipientId: String,
            maxHops: Int,
            counter: ULong,
        ): ByteArray {
            val parts = listOf(
                "CT-E2EE-v1".encodeToByteArray(),
                sessionId.encodeToByteArray(),
                senderId.encodeToByteArray(),
                recipientId.encodeToByteArray(),
                "hopCount=1".encodeToByteArray(),
                "maxHops=$maxHops".encodeToByteArray(),
                NoiseWireCodec.uLongToBigEndian(counter),
            )
            val totalLen = parts.sumOf { 4 + it.size }
            val out = ByteArray(totalLen)
            var offset = 0
            for (part in parts) {
                val len = part.size
                out[offset] = ((len ushr 24) and 0xff).toByte()
                out[offset + 1] = ((len ushr 16) and 0xff).toByte()
                out[offset + 2] = ((len ushr 8) and 0xff).toByte()
                out[offset + 3] = (len and 0xff).toByte()
                part.copyInto(out, offset + 4)
                offset += 4 + len
            }
            return out
        }
    }
}
