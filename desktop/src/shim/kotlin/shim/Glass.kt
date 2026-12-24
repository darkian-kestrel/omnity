// The phone's glass (app's ui/components/Glass.kt), as the shared interface files in
// :shared call it: the same signatures, defaults included, so the shared code links
// against this file's facade on the desktop exactly as it links against the phone's.
// The desktop draws no lens (Liquid Glass needs the phone's runtime shaders): its glass
// is the frosted look, and nothing provides a backdrop. See Downloads.kt for why these
// files sit here rather than under their packages' folders.
package com.darkian.omnity.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.unit.dp
import com.darkian.omnity.data.settings.AppSettings
import com.darkian.omnity.data.settings.GlassStyle
import dev.chrisbanes.haze.HazeState
import dev.chrisbanes.haze.HazeStyle
import dev.chrisbanes.haze.HazeTint
import dev.chrisbanes.haze.hazeEffect

/** The content layer that floating glass blurs, provided by the window. */
val LocalHazeState = staticCompositionLocalOf<HazeState?> { null }

/**
 * Liquid Glass's recorded layer on the phone. The desktop has no lens shaders,
 * so nothing provides one and the chrome draws its frosted look.
 */
val LocalBackdrop = staticCompositionLocalOf<Any?> { null }

/** Liquid Glass needs the phone's runtime shaders. */
@Composable
fun liquidGlassOn(): Boolean = false

/**
 * The phone's glass: Liquid Glass, as the web player's (the Liquid Glass style, the default),
 * with blur on; Frosted (once called Liquid) is the frost alone here, as the desktop has no
 * lens for Apple's look: what's behind, blurred through Haze, with the same hairline edge.
 * Solid with blur reduced or with nothing behind to blur. [touchResponse] and [swell] are
 * the phone's touch answers; a computer has no touch to answer.
 */
@Composable
fun Modifier.glass(
    shape: Shape,
    tint: Color = MaterialTheme.colorScheme.surfaceContainerHigh,
    touchResponse: Boolean = true,
    swell: Boolean = true,
): Modifier {
    val ui by AppSettings.ui.collectAsState()
    val haze = LocalHazeState.current
    val edge = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.10f)
    val dark = MaterialTheme.colorScheme.surface.luminance() <= 0.5f
    if (haze != null && !ui.reduceBlur && ui.glassStyle == GlassStyle.WEB) {
        val film = if (tint.alpha < 1f) tint.copy(alpha = minOf(tint.alpha, 0.55f)) else tint.copy(alpha = if (dark) 0.42f else 0.5f)
        return this.liquidGlass(haze, shape, film).clip(shape)
    }
    val base = this.clip(shape)
    val filled = if (haze == null || ui.reduceBlur) {
        base.background(if (tint.alpha < 1f) tint else tint.copy(alpha = 0.96f))
    } else {
        base.hazeEffect(
            state = haze,
            style = HazeStyle(
                backgroundColor = MaterialTheme.colorScheme.background,
                tint = HazeTint(if (tint.alpha < 1f) tint else tint.copy(alpha = FROST_FILM)),
                blurRadius = FROST_BLUR,
                noiseFactor = 0f,
            ),
        )
    }
    return filled.border(0.75.dp, edge, shape)
}

/** Frosted's frost, as the phone draws it without a lens. */
private val FROST_BLUR = 20.dp
private const val FROST_FILM = 0.30f

/** The phone's recording for a raised lens to bend; the desktop has no lens shaders, so none. */
class LensSource private constructor()

@Composable
fun rememberLensSource(): LensSource? = null

fun Modifier.lensSource(source: LensSource?): Modifier = this

/** A raised piece of clear glass: on the desktop, a clear face with a light sheen. */
fun Modifier.raisedLens(source: LensSource?, shape: Shape, dark: Boolean): Modifier =
    this.clip(shape).background(
        androidx.compose.ui.graphics.Brush.verticalGradient(listOf(Color.White.copy(alpha = 0.12f), Color.White.copy(alpha = 0.02f), Color.White.copy(alpha = 0.06f)))
    )
