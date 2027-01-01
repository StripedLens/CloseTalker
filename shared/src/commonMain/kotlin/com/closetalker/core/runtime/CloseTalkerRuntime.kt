package com.closetalker.core.runtime

import com.closetalker.core.CoreLimits
import com.closetalker.core.crypto.Ed25519
import com.closetalker.core.crypto.InMemoryNoiseKeyStorage
import com.closetalker.core.crypto.NoiseHandshakeState
import com.closetalker.core.crypto.NoisePattern
import com.closetalker.core.crypto.NoiseReplayException
import com.closetalker.core.crypto.NoiseTransportSession
import com.closetalker.core.crypto.PlatformCrypto
import com.closetalker.core.discovery.DiscoveredPeer
import com.closetalker.core.discovery.DiscoveryState
import com.closetalker.core.discovery.PeerDiscoveryListener
import com.closetalker.core.discovery.RadioMedium
import com.closetalker.core.discovery.StubPeerDiscoveryService
import com.closetalker.core.identity.InMemoryDeviceKeyStorage
import com.closetalker.core.identity.InMemoryIdentityStore
import com.closetalker.core.identity.LocalIdentity
import com.closetalker.core.identity.LocalIdentityStore
import com.closetalker.core.identity.PeerIdentityCodec
import com.closetalker.core.messaging.DirectChatEngine
import com.closetalker.core.messaging.InMemoryDirectLinkBus
import com.closetalker.core.messaging.IncomingFrameOutcome
import com.closetalker.core.messaging.LinkBusTransportAdapter
import com.closetalker.core.onboarding.AppDestination
import com.closetalker.core.onboarding.OnboardingCoordinator
import com.closetalker.core.onboarding.RadioPermissionGroup
import com.closetalker.core.onboarding.RadioPermissionState
import com.closetalker.core.platformName
import com.closetalker.core.session.DefaultSingleHopSessionManager
import com.closetalker.core.session.SessionStateMachine
import com.closetalker.core.session.SessionStatus
import com.closetalker.core.session.SingleHopSession
import com.closetalker.core.storage.DeliveryState
import com.closetalker.core.transport.LinkHealthSnapshot
import com.closetalker.core.transport.RadioDriver
import com.closetalker.core.transport.RadioTransportAdapter
import com.closetalker.core.transport.StubRadioTransportAdapter
import com.closetalker.core.transport.TransportCapability
import com.closetalker.core.transport.TransportCoordinator
import com.closetalker.core.transport.TransportFrame
import com.closetalker.core.transport.TransportStatus

/**
 * Snapshot of CloseTalker's offline runtime readiness displayed by native Android and iOS shells.
 */
data class RuntimeReadiness(
    val platformName: String,
    val offlineOnlyMode: Boolean,
    val singleHopOnly: Boolean,
    val cloudPushDisabled: Boolean,
    val identityInitialized: Boolean,
    val activeSessionCount: Int,
    val isForeground: Boolean,
    val registeredTransports: List<TransportCapability>,
    val summaryStatus: String,
    val linkHealthSnapshots: List<LinkHealthSnapshot> = emptyList(),
)

/**
 * Shared runtime coordinator owned by the native Android and iOS application shells.
 * Performs zero network calls and enforces single-hop offline-only invariants.
 */
