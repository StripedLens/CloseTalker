package com.closetalker.core.transport

import com.closetalker.core.discovery.DiscoveredPeer
import com.closetalker.core.discovery.RadioMedium

/**
 * Duty-cycled discovery parameters to avoid battery drain during idle scanning
 * and ensure high-power Wi-Fi radios remain paused unless an upgrade is active.
 */
data class DiscoveryWindowConfig(
    val scanWindowMs: Long = 2_000L,
    val scanIntervalMs: Long = 8_000L,
    val advertiseIntervalMs: Long = 1_000L,
    val wifiIdleTimeoutMs: Long = 15_000L,
) {
    init {
        require(scanWindowMs > 0L) { "scanWindowMs must be positive" }
        require(scanIntervalMs >= scanWindowMs) { "scanIntervalMs must be >= scanWindowMs" }
        require(advertiseIntervalMs > 0L) { "advertiseIntervalMs must be positive" }
        require(wifiIdleTimeoutMs > 0L) { "wifiIdleTimeoutMs must be positive" }
    }
}

/**
 * Optional local connection hint exchanged during BLE capability negotiation
 * so a Wi-Fi Aware or Wi-Fi Direct driver can open a direct peer-to-peer socket.
 */
data class DirectEndpointHint(
    val medium: RadioMedium,
    val hostOrToken: String,
    val port: Int = CloseTalkerProtocol.DEFAULT_DIRECT_SOCKET_PORT,
    val isGroupOwnerOrPublisher: Boolean = false,
)

/**
 * Detailed hardware and runtime capability snapshot for a pluggable [RadioDriver].
 */
data class DriverCapability(
    val transport: TransportCapability,
    val supportsBleCodedPhy: Boolean = false,
    val supportsBleExtendedAdvertising: Boolean = false,
    val supportsBleL2cap: Boolean = false,
    val supportsDirectSocket: Boolean = false,
    val activeBlePhyMode: BlePhyMode = BlePhyMode.UNKNOWN,
) {
    val isReady: Boolean
        get() = transport.isReady
}

/**
 * Point-in-time radio metrics reported by a native driver for a connected peer.
 */
data class LinkMetrics(
    val peerId: String,
    val medium: RadioMedium,
    val blePhyMode: BlePhyMode?,
    val rssiDbm: Int?,
    val connected: Boolean,
)

/**
 * Callback interface delivered from a native [RadioDriver] into the shared [TransportCoordinator].
 */
interface RadioDriverListener {
    fun onPeerDiscovered(peer: DiscoveredPeer)
    fun onPeerLost(peerId: String)
    fun onLinkConnected(
        peerId: String,
        medium: RadioMedium,
        blePhyMode: BlePhyMode?,
        rssiDbm: Int?,
    )
    fun onLinkDisconnected(peerId: String, medium: RadioMedium, reason: String)
    fun onFrameReceived(peerId: String, medium: RadioMedium, frame: OrderedTransportFrame)
    fun onRssiUpdated(peerId: String, medium: RadioMedium, rssiDbm: Int)
}

/**
 * Pluggable single-hop radio driver contract implemented natively on Android (Kotlin)
 * and iOS (Swift) for BLE, Wi-Fi Aware, Wi-Fi Direct, or future local radios.
 *
 * Extends [RadioTransportAdapter] so every registered driver integrates seamlessly with
 * [com.closetalker.core.runtime.CloseTalkerRuntime].
 */
interface RadioDriver : RadioTransportAdapter {
    /**
     * Selection priority when multiple common radios are available (higher wins).
     * Recommended defaults: WIFI_AWARE=300, WIFI_DIRECT=200, BLUETOOTH_LE=100.
     */
    val priority: Int

    /**
     * True for high-power radios (Wi-Fi Aware / Wi-Fi Direct) that MUST remain paused
     * during idle BLE discovery and only activate on demand for peer upgrades.
     */
    val isHighPower: Boolean

    fun driverCapability(): DriverCapability

    fun setEventListener(listener: RadioDriverListener?)

    fun startDiscovery(config: DiscoveryWindowConfig): Boolean

    fun stopDiscovery()

    fun openDirectLink(peerId: String, endpointHint: DirectEndpointHint?): Boolean

    fun closeDirectLink(peerId: String)

    fun sendOrderedFrame(frame: OrderedTransportFrame): Boolean

    fun currentLinkMetrics(peerId: String): LinkMetrics?

    /**
     * Optional local endpoint metadata (e.g., Wi-Fi Direct MAC or Wi-Fi Aware token)
     * shared with a peer during upgrade negotiation.
     */
    fun localEndpointHint(): String = ""

    companion object {
        const val PRIORITY_WIFI_AWARE: Int = 300
        const val PRIORITY_WIFI_DIRECT: Int = 200
        const val PRIORITY_LOCAL_WIFI: Int = 150
        const val PRIORITY_BLUETOOTH_LE: Int = 100
    }
}
