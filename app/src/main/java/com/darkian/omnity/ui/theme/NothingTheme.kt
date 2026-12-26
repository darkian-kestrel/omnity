// Nothing Phone global theme, ported from Nothing Modes (GPL-3.0).
//
// Source: Nothing Modes, ui/theme/{NothingModesTheme,NothingTypography,
// NothingShapes,NothingSpacing,NothingComponents}.kt and
// ui/res/font/{doto,space_grotesk,space_mono_regular,space_mono_bold}.ttf, at
// commit 5bc79e99113893ccfbbdb95b6f33ab166158820e (recorded in the v1.11.5
// workflow). Omnity and Nothing Modes are both GPL-3.0.
//
// v1.11.6: the colour schemes, shapes, spacing and type sizes below are built
// FROM the shared design tokens (shared/.../data/settings/DesignTokens.kt),
// which hold the reference values verbatim. The Dynamic Island's native
// palette is derived from the same tokens (dynamicisland/ui/Theme.kt), so the
// app and the island cannot drift apart. Fonts: Space Grotesk / Space Mono
// (OFL), Doto (SIL OFL 1.1).
package com.darkian.omnity.ui.theme

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.ExperimentalTextApi
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.darkian.omnity.R
import com.darkian.omnity.data.settings.DesignTokens
import com.darkian.omnity.data.settings.NothingTokens
import com.darkian.omnity.data.settings.OmnityTokens
import com.darkian.omnity.data.settings.designTokensFor

/** The selected global theme's tokens, for custom surfaces (Compose or Canvas)
 *  that draw outside MaterialTheme. Provided by [OmnityTheme]. */
val LocalDesignTokens = compositionLocalOf<DesignTokens> { OmnityTokens.dark }

/** The Nothing colour scheme for [dark], built from the shared tokens. */
fun nothingColorScheme(dark: Boolean) = if (dark) NothingDarkScheme else NothingLightScheme

// Pure Nothing Modes 3.0 palette, via the shared tokens. Dark (OLED): #000
// canvas, #111114 modules. Light (Warm Paper): #F3F3EF canvas, white modules,
// #111114 ink. Crimson #D71921 is reserved as the live/urgent signal colour.
val NothingDarkScheme = darkColorScheme(
    primary = Color(NothingTokens.dark.primary),
    onPrimary = Color(NothingTokens.dark.onPrimary),
    primaryContainer = Color(NothingTokens.dark.primaryContainer),
    onPrimaryContainer = Color(NothingTokens.dark.onPrimaryContainer),
    secondary = Color(NothingTokens.dark.secondary),
    onSecondary = Color(NothingTokens.dark.onSecondary),
    secondaryContainer = Color(NothingTokens.dark.secondaryContainer),
    onSecondaryContainer = Color(NothingTokens.dark.onSecondaryContainer),
    tertiary = Color(NothingTokens.dark.tertiary),
    onTertiary = Color(NothingTokens.dark.onTertiary),
    tertiaryContainer = Color(NothingTokens.dark.tertiaryContainer),
    onTertiaryContainer = Color(NothingTokens.dark.onTertiaryContainer),
    background = Color(NothingTokens.dark.background),
    onBackground = Color(NothingTokens.dark.onBackground),
    surface = Color(NothingTokens.dark.surface),
    onSurface = Color(NothingTokens.dark.onSurface),
    surfaceVariant = Color(NothingTokens.dark.surfaceVariant),
    onSurfaceVariant = Color(NothingTokens.dark.onSurfaceVariant),
    outline = Color(NothingTokens.dark.outline),
    outlineVariant = Color(NothingTokens.dark.outlineVariant),
    error = Color(NothingTokens.dark.error),
    onError = Color(NothingTokens.dark.onError),
    errorContainer = Color(NothingTokens.dark.errorContainer),
    onErrorContainer = Color(NothingTokens.dark.onErrorContainer),
    inverseSurface = Color(NothingTokens.dark.inverseSurface),
    inverseOnSurface = Color(NothingTokens.dark.inverseOnSurface),
    surfaceTint = Color(NothingTokens.dark.surfaceTint),
    surfaceBright = Color(NothingTokens.dark.surfaceBright),
    surfaceDim = Color(NothingTokens.dark.surfaceDim),
    surfaceContainerLowest = Color(NothingTokens.dark.surfaceContainerLowest),
    surfaceContainerLow = Color(NothingTokens.dark.surfaceContainerLow),
    surfaceContainer = Color(NothingTokens.dark.surfaceContainer),
    surfaceContainerHigh = Color(NothingTokens.dark.surfaceContainerHigh),
    surfaceContainerHighest = Color(NothingTokens.dark.surfaceContainerHighest),
)

