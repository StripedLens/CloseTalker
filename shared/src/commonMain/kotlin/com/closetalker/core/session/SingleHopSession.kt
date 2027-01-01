package com.closetalker.core.session

import com.closetalker.core.CoreLimits
import com.closetalker.core.crypto.CryptoEncoding
import com.closetalker.core.crypto.NoiseTransportSession
import com.closetalker.core.discovery.DiscoveredPeer
import com.closetalker.core.discovery.RadioMedium
import com.closetalker.core.secureRandomBytes

enum class SessionStatus {
    DISCONNECTED,
    CONNECTING,
    CONNECTED,
    TERMINATED,
}

/**
 * Represents a direct single-hop session between the local device and one nearby peer.
 * Multi-hop mesh relaying is strictly prohibited by contract (`hopCount` is always 1).
 *
 * Once the Noise Protocol handshake completes, [sessionId] is bound to the Noise handshake
 * hash `h` and [handshakeHashHex] records the full 32-byte transcript hash.
 */
data class SingleHopSession(
    val sessionId: String,
    val localDeviceId: String,
    val remotePeerId: String,
    val medium: RadioMedium,
    val status: SessionStatus,
    val hopCount: Int = 1,
    val handshakeHashHex: String? = null,
) {
    init {
        CoreLimits.requireValidIdentifier(sessionId, "sessionId")
        CoreLimits.requireValidIdentifier(localDeviceId, "localDeviceId")
        CoreLimits.requireValidIdentifier(remotePeerId, "remotePeerId")
        require(localDeviceId != remotePeerId) { "Cannot open a session with the local device itself" }
        require(hopCount == 1) {
            "CloseTalker strictly supports single-hop direct sessions only (hopCount must be 1)."
        }
    }
}

/**
 * Platform-neutral state machine for managing direct single-hop peer sessions.
 */
interface SessionStateMachine {
    fun activeSessions(): List<SingleHopSession>
    fun openSession(localDeviceId: String, peer: DiscoveredPeer): SingleHopSession
    fun completeNoiseHandshake(pendingSessionId: String, handshakeHash: ByteArray): SingleHopSession
    fun markConnected(sessionId: String): SingleHopSession
    fun closeSession(sessionId: String): SingleHopSession
    fun getSession(sessionId: String): SingleHopSession?
}

/**
 * Default single-hop session state machine shared across Android and iOS.
 * Generates unpredictable random pending IDs while CONNECTING, binds the final
 * [SingleHopSession.sessionId] to the Noise handshake hash `h` upon handshake completion,
 * enforces a maximum active session cap, and evicts TERMINATED sessions immediately on close.
 */
class DefaultSingleHopSessionManager(
    val maxActiveSessions: Int = CoreLimits.MAX_ACTIVE_SESSIONS,
) : SessionStateMachine {
    constructor() : this(CoreLimits.MAX_ACTIVE_SESSIONS)

    init {
        require(maxActiveSessions > 0) { "maxActiveSessions must be positive" }
    }

    private val sessions = linkedMapOf<String, SingleHopSession>()

    override fun activeSessions(): List<SingleHopSession> =
        sessions.values.filter {
            it.status == SessionStatus.CONNECTING || it.status == SessionStatus.CONNECTED
        }

    fun storedSessionCount(): Int = sessions.size

    override fun openSession(localDeviceId: String, peer: DiscoveredPeer): SingleHopSession {
        require(peer.isDirectNeighbor) {
            "Cannot open a session with a non-direct peer; multi-hop relaying is prohibited."
        }
        check(sessions.size < maxActiveSessions) {
            "Maximum active session limit ($maxActiveSessions) reached; close an existing session before opening a new one."
        }
        val pendingId = "pending-${CryptoEncoding.toHex(secureRandomBytes(16))}"
        val session = SingleHopSession(
            sessionId = pendingId,
            localDeviceId = localDeviceId,
            remotePeerId = peer.peerId,
            medium = peer.medium,
            status = SessionStatus.CONNECTING,
            hopCount = 1,
            handshakeHashHex = null,
        )
        sessions[session.sessionId] = session
        return session
    }

    override fun completeNoiseHandshake(
        pendingSessionId: String,
        handshakeHash: ByteArray,
    ): SingleHopSession {
        val existing = requireNotNull(sessions[pendingSessionId]) { "Unknown sessionId: $pendingSessionId" }
        require(existing.status == SessionStatus.CONNECTING) {
            "Session $pendingSessionId cannot complete handshake from ${existing.status}"
        }
        require(handshakeHash.size == 32) { "Noise handshake hash must be 32 bytes" }
        val boundSessionId = NoiseTransportSession.deriveSessionId(handshakeHash)
        val connected = existing.copy(
            sessionId = boundSessionId,
            status = SessionStatus.CONNECTED,
            handshakeHashHex = CryptoEncoding.toHex(handshakeHash),
        )
        sessions.remove(pendingSessionId)
        sessions[boundSessionId] = connected
        return connected
    }

    override fun markConnected(sessionId: String): SingleHopSession {
        val existing = requireNotNull(sessions[sessionId]) { "Unknown sessionId: $sessionId" }
        require(existing.status == SessionStatus.CONNECTING) {
            "Session $sessionId cannot transition to CONNECTED from ${existing.status}"
        }
        val updated = existing.copy(status = SessionStatus.CONNECTED)
        sessions[sessionId] = updated
        return updated
    }

    override fun closeSession(sessionId: String): SingleHopSession {
        val existing = requireNotNull(sessions.remove(sessionId)) { "Unknown sessionId: $sessionId" }
        return existing.copy(status = SessionStatus.TERMINATED)
    }

    override fun getSession(sessionId: String): SingleHopSession? = sessions[sessionId]
}
