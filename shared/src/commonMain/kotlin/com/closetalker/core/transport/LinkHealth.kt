package com.closetalker.core.transport

import com.closetalker.core.discovery.DiscoveredPeer
import com.closetalker.core.discovery.RadioMedium

/**
 * Direct single-hop connection lifecycle state exposed to upper layers.
 */
enum class DirectConnectionState {
    DISCONNECTED,
    DISCOVERING,
    CONNECTING_BLE,
    CONNECTED_BLE,
    NEGOTIATING_UPGRADE,
    UPGRADING_WIFI,
    CONNECTED_WIFI_AWARE,
    CONNECTED_WIFI_DIRECT,
    FALLBACK_BLE,
    ;

    val isConnected: Boolean
        get() = this == CONNECTED_BLE ||
            this == NEGOTIATING_UPGRADE ||
            this == UPGRADING_WIFI ||
            this == CONNECTED_WIFI_AWARE ||
            this == CONNECTED_WIFI_DIRECT ||
            this == FALLBACK_BLE
}

/**
 * Read-only link health signal exposed to upper messaging and UI layers without
 * leaking platform-specific radio APIs.
 */
data class LinkHealthSnapshot(
    val peerId: String,
    val sessionId: String?,
    val activeMedium: RadioMedium,
    val blePhyMode: BlePhyMode?,
    val rssiDbm: Int?,
    val connectionState: DirectConnectionState,
    val upgradeAttempted: Boolean = false,
    val fallbackCount: Int = 0,
    val lastTransitionReason: String? = null,
)

/**
 * Observer notified whenever a peer's direct link health changes.
 */
interface LinkHealthListener {
    fun onLinkHealthChanged(snapshot: LinkHealthSnapshot)
}

/**
 * Observer notified when ordered application data frames arrive from a directly connected peer.
 */
interface ApplicationFrameListener {
    fun onApplicationFrameReceived(
        peerId: String,
        sessionId: String,
        medium: RadioMedium,
        sequenceNumber: Long,
        payload: ByteArray,
    )
}

/**
 * Observer notified when a nearby peer is found by, or disappears from, direct radio discovery.
 */
interface PeerEventListener {
    fun onPeerDiscovered(peer: DiscoveredPeer)
    fun onPeerLost(peerId: String)
}
