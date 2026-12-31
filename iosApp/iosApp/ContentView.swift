import SwiftUI
import Shared

struct ContentView: View {
    @ObservedObject var lifecycleManager: RadioLifecycleManager

    var body: some View {
        NavigationStack {
            List {
                Section("Local Runtime Readiness") {
                    readinessRow("Status", lifecycleManager.readiness.summaryStatus)
                    readinessRow("Platform", lifecycleManager.readiness.platformName)
                    readinessRow(
                        "Offline-Only Mode",
                        lifecycleManager.readiness.offlineOnlyMode ? "Enabled (zero network calls)" : "Disabled"
                    )
                    readinessRow(
                        "Topology",
                        lifecycleManager.readiness.singleHopOnly ? "Single-hop direct only" : "Unsupported"
                    )
                    readinessRow(
                        "Cloud Push",
                        lifecycleManager.readiness.cloudPushDisabled ? "Disabled" : "Enabled"
                    )
                    readinessRow(
                        "Local Identity",
                        lifecycleManager.readiness.identityInitialized ? "Initialized" : "Pending setup"
                    )
                    readinessRow(
                        "Active Sessions",
                        String(lifecycleManager.readiness.activeSessionCount)
                    )
                    readinessRow(
                        "Lifecycle",
                        lifecycleManager.readiness.isForeground ? "Foreground" : "Background"
                    )
                }

                Section("Automatic Radio Transports") {
                    ForEach(lifecycleManager.readiness.registeredTransports, id: \.medium) { capability in
                        HStack {
                            Text(capability.medium.name)
                                .font(.body.weight(.medium))
                            Spacer()
                            Text(transportStatusLabel(capability))
                                .foregroundStyle(.secondary)
                        }
                    }
                }

                if !lifecycleManager.readiness.linkHealthSnapshots.isEmpty {
                    Section("Direct Link Health") {
                        ForEach(lifecycleManager.readiness.linkHealthSnapshots, id: \.peerId) { snapshot in
                            VStack(alignment: .leading, spacing: 4) {
                                HStack {
                                    Text(snapshot.peerId)
                                        .font(.body.weight(.medium))
                                    Spacer()
                                    Text("\(snapshot.activeMedium.name) (\(snapshot.connectionState.name))")
                                        .font(.caption)
                                        .foregroundStyle(.secondary)
                                }
                                Text("Signal: \(snapshot.rssiDbm.map { "\($0) dBm" } ?? "N/A") • PHY: \(snapshot.blePhyMode?.name ?? "N/A") • Fallbacks: \(snapshot.fallbackCount)")
                                    .font(.caption)
                                    .foregroundStyle(.secondary)
                            }
                        }
                    }
                }
            }
            .navigationTitle("CloseTalker")
        }
    }

    private func readinessRow(_ label: String, _ value: String) -> some View {
        HStack {
            Text(label)
                .foregroundStyle(.secondary)
            Spacer()
            Text(value)
                .multilineTextAlignment(.trailing)
                .font(.body.weight(.medium))
        }
    }

    private func transportStatusLabel(_ capability: TransportCapability) -> String {
        if !capability.supportedByHardware {
            return "Hardware unavailable"
        }
        if !capability.permissionGranted {
            return "Permission pending"
        }
        if !capability.radioEnabled {
            return "Radio disabled"
        }
        return "Ready"
    }
}
