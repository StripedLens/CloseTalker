package com.closetalker.core

import com.closetalker.core.crypto.CryptoEncoding
import com.closetalker.core.crypto.InMemoryNoiseKeyStorage
import com.closetalker.core.crypto.NoiseAuthenticationException
import com.closetalker.core.crypto.NoiseCipherState
import com.closetalker.core.crypto.NoiseCryptoHelpers
import com.closetalker.core.crypto.NoiseHandshakeState
import com.closetalker.core.crypto.NoisePattern
import com.closetalker.core.crypto.NoiseProtocolException
import com.closetalker.core.crypto.NoiseReplayException
import com.closetalker.core.crypto.NoiseSymmetricState
import com.closetalker.core.crypto.NoiseTransportSession
import com.closetalker.core.crypto.NoiseWireCodec
import com.closetalker.core.crypto.P256KeyPair
import com.closetalker.core.crypto.PlatformCrypto
import com.closetalker.core.discovery.DiscoveredPeer
import com.closetalker.core.discovery.RadioMedium
import com.closetalker.core.identity.InMemoryPeerTrustStore
import com.closetalker.core.messaging.DirectChatEngine
import com.closetalker.core.messaging.DirectPacketCodec
import com.closetalker.core.messaging.InMemoryDirectLinkBus
import com.closetalker.core.messaging.IncomingFrameOutcome
import com.closetalker.core.messaging.LinkBusTransportAdapter
import com.closetalker.core.messaging.MessagePacket
import com.closetalker.core.session.DefaultSingleHopSessionManager
import com.closetalker.core.session.SessionStatus
import com.closetalker.core.storage.DeliveryState
import com.closetalker.core.transport.TransportFrame
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class NoiseProtocolTest {

    @Test
    fun platformSha256HmacAndHkdfMatchStandardVectors() {
        // FIPS 180-4 SHA-256("abc")
        val sha = PlatformCrypto.sha256("abc".encodeToByteArray())
        assertEquals(
            "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad",
            CryptoEncoding.toHex(sha),
        )

        // RFC 4231 Test Case 2: HMAC-SHA256("Jefe", "what do ya want for nothing?")
        val hmac = PlatformCrypto.hmacSha256(
            key = "Jefe".encodeToByteArray(),
            data = "what do ya want for nothing?".encodeToByteArray(),
        )
        assertEquals(
            "5bdcc146bf60754e6a042426089575c75a003f089d2739839dec58b964ec3843",
            CryptoEncoding.toHex(hmac),
        )

        // Deterministic Noise HKDF-SHA256 outputs
        val ck = ByteArray(32) { it.toByte() }
        val ikm = "noise-hkdf-input".encodeToByteArray()
        val out2 = NoiseCryptoHelpers.hkdfSha256(ck, ikm, 2)
        val out3 = NoiseCryptoHelpers.hkdfSha256(ck, ikm, 3)
        assertEquals(2, out2.size)
        assertEquals(3, out3.size)
        assertContentEquals(out2[0], out3[0])
        assertContentEquals(out2[1], out3[1])
        assertEquals(32, out3[2].size)
    }

    @Test
    fun platformAes256GcmMatchesNistVectorAndNoiseNonceEncoding() {
        // NIST SP 800-38D AES-256-GCM Test Case 14 (12-byte IV, 0-byte AAD, 16-byte plaintext)
        val key = CryptoEncoding.fromHex(
            "0000000000000000000000000000000000000000000000000000000000000000",
        )
        val iv = CryptoEncoding.fromHex("000000000000000000000000")
        val pt = CryptoEncoding.fromHex("00000000000000000000000000000000")
        val expectedCt = CryptoEncoding.fromHex("cea7403d4d606b6e074ec5d3baf39d18")
        val expectedTag = CryptoEncoding.fromHex("d0d1c8a799996bf0265b98b5d48ab919")

        val sealed = PlatformCrypto.aes256GcmEncrypt(key, iv, ByteArray(0), pt)
        assertEquals(32, sealed.size)
        assertContentEquals(expectedCt, sealed.copyOfRange(0, 16))
        assertContentEquals(expectedTag, sealed.copyOfRange(16, 32))

        val opened = PlatformCrypto.aes256GcmDecrypt(key, iv, ByteArray(0), sealed)
        assertContentEquals(pt, opened)

        // Noise Section 4.1 AESGCM nonce format: 4 zero bytes || 8-byte big-endian counter
        val nonceEncoded = NoiseCryptoHelpers.encodeNoiseAesGcmNonce(0x0102030405060708uL)
        assertEquals("000000000102030405060708", CryptoEncoding.toHex(nonceEncoded))
    }

    @Test
    fun p256CanonicalSec1EncodingAndRfc5903EcdhVectorMatch() {
        // RFC 5903 Section 8.1 (256-bit Random ECP Group / NIST P-256)
        val dI = CryptoEncoding.fromHex(
            "c88f01f510d9ac3f70a292daa2316de544e9aab8afe84049c62a9c57862d1433",
        )
        val expectedPubI = CryptoEncoding.fromHex(
            "04" +
                "dad0b65394221cf9b051e1feca5787d098dfe637fc90b9ef945d0c3772581180" +
                "5271a0461cdb8252d61f1c456fa3e59ab1f45b33accf5f58389e0577b8990bb3",
        )
        val dR = CryptoEncoding.fromHex(
            "c6ef9c5d78ae012a011164acb397ce2088685d8f06bf9be0b283ab46476bee53",
        )
        val expectedPubR = CryptoEncoding.fromHex(
            "04" +
                "d12dfb5289c8d4f81208b70270398c342296970a0bccb74c736fc7554494bf63" +
                "56fbf3ca366cc23e8157854c13c58d6aac23f046ada30f8353e74f33039872ab",
        )
        val expectedSharedX = CryptoEncoding.fromHex(
            "d6840f6b42f6edafd13116e0e12565202fef8e9ece7dce03812464d04b9442de",
        )

        val pubI = PlatformCrypto.p256PublicKeyFromPrivate(dI)
        val pubR = PlatformCrypto.p256PublicKeyFromPrivate(dR)
        assertContentEquals(expectedPubI, pubI)
        assertContentEquals(expectedPubR, pubR)
        assertTrue(PlatformCrypto.validateP256PublicKey(pubI))
        assertTrue(PlatformCrypto.validateP256PublicKey(pubR))

        val sharedIR = PlatformCrypto.p256Ecdh(dI, pubR)
        val sharedRI = PlatformCrypto.p256Ecdh(dR, pubI)
        assertContentEquals(expectedSharedX, sharedIR)
        assertContentEquals(expectedSharedX, sharedRI)

        // Reject invalid SEC1 encodings (wrong length, compressed prefix, off-curve point)
        assertFalse(PlatformCrypto.validateP256PublicKey(ByteArray(32)))
        assertFalse(PlatformCrypto.validateP256PublicKey(pubI.copyOf().also { it[0] = 0x02 }))
        val offCurve = pubI.copyOf().also { it[64] = (it[64].toInt() xor 0x01).toByte() }
        assertFalse(PlatformCrypto.validateP256PublicKey(offCurve))
        assertFailsWith<NoiseAuthenticationException> {
            PlatformCrypto.p256Ecdh(dI, offCurve)
        }
    }

    @Test
    fun cipherStateAndSymmetricStateVerifyRekeyAndNonceSemantics() {
        val key = CryptoEncoding.fromHex(
            "0102030405060708090a0b0c0d0e0f101112131415161718191a1b1c1d1e1f20",
        )
        val sender = NoiseCipherState(key)
        val receiver = NoiseCipherState(key)
        val ad = "associated-data".encodeToByteArray()

        val ct0 = sender.encryptWithAd(ad, "msg-0".encodeToByteArray())
        assertEquals(1uL, sender.currentNonce())
        assertEquals("msg-0", receiver.decryptWithAd(ad, ct0).decodeToString())
        assertEquals(1uL, receiver.currentNonce())

        // Failed decryption must NOT advance receiver nonce
        val badCt = ct0.copyOf().also { it[0] = (it[0].toInt() xor 0xff).toByte() }
        assertFailsWith<NoiseAuthenticationException> {
            receiver.decryptWithAd(ad, badCt)
        }
        assertEquals(1uL, receiver.currentNonce())

        // Rekey changes symmetric key deterministically on both sides
        sender.rekey()
        receiver.rekey()
        val ct1 = sender.encryptWithAd(ad, "post-rekey".encodeToByteArray())
        assertEquals("post-rekey", receiver.decryptWithAd(ad, ct1).decodeToString())

        // Un-rekeyed peer with old key cannot decrypt post-rekey ciphertext
        val stalePeer = NoiseCipherState(key)
        stalePeer.setNonce(1uL)
        assertFailsWith<NoiseAuthenticationException> {
            stalePeer.decryptWithAd(ad, ct1)
        }

        // SymmetricState determinism check
        val sym1 = NoiseSymmetricState(NoisePattern.XX.protocolName)
        val sym2 = NoiseSymmetricState(NoisePattern.XX.protocolName)
        sym1.mixHash(NoiseHandshakeState.DEFAULT_SINGLE_HOP_PROLOGUE)
        sym2.mixHash(NoiseHandshakeState.DEFAULT_SINGLE_HOP_PROLOGUE)
        sym1.mixKey(key)
        sym2.mixKey(key)
        val enc = sym1.encryptAndHash("handshake-payload".encodeToByteArray())
        val dec = sym2.decryptAndHash(enc)
        assertEquals("handshake-payload", dec.decodeToString())
        assertContentEquals(sym1.getHandshakeHash(), sym2.getHandshakeHash())
    }

    @Test
    fun deterministicNoiseXXAndIKHandshakesProduceMatchingTranscriptsAndRejectPrologueMismatch() {
        // Fixed NIST P-256 test scalars for deterministic cross-platform verification
        val aliceStaticPriv = CryptoEncoding.fromHex(
            "c88f01f510d9ac3f70a292daa2316de544e9aab8afe84049c62a9c57862d1433",
        )
        val bobStaticPriv = CryptoEncoding.fromHex(
            "c6ef9c5d78ae012a011164acb397ce2088685d8f06bf9be0b283ab46476bee53",
        )
        val aliceEphPriv = CryptoEncoding.fromHex(
            "1111111111111111111111111111111111111111111111111111111111111111",
        )
        val bobEphPriv = CryptoEncoding.fromHex(
            "2222222222222222222222222222222222222222222222222222222222222222",
        )

        val aliceKeys = InMemoryNoiseKeyStorage(initialPrivateKey = aliceStaticPriv)
        val bobKeys = InMemoryNoiseKeyStorage(initialPrivateKey = bobStaticPriv)
        val aliceEph = P256KeyPair(aliceEphPriv.copyOf(), PlatformCrypto.p256PublicKeyFromPrivate(aliceEphPriv))
        val bobEph = P256KeyPair(bobEphPriv.copyOf(), PlatformCrypto.p256PublicKeyFromPrivate(bobEphPriv))

        // --- Noise_XX ---
        val xxInit = NoiseHandshakeState(
            pattern = NoisePattern.XX,
            isInitiator = true,
            localStaticKeys = aliceKeys,
            ephemeralKeyGenerator = { aliceEph },
        )
        val xxResp = NoiseHandshakeState(
            pattern = NoisePattern.XX,
            isInitiator = false,
            localStaticKeys = bobKeys,
            ephemeralKeyGenerator = { bobEph },
        )

        val m1 = xxInit.writeMessage("hello-1".encodeToByteArray())
        assertEquals("hello-1", xxResp.readMessage(m1.bytes).bytes.decodeToString())

        val m2 = xxResp.writeMessage("hello-2".encodeToByteArray())
        assertEquals("hello-2", xxInit.readMessage(m2.bytes).bytes.decodeToString())

        val m3 = xxInit.writeMessage("hello-3".encodeToByteArray())
        val m3Read = xxResp.readMessage(m3.bytes)
        assertEquals("hello-3", m3Read.bytes.decodeToString())

        val xxAlice = m3.transportSession!!
        val xxBob = m3Read.transportSession!!
        assertContentEquals(xxAlice.getHandshakeHash(), xxBob.getHandshakeHash())
        assertEquals(xxAlice.sessionId, xxBob.sessionId)
        assertContentEquals(bobKeys.getOrCreateStaticPublicKey(), xxAlice.getRemoteStaticPublicKey())
        assertContentEquals(aliceKeys.getOrCreateStaticPublicKey(), xxBob.getRemoteStaticPublicKey())

        // Verify ephemeral private keys were zeroized upon handshake completion
        assertTrue(NoiseCryptoHelpers.isAllZero(aliceEph.privateKey))
        assertTrue(NoiseCryptoHelpers.isAllZero(bobEph.privateKey))

        // Bidirectional transport round-trip
        val f1 = xxAlice.encryptFrame("alice", "bob", "from-alice".encodeToByteArray())
        assertEquals("from-alice", xxBob.decryptFrame(f1).decodeToString())
        val f2 = xxBob.encryptFrame("bob", "alice", "from-bob".encodeToByteArray())
        assertEquals("from-bob", xxAlice.decryptFrame(f2).decodeToString())

        // --- Noise_IK (0-RTT payload in msg 1 using pinned Bob static key) ---
        val ikInit = NoiseHandshakeState(
            pattern = NoisePattern.IK,
            isInitiator = true,
            localStaticKeys = aliceKeys,
            remoteStaticPublicKey = bobKeys.getOrCreateStaticPublicKey(),
            ephemeralKeyGenerator = { P256KeyPair(aliceEphPriv.copyOf(), PlatformCrypto.p256PublicKeyFromPrivate(aliceEphPriv)) },
        )
        val ikResp = NoiseHandshakeState(
            pattern = NoisePattern.IK,
            isInitiator = false,
            localStaticKeys = bobKeys,
            ephemeralKeyGenerator = { P256KeyPair(bobEphPriv.copyOf(), PlatformCrypto.p256PublicKeyFromPrivate(bobEphPriv)) },
        )

        val ikM1 = ikInit.writeMessage("0rtt-reconnect".encodeToByteArray())
        assertEquals("0rtt-reconnect", ikResp.readMessage(ikM1.bytes).bytes.decodeToString())
        val ikM2 = ikResp.writeMessage("ik-ack".encodeToByteArray())
        val ikM2Read = ikInit.readMessage(ikM2.bytes)
        assertEquals("ik-ack", ikM2Read.bytes.decodeToString())

        val ikAlice = ikM2Read.transportSession!!
        val ikBob = ikM2.transportSession!!
        assertContentEquals(ikAlice.getHandshakeHash(), ikBob.getHandshakeHash())
        assertEquals(ikAlice.sessionId, ikBob.sessionId)
        assertNotEquals(xxAlice.sessionId, ikAlice.sessionId)

        // --- Single-hop prologue mismatch must fail handshake authentication ---
        val badPrologueInit = NoiseHandshakeState(
            pattern = NoisePattern.XX,
            isInitiator = true,
            localStaticKeys = aliceKeys,
            prologue = NoiseHandshakeState.singleHopPrologue(hopCount = 1, maxHops = 2),
        )
        val goodPrologueResp = NoiseHandshakeState(
            pattern = NoisePattern.XX,
            isInitiator = false,
            localStaticKeys = bobKeys,
            prologue = NoiseHandshakeState.DEFAULT_SINGLE_HOP_PROLOGUE,
        )
        val badM1 = badPrologueInit.writeMessage()
        goodPrologueResp.readMessage(badM1.bytes)
        val respM2 = goodPrologueResp.writeMessage()
        assertFailsWith<NoiseAuthenticationException> {
            badPrologueInit.readMessage(respM2.bytes)
        }

        xxAlice.close()
        xxBob.close()
        ikAlice.close()
        ikBob.close()
    }

    @Test
    fun transportSessionRejectsTamperingReplaysAndHandlesPeriodicRekeying() {
        val aliceKeys = InMemoryNoiseKeyStorage()
        val bobKeys = InMemoryNoiseKeyStorage()

        val init = NoiseHandshakeState(NoisePattern.XX, true, aliceKeys, rekeyInterval = 3L)
        val resp = NoiseHandshakeState(NoisePattern.XX, false, bobKeys, rekeyInterval = 3L)
        resp.readMessage(init.writeMessage().bytes)
        init.readMessage(resp.writeMessage().bytes)
        val m3 = init.writeMessage()
        val aliceSession = m3.transportSession!!
        val bobSession = resp.readMessage(m3.bytes).transportSession!!

        // Send 7 frames spanning 2 periodic rekey boundaries (at counters 3 and 6)
        val frames = mutableListOf<TransportFrame>()
        for (i in 0 until 7) {
            val frame = aliceSession.encryptFrame("alice", "bob", "payload-$i".encodeToByteArray())
            frames.add(frame)
        }
        assertEquals(2L, aliceSession.currentSendEpoch())

        // Decrypt frame 0
        assertEquals("payload-0", bobSession.decryptFrame(frames[0]).decodeToString())

        // Replay of frame 0 must fail with NoiseReplayException
        assertFailsWith<NoiseReplayException> {
            bobSession.decryptFrame(frames[0])
        }

        // Tampered ciphertext bit-flip must fail authentication
        val tamperedCt = frames[1].copy(
            payload = frames[1].payload.copyOf().also { it[9] = (it[9].toInt() xor 0x01).toByte() },
        )
        assertFailsWith<NoiseAuthenticationException> {
            bobSession.decryptFrame(tamperedCt)
        }

        // Tampered auth tag bit-flip must fail authentication
        val tamperedTag = frames[1].copy(
            payload = frames[1].payload.copyOf().also { it[it.lastIndex] = (it[it.lastIndex].toInt() xor 0x80).toByte() },
        )
        assertFailsWith<NoiseAuthenticationException> {
            bobSession.decryptFrame(tamperedTag)
        }

        // Tampered associated data (senderId, recipientId, sessionId) must fail authentication
        assertFailsWith<NoiseAuthenticationException> {
            bobSession.decryptFrame(frames[1].copy(senderId = "mallory"))
        }
        assertFailsWith<NoiseAuthenticationException> {
            bobSession.decryptFrame(frames[1].copy(recipientId = "charlie"))
        }
        assertFailsWith<NoiseAuthenticationException> {
            bobSession.decryptFrame(frames[1].copy(sessionId = "ct-00000000000000000000000000000000"))
        }

        // Valid frame 1 still decrypts after failed tamper attempts
        assertEquals("payload-1", bobSession.decryptFrame(frames[1]).decodeToString())

        // Drop frame 2, decrypt frame 3 (crosses rekey boundary 1 -> epoch 1)
        // First try a tampered frame at the rekey boundary to verify epoch is not corrupted
        val tamperedAtRekey = frames[3].copy(
            payload = frames[3].payload.copyOf().also { it[it.lastIndex] = (it[it.lastIndex].toInt() xor 0x01).toByte() },
        )
        assertFailsWith<NoiseAuthenticationException> {
            bobSession.decryptFrame(tamperedAtRekey)
        }
        assertEquals(0L, bobSession.currentRecvEpoch())

        assertEquals("payload-3", bobSession.decryptFrame(frames[3]).decodeToString())
        assertEquals(1L, bobSession.currentRecvEpoch())

        // Out-of-order replay of dropped frame 2 (counter 2 < nextExpected 4) must be rejected
        assertFailsWith<NoiseReplayException> {
            bobSession.decryptFrame(frames[2])
        }

        // Decrypt frame 6 (crosses rekey boundary 2 -> epoch 2)
        assertEquals("payload-6", bobSession.decryptFrame(frames[6]).decodeToString())
        assertEquals(2L, bobSession.currentRecvEpoch())

        // Close zeroes key material and rejects further use
        aliceSession.close()
        bobSession.close()
        assertTrue(aliceSession.isClosed())
        assertFailsWith<NoiseProtocolException> {
            aliceSession.encryptFrame("alice", "bob", "after-close".encodeToByteArray())
        }
    }

    @Test
    fun directChatEngineUpgradesFromNoiseXXToNoiseIKAndRejectsPlaintextFrames() {
        val bus = InMemoryDirectLinkBus()
        val aliceTrust = InMemoryPeerTrustStore()
        val bobTrust = InMemoryPeerTrustStore()
        val aliceSessions = DefaultSingleHopSessionManager()
        val bobSessions = DefaultSingleHopSessionManager()

        val alice = DirectChatEngine(
            localDeviceId = "alice",
            localDisplayName = "Alice",
            transports = listOf(LinkBusTransportAdapter(RadioMedium.WIFI_DIRECT, bus)),
            peerTrustStore = aliceTrust,
            sessionManager = aliceSessions,
        )
        val bob = DirectChatEngine(
            localDeviceId = "bob",
            localDisplayName = "Bob",
            transports = listOf(LinkBusTransportAdapter(RadioMedium.WIFI_DIRECT, bus)),
            peerTrustStore = bobTrust,
            sessionManager = bobSessions,
        )
        bus.registerEndpoint("alice") { frame -> alice.onIncomingFrame(frame, 10_000L, RadioMedium.WIFI_DIRECT) }
        bus.registerEndpoint("bob") { frame -> bob.onIncomingFrame(frame, 10_000L, RadioMedium.WIFI_DIRECT) }

        alice.onPeerDiscovered(DiscoveredPeer("bob", "Bob", RadioMedium.WIFI_DIRECT, -50, 9_500L))
        bob.onPeerDiscovered(DiscoveredPeer("alice", "Alice", RadioMedium.WIFI_DIRECT, -50, 9_500L))

        // 1. First contact: Noise_XX handshake
        assertTrue(alice.selectPeer("bob"))
        val firstAliceNoise = alice.activeNoiseSessionFor("bob")
        val firstBobNoise = bob.activeNoiseSessionFor("alice")
        assertNotNull(firstAliceNoise)
        assertNotNull(firstBobNoise)
        assertEquals(NoisePattern.XX, firstAliceNoise.pattern)
        assertEquals(NoisePattern.XX, firstBobNoise.pattern)
        assertEquals(firstAliceNoise.sessionId, firstBobNoise.sessionId)

        // SingleHopSession is CONNECTED and bound to handshake hash h (not sequential)
        val singleHop = alice.activeSingleHopSessionFor("bob")
        assertNotNull(singleHop)
        assertEquals(SessionStatus.CONNECTED, singleHop.status)
        assertEquals(firstAliceNoise.sessionId, singleHop.sessionId)
        assertEquals(firstAliceNoise.handshakeHashHex, singleHop.handshakeHashHex)

        // Peer static P-256 keys are now pinned in both local trust stores
        assertContentEquals(bob.localStaticP256PublicKey(), aliceTrust.getPinnedPublicKey("bob"))
        assertContentEquals(alice.localStaticP256PublicKey(), bobTrust.getPinnedPublicKey("alice"))

        // Send encrypted message and verify wire frames contain NO plaintext
        val secretText = "Meet at north ridge at 07:00"
        val sent1 = alice.sendMessage(secretText, 10_000L)
        assertEquals(DeliveryState.DELIVERED, sent1.deliveryState)
        assertTrue(
            bus.allTransmittedFrames().none {
                it.payload.decodeToString(throwOnInvalidSequence = false).contains(secretText)
            },
            "Wire frames must never contain plaintext message bodies",
        )

        // Reject unauthenticated / plaintext DirectPacket frames directly
        val plaintextPacket = MessagePacket(
            messageId = "forged-plaintext-1",
            senderId = "alice",
            recipientId = "bob",
            timestampEpochMs = 10_100L,
            body = "unencrypted injection",
        )
        val plaintextFrame = DirectPacketCodec.encode(sessionId = firstBobNoise.sessionId, packet = plaintextPacket)
        assertEquals(
            IncomingFrameOutcome.DROPPED_INVALID_FRAME,
            bob.onIncomingFrame(plaintextFrame, 10_100L),
        )

        // 2. Close sessions and reconnect -> must automatically use Noise_IK (2-message handshake)
        alice.closePeerSession("bob")
        bob.closePeerSession("alice")
        assertTrue(alice.initiateNoiseHandshake("bob", RadioMedium.WIFI_DIRECT))

        val reconnectedAlice = alice.activeNoiseSessionFor("bob")
        val reconnectedBob = bob.activeNoiseSessionFor("alice")
        assertNotNull(reconnectedAlice)
        assertNotNull(reconnectedBob)
        assertEquals(NoisePattern.IK, reconnectedAlice.pattern)
        assertEquals(NoisePattern.IK, reconnectedBob.pattern)
        assertEquals(reconnectedAlice.sessionId, reconnectedBob.sessionId)
        assertNotEquals(firstAliceNoise.sessionId, reconnectedAlice.sessionId)

        val sent2 = alice.sendMessage("Reconnected via Noise_IK!", 11_000L)
        assertEquals(DeliveryState.DELIVERED, sent2.deliveryState)
        assertEquals(2, bob.storage.listMessages(DirectChatEngine.threadIdFor("alice")).size)
    }

    @Test
    fun transportSessionRejectsHugeCounterJumpWithoutRekeyLoopOrEpochAdvance() {
        val aliceKeys = InMemoryNoiseKeyStorage()
        val bobKeys = InMemoryNoiseKeyStorage()

        val init = NoiseHandshakeState(NoisePattern.XX, true, aliceKeys, rekeyInterval = 3L)
        val resp = NoiseHandshakeState(NoisePattern.XX, false, bobKeys, rekeyInterval = 3L)
        resp.readMessage(init.writeMessage().bytes)
        init.readMessage(resp.writeMessage().bytes)
        val m3 = init.writeMessage()
        val aliceSession = m3.transportSession!!
        val bobSession = resp.readMessage(m3.bytes).transportSession!!

        // Spoofed frame with ULong.MAX_VALUE - 1uL must be rejected immediately (no CPU DoS / hang)
        val hugeCounterFrame = TransportFrame(
            sessionId = bobSession.sessionId,
            senderId = "alice",
            recipientId = "bob",
            payload = NoiseWireCodec.encodeTransportPayload(
                counter = ULong.MAX_VALUE - 1uL,
                ciphertextAndTag = ByteArray(32),
            ),
            maxHops = 1,
        )
        assertFailsWith<NoiseAuthenticationException> {
            bobSession.decryptFrame(hugeCounterFrame)
        }
        assertEquals(0L, bobSession.currentRecvEpoch())
        assertEquals(0L, bobSession.currentRecvNextExpectedCounter())

        // Spoofed frame exceeding MAX_EPOCH_SKIP (even within MAX_COUNTER_SKIP) must also be rejected immediately
        val excessiveEpochCounter = (NoiseTransportSession.MAX_EPOCH_SKIP.toULong() + 2uL) * 3uL
        val excessiveEpochFrame = TransportFrame(
            sessionId = bobSession.sessionId,
            senderId = "alice",
            recipientId = "bob",
            payload = NoiseWireCodec.encodeTransportPayload(
                counter = excessiveEpochCounter,
                ciphertextAndTag = ByteArray(32),
            ),
            maxHops = 1,
        )
        assertFailsWith<NoiseAuthenticationException> {
            bobSession.decryptFrame(excessiveEpochFrame)
        }
        assertEquals(0L, bobSession.currentRecvEpoch())
        assertEquals(0L, bobSession.currentRecvNextExpectedCounter())

        // Legitimate frame still decrypts cleanly after rejected spoofed counter jumps
        val validFrame = aliceSession.encryptFrame("alice", "bob", "still-healthy".encodeToByteArray())
        assertEquals("still-healthy", bobSession.decryptFrame(validFrame).decodeToString())
        assertEquals(0L, bobSession.currentRecvEpoch())
        assertEquals(1L, bobSession.currentRecvNextExpectedCounter())

        aliceSession.close()
        bobSession.close()
    }

    @Test
    fun responderRecoversWhenInterruptedHandshakeIsRestartedWithFreshMessageZero() {
        val bus = InMemoryDirectLinkBus()
        val alice = DirectChatEngine(
            localDeviceId = "alice",
            localDisplayName = "Alice",
            transports = listOf(LinkBusTransportAdapter(RadioMedium.WIFI_DIRECT, bus)),
        )
        val bob = DirectChatEngine(
            localDeviceId = "bob",
            localDisplayName = "Bob",
            transports = listOf(LinkBusTransportAdapter(RadioMedium.WIFI_DIRECT, bus)),
        )
        bus.registerEndpoint("alice") { frame -> alice.onIncomingFrame(frame, 10_000L, RadioMedium.WIFI_DIRECT) }
        bus.registerEndpoint("bob") { frame -> bob.onIncomingFrame(frame, 10_000L, RadioMedium.WIFI_DIRECT) }

        alice.onPeerDiscovered(DiscoveredPeer("bob", "Bob", RadioMedium.WIFI_DIRECT, -50, 9_500L))
        bob.onPeerDiscovered(DiscoveredPeer("alice", "Alice", RadioMedium.WIFI_DIRECT, -50, 9_500L))

        // Drop Bob -> Alice so Bob processes message 0 and stalls as responder at messageIndex == 2
        bus.setLinkBlocked("bob", "alice", blocked = true)
        assertTrue(alice.selectPeer("bob"))
        assertEquals(null, alice.activeNoiseSessionFor("bob"))
        assertEquals(null, bob.activeNoiseSessionFor("alice"))

        // Alice resets her side and initiates a fresh handshake once the link recovers
        alice.closePeerSession("bob")
        bus.setLinkBlocked("bob", "alice", blocked = false)
        assertTrue(alice.initiateNoiseHandshake("bob", RadioMedium.WIFI_DIRECT))

        val aliceSession = alice.activeNoiseSessionFor("bob")
        val bobSession = bob.activeNoiseSessionFor("alice")
        assertNotNull(aliceSession)
        assertNotNull(bobSession)
        assertEquals(aliceSession.sessionId, bobSession.sessionId)

        val sent = alice.sendMessage("Recovered after stalled handshake", 11_000L)
        assertEquals(DeliveryState.DELIVERED, sent.deliveryState)
        assertEquals(
            "Recovered after stalled handshake",
            bob.storage.listMessages(DirectChatEngine.threadIdFor("alice")).single().body,
        )
    }
}
