package com.closetalker.core.crypto

import com.closetalker.core.secureRandomBytes

/**
 * Pure Kotlin stdlib offline cryptographic primitives for CloseTalker.
 * Implements SHA-256, SHA-512, RFC 7748 X25519 key agreement, and RFC 8032 Ed25519 signatures
 * with zero external or network dependencies.
 */
object Sha256 {
    private val K = intArrayOf(
        0x428a2f98, 0x71374491, 0xb5c0fbcf.toInt(), 0xe9b5dba5.toInt(),
        0x3956c25b, 0x59f111f1, 0x923f82a4.toInt(), 0xab1c5ed5.toInt(),
        0xd807aa98.toInt(), 0x12835b01, 0x243185be, 0x550c7dc3,
        0x72be5d74, 0x80deb1fe.toInt(), 0x9bdc06a7.toInt(), 0xc19bf174.toInt(),
        0xe49b69c1.toInt(), 0xefbe4786.toInt(), 0x0fc19dc6, 0x240ca1cc,
        0x2de92c6f, 0x4a7484aa, 0x5cb0a9dc, 0x76f988da,
        0x983e5152.toInt(), 0xa831c66d.toInt(), 0xb00327c8.toInt(), 0xbf597fc7.toInt(),
        0xc6e00bf3.toInt(), 0xd5a79147.toInt(), 0x06ca6351, 0x14292967,
        0x27b70a85, 0x2e1b2138, 0x4d2c6dfc, 0x53380d13,
        0x650a7354, 0x766a0abb, 0x81c2c92e.toInt(), 0x92722c85.toInt(),
        0xa2bfe8a1.toInt(), 0xa81a664b.toInt(), 0xc24b8b70.toInt(), 0xc76c51a3.toInt(),
        0xd192e819.toInt(), 0xd6990624.toInt(), 0xf40e3585.toInt(), 0x106aa070,
        0x19a4c116, 0x1e376c08, 0x2748774c, 0x34b0bcb5,
        0x391c0cb3, 0x4ed8aa4a, 0x5b9cca4f, 0x682e6ff3,
        0x748f82ee, 0x78a5636f, 0x84c87814.toInt(), 0x8cc70208.toInt(),
        0x90befffa.toInt(), 0xa4506ceb.toInt(), 0xbef9a3f7.toInt(), 0xc67178f2.toInt(),
    )

    fun digest(input: ByteArray): ByteArray {
        val bitLen = input.size.toLong() * 8L
        val paddedLen = ((input.size + 9 + 63) / 64) * 64
        val padded = ByteArray(paddedLen)
        input.copyInto(padded)
        padded[input.size] = 0x80.toByte()
        for (i in 0 until 8) {
            padded[paddedLen - 1 - i] = ((bitLen ushr (i * 8)) and 0xffL).toByte()
        }

        var h0 = 0x6a09e667
        var h1 = 0xbb67ae85.toInt()
        var h2 = 0x3c6ef372
        var h3 = 0xa54ff53a.toInt()
        var h4 = 0x510e527f
        var h5 = 0x9b05688c.toInt()
        var h6 = 0x1f83d9ab
        var h7 = 0x5be0cd19

        val w = IntArray(64)
        var offset = 0
        while (offset < paddedLen) {
            for (i in 0 until 16) {
                val base = offset + i * 4
                w[i] = ((padded[base].toInt() and 0xff) shl 24) or
                    ((padded[base + 1].toInt() and 0xff) shl 16) or
                    ((padded[base + 2].toInt() and 0xff) shl 8) or
                    (padded[base + 3].toInt() and 0xff)
            }
            for (i in 16 until 64) {
                val s0 = w[i - 15].rotateRight(7) xor w[i - 15].rotateRight(18) xor (w[i - 15] ushr 3)
                val s1 = w[i - 2].rotateRight(17) xor w[i - 2].rotateRight(19) xor (w[i - 2] ushr 10)
                w[i] = w[i - 16] + s0 + w[i - 7] + s1
            }

            var a = h0
            var b = h1
            var c = h2
            var d = h3
            var e = h4
            var f = h5
            var g = h6
            var h = h7

            for (i in 0 until 64) {
                val s1 = e.rotateRight(6) xor e.rotateRight(11) xor e.rotateRight(25)
                val ch = (e and f) xor (e.inv() and g)
                val temp1 = h + s1 + ch + K[i] + w[i]
                val s0 = a.rotateRight(2) xor a.rotateRight(13) xor a.rotateRight(22)
                val maj = (a and b) xor (a and c) xor (b and c)
                val temp2 = s0 + maj

                h = g
                g = f
                f = e
                e = d + temp1
                d = c
                c = b
                b = a
                a = temp1 + temp2
            }

            h0 += a
            h1 += b
            h2 += c
            h3 += d
            h4 += e
            h5 += f
            h6 += g
            h7 += h
            offset += 64
        }

        val out = ByteArray(32)
        val hs = intArrayOf(h0, h1, h2, h3, h4, h5, h6, h7)
        for (i in 0 until 8) {
            val v = hs[i]
            out[i * 4] = (v ushr 24).toByte()
            out[i * 4 + 1] = (v ushr 16).toByte()
            out[i * 4 + 2] = (v ushr 8).toByte()
            out[i * 4 + 3] = v.toByte()
        }
        return out
    }
}

