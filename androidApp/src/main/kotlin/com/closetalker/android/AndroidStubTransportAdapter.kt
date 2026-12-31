package com.closetalker.android

import com.closetalker.core.discovery.RadioMedium
import com.closetalker.core.transport.RadioTransportAdapter
import com.closetalker.core.transport.TransportCapability
import com.closetalker.core.transport.TransportFrame
import com.closetalker.core.transport.TransportStatus

/**
 * Android foundation stub for a native radio transport adapter (e.g., Bluetooth LE, Wi-Fi Direct,
 * or Wi-Fi Aware). Future transport milestones replace these stubs with Android radio APIs
 * while keeping the shared KMP contract unchanged.
 */
class AndroidStubTransportAdapter(
    override val medium: RadioMedium,
    private val hardwareSupportedProvider: () -> Boolean = { true },
    private val permissionGrantedProvider: () -> Boolean = { false },
    private val radioEnabledProvider: () -> Boolean = { false },
) : RadioTransportAdapter {

    private var currentStatus: TransportStatus = TransportStatus.READY

    override val status: TransportStatus
        get() = currentStatus

    override fun capability(): TransportCapability = TransportCapability(
        medium = medium,
        supportedByHardware = hardwareSupportedProvider(),
        permissionGranted = permissionGrantedProvider(),
        radioEnabled = radioEnabledProvider(),
    )

    override fun start(): Boolean {
        if (!capability().isReady) {
            currentStatus = TransportStatus.READY
            return false
        }
        currentStatus = TransportStatus.ACTIVE
        return true
    }

    override fun stop() {
        currentStatus = TransportStatus.PAUSED
    }

    override fun sendFrame(frame: TransportFrame): Boolean {
        return currentStatus == TransportStatus.ACTIVE && frame.maxHops == 1
    }
}
