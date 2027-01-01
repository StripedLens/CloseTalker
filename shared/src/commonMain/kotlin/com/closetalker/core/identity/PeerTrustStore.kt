package com.closetalker.core.identity

import com.closetalker.core.crypto.CryptoEncoding
import com.closetalker.core.crypto.NoiseAuthenticationException
import com.closetalker.core.crypto.P256KeyPair
import com.closetalker.core.crypto.PlatformCrypto
import com.closetalker.core.storage.SqliteDriver

/**
 * Local trust record pinning a peer's canonical 65-byte uncompressed SEC1 P-256 static public key
 * for authenticated `Noise_IK` reconnections and MITM key-change detection.
 */
data class TrustedPeerKey(
    val peerId: String,
    val staticP256PublicKey: ByteArray,
    val displayName: String,
    val verified: Boolean,
    val firstSeenEpochMs: Long,
    val lastVerifiedEpochMs: Long,
) {
    init {
        require(peerId.isNotBlank()) { "peerId must not be blank" }
        require(staticP256PublicKey.size == P256KeyPair.P256_PUBLIC_KEY_SIZE) {
            "staticP256PublicKey must be 65-byte uncompressed SEC1"
        }
    }

    val staticP256PublicKeyHex: String
        get() = CryptoEncoding.toHex(staticP256PublicKey)

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is TrustedPeerKey) return false
        return peerId == other.peerId &&
            staticP256PublicKey.contentEquals(other.staticP256PublicKey) &&
            displayName == other.displayName &&
            verified == other.verified &&
            firstSeenEpochMs == other.firstSeenEpochMs &&
            lastVerifiedEpochMs == other.lastVerifiedEpochMs
    }

    override fun hashCode(): Int {
        var result = peerId.hashCode()
        result = 31 * result + staticP256PublicKey.contentHashCode()
        result = 31 * result + displayName.hashCode()
        result = 31 * result + verified.hashCode()
        result = 31 * result + firstSeenEpochMs.hashCode()
        result = 31 * result + lastVerifiedEpochMs.hashCode()
        return result
    }
}

/**
 * Local offline peer trust store mapping known/verified peers to their pinned P-256 static public keys.
 */
interface PeerTrustStore {
    fun getTrustedPeer(peerId: String): TrustedPeerKey?
    fun getPinnedPublicKey(peerId: String): ByteArray? = getTrustedPeer(peerId)?.staticP256PublicKey?.copyOf()

    /**
     * Pins [staticP256PublicKey] for [peerId]. If a different key is already pinned for [peerId]
     * and [allowReplace] is false, throws [NoiseAuthenticationException].
     */
    fun pinPeerKey(
        peerId: String,
        staticP256PublicKey: ByteArray,
        displayName: String,
        verified: Boolean,
        nowEpochMs: Long,
        allowReplace: Boolean = false,
    ): TrustedPeerKey

    fun listTrustedPeers(): List<TrustedPeerKey>
    fun removePeer(peerId: String)
    fun clearAll()
}

/**
 * In-memory [PeerTrustStore] for offline unit tests and contract verification.
 */
class InMemoryPeerTrustStore : PeerTrustStore {
    private val records = linkedMapOf<String, TrustedPeerKey>()

    override fun getTrustedPeer(peerId: String): TrustedPeerKey? = records[peerId]?.let {
        it.copy(staticP256PublicKey = it.staticP256PublicKey.copyOf())
    }

    override fun pinPeerKey(
        peerId: String,
        staticP256PublicKey: ByteArray,
        displayName: String,
        verified: Boolean,
        nowEpochMs: Long,
        allowReplace: Boolean,
    ): TrustedPeerKey {
        if (!PlatformCrypto.validateP256PublicKey(staticP256PublicKey)) {
            throw NoiseAuthenticationException("Cannot pin invalid P-256 public key")
        }
        val existing = records[peerId]
        if (existing != null && !existing.staticP256PublicKey.contentEquals(staticP256PublicKey) && !allowReplace) {
            throw NoiseAuthenticationException("Pinned P-256 key mismatch for peer")
        }
        val updated = TrustedPeerKey(
            peerId = peerId,
            staticP256PublicKey = staticP256PublicKey.copyOf(),
            displayName = displayName.ifBlank { existing?.displayName ?: peerId },
            verified = verified || (existing?.verified == true && existing.staticP256PublicKey.contentEquals(staticP256PublicKey)),
            firstSeenEpochMs = existing?.firstSeenEpochMs ?: nowEpochMs,
            lastVerifiedEpochMs = nowEpochMs,
        )
        records[peerId] = updated
        return updated.copy(staticP256PublicKey = updated.staticP256PublicKey.copyOf())
    }

    override fun listTrustedPeers(): List<TrustedPeerKey> =
        records.values.map { it.copy(staticP256PublicKey = it.staticP256PublicKey.copyOf()) }