object Sha512 {
    private val K = longArrayOf(
        0x428a2f98d728ae22L, 0x7137449123ef65cdL, 0xb5c0fbcfec4d3b2fUL.toLong(), 0xe9b5dba58189dbbcUL.toLong(),
        0x3956c25bf348b538L, 0x59f111f1b605d019L, 0x923f82a4af194f9bUL.toLong(), 0xab1c5ed5da6d8118UL.toLong(),
        0xd807aa98a3030242UL.toLong(), 0x12835b0145706fbeL, 0x243185be4ee4b28cL, 0x550c7dc3d5ffb4e2L,
        0x72be5d74f27b896fL, 0x80deb1fe3b1696b1UL.toLong(), 0x9bdc06a725c71235UL.toLong(), 0xc19bf174cf692694UL.toLong(),
        0xe49b69c19ef14ad2UL.toLong(), 0xefbe4786384f25e3UL.toLong(), 0x0fc19dc68b8cd5b5L, 0x240ca1cc77ac9c65L,
        0x2de92c6f592b0275L, 0x4a7484aa6ea6e483L, 0x5cb0a9dcbd41fbd4L, 0x76f988da831153b5L,
        0x983e5152ee66dfabUL.toLong(), 0xa831c66d2db43210UL.toLong(), 0xb00327c898fb213fUL.toLong(), 0xbf597fc7beef0ee4UL.toLong(),
        0xc6e00bf33da88fc2UL.toLong(), 0xd5a79147930aa725UL.toLong(), 0x06ca6351e003826fL, 0x142929670a0e6e70L,
        0x27b70a8546d22ffcL, 0x2e1b21385c26c926L, 0x4d2c6dfc5ac42aedL, 0x53380d139d95b3dfL,
        0x650a73548baf63deL, 0x766a0abb3c77b2a8L, 0x81c2c92e47edaee6UL.toLong(), 0x92722c851482353bUL.toLong(),
        0xa2bfe8a14cf10364UL.toLong(), 0xa81a664bbc423001UL.toLong(), 0xc24b8b70d0f89791UL.toLong(), 0xc76c51a30654be30UL.toLong(),
        0xd192e819d6ef5218UL.toLong(), 0xd69906245565a910UL.toLong(), 0xf40e35855771202aUL.toLong(), 0x106aa07032bbd1b8L,
        0x19a4c116b8d2d0c8L, 0x1e376c085141ab53L, 0x2748774cdf8eeb99L, 0x34b0bcb5e19b48a8L,
        0x391c0cb3c5c95a63L, 0x4ed8aa4ae3418acbL, 0x5b9cca4f7763e373L, 0x682e6ff3d6b2b8a3L,
        0x748f82ee5defb2fcL, 0x78a5636f43172f60L, 0x84c87814a1f0ab72UL.toLong(), 0x8cc702081a6439ecUL.toLong(),
        0x90befffa23631e28UL.toLong(), 0xa4506cebde82bde9UL.toLong(), 0xbef9a3f7b2c67915UL.toLong(), 0xc67178f2e372532bUL.toLong(),
        0xca273eceea26619cUL.toLong(), 0xd186b8c721c0c207UL.toLong(), 0xeada7dd6cde0eb1eUL.toLong(), 0xf57d4f7fee6ed178UL.toLong(),
        0x06f067aa72176fbaL, 0x0a637dc5a2c898a6L, 0x113f9804bef90daeL, 0x1b710b35131c471bL,
        0x28db77f523047d84L, 0x32caab7b40c72493L, 0x3c9ebe0a15c9bebcL, 0x431d67c49c100d4cL,
        0x4cc5d4becb3e42b6L, 0x597f299cfc657e2aL, 0x5fcb6fab3ad6faecL, 0x6c44198c4a475817L,
    )

