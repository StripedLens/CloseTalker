package com.closetalker.core.discovery

import kotlin.math.roundToInt

/**
 * Discrete signal quality buckets derived from smoothed RSSI (dBm) readings.
 */
enum class SignalQuality {
    STRONG,
    GOOD,
    WEAK,
    OUT_OF_RANGE,
}

/**
 * Enriched nearby peer entry with EWMA-smoothed signal strength, 1-4 bar rating,
 * and direct reachability metadata.
 */
data class TrackedPeer(
    val peerId: String,
    val displayName: String,
    val medium: RadioMedium,
    val rawSignalDbm: Int?,
    val smoothedSignalDbm: Double?,
    val signalBars: Int,
    val signalQuality: SignalQuality,
    val lastSeenEpochMs: Long,
    val isReachable: Boolean,
) {
    fun transportLabel(): String = when (medium) {
        RadioMedium.WIFI_DIRECT -> "Wi-Fi Direct"
        RadioMedium.BLUETOOTH_LE -> "BLE"
        RadioMedium.WIFI_AWARE -> "Wi-Fi Aware"
        RadioMedium.LOCAL_WIFI -> "Local Wi-Fi"
    }

    fun statusLabel(isSelected: Boolean): String = when {
        !isReachable -> "Out of range"
        isSelected -> "Selected · Active chat"
        signalQuality == SignalQuality.WEAK -> "Weak signal"
        else -> "Direct range"
    }

    fun toDiscoveredPeer(): DiscoveredPeer = DiscoveredPeer(
        peerId = peerId,
        displayName = displayName,
        medium = medium,
        signalStrengthDbm = smoothedSignalDbm?.roundToInt() ?: rawSignalDbm,
        lastSeenEpochMs = lastSeenEpochMs,
        isDirectNeighbor = true,
    )
}

/**
 * Battery-conscious adaptive radio scan intervals for Android and iOS.
 */
data class AdaptiveScanPolicy(
    val activeForegroundIntervalMs: Long = 2_000L,
    val idleForegroundIntervalMs: Long = 5_000L,
    val backgroundIntervalMs: Long = 30_000L,
    val peerStaleTimeoutMs: Long = 15_000L,
    val rssiSmoothingAlpha: Double = 0.4,
) {
    init {
        require(activeForegroundIntervalMs in 500L..60_000L) {
            "activeForegroundIntervalMs must be between 500ms and 60s"
        }
        require(idleForegroundIntervalMs >= activeForegroundIntervalMs) {
            "idleForegroundIntervalMs must be >= activeForegroundIntervalMs"
        }
        require(backgroundIntervalMs >= idleForegroundIntervalMs) {
            "backgroundIntervalMs must be >= idleForegroundIntervalMs"
        }
        require(peerStaleTimeoutMs >= 1_000L) {
            "peerStaleTimeoutMs must be >= 1000ms"
        }
        require(rssiSmoothingAlpha > 0.0 && rssiSmoothingAlpha <= 1.0) {
            "rssiSmoothingAlpha must be in (0.0, 1.0]"
        }
    }
}

/**
 * Computes the next adaptive radio scan interval to balance 5-second discovery
 * responsiveness with smartphone battery preservation.
 */
class AdaptiveScanScheduler(
    private val policy: AdaptiveScanPolicy = AdaptiveScanPolicy(),
) {
    fun nextScanIntervalMs(
        isForeground: Boolean,
        discoveredPeerCount: Int,
        hasActiveChat: Boolean,
    ): Long = when {
        !isForeground -> policy.backgroundIntervalMs
        hasActiveChat || discoveredPeerCount == 0 -> policy.activeForegroundIntervalMs
        else -> policy.idleForegroundIntervalMs
    }
}

/**
 * Tracks directly reachable nearby peers, smooths noisy RSSI/dBm readings with EWMA,
 * ranks peers by signal quality and recency, and expires stale devices.
 */
