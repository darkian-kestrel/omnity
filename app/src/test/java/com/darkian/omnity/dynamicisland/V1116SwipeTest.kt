package com.darkian.omnity.dynamicisland

import com.darkian.omnity.dynamicisland.core.ForegroundTracker
import com.darkian.omnity.dynamicisland.core.IslandActivity
import com.darkian.omnity.dynamicisland.core.IslandGesture
import com.darkian.omnity.dynamicisland.core.IslandOverlayMode
import com.darkian.omnity.dynamicisland.core.IslandSwipeCoordinator
import com.darkian.omnity.dynamicisland.core.IslandTouchWindowPolicy
import com.darkian.omnity.dynamicisland.core.Kind
import com.darkian.omnity.dynamicisland.core.SwipeAction
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * v1.11.6 Task 4 regression tests for the foreground-app downward-swipe fix
 * (first attempted in v1.11.5, never physically verified — see
 * docs/releases/1.11.6.md for the manual on-device checklist). These pin the
 * gesture arbitration and window-flag logic; they are not device verification.
 */
class V1116SwipeTest {

    private fun coordinator() = IslandSwipeCoordinator(slopPx = 10f, swipeMinPx = 40f)

    @Test fun swipeDownExpandsFromAnywhereOnThePill() {
        // Artwork (left), centre/camera gap, and waveform (right) starts all expand.
        for (x in listOf(8f, 120f, 300f)) {
            val c = coordinator()
            assertTrue("down at x=$x tracked", c.onDown(0, x, 40f, IslandOverlayMode.COMPACT, insidePill = true))
            assertEquals(SwipeAction.PASS, c.onMove(0, x, 46f))
            assertEquals(SwipeAction.CANCEL_TAP, c.onMove(0, x, 90f))
            assertEquals(SwipeAction.SUPPRESS, c.onMove(0, x, 130f))
            assertEquals("downward swipe from x=$x expands", IslandGesture.EXPAND, c.onUp(0, x, 200f, IslandGesture.OPEN_TOOLS))
            assertFalse(c.isTracking)
        }
    }

    @Test fun stationaryTapPassesUntouched() {
        val c = coordinator()
        assertTrue(c.onDown(1, 50f, 40f, IslandOverlayMode.COMPACT, insidePill = true))
        assertEquals(SwipeAction.PASS, c.onMove(1, 52f, 44f))
        assertTrue("a tap never enters swiping state", !c.isSwiping)
        assertEquals(IslandGesture.NONE, c.onUp(1, 52f, 44f, IslandGesture.OPEN_TOOLS))
    }

    @Test fun shortDragPastSlopCancelsTapButDoesNotExpand() {
        val c = coordinator()
        assertTrue(c.onDown(2, 50f, 40f, IslandOverlayMode.COMPACT, insidePill = true))
        // Past slop but short of the swipe minimum at UP: cancelled, no gesture.
        assertEquals(SwipeAction.CANCEL_TAP, c.onMove(2, 50f, 75f))
        assertEquals(IslandGesture.NONE, c.onUp(2, 50f, 75f, IslandGesture.OPEN_TOOLS))
    }

    @Test fun swipeEndingWellBelowThePillStillExpands() {
        val c = coordinator()
        assertTrue(c.onDown(3, 60f, 40f, IslandOverlayMode.COMPACT, insidePill = true))
        assertEquals(SwipeAction.CANCEL_TAP, c.onMove(3, 60f, 90f))
        // UP lands far below the pill (outside its rect): displacement decides.
        assertEquals(IslandGesture.EXPAND, c.onUp(3, 62f, 420f, IslandGesture.OPEN_TOOLS))
    }

    @Test fun secondPointerAbandonsTheSwipe() {
        val c = coordinator()
        assertTrue(c.onDown(4, 60f, 40f, IslandOverlayMode.COMPACT, insidePill = true))
        assertEquals(SwipeAction.CANCEL_TAP, c.onMove(4, 60f, 100f))
        assertTrue(c.onSecondPointerDown())
        assertFalse(c.isSwiping)
        assertEquals(IslandGesture.NONE, c.onUp(4, 60f, 240f, IslandGesture.OPEN_TOOLS))
    }

