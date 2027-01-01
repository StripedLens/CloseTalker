package com.closetalker.core.transport

import com.closetalker.core.CoreLimits
import com.closetalker.core.discovery.RadioMedium

/**
 * Shared protocol constants used by both Android and iOS native radio drivers
 * so devices interoperate directly over BLE and local Wi-Fi without external infrastructure.
 */
object CloseTalkerProtocol {
    const val PROTOCOL_VERSION: Int = 1

    /** Magic header bytes ('C', 'T') for framed packets on L2CAP / GATT / Wi-Fi sockets. */
    const val MAGIC_BYTE_0: Byte = 0x43
    const val MAGIC_BYTE_1: Byte = 0x54

    /** Canonical 128-bit BLE Service UUID advertised and scanned by Android and iOS. */
    const val BLE_SERVICE_UUID: String = "7c8e1000-4a3b-4c5d-9e6f-102030405060"

    /** GATT characteristic for framed control/data payloads (fallback when L2CAP is unavailable). */
    const val BLE_DATA_CHARACTERISTIC_UUID: String = "7c8e1001-4a3b-4c5d-9e6f-102030405060"

    /** GATT characteristic advertising the dynamic BLE L2CAP PSM (2-byte little-endian uint16). */
    const val BLE_PSM_CHARACTERISTIC_UUID: String = "7c8e1002-4a3b-4c5d-9e6f-102030405060"

    /** Readable characteristic carrying a [PeerHello], so a phone can be listed by stable ID. */
    const val BLE_IDENTITY_CHARACTERISTIC_UUID: String = "7c8e1003-4a3b-4c5d-9e6f-102030405060"

    /** Wi-Fi Aware discovery service identifier (local peer-to-peer only). */
    const val WIFI_AWARE_SERVICE_NAME: String = "closetalker_p2p_v1"

    /** Default local TCP port for Wi-Fi Direct / Wi-Fi Aware point-to-point sockets. */
    const val DEFAULT_DIRECT_SOCKET_PORT: Int = 41235

    /** Maximum allowed single-frame payload size (64 KiB) to bound memory usage. */
    const val MAX_FRAME_PAYLOAD_BYTES: Int = CoreLimits.MAX_PAYLOAD_BYTES
}

/**
 * Active Bluetooth Low Energy physical layer mode.
 */
enum class BlePhyMode {
    LE_CODED_S8,
    LE_CODED_S2,
    LE_1M,
    UNKNOWN,
    ;

    val isExtendedRange: Boolean
        get() = this == LE_CODED_S8 || this == LE_CODED_S2
}

/**
 * Wire frame types for capability negotiation, Wi-Fi upgrade handshakes, and application data.
 */
enum class FrameType(val code: Int) {
    CAPABILITY_OFFER(1),
    CAPABILITY_ANSWER(2),
    UPGRADE_REQUEST(3),
    UPGRADE_READY(4),
    UPGRADE_COMMIT(5),
    UPGRADE_FALLBACK(6),
    DATA(7),
    HEARTBEAT(8),
    ;

    companion object {
        fun fromCode(code: Int): FrameType? = entries.firstOrNull { it.code == code }
    }
}

/**
 * Radio capability descriptor exchanged over the initial BLE link to negotiate
 * the strongest mutually supported single-hop transport.
 */
