package com.closetalker.android.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.closetalker.android.ui.theme.CloseTalkerColors
import com.closetalker.android.ui.theme.CloseTalkerTheme
import com.closetalker.core.onboarding.AppDestination
import com.closetalker.core.onboarding.OnboardingUiState
import com.closetalker.core.onboarding.RadioPermissionGroup
import com.closetalker.core.runtime.RuntimeReadiness
import com.closetalker.core.transport.LinkHealthSnapshot
import com.closetalker.core.transport.TransportCapability

@Composable
fun CloseTalkerApp(
    readiness: RuntimeReadiness,
    onboardingState: OnboardingUiState,
    onDisplayNameDraftChange: (String) -> Unit,
    onCompleteOnboarding: () -> Unit,
    onUpdateDisplayName: (String) -> Unit,
    onRequestPermission: (RadioPermissionGroup) -> Unit,
    onOpenSystemSettings: () -> Unit,
    onVerifyPeerInput: (String) -> Unit,
    onResetIdentity: () -> Unit,
) {
    var showIdentityCard by remember { mutableStateOf(false) }

    CloseTalkerTheme {
        Surface(
            modifier = Modifier.fillMaxSize(),
            color = CloseTalkerColors.Surface,
        ) {
            when {
                showIdentityCard -> {
                    IdentityCardScreen(
                        state = onboardingState,
                        onUpdateDisplayName = onUpdateDisplayName,
                        onVerifyPeerInput = onVerifyPeerInput,
                        onResetIdentity = {
                            showIdentityCard = false
                            onResetIdentity()
                        },
                        onClose = { showIdentityCard = false },
                    )
                }

                onboardingState.destination == AppDestination.ONBOARDING -> {
                    OnboardingScreen(
                        state = onboardingState,
                        onDisplayNameChange = onDisplayNameDraftChange,
                        onRequestPermission = onRequestPermission,
                        onOpenSystemSettings = onOpenSystemSettings,
                        onPreviewIdentityCard = { showIdentityCard = true },
                        onContinueToDiscovery = onCompleteOnboarding,
                    )
                }

                else -> {
                    DiscoveryHomeScreen(
                        readiness = readiness,
                        onboardingState = onboardingState,
                        onOpenIdentityCard = { showIdentityCard = true },
                        onRequestPermission = onRequestPermission,
                        onOpenSystemSettings = onOpenSystemSettings,
                    )
                }
            }
        }
    }
}

