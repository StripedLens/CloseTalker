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
/// Local Network permission checks, SQLite-backed `DirectChatEngine`, and the shared
/// `CloseTalkerRuntime`, `TransportCoordinator`, & `OnboardingCoordinator` without performing
/// any outbound network requests.
@MainActor
final class RadioLifecycleManager: ObservableObject {
    let runtime: CloseTalkerRuntime
    let coordinator: OnboardingCoordinator
    let chatEngine: DirectChatEngine
    private let bleDriver: IosCoreBluetoothDriver
    private let localWifiAdapter: IosStubTransportAdapter
    private var linkHealthBridge: LinkHealthBridge?

    @Published private(set) var readiness: RuntimeReadiness
    @Published private(set) var onboardingState: OnboardingUiState
    @Published private(set) var chatSnapshot: DirectChatUiSnapshot

    init(
        keyStorage: DeviceKeyStorage = IosKeychainDeviceKeyStorage(),
        identityStore: LocalIdentityStore = IosLocalIdentityStore(),
        noiseKeyStorage: NoiseIdentityKeyStorage = IosKeychainNoiseKeyStorage(keyTag: IosKeychainNoiseKeyStorage.companion.DEFAULT_KEY_TAG)
    ) {
        IosCryptoKitAesGcmBridge.register()
        let initialBleState = Self.currentBluetoothPermissionState()
        let sessionManager = DefaultSingleHopSessionManager()
        let bleDriver = IosCoreBluetoothDriver()
        let localWifiAdapter = IosStubTransportAdapter(
            medium: .localWifi,
            permissionGranted: false
        )
        let storedIdentity = identityStore.getIdentity()
        let deviceName = storedIdentity?.displayName
            ?? (UIDevice.current.name.isEmpty ? "iOS Handset" : UIDevice.current.name)
        let deviceId = storedIdentity?.deviceId
            ?? "ios-\(UIDevice.current.identifierForVendor?.uuidString.lowercased() ?? "local")"
        let transportCoordinator = TransportCoordinator(
            localDeviceId: deviceId,
            localPlatform: "ios",
            sessionManager: sessionManager,
            discoveryConfig: DiscoveryWindowConfig(
                scanWindowMs: 2_000,
                scanIntervalMs: 8_000,
                advertiseIntervalMs: 1_000,
                wifiIdleTimeoutMs: 15_000
            ),
            initialDrivers: [bleDriver]
        )
        self.bleDriver = bleDriver
        self.localWifiAdapter = localWifiAdapter
        let adapters: [RadioTransportAdapter] = [bleDriver, localWifiAdapter]

        self.runtime = CloseTalkerRuntime(
            identityStore: identityStore,
            sessionManager: sessionManager,
            transports: adapters,
            transportCoordinator: transportCoordinator
        )
        let sqliteDriver = IosSqliteDriver()
        let sqliteStorage = SqliteChatStorage(driver: sqliteDriver)
        let peerTrustStore = SqlitePeerTrustStore(driver: sqliteDriver)
        self.chatEngine = DirectChatEngine(
            localDeviceId: deviceId,
            localDisplayName: deviceName,
            storage: sqliteStorage,
            peerTracker: NearbyPeerTracker(policy: AdaptiveScanPolicy()),
            transports: adapters,
            retryPolicy: OutboxRetryPolicy(),
            scanScheduler: AdaptiveScanScheduler(policy: AdaptiveScanPolicy()),
            noiseKeyStorage: noiseKeyStorage,
            peerTrustStore: peerTrustStore,
            sessionManager: sessionManager,
            rekeyInterval: NoiseTransportSession.companion.DEFAULT_REKEY_INTERVAL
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
        self.chatSnapshot = chatEngine.snapshot()

        let bridge = LinkHealthBridge { [weak self] in
            Task { @MainActor in
                guard let self else { return }
                self.readiness = self.runtime.readiness()
            }
        }
        self.linkHealthBridge = bridge
        transportCoordinator.addLinkHealthListener(listener: bridge)
    }

    func handleScenePhase(_ phase: ScenePhase) {
        switch phase {
        case .active:
            refreshPermissions()
            runtime.onForeground()
            chatEngine.setForeground(isForeground: true)
        case .background, .inactive:
            runtime.onBackground()
            chatEngine.setForeground(isForeground: false)
        @unknown default:
            runtime.onBackground()
            chatEngine.setForeground(isForeground: false)
        }
        refresh()
    }

    func selectPeer(_ peerId: String) {
        _ = chatEngine.selectPeer(peerId: peerId)
        refresh()
    }

    func sendMessage(_ body: String) {
        let trimmed = body.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !trimmed.isEmpty, chatEngine.selectedPeerId() != nil else { return }
        let nowMs = Int64(Date().timeIntervalSince1970 * 1000)
        _ = chatEngine.sendMessage(body: trimmed, nowEpochMs: nowMs)
        refresh()
    }

    func retryMessage(_ messageId: String) {
        let nowMs = Int64(Date().timeIntervalSince1970 * 1000)
        _ = chatEngine.retryMessage(messageId: messageId, nowEpochMs: nowMs)
        refresh()
    }

    func tickOutbox() {
        let nowMs = Int64(Date().timeIntervalSince1970 * 1000)
        _ = chatEngine.pruneStalePeers(nowEpochMs: nowMs)
        _ = chatEngine.processOutbox(nowEpochMs: nowMs)
        refresh()
    }

    private func refresh() {
        readiness = runtime.readiness()
        chatSnapshot = chatEngine.snapshot()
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
                // Starting the CoreBluetooth driver triggers the native iOS Bluetooth permission prompt offline
                _ = bleDriver.start()
                let updated = Self.currentBluetoothPermissionState()
                let resolved: RadioPermissionState = (updated == .notRequested) ? .granted : updated
                onboardingState = coordinator.updateRadioPermission(group: .bluetoothLe, state: resolved)
                if resolved == .granted {
                    runtime.onForeground()
                }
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

private final class LinkHealthBridge: LinkHealthListener {
    private let onChange: () -> Void

    init(onChange: @escaping () -> Void) {
        self.onChange = onChange
    }

    func onLinkHealthChanged(snapshot: LinkHealthSnapshot) {
        onChange()
    }
}
