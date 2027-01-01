package com.closetalker.core.transport

import com.closetalker.core.CoreLimits
import com.closetalker.core.discovery.RadioMedium

/**
 * Describes hardware, permission, and runtime availability for a single local radio medium.
 */
data class TransportCapability(
    val medium: RadioMedium,
    val supportedByHardware: Boolean,
    val permissionGranted: Boolean,
    val radioEnabled: Boolean,
) {
    val isReady: Boolean
        get() = supportedByHardware && permissionGranted && radioEnabled
}

/**
 * A single-hop payload frame exchanged directly between two adjacent peers.
 */
data class TransportFrame(
    val sessionId: String,
    val senderId: String,
    val recipientId: String,
    val payload: ByteArray,
    val maxHops: Int = 1,
) {
    init {
        CoreLimits.requireValidIdentifier(sessionId, "sessionId")
        CoreLimits.requireValidIdentifier(senderId, "senderId")
        CoreLimits.requireValidIdentifier(recipientId, "recipientId")
        require(payload.size <= CoreLimits.MAX_PAYLOAD_BYTES) {
            "payload size (${payload.size} bytes) exceeds maximum of ${CoreLimits.MAX_PAYLOAD_BYTES} bytes"
        }
        require(maxHops == 1) {
            "Multi-hop mesh relaying is prohibited; maxHops must always be 1."
        }
    }

    fun payloadAsUtf8(): String = payload.decodeToString(throwOnInvalidSequence = true)

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is TransportFrame) return false
        return sessionId == other.sessionId &&
            senderId == other.senderId &&
            recipientId == other.recipientId &&
            payload.contentEquals(other.payload) &&
            maxHops == other.maxHops
    }

    override fun hashCode(): Int {
        var result = sessionId.hashCode()
        result = 31 * result + senderId.hashCode()
        result = 31 * result + recipientId.hashCode()
        result = 31 * result + payload.contentHashCode()
        result = 31 * result + maxHops
        return result
    }

    companion object {
        fun fromUtf8(
            sessionId: String,
            senderId: String,
            recipientId: String,
            text: String,
        ): TransportFrame = TransportFrame(
            sessionId = sessionId,
            senderId = senderId,
            recipientId = recipientId,
            payload = text.encodeToByteArray(),
            maxHops = 1,
        )
    }
}

enum class TransportStatus {
    UNINITIALIZED,
    READY,
    ACTIVE,
    PAUSED,
    ERROR,
}

/**
 * Platform-neutral radio transport adapter contract implemented in Kotlin on Android
 * and in Swift on iOS for Bluetooth LE, Wi-Fi Direct, Wi-Fi Aware, or Local Wi-Fi.
 */
interface RadioTransportAdapter {
    val medium: RadioMedium
    val status: TransportStatus
    fun capability(): TransportCapability
    fun start(): Boolean
    fun stop()
    fun sendFrame(frame: TransportFrame): Boolean
}

/**
 * Offline stub transport adapter for foundation verification and native shell bootstrapping.
 */
class StubRadioTransportAdapter(
    override val medium: RadioMedium,
    private val supportedByHardware: Boolean = true,
    private var permissionGranted: Boolean = false,
    private var radioEnabled: Boolean = true,
) : RadioTransportAdapter {
    private var currentStatus: TransportStatus = TransportStatus.READY
    private val sentFrames = mutableListOf<TransportFrame>()

    override val status: TransportStatus
        get() = currentStatus

    override fun capability(): TransportCapability = TransportCapability(
        medium = medium,
        supportedByHardware = supportedByHardware,
        permissionGranted = permissionGranted,
        radioEnabled = radioEnabled,
    )

    fun updatePermissions(granted: Boolean) {
        permissionGranted = granted
    }

    override fun start(): Boolean {
        if (!supportedByHardware) {
            currentStatus = TransportStatus.ERROR
            return false
        }
        currentStatus = TransportStatus.ACTIVE
        return true
    }

    override fun stop() {
        currentStatus = TransportStatus.PAUSED
    }

    override fun sendFrame(frame: TransportFrame): Boolean {
        if (currentStatus != TransportStatus.ACTIVE) return false
        sentFrames.add(frame)
        return true
    }

    fun recordedFrames(): List<TransportFrame> = sentFrames.toList()
}
