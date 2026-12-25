// Adapted from Dynamic Island for Android (https://github.com/ajitpal/dynamic-island-android),
// MIT © 2026 Ajit Kumar Pal. See THIRD_PARTY_NOTICES.md.
package com.darkian.omnity.dynamicisland.core

/** Conversions between AudioManager stream levels and the island volume slider (0..1000). Pure, unit-tested. */
object VolumeScale {
    const val SLIDER_MAX = 1000

    fun toSlider(level: Int, maxLevel: Int): Int {
        if (maxLevel <= 0) return 0
        return (level.coerceIn(0, maxLevel) * SLIDER_MAX / maxLevel).coerceIn(0, SLIDER_MAX)
    }

    fun toLevel(slider: Int, maxLevel: Int): Int {
        if (maxLevel <= 0) return 0
        val s = slider.coerceIn(0, SLIDER_MAX)
        // Round to nearest so the slider's ends land exactly on 0 and max.
        return ((s * maxLevel + SLIDER_MAX / 2) / SLIDER_MAX).coerceIn(0, maxLevel)
    }

    /** 0..100 percent for display. */
    fun percent(level: Int, maxLevel: Int): Int = if (maxLevel <= 0) 0 else toSlider(level, maxLevel) * 100 / SLIDER_MAX
}
