package com.closetalker.android.transport

import android.os.Build
import com.closetalker.core.transport.BlePhyMode

/**
 * Pure policy helper for Android Bluetooth 5 LE Coded PHY and Extended Advertising selection,
 * cleanly testable in JVM unit tests without physical Bluetooth hardware.
 *
 * [AndroidBleDriver] does not use it yet: many phones cannot see Coded PHY advertising, so
 * discovery stays on standard LE 1M until long range can run alongside it.
 */
object AndroidBlePhyPolicy {
    data class PhySelection(
        val useExtendedAdvertising: Boolean,
        val primaryPhyMode: BlePhyMode,
        val fallbackTo1M: Boolean,
    )

    fun selectAdvertisingPolicy(
        sdkInt: Int,
        codedPhySupported: Boolean,
        extendedAdvertisingSupported: Boolean,
    ): PhySelection {
        val canUseCoded = sdkInt >= Build.VERSION_CODES.O && codedPhySupported && extendedAdvertisingSupported
        return if (canUseCoded) {
            PhySelection(
                useExtendedAdvertising = true,
                primaryPhyMode = BlePhyMode.LE_CODED_S8,
                fallbackTo1M = false,
            )
        } else {
            PhySelection(
                useExtendedAdvertising = false,
                primaryPhyMode = BlePhyMode.LE_1M,
                fallbackTo1M = true,
            )
        }
    }

    fun selectConnectionPhy(
        localCodedPhySupported: Boolean,
        remoteCodedPhySupported: Boolean,
    ): BlePhyMode = if (localCodedPhySupported && remoteCodedPhySupported) {
        BlePhyMode.LE_CODED_S8
    } else {
        BlePhyMode.LE_1M
    }
}
