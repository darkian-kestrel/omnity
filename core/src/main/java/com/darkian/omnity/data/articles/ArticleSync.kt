package com.darkian.omnity.data.articles

import com.darkian.omnity.data.DebugLog
import com.darkian.omnity.data.Http
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import okhttp3.Request

/** Fetches, parses and stores articles. Independent of the player and of any other app service. */
object ArticleSync {
    private const val TAG = "Articles"
    private const val MAX_FEED_BYTES = 8L * 1024 * 1024
    private const val MAX_CONCURRENT = 4

    data class Summary(val refreshed: Int, val failed: Int, val added: Int)

    /** Reads a feed document over the app's one OkHttp client, with a hard size limit. */
    private suspend fun fetch(url: String): String = withContext(Dispatchers.IO) {
        val request = Request.Builder()
            .url(url)
            .header("User-Agent", "Omnity/1.0 (Android; RSS reader)")
            .build()
        Http.client.newCall(request).execute().use { response ->
            if (!response.isSuccessful) throw IOException("The server answered ${response.code}")
            val source = response.body?.source() ?: throw IOException("The feed was empty")
            source.request(MAX_FEED_BYTES + 1)
            if (source.buffer.size > MAX_FEED_BYTES) throw IOException("The feed is too large to read")
            source.readUtf8()
        }
    }

    private fun parse(body: String, url: String): RawFeed {
        val parsed = if (body.trimStart().startsWith("{")) RssParser.parseJsonFeed(body, url) else RssParser.parse(body, url)
        return parsed ?: throw IOException("That address isn't an RSS, Atom or JSON feed")
    }

    /** Checks an address before subscribing, so the user gets a clear error instead of an empty list. */
    suspend fun validate(url: String): ArticleFeed = withContext(Dispatchers.IO) {
        val address = url.trim()
        if (!address.startsWith("http://") && !address.startsWith("https://")) {
            throw IOException("Enter the full address, starting with https://")
        }
        val feed = parse(fetch(address), address)
        ArticleFeed(
            id = ArticleIds.feed(address),
            url = address,
            title = feed.title,
            imageUrl = feed.imageUrl,
        )
    }

    /** Maps a parsed feed to articles, keeping the reader's bookmark/read state on updates. */
    internal fun staged(
        feed: ArticleFeed,
        parsed: RawFeed,
        now: Long,
        existing: Map<String, Article> = emptyMap(),
    ): List<Article> {
        val incoming = parsed.articles.map { raw ->
            val id = ArticleIds.article(feed.id, raw.guid)
            Article(
                id = id,
                feedId = feed.id,
                guid = raw.guid,
                title = raw.title,
                summary = raw.description,
                contentHtml = raw.contentHtml,
                author = raw.author,
                url = raw.link,
                publishedMs = raw.publishedMs,
                imageUrl = raw.imageUrl,
                updatedMs = now,
            )
        }
        return incoming.filter { article ->
            val old = existing[article.id]
            // An image-only change stages too: a thumbnail fixed by the feed (or missed
            // when the article first arrived) must heal instead of staying blank forever.
            old == null || old.title != article.title || old.contentHtml != article.contentHtml ||
                old.publishedMs != article.publishedMs || old.imageUrl != article.imageUrl
        }.map { article ->
            val old = existing[article.id]
            if (old == null) article else article.copy(bookmarked = old.bookmarked, read = old.read, updatedMs = old.updatedMs)
        }
    }

    /** Refreshes one subscription. Returns the number of articles that were new. */
    suspend fun refresh(feed: ArticleFeed): Result<Int> = runCatching {
        withContext(Dispatchers.IO) {
            val parsed = parse(fetch(feed.url), feed.url)
            val existing = ArticleStore.articlesFor(feed.id).associateBy { it.id }
            val now = System.currentTimeMillis()
            val changed = staged(feed, parsed, now, existing)
            val added = changed.count { existing[it.id] == null }
            // The refresh replaces this feed's articles: ones the feed dropped go,
            // instead of lingering under the new arrivals forever.
            val incomingIds = parsed.articles.map { ArticleIds.article(feed.id, it.guid) }.toSet()
            ArticleStore.removeStaleFeedArticles(feed.id, incomingIds)
            ArticleStore.upsertArticles(changed)
            ArticleStore.updateFeed(feed.id, lastSyncMs = now, lastError = null)
            added
        }
    }.onFailure { error ->
        val message = error.message?.take(200) ?: error.javaClass.simpleName
        DebugLog.w(TAG, "Couldn't refresh ${feed.url}: $message")
        ArticleStore.updateFeed(feed.id, lastError = message)
    }

    /** Refreshes all subscriptions in a bounded number of concurrent requests. */
    suspend fun refreshAll(): Summary = coroutineScope {
        val permits = Semaphore(MAX_CONCURRENT)
        val results = ArticleStore.feeds.value.map { feed ->
            async { permits.withPermit { refresh(feed) } }
        }.awaitAll()
        Summary(
            refreshed = results.count { it.isSuccess },
            failed = results.count { it.isFailure },
            added = results.sumOf { it.getOrDefault(0) },
        )
    }
}
