package com.closetalker.android.update

import java.io.File
import java.io.IOException
import java.io.InputStream
import java.security.MessageDigest

sealed interface ChecksumVerificationResult {
    data class Match(val actualHex: String) : ChecksumVerificationResult
    data class Mismatch(val expectedHex: String, val actualHex: String) : ChecksumVerificationResult
    data class MissingEntry(val assetName: String) : ChecksumVerificationResult
    data class ReadError(val message: String) : ChecksumVerificationResult
}

/**
 * Parses standard `sha256sum` / `shasum -a 256` `SHA256SUMS` manifests and verifies
 * downloaded APK files using JDK `MessageDigest("SHA-256")`.
 */
object Sha256Verifier {

    private val SUM_LINE_REGEX = Regex("^([0-9a-fA-F]{64})\\s+[*]?(.+)$")

    fun parseSha256Sums(content: String): Map<String, String> {
        val result = LinkedHashMap<String, String>()
        content.lineSequence().forEach { rawLine ->
            val line = rawLine.trim()
            if (line.isEmpty() || line.startsWith("#")) return@forEach
            val match = SUM_LINE_REGEX.matchEntire(line) ?: return@forEach
            val hash = match.groupValues[1].lowercase()
            val rawName = match.groupValues[2].trim().removePrefix("./")
            if (rawName.isNotEmpty()) {
                result[rawName] = hash
            }
        }
        return result
    }

    fun expectedHashForAsset(sha256SumsContent: String, assetFileName: String): String? {
        val normalizedTarget = assetFileName.trim().removePrefix("./")
        val targetBaseName = normalizedTarget.substringAfterLast('/')
        val entries = parseSha256Sums(sha256SumsContent)
        return entries[normalizedTarget]
            ?: entries.entries.firstOrNull { (name, _) ->
                name.substringAfterLast('/') == targetBaseName
            }?.value
    }

    fun computeSha256(file: File): String = file.inputStream().use { computeSha256(it) }

    fun computeSha256(input: InputStream): String {
        val digest = MessageDigest.getInstance("SHA-256")
        val buffer = ByteArray(8 * 1024)
        while (true) {
            val read = input.read(buffer)
            if (read <= 0) break
            digest.update(buffer, 0, read)
        }
        return digest.digest().joinToString(separator = "") { byte ->
            "%02x".format(byte.toInt() and 0xFF)
        }
    }

    fun verifyFile(
        file: File,
        sha256SumsContent: String,
        expectedAssetName: String,
    ): ChecksumVerificationResult {
        val expected = expectedHashForAsset(sha256SumsContent, expectedAssetName)
            ?: return ChecksumVerificationResult.MissingEntry(expectedAssetName)
        val actual = try {
            computeSha256(file)
        } catch (e: IOException) {
            return ChecksumVerificationResult.ReadError(e.message ?: "Unable to read downloaded APK")
        }
        return if (actual.equals(expected, ignoreCase = true)) {
            ChecksumVerificationResult.Match(actual)
        } else {
            ChecksumVerificationResult.Mismatch(expectedHex = expected, actualHex = actual)
        }
    }
}
