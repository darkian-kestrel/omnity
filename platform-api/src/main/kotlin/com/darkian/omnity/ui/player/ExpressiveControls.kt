package com.darkian.omnity.ui.player

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier

/** The Material look's player buttons, which the shared PlayerButtons draws only while that look is on. */
@Composable
fun ExpressiveTransport(
    isPlaying: Boolean,
    isBuffering: Boolean,
    aheadEnabled: Boolean,
    animate: Boolean,
    previousRolls: Int,
    nextRolls: Int,
    backSeconds: Int?,
    aheadSeconds: Int?,
    onBack: () -> Unit,
    onPlayPause: () -> Unit,
    onAhead: () -> Unit,
    modifier: Modifier = Modifier,
) = Unit
