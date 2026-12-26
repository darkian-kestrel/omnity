package com.darkian.omnity.data.settings

/**
 * The one shared, authoritative design-token model for the GLOBAL theme
 * (v1.11.6 completes what v1.11.5 scaffolded).
 *
 * Both renderers consume these exact values for the selected [GlobalTheme]:
 *  - the Compose app (app module, `ui/theme/NothingTheme.kt` builds its
 *    Material schemes, typography, shapes and spacing FROM these tokens), and
 *  - the Dynamic Island's native Android Views (app module,
 *    `dynamicisland/ui/Theme.kt` derives its Nothing palette from these
 *    tokens, `ContentBinder.kt`/`IslandOverlay.kt` take typefaces, corner
 *    radii, strokes and colours from them).
 *
 * Nothing values are ported verbatim from Nothing Modes (GPL-3.0, same
 * licence as Omnity) at commit 5bc79e99113893ccfbbdb95b6f33ab166158820e:
 * `ui/theme/NothingModesTheme.kt` (NothingDark/NothingLight schemes and the
 * `NothingColors` semantic tokens), `NothingShapes.kt`, `NothingSpacing.kt`
 * and `NothingTypography.kt`. See THIRD_PARTY_NOTICES.md.
 *
 * Colours are ARGB [Int]s and sizes are plain dp/sp numbers so this layer
 * stays free of Compose/Android types and unit tests can pin the values
 * without a UI runtime. The navigation-bar-only layer ([NavbarStyle]) is
 * deliberately NOT part of this model: it layers over the global theme and
 * changes only the navigation bar (see `ui/theme/SystemBars.kt`).
 */

enum class FontRole { DOTO, SPACE_GROTESK, SPACE_MONO, OUTFIT, SYSTEM_SANS }

/** How iconography is treated under a theme (glyphs stay Omnity's own set). */
enum class IconTreatment {
    /** Omnity's Material Symbols, tinted by the scheme. */
    MATERIAL_SYMBOLS,

    /** Monochrome outline treatment: token-tinted glyphs in rounded-square
     *  surface chips with a token outline stroke (Nothing's hardware look). */
    NOTHING_OUTLINE,
}

data class DesignTokens(
    val theme: GlobalTheme,
    val dark: Boolean,
    // Colour roles (ARGB), mirroring the Material scheme roles.
    val background: Int, val onBackground: Int,
    val surface: Int, val onSurface: Int,
    val surfaceVariant: Int, val onSurfaceVariant: Int,
    val outline: Int, val outlineVariant: Int,
    val primary: Int, val onPrimary: Int,
    val primaryContainer: Int, val onPrimaryContainer: Int,
    val secondary: Int, val onSecondary: Int,
    val secondaryContainer: Int, val onSecondaryContainer: Int,
    val tertiary: Int, val onTertiary: Int,
    val tertiaryContainer: Int, val onTertiaryContainer: Int,
    val error: Int, val onError: Int,
    val errorContainer: Int, val onErrorContainer: Int,
    val inverseSurface: Int, val inverseOnSurface: Int, val surfaceTint: Int,
    val surfaceBright: Int, val surfaceDim: Int,
    val surfaceContainerLowest: Int, val surfaceContainerLow: Int,
    val surfaceContainer: Int, val surfaceContainerHigh: Int,
    val surfaceContainerHighest: Int,
    // Semantic tokens beyond the Material roles (NothingColors in the source).
    val accent: Int, val accentSubtle: Int,
    val success: Int, val successSubtle: Int,
    val warning: Int, val warningSubtle: Int,
    val muted: Int, val dockBg: Int, val sheetScrim: Int, val popoverBg: Int,
    val switchOffTrack: Int, val switchOffThumb: Int,
    val invSub: Int, val invPill: Int, val invDotOff: Int,
    val dotGrid: Int, val line: Int, val lineStrong: Int,
    // Shape radii, dp.
    val radiusExtraSmall: Float, val radiusSmall: Float, val radiusMedium: Float,
    val radiusLarge: Float, val radiusExtraLarge: Float, val radiusPill: Float,
    val radiusTechnical: Float, val radiusMicroTag: Float, val radiusDayPill: Float,
    val radiusCompact: Float, val radiusChip: Float, val radiusPopover: Float,
    val radiusCardCompact: Float, val radiusCard: Float, val radiusCardLarge: Float,
    val radiusSheetTop: Float, val radiusDialog: Float,
    // Spacing scale, dp (8dp base).
    val spacingXxs: Float, val spacingXs: Float, val spacingSm: Float,
    val spacingMd: Float, val spacingLg: Float, val spacingXl: Float,
    val spacingXxl: Float, val spacingXxxl: Float, val spacingHero: Float,
    val cardPadding: Float, val screenPadding: Float,
    val sectionGap: Float, val itemGap: Float,
    // Typography scale, sp (sizes only; families are [FontRole]s).
    val typeDisplayLarge: Float, val typeDisplayMedium: Float, val typeDisplaySmall: Float,
    val typeHeadlineLarge: Float, val typeHeadlineMedium: Float, val typeHeadlineSmall: Float,
    val typeTitleLarge: Float, val typeTitleMedium: Float, val typeTitleSmall: Float,
    val typeBodyLarge: Float, val typeBodyMedium: Float, val typeBodySmall: Float,
    val typeLabelLarge: Float, val typeLabelMedium: Float, val typeLabelSmall: Float,
    val displayFont: FontRole, val uiFont: FontRole, val monoFont: FontRole,
    val iconTreatment: IconTreatment,
    // Motion, ms (the reference fades/pulses).
    val motionFadeInMs: Int, val motionFadeOutMs: Int, val motionPulseMs: Int,
) {
    /** The island palette this token set implies: bg = surface module, fg = onSurface. */
    fun islandBg(): Int = surface
    fun islandFg(): Int = onSurface
    fun islandFg2(): Int = onSurfaceVariant
    fun islandFg3(): Int = muted
    fun islandSurface(): Int = surfaceVariant
    fun islandStroke(): Int = outline
}

