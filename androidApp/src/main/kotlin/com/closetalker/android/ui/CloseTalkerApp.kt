package com.closetalker.android.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.closetalker.android.update.GitHubReleaseInfo
import com.closetalker.android.update.UpdateUiState
import com.closetalker.core.discovery.RadioMedium
import com.closetalker.core.discovery.SignalQuality
import com.closetalker.core.discovery.TrackedPeer
import com.closetalker.core.messaging.DirectChatUiSnapshot
import com.closetalker.core.messaging.ThreadSummaryItem
import com.closetalker.core.onboarding.AppDestination
import com.closetalker.core.onboarding.OnboardingUiState
import com.closetalker.core.onboarding.RadioPermissionGroup
import com.closetalker.core.runtime.RuntimeReadiness
import com.closetalker.core.storage.DeliveryState
import com.closetalker.core.storage.DirectMessage
import com.closetalker.core.storage.MessageDirection
import com.closetalker.core.transport.LinkHealthSnapshot
import com.closetalker.core.transport.TransportCapability
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private enum class CloseTalkerTab(val label: String) {
    NEARBY("Nearby"),
    CHATS("Chats"),
    SETTINGS("Settings"),
}

@Composable
fun CloseTalkerApp(
    readiness: RuntimeReadiness,
    onboardingState: OnboardingUiState,
    chatSnapshot: DirectChatUiSnapshot,
    updateState: UpdateUiState = UpdateUiState(currentVersionName = "0.1.0"),
    onDisplayNameDraftChange: (String) -> Unit = {},
    onCompleteOnboarding: () -> Unit = {},
    onUpdateDisplayName: (String) -> Unit = {},
    onRequestPermission: (RadioPermissionGroup) -> Unit = {},
    onOpenSystemSettings: () -> Unit = {},
    onVerifyPeerInput: (String) -> Unit = {},
    onResetIdentity: () -> Unit = {},
    onSelectPeer: (String) -> Unit = {},
    onSendMessage: (String) -> Unit = {},
    onRetryMessage: (String) -> Unit = {},
    onCheckForUpdates: () -> Unit = {},
    onDownloadUpdate: (GitHubReleaseInfo) -> Unit = {},
    onInstallUpdate: () -> Unit = {},
    onDismissUpdatePrompt: () -> Unit = {},
) {
    var activeTab by rememberSaveable { mutableStateOf(CloseTalkerTab.NEARBY) }
    var showIdentityCard by remember { mutableStateOf(false) }

    CloseTalkerTheme {
        when {
            showIdentityCard -> {
                Surface(
                    modifier = Modifier.fillMaxSize(),
                    color = CloseTalkerColors.Surface,
                ) {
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
            }

            onboardingState.destination == AppDestination.ONBOARDING -> {
                Surface(
                    modifier = Modifier.fillMaxSize(),
                    color = CloseTalkerColors.Surface,
                ) {
                    OnboardingScreen(
                        state = onboardingState,
                        onDisplayNameChange = onDisplayNameDraftChange,
                        onRequestPermission = onRequestPermission,
                        onOpenSystemSettings = onOpenSystemSettings,
                        onPreviewIdentityCard = { showIdentityCard = true },
                        onContinueToDiscovery = onCompleteOnboarding,
                    )
                }
            }

            else -> {
                if (updateState.showAutoPromptDialog) {
                    UpdatePromptDialog(
                        state = updateState,
                        onDownloadUpdate = onDownloadUpdate,
                        onInstallUpdate = onInstallUpdate,
                        onDismiss = onDismissUpdatePrompt,
                    )
                }

                Scaffold(
                    containerColor = CloseTalkerColors.Surface,
                    contentWindowInsets = CloseTalkerWindowInsets.scaffoldContentInsets,
                    topBar = { CloseTalkerTopBar() },
                    bottomBar = {
                        CloseTalkerBottomNavBar(
                            activeTab = activeTab,
                            onSelectTab = { activeTab = it },
                        )
                    },
                ) { innerPadding ->
                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(innerPadding)
                            .consumeWindowInsets(innerPadding)
                            .imePadding()
                            .verticalScroll(rememberScrollState())
                            .padding(horizontal = 16.dp, vertical = 12.dp),
                        verticalArrangement = Arrangement.spacedBy(20.dp),
                    ) {
                        when (activeTab) {
                            CloseTalkerTab.NEARBY -> {
                                if (onboardingState.hasMissingRadioPermissions) {
                                    RadioPermissionsChecklistCard(
                                        permissions = onboardingState.radioPermissions,
                                        onRequestPermission = onRequestPermission,
                                        onOpenSystemSettings = onOpenSystemSettings,
                                    )
                                }
                                NearbyAndDirectChatScreen(
                                    snapshot = chatSnapshot,
                                    onSelectPeer = onSelectPeer,
                                    onSendMessage = onSendMessage,
                                    onRetryMessage = onRetryMessage,
                                )
                            }

                            CloseTalkerTab.CHATS -> LocalChatsScreen(
                                snapshot = chatSnapshot,
                                onOpenThread = { peerId ->
                                    onSelectPeer(peerId)
                                    activeTab = CloseTalkerTab.NEARBY
                                },
                            )

                            CloseTalkerTab.SETTINGS -> OfflineSettingsScreen(
                                readiness = readiness,
                                onboardingState = onboardingState,
                                snapshot = chatSnapshot,
                                updateState = updateState,
                                onOpenIdentityCard = { showIdentityCard = true },
                                onRequestPermission = onRequestPermission,
                                onOpenSystemSettings = onOpenSystemSettings,
                                onCheckForUpdates = onCheckForUpdates,
                                onDownloadUpdate = onDownloadUpdate,
                                onInstallUpdate = onInstallUpdate,
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun CloseTalkerTopBar() {
    Surface(
        color = CloseTalkerColors.SurfaceContainerLowest,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .windowInsetsPadding(CloseTalkerWindowInsets.topBarInsets)
                    .height(56.dp)
                    .padding(horizontal = 16.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    SensorsGlyph(color = CloseTalkerColors.Primary)
                    Text(
                        text = "CloseTalker",
                        fontSize = 18.sp,
                        fontWeight = FontWeight.Bold,
                        color = CloseTalkerColors.OnSurface,
                    )
                }
                Row(
                    modifier = Modifier
                        .clip(RoundedCornerShape(12.dp))
                        .background(CloseTalkerColors.SurfaceContainerLow)
                        .padding(horizontal = 10.dp, vertical = 5.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Box(
                        modifier = Modifier
                            .size(8.dp)
                            .clip(CircleShape)
                            .background(CloseTalkerColors.Primary),
                    )
                    Text(
                        text = "Offline",
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = CloseTalkerColors.OnSurfaceVariant,
                    )
                }
            }
            HorizontalDivider(
                color = CloseTalkerColors.OutlineVariant.copy(alpha = 0.5f),
            )
        }
    }
}

@Composable
private fun NearbyAndDirectChatScreen(
    snapshot: DirectChatUiSnapshot,
    onSelectPeer: (String) -> Unit,
    onSendMessage: (String) -> Unit,
    onRetryMessage: (String) -> Unit,
) {
    // Upper Section: Nearby Peers
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = "Nearby Peers",
                fontSize = 16.sp,
                fontWeight = FontWeight.SemiBold,
                color = CloseTalkerColors.OnSurface,
            )
            Text(
                text = "Direct Radio Only",
                fontSize = 11.sp,
                fontWeight = FontWeight.Medium,
                color = CloseTalkerColors.OnSurfaceVariant,
            )
        }

        ProximityRadarCard(peerCount = snapshot.nearbyPeers.size)

        if (snapshot.nearbyPeers.isEmpty()) {
            Surface(
                shape = RoundedCornerShape(12.dp),
                color = CloseTalkerColors.SurfaceContainerLowest,
                border = BorderStroke(1.dp, CloseTalkerColors.OutlineVariant),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Text(
                        text = "Scanning for nearby devices…",
                        fontSize = 14.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = CloseTalkerColors.OnSurface,
                    )
                    Text(
                        text = "Keep Bluetooth or Wi-Fi enabled. Peers in direct radio range appear here automatically.",
                        fontSize = 12.sp,
                        color = CloseTalkerColors.OnSurfaceVariant,
                    )
                }
            }
        } else {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                snapshot.nearbyPeers.forEach { peer ->
                    NearbyPeerRow(
                        peer = peer,
                        isSelected = peer.peerId == snapshot.selectedPeerId,
                        onClick = { onSelectPeer(peer.peerId) },
                    )
                }
            }
        }
    }

    // Lower Section: Inline Direct Chat
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        val chatHeading = snapshot.selectedPeerDisplayName?.let { "Direct Chat — $it" }
            ?: "Direct Chat"
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = chatHeading,
                fontSize = 16.sp,
                fontWeight = FontWeight.SemiBold,
                color = CloseTalkerColors.OnSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            Spacer(modifier = Modifier.width(8.dp))
            Text(
                text = "Stored locally",
                fontSize = 11.sp,
                fontWeight = FontWeight.Medium,
                color = CloseTalkerColors.OnSurfaceVariant,
            )
        }

        if (snapshot.showOfflinePeerBanner && snapshot.selectedPeerDisplayName != null) {
            OfflinePeerBanner(peerName = snapshot.selectedPeerDisplayName!!)
        }

        DirectChatCard(
            snapshot = snapshot,
            onSendMessage = onSendMessage,
            onRetryMessage = onRetryMessage,
        )
    }
}

