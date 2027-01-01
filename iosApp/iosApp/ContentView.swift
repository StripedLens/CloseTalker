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

private enum StitchColors {
    static let surface = Color(red: 0.98, green: 0.973, blue: 1.0) // #FAF8FF
    static let surfaceLowest = Color.white
    static let onSurface = Color(red: 0.075, green: 0.106, blue: 0.18) // #131B2E
    static let onSurfaceVariant = Color(red: 0.263, green: 0.275, blue: 0.333) // #434655
    static let outlineVariant = Color(red: 0.769, green: 0.773, blue: 0.843) // #C4C5D7
    static let primaryContainer = Color(red: 0.114, green: 0.306, blue: 0.847) // #1D4ED8
    static let secondary = Color(red: 0.0, green: 0.424, blue: 0.286) // #006C49
    static let secondaryContainer = Color(red: 0.424, green: 0.973, blue: 0.733) // #6CF8BB
    static let error = Color(red: 0.729, green: 0.102, blue: 0.102) // #BA1A1A
    static let errorContainer = Color(red: 1.0, green: 0.855, blue: 0.839) // #FFDAD6
}

struct ContentView: View {
    @ObservedObject var lifecycleManager: RadioLifecycleManager
    @State private var selectedTab: Int = 0
    @State private var draftMessage: String = ""
    @State private var showIdentityCard = false

    var body: some View {
        Group {
            if lifecycleManager.onboardingState.destination == .onboarding {
                OnboardingView(
                    lifecycleManager: lifecycleManager,
                    onPreviewIdentity: { showIdentityCard = true }
                )
            } else {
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
        }
        .sheet(isPresented: $showIdentityCard) {
            IdentityCardSheetView(
                lifecycleManager: lifecycleManager,
                onDismiss: { showIdentityCard = false }
            )
        }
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
        let state = lifecycleManager.onboardingState
        return NavigationStack {
            List {
                Section("Local Identity") {
                    Button {
                        showIdentityCard = true
                    } label: {
                        HStack(spacing: 14) {
                            QrMatrixCanvasView(payload: state.qrPayload)
                                .frame(width: 56, height: 56)
                            VStack(alignment: .leading, spacing: 2) {
                                Text(state.identity?.displayName ?? "Local Device")
                                    .font(.headline)
                                    .foregroundStyle(StitchColors.onSurface)
                                Text(state.peerCode)
                                    .font(.system(size: 14, weight: .semibold, design: .monospaced))
                                    .foregroundStyle(StitchColors.primaryContainer)
                                Text("Tap to show QR, verify peers, or edit")
                                    .font(.caption)
                                    .foregroundStyle(StitchColors.onSurfaceVariant)
                            }
                            Spacer()
                        }
                    }
                    .buttonStyle(.plain)
                }

                if state.hasMissingRadioPermissions {
                    Section("Radio Permissions") {
                        RadioPermissionListView(
                            items: state.radioPermissions,
                            onRequest: { lifecycleManager.requestPermission(for: $0) },
                            onOpenSettings: { lifecycleManager.openSystemSettings() }
                        )
                        .listRowInsets(EdgeInsets())
                    }
                }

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
                        "Local Identity",
                        lifecycleManager.readiness.identityInitialized ? "Initialized (\(state.peerCode))" : "Pending"
                    )
                    readinessRow("Verified Peers", String(state.verifiedPeers.count))
                    readinessRow(
                        "Adaptive Scan",
                        "\(lifecycleManager.chatSnapshot.adaptiveScanIntervalMs / 1000)s interval"
                    )
                    readinessRow(
                        "Pending Outbox",
                        String(lifecycleManager.chatSnapshot.pendingOutboxCount)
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
                                        .font(.subheadline.weight(.medium))
                                        .foregroundStyle(StitchColors.onSurface)
                                    Spacer()
                                    Text("\(snapshot.activeMedium.name) (\(snapshot.connectionState.name))")
                                        .font(.caption)
                                        .foregroundStyle(StitchColors.onSurfaceVariant)
                                }
                                Text("Signal: \(snapshot.rssiDbm.map { "\($0) dBm" } ?? "N/A") • PHY: \(snapshot.blePhyMode?.name ?? "N/A") • Fallbacks: \(snapshot.fallbackCount)")
                                    .font(.caption)
                                    .foregroundStyle(StitchColors.onSurfaceVariant)
                            }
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
                .font(.subheadline)
                .foregroundStyle(StitchColors.onSurfaceVariant)
            Spacer()
            Text(value)
                .font(.subheadline.weight(.medium))
                .foregroundStyle(StitchColors.onSurface)
                .multilineTextAlignment(.trailing)
        }
    }

