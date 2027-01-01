package com.closetalker.android.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable

private val ColorScheme = lightColorScheme(
    primary = CloseTalkerColors.Primary,
    onPrimary = CloseTalkerColors.OnPrimary,
    primaryContainer = CloseTalkerColors.PrimaryContainer,
    onPrimaryContainer = CloseTalkerColors.OnPrimaryContainer,
    secondary = CloseTalkerColors.Positive,
    secondaryContainer = CloseTalkerColors.PrimaryContainer,
    onSecondaryContainer = CloseTalkerColors.OnPrimaryContainer,
    tertiary = CloseTalkerColors.Caution,
    error = CloseTalkerColors.Error,
    onError = CloseTalkerColors.OnError,
    errorContainer = CloseTalkerColors.ErrorContainer,
    onErrorContainer = CloseTalkerColors.OnErrorContainer,
    background = CloseTalkerColors.Background,
    onBackground = CloseTalkerColors.OnSurface,
    surface = CloseTalkerColors.Background,
    onSurface = CloseTalkerColors.OnSurface,
    surfaceVariant = CloseTalkerColors.SurfaceMuted,
    onSurfaceVariant = CloseTalkerColors.OnSurfaceMuted,
    surfaceContainer = CloseTalkerColors.Surface,
    surfaceContainerHigh = CloseTalkerColors.Surface,
    surfaceContainerHighest = CloseTalkerColors.SurfaceMuted,
    outline = CloseTalkerColors.Outline,
    outlineVariant = CloseTalkerColors.Divider,
)

@Composable
fun CloseTalkerTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = ColorScheme,
        typography = CloseTalkerTypography,
        shapes = Shapes(
            small = CloseTalkerShapes.small,
            medium = CloseTalkerShapes.button,
            large = CloseTalkerShapes.card,
        ),
        content = content,
    )
}