@Composable
private fun ProximityRadarCard(peerCount: Int) {
    val countLabel = when (peerCount) {
        0 -> "No peers in direct range"
        1 -> "1 peer in direct range"
        else -> "$peerCount peers in direct range"
    }
    Surface(
        shape = RoundedCornerShape(12.dp),
        color = CloseTalkerColors.SurfaceContainerLowest,
        border = BorderStroke(1.dp, CloseTalkerColors.OutlineVariant),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Box(
                modifier = Modifier.size(44.dp),
                contentAlignment = Alignment.Center,
            ) {
                Canvas(modifier = Modifier.fillMaxSize()) {
                    val center = Offset(size.width / 2f, size.height / 2f)
                    val outerRadius = size.minDimension / 2f - 1.dp.toPx()
                    val innerRadius = outerRadius * 0.62f
                    drawCircle(
                        color = CloseTalkerColors.OutlineVariant,
                        radius = outerRadius,
                        center = center,
                        style = Stroke(width = 1.dp.toPx()),
                    )
                    drawCircle(
                        color = CloseTalkerColors.Primary.copy(alpha = 0.4f),
                        radius = innerRadius,
                        center = center,
                        style = Stroke(width = 1.dp.toPx()),
                    )
                    drawCircle(
                        color = CloseTalkerColors.Primary,
                        radius = 5.dp.toPx(),
                        center = center,
                    )

                    val dotOffsets = listOf(
                        Offset(size.width * 0.76f, size.height * 0.24f) to CloseTalkerColors.Primary,
                        Offset(size.width * 0.22f, size.height * 0.74f) to CloseTalkerColors.Secondary,
                        Offset(size.width * 0.74f, size.height * 0.80f) to CloseTalkerColors.Tertiary,
                    )
                    dotOffsets.take(peerCount.coerceAtMost(3)).forEach { (offset, color) ->
                        drawCircle(
                            color = CloseTalkerColors.SurfaceContainerLowest,
                            radius = 5.dp.toPx(),
                            center = offset,
                        )
                        drawCircle(
                            color = color,
                            radius = 3.5.dp.toPx(),
                            center = offset,
                        )
                    }
                }
            }
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    text = countLabel,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = CloseTalkerColors.OnSurface,
                )
                Text(
                    text = "Direct single-hop radio · No internet",
                    fontSize = 12.sp,
                    color = CloseTalkerColors.OnSurfaceVariant,
                )
            }
        }
    }
}

