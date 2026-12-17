package com.darkian.omnity.data.articles

import android.content.Context
import com.darkian.omnity.data.DebugLog
import com.darkian.omnity.data.Http
import com.darkian.omnity.data.SavedFile
import com.darkian.omnity.data.settings.AppSettings
import java.io.File
import java.security.MessageDigest
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import okhttp3.Request
import org.jsoup.Jsoup

/**
 * Read articles kept whole for offline reading: their HTML plus every picture it (and the
 * feed thumbnail) references, downloaded once and shared between articles that use the same
 * image. Independent of the music cache, with its own 256 MB allocation.
 *
 * Retention is time-based: an entry expires [AppSettings] `articleRetentionDays` (3 or 7,
 * default 7) after it was last opened — reopening renews it, and the article being read is
 * never evicted from under the reader. Over capacity, expired entries go first, then the
 * least recently opened; a picture file is deleted only when no remaining entry references it.
 */
object ArticleCache {
    private const val TAG = "Articles"
    const val CAPACITY_BYTES: Long = 256L * 1024 * 1024
    private const val MAX_IMAGE_BYTES = 12L * 1024 * 1024
    private const val DAY_MS = 24L * 60 * 60 * 1000

    @Serializable
    private data class CachedImage(val url: String, val file: String, val bytes: Long)

    @Serializable
    private data class Entry(
        val articleId: String,
        val cachedAtMs: Long,
        val lastAccessMs: Long,
        val contentBytes: Long,
        val images: List<CachedImage> = emptyList(),
    )

    @Serializable
    private data class Saved(val entries: List<Entry> = emptyList())

    private val json = Json { ignoreUnknownKeys = true }
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val lock = Any()
    private val entries = LinkedHashMap<String, Entry>()
    private var savedFile: SavedFile? = null
    private var saveJob: Job? = null

    @Volatile private var root: File? = null

    private val _revision = MutableStateFlow(0L)
    /** Bumped whenever the cached set changes, so readers re-resolve local pictures. */
    val revision: StateFlow<Long> = _revision.asStateFlow()

    fun init(context: Context) {
        val dir = File(context.filesDir, "article-cache").apply { mkdirs() }
        File(dir, "content").mkdirs()
        File(dir, "images").mkdirs()
        root = dir
        val file = SavedFile(File(dir, "index.json"), TAG)
        savedFile = file
        val saved = file.read(Saved()) { json.decodeFromString(Saved.serializer(), it) }
        synchronized(lock) {
            entries.clear()
            saved.entries.forEach { entries[it.articleId] = it }
        }
        // Writes cut short by a kill leave .part files: they were never recorded, so drop them.
        scope.launch {
            runCatching {
                dir.walkTopDown().filter { it.isFile && it.name.endsWith(".part") }.forEach { it.delete() }
                enforceLimits(activeId = null)
            }
        }
    }

    /** The downloaded copy of [url]'s picture, when an article that uses it was read here. */
    fun imageFile(url: String?): File? {
        if (url.isNullOrBlank()) return null
        val name = synchronized(lock) {
            entries.values.firstNotNullOfOrNull { entry ->
                entry.images.firstOrNull { it.url == url }?.file
            }
        } ?: return null
        val file = File(File(root ?: return null, "images"), name)
        return file.takeIf { it.isFile && it.length() > 0 }
    }

    /** Actual bytes held for cached articles (content files plus their pictures). */
    fun usedBytes(): Long {
        val base = root ?: return 0L
        val snapshot = synchronized(lock) { entries.values.toList() }
        val imagesDir = File(base, "images")
        return snapshot.sumOf { entry ->
            val content = contentFile(entry.articleId)
            (if (content.isFile) content.length() else entry.contentBytes) +
                entry.images.sumOf { img ->
                    val f = File(imagesDir, img.file)
                    if (f.isFile) f.length() else img.bytes
                }
        }
    }

    /** Reopening renews an entry's retention and recency, without touching its files. */
    fun renew(articleId: String, now: Long = System.currentTimeMillis()) {
        synchronized(lock) {
            val entry = entries[articleId] ?: return
            entries[articleId] = entry.copy(lastAccessMs = now)
        }
        save()
    }

    /**
     * Caches [article]'s body and pictures for offline reading. Downloads run beside reading,
     * never blocking opening the reader: failures (offline, a dead host) simply leave that
     * picture to Coil's remote load, and nothing partial is recorded.
     */
    suspend fun cacheArticle(article: Article) {
        // Saving means offline reading, so try to replace a feed teaser with the
        // article's readable body before recording the cached copy.
        val fullContent = ArticleContent.ensureContent(article)
        val cachedArticle = ArticleStore.article(article.id) ?: fullContent?.let { article.copy(contentHtml = it) } ?: article
        withContext(Dispatchers.IO) {
            val now = System.currentTimeMillis()
            renew(cachedArticle.id, now)
            val urls = LinkedHashSet<String>()
            cachedArticle.imageUrl?.let(::httpOrNull)?.let(urls::add)
            imageUrls(cachedArticle.contentHtml, cachedArticle.url).forEach(urls::add)

            val images = urls.mapNotNull { url ->
                downloadImage(url)?.let { (file, bytes) -> CachedImage(url, file.name, bytes) }
            }

            val html = cachedArticle.contentHtml.orEmpty()
            val contentBytes = writeContent(cachedArticle.id, html)
            synchronized(lock) {
                val existing = entries[cachedArticle.id]
                entries[cachedArticle.id] = Entry(
                    articleId = cachedArticle.id,
                    cachedAtMs = existing?.cachedAtMs ?: now,
                    lastAccessMs = now,
                    contentBytes = contentBytes,
                    images = images,
                )
            }
            save()
            _revision.value += 1
            enforceLimits(activeId = cachedArticle.id)
        }
    }

