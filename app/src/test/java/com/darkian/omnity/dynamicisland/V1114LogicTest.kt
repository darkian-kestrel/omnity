package com.darkian.omnity.dynamicisland

import com.darkian.omnity.data.lyrics.LyricLine
import com.darkian.omnity.data.lyrics.LyricWord
import com.darkian.omnity.data.lyrics.Lyrics
import com.darkian.omnity.data.settings.AppSettings
import com.darkian.omnity.data.settings.DynamicIslandSettings
import com.darkian.omnity.data.settings.SettingsState
import com.darkian.omnity.dynamicisland.core.IslandGesture
import com.darkian.omnity.dynamicisland.core.IslandLyrics
import com.darkian.omnity.dynamicisland.core.IslandOverlayMode
import com.darkian.omnity.dynamicisland.core.IslandSwipeCoordinator
import com.darkian.omnity.dynamicisland.core.Kind
import com.darkian.omnity.dynamicisland.core.NotificationReplacement
import com.darkian.omnity.dynamicisland.core.SwipeAction
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * v1.11.4: notification replacement eligibility, the expanded island's lyric
 * line (from the player's own feed), and full-surface swipe arbitration.
 */
class V1114LogicTest {

    // ------------------------------------------------------------ replacement

    private fun eligible(
        globalOn: Boolean = true,
        included: Set<String> = setOf("com.example.chat"),
        excluded: Set<String> = emptySet(),
        pkg: String? = "com.example.chat",
        kind: Kind? = Kind.MESSAGE,
        category: String? = "msg",
        flags: Int = 0,
        clearable: Boolean = true,
        groupSummary: Boolean = false,
        fullScreen: Boolean = false,
        visibility: Int = 1,
    ) = NotificationReplacement.eligible(
        globalOn, included, excluded, pkg, kind, category, flags, clearable, groupSummary, fullScreen, visibility,
    )

    @Test fun pickedAppMessageReplaces() {
        assertTrue(eligible())
        assertTrue(eligible(kind = Kind.GENERIC))
        assertTrue(eligible(kind = Kind.PROGRESS))
    }

    @Test fun globalSwitchOffNeverReplaces() {
        assertFalse(eligible(globalOn = false))
    }

    @Test fun onlyPickedAppsReplaceAndExclusionsWin() {
        assertFalse(eligible(pkg = "com.other.app"))
        assertFalse(eligible(included = emptySet()))
        assertFalse(eligible(excluded = setOf("com.example.chat")))
        assertTrue(eligible(excluded = setOf("com.other.app")))
    }

    @Test fun callsAlarmsAndCriticalKindsNeverReplace() {
        assertFalse(eligible(kind = Kind.CALL))
        assertFalse(eligible(category = "call"))
        assertFalse(eligible(category = "alarm"))
        assertFalse(eligible(fullScreen = true))
    }

    @Test fun ongoingForegroundAndGroupSummariesStayInTheShade() {
        // A playing media notification is ongoing: it must stay, controls intact.
        assertFalse(eligible(kind = Kind.MEDIA, flags = NotificationReplacement.FLAG_ONGOING_EVENT))
        assertFalse(eligible(flags = NotificationReplacement.FLAG_FOREGROUND_SERVICE))
        assertFalse(eligible(flags = NotificationReplacement.FLAG_GROUP_SUMMARY))
        assertFalse(eligible(groupSummary = true))
    }

    @Test fun nonClearableSecretAndSystemNotificationsStay() {
        assertFalse(eligible(clearable = false))
        assertFalse(eligible(visibility = NotificationReplacement.VISIBILITY_SECRET))
        assertFalse(eligible(pkg = "android"))
        assertFalse(eligible(pkg = "com.android.systemui"))
        assertFalse(eligible(pkg = null))
        assertFalse(eligible(kind = null))
    }

    @Test fun replacementSettingsPersistAndDefaultToPerAppOptIn() {
        // Global on by default, but nothing is included until the user picks
        // apps: a fresh install replaces nothing, existing picks keep working.
        val fresh = DynamicIslandSettings()
        assertTrue(fresh.replaceNotifications)
        assertTrue(fresh.moveApps.isEmpty())
        assertTrue(fresh.replaceExcludedApps.isEmpty())
        val state = SettingsState(
            dynamicIsland = DynamicIslandSettings(
                replaceNotifications = false,
                moveApps = setOf("com.example.chat"),
                replaceExcludedApps = setOf("com.example.bank"),
            ),
        )
        val back = AppSettings.json.decodeFromString(
            SettingsState.serializer(),
            AppSettings.json.encodeToString(SettingsState.serializer(), state),
        )
        assertEquals(state.dynamicIsland, back.dynamicIsland)
    }

    // ------------------------------------------------------------------ lyrics

    private fun line(start: Long, end: Long, text: String) =
        LyricLine(start, end, text, listOf(LyricWord(text, start, end)), wordSynced = false)

    private val lines = listOf(
        line(0, 3_000, "first line"),
        line(12_000, 15_000, "second line"),
    )
    private val synced = Lyrics.Synced(lines, "test")

    @Test fun onlyOwnSessionSyncedLyricsBelongToTheIsland() {
        assertEquals("vid1" to synced, IslandLyrics.syncedFor(true, "vid1", synced, null))
        assertEquals("vid1" to synced, IslandLyrics.syncedFor(true, "vid1", synced, "vid1"))
        // Another app's session never borrows Omnity's player feed.
        assertNull(IslandLyrics.syncedFor(false, "vid1", synced, null))
        // Plain (unsynced) lyrics have no current line to show.
        assertNull(IslandLyrics.syncedFor(true, "vid1", Lyrics.Plain("words", "test"), null))
        assertNull(IslandLyrics.syncedFor(true, "vid1", null, null))
        assertNull(IslandLyrics.syncedFor(true, null, synced, null))
        // Only blank lines: nothing to sing.
        assertNull(IslandLyrics.syncedFor(true, "vid1", Lyrics.Synced(listOf(line(0, 1, " ")), "t"), null))
    }

    @Test fun staleLyricsFromThePreviousTrackNeverShow() {
        // The session already moved on (its media id differs): no line.
        assertNull(IslandLyrics.syncedFor(true, "vid1", synced, "vid2"))
    }

    @Test fun currentLineFollowsPositionAndBreaks() {
        assertEquals("first line", IslandLyrics.currentText(lines, 1_000))
        // Long instrumental break: no stale line left lit (player behaviour).
        assertNull(IslandLyrics.currentText(lines, 6_000))
        assertEquals("second line", IslandLyrics.currentText(lines, 13_000))
        // Before the first line and after the list ends cleanly.
        assertNull(IslandLyrics.currentText(lines, -1))
        assertEquals("second line", IslandLyrics.currentText(lines, 15_500))
        assertNull(IslandLyrics.currentText(emptyList(), 0))
    }

    @Test fun lyricSignatureTracksArrivalAndTrackChange() {
        assertEquals("", IslandLyrics.signature(null, synced))
        assertEquals("", IslandLyrics.signature("vid1", null))
        assertEquals("vid1:2:0:12000", IslandLyrics.signature("vid1", synced))
        assertFalse(IslandLyrics.signature("vid1", synced) == IslandLyrics.signature("vid2", synced))
    }

    // -------------------------------------------------------------------- swipe

    private fun coordinator() = IslandSwipeCoordinator(slopPx = 10f, swipeMinPx = 40f)

    private fun downSwipe(c: IslandSwipeCoordinator, x: Float = 100f, y: Float = 50f): IslandGesture {
        assertTrue(c.onDown(7, x, y, IslandOverlayMode.COMPACT, insidePill = true))
        assertEquals(SwipeAction.PASS, c.onMove(7, x, y + 5f))
        assertEquals(SwipeAction.CANCEL_TAP, c.onMove(7, x, y + 30f))
        assertEquals(SwipeAction.SUPPRESS, c.onMove(7, x, y + 60f))
        return c.onUp(7, x, y + 120f, IslandGesture.OPEN_TOOLS)
    }

    @Test fun stationaryTapPassesThroughUntouched() {
        val c = coordinator()
        // Down over the artwork region (inside the pill), barely moving.
        assertTrue(c.onDown(0, 40f, 50f, IslandOverlayMode.COMPACT, insidePill = true))
        assertEquals(SwipeAction.PASS, c.onMove(0, 41f, 53f))
        assertEquals(IslandGesture.NONE, c.onUp(0, 41f, 53f, IslandGesture.OPEN_TOOLS))
        assertFalse(c.isTracking)
    }

    @Test fun downSwipeFromAnyPillRegionExpandsAndCancelsTheTap() {
        // Artwork (left), soundwave (right) and pill centre are all the same
        // arbitration: inside the pill, the region cannot eat the swipe.
        for (x in listOf(40f, 160f, 100f)) {
            val c = coordinator()
            assertEquals(IslandGesture.EXPAND, downSwipe(c, x = x))
            assertFalse(c.isSwiping)
        }
    }

    @Test fun shortDragCancelsTapButDoesNotExpand() {
        val c = coordinator()
        assertTrue(c.onDown(1, 100f, 50f, IslandOverlayMode.COMPACT, insidePill = true))
        assertEquals(SwipeAction.CANCEL_TAP, c.onMove(1, 100f, 80f))
        assertEquals(IslandGesture.NONE, c.onUp(1, 100f, 70f, IslandGesture.OPEN_TOOLS))
    }

    @Test fun upAndSidewaysSwipesDismissTheCompactPeek() {
        val up = coordinator()
        assertTrue(up.onDown(2, 100f, 100f, IslandOverlayMode.COMPACT, insidePill = true))
        assertEquals(SwipeAction.CANCEL_TAP, up.onMove(2, 100f, 60f))
        assertEquals(IslandGesture.DISMISS, up.onUp(2, 100f, 0f, IslandGesture.OPEN_TOOLS))

        val side = coordinator()
        assertTrue(side.onDown(3, 100f, 50f, IslandOverlayMode.COMPACT, insidePill = true))
        assertEquals(SwipeAction.CANCEL_TAP, side.onMove(3, 160f, 55f))
        assertEquals(IslandGesture.DISMISS, side.onUp(3, 220f, 55f, IslandGesture.OPEN_TOOLS))
    }

    @Test fun diagonalDownSwipeCountsAsDown() {
        val c = coordinator()
        assertTrue(c.onDown(4, 100f, 50f, IslandOverlayMode.COMPACT, insidePill = true))
        assertEquals(SwipeAction.CANCEL_TAP, c.onMove(4, 115f, 90f))
        assertEquals(IslandGesture.EXPAND, c.onUp(4, 130f, 160f, IslandGesture.OPEN_TOOLS))
    }

    @Test fun idleDownSwipeUsesTheUpstreamIdleDecision() {
        val c = coordinator()
        assertTrue(c.onDown(5, 100f, 50f, IslandOverlayMode.IDLE, insidePill = true))
        assertEquals(SwipeAction.CANCEL_TAP, c.onMove(5, 100f, 90f))
        assertEquals(
            IslandGesture.OPEN_INBOX,
            c.onUp(5, 100f, 180f, IslandGesture.OPEN_INBOX),
        )
    }

    @Test fun expandedAndOutsidePillAreNeverArbitrated() {
        val c = coordinator()
        // Expanded card controls keep their own touch handling entirely.
        assertFalse(c.onDown(6, 100f, 50f, IslandOverlayMode.EXPANDED, insidePill = true))
        assertEquals(SwipeAction.PASS, c.onMove(6, 100f, 190f))
        assertEquals(IslandGesture.NONE, c.onUp(6, 100f, 190f, IslandGesture.OPEN_TOOLS))
        // The bubble beside the pill keeps its click/long-press.
        assertFalse(c.onDown(6, 10f, 50f, IslandOverlayMode.COMPACT, insidePill = false))
        assertFalse(c.isTracking)
    }

    @Test fun secondPointerAndCancelAbandonTheSwipe() {
        val c = coordinator()
        assertTrue(c.onDown(8, 100f, 50f, IslandOverlayMode.COMPACT, insidePill = true))
        assertEquals(SwipeAction.CANCEL_TAP, c.onMove(8, 100f, 90f))
        assertTrue(c.onSecondPointerDown())
        assertEquals(IslandGesture.NONE, c.onUp(8, 100f, 200f, IslandGesture.OPEN_TOOLS))

        val d = coordinator()
        assertTrue(d.onDown(9, 100f, 50f, IslandOverlayMode.COMPACT, insidePill = true))
        assertEquals(SwipeAction.CANCEL_TAP, d.onMove(9, 100f, 90f))
        d.onCancel()
        assertFalse(d.isTracking)
        assertEquals(IslandGesture.NONE, d.onUp(9, 100f, 200f, IslandGesture.OPEN_TOOLS))
    }

    @Test fun otherPointersDoNotMoveATrackedSwipe() {
        val c = coordinator()
        assertTrue(c.onDown(11, 100f, 50f, IslandOverlayMode.COMPACT, insidePill = true))
        assertEquals(SwipeAction.PASS, c.onMove(12, 100f, 200f))
        assertEquals(IslandGesture.NONE, c.onUp(11, 100f, 52f, IslandGesture.OPEN_TOOLS))
    }
}