@Composable
private fun NearbyPeerRow(
    peer: TrackedPeer,
    isSelected: Boolean,
    onClick: () -> Unit,
) {
    val borderColor = if (isSelected) CloseTalkerColors.Primary else CloseTalkerColors.OutlineVariant
    val borderWidth = if (isSelected) 2.dp else 1.dp
    val statusColor = when {
        isSelected -> CloseTalkerColors.Primary
        peer.signalQuality == SignalQuality.WEAK -> CloseTalkerColors.Tertiary
        else -> CloseTalkerColors.OnSurfaceVariant
    }
    val activeBarColor = when {
        isSelected -> CloseTalkerColors.Primary
        peer.signalQuality == SignalQuality.WEAK -> CloseTalkerColors.Tertiary
        else -> CloseTalkerColors.OnSurface
    }

    Surface(
        shape = RoundedCornerShape(12.dp),
        color = CloseTalkerColors.SurfaceContainerLowest,
        border = BorderStroke(borderWidth, borderColor),
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 56.dp)
            .clickable(onClick = onClick),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                modifier = Modifier.weight(1f),
            ) {
                SignalStrengthBars(
                    bars = peer.signalBars,
                    activeColor = activeBarColor,
                )
                Column(verticalArrangement = Arrangement.spacedBy(1.dp)) {
                    Text(
                        text = peer.displayName,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = CloseTalkerColors.OnSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = peer.statusLabel(isSelected = isSelected),
                        fontSize = 12.sp,
                        color = statusColor,
                    )
                }
            }

            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                TransportBadge(
                    label = peer.transportLabel(),
                    highlighted = isSelected,
                )
                if (isSelected) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Filled.KeyboardArrowRight,
                        contentDescription = "Selected peer",
                        tint = CloseTalkerColors.Primary,
                        modifier = Modifier.size(20.dp),
                    )
                }
            }
        }
    }
}

