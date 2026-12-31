package com.closetalker.android

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.content.ContextCompat
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import com.closetalker.core.discovery.RadioMedium
import com.closetalker.core.runtime.CloseTalkerRuntime

/**
 * Lifecycle observer that bridges Android Activity foreground/background events
 * to the shared [CloseTalkerRuntime] and inspects stubbed local radio permission state.
 */
class RadioLifecycleObserver(
    private val runtime: CloseTalkerRuntime,
    private val onReadinessChanged: () -> Unit = {},
) : DefaultLifecycleObserver {

    override fun onStart(owner: LifecycleOwner) {
        runtime.onForeground()
        onReadinessChanged()
    }

    override fun onStop(owner: LifecycleOwner) {
        runtime.onBackground()
        onReadinessChanged()
    }

    companion object {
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

        fun hasPermissions(context: Context, medium: RadioMedium): Boolean {
            return requiredPermissionsFor(medium).all { permission ->
                ContextCompat.checkSelfPermission(context, permission) == PackageManager.PERMISSION_GRANTED
            }
        }

        fun createDefaultRuntime(context: Context): CloseTalkerRuntime {
            val pm = context.packageManager
            val bleAdapter = AndroidStubTransportAdapter(
                medium = RadioMedium.BLUETOOTH_LE,
                hardwareSupportedProvider = { pm.hasSystemFeature(PackageManager.FEATURE_BLUETOOTH_LE) },
                permissionGrantedProvider = { hasPermissions(context, RadioMedium.BLUETOOTH_LE) },
                radioEnabledProvider = { true },
            )
            val wifiDirectAdapter = AndroidStubTransportAdapter(
                medium = RadioMedium.WIFI_DIRECT,
                hardwareSupportedProvider = { pm.hasSystemFeature(PackageManager.FEATURE_WIFI_DIRECT) },
                permissionGrantedProvider = { hasPermissions(context, RadioMedium.WIFI_DIRECT) },
                radioEnabledProvider = { true },
            )
            val wifiAwareAdapter = AndroidStubTransportAdapter(
                medium = RadioMedium.WIFI_AWARE,
                hardwareSupportedProvider = { pm.hasSystemFeature(PackageManager.FEATURE_WIFI_AWARE) },
                permissionGrantedProvider = { hasPermissions(context, RadioMedium.WIFI_AWARE) },
                radioEnabledProvider = { true },
            )
            return CloseTalkerRuntime(
                transports = listOf(bleAdapter, wifiDirectAdapter, wifiAwareAdapter),
            )
        }
    }
}
