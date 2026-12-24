package com.darkian.omnity.ui.components

import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.runtime.Composable
import androidx.compose.ui.unit.Dp

/** The bottom padding the navigation bar (or gestures area) takes. See platform-api SystemInsets. */
@Composable
fun navigationBarsBottomPadding(): Dp = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()

/** [WindowInsets.safeDrawing] limited to [sides]. */
@Composable
fun safeDrawingOnly(sides: WindowInsetsSides): WindowInsets = WindowInsets.safeDrawing.only(sides)
