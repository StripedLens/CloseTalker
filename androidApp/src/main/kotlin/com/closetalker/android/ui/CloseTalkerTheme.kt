package com.closetalker.android.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

object CloseTalkerColors {
    val Primary = Color(0xFF00685F)
    val OnPrimary = Color(0xFFFFFFFF)
    val PrimaryContainer = Color(0xFF008378)
    val PrimaryFixed = Color(0xFF89F5E7)
    val OnPrimaryFixed = Color(0xFF00201D)

    val Secondary = Color(0xFF006E2D)
    val SecondaryContainer = Color(0xFF7CF994)

    val Tertiary = Color(0xFF8D4B00)
    val TertiaryFixed = Color(0xFFFFDCC3)
    val TertiaryFixedDim = Color(0xFFFFB77D)
    val OnTertiaryFixed = Color(0xFF2F1500)

    val Error = Color(0xFFBA1A1A)
    val ErrorContainer = Color(0xFFFFDAD6)
    val OnErrorContainer = Color(0xFF93000A)

    val Surface = Color(0xFFFAF8FF)
    val SurfaceContainerLowest = Color(0xFFFFFFFF)
    val SurfaceContainerLow = Color(0xFFF2F3FF)
    val SurfaceVariant = Color(0xFFDAE2FD)
    val OnSurface = Color(0xFF131B2E)
    val OnSurfaceVariant = Color(0xFF3D4947)
    val OutlineVariant = Color(0xFFBCC9C6)
}

private val CloseTalkerLightColorScheme = lightColorScheme(
    primary = CloseTalkerColors.Primary,
    onPrimary = CloseTalkerColors.OnPrimary,
    primaryContainer = CloseTalkerColors.PrimaryContainer,
    secondary = CloseTalkerColors.Secondary,
    tertiary = CloseTalkerColors.Tertiary,
    error = CloseTalkerColors.Error,
    errorContainer = CloseTalkerColors.ErrorContainer,
    onErrorContainer = CloseTalkerColors.OnErrorContainer,
    background = CloseTalkerColors.Surface,
    onBackground = CloseTalkerColors.OnSurface,
    surface = CloseTalkerColors.Surface,
    onSurface = CloseTalkerColors.OnSurface,
    surfaceVariant = CloseTalkerColors.SurfaceContainerLow,
    onSurfaceVariant = CloseTalkerColors.OnSurfaceVariant,
    outlineVariant = CloseTalkerColors.OutlineVariant,
)

@Composable
fun CloseTalkerTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = CloseTalkerLightColorScheme,
        content = content,
    )
}
