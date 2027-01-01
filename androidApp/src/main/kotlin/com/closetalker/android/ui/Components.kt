package com.closetalker.android.ui

import androidx.annotation.DrawableRes
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import com.closetalker.android.ui.theme.CloseTalkerColors
import com.closetalker.android.ui.theme.CloseTalkerShapes
import com.closetalker.android.ui.theme.CloseTalkerSizes
import com.closetalker.android.ui.theme.CloseTalkerSpacing

@Composable
internal fun AppCard(
    modifier: Modifier = Modifier,
    content: @Composable ColumnScope.() -> Unit,
) {
    Surface(
        shape = CloseTalkerShapes.card,
        color = CloseTalkerColors.Surface,
        border = BorderStroke(CloseTalkerSizes.hairline, CloseTalkerColors.Divider),
        modifier = modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier.padding(CloseTalkerSpacing.lg),
            verticalArrangement = Arrangement.spacedBy(CloseTalkerSpacing.md),
            content = content,
        )
    }
}

/** A card that is one button, so screen readers announce it once. */
@Composable
internal fun TappableCard(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    content: @Composable RowScope.() -> Unit,
) {
    Surface(
        onClick = onClick,
        shape = CloseTalkerShapes.card,
        color = CloseTalkerColors.Surface,
        border = BorderStroke(CloseTalkerSizes.hairline, CloseTalkerColors.Divider),
        modifier = modifier.fillMaxWidth(),
    ) {
        Row(
            modifier = Modifier.padding(CloseTalkerSpacing.lg),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(CloseTalkerSpacing.md),
        ) {
            content()
        }
    }
}

@Composable
internal fun SectionTitle(text: String, modifier: Modifier = Modifier) {
    Text(
        text = text,
        style = MaterialTheme.typography.titleMedium,
        color = CloseTalkerColors.OnSurface,
        modifier = modifier.semantics { heading() },
    )
}

@Composable
internal fun PrimaryButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    destructive: Boolean = false,
    icon: Painter? = null,
) {
    Button(
        onClick = onClick,
        enabled = enabled,
        shape = CloseTalkerShapes.button,
        colors = ButtonDefaults.buttonColors(
            containerColor = if (destructive) CloseTalkerColors.Error else CloseTalkerColors.Primary,
            contentColor = if (destructive) CloseTalkerColors.OnError else CloseTalkerColors.OnPrimary,
        ),
        modifier = modifier.heightIn(min = CloseTalkerSizes.touchTarget),
    ) {
        ButtonContent(text, icon)
    }
}

@Composable
internal fun SecondaryButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    destructive: Boolean = false,
    icon: Painter? = null,
) {
    val color = if (destructive) CloseTalkerColors.Error else CloseTalkerColors.Primary
    OutlinedButton(
        onClick = onClick,
        enabled = enabled,
        shape = CloseTalkerShapes.button,
        border = BorderStroke(CloseTalkerSizes.hairline, if (enabled) color else CloseTalkerColors.Divider),
        colors = ButtonDefaults.outlinedButtonColors(contentColor = color),
        modifier = modifier.heightIn(min = CloseTalkerSizes.touchTarget),
    ) {
        ButtonContent(text, icon)
    }
}

@Composable
private fun ButtonContent(text: String, icon: Painter?) {
    if (icon != null) {
        Icon(icon, contentDescription = null, modifier = Modifier.size(CloseTalkerSizes.spinner))
        Spacer(Modifier.width(CloseTalkerSpacing.sm))
    }
    Text(text, style = MaterialTheme.typography.labelLarge, textAlign = TextAlign.Center)
}