    private func transportStatusLabel(_ capability: TransportCapability) -> String {
        if !capability.supportedByHardware { return "Hardware unavailable" }
        if !capability.permissionGranted { return "Permission pending" }
        if !capability.radioEnabled { return "Radio disabled" }
        return "Ready"
    }
}

private struct OnboardingView: View {
    @ObservedObject var lifecycleManager: RadioLifecycleManager
    let onPreviewIdentity: () -> Void

    var body: some View {
        let state = lifecycleManager.onboardingState
        VStack(spacing: 0) {
            ScrollView {
                VStack(alignment: .leading, spacing: 24) {
                    VStack(alignment: .leading, spacing: 8) {
                        Text("Set up your offline identity")
                            .font(.system(size: 28, weight: .bold))
                            .foregroundStyle(StitchColors.onSurface)
                        Text("Stored only on this device. No account or internet needed.")
                            .font(.subheadline)
                            .foregroundStyle(StitchColors.onSurfaceVariant)
                    }

                    // Identity Card
                    VStack(alignment: .leading, spacing: 20) {
                        VStack(alignment: .leading, spacing: 8) {
                            Text("Display name")
                                .font(.subheadline.weight(.semibold))
                                .foregroundStyle(StitchColors.onSurface)
                            TextField(
                                "Alex Rivera",
                                text: Binding(
                                    get: { state.displayNameDraft },
                                    set: { lifecycleManager.updateDisplayNameDraft($0) }
                                )
                            )
                            .textInputAutocapitalization(.words)
                            .autocorrectionDisabled(true)
                            .padding(.horizontal, 14)
                            .frame(minHeight: 48)
                            .background(StitchColors.surfaceLowest)
                            .overlay(
                                RoundedRectangle(cornerRadius: 8)
                                    .stroke(StitchColors.outlineVariant, lineWidth: 1)
                            )
                            if let error = state.displayNameError {
                                Text(error)
                                    .font(.caption)
                                    .foregroundStyle(StitchColors.error)
                            }
                        }

                        Divider()

                        Button(action: onPreviewIdentity) {
                            HStack(spacing: 16) {
                                QrMatrixCanvasView(payload: state.qrPayload)
                                    .frame(width: 64, height: 64)
                                VStack(alignment: .leading, spacing: 4) {
                                    Text("Peer code")
                                        .font(.caption)
                                        .foregroundStyle(StitchColors.onSurfaceVariant)
                                    Text(state.peerCode)
                                        .font(.system(size: 14, weight: .semibold, design: .monospaced))
                                        .foregroundStyle(StitchColors.onSurface)
                                    Text(state.hardwareBacked ? "Hardware-backed device key" : "On-device cryptographic key")
                                        .font(.caption)
                                        .foregroundStyle(StitchColors.onSurfaceVariant)
                                }
                                Spacer()
                            }
                        }
                        .buttonStyle(.plain)
                    }
                    .padding(24)
                    .background(StitchColors.surfaceLowest)
                    .clipShape(RoundedRectangle(cornerRadius: 12))
                    .overlay(
                        RoundedRectangle(cornerRadius: 12)
                            .stroke(StitchColors.outlineVariant, lineWidth: 1)
                    )

                    // Offline Radio Permissions
                    VStack(alignment: .leading, spacing: 8) {
                        Text("Offline radio permissions")
                            .font(.headline)
                            .foregroundStyle(StitchColors.onSurface)

                        RadioPermissionListView(
                            items: state.radioPermissions,
                            onRequest: { lifecycleManager.requestPermission(for: $0) },
                            onOpenSettings: { lifecycleManager.openSystemSettings() }
                        )
                    }
                }
                .padding(.horizontal, 20)
                .padding(.top, 28)
                .padding(.bottom, 24)
            }

            Button {
                lifecycleManager.completeOnboarding()
            } label: {
                Text("Continue to Discovery")
                    .font(.subheadline.weight(.semibold))
                    .foregroundStyle(.white)
                    .frame(maxWidth: .infinity, minHeight: 48)
                    .background(StitchColors.primaryContainer)
                    .clipShape(RoundedRectangle(cornerRadius: 8))
            }
            .padding(.horizontal, 20)
            .padding(.vertical, 16)
            .background(StitchColors.surface)
        }
        .background(StitchColors.surface.ignoresSafeArea())
    }
}

private struct RadioPermissionListView: View {
    let items: [RadioPermissionItem]
    let onRequest: (RadioPermissionGroup) -> Void
    let onOpenSettings: () -> Void

