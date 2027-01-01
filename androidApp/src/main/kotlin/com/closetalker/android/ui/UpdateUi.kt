package com.closetalker.android.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import com.closetalker.android.ui.theme.CloseTalkerColors
import com.closetalker.android.ui.theme.CloseTalkerShapes
import com.closetalker.android.ui.theme.CloseTalkerSizes
import com.closetalker.android.ui.theme.CloseTalkerSpacing
import com.closetalker.android.update.GitHubReleaseInfo
import com.closetalker.android.update.UpdateStatus
import com.closetalker.android.update.UpdateUiState
import java.util.Locale

/**
 * Clean, non-blocking Material 3 dialog shown when a throttled background check detects
 * a newer GitHub Release APK. Never shown during onboarding or when offline.
 */
@Composable
fun UpdatePromptDialog(
    state: UpdateUiState,
    onDownloadUpdate: (GitHubReleaseInfo) -> Unit,
    onInstallUpdate: () -> Unit,
    onDismiss: () -> Unit,
) {
    val status = state.status
    val release = when (status) {
        is UpdateStatus.UpdateAvailable -> status.release
        is UpdateStatus.Downloading -> status.release
        is UpdateStatus.VerifyingChecksum -> status.release
        is UpdateStatus.ReadyToInstall -> status.release
        is UpdateStatus.NeedsInstallPermission -> status.release
        is UpdateStatus.Error -> status.release
        else -> null
    } ?: return

    val isBusy = status is UpdateStatus.Downloading || status is UpdateStatus.VerifyingChecksum

    AlertDialog(
        onDismissRequest = { if (!isBusy) onDismiss() },
        containerColor = CloseTalkerColors.Surface,
        titleContentColor = CloseTalkerColors.OnSurface,
        textContentColor = CloseTalkerColors.OnSurfaceMuted,
        title = {
            Column(verticalArrangement = Arrangement.spacedBy(CloseTalkerSpacing.xxs)) {
                Text(
                    text = "Update available",
                    style = MaterialTheme.typography.titleLarge,
                    color = CloseTalkerColors.OnSurface,
                )
                Text(
                    text = "${release.tagName}  (installed: v${state.currentVersionName})",
                    style = MaterialTheme.typography.bodyMedium,
                    color = CloseTalkerColors.Primary,
                )
            }
        },
        text = {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(CloseTalkerSpacing.md),
            ) {
                if (release.body.isNotBlank()) {
                    Surface(
                        shape = CloseTalkerShapes.button,
                        color = CloseTalkerColors.SurfaceMuted,
                        border = BorderStroke(CloseTalkerSizes.hairline, CloseTalkerColors.Divider),
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(max = CloseTalkerSizes.releaseNotesMaxHeight),
                    ) {
                        Text(
                            text = release.body,
                            style = MaterialTheme.typography.bodyMedium,
                            color = CloseTalkerColors.OnSurface,
                            modifier = Modifier
                                .verticalScroll(rememberScrollState())
                                .padding(CloseTalkerSpacing.md),
                        )
                    }
                } else {
                    Text(
                        text = "A newer version of CloseTalker is ready to download.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = CloseTalkerColors.OnSurfaceMuted,
                    )
                }

                when (status) {
                    is UpdateStatus.Downloading -> {
                        UpdateDownloadProgressView(status)
                    }
                    is UpdateStatus.VerifyingChecksum -> {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(CloseTalkerSpacing.sm),
                        ) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(CloseTalkerSizes.spinner),
                                strokeWidth = CloseTalkerSizes.spinnerStroke,
                                color = CloseTalkerColors.Primary,
                            )
                            Text(
                                text = "Checking the download…",
                                style = MaterialTheme.typography.bodyMedium,
                                color = CloseTalkerColors.OnSurface,
                            )
                        }
                    }
                    is UpdateStatus.ReadyToInstall -> {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(CloseTalkerSpacing.sm),
                        ) {
                            Icon(
                                imageVector = Icons.Default.CheckCircle,
                                contentDescription = "Verified",
                                tint = CloseTalkerColors.Positive,
                                modifier = Modifier.size(CloseTalkerSizes.spinner),
                            )
                            Text(
                                text = "Verified and ready to install.",
                                style = MaterialTheme.typography.bodyMedium,
                                color = CloseTalkerColors.Positive,
                            )
                        }
                    }
                    is UpdateStatus.NeedsInstallPermission -> {
                        Text(
                            text = "Allow CloseTalker to install app updates in Android settings, then tap Install.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = CloseTalkerColors.Caution,
                        )
                    }
                    is UpdateStatus.Error -> {
                        Text(
                            text = status.message,
                            style = MaterialTheme.typography.bodyMedium,
                            color = if (status.isOffline) CloseTalkerColors.Caution else CloseTalkerColors.Error,
                        )
                    }
                    else -> Unit
                }
            }
        },
        confirmButton = {
            when (status) {
                is UpdateStatus.UpdateAvailable, is UpdateStatus.Error -> {
                    Button(
                        onClick = { onDownloadUpdate(release) },
                        shape = CloseTalkerShapes.button,
                        colors = ButtonDefaults.buttonColors(
                            containerColor = CloseTalkerColors.Primary,
                            contentColor = CloseTalkerColors.OnPrimary,
                        ),
                    ) {
                        Text(if (status is UpdateStatus.Error) "Try again" else "Update")
                    }
                }
                is UpdateStatus.ReadyToInstall -> {
                    Button(
                        onClick = onInstallUpdate,
                        shape = CloseTalkerShapes.button,
                        colors = ButtonDefaults.buttonColors(
                            containerColor = CloseTalkerColors.Primary,
                            contentColor = CloseTalkerColors.OnPrimary,
                        ),
                    ) {
                        Text("Install")
                    }
                }
                is UpdateStatus.NeedsInstallPermission -> {
                    Button(
                        onClick = onInstallUpdate,
                        shape = CloseTalkerShapes.button,
                        colors = ButtonDefaults.buttonColors(
                            containerColor = CloseTalkerColors.Primary,
                            contentColor = CloseTalkerColors.OnPrimary,
                        ),
                    ) {
                        Text("Allow installs")
                    }
                }
                else -> Unit
            }
        },
        dismissButton = {
            if (!isBusy) {
                TextButton(onClick = onDismiss) {
                    Text("Later", color = CloseTalkerColors.OnSurfaceMuted)
                }
            }
        },
    )
}

