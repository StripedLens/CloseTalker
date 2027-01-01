package com.closetalker.core.storage

import com.closetalker.core.discovery.RadioMedium

/**
 * Per-message single-hop delivery lifecycle state.
 */
enum class DeliveryState {
    QUEUED,
    SENT,
    DELIVERED,
    FAILED,
}

enum class MessageDirection {
    INCOMING,
    OUTGOING,
}

/**
 * Persisted peer metadata stored locally in SQLite so past conversations retain
 * display names and last-known radio transport across app restarts.
 */
data class StoredPeer(
    val peerId: String,
    val displayName: String,
    val lastMedium: RadioMedium,
    val lastSignalDbm: Int?,
    val lastSeenEpochMs: Long,
)

/**
 * Persisted 1:1 direct chat thread metadata.
 */
data class ChatThread(
    val threadId: String,
    val peerId: String,
    val peerDisplayName: String,
    val lastMedium: RadioMedium,
    val lastMessagePreview: String,
    val lastMessageAtEpochMs: Long,
    val unreadCount: Int = 0,
)

/**
 * Persisted direct message with outbox retry tracking and explicit ACK delivery state.
 */
data class DirectMessage(
    val messageId: String,
    val threadId: String,
    val senderId: String,
    val recipientId: String,
    val body: String,
    val timestampEpochMs: Long,
    val direction: MessageDirection,
    val deliveryState: DeliveryState,
    val attemptCount: Int = 0,
    val maxRetries: Int = DEFAULT_MAX_RETRIES,
    val nextRetryAtEpochMs: Long? = null,
    val lastError: String? = null,
) {
    companion object {
        const val DEFAULT_MAX_RETRIES: Int = 3
    }
}

/**
 * Platform-neutral local persistence contract for peers, direct chat threads,
 * messages, delivery states, and the local outbox.
 */
interface ChatStorage {
    fun upsertPeer(peer: StoredPeer)
    fun getPeer(peerId: String): StoredPeer?
    fun listPeers(): List<StoredPeer>

    fun upsertThread(thread: ChatThread)
    fun getThread(threadId: String): ChatThread?
    fun getThreadForPeer(peerId: String): ChatThread?
    fun listThreads(): List<ChatThread>

    fun insertMessage(message: DirectMessage)
    fun getMessage(messageId: String): DirectMessage?
    fun listMessages(threadId: String): List<DirectMessage>

    fun updateMessageDelivery(
        messageId: String,
        deliveryState: DeliveryState,
        attemptCount: Int,
        nextRetryAtEpochMs: Long?,
        lastError: String?,
    )

    fun listPendingOutboxMessages(): List<DirectMessage>

    fun close() {}
}

/**
 * Pure Kotlin in-memory implementation of [ChatStorage] for fast protocol unit tests.
 */
class InMemoryChatStorage : ChatStorage {
    private val peers = linkedMapOf<String, StoredPeer>()
    private val threads = linkedMapOf<String, ChatThread>()
    private val messages = linkedMapOf<String, DirectMessage>()

    override fun upsertPeer(peer: StoredPeer) {
        peers[peer.peerId] = peer
    }

    override fun getPeer(peerId: String): StoredPeer? = peers[peerId]

    override fun listPeers(): List<StoredPeer> =
        peers.values.sortedByDescending { it.lastSeenEpochMs }

    override fun upsertThread(thread: ChatThread) {
        threads[thread.threadId] = thread
    }

    override fun getThread(threadId: String): ChatThread? = threads[threadId]

    override fun getThreadForPeer(peerId: String): ChatThread? =
        threads.values.firstOrNull { it.peerId == peerId }

    override fun listThreads(): List<ChatThread> =
        threads.values.sortedByDescending { it.lastMessageAtEpochMs }

    override fun insertMessage(message: DirectMessage) {
        if (!messages.containsKey(message.messageId)) {
            messages[message.messageId] = message
        }
    }

    override fun getMessage(messageId: String): DirectMessage? = messages[messageId]

    override fun listMessages(threadId: String): List<DirectMessage> =
        messages.values
            .filter { it.threadId == threadId }
            .sortedWith(compareBy<DirectMessage> { it.timestampEpochMs }.thenBy { it.messageId })

    override fun updateMessageDelivery(
        messageId: String,
        deliveryState: DeliveryState,
        attemptCount: Int,
        nextRetryAtEpochMs: Long?,
        lastError: String?,
    ) {
        val existing = messages[messageId] ?: return
        messages[messageId] = existing.copy(
            deliveryState = deliveryState,
            attemptCount = attemptCount,
            nextRetryAtEpochMs = nextRetryAtEpochMs,
            lastError = lastError,
        )
    }

    override fun listPendingOutboxMessages(): List<DirectMessage> =
        messages.values
            .filter {
                it.direction == MessageDirection.OUTGOING &&
                    (it.deliveryState == DeliveryState.QUEUED || it.deliveryState == DeliveryState.SENT)
            }
            .sortedBy { it.timestampEpochMs }
}
