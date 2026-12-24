// The system-bar insets the shared chrome pads for, with the desktop's own
// WindowInsets getters (see platform-api's SystemInsets for why these are
// platform pieces). A computer has no system bars, so both are empty here.
package com.darkian.omnity.ui.components

import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.runtime.Composable
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/** The bottom padding the navigation bar takes: none on a computer. */
@Composable
fun navigationBarsBottomPadding(): Dp = 0.dp

/** [WindowInsets.safeDrawing] limited to [sides]: empty on a computer. */
@Composable
fun safeDrawingOnly(sides: WindowInsetsSides): WindowInsets = WindowInsets()
