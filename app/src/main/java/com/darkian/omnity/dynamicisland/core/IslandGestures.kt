// Adapted from Dynamic Island for Android (https://github.com/ajitpal/dynamic-island-android),
// MIT © 2026 Ajit Kumar Pal. See THIRD_PARTY_NOTICES.md.
//
// Touch model (pure decision logic, unit-tested; the overlay's
// GestureDetector and the compact pill's click targets apply it):
//  - A plain tap on the pill container does nothing: it must not expand the
//    island and must not open the source app. The artwork region opens the
//    source app and the soundwave region toggles playback; both are real
//    click targets in the binder, so they never reach this logic as taps.
//  - The expand gesture is a downward swipe that starts on the island.
//  - The compact pill is unchanged in layout and gesture behaviour (v1.11.3
//    correction): no track-navigation or queue targets were added to it. A
//    horizontal swipe on a compact pill dismisses the peek back to the
//    resting pill, exactly as upstream does — including for media. Track
//    navigation lives only in the expanded island's control row. An upward
//    swipe collapses an expanded card and dismisses a compact peek.
package com.darkian.omnity.dynamicisland.core

/** What a completed gesture on the island should do. */
enum class IslandGesture { NONE, EXPAND, COLLAPSE, DISMISS, OPEN_TOOLS, OPEN_INBOX }

object IslandGestures {

    /**
     * Decides a fling. Velocities are px/s as reported by GestureDetector.
     * [idleSwipeDown] is what a downward swipe does from the resting pill
     * (inbox panel when the inbox is on, tools otherwise — upstream's rule).
     */
    fun fling(
        mode: IslandOverlayMode,
        kind: Kind?,
        velocityX: Float,
        velocityY: Float,
        idleSwipeDown: IslandGesture,
    ): IslandGesture {
        val ax = kotlin.math.abs(velocityX)
        val ay = kotlin.math.abs(velocityY)
        if (ay > ax) {
            return if (velocityY > 0) {
                when (mode) {
                    IslandOverlayMode.COMPACT -> IslandGesture.EXPAND
                    IslandOverlayMode.IDLE -> idleSwipeDown
                    else -> IslandGesture.NONE
                }
            } else {
                when (mode) {
                    IslandOverlayMode.EXPANDED -> IslandGesture.COLLAPSE
                    IslandOverlayMode.COMPACT -> IslandGesture.DISMISS
                    else -> IslandGesture.NONE
                }
            }
        }
        return when (mode) {
            // Upstream's rule for every compact pill, media included: a
            // sideways swipe dismisses the peek. Track skipping is not a
            // compact-pill gesture (v1.11.3: the pill stays unchanged).
            IslandOverlayMode.COMPACT -> IslandGesture.DISMISS
            IslandOverlayMode.EXPANDED -> IslandGesture.COLLAPSE
            IslandOverlayMode.IDLE, IslandOverlayMode.HIDDEN -> IslandGesture.NONE
        }
    }

    /** A plain tap on the container. Compact and idle-container taps expand
     *  nothing and open nothing; an expanded card tap collapses it (the
     *  explicit Open button and controls remain the way out to the app). */
    fun tap(mode: IslandOverlayMode): IslandGesture = when (mode) {
        IslandOverlayMode.EXPANDED -> IslandGesture.COLLAPSE
        else -> IslandGesture.NONE
    }
}

/** The overlay modes the gesture logic distinguishes (mirrors IslandOverlay.Mode
 *  without pulling Android types into this pure file). */
enum class IslandOverlayMode { HIDDEN, IDLE, COMPACT, EXPANDED }
