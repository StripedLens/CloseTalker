package com.closetalker.core

import com.closetalker.core.discovery.DiscoveredPeer
import com.closetalker.core.discovery.RadioMedium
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
}