    fun digest(input: ByteArray): ByteArray {
        val bitLen = input.size.toLong() * 8L
        val paddedLen = ((input.size + 17 + 127) / 128) * 128
        val padded = ByteArray(paddedLen)
        input.copyInto(padded)
        padded[input.size] = 0x80.toByte()
        for (i in 0 until 8) {
            padded[paddedLen - 1 - i] = ((bitLen ushr (i * 8)) and 0xffL).toByte()
        }

        var h0 = 0x6a09e667f3bcc908L
        var h1 = 0xbb67ae8584caa73bUL.toLong()
        var h2 = 0x3c6ef372fe94f82bL
        var h3 = 0xa54ff53a5f1d36f1UL.toLong()
        var h4 = 0x510e527fade682d1L
        var h5 = 0x9b05688c2b3e6c1fUL.toLong()
        var h6 = 0x1f83d9abfb41bd6bL
        var h7 = 0x5be0cd19137e2179L

        val w = LongArray(80)
        var offset = 0
        while (offset < paddedLen) {
            for (i in 0 until 16) {
                val base = offset + i * 8
                var v = 0L
                for (b in 0 until 8) {
                    v = (v shl 8) or (padded[base + b].toLong() and 0xffL)
                }
                w[i] = v
            }
            for (i in 16 until 80) {
                val s0 = w[i - 15].rotateRight(1) xor w[i - 15].rotateRight(8) xor (w[i - 15] ushr 7)
                val s1 = w[i - 2].rotateRight(19) xor w[i - 2].rotateRight(61) xor (w[i - 2] ushr 6)
                w[i] = w[i - 16] + s0 + w[i - 7] + s1
            }

            var a = h0
            var b = h1
            var c = h2
            var d = h3
            var e = h4
            var f = h5
            var g = h6
            var h = h7

            for (i in 0 until 80) {
                val s1 = e.rotateRight(14) xor e.rotateRight(18) xor e.rotateRight(41)
                val ch = (e and f) xor (e.inv() and g)
                val temp1 = h + s1 + ch + K[i] + w[i]
                val s0 = a.rotateRight(28) xor a.rotateRight(34) xor a.rotateRight(39)
                val maj = (a and b) xor (a and c) xor (b and c)
                val temp2 = s0 + maj

                h = g
                g = f
                f = e
                e = d + temp1
                d = c
                c = b
                b = a
                a = temp1 + temp2
            }

            h0 += a
            h1 += b
            h2 += c
            h3 += d
            h4 += e
            h5 += f
            h6 += g
            h7 += h
            offset += 128
        }

        val out = ByteArray(64)
        val hs = longArrayOf(h0, h1, h2, h3, h4, h5, h6, h7)
        for (i in 0 until 8) {
            val v = hs[i]
            for (b in 0 until 8) {
                out[i * 8 + b] = ((v ushr (56 - b * 8)) and 0xffL).toByte()
            }
        }
        return out
    }
}

/**
 * Field arithmetic over GF(2^255 - 19) using 16 x 16-bit signed limbs (TweetNaCl layout).
 */
