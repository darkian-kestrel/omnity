package com.darkian.omnity.data.articles

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = android.app.Application::class)
class ArticleStoreTest {
    private val context: Context get() = ApplicationProvider.getApplicationContext()

    @Test fun subscriptionsArticlesAndBookmarksSurviveAReopen() {
        ArticleStore.init(context)
        // A first launch starts from the seed sites, not an empty room.
        assertTrue(ArticleStore.feeds.value.isNotEmpty())
        val feed = ArticleFeed(id = ArticleIds.feed("https://example.org/rss"), url = "https://example.org/rss", title = "Example")
        val article = Article(id = ArticleIds.article(feed.id, "guid-1"), feedId = feed.id, guid = "guid-1", title = "Story", publishedMs = 1000L)

        ArticleStore.addFeed(feed)
        ArticleStore.addFeed(feed)
        assertEquals(1, ArticleStore.feeds.value.count { it.url == feed.url })
        ArticleStore.upsertArticles(listOf(article, article))
        assertEquals(1, ArticleStore.articles.value.size)
        ArticleStore.setBookmarked(article.id, true)
        ArticleStore.setRead(article.id, true)
        ArticleStore.flush()

        val file = File(context.filesDir, "articles.json")
        assertTrue(file.exists())
        assertTrue(file.readText().contains("guid-1"))

        ArticleStore.init(context)
        assertEquals(feed, ArticleStore.feed(feed.id))
        assertEquals(true, ArticleStore.article(article.id)?.bookmarked)
        assertEquals(true, ArticleStore.article(article.id)?.read)
        assertEquals(1, ArticleStore.bookmarked().size)

        ArticleStore.removeFeed(feed.id)
        assertTrue(ArticleStore.articles.value.isEmpty())
    }

    @Test fun refreshReplacesAFeedsArticlesButKeepsBookmarkedOnes() {
        ArticleStore.init(context)
        val feed = ArticleFeed(id = ArticleIds.feed("https://example.org/rss"), url = "https://example.org/rss", title = "Example")
        ArticleStore.addFeed(feed)
        fun story(guid: String, publishedMs: Long) =
            Article(id = ArticleIds.article(feed.id, guid), feedId = feed.id, guid = guid, title = guid, publishedMs = publishedMs)
        val kept = story("kept", 3000L)
        val stale = story("stale", 2000L)
        val saved = story("saved", 1000L)
        ArticleStore.upsertArticles(listOf(kept, stale, saved))
        ArticleStore.setBookmarked(saved.id, true)

        ArticleStore.removeStaleFeedArticles(feed.id, setOf(kept.id))

        assertTrue(ArticleStore.article(kept.id) != null)
        assertTrue(ArticleStore.article(stale.id) == null)
        assertTrue(ArticleStore.article(saved.id) != null)
        ArticleStore.removeFeed(feed.id)
    }
}
