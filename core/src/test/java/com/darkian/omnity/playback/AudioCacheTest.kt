package com.darkian.omnity.playback

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AudioCacheTest {
    private val sizes = mapOf("one" to 10L, "two" to 10L, "three:hq" to 10L)

    @Test fun leastRecentlyUsedGoesFirstAndUnrecordedIsOldest() {
        val order = LruEviction.order(sizes, mapOf("one" to 300L, "two" to 100L), playingId = null)
        // three:hq was never recorded (oldest), then two, then one.
        assertEquals(listOf("three:hq", "two", "one"), order)
    }

    @Test fun replayUpdatesRecencyThroughTheVideoId() {
        // Playing "one" again records the video id; its ":hq" key inherits that recency.
        val order = LruEviction.order(
            sizes,
            mapOf("one" to 900L, "three" to 800L, "two" to 100L),
            playingId = null,
        )
        assertEquals(listOf("two", "three:hq", "one"), order)
    }

    @Test fun thePlayingSongIsNeverACandidate() {
        val order = LruEviction.order(sizes, emptyMap(), playingId = "two")
        assertTrue("two" !in order)
        assertEquals(2, order.size)
    }
}
