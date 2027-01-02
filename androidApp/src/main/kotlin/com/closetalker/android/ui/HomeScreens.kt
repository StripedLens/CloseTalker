package com.closetalker.android.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Badge
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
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
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import com.closetalker.android.R
import com.closetalker.android.ui.theme.CloseTalkerColors
import com.closetalker.android.ui.theme.CloseTalkerShapes
import com.closetalker.android.ui.theme.CloseTalkerSizes
import com.closetalker.android.ui.theme.CloseTalkerSpacing
import com.closetalker.android.ui.theme.CloseTalkerText
import com.closetalker.core.discovery.TrackedPeer
import com.closetalker.core.identity.PeerIdentityCodec
import com.closetalker.core.messaging.DirectChatUiSnapshot
import com.closetalker.core.messaging.ThreadSummaryItem

// --- Nearby ---

@Composable
internal fun NearbyScreen(
    state: AppUiState,
    actions: AppActions,
    onScan: () -> Unit,
    onShowMyCode: () -> Unit,
) {
    val people = state.chat.nearbyPeers.filter { it.isReachable }
    val problem = state.radio.problem
    var showFindByCode by rememberSaveable { mutableStateOf(false) }

    if (showFindByCode) {
        FindByCodeDialog(onFind = actions::findByCode, onDismiss = { showFindByCode = false })
    }

    Row(horizontalArrangement = Arrangement.spacedBy(CloseTalkerSpacing.md)) {
        PrimaryButton(
            text = "Scan code",
            onClick = onScan,
            icon = painterResource(R.drawable.ic_scan_code),
            modifier = Modifier.weight(1f),
        )
        SecondaryButton(
            text = "My code",
            onClick = onShowMyCode,
            icon = painterResource(R.drawable.ic_my_code),
            modifier = Modifier.weight(1f),
        )
    }

    if (problem != null) {
        RadioProblemNotice(state, actions)
        return
    }

    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(CloseTalkerSpacing.sm),
        modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
    ) {
        SectionTitle(
            text = when (people.size) {
                0 -> if (state.bluetooth.scanning) "Looking for people…" else "Starting Bluetooth…"
                1 -> "1 person nearby"
                else -> "${people.size} people nearby"
            },
            modifier = Modifier.weight(1f),
        )
        if (people.isEmpty()) {
            CircularProgressIndicator(
                modifier = Modifier.size(CloseTalkerSizes.spinner).clearAndSetSemantics {},
                strokeWidth = CloseTalkerSizes.spinnerStroke,
            )
        }
    }

    if (people.isEmpty()) {
        EmptyState(
            icon = R.drawable.ic_nearby,
            title = "Nobody nearby yet",
            message = "Ask them to open CloseTalker. Phones usually find each other within a few seconds.",
        )
    } else {
        Column(verticalArrangement = Arrangement.spacedBy(CloseTalkerSpacing.sm)) {
            people.forEach { peer ->
                PersonRow(
                    peer = peer,
                    verified = peer.peerId in state.chat.verifiedPeerIds,
                    onClick = { actions.openChat(peer.peerId) },
                )
            }
        }
    }

    if (state.background.showOffer) {
        AppCard {
            SectionTitle("Get messages with the screen off?")
            Text(
                "$BACKGROUND_EXPLANATION You can change this in Settings.",
                style = MaterialTheme.typography.bodyMedium,
                color = CloseTalkerColors.OnSurfaceMuted,
            )
            Row(horizontalArrangement = Arrangement.spacedBy(CloseTalkerSpacing.md)) {
                PrimaryButton("Turn on", onClick = { actions.setBackgroundMode(true) }, modifier = Modifier.weight(1f))
                SecondaryButton("Not now", onClick = actions::dismissBackgroundOffer, modifier = Modifier.weight(1f))
            }
        }
    }

    if (state.radio.isHiddenFromOthers) {
        Notice(
            tone = NoticeTone.CAUTION,
            message = "This phone can find others, but they can't see it. Start the chat from this phone.",
        )
    }

    TextButton(onClick = { showFindByCode = true }, modifier = Modifier.fillMaxWidth()) {
        Text("Find someone by code", style = MaterialTheme.typography.labelLarge)
    }
}

