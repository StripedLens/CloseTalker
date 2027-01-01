package com.closetalker.android.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.closetalker.android.ui.theme.CloseTalkerColors
import com.closetalker.core.onboarding.OnboardingUiState
import com.closetalker.core.onboarding.RadioPermissionGroup
import com.closetalker.core.onboarding.RadioPermissionItem
import com.closetalker.core.onboarding.RadioPermissionState

@Composable
fun OnboardingScreen(
    state: OnboardingUiState,
    onDisplayNameChange: (String) -> Unit,
    onRequestPermission: (RadioPermissionGroup) -> Unit,
    onOpenSystemSettings: () -> Unit,
    onPreviewIdentityCard: () -> Unit,
    onContinueToDiscovery: () -> Unit,
) {
    Scaffold(
        containerColor = CloseTalkerColors.Surface,
        contentWindowInsets = CloseTalkerWindowInsets.scaffoldContentInsets,
        bottomBar = {
            Surface(
                color = CloseTalkerColors.Surface,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(modifier = Modifier.fillMaxWidth()) {
                    HorizontalDivider(
                        color = CloseTalkerColors.OutlineVariant.copy(alpha = 0.5f),
                    )
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .windowInsetsPadding(CloseTalkerWindowInsets.bottomBarWithImeInsets)
                            .padding(horizontal = 20.dp, vertical = 16.dp),
                    ) {
                        Button(
                            onClick = onContinueToDiscovery,
                            modifier = Modifier
                                .fillMaxWidth()
                                .defaultMinSize(minHeight = 48.dp),
                            shape = RoundedCornerShape(8.dp),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = CloseTalkerColors.PrimaryContainer,
                                contentColor = CloseTalkerColors.OnPrimary,
                            ),
                            contentPadding = PaddingValues(horizontal = 24.dp, vertical = 12.dp),
                        ) {
                            Text(
                                text = "Continue to Discovery",
                                style = MaterialTheme.typography.labelLarge,
                            )
                        }
                    }
                }
            }
        },
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .consumeWindowInsets(innerPadding)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp)
                .padding(top = 24.dp, bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(24.dp),
        ) {
            // Top Section
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = "Set up your offline identity",
                    style = MaterialTheme.typography.headlineLarge,
                    color = CloseTalkerColors.OnSurface,
                )
                Text(
                    text = "Stored only on this device. No account or internet needed.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = CloseTalkerColors.OnSurfaceVariant,
                )
            }

            // Identity Card
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(12.dp))
                    .background(CloseTalkerColors.SurfaceContainerLowest)
                    .border(1.dp, CloseTalkerColors.OutlineVariant, RoundedCornerShape(12.dp))
                    .padding(24.dp),
                verticalArrangement = Arrangement.spacedBy(20.dp),
            ) {
                // Display Name Input
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = "Display name",
                        style = MaterialTheme.typography.labelLarge,
                        color = CloseTalkerColors.OnSurface,
                    )
                    OutlinedTextField(
                        value = state.displayNameDraft,
                        onValueChange = onDisplayNameChange,
                        singleLine = true,
                        placeholder = {
                            Text(
                                text = "Alex Rivera",
                                color = CloseTalkerColors.Outline,
                            )
                        },
                        isError = state.displayNameError != null,
                        supportingText = state.displayNameError?.let { errorText ->
                            {
                                Text(
                                    text = errorText,
                                    color = CloseTalkerColors.Error,
                                    style = MaterialTheme.typography.labelSmall,
                                )
                            }
                        },
                        keyboardOptions = KeyboardOptions(
                            capitalization = KeyboardCapitalization.Words,
                        ),
                        shape = RoundedCornerShape(8.dp),
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedBorderColor = CloseTalkerColors.PrimaryContainer,
                            unfocusedBorderColor = CloseTalkerColors.OutlineVariant,
                            focusedContainerColor = CloseTalkerColors.SurfaceContainerLowest,
                            unfocusedContainerColor = CloseTalkerColors.SurfaceContainerLowest,
                            focusedTextColor = CloseTalkerColors.OnSurface,
                            unfocusedTextColor = CloseTalkerColors.OnSurface,
                        ),
                        modifier = Modifier
                            .fillMaxWidth()
                            .defaultMinSize(minHeight = 48.dp),
                    )
                }

                HorizontalDivider(color = CloseTalkerColors.OutlineVariant, thickness = 1.dp)

                // Cryptographic Identity Preview Row
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable(onClick = onPreviewIdentityCard),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(16.dp),
                ) {
                    QrCodeView(
                        payload = state.qrPayload,
                        modifier = Modifier.size(64.dp),
                        innerPadding = 6.dp,
                    )
                    Column(
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                        modifier = Modifier.weight(1f),
                    ) {
                        Text(
                            text = "Peer code",
                            style = MaterialTheme.typography.labelSmall,
                            color = CloseTalkerColors.OnSurfaceVariant,
                        )
                        Text(
                            text = state.peerCode,
                            fontFamily = FontFamily.Monospace,
                            fontWeight = FontWeight.SemiBold,
                            fontSize = 14.sp,
                            lineHeight = 20.sp,
                            letterSpacing = 0.8.sp,
                            color = CloseTalkerColors.OnSurface,
                        )
                        Text(
                            text = if (state.hardwareBacked) {
                                "Hardware-backed device key"
                            } else {
                                "On-device cryptographic key"
                            },
                            style = MaterialTheme.typography.labelSmall,
                            color = CloseTalkerColors.OnSurfaceVariant,
                        )
                    }
                }
            }

            // Radio Permissions Section
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = "Offline radio permissions",
                    style = MaterialTheme.typography.titleMedium,
                    color = CloseTalkerColors.OnSurface,
                )
                RadioPermissionsChecklistCard(
                    permissions = state.radioPermissions,
                    onRequestPermission = onRequestPermission,
                    onOpenSystemSettings = onOpenSystemSettings,
                )
            }
        }
    }
}

