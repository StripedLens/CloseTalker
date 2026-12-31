package com.closetalker.core.session

import com.closetalker.core.discovery.DiscoveredPeer
import com.closetalker.core.discovery.RadioMedium

enum class SessionStatus {
    DISCONNECTED,
    CONNECTING,
    CONNECTED,
    TERMINATED,
}

/**
 * Represents a direct single-hop session between the local device and one nearby peer.
 * Multi-hop mesh relaying is strictly prohibited by contract (`hopCount` is always 1).
 */
data class SingleHopSession(
    val sessionId: String,
    val localDeviceId: String,
    val remotePeerId: String,
    val medium: RadioMedium,
    val status: SessionStatus,
    val hopCount: Int = 1,
) {
    init {
        require(sessionId.isNotBlank()) { "sessionId must not be blank" }
        require(localDeviceId.isNotBlank()) { "localDeviceId must not be blank" }
        require(remotePeerId.isNotBlank()) { "remotePeerId must not be blank" }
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
    fun markConnected(sessionId: String): SingleHopSession
    fun closeSession(sessionId: String): SingleHopSession
    fun getSession(sessionId: String): SingleHopSession?
}

/**
 * Default single-hop session state machine shared across Android and iOS.
 */
class DefaultSingleHopSessionManager : SessionStateMachine {
    private val sessions = linkedMapOf<String, SingleHopSession>()
    private var sequence = 0

    override fun activeSessions(): List<SingleHopSession> =
        sessions.values.filter {
            it.status == SessionStatus.CONNECTING || it.status == SessionStatus.CONNECTED
        }

    override fun openSession(localDeviceId: String, peer: DiscoveredPeer): SingleHopSession {
        require(peer.isDirectNeighbor) {
            "Cannot open a session with a non-direct peer; multi-hop relaying is prohibited."
        }
        sequence += 1
        val session = SingleHopSession(
            sessionId = "session-$sequence-${peer.peerId}",
            localDeviceId = localDeviceId,
            remotePeerId = peer.peerId,
            medium = peer.medium,
            status = SessionStatus.CONNECTING,
            hopCount = 1,
        )
        sessions[session.sessionId] = session
        return session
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
        val existing = requireNotNull(sessions[sessionId]) { "Unknown sessionId: $sessionId" }
        val updated = existing.copy(status = SessionStatus.TERMINATED)
        sessions[sessionId] = updated
        return updated
    }

    override fun getSession(sessionId: String): SingleHopSession? = sessions[sessionId]
}
