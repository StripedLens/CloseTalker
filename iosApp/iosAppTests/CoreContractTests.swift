import XCTest
@testable import iosApp
import Shared

final class CoreContractTests: XCTestCase {

    func testSharedCoreContractVerifierPassesOffline() {
        let report = CoreContractVerifier.shared.runAll()
        XCTAssertTrue(
            report.passed,
            "Shared core contract verification failed: \(report.failures)"
        )
        XCTAssertGreaterThanOrEqual(report.checksRun, 14)
    }

    func testSwiftRadioTransportAdapterConformsToSharedContract() {
        let adapter = IosStubTransportAdapter(
            medium: .bluetoothLe,
            hardwareSupported: true,
            permissionGranted: true,
            radioEnabled: true
        )
        let runtime = CloseTalkerRuntime(
            identityStore: InMemoryIdentityStore(initialIdentity: nil),
            sessionManager: DefaultSingleHopSessionManager(),
            transports: [adapter]
        )

        runtime.onForeground()
        XCTAssertEqual(adapter.status, .active)

        let frame = TransportFrame.companion.fromUtf8(
            sessionId: "ios-session-1",
            senderId: "ios-local",
            recipientId: "peer-1",
            text: "offline-ping"
        )
        XCTAssertTrue(adapter.sendFrame(frame: frame))

        let readiness = runtime.readiness()
        XCTAssertTrue(readiness.offlineOnlyMode)
        XCTAssertTrue(readiness.singleHopOnly)
        XCTAssertTrue(readiness.cloudPushDisabled)

        runtime.onBackground()
        XCTAssertEqual(adapter.status, .paused)
    }

    func testSingleHopDirectChatAndAckDeliveryOffline() {
        let bus = InMemoryDirectLinkBus()
        let alice = DirectChatEngine(
            localDeviceId: "ios-alice",
            localDisplayName: "Alice",
            storage: InMemoryChatStorage(),
            peerTracker: NearbyPeerTracker(policy: AdaptiveScanPolicy()),
            transports: [LinkBusTransportAdapter(medium: .bluetoothLe, bus: bus)],
            retryPolicy: OutboxRetryPolicy(),
            scanScheduler: AdaptiveScanScheduler(policy: AdaptiveScanPolicy())
        )
        let bob = DirectChatEngine(
            localDeviceId: "ios-bob",
            localDisplayName: "Bob",
            storage: InMemoryChatStorage(),
            peerTracker: NearbyPeerTracker(policy: AdaptiveScanPolicy()),
            transports: [LinkBusTransportAdapter(medium: .bluetoothLe, bus: bus)],
            retryPolicy: OutboxRetryPolicy(),
            scanScheduler: AdaptiveScanScheduler(policy: AdaptiveScanPolicy())
        )
        bus.registerEndpoint(deviceId: "ios-alice") { frame in
            _ = alice.onIncomingFrame(frame: frame, nowEpochMs: 1_000, sourceMedium: .bluetoothLe, senderDisplayName: "Bob")
        }
        bus.registerEndpoint(deviceId: "ios-bob") { frame in
            _ = bob.onIncomingFrame(frame: frame, nowEpochMs: 1_000, sourceMedium: .bluetoothLe, senderDisplayName: "Alice")
        }

        alice.onPeerDiscovered(
            peer: DiscoveredPeer(
                peerId: "ios-bob",
                displayName: "Bob",
                medium: .bluetoothLe,
                signalStrengthDbm: KotlinInt(value: -55),
                lastSeenEpochMs: 900,
                isDirectNeighbor: true
            )
        )
        XCTAssertTrue(alice.selectPeer(peerId: "ios-bob"))
        let sent = alice.sendMessage(body: "Direct hello from iOS", nowEpochMs: 1_000)
        XCTAssertEqual(sent.deliveryState, .delivered)
    }

    func testOfflineOnboardingPersistsAndEditsDisplayNameWithoutRotatingKeys() {
        let suiteName = "com.closetalker.test.\(UUID().uuidString)"
        let defaults = UserDefaults(suiteName: suiteName)!
        defer { defaults.removePersistentDomain(forName: suiteName) }

        let keyStorage = InMemoryDeviceKeyStorage(hardwareBackedFlag: true)
        let identityStore = IosLocalIdentityStore(defaults: defaults)
        let coordinator = OnboardingCoordinator(
            keyStorage: keyStorage,
            identityStore: identityStore,
            clockEpochMs: { 1_700_000_000_000 },
            initialBluetoothState: .notRequested,
            initialWifiState: .notRequested
        )

        XCTAssertEqual(coordinator.currentState().destination, .onboarding)
        _ = coordinator.updateDisplayNameDraft(newDraft: "Alex Rivera")
        let completed = coordinator.completeOnboarding()
        XCTAssertEqual(completed.destination, .discovery)
        XCTAssertTrue(PeerIdentityCodec.shared.isValidPeerCodeFormat(code: completed.peerCode))

        let renamed = coordinator.updateDisplayName(newDisplayName: "Alex R.")
        XCTAssertEqual(renamed.identity?.displayName, "Alex R.")
        XCTAssertEqual(renamed.ed25519PublicKeyHex, completed.ed25519PublicKeyHex)
        XCTAssertEqual(renamed.peerCode, completed.peerCode)
    }
}