    /**
     * Brings the cache within its 256 MB: expired entries first (past the retention window
     * since last opened), then least recently opened. [activeId] — the article on screen —
     * is never evicted; shared pictures survive while any remaining entry references them.
     */
    fun enforceLimits(activeId: String?) {
        val retentionMs = AppSettings.library.value.articleRetentionDays.coerceIn(3, 7) * DAY_MS
        val now = System.currentTimeMillis()
        val evicted = mutableListOf<Entry>()
        synchronized(lock) {
            var total = entries.values.sumOf { it.contentBytes + it.images.sumOf(CachedImage::bytes) }
            if (total <= CAPACITY_BYTES) return
            val expiredIds = entries.values
                .filter { it.lastAccessMs + retentionMs <= now }.mapTo(HashSet()) { it.articleId }
            val byId = entries.values.associateBy { it.articleId }
            val ordered = ArticleCacheEviction.order(
                entries.values.map { it.articleId to it.lastAccessMs },
                expiredIds,
                activeId,
            ).mapNotNull(byId::get)
            for (entry in ordered) {
                if (total <= CAPACITY_BYTES) break
                entries.remove(entry.articleId)
                evicted.add(entry)
                total -= entry.contentBytes + entry.images.sumOf(CachedImage::bytes)
            }
            if (evicted.isNotEmpty()) {
                val referenced = entries.values.flatMap { e -> e.images.map { it.file } }.toSet()
                val toDelete = evicted.flatMap { it.images }.map { it.file }.filterNot(referenced::contains).distinct()
                val imagesDir = root?.let { File(it, "images") } ?: return
                toDelete.forEach { runCatching { File(imagesDir, it).delete() } }
                evicted.forEach { runCatching { contentFile(it.articleId).delete() } }
            }
        }
        if (evicted.isNotEmpty()) {
            save()
            _revision.value += 1
        }
    }

    /** Drops every cached article and picture (the Settings action). */
    fun clearAll() {
        synchronized(lock) { entries.clear() }
        root?.let { dir ->
            runCatching { File(dir, "content").listFiles()?.forEach { it.delete() } }
            runCatching { File(dir, "images").listFiles()?.forEach { it.delete() } }
        }
        save()
        _revision.value += 1
    }

    private fun httpOrNull(url: String): String? = url.trim().takeIf { it.startsWith("http") }

    private fun imageUrls(html: String?, baseUrl: String?): List<String> {
        if (html.isNullOrBlank()) return emptyList()
        return runCatching {
            Jsoup.parseBodyFragment(html, baseUrl.orEmpty())
                .select("img")
                .mapNotNull { element ->
                    RssParser.httpUrl(element.attr("abs:src"))
                        ?: RssParser.httpUrl(element.attr("abs:data-src"))
                        ?: RssParser.srcsetUrl(element.attr("srcset"), element.baseUri())
                }
        }.getOrDefault(emptyList())
    }

    /** Downloads [url] beside the recorded copies (dedupe by URL hash), or null on any failure. */
    private fun downloadImage(url: String): Pair<File, Long>? {
        val dir = root?.let { File(it, "images") } ?: return null
        val target = File(dir, hash(url))
        if (target.isFile && target.length() > 0) return target to target.length()
        val part = File(dir, target.name + ".part")
        return try {
            val request = Request.Builder().url(url).header("User-Agent", "Omnity/1.0 (Android; RSS reader)").build()
            var bytes = 0L
            Http.client.newCall(request).execute().use { response ->
                if (!response.isSuccessful) return null
                val body = response.body ?: return null
                body.byteStream().use { input ->
                    part.outputStream().use { output ->
                        val buffer = ByteArray(16 * 1024)
                        while (true) {
                            val n = input.read(buffer)
                            if (n < 0) break
                            bytes += n
                            if (bytes > MAX_IMAGE_BYTES) throw IllegalStateException("image too large")
                            output.write(buffer, 0, n)
                        }
                    }
                }
            }
            if (bytes == 0L || !part.renameTo(target)) {
                part.delete()
                null
            } else target to bytes
        } catch (error: Exception) {
            DebugLog.w(TAG, "Couldn't cache article image $url: ${error.message}")
            part.delete()
            null
        }
    }

    private fun writeContent(articleId: String, html: String): Long {
        val target = contentFile(articleId)
        target.parentFile?.mkdirs()
        val part = File(target.parentFile, target.name + ".part")
        part.writeText(html)
        if (!part.renameTo(target)) {
            target.delete()
            part.renameTo(target)
        }
        return target.length()
    }

    private fun contentFile(articleId: String): File =
        File(File(root, "content"), hash(articleId) + ".html")

    private fun hash(value: String): String =
        MessageDigest.getInstance("SHA-256").digest(value.toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it) }

    private fun encode(): String = synchronized(lock) {
        json.encodeToString(Saved.serializer(), Saved(entries.values.toList()))
    }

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

/** The pure half of article eviction: expired first, then least recently opened, active kept. */
internal object ArticleCacheEviction {
    fun order(
        entries: List<Pair<String, Long>>,
        expiredIds: Set<String>,
        activeId: String?,
    ): List<String> = entries
        .filter { it.first != activeId }
        .sortedWith(
            compareBy<Pair<String, Long>> { if (it.first in expiredIds) 0 else 1 }
                .thenBy { it.second }
                .thenBy { it.first },
        )
        .map { it.first }
}