class NearbyPeerTracker(
    private val policy: AdaptiveScanPolicy = AdaptiveScanPolicy(),
) : PeerDiscoveryListener {

    private val trackedPeers = linkedMapOf<String, TrackedPeer>()
    private var discoveryState: DiscoveryState = DiscoveryState.IDLE

    val currentDiscoveryState: DiscoveryState
        get() = discoveryState

    override fun onPeerDiscovered(peer: DiscoveredPeer) {
        val existing = trackedPeers[peer.peerId]
        val smoothedDbm = smoothSignal(existing?.smoothedSignalDbm, peer.signalStrengthDbm)
        val bars = rssiToBars(smoothedDbm?.roundToInt())
        val quality = barsToQuality(bars)

        trackedPeers[peer.peerId] = TrackedPeer(
            peerId = peer.peerId,
            displayName = peer.displayName,
            medium = peer.medium,
            rawSignalDbm = peer.signalStrengthDbm,
            smoothedSignalDbm = smoothedDbm,
            signalBars = bars,
            signalQuality = quality,
            lastSeenEpochMs = peer.lastSeenEpochMs,
            isReachable = true,
        )
    }

    /** Keeps a peer reachable while a direct link to it is open, even between scan results. */
    fun markSeen(peerId: String, nowEpochMs: Long) {
        val existing = trackedPeers[peerId] ?: return
        trackedPeers[peerId] = existing.copy(
            lastSeenEpochMs = maxOf(existing.lastSeenEpochMs, nowEpochMs),
            isReachable = true,
            signalBars = if (existing.isReachable) {
                existing.signalBars
            } else {
                rssiToBars(existing.smoothedSignalDbm?.roundToInt())
            },
            signalQuality = if (existing.isReachable) {
                existing.signalQuality
            } else {
                barsToQuality(rssiToBars(existing.smoothedSignalDbm?.roundToInt()))
            },
        )
    }

    override fun onPeerLost(peerId: String) {
        val existing = trackedPeers[peerId] ?: return
        trackedPeers[peerId] = existing.copy(
            isReachable = false,
            signalBars = 0,
            signalQuality = SignalQuality.OUT_OF_RANGE,
        )
    }

    override fun onDiscoveryStateChanged(state: DiscoveryState) {
        discoveryState = state
    }

    /**
     * Marks peers that have not been heard within [AdaptiveScanPolicy.peerStaleTimeoutMs]
     * as unreachable and returns their peer IDs.
     */
    fun pruneStalePeers(nowEpochMs: Long): List<String> {
        val staleIds = mutableListOf<String>()
        for ((peerId, peer) in trackedPeers) {
            if (peer.isReachable && nowEpochMs - peer.lastSeenEpochMs > policy.peerStaleTimeoutMs) {
                trackedPeers[peerId] = peer.copy(
                    isReachable = false,
                    signalBars = 0,
                    signalQuality = SignalQuality.OUT_OF_RANGE,
                )
                staleIds.add(peerId)
            }
        }
        return staleIds
    }

    /**
     * Returns currently reachable direct peers ranked by signal bars (desc),
     * smoothed RSSI (desc), and recency (desc).
     */
    fun rankedPeers(): List<TrackedPeer> = trackedPeers.values
        .filter { it.isReachable }
        .sortedWith(
            compareByDescending<TrackedPeer> { it.signalBars }
                .thenByDescending { it.smoothedSignalDbm ?: -120.0 }
                .thenByDescending { it.lastSeenEpochMs }
                .thenBy { it.displayName },
        )

    fun getPeer(peerId: String): TrackedPeer? = trackedPeers[peerId]

    fun isPeerReachable(peerId: String): Boolean = trackedPeers[peerId]?.isReachable == true

    fun reachableCount(): Int = trackedPeers.values.count { it.isReachable }

    private fun smoothSignal(previousSmoothed: Double?, newRawDbm: Int?): Double? {
        if (newRawDbm == null) return previousSmoothed
        if (previousSmoothed == null) return newRawDbm.toDouble()
        val alpha = policy.rssiSmoothingAlpha
        return alpha * newRawDbm.toDouble() + (1.0 - alpha) * previousSmoothed
    }

    companion object {
        fun rssiToBars(dbm: Int?): Int = when {
            dbm == null -> 2
            dbm >= -55 -> 4
            dbm >= -68 -> 3
            dbm >= -80 -> 2
            else -> 1
        }

        fun barsToQuality(bars: Int): SignalQuality = when {
            bars >= 4 -> SignalQuality.STRONG
            bars == 3 -> SignalQuality.GOOD
            bars in 1..2 -> SignalQuality.WEAK
            else -> SignalQuality.OUT_OF_RANGE
        }
    }
}
