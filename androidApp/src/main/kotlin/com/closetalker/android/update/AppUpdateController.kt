package com.closetalker.android.update

import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean

sealed interface UpdateStatus {
    data object Idle : UpdateStatus
    data object Checking : UpdateStatus
    data class UpToDate(val currentVersion: String) : UpdateStatus
    data class UpdateAvailable(val release: GitHubReleaseInfo) : UpdateStatus
    data class Downloading(
        val release: GitHubReleaseInfo,
        val bytesDownloaded: Long,
        val totalBytes: Long,
    ) : UpdateStatus {
        val progressFraction: Float?
            get() = if (totalBytes > 0L) {
                (bytesDownloaded.toFloat() / totalBytes.toFloat()).coerceIn(0f, 1f)
            } else {
                null
            }
    }
    data class VerifyingChecksum(val release: GitHubReleaseInfo) : UpdateStatus
    data class ReadyToInstall(val release: GitHubReleaseInfo, val apkFile: File) : UpdateStatus
    data class NeedsInstallPermission(val release: GitHubReleaseInfo, val apkFile: File) : UpdateStatus
    data class Error(
        val message: String,
        val isOffline: Boolean,
        val release: GitHubReleaseInfo? = null,
    ) : UpdateStatus
}

data class UpdateUiState(
    val currentVersionName: String,
    val status: UpdateStatus = UpdateStatus.Idle,
    val showAutoPromptDialog: Boolean = false,
)

/**
 * Coordinates optional, non-blocking GitHub Releases update checks, SHA-256 verification,
 * and Android package installer handoff.
 *
 * Offline-first guarantee: background auto-checks fail silently when offline and never
 * surface blocking spinners or error dialogs.
 */