internal object Field25519 {
    val GF0 = LongArray(16)
    val GF1 = LongArray(16).apply { this[0] = 1L }
    val D = longArrayOf(
        0x78a3, 0x1359, 0x4dca, 0x75eb, 0xd8ab, 0x4141, 0x0a4d, 0x0070,
        0xe898, 0x7779, 0x4079, 0x8cc7, 0xfe73, 0x2b6f, 0x6cee, 0x5203,
    )
    val D2 = longArrayOf(
        0xf159, 0x26b2, 0x9b94, 0xebd6, 0xb156, 0x8283, 0x149a, 0x00e0,
        0xd130, 0xeef3, 0x80f2, 0x198e, 0xfce7, 0x56df, 0xd9dc, 0x2406,
    )
    val X = longArrayOf(
        0xd51a, 0x8f25, 0x2d60, 0xc956, 0xa7b2, 0x9525, 0xc760, 0x692c,
        0xdc5c, 0xfdd6, 0xe231, 0xc0a4, 0x53fe, 0xcd6e, 0x36d3, 0x2169,
    )
    val Y = longArrayOf(
        0x6658, 0x6666, 0x6666, 0x6666, 0x6666, 0x6666, 0x6666, 0x6666,
        0x6666, 0x6666, 0x6666, 0x6666, 0x6666, 0x6666, 0x6666, 0x6666,
    )
    val I = longArrayOf(
        0xa0b0, 0x4a0e, 0x1b27, 0xc4ee, 0xe478, 0xad2f, 0x1806, 0x2f43,
        0xd7a7, 0x3dfb, 0x0099, 0x2b4d, 0xdf0b, 0x4fc1, 0x2480, 0x2b83,
    )
    val A24 = LongArray(16).apply {
        this[0] = 0xdb41L
        this[1] = 1L
    }

    fun set25519(r: LongArray, a: LongArray) {
        for (i in 0 until 16) r[i] = a[i]
    }

    fun car25519(o: LongArray) {
        for (i in 0 until 16) {
            o[i] += 1L shl 16
            val c = o[i] shr 16
            if (i < 15) {
                o[i + 1] += c - 1L
            } else {
                o[0] += 38L * (c - 1L)
            }
            o[i] -= c shl 16
        }
    }

    fun sel25519(p: LongArray, q: LongArray, b: Int) {
        val c = -(b.toLong() and 1L)
        for (i in 0 until 16) {
            val t = c and (p[i] xor q[i])
            p[i] = p[i] xor t
            q[i] = q[i] xor t
        }
    }

    fun pack25519(o: ByteArray, n: LongArray) {
        val t = LongArray(16)
        val m = LongArray(16)
        for (i in 0 until 16) t[i] = n[i]
        car25519(t)
        car25519(t)
        car25519(t)
        for (j in 0 until 2) {
            m[0] = t[0] - 0xffedL
            for (i in 1 until 15) {
                m[i] = t[i] - 0xffffL - ((m[i - 1] shr 16) and 1L)
                m[i - 1] = m[i - 1] and 0xffffL
            }
            m[15] = t[15] - 0x7fffL - ((m[14] shr 16) and 1L)
            val b = ((m[15] shr 16) and 1L).toInt()
            m[14] = m[14] and 0xffffL
            sel25519(t, m, 1 - b)
        }
        for (i in 0 until 16) {
            o[2 * i] = (t[i] and 0xffL).toByte()
            o[2 * i + 1] = ((t[i] shr 8) and 0xffL).toByte()
        }
    }

    fun unpack25519(o: LongArray, n: ByteArray) {
        for (i in 0 until 16) {
            o[i] = (n[2 * i].toLong() and 0xffL) + ((n[2 * i + 1].toLong() and 0xffL) shl 8)
        }
        o[15] = o[15] and 0x7fffL
    }

    fun add(o: LongArray, a: LongArray, b: LongArray) {
        for (i in 0 until 16) o[i] = a[i] + b[i]
    }

    fun sub(o: LongArray, a: LongArray, b: LongArray) {
        for (i in 0 until 16) o[i] = a[i] - b[i]
    }

    fun mul(o: LongArray, a: LongArray, b: LongArray) {
        val t = LongArray(31)
        for (i in 0 until 16) {
            for (j in 0 until 16) {
                t[i + j] += a[i] * b[j]
            }
        }
        for (i in 0 until 15) {
            t[i] += 38L * t[i + 16]
        }
        for (i in 0 until 16) o[i] = t[i]
        car25519(o)
        car25519(o)
    }

    fun sqr(o: LongArray, a: LongArray) = mul(o, a, a)

    fun inv25519(o: LongArray, i: LongArray) {
        val c = LongArray(16)
        set25519(c, i)
        for (a in 253 downTo 0) {
            sqr(c, c)
            if (a != 2 && a != 4) mul(c, c, i)
        }
        set25519(o, c)
    }

    fun pow2523(o: LongArray, i: LongArray) {
        val c = LongArray(16)
        set25519(c, i)
        for (a in 250 downTo 0) {
            sqr(c, c)
            if (a != 1) mul(c, c, i)
        }
        set25519(o, c)
    }

