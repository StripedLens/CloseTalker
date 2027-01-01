package com.closetalker.core

import com.closetalker.core.crypto.CryptoEncoding
import com.closetalker.core.crypto.Ed25519
import com.closetalker.core.crypto.Sha256
import com.closetalker.core.crypto.Sha512
import com.closetalker.core.crypto.X25519
import com.closetalker.core.identity.InMemoryDeviceKeyStorage
import com.closetalker.core.identity.InMemoryIdentityStore
import com.closetalker.core.identity.PeerIdentityCodec
import com.closetalker.core.identity.QrCodeMatrix
import com.closetalker.core.onboarding.AppDestination
import com.closetalker.core.onboarding.OnboardingCoordinator
import com.closetalker.core.onboarding.RadioPermissionGroup
import com.closetalker.core.onboarding.RadioPermissionState
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class CryptoAndIdentityTest {

    @Test
    fun sha256MatchesStandardTestVector() {
        val digest = Sha256.digest("abc".encodeToByteArray())
        assertEquals(
            "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad",
            CryptoEncoding.toHex(digest),
        )
    }

    @Test
    fun sha512MatchesStandardTestVector() {
        val digest = Sha512.digest("abc".encodeToByteArray())
        assertEquals(
            "ddaf35a193617abacc417349ae20413112e6fa4e89a97ea20a9eeee64b55d39a" +
                "2192992a274fc1a836ba3c23a3feebbd454d4423643ce80e2a9ac94fa54ca49f",
            CryptoEncoding.toHex(digest),
        )
    }

    @Test
    fun x25519MatchesRfc7748DiffieHellmanVector() {
        // RFC 7748 Section 6.1 test vector
        val alicePrivate = CryptoEncoding.fromHex(
            "77076d0a7318a57d3c16c17251b26645df4c2f87ebc0992ab177fba51db92c2a",
        )
        val expectedAlicePublic = CryptoEncoding.fromHex(
            "8520f0098930a754748b7ddcb43ef75a0dbf3a0d26381af4eba4a98eaa9b4e6a",
        )
        val bobPrivate = CryptoEncoding.fromHex(
            "5dab087e624a8a4b79e17f8b83800ee66f3bb1292618b6fd1c2f8b27ff88e0eb",
        )
        val expectedBobPublic = CryptoEncoding.fromHex(
            "de9edb7d7b7dc1b4d35b61c2ece435373f8343c85b78674dadfc7e146f882b4f",
        )
        val expectedShared = CryptoEncoding.fromHex(
            "4a5d9d5ba4ce2de1728e3bf480350f25e07e21c947d19e3376f09b3c1e161742",
        )

        val alicePublic = X25519.publicFromPrivate(alicePrivate)
        val bobPublic = X25519.publicFromPrivate(bobPrivate)
        assertContentEquals(expectedAlicePublic, alicePublic)
        assertContentEquals(expectedBobPublic, bobPublic)

        val sharedAlice = X25519.sharedSecret(alicePrivate, bobPublic)
        val sharedBob = X25519.sharedSecret(bobPrivate, alicePublic)
        assertContentEquals(expectedShared, sharedAlice)
        assertContentEquals(expectedShared, sharedBob)
    }

    @Test
    fun ed25519MatchesRfc8032TestVector1AndRejectsTampering() {
        // RFC 8032 Section 7.1 TEST 1 (empty message)
        val seed = CryptoEncoding.fromHex(
            "9d61b19deffd5a60ba844af492ec2cc44449c5697b326919703bac031cae7f60",
        )
        val expectedPublicKey = CryptoEncoding.fromHex(
            "d75a980182b10ab7d54bfed3c964073a0ee172f3daa62325af021a68f707511a",
        )
        val expectedSignature = CryptoEncoding.fromHex(
            "e5564300c360ac729086e2cc806e828a84877f1eb8e5d974d873e06522490155" +
                "5fb8821590a33bacc61e39701cf9b46bd25bf5f0595bbe24655141438e7a100b",
        )

        val pubKey = Ed25519.publicFromSeed(seed)
        assertContentEquals(expectedPublicKey, pubKey)

        val sig = Ed25519.sign(seed, ByteArray(0))
        assertContentEquals(expectedSignature, sig)
        assertTrue(Ed25519.verify(pubKey, ByteArray(0), sig))

        // Tampered message must fail verification
        assertFalse(Ed25519.verify(pubKey, "tampered".encodeToByteArray(), sig))

        // Tampered signature must fail verification
        val badSig = sig.copyOf()
        badSig[0] = (badSig[0].toInt() xor 0x01).toByte()
        assertFalse(Ed25519.verify(pubKey, ByteArray(0), badSig))
    }

    @Test
    fun peerCodeAndQrPayloadAreDeterministicAndVerifiableOffline() {
        val keyStorage = InMemoryDeviceKeyStorage(hardwareBackedFlag = true)
        val keys = keyStorage.getOrCreateKeyPairs()

        val code1 = PeerIdentityCodec.derivePeerCode(keys)
        val code2 = PeerIdentityCodec.derivePeerCode(keys.ed25519PublicKey, keys.x25519PublicKey)
        assertEquals(code1, code2)
        assertTrue(PeerIdentityCodec.isValidPeerCodeFormat(code1), "Invalid peer code format: $code1")

        val qrPayload = PeerIdentityCodec.encodeQrPayload(keys, "Alex Rivera")
        val parsed = PeerIdentityCodec.parseAndVerifyQrPayload(qrPayload)
        assertNotNull(parsed)
        assertTrue(parsed.isCodeVerified)
        assertEquals(code1, parsed.peerCode)
        assertEquals("Alex Rivera", parsed.displayName)
        assertContentEquals(keys.ed25519PublicKey, parsed.ed25519PublicKey)
        assertContentEquals(keys.x25519PublicKey, parsed.x25519PublicKey)

        // Tampering with peer code in QR payload fails verification
        val tampered = qrPayload.replace(code1, "CT-0000-ZZ")
        val parsedTampered = PeerIdentityCodec.parseAndVerifyQrPayload(tampered)
        assertNotNull(parsedTampered)
        assertFalse(parsedTampered.isCodeVerified)
    }

    @Test
    fun qrCodeMatrixGeneratesValidDimensionsAndFinderPatterns() {
        val keyStorage = InMemoryDeviceKeyStorage()
        val keys = keyStorage.getOrCreateKeyPairs()
        val payload = PeerIdentityCodec.encodeQrPayload(keys, "Alex Rivera")
        val matrix = QrCodeMatrix.encode(payload)

        assertTrue(matrix.size >= 21)
        assertTrue((matrix.size - 17) % 4 == 0 && matrix.size <= 57)
        // Top-left finder corners are dark
        assertTrue(matrix.isDark(0, 0))
        assertTrue(matrix.isDark(6, 0))
        assertTrue(matrix.isDark(0, 6))
        assertTrue(matrix.isDark(3, 3))
        assertFalse(matrix.isDark(1, 1))
        // Top-right finder corners
        assertTrue(matrix.isDark(matrix.size - 7, 0))
        assertTrue(matrix.isDark(matrix.size - 1, 0))
        // Bottom-left finder corners
        assertTrue(matrix.isDark(0, matrix.size - 7))
        assertTrue(matrix.isDark(0, matrix.size - 1))
    }

    @Test
    fun onboardingPersistsIdentityReloadsAfterRestartAndEditsNameWithoutRotatingKeys() {
        val keyStorage = InMemoryDeviceKeyStorage(hardwareBackedFlag = true)
        val identityStore = InMemoryIdentityStore()
        var now = 1_700_000_000_000L

        val firstLaunch = OnboardingCoordinator(
            keyStorage = keyStorage,
            identityStore = identityStore,
            clockEpochMs = { now },
        )

        val initial = firstLaunch.currentState()
        assertEquals(AppDestination.ONBOARDING, initial.destination)
        assertNull(initial.identity)
        assertTrue(PeerIdentityCodec.isValidPeerCodeFormat(initial.peerCode))
        assertTrue(initial.hardwareBacked)
        assertFalse(initial.canCompleteOnboarding)

        // Blank display name cannot complete onboarding
        val blankAttempt = firstLaunch.completeOnboarding()
        assertEquals(AppDestination.ONBOARDING, blankAttempt.destination)
        assertNotNull(blankAttempt.displayNameError)

        // Complete onboarding with valid display name
        firstLaunch.updateDisplayNameDraft("Alex Rivera")
        val completed = firstLaunch.completeOnboarding()
        assertEquals(AppDestination.DISCOVERY, completed.destination)
        assertNotNull(completed.identity)
        assertEquals("Alex Rivera", completed.identity.displayName)
        assertTrue(completed.identity.onboardingCompleted)

        // Simulate app restart with same keyStorage and identityStore
        now += 60_000L
        val secondLaunch = OnboardingCoordinator(
            keyStorage = keyStorage,
            identityStore = identityStore,
            clockEpochMs = { now },
        )
        val reloaded = secondLaunch.currentState()
        assertEquals(AppDestination.DISCOVERY, reloaded.destination)
        assertEquals(completed.ed25519PublicKeyHex, reloaded.ed25519PublicKeyHex)
        assertEquals(completed.x25519PublicKeyHex, reloaded.x25519PublicKeyHex)
        assertEquals(completed.peerCode, reloaded.peerCode)
        assertEquals("Alex Rivera", reloaded.identity?.displayName)

        // Edit display name later without changing underlying public key or peer code
        val renamed = secondLaunch.updateDisplayName("Alex R.")
        assertEquals("Alex R.", renamed.identity?.displayName)
        assertEquals(completed.ed25519PublicKeyHex, renamed.ed25519PublicKeyHex)
        assertEquals(completed.x25519PublicKeyHex, renamed.x25519PublicKeyHex)
        assertEquals(completed.peerCode, renamed.peerCode)
        assertTrue(renamed.qrPayload.contains("name=Alex%20R."))
    }

    @Test
    fun radioPermissionStatesTrackGrantedDeniedAndRecoveryWithoutCrashing() {
        val coordinator = OnboardingCoordinator(
            keyStorage = InMemoryDeviceKeyStorage(),
            identityStore = InMemoryIdentityStore(),
            initialBluetoothState = RadioPermissionState.GRANTED,
            initialWifiState = RadioPermissionState.NOT_REQUESTED,
        )

        val state1 = coordinator.currentState()
        assertTrue(state1.hasMissingRadioPermissions)
        assertTrue(state1.radioPermissions.first { it.group == RadioPermissionGroup.BLUETOOTH_LE }.isAllowed)
        assertFalse(state1.radioPermissions.first { it.group == RadioPermissionGroup.WIFI_DIRECT_AND_AWARE }.isAllowed)

        val denied = coordinator.updateRadioPermission(
            RadioPermissionGroup.WIFI_DIRECT_AND_AWARE,
            RadioPermissionState.DENIED_RETRYABLE,
        )
        val wifiDeniedItem = denied.radioPermissions.first { it.group == RadioPermissionGroup.WIFI_DIRECT_AND_AWARE }
        assertTrue(wifiDeniedItem.needsRecovery)
        assertEquals(RadioPermissionState.DENIED_RETRYABLE, wifiDeniedItem.state)

        val permDenied = coordinator.updateRadioPermission(
            RadioPermissionGroup.WIFI_DIRECT_AND_AWARE,
            RadioPermissionState.DENIED_PERMANENTLY,
        )
        assertEquals(
            RadioPermissionState.DENIED_PERMANENTLY,
            permDenied.radioPermissions.first { it.group == RadioPermissionGroup.WIFI_DIRECT_AND_AWARE }.state,
        )

        val recovered = coordinator.updateRadioPermission(
            RadioPermissionGroup.WIFI_DIRECT_AND_AWARE,
            RadioPermissionState.GRANTED,
        )
        assertTrue(recovered.allSupportedRadiosAllowed)
        assertFalse(recovered.hasMissingRadioPermissions)
    }

    @Test
    fun peerVerificationAndIdentityResetRotateKeysAndReturnToOnboarding() {
        val localKeys = InMemoryDeviceKeyStorage()
        val coordinator = OnboardingCoordinator(
            keyStorage = localKeys,
            identityStore = InMemoryIdentityStore(),
        )
        coordinator.updateDisplayNameDraft("Alex Rivera")
        val beforeReset = coordinator.completeOnboarding()

        // Generate a second peer's QR payload and verify it offline
        val remoteKeys = InMemoryDeviceKeyStorage().getOrCreateKeyPairs()
        val remoteQr = PeerIdentityCodec.encodeQrPayload(remoteKeys, "Sam Lee")
        val afterVerify = coordinator.verifyPeerInput(remoteQr)
        assertEquals(1, afterVerify.verifiedPeers.size)
        assertEquals("Sam Lee", afterVerify.verifiedPeers.first().displayName)
        assertEquals(PeerIdentityCodec.derivePeerCode(remoteKeys), afterVerify.verifiedPeers.first().peerCode)

        // Reset local identity: rotates keys and returns to onboarding
        val afterReset = coordinator.resetLocalIdentity()
        assertEquals(AppDestination.ONBOARDING, afterReset.destination)
        assertNull(afterReset.identity)
        assertTrue(afterReset.verifiedPeers.isEmpty())
        assertNotEquals(beforeReset.ed25519PublicKeyHex, afterReset.ed25519PublicKeyHex)
        assertNotEquals(beforeReset.x25519PublicKeyHex, afterReset.x25519PublicKeyHex)
    }
}
