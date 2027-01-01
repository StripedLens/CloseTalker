package com.closetalker.core

import com.closetalker.core.discovery.DiscoveredPeer
import com.closetalker.core.discovery.DiscoveryState
import com.closetalker.core.discovery.PeerDiscoveryListener
import com.closetalker.core.discovery.RadioMedium
import com.closetalker.core.discovery.StubPeerDiscoveryService
import com.closetalker.core.identity.InMemoryIdentityStore
import com.closetalker.core.identity.LocalIdentity
import com.closetalker.core.runtime.CloseTalkerRuntime
import com.closetalker.core.runtime.CoreContractVerifier
import com.closetalker.core.session.DefaultSingleHopSessionManager
import com.closetalker.core.session.SessionStatus
import com.closetalker.core.session.SingleHopSession
import com.closetalker.core.transport.StubRadioTransportAdapter
import com.closetalker.core.transport.TransportFrame
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class CoreContractTest {

    @Test
    fun portableContractVerifierPassesOffline() {
        val report = CoreContractVerifier.runAll()
        assertTrue(
            report.passed,
            "Expected all core contract checks to pass, but failed: ${report.failures}",
        )
        assertTrue(report.checksRun >= 14)
    }

    @Test
    fun localIdentityStoreRoundTripAndClear() {
        val store = InMemoryIdentityStore()
        assertFalse(store.hasIdentity())
        assertNull(store.getIdentity())

        val identity = LocalIdentity(
            deviceId = "dev-a",
            displayName = "Alice",
            publicKeyFingerprint = "SHA256:ALICE",
            createdAtEpochMs = 42L,
        )
        store.saveIdentity(identity)
        assertTrue(store.hasIdentity())
        assertEquals(identity, store.getIdentity())

        store.clearIdentity()
        assertFalse(store.hasIdentity())
        assertNull(store.getIdentity())
    }

    @Test
    fun singleHopConstraintsRejectRelayedPeersAndMultiHopSessions() {
        assertFailsWith<IllegalArgumentException> {
            DiscoveredPeer(
                peerId = "peer-relay",
                displayName = "Relayed Node",
                medium = RadioMedium.WIFI_DIRECT,
                signalStrengthDbm = -70,
                lastSeenEpochMs = 100L,
                isDirectNeighbor = false,
            )
        }

        assertFailsWith<IllegalArgumentException> {
            SingleHopSession(
                sessionId = "s-2",
                localDeviceId = "dev-a",
                remotePeerId = "dev-b",
                medium = RadioMedium.BLUETOOTH_LE,
                status = SessionStatus.CONNECTING,
                hopCount = 2,
            )
        }

        assertFailsWith<IllegalArgumentException> {
            TransportFrame(
                sessionId = "s-1",
                senderId = "dev-a",
                recipientId = "dev-b",
                payload = byteArrayOf(1, 2, 3),
                maxHops = 2,
            )
        }
    }

    @Test
    fun sessionStateMachinePreventsInvalidTransitions() {
        val manager = DefaultSingleHopSessionManager()
        val peer = DiscoveredPeer(
            peerId = "peer-b",
            displayName = "Bob",
            medium = RadioMedium.WIFI_AWARE,
            signalStrengthDbm = -50,
            lastSeenEpochMs = 10L,
        )
        val session = manager.openSession("dev-a", peer)
        manager.closeSession(session.sessionId)

        assertFailsWith<IllegalArgumentException> {
            manager.markConnected(session.sessionId)
        }
    }

    @Test
    fun runtimeReadinessReportsOfflineGuaranteesWhenNoPermissionsGranted() {
        val bleAdapter = StubRadioTransportAdapter(
            medium = RadioMedium.BLUETOOTH_LE,
            supportedByHardware = true,
            permissionGranted = false,
            radioEnabled = true,
        )
        val runtime = CloseTalkerRuntime(
            identityStore = InMemoryIdentityStore(
                LocalIdentity("dev-a", "Alice", "SHA256:ALICE", 1L),
            ),
            transports = listOf(bleAdapter),
        )
        val readiness = runtime.readiness()
        assertTrue(readiness.offlineOnlyMode)
        assertTrue(readiness.singleHopOnly)
        assertTrue(readiness.cloudPushDisabled)
        assertTrue(readiness.identityInitialized)
        assertEquals(1, readiness.registeredTransports.size)
        assertFalse(readiness.registeredTransports.first().isReady)
    }

    @Test
    fun transportFrameEnforcesPayloadBoundsIdentifierRulesAndStrictUtf8() {
        val exactMaxFrame = TransportFrame(
            sessionId = "s_1:a.b-c",
            senderId = "AA:BB:CC:DD:EE:FF",
            recipientId = "7c8e1000-4a3b-4c5d-9e6f-102030405060",
            payload = ByteArray(CoreLimits.MAX_PAYLOAD_BYTES),
            maxHops = 1,
        )
        assertEquals(CoreLimits.MAX_PAYLOAD_BYTES, exactMaxFrame.payload.size)

        assertFailsWith<IllegalArgumentException> {
            TransportFrame(
                sessionId = "s-1",
                senderId = "dev-a",
                recipientId = "dev-b",
                payload = ByteArray(CoreLimits.MAX_PAYLOAD_BYTES + 1),
                maxHops = 1,
            )
        }

        val oversizedId = "a".repeat(CoreLimits.MAX_IDENTIFIER_LENGTH + 1)
        assertFailsWith<IllegalArgumentException> {
            TransportFrame(
                sessionId = oversizedId,
                senderId = "dev-a",
                recipientId = "dev-b",
                payload = byteArrayOf(1),
            )
        }
        assertFailsWith<IllegalArgumentException> {
            TransportFrame(
                sessionId = "s-1",
                senderId = "bad|sender",
                recipientId = "dev-b",
                payload = byteArrayOf(1),
            )
        }
        assertFailsWith<IllegalArgumentException> {
            TransportFrame(
                sessionId = "s-1",
                senderId = "dev-a",
                recipientId = "dev b\n",
                payload = byteArrayOf(1),
            )
        }

        val validUtf8 = TransportFrame.fromUtf8("s-1", "dev-a", "dev-b", "hello-utf8-\u00e9")
        assertEquals("hello-utf8-\u00e9", validUtf8.payloadAsUtf8())

        val invalidUtf8 = TransportFrame(
            sessionId = "s-1",
            senderId = "dev-a",
            recipientId = "dev-b",
            payload = byteArrayOf(0xC3.toByte(), 0x28.toByte()),
        )
        assertFailsWith<CharacterCodingException> {
            invalidUtf8.payloadAsUtf8()
        }
    }

    @Test
    fun discoveredPeerEnforcesIdentifierDisplayNameRssiAndTimestampBounds() {
        val validMinBoundary = DiscoveredPeer(
            peerId = "a".repeat(CoreLimits.MAX_IDENTIFIER_LENGTH),
            displayName = "N".repeat(CoreLimits.MAX_DISPLAY_NAME_LENGTH),
            medium = RadioMedium.BLUETOOTH_LE,
            signalStrengthDbm = CoreLimits.MIN_RSSI_DBM,
            lastSeenEpochMs = 0L,
        )
        assertEquals(CoreLimits.MIN_RSSI_DBM, validMinBoundary.signalStrengthDbm)

        val validMaxBoundary = DiscoveredPeer(
            peerId = "AA:BB:CC:DD:EE:FF",
            displayName = "Field Radio 1",
            medium = RadioMedium.WIFI_DIRECT,
            signalStrengthDbm = CoreLimits.MAX_RSSI_DBM,
            lastSeenEpochMs = 1_000L,
        )
        assertEquals(CoreLimits.MAX_RSSI_DBM, validMaxBoundary.signalStrengthDbm)

        val validNullRssi = DiscoveredPeer(
            peerId = "peer-null-rssi",
            displayName = "Unknown RSSI",
            medium = RadioMedium.LOCAL_WIFI,
            signalStrengthDbm = null,
            lastSeenEpochMs = 500L,
        )
        assertNull(validNullRssi.signalStrengthDbm)

        assertFailsWith<IllegalArgumentException> {
            DiscoveredPeer(
                peerId = "p".repeat(CoreLimits.MAX_IDENTIFIER_LENGTH + 1),
                displayName = "Valid",
                medium = RadioMedium.BLUETOOTH_LE,
                signalStrengthDbm = -60,
                lastSeenEpochMs = 1L,
            )
        }
        assertFailsWith<IllegalArgumentException> {
            DiscoveredPeer(
                peerId = "peer\u0000id",
                displayName = "Valid",
                medium = RadioMedium.BLUETOOTH_LE,
                signalStrengthDbm = -60,
                lastSeenEpochMs = 1L,
            )
        }
        assertFailsWith<IllegalArgumentException> {
            DiscoveredPeer(
                peerId = "peer-1",
                displayName = "D".repeat(CoreLimits.MAX_DISPLAY_NAME_LENGTH + 1),
                medium = RadioMedium.BLUETOOTH_LE,
                signalStrengthDbm = -60,
                lastSeenEpochMs = 1L,
            )
        }
        assertFailsWith<IllegalArgumentException> {
            DiscoveredPeer(
                peerId = "peer-1",
                displayName = "Line1\nLine2",
                medium = RadioMedium.BLUETOOTH_LE,
                signalStrengthDbm = -60,
                lastSeenEpochMs = 1L,
            )
        }
        assertFailsWith<IllegalArgumentException> {
            DiscoveredPeer(
                peerId = "peer-1",
                displayName = "Esc\u001b[31mRed",
                medium = RadioMedium.BLUETOOTH_LE,
                signalStrengthDbm = -60,
                lastSeenEpochMs = 1L,
            )
        }
        assertFailsWith<IllegalArgumentException> {
            DiscoveredPeer(
                peerId = "peer-1",
                displayName = "Too Weak",
                medium = RadioMedium.BLUETOOTH_LE,
                signalStrengthDbm = CoreLimits.MIN_RSSI_DBM - 1,
                lastSeenEpochMs = 1L,
            )
        }
        assertFailsWith<IllegalArgumentException> {
            DiscoveredPeer(
                peerId = "peer-1",
                displayName = "Too Strong",
                medium = RadioMedium.BLUETOOTH_LE,
                signalStrengthDbm = CoreLimits.MAX_RSSI_DBM + 1,
                lastSeenEpochMs = 1L,
            )
        }
        assertFailsWith<IllegalArgumentException> {
            DiscoveredPeer(
                peerId = "peer-1",
                displayName = "Negative Time",
                medium = RadioMedium.BLUETOOTH_LE,
                signalStrengthDbm = -50,
                lastSeenEpochMs = -1L,
            )
        }
    }

    @Test
    fun stubPeerDiscoveryServiceEnforcesCapacityWithLruEviction() {
        val service = StubPeerDiscoveryService(maxPeers = 3)
        val lostPeers = mutableListOf<String>()
        service.startDiscovery(
            object : PeerDiscoveryListener {
                override fun onPeerDiscovered(peer: DiscoveredPeer) = Unit
                override fun onPeerLost(peerId: String) {
                    lostPeers.add(peerId)
                }

                override fun onDiscoveryStateChanged(state: DiscoveryState) = Unit
            },
        )

        val p1 = DiscoveredPeer("peer-1", "Peer 1", RadioMedium.BLUETOOTH_LE, -55, 100L)
        val p2 = DiscoveredPeer("peer-2", "Peer 2", RadioMedium.BLUETOOTH_LE, -60, 200L)
        val p3 = DiscoveredPeer("peer-3", "Peer 3", RadioMedium.BLUETOOTH_LE, -65, 300L)
        val p4 = DiscoveredPeer("peer-4", "Peer 4", RadioMedium.BLUETOOTH_LE, -70, 400L)

        service.simulatePeerFound(p1)
        service.simulatePeerFound(p2)
        service.simulatePeerFound(p3)
        // Re-discover p1 so p2 becomes the least recently seen entry.
        service.simulatePeerFound(p1.copy(signalStrengthDbm = -50, lastSeenEpochMs = 350L))
        service.simulatePeerFound(p4)

        assertEquals(3, service.currentPeers().size)
        assertEquals(listOf("peer-3", "peer-1", "peer-4"), service.currentPeers().map { it.peerId })
        assertEquals(listOf("peer-2"), lostPeers)
    }

    @Test
    fun sessionManagerBoundsActiveSessionsAndEvictsTerminatedSessions() {
        val manager = DefaultSingleHopSessionManager(maxActiveSessions = 3)
        val peers = (1..4).map { idx ->
            DiscoveredPeer("peer-$idx", "Peer $idx", RadioMedium.WIFI_DIRECT, -55, idx * 100L)
        }

        val opened = peers.take(3).map { manager.openSession("local-dev", it) }
        assertEquals(3, manager.activeSessions().size)
        assertEquals(3, manager.storedSessionCount())

        // Opening a 4th concurrent session must fail while 3 are active.
        assertFailsWith<IllegalStateException> {
            manager.openSession("local-dev", peers[3])
        }

        // Closing a session immediately evicts it from storage and frees capacity.
        val terminated = manager.closeSession(opened[0].sessionId)
        assertEquals(SessionStatus.TERMINATED, terminated.status)
        assertNull(manager.getSession(opened[0].sessionId))
        assertEquals(2, manager.storedSessionCount())

        val replacement = manager.openSession("local-dev", peers[3])
        assertEquals(3, manager.storedSessionCount())
        manager.closeSession(opened[1].sessionId)
        manager.closeSession(opened[2].sessionId)
        manager.closeSession(replacement.sessionId)
        assertEquals(0, manager.storedSessionCount())

        // Repeated open/close churn well past the cap keeps memory usage flat.
        repeat(20) { iteration ->
            val s = manager.openSession("local-dev", peers[iteration % peers.size])
            manager.markConnected(s.sessionId)
            manager.closeSession(s.sessionId)
        }
        assertEquals(0, manager.activeSessions().size)
        assertEquals(0, manager.storedSessionCount())
    }
}