    var body: some View {
        VStack(spacing: 0) {
            ForEach(Array(items.enumerated()), id: \.offset) { index, item in
                if index > 0 {
                    Divider()
                }
                VStack(alignment: .leading, spacing: 8) {
                    HStack(spacing: 12) {
                        VStack(alignment: .leading, spacing: 2) {
                            Text(item.title)
                                .font(.headline)
                                .foregroundStyle(StitchColors.onSurface)
                            Text(item.subtitle)
                                .font(.subheadline)
                                .foregroundStyle(StitchColors.onSurfaceVariant)
                        }
                        Spacer()
                        permissionAction(for: item)
                    }
                    if item.needsRecovery {
                        Text(item.recoveryRationale)
                            .font(.caption)
                            .foregroundStyle(StitchColors.error)
                            .padding(8)
                            .frame(maxWidth: .infinity, alignment: .leading)
                            .background(StitchColors.errorContainer.opacity(0.6))
                            .clipShape(RoundedRectangle(cornerRadius: 8))
                    }
                }
                .padding(16)
            }
        }
        .background(StitchColors.surfaceLowest)
        .clipShape(RoundedRectangle(cornerRadius: 12))
        .overlay(
            RoundedRectangle(cornerRadius: 12)
                .stroke(StitchColors.outlineVariant, lineWidth: 1)
        )
    }

    @ViewBuilder
    private func permissionAction(for item: RadioPermissionItem) -> some View {
        switch item.state {
        case .granted:
            Label("Allowed", systemImage: "checkmark.circle.fill")
                .font(.caption.weight(.medium))
                .foregroundStyle(StitchColors.secondary)
                .padding(.horizontal, 12)
                .padding(.vertical, 6)
                .background(StitchColors.secondaryContainer.opacity(0.4))
                .clipShape(Capsule())
        case .notRequested:
            Button("Allow") { onRequest(item.group) }
                .font(.subheadline.weight(.semibold))
                .foregroundStyle(StitchColors.onSurface)
                .padding(.horizontal, 16)
                .frame(minHeight: 44)
                .overlay(
                    RoundedRectangle(cornerRadius: 8)
                        .stroke(StitchColors.outlineVariant, lineWidth: 1)
                )
        case .deniedRetryable:
            Button("Retry") { onRequest(item.group) }
                .font(.subheadline.weight(.semibold))
                .foregroundStyle(StitchColors.error)
                .padding(.horizontal, 16)
                .frame(minHeight: 44)
                .overlay(
                    RoundedRectangle(cornerRadius: 8)
                        .stroke(StitchColors.error, lineWidth: 1)
                )
        case .deniedPermanently:
            Button("Settings") { onOpenSettings() }
                .font(.subheadline.weight(.semibold))
                .foregroundStyle(StitchColors.error)
                .padding(.horizontal, 14)
                .frame(minHeight: 44)
                .overlay(
                    RoundedRectangle(cornerRadius: 8)
                        .stroke(StitchColors.error, lineWidth: 1)
                )
        default:
            Text("Unavailable")
                .font(.caption)
                .foregroundStyle(StitchColors.onSurfaceVariant)
        }
    }
}

private struct IdentityCardSheetView: View {
    @ObservedObject var lifecycleManager: RadioLifecycleManager
    let onDismiss: () -> Void

    @State private var editedName: String = ""
    @State private var peerInput: String = ""
    @State private var showResetAlert = false

