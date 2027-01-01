package com.closetalker.core.identity

import com.closetalker.core.crypto.CryptoEncoding
import com.closetalker.core.crypto.Ed25519
import com.closetalker.core.crypto.Sha256
import com.closetalker.core.crypto.X25519
import com.closetalker.core.transport.PeerHello

/**
 * Parsed representation of a peer's offline verification QR payload.
 */
data class PeerVerificationPayload(
    val peerCode: String,
    val ed25519PublicKey: ByteArray,
    val x25519PublicKey: ByteArray,
    val displayName: String,
    val isCodeVerified: Boolean,
    /** Uncompressed P-256 key that secures chats; null in codes made by older versions. */
    val chatPublicKey: ByteArray? = null,
) {
    /** The ID this person's phone uses nearby, derived from the keys in the code. */
    val deviceId: String
        get() = DevicePublicKeys(ed25519PublicKey, x25519PublicKey, hardwareBacked = false).deviceId

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is PeerVerificationPayload) return false
        return peerCode == other.peerCode &&
            ed25519PublicKey.contentEquals(other.ed25519PublicKey) &&
            x25519PublicKey.contentEquals(other.x25519PublicKey) &&
            displayName == other.displayName &&
            isCodeVerified == other.isCodeVerified &&
            chatPublicKey.contentEquals(other.chatPublicKey)
    }

    override fun hashCode(): Int {
        var result = peerCode.hashCode()
        result = 31 * result + ed25519PublicKey.contentHashCode()
        result = 31 * result + x25519PublicKey.contentHashCode()
        result = 31 * result + displayName.hashCode()
        result = 31 * result + isCodeVerified.hashCode()
        result = 31 * result + chatPublicKey.contentHashCode()
        return result
    }
}

/**
 * Deterministic short peer code and offline QR payload codec.
 * Operates completely offline with zero network calls.
 */
object PeerIdentityCodec {
    private const val QR_SCHEME_PREFIX = "closetalker://v1/peer?"
    private const val MAX_RAW_PAYLOAD_LENGTH = 1_024
    private const val CHAT_KEY_SIZE_BYTES = 65
    private const val UNCOMPRESSED_POINT_PREFIX: Byte = 0x04
    private const val CROCKFORD_BASE32 = "0123456789ABCDEFGHJKMNPQRSTVWXYZ"

    /**
     * Derives a deterministic human-verifiable peer code in the format `CT-DDDD-XX`
     * (e.g. `CT-7492-K8`) directly from the Ed25519 + X25519 public keys.
     * Changing the display name never changes the peer code.
     */
    fun derivePeerCode(ed25519PublicKey: ByteArray, x25519PublicKey: ByteArray): String {
        require(ed25519PublicKey.size == Ed25519.PUBLIC_KEY_SIZE_BYTES) {
            "ed25519PublicKey must be 32 bytes"
        }
        require(x25519PublicKey.size == X25519.KEY_SIZE_BYTES) {
            "x25519PublicKey must be 32 bytes"
        }
        val input = ByteArray(ed25519PublicKey.size + x25519PublicKey.size)
        ed25519PublicKey.copyInto(input, destinationOffset = 0)
        x25519PublicKey.copyInto(input, destinationOffset = ed25519PublicKey.size)
        return formatPeerCode(Sha256.digest(input))
    }

    private fun formatPeerCode(hash: ByteArray): String {
        val num = (((hash[0].toInt() and 0xff) shl 8) or (hash[1].toInt() and 0xff)) % 10000
        val digits = num.toString().padStart(4, '0')
        val c1 = CROCKFORD_BASE32[(hash[2].toInt() and 0xff) % CROCKFORD_BASE32.length]
        val c2 = CROCKFORD_BASE32[(hash[3].toInt() and 0xff) % CROCKFORD_BASE32.length]
        return "CT-$digits-$c1$c2"
    }

    fun derivePeerCode(publicKeys: DevicePublicKeys): String =
        derivePeerCode(publicKeys.ed25519PublicKey, publicKeys.x25519PublicKey)

