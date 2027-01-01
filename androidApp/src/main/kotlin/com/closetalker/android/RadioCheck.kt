package com.closetalker.android

import android.bluetooth.BluetoothManager
import android.content.Context
import android.content.pm.PackageManager
import android.location.LocationManager
import android.os.Build
import androidx.core.location.LocationManagerCompat
import com.closetalker.core.discovery.RadioMedium
import com.closetalker.core.onboarding.RadioPermissionState

/** What the user can do about a [RadioProblem] with one tap. */
enum class RadioFix(val label: String) {
    ALLOW_PERMISSION("Allow"),
    OPEN_APP_SETTINGS("Open settings"),
    TURN_ON_BLUETOOTH("Turn on Bluetooth"),
    TURN_ON_LOCATION("Turn on Location"),
}

/** The one thing currently stopping phones from finding each other, most fundamental first. */
enum class RadioProblem(val title: String, val message: String, val fix: RadioFix?) {
    NO_BLUETOOTH(
        "This phone can't be used",
        "CloseTalker needs Bluetooth Low Energy, which this phone doesn't have.",
        null,
    ),
    ANDROID_TOO_OLD(
        "Chat needs Android 10 or newer",
        "This version of Android doesn't support the Bluetooth connection CloseTalker uses.",
        null,
    ),
    PERMISSION_NEEDED(
        "Allow Bluetooth access",
        "CloseTalker uses Bluetooth to find people nearby and send messages.",
        RadioFix.ALLOW_PERMISSION,
    ),
    LOCATION_PERMISSION_NEEDED(
        "Allow Location access",
        "On this version of Android, finding nearby phones over Bluetooth needs Location access. CloseTalker never reads where you are.",
        RadioFix.ALLOW_PERMISSION,
    ),
    PERMISSION_BLOCKED(
        "Access is turned off",
        "In settings, open Permissions and allow Nearby devices. On older phones, allow Location.",
        RadioFix.OPEN_APP_SETTINGS,
    ),
    BLUETOOTH_OFF(
        "Bluetooth is off",
        "Turn it on to find people nearby.",
        RadioFix.TURN_ON_BLUETOOTH,
    ),
    LOCATION_OFF(
        "Location is off",
        "On this version of Android, Bluetooth can't find phones while Location is off. CloseTalker never reads where you are.",
        RadioFix.TURN_ON_LOCATION,
    ),
}

/** Everything about the phone that decides whether CloseTalker can work. */
data class RadioEnvironment(
    val sdkInt: Int,
    val hasBluetoothLe: Boolean,
    val permission: RadioPermissionState,
    val bluetoothOn: Boolean,
    val locationOn: Boolean,
    val canAdvertise: Boolean,
) {
    /** Android 11 and older tie Bluetooth scanning to Location. */
    private val scanningNeedsLocation: Boolean
        get() = sdkInt < Build.VERSION_CODES.S

    val problem: RadioProblem?
        get() = when {
            !hasBluetoothLe -> RadioProblem.NO_BLUETOOTH
            sdkInt < Build.VERSION_CODES.Q -> RadioProblem.ANDROID_TOO_OLD
            permission == RadioPermissionState.DENIED_PERMANENTLY -> RadioProblem.PERMISSION_BLOCKED
            permission != RadioPermissionState.GRANTED ->
                if (scanningNeedsLocation) RadioProblem.LOCATION_PERMISSION_NEEDED else RadioProblem.PERMISSION_NEEDED

            !bluetoothOn -> RadioProblem.BLUETOOTH_OFF
            scanningNeedsLocation && !locationOn -> RadioProblem.LOCATION_OFF
            else -> null
        }

    /** Works, but others can't see this phone, so this phone has to be the one that starts a chat. */
    val isHiddenFromOthers: Boolean
        get() = problem == null && !canAdvertise

    companion object {
        fun read(context: Context, permission: RadioPermissionState): RadioEnvironment {
            val adapter = (context.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager)?.adapter
            val location = context.getSystemService(Context.LOCATION_SERVICE) as? LocationManager
            val granted = RadioLifecycleObserver.hasPermissions(context, RadioMedium.BLUETOOTH_LE)
            return RadioEnvironment(
                sdkInt = Build.VERSION.SDK_INT,
                hasBluetoothLe = adapter != null &&
                    context.packageManager.hasSystemFeature(PackageManager.FEATURE_BLUETOOTH_LE),
                permission = if (granted) RadioPermissionState.GRANTED else permission,
                bluetoothOn = adapter?.isEnabled == true,
                locationOn = location != null && LocationManagerCompat.isLocationEnabled(location),
                canAdvertise = adapter?.isMultipleAdvertisementSupported == true,
            )
        }
    }
}
