package com.darkian.omnity.ui.theme

import androidx.compose.runtime.Composable

/**
 * Whether the Material look is on, as the shared interface files ask. The
 * phone reads the setting in Expressive.kt (app); the desktop app has no
 * Material look, so its shim of the same name is always off.
 */
@Composable
fun expressiveLook(): Boolean = false