    fun neq25519(a: LongArray, b: LongArray): Boolean {
        val c = ByteArray(32)
        val d = ByteArray(32)
        pack25519(c, a)
        pack25519(d, b)
        var diff = 0
        for (i in 0 until 32) {
            diff = diff or ((c[i].toInt() xor d[i].toInt()) and 0xff)
        }
        return diff != 0
    }

    fun par25519(a: LongArray): Int {
        val d = ByteArray(32)
        pack25519(d, a)
        return d[0].toInt() and 1
    }
}

/**
 * RFC 7748 X25519 elliptic curve Diffie-Hellman key agreement.
 */
object X25519 {
    const val KEY_SIZE_BYTES = 32
    private val BASEPOINT = ByteArray(32).apply { this[0] = 9 }

    fun generatePrivateKey(): ByteArray = secureRandomBytes(KEY_SIZE_BYTES)

    fun publicFromPrivate(privateKey: ByteArray): ByteArray {
        require(privateKey.size == KEY_SIZE_BYTES) { "X25519 private key must be 32 bytes" }
        return scalarMult(privateKey, BASEPOINT)
    }

    fun sharedSecret(privateKey: ByteArray, peerPublicKey: ByteArray): ByteArray {
        require(privateKey.size == KEY_SIZE_BYTES) { "X25519 private key must be 32 bytes" }
        require(peerPublicKey.size == KEY_SIZE_BYTES) { "X25519 public key must be 32 bytes" }
        return scalarMult(privateKey, peerPublicKey)
    }

    private fun scalarMult(n: ByteArray, p: ByteArray): ByteArray {
        val z = n.copyOf()
        z[0] = (z[0].toInt() and 248).toByte()
        z[31] = ((z[31].toInt() and 127) or 64).toByte()

        val x = LongArray(16)
        Field25519.unpack25519(x, p)

        val a = LongArray(16)
        val b = LongArray(16)
        val c = LongArray(16)
        val d = LongArray(16)
        val e = LongArray(16)
        val f = LongArray(16)

        a[0] = 1L
        Field25519.set25519(b, x)
        d[0] = 1L

        for (i in 254 downTo 0) {
            val r = ((z[i ushr 3].toInt() ushr (i and 7)) and 1)
            Field25519.sel25519(a, b, r)
            Field25519.sel25519(c, d, r)
            Field25519.add(e, a, c)
            Field25519.sub(a, a, c)
            Field25519.add(c, b, d)
            Field25519.sub(b, b, d)
            Field25519.sqr(d, e)
            Field25519.sqr(f, a)
            Field25519.mul(a, c, a)
            Field25519.mul(c, b, e)
            Field25519.add(e, a, c)
            Field25519.sub(a, a, c)
            Field25519.sqr(b, a)
            Field25519.sub(c, d, f)
            Field25519.mul(a, c, Field25519.A24)
            Field25519.add(a, a, d)
            Field25519.mul(c, c, a)
            Field25519.mul(a, d, f)
            Field25519.mul(d, b, x)
            Field25519.sqr(b, e)
            Field25519.sel25519(a, b, r)
            Field25519.sel25519(c, d, r)
        }

        val invC = LongArray(16)
        val outField = LongArray(16)
        Field25519.inv25519(invC, c)
        Field25519.mul(outField, a, invC)
        val out = ByteArray(32)
        Field25519.pack25519(out, outField)
        return out
    }
}

/**
 * RFC 8032 Ed25519 digital signatures.
 */
object Ed25519 {
    const val SEED_SIZE_BYTES = 32
    const val PUBLIC_KEY_SIZE_BYTES = 32
    const val SIGNATURE_SIZE_BYTES = 64

    private val L = longArrayOf(
        0xed, 0xd3, 0xf5, 0x5c, 0x1a, 0x63, 0x12, 0x58,
        0xd6, 0x9c, 0xf7, 0xa2, 0xde, 0xf9, 0xde, 0x14,
        0x00, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00,
        0x00, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00, 0x10,
    )

    fun generateSeed(): ByteArray = secureRandomBytes(SEED_SIZE_BYTES)