    /**
     * Encodes the peer's public keys, derived peer code, and current display name into a
     * deterministic scannable URI payload.
     */
    fun encodeQrPayload(
        ed25519PublicKey: ByteArray,
        x25519PublicKey: ByteArray,
        displayName: String,
        chatPublicKey: ByteArray?,
    ): String {
        val trimmedName = displayName.trim().ifEmpty { "CloseTalker" }
        val peerCode = derivePeerCode(ed25519PublicKey, x25519PublicKey)
        val edEncoded = CryptoEncoding.toBase64Url(ed25519PublicKey)
        val xEncoded = CryptoEncoding.toBase64Url(x25519PublicKey)
        val keyField = chatPublicKey?.let { key ->
            require(key.size == CHAT_KEY_SIZE_BYTES) { "chatPublicKey must be 65 bytes" }
            "&k=${CryptoEncoding.toBase64Url(key)}"
        }.orEmpty()
        val withoutName = "${QR_SCHEME_PREFIX}code=$peerCode&ed=$edEncoded&x=$xEncoded$keyField&name="
        // The name is the only part that can be shortened when it would overflow the QR code.
        return withoutName + percentEncodeWithin(
            trimmedName,
            maxLength = QrCodeMatrix.MAX_PAYLOAD_BYTES - withoutName.length,
        )
    }

    fun encodeQrPayload(
        ed25519PublicKey: ByteArray,
        x25519PublicKey: ByteArray,
        displayName: String,
    ): String = encodeQrPayload(ed25519PublicKey, x25519PublicKey, displayName, chatPublicKey = null)

    fun encodeQrPayload(
        publicKeys: DevicePublicKeys,
        displayName: String,
        chatPublicKey: ByteArray?,
    ): String = encodeQrPayload(
        publicKeys.ed25519PublicKey,
        publicKeys.x25519PublicKey,
        displayName,
        chatPublicKey,
    )

    fun encodeQrPayload(publicKeys: DevicePublicKeys, displayName: String): String =
        encodeQrPayload(publicKeys.ed25519PublicKey, publicKeys.x25519PublicKey, displayName)

    /**
     * Parses a scanned QR payload URI and verifies that the embedded peer code matches
     * the cryptographic public keys without contacting any server.
     */
    fun parseAndVerifyQrPayload(raw: String): PeerVerificationPayload? {
        if (raw.length > MAX_RAW_PAYLOAD_LENGTH) return null
        val trimmed = raw.trim()
        if (!trimmed.startsWith(QR_SCHEME_PREFIX)) return null
        val query = trimmed.removePrefix(QR_SCHEME_PREFIX)
        val params = mutableMapOf<String, String>()
        query.split('&').forEach { part ->
            val eqIdx = part.indexOf('=')
            if (eqIdx > 0) {
                val key = part.substring(0, eqIdx)
                val value = part.substring(eqIdx + 1)
                params[key] = value
            }
        }
        val code = params["code"] ?: return null
        val edRaw = params["ed"] ?: return null
        val xRaw = params["x"] ?: return null
        val nameRaw = params["name"] ?: return null

        val edBytes = runCatching { CryptoEncoding.fromBase64Url(edRaw) }.getOrNull() ?: return null
        val xBytes = runCatching { CryptoEncoding.fromBase64Url(xRaw) }.getOrNull() ?: return null
        if (edBytes.size != Ed25519.PUBLIC_KEY_SIZE_BYTES || xBytes.size != X25519.KEY_SIZE_BYTES) {
            return null
        }

        val chatKey = params["k"]?.let { encoded ->
            val bytes = runCatching { CryptoEncoding.fromBase64Url(encoded) }.getOrNull() ?: return null
            if (bytes.size != CHAT_KEY_SIZE_BYTES || bytes[0] != UNCOMPRESSED_POINT_PREFIX) return null
            bytes
        }

        val expectedCode = derivePeerCode(edBytes, xBytes)
        val decodedName = PeerHello.cleanDisplayName(percentDecode(nameRaw))
        return PeerVerificationPayload(
            peerCode = code.uppercase(),
            ed25519PublicKey = edBytes,
            x25519PublicKey = xBytes,
            displayName = decodedName,
            isCodeVerified = code.equals(expectedCode, ignoreCase = true),
            chatPublicKey = chatKey,
        )
    }

