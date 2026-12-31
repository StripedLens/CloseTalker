import Foundation
import SwiftUI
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

/// Bridges SwiftUI scenePhase transitions to the shared `CloseTalkerRuntime`
/// without performing any outbound network requests.
@MainActor
final class RadioLifecycleManager: ObservableObject {
    let runtime: CloseTalkerRuntime
    @Published private(set) var readiness: RuntimeReadiness

    init() {
        let bleAdapter = IosStubTransportAdapter(medium: .bluetoothLe)
        let localWifiAdapter = IosStubTransportAdapter(medium: .localWifi)
        self.runtime = CloseTalkerRuntime(
            identityStore: InMemoryIdentityStore(initialIdentity: nil),
            sessionManager: DefaultSingleHopSessionManager(),
            transports: [bleAdapter, localWifiAdapter]
        )
        self.readiness = runtime.readiness()
    }

    func handleScenePhase(_ phase: ScenePhase) {
        switch phase {
        case .active:
            runtime.onForeground()
        case .background, .inactive:
            runtime.onBackground()
        @unknown default:
            runtime.onBackground()
        }
        readiness = runtime.readiness()
    }
}