/**
 * Settings / About card displaying the installed CloseTalker version and providing
 * manual "Check for updates", download progress, SHA-256 verification, and install actions.
 */
@Composable
fun AppUpdatesCard(
    state: UpdateUiState,
    onCheckForUpdates: () -> Unit,
    onDownloadUpdate: (GitHubReleaseInfo) -> Unit,
    onInstallUpdate: () -> Unit,
) {
    val status = state.status
    val isBusy = status is UpdateStatus.Checking ||
        status is UpdateStatus.Downloading ||
        status is UpdateStatus.VerifyingChecksum

    Surface(
        shape = CloseTalkerShapes.card,
        color = CloseTalkerColors.Surface,
        border = BorderStroke(CloseTalkerSizes.hairline, CloseTalkerColors.Divider),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier.padding(CloseTalkerSpacing.lg),
            verticalArrangement = Arrangement.spacedBy(CloseTalkerSpacing.md),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = "App updates",
                    style = MaterialTheme.typography.titleMedium,
                    color = CloseTalkerColors.OnSurface,
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = "Installed version",
                    style = MaterialTheme.typography.bodyMedium,
                    color = CloseTalkerColors.OnSurfaceMuted,
                )
                Text(
                    text = "v${state.currentVersionName}",
                    style = MaterialTheme.typography.bodyMedium,
                    color = CloseTalkerColors.OnSurface,
                )
            }

            when (status) {
                UpdateStatus.Idle -> {
                    Text(
                        text = "Chatting never needs the internet. Checking for updates does.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = CloseTalkerColors.OnSurfaceMuted,
                    )
                }

                UpdateStatus.Checking -> {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(CloseTalkerSpacing.sm),
                    ) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(CloseTalkerSizes.spinner),
                            strokeWidth = CloseTalkerSizes.spinnerStroke,
                            color = CloseTalkerColors.Primary,
                        )
                        Text(
                            text = "Checking for updates…",
                            style = MaterialTheme.typography.bodyMedium,
                            color = CloseTalkerColors.OnSurface,
                        )
                    }
                }

                is UpdateStatus.UpToDate -> {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(CloseTalkerSpacing.sm),
                    ) {
                        Icon(
                            imageVector = Icons.Default.CheckCircle,
                            contentDescription = "Up to date",
                            tint = CloseTalkerColors.Positive,
                            modifier = Modifier.size(CloseTalkerSizes.spinner),
                        )
                        Text(
                            text = "You're up to date (v${status.currentVersion}).",
                            style = MaterialTheme.typography.bodyMedium,
                            color = CloseTalkerColors.Positive,
                        )
                    }
                }

                is UpdateStatus.UpdateAvailable -> {
                    ReleaseAvailableSection(
                        release = status.release,
                        onDownload = { onDownloadUpdate(status.release) },
                    )
                }

                is UpdateStatus.Downloading -> {
                    UpdateDownloadProgressView(status)
                }

                is UpdateStatus.VerifyingChecksum -> {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(CloseTalkerSpacing.sm),
                    ) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(CloseTalkerSizes.spinner),
                            strokeWidth = CloseTalkerSizes.spinnerStroke,
                            color = CloseTalkerColors.Primary,
                        )
                        Text(
                            text = "Checking the download…",
                            style = MaterialTheme.typography.bodyMedium,
                            color = CloseTalkerColors.OnSurface,
                        )
                    }
                }

                is UpdateStatus.ReadyToInstall -> {
                    Column(verticalArrangement = Arrangement.spacedBy(CloseTalkerSpacing.sm)) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(CloseTalkerSpacing.sm),
                        ) {
                            Icon(
                                imageVector = Icons.Default.CheckCircle,
                                contentDescription = "Ready to install",
                                tint = CloseTalkerColors.Positive,
                                modifier = Modifier.size(CloseTalkerSizes.spinner),
                            )
                            Text(
                                text = "${status.release.tagName} verified and ready to install.",
                                style = MaterialTheme.typography.bodyMedium,
                                color = CloseTalkerColors.Positive,
                            )
                        }
                        Button(
                            onClick = onInstallUpdate,
                            shape = CloseTalkerShapes.button,
                            colors = ButtonDefaults.buttonColors(
                                containerColor = CloseTalkerColors.Primary,
                                contentColor = CloseTalkerColors.OnPrimary,
                            ),
                            modifier = Modifier
                                .fillMaxWidth()
                                .defaultMinSize(minHeight = CloseTalkerSizes.touchTarget),
                        ) {
                            Text("Install ${status.release.tagName}")
                        }
                    }
                }

                is UpdateStatus.NeedsInstallPermission -> {
                    Surface(
                        shape = CloseTalkerShapes.button,
                        color = CloseTalkerColors.CautionContainer,
                        border = BorderStroke(CloseTalkerSizes.hairline, CloseTalkerColors.Caution),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Column(
                            modifier = Modifier.padding(CloseTalkerSpacing.md),
                            verticalArrangement = Arrangement.spacedBy(CloseTalkerSpacing.sm),
                        ) {
                            Text(
                                text = "Permission needed: allow CloseTalker to install app updates in Android settings, then return here to finish installing ${status.release.tagName}.",
                                style = MaterialTheme.typography.bodyMedium,
                                color = CloseTalkerColors.OnCautionContainer,
                            )
                            Button(
                                onClick = onInstallUpdate,
                                shape = CloseTalkerShapes.button,
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = CloseTalkerColors.Primary,
                                    contentColor = CloseTalkerColors.OnPrimary,
                                ),
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Text("Open settings")
                            }
                        }
                    }
                }

                is UpdateStatus.Error -> {
                    val containerColor = if (status.isOffline) {
                        CloseTalkerColors.CautionContainer
                    } else {
                        CloseTalkerColors.ErrorContainer
                    }
                    val borderColor = if (status.isOffline) {
                        CloseTalkerColors.Caution
                    } else {
                        CloseTalkerColors.Error
                    }
                    val textColor = if (status.isOffline) {
                        CloseTalkerColors.OnCautionContainer
                    } else {
                        CloseTalkerColors.OnErrorContainer
                    }
                    val iconTint = if (status.isOffline) {
                        CloseTalkerColors.Caution
                    } else {
                        CloseTalkerColors.Error
                    }

                    Surface(
                        shape = CloseTalkerShapes.button,
                        color = containerColor,
                        border = BorderStroke(CloseTalkerSizes.hairline, borderColor),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Row(
                            modifier = Modifier.padding(CloseTalkerSpacing.md),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(CloseTalkerSpacing.sm),
                        ) {
                            Icon(
                                imageVector = Icons.Default.Warning,
                                contentDescription = "Update status notice",
                                tint = iconTint,
                                modifier = Modifier.size(CloseTalkerSizes.spinner),
                            )
                            Text(
                                text = status.message,
                                style = MaterialTheme.typography.bodyMedium,
                                color = textColor,
                            )
                        }
                    }
                }
            }

            HorizontalDivider(color = CloseTalkerColors.Divider)

            OutlinedButton(
                onClick = onCheckForUpdates,
                enabled = !isBusy,
                shape = CloseTalkerShapes.button,
                border = BorderStroke(
                    CloseTalkerSizes.hairline,
                    if (isBusy) CloseTalkerColors.Divider else CloseTalkerColors.Primary,
                ),
                modifier = Modifier
                    .fillMaxWidth()
                    .defaultMinSize(minHeight = CloseTalkerSizes.touchTarget),
            ) {
                Icon(
                    imageVector = Icons.Default.Refresh,
                    contentDescription = "Check for updates",
                    tint = if (isBusy) CloseTalkerColors.OnSurfaceMuted else CloseTalkerColors.Primary,
                    modifier = Modifier.size(CloseTalkerSizes.spinner),
                )
                Spacer(modifier = Modifier.width(CloseTalkerSpacing.sm))
                Text(
                    text = if (status is UpdateStatus.Checking) "Checking…" else "Check for updates",
                    color = if (isBusy) CloseTalkerColors.OnSurfaceMuted else CloseTalkerColors.Primary,
                )
            }
        }
    }
}