    /**
     * Derives the short peer code from a device ID seen nearby, or null if the ID was not derived
     * from identity keys. Both come from the same hash, so a typed code can find a nearby phone.
     * With only about ten million codes, a match is a way to find someone and never proof of identity.
     */
    fun peerCodeForDeviceId(deviceId: String): String? {
        val hex = deviceId.removePrefix("ct-")
        if (hex.length != 24 || hex.length == deviceId.length) return null
        val hash = runCatching { CryptoEncoding.fromHex(hex) }.getOrNull() ?: return null
        return formatPeerCode(hash)
    }

    /**
     * Checks whether a manually entered short peer code has valid `CT-DDDD-XX` syntax.
     */
    fun isValidPeerCodeFormat(code: String): Boolean {
        val normalized = code.trim().uppercase()
        if (normalized.length != 10) return false
        if (!normalized.startsWith("CT-") || normalized[7] != '-') return false
        for (i in 3..6) {
            if (normalized[i] !in '0'..'9') return false
        }
        return normalized[8] in CROCKFORD_BASE32 && normalized[9] in CROCKFORD_BASE32
    }

    private fun percentEncodeWithin(input: String, maxLength: Int): String {
        val out = StringBuilder()
        var i = 0
        while (i < input.length) {
            val isPair = input[i].isHighSurrogate() && i + 1 < input.length && input[i + 1].isLowSurrogate()
            val next = i + if (isPair) 2 else 1
            val encoded = percentEncode(input.substring(i, next))
            if (out.length + encoded.length > maxLength) break
            out.append(encoded)
            i = next
        }
        return out.toString()
    }

    private fun percentEncode(input: String): String {
        val bytes = input.encodeToByteArray()
        val sb = StringBuilder(bytes.size)
        for (b in bytes) {
            val c = b.toInt() and 0xff
            val isUnreserved = (c in 'A'.code..'Z'.code) ||
                (c in 'a'.code..'z'.code) ||
                (c in '0'.code..'9'.code) ||
                c == '-'.code || c == '_'.code || c == '.'.code || c == '~'.code
            if (isUnreserved) {
                sb.append(c.toChar())
            } else {
                sb.append('%')
                sb.append("0123456789ABCDEF"[c ushr 4])
                sb.append("0123456789ABCDEF"[c and 0x0f])
            }
        }
        return sb.toString()
    }

    private fun percentDecode(input: String): String {
        val out = ArrayList<Byte>(input.length)
        var i = 0
        while (i < input.length) {
            val ch = input[i]
            if (ch == '%' && i + 2 < input.length) {
                val hi = input[i + 1].digitToIntOrNull(16)
                val lo = input[i + 2].digitToIntOrNull(16)
                if (hi != null && lo != null) {
                    out.add(((hi shl 4) or lo).toByte())
                    i += 3
                    continue
                }
            }
            if (ch == '+') {
                out.add(' '.code.toByte())
            } else {
                ch.toString().encodeToByteArray().forEach { out.add(it) }
            }
            i += 1
        }
        return out.toByteArray().decodeToString()
    }
}

/**
 * Pure Kotlin QR Code matrix generator (ISO/IEC 18004, Byte mode, Error Correction Level L,
 * Versions 1..10, supporting payloads up to 271 UTF-8 bytes) with zero external dependencies.
 */
