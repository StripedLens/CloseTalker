package com.closetalker.android.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp

/**
 * Design tokens adapted from the approved CloseTalker Onboarding Stitch mockup.
 */
object CloseTalkerColors {
    val Surface = Color(0xFFFAF8FF)
    val SurfaceContainerLowest = Color(0xFFFFFFFF)
    val SurfaceContainerLow = Color(0xFFF2F3FF)
    val SurfaceContainer = Color(0xFFEAEDFF)
    val OnSurface = Color(0xFF131B2E)
    val OnSurfaceVariant = Color(0xFF434655)
    val Outline = Color(0xFF747686)
    val OutlineVariant = Color(0xFFC4C5D7)
    val Primary = Color(0xFF0037B0)
    val PrimaryContainer = Color(0xFF1D4ED8)
    val OnPrimary = Color(0xFFFFFFFF)
    val Secondary = Color(0xFF006C49)
    val SecondaryContainer = Color(0xFF6CF8BB)
    val Error = Color(0xFFBA1A1A)
    val ErrorContainer = Color(0xFFFFDAD6)
    val OnErrorContainer = Color(0xFF93000A)
}

private val CloseTalkerLightColorScheme = lightColorScheme(
    primary = CloseTalkerColors.PrimaryContainer,
    onPrimary = CloseTalkerColors.OnPrimary,
    primaryContainer = CloseTalkerColors.PrimaryContainer,
    onPrimaryContainer = CloseTalkerColors.OnPrimary,
    secondary = CloseTalkerColors.Secondary,
    onSecondary = Color.White,
    secondaryContainer = CloseTalkerColors.SecondaryContainer,
    onSecondaryContainer = CloseTalkerColors.Secondary,
    background = CloseTalkerColors.Surface,
    onBackground = CloseTalkerColors.OnSurface,
    surface = CloseTalkerColors.Surface,
    onSurface = CloseTalkerColors.OnSurface,
    surfaceVariant = CloseTalkerColors.SurfaceContainerLow,
    onSurfaceVariant = CloseTalkerColors.OnSurfaceVariant,
    outline = CloseTalkerColors.Outline,
    outlineVariant = CloseTalkerColors.OutlineVariant,
    error = CloseTalkerColors.Error,
    errorContainer = CloseTalkerColors.ErrorContainer,
    onErrorContainer = CloseTalkerColors.OnErrorContainer,
)

private val CloseTalkerTypography = Typography(
    headlineLarge = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Bold,
        fontSize = 28.sp,
        lineHeight = 36.sp,
        letterSpacing = (-0.5).sp,
    ),
    headlineMedium = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.SemiBold,
        fontSize = 24.sp,
        lineHeight = 32.sp,
        letterSpacing = (-0.3).sp,
    ),
    titleMedium = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.SemiBold,
        fontSize = 16.sp,
        lineHeight = 24.sp,
    ),
    bodyLarge = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Normal,
        fontSize = 16.sp,
        lineHeight = 24.sp,
    ),
    bodyMedium = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Normal,
        fontSize = 14.sp,
        lineHeight = 20.sp,
    ),
    labelLarge = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.SemiBold,
        fontSize = 14.sp,
        lineHeight = 20.sp,
        letterSpacing = 0.1.sp,
    ),
    labelSmall = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Medium,
        fontSize = 12.sp,
        lineHeight = 16.sp,
        letterSpacing = 0.2.sp,
    ),
)

@Composable
fun CloseTalkerTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = CloseTalkerLightColorScheme,
        typography = CloseTalkerTypography,
        content = content,
    )
}
