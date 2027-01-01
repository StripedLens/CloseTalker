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
