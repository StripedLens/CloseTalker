package com.closetalker.core.messaging

import com.closetalker.core.discovery.AdaptiveScanPolicy
import com.closetalker.core.discovery.AdaptiveScanScheduler
import com.closetalker.core.discovery.DiscoveredPeer
import com.closetalker.core.discovery.NearbyPeerTracker
import com.closetalker.core.discovery.RadioMedium
import com.closetalker.core.discovery.TrackedPeer
import com.closetalker.core.storage.ChatStorage
import com.closetalker.core.storage.ChatThread
import com.closetalker.core.storage.DeliveryState
import com.closetalker.core.storage.DirectMessage
import com.closetalker.core.storage.InMemoryChatStorage
import com.closetalker.core.storage.MessageDirection
import com.closetalker.core.storage.StoredPeer
import com.closetalker.core.transport.RadioTransportAdapter
import com.closetalker.core.transport.TransportCapability
import com.closetalker.core.transport.TransportFrame
import com.closetalker.core.transport.TransportStatus

/**
 * Configuration for single-hop outbox retries and ACK timeouts.
 */
data class OutboxRetryPolicy(
    val maxRetries: Int = DirectMessage.DEFAULT_MAX_RETRIES,
    val baseRetryDelayMs: Long = 2_000L,
    val maxRetryDelayMs: Long = 8_000L,
) {
    init {
        require(maxRetries in 1..10) { "maxRetries must be between 1 and 10" }
        require(baseRetryDelayMs >= 100L) { "baseRetryDelayMs must be >= 100ms" }
        require(maxRetryDelayMs >= baseRetryDelayMs) { "maxRetryDelayMs must be >= baseRetryDelayMs" }
    }

    fun delayForAttempt(attemptCount: Int): Long {
        val multiplier = 1L shl (attemptCount - 1).coerceIn(0, 4)
        return (baseRetryDelayMs * multiplier).coerceAtMost(maxRetryDelayMs)
    }
}

/**
 * Outcome of processing an incoming [TransportFrame] on a device.
 */
enum class IncomingFrameOutcome {
    MESSAGE_ACCEPTED_AND_ACKED,
    DUPLICATE_MESSAGE_ACKED,
    ACK_APPLIED,
    DROPPED_NOT_FOR_LOCAL_DEVICE,
    DROPPED_INVALID_FRAME,
}

/**
 * Thread item enriched with live reachability status for the Chats screen.
 */
data class ThreadSummaryItem(
    val thread: ChatThread,
    val isReachable: Boolean,
    val signalBars: Int,
)

/**
 * Immutable UI snapshot consumed by Android Jetpack Compose and iOS SwiftUI.
 */
data class DirectChatUiSnapshot(
    val localDeviceId: String,
    val localDisplayName: String,
    val nearbyPeers: List<TrackedPeer>,
    val selectedPeerId: String?,
    val selectedPeerDisplayName: String?,
    val selectedPeerMedium: RadioMedium?,
    val selectedPeerReachable: Boolean,
    val activeMessages: List<DirectMessage>,
    val threads: List<ThreadSummaryItem>,
    val adaptiveScanIntervalMs: Long,
    val isForeground: Boolean,
    val pendingOutboxCount: Int,
) {
    val showOfflinePeerBanner: Boolean
        get() = selectedPeerId != null && !selectedPeerReachable
}

/**
 * Coordinates single-hop peer selection, framed direct messaging, explicit delivery ACKs,
 * local SQLite persistence, and capped outbox retries with zero network calls.
 */
