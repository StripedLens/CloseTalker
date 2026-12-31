package com.closetalker.core.discovery

/**
 * Native short-range radio mediums supported by CloseTalker.
 * Internet and cellular cloud relays are intentionally excluded.
 */
enum class RadioMedium {
    BLUETOOTH_LE,
    WIFI_DIRECT,
    WIFI_AWARE,
    LOCAL_WIFI,
}

/**
 * Represents a nearby peer discovered over a direct, single-hop local radio link.
 */
data class DiscoveredPeer(
    val peerId: String,
    val displayName: String,
    val medium: RadioMedium,
    val signalStrengthDbm: Int?,
    val lastSeenEpochMs: Long,
    val isDirectNeighbor: Boolean = true,
) {
    init {
        require(peerId.isNotBlank()) { "peerId must not be blank" }
        require(displayName.isNotBlank()) { "displayName must not be blank" }
        require(isDirectNeighbor) {
            "CloseTalker strictly supports direct single-hop neighbors only; relayed peers are disallowed."
        }
    }
}

enum class DiscoveryState {
    IDLE,
    SCANNING,
    ADVERTISING,
    ACTIVE,
    UNAVAILABLE,
}

interface PeerDiscoveryListener {
    fun onPeerDiscovered(peer: DiscoveredPeer)
    fun onPeerLost(peerId: String)
    fun onDiscoveryStateChanged(state: DiscoveryState)
}

/**
 * Platform-neutral interface for discovering directly reachable nearby peers
 * over native device radios.
 */
interface PeerDiscoveryService {
    val state: DiscoveryState
    fun startDiscovery(listener: PeerDiscoveryListener): Boolean
    fun stopDiscovery()
    fun currentPeers(): List<DiscoveredPeer>
}

/**
 * Foundation stub implementation of [PeerDiscoveryService] that operates completely offline
 * without touching radio hardware until platform transport implementations are integrated.
 */
class StubPeerDiscoveryService : PeerDiscoveryService {
    private var currentState: DiscoveryState = DiscoveryState.IDLE
    private var listener: PeerDiscoveryListener? = null
    private val peers = linkedMapOf<String, DiscoveredPeer>()

    override val state: DiscoveryState
        get() = currentState

    override fun startDiscovery(listener: PeerDiscoveryListener): Boolean {
        this.listener = listener
        currentState = DiscoveryState.ACTIVE
        listener.onDiscoveryStateChanged(currentState)
        return true
    }

    override fun stopDiscovery() {
        currentState = DiscoveryState.IDLE
        peers.clear()
        listener?.onDiscoveryStateChanged(currentState)
        listener = null
    }

    override fun currentPeers(): List<DiscoveredPeer> = peers.values.toList()

    fun simulatePeerFound(peer: DiscoveredPeer) {
        if (currentState != DiscoveryState.ACTIVE) return
        peers[peer.peerId] = peer
        listener?.onPeerDiscovered(peer)
    }

    fun simulatePeerLost(peerId: String) {
        if (peers.remove(peerId) != null) {
            listener?.onPeerLost(peerId)
        }
    }
}