@Composable
private fun SignalStrengthBars(
    bars: Int,
    activeColor: Color,
) {
    val heights = listOf(6.dp, 10.dp, 14.dp, 16.dp)
    Row(
        modifier = Modifier
            .semantics { contentDescription = "$bars of 4 signal bars" }
            .height(16.dp),
        horizontalArrangement = Arrangement.spacedBy(2.dp),
        verticalAlignment = Alignment.Bottom,
    ) {
        heights.forEachIndexed { index, barHeight ->
            val filled = index < bars
            Box(
                modifier = Modifier
                    .width(4.dp)
                    .height(barHeight)
                    .clip(RoundedCornerShape(2.dp))
                    .background(if (filled) activeColor else CloseTalkerColors.OutlineVariant),
            )
        }
    }
}

@Composable
private fun TransportBadge(
    label: String,
    highlighted: Boolean,
) {
    val bg = if (highlighted) CloseTalkerColors.PrimaryFixed else CloseTalkerColors.SurfaceContainerLow
    val fg = if (highlighted) CloseTalkerColors.OnPrimaryFixed else CloseTalkerColors.OnSurfaceVariant
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(12.dp))
            .background(bg)
            .padding(horizontal = 8.dp, vertical = 3.dp),
    ) {
        Text(
            text = label,
            fontSize = 11.sp,
            fontWeight = FontWeight.Medium,
            color = fg,
        )
    }
}

@Composable
private fun OfflinePeerBanner(peerName: String) {
    Surface(
        shape = RoundedCornerShape(12.dp),
        color = CloseTalkerColors.TertiaryFixed,
        border = BorderStroke(1.dp, CloseTalkerColors.TertiaryFixedDim),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Icon(
                imageVector = Icons.Default.Warning,
                contentDescription = "Peer out of range",
                tint = CloseTalkerColors.Tertiary,
                modifier = Modifier.size(18.dp),
            )
            Text(
                text = "$peerName is out of direct range. New messages queue locally until they return.",
                fontSize = 12.sp,
                color = CloseTalkerColors.OnTertiaryFixed,
            )
        }
    }
}

