package com.closetalker.android

import com.closetalker.core.discovery.DiscoveredPeer
import com.closetalker.core.discovery.RadioMedium
import com.closetalker.core.identity.SqlitePeerTrustStore
import com.closetalker.core.messaging.DirectChatEngine
import com.closetalker.core.messaging.InMemoryDirectLinkBus
import com.closetalker.core.messaging.LinkBusTransportAdapter
import com.closetalker.core.messaging.OutboxRetryPolicy
import com.closetalker.core.storage.DeliveryState
import com.closetalker.core.storage.SqliteChatStorage
import com.closetalker.core.storage.SqliteDriver
import java.io.File
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * Verifies that peers, direct chat threads, messages, outbox retry state, and delivery states
 * persist across simulated app restarts in a real on-disk SQLite database with zero network calls.
 */
class SqlitePersistenceRestartTest {

    @Test
    fun restartingAppPreservesThreadsMessagesAndDeliveryStatesInSqlite() {
        val tempDir = Files.createTempDirectory("closetalker-sqlite-test").toFile()
        val dbFile = File(tempDir, "closetalker.db")
        try {
            // --- Session 1: Discover peers, send delivered + queued + failed messages ---
            val bus = InMemoryDirectLinkBus()
            val driver1 = FileBackedCliSqliteDriver(dbFile)
            val storage1 = SqliteChatStorage(driver1)
            val trust1 = SqlitePeerTrustStore(driver1)
            val policy = OutboxRetryPolicy(maxRetries = 2, baseRetryDelayMs = 500L, maxRetryDelayMs = 1_000L)
            val alice1 = DirectChatEngine(
                localDeviceId = "alice",
                localDisplayName = "Alice",
                storage = storage1,
                transports = listOf(LinkBusTransportAdapter(RadioMedium.WIFI_DIRECT, bus)),
                retryPolicy = policy,
                peerTrustStore = trust1,
            )
            val maya = DirectChatEngine(
                localDeviceId = "maya",
                localDisplayName = "Maya Lin",
                transports = listOf(LinkBusTransportAdapter(RadioMedium.WIFI_DIRECT, bus)),
            )
            bus.registerEndpoint("alice") { frame -> alice1.onIncomingFrame(frame, 10_000L, RadioMedium.WIFI_DIRECT) }
            bus.registerEndpoint("maya") { frame -> maya.onIncomingFrame(frame, 10_000L, RadioMedium.WIFI_DIRECT) }

            alice1.onPeerDiscovered(DiscoveredPeer("maya", "Maya Lin", RadioMedium.WIFI_DIRECT, -48, 9_500L))
            maya.onPeerDiscovered(DiscoveredPeer("alice", "Alice", RadioMedium.WIFI_DIRECT, -48, 9_500L))

            assertTrue(alice1.selectPeer("maya"))
            val deliveredMsg = alice1.sendMessage("Loud and clear on Wi-Fi Direct.", 10_000L)
            assertEquals(DeliveryState.DELIVERED, deliveredMsg.deliveryState)

            // Block link so the next message stays QUEUED in the SQLite outbox
            bus.setLinkBlocked("alice", "maya", blocked = true)
            val queuedMsg = alice1.sendMessage("Bringing extra batteries too.", 10_500L)
            assertEquals(DeliveryState.QUEUED, queuedMsg.deliveryState)

            // Send another message and let its retries expire to FAILED
            val failedMsg = alice1.sendMessage("Edge of range test", 11_000L)
            alice1.processOutbox(nowEpochMs = 12_000L)
            alice1.processOutbox(nowEpochMs = 14_000L)
            assertEquals(DeliveryState.FAILED, storage1.getMessage(failedMsg.messageId)!!.deliveryState)

            storage1.close()
            assertTrue(dbFile.exists() && dbFile.length() > 0L, "SQLite database file must exist on disk")

            // --- Session 2: Simulate full app restart with brand-new DirectChatEngine on same DB ---
            val driver2 = FileBackedCliSqliteDriver(dbFile)
            val storage2 = SqliteChatStorage(driver2)
            val trust2 = SqlitePeerTrustStore(driver2)
            val alice2 = DirectChatEngine(
                localDeviceId = "alice",
                localDisplayName = "Alice",
                storage = storage2,
                transports = emptyList(),
                peerTrustStore = trust2,
            )
            val pinnedMayaKey = trust2.getPinnedPublicKey("maya")
            assertNotNull(pinnedMayaKey, "Pinned Maya P-256 static key must persist across SQLite restart")
            assertTrue(
                pinnedMayaKey.contentEquals(maya.localStaticP256PublicKey()),
                "Persisted P-256 public key must match Maya's static key",
            )

            val snapBeforeDiscovery = alice2.snapshot()
            assertEquals(1, snapBeforeDiscovery.threads.size)
            val restoredThread = snapBeforeDiscovery.threads.single()
            assertEquals("Maya Lin", restoredThread.thread.peerDisplayName)
            assertFalse(restoredThread.isReachable, "Before rediscovery, peer should show as out of range")

            assertTrue(alice2.selectPeer("maya"))
            val snapAfterSelect = alice2.snapshot()
            assertTrue(snapAfterSelect.showOfflinePeerBanner, "Offline banner must appear for unreachable peer")
            assertEquals(3, snapAfterSelect.activeMessages.size)

            val restoredDelivered = storage2.getMessage(deliveredMsg.messageId)
            val restoredFailed = storage2.getMessage(failedMsg.messageId)
            assertNotNull(restoredDelivered)
            assertNotNull(restoredFailed)
            assertEquals(DeliveryState.DELIVERED, restoredDelivered.deliveryState)
            assertEquals(DeliveryState.FAILED, restoredFailed.deliveryState)
            assertEquals("Loud and clear on Wi-Fi Direct.", restoredDelivered.body)

            storage2.close()
        } finally {
            tempDir.deleteRecursively()
        }
    }

