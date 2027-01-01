package com.closetalker.core.onboarding

import com.closetalker.core.currentTimeEpochMs
import com.closetalker.core.discovery.RadioMedium
import com.closetalker.core.identity.DeviceKeyStorage
import com.closetalker.core.identity.DevicePublicKeys
import com.closetalker.core.identity.LocalIdentity
import com.closetalker.core.identity.LocalIdentityStore
import com.closetalker.core.identity.PeerIdentityCodec
import com.closetalker.core.identity.PeerVerificationPayload

/**
 * Top-level offline app destination.
 */
enum class AppDestination {
    ONBOARDING,
    DISCOVERY,
}

/**
 * Grouped radio permissions shown in the guided offline setup checklist.
 */
enum class RadioPermissionGroup {
    BLUETOOTH_LE,
    WIFI_DIRECT_AND_AWARE,
}

/**
 * State of a radio permission group, including recovery states when denied.
 */
enum class RadioPermissionState {
    NOT_REQUESTED,
    GRANTED,
    DENIED_RETRYABLE,
    DENIED_PERMANENTLY,
    UNSUPPORTED,
}

data class RadioPermissionItem(
    val group: RadioPermissionGroup,
    val title: String,
    val subtitle: String,
    val recoveryRationale: String,
    val affectedMediums: List<RadioMedium>,
    val state: RadioPermissionState,
) {
    val isAllowed: Boolean
        get() = state == RadioPermissionState.GRANTED

    val needsRecovery: Boolean
        get() = state == RadioPermissionState.DENIED_RETRYABLE ||
            state == RadioPermissionState.DENIED_PERMANENTLY
}

data class VerifiedPeerRecord(
    val peerCode: String,
    val displayName: String,
    val verifiedAtEpochMs: Long,
)

/**
 * Immutable UI state snapshot for onboarding, identity card, and radio permission readiness.
 */
data class OnboardingUiState(
    val destination: AppDestination,
    val displayNameDraft: String,
    val identity: LocalIdentity?,
    val peerCode: String,
    val qrPayload: String,
    val publicKeyFingerprint: String,
    val ed25519PublicKeyHex: String,
    val x25519PublicKeyHex: String,
    val hardwareBacked: Boolean,
    val radioPermissions: List<RadioPermissionItem>,
    val verifiedPeers: List<VerifiedPeerRecord>,
    val displayNameError: String? = null,
    val verificationFeedback: String? = null,
) {
    val canCompleteOnboarding: Boolean
        get() = displayNameDraft.trim().isNotEmpty() && peerCode.isNotEmpty()

    val hasMissingRadioPermissions: Boolean
        get() = radioPermissions.any {
            it.state != RadioPermissionState.GRANTED && it.state != RadioPermissionState.UNSUPPORTED
        }

    val allSupportedRadiosAllowed: Boolean
        get() = !hasMissingRadioPermissions
}

/**
 * Zero-network coordinator managing first-run cryptographic identity setup, display name updates,
 * radio permission checklist + recovery states, in-person peer verification, and identity reset.
 */