    fun publicFromSeed(seed: ByteArray): ByteArray {
        require(seed.size == SEED_SIZE_BYTES) { "Ed25519 seed must be 32 bytes" }
        val h = Sha512.digest(seed)
        h[0] = (h[0].toInt() and 248).toByte()
        h[31] = ((h[31].toInt() and 127) or 64).toByte()

        val p = Array(4) { LongArray(16) }
        scalarBase(p, h)
        val pk = ByteArray(32)
        packPoint(pk, p)
        return pk
    }

    fun sign(seed: ByteArray, message: ByteArray): ByteArray {
        require(seed.size == SEED_SIZE_BYTES) { "Ed25519 seed must be 32 bytes" }
        val h = Sha512.digest(seed)
        h[0] = (h[0].toInt() and 248).toByte()
        h[31] = ((h[31].toInt() and 127) or 64).toByte()

        val pubPoint = Array(4) { LongArray(16) }
        scalarBase(pubPoint, h)
        val pk = ByteArray(32)
        packPoint(pk, pubPoint)

        // r = SHA-512(h[32..63] || message) mod L
        val rInput = ByteArray(32 + message.size)
        h.copyInto(rInput, destinationOffset = 0, startIndex = 32, endIndex = 64)
        message.copyInto(rInput, destinationOffset = 32)
        val rHash = Sha512.digest(rInput)
        val rScalar = reduce(rHash)

        val rPoint = Array(4) { LongArray(16) }
        scalarBase(rPoint, rScalar)
        val rEncoded = ByteArray(32)
        packPoint(rEncoded, rPoint)

        // k = SHA-512(R || pk || message) mod L
        val kInput = ByteArray(64 + message.size)
        rEncoded.copyInto(kInput, destinationOffset = 0)
        pk.copyInto(kInput, destinationOffset = 32)
        message.copyInto(kInput, destinationOffset = 64)
        val kHash = Sha512.digest(kInput)
        val kScalar = reduce(kHash)

        // S = (r + k * a) mod L
        val x = LongArray(64)
        for (i in 0 until 32) x[i] = rScalar[i].toLong() and 0xffL
        for (i in 0 until 32) {
            for (j in 0 until 32) {
                x[i + j] += (kScalar[i].toLong() and 0xffL) * (h[j].toLong() and 0xffL)
            }
        }
        val sEncoded = ByteArray(32)
        modL(sEncoded, x)

        val signature = ByteArray(SIGNATURE_SIZE_BYTES)
        rEncoded.copyInto(signature, destinationOffset = 0)
        sEncoded.copyInto(signature, destinationOffset = 32)
        return signature
    }

    fun verify(publicKey: ByteArray, message: ByteArray, signature: ByteArray): Boolean {
        if (publicKey.size != PUBLIC_KEY_SIZE_BYTES || signature.size != SIGNATURE_SIZE_BYTES) {
            return false
        }
        val aPoint = Array(4) { LongArray(16) }
        if (!unpackNeg(aPoint, publicKey)) return false

        val kInput = ByteArray(64 + message.size)
        signature.copyInto(kInput, destinationOffset = 0, startIndex = 0, endIndex = 32)
        publicKey.copyInto(kInput, destinationOffset = 32)
        message.copyInto(kInput, destinationOffset = 64)
        val kHash = Sha512.digest(kInput)
        val kScalar = reduce(kHash)

        val sBytes = signature.copyOfRange(32, 64)
        val p = Array(4) { LongArray(16) }
        val q = Array(4) { LongArray(16) }
        scalarMult(p, aPoint, kScalar)
        scalarBase(q, sBytes)
        addPoints(p, q)

        val rCheck = ByteArray(32)
        packPoint(rCheck, p)

        var diff = 0
        for (i in 0 until 32) {
            diff = diff or ((rCheck[i].toInt() xor signature[i].toInt()) and 0xff)
        }
        return diff == 0
    }

    private fun cswap(p: Array<LongArray>, q: Array<LongArray>, b: Int) {
        for (i in 0 until 4) {
            Field25519.sel25519(p[i], q[i], b)
        }
    }

