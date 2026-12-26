// Adapted from Dynamic Island for Android (https://github.com/ajitpal/dynamic-island-android),
// MIT © 2026 Ajit Kumar Pal. See THIRD_PARTY_NOTICES.md.
//
// v1.11.4 full-surface swipe arbitration (pure decision logic, unit-tested).
// The compact pill's artwork and soundwave are real tap targets, so a
// GestureDetector on the pill background never sees a swipe that starts on
// them — the child consumes the DOWN and the expand fling is lost outside
// the launcher. This coordinator sits in the touch window ahead of dispatch:
// a DOWN anywhere on the island pill (any hit region, any foreground app) is
// tracked; once movement passes the touch slop in a dominant direction the
// pending tap is cancelled (the overlay dispatches ACTION_CANCEL, clearing
// pressed/ripple state and preventing the click), and the UP completes the
// gesture by displacement. A stationary/short touch passes through untouched
// and still activates its tap target (artwork opens its app, soundwave
// toggles playback). Expanded cards are never tracked here: their buttons,
// sliders, text fields and scroll areas keep upstream's own handling.
package com.darkian.omnity.dynamicisland.core

/**
 * Window-flag policy for the island's touch window (v1.11.6, extracted so the
 * v1.11.5 foreground-swipe fix is pinned by tests): a VISIBLE island's touch
 * window must be touchable over ANY foreground app (the drawing window stays
 * NOT_TOUCHABLE; the invisible touch window on top takes the touches), and a
 * HIDDEN island (including intentional source-app suppression, where there is
 * no visible island to swipe) must be NOT_TOUCHABLE. All other flags
 * (NOT_FOCUSABLE, NOT_TOUCH_MODAL, WATCH_OUTSIDE_TOUCH, LAYOUT_IN_SCREEN…)
 * are preserved untouched.
 */
object IslandTouchWindowPolicy {
    /** WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE (0x10). */
    const val NOT_TOUCHABLE_FLAG = 0x00000010

    fun flagsFor(currentFlags: Int, visible: Boolean): Int =
        if (visible) currentFlags and NOT_TOUCHABLE_FLAG.inv()
        else currentFlags or NOT_TOUCHABLE_FLAG

    fun isTouchable(flags: Int): Boolean = flags and NOT_TOUCHABLE_FLAG == 0
}

/** What the coordinator tells the touch window to do with one event. */
enum class SwipeAction {
    /** Pass the event to the island's views as usual (tap in progress). */
    PASS,

    /** The slop was just passed: dispatch ACTION_CANCEL to the views once. */
    CANCEL_TAP,

    /** A swipe is in progress: swallow the event (no view sees it). */
    SUPPRESS,
}

class IslandSwipeCoordinator(
    /** Touch slop in px: movement beyond this stops being a tap. */
    private val slopPx: Float,
    /** Displacement in px a completed swipe must reach to act. */
    private val swipeMinPx: Float,
) {
    private var pointerId = -1
    private var downX = 0f
    private var downY = 0f
    private var mode: IslandOverlayMode = IslandOverlayMode.HIDDEN
    private var swiping = false
    private var downDominantDown = false
    private var downDominantUp = false
    private var downDominantHorizontal = false

    val isTracking: Boolean get() = pointerId >= 0
    val isSwiping: Boolean get() = swiping

    private fun eligible(m: IslandOverlayMode, insidePill: Boolean): Boolean =
        insidePill && (m == IslandOverlayMode.COMPACT || m == IslandOverlayMode.IDLE)

    /** Records a DOWN. Returns true when this gesture is being arbitrated. */
    fun onDown(id: Int, x: Float, y: Float, m: IslandOverlayMode, insidePill: Boolean): Boolean {
        reset()
        if (!eligible(m, insidePill)) return false
        pointerId = id; downX = x; downY = y; mode = m
        return true
    }

    /** A second pointer abandons the swipe (the overlay cancels the tap). */
    fun onSecondPointerDown(): Boolean {
        if (!isTracking) return false
        reset()
        return true
    }

    fun onMove(id: Int, x: Float, y: Float): SwipeAction {
        if (!isTracking || id != pointerId) return SwipeAction.PASS
        if (swiping) return SwipeAction.SUPPRESS
        val dx = x - downX
        val dy = y - downY
        val adx = kotlin.math.abs(dx)
        val ady = kotlin.math.abs(dy)
        if (maxOf(adx, ady) <= slopPx) return SwipeAction.PASS
        // Past the slop: this is no longer a tap. The axis that dominates
        // now decides the gesture; the pending click is cancelled once.
        downDominantDown = dy > 0 && ady >= adx
        downDominantUp = dy < 0 && ady >= adx
        downDominantHorizontal = adx > ady
        swiping = true
        return SwipeAction.CANCEL_TAP
    }

    /**
     * Completes the gesture at UP. [idleDown] is the resting pill's
     * swipe-down decision (inbox panel or tools, upstream's rule). Returns
     * NONE for a tap (already passed through), a drag too short to count,
     * and for a cancelled/abandoned gesture.
     */
    fun onUp(id: Int, x: Float, y: Float, idleDown: IslandGesture): IslandGesture {
        if (!isTracking || id != pointerId) { reset(); return IslandGesture.NONE }
        val wasSwiping = swiping
        val m = mode
        val dx = x - downX
        val dy = y - downY
        val domDown = downDominantDown
        val domUp = downDominantUp
        val domHorizontal = downDominantHorizontal
        reset()
        if (!wasSwiping) return IslandGesture.NONE
        val adx = kotlin.math.abs(dx)
        val ady = kotlin.math.abs(dy)
        return when (m) {
            IslandOverlayMode.COMPACT -> when {
                domDown && dy >= swipeMinPx -> IslandGesture.EXPAND
                domUp && -dy >= swipeMinPx -> IslandGesture.DISMISS
                domHorizontal && adx >= swipeMinPx -> IslandGesture.DISMISS
                else -> IslandGesture.NONE
            }
            IslandOverlayMode.IDLE ->
                if (domDown && dy >= swipeMinPx) idleDown else IslandGesture.NONE
            else -> IslandGesture.NONE
        }
    }

    /** The system cancelled the stream: forget it, act on nothing. */
    fun onCancel() = reset()

    fun reset() {
        pointerId = -1
        swiping = false
        downDominantDown = false
        downDominantUp = false
        downDominantHorizontal = false
    }
}
