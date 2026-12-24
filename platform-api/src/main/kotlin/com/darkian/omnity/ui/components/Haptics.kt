package com.darkian.omnity.ui.components

import androidx.compose.runtime.Composable

/**
 * The phone's haptics, as the shared interface files call them. The phone
 * buzzes in Haptics.kt (app); a computer has nothing to buzz and its shim
 * of the same name does nothing. The patterns are the same list, in the
 * same order, on both.
 */
class Haptics {
    enum class Pattern { SHUFFLE, REPEAT_ALL, REPEAT_ONE, AUTOPLAY, OFF, DONE, PLAY, PAUSE, NEXT, PREVIOUS, LIKE }

    fun tick() = Unit
    fun press() = Unit
    fun pattern(p: Pattern) = Unit
}

@Composable
fun rememberHaptics(): Haptics = Haptics()