@Composable
private fun DiscoveryHomeScreen(
    readiness: RuntimeReadiness,
    onboardingState: OnboardingUiState,
    onOpenIdentityCard: () -> Unit,
    onRequestPermission: (RadioPermissionGroup) -> Unit,
    onOpenSystemSettings: () -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Text(
            text = "CloseTalker",
            style = MaterialTheme.typography.headlineLarge,
            color = CloseTalkerColors.OnSurface,
        )
        Text(
            text = "Offline-first single-hop peer discovery",
            style = MaterialTheme.typography.bodyMedium,
            color = CloseTalkerColors.OnSurfaceVariant,
        )

        // Local Identity Summary Card (opens full QR / peer verification / edit / reset)
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(12.dp))
                .background(CloseTalkerColors.SurfaceContainerLowest)
                .border(1.dp, CloseTalkerColors.OutlineVariant, RoundedCornerShape(12.dp))
                .clickable(onClick = onOpenIdentityCard)
                .padding(16.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            QrCodeView(
                payload = onboardingState.qrPayload,
                modifier = Modifier.size(56.dp),
                innerPadding = 4.dp,
            )
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                Text(
                    text = onboardingState.identity?.displayName ?: "Local Device",
                    style = MaterialTheme.typography.titleMedium,
                    color = CloseTalkerColors.OnSurface,
                )
                Text(
                    text = onboardingState.peerCode,
                    fontFamily = FontFamily.Monospace,
                    fontWeight = FontWeight.SemiBold,
                    fontSize = 14.sp,
                    color = CloseTalkerColors.PrimaryContainer,
                )
                Text(
                    text = "Tap to show QR, verify peers, or edit",
                    style = MaterialTheme.typography.labelSmall,
                    color = CloseTalkerColors.OnSurfaceVariant,
                )
            }
            OutlinedButton(
                onClick = onOpenIdentityCard,
                shape = RoundedCornerShape(8.dp),
                border = BorderStroke(1.dp, CloseTalkerColors.OutlineVariant),
            ) {
                Text("Identity", style = MaterialTheme.typography.labelLarge)
            }
        }

        // Guided Radio Permission Recovery Checklist (when any radio permission is missing)
        if (onboardingState.hasMissingRadioPermissions) {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = "Radio permissions needed for discovery",
                    style = MaterialTheme.typography.titleMedium,
                    color = CloseTalkerColors.OnSurface,
                )
                RadioPermissionsChecklistCard(
                    permissions = onboardingState.radioPermissions,
                    onRequestPermission = onRequestPermission,
                    onOpenSystemSettings = onOpenSystemSettings,
                )
            }
        }

        StatusCard(
            title = "Local Runtime Readiness",
            rows = listOf(
                "Status" to readiness.summaryStatus,
                "Platform" to readiness.platformName,
                "Offline-Only Mode" to if (readiness.offlineOnlyMode) "Enabled (no internet permission)" else "Disabled",
                "Topology" to if (readiness.singleHopOnly) "Single-hop direct only" else "Unsupported",
                "Cloud Push" to if (readiness.cloudPushDisabled) "Disabled" else "Enabled",
                "Local Identity" to if (readiness.identityInitialized) "Initialized (${onboardingState.peerCode})" else "Pending setup",
                "Verified Peers" to onboardingState.verifiedPeers.size.toString(),
                "Lifecycle" to if (readiness.isForeground) "Foreground" else "Background",
            ),
        )

        Card(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(12.dp),
            colors = CardDefaults.cardColors(
                containerColor = CloseTalkerColors.SurfaceContainerLowest,
            ),
            border = BorderStroke(1.dp, CloseTalkerColors.OutlineVariant),
        ) {
            Column(
                modifier = Modifier.padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Text(
                    text = "Automatic Radio Transports",
                    style = MaterialTheme.typography.titleMedium,
                    color = CloseTalkerColors.OnSurface,
                )
                readiness.registeredTransports.forEach { capability ->
                    TransportRow(capability)
                }
            }
        }

        if (readiness.linkHealthSnapshots.isNotEmpty()) {
            Card(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(12.dp),
                colors = CardDefaults.cardColors(
                    containerColor = CloseTalkerColors.SurfaceContainerLowest,
                ),
                border = BorderStroke(1.dp, CloseTalkerColors.OutlineVariant),
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Text(
                        text = "Direct Link Health",
                        style = MaterialTheme.typography.titleMedium,
                        color = CloseTalkerColors.OnSurface,
                    )
                    readiness.linkHealthSnapshots.forEach { snapshot ->
                        LinkHealthRow(snapshot)
                    }
                }
            }
        }
    }
}

@Composable
private fun LinkHealthRow(snapshot: LinkHealthSnapshot) {
    val signalText = snapshot.rssiDbm?.let { "$it dBm" } ?: "N/A"
    val phyText = snapshot.blePhyMode?.name ?: "N/A"
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(
                text = snapshot.peerId,
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.Medium,
                color = CloseTalkerColors.OnSurface,
            )
            Text(
                text = "${snapshot.activeMedium.name} (${snapshot.connectionState.name})",
                style = MaterialTheme.typography.bodySmall,
                color = CloseTalkerColors.OnSurfaceVariant,
            )
        }
        Text(
            text = "Signal: $signalText • BLE PHY: $phyText • Fallbacks: ${snapshot.fallbackCount}",
            style = MaterialTheme.typography.bodySmall,
            color = CloseTalkerColors.OnSurfaceVariant,
        )
    }
}

@Composable
private fun StatusCard(
    title: String,
    rows: List<Pair<String, String>>,
) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(12.dp),
        colors = CardDefaults.cardColors(
            containerColor = CloseTalkerColors.SurfaceContainerLowest,
        ),
        border = BorderStroke(1.dp, CloseTalkerColors.OutlineVariant),
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleMedium,
                color = CloseTalkerColors.OnSurface,
            )
            rows.forEach { (label, value) ->
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(
                        text = label,
                        style = MaterialTheme.typography.bodyMedium,
                        color = CloseTalkerColors.OnSurfaceVariant,
                    )
                    Text(
                        text = value,
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.Medium,
                        color = CloseTalkerColors.OnSurface,
                    )
                }
            }
        }
    }
}

@Composable
private fun TransportRow(capability: TransportCapability) {
    val stateLabel = when {
        !capability.supportedByHardware -> "Hardware unavailable"
        !capability.permissionGranted -> "Permission pending"
        !capability.radioEnabled -> "Radio disabled"
        else -> "Ready"
    }
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Text(
            text = capability.medium.name,
            style = MaterialTheme.typography.bodyMedium,
            fontWeight = FontWeight.Medium,
            color = CloseTalkerColors.OnSurface,
        )
        Text(
            text = stateLabel,
            style = MaterialTheme.typography.bodyMedium,
            color = CloseTalkerColors.OnSurfaceVariant,
        )
    }
}