class CloseTalkerRuntime(
    val identityStore: LocalIdentityStore = InMemoryIdentityStore(),
    val sessionManager: SessionStateMachine = DefaultSingleHopSessionManager(),
    transports: List<RadioTransportAdapter> = emptyList(),
    val transportCoordinator: TransportCoordinator? = null,
) {
    private val transportAdapters = transports.toMutableList()
    private var foreground: Boolean = false

    init {
        transportCoordinator?.registeredDrivers()?.forEach { driver ->
            if (transportAdapters.none { it.medium == driver.medium }) {
                transportAdapters.add(driver)
            }
        }
    }

    fun registerTransport(adapter: RadioTransportAdapter) {
        if (transportAdapters.none { it.medium == adapter.medium }) {
            transportAdapters.add(adapter)
        }
        if (adapter is RadioDriver) {
            transportCoordinator?.registerDriver(adapter)
        }
    }

    fun registeredAdapters(): List<RadioTransportAdapter> = transportAdapters.toList()

    fun onForeground() {
        foreground = true
        if (transportCoordinator != null) {
            transportCoordinator.startDiscovery()
        } else {
            transportAdapters.forEach { adapter ->
                val isHighPower = (adapter as? RadioDriver)?.isHighPower == true
                if (!isHighPower && adapter.capability().isReady) {
                    adapter.start()
                }
            }
        }
    }

    fun onBackground() {
        foreground = false
        if (transportCoordinator != null) {
            transportCoordinator.pauseAll()
        } else {
            transportAdapters.forEach { adapter ->
                if (adapter.status == TransportStatus.ACTIVE) {
                    adapter.stop()
                }
            }
        }
    }

    fun readiness(): RuntimeReadiness {
        val capabilities = transportAdapters.map { it.capability() }
        val healthSnapshots = transportCoordinator?.allLinkHealth().orEmpty()
        val identityReady = identityStore.hasIdentity()
        val summary = when {
            !identityReady -> "Offline runtime ready (local identity pending)"
            capabilities.isEmpty() -> "Offline runtime ready (no radio adapters registered)"
            healthSnapshots.any { it.connectionState.isConnected } -> "Offline direct link active"
            capabilities.any { it.isReady } -> "Offline runtime ready (local radios available)"
            else -> "Offline runtime ready (awaiting radio permissions)"
        }
        return RuntimeReadiness(
            platformName = platformName(),
            offlineOnlyMode = true,
            singleHopOnly = true,
            cloudPushDisabled = true,
            identityInitialized = identityReady,
            activeSessionCount = sessionManager.activeSessions().size,
            isForeground = foreground,
            registeredTransports = capabilities,
            summaryStatus = summary,
            linkHealthSnapshots = healthSnapshots,
        )
    }
}

/**
 * Outcome of executing the portable shared core contract verification suite.
 */
data class ContractVerificationReport(
    val passed: Boolean,
    val checksRun: Int,
    val failures: List<String>,
)

/**
 * Portable contract verifier callable from Kotlin unit tests (commonTest / androidApp)
 * and Swift XCTest suites (iosAppTests) without any network access.
 */