@Composable
internal fun RadioProblemNotice(state: AppUiState, actions: AppActions) {
    val problem = state.radio.problem ?: return
    Notice(
        tone = NoticeTone.CAUTION,
        title = problem.title,
        message = problem.message,
        actionLabel = problem.fix?.label,
        onAction = { problem.fix?.let(actions::fixRadio) },
    )
}

@Composable
private fun PersonRow(peer: TrackedPeer, verified: Boolean, onClick: () -> Unit) {
    TappableCard(onClick = onClick) {
        Avatar(peer.displayName)
        Column(modifier = Modifier.weight(1f)) {
            Text(
                peer.displayName,
                style = MaterialTheme.typography.titleMedium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (verified) {
                VerifiedLabel()
            } else {
                // Two people can share a name, so show the code that tells them apart.
                PeerIdentityCodec.peerCodeForDeviceId(peer.peerId)?.let {
                    Text(it, style = CloseTalkerText.code, color = CloseTalkerColors.OnSurfaceMuted)
                }
            }
        }
        SignalBars(peer.signalBars)
        Icon(
            Icons.AutoMirrored.Filled.KeyboardArrowRight,
            contentDescription = null,
            tint = CloseTalkerColors.OnSurfaceMuted,
        )
    }
}

@Composable
private fun SignalBars(bars: Int) {
    val description = when {
        bars >= 3 -> "Strong signal"
        bars == 2 -> "Fair signal"
        else -> "Weak signal"
    }
    Row(
        modifier = Modifier
            .height(CloseTalkerSizes.signalBarHeights.last())
            .semantics { contentDescription = description },
        horizontalArrangement = Arrangement.spacedBy(CloseTalkerSpacing.xxs),
        verticalAlignment = Alignment.Bottom,
    ) {
        CloseTalkerSizes.signalBarHeights.forEachIndexed { index, height ->
            Box(
                Modifier
                    .width(CloseTalkerSizes.signalBarWidth)
                    .height(height)
                    .clip(CloseTalkerShapes.pill)
                    .background(if (index < bars) CloseTalkerColors.Primary else CloseTalkerColors.Divider),
            )
        }
    }
}

@Composable
private fun FindByCodeDialog(onFind: (String) -> String?, onDismiss: () -> Unit) {
    var input by rememberSaveable { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Find someone by code") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(CloseTalkerSpacing.md)) {
                Text("Enter the code under their name, or paste their CloseTalker link. They need to be nearby with the app open.")
                OutlinedTextField(
                    value = input,
                    onValueChange = {
                        input = it
                        error = null
                    },
                    label = { Text("Their code") },
                    placeholder = { Text("CT-7492-K8") },
                    singleLine = true,
                    isError = error != null,
                    supportingText = error?.let { { Text(it) } },
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        },
        confirmButton = {
            PrimaryButton(
                text = "Find",
                enabled = input.isNotBlank(),
                onClick = {
                    error = onFind(input)
                    if (error == null) onDismiss()
                },
            )
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

// --- Chats ---

@Composable
internal fun ChatsScreen(snapshot: DirectChatUiSnapshot, onOpenChat: (String) -> Unit) {
    if (snapshot.threads.isEmpty()) {
        EmptyState(
            icon = R.drawable.ic_chats,
            title = "No chats yet",
            message = "Pick someone on Nearby, or scan their code, to start one. Chats are saved only on this phone.",
        )
        return
    }
    Column(verticalArrangement = Arrangement.spacedBy(CloseTalkerSpacing.sm)) {
        snapshot.threads.forEach { item ->
            ChatRow(
                item = item,
                verified = item.thread.peerId in snapshot.verifiedPeerIds,
                onClick = { onOpenChat(item.thread.peerId) },
            )
        }
    }
}

@Composable
private fun ChatRow(item: ThreadSummaryItem, verified: Boolean, onClick: () -> Unit) {
    val thread = item.thread
    TappableCard(onClick = onClick) {
        Avatar(thread.peerDisplayName)
        Column(modifier = Modifier.weight(1f)) {
            Text(
                thread.peerDisplayName,
                style = MaterialTheme.typography.titleMedium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                thread.lastMessagePreview.ifBlank { "No messages yet" },
                style = MaterialTheme.typography.bodyMedium,
                color = CloseTalkerColors.OnSurfaceMuted,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (verified) VerifiedLabel()
        }
        Column(
            horizontalAlignment = Alignment.End,
            verticalArrangement = Arrangement.spacedBy(CloseTalkerSpacing.xs),
        ) {
            Text(
                if (item.isReachable) "Nearby" else formatChatTime(thread.lastMessageAtEpochMs),
                style = MaterialTheme.typography.labelSmall,
                color = if (item.isReachable) CloseTalkerColors.Positive else CloseTalkerColors.OnSurfaceMuted,
            )
            if (thread.unreadCount > 0) {
                Badge(
                    containerColor = CloseTalkerColors.Primary,
                    modifier = Modifier.semantics { contentDescription = "${thread.unreadCount} unread" },
                ) {
                    Text(unreadLabel(thread.unreadCount))
                }
            }
        }
    }
}

// --- Settings ---

@Composable
internal fun SettingsScreen(
    state: AppUiState,
    actions: AppActions,
    onShowMyCode: () -> Unit,
    onShowDiagnostics: () -> Unit,
) {
    RadioProblemNotice(state, actions)

    val name = state.onboarding.identity?.displayName.orEmpty()
    TappableCard(onClick = onShowMyCode) {
        Avatar(name)
        Column(modifier = Modifier.weight(1f)) {
            Text(name, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(
                "Show my code or change my name",
                style = MaterialTheme.typography.bodyMedium,
                color = CloseTalkerColors.OnSurfaceMuted,
            )
        }
        Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = null)
    }

    if (state.background.supported) BackgroundCard(state, actions)

    AppCard {
        SectionTitle("Privacy")
        Text(
            "Messages go straight from phone to phone over Bluetooth and are encrypted. They're saved only on this phone, and there's no account.",
            style = MaterialTheme.typography.bodyMedium,
            color = CloseTalkerColors.OnSurfaceMuted,
        )
    }

    AppUpdatesCard(
        state = state.update,
        onCheckForUpdates = actions::checkForUpdates,
        onDownloadUpdate = actions::downloadUpdate,
        onInstallUpdate = actions::installUpdate,
    )

    TappableCard(onClick = onShowDiagnostics) {
        Column(modifier = Modifier.weight(1f)) {
            Text("Diagnostics", style = MaterialTheme.typography.titleMedium)
            Text(
                "Bluetooth details for troubleshooting",
                style = MaterialTheme.typography.bodyMedium,
                color = CloseTalkerColors.OnSurfaceMuted,
            )
        }
        Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = null)
    }
}

private const val BACKGROUND_EXPLANATION =
    "CloseTalker can stay connected while your screen is off or you use another app. " +
        "It uses more battery, and nearby phones can see you the whole time."

@Composable
private fun BackgroundCard(state: AppUiState, actions: AppActions) {
    val background = state.background
    AppCard {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(CloseTalkerSpacing.md),
            modifier = Modifier
                .fillMaxWidth()
                .toggleable(
                    value = background.enabled,
                    role = Role.Switch,
                    onValueChange = actions::setBackgroundMode,
                ),
        ) {
            SectionTitle("Stay reachable in the background", modifier = Modifier.weight(1f))
            Switch(checked = background.enabled, onCheckedChange = null)
        }
        Text(
            BACKGROUND_EXPLANATION,
            style = MaterialTheme.typography.bodyMedium,
            color = CloseTalkerColors.OnSurfaceMuted,
        )
        if (background.enabled && !background.notificationsOn) {
            Notice(
                tone = NoticeTone.CAUTION,
                message = "Notifications are off, so you won't be told about new messages.",
                actionLabel = "Turn on notifications",
                onAction = actions::openNotificationSettings,
            )
        }
        if (background.enabled && !background.batteryUnrestricted) {
            Text(
                "Some phones stop background apps to save battery. Allowing unrestricted use makes this more reliable.",
                style = MaterialTheme.typography.bodyMedium,
                color = CloseTalkerColors.OnSurfaceMuted,
            )
            SecondaryButton("Allow unrestricted battery use", onClick = actions::allowBackgroundBattery)
        }
    }
}
