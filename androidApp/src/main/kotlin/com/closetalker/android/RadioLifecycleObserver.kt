package com.closetalker.android

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.content.ContextCompat
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import com.closetalker.android.transport.AndroidBleDriver
import com.closetalker.android.transport.AndroidWifiAwareDriver
import com.closetalker.android.transport.AndroidWifiDirectDriver
import com.closetalker.core.discovery.RadioMedium
import com.closetalker.core.identity.AndroidLocalIdentityStore
import com.closetalker.core.identity.LocalIdentityStore
import com.closetalker.core.onboarding.RadioPermissionGroup
import com.closetalker.core.runtime.CloseTalkerRuntime
import com.closetalker.core.session.DefaultSingleHopSessionManager
import com.closetalker.core.transport.TransportCoordinator
import java.util.UUID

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

        fun createDefaultRuntime(
            context: Context,
            identityStore: LocalIdentityStore = AndroidLocalIdentityStore(context),
        ): CloseTalkerRuntime {
            val sessionManager = DefaultSingleHopSessionManager()
            val bleDriver = AndroidBleDriver(context)
            val wifiAwareDriver = AndroidWifiAwareDriver(context)
            val wifiDirectDriver = AndroidWifiDirectDriver(context)
            val localDeviceId = identityStore.getIdentity()?.deviceId ?: "android-${UUID.randomUUID()}"
            val coordinator = TransportCoordinator(
                localDeviceId = localDeviceId,
                localPlatform = "android",
                sessionManager = sessionManager,
                initialDrivers = listOf(bleDriver, wifiAwareDriver, wifiDirectDriver),
            )
            return CloseTalkerRuntime(
                identityStore = identityStore,
                sessionManager = sessionManager,
                transports = listOf(bleDriver, wifiAwareDriver, wifiDirectDriver),
                transportCoordinator = coordinator,
            )
        }
    }
}
