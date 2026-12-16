package com.darkian.omnity.ui.components

import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.vector.PathParser

/**
 * The OmNity mark as path data in the launcher icon's 108 by 108 space,
 * generated from the supplied SVG artwork (the same shape, scaled, as
 * res/drawable/ic_launcher_foreground.xml), for drawing it at any size
 * (the opening animation zooms into it). Regenerate rather than editing
 * by hand: a hand-scaled copy once drifted by whole units at a few curves.
 */
internal const val MARK_VIEWPORT = 108f

internal val MARK_PATH_DATA: String =
    "M 75.305 34.056 c 4.546 1.044 8.153 4.155 10.547 9.112 c 0.823 1.698 1.245 2.858 1.688 4.609 c " +
    "1.698 6.697 1.076 14.207 -1.73 20.735 c -1.898 4.419 -4.894 7.868 -8.111 9.323 c -5.748 2.605 " +
    "-13.057 0.338 -23.119 -7.193 c -3.27 -2.447 -6.697 -5.273 -13.774 -11.338 c -0.148 -0.127 " +
    "-0.285 -0.074 -1.055 0.401 c -1.192 0.749 -3.618 1.898 -4.82 2.299 c -1.614 0.538 -2.943 0.759 " +
    "-4.504 0.759 c -2.995 0 -5.284 -0.896 -7.393 -2.89 c -2.626 -2.479 -4.166 -5.97 -4.335 -9.84 c " +
    "-0.148 -3.502 0.823 -6.022 2.858 -7.414 c 2.173 -1.498 5.611 -0.991 9.735 1.424 c 2.489 1.455 " +
    "5.769 3.839 9.292 6.761 c 1.086 0.896 2.036 1.666 2.099 1.688 c 0.285 0.116 3.618 -2.584 8.311 " +
    "-6.718 c 6.676 -5.885 9.524 -8.005 13.184 -9.83 c 2.162 -1.086 3.628 -1.593 5.801 -1.993 c " +
    "1.371 -0.253 3.976 -0.211 5.326 0.105 z M 68.713 40.078 c -2.278 0.253 -5.041 1.287 -7.699 2.9 " +
    "c -2.584 1.571 -5.347 3.723 -10.357 8.1 c -1.698 1.477 -3.47 3.006 -3.934 3.396 c -0.464 0.39 " +
    "-0.844 0.717 -0.844 0.749 c 0 0.021 0.981 0.854 2.194 1.867 c 9.998 8.364 15.367 11.791 20.535 " +
    "13.11 c 1.034 0.264 1.35 0.295 2.848 0.306 c 1.898 0 2.721 -0.169 4.039 -0.833 c 3.997 -2.014 " +
    "6.56 -7.436 6.56 -13.88 c 0 -7.625 -3.776 -13.89 -9.292 -15.388 c -0.791 -0.221 -2.415 -0.443 " +
    "-2.995 -0.422 c -0.169 0.011 -0.643 0.053 -1.055 0.095 z M 25.755 50.098 c -0.57 0.232 -0.517 " +
    "1.382 0.127 2.689 c 1.35 2.711 4.314 4.219 7.594 3.86 c 1.044 -0.116 2.858 -0.548 3.038 -0.728 " +
    "c 0.19 -0.19 -3.523 -2.943 -5.727 -4.25 c -2.32 -1.371 -4.113 -1.93 -5.031 -1.571 z"

/** The mark as a [Path] in [MARK_VIEWPORT] units. */
internal fun markPath(): Path = PathParser().parsePathString(MARK_PATH_DATA).toPath()
