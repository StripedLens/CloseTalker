package com.closetalker.android.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextOverflow
import com.closetalker.android.R
import com.closetalker.android.ui.theme.CloseTalkerColors
import com.closetalker.android.ui.theme.CloseTalkerShapes
import com.closetalker.android.ui.theme.CloseTalkerSizes
import com.closetalker.android.ui.theme.CloseTalkerSpacing
import com.closetalker.core.messaging.DirectChatUiSnapshot
import com.closetalker.core.storage.DeliveryState
import com.closetalker.core.storage.DirectMessage
import com.closetalker.core.storage.MessageDirection
import java.text.DateFormat
import java.util.Calendar
import java.util.Date

private const val MAX_MESSAGE_CHARS = 4_000
private const val MAX_INPUT_LINES = 5

@Composable
internal fun ChatScreen(state: AppUiState, actions: AppActions, onScan: () -> Unit) {
    val chat = state.chat
    val name = chat.selectedPeerDisplayName ?: "this person"

    Scaffold(
        containerColor = CloseTalkerColors.Background,
        contentWindowInsets = CloseTalkerWindowInsets.scaffoldContentInsets,
        topBar = { ChatTopBar(chat = chat, name = name, radioBlocked = state.radio.problem != null, onBack = actions::closeChat) },
        bottomBar = { MessageInput(peerId = chat.selectedPeerId, name = name, onSend = actions::sendMessage) },
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .consumeWindowInsets(innerPadding),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            val notice = Modifier
                .widthIn(max = CloseTalkerSizes.contentMaxWidth)
                .padding(horizontal = CloseTalkerSpacing.lg, vertical = CloseTalkerSpacing.sm)
            when {
                state.radio.problem != null -> Box(notice) { RadioProblemNotice(state, actions) }

                chat.selectedPeerKeyChanged -> Notice(
                    tone = NoticeTone.DANGER,
                    title = "Couldn't confirm this is $name",
                    message = "The phone nearby doesn't match the one you chatted with before. Nothing has been sent to it. Scan $name's code in person to check.",
                    actionLabel = "Scan code",
                    onAction = onScan,
                    modifier = notice,
                )

                !chat.selectedPeerVerified && chat.selectedPeerSecured -> Notice(
                    tone = NoticeTone.INFO,
                    message = "To be sure this is $name, scan the code on their phone.",
                    actionLabel = "Scan code",
                    onAction = onScan,
                    modifier = notice,
                )
            }
            MessageList(chat = chat, name = name, onRetry = actions::retryMessage)
        }
    }
}

@Composable
private fun ChatTopBar(chat: DirectChatUiSnapshot, name: String, radioBlocked: Boolean, onBack: () -> Unit) {
    val (status, color) = when {
        radioBlocked -> "Not connected" to CloseTalkerColors.Caution
        chat.selectedPeerKeyChanged -> "Not confirmed" to CloseTalkerColors.Error
        chat.selectedPeerSecured -> "Connected and encrypted" to CloseTalkerColors.Positive
        chat.selectedPeerReachable -> "Connecting…" to CloseTalkerColors.OnSurfaceMuted
        else -> "Looking for $name…" to CloseTalkerColors.Caution
    }
    Surface(color = CloseTalkerColors.Surface) {
        Column {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .windowInsetsPadding(CloseTalkerWindowInsets.topBarInsets)
                    .heightIn(min = CloseTalkerSizes.topBar)
                    .padding(top = CloseTalkerSpacing.xs, bottom = CloseTalkerSpacing.xs, end = CloseTalkerSpacing.lg),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(CloseTalkerSpacing.xs),
            ) {
                BackButton(onBack)
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        name,
                        style = MaterialTheme.typography.titleLarge,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.semantics { heading() },
                    )
                    Text(
                        status,
                        style = MaterialTheme.typography.bodySmall,
                        color = color,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                    )
                }
                if (chat.selectedPeerVerified && !chat.selectedPeerKeyChanged) VerifiedLabel()
            }
            HorizontalDivider(color = CloseTalkerColors.Divider)
        }
    }
}

@Composable
private fun MessageList(chat: DirectChatUiSnapshot, name: String, onRetry: (String) -> Unit) {
    val messages = chat.activeMessages
    if (messages.isEmpty()) {
        EmptyState(
            icon = R.drawable.ic_chats,
            title = "Say hello to $name",
            message = if (chat.selectedPeerReachable) {
                "Messages go straight to their phone."
            } else {
                "You can write now. Your message is sent when $name is nearby with CloseTalker open."
            },
        )
        return
    }
    // Newest first in a reversed list keeps the latest message in view, including above the keyboard.
    val newestFirst = messages.asReversed()
    val listState = rememberLazyListState()
    LaunchedEffect(newestFirst.first().messageId) { listState.scrollToItem(0) }
    LazyColumn(
        state = listState,
        reverseLayout = true,
        contentPadding = PaddingValues(CloseTalkerSpacing.lg),
        verticalArrangement = Arrangement.spacedBy(CloseTalkerSpacing.md, Alignment.Bottom),
        modifier = Modifier
            .widthIn(max = CloseTalkerSizes.contentMaxWidth)
            .fillMaxSize(),
    ) {
        items(newestFirst, key = { it.messageId }) { message ->
            MessageBubble(message = message, onRetry = { onRetry(message.messageId) })
        }
    }
}

