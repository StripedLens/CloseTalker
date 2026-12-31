import SwiftUI
import Shared

private enum CloseTalkerPalette {
    static let primary = Color(red: 0.0, green: 0.408, blue: 0.373)
    static let primaryFixed = Color(red: 0.537, green: 0.961, blue: 0.906)
    static let onPrimaryFixed = Color(red: 0.0, green: 0.125, blue: 0.114)
    static let secondary = Color(red: 0.0, green: 0.431, blue: 0.176)
    static let tertiary = Color(red: 0.553, green: 0.294, blue: 0.0)
    static let tertiaryFixed = Color(red: 1.0, green: 0.863, blue: 0.765)
    static let tertiaryFixedDim = Color(red: 1.0, green: 0.718, blue: 0.490)
    static let onTertiaryFixed = Color(red: 0.184, green: 0.082, blue: 0.0)
    static let error = Color(red: 0.729, green: 0.102, blue: 0.102)
    static let errorContainer = Color(red: 1.0, green: 0.855, blue: 0.839)
    static let surface = Color(red: 0.980, green: 0.973, blue: 1.0)
    static let surfaceLow = Color(red: 0.949, green: 0.953, blue: 1.0)
    static let onSurface = Color(red: 0.075, green: 0.106, blue: 0.180)
    static let onSurfaceVariant = Color(red: 0.239, green: 0.286, blue: 0.278)
    static let outlineVariant = Color(red: 0.737, green: 0.788, blue: 0.776)
}

struct ContentView: View {
    @ObservedObject var lifecycleManager: RadioLifecycleManager
    @State private var selectedTab: Int = 0
    @State private var draftMessage: String = ""

    var body: some View {
        TabView(selection: $selectedTab) {
            nearbyAndChatTab
                .tabItem {
                    Label("Nearby", systemImage: "dot.radiowaves.left.and.right")
                }
                .tag(0)

            chatsHistoryTab
                .tabItem {
                    Label("Chats", systemImage: "bubble.left.and.bubble.right")
                }
                .tag(1)

            settingsTab
                .tabItem {
                    Label("Settings", systemImage: "slider.horizontal.3")
                }
                .tag(2)
        }
        .tint(CloseTalkerPalette.primary)
    }

