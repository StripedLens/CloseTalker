package com.closetalker.android.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.closetalker.android.ui.theme.CloseTalkerColors
import com.closetalker.core.identity.QrCodeMatrix

/**
 * Crisp black-and-white offline QR code renderer powered by [QrCodeMatrix].
 */
@Composable
fun QrCodeView(
    payload: String,
    modifier: Modifier = Modifier,
    innerPadding: Dp = 6.dp,
    contentDescriptionText: String = "Peer identity QR code",
) {
    val matrix = remember(payload) { QrCodeMatrix.encode(payload) }
    Box(
        modifier = modifier
            .background(CloseTalkerColors.SurfaceContainerLowest, RoundedCornerShape(8.dp))
            .border(1.dp, CloseTalkerColors.OutlineVariant, RoundedCornerShape(8.dp))
            .padding(innerPadding)
            .semantics { contentDescription = contentDescriptionText },
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val moduleCount = matrix.size
            val cellSize = minOf(size.width, size.height) / moduleCount.toFloat()
            val offsetX = (size.width - cellSize * moduleCount) / 2f
            val offsetY = (size.height - cellSize * moduleCount) / 2f

            drawRect(color = Color.White, size = size)

            for (y in 0 until moduleCount) {
                for (x in 0 until moduleCount) {
                    if (matrix.isDark(x, y)) {
                        drawRect(
                            color = CloseTalkerColors.OnSurface,
                            topLeft = Offset(offsetX + x * cellSize, offsetY + y * cellSize),
                            size = Size(cellSize + 0.5f, cellSize + 0.5f),
                        )
                    }
                }
            }
        }
    }
}
