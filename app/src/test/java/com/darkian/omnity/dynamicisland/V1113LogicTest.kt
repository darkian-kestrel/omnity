// Adapted from Dynamic Island for Android (https://github.com/ajitpal/dynamic-island-android),
// MIT © 2026 Ajit Kumar Pal. See THIRD_PARTY_NOTICES.md.
package com.darkian.omnity.dynamicisland

import com.darkian.omnity.dynamicisland.core.ForegroundTracker
import com.darkian.omnity.dynamicisland.core.IslandActivity
import com.darkian.omnity.dynamicisland.core.Kind
import com.darkian.omnity.dynamicisland.core.PlaybackModeCycle
import com.darkian.omnity.dynamicisland.recording.Mix
import com.darkian.omnity.dynamicisland.recording.PauseClock
import com.darkian.omnity.dynamicisland.recording.Plan
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.assertFalse
import org.junit.Test

/**
 * v1.11.3 corrections and additions: source-identity foreground suppression
 * (Omnity suppresses only as the actual mirrored source), the expanded
 * island's repeat/shuffle mode cycle, and the ported screen-recording plan.
 */
class V1113LogicTest {

    private fun activity(pkg: String, kind: Kind = Kind.MEDIA, playing: Boolean = true) = IslandActivity(
        id = "media", kind = kind, packageName = pkg, title = "Song", text = "Artist", isPlaying = playing,
    )

    private fun confirm(t: ForegroundTracker, pkg: String, at: Long): String? {
        t.onWindowEvent(pkg, at)
        return t.onWindowEvent(pkg, at + ForegroundTracker.STABLE_MS + 1)
    }

    // ---- A. Omnity is not globally exempt; identity decides ----

    @Test fun omnityForegroundWithUnrelatedSourceDoesNotSuppress() {
        // (b) Omnity itself is foregrounded, but the active mirrored source is
        // Spotify playing in the background: the island must keep showing.
        // Mere Omnity foreground/installation never suppresses.
        val t = ForegroundTracker("com.darkian.omnity")
        confirm(t, "com.darkian.omnity", 0)
        assertFalse(t.suppresses(activity("com.spotify"), hideForegroundApp = true))
        assertFalse(t.suppresses(activity("com.spotify", playing = false), hideForegroundApp = true))
    }

    @Test fun omnityAsSourceSuppressesOnlyWhileOmnityIsFront() {
        // (a) Omnity is the selected/identified source app (its own media
        // session is the activity) and Omnity is foregrounded: hide, then
        // restore on leaving, provided the activity is still valid.
        val t = ForegroundTracker("com.darkian.omnity")
        confirm(t, "com.darkian.omnity", 0)
        assertTrue(t.suppresses(activity("com.darkian.omnity"), hideForegroundApp = true))

        // Leaving Omnity restores it (background playback continues meanwhile).
        confirm(t, "com.android.chrome", 5000)
        assertFalse(t.suppresses(activity("com.darkian.omnity"), hideForegroundApp = true))

        // Returning to Omnity hides it again; switching the source to Spotify
        // while Omnity is front does not hide Spotify's activity.
        confirm(t, "com.darkian.omnity", 9000)
        assertTrue(t.suppresses(activity("com.darkian.omnity"), hideForegroundApp = true))
        assertFalse(t.suppresses(activity("com.spotify"), hideForegroundApp = true))
    }

    @Test fun suppressionStillHonoursSwitchAndExemptions() {
        val t = ForegroundTracker("com.darkian.omnity")
        confirm(t, "com.darkian.omnity", 0)
        // User switch off: nothing suppresses, Omnity-as-source included.
        assertFalse(t.suppresses(activity("com.darkian.omnity"), hideForegroundApp = false))
        // Calls and system glimpses keep upstream's exemption from anywhere.
        assertFalse(t.suppresses(activity("com.darkian.omnity", Kind.CALL), hideForegroundApp = true))
        assertFalse(t.suppresses(activity("com.darkian.omnity", Kind.SYSTEM), hideForegroundApp = true))
    }

    // ---- Repeat/shuffle mode cycle (expanded row, far left) ----

    @Test fun combinedModeFollowsTheSessionsOwnState() {
        assertEquals(PlaybackModeCycle.Combined.OFF, PlaybackModeCycle.combined(PlaybackModeCycle.REPEAT_NONE, PlaybackModeCycle.SHUFFLE_NONE))
        assertEquals(PlaybackModeCycle.Combined.REPEAT_ALL, PlaybackModeCycle.combined(PlaybackModeCycle.REPEAT_ALL, PlaybackModeCycle.SHUFFLE_NONE))
        assertEquals(PlaybackModeCycle.Combined.REPEAT_ONE, PlaybackModeCycle.combined(PlaybackModeCycle.REPEAT_ONE, PlaybackModeCycle.SHUFFLE_NONE))
        assertEquals(PlaybackModeCycle.Combined.SHUFFLE, PlaybackModeCycle.combined(PlaybackModeCycle.REPEAT_NONE, PlaybackModeCycle.SHUFFLE_ALL))
        // Shuffle on presents as shuffle even with a repeat also set (players
        // like Omnity's own allow both; the single button shows shuffle).
        assertEquals(PlaybackModeCycle.Combined.SHUFFLE, PlaybackModeCycle.combined(PlaybackModeCycle.REPEAT_ALL, PlaybackModeCycle.SHUFFLE_ALL))
        // No reported state is unavailable, never a guessed mode.
        assertEquals(PlaybackModeCycle.Combined.UNAVAILABLE, PlaybackModeCycle.combined(PlaybackModeCycle.UNKNOWN, PlaybackModeCycle.UNKNOWN))
        assertEquals(PlaybackModeCycle.Combined.UNAVAILABLE, PlaybackModeCycle.combined(PlaybackModeCycle.UNKNOWN, PlaybackModeCycle.SHUFFLE_ALL))
        assertFalse(PlaybackModeCycle.available(PlaybackModeCycle.UNKNOWN))
        assertTrue(PlaybackModeCycle.available(PlaybackModeCycle.REPEAT_NONE))
    }