val NothingLightScheme = lightColorScheme(
    primary = Color(NothingTokens.light.primary),
    onPrimary = Color(NothingTokens.light.onPrimary),
    primaryContainer = Color(NothingTokens.light.primaryContainer),
    onPrimaryContainer = Color(NothingTokens.light.onPrimaryContainer),
    secondary = Color(NothingTokens.light.secondary),
    onSecondary = Color(NothingTokens.light.onSecondary),
    secondaryContainer = Color(NothingTokens.light.secondaryContainer),
    onSecondaryContainer = Color(NothingTokens.light.onSecondaryContainer),
    tertiary = Color(NothingTokens.light.tertiary),
    onTertiary = Color(NothingTokens.light.onTertiary),
    tertiaryContainer = Color(NothingTokens.light.tertiaryContainer),
    onTertiaryContainer = Color(NothingTokens.light.onTertiaryContainer),
    background = Color(NothingTokens.light.background),
    onBackground = Color(NothingTokens.light.onBackground),
    surface = Color(NothingTokens.light.surface),
    onSurface = Color(NothingTokens.light.onSurface),
    surfaceVariant = Color(NothingTokens.light.surfaceVariant),
    onSurfaceVariant = Color(NothingTokens.light.onSurfaceVariant),
    outline = Color(NothingTokens.light.outline),
    outlineVariant = Color(NothingTokens.light.outlineVariant),
    error = Color(NothingTokens.light.error),
    onError = Color(NothingTokens.light.onError),
    errorContainer = Color(NothingTokens.light.errorContainer),
    onErrorContainer = Color(NothingTokens.light.onErrorContainer),
    inverseSurface = Color(NothingTokens.light.inverseSurface),
    inverseOnSurface = Color(NothingTokens.light.inverseOnSurface),
    surfaceTint = Color(NothingTokens.light.surfaceTint),
    surfaceBright = Color(NothingTokens.light.surfaceBright),
    surfaceDim = Color(NothingTokens.light.surfaceDim),
    surfaceContainerLowest = Color(NothingTokens.light.surfaceContainerLowest),
    surfaceContainerLow = Color(NothingTokens.light.surfaceContainerLow),
    surfaceContainer = Color(NothingTokens.light.surfaceContainer),
    surfaceContainerHigh = Color(NothingTokens.light.surfaceContainerHigh),
    surfaceContainerHighest = Color(NothingTokens.light.surfaceContainerHighest),
)

/** Nothing's signal crimson, kept for live/urgent accents under the Nothing theme. */
val NothingAccent = Color(NothingTokens.dark.accent)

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

/** Reference typography: Doto telemetry displays, Space Grotesk UI, Space Mono
 *  labels. Sizes come from the shared tokens; line heights and letter
 *  tracking are the reference values (NothingTypography.kt). */
val NothingTypography = Typography(
    displayLarge = TextStyle(fontFamily = NothingDoto, fontWeight = FontWeight.Bold, fontSize = NothingTokens.dark.typeDisplayLarge.sp, lineHeight = 61.4.sp, letterSpacing = (-2.56).sp, fontFeatureSettings = "tnum"),
    displayMedium = TextStyle(fontFamily = NothingDoto, fontWeight = FontWeight.Bold, fontSize = NothingTokens.dark.typeDisplayMedium.sp, lineHeight = 46.1.sp, letterSpacing = (-1.92).sp, fontFeatureSettings = "tnum"),
    displaySmall = TextStyle(fontFamily = NothingDoto, fontWeight = FontWeight.Bold, fontSize = NothingTokens.dark.typeDisplaySmall.sp, lineHeight = 30.7.sp, letterSpacing = (-1.28).sp, fontFeatureSettings = "tnum"),
    headlineLarge = TextStyle(fontFamily = NothingSpaceGrotesk, fontWeight = FontWeight.SemiBold, fontSize = NothingTokens.dark.typeHeadlineLarge.sp, lineHeight = 34.sp, letterSpacing = (-0.8).sp),
    headlineMedium = TextStyle(fontFamily = NothingSpaceGrotesk, fontWeight = FontWeight.SemiBold, fontSize = NothingTokens.dark.typeHeadlineMedium.sp, lineHeight = 30.sp, letterSpacing = (-0.6).sp),
    headlineSmall = TextStyle(fontFamily = NothingSpaceGrotesk, fontWeight = FontWeight.SemiBold, fontSize = NothingTokens.dark.typeHeadlineSmall.sp, lineHeight = 26.sp, letterSpacing = (-0.4).sp),
    titleLarge = TextStyle(fontFamily = NothingSpaceGrotesk, fontWeight = FontWeight.SemiBold, fontSize = NothingTokens.dark.typeTitleLarge.sp, lineHeight = 24.sp, letterSpacing = (-0.3).sp),
    titleMedium = TextStyle(fontFamily = NothingSpaceGrotesk, fontWeight = FontWeight.Medium, fontSize = NothingTokens.dark.typeTitleMedium.sp, lineHeight = 22.sp, letterSpacing = (-0.1).sp),
    titleSmall = TextStyle(fontFamily = NothingSpaceGrotesk, fontWeight = FontWeight.Medium, fontSize = NothingTokens.dark.typeTitleSmall.sp, lineHeight = 19.sp),
    bodyLarge = TextStyle(fontFamily = NothingSpaceGrotesk, fontWeight = FontWeight.Normal, fontSize = NothingTokens.dark.typeBodyLarge.sp, lineHeight = 21.sp),
    bodyMedium = TextStyle(fontFamily = NothingSpaceGrotesk, fontWeight = FontWeight.Normal, fontSize = NothingTokens.dark.typeBodyMedium.sp, lineHeight = 19.sp, letterSpacing = 0.1.sp),
    bodySmall = TextStyle(fontFamily = NothingSpaceGrotesk, fontWeight = FontWeight.Normal, fontSize = NothingTokens.dark.typeBodySmall.sp, lineHeight = 16.sp, letterSpacing = 0.15.sp),
    labelLarge = TextStyle(fontFamily = NothingSpaceMono, fontWeight = FontWeight.Bold, fontSize = NothingTokens.dark.typeLabelLarge.sp, lineHeight = 16.sp, letterSpacing = 0.6.sp, fontFeatureSettings = "tnum"),
    labelMedium = TextStyle(fontFamily = NothingSpaceMono, fontWeight = FontWeight.Normal, fontSize = NothingTokens.dark.typeLabelMedium.sp, lineHeight = 14.sp, letterSpacing = 0.7.sp, fontFeatureSettings = "tnum"),
    labelSmall = TextStyle(fontFamily = NothingSpaceMono, fontWeight = FontWeight.Normal, fontSize = NothingTokens.dark.typeLabelSmall.sp, lineHeight = 12.sp, letterSpacing = 0.8.sp, fontFeatureSettings = "tnum"),
)

