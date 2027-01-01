package com.closetalker.android.ui.theme

import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Typography
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/*
 * The single source of visual values for CloseTalker on Android. Screens use these names and never
 * write their own colors, sizes or text styles.
 */

object CloseTalkerColors {
    val Primary = Color(0xFF00685F)
    val OnPrimary = Color(0xFFFFFFFF)
    val PrimaryContainer = Color(0xFFCDF5EF)
    val OnPrimaryContainer = Color(0xFF00201D)

    /** Good states: connected, verified, delivered. */
    val Positive = Color(0xFF006E2D)
    val PositiveContainer = Color(0xFFD7F5DD)
    val OnPositiveContainer = Color(0xFF00210A)

    /** Needs attention, but nothing is lost. */
    val Caution = Color(0xFF8D4B00)
    val CautionContainer = Color(0xFFFFEBDD)
    val OnCautionContainer = Color(0xFF2F1500)

    val Error = Color(0xFFBA1A1A)
    val OnError = Color(0xFFFFFFFF)
    val ErrorContainer = Color(0xFFFFDAD6)
    val OnErrorContainer = Color(0xFF410002)

    val Background = Color(0xFFFAF8FF)
    val Surface = Color(0xFFFFFFFF)
    val SurfaceMuted = Color(0xFFEEF1F8)
    val OnSurface = Color(0xFF131B2E)
    val OnSurfaceMuted = Color(0xFF3D4947)
    val Outline = Color(0xFF6D7A77)
    val Divider = Color(0xFFD3DCDA)

    /** QR codes need the strongest contrast a camera can get. */
    val QrDark = Color(0xFF000000)
    val QrLight = Color(0xFFFFFFFF)

    val CameraBackdrop = Color(0xFF000000)
    val CameraFrame = Color(0xFFFFFFFF)
}

object CloseTalkerSpacing {
    val none = 0.dp
    val xxs = 2.dp
    val xs = 4.dp
    val sm = 8.dp
    val md = 12.dp
    val lg = 16.dp
    val xl = 24.dp
    val xxl = 32.dp
}

object CloseTalkerShapes {
    val small = RoundedCornerShape(8.dp)
    val card = RoundedCornerShape(16.dp)
    val button = RoundedCornerShape(12.dp)
    val bubble = RoundedCornerShape(18.dp)
    val pill = CircleShape
}

object CloseTalkerSizes {
    val hairline = 1.dp

    /** Smallest comfortable touch target. */
    val touchTarget = 48.dp
    val topBar = 64.dp
    val iconSmall = 16.dp
    val icon = 24.dp
    val avatar = 44.dp
    val emptyStateIcon = 48.dp
    val spinner = 20.dp
    val spinnerStroke = 2.dp
    val progressBar = 6.dp
    val signalBarWidth = 4.dp
    val signalBarHeights = listOf(5.dp, 9.dp, 13.dp, 17.dp)
    val badge = 20.dp
    val qrMax = 360.dp
    val qrThumbnail = 64.dp
    val qrQuietZone = 20.dp
    val scannerFrame = 260.dp
    val scannerFrameStroke = 3.dp
    val bubbleMaxWidth = 300.dp
    val contentMaxWidth = 600.dp
    val releaseNotesMaxHeight = 200.dp
}

val CloseTalkerTypography = Typography(
    headlineLarge = textStyle(28, 36, FontWeight.Bold),
    headlineMedium = textStyle(24, 32, FontWeight.SemiBold),
    titleLarge = textStyle(20, 28, FontWeight.SemiBold),
    titleMedium = textStyle(16, 24, FontWeight.SemiBold),
    bodyLarge = textStyle(16, 24, FontWeight.Normal),
    bodyMedium = textStyle(14, 20, FontWeight.Normal),
    bodySmall = textStyle(13, 18, FontWeight.Normal),
    labelLarge = textStyle(15, 20, FontWeight.SemiBold),
    labelMedium = textStyle(13, 16, FontWeight.Medium),
    labelSmall = textStyle(12, 16, FontWeight.Medium),
)

object CloseTalkerText {
    /** Peer codes, versions and other text people compare character by character. */
    val code = TextStyle(
        fontFamily = FontFamily.Monospace,
        fontWeight = FontWeight.SemiBold,
        fontSize = 14.sp,
        lineHeight = 20.sp,
    )
    val codeLarge = code.copy(fontSize = 22.sp, lineHeight = 30.sp, letterSpacing = 1.sp)
}

private fun textStyle(size: Int, lineHeight: Int, weight: FontWeight) = TextStyle(
    fontFamily = FontFamily.SansSerif,
    fontWeight = weight,
    fontSize = size.sp,
    lineHeight = lineHeight.sp,
)
