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
