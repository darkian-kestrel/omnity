// Nothing Phone global theme, ported from Nothing Modes (GPL-3.0).
//
// Source: Nothing Modes, ui/theme/{NothingModesTheme,NothingTypography,
// NothingShapes,NothingSpacing}.kt and ui/res/font/{doto,space_grotesk,
// space_mono_regular,space_mono_bold}.ttf, at commit
// 5bc79e99113893ccfbbdb95b6f33ab166158820e (recorded in the v1.11.5 workflow).
// Omnity and Nothing Modes are both GPL-3.0; this port keeps the reference
// palettes, typography, shapes and spacing verbatim (package/R adjusted) and
// adds Nothing's mono tokens as the island palette (see dynamicisland Theme.kt).
// Fonts: Space Grotesk / Space Mono (OFL), Doto (SIL OFL 1.1).
package com.darkian.omnity.ui.theme

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.ui.text.ExperimentalTextApi
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.darkian.omnity.R

// Pure Nothing Modes 3.0 palette. Dark (OLED): #000 canvas, #111114 modules.
// Light (Warm Paper): #F3F3EF canvas, white modules, #111114 ink.
// Crimson #D71921 is reserved as the live/urgent signal colour.
val NothingDarkScheme = darkColorScheme(
    primary = androidx.compose.ui.graphics.Color(0xFFFFFFFF),
    onPrimary = androidx.compose.ui.graphics.Color(0xFF09090B),
    primaryContainer = androidx.compose.ui.graphics.Color(0xFF1A1A1F),
    onPrimaryContainer = androidx.compose.ui.graphics.Color(0xFFFFFFFF),
    secondary = androidx.compose.ui.graphics.Color(0xFFE8E8EC),
    onSecondary = androidx.compose.ui.graphics.Color(0xFF09090B),
    secondaryContainer = androidx.compose.ui.graphics.Color(0xFF1A1A1F),
    onSecondaryContainer = androidx.compose.ui.graphics.Color(0xFFE8E8EC),
    tertiary = androidx.compose.ui.graphics.Color(0xFFD71921),
    onTertiary = androidx.compose.ui.graphics.Color(0xFFFFFFFF),
    tertiaryContainer = androidx.compose.ui.graphics.Color(0xFF330C0E),
    onTertiaryContainer = androidx.compose.ui.graphics.Color(0xFFFF6B70),
    background = androidx.compose.ui.graphics.Color(0xFF000000),
    onBackground = androidx.compose.ui.graphics.Color(0xFFFFFFFF),
    surface = androidx.compose.ui.graphics.Color(0xFF111114),
    onSurface = androidx.compose.ui.graphics.Color(0xFFFFFFFF),
    surfaceVariant = androidx.compose.ui.graphics.Color(0xFF1A1A1F),
    onSurfaceVariant = androidx.compose.ui.graphics.Color(0xFF94949C),
    outline = androidx.compose.ui.graphics.Color(0xFF2C2C34),
    outlineVariant = androidx.compose.ui.graphics.Color(0xFF1E1E24),
    error = androidx.compose.ui.graphics.Color(0xFFD71921),
    onError = androidx.compose.ui.graphics.Color(0xFFFFFFFF),
    errorContainer = androidx.compose.ui.graphics.Color(0xFF330C0E),
    onErrorContainer = androidx.compose.ui.graphics.Color(0xFFFF6B70),
    inverseSurface = androidx.compose.ui.graphics.Color(0xFFFFFFFF),
    inverseOnSurface = androidx.compose.ui.graphics.Color(0xFF09090B),
    surfaceTint = androidx.compose.ui.graphics.Color(0xFF000000),
    surfaceBright = androidx.compose.ui.graphics.Color(0xFF24242B),
    surfaceDim = androidx.compose.ui.graphics.Color(0xFF000000),
    surfaceContainerLowest = androidx.compose.ui.graphics.Color(0xFF000000),
    surfaceContainerLow = androidx.compose.ui.graphics.Color(0xFF0C0C0F),
    surfaceContainer = androidx.compose.ui.graphics.Color(0xFF111114),
    surfaceContainerHigh = androidx.compose.ui.graphics.Color(0xFF1A1A1F),
    surfaceContainerHighest = androidx.compose.ui.graphics.Color(0xFF24242B),
)

