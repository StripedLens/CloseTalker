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
            transports: [adapter],
            transportCoordinator: nil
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

    func testIosCoreBluetoothDriverConformsToPluggableRadioDriverContract() {
        let bleDriver = IosCoreBluetoothDriver()
        XCTAssertEqual(bleDriver.medium, .bluetoothLe)
        XCTAssertFalse(bleDriver.isHighPower)
        XCTAssertEqual(bleDriver.driverCapability().supportsBleL2cap, true)
        XCTAssertEqual(bleDriver.driverCapability().supportsBleCodedPhy, false)

        let coordinator = TransportCoordinator(
            localDeviceId: "ios-test-device",
            localPlatform: "ios",
            sessionManager: DefaultSingleHopSessionManager(),
            discoveryConfig: DiscoveryWindowConfig(
                scanWindowMs: 2_000,
                scanIntervalMs: 8_000,
                advertiseIntervalMs: 1_000,
                wifiIdleTimeoutMs: 15_000
            ),
            initialDrivers: [bleDriver]
        )
        XCTAssertEqual(coordinator.registeredDrivers().count, 1)
        let localCaps = coordinator.localCapabilityDescriptor()
        XCTAssertEqual(localCaps.platform, "ios")
        XCTAssertTrue(localCaps.supportedMedia.contains(.bluetoothLe))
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

    func testBundledPrivacyManifestDeclaresZeroTrackingAndZeroDataCollection() throws {
        let privacyUrl = try XCTUnwrap(
            Bundle.main.url(forResource: "PrivacyInfo", withExtension: "xcprivacy"),
            "PrivacyInfo.xcprivacy must be bundled in the iosApp application resources"
        )
        let data = try Data(contentsOf: privacyUrl)
        let plist = try XCTUnwrap(
            PropertyListSerialization.propertyList(from: data, options: [], format: nil) as? [String: Any],
            "PrivacyInfo.xcprivacy must be a valid property list dictionary"
        )

        XCTAssertEqual(plist["NSPrivacyTracking"] as? Bool, false)
        XCTAssertEqual((plist["NSPrivacyTrackingDomains"] as? [Any])?.count, 0)
        XCTAssertEqual((plist["NSPrivacyCollectedDataTypes"] as? [Any])?.count, 0)
        XCTAssertEqual((plist["NSPrivacyAccessedAPITypes"] as? [Any])?.count, 0)
    }
}