internal enum class NoticeTone(
    val container: Color,
    val content: Color,
    val accent: Color,
    val icon: ImageVector,
) {
    INFO(
        CloseTalkerColors.PrimaryContainer,
        CloseTalkerColors.OnPrimaryContainer,
        CloseTalkerColors.Primary,
        Icons.Filled.Info,
    ),
    GOOD(
        CloseTalkerColors.PositiveContainer,
        CloseTalkerColors.OnPositiveContainer,
        CloseTalkerColors.Positive,
        Icons.Filled.CheckCircle,
    ),
    CAUTION(
        CloseTalkerColors.CautionContainer,
        CloseTalkerColors.OnCautionContainer,
        CloseTalkerColors.Caution,
        Icons.Filled.Warning,
    ),
    DANGER(
        CloseTalkerColors.ErrorContainer,
        CloseTalkerColors.OnErrorContainer,
        CloseTalkerColors.Error,
        Icons.Filled.Warning,
    ),
}

/** Something the user should know, with the one action that resolves it. */
@Composable
internal fun Notice(
    tone: NoticeTone,
    message: String,
    modifier: Modifier = Modifier,
    title: String? = null,
    actionLabel: String? = null,
    onAction: () -> Unit = {},
) {
    Surface(
        shape = CloseTalkerShapes.card,
        color = tone.container,
        contentColor = tone.content,
        modifier = modifier.fillMaxWidth(),
    ) {
        Row(
            modifier = Modifier.padding(CloseTalkerSpacing.lg),
            horizontalArrangement = Arrangement.spacedBy(CloseTalkerSpacing.md),
        ) {
            Icon(tone.icon, contentDescription = null, tint = tone.accent, modifier = Modifier.size(CloseTalkerSizes.icon))
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(CloseTalkerSpacing.xs),
            ) {
                title?.let { Text(it, style = MaterialTheme.typography.titleMedium) }
                Text(message, style = MaterialTheme.typography.bodyMedium)
                if (actionLabel != null) {
                    PrimaryButton(
                        text = actionLabel,
                        onClick = onAction,
                        modifier = Modifier.padding(top = CloseTalkerSpacing.sm),
                    )
                }
            }
        }
    }
}

@Composable
internal fun VerifiedLabel(modifier: Modifier = Modifier) {
    Row(
        modifier = modifier,
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(CloseTalkerSpacing.xs),
    ) {
        Icon(
            Icons.Filled.CheckCircle,
            contentDescription = null,
            tint = CloseTalkerColors.Positive,
            modifier = Modifier.size(CloseTalkerSizes.iconSmall),
        )
        Text("Verified", style = MaterialTheme.typography.labelSmall, color = CloseTalkerColors.Positive)
    }
}

/** First letter of a name. Decorative, because the name is always next to it. */
@Composable
internal fun Avatar(name: String) {
    Box(
        modifier = Modifier
            .size(CloseTalkerSizes.avatar)
            .clip(CloseTalkerShapes.pill)
            .background(CloseTalkerColors.PrimaryContainer)
            .clearAndSetSemantics {},
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = name.trim().let { if (it.isEmpty()) "?" else it.substring(0, it.offsetByCodePoints(0, 1)).uppercase() },
            style = MaterialTheme.typography.titleMedium,
            color = CloseTalkerColors.OnPrimaryContainer,
        )
    }
}

@Composable
internal fun EmptyState(
    @DrawableRes icon: Int,
    title: String,
    message: String,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(vertical = CloseTalkerSpacing.xxl, horizontal = CloseTalkerSpacing.lg),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(CloseTalkerSpacing.sm),
    ) {
        Icon(
            painterResource(icon),
            contentDescription = null,
            tint = CloseTalkerColors.Primary,
            modifier = Modifier.size(CloseTalkerSizes.emptyStateIcon),
        )
        Text(title, style = MaterialTheme.typography.titleMedium, textAlign = TextAlign.Center)
        Text(
            message,
            style = MaterialTheme.typography.bodyMedium,
            color = CloseTalkerColors.OnSurfaceMuted,
            textAlign = TextAlign.Center,
        )
    }
}

@Composable
internal fun BackButton(onClick: () -> Unit, tint: Color = CloseTalkerColors.OnSurface) {
    IconButton(onClick = onClick, modifier = Modifier.size(CloseTalkerSizes.touchTarget)) {
        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back", tint = tint)
    }
}

@Composable
internal fun iconPainter(image: ImageVector): Painter = rememberVectorPainter(image)
