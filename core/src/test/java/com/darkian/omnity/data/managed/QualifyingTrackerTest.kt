package com.darkian.omnity.data.managed

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The qualifying-listen tracker (§7, §15 case 2): segment accounting across
 * pause/resume, rebuffering, seeks and mid-session speed changes. Results must
 * be identical at every playback speed — a position delta is media time.
 */
class QualifyingTrackerTest {

    private class Harness(durationMs: Long = 200_000L, songId: String = "song") {
        val clock = FakeClock()
        val scheduled = mutableListOf<Long>()
        var cancelled = 0
        val qualified = mutableListOf<Pair<String, Long>>()
        val tracker = QualifyingTracker(
            clock = clock,
            schedule = { scheduled += it },
            cancel = { cancelled++ },
            onQualify = { id, at -> qualified += id to at },
        )

        init {
            tracker.onItem(songId, durationMs)
        }
    }

    @Test fun `qualifies at 30 seconds of playing`() {
        val h = Harness()
        h.tracker.onPlayingChanged(true, 0L)
        assertEquals(listOf(30_000L), h.scheduled) // armed for the full threshold at 1x
        h.tracker.onTimerFired(30_000L)
        assertEquals(listOf("song" to h.clock.nowValue), h.qualified)
        assertTrue(h.tracker.triggered)
        // Once per session (D14): further events never re-fire.
        h.tracker.onTimerFired(60_000L)
        assertEquals(1, h.qualified.size)
    }

    @Test fun `short song qualifies at half its length`() {
        val h = Harness(durationMs = 20_000L)
        assertEquals(10_000L, h.tracker.thresholdMs())
        h.tracker.onPlayingChanged(true, 0L)
        h.tracker.onTimerFired(9_999L)
        assertTrue(h.qualified.isEmpty())
        h.tracker.onTimerFired(10_000L)
        assertEquals(1, h.qualified.size)
    }

    @Test fun `pause and resume accumulate, rebuffer never counts`() {
        val h = Harness()
        h.tracker.onPlayingChanged(true, 0L)
        h.tracker.onTimerFired(10_000L) // 10 s heard; re-arms
        h.tracker.onPlayingChanged(false, 10_000L) // pause flushes
        assertEquals(10_000L, h.tracker.consumedMs)
        h.tracker.onTimerFired(25_000L) // a stray timer while paused: no segment, no fire
        assertTrue(h.qualified.isEmpty())
        h.tracker.onPlayingChanged(true, 10_000L) // resume where it stopped
        h.tracker.onTimerFired(29_999L)
        assertTrue(h.qualified.isEmpty())
        h.tracker.onTimerFired(30_000L)
        assertEquals(1, h.qualified.size)
    }

    @Test fun `identical media-time totals at 0_5x 1x and 2x`() {
        for (speed in listOf(0.5f, 1f, 2f)) {
            val h = Harness()
            h.tracker.onParametersChanged(speed, 0L)
            h.tracker.onPlayingChanged(true, 0L)
            val expectedWall = (30_000L / speed).toLong()
            assertEquals("speed $speed arms wall check", expectedWall, h.scheduled.last())
            // The same media positions qualify at every speed (case 2).
            h.tracker.onTimerFired(29_999L)
            assertTrue("speed $speed not yet", h.qualified.isEmpty())
            h.tracker.onTimerFired(30_000L)
            assertEquals("speed $speed qualifies", 1, h.qualified.size)
        }
    }

    @Test fun `forward seek never counts as listening`() {
        val h = Harness()
        h.tracker.onPlayingChanged(true, 0L)
        h.tracker.onTimerFired(5_000L)
        h.tracker.onDiscontinuity(5_000L, 120_000L) // seek to 2:00
        assertEquals(5_000L, h.tracker.consumedMs)
        assertEquals(120_000L, h.tracker.segmentStartPos)
        h.tracker.onTimerFired(144_999L) // 25 s more heard after the seek
        assertTrue(h.qualified.isEmpty())
        h.tracker.onTimerFired(145_000L)
        assertEquals(1, h.qualified.size)
    }

    @Test fun `backward seek counts only re-listened time`() {
        val h = Harness()
        h.tracker.onPlayingChanged(true, 0L)
        h.tracker.onTimerFired(20_000L)
        h.tracker.onDiscontinuity(20_000L, 0L) // back to the start
        assertEquals(20_000L, h.tracker.consumedMs)
        h.tracker.onTimerFired(9_999L) // re-listened 10 s: total 30 s media, but 20 already counted once
        // consumed = 20_000 (first pass) + 9_999 (re-listened) < 30_000: not yet.
        assertTrue(h.qualified.isEmpty())
        h.tracker.onTimerFired(10_000L)
        assertEquals(1, h.qualified.size)
    }

    @Test fun `mid-session speed change re-arms at the new rate`() {
        val h = Harness()
        h.tracker.onPlayingChanged(true, 0L)
        assertEquals(30_000L, h.scheduled.last())
        h.tracker.onTimerFired(10_000L)
        // At 10 s in, speed doubles: remaining 20 s of media is 10 s of wall time.
        h.tracker.onParametersChanged(2f, 10_000L)
        assertEquals(10_000L, h.tracker.consumedMs)
        assertEquals(10_000L, h.tracker.scheduled.last())
        h.tracker.onTimerFired(30_000L)
        assertEquals(1, h.qualified.size)
    }

    @Test fun `a late timer after a seek does not misclassify`() {
        val h = Harness()
        h.tracker.onPlayingChanged(true, 0L)
        val armedDelay = h.scheduled.last()
        assertEquals(30_000L, armedDelay)
        // Seek back before the check fires; the re-evaluation uses live positions.
        h.tracker.onDiscontinuity(3_000L, 0L)
        h.tracker.onTimerFired(3_000L) // stale check lands: only 3 s consumed + 3 s segment
        assertTrue(h.qualified.isEmpty())
        h.tracker.onTimerFired(30_000L)
        assertEquals(1, h.qualified.size)
    }

    @Test fun `unknown duration is ineligible until known`() {
        val h = Harness(durationMs = 0L)
        assertEquals(null, h.tracker.thresholdMs())
        h.tracker.onPlayingChanged(true, 0L)
        assertTrue(h.scheduled.isEmpty())
        h.tracker.onTimerFired(60_000L)
        assertTrue(h.qualified.isEmpty())
        h.tracker.onDurationKnown(200_000L, 60_000L)
        assertEquals(30_000L, h.tracker.thresholdMs())
        // Already past the threshold in the open segment: arming fires (re-evaluated live).
        assertEquals(1, h.qualified.size)
    }

    @Test fun `new item resets everything and never touches another song`() {
        val h = Harness()
        h.tracker.onPlayingChanged(true, 0L)
        h.tracker.onTimerFired(20_000L)
        h.tracker.onItem("next", 200_000L)
        assertEquals(0L, h.tracker.consumedMs)
        assertFalse(h.tracker.triggered)
        h.tracker.onPlayingChanged(true, 0L)
        h.tracker.onTimerFired(30_000L)
        assertEquals(listOf("next" to h.clock.nowValue), h.qualified)
    }

    @Test fun `pause exactly at the threshold still qualifies`() {
        val h = Harness()
        h.tracker.onPlayingChanged(true, 0L)
        h.tracker.onPlayingChanged(false, 30_000L)
        assertEquals(1, h.qualified.size)
    }
}