/** Whether [mode] is dark when the system itself is (or is not) in night mode. */
fun isDarkForMode(mode: ThemeMode, systemDark: Boolean): Boolean = when (mode) {
    ThemeMode.DARK -> true
    ThemeMode.LIGHT -> false
    ThemeMode.SYSTEM -> systemDark
}

/** Resolves the tokens for a selected global theme and light/dark choice. */
fun designTokensFor(global: GlobalTheme, dark: Boolean): DesignTokens = when (global) {
    GlobalTheme.NOTHING -> if (dark) NothingTokens.dark else NothingTokens.light
    GlobalTheme.OMNITY -> if (dark) OmnityTokens.dark else OmnityTokens.light
}

/**
 * Nothing Phone tokens, verbatim from Nothing Modes 3.0
 * (`NothingModesTheme.kt`, `NothingShapes.kt`, `NothingSpacing.kt`,
 * `NothingTypography.kt` at the commit recorded above). Dark is the OLED
 * palette (#000 canvas, #111114 modules); light is Warm Paper (#F3F3EF
 * canvas, white modules, #111114 ink). Crimson #D71921 is the live/urgent
 * signal colour only.
 */
object NothingTokens {
    val dark = DesignTokens(
        theme = GlobalTheme.NOTHING, dark = true,
        background = 0xFF000000.toInt(), onBackground = 0xFFFFFFFF.toInt(),
        surface = 0xFF111114.toInt(), onSurface = 0xFFFFFFFF.toInt(),
        surfaceVariant = 0xFF1A1A1F.toInt(), onSurfaceVariant = 0xFF94949C.toInt(),
        outline = 0xFF2C2C34.toInt(), outlineVariant = 0xFF1E1E24.toInt(),
        primary = 0xFFFFFFFF.toInt(), onPrimary = 0xFF09090B.toInt(),
        primaryContainer = 0xFF1A1A1F.toInt(), onPrimaryContainer = 0xFFFFFFFF.toInt(),
        secondary = 0xFFE8E8EC.toInt(), onSecondary = 0xFF09090B.toInt(),
        secondaryContainer = 0xFF1A1A1F.toInt(), onSecondaryContainer = 0xFFE8E8EC.toInt(),
        tertiary = 0xFFD71921.toInt(), onTertiary = 0xFFFFFFFF.toInt(),
        tertiaryContainer = 0xFF330C0E.toInt(), onTertiaryContainer = 0xFFFF6B70.toInt(),
        error = 0xFFD71921.toInt(), onError = 0xFFFFFFFF.toInt(),
        errorContainer = 0xFF330C0E.toInt(), onErrorContainer = 0xFFFF6B70.toInt(),
        inverseSurface = 0xFFFFFFFF.toInt(), inverseOnSurface = 0xFF09090B.toInt(), surfaceTint = 0xFF000000.toInt(),
        surfaceBright = 0xFF24242B.toInt(), surfaceDim = 0xFF000000.toInt(),
        surfaceContainerLowest = 0xFF000000.toInt(), surfaceContainerLow = 0xFF0C0C0F.toInt(),
        surfaceContainer = 0xFF111114.toInt(), surfaceContainerHigh = 0xFF1A1A1F.toInt(),
        surfaceContainerHighest = 0xFF24242B.toInt(),
        accent = 0xFFD71921.toInt(), accentSubtle = 0x29D71921.toInt(),
        success = 0xFF38B268.toInt(), successSubtle = 0x2638B268.toInt(),
        warning = 0xFFE0A82E.toInt(), warningSubtle = 0x29E0A82E.toInt(),
        muted = 0xFF57575F.toInt(), dockBg = 0xFF141418.toInt(),
        sheetScrim = 0xB8000000.toInt(), popoverBg = 0xFF18181D.toInt(),
        switchOffTrack = 0xFF27272E.toInt(), switchOffThumb = 0xFF8A8A94.toInt(),
        invSub = 0xFF5A5A63.toInt(), invPill = 0xFFECECE7.toInt(), invDotOff = 0x2409090B.toInt(),
        dotGrid = 0x17FFFFFF.toInt(), line = 0x14FFFFFF.toInt(), lineStrong = 0x29FFFFFF.toInt(),
        radiusExtraSmall = 4f, radiusSmall = 8f, radiusMedium = 16f,
        radiusLarge = 24f, radiusExtraLarge = 32f, radiusPill = 999f,
        radiusTechnical = 4f, radiusMicroTag = 6f, radiusDayPill = 10f,
        radiusCompact = 12f, radiusChip = 16f, radiusPopover = 18f,
        radiusCardCompact = 20f, radiusCard = 24f, radiusCardLarge = 28f,
        radiusSheetTop = 28f, radiusDialog = 28f,
        spacingXxs = 2f, spacingXs = 4f, spacingSm = 8f, spacingMd = 16f,
        spacingLg = 24f, spacingXl = 32f, spacingXxl = 48f, spacingXxxl = 64f,
        spacingHero = 96f, cardPadding = 20f, screenPadding = 16f,
        sectionGap = 32f, itemGap = 8f,
        typeDisplayLarge = 64f, typeDisplayMedium = 48f, typeDisplaySmall = 32f,
        typeHeadlineLarge = 30f, typeHeadlineMedium = 26f, typeHeadlineSmall = 22f,
        typeTitleLarge = 20f, typeTitleMedium = 16f, typeTitleSmall = 14f,
        typeBodyLarge = 15f, typeBodyMedium = 13f, typeBodySmall = 12f,
        typeLabelLarge = 12f, typeLabelMedium = 11f, typeLabelSmall = 10f,
        displayFont = FontRole.DOTO, uiFont = FontRole.SPACE_GROTESK, monoFont = FontRole.SPACE_MONO,
        iconTreatment = IconTreatment.NOTHING_OUTLINE,
        motionFadeInMs = 220, motionFadeOutMs = 180, motionPulseMs = 1000,
    )

