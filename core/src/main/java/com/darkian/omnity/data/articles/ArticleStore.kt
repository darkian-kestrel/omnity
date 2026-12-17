package com.darkian.omnity.data.articles

import android.content.Context
import com.darkian.omnity.data.SavedFile
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/**
 * Subscriptions and articles, kept on the phone in one JSON file like the other Omnity stores.
 * Feeder keeps this data in Room; the same articles are far fewer than a music library, and
 * Omnity has no Room, so a single atomically written file keeps one write path without a second
 * persistence technology. Article bodies are capped so the file stays small.
 */
object ArticleStore {
    private const val TAG = "Articles"
    private const val MAX_ARTICLES = 1200
    private const val MAX_BODY = 240_000

    @Serializable
    private data class Saved(
        val feeds: List<ArticleFeed> = emptyList(),
        val articles: List<Article> = emptyList(),
        /** The starter sites were added: removing every feed afterwards stays removed. */
        val seeded: Boolean = false,
    )

    /** Starter sources on a first launch, so the reader opens on sites to read. */
    private val SEED_FEEDS = listOf(
        "BBC News" to "https://feeds.bbci.co.uk/news/rss.xml",
        "The Guardian" to "https://www.theguardian.com/world/rss",
        "NPR" to "https://feeds.npr.org/1001/rss.xml",
        "Al Jazeera" to "https://www.aljazeera.com/xml/rss/all.xml",
        "TechCrunch" to "https://techcrunch.com/feed/",
    ).map { (title, url) -> ArticleFeed(id = ArticleIds.feed(url), url = url, title = title) }

    private val json = Json { ignoreUnknownKeys = true }
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val lock = Any()
    private var savedFile: SavedFile? = null
    private var saveJob: Job? = null
    private var seeded = false

    private val _feeds = MutableStateFlow<List<ArticleFeed>>(emptyList())
    val feeds: StateFlow<List<ArticleFeed>> = _feeds.asStateFlow()
    private val _articles = MutableStateFlow<List<Article>>(emptyList())
    val articles: StateFlow<List<Article>> = _articles.asStateFlow()

    fun init(context: Context) {
        val file = SavedFile(File(context.filesDir, "articles.json"), TAG)
        savedFile = file
        val saved = file.read(Saved()) { json.decodeFromString(Saved.serializer(), it) }
        // Seed once, on a first launch (or an install from before seeding existed that
        // never subscribed to anything): afterwards the choice is the reader's, and
        // removing every seed site leaves the shelves empty for good.
        val needsSeed = !saved.seeded && saved.feeds.isEmpty() && saved.articles.isEmpty()
        seeded = saved.seeded || needsSeed || saved.feeds.isNotEmpty() || saved.articles.isNotEmpty()
        _feeds.value = if (needsSeed) SEED_FEEDS else saved.feeds
        _articles.value = saved.articles
        if (needsSeed) save()
    }

    fun feed(id: String): ArticleFeed? = _feeds.value.firstOrNull { it.id == id }

    fun article(id: String): Article? = _articles.value.firstOrNull { it.id == id }

    /** The kept article a web link points at, if one of its feeds carried it. */
    fun articleByUrl(url: String): Article? {
        val wanted = url.trim().trimEnd('/')
        return _articles.value.firstOrNull { it.url?.trim()?.trimEnd('/')?.equals(wanted, ignoreCase = true) == true }
    }

    fun articlesFor(feedId: String): List<Article> = _articles.value.filter { it.feedId == feedId }

    fun bookmarked(): List<Article> = _articles.value.filter { it.bookmarked }.sortedByDescending { it.publishedMs }

    fun addFeed(feed: ArticleFeed) {
        synchronized(lock) {
            if (_feeds.value.any { it.url.equals(feed.url, ignoreCase = true) }) return
            _feeds.value = listOf(feed) + _feeds.value
        }
        save()
    }

    /**
     * Drops a feed's kept articles the feed no longer carries, before its fresh set is
     * upserted: a refresh replaces the feed's articles instead of shoving new ones on top
     * of stale ones. Bookmarked copies stay — saving an article is keeping it.
     */
    fun removeStaleFeedArticles(feedId: String, keepIds: Set<String>) {
        synchronized(lock) {
            _articles.value = _articles.value.filter { article ->
                article.feedId != feedId || article.id in keepIds || article.bookmarked
            }
        }
        save()
    }

    fun removeFeed(id: String) {
        synchronized(lock) {
            _feeds.value = _feeds.value.filterNot { it.id == id }
            _articles.value = _articles.value.filterNot { it.feedId == id }
        }
        save()
    }

    fun updateFeed(id: String, lastSyncMs: Long? = null, lastError: String? = null) {
        synchronized(lock) {
            _feeds.value = _feeds.value.map { feed ->
                if (feed.id == id) feed.copy(
                    lastSyncMs = lastSyncMs ?: feed.lastSyncMs,
                    lastError = lastError,
                ) else feed
            }
        }
        save()
    }

    /** Adds new articles and refreshes the ones already kept. Duplicate ids are never inserted twice. */
    fun upsertArticles(incoming: List<Article>) {
        if (incoming.isEmpty()) return
        synchronized(lock) {
            val byId = LinkedHashMap<String, Article>()
            _articles.value.forEach { byId[it.id] = it }
            incoming.forEach { article ->
                val trimmed = if ((article.contentHtml?.length ?: 0) > MAX_BODY) {
                    article.copy(contentHtml = article.contentHtml?.take(MAX_BODY))
                } else article
                val existing = byId[trimmed.id]
                if (existing == null || trimmed.updatedMs >= existing.updatedMs) byId[trimmed.id] = trimmed
            }
            _articles.value = byId.values
                .sortedWith(compareByDescending<Article> { it.publishedMs }.thenByDescending { it.updatedMs })
                .take(MAX_ARTICLES)
        }
        save()
    }

    fun setBookmarked(id: String, on: Boolean) = change(id) { it.copy(bookmarked = on) }

    fun setRead(id: String, on: Boolean) = change(id) { it.copy(read = on) }

    fun setContent(id: String, html: String) = change(id) {
        it.copy(contentHtml = html.take(MAX_BODY), updatedMs = System.currentTimeMillis())
    }

    /** Gives an article the picture found in its (upgraded) body; never replaces one it has. */
    fun setImageUrl(id: String, url: String) = change(id) {
        if (it.imageUrl.isNullOrBlank()) it.copy(imageUrl = url) else it
    }

    private fun change(id: String, edit: (Article) -> Article) {
        synchronized(lock) {
            val current = _articles.value.firstOrNull { it.id == id } ?: return
            _articles.value = _articles.value.map { if (it.id == id) edit(it) else it }
        }
        save()
    }

    private fun encode(): String = json.encodeToString(Saved.serializer(), Saved(_feeds.value, _articles.value, seeded))

    private fun save() {
        val file = savedFile ?: return
        file.dirty = true
        saveJob?.cancel()
        saveJob = scope.launch {
            delay(400L)
            runCatching { file.write(encode()) }
        }
    }

    /** Called from Core.flush when the app is going away, so no debounced write is lost. */
    fun flush() {
        savedFile?.flushIfDirty { encode() }
    }
}