class DirectChatEngine(
    val localDeviceId: String,
    val localDisplayName: String,
    val storage: ChatStorage = InMemoryChatStorage(),
    val peerTracker: NearbyPeerTracker = NearbyPeerTracker(),
    private val transports: List<RadioTransportAdapter> = emptyList(),
    private val retryPolicy: OutboxRetryPolicy = OutboxRetryPolicy(),
    private val scanScheduler: AdaptiveScanScheduler = AdaptiveScanScheduler(AdaptiveScanPolicy()),
) {
    private var selectedPeerId: String? = null
    private var messageSequence: Long = 0L
    private var foreground: Boolean = true
    private var droppedNonLocalCount: Int = 0

    init {
        require(localDeviceId.isNotBlank()) { "localDeviceId must not be blank" }
        require(localDisplayName.isNotBlank()) { "localDisplayName must not be blank" }
    }

    val droppedNonLocalPackets: Int
        get() = droppedNonLocalCount

    fun setForeground(isForeground: Boolean) {
        foreground = isForeground
    }

    fun onPeerDiscovered(peer: DiscoveredPeer) {
        peerTracker.onPeerDiscovered(peer)
        storage.upsertPeer(
            StoredPeer(
                peerId = peer.peerId,
                displayName = peer.displayName,
                lastMedium = peer.medium,
                lastSignalDbm = peer.signalStrengthDbm,
                lastSeenEpochMs = peer.lastSeenEpochMs,
            ),
        )
    }

    fun onPeerLost(peerId: String) {
        peerTracker.onPeerLost(peerId)
    }

    fun pruneStalePeers(nowEpochMs: Long): List<String> = peerTracker.pruneStalePeers(nowEpochMs)

    /**
     * Explicitly selects a recipient peer before opening or sending to a direct chat thread.
     * Supports selecting either a currently reachable nearby peer or a previously stored peer
     * (for resuming local conversation history when out of range).
     */
    fun selectPeer(peerId: String): Boolean {
        val tracked = peerTracker.getPeer(peerId)
        val stored = storage.getPeer(peerId)
        val thread = storage.getThreadForPeer(peerId)
        if (tracked == null && stored == null && thread == null) {
            return false
        }
        selectedPeerId = peerId
        if (thread != null && thread.unreadCount > 0) {
            storage.upsertThread(thread.copy(unreadCount = 0))
        }
        return true
    }

    fun clearSelectedPeer() {
        selectedPeerId = null
    }

    fun selectedPeerId(): String? = selectedPeerId

    /**
     * Sends a framed single-hop direct message to the explicitly selected recipient.
     * Rejects blank text or calls made without an explicit recipient selection.
     */
    fun sendMessage(body: String, nowEpochMs: Long): DirectMessage {
        val trimmed = body.trim()
        require(trimmed.isNotEmpty()) { "Message body must not be blank" }
        val recipientId = requireNotNull(selectedPeerId) {
            "Explicit recipient selection is required before sending a direct message."
        }
        require(recipientId != localDeviceId) { "Cannot send a direct message to the local device." }

        val threadId = threadIdFor(recipientId)
        val trackedPeer = peerTracker.getPeer(recipientId)
        val storedPeer = storage.getPeer(recipientId)
        val peerName = trackedPeer?.displayName ?: storedPeer?.displayName ?: recipientId
        val medium = trackedPeer?.medium ?: storedPeer?.lastMedium ?: RadioMedium.BLUETOOTH_LE

        val messageId = nextMessageId(nowEpochMs)
        val initialMessage = DirectMessage(
            messageId = messageId,
            threadId = threadId,
            senderId = localDeviceId,
            recipientId = recipientId,
            body = trimmed,
            timestampEpochMs = nowEpochMs,
            direction = MessageDirection.OUTGOING,
            deliveryState = DeliveryState.QUEUED,
            attemptCount = 0,
            maxRetries = retryPolicy.maxRetries,
            nextRetryAtEpochMs = nowEpochMs,
            lastError = null,
        )

        storage.insertMessage(initialMessage)
        storage.upsertThread(
            ChatThread(
                threadId = threadId,
                peerId = recipientId,
                peerDisplayName = peerName,
                lastMedium = medium,
                lastMessagePreview = trimmed,
                lastMessageAtEpochMs = nowEpochMs,
                unreadCount = 0,
            ),
        )

        attemptSend(initialMessage, medium, nowEpochMs)
        return requireNotNull(storage.getMessage(messageId))
    }

    /**
     * Processes queued/unacknowledged outbox messages whose retry deadline has elapsed.
     * Retries automatically while the recipient remains in direct range and caps attempts
     * at [DirectMessage.maxRetries], transitioning timed-out messages to [DeliveryState.FAILED].
     */
    fun processOutbox(nowEpochMs: Long): List<DirectMessage> {
        val updated = mutableListOf<DirectMessage>()
        for (message in storage.listPendingOutboxMessages()) {
            val dueAt = message.nextRetryAtEpochMs ?: nowEpochMs
            if (nowEpochMs < dueAt) continue

            val peerReachable = peerTracker.isPeerReachable(message.recipientId)
            if (message.attemptCount >= message.maxRetries) {
                val reason = if (peerReachable) {
                    "No delivery ACK received after ${message.maxRetries} attempts"
                } else {
                    "Peer left direct radio range"
                }
                storage.updateMessageDelivery(
                    messageId = message.messageId,
                    deliveryState = DeliveryState.FAILED,
                    attemptCount = message.attemptCount,
                    nextRetryAtEpochMs = null,
                    lastError = reason,
                )
                storage.getMessage(message.messageId)?.let(updated::add)
                continue
            }

            if (!peerReachable) {
                // Count the missed window against the retry cap so we never loop indefinitely.
                val nextAttempts = message.attemptCount + 1
                if (nextAttempts >= message.maxRetries) {
                    storage.updateMessageDelivery(
                        messageId = message.messageId,
                        deliveryState = DeliveryState.FAILED,
                        attemptCount = nextAttempts,
                        nextRetryAtEpochMs = null,
                        lastError = "Peer out of direct radio range",
                    )
                } else {
                    storage.updateMessageDelivery(
                        messageId = message.messageId,
                        deliveryState = DeliveryState.QUEUED,
                        attemptCount = nextAttempts,
                        nextRetryAtEpochMs = nowEpochMs + retryPolicy.delayForAttempt(nextAttempts),
                        lastError = "Waiting for peer to return to direct range",
                    )
                }
                storage.getMessage(message.messageId)?.let(updated::add)
                continue
            }

            val medium = peerTracker.getPeer(message.recipientId)?.medium
                ?: storage.getPeer(message.recipientId)?.lastMedium
                ?: RadioMedium.BLUETOOTH_LE
            attemptSend(message, medium, nowEpochMs)
            storage.getMessage(message.messageId)?.let(updated::add)
        }
        return updated
    }

    /**
     * Manual retry action surfaced for [DeliveryState.FAILED] messages once a peer returns.
     */
    fun retryMessage(messageId: String, nowEpochMs: Long): DirectMessage? {
        val existing = storage.getMessage(messageId) ?: return null
        if (existing.direction != MessageDirection.OUTGOING) return existing
        if (existing.deliveryState == DeliveryState.DELIVERED) return existing

        storage.updateMessageDelivery(
            messageId = messageId,
            deliveryState = DeliveryState.QUEUED,
            attemptCount = 0,
            nextRetryAtEpochMs = nowEpochMs,
            lastError = null,
        )
        val reset = requireNotNull(storage.getMessage(messageId))
        val medium = peerTracker.getPeer(reset.recipientId)?.medium
            ?: storage.getPeer(reset.recipientId)?.lastMedium
            ?: RadioMedium.BLUETOOTH_LE
        attemptSend(reset, medium, nowEpochMs)
        return storage.getMessage(messageId)
    }

    /**
     * Handles an incoming single-hop [TransportFrame] from a native radio transport.
     *
     * Guardrail: If [frame.recipientId] != [localDeviceId], the packet is dropped immediately
     * and NEVER forwarded to any other device.
     */
    fun onIncomingFrame(
        frame: TransportFrame,
        nowEpochMs: Long,
        sourceMedium: RadioMedium = RadioMedium.BLUETOOTH_LE,
        senderDisplayName: String? = null,
    ): IncomingFrameOutcome {
        if (frame.maxHops != 1) {
            return IncomingFrameOutcome.DROPPED_INVALID_FRAME
        }
        if (frame.recipientId != localDeviceId) {
            // Strict single-hop guardrail: never relay or store-and-forward for third parties.
            droppedNonLocalCount += 1
            return IncomingFrameOutcome.DROPPED_NOT_FOR_LOCAL_DEVICE
        }

        val packet = runCatching { DirectPacketCodec.decode(frame) }.getOrNull()
            ?: return IncomingFrameOutcome.DROPPED_INVALID_FRAME

        if (packet.recipientId != localDeviceId) {
            droppedNonLocalCount += 1
            return IncomingFrameOutcome.DROPPED_NOT_FOR_LOCAL_DEVICE
        }

        return when (packet) {
            is MessagePacket -> handleIncomingMessage(packet, nowEpochMs, sourceMedium, senderDisplayName)
            is DeliveryAckPacket -> handleIncomingAck(packet)
        }
    }

    fun snapshot(): DirectChatUiSnapshot {
        val rankedPeers = peerTracker.rankedPeers()
        val selectedId = selectedPeerId
        val selectedTracked = selectedId?.let { peerTracker.getPeer(it) }
        val selectedStored = selectedId?.let { storage.getPeer(it) }
        val selectedThread = selectedId?.let { storage.getThreadForPeer(it) }

        val activeMessages = if (selectedId != null) {
            storage.listMessages(threadIdFor(selectedId))
        } else {
            emptyList()
        }

        val threadItems = storage.listThreads().map { thread ->
            val livePeer = peerTracker.getPeer(thread.peerId)
            ThreadSummaryItem(
                thread = thread,
                isReachable = livePeer?.isReachable == true,
                signalBars = livePeer?.signalBars ?: 0,
            )
        }

        val scanIntervalMs = scanScheduler.nextScanIntervalMs(
            isForeground = foreground,
            discoveredPeerCount = rankedPeers.size,
            hasActiveChat = selectedId != null,
        )

        return DirectChatUiSnapshot(
            localDeviceId = localDeviceId,
            localDisplayName = localDisplayName,
            nearbyPeers = rankedPeers,
            selectedPeerId = selectedId,
            selectedPeerDisplayName = selectedTracked?.displayName
                ?: selectedStored?.displayName
                ?: selectedThread?.peerDisplayName,
            selectedPeerMedium = selectedTracked?.medium
                ?: selectedStored?.lastMedium
                ?: selectedThread?.lastMedium,
            selectedPeerReachable = selectedTracked?.isReachable == true,
            activeMessages = activeMessages,
            threads = threadItems,
            adaptiveScanIntervalMs = scanIntervalMs,
            isForeground = foreground,
            pendingOutboxCount = storage.listPendingOutboxMessages().size,
        )
    }

    private fun attemptSend(
        message: DirectMessage,
        medium: RadioMedium,
        nowEpochMs: Long,
    ) {
        val nextAttempt = message.attemptCount + 1
        val nextRetryAt = nowEpochMs + retryPolicy.delayForAttempt(nextAttempt)

        if (!peerTracker.isPeerReachable(message.recipientId)) {
            storage.updateMessageDelivery(
                messageId = message.messageId,
                deliveryState = DeliveryState.QUEUED,
                attemptCount = nextAttempt,
                nextRetryAtEpochMs = nextRetryAt,
                lastError = "Peer out of direct range",
            )
            return
        }

        val packet = MessagePacket(
            messageId = message.messageId,
            senderId = message.senderId,
            recipientId = message.recipientId,
            timestampEpochMs = message.timestampEpochMs,
            body = message.body,
            maxHops = 1,
        )
        val frame = DirectPacketCodec.encode(sessionId = message.threadId, packet = packet)
        val adapter = selectTransport(medium)
        val transmitted = adapter?.sendFrame(frame) == true

        // Guard against synchronous ACK receipt during sendFrame (e.g., loopback/in-memory tests).
        val currentAfterSend = storage.getMessage(message.messageId)
        if (currentAfterSend?.deliveryState == DeliveryState.DELIVERED) {
            storage.updateMessageDelivery(
                messageId = message.messageId,
                deliveryState = DeliveryState.DELIVERED,
                attemptCount = nextAttempt,
                nextRetryAtEpochMs = null,
                lastError = null,
            )
            return
        }

        if (transmitted) {
            storage.updateMessageDelivery(
                messageId = message.messageId,
                deliveryState = DeliveryState.SENT,
                attemptCount = nextAttempt,
                nextRetryAtEpochMs = nextRetryAt,
                lastError = null,
            )
        } else {
            storage.updateMessageDelivery(
                messageId = message.messageId,
                deliveryState = DeliveryState.QUEUED,
                attemptCount = nextAttempt,
                nextRetryAtEpochMs = nextRetryAt,
                lastError = "Direct radio link busy — retrying",
            )
        }
    }

    private fun handleIncomingMessage(
        packet: MessagePacket,
        nowEpochMs: Long,
        sourceMedium: RadioMedium,
        senderDisplayName: String?,
    ): IncomingFrameOutcome {
        val existing = storage.getMessage(packet.messageId)
        val threadId = threadIdFor(packet.senderId)
        val tracked = peerTracker.getPeer(packet.senderId)
        val stored = storage.getPeer(packet.senderId)
        val resolvedName = senderDisplayName
            ?: tracked?.displayName
            ?: stored?.displayName
            ?: packet.senderId

        if (stored == null) {
            storage.upsertPeer(
                StoredPeer(
                    peerId = packet.senderId,
                    displayName = resolvedName,
                    lastMedium = tracked?.medium ?: sourceMedium,
                    lastSignalDbm = tracked?.rawSignalDbm,
                    lastSeenEpochMs = nowEpochMs,
                ),
            )
        }

        val isDuplicate = existing != null
        if (!isDuplicate) {
            val incoming = DirectMessage(
                messageId = packet.messageId,
                threadId = threadId,
                senderId = packet.senderId,
                recipientId = packet.recipientId,
                body = packet.body,
                timestampEpochMs = packet.timestampEpochMs,
                direction = MessageDirection.INCOMING,
                deliveryState = DeliveryState.DELIVERED,
                attemptCount = 1,
                maxRetries = retryPolicy.maxRetries,
                nextRetryAtEpochMs = null,
                lastError = null,
            )
            storage.insertMessage(incoming)

            val previousThread = storage.getThread(threadId)
            val unread = if (selectedPeerId == packet.senderId) {
                0
            } else {
                (previousThread?.unreadCount ?: 0) + 1
            }
            storage.upsertThread(
                ChatThread(
                    threadId = threadId,
                    peerId = packet.senderId,
                    peerDisplayName = resolvedName,
                    lastMedium = tracked?.medium ?: sourceMedium,
                    lastMessagePreview = packet.body,
                    lastMessageAtEpochMs = packet.timestampEpochMs,
                    unreadCount = unread,
                ),
            )
        }

        // Always return an explicit single-hop delivery ACK over the direct radio link.
        val ack = DeliveryAckPacket(
            ackedMessageId = packet.messageId,
            senderId = localDeviceId,
            recipientId = packet.senderId,
            timestampEpochMs = nowEpochMs,
            maxHops = 1,
        )
        val ackFrame = DirectPacketCodec.encode(sessionId = threadId, packet = ack)
        val ackMedium = tracked?.medium ?: sourceMedium
        selectTransport(ackMedium)?.sendFrame(ackFrame)

        return if (isDuplicate) {
            IncomingFrameOutcome.DUPLICATE_MESSAGE_ACKED
        } else {
            IncomingFrameOutcome.MESSAGE_ACCEPTED_AND_ACKED
        }
    }

    private fun handleIncomingAck(packet: DeliveryAckPacket): IncomingFrameOutcome {
        val existing = storage.getMessage(packet.ackedMessageId)
            ?: return IncomingFrameOutcome.DROPPED_INVALID_FRAME
        if (existing.direction != MessageDirection.OUTGOING) {
            return IncomingFrameOutcome.DROPPED_INVALID_FRAME
        }
        if (existing.recipientId != packet.senderId) {
            return IncomingFrameOutcome.DROPPED_INVALID_FRAME
        }
        storage.updateMessageDelivery(
            messageId = existing.messageId,
            deliveryState = DeliveryState.DELIVERED,
            attemptCount = existing.attemptCount,
            nextRetryAtEpochMs = null,
            lastError = null,
        )
        return IncomingFrameOutcome.ACK_APPLIED
    }

    private fun selectTransport(preferredMedium: RadioMedium): RadioTransportAdapter? {
        return transports.firstOrNull { it.medium == preferredMedium && it.status == TransportStatus.ACTIVE }
            ?: transports.firstOrNull { it.status == TransportStatus.ACTIVE }
            ?: transports.firstOrNull { it.medium == preferredMedium }
            ?: transports.firstOrNull()
    }

    private fun nextMessageId(nowEpochMs: Long): String {
        messageSequence += 1
        return "msg-$localDeviceId-$nowEpochMs-$messageSequence"
    }

    companion object {
        fun threadIdFor(peerId: String): String = "direct-$peerId"
    }
}

