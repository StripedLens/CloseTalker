package com.closetalker.android.ui

import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.union
import androidx.compose.runtime.Composable

/**
 * Shared edge-to-edge window inset definitions for CloseTalker Android screens.
 *
 * Uses [WindowInsets.systemBars] unioned with [WindowInsets.displayCutout] so portrait notches,
 * punch-hole cutouts, 3-button navigation bars, gesture navigation bars, and landscape side bars
 * are handled consistently without adding external dependencies.
 */
internal object CloseTalkerWindowInsets {

    /**
     * Insets passed to Material 3 [androidx.compose.material3.Scaffold]'s `contentWindowInsets`.
     * Covers status bars, navigation bars, and display cutouts on all sides while leaving IME
     * handling to explicit `consumeWindowInsets(innerPadding) + imePadding()` or bottom bars so
     * keyboard insets are never double-padded.
     */
    val scaffoldContentInsets: WindowInsets
        @Composable get() = WindowInsets.systemBars.union(WindowInsets.displayCutout)

    /**
     * Insets for full-bleed top app bars: pads content below the status bar and top display
     * cutout, and inward from horizontal display cutouts or landscape navigation bars.
     */
    val topBarInsets: WindowInsets
        @Composable get() = WindowInsets.systemBars
            .union(WindowInsets.displayCutout)
            .only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal)

    /**
     * Insets for full-bleed bottom navigation bars: pads content above 3-button or gesture
     * navigation bars and inward from horizontal display cutouts or landscape navigation bars.
     */
    val bottomBarInsets: WindowInsets
        @Composable get() = WindowInsets.systemBars
            .union(WindowInsets.displayCutout)
            .only(WindowInsetsSides.Bottom + WindowInsetsSides.Horizontal)

    /**
     * Insets for primary bottom CTA bars that should sit cleanly above both navigation bars and
     * the software keyboard (IME) using union (max) semantics to prevent double-padding.
     */
    val bottomBarWithImeInsets: WindowInsets
        @Composable get() = WindowInsets.systemBars
            .union(WindowInsets.displayCutout)
            .union(WindowInsets.ime)
            .only(WindowInsetsSides.Bottom + WindowInsetsSides.Horizontal)
}