    /**
     * Test-only [SqliteDriver] backed by the real `sqlite3` binary on disk so JVM unit tests
     * verify actual SQLite DDL, indexes, ON CONFLICT upserts, and persistence without adding
     * external runtime dependencies.
     */
    private class FileBackedCliSqliteDriver(
        private val dbFile: File,
    ) : SqliteDriver {

        private val fieldSep = "\u001F"
        private val nullSentinel = "__CT_NULL__"

        override fun execute(sql: String, args: List<String?>) {
            runSqlite(bindSql(sql, args), expectRows = false)
        }

        override fun query(sql: String, args: List<String?>): List<List<String?>> {
            val output = runSqlite(bindSql(sql, args), expectRows = true)
            if (output.isBlank()) return emptyList()
            return output.lineSequence()
                .filter { it.isNotEmpty() }
                .map { line ->
                    line.split(fieldSep).map { cell ->
                        if (cell == nullSentinel) null else cell
                    }
                }
                .toList()
        }

        override fun close() = Unit

        private fun bindSql(sql: String, args: List<String?>): String {
            if (args.isEmpty()) return sql
            val sb = StringBuilder()
            var argIndex = 0
            for (ch in sql) {
                if (ch == '?' && argIndex < args.size) {
                    val value = args[argIndex++]
                    if (value == null) {
                        sb.append("NULL")
                    } else {
                        sb.append('\'').append(value.replace("'", "''")).append('\'')
                    }
                } else {
                    sb.append(ch)
                }
            }
            return sb.toString()
        }

        private fun runSqlite(statement: String, expectRows: Boolean): String {
            val cmd = buildList {
                add("sqlite3")
                add("-batch")
                add("-noheader")
                if (expectRows) {
                    add("-separator")
                    add(fieldSep)
                    add("-nullvalue")
                    add(nullSentinel)
                }
                add(dbFile.absolutePath)
            }
            val process = ProcessBuilder(cmd)
                .redirectErrorStream(true)
                .start()
            process.outputStream.bufferedWriter().use { writer ->
                writer.write(statement)
                writer.write(";\n")
            }
            val output = process.inputStream.bufferedReader().readText()
            val exitCode = process.waitFor()
            require(exitCode == 0) { "sqlite3 failed (exit=$exitCode): $output\nSQL: $statement" }
            return output
        }
    }
}
