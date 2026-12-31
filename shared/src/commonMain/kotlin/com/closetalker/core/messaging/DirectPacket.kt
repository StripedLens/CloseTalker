package com.closetalker.core.messaging

import com.closetalker.core.transport.TransportFrame

enum class DirectPacketType(val wireTag: String) {
    MESSAGE("MSG"),
    DELIVERY_ACK("ACK"),
}

/**
 * Single-hop protocol packet exchanged directly between sender and recipient devices.
 * Multi-hop relaying is strictly prohibited (`maxHops` is always 1).
 */
sealed interface DirectPacket {
    val type: DirectPacketType
    val senderId: String
    val recipientId: String
    val timestampEpochMs: Long
    val maxHops: Int
}

/**
 * Framed direct text message with unique message ID, sender, recipient, timestamp, and payload.
 */
data class MessagePacket(
    val messageId: String,
    override val senderId: String,
    override val recipientId: String,
    override val timestampEpochMs: Long,
    val body: String,
    override val maxHops: Int = 1,
) : DirectPacket {
    override val type: DirectPacketType = DirectPacketType.MESSAGE

    init {
        require(messageId.isNotBlank()) { "messageId must not be blank" }
        require(senderId.isNotBlank()) { "senderId must not be blank" }
        require(recipientId.isNotBlank()) { "recipientId must not be blank" }
        require(senderId != recipientId) { "senderId and recipientId must differ" }
        require(timestampEpochMs >= 0L) { "timestampEpochMs must be non-negative" }
        require(maxHops == 1) { "Single-hop direct transfers only (maxHops must be 1)" }
    }
}

/**
 * Explicit single-hop delivery acknowledgment returned by the recipient device upon receipt.
 */
data class DeliveryAckPacket(
    val ackedMessageId: String,
    override val senderId: String,
    override val recipientId: String,
    override val timestampEpochMs: Long,
    override val maxHops: Int = 1,
) : DirectPacket {
    override val type: DirectPacketType = DirectPacketType.DELIVERY_ACK

    init {
        require(ackedMessageId.isNotBlank()) { "ackedMessageId must not be blank" }
        require(senderId.isNotBlank()) { "senderId must not be blank" }
        require(recipientId.isNotBlank()) { "recipientId must not be blank" }
        require(senderId != recipientId) { "senderId and recipientId must differ" }
        require(timestampEpochMs >= 0L) { "timestampEpochMs must be non-negative" }
        require(maxHops == 1) { "Single-hop delivery ACKs only (maxHops must be 1)" }
    }
}

/**
 * Deterministic, dependency-free length-prefixed codec converting [DirectPacket]
 * to and from single-hop [TransportFrame].
 *
 * Wire format (UTF-8):
 *   CT1|<TYPE>|<HOP>|<LEN>:<FIELD>...
 * where every string field is length-prefixed in UTF-8 characters so arbitrary message
 * content (newlines, pipes, colons, emoji) round-trips without escaping ambiguity.
 */
object DirectPacketCodec {
    private const val PROTOCOL_VERSION = "CT1"

    fun encode(sessionId: String, packet: DirectPacket): TransportFrame {
        val wire = when (packet) {
            is MessagePacket -> buildString {
                append(PROTOCOL_VERSION)
                append('|')
                append(DirectPacketType.MESSAGE.wireTag)
                append('|')
                append(packet.maxHops)
                append('|')
                appendField(packet.messageId)
                appendField(packet.senderId)
                appendField(packet.recipientId)
                appendField(packet.timestampEpochMs.toString())
                appendField(packet.body)
            }

            is DeliveryAckPacket -> buildString {
                append(PROTOCOL_VERSION)
                append('|')
                append(DirectPacketType.DELIVERY_ACK.wireTag)
                append('|')
                append(packet.maxHops)
                append('|')
                appendField(packet.ackedMessageId)
                appendField(packet.senderId)
                appendField(packet.recipientId)
                appendField(packet.timestampEpochMs.toString())
            }
        }
        return TransportFrame(
            sessionId = sessionId,
            senderId = packet.senderId,
            recipientId = packet.recipientId,
            payload = wire.encodeToByteArray(),
            maxHops = 1,
        )
    }