class AppUpdateController(
    private val currentVersionName: String,
    private val httpClient: ReleaseHttpClient,
    private val throttle: UpdateCheckThrottle,
    private val updatesDir: File,
    private val installLauncher: ApkInstallLauncher,
    private val latestReleaseUrl: String = HttpUrlConnectionReleaseClient.LATEST_RELEASE_API_URL,
    private val clockEpochMs: () -> Long = { System.currentTimeMillis() },
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
) {
    private val _state = MutableStateFlow(UpdateUiState(currentVersionName = currentVersionName))
    val state: StateFlow<UpdateUiState> = _state.asStateFlow()

    private val busy = AtomicBoolean(false)

    /**
     * Runs a throttled (24h) silent background update check.
     * Never shows errors or spinners when offline.
     */
    suspend fun runAutoCheckIfDue() {
        val now = clockEpochMs()
        if (!throttle.shouldAutoCheck(now)) return
        if (!busy.compareAndSet(false, true)) return

        try {
            throttle.recordAutoCheck(now)
            val result = withContext(ioDispatcher) {
                httpClient.fetchText(
                    url = latestReleaseUrl,
                    acceptHeader = HttpUrlConnectionReleaseClient.GITHUB_ACCEPT_HEADER,
                )
            }
            if (result !is HttpTextResult.Success) {
                // Fail silently when offline or when GitHub Releases is unreachable.
                return
            }
            val release = GitHubReleaseParser.parse(result.body) ?: return
            if (!SemanticVersion.isNewerThan(currentVersionName, release.tagName)) {
                return
            }
            val shouldPrompt = throttle.shouldPromptForRelease(release.tagName)
            _state.value = _state.value.copy(
                status = UpdateStatus.UpdateAvailable(release),
                showAutoPromptDialog = shouldPrompt,
            )
        } catch (_: Exception) {
            // Auto-check must never crash or interrupt offline usage.
        } finally {
            busy.set(false)
        }
    }

    /**
     * Runs an explicit user-initiated update check, bypassing the 24h throttle and
     * dismissed-version filter, and surfacing clear status feedback.
     */
    suspend fun checkForUpdatesManually() {
        if (!busy.compareAndSet(false, true)) return

        _state.value = _state.value.copy(
            status = UpdateStatus.Checking,
            showAutoPromptDialog = false,
        )

        try {
            val result = withContext(ioDispatcher) {
                httpClient.fetchText(
                    url = latestReleaseUrl,
                    acceptHeader = HttpUrlConnectionReleaseClient.GITHUB_ACCEPT_HEADER,
                )
            }
            when (result) {
                is HttpTextResult.NetworkError -> {
                    _state.value = _state.value.copy(
                        status = UpdateStatus.Error(
                            message = "Offline or unable to reach GitHub Releases. CloseTalker continues working offline.",
                            isOffline = true,
                        ),
                    )
                }
                is HttpTextResult.HttpError -> {
                    val msg = if (result.code == 404) {
                        "No published GitHub Releases found yet."
                    } else {
                        "Unable to check for updates (HTTP ${result.code})."
                    }
                    _state.value = _state.value.copy(
                        status = UpdateStatus.Error(message = msg, isOffline = false),
                    )
                }
                is HttpTextResult.Success -> {
                    val release = GitHubReleaseParser.parse(result.body)
                    if (release == null) {
                        _state.value = _state.value.copy(
                            status = UpdateStatus.Error(
                                message = "Latest release does not include a downloadable Android APK.",
                                isOffline = false,
                            ),
                        )
                    } else if (SemanticVersion.isNewerThan(currentVersionName, release.tagName)) {
                        _state.value = _state.value.copy(
                            status = UpdateStatus.UpdateAvailable(release),
                        )
                    } else {
                        _state.value = _state.value.copy(
                            status = UpdateStatus.UpToDate(currentVersionName),
                        )
                    }
                }
            }
        } catch (_: Exception) {
            _state.value = _state.value.copy(
                status = UpdateStatus.Error(
                    message = "Unable to check for updates right now. CloseTalker continues working offline.",
                    isOffline = true,
                ),
            )
        } finally {
            busy.set(false)
        }
    }

    fun dismissAutoPrompt(skipVersion: Boolean = true) {
        val currentStatus = _state.value.status
        if (skipVersion && currentStatus is UpdateStatus.UpdateAvailable) {
            throttle.dismissRelease(currentStatus.release.tagName)
        }
        _state.value = _state.value.copy(showAutoPromptDialog = false)
    }

    /**
     * Downloads the release APK into app-private cache, verifies `SHA256SUMS` if attached,
     * and transitions to [UpdateStatus.ReadyToInstall] or [UpdateStatus.NeedsInstallPermission].
     */
    suspend fun downloadAndVerify(release: GitHubReleaseInfo) {
        if (!busy.compareAndSet(false, true)) return

        try {
            _state.value = _state.value.copy(
                status = UpdateStatus.Downloading(
                    release = release,
                    bytesDownloaded = 0L,
                    totalBytes = release.apkAsset.sizeBytes,
                ),
            )

            val safeFileName = sanitizeApkFileName(release.apkAsset.name)
            val destinationFile = withContext(ioDispatcher) {
                cleanStaleUpdateFiles()
                updatesDir.mkdirs()
                File(updatesDir, safeFileName)
            }

            val downloadResult = withContext(ioDispatcher) {
                httpClient.downloadFile(
                    url = release.apkAsset.downloadUrl,
                    destinationFile = destinationFile,
                    expectedSizeBytes = release.apkAsset.sizeBytes,
                    onProgress = { downloaded, total ->
                        _state.value = _state.value.copy(
                            status = UpdateStatus.Downloading(
                                release = release,
                                bytesDownloaded = downloaded,
                                totalBytes = total,
                            ),
                        )
                    },
                )
            }

            when (downloadResult) {
                is HttpDownloadResult.NetworkError -> {
                    _state.value = _state.value.copy(
                        status = UpdateStatus.Error(
                            message = "Download failed — device appears offline or connection was interrupted.",
                            isOffline = true,
                            release = release,
                        ),
                    )
                    return
                }
                is HttpDownloadResult.HttpError -> {
                    _state.value = _state.value.copy(
                        status = UpdateStatus.Error(
                            message = "Unable to download update APK (HTTP ${downloadResult.code}).",
                            isOffline = false,
                            release = release,
                        ),
                    )
                    return
                }
                is HttpDownloadResult.Success -> Unit
            }

            val checksumAsset = release.checksumAsset
            if (checksumAsset != null) {
                _state.value = _state.value.copy(
                    status = UpdateStatus.VerifyingChecksum(release),
                )
                val sumsResult = withContext(ioDispatcher) {
                    httpClient.fetchText(url = checksumAsset.downloadUrl)
                }
                when (sumsResult) {
                    is HttpTextResult.NetworkError -> {
                        destinationFile.delete()
                        _state.value = _state.value.copy(
                            status = UpdateStatus.Error(
                                message = "Unable to download SHA256SUMS for verification. Update aborted.",
                                isOffline = true,
                                release = release,
                            ),
                        )
                        return
                    }
                    is HttpTextResult.HttpError -> {
                        destinationFile.delete()
                        _state.value = _state.value.copy(
                            status = UpdateStatus.Error(
                                message = "Unable to download SHA256SUMS (HTTP ${sumsResult.code}). Update aborted.",
                                isOffline = false,
                                release = release,
                            ),
                        )
                        return
                    }
                    is HttpTextResult.Success -> {
                        val verification = withContext(ioDispatcher) {
                            Sha256Verifier.verifyFile(
                                file = destinationFile,
                                sha256SumsContent = sumsResult.body,
                                expectedAssetName = release.apkAsset.name,
                            )
                        }
                        when (verification) {
                            is ChecksumVerificationResult.Match -> Unit
                            is ChecksumVerificationResult.Mismatch -> {
                                destinationFile.delete()
                                _state.value = _state.value.copy(
                                    status = UpdateStatus.Error(
                                        message = "SHA-256 checksum mismatch! Download deleted for safety.",
                                        isOffline = false,
                                        release = release,
                                    ),
                                )
                                return
                            }
                            is ChecksumVerificationResult.MissingEntry -> {
                                destinationFile.delete()
                                _state.value = _state.value.copy(
                                    status = UpdateStatus.Error(
                                        message = "SHA256SUMS does not contain an entry for ${verification.assetName}. Update aborted.",
                                        isOffline = false,
                                        release = release,
                                    ),
                                )
                                return
                            }
                            is ChecksumVerificationResult.ReadError -> {
                                destinationFile.delete()
                                _state.value = _state.value.copy(
                                    status = UpdateStatus.Error(
                                        message = "Unable to verify downloaded APK: ${verification.message}",
                                        isOffline = false,
                                        release = release,
                                    ),
                                )
                                return
                            }
                        }
                    }
                }
            }

            if (installLauncher.canRequestPackageInstalls()) {
                _state.value = _state.value.copy(
                    status = UpdateStatus.ReadyToInstall(release = release, apkFile = destinationFile),
                )
            } else {
                _state.value = _state.value.copy(
                    status = UpdateStatus.NeedsInstallPermission(release = release, apkFile = destinationFile),
                )
            }
        } catch (_: Exception) {
            _state.value = _state.value.copy(
                status = UpdateStatus.Error(
                    message = "Update download failed unexpectedly.",
                    isOffline = false,
                    release = release,
                ),
            )
        } finally {
            busy.set(false)
        }
    }

    /**
     * Triggers Android package installer if permission is granted, or guides the user
     * to `Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES`.
     */
    fun triggerInstallOrPermission() {
        when (val current = _state.value.status) {
            is UpdateStatus.ReadyToInstall -> {
                if (!installLauncher.canRequestPackageInstalls()) {
                    _state.value = _state.value.copy(
                        status = UpdateStatus.NeedsInstallPermission(current.release, current.apkFile),
                    )
                    installLauncher.openUnknownSourcesSettings()
                    return
                }
                val launched = installLauncher.launchApkInstaller(current.apkFile)
                if (!launched) {
                    _state.value = _state.value.copy(
                        status = UpdateStatus.Error(
                            message = "Unable to open Android package installer.",
                            isOffline = false,
                            release = current.release,
                        ),
                    )
                }
            }
            is UpdateStatus.NeedsInstallPermission -> {
                if (installLauncher.canRequestPackageInstalls()) {
                    _state.value = _state.value.copy(
                        status = UpdateStatus.ReadyToInstall(current.release, current.apkFile),
                    )
                    installLauncher.launchApkInstaller(current.apkFile)
                } else {
                    installLauncher.openUnknownSourcesSettings()
                }
            }
            else -> Unit
        }
    }

    /**
     * Called from `MainActivity.onResume()` so returning from "Install unknown apps"
     * settings immediately transitions to [UpdateStatus.ReadyToInstall].
     */
    fun refreshInstallPermissionState() {
        val current = _state.value.status
        if (current is UpdateStatus.NeedsInstallPermission && installLauncher.canRequestPackageInstalls()) {
            _state.value = _state.value.copy(
                status = UpdateStatus.ReadyToInstall(current.release, current.apkFile),
            )
        }
    }

    private fun cleanStaleUpdateFiles() {
        if (!updatesDir.isDirectory) return
        updatesDir.listFiles()?.forEach { file ->
            if (file.isFile && (file.name.endsWith(".apk", ignoreCase = true) || file.name.endsWith(".part", ignoreCase = true))) {
                file.delete()
            }
        }
    }

    companion object {
        internal fun sanitizeApkFileName(rawName: String): String {
            val baseName = rawName.substringAfterLast('/').substringAfterLast('\\')
            val cleaned = baseName.replace(Regex("[^A-Za-z0-9._-]"), "_")
            return if (cleaned.endsWith(".apk", ignoreCase = true) && cleaned.length > 4) {
                cleaned
            } else {
                "CloseTalker-update.apk"
            }
        }
    }
}
