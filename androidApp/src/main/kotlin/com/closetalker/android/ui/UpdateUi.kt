package com.closetalker.android.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.foundation.shape.RoundedCornerShape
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
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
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
        containerColor = CloseTalkerColors.SurfaceContainerLowest,
        titleContentColor = CloseTalkerColors.OnSurface,
        textContentColor = CloseTalkerColors.OnSurfaceVariant,
        title = {
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    text = "Update Available",
                    fontSize = 18.sp,
                    fontWeight = FontWeight.Bold,
                    color = CloseTalkerColors.OnSurface,
                )
                Text(
                    text = "${release.tagName}  (installed: v${state.currentVersionName})",
                    fontSize = 12.sp,
                    fontFamily = FontFamily.Monospace,
                    color = CloseTalkerColors.Primary,
                )
            }
        },
        text = {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                if (release.body.isNotBlank()) {
                    Surface(
                        shape = RoundedCornerShape(8.dp),
                        color = CloseTalkerColors.SurfaceContainerLow,
                        border = BorderStroke(1.dp, CloseTalkerColors.OutlineVariant),
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(max = 200.dp),
                    ) {
                        Text(
                            text = release.body,
                            fontSize = 12.sp,
                            lineHeight = 18.sp,
                            color = CloseTalkerColors.OnSurface,
                            modifier = Modifier
                                .verticalScroll(rememberScrollState())
                                .padding(10.dp),
                        )
                    }
                } else {
                    Text(
                        text = "A newer signed release of CloseTalker is available on GitHub Releases.",
                        fontSize = 13.sp,
                        color = CloseTalkerColors.OnSurfaceVariant,
                    )
                }

                when (status) {
                    is UpdateStatus.Downloading -> {
                        UpdateDownloadProgressView(status)
                    }
                    is UpdateStatus.VerifyingChecksum -> {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(16.dp),
                                strokeWidth = 2.dp,
                                color = CloseTalkerColors.Primary,
                            )
                            Text(
                                text = "Verifying SHA-256 checksum…",
                                fontSize = 12.sp,
                                color = CloseTalkerColors.OnSurface,
                            )
                        }
                    }
                    is UpdateStatus.ReadyToInstall -> {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            Icon(
                                imageVector = Icons.Default.CheckCircle,
                                contentDescription = "Verified",
                                tint = CloseTalkerColors.Secondary,
                                modifier = Modifier.size(16.dp),
                            )
                            Text(
                                text = "Verified and ready to install.",
                                fontSize = 12.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = CloseTalkerColors.Secondary,
                            )
                        }
                    }
                    is UpdateStatus.NeedsInstallPermission -> {
                        Text(
                            text = "Allow CloseTalker to install app updates in Android settings, then tap Install.",
                            fontSize = 12.sp,
                            color = CloseTalkerColors.Tertiary,
                        )
                    }
                    is UpdateStatus.Error -> {
                        Text(
                            text = status.message,
                            fontSize = 12.sp,
                            color = if (status.isOffline) CloseTalkerColors.Tertiary else CloseTalkerColors.Error,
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
                        shape = RoundedCornerShape(8.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = CloseTalkerColors.Primary,
                            contentColor = CloseTalkerColors.OnPrimary,
                        ),
                    ) {
                        Text(if (status is UpdateStatus.Error) "Retry Update" else "Update")
                    }
                }
                is UpdateStatus.ReadyToInstall -> {
                    Button(
                        onClick = onInstallUpdate,
                        shape = RoundedCornerShape(8.dp),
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
                        shape = RoundedCornerShape(8.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = CloseTalkerColors.Primary,
                            contentColor = CloseTalkerColors.OnPrimary,
                        ),
                    ) {
                        Text("Allow Installs")
                    }
                }
                else -> Unit
            }
        },
        dismissButton = {
            if (!isBusy) {
                TextButton(onClick = onDismiss) {
                    Text("Later", color = CloseTalkerColors.OnSurfaceVariant)
                }
            }
        },
    )
}