/**
 * Deterministic in-memory single-hop radio link bus for offline multi-device protocol tests
 * and local simulator verification without touching any network socket.
 */
class InMemoryDirectLinkBus {
    private data class Endpoint(
        val deviceId: String,
        val onFrame: (TransportFrame) -> Unit,
    )

    private val endpoints = linkedMapOf<String, Endpoint>()
    private val blockedLinks = mutableSetOf<Pair<String, String>>()
    private val transmittedFrames = mutableListOf<TransportFrame>()

    fun registerEndpoint(deviceId: String, onFrame: (TransportFrame) -> Unit) {
        endpoints[deviceId] = Endpoint(deviceId, onFrame)
    }

    fun setLinkBlocked(fromDeviceId: String, toDeviceId: String, blocked: Boolean) {
        val key = fromDeviceId to toDeviceId
        if (blocked) blockedLinks.add(key) else blockedLinks.remove(key)
    }

    fun allTransmittedFrames(): List<TransportFrame> = transmittedFrames.toList()

    fun transmit(frame: TransportFrame): Boolean {
        if (frame.maxHops != 1) return false
        transmittedFrames.add(frame)
        if ((frame.senderId to frame.recipientId) in blockedLinks) {
            return false
        }
        val target = endpoints[frame.recipientId] ?: return false
        target.onFrame(frame)
        return true
    }