    val light = DesignTokens(
        theme = GlobalTheme.NOTHING, dark = false,
        background = 0xFFF3F3EF.toInt(), onBackground = 0xFF111114.toInt(),
        surface = 0xFFFFFFFF.toInt(), onSurface = 0xFF111114.toInt(),
        surfaceVariant = 0xFFEAEAE4.toInt(), onSurfaceVariant = 0xFF62626A.toInt(),
        outline = 0xFFCCCCC4.toInt(), outlineVariant = 0xFFE2E2DA.toInt(),
        primary = 0xFF111114.toInt(), onPrimary = 0xFFFFFFFF.toInt(),
        primaryContainer = 0xFFEAEAE4.toInt(), onPrimaryContainer = 0xFF111114.toInt(),
        secondary = 0xFF1E1E24.toInt(), onSecondary = 0xFFFFFFFF.toInt(),
        secondaryContainer = 0xFFEAEAE4.toInt(), onSecondaryContainer = 0xFF111114.toInt(),
        tertiary = 0xFFD71921.toInt(), onTertiary = 0xFFFFFFFF.toInt(),
        tertiaryContainer = 0xFFFCE8E9.toInt(), onTertiaryContainer = 0xFFD71921.toInt(),
        error = 0xFFD71921.toInt(), onError = 0xFFFFFFFF.toInt(),
        errorContainer = 0xFFFCE8E9.toInt(), onErrorContainer = 0xFFD71921.toInt(),
        inverseSurface = 0xFF111114.toInt(), inverseOnSurface = 0xFFFFFFFF.toInt(), surfaceTint = 0xFFFFFFFF.toInt(),
        surfaceBright = 0xFFFFFFFF.toInt(), surfaceDim = 0xFFE2E2DA.toInt(),
        surfaceContainerLowest = 0xFFFFFFFF.toInt(), surfaceContainerLow = 0xFFF8F8F5.toInt(),
        surfaceContainer = 0xFFF3F3EF.toInt(), surfaceContainerHigh = 0xFFEAEAE4.toInt(),
        surfaceContainerHighest = 0xFFDFDFD8.toInt(),
        accent = 0xFFD71921.toInt(), accentSubtle = 0x1CD71921.toInt(),
        success = 0xFF26874C.toInt(), successSubtle = 0x1F26874C.toInt(),
        warning = 0xFFB27E12.toInt(), warningSubtle = 0x24B27E12.toInt(),
        muted = 0xFF9C9CA4.toInt(), dockBg = 0xFFFFFFFF.toInt(),
        sheetScrim = 0x6B111114.toInt(), popoverBg = 0xFFFFFFFF.toInt(),
        switchOffTrack = 0xFFD9D9D1.toInt(), switchOffThumb = 0xFF6E6E76.toInt(),
        invSub = 0xFF9B9BA3.toInt(), invPill = 0xFF25252C.toInt(), invDotOff = 0x33FFFFFF.toInt(),
        dotGrid = 0x17000000.toInt(), line = 0x14000000.toInt(), lineStrong = 0x29000000.toInt(),
        radiusExtraSmall = 4f, radiusSmall = 8f, radiusMedium = 16f,
        radiusLarge = 24f, radiusExtraLarge = 32f, radiusPill = 999f,
        radiusTechnical = 4f, radiusMicroTag = 6f, radiusDayPill = 10f,
        radiusCompact = 12f, radiusChip = 16f, radiusPopover = 18f,
        radiusCardCompact = 20f, radiusCard = 24f, radiusCardLarge = 28f,
        radiusSheetTop = 28f, radiusDialog = 28f,
        spacingXxs = 2f, spacingXs = 4f, spacingSm = 8f, spacingMd = 16f,
        spacingLg = 24f, spacingXl = 32f, spacingXxl = 48f, spacingXxxl = 64f,
        spacingHero = 96f, cardPadding = 20f, screenPadding = 16f,
        sectionGap = 32f, itemGap = 8f,
        typeDisplayLarge = 64f, typeDisplayMedium = 48f, typeDisplaySmall = 32f,
        typeHeadlineLarge = 30f, typeHeadlineMedium = 26f, typeHeadlineSmall = 22f,
        typeTitleLarge = 20f, typeTitleMedium = 16f, typeTitleSmall = 14f,
        typeBodyLarge = 15f, typeBodyMedium = 13f, typeBodySmall = 12f,
        typeLabelLarge = 12f, typeLabelMedium = 11f, typeLabelSmall = 10f,
        displayFont = FontRole.DOTO, uiFont = FontRole.SPACE_GROTESK, monoFont = FontRole.SPACE_MONO,
        iconTreatment = IconTreatment.NOTHING_OUTLINE,
        motionFadeInMs = 220, motionFadeOutMs = 180, motionPulseMs = 1000,
    )
}