    fun decode(frame: TransportFrame): DirectPacket {
        require(frame.maxHops == 1) {
            "Rejected non-single-hop frame (maxHops=${frame.maxHops})"
        }
        val text = frame.payloadAsUtf8()
        val firstPipe = text.indexOf('|')
        require(firstPipe > 0) { "Malformed CloseTalker frame header" }
        val version = text.substring(0, firstPipe)
        require(version == PROTOCOL_VERSION) { "Unsupported protocol version: $version" }

        val secondPipe = text.indexOf('|', firstPipe + 1)
        require(secondPipe > firstPipe) { "Malformed CloseTalker packet type" }
        val typeTag = text.substring(firstPipe + 1, secondPipe)

        val thirdPipe = text.indexOf('|', secondPipe + 1)
        require(thirdPipe > secondPipe) { "Malformed CloseTalker hop field" }
        val hopCount = text.substring(secondPipe + 1, thirdPipe).toIntOrNull()
        require(hopCount == 1) { "Multi-hop packets are forbidden (hopCount=$hopCount)" }

        val cursor = FieldCursor(text, thirdPipe + 1)
        return when (typeTag) {
            DirectPacketType.MESSAGE.wireTag -> {
                val messageId = cursor.readField()
                val senderId = cursor.readField()
                val recipientId = cursor.readField()
                val timestamp = cursor.readField().toLongOrNull()
                    ?: throw IllegalArgumentException("Invalid message timestamp")
                val body = cursor.readField()
                require(cursor.isAtEnd()) { "Unexpected trailing bytes in MSG packet" }
                require(senderId == frame.senderId && recipientId == frame.recipientId) {
                    "Frame envelope mismatch with inner MSG headers"
                }
                MessagePacket(
                    messageId = messageId,
                    senderId = senderId,
                    recipientId = recipientId,
                    timestampEpochMs = timestamp,
                    body = body,
                    maxHops = 1,
                )
            }

            DirectPacketType.DELIVERY_ACK.wireTag -> {
                val ackedMessageId = cursor.readField()
                val senderId = cursor.readField()
                val recipientId = cursor.readField()
                val timestamp = cursor.readField().toLongOrNull()
                    ?: throw IllegalArgumentException("Invalid ACK timestamp")
                require(cursor.isAtEnd()) { "Unexpected trailing bytes in ACK packet" }
                require(senderId == frame.senderId && recipientId == frame.recipientId) {
                    "Frame envelope mismatch with inner ACK headers"
                }
                DeliveryAckPacket(
                    ackedMessageId = ackedMessageId,
                    senderId = senderId,
                    recipientId = recipientId,
                    timestampEpochMs = timestamp,
                    maxHops = 1,
                )
            }

            else -> throw IllegalArgumentException("Unknown CloseTalker packet type: $typeTag")
        }
    }

    private fun StringBuilder.appendField(value: String) {
        append(value.length)
        append(':')
        append(value)
    }

    private class FieldCursor(
        private val source: String,
        private var index: Int,
    ) {
        fun readField(): String {
            val colon = source.indexOf(':', index)
            require(colon > index) { "Malformed length-prefixed field at offset $index" }
            val length = source.substring(index, colon).toIntOrNull()
                ?: throw IllegalArgumentException("Invalid field length at offset $index")
            require(length >= 0) { "Negative field length: $length" }
            val start = colon + 1
            val end = start + length
            require(end <= source.length) { "Truncated field at offset $start" }
            index = end
            return source.substring(start, end)
        }

        fun isAtEnd(): Boolean = index == source.length
    }
}