    /**
     * Simulates overhearing a radio frame on a third device (e.g. BLE advertisement/shared medium)
     * to verify that non-recipient devices drop the frame and never relay it.
     */
    fun deliverDirectlyToDevice(targetDeviceId: String, frame: TransportFrame) {
        endpoints[targetDeviceId]?.onFrame?.invoke(frame)
    }
}

/**
 * [RadioTransportAdapter] backed by [InMemoryDirectLinkBus] for offline protocol tests.
 */
class LinkBusTransportAdapter(
    override val medium: RadioMedium,
    private val bus: InMemoryDirectLinkBus,
) : RadioTransportAdapter {
    private var currentStatus: TransportStatus = TransportStatus.ACTIVE

    override val status: TransportStatus
        get() = currentStatus

    override fun capability(): TransportCapability = TransportCapability(
        medium = medium,
        supportedByHardware = true,
        permissionGranted = true,
        radioEnabled = true,
    )

    override fun start(): Boolean {
        currentStatus = TransportStatus.ACTIVE
        return true
    }

    override fun stop() {
        currentStatus = TransportStatus.PAUSED
    }

    override fun sendFrame(frame: TransportFrame): Boolean {
        if (currentStatus != TransportStatus.ACTIVE) return false
        return bus.transmit(frame)
    }
}
