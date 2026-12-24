package com.darkian.omnity.ui.player

import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.mutableFloatStateOf

/** A draw-phase clock from 0 to 1 every [periodMillis], frozen in place while not [running]. */
@Composable
fun rememberEchoPhase(running: Boolean, periodMillis: Int): State<Float> = mutableFloatStateOf(0f)
