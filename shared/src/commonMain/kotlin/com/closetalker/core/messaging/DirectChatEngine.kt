package com.closetalker.core.messaging

import com.closetalker.core.crypto.InMemoryNoiseKeyStorage
import com.closetalker.core.crypto.NoiseAuthenticationException
import com.closetalker.core.crypto.NoiseCryptoException
import com.closetalker.core.crypto.NoiseHandshakeState
import com.closetalker.core.crypto.NoiseIdentityKeyStorage
import com.closetalker.core.crypto.NoisePattern
import com.closetalker.core.crypto.NoiseReplayException
import com.closetalker.core.crypto.NoiseTransportSession
import com.closetalker.core.crypto.NoiseWireCodec
import com.closetalker.core.crypto.PlatformCrypto
import com.closetalker.core.discovery.AdaptiveScanPolicy
import com.closetalker.core.discovery.AdaptiveScanScheduler
import com.closetalker.core.discovery.DiscoveredPeer
import com.closetalker.core.discovery.NearbyPeerTracker
import com.closetalker.core.discovery.RadioMedium
import com.closetalker.core.discovery.TrackedPeer
import com.closetalker.core.identity.InMemoryPeerTrustStore
import com.closetalker.core.identity.PeerTrustStore
import com.closetalker.core.session.DefaultSingleHopSessionManager
import com.closetalker.core.session.SingleHopSession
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
    HANDSHAKE_IN_PROGRESS,
    HANDSHAKE_COMPLETED,
    MESSAGE_ACCEPTED_AND_ACKED,
    DUPLICATE_MESSAGE_ACKED,
    ACK_APPLIED,
    DROPPED_NOT_FOR_LOCAL_DEVICE,
    DROPPED_INVALID_FRAME,
    DROPPED_REPLAY_FRAME,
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
    val verifiedPeerIds: Set<String> = emptySet(),
    val keyChangedPeerIds: Set<String> = emptySet(),
    val selectedPeerSecured: Boolean = false,
) {
    val selectedPeerVerified: Boolean
        get() = selectedPeerId != null && selectedPeerId in verifiedPeerIds

    val selectedPeerKeyChanged: Boolean
        get() = selectedPeerId != null && selectedPeerId in keyChangedPeerIds

    val showOfflinePeerBanner: Boolean
        get() = selectedPeerId != null && !selectedPeerReachable
}

/**
 * Result of trusting a chat key read from a peer's QR code in person.
 */
enum class ScanTrustResult {
    /** The key is saved as verified. */
    VERIFIED,

    /** A different key was already verified for this person; nothing changed. */
    VERIFIED_KEY_CONFLICT,

    /** The code belongs to this device. */
    OWN_CODE,

    /** The key is not a valid P-256 public key. */
    INVALID_KEY,
}

/**
 * Coordinates single-hop peer selection, Noise Protocol end-to-end encrypted direct messaging
 * (`Noise_XX_P256_AESGCM_SHA256` on first contact, `Noise_IK_P256_AESGCM_SHA256` on reconnection
 * using pinned peer static keys), explicit encrypted delivery ACKs, local SQLite persistence,
 * and capped outbox retries with zero network calls and zero plaintext fallback.
 */