@Composable
private fun ReleaseAvailableSection(
    release: GitHubReleaseInfo,
    onDownload: () -> Unit,
) {
    Surface(
        shape = CloseTalkerShapes.button,
        color = CloseTalkerColors.SurfaceMuted,
        border = BorderStroke(CloseTalkerSizes.hairline, CloseTalkerColors.Primary.copy(alpha = 0.4f)),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier.padding(CloseTalkerSpacing.md),
            verticalArrangement = Arrangement.spacedBy(CloseTalkerSpacing.sm),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = "Update available: ${release.tagName}",
                    style = MaterialTheme.typography.bodyMedium,
                    color = CloseTalkerColors.Primary,
                )
                if (release.apkAsset.sizeBytes > 0L) {
                    Text(
                        text = formatMegabytes(release.apkAsset.sizeBytes),
                        style = MaterialTheme.typography.labelSmall,
                        color = CloseTalkerColors.OnSurfaceMuted,
                    )
                }
            }

            if (release.body.isNotBlank()) {
                Text(
                    text = release.body,
                    style = MaterialTheme.typography.bodyMedium,
                    color = CloseTalkerColors.OnSurface,
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = CloseTalkerSizes.releaseNotesMaxHeight)
                        .verticalScroll(rememberScrollState()),
                )
            }

            Button(
                onClick = onDownload,
                shape = CloseTalkerShapes.button,
                colors = ButtonDefaults.buttonColors(
                    containerColor = CloseTalkerColors.Primary,
                    contentColor = CloseTalkerColors.OnPrimary,
                ),
                modifier = Modifier
                    .fillMaxWidth()
                    .defaultMinSize(minHeight = CloseTalkerSizes.touchTarget),
            ) {
                Text("Download and install ${release.tagName}")
            }
        }
    }
}

