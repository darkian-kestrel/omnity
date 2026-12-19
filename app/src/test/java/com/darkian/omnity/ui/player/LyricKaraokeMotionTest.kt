package com.darkian.omnity.ui.player

import com.darkian.omnity.data.lyrics.LyricWord
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The Mochy-ported karaoke head (LyricKaraokeMotion.kt): word ranges follow the joined
 * line text, the head tracks the position inside a word, and a held note glows and
 * swells while a quick word does neither.
 */
class LyricKaraokeMotionTest {

    private val words = listOf(
        LyricWord("hello ", 1_000, 1_600),
        LyricWord("world", 1_600, 2_100),
    )
    private val text = "hello world"

    @Test fun timedRangesFollowTheJoinedTextAndCapEndsAtTheNextStart() {
        val ranges = karaokeTimedRanges(text, words)
        assertEquals(2, ranges.size)
        assertEquals(0, ranges[0].start)
        assertEquals(6, ranges[0].end)
        assertEquals(6, ranges[1].start)
        assertEquals(text.length, ranges[1].end)
        assertEquals(1.0, ranges[0].startTime, 1e-9)
        assertEquals(1.6, ranges[0].endTime, 1e-9)
    }

    @Test fun headSitsInsideTheWordBeingSung() {
        val ranges = karaokeTimedRanges(text, words)
        val head = karaokeHeadFor(text)
        head.advance(ranges, positionSec = 1.3, dt = 0.016f, wordMotion = true)
        // Halfway through "hello" (6 chars inc. space, space shares a little time).
        assertTrue(head.offset.floatValue in 2f..4f)
        head.advance(ranges, positionSec = 3.0, dt = 0.016f, wordMotion = true)
        assertEquals(text.length.toFloat(), head.offset.floatValue, 1e-3f)
    }

    @Test fun aHeldNoteGlowsAndItsLettersRise() {
        val slow = listOf(LyricWord("hold", 0, 1_700))
        val ranges = karaokeTimedRanges("hold", slow)
        val head = karaokeHeadFor("hold")
        repeat(120) { head.advance(ranges, positionSec = 0.85, dt = 0.016f, wordMotion = true) }
        assertTrue("held note should glow", head.glow.floatValue > 0.5f)
        // Halfway through the word the first letter is well up; the last letters are
        // still on their way (Mochy's rise blends a whole-word rise with a per-letter one).
        assertTrue("first letter should have risen", head.rise.first() > 0.4f)
        assertTrue("every letter should be partly up", head.rise.all { it > 0.15f })
        assertTrue("held note should swell", head.swell.any { it > 0.2f })
    }

    @Test fun aQuickWordDoesNotGlow() {
        val fast = listOf(LyricWord("hi", 0, 120))
        val ranges = karaokeTimedRanges("hi", fast)
        val head = karaokeHeadFor("hi")
        repeat(60) { head.advance(ranges, positionSec = 0.06, dt = 0.016f, wordMotion = true) }
        assertTrue(head.glow.floatValue < 0.05f)
    }
}
