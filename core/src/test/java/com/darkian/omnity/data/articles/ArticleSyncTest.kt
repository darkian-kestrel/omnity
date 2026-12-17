package com.darkian.omnity.data.articles

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ArticleSyncTest {
    private val feed = ArticleFeed(id = ArticleIds.feed("https://example.org/rss"), url = "https://example.org/rss", title = "Example")
    private val raw = RawArticle(
        guid = "guid-1", title = "Story", link = "https://example.org/1",
        description = "A summary", contentHtml = "<p>Body</p>", author = "Ada",
        publishedMs = 1000L, imageUrl = null, categories = emptyList(),
    )
    private val parsed = RawFeed("Example", "", null, null, listOf(raw))

    @Test fun newArticlesAreStagedOnce() {
        val staged = ArticleSync.staged(feed, parsed, 5000L)
        assertEquals(1, staged.size)
        assertEquals(ArticleIds.article(feed.id, "guid-1"), staged[0].id)
        assertEquals(feed.id, staged[0].feedId)
        assertEquals("https://example.org/1", staged[0].url)
    }

    @Test fun anImageOnlyChangeStagesSoTheThumbnailHeals() {
        val saved = ArticleSync.staged(feed, parsed, 5000L).single()
        val healed = ArticleSync.staged(
            feed,
            parsed.copy(articles = listOf(raw.copy(imageUrl = "https://example.org/thumb.jpg"))),
            6000L,
            mapOf(saved.id to saved),
        )
        assertEquals(1, healed.size)
        assertEquals("https://example.org/thumb.jpg", healed[0].imageUrl)
    }

    @Test fun anUnchangedRefreshStagesNothingAndKeepsBookmarks() {
        val saved = ArticleSync.staged(feed, parsed, 5000L).single().copy(bookmarked = true, read = true)
        assertTrue(ArticleSync.staged(feed, parsed, 6000L, mapOf(saved.id to saved)).isEmpty())

        val changed = ArticleSync.staged(
            feed,
            parsed.copy(articles = listOf(raw.copy(title = "A better title"))),
            7000L,
            mapOf(saved.id to saved),
        )
        assertEquals(1, changed.size)
        assertTrue(changed[0].bookmarked)
        assertTrue(changed[0].read)
        assertEquals("A better title", changed[0].title)
    }
}