@Composable
private fun UpdateDownloadProgressView(status: UpdateStatus.Downloading) {
    val fraction = status.progressFraction
    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(CloseTalkerSpacing.sm),
    ) {
        val progressLabel = if (fraction != null) {
            val pct = (fraction * 100f).toInt()
            "Downloading ${status.release.tagName}… $pct% (${formatMegabytes(status.bytesDownloaded)} / ${formatMegabytes(status.totalBytes)})"
        } else {
            "Downloading ${status.release.tagName}… (${formatMegabytes(status.bytesDownloaded)})"
        }
        Text(
            text = progressLabel,
            style = MaterialTheme.typography.bodyMedium,
            color = CloseTalkerColors.OnSurface,
        )
        if (fraction != null) {
            LinearProgressIndicator(
                progress = { fraction },
                color = CloseTalkerColors.Primary,
                trackColor = CloseTalkerColors.Divider,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(CloseTalkerSizes.progressBar)
                    .clip(CloseTalkerShapes.pill),
            )
        } else {
            LinearProgressIndicator(
                color = CloseTalkerColors.Primary,
                trackColor = CloseTalkerColors.Divider,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(CloseTalkerSizes.progressBar)
                    .clip(CloseTalkerShapes.pill),
            )
        }
    }
}

private fun formatMegabytes(bytes: Long): String {
    val mb = bytes.toDouble() / (1024.0 * 1024.0)
    return String.format(Locale.US, "%.1f MB", mb)
}
