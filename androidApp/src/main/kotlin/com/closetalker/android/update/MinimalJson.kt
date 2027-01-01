package com.closetalker.android.update

/**
 * Lightweight, zero-dependency RFC 8259 JSON parser in pure Kotlin.
 * Keeps CloseTalker slim (no third-party JSON libraries) and works identically
 * on Android runtime and JVM unit tests without Android stub dependencies.
 */
internal object MinimalJson {

    fun parseObject(input: String): Map<String, Any?>? {
        val parser = Parser(input)
        return try {
            parser.skipWhitespace()
            val value = parser.parseValue()
            parser.skipWhitespace()
            if (parser.hasRemaining()) return null
            @Suppress("UNCHECKED_CAST")
            value as? Map<String, Any?>
        } catch (_: JsonParseException) {
            null
        }
    }

    private class JsonParseException : Exception()

    private class Parser(private val src: String) {
        private var pos = 0

        fun hasRemaining(): Boolean = pos < src.length

        fun skipWhitespace() {
            while (pos < src.length) {
                when (src[pos]) {
                    ' ', '\t', '\r', '\n' -> pos++
                    else -> return
                }
            }
        }

        fun parseValue(): Any? {
            skipWhitespace()
            if (pos >= src.length) throw JsonParseException()
            return when (src[pos]) {
                '{' -> parseObject()
                '[' -> parseArray()
                '"' -> parseString()
                't' -> parseLiteral("true", true)
                'f' -> parseLiteral("false", false)
                'n' -> parseLiteral("null", null)
                '-', in '0'..'9' -> parseNumber()
                else -> throw JsonParseException()
            }
        }

        private fun parseObject(): Map<String, Any?> {
            expect('{')
            skipWhitespace()
            val map = LinkedHashMap<String, Any?>()
            if (peek('}')) {
                pos++
                return map
            }
            while (true) {
                skipWhitespace()
                if (!peek('"')) throw JsonParseException()
                val key = parseString()
                skipWhitespace()
                expect(':')
                val value = parseValue()
                map[key] = value
                skipWhitespace()
                when {
                    peek(',') -> pos++
                    peek('}') -> {
                        pos++
                        return map
                    }
                    else -> throw JsonParseException()
                }
            }
        }

        private fun parseArray(): List<Any?> {
            expect('[')
            skipWhitespace()
            val list = ArrayList<Any?>()
            if (peek(']')) {
                pos++
                return list
            }
            while (true) {
                list.add(parseValue())
                skipWhitespace()
                when {
                    peek(',') -> pos++
                    peek(']') -> {
                        pos++
                        return list
                    }
                    else -> throw JsonParseException()
                }
            }
        }

        private fun parseString(): String {
            expect('"')
            val sb = StringBuilder()
            while (pos < src.length) {
                val ch = src[pos++]
                when {
                    ch == '"' -> return sb.toString()
                    ch == '\\' -> {
                        if (pos >= src.length) throw JsonParseException()
                        when (val esc = src[pos++]) {
                            '"' -> sb.append('"')
                            '\\' -> sb.append('\\')
                            '/' -> sb.append('/')
                            'b' -> sb.append('\b')
                            'f' -> sb.append('\u000C')
                            'n' -> sb.append('\n')
                            'r' -> sb.append('\r')
                            't' -> sb.append('\t')
                            'u' -> {
                                if (pos + 4 > src.length) throw JsonParseException()
                                val hex = src.substring(pos, pos + 4)
                                val codePoint = hex.toIntOrNull(16) ?: throw JsonParseException()
                                sb.append(codePoint.toChar())
                                pos += 4
                            }
                            else -> throw JsonParseException()
                        }
                    }
                    ch.code < 0x20 -> throw JsonParseException()
                    else -> sb.append(ch)
                }
            }
            throw JsonParseException()
        }

        private fun parseNumber(): Number {
            val start = pos
            if (peek('-')) pos++
            if (pos >= src.length) throw JsonParseException()
            if (src[pos] == '0') {
                pos++
            } else if (src[pos] in '1'..'9') {
                while (pos < src.length && src[pos] in '0'..'9') pos++
            } else {
                throw JsonParseException()
            }
            var isFloat = false
            if (peek('.')) {
                isFloat = true
                pos++
                if (pos >= src.length || src[pos] !in '0'..'9') throw JsonParseException()
                while (pos < src.length && src[pos] in '0'..'9') pos++
            }
            if (peek('e') || peek('E')) {
                isFloat = true
                pos++
                if (peek('+') || peek('-')) pos++
                if (pos >= src.length || src[pos] !in '0'..'9') throw JsonParseException()
                while (pos < src.length && src[pos] in '0'..'9') pos++
            }
            val token = src.substring(start, pos)
            return if (isFloat) {
                token.toDoubleOrNull() ?: throw JsonParseException()
            } else {
                token.toLongOrNull() ?: token.toDoubleOrNull() ?: throw JsonParseException()
            }
        }

        private fun parseLiteral(expected: String, result: Any?): Any? {
            if (!src.startsWith(expected, pos)) throw JsonParseException()
            pos += expected.length
            return result
        }

        private fun expect(ch: Char) {
            if (pos >= src.length || src[pos] != ch) throw JsonParseException()
            pos++
        }

        private fun peek(ch: Char): Boolean = pos < src.length && src[pos] == ch
    }
}