@Composable
fun RadioPermissionsChecklistCard(
    permissions: List<RadioPermissionItem>,
    onRequestPermission: (RadioPermissionGroup) -> Unit,
    onOpenSystemSettings: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(CloseTalkerColors.SurfaceContainerLowest)
            .border(1.dp, CloseTalkerColors.OutlineVariant, RoundedCornerShape(12.dp)),
    ) {
        permissions.forEachIndexed { index, item ->
            if (index > 0) {
                HorizontalDivider(color = CloseTalkerColors.OutlineVariant, thickness = 1.dp)
            }
            RadioPermissionRow(
                item = item,
                onRequestPermission = { onRequestPermission(item.group) },
                onOpenSystemSettings = onOpenSystemSettings,
            )
        }
    }
}

@Composable
private fun RadioPermissionRow(
    item: RadioPermissionItem,
    onRequestPermission: () -> Unit,
    onOpenSystemSettings: () -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .defaultMinSize(minHeight = 40.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                Text(
                    text = item.title,
                    style = MaterialTheme.typography.titleMedium,
                    color = CloseTalkerColors.OnSurface,
                )
                Text(
                    text = item.subtitle,
                    style = MaterialTheme.typography.bodyMedium,
                    color = CloseTalkerColors.OnSurfaceVariant,
                )
            }
            Spacer(modifier = Modifier.width(12.dp))
            when (item.state) {
                RadioPermissionState.GRANTED -> {
                    Row(
                        modifier = Modifier
                            .clip(RoundedCornerShape(999.dp))
                            .background(CloseTalkerColors.SecondaryContainer.copy(alpha = 0.4f))
                            .padding(horizontal = 12.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Filled.CheckCircle,
                            contentDescription = "Allowed",
                            tint = CloseTalkerColors.Secondary,
                            modifier = Modifier.size(16.dp),
                        )
                        Text(
                            text = "Allowed",
                            style = MaterialTheme.typography.labelSmall,
                            color = CloseTalkerColors.Secondary,
                        )
                    }
                }

                RadioPermissionState.NOT_REQUESTED -> {
                    OutlinedButton(
                        onClick = onRequestPermission,
                        modifier = Modifier.defaultMinSize(minHeight = 48.dp),
                        shape = RoundedCornerShape(8.dp),
                        border = BorderStroke(1.dp, CloseTalkerColors.OutlineVariant),
                        colors = ButtonDefaults.outlinedButtonColors(
                            containerColor = CloseTalkerColors.SurfaceContainerLowest,
                            contentColor = CloseTalkerColors.OnSurface,
                        ),
                        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 10.dp),
                    ) {
                        Text(
                            text = "Allow",
                            style = MaterialTheme.typography.labelLarge,
                        )
                    }
                }

                RadioPermissionState.DENIED_RETRYABLE -> {
                    OutlinedButton(
                        onClick = onRequestPermission,
                        modifier = Modifier.defaultMinSize(minHeight = 48.dp),
                        shape = RoundedCornerShape(8.dp),
                        border = BorderStroke(1.dp, CloseTalkerColors.Error),
                        colors = ButtonDefaults.outlinedButtonColors(
                            containerColor = CloseTalkerColors.SurfaceContainerLowest,
                            contentColor = CloseTalkerColors.Error,
                        ),
                        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 10.dp),
                    ) {
                        Text(
                            text = "Retry",
                            style = MaterialTheme.typography.labelLarge,
                        )
                    }
                }

                RadioPermissionState.DENIED_PERMANENTLY -> {
                    OutlinedButton(
                        onClick = onOpenSystemSettings,
                        modifier = Modifier.defaultMinSize(minHeight = 48.dp),
                        shape = RoundedCornerShape(8.dp),
                        border = BorderStroke(1.dp, CloseTalkerColors.Error),
                        colors = ButtonDefaults.outlinedButtonColors(
                            containerColor = CloseTalkerColors.SurfaceContainerLowest,
                            contentColor = CloseTalkerColors.Error,
                        ),
                        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 10.dp),
                    ) {
                        Text(
                            text = "Settings",
                            style = MaterialTheme.typography.labelLarge,
                        )
                    }
                }

                RadioPermissionState.UNSUPPORTED -> {
                    Text(
                        text = "Unavailable",
                        style = MaterialTheme.typography.labelSmall,
                        color = CloseTalkerColors.Outline,
                    )
                }
            }
        }

        if (item.needsRecovery) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(8.dp))
                    .background(CloseTalkerColors.ErrorContainer.copy(alpha = 0.5f))
                    .padding(horizontal = 12.dp, vertical = 8.dp),
            ) {
                Text(
                    text = item.recoveryRationale,
                    style = MaterialTheme.typography.labelSmall,
                    color = CloseTalkerColors.OnErrorContainer,
                )
            }
        }
    }
}
