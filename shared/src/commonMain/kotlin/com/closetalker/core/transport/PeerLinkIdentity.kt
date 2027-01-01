package com.closetalker.core.transport

import com.closetalker.core.CoreLimits

/**
 * What a device says about itself over Bluetooth before any encrypted session exists.
 *
 * This is only a claim. It lets a phone be listed and addressed by a stable ID while its Bluetooth
 * address changes; the Noise handshake proves who is really on the other end.
 */
data class PeerHello(
    val deviceId: String,
    val displayName: String,
) {
    fun encode(): ByteArray {
        val id = deviceId.encodeToByteArray()
        val name = cleanDisplayName(displayName).encodeToByteArray()
        require(id.size in 1..CoreLimits.MAX_IDENTIFIER_LENGTH) { "deviceId has an invalid length" }
        return byteArrayOf(MAGIC_0, MAGIC_1, VERSION, id.size.toByte()) +
            id +
            byteArrayOf((name.size ushr 8).toByte(), name.size.toByte()) +
            name
    }

    companion object {
        const val MAX_ENCODED_BYTES: Int = 512
        private const val MAGIC_0: Byte = 0x43 // 'C'
        private const val MAGIC_1: Byte = 0x54 // 'T'
        private const val VERSION: Byte = 1
        private const val FALLBACK_NAME = "Nearby phone"

        /** Returns null for anything malformed; the bytes come from an untrusted device. */
        fun decode(bytes: ByteArray): PeerHello? {
            if (bytes.size !in 7..MAX_ENCODED_BYTES) return null
            if (bytes[0] != MAGIC_0 || bytes[1] != MAGIC_1 || bytes[2] != VERSION) return null
            val idLength = bytes[3].toInt() and 0xFF
            val nameLengthAt = 4 + idLength
            if (idLength == 0 || bytes.size < nameLengthAt + 2) return null
            val nameLength = ((bytes[nameLengthAt].toInt() and 0xFF) shl 8) or
                (bytes[nameLengthAt + 1].toInt() and 0xFF)
            val nameAt = nameLengthAt + 2
            if (bytes.size < nameAt + nameLength) return null

            val id = bytes.copyOfRange(4, nameLengthAt).decodeToString()
            if (runCatching { CoreLimits.requireValidIdentifier(id, "deviceId") }.isFailure) return null
            return PeerHello(
                deviceId = id,
                displayName = cleanDisplayName(bytes.copyOfRange(nameAt, nameAt + nameLength).decodeToString()),
            )
        }

        /**
         * Makes a name received from another device safe to show: no control characters, no
         * text-direction overrides that could disguise it, and a bounded length.
         */
        fun cleanDisplayName(raw: String): String {
            val cleaned = raw
                .filterNot { it.isISOControl() || it in '\u202A'..'\u202E' || it in '\u2066'..'\u2069' }
                .trim()
            var end = minOf(cleaned.length, CoreLimits.MAX_DISPLAY_NAME_LENGTH)
            if (end in 1 until cleaned.length && cleaned[end - 1].isHighSurrogate()) end -= 1
            return cleaned.substring(0, end).trim().ifEmpty { FALLBACK_NAME }
        }
    }
}

/**
 * Remembers which device is behind each Bluetooth address and when to ask an unknown address who
 * it is. Phones change address regularly, so one device can appear under several.
 */
class BleAddressBook(
    private val maxEntries: Int = CoreLimits.MAX_DISCOVERED_PEERS,
) {
    private data class Probe(val failures: Int, val retryAtMs: Long)

    private val identityByAddress = linkedMapOf<String, PeerHello>()
    private val probes = linkedMapOf<String, Probe>()

    fun identityFor(address: String): PeerHello? = identityByAddress[address]

    /** The most recently confirmed address for [deviceId]. */
    fun addressFor(deviceId: String): String? =
        identityByAddress.entries.lastOrNull { it.value.deviceId == deviceId }?.key

    fun shouldProbe(address: String, nowMs: Long): Boolean =
        address !in identityByAddress && nowMs >= (probes[address]?.retryAtMs ?: 0L)

    fun onIdentified(address: String, hello: PeerHello) {
        probes.remove(address)
        identityByAddress.remove(address)
        trim(identityByAddress)
        identityByAddress[address] = hello
    }

    fun onProbeFailed(address: String, nowMs: Long) {
        val failures = (probes.remove(address)?.failures ?: 0) + 1
        val delayMs = (BASE_RETRY_MS shl (failures - 1).coerceAtMost(4)).coerceAtMost(MAX_RETRY_MS)
        trim(probes)
        probes[address] = Probe(failures, nowMs + delayMs)
    }

    /** Forgets a mapping that no longer works, so the address is asked again. */
    fun forget(address: String) {
        identityByAddress.remove(address)
    }

    fun clear() {
        identityByAddress.clear()
        probes.clear()
    }

    private fun trim(map: MutableMap<String, *>) {
        while (map.size >= maxEntries) map.remove(map.keys.first())
    }

    private companion object {
        const val BASE_RETRY_MS = 3_000L
        const val MAX_RETRY_MS = 30_000L
    }
}

/**
 * Two people can open a chat at the same moment, producing two links between the same phones.
 * Both phones must keep the same one.
 */
object DuplicateLinkPolicy {
    const val SIMULTANEOUS_WINDOW_MS: Long = 8_000L

    /**
     * @param newLinkDialedLocally true when this device opened the new link
     * @return true to replace the existing link with the new one
     */
    fun shouldReplace(
        localDeviceId: String,
        remoteDeviceId: String,
        newLinkDialedLocally: Boolean,
        existingLinkAgeMs: Long,
    ): Boolean {
        // An older link is probably dead: the other phone would not have reconnected otherwise.
        if (existingLinkAgeMs > SIMULTANEOUS_WINDOW_MS) return true
        val localIsPreferredDialer = localDeviceId < remoteDeviceId
        return newLinkDialedLocally == localIsPreferredDialer
    }
}
