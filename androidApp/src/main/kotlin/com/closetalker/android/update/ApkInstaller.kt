package com.closetalker.android.update

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.core.content.FileProvider
import java.io.File

/**
 * Handles Android APK installation via scoped [FileProvider] URIs and
 * `REQUEST_INSTALL_PACKAGES` permission checks (API 26+).
 */
interface ApkInstallLauncher {
    fun canRequestPackageInstalls(): Boolean
    fun openUnknownSourcesSettings(): Boolean
    fun launchApkInstaller(apkFile: File): Boolean
}

class AndroidApkInstallLauncher(
    private val context: Context,
) : ApkInstallLauncher {

    override fun canRequestPackageInstalls(): Boolean {
        return context.packageManager.canRequestPackageInstalls()
    }

    override fun openUnknownSourcesSettings(): Boolean {
        return runCatching {
            val intent = Intent(
                Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                Uri.parse("package:${context.packageName}"),
            ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            context.startActivity(intent)
        }.isSuccess
    }

    override fun launchApkInstaller(apkFile: File): Boolean {
        if (!apkFile.isFile) return false
        return runCatching {
            val authority = "${context.packageName}.fileprovider"
            val contentUri = FileProvider.getUriForFile(context, authority, apkFile)
            val intent = Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(contentUri, APK_MIME_TYPE)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(intent)
        }.isSuccess
    }

    companion object {
        private const val APK_MIME_TYPE = "application/vnd.android.package-archive"

        fun resolveInstalledVersionName(context: Context): String {
            return runCatching {
                val packageInfo = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    context.packageManager.getPackageInfo(
                        context.packageName,
                        PackageManager.PackageInfoFlags.of(0L),
                    )
                } else {
                    @Suppress("DEPRECATION")
                    context.packageManager.getPackageInfo(context.packageName, 0)
                }
                packageInfo.versionName?.trim()?.takeIf { it.isNotEmpty() } ?: "0.1.0"
            }.getOrDefault("0.1.0")
        }
    }
}