    private fun addPoints(p: Array<LongArray>, q: Array<LongArray>) {
        val a = LongArray(16)
        val b = LongArray(16)
        val c = LongArray(16)
        val d = LongArray(16)
        val t = LongArray(16)
        val e = LongArray(16)
        val f = LongArray(16)
        val g = LongArray(16)
        val h = LongArray(16)

        Field25519.sub(a, p[1], p[0])
        Field25519.sub(t, q[1], q[0])
        Field25519.mul(a, a, t)
        Field25519.add(b, p[0], p[1])
        Field25519.add(t, q[0], q[1])
        Field25519.mul(b, b, t)
        Field25519.mul(c, p[3], q[3])
        Field25519.mul(c, c, Field25519.D2)
        Field25519.mul(d, p[2], q[2])
        Field25519.add(d, d, d)
        Field25519.sub(e, b, a)
        Field25519.sub(f, d, c)
        Field25519.add(g, d, c)
        Field25519.add(h, b, a)

        Field25519.mul(p[0], e, f)
        Field25519.mul(p[1], h, g)
        Field25519.mul(p[2], g, f)
        Field25519.mul(p[3], e, h)
    }

    private fun scalarMult(p: Array<LongArray>, q: Array<LongArray>, s: ByteArray) {
        Field25519.set25519(p[0], Field25519.GF0)
        Field25519.set25519(p[1], Field25519.GF1)
        Field25519.set25519(p[2], Field25519.GF1)
        Field25519.set25519(p[3], Field25519.GF0)

        val qCopy = Array(4) { i -> q[i].copyOf() }
        for (i in 255 downTo 0) {
            val b = ((s[i ushr 3].toInt() ushr (i and 7)) and 1)
            cswap(p, qCopy, b)
            addPoints(qCopy, p)
            addPoints(p, p)
            cswap(p, qCopy, b)
        }
    }

    private fun scalarBase(p: Array<LongArray>, s: ByteArray) {
        val q = Array(4) { LongArray(16) }
        Field25519.set25519(q[0], Field25519.X)
        Field25519.set25519(q[1], Field25519.Y)
        Field25519.set25519(q[2], Field25519.GF1)
        Field25519.mul(q[3], Field25519.X, Field25519.Y)
        scalarMult(p, q, s)
    }

    private fun packPoint(r: ByteArray, p: Array<LongArray>) {
        val tx = LongArray(16)
        val ty = LongArray(16)
        val zi = LongArray(16)
        Field25519.inv25519(zi, p[2])
        Field25519.mul(tx, p[0], zi)
        Field25519.mul(ty, p[1], zi)
        Field25519.pack25519(r, ty)
        r[31] = (r[31].toInt() xor (Field25519.par25519(tx) shl 7)).toByte()
    }

    private fun unpackNeg(r: Array<LongArray>, p: ByteArray): Boolean {
        val t = LongArray(16)
        val chk = LongArray(16)
        val num = LongArray(16)
        val den = LongArray(16)
        val den2 = LongArray(16)
        val den4 = LongArray(16)
        val den6 = LongArray(16)

        Field25519.set25519(r[2], Field25519.GF1)
        Field25519.unpack25519(r[1], p)
        Field25519.sqr(num, r[1])
        Field25519.mul(den, num, Field25519.D)
        Field25519.sub(num, num, r[2])
        Field25519.add(den, r[2], den)

        Field25519.sqr(den2, den)
        Field25519.sqr(den4, den2)
        Field25519.mul(den6, den4, den2)
        Field25519.mul(t, den6, num)
        Field25519.mul(t, t, den)

        Field25519.pow2523(t, t)
        Field25519.mul(t, t, num)
        Field25519.mul(t, t, den)
        Field25519.mul(t, t, den)
        Field25519.mul(r[0], t, den)

        Field25519.sqr(chk, r[0])
        Field25519.mul(chk, chk, den)
        if (Field25519.neq25519(chk, num)) {
            Field25519.mul(r[0], r[0], Field25519.I)
        }

        Field25519.sqr(chk, r[0])
        Field25519.mul(chk, chk, den)
        if (Field25519.neq25519(chk, num)) {
            return false
        }

        if (Field25519.par25519(r[0]) == ((p[31].toInt() ushr 7) and 1)) {
            Field25519.sub(r[0], Field25519.GF0, r[0])
        }

        Field25519.mul(r[3], r[0], r[1])
        return true
    }

    private fun reduce(r: ByteArray): ByteArray {
        val x = LongArray(64)
        for (i in 0 until 64) x[i] = r[i].toLong() and 0xffL
        val out = ByteArray(32)
        modL(out, x)
        return out
    }