/**
 * Settings / About card displaying the installed CloseTalker version and providing
 * manual "Check for Updates", download progress, SHA-256 verification, and install actions.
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
        shape = RoundedCornerShape(12.dp),
        color = CloseTalkerColors.SurfaceContainerLowest,
        border = BorderStroke(1.dp, CloseTalkerColors.OutlineVariant),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = "App Updates",
                    fontSize = 14.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = CloseTalkerColors.OnSurface,
                )
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(12.dp))
                        .background(CloseTalkerColors.SurfaceContainerLow)
                        .padding(horizontal = 8.dp, vertical = 3.dp),
                ) {
                    Text(
                        text = "GitHub Releases",
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Medium,
                        color = CloseTalkerColors.OnSurfaceVariant,
                    )
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = "Installed Version",
                    fontSize = 13.sp,
                    color = CloseTalkerColors.OnSurfaceVariant,
                )
                Text(
                    text = "v${state.currentVersionName}",
                    fontSize = 13.sp,
                    fontFamily = FontFamily.Monospace,
                    fontWeight = FontWeight.SemiBold,
                    color = CloseTalkerColors.OnSurface,
                )
            }

            when (status) {
                UpdateStatus.Idle -> {
                    Text(
                        text = "Core messaging works 100% offline. Check GitHub Releases when online to download verified APK updates.",
                        fontSize = 12.sp,
                        color = CloseTalkerColors.OnSurfaceVariant,
                    )
                }

                UpdateStatus.Checking -> {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(16.dp),
                            strokeWidth = 2.dp,
                            color = CloseTalkerColors.Primary,
                        )
                        Text(
                            text = "Checking GitHub Releases…",
                            fontSize = 12.sp,
                            color = CloseTalkerColors.OnSurface,
                        )
                    }
                }

                is UpdateStatus.UpToDate -> {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Default.CheckCircle,
                            contentDescription = "Up to date",
                            tint = CloseTalkerColors.Secondary,
                            modifier = Modifier.size(16.dp),
                        )
                        Text(
                            text = "You're up to date (v${status.currentVersion}).",
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Medium,
                            color = CloseTalkerColors.Secondary,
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
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(16.dp),
                            strokeWidth = 2.dp,
                            color = CloseTalkerColors.Primary,
                        )
                        Text(
                            text = "Verifying SHA-256 checksum for ${status.release.tagName}…",
                            fontSize = 12.sp,
                            color = CloseTalkerColors.OnSurface,
                        )
                    }
                }

                is UpdateStatus.ReadyToInstall -> {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            Icon(
                                imageVector = Icons.Default.CheckCircle,
                                contentDescription = "Ready to install",
                                tint = CloseTalkerColors.Secondary,
                                modifier = Modifier.size(16.dp),
                            )
                            Text(
                                text = "${status.release.tagName} verified and ready to install.",
                                fontSize = 12.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = CloseTalkerColors.Secondary,
                            )
                        }
                        Button(
                            onClick = onInstallUpdate,
                            shape = RoundedCornerShape(8.dp),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = CloseTalkerColors.Primary,
                                contentColor = CloseTalkerColors.OnPrimary,
                            ),
                            modifier = Modifier
                                .fillMaxWidth()
                                .defaultMinSize(minHeight = 44.dp),
                        ) {
                            Text("Install ${status.release.tagName}")
                        }
                    }
                }

                is UpdateStatus.NeedsInstallPermission -> {
                    Surface(
                        shape = RoundedCornerShape(8.dp),
                        color = CloseTalkerColors.TertiaryFixed,
                        border = BorderStroke(1.dp, CloseTalkerColors.TertiaryFixedDim),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Column(
                            modifier = Modifier.padding(10.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Text(
                                text = "Permission needed: allow CloseTalker to install app updates in Android settings, then return here to finish installing ${status.release.tagName}.",
                                fontSize = 12.sp,
                                color = CloseTalkerColors.OnTertiaryFixed,
                            )
                            Button(
                                onClick = onInstallUpdate,
                                shape = RoundedCornerShape(8.dp),
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = CloseTalkerColors.Primary,
                                    contentColor = CloseTalkerColors.OnPrimary,
                                ),
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Text("Open Install Settings")
                            }
                        }
                    }
                }

                is UpdateStatus.Error -> {
                    val containerColor = if (status.isOffline) {
                        CloseTalkerColors.TertiaryFixed
                    } else {
                        CloseTalkerColors.ErrorContainer
                    }
                    val borderColor = if (status.isOffline) {
                        CloseTalkerColors.TertiaryFixedDim
                    } else {
                        CloseTalkerColors.Error
                    }
                    val textColor = if (status.isOffline) {
                        CloseTalkerColors.OnTertiaryFixed
                    } else {
                        CloseTalkerColors.OnErrorContainer
                    }
                    val iconTint = if (status.isOffline) {
                        CloseTalkerColors.Tertiary
                    } else {
                        CloseTalkerColors.Error
                    }

                    Surface(
                        shape = RoundedCornerShape(8.dp),
                        color = containerColor,
                        border = BorderStroke(1.dp, borderColor),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Row(
                            modifier = Modifier.padding(10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Icon(
                                imageVector = Icons.Default.Warning,
                                contentDescription = "Update status notice",
                                tint = iconTint,
                                modifier = Modifier.size(16.dp),
                            )
                            Text(
                                text = status.message,
                                fontSize = 12.sp,
                                color = textColor,
                            )
                        }
                    }
                }
            }

            HorizontalDivider(color = CloseTalkerColors.OutlineVariant)

            OutlinedButton(
                onClick = onCheckForUpdates,
                enabled = !isBusy,
                shape = RoundedCornerShape(8.dp),
                border = BorderStroke(
                    1.dp,
                    if (isBusy) CloseTalkerColors.OutlineVariant else CloseTalkerColors.Primary,
                ),
                modifier = Modifier
                    .fillMaxWidth()
                    .defaultMinSize(minHeight = 44.dp),
            ) {
                Icon(
                    imageVector = Icons.Default.Refresh,
                    contentDescription = "Check for updates",
                    tint = if (isBusy) CloseTalkerColors.OnSurfaceVariant else CloseTalkerColors.Primary,
                    modifier = Modifier.size(16.dp),
                )
                Spacer(modifier = Modifier.width(6.dp))
                Text(
                    text = if (status is UpdateStatus.Checking) "Checking…" else "Check for Updates",
                    color = if (isBusy) CloseTalkerColors.OnSurfaceVariant else CloseTalkerColors.Primary,
                    fontWeight = FontWeight.SemiBold,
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
        shape = RoundedCornerShape(8.dp),
        color = CloseTalkerColors.SurfaceContainerLow,
        border = BorderStroke(1.dp, CloseTalkerColors.Primary.copy(alpha = 0.4f)),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier.padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = "Update available: ${release.tagName}",
                    fontSize = 13.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = CloseTalkerColors.Primary,
                )
                if (release.apkAsset.sizeBytes > 0L) {
                    Text(
                        text = formatMegabytes(release.apkAsset.sizeBytes),
                        fontSize = 11.sp,
                        color = CloseTalkerColors.OnSurfaceVariant,
                    )
                }
            }

            if (release.body.isNotBlank()) {
                Text(
                    text = release.body,
                    fontSize = 12.sp,
                    lineHeight = 17.sp,
                    color = CloseTalkerColors.OnSurface,
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 140.dp)
                        .verticalScroll(rememberScrollState()),
                )
            }

            Button(
                onClick = onDownload,
                shape = RoundedCornerShape(8.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = CloseTalkerColors.Primary,
                    contentColor = CloseTalkerColors.OnPrimary,
                ),
                modifier = Modifier
                    .fillMaxWidth()
                    .defaultMinSize(minHeight = 44.dp),
            ) {
                Text("Download & Install ${release.tagName}")
            }
        }
    }
}

@Composable
private fun UpdateDownloadProgressView(status: UpdateStatus.Downloading) {
    val fraction = status.progressFraction
    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        val progressLabel = if (fraction != null) {
            val pct = (fraction * 100f).toInt()
            "Downloading ${status.release.tagName}… $pct% (${formatMegabytes(status.bytesDownloaded)} / ${formatMegabytes(status.totalBytes)})"
        } else {
            "Downloading ${status.release.tagName}… (${formatMegabytes(status.bytesDownloaded)})"
        }
        Text(
            text = progressLabel,
            fontSize = 12.sp,
            color = CloseTalkerColors.OnSurface,
        )
        if (fraction != null) {
            LinearProgressIndicator(
                progress = { fraction },
                color = CloseTalkerColors.Primary,
                trackColor = CloseTalkerColors.OutlineVariant,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(6.dp)
                    .clip(RoundedCornerShape(3.dp)),
            )
        } else {
            LinearProgressIndicator(
                color = CloseTalkerColors.Primary,
                trackColor = CloseTalkerColors.OutlineVariant,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(6.dp)
                    .clip(RoundedCornerShape(3.dp)),
            )
        }
    }
}

private fun formatMegabytes(bytes: Long): String {
    val mb = bytes.toDouble() / (1024.0 * 1024.0)
    return String.format(Locale.US, "%.1f MB", mb)
}
