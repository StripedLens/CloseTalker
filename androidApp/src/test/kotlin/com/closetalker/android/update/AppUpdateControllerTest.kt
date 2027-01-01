package com.closetalker.android.update

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import java.io.File
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue

class AppUpdateControllerTest {

    private class InMemoryPreferenceStore : UpdatePreferenceStore {
        private var lastCheck: Long = 0L
        private var dismissed: String? = null
        override fun getLastAutoCheckEpochMs(): Long = lastCheck
        override fun setLastAutoCheckEpochMs(epochMs: Long) {
            lastCheck = epochMs
        }
        override fun getDismissedTag(): String? = dismissed
        override fun setDismissedTag(tag: String?) {
            dismissed = tag
        }
    }

    private class FakeInstallLauncher(
        var canInstall: Boolean = true,
    ) : ApkInstallLauncher {
        var openedSettingsCount = 0
        var launchedApkFiles = mutableListOf<File>()

        override fun canRequestPackageInstalls(): Boolean = canInstall
        override fun openUnknownSourcesSettings(): Boolean {
            openedSettingsCount++
            return true
        }
        override fun launchApkInstaller(apkFile: File): Boolean {
            launchedApkFiles.add(apkFile)
            return true
        }
    }

    private class FakeHttpClient(
        var textHandler: (url: String) -> HttpTextResult,
        var downloadHandler: (url: String, dest: File, onProgress: (Long, Long) -> Unit) -> HttpDownloadResult = { _, dest, onProgress ->
            dest.parentFile?.mkdirs()
            dest.writeBytes("fake-apk-bytes".toByteArray())
            onProgress(14L, 14L)
            HttpDownloadResult.Success(dest, 14L)
        },
    ) : ReleaseHttpClient {
        var textRequestCount = 0
        override fun fetchText(url: String, acceptHeader: String?): HttpTextResult {
            textRequestCount++
            return textHandler(url)
        }
        override fun downloadFile(
            url: String,
            destinationFile: File,
            expectedSizeBytes: Long,
            onProgress: (bytesDownloaded: Long, totalBytes: Long) -> Unit,
        ): HttpDownloadResult = downloadHandler(url, destinationFile, onProgress)
    }

    private fun sampleReleaseJson(tag: String = "v0.2.0", includeSums: Boolean = true): String {
        val sumsEntry = if (includeSums) {
            """
            ,{
              "name": "SHA256SUMS",
              "size": 90,
              "browser_download_url": "https://github.com/StripedLens/CloseTalker/releases/download/$tag/SHA256SUMS"
            }
            """.trimIndent()
        } else {
            ""
        }
        return """
            {
              "tag_name": "$tag",
              "name": "CloseTalker $tag",
              "draft": false,
              "html_url": "https://github.com/StripedLens/CloseTalker/releases/tag/$tag",
              "body": "Release notes for $tag",
              "assets": [
                {
                  "name": "CloseTalker-$tag.apk",
                  "size": 14,
                  "browser_download_url": "https://github.com/StripedLens/CloseTalker/releases/download/$tag/CloseTalker-$tag.apk"
                }$sumsEntry
              ]
            }
        """.trimIndent()
    }

    @Test
    fun autoCheckThrottlesFor24HoursAndRespectsDismissedVersion(): Unit = runBlocking {
        val tempDir = Files.createTempDirectory("closetalker-update-throttle").toFile()
        try {
            var nowMs = 1_000_000L
            val store = InMemoryPreferenceStore()
            val http = FakeHttpClient(textHandler = { HttpTextResult.Success(sampleReleaseJson("v0.2.0")) })
            val controller = AppUpdateController(
                currentVersionName = "0.1.0",
                httpClient = http,
                throttle = UpdateCheckThrottle(store),
                updatesDir = tempDir,
                installLauncher = FakeInstallLauncher(),
                clockEpochMs = { nowMs },
                ioDispatcher = Dispatchers.Unconfined,
            )

            // First auto-check runs and shows prompt
            controller.runAutoCheckIfDue()
            assertEquals(1, http.textRequestCount)
            assertTrue(controller.state.value.showAutoPromptDialog)
            assertIs<UpdateStatus.UpdateAvailable>(controller.state.value.status)

            // User dismisses v0.2.0
            controller.dismissAutoPrompt(skipVersion = true)
            assertFalse(controller.state.value.showAutoPromptDialog)

            // Within 24h window: auto-check does not hit network
            nowMs += 12L * 60L * 60L * 1000L
            controller.runAutoCheckIfDue()
            assertEquals(1, http.textRequestCount)

            // After 24h window: auto-check runs, sees dismissed v0.2.0, does NOT re-show prompt
            nowMs += 13L * 60L * 60L * 1000L
            controller.runAutoCheckIfDue()
            assertEquals(2, http.textRequestCount)
            assertFalse(controller.state.value.showAutoPromptDialog)

            // Manual check bypasses throttle and still shows UpdateAvailable
            controller.checkForUpdatesManually()
            assertEquals(3, http.textRequestCount)
            assertIs<UpdateStatus.UpdateAvailable>(controller.state.value.status)
        } finally {
            tempDir.deleteRecursively()
        }
    }

