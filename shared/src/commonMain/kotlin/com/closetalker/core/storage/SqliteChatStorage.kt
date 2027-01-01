package com.closetalker.core.storage

import com.closetalker.core.discovery.RadioMedium

/**
 * Minimal platform-neutral SQLite driver interface implemented by:
 * - Android (`android.database.sqlite.SQLiteOpenHelper`)
 * - iOS (`SQLite3` C API in Swift)
 * - JVM tests (real file-backed SQLite driver)
 *
 * All parameters are passed as bound arguments to prevent SQL injection.
 */
interface SqliteDriver {
    fun execute(sql: String, args: List<String?> = emptyList())
    fun query(sql: String, args: List<String?> = emptyList()): List<List<String?>>
    fun close()
}

/**
 * Shared local SQLite schema for CloseTalker.
 * Stores peers, direct chat threads, messages, outbox retry state, and delivery states strictly on-device.
 */
object ChatDatabaseSchema {
    const val DATABASE_NAME: String = "closetalker.db"
    const val DATABASE_VERSION: Int = 1

    val CREATE_STATEMENTS: List<String> = listOf(
        """
        CREATE TABLE IF NOT EXISTS peers (
            peer_id TEXT PRIMARY KEY NOT NULL,
            display_name TEXT NOT NULL,
            last_medium TEXT NOT NULL,
            last_signal_dbm INTEGER,
            last_seen_epoch_ms INTEGER NOT NULL
        )
        """.trimIndent(),
        """
        CREATE TABLE IF NOT EXISTS threads (
            thread_id TEXT PRIMARY KEY NOT NULL,
            peer_id TEXT NOT NULL UNIQUE,
            peer_display_name TEXT NOT NULL,
            last_medium TEXT NOT NULL,
            last_message_preview TEXT NOT NULL,
            last_message_at_epoch_ms INTEGER NOT NULL,
            unread_count INTEGER NOT NULL DEFAULT 0
        )
        """.trimIndent(),
        """
        CREATE TABLE IF NOT EXISTS messages (
            message_id TEXT PRIMARY KEY NOT NULL,
            thread_id TEXT NOT NULL,
            sender_id TEXT NOT NULL,
            recipient_id TEXT NOT NULL,
            body TEXT NOT NULL,
            timestamp_epoch_ms INTEGER NOT NULL,
            direction TEXT NOT NULL,
            delivery_state TEXT NOT NULL,
            attempt_count INTEGER NOT NULL DEFAULT 0,
            max_retries INTEGER NOT NULL DEFAULT 3,
            next_retry_at_epoch_ms INTEGER,
            last_error TEXT
        )
        """.trimIndent(),
        "CREATE INDEX IF NOT EXISTS idx_messages_thread_ts ON messages(thread_id, timestamp_epoch_ms)",
        "CREATE INDEX IF NOT EXISTS idx_messages_outbox ON messages(direction, delivery_state, next_retry_at_epoch_ms)",
        """
        CREATE TABLE IF NOT EXISTS peer_trust (
            peer_id TEXT PRIMARY KEY NOT NULL,
            static_p256_pub_hex TEXT NOT NULL,
            display_name TEXT NOT NULL,
            verified INTEGER NOT NULL DEFAULT 0,
            first_seen_epoch_ms INTEGER NOT NULL,
            last_verified_epoch_ms INTEGER NOT NULL
        )
        """.trimIndent(),
    )
}

/**
 * Shared SQLite-backed [ChatStorage] implementation using [SqliteDriver].
 */
