package com.closetalker.core.messaging

import com.closetalker.core.discovery.DiscoveredPeer
import com.closetalker.core.discovery.RadioMedium
import com.closetalker.core.transport.ApplicationFrameListener
import com.closetalker.core.transport.LinkHealthListener
import com.closetalker.core.transport.LinkHealthSnapshot
import com.closetalker.core.transport.PeerEventListener
import com.closetalker.core.transport.RadioTransportAdapter
import com.closetalker.core.transport.TransportCapability
import com.closetalker.core.transport.TransportCoordinator
import com.closetalker.core.transport.TransportFrame
import com.closetalker.core.transport.TransportStatus

/**
 * Lets [DirectChatEngine] send through the [TransportCoordinator], which owns link state and
 * frame numbering, instead of writing to a radio driver directly.
 */
class CoordinatorTransportAdapter(
    private val coordinator: TransportCoordinator,
    override val medium: RadioMedium = RadioMedium.BLUETOOTH_LE,
) : RadioTransportAdapter {
    override val status: TransportStatus
        get() = coordinator.driverFor(medium)?.status ?: TransportStatus.UNINITIALIZED

    override fun capability(): TransportCapability =
        coordinator.driverFor(medium)?.capability() ?: TransportCapability(
            medium = medium,
            supportedByHardware = false,
            permissionGranted = false,
            radioEnabled = false,
        )

    override fun start(): Boolean = status == TransportStatus.ACTIVE

    override fun stop() = Unit

    override fun sendFrame(frame: TransportFrame): Boolean = coordinator.sendApplicationFrame(frame)
}

/**
 * Connects radio events to the chat engine: nearby peers reach the Nearby list, received frames
 * reach the engine, and a link plus encrypted session is opened whenever a chat needs one.
 *
 * Not thread-safe. Radio drivers must deliver their events on the thread that uses [engine].
 */
class DirectChatLinkBridge(
    private val engine: DirectChatEngine,
    private val coordinator: TransportCoordinator,
    private val clockEpochMs: () -> Long,
    private val onChanged: () -> Unit = {},
) : PeerEventListener, LinkHealthListener, ApplicationFrameListener {

    private val connectedPeers = mutableSetOf<String>()
    private val nextDialAt = mutableMapOf<String, Long>()
    private val dialStartedAt = mutableMapOf<String, Long>()
    private val handshakeStartedAt = mutableMapOf<String, Long>()

    init {
        engine.linksAreManaged = true
        coordinator.addPeerEventListener(this)
        coordinator.addLinkHealthListener(this)
        coordinator.addApplicationFrameListener(this)
    }

    fun detach() {
        coordinator.removePeerEventListener(this)
        coordinator.removeLinkHealthListener(this)
        coordinator.removeApplicationFrameListener(this)
    }

    override fun onPeerDiscovered(peer: DiscoveredPeer) {
        if (peer.peerId == engine.localDeviceId) return
        engine.onPeerDiscovered(peer)
        maintainLink(peer.peerId, clockEpochMs())
        onChanged()
    }

    override fun onPeerLost(peerId: String) {
        if (peerId !in connectedPeers) engine.onPeerLost(peerId)
        onChanged()
    }

    override fun onLinkHealthChanged(snapshot: LinkHealthSnapshot) {
        val peerId = snapshot.peerId
        val connected = snapshot.connectionState.isConnected
        if (connected && connectedPeers.add(peerId)) {
            val now = clockEpochMs()
            dialStartedAt.remove(peerId)
            nextDialAt.remove(peerId)
            engine.peerTracker.markSeen(peerId, now)
            maintainLink(peerId, now)
        } else if (!connected && connectedPeers.remove(peerId)) {
            // Session counters only make sense for one link, so both ends start a new handshake.
            handshakeStartedAt.remove(peerId)
            engine.closePeerSession(peerId)
        }
        onChanged()
    }

    override fun onApplicationFrameReceived(
        peerId: String,
        sessionId: String,
        medium: RadioMedium,
        sequenceNumber: Long,
        payload: ByteArray,
    ) {
        val now = clockEpochMs()
        // Frames come from an untrusted radio peer; a malformed one must never crash the app.
        val outcome = runCatching {
            engine.onIncomingFrame(
                frame = TransportFrame(
                    sessionId = sessionId,
                    senderId = peerId,
                    recipientId = engine.localDeviceId,
                    payload = payload,
                ),
                nowEpochMs = now,
                sourceMedium = medium,
            )
        }.getOrDefault(IncomingFrameOutcome.DROPPED_INVALID_FRAME)

        if (outcome == IncomingFrameOutcome.HANDSHAKE_COMPLETED) {
            handshakeStartedAt.remove(peerId)
            engine.flushOutbox(peerId, now)
        }
        onChanged()
    }

    /** Opens a chat and, when the person is nearby, the link to them. */
    fun openChat(peerId: String): Boolean {
        val opened = engine.selectPeer(peerId)
        if (opened) {
            nextDialAt.remove(peerId)
            maintainLink(peerId, clockEpochMs())
        }
        return opened
    }

    /** Periodic upkeep: staleness, reconnects, stalled handshakes, and the outbox. */
    fun tick() {
        val now = clockEpochMs()
        connectedPeers.forEach { engine.peerTracker.markSeen(it, now) }
        engine.pruneStalePeers(now)

        val wanted = engine.storage.listPendingOutboxMessages().map { it.recipientId }.toMutableSet()
        engine.selectedPeerId()?.let(wanted::add)
        wanted.forEach { maintainLink(it, now) }

        engine.processOutbox(now)
    }

    private fun maintainLink(peerId: String, now: Long) {
        if (!engine.wantsLinkTo(peerId)) return
        if (peerId in connectedPeers) {
            maintainHandshake(peerId, now)
            return
        }

        val dialingSince = dialStartedAt[peerId]
        if (coordinator.isPeerConnecting(peerId) && dialingSince != null) {
            if (now - dialingSince < DIAL_TIMEOUT_MS) return
            dialStartedAt.remove(peerId)
            coordinator.disconnectPeer(peerId)
        }

        val peer = engine.peerTracker.getPeer(peerId)?.takeIf { it.isReachable } ?: return
        if (now < (nextDialAt[peerId] ?: 0L)) return
        nextDialAt[peerId] = now + REDIAL_DELAY_MS
        dialStartedAt[peerId] = now
        runCatching { coordinator.connectToPeer(peer.toDiscoveredPeer()) }
            .onFailure { dialStartedAt.remove(peerId) }
    }

    private fun maintainHandshake(peerId: String, now: Long) {
        if (engine.activeNoiseSessionFor(peerId) != null) {
            handshakeStartedAt.remove(peerId)
            return
        }
        val startedAt = handshakeStartedAt[peerId]
        if (startedAt != null) {
            if (now - startedAt < HANDSHAKE_TIMEOUT_MS) return
            // Start over on a fresh link, which also restarts frame numbering after any lost frame.
            handshakeStartedAt.remove(peerId)
            engine.onHandshakeTimedOut(peerId)
            nextDialAt[peerId] = now + REDIAL_DELAY_MS
            coordinator.disconnectPeer(peerId)
            return
        }
        handshakeStartedAt[peerId] = now
        engine.initiateNoiseHandshake(peerId, RadioMedium.BLUETOOTH_LE)
    }

    companion object {
        const val HANDSHAKE_TIMEOUT_MS: Long = 6_000L
        const val REDIAL_DELAY_MS: Long = 4_000L
        const val DIAL_TIMEOUT_MS: Long = 30_000L
    }
}