    var body: some View {
        let state = lifecycleManager.onboardingState
        NavigationStack {
            ScrollView {
                VStack(spacing: 20) {
                    VStack(spacing: 12) {
                        QrMatrixCanvasView(payload: state.qrPayload)
                            .frame(width: 200, height: 200)
                        Text(state.identity?.displayName ?? state.displayNameDraft)
                            .font(.headline)
                            .foregroundStyle(StitchColors.onSurface)
                        Text(state.peerCode)
                            .font(.system(size: 20, weight: .bold, design: .monospaced))
                            .foregroundStyle(StitchColors.onSurface)
                        Text("Hardware-backed Ed25519 + X25519 device key")
                            .font(.caption)
                            .foregroundStyle(StitchColors.onSurfaceVariant)
                        Text(state.publicKeyFingerprint)
                            .font(.system(size: 11, design: .monospaced))
                            .foregroundStyle(StitchColors.onSurfaceVariant)
                    }
                    .padding(24)
                    .frame(maxWidth: .infinity)
                    .background(StitchColors.surfaceLowest)
                    .clipShape(RoundedRectangle(cornerRadius: 12))
                    .overlay(
                        RoundedRectangle(cornerRadius: 12)
                            .stroke(StitchColors.outlineVariant, lineWidth: 1)
                    )

                    VStack(alignment: .leading, spacing: 10) {
                        Text("Display name")
                            .font(.headline)
                        TextField("Display name", text: $editedName)
                            .padding(.horizontal, 12)
                            .frame(minHeight: 44)
                            .overlay(
                                RoundedRectangle(cornerRadius: 8)
                                    .stroke(StitchColors.outlineVariant, lineWidth: 1)
                            )
                        Button("Save display name") {
                            lifecycleManager.updateDisplayName(editedName)
                        }
                        .frame(maxWidth: .infinity, minHeight: 44)
                        .background(StitchColors.primaryContainer)
                        .foregroundStyle(.white)
                        .clipShape(RoundedRectangle(cornerRadius: 8))
                    }
                    .padding(16)
                    .background(StitchColors.surfaceLowest)
                    .clipShape(RoundedRectangle(cornerRadius: 12))
                    .overlay(
                        RoundedRectangle(cornerRadius: 12)
                            .stroke(StitchColors.outlineVariant, lineWidth: 1)
                    )

                    VStack(alignment: .leading, spacing: 10) {
                        Text("Verify a nearby peer")
                            .font(.headline)
                        TextField("CT-7492-K8 or QR payload", text: $peerInput)
                            .padding(.horizontal, 12)
                            .frame(minHeight: 44)
                            .overlay(
                                RoundedRectangle(cornerRadius: 8)
                                    .stroke(StitchColors.outlineVariant, lineWidth: 1)
                            )
                        Button("Verify peer offline") {
                            lifecycleManager.verifyPeerInput(peerInput)
                            peerInput = ""
                        }
                        .frame(maxWidth: .infinity, minHeight: 44)
                        .overlay(
                            RoundedRectangle(cornerRadius: 8)
                                .stroke(StitchColors.primaryContainer, lineWidth: 1)
                        )
                        if let feedback = state.verificationFeedback {
                            Text(feedback)
                                .font(.caption)
                                .foregroundStyle(StitchColors.secondary)
                        }
                    }
                    .padding(16)
                    .background(StitchColors.surfaceLowest)
                    .clipShape(RoundedRectangle(cornerRadius: 12))
                    .overlay(
                        RoundedRectangle(cornerRadius: 12)
                            .stroke(StitchColors.outlineVariant, lineWidth: 1)
                    )

                    Button(role: .destructive) {
                        showResetAlert = true
                    } label: {
                        Text("Reset local identity")
                            .frame(maxWidth: .infinity, minHeight: 44)
                    }
                    .overlay(
                        RoundedRectangle(cornerRadius: 8)
                            .stroke(StitchColors.error, lineWidth: 1)
                    )
                }
                .padding(20)
            }
            .background(StitchColors.surface.ignoresSafeArea())
            .navigationTitle("Local Identity Card")
            .toolbar {
                ToolbarItem(placement: .confirmationAction) {
                    Button("Done", action: onDismiss)
                }
            }
            .onAppear {
                editedName = state.identity?.displayName ?? state.displayNameDraft
            }
            .alert("Reset local identity?", isPresented: $showResetAlert) {
                Button("Reset identity", role: .destructive) {
                    lifecycleManager.resetLocalIdentity()
                    onDismiss()
                }
                Button("Cancel", role: .cancel) {}
            } message: {
                Text("This removes your Ed25519 and X25519 keys from iOS Keychain and generates a new peer code.")
            }
        }
    }
}

private struct QrMatrixCanvasView: View {
    let payload: String

    var body: some View {
        let matrix = QrCodeMatrix.companion.encode(text: payload)
        Canvas { context, size in
            let n = Int(matrix.size)
            let cell = min(size.width, size.height) / CGFloat(n)
            let dx = (size.width - cell * CGFloat(n)) / 2
            let dy = (size.height - cell * CGFloat(n)) / 2
            context.fill(Path(CGRect(origin: .zero, size: size)), with: .color(.white))
            for y in 0..<n {
                for x in 0..<n {
                    if matrix.isDark(x: Int32(x), y: Int32(y)) {
                        let rect = CGRect(
                            x: dx + CGFloat(x) * cell,
                            y: dy + CGFloat(y) * cell,
                            width: cell + 0.5,
                            height: cell + 0.5
                        )
                        context.fill(Path(rect), with: .color(StitchColors.onSurface))
                    }
                }
            }
        }
        .padding(6)
        .background(Color.white)
        .clipShape(RoundedRectangle(cornerRadius: 8))
        .overlay(
            RoundedRectangle(cornerRadius: 8)
                .stroke(StitchColors.outlineVariant, lineWidth: 1)
        )
    }
}