data class CapabilityDescriptor(
    val deviceId: String,
    val platform: String,
    val supportedMedia: Set<RadioMedium>,
    val supportsBleCodedPhy: Boolean = false,
    val supportsBleExtendedAdvertising: Boolean = false,
    val supportsBleL2cap: Boolean = false,
    val supportsWifiAware: Boolean = false,
    val supportsWifiDirect: Boolean = false,
    val endpointHint: String = "",
    val preferredPort: Int = CloseTalkerProtocol.DEFAULT_DIRECT_SOCKET_PORT,
) {
    init {
        require(deviceId.isNotBlank()) { "deviceId must not be blank" }
        require(platform.isNotBlank()) { "platform must not be blank" }
        require(preferredPort in 1..65535) { "preferredPort must be a valid TCP port" }
    }

    fun encode(): ByteArray {
        val mediaCsv = supportedMedia.joinToString(",") { it.name }
        val payload = listOf(
            "v=${CloseTalkerProtocol.PROTOCOL_VERSION}",
            "id=$deviceId",
            "plat=$platform",
            "media=$mediaCsv",
            "coded=${if (supportsBleCodedPhy) 1 else 0}",
            "extadv=${if (supportsBleExtendedAdvertising) 1 else 0}",
            "l2cap=${if (supportsBleL2cap) 1 else 0}",
            "aware=${if (supportsWifiAware) 1 else 0}",
            "p2p=${if (supportsWifiDirect) 1 else 0}",
            "hint=$endpointHint",
            "port=$preferredPort",
        ).joinToString(";")
        return payload.encodeToByteArray()
    }

    companion object {
        fun decode(bytes: ByteArray): CapabilityDescriptor {
            val text = bytes.decodeToString()
            val fields = mutableMapOf<String, String>()
            text.split(";").forEach { entry ->
                val idx = entry.indexOf('=')
                if (idx > 0) {
                    fields[entry.substring(0, idx)] = entry.substring(idx + 1)
                }
            }
            val deviceId = requireNotNull(fields["id"]?.takeIf { it.isNotBlank() }) {
                "Missing deviceId in CapabilityDescriptor"
            }
            val platform = fields["plat"]?.takeIf { it.isNotBlank() } ?: "unknown"
            val media = fields["media"]
                ?.split(",")
                ?.filter { it.isNotBlank() }
                ?.mapNotNull { name -> RadioMedium.entries.firstOrNull { it.name == name } }
                ?.toSet()
                ?: setOf(RadioMedium.BLUETOOTH_LE)

            return CapabilityDescriptor(
                deviceId = deviceId,
                platform = platform,
                supportedMedia = media,
                supportsBleCodedPhy = fields["coded"] == "1",
                supportsBleExtendedAdvertising = fields["extadv"] == "1",
                supportsBleL2cap = fields["l2cap"] == "1",
                supportsWifiAware = fields["aware"] == "1",
                supportsWifiDirect = fields["p2p"] == "1",
                endpointHint = fields["hint"] ?: "",
                preferredPort = fields["port"]?.toIntOrNull()?.takeIf { it in 1..65535 }
                    ?: CloseTalkerProtocol.DEFAULT_DIRECT_SOCKET_PORT,
            )
        }
    }
}

/**
 * Ordered single-hop transport frame exchanged directly between two adjacent peers.
 * Enforces `hopCount == 1` and `maxHops == 1` to strictly prohibit multi-hop relaying.
 */
data class OrderedTransportFrame(
    val frameType: FrameType,
    val sessionId: String,
    val senderId: String,
    val recipientId: String,
    val sequenceNumber: Long,
    val payload: ByteArray,
    val hopCount: Int = 1,
    val maxHops: Int = 1,
) {
    init {
        require(sessionId.isNotBlank()) { "sessionId must not be blank" }
        require(senderId.isNotBlank()) { "senderId must not be blank" }
        require(recipientId.isNotBlank()) { "recipientId must not be blank" }
        require(sequenceNumber >= 0L) { "sequenceNumber must be non-negative" }
        require(payload.size <= CloseTalkerProtocol.MAX_FRAME_PAYLOAD_BYTES) {
            "Payload exceeds maximum single-hop frame size (${CloseTalkerProtocol.MAX_FRAME_PAYLOAD_BYTES} bytes)"
        }
        require(hopCount == 1) {
            "Multi-hop mesh relaying is prohibited; hopCount must always be 1."
        }
        require(maxHops == 1) {
            "Multi-hop mesh relaying is prohibited; maxHops must always be 1."
        }
    }

    fun payloadAsUtf8(): String = payload.decodeToString()

    fun toLegacyFrame(): TransportFrame = TransportFrame(
        sessionId = sessionId,
        senderId = senderId,
        recipientId = recipientId,
        payload = payload,
        maxHops = maxHops,
    )

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is OrderedTransportFrame) return false
        return frameType == other.frameType &&
            sessionId == other.sessionId &&
            senderId == other.senderId &&
            recipientId == other.recipientId &&
            sequenceNumber == other.sequenceNumber &&
            payload.contentEquals(other.payload) &&
            hopCount == other.hopCount &&
            maxHops == other.maxHops
    }

    override fun hashCode(): Int {
        var result = frameType.hashCode()
        result = 31 * result + sessionId.hashCode()
        result = 31 * result + senderId.hashCode()
        result = 31 * result + recipientId.hashCode()
        result = 31 * result + sequenceNumber.hashCode()
        result = 31 * result + payload.contentHashCode()
        result = 31 * result + hopCount
        result = 31 * result + maxHops
        return result
    }
}