/** The reference shape scale (`NothingShapes.kt`), from the shared tokens. */
val NothingShapes = Shapes(
    extraSmall = RoundedCornerShape(NothingTokens.dark.radiusExtraSmall.dp),
    small = RoundedCornerShape(NothingTokens.dark.radiusSmall.dp),
    medium = RoundedCornerShape(NothingTokens.dark.radiusMedium.dp),
    large = RoundedCornerShape(NothingTokens.dark.radiusLarge.dp),
    extraLarge = RoundedCornerShape(NothingTokens.dark.radiusExtraLarge.dp),
)

/** The named reference shapes beyond the Material scale. */
object NothingShapeTokens {
    val pill = RoundedCornerShape(NothingTokens.dark.radiusPill.dp)
    val technical = RoundedCornerShape(NothingTokens.dark.radiusTechnical.dp)
    val microTag = RoundedCornerShape(NothingTokens.dark.radiusMicroTag.dp)
    val dayPill = RoundedCornerShape(NothingTokens.dark.radiusDayPill.dp)
    val compact = RoundedCornerShape(NothingTokens.dark.radiusCompact.dp)
    val input = RoundedCornerShape(NothingTokens.dark.radiusChip.dp)
    val chip = RoundedCornerShape(NothingTokens.dark.radiusChip.dp)
    val iconChip = RoundedCornerShape(NothingTokens.dark.radiusChip.dp)
    val popover = RoundedCornerShape(NothingTokens.dark.radiusPopover.dp)
    val railCard = RoundedCornerShape(NothingTokens.dark.radiusPopover.dp)
    val cardCompact = RoundedCornerShape(NothingTokens.dark.radiusCardCompact.dp)
    val card = RoundedCornerShape(NothingTokens.dark.radiusCard.dp)
    val cardLarge = RoundedCornerShape(NothingTokens.dark.radiusCardLarge.dp)
    val sheet = RoundedCornerShape(topStart = NothingTokens.dark.radiusSheetTop.dp, topEnd = NothingTokens.dark.radiusSheetTop.dp)
    val dialog = RoundedCornerShape(NothingTokens.dark.radiusDialog.dp)
}

/** Reference 8dp-base spacing scale; a token source for Nothing-themed surfaces. */
object NothingSpacing {
    val xxs = NothingTokens.dark.spacingXxs.dp
    val xs = NothingTokens.dark.spacingXs.dp
    val sm = NothingTokens.dark.spacingSm.dp
    val md = NothingTokens.dark.spacingMd.dp
    val lg = NothingTokens.dark.spacingLg.dp
    val xl = NothingTokens.dark.spacingXl.dp
    val xxl = NothingTokens.dark.spacingXxl.dp
    val xxxl = NothingTokens.dark.spacingXxxl.dp
    val hero = NothingTokens.dark.spacingHero.dp
    val cardPadding = NothingTokens.dark.cardPadding.dp
    val screenPadding = NothingTokens.dark.screenPadding.dp
    val sectionGap = NothingTokens.dark.sectionGap.dp
    val itemGap = NothingTokens.dark.itemGap.dp
}

/** Navigation-bar colours for the navbar-only layer (see NavbarStyle). ARGB. */
object NothingNavbarColors {
    const val NOTHING_DARK = 0xFF111114.toInt()
    const val NOTHING_LIGHT = 0xFFF3F3EF.toInt()
    const val MONO_DARK = 0xFF000000.toInt()
    const val MONO_LIGHT = 0xFFF3F3EF.toInt()
}

/** The tokens for [dark] under the Nothing global theme. */
fun nothingTokens(dark: Boolean): DesignTokens = designTokensFor(
    com.darkian.omnity.data.settings.GlobalTheme.NOTHING, dark,
)