@Composable
private fun DirectChatCard(
    snapshot: DirectChatUiSnapshot,
    onSendMessage: (String) -> Unit,
    onRetryMessage: (String) -> Unit,
) {
    var draft by rememberSaveable(snapshot.selectedPeerId) { mutableStateOf("") }
    val hasSelectedPeer = snapshot.selectedPeerId != null

    Surface(
        shape = RoundedCornerShape(12.dp),
        color = CloseTalkerColors.SurfaceContainerLowest,
        border = BorderStroke(1.dp, CloseTalkerColors.OutlineVariant),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            if (!hasSelectedPeer) {
                Text(
                    text = "Select a nearby peer above to open a direct single-hop chat.",
                    fontSize = 13.sp,
                    color = CloseTalkerColors.OnSurfaceVariant,
                    modifier = Modifier.padding(vertical = 8.dp),
                )
            } else if (snapshot.activeMessages.isEmpty()) {
                Text(
                    text = "No messages with ${snapshot.selectedPeerDisplayName} yet. Messages are stored locally in SQLite.",
                    fontSize = 13.sp,
                    color = CloseTalkerColors.OnSurfaceVariant,
                    modifier = Modifier.padding(vertical = 8.dp),
                )
            } else {
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    snapshot.activeMessages.forEach { message ->
                        MessageBubble(
                            message = message,
                            onRetry = { onRetryMessage(message.messageId) },
                        )
                    }
                }
            }

            HorizontalDivider(color = CloseTalkerColors.OutlineVariant)

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                val placeholderText = snapshot.selectedPeerDisplayName?.let { "Message $it..." }
                    ?: "Select a peer first..."
                OutlinedTextField(
                    value = draft,
                    onValueChange = { draft = it },
                    enabled = hasSelectedPeer,
                    singleLine = true,
                    placeholder = {
                        Text(
                            text = placeholderText,
                            fontSize = 14.sp,
                            color = CloseTalkerColors.OnSurfaceVariant,
                        )
                    },
                    shape = RoundedCornerShape(12.dp),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = CloseTalkerColors.Primary,
                        unfocusedBorderColor = CloseTalkerColors.OutlineVariant,
                        focusedContainerColor = CloseTalkerColors.SurfaceContainerLowest,
                        unfocusedContainerColor = CloseTalkerColors.SurfaceContainerLowest,
                    ),
                    modifier = Modifier.weight(1f),
                )

                val canSend = hasSelectedPeer && draft.isNotBlank()
                Box(
                    modifier = Modifier
                        .size(48.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .background(
                            if (canSend) CloseTalkerColors.Primary else CloseTalkerColors.OutlineVariant,
                        )
                        .clickable(enabled = canSend) {
                            onSendMessage(draft)
                            draft = ""
                        },
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Filled.Send,
                        contentDescription = "Send message",
                        tint = CloseTalkerColors.OnPrimary,
                        modifier = Modifier.size(20.dp),
                    )
                }
            }
        }
    }
}

