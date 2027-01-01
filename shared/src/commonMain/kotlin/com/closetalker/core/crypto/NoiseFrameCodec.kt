package com.closetalker.core.crypto

/**
 * Binary wire framing for Noise Protocol messages inside [com.closetalker.core.transport.TransportFrame.payload].
 *
 * Wire format:
 * - Handshake XX: `[0x01][msgIndex: 1 byte][handshake bytes]`
 * - Handshake IK: `[0x02][msgIndex: 1 byte][handshake bytes]`
 * - Transport:    `[0x03][counter: 8 bytes big-endian][aead ciphertext || 16-byte GCM tag]`
 *
 * There is intentionally NO plaintext message frame type.
 */
object NoiseWireCodec {
    const val KIND_HANDSHAKE_XX: Byte = 0x01
    const val KIND_HANDSHAKE_IK: Byte = 0x02
    const val KIND_TRANSPORT: Byte = 0x03

    data class HandshakeWireMessage(
        val pattern: NoisePattern,
        val messageIndex: Int,
        val payload: ByteArray,
    )

    data class TransportWirePayload(
        val counter: ULong,
        val ciphertextAndTag: ByteArray,
    )

    fun isNoiseHandshake(payload: ByteArray): Boolean {
        if (payload.size < 2) return false
        return payload[0] == KIND_HANDSHAKE_XX || payload[0] == KIND_HANDSHAKE_IK
    }

    fun isNoiseTransport(payload: ByteArray): Boolean {
        if (payload.size < 1 + 8 + NoiseCryptoHelpers.AES_GCM_TAG_SIZE) return false
        return payload[0] == KIND_TRANSPORT
    }

    fun encodeHandshakeMessage(
        pattern: NoisePattern,
        messageIndex: Int,
        handshakeBytes: ByteArray,
    ): ByteArray {
        require(messageIndex in 0..255) { "Invalid handshake message index" }
        val out = ByteArray(2 + handshakeBytes.size)
        out[0] = when (pattern) {
            NoisePattern.XX -> KIND_HANDSHAKE_XX
            NoisePattern.IK -> KIND_HANDSHAKE_IK
        }
        out[1] = messageIndex.toByte()
        handshakeBytes.copyInto(out, 2)
        return out
    }

    fun decodeHandshakeMessage(wire: ByteArray): HandshakeWireMessage {
        if (wire.size < 2) {
            throw NoiseAuthenticationException("Malformed Noise handshake wire frame")
        }
        val pattern = when (wire[0]) {
            KIND_HANDSHAKE_XX -> NoisePattern.XX
            KIND_HANDSHAKE_IK -> NoisePattern.IK
            else -> throw NoiseAuthenticationException("Unknown Noise handshake frame kind")
        }
        val index = wire[1].toInt() and 0xff
        return HandshakeWireMessage(
            pattern = pattern,
            messageIndex = index,
            payload = wire.copyOfRange(2, wire.size),
        )
    }

    fun encodeTransportPayload(counter: ULong, ciphertextAndTag: ByteArray): ByteArray {
        val out = ByteArray(1 + 8 + ciphertextAndTag.size)
        out[0] = KIND_TRANSPORT
        val counterBytes = uLongToBigEndian(counter)
        counterBytes.copyInto(out, 1)
        ciphertextAndTag.copyInto(out, 9)
        return out
    }

    fun decodeTransportPayload(wire: ByteArray): TransportWirePayload {
        if (wire.size < 1 + 8 + NoiseCryptoHelpers.AES_GCM_TAG_SIZE) {
            throw NoiseAuthenticationException("Malformed or truncated Noise transport frame")
        }
        if (wire[0] != KIND_TRANSPORT) {
            throw NoiseAuthenticationException("Rejected non-encrypted transport frame")
        }
        var counter = 0uL
        for (i in 0 until 8) {
            counter = (counter shl 8) or (wire[1 + i].toULong() and 0xffuL)
        }
        val ct = wire.copyOfRange(9, wire.size)
        return TransportWirePayload(counter = counter, ciphertextAndTag = ct)
    }

    fun uLongToBigEndian(value: ULong): ByteArray {
        val out = ByteArray(8)
        for (i in 0 until 8) {
            out[i] = ((value shr (56 - i * 8)) and 0xffuL).toByte()
        }
        return out
    }
}