class OnboardingCoordinator(
    private val keyStorage: DeviceKeyStorage,
    private val identityStore: LocalIdentityStore,
    private val clockEpochMs: () -> Long = ::currentTimeEpochMs,
    initialBluetoothState: RadioPermissionState = RadioPermissionState.NOT_REQUESTED,
    initialWifiState: RadioPermissionState = RadioPermissionState.NOT_REQUESTED,
) {
    private var currentPublicKeys: DevicePublicKeys
    private var currentIdentity: LocalIdentity?
    private var displayNameDraft: String
    private var bluetoothState: RadioPermissionState = initialBluetoothState
    private var wifiState: RadioPermissionState = initialWifiState
    private val verifiedPeers = mutableListOf<VerifiedPeerRecord>()
    private var displayNameError: String? = null
    private var verificationFeedback: String? = null

    /**
     * Supplies the P-256 key that secures this device's chats, so the QR code can carry it.
     * Without it the code still identifies this person but cannot verify their chats.
     */
    var chatPublicKeyProvider: (() -> ByteArray)? = null

    init {
        currentPublicKeys = keyStorage.getOrCreateKeyPairs()
        val stored = identityStore.getIdentity()
        val expectedPeerCode = PeerIdentityCodec.derivePeerCode(currentPublicKeys)
        if (stored != null && stored.ed25519PublicKeyHex == currentPublicKeys.ed25519PublicKeyHex) {
            currentIdentity = stored
            displayNameDraft = stored.displayName
        } else if (stored != null && stored.ed25519PublicKeyHex.isEmpty()) {
            // Upgrade legacy foundation identity record with newly generated key metadata
            val upgraded = stored.copy(
                deviceId = currentPublicKeys.deviceId,
                publicKeyFingerprint = currentPublicKeys.fingerprint,
                ed25519PublicKeyHex = currentPublicKeys.ed25519PublicKeyHex,
                x25519PublicKeyHex = currentPublicKeys.x25519PublicKeyHex,
                peerCode = expectedPeerCode,
                hardwareBacked = currentPublicKeys.hardwareBacked,
            )
            identityStore.saveIdentity(upgraded)
            currentIdentity = upgraded
            displayNameDraft = upgraded.displayName
        } else {
            currentIdentity = null
            displayNameDraft = ""
        }
    }

    fun currentState(): OnboardingUiState {
        val peerCode = PeerIdentityCodec.derivePeerCode(currentPublicKeys)
        val effectiveName = displayNameDraft.trim().ifEmpty { currentIdentity?.displayName ?: "CloseTalker" }
        val qrPayload = PeerIdentityCodec.encodeQrPayload(
            publicKeys = currentPublicKeys,
            displayName = effectiveName,
            chatPublicKey = chatPublicKeyProvider?.invoke(),
        )
        val destination = if (currentIdentity?.onboardingCompleted == true) {
            AppDestination.DISCOVERY
        } else {
            AppDestination.ONBOARDING
        }
        return OnboardingUiState(
            destination = destination,
            displayNameDraft = displayNameDraft,
            identity = currentIdentity,
            peerCode = peerCode,
            qrPayload = qrPayload,
            publicKeyFingerprint = currentPublicKeys.fingerprint,
            ed25519PublicKeyHex = currentPublicKeys.ed25519PublicKeyHex,
            x25519PublicKeyHex = currentPublicKeys.x25519PublicKeyHex,
            hardwareBacked = currentPublicKeys.hardwareBacked,
            radioPermissions = buildRadioPermissions(),
            verifiedPeers = verifiedPeers.toList(),
            displayNameError = displayNameError,
            verificationFeedback = verificationFeedback,
        )
    }

    fun updateDisplayNameDraft(newDraft: String): OnboardingUiState {
        displayNameDraft = newDraft
        if (newDraft.trim().isNotEmpty()) {
            displayNameError = null
        }
        return currentState()
    }

    /**
     * Saves the local profile and marks onboarding complete so subsequent launches
     * open directly into peer discovery.
     */
    fun completeOnboarding(): OnboardingUiState {
        val trimmed = displayNameDraft.trim()
        if (trimmed.isEmpty()) {
            displayNameError = "Enter a display name to continue"
            return currentState()
        }
        displayNameError = null
        val peerCode = PeerIdentityCodec.derivePeerCode(currentPublicKeys)
        val existingCreatedAt = currentIdentity?.createdAtEpochMs ?: clockEpochMs()
        val saved = LocalIdentity(
            deviceId = currentPublicKeys.deviceId,
            displayName = trimmed,
            publicKeyFingerprint = currentPublicKeys.fingerprint,
            createdAtEpochMs = existingCreatedAt,
            ed25519PublicKeyHex = currentPublicKeys.ed25519PublicKeyHex,
            x25519PublicKeyHex = currentPublicKeys.x25519PublicKeyHex,
            peerCode = peerCode,
            hardwareBacked = currentPublicKeys.hardwareBacked,
            onboardingCompleted = true,
        )
        identityStore.saveIdentity(saved)
        currentIdentity = saved
        displayNameDraft = trimmed
        return currentState()
    }

    /**
     * Updates the local display name after onboarding without rotating or modifying
     * the underlying Ed25519/X25519 public keys or peer code.
     */
    fun updateDisplayName(newDisplayName: String): OnboardingUiState {
        val trimmed = newDisplayName.trim()
        if (trimmed.isEmpty()) {
            displayNameError = "Display name cannot be blank"
            return currentState()
        }
        displayNameError = null
        val base = currentIdentity
        val peerCode = PeerIdentityCodec.derivePeerCode(currentPublicKeys)
        val updated = LocalIdentity(
            deviceId = currentPublicKeys.deviceId,
            displayName = trimmed,
            publicKeyFingerprint = currentPublicKeys.fingerprint,
            createdAtEpochMs = base?.createdAtEpochMs ?: clockEpochMs(),
            ed25519PublicKeyHex = currentPublicKeys.ed25519PublicKeyHex,
            x25519PublicKeyHex = currentPublicKeys.x25519PublicKeyHex,
            peerCode = peerCode,
            hardwareBacked = currentPublicKeys.hardwareBacked,
            onboardingCompleted = base?.onboardingCompleted ?: false,
        )
        identityStore.saveIdentity(updated)
        currentIdentity = updated
        displayNameDraft = trimmed
        return currentState()
    }

    fun updateRadioPermission(
        group: RadioPermissionGroup,
        state: RadioPermissionState,
    ): OnboardingUiState {
        when (group) {
            RadioPermissionGroup.BLUETOOTH_LE -> bluetoothState = state
            RadioPermissionGroup.WIFI_DIRECT_AND_AWARE -> wifiState = state
        }
        return currentState()
    }

    /**
     * Verifies a nearby peer's QR payload or short peer code completely offline.
     */
    fun verifyPeerInput(rawInput: String): OnboardingUiState {
        val trimmed = rawInput.trim()
        if (trimmed.isEmpty()) {
            verificationFeedback = "Scan or paste their QR code"
            return currentState()
        }

        val parsed: PeerVerificationPayload? = PeerIdentityCodec.parseAndVerifyQrPayload(trimmed)
        if (parsed != null) {
            if (!parsed.isCodeVerified) {
                verificationFeedback = "Peer code does not match the scanned public key"
                return currentState()
            }
            recordVerifiedPeer(parsed.peerCode, parsed.displayName)
            verificationFeedback = "Verified ${parsed.displayName} (${parsed.peerCode})"
            return currentState()
        }

        val normalizedCode = trimmed.uppercase()
        if (PeerIdentityCodec.isValidPeerCodeFormat(normalizedCode)) {
            if (normalizedCode == PeerIdentityCodec.derivePeerCode(currentPublicKeys)) {
                verificationFeedback = "That is your own local peer code"
                return currentState()
            }
            verificationFeedback = "A typed code can't verify someone. Scan their QR code instead."
            return currentState()
        }

        verificationFeedback = "Unrecognized peer code or QR payload format"
        return currentState()
    }

    fun clearVerificationFeedback(): OnboardingUiState {
        verificationFeedback = null
        return currentState()
    }

    /**
     * Deletes existing local keys and profile, generates a fresh Ed25519 + X25519 keypair,
     * and returns to onboarding.
     */
    fun resetLocalIdentity(): OnboardingUiState {
        keyStorage.deleteKeys()
        identityStore.clearIdentity()
        verifiedPeers.clear()
        currentPublicKeys = keyStorage.getOrCreateKeyPairs()
        currentIdentity = null
        displayNameDraft = ""
        displayNameError = null
        verificationFeedback = null
        return currentState()
    }

    private fun recordVerifiedPeer(peerCode: String, displayName: String) {
        verifiedPeers.removeAll { it.peerCode == peerCode }
        verifiedPeers.add(
            0,
            VerifiedPeerRecord(
                peerCode = peerCode,
                displayName = displayName,
                verifiedAtEpochMs = clockEpochMs(),
            ),
        )
    }

    private fun buildRadioPermissions(): List<RadioPermissionItem> = listOf(
        RadioPermissionItem(
            group = RadioPermissionGroup.BLUETOOTH_LE,
            title = "Bluetooth (BLE)",
            subtitle = "Find nearby devices",
            recoveryRationale = "Bluetooth LE is required to discover and advertise to nearby peers offline without cellular or internet.",
            affectedMediums = listOf(RadioMedium.BLUETOOTH_LE),
            state = bluetoothState,
        ),
        RadioPermissionItem(
            group = RadioPermissionGroup.WIFI_DIRECT_AND_AWARE,
            title = "Wi-Fi Direct & Aware",
            subtitle = "High-speed direct messaging",
            recoveryRationale = "Nearby Wi-Fi access enables direct single-hop messaging without a router or internet connection.",
            affectedMediums = listOf(RadioMedium.WIFI_DIRECT, RadioMedium.WIFI_AWARE),
            state = wifiState,
        ),
    )
}
