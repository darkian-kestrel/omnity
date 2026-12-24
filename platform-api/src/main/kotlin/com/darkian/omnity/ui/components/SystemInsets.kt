package com.darkian.omnity.ui.components

import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.runtime.Composable
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/**
 * The system-bar insets the shared chrome pads for. The WindowInsets companion
 * getters (navigationBars, safeDrawing) are platform actuals: compiled against
 * CMP they live in a skiko file class that AndroidX does not have, and against
 * AndroidX in an android file class CMP does not have, so the shared code must
 * not call them itself. Each platform implements these two (app's
 * SystemInsets.kt, the desktop's shim of the same name) with its own getters.
 */

/** The bottom padding the navigation bar (or gestures area) takes. */
@Composable
fun navigationBarsBottomPadding(): Dp = 0.dp

/** [WindowInsets.safeDrawing] limited to [sides]. */
@Composable
fun safeDrawingOnly(sides: WindowInsetsSides): WindowInsets = WindowInsets()