val NothingLightScheme = lightColorScheme(
    primary = androidx.compose.ui.graphics.Color(0xFF111114),
    onPrimary = androidx.compose.ui.graphics.Color(0xFFFFFFFF),
    primaryContainer = androidx.compose.ui.graphics.Color(0xFFEAEAE4),
    onPrimaryContainer = androidx.compose.ui.graphics.Color(0xFF111114),
    secondary = androidx.compose.ui.graphics.Color(0xFF1E1E24),
    onSecondary = androidx.compose.ui.graphics.Color(0xFFFFFFFF),
    secondaryContainer = androidx.compose.ui.graphics.Color(0xFFEAEAE4),
    onSecondaryContainer = androidx.compose.ui.graphics.Color(0xFF111114),
    tertiary = androidx.compose.ui.graphics.Color(0xFFD71921),
    onTertiary = androidx.compose.ui.graphics.Color(0xFFFFFFFF),
    tertiaryContainer = androidx.compose.ui.graphics.Color(0xFFFCE8E9),
    onTertiaryContainer = androidx.compose.ui.graphics.Color(0xFFD71921),
    background = androidx.compose.ui.graphics.Color(0xFFF3F3EF),
    onBackground = androidx.compose.ui.graphics.Color(0xFF111114),
    surface = androidx.compose.ui.graphics.Color(0xFFFFFFFF),
    onSurface = androidx.compose.ui.graphics.Color(0xFF111114),
    surfaceVariant = androidx.compose.ui.graphics.Color(0xFFEAEAE4),
    onSurfaceVariant = androidx.compose.ui.graphics.Color(0xFF62626A),
    outline = androidx.compose.ui.graphics.Color(0xFFCCCCC4),
    outlineVariant = androidx.compose.ui.graphics.Color(0xFFE2E2DA),
    error = androidx.compose.ui.graphics.Color(0xFFD71921),
    onError = androidx.compose.ui.graphics.Color(0xFFFFFFFF),
    errorContainer = androidx.compose.ui.graphics.Color(0xFFFCE8E9),
    onErrorContainer = androidx.compose.ui.graphics.Color(0xFFD71921),
    inverseSurface = androidx.compose.ui.graphics.Color(0xFF111114),
    inverseOnSurface = androidx.compose.ui.graphics.Color(0xFFFFFFFF),
    surfaceTint = androidx.compose.ui.graphics.Color(0xFFFFFFFF),
    surfaceBright = androidx.compose.ui.graphics.Color(0xFFFFFFFF),
    surfaceDim = androidx.compose.ui.graphics.Color(0xFFE2E2DA),
    surfaceContainerLowest = androidx.compose.ui.graphics.Color(0xFFFFFFFF),
    surfaceContainerLow = androidx.compose.ui.graphics.Color(0xFFF8F8F5),
    surfaceContainer = androidx.compose.ui.graphics.Color(0xFFF3F3EF),
    surfaceContainerHigh = androidx.compose.ui.graphics.Color(0xFFEAEAE4),
    surfaceContainerHighest = androidx.compose.ui.graphics.Color(0xFFDFDFD8),
)

/** Nothing's signal crimson, kept for live/urgent accents under the Nothing theme. */
val NothingAccent = androidx.compose.ui.graphics.Color(0xFFD71921)

@OptIn(ExperimentalTextApi::class)
val NothingDoto = FontFamily(
    Font(R.font.doto, FontWeight.Normal, variationSettings = FontVariation.Settings(FontVariation.weight(400))),
    Font(R.font.doto, FontWeight.Medium, variationSettings = FontVariation.Settings(FontVariation.weight(500))),
    Font(R.font.doto, FontWeight.SemiBold, variationSettings = FontVariation.Settings(FontVariation.weight(600))),
    Font(R.font.doto, FontWeight.Bold, variationSettings = FontVariation.Settings(FontVariation.weight(700))),
)

@OptIn(ExperimentalTextApi::class)
val NothingSpaceGrotesk = FontFamily(
    Font(R.font.space_grotesk, weight = FontWeight.Normal, variationSettings = FontVariation.Settings(FontVariation.weight(400))),
    Font(R.font.space_grotesk, weight = FontWeight.Medium, variationSettings = FontVariation.Settings(FontVariation.weight(500))),
    Font(R.font.space_grotesk, weight = FontWeight.SemiBold, variationSettings = FontVariation.Settings(FontVariation.weight(600))),
    Font(R.font.space_grotesk, weight = FontWeight.Bold, variationSettings = FontVariation.Settings(FontVariation.weight(700))),
)

val NothingSpaceMono = FontFamily(
    Font(R.font.space_mono_regular, FontWeight.Normal),
    Font(R.font.space_mono_bold, FontWeight.Bold),
)