/**
 * Pure Kotlin binary wire codec for [OrderedTransportFrame].
 *
 * Wire layout (big-endian):
 * - [0..1]   Magic ('C', 'T')
 * - [2]      Protocol version (1)
 * - [3]      FrameType code
 * - [4]      hopCount (MUST be 1)
 * - [5]      maxHops (MUST be 1)
 * - [6..13]  sequenceNumber (int64)
 * - [14..15] sessionId length (uint16) + UTF-8 bytes
 * - [..]     senderId length (uint16) + UTF-8 bytes
 * - [..]     recipientId length (uint16) + UTF-8 bytes
 * - [..]     payload length (int32) + payload bytes
 */
object FrameCodec {
    private const val FIXED_HEADER_SIZE = 14

    fun encode(frame: OrderedTransportFrame): ByteArray {
        val sessionBytes = frame.sessionId.encodeToByteArray()
        val senderBytes = frame.senderId.encodeToByteArray()
        val recipientBytes = frame.recipientId.encodeToByteArray()
        require(sessionBytes.size <= 0xFFFF && senderBytes.size <= 0xFFFF && recipientBytes.size <= 0xFFFF) {
            "Frame identifier exceeds maximum encoded length"
        }

        val totalSize = FIXED_HEADER_SIZE +
            2 + sessionBytes.size +
            2 + senderBytes.size +
            2 + recipientBytes.size +
            4 + frame.payload.size

        val out = ByteArray(totalSize)
        var offset = 0
        out[offset++] = CloseTalkerProtocol.MAGIC_BYTE_0
        out[offset++] = CloseTalkerProtocol.MAGIC_BYTE_1
        out[offset++] = CloseTalkerProtocol.PROTOCOL_VERSION.toByte()
        out[offset++] = frame.frameType.code.toByte()
        out[offset++] = frame.hopCount.toByte()
        out[offset++] = frame.maxHops.toByte()

        offset = writeLong(out, offset, frame.sequenceNumber)
        offset = writeShortString(out, offset, sessionBytes)
        offset = writeShortString(out, offset, senderBytes)
        offset = writeShortString(out, offset, recipientBytes)
        offset = writeInt(out, offset, frame.payload.size)
        frame.payload.copyInto(out, offset)
        return out
    }

    fun decode(bytes: ByteArray): OrderedTransportFrame {
        require(bytes.size >= FIXED_HEADER_SIZE + 10) { "Frame buffer too short: ${bytes.size} bytes" }
        require(
            bytes[0] == CloseTalkerProtocol.MAGIC_BYTE_0 &&
                bytes[1] == CloseTalkerProtocol.MAGIC_BYTE_1,
        ) { "Invalid CloseTalker frame magic header" }

        val version = bytes[2].toInt() and 0xFF
        require(version == CloseTalkerProtocol.PROTOCOL_VERSION) {
            "Unsupported protocol version: $version"
        }

        val frameType = requireNotNull(FrameType.fromCode(bytes[3].toInt() and 0xFF)) {
            "Unknown frame type code: ${bytes[3].toInt() and 0xFF}"
        }
        val hopCount = bytes[4].toInt() and 0xFF
        val maxHops = bytes[5].toInt() and 0xFF
        require(hopCount == 1 && maxHops == 1) {
            "Rejected multi-hop frame on wire (hopCount=$hopCount, maxHops=$maxHops)"
        }

        var offset = 6
        val sequenceNumber = readLong(bytes, offset)
        offset += 8

        val (sessionId, afterSession) = readShortString(bytes, offset)
        val (senderId, afterSender) = readShortString(bytes, afterSession)
        val (recipientId, afterRecipient) = readShortString(bytes, afterSender)

        require(afterRecipient + 4 <= bytes.size) { "Truncated payload length field" }
        val payloadLen = readInt(bytes, afterRecipient)
        require(payloadLen in 0..CloseTalkerProtocol.MAX_FRAME_PAYLOAD_BYTES) {
            "Invalid payload length: $payloadLen"
        }
        val payloadStart = afterRecipient + 4
        require(payloadStart + payloadLen <= bytes.size) {
            "Truncated payload: expected $payloadLen bytes"
        }
        val payload = bytes.copyOfRange(payloadStart, payloadStart + payloadLen)

        return OrderedTransportFrame(
            frameType = frameType,
            sessionId = sessionId,
            senderId = senderId,
            recipientId = recipientId,
            sequenceNumber = sequenceNumber,
            payload = payload,
            hopCount = hopCount,
            maxHops = maxHops,
        )
    }