class SqliteChatStorage(
    private val driver: SqliteDriver,
) : ChatStorage {

    init {
        ChatDatabaseSchema.CREATE_STATEMENTS.forEach { statement ->
            driver.execute(statement)
        }
    }

    override fun upsertPeer(peer: StoredPeer) {
        driver.execute(
            sql = """
                INSERT INTO peers (peer_id, display_name, last_medium, last_signal_dbm, last_seen_epoch_ms)
                VALUES (?, ?, ?, ?, ?)
                ON CONFLICT(peer_id) DO UPDATE SET
                    display_name = excluded.display_name,
                    last_medium = excluded.last_medium,
                    last_signal_dbm = excluded.last_signal_dbm,
                    last_seen_epoch_ms = excluded.last_seen_epoch_ms
            """.trimIndent(),
            args = listOf(
                peer.peerId,
                peer.displayName,
                peer.lastMedium.name,
                peer.lastSignalDbm?.toString(),
                peer.lastSeenEpochMs.toString(),
            ),
        )
    }

    override fun getPeer(peerId: String): StoredPeer? {
        val rows = driver.query(
            sql = """
                SELECT peer_id, display_name, last_medium, last_signal_dbm, last_seen_epoch_ms
                FROM peers
                WHERE peer_id = ?
                LIMIT 1
            """.trimIndent(),
            args = listOf(peerId),
        )
        return rows.firstOrNull()?.toStoredPeer()
    }

    override fun listPeers(): List<StoredPeer> {
        val rows = driver.query(
            sql = """
                SELECT peer_id, display_name, last_medium, last_signal_dbm, last_seen_epoch_ms
                FROM peers
                ORDER BY last_seen_epoch_ms DESC
            """.trimIndent(),
        )
        return rows.map { it.toStoredPeer() }
    }

    override fun upsertThread(thread: ChatThread) {
        driver.execute(
            sql = """
                INSERT INTO threads (
                    thread_id, peer_id, peer_display_name, last_medium,
                    last_message_preview, last_message_at_epoch_ms, unread_count
                )
                VALUES (?, ?, ?, ?, ?, ?, ?)
                ON CONFLICT(thread_id) DO UPDATE SET
                    peer_display_name = excluded.peer_display_name,
                    last_medium = excluded.last_medium,
                    last_message_preview = excluded.last_message_preview,
                    last_message_at_epoch_ms = excluded.last_message_at_epoch_ms,
                    unread_count = excluded.unread_count
            """.trimIndent(),
            args = listOf(
                thread.threadId,
                thread.peerId,
                thread.peerDisplayName,
                thread.lastMedium.name,
                thread.lastMessagePreview,
                thread.lastMessageAtEpochMs.toString(),
                thread.unreadCount.toString(),
            ),
        )
    }

    override fun getThread(threadId: String): ChatThread? {
        val rows = driver.query(
            sql = """
                SELECT thread_id, peer_id, peer_display_name, last_medium,
                       last_message_preview, last_message_at_epoch_ms, unread_count
                FROM threads
                WHERE thread_id = ?
                LIMIT 1
            """.trimIndent(),
            args = listOf(threadId),
        )
        return rows.firstOrNull()?.toChatThread()
    }

    override fun getThreadForPeer(peerId: String): ChatThread? {
        val rows = driver.query(
            sql = """
                SELECT thread_id, peer_id, peer_display_name, last_medium,
                       last_message_preview, last_message_at_epoch_ms, unread_count
                FROM threads
                WHERE peer_id = ?
                LIMIT 1
            """.trimIndent(),
            args = listOf(peerId),
        )
        return rows.firstOrNull()?.toChatThread()
    }

    override fun listThreads(): List<ChatThread> {
        val rows = driver.query(
            sql = """
                SELECT thread_id, peer_id, peer_display_name, last_medium,
                       last_message_preview, last_message_at_epoch_ms, unread_count
                FROM threads
                ORDER BY last_message_at_epoch_ms DESC
            """.trimIndent(),
        )
        return rows.map { it.toChatThread() }
    }

    override fun insertMessage(message: DirectMessage) {
        driver.execute(
            sql = """
                INSERT OR IGNORE INTO messages (
                    message_id, thread_id, sender_id, recipient_id, body,
                    timestamp_epoch_ms, direction, delivery_state,
                    attempt_count, max_retries, next_retry_at_epoch_ms, last_error
                )
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
            """.trimIndent(),
            args = listOf(
                message.messageId,
                message.threadId,
                message.senderId,
                message.recipientId,
                message.body,
                message.timestampEpochMs.toString(),
                message.direction.name,
                message.deliveryState.name,
                message.attemptCount.toString(),
                message.maxRetries.toString(),
                message.nextRetryAtEpochMs?.toString(),
                message.lastError,
            ),
        )
    }

    override fun getMessage(messageId: String): DirectMessage? {
        val rows = driver.query(
            sql = """
                SELECT message_id, thread_id, sender_id, recipient_id, body,
                       timestamp_epoch_ms, direction, delivery_state,
                       attempt_count, max_retries, next_retry_at_epoch_ms, last_error
                FROM messages
                WHERE message_id = ?
                LIMIT 1
            """.trimIndent(),
            args = listOf(messageId),
        )
        return rows.firstOrNull()?.toDirectMessage()
    }

    override fun listMessages(threadId: String): List<DirectMessage> {
        val rows = driver.query(
            sql = """
                SELECT message_id, thread_id, sender_id, recipient_id, body,
                       timestamp_epoch_ms, direction, delivery_state,
                       attempt_count, max_retries, next_retry_at_epoch_ms, last_error
                FROM messages
                WHERE thread_id = ?
                ORDER BY timestamp_epoch_ms ASC, message_id ASC
            """.trimIndent(),
            args = listOf(threadId),
        )
        return rows.map { it.toDirectMessage() }
    }

    override fun updateMessageDelivery(
        messageId: String,
        deliveryState: DeliveryState,
        attemptCount: Int,
        nextRetryAtEpochMs: Long?,
        lastError: String?,
    ) {
        driver.execute(
            sql = """
                UPDATE messages
                SET delivery_state = ?,
                    attempt_count = ?,
                    next_retry_at_epoch_ms = ?,
                    last_error = ?
                WHERE message_id = ?
            """.trimIndent(),
            args = listOf(
                deliveryState.name,
                attemptCount.toString(),
                nextRetryAtEpochMs?.toString(),
                lastError,
                messageId,
            ),
        )
    }

    override fun listPendingOutboxMessages(): List<DirectMessage> {
        val rows = driver.query(
            sql = """
                SELECT message_id, thread_id, sender_id, recipient_id, body,
                       timestamp_epoch_ms, direction, delivery_state,
                       attempt_count, max_retries, next_retry_at_epoch_ms, last_error
                FROM messages
                WHERE direction = ? AND delivery_state IN (?, ?)
                ORDER BY timestamp_epoch_ms ASC
            """.trimIndent(),
            args = listOf(
                MessageDirection.OUTGOING.name,
                DeliveryState.QUEUED.name,
                DeliveryState.SENT.name,
            ),
        )
        return rows.map { it.toDirectMessage() }
    }

    override fun close() {
        driver.close()
    }

    private fun List<String?>.toStoredPeer(): StoredPeer = StoredPeer(
        peerId = requireNotNull(this[0]),
        displayName = requireNotNull(this[1]),
        lastMedium = RadioMedium.valueOf(requireNotNull(this[2])),
        lastSignalDbm = this[3]?.toIntOrNull(),
        lastSeenEpochMs = requireNotNull(this[4]).toLong(),
    )

    private fun List<String?>.toChatThread(): ChatThread = ChatThread(
        threadId = requireNotNull(this[0]),
        peerId = requireNotNull(this[1]),
        peerDisplayName = requireNotNull(this[2]),
        lastMedium = RadioMedium.valueOf(requireNotNull(this[3])),
        lastMessagePreview = this[4] ?: "",
        lastMessageAtEpochMs = requireNotNull(this[5]).toLong(),
        unreadCount = this[6]?.toIntOrNull() ?: 0,
    )

    private fun List<String?>.toDirectMessage(): DirectMessage = DirectMessage(
        messageId = requireNotNull(this[0]),
        threadId = requireNotNull(this[1]),
        senderId = requireNotNull(this[2]),
        recipientId = requireNotNull(this[3]),
        body = this[4] ?: "",
        timestampEpochMs = requireNotNull(this[5]).toLong(),
        direction = MessageDirection.valueOf(requireNotNull(this[6])),
        deliveryState = DeliveryState.valueOf(requireNotNull(this[7])),
        attemptCount = this[8]?.toIntOrNull() ?: 0,
        maxRetries = this[9]?.toIntOrNull() ?: DirectMessage.DEFAULT_MAX_RETRIES,
        nextRetryAtEpochMs = this[10]?.toLongOrNull(),
        lastError = this[11],
    )
}