/** Reference typography: Doto telemetry displays, Space Grotesk UI, Space Mono labels. */
val NothingTypography = Typography(
    displayLarge = TextStyle(fontFamily = NothingDoto, fontWeight = FontWeight.Bold, fontSize = 64.sp, lineHeight = 61.4.sp, letterSpacing = (-2.56).sp, fontFeatureSettings = "tnum"),
    displayMedium = TextStyle(fontFamily = NothingDoto, fontWeight = FontWeight.Bold, fontSize = 48.sp, lineHeight = 46.1.sp, letterSpacing = (-1.92).sp, fontFeatureSettings = "tnum"),
    displaySmall = TextStyle(fontFamily = NothingDoto, fontWeight = FontWeight.Bold, fontSize = 32.sp, lineHeight = 30.7.sp, letterSpacing = (-1.28).sp, fontFeatureSettings = "tnum"),
    headlineLarge = TextStyle(fontFamily = NothingSpaceGrotesk, fontWeight = FontWeight.SemiBold, fontSize = 30.sp, lineHeight = 34.sp, letterSpacing = (-0.8).sp),
    headlineMedium = TextStyle(fontFamily = NothingSpaceGrotesk, fontWeight = FontWeight.SemiBold, fontSize = 26.sp, lineHeight = 30.sp, letterSpacing = (-0.6).sp),
    headlineSmall = TextStyle(fontFamily = NothingSpaceGrotesk, fontWeight = FontWeight.SemiBold, fontSize = 22.sp, lineHeight = 26.sp, letterSpacing = (-0.4).sp),
    titleLarge = TextStyle(fontFamily = NothingSpaceGrotesk, fontWeight = FontWeight.SemiBold, fontSize = 20.sp, lineHeight = 24.sp, letterSpacing = (-0.3).sp),
    titleMedium = TextStyle(fontFamily = NothingSpaceGrotesk, fontWeight = FontWeight.Medium, fontSize = 16.sp, lineHeight = 22.sp, letterSpacing = (-0.1).sp),
    titleSmall = TextStyle(fontFamily = NothingSpaceGrotesk, fontWeight = FontWeight.Medium, fontSize = 14.sp, lineHeight = 19.sp),
    bodyLarge = TextStyle(fontFamily = NothingSpaceGrotesk, fontWeight = FontWeight.Normal, fontSize = 15.sp, lineHeight = 21.sp),
    bodyMedium = TextStyle(fontFamily = NothingSpaceGrotesk, fontWeight = FontWeight.Normal, fontSize = 13.sp, lineHeight = 19.sp, letterSpacing = 0.1.sp),
    bodySmall = TextStyle(fontFamily = NothingSpaceGrotesk, fontWeight = FontWeight.Normal, fontSize = 12.sp, lineHeight = 16.sp, letterSpacing = 0.15.sp),
    labelLarge = TextStyle(fontFamily = NothingSpaceMono, fontWeight = FontWeight.Bold, fontSize = 12.sp, lineHeight = 16.sp, letterSpacing = 0.6.sp, fontFeatureSettings = "tnum"),
    labelMedium = TextStyle(fontFamily = NothingSpaceMono, fontWeight = FontWeight.Normal, fontSize = 11.sp, lineHeight = 14.sp, letterSpacing = 0.7.sp, fontFeatureSettings = "tnum"),
    labelSmall = TextStyle(fontFamily = NothingSpaceMono, fontWeight = FontWeight.Normal, fontSize = 10.sp, lineHeight = 12.sp, letterSpacing = 0.8.sp, fontFeatureSettings = "tnum"),
)

val NothingShapes = Shapes(
    extraSmall = RoundedCornerShape(4.dp),
    small = RoundedCornerShape(8.dp),
    medium = RoundedCornerShape(16.dp),
    large = RoundedCornerShape(24.dp),
    extraLarge = RoundedCornerShape(32.dp),
)

/** Reference 8dp-base spacing scale; a token source for Nothing-themed surfaces. */
object NothingSpacing {
    val xxs = 2.dp
    val xs = 4.dp
    val sm = 8.dp
    val md = 16.dp
    val lg = 24.dp
    val xl = 32.dp
    val xxl = 48.dp
    val xxxl = 64.dp
    val hero = 96.dp
    val cardPadding = 20.dp
    val screenPadding = 16.dp
    val sectionGap = 32.dp
    val itemGap = 8.dp
}

/** Navigation-bar colours for the navbar-only layer (see NavbarStyle). ARGB. */
object NothingNavbarColors {
    const val NOTHING_DARK = 0xFF111114.toInt()
    const val NOTHING_LIGHT = 0xFFF3F3EF.toInt()
    const val MONO_DARK = 0xFF000000.toInt()
    const val MONO_LIGHT = 0xFFF3F3EF.toInt()
}