    @Test fun cycleRunsOffRepeatAllRepeatOneShuffleOff() {
        var repeat = PlaybackModeCycle.REPEAT_NONE
        var shuffle = PlaybackModeCycle.SHUFFLE_NONE
        val seen = mutableListOf<PlaybackModeCycle.Combined>()
        repeat(4) {
            seen += PlaybackModeCycle.combined(repeat, shuffle)
            val next = PlaybackModeCycle.next(repeat, shuffle)!!
            repeat = next.first; shuffle = next.second
        }
        assertEquals(
            listOf(
                PlaybackModeCycle.Combined.OFF,
                PlaybackModeCycle.Combined.REPEAT_ALL,
                PlaybackModeCycle.Combined.REPEAT_ONE,
                PlaybackModeCycle.Combined.SHUFFLE,
            ),
            seen,
        )
        assertEquals(PlaybackModeCycle.Combined.OFF, PlaybackModeCycle.combined(repeat, shuffle))
        // Unavailable players cycle nowhere.
        assertNull(PlaybackModeCycle.next(PlaybackModeCycle.UNKNOWN, PlaybackModeCycle.UNKNOWN))
    }

    @Test fun repeatOnlySessionCyclesWithoutShuffle() {
        // Shuffle state unknown but repeat known: repeat-only cycle, shuffle
        // left UNKNOWN (the overlay writes only the repeat custom action).
        val one = PlaybackModeCycle.next(PlaybackModeCycle.REPEAT_ONE, PlaybackModeCycle.UNKNOWN)!!
        assertEquals(PlaybackModeCycle.REPEAT_NONE to PlaybackModeCycle.UNKNOWN, one)
        val all = PlaybackModeCycle.next(PlaybackModeCycle.REPEAT_ALL, PlaybackModeCycle.UNKNOWN)!!
        assertEquals(PlaybackModeCycle.REPEAT_ONE to PlaybackModeCycle.UNKNOWN, all)
    }

    @Test fun modeLabelsNameTheActualState() {
        assertEquals("Repeat off", PlaybackModeCycle.label(PlaybackModeCycle.Combined.OFF))
        assertEquals("Repeat all", PlaybackModeCycle.label(PlaybackModeCycle.Combined.REPEAT_ALL))
        assertEquals("Repeat one", PlaybackModeCycle.label(PlaybackModeCycle.Combined.REPEAT_ONE))
        assertEquals("Shuffle on", PlaybackModeCycle.label(PlaybackModeCycle.Combined.SHUFFLE))
        assertTrue(PlaybackModeCycle.label(PlaybackModeCycle.Combined.UNAVAILABLE).contains("not available"))
    }

    // ---- Screen-recording plan (ported pure logic) ----

    @Test fun recordingSizesFitTheCapInMultiplesOfSixteen() {
        val (w, h) = Plan.videoSize(2400, 1080, 720)
        assertEquals(1600, w); assertEquals(720, h)
        assertEquals(0, w % 16); assertEquals(0, h % 16)
        // Small screens are kept, rounded to encoder-friendly multiples.
        val (sw, sh) = Plan.videoSize(1080, 2400, 1080)
        assertTrue(sw <= 1080 && sh <= 2400)
    }

    @Test fun recordingBitrateAndNames() {
        assertTrue(Plan.bitrate(1920, 1080, 30) in 2_000_000..20_000_000)
        assertEquals(20_000_000, Plan.bitrate(3840, 2160, 60))
        assertEquals(2_000_000, Plan.bitrate(320, 240, 10))
        assertEquals("Screen Recording 2026-12-25 at 14.05.09.mp4", Plan.fileName(2026, 12, 25, 14, 5, 9))
        assertEquals("1:02:03", Plan.clock(3_723_000))
        assertEquals("0:07", Plan.clock(7_000))
    }

    @Test fun pauseClockSkipsPausedStretches() {
        val clock = PauseClock()
        clock.start(1_000_000)
        assertEquals(500_000L, clock.map(1_500_000))
        clock.pause(2_000_000)
        assertNull(clock.map(2_500_000))
        assertEquals(1_000_000L, clock.elapsedUs(3_000_000))
        clock.resume(4_000_000)
        assertEquals(1_500_000L, clock.map(4_500_000))
    }

    @Test fun mixClipsInsteadOfWrapping() {
        val out = Mix.add(shortArrayOf(30_000, -30_000, 5), shortArrayOf(10_000, -10_000, 7), 3)
        assertEquals(listOf(Short.MAX_VALUE, Short.MIN_VALUE, 12.toShort()), out.toList())
    }
}