@Composable
private fun MessageBubble(message: DirectMessage, onRetry: () -> Unit) {
    val mine = message.direction == MessageDirection.OUTGOING
    Column(
        modifier = Modifier.fillMaxWidth(),
        horizontalAlignment = if (mine) Alignment.End else Alignment.Start,
        verticalArrangement = Arrangement.spacedBy(CloseTalkerSpacing.xs),
    ) {
        Surface(
            shape = CloseTalkerShapes.bubble,
            color = if (mine) CloseTalkerColors.Primary else CloseTalkerColors.SurfaceMuted,
            contentColor = if (mine) CloseTalkerColors.OnPrimary else CloseTalkerColors.OnSurface,
            modifier = Modifier.widthIn(max = CloseTalkerSizes.bubbleMaxWidth),
        ) {
            Text(
                message.body,
                style = MaterialTheme.typography.bodyLarge,
                modifier = Modifier.padding(horizontal = CloseTalkerSpacing.lg, vertical = CloseTalkerSpacing.sm),
            )
        }
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(CloseTalkerSpacing.xs),
        ) {
            val time = formatChatTime(message.timestampEpochMs)
            when {
                !mine -> StatusText(time)
                message.deliveryState == DeliveryState.QUEUED -> StatusText("$time · Waiting to send")
                message.deliveryState == DeliveryState.SENT -> StatusText("$time · Sent")
                message.deliveryState == DeliveryState.DELIVERED -> {
                    StatusText("$time · Delivered")
                    Icon(
                        Icons.Filled.CheckCircle,
                        contentDescription = null,
                        tint = CloseTalkerColors.Positive,
                        modifier = Modifier.size(CloseTalkerSizes.iconSmall),
                    )
                }

                else -> {
                    StatusText("Not sent", CloseTalkerColors.Error)
                    TextButton(
                        onClick = onRetry,
                        modifier = Modifier.heightIn(min = CloseTalkerSizes.touchTarget),
                    ) {
                        Icon(
                            Icons.Filled.Refresh,
                            contentDescription = null,
                            modifier = Modifier.size(CloseTalkerSizes.iconSmall),
                        )
                        Text("Try again", style = MaterialTheme.typography.labelMedium)
                    }
                }
            }
        }
    }
}

@Composable
private fun StatusText(text: String, color: Color = CloseTalkerColors.OnSurfaceMuted) {
    Text(text, style = MaterialTheme.typography.labelSmall, color = color)
}

@Composable
private fun MessageInput(peerId: String?, name: String, onSend: (String) -> Unit) {
    var draft by rememberSaveable(peerId) { mutableStateOf("") }
    Surface(color = CloseTalkerColors.Surface) {
        Column {
            HorizontalDivider(color = CloseTalkerColors.Divider)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .windowInsetsPadding(CloseTalkerWindowInsets.bottomBarWithImeInsets)
                    .padding(CloseTalkerSpacing.sm),
                verticalAlignment = Alignment.Bottom,
                horizontalArrangement = Arrangement.spacedBy(CloseTalkerSpacing.sm),
            ) {
                OutlinedTextField(
                    value = draft,
                    onValueChange = { draft = it.take(MAX_MESSAGE_CHARS) },
                    placeholder = { Text("Message $name", maxLines = 1, overflow = TextOverflow.Ellipsis) },
                    maxLines = MAX_INPUT_LINES,
                    shape = CloseTalkerShapes.bubble,
                    keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
                    modifier = Modifier.weight(1f),
                )
                FilledIconButton(
                    onClick = {
                        onSend(draft)
                        draft = ""
                    },
                    enabled = draft.isNotBlank(),
                    modifier = Modifier
                        .padding(bottom = CloseTalkerSpacing.xs)
                        .size(CloseTalkerSizes.touchTarget),
                ) {
                    Icon(Icons.AutoMirrored.Filled.Send, contentDescription = "Send")
                }
            }
        }
    }
}

/** Time for today, otherwise the date, in the phone's own format. */
internal fun formatChatTime(epochMs: Long, nowMs: Long = System.currentTimeMillis()): String {
    val then = Calendar.getInstance().apply { timeInMillis = epochMs }
    val now = Calendar.getInstance().apply { timeInMillis = nowMs }
    val sameDay = then.get(Calendar.YEAR) == now.get(Calendar.YEAR) &&
        then.get(Calendar.DAY_OF_YEAR) == now.get(Calendar.DAY_OF_YEAR)
    val format = if (sameDay) {
        DateFormat.getTimeInstance(DateFormat.SHORT)
    } else {
        DateFormat.getDateInstance(DateFormat.MEDIUM)
    }
    return format.format(Date(epochMs))
}