@Composable
private fun MessageBubble(
    message: DirectMessage,
    onRetry: () -> Unit,
) {
    val isOutgoing = message.direction == MessageDirection.OUTGOING
    val alignment = if (isOutgoing) Alignment.End else Alignment.Start
    val timeText = formatTimeHhMm(message.timestampEpochMs)

    Column(
        modifier = Modifier.fillMaxWidth(),
        horizontalAlignment = alignment,
    ) {
        val (containerColor, borderColor, textColor) = when {
            !isOutgoing -> Triple(
                CloseTalkerColors.SurfaceContainerLow,
                CloseTalkerColors.OutlineVariant,
                CloseTalkerColors.OnSurface,
            )

            message.deliveryState == DeliveryState.DELIVERED ||
                message.deliveryState == DeliveryState.SENT -> Triple(
                CloseTalkerColors.Primary,
                CloseTalkerColors.Primary,
                CloseTalkerColors.OnPrimary,
            )

            message.deliveryState == DeliveryState.QUEUED -> Triple(
                CloseTalkerColors.TertiaryFixed,
                CloseTalkerColors.TertiaryFixedDim,
                CloseTalkerColors.OnTertiaryFixed,
            )

            else -> Triple(
                CloseTalkerColors.ErrorContainer,
                CloseTalkerColors.Error,
                CloseTalkerColors.OnErrorContainer,
            )
        }

        Surface(
            shape = RoundedCornerShape(12.dp),
            color = containerColor,
            border = BorderStroke(1.dp, borderColor),
            modifier = Modifier.widthIn(max = 280.dp),
        ) {
            Text(
                text = message.body,
                fontSize = 14.sp,
                lineHeight = 20.sp,
                color = textColor,
                modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
            )
        }

        Row(
            modifier = Modifier.padding(top = 4.dp, start = 4.dp, end = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Text(
                text = timeText,
                fontSize = 11.sp,
                color = CloseTalkerColors.OnSurfaceVariant,
            )
            if (isOutgoing) {
                DeliveryStateBadge(
                    state = message.deliveryState,
                    attemptCount = message.attemptCount,
                    onRetry = onRetry,
                )
            }
        }
    }
}

@Composable
private fun DeliveryStateBadge(
    state: DeliveryState,
    attemptCount: Int,
    onRetry: () -> Unit,
) {
    when (state) {
        DeliveryState.DELIVERED -> {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(3.dp),
            ) {
                Icon(
                    imageVector = Icons.Default.CheckCircle,
                    contentDescription = "Delivered",
                    tint = CloseTalkerColors.Secondary,
                    modifier = Modifier.size(14.dp),
                )
                Text(
                    text = "Delivered",
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = CloseTalkerColors.Secondary,
                )
            }
        }

        DeliveryState.SENT -> {
            Text(
                text = if (attemptCount > 1) "Sent · Retry $attemptCount" else "Sent",
                fontSize = 12.sp,
                fontWeight = FontWeight.SemiBold,
                color = CloseTalkerColors.Primary,
            )
        }

        DeliveryState.QUEUED -> {
            Row(
                modifier = Modifier
                    .clip(RoundedCornerShape(12.dp))
                    .background(CloseTalkerColors.TertiaryFixed)
                    .padding(horizontal = 8.dp, vertical = 2.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Text(
                    text = "Queued · Retrying",
                    fontSize = 11.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = CloseTalkerColors.Tertiary,
                )
            }
        }

        DeliveryState.FAILED -> {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Text(
                    text = "Failed",
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = CloseTalkerColors.Error,
                )
                TextButton(
                    onClick = onRetry,
                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp),
                    modifier = Modifier.height(26.dp),
                ) {
                    Icon(
                        imageVector = Icons.Default.Refresh,
                        contentDescription = "Retry message",
                        tint = CloseTalkerColors.Primary,
                        modifier = Modifier.size(14.dp),
                    )
                    Spacer(modifier = Modifier.width(3.dp))
                    Text(
                        text = "Retry",
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = CloseTalkerColors.Primary,
                    )
                }
            }
        }
    }
}

@Composable
private fun LocalChatsScreen(
    snapshot: DirectChatUiSnapshot,
    onOpenThread: (String) -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = "Saved Direct Chats",
                fontSize = 16.sp,
                fontWeight = FontWeight.SemiBold,
                color = CloseTalkerColors.OnSurface,
            )
            Text(
                text = "Local SQLite",
                fontSize = 11.sp,
                fontWeight = FontWeight.Medium,
                color = CloseTalkerColors.OnSurfaceVariant,
            )
        }

        if (snapshot.threads.isEmpty()) {
            Surface(
                shape = RoundedCornerShape(12.dp),
                color = CloseTalkerColors.SurfaceContainerLowest,
                border = BorderStroke(1.dp, CloseTalkerColors.OutlineVariant),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text(
                    text = "No offline conversations stored yet. Select a nearby peer on the Nearby tab to start chatting.",
                    fontSize = 13.sp,
                    color = CloseTalkerColors.OnSurfaceVariant,
                    modifier = Modifier.padding(16.dp),
                )
            }
        } else {
            snapshot.threads.forEach { item ->
                ThreadSummaryRow(
                    item = item,
                    onClick = { onOpenThread(item.thread.peerId) },
                )
            }
        }
    }
}

