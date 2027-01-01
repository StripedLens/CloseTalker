package com.closetalker.android

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.content.ContextCompat
import com.closetalker.core.discovery.RadioMedium
import com.closetalker.core.onboarding.RadioPermissionGroup

/** Which permissions each radio needs, and whether they are granted. */
object RadioLifecycleObserver {
    fun requiredPermissionsFor(medium: RadioMedium, sdkInt: Int = Build.VERSION.SDK_INT): List<String> {
        return when (medium) {
            RadioMedium.BLUETOOTH_LE -> if (sdkInt >= Build.VERSION_CODES.S) {
                listOf(
                    Manifest.permission.BLUETOOTH_SCAN,
                    Manifest.permission.BLUETOOTH_ADVERTISE,
                    Manifest.permission.BLUETOOTH_CONNECT,
                )
            } else {
                listOf(
                    Manifest.permission.BLUETOOTH,
                    Manifest.permission.BLUETOOTH_ADMIN,
                    Manifest.permission.ACCESS_FINE_LOCATION,
                )
            }

            RadioMedium.WIFI_DIRECT,
            RadioMedium.WIFI_AWARE,
            RadioMedium.LOCAL_WIFI,
            -> if (sdkInt >= Build.VERSION_CODES.TIRAMISU) {
                listOf(
                    Manifest.permission.NEARBY_WIFI_DEVICES,
                    Manifest.permission.ACCESS_WIFI_STATE,
                    Manifest.permission.CHANGE_WIFI_STATE,
                )
            } else {
                listOf(
                    Manifest.permission.ACCESS_WIFI_STATE,
                    Manifest.permission.CHANGE_WIFI_STATE,
                    Manifest.permission.ACCESS_FINE_LOCATION,
                )
            }
        }
    }

    fun allRuntimePermissions(sdkInt: Int = Build.VERSION.SDK_INT): List<String> {
        return (
            requiredPermissionsFor(RadioMedium.BLUETOOTH_LE, sdkInt) +
                requiredPermissionsFor(RadioMedium.WIFI_DIRECT, sdkInt) +
                requiredPermissionsFor(RadioMedium.WIFI_AWARE, sdkInt)
            ).distinct()
    }

    fun missingRuntimePermissions(context: Context, sdkInt: Int = Build.VERSION.SDK_INT): List<String> {
        return allRuntimePermissions(sdkInt).filter { permission ->
            ContextCompat.checkSelfPermission(context, permission) != PackageManager.PERMISSION_GRANTED
        }
    }

    fun runtimePermissionsFor(
        group: RadioPermissionGroup,
        sdkInt: Int = Build.VERSION.SDK_INT,
    ): List<String> {
        return when (group) {
            RadioPermissionGroup.BLUETOOTH_LE -> if (sdkInt >= Build.VERSION_CODES.S) {
                listOf(
                    Manifest.permission.BLUETOOTH_SCAN,
                    Manifest.permission.BLUETOOTH_ADVERTISE,
                    Manifest.permission.BLUETOOTH_CONNECT,
                )
            } else {
                listOf(Manifest.permission.ACCESS_FINE_LOCATION)
            }

            RadioPermissionGroup.WIFI_DIRECT_AND_AWARE -> if (sdkInt >= Build.VERSION_CODES.TIRAMISU) {
                listOf(Manifest.permission.NEARBY_WIFI_DEVICES)
            } else {
                listOf(Manifest.permission.ACCESS_FINE_LOCATION)
            }
        }
    }

    fun isGroupSupported(context: Context, group: RadioPermissionGroup): Boolean {
        val pm = context.packageManager
        return when (group) {
            RadioPermissionGroup.BLUETOOTH_LE ->
                pm.hasSystemFeature(PackageManager.FEATURE_BLUETOOTH_LE)

            RadioPermissionGroup.WIFI_DIRECT_AND_AWARE ->
                pm.hasSystemFeature(PackageManager.FEATURE_WIFI_DIRECT) ||
                    pm.hasSystemFeature(PackageManager.FEATURE_WIFI_AWARE)
        }
    }

    fun hasGroupPermissions(context: Context, group: RadioPermissionGroup): Boolean {
        return runtimePermissionsFor(group).all { permission ->
            ContextCompat.checkSelfPermission(context, permission) == PackageManager.PERMISSION_GRANTED
        }
    }

    fun hasPermissions(context: Context, medium: RadioMedium): Boolean {
        return requiredPermissionsFor(medium).all { permission ->
            ContextCompat.checkSelfPermission(context, permission) == PackageManager.PERMISSION_GRANTED
        }
    }
}
