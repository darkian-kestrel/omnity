package com.darkian.omnity.ui.components

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape

/**
 * The phone's glass, as the shared interface files call it. The phone draws
 * Liquid Glass in Glass.kt (app), the desktop draws its frosted glass in
 * its shim of the same name; both carry these signatures, defaults included.
 * LocalBackdrop's value type differs (the phone's Backdrop, nothing on the
 * desktop) and is erased at run time: the shared code only asks whether
 * one is there.
 */
val LocalBackdrop = staticCompositionLocalOf<Any?> { null }

/** What a raised lens bends; opaque to the shared code, which only hands it between the three calls below. */
class LensSource private constructor()

/** Liquid Glass needs the phone's runtime shaders; never on the desktop. */
@Composable
fun liquidGlassOn(): Boolean = false

/** The glass face; a see-through [tint] is its film, an opaque one the colour a frost is washed with. */
@Composable
fun Modifier.glass(
    shape: Shape,
    tint: Color = MaterialTheme.colorScheme.surfaceContainerHigh,
    touchResponse: Boolean = true,
    swell: Boolean = true,
): Modifier = this

/** A [LensSource], or null where a lens can't bend what's behind. */
@Composable
fun rememberLensSource(): LensSource? = null

/** Records this control for a raised lens over it; nothing without a [source]. */
fun Modifier.lensSource(source: LensSource?): Modifier = this

/** A raised piece of clear glass in [shape]. */
fun Modifier.raisedLens(source: LensSource?, shape: Shape, dark: Boolean): Modifier = this
