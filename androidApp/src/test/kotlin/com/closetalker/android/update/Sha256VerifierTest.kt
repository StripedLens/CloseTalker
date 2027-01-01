package com.closetalker.android.update

import java.io.File
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull

class Sha256VerifierTest {

    @Test
    fun parsesStandardBinaryAndPrefixedSha256Sums() {
        val sampleHash1 = "a".repeat(64)
        val sampleHash2 = "B".repeat(64)
        val sums = """
            # Release checksums
            $sampleHash1  CloseTalker-v0.2.0.apk
            $sampleHash2 *./dist/CloseTalker-v0.2.0-debug.apk
            invalid-line-ignored
        """.trimIndent()

        val parsed = Sha256Verifier.parseSha256Sums(sums)
        assertEquals(2, parsed.size)
        assertEquals(sampleHash1, Sha256Verifier.expectedHashForAsset(sums, "CloseTalker-v0.2.0.apk"))
        assertEquals(sampleHash2.lowercase(), Sha256Verifier.expectedHashForAsset(sums, "CloseTalker-v0.2.0-debug.apk"))
        assertNull(Sha256Verifier.expectedHashForAsset(sums, "missing.apk"))
    }

    @Test
    fun verifiesMatchingMismatchingAndMissingEntries() {
        val tempDir = Files.createTempDirectory("closetalker-sha256-test").toFile()
        try {
            val apkFile = File(tempDir, "CloseTalker-v0.2.0.apk")
            apkFile.writeText("signed-apk-payload-bytes")
            val actualHash = Sha256Verifier.computeSha256(apkFile)
            assertEquals(64, actualHash.length)

            val validSums = "$actualHash  CloseTalker-v0.2.0.apk\n"
            val matchResult = Sha256Verifier.verifyFile(apkFile, validSums, "CloseTalker-v0.2.0.apk")
            val match = assertIs<ChecksumVerificationResult.Match>(matchResult)
            assertEquals(actualHash, match.actualHex)

            val badHash = "0".repeat(64)
            val badSums = "$badHash  CloseTalker-v0.2.0.apk\n"
            val mismatchResult = Sha256Verifier.verifyFile(apkFile, badSums, "CloseTalker-v0.2.0.apk")
            val mismatch = assertIs<ChecksumVerificationResult.Mismatch>(mismatchResult)
            assertEquals(badHash, mismatch.expectedHex)
            assertEquals(actualHash, mismatch.actualHex)

            val otherSums = "$actualHash  SomeOtherFile.apk\n"
            val missingResult = Sha256Verifier.verifyFile(apkFile, otherSums, "CloseTalker-v0.2.0.apk")
            val missing = assertIs<ChecksumVerificationResult.MissingEntry>(missingResult)
            assertEquals("CloseTalker-v0.2.0.apk", missing.assetName)
        } finally {
            tempDir.deleteRecursively()
        }
    }
}