    @Test fun expandedAndHiddenModesAreNotArbitrated() {
        val c = coordinator()
        assertFalse(c.onDown(5, 60f, 40f, IslandOverlayMode.EXPANDED, insidePill = true))
        assertFalse(c.onDown(5, 60f, 40f, IslandOverlayMode.HIDDEN, insidePill = true))
        assertFalse(c.onDown(5, 60f, 40f, IslandOverlayMode.COMPACT, insidePill = false))
        // IDLE (resting pill) downward swipe opens its panel decision.
        assertTrue(c.onDown(6, 60f, 40f, IslandOverlayMode.IDLE, insidePill = true))
        assertEquals(SwipeAction.CANCEL_TAP, c.onMove(6, 60f, 110f))
        assertEquals(IslandGesture.OPEN_TOOLS, c.onUp(6, 60f, 220f, IslandGesture.OPEN_TOOLS))
    }

    @Test fun touchWindowFlagsFollowVisibilityAndPreserveOtherFlags() {
        val base = 0x00000800 or 0x00000100 or 0x00040000 // NOT_FOCUSABLE|LAYOUT_IN_SCREEN|NOT_TOUCH_MODAL-ish bits
        val visibleFlags = IslandTouchWindowPolicy.flagsFor(base or IslandTouchWindowPolicy.NOT_TOUCHABLE_FLAG, visible = true)
        assertTrue(IslandTouchWindowPolicy.isTouchable(visibleFlags))
        assertEquals(base, visibleFlags) // every other flag preserved
        val hiddenFlags = IslandTouchWindowPolicy.flagsFor(visibleFlags, visible = false)
        assertFalse(IslandTouchWindowPolicy.isTouchable(hiddenFlags))
        assertEquals(base or IslandTouchWindowPolicy.NOT_TOUCHABLE_FLAG, hiddenFlags)
        // Idempotent both ways.
        assertEquals(visibleFlags, IslandTouchWindowPolicy.flagsFor(visibleFlags, visible = true))
        assertEquals(hiddenFlags, IslandTouchWindowPolicy.flagsFor(hiddenFlags, visible = false))
    }

    @Test fun unrelatedForegroundAppKeepsIslandVisibleAndSwipeable() {
        val tracker = ForegroundTracker("com.darkian.omnity")
        // Chat app comes to the foreground while another app's media plays.
        tracker.onWindowEvent("com.example.chat", 0L)
        assertEquals("com.example.chat", tracker.flush(350L))
        val media = IslandActivity(id = "m", kind = Kind.MEDIA, packageName = "com.example.music", title = "Song")
        assertFalse("island stays visible over the chat app", tracker.suppresses(media, hideForegroundApp = true))
        // ...and the coordinator still arbitrates a downward swipe over it.
        val c = coordinator()
        assertTrue(c.onDown(0, 90f, 40f, IslandOverlayMode.COMPACT, insidePill = true))
        assertEquals(SwipeAction.CANCEL_TAP, c.onMove(0, 90f, 95f))
        assertEquals(IslandGesture.EXPAND, c.onUp(0, 90f, 210f, IslandGesture.OPEN_TOOLS))
    }

    @Test fun sourceAppForegroundSuppressesSoNothingToSwipe() {
        val tracker = ForegroundTracker("com.darkian.omnity")
        tracker.onWindowEvent("com.example.music", 0L)
        assertEquals("com.example.music", tracker.flush(400L))
        val media = IslandActivity(id = "m", kind = Kind.MEDIA, packageName = "com.example.music", title = "Song")
        assertTrue("mirrored source in front: island intentionally hidden", tracker.suppresses(media, hideForegroundApp = true))
        assertFalse(tracker.suppresses(media, hideForegroundApp = false))
    }

    @Test fun flickeringForegroundCandidateNeverConfirms() {
        val tracker = ForegroundTracker("com.darkian.omnity")
        tracker.onWindowEvent("com.example.chat", 0L)
        tracker.onWindowEvent("com.example.mail", 100L) // candidate replaced before stable
        assertEquals(null, tracker.flush(200L)) // < STABLE_MS for the new candidate
        assertEquals("com.example.mail", tracker.flush(450L))
    }
}
