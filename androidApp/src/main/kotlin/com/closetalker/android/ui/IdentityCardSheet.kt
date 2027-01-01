package com.closetalker.android.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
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
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.closetalker.android.ui.theme.CloseTalkerColors
import com.closetalker.core.onboarding.OnboardingUiState

/**
 * Full Local Identity Card screen allowing users to:
 * - Show their scannable QR code and short peer code to a nearby peer
 * - Edit their display name without changing the underlying Ed25519/X25519 public key
 * - Verify a nearby peer's code or QR payload offline
 * - Reset their local identity on demand
 */
@Composable
fun IdentityCardScreen(
    state: OnboardingUiState,
    onUpdateDisplayName: (String) -> Unit,
    onVerifyPeerInput: (String) -> Unit,
    onResetIdentity: () -> Unit,
    onClose: () -> Unit,
) {
    var editedName by remember(state.identity?.displayName, state.displayNameDraft) {
        mutableStateOf(state.identity?.displayName ?: state.displayNameDraft)
    }
    var peerVerifyInput by remember { mutableStateOf("") }
    var showResetConfirm by remember { mutableStateOf(false) }

    if (showResetConfirm) {
        AlertDialog(
            onDismissRequest = { showResetConfirm = false },
            title = { Text("Reset local identity?") },
            text = {
                Text(
                    "This deletes your current on-device Ed25519 and X25519 keys from Android Keystore " +
                        "and generates a new peer code. Nearby peers will need to verify you again.",
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        showResetConfirm = false
                        onResetIdentity()
                    },
                    colors = ButtonDefaults.buttonColors(
                        containerColor = CloseTalkerColors.Error,
                        contentColor = CloseTalkerColors.OnPrimary,
                    ),
                ) {
                    Text("Reset identity")
                }
            },
            dismissButton = {
                TextButton(onClick = { showResetConfirm = false }) {
                    Text("Cancel")
                }
            },
        )
    }

    Scaffold(
        containerColor = CloseTalkerColors.Surface,
        contentWindowInsets = CloseTalkerWindowInsets.scaffoldContentInsets,
        topBar = {
            Surface(
                color = CloseTalkerColors.Surface,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(modifier = Modifier.fillMaxWidth()) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .windowInsetsPadding(CloseTalkerWindowInsets.topBarInsets)
                            .padding(horizontal = 20.dp, vertical = 12.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = "Local Identity Card",
                            style = MaterialTheme.typography.headlineMedium,
                            color = CloseTalkerColors.OnSurface,
                        )
                        TextButton(onClick = onClose) {
                            Text("Done", color = CloseTalkerColors.PrimaryContainer)
                        }
                    }
                    HorizontalDivider(
                        color = CloseTalkerColors.OutlineVariant.copy(alpha = 0.5f),
                    )
                }
            }
        },
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .consumeWindowInsets(innerPadding)
                .imePadding()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp, vertical = 20.dp),
            verticalArrangement = Arrangement.spacedBy(20.dp),
        ) {

            // QR Code & Peer Code Card
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(12.dp))
                    .background(CloseTalkerColors.SurfaceContainerLowest)
                    .border(1.dp, CloseTalkerColors.OutlineVariant, RoundedCornerShape(12.dp))
                    .padding(24.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                QrCodeView(
                    payload = state.qrPayload,
                    modifier = Modifier.size(200.dp),
                    innerPadding = 12.dp,
                )
                Text(
                    text = state.identity?.displayName ?: state.displayNameDraft.ifBlank { "CloseTalker" },
                    style = MaterialTheme.typography.titleMedium,
                    color = CloseTalkerColors.OnSurface,
                )
                Text(
                    text = state.peerCode,
                    fontFamily = FontFamily.Monospace,
                    fontWeight = FontWeight.Bold,
                    fontSize = 20.sp,
                    letterSpacing = 1.2.sp,
                    color = CloseTalkerColors.OnSurface,
                )
                Text(
                    text = if (state.hardwareBacked) {
                        "Hardware-backed Ed25519 + X25519 device key"
                    } else {
                        "On-device Ed25519 + X25519 device key"
                    },
                    style = MaterialTheme.typography.labelSmall,
                    color = CloseTalkerColors.OnSurfaceVariant,
                )
                Text(
                    text = state.publicKeyFingerprint,
                    fontFamily = FontFamily.Monospace,
                    fontSize = 11.sp,
                    color = CloseTalkerColors.Outline,
                )
            }

            // Edit Display Name (preserves public key)
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(12.dp))
                    .background(CloseTalkerColors.SurfaceContainerLowest)
                    .border(1.dp, CloseTalkerColors.OutlineVariant, RoundedCornerShape(12.dp))
                    .padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Text(
                    text = "Display name",
                    style = MaterialTheme.typography.titleMedium,
                    color = CloseTalkerColors.OnSurface,
                )
                Text(
                    text = "You can change your display name at any time without changing your peer code or public key.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = CloseTalkerColors.OnSurfaceVariant,
                )
                OutlinedTextField(
                    value = editedName,
                    onValueChange = { editedName = it },
                    singleLine = true,
                    shape = RoundedCornerShape(8.dp),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = CloseTalkerColors.PrimaryContainer,
                        unfocusedBorderColor = CloseTalkerColors.OutlineVariant,
                    ),
                    modifier = Modifier.fillMaxWidth(),
                )
                Button(
                    onClick = { onUpdateDisplayName(editedName) },
                    enabled = editedName.trim().isNotEmpty(),
                    shape = RoundedCornerShape(8.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = CloseTalkerColors.PrimaryContainer,
                        contentColor = CloseTalkerColors.OnPrimary,
                    ),
                    modifier = Modifier
                        .fillMaxWidth()
                        .defaultMinSize(minHeight = 48.dp),
                ) {
                    Text("Save display name")
                }
            }

            // Verify Nearby Peer Offline
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(12.dp))
                    .background(CloseTalkerColors.SurfaceContainerLowest)
                    .border(1.dp, CloseTalkerColors.OutlineVariant, RoundedCornerShape(12.dp))
                    .padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Text(
                    text = "Verify a nearby peer",
                    style = MaterialTheme.typography.titleMedium,
                    color = CloseTalkerColors.OnSurface,
                )
                Text(
                    text = "Compare or enter a peer's short code (e.g. CT-7492-K8) or QR payload to mark them verified offline.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = CloseTalkerColors.OnSurfaceVariant,
                )
                OutlinedTextField(
                    value = peerVerifyInput,
                    onValueChange = { peerVerifyInput = it },
                    singleLine = true,
                    placeholder = { Text("CT-7492-K8 or closetalker://v1/peer?...") },
                    shape = RoundedCornerShape(8.dp),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = CloseTalkerColors.PrimaryContainer,
                        unfocusedBorderColor = CloseTalkerColors.OutlineVariant,
                    ),
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedButton(
                    onClick = {
                        onVerifyPeerInput(peerVerifyInput)
                        peerVerifyInput = ""
                    },
                    shape = RoundedCornerShape(8.dp),
                    border = BorderStroke(1.dp, CloseTalkerColors.PrimaryContainer),
                    modifier = Modifier
                        .fillMaxWidth()
                        .defaultMinSize(minHeight = 48.dp),
                ) {
                    Text("Verify peer offline", color = CloseTalkerColors.PrimaryContainer)
                }
                state.verificationFeedback?.let { feedback ->
                    Text(
                        text = feedback,
                        style = MaterialTheme.typography.labelSmall,
                        color = CloseTalkerColors.Secondary,
                    )
                }
                if (state.verifiedPeers.isNotEmpty()) {
                    HorizontalDivider(color = CloseTalkerColors.OutlineVariant)
                    state.verifiedPeers.forEach { verified ->
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Text(
                                text = verified.displayName,
                                style = MaterialTheme.typography.bodyMedium,
                                color = CloseTalkerColors.OnSurface,
                            )
                            Text(
                                text = verified.peerCode,
                                fontFamily = FontFamily.Monospace,
                                style = MaterialTheme.typography.labelSmall,
                                color = CloseTalkerColors.Secondary,
                            )
                        }
                    }
                }
            }

            // Reset Local Identity
            OutlinedButton(
                onClick = { showResetConfirm = true },
                shape = RoundedCornerShape(8.dp),
                border = BorderStroke(1.dp, CloseTalkerColors.Error),
                colors = ButtonDefaults.outlinedButtonColors(
                    contentColor = CloseTalkerColors.Error,
                ),
                contentPadding = PaddingValues(vertical = 12.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .defaultMinSize(minHeight = 48.dp),
            ) {
                Text("Reset local identity", style = MaterialTheme.typography.labelLarge)
            }

            Spacer(modifier = Modifier.height(8.dp))
        }
    }
}
