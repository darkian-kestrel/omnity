// Adapted from Dynamic Island for Android (https://github.com/ajitpal/dynamic-island-android),
// MIT © 2026 Ajit Kumar Pal. See THIRD_PARTY_NOTICES.md.
package com.darkian.omnity.dynamicisland.ui

/** Island colour themes (inspired by "iPhone Black / Glass / Light / Rose / Ocean / Lavender" styles). */
data class Palette(
    val id: String, val name: String,
    val bg: Int, val fg: Int, val fg2: Int, val fg3: Int, val surface: Int,
    val stroke: Int = 0, val bgAlpha: Float = 1f,
)

/**
 * v1.11.2 glass strength. The glass surface at the existing 100% opacity
 * setting was still too transparent, so the effective surface alpha is the
 * user's opacity times the theme's own alpha times this boost — correctly
 * bounded to Android's 0..255 range (never a raw 120 alpha). At 100% on the
 * glass theme (bgAlpha 0.62) that is 190 instead of the old 158: the
 * requested 120% relative strength, composited with the surface tint.
 */
object GlassSurface {
    const val BOOST = 1.2f

    /** Effective background alpha (0..255) for a persisted opacity percent. */
    fun effectiveAlpha(opacityPercent: Int, bgAlpha: Float): Int {
        val pct = opacityPercent.coerceIn(0, 100) / 100f
        return kotlin.math.round(255f * pct * bgAlpha.coerceIn(0f, 1f) * BOOST).toInt().coerceIn(40, 255)
    }
}

object Themes {
    /**
     * The Nothing Phone island palette DERIVED from the shared design tokens
     * (v1.11.6; shared/.../data/settings/DesignTokens.kt, ported from Nothing
     * Modes 3.0, GPL-3.0, commit 5bc79e99113893ccfbbdb95b6f33ab166158820e):
     * bg = token surface, fg = token onSurface, fg2 = onSurfaceVariant,
     * fg3 = muted, surface = surfaceVariant, stroke = outline. There is no
     * separately hardcoded Nothing palette any more — token changes move the
     * app and the island together. The global Nothing theme selects this
     * (dark or light by the theme mode; see IslandOverlay.palette); the
     * entry in [all] (dark) can also be picked directly as an island palette.
     */
    fun nothingPalette(dark: Boolean): Palette {
        val t = com.darkian.omnity.data.settings.designTokensFor(
            com.darkian.omnity.data.settings.GlobalTheme.NOTHING, dark,
        )
        return Palette(
            "nothing", "Nothing Phone",
            t.islandBg(), t.islandFg(), t.islandFg2(), t.islandFg3(), t.islandSurface(),
            stroke = t.islandStroke(),
        )
    }

    val all = listOf(
        nothingPalette(dark = true),
        Palette("black", "iPhone Black", 0xFF000000.toInt(), 0xFFFFFFFF.toInt(), 0xFFAEAEB2.toInt(), 0xFF8E8E93.toInt(), 0xFF2C2C2E.toInt()),
        Palette("glass", "iPhone Glass", 0xFF1C1C1E.toInt(), 0xFFFFFFFF.toInt(), 0xFFD1D1D6.toInt(), 0xFFAEAEB2.toInt(), 0x33FFFFFF, stroke = 0x40FFFFFF, bgAlpha = 0.62f),
        Palette("light", "Light", 0xFFF2F2F7.toInt(), 0xFF000000.toInt(), 0xFF3C3C43.toInt(), 0xFF6C6C70.toInt(), 0xFFE0E0E6.toInt(), stroke = 0x22000000),
        Palette("rose", "Rose", 0xFF2B0A16.toInt(), 0xFFFFE4EC.toInt(), 0xFFF7B6C8.toInt(), 0xFFD58CA2.toInt(), 0xFF4A1426.toInt()),
        Palette("ocean", "Ocean", 0xFF04213A.toInt(), 0xFFE0F2FF.toInt(), 0xFF9FD3F5.toInt(), 0xFF6FA9CF.toInt(), 0xFF0B3A5C.toInt()),
        Palette("lavender", "Lavender", 0xFF1E1433.toInt(), 0xFFEEE6FF.toInt(), 0xFFCDBAF5.toInt(), 0xFFA591D6.toInt(), 0xFF33255A.toInt()),
        Palette("graphite", "Graphite", 0xFF1C1C1E.toInt(), 0xFFFFFFFF.toInt(), 0xFFAEAEB2.toInt(), 0xFF8E8E93.toInt(), 0xFF3A3A3C.toInt()),
    )
    fun byId(id: String?) = all.firstOrNull { it.id == id } ?: all.first()
}