class QrCodeMatrix(
    val size: Int,
    private val modules: BooleanArray,
) {
    fun isDark(x: Int, y: Int): Boolean {
        if (x !in 0 until size || y !in 0 until size) return false
        return modules[y * size + x]
    }

    companion object {
        /** Largest payload that fits Version 10-L, the biggest code this generator draws. */
        const val MAX_PAYLOAD_BYTES: Int = 271

        // Version 1..10 Level L parameters: totalDataCodewords, ecCodewordsPerBlock, numBlocks
        private val DATA_CODEWORDS_L = intArrayOf(0, 19, 34, 55, 80, 108, 136, 156, 194, 232, 274)
        private val EC_PER_BLOCK_L = intArrayOf(0, 7, 10, 15, 20, 26, 18, 20, 24, 30, 18)
        private val NUM_BLOCKS_L = intArrayOf(0, 1, 1, 1, 1, 1, 2, 2, 2, 2, 4)
        private val ALIGNMENT_CENTERS = arrayOf(
            intArrayOf(),
            intArrayOf(),
            intArrayOf(6, 18),
            intArrayOf(6, 22),
            intArrayOf(6, 26),
            intArrayOf(6, 30),
            intArrayOf(6, 34),
            intArrayOf(6, 22, 38),
            intArrayOf(6, 24, 42),
            intArrayOf(6, 26, 46),
            intArrayOf(6, 28, 50),
        )

        fun encode(text: String): QrCodeMatrix {
            val payload = text.encodeToByteArray()
            var version = 1
            while (version <= 10) {
                val charCountBits = if (version <= 9) 8 else 16
                val maxBytes = ((DATA_CODEWORDS_L[version] * 8) - 4 - charCountBits) / 8
                if (payload.size <= maxBytes) break
                version += 1
            }
            require(version <= 10) { "QR payload exceeds Version 10-L capacity (${payload.size} bytes)" }

            val totalDataCodewords = DATA_CODEWORDS_L[version]
            val ecPerBlock = EC_PER_BLOCK_L[version]
            val numBlocks = NUM_BLOCKS_L[version]
            val size = version * 4 + 17

            // 1. Build bit stream: Byte mode (0100) + length + payload + terminator + pad bytes
            val bits = ArrayList<Boolean>(totalDataCodewords * 8)
            appendBits(bits, 0b0100, 4)
            appendBits(bits, payload.size, if (version <= 9) 8 else 16)
            for (b in payload) {
                appendBits(bits, b.toInt() and 0xff, 8)
            }
            val maxBits = totalDataCodewords * 8
            val terminator = minOf(4, maxBits - bits.size)
            appendBits(bits, 0, terminator)
            while (bits.size % 8 != 0) bits.add(false)
            var padByte = 0xec
            while (bits.size < maxBits) {
                appendBits(bits, padByte, 8)
                padByte = if (padByte == 0xec) 0x11 else 0xec
            }

            val dataCodewords = IntArray(totalDataCodewords) { idx ->
                var v = 0
                for (b in 0 until 8) {
                    v = (v shl 1) or if (bits[idx * 8 + b]) 1 else 0
                }
                v
            }

            // 2. Split into Reed-Solomon blocks and interleave data + ECC
            val shortBlockLen = totalDataCodewords / numBlocks
            val numLongBlocks = totalDataCodewords % numBlocks
            val numShortBlocks = numBlocks - numLongBlocks
            val dataBlocks = ArrayList<IntArray>(numBlocks)
            val ecBlocks = ArrayList<IntArray>(numBlocks)
            val generator = rsGeneratorPoly(ecPerBlock)
            var offset = 0
            for (b in 0 until numBlocks) {
                val len = shortBlockLen + if (b >= numShortBlocks) 1 else 0
                val block = dataCodewords.copyOfRange(offset, offset + len)
                offset += len
                dataBlocks.add(block)
                ecBlocks.add(rsRemainder(block, generator))
            }

            val finalCodewords = ArrayList<Int>(totalDataCodewords + numBlocks * ecPerBlock)
            val maxBlockLen = shortBlockLen + if (numLongBlocks > 0) 1 else 0
            for (i in 0 until maxBlockLen) {
                for (b in 0 until numBlocks) {
                    if (i < dataBlocks[b].size) finalCodewords.add(dataBlocks[b][i])
                }
            }
            for (i in 0 until ecPerBlock) {
                for (b in 0 until numBlocks) {
                    finalCodewords.add(ecBlocks[b][i])
                }
            }

            // 3. Place function patterns on matrix
            val modules = BooleanArray(size * size)
            val isFunction = BooleanArray(size * size)
            placeFinderPattern(modules, isFunction, size, 0, 0)
            placeFinderPattern(modules, isFunction, size, size - 7, 0)
            placeFinderPattern(modules, isFunction, size, 0, size - 7)

            // Timing patterns
            for (i in 8 until size - 8) {
                setFunctionModule(modules, isFunction, size, i, 6, i % 2 == 0)
                setFunctionModule(modules, isFunction, size, 6, i, i % 2 == 0)
            }

            // Alignment patterns
            val centers = ALIGNMENT_CENTERS[version]
            for (cy in centers) {
                for (cx in centers) {
                    val overlapsFinder =
                        (cx == 6 && cy == 6) ||
                            (cx == 6 && cy == size - 7) ||
                            (cx == size - 7 && cy == 6)
                    if (!overlapsFinder) {
                        placeAlignmentPattern(modules, isFunction, size, cx, cy)
                    }
                }
            }

            // Reserve format info areas & dark module
            for (i in 0..8) {
                if (i != 6) {
                    markReserved(isFunction, size, 8, i)
                    markReserved(isFunction, size, i, 8)
                }
            }
            for (i in 0..7) {
                markReserved(isFunction, size, size - 1 - i, 8)
                markReserved(isFunction, size, 8, size - 1 - i)
            }
            setFunctionModule(modules, isFunction, size, 8, size - 8, true)

            // Version info for Version 7..10
            if (version >= 7) {
                placeVersionInfo(modules, isFunction, size, version)
            }

            // 4. Place data bits in upward/downward zigzag
            var bitIndex = 0
            val totalBits = finalCodewords.size * 8
            var upward = true
            var col = size - 1
            while (col >= 1) {
                if (col == 6) col -= 1
                for (step in 0 until size) {
                    val y = if (upward) size - 1 - step else step
                    for (dx in 0..1) {
                        val x = col - dx
                        if (!isFunction[y * size + x]) {
                            val bit = if (bitIndex < totalBits) {
                                val cw = finalCodewords[bitIndex ushr 3]
                                ((cw ushr (7 - (bitIndex and 7))) and 1) != 0
                            } else {
                                false
                            }
                            modules[y * size + x] = bit
                            bitIndex += 1
                        }
                    }
                }
                upward = !upward
                col -= 2
            }

            // 5. Apply Mask 0 ((x + y) % 2 == 0) and write format info for ECC Level L (01) + Mask 0 (000)
            val maskPattern = 0
            for (y in 0 until size) {
                for (x in 0 until size) {
                    if (!isFunction[y * size + x] && ((x + y) % 2 == 0)) {
                        modules[y * size + x] = !modules[y * size + x]
                    }
                }
            }
            writeFormatInfo(modules, size, eccFormatBits = 0b01, maskPattern = maskPattern)

            return QrCodeMatrix(size = size, modules = modules)
        }

        private fun appendBits(bits: MutableList<Boolean>, value: Int, length: Int) {
            for (i in length - 1 downTo 0) {
                bits.add(((value ushr i) and 1) != 0)
            }
        }

        private fun setFunctionModule(
            modules: BooleanArray,
            isFunction: BooleanArray,
            size: Int,
            x: Int,
            y: Int,
            dark: Boolean,
        ) {
            if (x in 0 until size && y in 0 until size) {
                modules[y * size + x] = dark
                isFunction[y * size + x] = true
            }
        }

        private fun markReserved(isFunction: BooleanArray, size: Int, x: Int, y: Int) {
            if (x in 0 until size && y in 0 until size) {
                isFunction[y * size + x] = true
            }
        }

        private fun placeFinderPattern(
            modules: BooleanArray,
            isFunction: BooleanArray,
            size: Int,
            topLeftX: Int,
            topLeftY: Int,
        ) {
            for (dy in -1..7) {
                for (dx in -1..7) {
                    val x = topLeftX + dx
                    val y = topLeftY + dy
                    if (x in 0 until size && y in 0 until size) {
                        val inOuter = dx in 0..6 && dy in 0..6
                        val isBorder = dx == 0 || dx == 6 || dy == 0 || dy == 6
                        val isCenter = dx in 2..4 && dy in 2..4
                        setFunctionModule(modules, isFunction, size, x, y, inOuter && (isBorder || isCenter))
                    }
                }
            }
        }

        private fun placeAlignmentPattern(
            modules: BooleanArray,
            isFunction: BooleanArray,
            size: Int,
            cx: Int,
            cy: Int,
        ) {
            for (dy in -2..2) {
                for (dx in -2..2) {
                    val dist = maxOf(kotlin.math.abs(dx), kotlin.math.abs(dy))
                    setFunctionModule(modules, isFunction, size, cx + dx, cy + dy, dist != 1)
                }
            }
        }

        private fun placeVersionInfo(
            modules: BooleanArray,
            isFunction: BooleanArray,
            size: Int,
            version: Int,
        ) {
            var rem = version
            for (i in 0 until 12) {
                rem = (rem shl 1) xor ((rem ushr 11) * 0x1f25)
            }
            val bits = (version shl 12) or rem
            for (i in 0 until 18) {
                val dark = ((bits ushr i) and 1) != 0
                val a = size - 11 + (i % 3)
                val b = i / 3
                setFunctionModule(modules, isFunction, size, a, b, dark)
                setFunctionModule(modules, isFunction, size, b, a, dark)
            }
        }

        private fun writeFormatInfo(
            modules: BooleanArray,
            size: Int,
            eccFormatBits: Int,
            maskPattern: Int,
        ) {
            val data = (eccFormatBits shl 3) or maskPattern
            var rem = data
            for (i in 0 until 10) {
                rem = (rem shl 1) xor ((rem ushr 9) * 0x537)
            }
            val bits = ((data shl 10) or rem) xor 0x5412

            for (i in 0..5) modules[i * size + 8] = ((bits ushr i) and 1) != 0
            modules[7 * size + 8] = ((bits ushr 6) and 1) != 0
            modules[8 * size + 8] = ((bits ushr 7) and 1) != 0
            modules[8 * size + 7] = ((bits ushr 8) and 1) != 0
            for (i in 9..14) modules[8 * size + (14 - i)] = ((bits ushr i) and 1) != 0

            for (i in 0..7) modules[8 * size + (size - 1 - i)] = ((bits ushr i) and 1) != 0
            for (i in 8..14) modules[(size - 15 + i) * size + 8] = ((bits ushr i) and 1) != 0
        }

        private fun rsGeneratorPoly(degree: Int): IntArray {
            var poly = IntArray(degree)
            poly[degree - 1] = 1
            var root = 1
            for (i in 0 until degree) {
                for (j in 0 until degree) {
                    poly[j] = gfMul(poly[j], root)
                    if (j + 1 < degree) {
                        poly[j] = poly[j] xor poly[j + 1]
                    }
                }
                root = gfMul(root, 0x02)
            }
            return poly
        }

        private fun rsRemainder(data: IntArray, generator: IntArray): IntArray {
            val result = IntArray(generator.size)
            for (b in data) {
                val factor = b xor result[0]
                for (i in 0 until result.size - 1) {
                    result[i] = result[i + 1] xor gfMul(generator[i], factor)
                }
                result[result.size - 1] = gfMul(generator[generator.size - 1], factor)
            }
            return result
        }

        private fun gfMul(x: Int, y: Int): Int {
            var z = 0
            for (i in 7 downTo 0) {
                z = (z shl 1) xor ((z ushr 7) * 0x11d)
                z = z xor (((y ushr i) and 1) * x)
            }
            return z
        }
    }
}