object CoreContractVerifier {
    fun runAll(): ContractVerificationReport {
        val failures = mutableListOf<String>()
        var checks = 0

        fun check(name: String, condition: Boolean) {
            checks += 1
            if (!condition) {
                failures.add(name)
            }
        }

        // 1. Local identity store offline round-trip
        val identityStore = InMemoryIdentityStore()
        check("identity_initially_empty", !identityStore.hasIdentity())
        val identity = LocalIdentity(
            deviceId = "local-device-001",
            displayName = "Field Radio 1",
            publicKeyFingerprint = "SHA256:DEMO-LOCAL-KEY",
            createdAtEpochMs = 1_700_000_000_000L,
        )
        identityStore.saveIdentity(identity)
        check("identity_saved", identityStore.getIdentity() == identity)

        // 2. Peer discovery single-hop contract
        val discovery = StubPeerDiscoveryService()
        var discoveredCount = 0
        var lastState = discovery.state
        val listener = object : PeerDiscoveryListener {
            override fun onPeerDiscovered(peer: DiscoveredPeer) {
                discoveredCount += 1
            }

            override fun onPeerLost(peerId: String) = Unit

            override fun onDiscoveryStateChanged(state: DiscoveryState) {
                lastState = state
            }
        }
        check("discovery_starts", discovery.startDiscovery(listener))
        check("discovery_active_state", lastState == DiscoveryState.ACTIVE)
        val peer = DiscoveredPeer(
            peerId = "peer-002",
            displayName = "Nearby Handset",
            medium = RadioMedium.BLUETOOTH_LE,
            signalStrengthDbm = -58,
            lastSeenEpochMs = 1_700_000_001_000L,
            isDirectNeighbor = true,
        )
        discovery.simulatePeerFound(peer)
        check("discovery_peer_recorded", discoveredCount == 1 && discovery.currentPeers().size == 1)

        // 3. Single-hop session state machine contract
        val sessions = DefaultSingleHopSessionManager()
        val opened = sessions.openSession(identity.deviceId, peer)
        check("session_connecting", opened.status == SessionStatus.CONNECTING && opened.hopCount == 1)
        val connected = sessions.markConnected(opened.sessionId)
        check("session_connected", connected.status == SessionStatus.CONNECTED)
        check("session_active_count", sessions.activeSessions().size == 1)

        // 4. Multi-hop rejection guardrail
        val rejectedMultiHopSession = runCatching {
            SingleHopSession(
                sessionId = "invalid-hop",
                localDeviceId = identity.deviceId,
                remotePeerId = peer.peerId,
                medium = RadioMedium.BLUETOOTH_LE,
                status = SessionStatus.CONNECTING,
                hopCount = 2,
            )
        }.isFailure
        check("reject_multihop_session", rejectedMultiHopSession)

        val rejectedMultiHopFrame = runCatching {
            TransportFrame(
                sessionId = connected.sessionId,
                senderId = identity.deviceId,
                recipientId = peer.peerId,
                payload = "ping".encodeToByteArray(),
                maxHops = 3,
            )
        }.isFailure
        check("reject_multihop_frame", rejectedMultiHopFrame)

        // 5. Radio transport adapter lifecycle & frame send
        val adapter = StubRadioTransportAdapter(
            medium = RadioMedium.BLUETOOTH_LE,
            supportedByHardware = true,
            permissionGranted = true,
            radioEnabled = true,
        )
        val runtime = CloseTalkerRuntime(
            identityStore = identityStore,
            sessionManager = sessions,
            transports = listOf(adapter),
        )
        runtime.onForeground()
        check("adapter_started_on_foreground", adapter.status == TransportStatus.ACTIVE)

        val frame = TransportFrame.fromUtf8(
            sessionId = connected.sessionId,
            senderId = identity.deviceId,
            recipientId = peer.peerId,
            text = "offline-hello",
        )
        check("transport_sends_single_hop_frame", adapter.sendFrame(frame))
        check("transport_recorded_utf8", adapter.recordedFrames().single().payloadAsUtf8() == "offline-hello")

        val readiness = runtime.readiness()
        check("runtime_offline_only", readiness.offlineOnlyMode && readiness.singleHopOnly && readiness.cloudPushDisabled)

        runtime.onBackground()
        check("adapter_paused_on_background", adapter.status == TransportStatus.PAUSED)

        val closed = sessions.closeSession(connected.sessionId)
        check("session_terminated", closed.status == SessionStatus.TERMINATED && sessions.activeSessions().isEmpty())
        discovery.stopDiscovery()
        check("discovery_stopped", discovery.state == DiscoveryState.IDLE)

        // 6. Single-hop framed direct chat, explicit delivery ACK, and zero third-device forwarding
        val bus = InMemoryDirectLinkBus()
        val deviceA = DirectChatEngine(
            localDeviceId = "device-a",
            localDisplayName = "Device A",
            transports = listOf(LinkBusTransportAdapter(RadioMedium.WIFI_DIRECT, bus)),
        )
        val deviceB = DirectChatEngine(
            localDeviceId = "device-b",
            localDisplayName = "Device B",
            transports = listOf(LinkBusTransportAdapter(RadioMedium.WIFI_DIRECT, bus)),
        )
        val deviceC = DirectChatEngine(
            localDeviceId = "device-c",
            localDisplayName = "Device C",
            transports = listOf(LinkBusTransportAdapter(RadioMedium.WIFI_DIRECT, bus)),
        )
        bus.registerEndpoint("device-a") { incoming -> deviceA.onIncomingFrame(incoming, 1_700_000_002_000L) }
        bus.registerEndpoint("device-b") { incoming -> deviceB.onIncomingFrame(incoming, 1_700_000_002_000L) }
        bus.registerEndpoint("device-c") { incoming -> deviceC.onIncomingFrame(incoming, 1_700_000_002_000L) }

        deviceA.onPeerDiscovered(
            DiscoveredPeer("device-b", "Device B", RadioMedium.WIFI_DIRECT, -52, 1_700_000_001_500L),
        )
        deviceB.onPeerDiscovered(
            DiscoveredPeer("device-a", "Device A", RadioMedium.WIFI_DIRECT, -52, 1_700_000_001_500L),
        )
        check("direct_chat_select_peer", deviceA.selectPeer("device-b"))
        val sentDirect = deviceA.sendMessage("Single-hop ping", 1_700_000_002_000L)
        check("direct_chat_ack_delivered", sentDirect.deliveryState == DeliveryState.DELIVERED)
        check(
            "direct_chat_received_by_recipient",
            deviceB.storage.listMessages(DirectChatEngine.threadIdFor("device-a")).size == 1,
        )

        // Third device overhears a frame addressed to device-b and must drop it without forwarding.
        val framesBeforeThirdDevice = bus.allTransmittedFrames().size
        val overheard = bus.allTransmittedFrames().first()
        val thirdDeviceOutcome = deviceC.onIncomingFrame(overheard, 1_700_000_002_100L)
        check("third_device_drops_non_local", thirdDeviceOutcome == IncomingFrameOutcome.DROPPED_NOT_FOR_LOCAL_DEVICE)
        check("third_device_never_forwards", bus.allTransmittedFrames().size == framesBeforeThirdDevice)

        // 7. Cryptographic device identity, Ed25519/X25519 keypairs, peer code, and zero-network onboarding
        val keyStorage = InMemoryDeviceKeyStorage(hardwareBackedFlag = true)
        val keys = keyStorage.getOrCreateKeyPairs()
        val testMessage = "closetalker-offline-verify".encodeToByteArray()
        val signature = keyStorage.signWithEd25519(testMessage)
        check("ed25519_sign_verify", Ed25519.verify(keys.ed25519PublicKey, testMessage, signature))
        val peerCode = PeerIdentityCodec.derivePeerCode(keys)
        check("peer_code_valid_format", PeerIdentityCodec.isValidPeerCodeFormat(peerCode))

        val onboardingStore = InMemoryIdentityStore()
        val coordinator = OnboardingCoordinator(
            keyStorage = keyStorage,
            identityStore = onboardingStore,
            clockEpochMs = { 1_700_000_000_000L },
        )
        coordinator.updateDisplayNameDraft("Alex Rivera")
        coordinator.updateRadioPermission(RadioPermissionGroup.BLUETOOTH_LE, RadioPermissionState.GRANTED)
        val completed = coordinator.completeOnboarding()
        check("onboarding_completes_offline", completed.destination == AppDestination.DISCOVERY)
        val renamed = coordinator.updateDisplayName("Alex R.")
        check(
            "display_name_edit_preserves_public_key",
            renamed.ed25519PublicKeyHex == completed.ed25519PublicKeyHex && renamed.peerCode == peerCode,
        )

        // 8. Noise Protocol E2EE over OS-native P-256 + AES-256-GCM + SHA-256
        val aliceNoiseKeys = InMemoryNoiseKeyStorage()
        val bobNoiseKeys = InMemoryNoiseKeyStorage()
        val aliceStaticPub = aliceNoiseKeys.getOrCreateStaticPublicKey()
        val bobStaticPub = bobNoiseKeys.getOrCreateStaticPublicKey()
        check("p256_public_key_valid", PlatformCrypto.validateP256PublicKey(aliceStaticPub) && PlatformCrypto.validateP256PublicKey(bobStaticPub))

        // Noise_XX first-contact handshake
        val xxInit = NoiseHandshakeState(NoisePattern.XX, isInitiator = true, localStaticKeys = aliceNoiseKeys)
        val xxResp = NoiseHandshakeState(NoisePattern.XX, isInitiator = false, localStaticKeys = bobNoiseKeys)
        val xxM1 = xxInit.writeMessage()
        xxResp.readMessage(xxM1.bytes)
        val xxM2 = xxResp.writeMessage()
        xxInit.readMessage(xxM2.bytes)
        val xxM3 = xxInit.writeMessage()
        val xxRespDone = xxResp.readMessage(xxM3.bytes)
        val xxAliceSession = xxM3.transportSession
        val xxBobSession = xxRespDone.transportSession
        check(
            "noise_xx_handshake_complete",
            xxAliceSession != null && xxBobSession != null &&
                xxAliceSession.sessionId == xxBobSession.sessionId &&
                xxAliceSession.handshakeHashHex == xxBobSession.handshakeHashHex,
        )
        if (xxAliceSession != null && xxBobSession != null) {
            val encFrame = xxAliceSession.encryptFrame("alice", "bob", "secret-e2ee-msg".encodeToByteArray())
            check("noise_wire_not_plaintext", !encFrame.payload.decodeToString(throwOnInvalidSequence = false).contains("secret-e2ee-msg"))
            val decBytes = xxBobSession.decryptFrame(encFrame)
            check("noise_transport_roundtrip", decBytes.decodeToString() == "secret-e2ee-msg")

            val replayRejected = runCatching { xxBobSession.decryptFrame(encFrame) }
                .exceptionOrNull() is NoiseReplayException
            check("noise_replay_rejected", replayRejected)

            val tamperedFrame = encFrame.copy(payload = encFrame.payload.copyOf().also { it[it.lastIndex] = (it[it.lastIndex].toInt() xor 0x01).toByte() })
            check("noise_tamper_rejected", runCatching { xxBobSession.decryptFrame(tamperedFrame) }.isFailure)
            xxAliceSession.close()
            xxBobSession.close()
        }

        // Noise_IK reconnection handshake using pinned peer static key
        val ikInit = NoiseHandshakeState(
            pattern = NoisePattern.IK,
            isInitiator = true,
            localStaticKeys = aliceNoiseKeys,
            remoteStaticPublicKey = bobStaticPub,
        )
        val ikResp = NoiseHandshakeState(
            pattern = NoisePattern.IK,
            isInitiator = false,
            localStaticKeys = bobNoiseKeys,
        )
        val ikM1 = ikInit.writeMessage()
        ikResp.readMessage(ikM1.bytes)
        val ikM2 = ikResp.writeMessage()
        val ikInitDone = ikInit.readMessage(ikM2.bytes)
        val ikAliceSession = ikInitDone.transportSession
        val ikBobSession = ikM2.transportSession
        check(
            "noise_ik_handshake_complete",
            ikAliceSession != null && ikBobSession != null &&
                ikAliceSession.sessionId == ikBobSession.sessionId &&
                ikAliceSession.sessionId == NoiseTransportSession.deriveSessionId(ikAliceSession.getHandshakeHash()),
        )
        ikAliceSession?.close()
        ikBobSession?.close()

        // Confirm DirectChatEngine wire frames never leak plaintext message bodies
        val wireContainsPlaintext = bus.allTransmittedFrames().any { f ->
            f.payload.decodeToString(throwOnInvalidSequence = false).contains("Single-hop ping")
        }
        check("direct_chat_wire_encrypted", !wireContainsPlaintext)

        // 9. Strict input bounds, UTF-8 validation, and bounded peer/session table eviction
        val rejectedOversizedPayload = runCatching {
            TransportFrame(
                sessionId = "s-bound",
                senderId = "alice",
                recipientId = "bob",
                payload = ByteArray(CoreLimits.MAX_PAYLOAD_BYTES + 1),
                maxHops = 1,
            )
        }.isFailure
        check("reject_oversized_transport_payload", rejectedOversizedPayload)

        val rejectedInvalidFrameId = runCatching {
            TransportFrame(
                sessionId = "bad|id\n",
                senderId = "alice",
                recipientId = "bob",
                payload = byteArrayOf(1),
                maxHops = 1,
            )
        }.isFailure
        check("reject_invalid_transport_identifier", rejectedInvalidFrameId)

        val invalidUtf8Frame = TransportFrame(
            sessionId = "s-utf8",
            senderId = "alice",
            recipientId = "bob",
            payload = byteArrayOf(0xFF.toByte(), 0xFE.toByte()),
            maxHops = 1,
        )
        val rejectedInvalidUtf8 = runCatching { invalidUtf8Frame.payloadAsUtf8() }
            .exceptionOrNull() is CharacterCodingException
        check("reject_invalid_utf8_payload", rejectedInvalidUtf8)

        val rejectedMalformedPeer = runCatching {
            DiscoveredPeer(
                peerId = "peer-ctrl",
                displayName = "Bad\u0000Name",
                medium = RadioMedium.BLUETOOTH_LE,
                signalStrengthDbm = -60,
                lastSeenEpochMs = 1L,
            )
        }.isFailure && runCatching {
            DiscoveredPeer(
                peerId = "peer-rssi",
                displayName = "Valid Name",
                medium = RadioMedium.BLUETOOTH_LE,
                signalStrengthDbm = CoreLimits.MAX_RSSI_DBM + 1,
                lastSeenEpochMs = 1L,
            )
        }.isFailure && runCatching {
            DiscoveredPeer(
                peerId = "peer-ts",
                displayName = "Valid Name",
                medium = RadioMedium.BLUETOOTH_LE,
                signalStrengthDbm = -60,
                lastSeenEpochMs = -1L,
            )
        }.isFailure
        check("reject_malformed_discovered_peer", rejectedMalformedPeer)

        val boundedDiscovery = StubPeerDiscoveryService(maxPeers = 2)
        val evictedPeerIds = mutableListOf<String>()
        boundedDiscovery.startDiscovery(
            object : PeerDiscoveryListener {
                override fun onPeerDiscovered(peer: DiscoveredPeer) = Unit
                override fun onPeerLost(peerId: String) {
                    evictedPeerIds.add(peerId)
                }

                override fun onDiscoveryStateChanged(state: DiscoveryState) = Unit
            },
        )
        val peerA = DiscoveredPeer("peer-a", "Peer A", RadioMedium.BLUETOOTH_LE, -55, 100L)
        val peerB = DiscoveredPeer("peer-b", "Peer B", RadioMedium.BLUETOOTH_LE, -60, 200L)
        val peerC = DiscoveredPeer("peer-c", "Peer C", RadioMedium.BLUETOOTH_LE, -65, 300L)
        boundedDiscovery.simulatePeerFound(peerA)
        boundedDiscovery.simulatePeerFound(peerB)
        boundedDiscovery.simulatePeerFound(peerA.copy(lastSeenEpochMs = 250L))
        boundedDiscovery.simulatePeerFound(peerC)
        val remainingIds = boundedDiscovery.currentPeers().map { it.peerId }
        check(
            "discovery_lru_eviction",
            remainingIds == listOf("peer-a", "peer-c") && evictedPeerIds == listOf("peer-b"),
        )
        boundedDiscovery.stopDiscovery()

        val boundedSessions = DefaultSingleHopSessionManager(maxActiveSessions = 2)
        val s1 = boundedSessions.openSession("local-dev", peerA)
        val s2 = boundedSessions.openSession("local-dev", peerB)
        val rejectedOverCap = runCatching { boundedSessions.openSession("local-dev", peerC) }.isFailure
        boundedSessions.closeSession(s1.sessionId)
        val s3 = boundedSessions.openSession("local-dev", peerC)
        boundedSessions.closeSession(s2.sessionId)
        boundedSessions.closeSession(s3.sessionId)
        check(
            "session_table_bounded_and_evicts_terminated",
            rejectedOverCap &&
                boundedSessions.getSession(s1.sessionId) == null &&
                boundedSessions.storedSessionCount() == 0,
        )

        return ContractVerificationReport(
            passed = failures.isEmpty(),
            checksRun = checks,
            failures = failures,
        )
    }
}
