package com.closetalker.android.ui

import com.closetalker.core.identity.InMemoryDeviceKeyStorage
import com.closetalker.core.identity.PeerIdentityCodec
import com.closetalker.core.identity.QrCodeMatrix
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class QrAnalyzerTest {

    /** Draws the code as a camera's brightness plane, with padding at the end of each row. */
    private fun frame(text: String, cell: Int, width: Int, height: Int, stride: Int): ByteArray {
        val matrix = QrCodeMatrix.encode(text)
        val left = (width - matrix.size * cell) / 2
        val top = (height - matrix.size * cell) / 2
        // The camera leaves out the padding after the last row.
        return ByteArray(stride * (height - 1) + width) { index ->
            val x = index % stride - left
            val y = index / stride - top
            val inside = x >= 0 && y >= 0 && x < matrix.size * cell && y < matrix.size * cell
            if (inside && matrix.isDark(x / cell, y / cell)) 30 else 220.toByte()
        }
    }

    @Test
    fun readsTheCodesThisAppShowsIncludingTheLongestOnes() {
        val chatKey = ByteArray(65) { if (it == 0) 4 else (it * 37).toByte() }
        listOf("Sam", "Zoë 🎉", "N".repeat(64)).forEach { name ->
            repeat(3) {
                val link = PeerIdentityCodec.encodeQrPayload(InMemoryDeviceKeyStorage().getOrCreateKeyPairs(), name, chatKey)
                val luminance = frame(link, cell = 7, width = 1280, height = 720, stride = 1344)
                assertEquals(link, QrAnalyzer {}.decode(luminance, rowStride = 1344, width = 1280, height = 720))
            }
        }
    }

    @Test
    fun aFrameWithoutACodeIsIgnored() {
        assertNull(QrAnalyzer {}.decode(ByteArray(640 * 480) { 128.toByte() }, rowStride = 640, width = 640, height = 480))
    }
}
