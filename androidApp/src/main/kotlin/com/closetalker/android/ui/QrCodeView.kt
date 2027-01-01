package com.closetalker.android.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import com.closetalker.android.ui.theme.CloseTalkerColors
import com.closetalker.android.ui.theme.CloseTalkerShapes
import com.closetalker.core.identity.QrCodeMatrix

/** Draws a QR code on whole pixels, which keeps dense codes sharp enough to scan. */
@Composable
fun QrCodeView(
    payload: String,
    quietZone: Dp,
    description: String,
    modifier: Modifier = Modifier,
) {
    val matrix = remember(payload) { QrCodeMatrix.encode(payload) }
    Box(
        modifier = modifier
            .background(CloseTalkerColors.QrLight, CloseTalkerShapes.small)
            .padding(quietZone)
            .semantics { contentDescription = description },
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val available = minOf(size.width, size.height)
            val cell = (available / matrix.size).let { if (it >= 1f) it.toInt().toFloat() else it }
            val left = ((size.width - cell * matrix.size) / 2f).toInt().toFloat()
            val top = ((size.height - cell * matrix.size) / 2f).toInt().toFloat()
            for (y in 0 until matrix.size) {
                for (x in 0 until matrix.size) {
                    if (matrix.isDark(x, y)) {
                        drawRect(CloseTalkerColors.QrDark, Offset(left + x * cell, top + y * cell), Size(cell, cell))
                    }
                }
            }
        }
    }
}