@Composable
private fun ThreadSummaryRow(
    item: ThreadSummaryItem,
    onClick: () -> Unit,
) {
    Surface(
        shape = RoundedCornerShape(12.dp),
        color = CloseTalkerColors.SurfaceContainerLowest,
        border = BorderStroke(1.dp, CloseTalkerColors.OutlineVariant),
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(3.dp),
            ) {
                Text(
                    text = item.thread.peerDisplayName,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = CloseTalkerColors.OnSurface,
                )
                Text(
                    text = item.thread.lastMessagePreview,
                    fontSize = 12.sp,
                    color = CloseTalkerColors.OnSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Spacer(modifier = Modifier.width(8.dp))
            Column(
                horizontalAlignment = Alignment.End,
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                val reachLabel = if (item.isReachable) "In direct range" else "Out of range"
                val reachColor = if (item.isReachable) CloseTalkerColors.Secondary else CloseTalkerColors.Tertiary
                Text(
                    text = reachLabel,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = reachColor,
                )
                TransportBadge(
                    label = mediumDisplayName(item.thread.lastMedium),
                    highlighted = item.isReachable,
                )
            }
        }
    }
}

@Composable
private fun OfflineSettingsScreen(
    readiness: RuntimeReadiness,
    onboardingState: OnboardingUiState,
    snapshot: DirectChatUiSnapshot,
    updateState: UpdateUiState,
    onOpenIdentityCard: () -> Unit,
    onRequestPermission: (RadioPermissionGroup) -> Unit,
    onOpenSystemSettings: () -> Unit,
    onCheckForUpdates: () -> Unit,
    onDownloadUpdate: (GitHubReleaseInfo) -> Unit,
    onInstallUpdate: () -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
        Text(
            text = "Offline Identity & Radio",
            fontSize = 16.sp,
            fontWeight = FontWeight.SemiBold,
            color = CloseTalkerColors.OnSurface,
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
                    text = onboardingState.identity?.displayName ?: snapshot.localDisplayName,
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

        if (onboardingState.hasMissingRadioPermissions) {
            RadioPermissionsChecklistCard(
                permissions = onboardingState.radioPermissions,
                onRequestPermission = onRequestPermission,
                onOpenSystemSettings = onOpenSystemSettings,
            )
        }

        DiagnosticsCard(
            title = "Local Runtime Readiness",
            rows = listOf(
                "Status" to readiness.summaryStatus,
                "Platform" to readiness.platformName,
                "Offline-Only Mode" to if (readiness.offlineOnlyMode) "Enabled (core messaging 100% offline)" else "Disabled",
                "Topology" to if (readiness.singleHopOnly) "Single-hop direct only" else "Unsupported",
                "Cloud Push" to if (readiness.cloudPushDisabled) "Disabled" else "Enabled",
                "Local Identity" to if (readiness.identityInitialized) "Initialized (${onboardingState.peerCode})" else "Pending setup",
                "Verified Peers" to onboardingState.verifiedPeers.size.toString(),
                "Adaptive Scan" to "${snapshot.adaptiveScanIntervalMs / 1000L}s interval",
                "Pending Outbox" to snapshot.pendingOutboxCount.toString(),
                "Lifecycle" to if (readiness.isForeground) "Foreground" else "Background",
            ),
        )

        Surface(
            shape = RoundedCornerShape(12.dp),
            color = CloseTalkerColors.SurfaceContainerLowest,
            border = BorderStroke(1.dp, CloseTalkerColors.OutlineVariant),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Column(
                modifier = Modifier.padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Text(
                    text = "Automatic Radio Transports",
                    fontSize = 14.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = CloseTalkerColors.OnSurface,
                )
                readiness.registeredTransports.forEach { capability ->
                    TransportRow(capability)
                }
            }
        }

        AppUpdatesCard(
            state = updateState,
            onCheckForUpdates = onCheckForUpdates,
            onDownloadUpdate = onDownloadUpdate,
            onInstallUpdate = onInstallUpdate,
        )

        if (readiness.linkHealthSnapshots.isNotEmpty()) {
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(12.dp),
                color = CloseTalkerColors.SurfaceContainerLowest,
                border = BorderStroke(1.dp, CloseTalkerColors.OutlineVariant),
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Text(
                        text = "Direct Link Health",
                        fontSize = 14.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = CloseTalkerColors.OnSurface,
                    )
                    readiness.linkHealthSnapshots.forEach { linkSnapshot ->
                        LinkHealthRow(linkSnapshot)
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
private fun DiagnosticsCard(
    title: String,
    rows: List<Pair<String, String>>,
) {
    Surface(
        shape = RoundedCornerShape(12.dp),
        color = CloseTalkerColors.SurfaceContainerLowest,
        border = BorderStroke(1.dp, CloseTalkerColors.OutlineVariant),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(
                text = title,
                fontSize = 14.sp,
                fontWeight = FontWeight.SemiBold,
                color = CloseTalkerColors.OnSurface,
            )
            rows.forEach { (label, value) ->
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(
                        text = label,
                        fontSize = 13.sp,
                        color = CloseTalkerColors.OnSurfaceVariant,
                    )
                    Text(
                        text = value,
                        fontSize = 13.sp,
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
            text = mediumDisplayName(capability.medium),
            fontSize = 13.sp,
            fontWeight = FontWeight.Medium,
            color = CloseTalkerColors.OnSurface,
        )
        Text(
            text = stateLabel,
            fontSize = 13.sp,
            color = CloseTalkerColors.OnSurfaceVariant,
        )
    }
}

@Composable
private fun CloseTalkerBottomNavBar(
    activeTab: CloseTalkerTab,
    onSelectTab: (CloseTalkerTab) -> Unit,
) {
    Surface(
        color = CloseTalkerColors.SurfaceContainerLowest,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            HorizontalDivider(
                color = CloseTalkerColors.OutlineVariant.copy(alpha = 0.5f),
            )
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .windowInsetsPadding(CloseTalkerWindowInsets.bottomBarInsets)
                    .padding(horizontal = 16.dp, vertical = 8.dp),
                horizontalArrangement = Arrangement.SpaceAround,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                CloseTalkerTab.entries.forEach { tab ->
                    val selected = tab == activeTab
                    val bg = if (selected) CloseTalkerColors.PrimaryFixed else Color.Transparent
                    val fg = if (selected) CloseTalkerColors.OnPrimaryFixed else CloseTalkerColors.OnSurfaceVariant
                    Column(
                        modifier = Modifier
                            .clip(RoundedCornerShape(12.dp))
                            .background(bg)
                            .clickable { onSelectTab(tab) }
                            .padding(horizontal = 18.dp, vertical = 8.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(2.dp),
                    ) {
                        Text(
                            text = tab.label,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = fg,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun SensorsGlyph(color: Color) {
    Canvas(modifier = Modifier.size(20.dp)) {
        val center = Offset(size.width / 2f, size.height / 2f)
        drawCircle(color = color, radius = 2.5.dp.toPx(), center = center)
        drawCircle(
            color = color,
            radius = 6.dp.toPx(),
            center = center,
            style = Stroke(width = 1.6.dp.toPx()),
        )
        drawCircle(
            color = color.copy(alpha = 0.5f),
            radius = 9.dp.toPx(),
            center = center,
            style = Stroke(width = 1.4.dp.toPx()),
        )
    }
}

private fun mediumDisplayName(medium: RadioMedium): String = when (medium) {
    RadioMedium.WIFI_DIRECT -> "Wi-Fi Direct"
    RadioMedium.BLUETOOTH_LE -> "BLE"
    RadioMedium.WIFI_AWARE -> "Wi-Fi Aware"
    RadioMedium.LOCAL_WIFI -> "Local Wi-Fi"
}

private fun formatTimeHhMm(epochMs: Long): String {
    val formatter = SimpleDateFormat("HH:mm", Locale.US)
    return formatter.format(Date(epochMs))
}
