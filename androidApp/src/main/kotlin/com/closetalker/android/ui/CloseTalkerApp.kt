package com.closetalker.android.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.closetalker.core.runtime.RuntimeReadiness
import com.closetalker.core.transport.LinkHealthSnapshot
import com.closetalker.core.transport.TransportCapability

@Composable
fun CloseTalkerApp(
    readiness: RuntimeReadiness,
    onRequestPermissions: (() -> Unit)? = null,
) {
    MaterialTheme {
        Surface(
            modifier = Modifier.fillMaxSize(),
            color = MaterialTheme.colorScheme.background,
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
                    style = MaterialTheme.typography.headlineMedium,
                    fontWeight = FontWeight.Bold,
                )
                Text(
                    text = "Offline-first single-hop local radio messaging",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )

                StatusCard(
                    title = "Local Runtime Readiness",
                    rows = listOf(
                        "Status" to readiness.summaryStatus,
                        "Platform" to readiness.platformName,
                        "Offline-Only Mode" to if (readiness.offlineOnlyMode) "Enabled (no internet permission)" else "Disabled",
                        "Topology" to if (readiness.singleHopOnly) "Single-hop direct only" else "Unsupported",
                        "Cloud Push" to if (readiness.cloudPushDisabled) "Disabled" else "Enabled",
                        "Local Identity" to if (readiness.identityInitialized) "Initialized" else "Pending setup",
                        "Active Sessions" to readiness.activeSessionCount.toString(),
                        "Lifecycle" to if (readiness.isForeground) "Foreground" else "Background",
                    ),
                )

                Card(
                    modifier = Modifier.fillMaxWidth(),
                    colors = CardDefaults.cardColors(
                        containerColor = MaterialTheme.colorScheme.surfaceVariant,
                    ),
                ) {
                    Column(
                        modifier = Modifier.padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Text(
                            text = "Automatic Radio Transports",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold,
                        )
                        readiness.registeredTransports.forEach { capability ->
                            TransportRow(capability)
                        }
                        val needsPermission = readiness.registeredTransports.any {
                            it.supportedByHardware && !it.permissionGranted
                        }
                        if (needsPermission && onRequestPermissions != null) {
                            Button(
                                onClick = onRequestPermissions,
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Text("Grant Nearby Radio Permissions")
                            }
                        }
                    }
                }

                if (readiness.linkHealthSnapshots.isNotEmpty()) {
                    Card(modifier = Modifier.fillMaxWidth()) {
                        Column(
                            modifier = Modifier.padding(16.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            Text(
                                text = "Direct Link Health",
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.SemiBold,
                            )
                            readiness.linkHealthSnapshots.forEach { snapshot ->
                                LinkHealthRow(snapshot)
                            }
                        }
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
            )
            Text(
                text = "${snapshot.activeMedium.name} (${snapshot.connectionState.name})",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Text(
            text = "Signal: $signalText • BLE PHY: $phyText • Fallbacks: ${snapshot.fallbackCount}",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun StatusCard(
    title: String,
    rows: List<Pair<String, String>>,
) {
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
            )
            rows.forEach { (label, value) ->
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(
                        text = label,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Text(
                        text = value,
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.Medium,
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
        )
        Text(
            text = stateLabel,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}
