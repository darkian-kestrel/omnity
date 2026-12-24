// The phone's Poster layout (app's ui/components/Poster.kt), as far as the desktop's
// own pages reach for it. The desktop has its own window and pages and no Poster
// layout, so it is always off here. The smoke and round constants live in :shared
// (PosterConstants.kt), which the shared dock reads. See Glass.kt for why these
// files sit here.
package com.darkian.omnity.ui.components

import androidx.compose.runtime.Composable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape

@Composable
internal fun posterLayout(): Boolean = false

/** The Poster layout's smoked glass; on the desktop, the frosted glass. */
@Composable
internal fun Modifier.posterSmoke(shape: Shape): Modifier = glass(shape)

/** What's drawn on the Poster layout's smoked glass. */
internal object PosterInk {
    val on = Color.White
    val off = Color.White.copy(alpha = 0.62f)
}

/** How far the Poster chrome is folded by a scroll; never on the desktop. */
internal val LocalPosterFold = staticCompositionLocalOf<() -> Float> { { 0f } }