class DirectChatEngine(
    val localDeviceId: String,
    val localDisplayName: String,
    val storage: ChatStorage = InMemoryChatStorage(),
    val peerTracker: NearbyPeerTracker = NearbyPeerTracker(),
    private val transports: List<RadioTransportAdapter> = emptyList(),
    private val retryPolicy: OutboxRetryPolicy = OutboxRetryPolicy(),
    private val scanScheduler: AdaptiveScanScheduler = AdaptiveScanScheduler(AdaptiveScanPolicy()),
    val noiseKeyStorage: NoiseIdentityKeyStorage = InMemoryNoiseKeyStorage(),
    val peerTrustStore: PeerTrustStore = InMemoryPeerTrustStore(),
    val sessionManager: DefaultSingleHopSessionManager = DefaultSingleHopSessionManager(),
    private val rekeyInterval: Long = NoiseTransportSession.DEFAULT_REKEY_INTERVAL,
) {
    /**
     * Secondary constructor preserving 7-argument call compatibility for Swift/iOS tests.
     */
    constructor(
        localDeviceId: String,
        localDisplayName: String,
        storage: ChatStorage,
        peerTracker: NearbyPeerTracker,
        transports: List<RadioTransportAdapter>,
        retryPolicy: OutboxRetryPolicy,
        scanScheduler: AdaptiveScanScheduler,
    ) : this(
        localDeviceId = localDeviceId,
        localDisplayName = localDisplayName,
        storage = storage,
        peerTracker = peerTracker,
        transports = transports,
        retryPolicy = retryPolicy,
        scanScheduler = scanScheduler,
        noiseKeyStorage = InMemoryNoiseKeyStorage(),
        peerTrustStore = InMemoryPeerTrustStore(),
        sessionManager = DefaultSingleHopSessionManager(),
        rekeyInterval = NoiseTransportSession.DEFAULT_REKEY_INTERVAL,
    )

    private data class PendingHandshake(
        val pendingSessionId: String,
        val state: NoiseHandshakeState,
        val medium: RadioMedium,
    )

    private var selectedPeerId: String? = null
    private var messageSequence: Long = 0L
    private var foreground: Boolean = true
    private var droppedNonLocalCount: Int = 0
    private val pendingHandshakes = linkedMapOf<String, PendingHandshake>()
    private val activeNoiseSessions = linkedMapOf<String, NoiseTransportSession>()
    private val activeSessionRecords = linkedMapOf<String, SingleHopSession>()
    private val keyChangedPeers = mutableSetOf<String>()
    private val handshakeTimeouts = mutableMapOf<String, Int>()

    /**
     * True when links are opened and closed by [DirectChatLinkBridge]. Messages then wait for a
     * secure link without using up their delivery attempts, and a handshake that could not be
     * sent is discarded so it can be started again.
     */
    var linksAreManaged: Boolean = false

    /** Called once for each new message received, after it is saved. */
    var onMessageReceived: ((ChatThread) -> Unit)? = null

    init {
        require(localDeviceId.isNotBlank()) { "localDeviceId must not be blank" }
        require(localDisplayName.isNotBlank()) { "localDisplayName must not be blank" }
        // Ensure the local static P-256 identity keypair is ready in platform secure storage.
        noiseKeyStorage.getOrCreateStaticPublicKey()
    }

    val droppedNonLocalPackets: Int
        get() = droppedNonLocalCount

    fun localStaticP256PublicKey(): ByteArray = noiseKeyStorage.getOrCreateStaticPublicKey()

    fun activeNoiseSessionFor(peerId: String): NoiseTransportSession? =
        activeNoiseSessions[peerId]?.takeIf { !it.isClosed() }

    fun activeSingleHopSessionFor(peerId: String): SingleHopSession? =
        activeSessionRecords[peerId]

    fun setForeground(isForeground: Boolean) {
        foreground = isForeground
        // The open chat is on screen again, so whatever arrived meanwhile is now read.
        if (isForeground) selectedPeerId?.let(storage::getThreadForPeer)?.let(::markRead)
    }

    private fun markRead(thread: ChatThread) {
        if (thread.unreadCount > 0) storage.upsertThread(thread.copy(unreadCount = 0))
    }

    fun onPeerDiscovered(peer: DiscoveredPeer) {
        // A name sent over the air is unproven, so it never replaces the one from a scanned code.
        val verifiedName = peerTrustStore.getTrustedPeer(peer.peerId)?.takeIf { it.verified }?.displayName
        val displayName = verifiedName ?: peer.displayName
        peerTracker.onPeerDiscovered(peer.copy(displayName = displayName))
        storage.upsertPeer(
            StoredPeer(
                peerId = peer.peerId,
                displayName = displayName,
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
     *
     * When the peer is reachable and no Noise session is active yet, proactively initiates a
     * single-hop Noise handshake (`Noise_IK` if pinned in [peerTrustStore], else `Noise_XX`).
     */
    fun selectPeer(peerId: String): Boolean {
        val tracked = peerTracker.getPeer(peerId)
        val stored = storage.getPeer(peerId)
        val thread = storage.getThreadForPeer(peerId)
        if (tracked == null && stored == null && thread == null) {
            return false
        }
        selectedPeerId = peerId
        thread?.let(::markRead)
        if (tracked != null && tracked.isReachable && activeNoiseSessionFor(peerId) == null) {
            initiateNoiseHandshake(peerId, tracked.medium)
        }
        return true
    }

    /**
     * Saves the chat key from a QR code scanned in person and prepares a chat with its owner.
     *
     * Seeing the code in person outranks a key first learned over the air, because an impostor may
     * have connected first. A key that was itself verified in person is only replaced when the user
     * explicitly confirms with [replaceVerifiedKey].
     */
    fun trustScannedPeer(
        peerId: String,
        chatPublicKey: ByteArray,
        displayName: String,
        nowEpochMs: Long,
        replaceVerifiedKey: Boolean = false,
    ): ScanTrustResult {
        if (peerId == localDeviceId) return ScanTrustResult.OWN_CODE
        if (!PlatformCrypto.validateP256PublicKey(chatPublicKey)) return ScanTrustResult.INVALID_KEY

        val existing = peerTrustStore.getTrustedPeer(peerId)
        val keyDiffers = existing != null && !existing.staticP256PublicKey.contentEquals(chatPublicKey)
        if (keyDiffers && existing?.verified == true && !replaceVerifiedKey) {
            return ScanTrustResult.VERIFIED_KEY_CONFLICT
        }
        if (keyDiffers) {
            // Any open session was made with the key we no longer trust.
            closePeerSession(peerId)
        }
        peerTrustStore.pinPeerKey(
            peerId = peerId,
            staticP256PublicKey = chatPublicKey,
            displayName = displayName,
            verified = true,
            nowEpochMs = nowEpochMs,
            allowReplace = keyDiffers,
        )
        keyChangedPeers.remove(peerId)
        handshakeTimeouts.remove(peerId)

        val stored = storage.getPeer(peerId)
        storage.upsertPeer(
            stored?.copy(displayName = displayName) ?: StoredPeer(
                peerId = peerId,
                displayName = displayName,
                lastMedium = RadioMedium.BLUETOOTH_LE,
                lastSignalDbm = null,
                lastSeenEpochMs = 0L,
            ),
        )
        // List the person under Chats straight away so the conversation can be found again.
        if (storage.getThreadForPeer(peerId) == null) {
            storage.upsertThread(
                ChatThread(
                    threadId = threadIdFor(peerId),
                    peerId = peerId,
                    peerDisplayName = displayName,
                    lastMedium = RadioMedium.BLUETOOTH_LE,
                    lastMessagePreview = "",
                    lastMessageAtEpochMs = nowEpochMs,
                    unreadCount = 0,
                ),
            )
        }
        return ScanTrustResult.VERIFIED
    }

    /**
     * Forgets everything tied to the current keys before a new identity is created. Messages that
     * were still waiting are marked as not sent, so they never go out under the new identity
     * unless the user retries them. Chat history is kept.
     */
    fun prepareForIdentityReset() {
        closeAllSessions()
        peerTrustStore.clearAll()
        noiseKeyStorage.deleteStaticKey()
        keyChangedPeers.clear()
        handshakeTimeouts.clear()
        storage.listPendingOutboxMessages().forEach { message ->
            storage.updateMessageDelivery(
                messageId = message.messageId,
                deliveryState = DeliveryState.FAILED,
                attemptCount = message.attemptCount,
                nextRetryAtEpochMs = null,
                lastError = "Your identity was reset",
            )
        }
    }

    /** True when [peerId] is selected or still has messages waiting to be delivered. */
    fun wantsLinkTo(peerId: String): Boolean =
        peerId == selectedPeerId || storage.listPendingOutboxMessages().any { it.recipientId == peerId }

    /** Sends everything waiting for [peerId] now that a secure session is open. */
    fun flushOutbox(peerId: String, nowEpochMs: Long) {
        if (activeNoiseSessionFor(peerId) == null) return
        storage.listPendingOutboxMessages()
            .filter { it.recipientId == peerId && it.attemptCount < it.maxRetries }
            .forEach { message ->
                attemptSend(message, peerTracker.getPeer(peerId)?.medium ?: RadioMedium.BLUETOOTH_LE, nowEpochMs)
            }
    }

    fun clearSelectedPeer() {
        selectedPeerId = null
    }

    fun selectedPeerId(): String? = selectedPeerId

    /**
     * Explicitly initiates a Noise handshake (`Noise_IK` if [peerId] has a pinned P-256 public key
     * in [peerTrustStore], otherwise `Noise_XX`) over the direct single-hop link.
     */
    fun initiateNoiseHandshake(
        peerId: String,
        preferredMedium: RadioMedium? = null,
    ): Boolean {
        if (peerId == localDeviceId) return false
        if (activeNoiseSessionFor(peerId) != null) return true
        if (pendingHandshakes.containsKey(peerId)) return false

        val tracked = peerTracker.getPeer(peerId)
        val medium = preferredMedium ?: tracked?.medium ?: storage.getPeer(peerId)?.lastMedium ?: RadioMedium.BLUETOOTH_LE
        val adapter = selectTransport(medium) ?: return false

        val pinnedKey = peerTrustStore.getPinnedPublicKey(peerId)
        val pattern = if (pinnedKey != null) NoisePattern.IK else NoisePattern.XX
        val handshake = NoiseHandshakeState(
            pattern = pattern,
            isInitiator = true,
            localStaticKeys = noiseKeyStorage,
            prologue = NoiseHandshakeState.DEFAULT_SINGLE_HOP_PROLOGUE,
            remoteStaticPublicKey = pinnedKey,
            rekeyInterval = rekeyInterval,
        )

        val peerDescriptor = DiscoveredPeer(
            peerId = peerId,
            displayName = tracked?.displayName ?: storage.getPeer(peerId)?.displayName ?: peerId,
            medium = medium,
            signalStrengthDbm = tracked?.rawSignalDbm,
            lastSeenEpochMs = tracked?.lastSeenEpochMs ?: 0L,
            isDirectNeighbor = true,
        )
        val pendingSession = sessionManager.openSession(localDeviceId, peerDescriptor)
        val pending = PendingHandshake(
            pendingSessionId = pendingSession.sessionId,
            state = handshake,
            medium = medium,
        )
        pendingHandshakes[peerId] = pending

        val msg1 = handshake.writeMessage()
        val frame = TransportFrame(
            sessionId = pendingSession.sessionId,
            senderId = localDeviceId,
            recipientId = peerId,
            payload = NoiseWireCodec.encodeHandshakeMessage(pattern, messageIndex = 0, handshakeBytes = msg1.bytes),
            maxHops = 1,
        )
        val sent = adapter.sendFrame(frame)
        if (!sent && linksAreManaged) {
            closePeerSession(peerId)
        }
        return sent
    }

    /**
     * Records that [peerId] did not complete a handshake in time and discards it.
     *
     * Someone who lacks the private key for a saved identity never finishes, so repeated timeouts
     * with a saved key are shown to the user as "couldn't confirm this is them".
     */
    fun onHandshakeTimedOut(peerId: String) {
        closePeerSession(peerId)
        if (peerTrustStore.getPinnedPublicKey(peerId) == null) return
        val timeouts = (handshakeTimeouts[peerId] ?: 0) + 1
        handshakeTimeouts[peerId] = timeouts
        if (timeouts >= UNCONFIRMED_AFTER_TIMEOUTS) keyChangedPeers.add(peerId)
    }

    /**
     * Closes and zeroizes the active Noise session and any in-flight handshake with [peerId].
     */
    fun closePeerSession(peerId: String) {
        pendingHandshakes.remove(peerId)?.let { pending ->
            pending.state.zeroize()
            runCatching { sessionManager.closeSession(pending.pendingSessionId) }
        }
        activeNoiseSessions.remove(peerId)?.close()
        activeSessionRecords.remove(peerId)?.let { rec ->
            runCatching { sessionManager.closeSession(rec.sessionId) }
        }
    }

    /**
     * Closes and zeroizes all active Noise sessions and pending handshakes.
     */
    fun closeAllSessions() {
        val peerIds = (pendingHandshakes.keys + activeNoiseSessions.keys).toList()
        peerIds.forEach { closePeerSession(it) }
    }

    /**
     * Sends a Noise-encrypted single-hop direct message to the explicitly selected recipient.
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
            if (linksAreManaged && (!peerReachable || activeNoiseSessionFor(message.recipientId) == null)) {
                // Still waiting for the person to come back into range or for the secure link.
                continue
            }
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
     * Guardrails:
     * - Rejects non-single-hop frames (`maxHops != 1`).
     * - If `frame.recipientId != localDeviceId`, drops immediately and NEVER relays.
     * - Only Noise handshake (`0x01`/`0x02`) and Noise authenticated transport (`0x03`) frames
     *   are accepted; plaintext or unauthenticated frames are rejected immediately.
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
            droppedNonLocalCount += 1
            return IncomingFrameOutcome.DROPPED_NOT_FOR_LOCAL_DEVICE
        }

        if (NoiseWireCodec.isNoiseHandshake(frame.payload)) {
            return handleIncomingHandshakeFrame(frame, nowEpochMs, sourceMedium, senderDisplayName)
        }

        if (!NoiseWireCodec.isNoiseTransport(frame.payload)) {
            // Strictly reject plaintext or malformed frames (no plaintext fallback).
            return IncomingFrameOutcome.DROPPED_INVALID_FRAME
        }

        val session = activeNoiseSessionFor(frame.senderId)
            ?: return IncomingFrameOutcome.DROPPED_INVALID_FRAME

        val plaintextPayload = try {
            session.decryptFrame(frame)
        } catch (_: NoiseReplayException) {
            return IncomingFrameOutcome.DROPPED_REPLAY_FRAME
        } catch (_: NoiseCryptoException) {
            return IncomingFrameOutcome.DROPPED_INVALID_FRAME
        }

        val decryptedFrame = TransportFrame(
            sessionId = frame.sessionId,
            senderId = frame.senderId,
            recipientId = frame.recipientId,
            payload = plaintextPayload,
            maxHops = 1,
        )
        val packet = runCatching { DirectPacketCodec.decode(decryptedFrame) }.getOrNull()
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
            verifiedPeerIds = peerTrustStore.listTrustedPeers().filter { it.verified }.map { it.peerId }.toSet(),
            keyChangedPeerIds = keyChangedPeers.toSet(),
            selectedPeerSecured = selectedId != null && activeNoiseSessionFor(selectedId) != null,
        )
    }

    private fun handleIncomingHandshakeFrame(
        frame: TransportFrame,
        nowEpochMs: Long,
        sourceMedium: RadioMedium,
        senderDisplayName: String?,
    ): IncomingFrameOutcome {
        val wireMsg = runCatching { NoiseWireCodec.decodeHandshakeMessage(frame.payload) }.getOrNull()
            ?: return IncomingFrameOutcome.DROPPED_INVALID_FRAME

        val peerId = frame.senderId
        var pending = pendingHandshakes[peerId]

        // New responder handshake upon receiving message 0
        if (wireMsg.messageIndex == 0) {
            if (pending != null) {
                if (pending.state.isInitiator && localDeviceId < peerId) {
                    // Deterministic glare tie-breaker: lexicographically smaller deviceId stays initiator.
                    return IncomingFrameOutcome.HANDSHAKE_IN_PROGRESS
                }
                // Replace either a glare-losing initiator handshake or a stalled responder handshake.
                pending.state.zeroize()
                runCatching { sessionManager.closeSession(pending.pendingSessionId) }
                pendingHandshakes.remove(peerId)
            }

            val tracked = peerTracker.getPeer(peerId)
            val peerDescriptor = DiscoveredPeer(
                peerId = peerId,
                displayName = senderDisplayName ?: tracked?.displayName ?: storage.getPeer(peerId)?.displayName ?: peerId,
                medium = tracked?.medium ?: sourceMedium,
                signalStrengthDbm = tracked?.rawSignalDbm,
                lastSeenEpochMs = nowEpochMs,
                isDirectNeighbor = true,
            )
            val opened = sessionManager.openSession(localDeviceId, peerDescriptor)
            val responderState = NoiseHandshakeState(
                pattern = wireMsg.pattern,
                isInitiator = false,
                localStaticKeys = noiseKeyStorage,
                prologue = NoiseHandshakeState.DEFAULT_SINGLE_HOP_PROLOGUE,
                remoteStaticPublicKey = null,
                rekeyInterval = rekeyInterval,
            )
            pending = PendingHandshake(
                pendingSessionId = opened.sessionId,
                state = responderState,
                medium = tracked?.medium ?: sourceMedium,
            )
            pendingHandshakes[peerId] = pending
        }

        val currentPending = pending ?: return IncomingFrameOutcome.DROPPED_INVALID_FRAME
        if (currentPending.state.pattern != wireMsg.pattern ||
            currentPending.state.currentMessageIndex() != wireMsg.messageIndex
        ) {
            return IncomingFrameOutcome.DROPPED_INVALID_FRAME
        }

        val readResult = try {
            currentPending.state.readMessage(wireMsg.payload)
        } catch (_: NoiseCryptoException) {
            currentPending.state.zeroize()
            pendingHandshakes.remove(peerId)
            runCatching { sessionManager.closeSession(currentPending.pendingSessionId) }
            return IncomingFrameOutcome.DROPPED_INVALID_FRAME
        }

        if (readResult.isComplete) {
            val transport = requireNotNull(readResult.transportSession)
            return if (finalizePeerSession(peerId, currentPending, transport, nowEpochMs, senderDisplayName)) {
                IncomingFrameOutcome.HANDSHAKE_COMPLETED
            } else {
                IncomingFrameOutcome.DROPPED_INVALID_FRAME
            }
        }

        // Send our next handshake response message
        val replyIndex = currentPending.state.currentMessageIndex()
        val writeResult = try {
            currentPending.state.writeMessage()
        } catch (_: NoiseCryptoException) {
            currentPending.state.zeroize()
            pendingHandshakes.remove(peerId)
            runCatching { sessionManager.closeSession(currentPending.pendingSessionId) }
            return IncomingFrameOutcome.DROPPED_INVALID_FRAME
        }

        val replySessionId = writeResult.transportSession?.sessionId ?: currentPending.pendingSessionId
        if (writeResult.isComplete) {
            val transport = requireNotNull(writeResult.transportSession)
            if (!finalizePeerSession(peerId, currentPending, transport, nowEpochMs, senderDisplayName)) {
                return IncomingFrameOutcome.DROPPED_INVALID_FRAME
            }
        }

        val replyFrame = TransportFrame(
            sessionId = replySessionId,
            senderId = localDeviceId,
            recipientId = peerId,
            payload = NoiseWireCodec.encodeHandshakeMessage(
                pattern = currentPending.state.pattern,
                messageIndex = replyIndex,
                handshakeBytes = writeResult.bytes,
            ),
            maxHops = 1,
        )
        selectTransport(currentPending.medium)?.sendFrame(replyFrame)

        return if (writeResult.isComplete) {
            IncomingFrameOutcome.HANDSHAKE_COMPLETED
        } else {
            IncomingFrameOutcome.HANDSHAKE_IN_PROGRESS
        }
    }

    private fun finalizePeerSession(
        peerId: String,
        pending: PendingHandshake,
        transport: NoiseTransportSession,
        nowEpochMs: Long,
        senderDisplayName: String?,
    ): Boolean {
        val remoteStaticKey = transport.getRemoteStaticPublicKey()
        val displayName = senderDisplayName
            ?: peerTracker.getPeer(peerId)?.displayName
            ?: storage.getPeer(peerId)?.displayName
            ?: peerId

        // Pin or verify the peer's static P-256 public key in the local trust store.
        try {
            peerTrustStore.pinPeerKey(
                peerId = peerId,
                staticP256PublicKey = remoteStaticKey,
                displayName = displayName,
                verified = false,
                nowEpochMs = nowEpochMs,
            )
        } catch (_: NoiseAuthenticationException) {
            keyChangedPeers.add(peerId)
            transport.close()
            pending.state.zeroize()
            pendingHandshakes.remove(peerId)
            runCatching { sessionManager.closeSession(pending.pendingSessionId) }
            return false
        }

        val connectedSession = sessionManager.completeNoiseHandshake(
            pendingSessionId = pending.pendingSessionId,
            handshakeHash = transport.getHandshakeHash(),
        )
        pendingHandshakes.remove(peerId)
        keyChangedPeers.remove(peerId)
        handshakeTimeouts.remove(peerId)
        activeNoiseSessions.remove(peerId)?.close()
        activeNoiseSessions[peerId] = transport
        activeSessionRecords[peerId] = connectedSession
        return true
    }

    private fun attemptSend(
        message: DirectMessage,
        medium: RadioMedium,
        nowEpochMs: Long,
    ) {
        val nextAttempt = message.attemptCount + 1
        val nextRetryAt = nowEpochMs + retryPolicy.delayForAttempt(nextAttempt)

        if (linksAreManaged && activeNoiseSessionFor(message.recipientId) == null) {
            // The bridge opens the link and then calls flushOutbox; waiting is not a failed attempt.
            if (peerTracker.isPeerReachable(message.recipientId) &&
                !pendingHandshakes.containsKey(message.recipientId)
            ) {
                initiateNoiseHandshake(message.recipientId, medium)
            }
            if (activeNoiseSessionFor(message.recipientId) == null) return
        }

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

        // Ensure an established Noise E2EE session exists before sending any message payload.
        var noiseSession = activeNoiseSessionFor(message.recipientId)
        if (noiseSession == null) {
            if (!pendingHandshakes.containsKey(message.recipientId)) {
                initiateNoiseHandshake(message.recipientId, medium)
            }
            noiseSession = activeNoiseSessionFor(message.recipientId)
        }

        if (noiseSession == null) {
            storage.updateMessageDelivery(
                messageId = message.messageId,
                deliveryState = DeliveryState.QUEUED,
                attemptCount = nextAttempt,
                nextRetryAtEpochMs = nextRetryAt,
                lastError = "Establishing Noise E2EE session — retrying",
            )
            return
        }

        val packet = MessagePacket(
            messageId = message.messageId,
            senderId = localDeviceId,
            recipientId = message.recipientId,
            timestampEpochMs = message.timestampEpochMs,
            body = message.body,
            maxHops = 1,
        )
        val innerFrame = DirectPacketCodec.encode(sessionId = noiseSession.sessionId, packet = packet)
        val encryptedFrame = noiseSession.encryptFrame(
            senderId = localDeviceId,
            recipientId = message.recipientId,
            plaintext = innerFrame.payload,
            maxHops = 1,
        )
        val adapter = selectTransport(medium)
        val transmitted = adapter?.sendFrame(encryptedFrame) == true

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
            val unread = if (foreground && selectedPeerId == packet.senderId) {
                0
            } else {
                (previousThread?.unreadCount ?: 0) + 1
            }
            val thread = ChatThread(
                threadId = threadId,
                peerId = packet.senderId,
                peerDisplayName = resolvedName,
                lastMedium = tracked?.medium ?: sourceMedium,
                lastMessagePreview = packet.body,
                lastMessageAtEpochMs = packet.timestampEpochMs,
                unreadCount = unread,
            )
            storage.upsertThread(thread)
            onMessageReceived?.invoke(thread)
        }

        // Always return an explicit encrypted single-hop delivery ACK over the Noise session.
        val noiseSession = activeNoiseSessionFor(packet.senderId)
        if (noiseSession != null) {
            val ack = DeliveryAckPacket(
                ackedMessageId = packet.messageId,
                senderId = localDeviceId,
                recipientId = packet.senderId,
                timestampEpochMs = nowEpochMs,
                maxHops = 1,
            )
            val innerAck = DirectPacketCodec.encode(sessionId = noiseSession.sessionId, packet = ack)
            val encryptedAck = noiseSession.encryptFrame(
                senderId = localDeviceId,
                recipientId = packet.senderId,
                plaintext = innerAck.payload,
                maxHops = 1,
            )
            val ackMedium = tracked?.medium ?: sourceMedium
            selectTransport(ackMedium)?.sendFrame(encryptedAck)
        }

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
        private const val UNCONFIRMED_AFTER_TIMEOUTS = 2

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
