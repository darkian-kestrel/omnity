// Adapted from Dynamic Island for Android (https://github.com/ajitpal/dynamic-island-android),
// MIT © 2026 Ajit Kumar Pal. See THIRD_PARTY_NOTICES.md.
//
// v1.11.2 touch model (pure decision logic, unit-tested; the overlay's
// GestureDetector and the compact pill's click targets apply it):
//  - A plain tap on the pill container does nothing: it must not expand the
//    island and must not open the source app. The artwork region opens the
//    source app and the soundwave region toggles playback; both are real
//    click targets in the binder, so they never reach this logic as taps.
//  - The expand gesture is a downward swipe that starts on the island.
//  - A horizontal swipe on a compact media pill skips tracks (left: next,
//    right: previous); on any other compact pill it dismisses the peek back
//    to the resting pill, as upstream does. An upward swipe collapses an
//    expanded card and dismisses a compact peek.
package com.darkian.omnity.dynamicisland.core

/** What a completed gesture on the island should do. */
enum class IslandGesture { NONE, EXPAND, COLLAPSE, DISMISS, NEXT, PREVIOUS, OPEN_TOOLS, OPEN_INBOX }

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
            IslandOverlayMode.COMPACT -> {
                // Media pill: sideways swipes change track. Anything else
                // keeps upstream's swipe-to-dismiss.
                if (kind == Kind.MEDIA) {
                    if (velocityX < 0) IslandGesture.NEXT else IslandGesture.PREVIOUS
                } else IslandGesture.DISMISS
            }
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