/**
 * Omnity's own baseline tokens: its classic shape scale, the default type
 * scale, and neutral graphite colour baselines. Under the Omnity global
 * theme the generated scheme (seed / wallpaper / artwork) and the
 * island-only palette picker layer their colours over this baseline, as
 * they always have; shape, spacing, type and iconography tokens apply as
 * written. The Nothing tokens, by contrast, replace the scheme wholesale.
 */
object OmnityTokens {
    val dark = DesignTokens(
        theme = GlobalTheme.OMNITY, dark = true,
        background = 0xFF000000.toInt(), onBackground = 0xFFF2F2F3.toInt(),
        surface = 0xFF000000.toInt(), onSurface = 0xFFF2F2F3.toInt(),
        surfaceVariant = 0xFF242426.toInt(), onSurfaceVariant = 0xFF9A9AA0.toInt(),
        outline = 0xFF4A4A4F.toInt(), outlineVariant = 0xFF2E2E32.toInt(),
        primary = 0xFFFFFFFF.toInt(), onPrimary = 0xFF000000.toInt(),
        primaryContainer = 0xFF242426.toInt(), onPrimaryContainer = 0xFFFFFFFF.toInt(),
        secondary = 0xFFD8D8DC.toInt(), onSecondary = 0xFF000000.toInt(),
        secondaryContainer = 0xFF242426.toInt(), onSecondaryContainer = 0xFFF2F2F3.toInt(),
        tertiary = 0xFFFFFFFF.toInt(), onTertiary = 0xFF000000.toInt(),
        tertiaryContainer = 0xFF242426.toInt(), onTertiaryContainer = 0xFFFFFFFF.toInt(),
        error = 0xFFFFB4A8.toInt(), onError = 0xFF690005.toInt(),
        errorContainer = 0xFF93000A.toInt(), onErrorContainer = 0xFFFFDAD6.toInt(),
        inverseSurface = 0xFFF2F2F3.toInt(), inverseOnSurface = 0xFF000000.toInt(), surfaceTint = 0xFF000000.toInt(),
        surfaceBright = 0xFF2D2D30.toInt(), surfaceDim = 0xFF000000.toInt(),
        surfaceContainerLowest = 0xFF000000.toInt(), surfaceContainerLow = 0xFF0E0E0F.toInt(),
        surfaceContainer = 0xFF1B1B1D.toInt(), surfaceContainerHigh = 0xFF232325.toInt(),
        surfaceContainerHighest = 0xFF2D2D30.toInt(),
        accent = 0xFFFFFFFF.toInt(), accentSubtle = 0x1FFFFFFF.toInt(),
        success = 0xFF38B268.toInt(), successSubtle = 0x2638B268.toInt(),
        warning = 0xFFE0A82E.toInt(), warningSubtle = 0x29E0A82E.toInt(),
        muted = 0xFF6E6E74.toInt(), dockBg = 0xFF141416.toInt(),
        sheetScrim = 0xB8000000.toInt(), popoverBg = 0xFF1B1B1D.toInt(),
        switchOffTrack = 0xFF3A3A3E.toInt(), switchOffThumb = 0xFF9A9AA0.toInt(),
        invSub = 0xFF9A9AA0.toInt(), invPill = 0xFFF2F2F3.toInt(), invDotOff = 0x24000000.toInt(),
        dotGrid = 0x17FFFFFF.toInt(), line = 0x14FFFFFF.toInt(), lineStrong = 0x29FFFFFF.toInt(),
        radiusExtraSmall = 6f, radiusSmall = 10f, radiusMedium = 16f,
        radiusLarge = 24f, radiusExtraLarge = 32f, radiusPill = 999f,
        radiusTechnical = 6f, radiusMicroTag = 6f, radiusDayPill = 10f,
        radiusCompact = 12f, radiusChip = 16f, radiusPopover = 18f,
        radiusCardCompact = 20f, radiusCard = 24f, radiusCardLarge = 28f,
        radiusSheetTop = 28f, radiusDialog = 28f,
        spacingXxs = 2f, spacingXs = 4f, spacingSm = 8f, spacingMd = 16f,
        spacingLg = 24f, spacingXl = 32f, spacingXxl = 48f, spacingXxxl = 64f,
        spacingHero = 96f, cardPadding = 20f, screenPadding = 16f,
        sectionGap = 32f, itemGap = 8f,
        typeDisplayLarge = 57f, typeDisplayMedium = 45f, typeDisplaySmall = 36f,
        typeHeadlineLarge = 32f, typeHeadlineMedium = 28f, typeHeadlineSmall = 24f,
        typeTitleLarge = 22f, typeTitleMedium = 16f, typeTitleSmall = 14f,
        typeBodyLarge = 16f, typeBodyMedium = 14f, typeBodySmall = 12f,
        typeLabelLarge = 14f, typeLabelMedium = 12f, typeLabelSmall = 11f,
        displayFont = FontRole.OUTFIT, uiFont = FontRole.OUTFIT, monoFont = FontRole.SYSTEM_SANS,
        iconTreatment = IconTreatment.MATERIAL_SYMBOLS,
        motionFadeInMs = 220, motionFadeOutMs = 180, motionPulseMs = 1000,
    )