    override fun removePeer(peerId: String) {
        records.remove(peerId)
    }

    override fun clearAll() {
        records.clear()
    }
}

/**
 * Persistent SQLite-backed [PeerTrustStore] sharing [SqliteDriver] across Android and iOS
 * so pinned peer P-256 public keys survive app restarts for `Noise_IK` reconnections.
 */
class SqlitePeerTrustStore(
    private val driver: SqliteDriver,
) : PeerTrustStore {

    init {
        driver.execute(CREATE_TABLE_SQL)
    }

    override fun getTrustedPeer(peerId: String): TrustedPeerKey? {
        val rows = driver.query(
            sql = """
                SELECT peer_id, static_p256_pub_hex, display_name, verified,
                       first_seen_epoch_ms, last_verified_epoch_ms
                FROM peer_trust
                WHERE peer_id = ?
                LIMIT 1
            """.trimIndent(),
            args = listOf(peerId),
        )
        return rows.firstOrNull()?.toTrustedPeerKey()
    }

    override fun pinPeerKey(
        peerId: String,
        staticP256PublicKey: ByteArray,
        displayName: String,
        verified: Boolean,
        nowEpochMs: Long,
        allowReplace: Boolean,
    ): TrustedPeerKey {
        if (!PlatformCrypto.validateP256PublicKey(staticP256PublicKey)) {
            throw NoiseAuthenticationException("Cannot pin invalid P-256 public key")
        }
        val existing = getTrustedPeer(peerId)
        if (existing != null && !existing.staticP256PublicKey.contentEquals(staticP256PublicKey) && !allowReplace) {
            throw NoiseAuthenticationException("Pinned P-256 key mismatch for peer")
        }
        val resolvedVerified = verified ||
            (existing?.verified == true && existing.staticP256PublicKey.contentEquals(staticP256PublicKey))
        val firstSeen = existing?.firstSeenEpochMs ?: nowEpochMs
        val resolvedName = displayName.ifBlank { existing?.displayName ?: peerId }
        val pubHex = CryptoEncoding.toHex(staticP256PublicKey)

        driver.execute(
            sql = """
                INSERT INTO peer_trust (
                    peer_id, static_p256_pub_hex, display_name, verified,
                    first_seen_epoch_ms, last_verified_epoch_ms
                )
                VALUES (?, ?, ?, ?, ?, ?)
                ON CONFLICT(peer_id) DO UPDATE SET
                    static_p256_pub_hex = excluded.static_p256_pub_hex,
                    display_name = excluded.display_name,
                    verified = excluded.verified,
                    last_verified_epoch_ms = excluded.last_verified_epoch_ms
            """.trimIndent(),
            args = listOf(
                peerId,
                pubHex,
                resolvedName,
                if (resolvedVerified) "1" else "0",
                firstSeen.toString(),
                nowEpochMs.toString(),
            ),
        )
        return TrustedPeerKey(
            peerId = peerId,
            staticP256PublicKey = staticP256PublicKey.copyOf(),
            displayName = resolvedName,
            verified = resolvedVerified,
            firstSeenEpochMs = firstSeen,
            lastVerifiedEpochMs = nowEpochMs,
        )
    }

    override fun listTrustedPeers(): List<TrustedPeerKey> {
        val rows = driver.query(
            sql = """
                SELECT peer_id, static_p256_pub_hex, display_name, verified,
                       first_seen_epoch_ms, last_verified_epoch_ms
                FROM peer_trust
                ORDER BY last_verified_epoch_ms DESC
            """.trimIndent(),
        )
        return rows.map { it.toTrustedPeerKey() }
    }

    override fun removePeer(peerId: String) {
        driver.execute(
            sql = "DELETE FROM peer_trust WHERE peer_id = ?",
            args = listOf(peerId),
        )
    }

    override fun clearAll() {
        driver.execute("DELETE FROM peer_trust")
    }

    private fun List<String?>.toTrustedPeerKey(): TrustedPeerKey = TrustedPeerKey(
        peerId = requireNotNull(this[0]),
        staticP256PublicKey = CryptoEncoding.fromHex(requireNotNull(this[1])),
        displayName = this[2] ?: requireNotNull(this[0]),
        verified = (this[3]?.toIntOrNull() ?: 0) != 0,
        firstSeenEpochMs = requireNotNull(this[4]).toLong(),
        lastVerifiedEpochMs = requireNotNull(this[5]).toLong(),
    )

    companion object {
        val CREATE_TABLE_SQL: String = """
            CREATE TABLE IF NOT EXISTS peer_trust (
                peer_id TEXT PRIMARY KEY NOT NULL,
                static_p256_pub_hex TEXT NOT NULL,
                display_name TEXT NOT NULL,
                verified INTEGER NOT NULL DEFAULT 0,
                first_seen_epoch_ms INTEGER NOT NULL,
                last_verified_epoch_ms INTEGER NOT NULL
            )
        """.trimIndent()
    }
}
