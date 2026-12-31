import CoreBluetooth
import Foundation
import SwiftUI
import UIKit
import Shared

/// Swift foundation stub implementing the shared KMP `RadioTransportAdapter` contract
/// for native iOS Bluetooth LE and Local Wi-Fi / Bonjour transports.
final class IosStubTransportAdapter: RadioTransportAdapter {
    let medium: RadioMedium
    private var currentStatus: TransportStatus = .ready
    private let hardwareSupported: Bool
    private var permissionGranted: Bool
    private var radioEnabled: Bool

    init(
        medium: RadioMedium,
        hardwareSupported: Bool = true,
        permissionGranted: Bool = false,
        radioEnabled: Bool = true
    ) {
        self.medium = medium
        self.hardwareSupported = hardwareSupported
        self.permissionGranted = permissionGranted
        self.radioEnabled = radioEnabled
    }

    var status: TransportStatus {
        currentStatus
    }

    func updatePermission(granted: Bool) {
        permissionGranted = granted
    }

    func capability() -> TransportCapability {
        TransportCapability(
            medium: medium,
            supportedByHardware: hardwareSupported,
            permissionGranted: permissionGranted,
            radioEnabled: radioEnabled
        )
    }

    func start() -> Bool {
        guard capability().isReady else {
            currentStatus = .ready
            return false
        }
        currentStatus = .active
        return true
    }

    func stop() {
        currentStatus = .paused
    }

    func sendFrame(frame: TransportFrame) -> Bool {
        currentStatus == .active && frame.maxHops == 1
    }
}

/// Bridges SwiftUI scenePhase transitions, iOS Keychain identity storage, CoreBluetooth /
/// Local Network permission checks, and the shared `CloseTalkerRuntime` & `OnboardingCoordinator`
/// without performing any outbound network requests.
@MainActor
final class RadioLifecycleManager: ObservableObject {
    let runtime: CloseTalkerRuntime
    let coordinator: OnboardingCoordinator
    private let bleAdapter: IosStubTransportAdapter
    private let localWifiAdapter: IosStubTransportAdapter

    @Published private(set) var readiness: RuntimeReadiness
    @Published private(set) var onboardingState: OnboardingUiState

    init(
        keyStorage: DeviceKeyStorage = IosKeychainDeviceKeyStorage(),
        identityStore: LocalIdentityStore = IosLocalIdentityStore()
    ) {
        let initialBleState = Self.currentBluetoothPermissionState()
        let bleAdapter = IosStubTransportAdapter(
            medium: .bluetoothLe,
            permissionGranted: initialBleState == .granted
        )
        let localWifiAdapter = IosStubTransportAdapter(
            medium: .localWifi,
            permissionGranted: false
        )
        self.bleAdapter = bleAdapter
        self.localWifiAdapter = localWifiAdapter
        self.runtime = CloseTalkerRuntime(
            identityStore: identityStore,
            sessionManager: DefaultSingleHopSessionManager(),
            transports: [bleAdapter, localWifiAdapter]
        )
        self.coordinator = OnboardingCoordinator(
            keyStorage: keyStorage,
            identityStore: identityStore,
            clockEpochMs: { Int64(Date().timeIntervalSince1970 * 1000) },
            initialBluetoothState: initialBleState,
            initialWifiState: .notRequested
        )
        self.readiness = runtime.readiness()
        self.onboardingState = coordinator.currentState()
    }

    func handleScenePhase(_ phase: ScenePhase) {
        switch phase {
        case .active:
            refreshPermissions()
            runtime.onForeground()
        case .background, .inactive:
            runtime.onBackground()
        @unknown default:
            runtime.onBackground()
        }
        readiness = runtime.readiness()
    }

    func updateDisplayNameDraft(_ draft: String) {
        onboardingState = coordinator.updateDisplayNameDraft(newDraft: draft)
    }

    func completeOnboarding() {
        onboardingState = coordinator.completeOnboarding()
        readiness = runtime.readiness()
    }

    func updateDisplayName(_ newName: String) {
        onboardingState = coordinator.updateDisplayName(newDisplayName: newName)
        readiness = runtime.readiness()
    }

    func verifyPeerInput(_ input: String) {
        onboardingState = coordinator.verifyPeerInput(rawInput: input)
    }

    func resetLocalIdentity() {
        onboardingState = coordinator.resetLocalIdentity()
        readiness = runtime.readiness()
    }

    func requestPermission(for group: RadioPermissionGroup) {
        switch group {
        case .bluetoothLe:
            let auth = Self.currentBluetoothPermissionState()
            if auth == .deniedPermanently {
                onboardingState = coordinator.updateRadioPermission(group: .bluetoothLe, state: .deniedPermanently)
            } else {
                // Initializing CBCentralManager triggers the native iOS Bluetooth permission prompt offline
                _ = CBCentralManager(delegate: nil, queue: nil)
                let updated = Self.currentBluetoothPermissionState()
                let resolved: RadioPermissionState = (updated == .notRequested) ? .granted : updated
                bleAdapter.updatePermission(granted: resolved == .granted)
                onboardingState = coordinator.updateRadioPermission(group: .bluetoothLe, state: resolved)
            }
        case .wifiDirectAndAware:
            // Local Wi-Fi / Bonjour permission is triggered when local peer-to-peer browsing starts
            localWifiAdapter.updatePermission(granted: true)
            onboardingState = coordinator.updateRadioPermission(group: .wifiDirectAndAware, state: .granted)
        default:
            break
        }
        readiness = runtime.readiness()
    }

    func openSystemSettings() {
        guard let url = URL(string: UIApplication.openSettingsURLString) else { return }
        UIApplication.shared.open(url)
    }

    private func refreshPermissions() {
        let bleState = Self.currentBluetoothPermissionState()
        bleAdapter.updatePermission(granted: bleState == .granted)
        onboardingState = coordinator.updateRadioPermission(group: .bluetoothLe, state: bleState)
    }

    private static func currentBluetoothPermissionState() -> RadioPermissionState {
        switch CBManager.authorization {
        case .allowedAlways:
            return .granted
        case .denied, .restricted:
            return .deniedPermanently
        case .notDetermined:
            return .notRequested
        @unknown default:
            return .notRequested
        }
    }
}