    private var nearbyAndChatTab: some View {
        NavigationStack {
            ScrollView {
                VStack(alignment: .leading, spacing: 18) {
                    // Header
                    HStack {
                        Text("Nearby Peers")
                            .font(.headline)
                            .foregroundStyle(CloseTalkerPalette.onSurface)
                        Spacer()
                        Text("Direct Radio Only")
                            .font(.caption2.weight(.medium))
                            .foregroundStyle(CloseTalkerPalette.onSurfaceVariant)
                    }

                    proximityRadarCard(peerCount: lifecycleManager.chatSnapshot.nearbyPeers.count)

                    if lifecycleManager.chatSnapshot.nearbyPeers.isEmpty {
                        VStack(alignment: .leading, spacing: 4) {
                            Text("Scanning for nearby devices…")
                                .font(.subheadline.weight(.semibold))
                                .foregroundStyle(CloseTalkerPalette.onSurface)
                            Text("Keep Bluetooth or Wi-Fi enabled. Peers in direct radio range appear here automatically.")
                                .font(.caption)
                                .foregroundStyle(CloseTalkerPalette.onSurfaceVariant)
                        }
                        .padding(14)
                        .frame(maxWidth: .infinity, alignment: .leading)
                        .background(Color.white)
                        .overlay(
                            RoundedRectangle(cornerRadius: 12)
                                .stroke(CloseTalkerPalette.outlineVariant, lineWidth: 1)
                        )
                        .clipShape(RoundedRectangle(cornerRadius: 12))
                    } else {
                        VStack(spacing: 8) {
                            ForEach(lifecycleManager.chatSnapshot.nearbyPeers, id: \.peerId) { peer in
                                peerRow(peer)
                            }
                        }
                    }

                    // Inline Direct Chat
                    HStack {
                        Text(chatHeading)
                            .font(.headline)
                            .foregroundStyle(CloseTalkerPalette.onSurface)
                        Spacer()
                        Text("Stored locally")
                            .font(.caption2.weight(.medium))
                            .foregroundStyle(CloseTalkerPalette.onSurfaceVariant)
                    }

                    if lifecycleManager.chatSnapshot.showOfflinePeerBanner,
                       let peerName = lifecycleManager.chatSnapshot.selectedPeerDisplayName {
                        HStack(spacing: 8) {
                            Image(systemName: "exclamationmark.triangle.fill")
                                .foregroundStyle(CloseTalkerPalette.tertiary)
                            Text("\(peerName) is out of direct range. New messages queue locally until they return.")
                                .font(.caption)
                                .foregroundStyle(CloseTalkerPalette.onTertiaryFixed)
                        }
                        .padding(12)
                        .frame(maxWidth: .infinity, alignment: .leading)
                        .background(CloseTalkerPalette.tertiaryFixed)
                        .overlay(
                            RoundedRectangle(cornerRadius: 12)
                                .stroke(CloseTalkerPalette.tertiaryFixedDim, lineWidth: 1)
                        )
                        .clipShape(RoundedRectangle(cornerRadius: 12))
                    }

                    directChatCard
                }
                .padding(16)
            }
            .background(CloseTalkerPalette.surface)
            .navigationTitle("CloseTalker")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .topBarTrailing) {
                    HStack(spacing: 6) {
                        Circle()
                            .fill(CloseTalkerPalette.primary)
                            .frame(width: 8, height: 8)
                        Text("Offline")
                            .font(.caption.weight(.semibold))
                            .foregroundStyle(CloseTalkerPalette.onSurfaceVariant)
                    }
                    .padding(.horizontal, 10)
                    .padding(.vertical, 5)
                    .background(CloseTalkerPalette.surfaceLow)
                    .clipShape(Capsule())
                }
            }
        }
    }

    private var chatHeading: String {
        if let name = lifecycleManager.chatSnapshot.selectedPeerDisplayName {
            return "Direct Chat — \(name)"
        }
        return "Direct Chat"
    }

    private func proximityRadarCard(peerCount: Int) -> some View {
        let title = peerCount == 1 ? "1 peer in direct range" : "\(peerCount) peers in direct range"
        return HStack(spacing: 14) {
            ZStack {
                Circle()
                    .stroke(CloseTalkerPalette.outlineVariant, lineWidth: 1)
                    .frame(width: 44, height: 44)
                Circle()
                    .stroke(CloseTalkerPalette.primary.opacity(0.4), lineWidth: 1)
                    .frame(width: 28, height: 28)
                Circle()
                    .fill(CloseTalkerPalette.primary)
                    .frame(width: 10, height: 10)
            }
            VStack(alignment: .leading, spacing: 2) {
                Text(title)
                    .font(.subheadline.weight(.semibold))
                    .foregroundStyle(CloseTalkerPalette.onSurface)
                Text("Direct single-hop radio · No internet")
                    .font(.caption)
                    .foregroundStyle(CloseTalkerPalette.onSurfaceVariant)
            }
            Spacer()
        }
        .padding(.horizontal, 16)
        .padding(.vertical, 12)
        .background(Color.white)
        .overlay(
            RoundedRectangle(cornerRadius: 12)
                .stroke(CloseTalkerPalette.outlineVariant, lineWidth: 1)
        )
        .clipShape(RoundedRectangle(cornerRadius: 12))
    }

    private func peerRow(_ peer: TrackedPeer) -> some View {
        let isSelected = peer.peerId == lifecycleManager.chatSnapshot.selectedPeerId
        let barColor: Color = isSelected
            ? CloseTalkerPalette.primary
            : (peer.signalQuality == .weak ? CloseTalkerPalette.tertiary : CloseTalkerPalette.onSurface)

        return Button {
            lifecycleManager.selectPeer(peer.peerId)
        } label: {
            HStack(spacing: 12) {
                HStack(alignment: .bottom, spacing: 2) {
                    ForEach(0..<4, id: \.self) { idx in
                        RoundedRectangle(cornerRadius: 2)
                            .fill(idx < Int(peer.signalBars) ? barColor : CloseTalkerPalette.outlineVariant)
                            .frame(width: 4, height: CGFloat(6 + idx * 3))
                    }
                }
                .frame(height: 16, alignment: .bottom)

                VStack(alignment: .leading, spacing: 2) {
                    Text(peer.displayName)
                        .font(.subheadline.weight(.semibold))
                        .foregroundStyle(CloseTalkerPalette.onSurface)
                    Text(peer.statusLabel(isSelected: isSelected))
                        .font(.caption)
                        .foregroundStyle(barColor)
                }

                Spacer()

                Text(peer.transportLabel())
                    .font(.caption2.weight(.medium))
                    .foregroundStyle(isSelected ? CloseTalkerPalette.onPrimaryFixed : CloseTalkerPalette.onSurfaceVariant)
                    .padding(.horizontal, 8)
                    .padding(.vertical, 4)
                    .background(isSelected ? CloseTalkerPalette.primaryFixed : CloseTalkerPalette.surfaceLow)
                    .clipShape(Capsule())

                if isSelected {
                    Image(systemName: "chevron.right")
                        .font(.caption.weight(.semibold))
                        .foregroundStyle(CloseTalkerPalette.primary)
                }
            }
            .padding(.horizontal, 16)
            .padding(.vertical, 12)
            .background(Color.white)
            .overlay(
                RoundedRectangle(cornerRadius: 12)
                    .stroke(isSelected ? CloseTalkerPalette.primary : CloseTalkerPalette.outlineVariant, lineWidth: isSelected ? 2 : 1)
            )
            .clipShape(RoundedRectangle(cornerRadius: 12))
        }
        .buttonStyle(.plain)
    }

    private var directChatCard: some View {
        let hasSelectedPeer = lifecycleManager.chatSnapshot.selectedPeerId != nil
        return VStack(alignment: .leading, spacing: 12) {
            if !hasSelectedPeer {
                Text("Select a nearby peer above to open a direct single-hop chat.")
                    .font(.footnote)
                    .foregroundStyle(CloseTalkerPalette.onSurfaceVariant)
            } else if lifecycleManager.chatSnapshot.activeMessages.isEmpty {
                Text("No messages yet. History is persisted locally in SQLite.")
                    .font(.footnote)
                    .foregroundStyle(CloseTalkerPalette.onSurfaceVariant)
            } else {
                VStack(spacing: 10) {
                    ForEach(lifecycleManager.chatSnapshot.activeMessages, id: \.messageId) { message in
                        messageBubble(message)
                    }
                }
            }

            Divider()

            HStack(spacing: 8) {
                TextField(
                    lifecycleManager.chatSnapshot.selectedPeerDisplayName.map { "Message \($0)..." } ?? "Select a peer first...",
                    text: $draftMessage
                )
                .disabled(!hasSelectedPeer)
                .padding(.horizontal, 12)
                .frame(height: 44)
                .overlay(
                    RoundedRectangle(cornerRadius: 12)
                        .stroke(CloseTalkerPalette.outlineVariant, lineWidth: 1)
                )

                Button {
                    lifecycleManager.sendMessage(draftMessage)
                    draftMessage = ""
                } label: {
                    Image(systemName: "paperplane.fill")
                        .foregroundStyle(.white)
                        .frame(width: 44, height: 44)
                        .background(hasSelectedPeer && !draftMessage.trimmingCharacters(in: .whitespaces).isEmpty
                            ? CloseTalkerPalette.primary
                            : CloseTalkerPalette.outlineVariant)
                        .clipShape(RoundedRectangle(cornerRadius: 12))
                }
                .disabled(!hasSelectedPeer || draftMessage.trimmingCharacters(in: .whitespaces).isEmpty)
            }
        }
        .padding(14)
        .background(Color.white)
        .overlay(
            RoundedRectangle(cornerRadius: 12)
                .stroke(CloseTalkerPalette.outlineVariant, lineWidth: 1)
        )
        .clipShape(RoundedRectangle(cornerRadius: 12))
    }

    private func messageBubble(_ message: DirectMessage) -> some View {
        let isOutgoing = message.direction == .outgoing
        return VStack(alignment: isOutgoing ? .trailing : .leading, spacing: 4) {
            Text(message.body)
                .font(.subheadline)
                .foregroundStyle(bubbleTextColor(message))
                .padding(.horizontal, 12)
                .padding(.vertical, 9)
                .background(bubbleBackgroundColor(message))
                .clipShape(RoundedRectangle(cornerRadius: 12))

            HStack(spacing: 6) {
                if isOutgoing {
                    deliveryBadge(message)
                }
            }
        }
        .frame(maxWidth: .infinity, alignment: isOutgoing ? .trailing : .leading)
    }

    private func bubbleBackgroundColor(_ message: DirectMessage) -> Color {
        if message.direction == .incoming { return CloseTalkerPalette.surfaceLow }
        switch message.deliveryState {
        case .delivered, .sent: return CloseTalkerPalette.primary
        case .queued: return CloseTalkerPalette.tertiaryFixed
        case .failed: return CloseTalkerPalette.errorContainer
        default: return CloseTalkerPalette.primary
        }
    }

    private func bubbleTextColor(_ message: DirectMessage) -> Color {
        if message.direction == .incoming { return CloseTalkerPalette.onSurface }
        switch message.deliveryState {
        case .delivered, .sent: return .white
        case .queued: return CloseTalkerPalette.onTertiaryFixed
        case .failed: return CloseTalkerPalette.error
        default: return .white
        }
    }

    @ViewBuilder
    private func deliveryBadge(_ message: DirectMessage) -> some View {
        switch message.deliveryState {
        case .delivered:
            Label("Delivered", systemImage: "checkmark.circle")
                .font(.caption.weight(.semibold))
                .foregroundStyle(CloseTalkerPalette.secondary)
        case .sent:
            Text("Sent")
                .font(.caption.weight(.semibold))
                .foregroundStyle(CloseTalkerPalette.primary)
        case .queued:
            Label("Queued · Retrying", systemImage: "clock")
                .font(.caption2.weight(.semibold))
                .foregroundStyle(CloseTalkerPalette.tertiary)
                .padding(.horizontal, 8)
                .padding(.vertical, 2)
                .background(CloseTalkerPalette.tertiaryFixed)
                .clipShape(Capsule())
        case .failed:
            HStack(spacing: 6) {
                Text("Failed")
                    .font(.caption.weight(.semibold))
                    .foregroundStyle(CloseTalkerPalette.error)
                Button("Retry") {
                    lifecycleManager.retryMessage(message.messageId)
                }
                .font(.caption.weight(.semibold))
                .foregroundStyle(CloseTalkerPalette.primary)
            }
        default:
            EmptyView()
        }
    }

    private var chatsHistoryTab: some View {
        NavigationStack {
            List {
                if lifecycleManager.chatSnapshot.threads.isEmpty {
                    Text("No saved offline conversations yet.")
                        .foregroundStyle(.secondary)
                } else {
                    ForEach(lifecycleManager.chatSnapshot.threads, id: \.thread.threadId) { item in
                        Button {
                            lifecycleManager.selectPeer(item.thread.peerId)
                            selectedTab = 0
                        } label: {
                            HStack {
                                VStack(alignment: .leading, spacing: 4) {
                                    Text(item.thread.peerDisplayName)
                                        .font(.headline)
                                    Text(item.thread.lastMessagePreview)
                                        .font(.subheadline)
                                        .foregroundStyle(.secondary)
                                        .lineLimit(1)
                                }
                                Spacer()
                                Text(item.isReachable ? "In direct range" : "Out of range")
                                    .font(.caption.weight(.semibold))
                                    .foregroundStyle(item.isReachable ? CloseTalkerPalette.secondary : CloseTalkerPalette.tertiary)
                            }
                        }
                        .buttonStyle(.plain)
                    }
                }
            }
            .navigationTitle("Chats")
        }
    }

    private var settingsTab: some View {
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
                        "Adaptive Scan",
                        "\(lifecycleManager.chatSnapshot.adaptiveScanIntervalMs / 1000)s interval"
                    )
                    readinessRow(
                        "Pending Outbox",
                        String(lifecycleManager.chatSnapshot.pendingOutboxCount)
                    )
                }

                Section("Radio Transport Adapters") {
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
            }
            .navigationTitle("Settings")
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
        if !capability.supportedByHardware { return "Hardware unavailable" }
        if !capability.permissionGranted { return "Permission pending" }
        if !capability.radioEnabled { return "Radio disabled" }
        return "Ready"
    }
}
