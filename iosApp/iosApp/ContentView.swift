import SwiftUI
import Shared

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
    @State private var showIdentityCard = false

    var body: some View {
        Group {
            if lifecycleManager.onboardingState.destination == .onboarding {
                OnboardingView(
                    lifecycleManager: lifecycleManager,
                    onPreviewIdentity: { showIdentityCard = true }
                )
            } else {
                DiscoveryHomeView(
                    lifecycleManager: lifecycleManager,
                    onOpenIdentity: { showIdentityCard = true }
                )
            }
        }
        .sheet(isPresented: $showIdentityCard) {
            IdentityCardSheetView(
                lifecycleManager: lifecycleManager,
                onDismiss: { showIdentityCard = false }
            )
        }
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

private struct DiscoveryHomeView: View {
    @ObservedObject var lifecycleManager: RadioLifecycleManager
    let onOpenIdentity: () -> Void

    var body: some View {
        let state = lifecycleManager.onboardingState
        NavigationStack {
            ScrollView {
                VStack(alignment: .leading, spacing: 16) {
                    Button(action: onOpenIdentity) {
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
                        .padding(16)
                        .background(StitchColors.surfaceLowest)
                        .clipShape(RoundedRectangle(cornerRadius: 12))
                        .overlay(
                            RoundedRectangle(cornerRadius: 12)
                                .stroke(StitchColors.outlineVariant, lineWidth: 1)
                        )
                    }
                    .buttonStyle(.plain)

                    if state.hasMissingRadioPermissions {
                        VStack(alignment: .leading, spacing: 8) {
                            Text("Radio permissions needed for discovery")
                                .font(.headline)
                                .foregroundStyle(StitchColors.onSurface)
                            RadioPermissionListView(
                                items: state.radioPermissions,
                                onRequest: { lifecycleManager.requestPermission(for: $0) },
                                onOpenSettings: { lifecycleManager.openSystemSettings() }
                            )
                        }
                    }

                    VStack(alignment: .leading, spacing: 8) {
                        Text("Local Runtime Readiness")
                            .font(.headline)
                            .foregroundStyle(StitchColors.onSurface)
                        readinessRow("Status", lifecycleManager.readiness.summaryStatus)
                        readinessRow("Platform", lifecycleManager.readiness.platformName)
                        readinessRow("Offline-Only Mode", lifecycleManager.readiness.offlineOnlyMode ? "Enabled (zero network calls)" : "Disabled")
                        readinessRow("Topology", lifecycleManager.readiness.singleHopOnly ? "Single-hop direct only" : "Unsupported")
                        readinessRow("Local Identity", lifecycleManager.readiness.identityInitialized ? "Initialized (\(state.peerCode))" : "Pending")
                        readinessRow("Verified Peers", String(state.verifiedPeers.count))
                    }
                    .padding(16)
                    .background(StitchColors.surfaceLowest)
                    .clipShape(RoundedRectangle(cornerRadius: 12))
                    .overlay(
                        RoundedRectangle(cornerRadius: 12)
                            .stroke(StitchColors.outlineVariant, lineWidth: 1)
                    )

                    VStack(alignment: .leading, spacing: 8) {
                        Text("Automatic Radio Transports")
                            .font(.headline)
                            .foregroundStyle(StitchColors.onSurface)
                        ForEach(lifecycleManager.readiness.registeredTransports, id: \.medium) { capability in
                            readinessRow(capability.medium.name, transportStatusLabel(capability))
                        }
                    }
                    .padding(16)
                    .background(StitchColors.surfaceLowest)
                    .clipShape(RoundedRectangle(cornerRadius: 12))
                    .overlay(
                        RoundedRectangle(cornerRadius: 12)
                            .stroke(StitchColors.outlineVariant, lineWidth: 1)
                    )

                    if !lifecycleManager.readiness.linkHealthSnapshots.isEmpty {
                        VStack(alignment: .leading, spacing: 10) {
                            Text("Direct Link Health")
                                .font(.headline)
                                .foregroundStyle(StitchColors.onSurface)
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
                        .padding(16)
                        .background(StitchColors.surfaceLowest)
                        .clipShape(RoundedRectangle(cornerRadius: 12))
                        .overlay(
                            RoundedRectangle(cornerRadius: 12)
                                .stroke(StitchColors.outlineVariant, lineWidth: 1)
                        )
                    }
                }
                .padding(20)
            }
            .background(StitchColors.surface.ignoresSafeArea())
            .navigationTitle("CloseTalker")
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