    val light = dark.copy(
        theme = GlobalTheme.OMNITY, dark = false,
        background = 0xFFFFFFFF.toInt(), onBackground = 0xFF111114.toInt(),
        surface = 0xFFFFFFFF.toInt(), onSurface = 0xFF111114.toInt(),
        surfaceVariant = 0xFFEAEAE4.toInt(), onSurfaceVariant = 0xFF62626A.toInt(),
        outline = 0xFF8A8A8E.toInt(), outlineVariant = 0xFFE2E2DA.toInt(),
        primary = 0xFF111114.toInt(), onPrimary = 0xFFFFFFFF.toInt(),
        primaryContainer = 0xFFEAEAE4.toInt(), onPrimaryContainer = 0xFF111114.toInt(),
        secondary = 0xFF1E1E24.toInt(), onSecondary = 0xFFFFFFFF.toInt(),
        secondaryContainer = 0xFFEAEAE4.toInt(), onSecondaryContainer = 0xFF111114.toInt(),
        tertiary = 0xFF111114.toInt(), onTertiary = 0xFFFFFFFF.toInt(),
        tertiaryContainer = 0xFFEAEAE4.toInt(), onTertiaryContainer = 0xFF111114.toInt(),
        error = 0xFFBA1A1A.toInt(), onError = 0xFFFFFFFF.toInt(),
        errorContainer = 0xFFFFDAD6.toInt(), onErrorContainer = 0xFF93000A.toInt(),
        inverseSurface = 0xFF111114.toInt(), inverseOnSurface = 0xFFFFFFFF.toInt(), surfaceTint = 0xFFFFFFFF.toInt(),
        surfaceBright = 0xFFFFFFFF.toInt(), surfaceDim = 0xFFE2E2DA.toInt(),
        surfaceContainerLowest = 0xFFFFFFFF.toInt(), surfaceContainerLow = 0xFFF8F8F5.toInt(),
        surfaceContainer = 0xFFF3F3EF.toInt(), surfaceContainerHigh = 0xFFEAEAE4.toInt(),
        surfaceContainerHighest = 0xFFDFDFD8.toInt(),
        accentSubtle = 0x1C111114.toInt(),
        muted = 0xFF9C9CA4.toInt(), dockBg = 0xFFFFFFFF.toInt(),
        sheetScrim = 0x6B111114.toInt(), popoverBg = 0xFFFFFFFF.toInt(),
        switchOffTrack = 0xFFD9D9D1.toInt(), switchOffThumb = 0xFF6E6E76.toInt(),
        invSub = 0xFF9B9BA3.toInt(), invPill = 0xFF25252C.toInt(), invDotOff = 0x33FFFFFF.toInt(),
        dotGrid = 0x17000000.toInt(), line = 0x14000000.toInt(), lineStrong = 0x29000000.toInt(),
    )
}
