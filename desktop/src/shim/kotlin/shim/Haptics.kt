// The phone's haptics (app's ui/components/Haptics.kt), as the shared interface files
// call them. A computer has nothing to buzz, so each is a no-op. See Glass.kt for why
// these files sit here.
package com.darkian.omnity.ui.components

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember

/** The phone's haptics. A computer has nothing to buzz, so each is a no-op. */
class Haptics {
    enum class Pattern { SHUFFLE, REPEAT_ALL, REPEAT_ONE, AUTOPLAY, OFF, DONE, PLAY, PAUSE, NEXT, PREVIOUS, LIKE }

    fun tick() = Unit
    fun press() = Unit
    @Suppress("UNUSED_PARAMETER")
    fun pattern(p: Pattern) = Unit
}

@Composable
fun rememberHaptics(): Haptics = remember { Haptics() }
