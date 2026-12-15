package com.darkian.omnity.ui.components

import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.vector.PathParser

/**
 * The OmNity mark as path data in the launcher icon's 108 by 108 space,
 * the same shape as res/drawable/ic_launcher_foreground.xml, for drawing it
 * at any size (the opening animation zooms into it).
 */
internal const val MARK_VIEWPORT = 108f

internal val MARK_PATH_DATA: String =
    "M 75.3 34.06 c 4.55 1.04 8.15 4.16 10.55 9.11 c 0.82 1.7 1.24 2.86 1.69 4.61 c 1.7 6.7 1.08" +
    "14.21 -1.73 20.74 c -1.9 4.42 -4.89 7.87 -8.11 9.32 c -5.75 2.61 -13.06 0.34 -23.12 -7.19 c" +
    "-3.27 -2.45 -6.7 -5.27 -13.77 -11.34 c -0.15 -0.13 -0.28 -0.07 -1.05 0.4 c -1.19 0.75 -3.62 1.9" +
    "-4.82 2.3 c -1.61 0.54 -2.94 0.76 -4.5 0.76 c -3 -0 -5.28 -0.9 -7.39 -2.89 c -2.63 -2.48 -4.17" +
    "-5.97 -4.33 -9.84 c -0.15 -3.5 0.82 -6.02 2.86 -7.41 c 2.17 -1.5 5.61 -0.99 9.73 1.42 c 2.49" +
    "1.46 5.77 3.84 9.29 6.76 c 1.09 0.9 2.04 1.67 2.1 1.69 c 0.28 0.12 3.62 -2.58 8.31 -6.72 c 6.68" +
    "-5.89 9.52 -8.01 13.18 -9.83 c 2.16 -1.09 3.63 -1.59 5.8 -1.99 c 1.37 -0.25 3.98 -0.21 5.33 0.11" +
    "z M 68.71 40.08 c -2.28 0.25 -5.04 1.29 -7.7 2.9 c -2.58 1.57 -5.35 3.72 -10.36 8.1 c -1.7 1.48" +
    "-3.47 3.01 -3.93 3.4 c -0.46 0.39 -0.84 0.72 -0.84 0.75 c 0 0.02 0.98 0.85 2.19 1.87 c 10 8.36" +
    "15.37 11.79 20.53 13.11 c 1.03 0.26 1.35 0.3 2.85 0.31 c 1.9 -0 2.72 -0.17 4.04 -0.83 c 4 -2.01" +
    "6.56 -7.44 6.56 -13.88 c 0 -7.63 -3.78 -13.89 -9.29 -15.39 c -0.79 -0.22 -2.42 -0.44 -3 -0.42 c" +
    "-0.17 0.01 -0.64 0.05 -1.05 0.09 z M 25.76 50.1 c -0.57 0.23 -0.52 1.38 0.13 2.69 c 1.35 2.71" +
    "4.31 4.22 7.59 3.86 c 1.04 -0.12 2.86 -0.55 3.04 -0.73 c 0.19 -0.19 -3.52 -2.94 -5.73 -4.25 c" +
    "-2.32 -1.37 -4.11 -1.93 -5.03 -1.57 z"

/** The mark as a [Path] in [MARK_VIEWPORT] units. */
internal fun markPath(): Path = PathParser().parsePathString(MARK_PATH_DATA).toPath()