    @Test
    fun offlineAutoCheckFailsSilentlyWhileManualCheckReportsOfflineState(): Unit = runBlocking {
        val tempDir = Files.createTempDirectory("closetalker-update-offline").toFile()
        try {
            val http = FakeHttpClient(
                textHandler = { HttpTextResult.NetworkError("Unable to resolve host api.github.com") },
            )
            val controller = AppUpdateController(
                currentVersionName = "0.1.0",
                httpClient = http,
                throttle = UpdateCheckThrottle(InMemoryPreferenceStore()),
                updatesDir = tempDir,
                installLauncher = FakeInstallLauncher(),
                ioDispatcher = Dispatchers.Unconfined,
            )

            controller.runAutoCheckIfDue()
            assertEquals(UpdateStatus.Idle, controller.state.value.status)
            assertFalse(controller.state.value.showAutoPromptDialog)

            controller.checkForUpdatesManually()
            val error = assertIs<UpdateStatus.Error>(controller.state.value.status)
            assertTrue(error.isOffline)
            assertFalse(controller.state.value.showAutoPromptDialog)
        } finally {
            tempDir.deleteRecursively()
        }
    }

    @Test
    fun downloadVerifiesSha256CleansStaleApksAndHandlesPermissionFlow(): Unit = runBlocking {
        val tempDir = Files.createTempDirectory("closetalker-update-download").toFile()
        try {
            val staleApk = File(tempDir, "CloseTalker-v0.0.9.apk").apply { writeText("stale") }
            val apkBytes = "signed-release-v0.2.0-bytes".toByteArray()
            val expectedHash = Sha256Verifier.computeSha256(apkBytes.inputStream())

            val http = FakeHttpClient(
                textHandler = { url ->
                    if (url.endsWith("SHA256SUMS")) {
                        HttpTextResult.Success("$expectedHash  CloseTalker-v0.2.0.apk\n")
                    } else {
                        HttpTextResult.Success(sampleReleaseJson("v0.2.0"))
                    }
                },
                downloadHandler = { _, dest, onProgress ->
                    dest.parentFile?.mkdirs()
                    dest.writeBytes(apkBytes)
                    onProgress(apkBytes.size.toLong(), apkBytes.size.toLong())
                    HttpDownloadResult.Success(dest, apkBytes.size.toLong())
                },
            )
            val launcher = FakeInstallLauncher(canInstall = false)
            val controller = AppUpdateController(
                currentVersionName = "0.1.0",
                httpClient = http,
                throttle = UpdateCheckThrottle(InMemoryPreferenceStore()),
                updatesDir = tempDir,
                installLauncher = launcher,
                ioDispatcher = Dispatchers.Unconfined,
            )

            controller.checkForUpdatesManually()
            val available = assertIs<UpdateStatus.UpdateAvailable>(controller.state.value.status)

            controller.downloadAndVerify(available.release)
            assertFalse(staleApk.exists(), "Stale APK should be cleaned before downloading new update")

            // Permission not yet granted -> NeedsInstallPermission
            assertIs<UpdateStatus.NeedsInstallPermission>(controller.state.value.status)
            controller.triggerInstallOrPermission()
            assertEquals(1, launcher.openedSettingsCount)

            // User grants permission and returns to app -> ReadyToInstall -> launches installer
            launcher.canInstall = true
            controller.refreshInstallPermissionState()
            val ready = assertIs<UpdateStatus.ReadyToInstall>(controller.state.value.status)
            assertTrue(ready.apkFile.isFile)

            controller.triggerInstallOrPermission()
            assertEquals(listOf(ready.apkFile), launcher.launchedApkFiles)
        } finally {
            tempDir.deleteRecursively()
        }
    }

    @Test
    fun downloadAbortsAndDeletesApkOnSha256Mismatch(): Unit = runBlocking {
        val tempDir = Files.createTempDirectory("closetalker-update-mismatch").toFile()
        try {
            val http = FakeHttpClient(
                textHandler = { url ->
                    if (url.endsWith("SHA256SUMS")) {
                        HttpTextResult.Success("${"f".repeat(64)}  CloseTalker-v0.2.0.apk\n")
                    } else {
                        HttpTextResult.Success(sampleReleaseJson("v0.2.0"))
                    }
                },
            )
            val controller = AppUpdateController(
                currentVersionName = "0.1.0",
                httpClient = http,
                throttle = UpdateCheckThrottle(InMemoryPreferenceStore()),
                updatesDir = tempDir,
                installLauncher = FakeInstallLauncher(canInstall = true),
                ioDispatcher = Dispatchers.Unconfined,
            )

            controller.checkForUpdatesManually()
            val available = assertIs<UpdateStatus.UpdateAvailable>(controller.state.value.status)

            controller.downloadAndVerify(available.release)
            val error = assertIs<UpdateStatus.Error>(controller.state.value.status)
            assertFalse(error.isOffline)
            assertTrue(error.message.contains("checksum mismatch", ignoreCase = true))
            assertFalse(
                File(tempDir, "CloseTalker-v0.2.0.apk").exists(),
                "Tampered APK must be deleted immediately on checksum mismatch",
            )
        } finally {
            tempDir.deleteRecursively()
        }
    }

    @Test
    fun sanitizesApkFileNameAgainstPathTraversal() {
        assertEquals(
            "CloseTalker-v0.2.0.apk",
            AppUpdateController.sanitizeApkFileName("../../CloseTalker-v0.2.0.apk"),
        )
        assertEquals(
            "CloseTalker-update.apk",
            AppUpdateController.sanitizeApkFileName("malicious.sh"),
        )
    }
}