    /**
     * Wraps an encoded frame with a 4-byte big-endian length prefix for stream transports
     * (BLE L2CAP channels and local Wi-Fi TCP sockets).
     */
    fun encodeLengthPrefixed(frame: OrderedTransportFrame): ByteArray {
        val body = encode(frame)
        val framed = ByteArray(4 + body.size)
        writeInt(framed, 0, body.size)
        body.copyInto(framed, 4)
        return framed
    }

    private fun writeShortString(dest: ByteArray, offset: Int, bytes: ByteArray): Int {
        var pos = offset
        dest[pos++] = ((bytes.size ushr 8) and 0xFF).toByte()
        dest[pos++] = (bytes.size and 0xFF).toByte()
        bytes.copyInto(dest, pos)
        return pos + bytes.size
    }

    private fun readShortString(src: ByteArray, offset: Int): Pair<String, Int> {
        require(offset + 2 <= src.size) { "Truncated string length at offset $offset" }
        val len = ((src[offset].toInt() and 0xFF) shl 8) or (src[offset + 1].toInt() and 0xFF)
        val start = offset + 2
        require(start + len <= src.size) { "Truncated string body of length $len at offset $start" }
        return src.copyOfRange(start, start + len).decodeToString() to (start + len)
    }

    private fun writeInt(dest: ByteArray, offset: Int, value: Int): Int {
        dest[offset] = ((value ushr 24) and 0xFF).toByte()
        dest[offset + 1] = ((value ushr 16) and 0xFF).toByte()
        dest[offset + 2] = ((value ushr 8) and 0xFF).toByte()
        dest[offset + 3] = (value and 0xFF).toByte()
        return offset + 4
    }

    private fun readInt(src: ByteArray, offset: Int): Int =
        ((src[offset].toInt() and 0xFF) shl 24) or
            ((src[offset + 1].toInt() and 0xFF) shl 16) or
            ((src[offset + 2].toInt() and 0xFF) shl 8) or
            (src[offset + 3].toInt() and 0xFF)

    private fun writeLong(dest: ByteArray, offset: Int, value: Long): Int {
        for (i in 0 until 8) {
            dest[offset + i] = ((value ushr (56 - i * 8)) and 0xFFL).toByte()
        }
        return offset + 8
    }

    private fun readLong(src: ByteArray, offset: Int): Long {
        var result = 0L
        for (i in 0 until 8) {
            result = (result shl 8) or (src[offset + i].toLong() and 0xFFL)
        }
        return result
    }
}

/**
 * Tracks per-session outbound sequence numbers and guarantees ordered, deduplicated
 * inbound frame delivery even across transparent BLE <-> Wi-Fi transport handovers.
 */
class OrderedFrameTracker {
    private var nextOutboundSequence: Long = 0L
    private var nextExpectedInboundSequence: Long = 0L
    private val pendingOutOfOrder = mutableMapOf<Long, OrderedTransportFrame>()

    fun nextSequenceNumber(): Long = nextOutboundSequence++

    /**
     * Accepts an inbound frame and returns all contiguous frames ready for ordered delivery.
     * Duplicate or already-delivered sequence numbers are dropped.
     */
    fun acceptInbound(frame: OrderedTransportFrame): List<OrderedTransportFrame> {
        val seq = frame.sequenceNumber
        if (seq < nextExpectedInboundSequence) {
            return emptyList()
        }
        if (seq == nextExpectedInboundSequence) {
            val ready = mutableListOf(frame)
            nextExpectedInboundSequence += 1L
            while (pendingOutOfOrder.containsKey(nextExpectedInboundSequence)) {
                val buffered = pendingOutOfOrder.remove(nextExpectedInboundSequence)!!
                ready.add(buffered)
                nextExpectedInboundSequence += 1L
            }
            return ready
        }
        // Bounded: a peer that never fills the gap must not be able to exhaust memory.
        if (pendingOutOfOrder.size < MAX_PENDING_OUT_OF_ORDER) {
            pendingOutOfOrder[seq] = frame
        }
        return emptyList()
    }

    fun pendingOutOfOrderCount(): Int = pendingOutOfOrder.size

    companion object {
        const val MAX_PENDING_OUT_OF_ORDER: Int = 32
    }
}