    private fun modL(r: ByteArray, x: LongArray) {
        for (i in 63 downTo 32) {
            var carry = 0L
            for (j in i - 32 until i - 12) {
                x[j] += carry - 16L * x[i] * L[j - (i - 32)]
                carry = (x[j] + 128L) shr 8
                x[j] -= carry shl 8
            }
            x[i - 12] += carry
            x[i] = 0L
        }
        var carry = 0L
        for (j in 0 until 32) {
            x[j] += carry - (x[31] shr 4) * L[j]
            carry = x[j] shr 8
            x[j] = x[j] and 255L
        }
        for (j in 0 until 32) {
            x[j] -= carry * L[j]
        }
        for (i in 0 until 32) {
            x[i + 1] += x[i] shr 8
            r[i] = (x[i] and 255L).toByte()
        }
    }
}

object CryptoEncoding {
    private const val HEX_CHARS = "0123456789abcdef"
    private const val BASE64_URL = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789-_"

    fun toHex(bytes: ByteArray): String {
        val chars = CharArray(bytes.size * 2)
        for (i in bytes.indices) {
            val v = bytes[i].toInt() and 0xff
            chars[i * 2] = HEX_CHARS[v ushr 4]
            chars[i * 2 + 1] = HEX_CHARS[v and 0x0f]
        }
        return chars.concatToString()
    }

    fun fromHex(hex: String): ByteArray {
        require(hex.length % 2 == 0) { "Hex string must have even length" }
        val out = ByteArray(hex.length / 2)
        for (i in out.indices) {
            val hi = hexDigit(hex[i * 2])
            val lo = hexDigit(hex[i * 2 + 1])
            out[i] = ((hi shl 4) or lo).toByte()
        }
        return out
    }

    fun toBase64Url(bytes: ByteArray): String {
        if (bytes.isEmpty()) return ""
        val sb = StringBuilder(((bytes.size + 2) / 3) * 4)
        var i = 0
        while (i < bytes.size) {
            val b0 = bytes[i].toInt() and 0xff
            val b1 = if (i + 1 < bytes.size) bytes[i + 1].toInt() and 0xff else 0
            val b2 = if (i + 2 < bytes.size) bytes[i + 2].toInt() and 0xff else 0
            val triple = (b0 shl 16) or (b1 shl 8) or b2
            sb.append(BASE64_URL[(triple ushr 18) and 0x3f])
            sb.append(BASE64_URL[(triple ushr 12) and 0x3f])
            if (i + 1 < bytes.size) sb.append(BASE64_URL[(triple ushr 6) and 0x3f])
            if (i + 2 < bytes.size) sb.append(BASE64_URL[triple and 0x3f])
            i += 3
        }
        return sb.toString()
    }

    fun fromBase64Url(encoded: String): ByteArray {
        val clean = encoded.trimEnd('=')
        if (clean.isEmpty()) return ByteArray(0)
        val outLen = (clean.length * 3) / 4
        val out = ByteArray(outLen)
        var outIdx = 0
        var i = 0
        while (i < clean.length) {
            val c0 = base64UrlValue(clean[i])
            val c1 = base64UrlValue(clean[i + 1])
            val c2 = if (i + 2 < clean.length) base64UrlValue(clean[i + 2]) else 0
            val c3 = if (i + 3 < clean.length) base64UrlValue(clean[i + 3]) else 0
            val triple = (c0 shl 18) or (c1 shl 12) or (c2 shl 6) or c3
            if (outIdx < outLen) out[outIdx++] = ((triple ushr 16) and 0xff).toByte()
            if (outIdx < outLen) out[outIdx++] = ((triple ushr 8) and 0xff).toByte()
            if (outIdx < outLen) out[outIdx++] = (triple and 0xff).toByte()
            i += 4
        }
        return out
    }

    private fun hexDigit(c: Char): Int = when (c) {
        in '0'..'9' -> c - '0'
        in 'a'..'f' -> c - 'a' + 10
        in 'A'..'F' -> c - 'A' + 10
        else -> throw IllegalArgumentException("Invalid hex character: $c")
    }

    private fun base64UrlValue(c: Char): Int = when (c) {
        in 'A'..'Z' -> c - 'A'
        in 'a'..'z' -> c - 'a' + 26
        in '0'..'9' -> c - '0' + 52
        '-' -> 62
        '_' -> 63
        else -> throw IllegalArgumentException("Invalid base64url character: $c")
    }
}
