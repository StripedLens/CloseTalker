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

/// Bridges SwiftUI scenePhase transitions and UI actions to the shared `CloseTalkerRuntime`
/// and SQLite-backed `DirectChatEngine` without performing any outbound network requests.
@MainActor
final class RadioLifecycleManager: ObservableObject {
    let runtime: CloseTalkerRuntime
    let chatEngine: DirectChatEngine
    @Published private(set) var readiness: RuntimeReadiness
    @Published private(set) var chatSnapshot: DirectChatUiSnapshot

    init() {
        let bleAdapter = IosStubTransportAdapter(medium: .bluetoothLe)
        let localWifiAdapter = IosStubTransportAdapter(medium: .localWifi)
        let deviceName = UIDevice.current.name.isEmpty ? "iOS Handset" : UIDevice.current.name
        let deviceId = "ios-\(UIDevice.current.identifierForVendor?.uuidString.lowercased() ?? "local")"
        let nowMs = Int64(Date().timeIntervalSince1970 * 1000)

        let identityStore = InMemoryIdentityStore(
            initialIdentity: LocalIdentity(
                deviceId: deviceId,
                displayName: deviceName,
                publicKeyFingerprint: "LOCAL-OFFLINE-\(deviceId)",
                createdAtEpochMs: nowMs
            )
        )
        let adapters: [RadioTransportAdapter] = [bleAdapter, localWifiAdapter]
        self.runtime = CloseTalkerRuntime(
            identityStore: identityStore,
            sessionManager: DefaultSingleHopSessionManager(),
            transports: adapters
        )
        let sqliteStorage = SqliteChatStorage(driver: IosSqliteDriver())
        self.chatEngine = DirectChatEngine(
            localDeviceId: deviceId,
            localDisplayName: deviceName,
            storage: sqliteStorage,
            peerTracker: NearbyPeerTracker(policy: AdaptiveScanPolicy()),
            transports: adapters,
            retryPolicy: OutboxRetryPolicy(),
            scanScheduler: AdaptiveScanScheduler(policy: AdaptiveScanPolicy())
        )
        self.readiness = runtime.readiness()
        self.chatSnapshot = chatEngine.snapshot()
    }

    func handleScenePhase(_ phase: ScenePhase) {
        switch phase {
        case .active:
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
}
