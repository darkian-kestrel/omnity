package com.darkian.omnity.data.articles

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ArticleCacheTest {
    private val entries = listOf("old-expired" to 100L, "newer-expired" to 200L, "fresh" to 300L, "newest" to 400L)

    @Test fun expiredGoFirstThenLeastRecentlyOpened() {
        val order = ArticleCacheEviction.order(entries, setOf("old-expired", "newer-expired"), activeId = null)
        assertEquals(listOf("old-expired", "newer-expired", "fresh", "newest"), order)
    }

    @Test fun theArticleBeingReadIsNeverEvicted() {
        val order = ArticleCacheEviction.order(entries, setOf("old-expired"), activeId = "old-expired")
        assertTrue("old-expired" !in order)
    }
}
