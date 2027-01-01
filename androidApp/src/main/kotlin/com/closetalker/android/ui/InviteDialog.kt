package com.closetalker.android.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import com.closetalker.android.ui.theme.CloseTalkerColors
import com.closetalker.android.ui.theme.CloseTalkerSpacing
import com.closetalker.android.ui.theme.CloseTalkerText

/** Any app or web page can open a CloseTalker link, so nothing happens until the user agrees here. */
@Composable
internal fun InviteDialog(prompt: InvitePrompt, onAccept: () -> Unit, onDismiss: () -> Unit) {
    when (prompt) {
        is InvitePrompt.Confirm -> AlertDialog(
            onDismissRequest = onDismiss,
            title = { Text("Start a chat with ${prompt.invite.displayName}?") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(CloseTalkerSpacing.md)) {
                    Text(prompt.invite.peerCode, style = CloseTalkerText.codeLarge, color = CloseTalkerColors.OnSurface)
                    Text(
                        "Continue only if you scanned this from ${prompt.invite.displayName}'s own phone. They'll be marked as verified.",
                    )
                }
            },
            confirmButton = { PrimaryButton(text = "Start chat", onClick = onAccept) },
            dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
        )

        is InvitePrompt.KeyConflict -> AlertDialog(
            onDismissRequest = onDismiss,
            title = { Text("This code doesn't match ${prompt.invite.displayName}") },
            text = {
                Text(
                    "You verified ${prompt.invite.displayName} before with a different security key. Someone could be pretending to be them. Replace it only if they're with you and this is the code on their phone.",
                )
            },
            confirmButton = { PrimaryButton(text = "Replace anyway", onClick = onAccept, destructive = true) },
            dismissButton = { TextButton(onClick = onDismiss) { Text("Keep the old one") } },
        )

        is InvitePrompt.Failed -> AlertDialog(
            onDismissRequest = onDismiss,
            title = { Text(prompt.problem.title) },
            text = { Text(prompt.problem.message) },
            confirmButton = { PrimaryButton(text = "OK", onClick = onDismiss) },
        )
    }
}
