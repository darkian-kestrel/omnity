package com.darkian.omnity.playback

import android.content.Context
import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi
import androidx.media3.database.StandaloneDatabaseProvider
import androidx.media3.datasource.cache.Cache
import androidx.media3.datasource.cache.ContentMetadata
import androidx.media3.datasource.cache.LeastRecentlyUsedCacheEvictor
import androidx.media3.datasource.cache.SimpleCache
import com.darkian.omnity.data.settings.AppSettings
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json

/**
 * Streamed audio kept on disk, keyed by video id rather than by URL (stream
 * URLs change every resolve), so replays and seeks inside played audio don't
 * touch the network. Least recently played tracks go first once the limit set
 * in Settings is reached. One instance per process, as SimpleCache requires;
 * a new limit takes effect the next time the app starts.
 *
 * Media3's [LeastRecentlyUsedCacheEvictor] enforces capacity as spans are
 * written. On top of it this keeps Omnity's own last-access index (keyed by
 * cache key, persisted beside the other stores so accounting and recency
 * survive restarts) and an explicit [enforceLimit] pass: without recorded
 * accesses an entry counts as oldest, the currently playing song (and any
 * entry Media3 reports locked, i.e. being written) is never evicted, and
 * eviction continues until the bytes actually on disk fit the limit.
 */
@OptIn(UnstableApi::class)
object AudioCache {
    @Volatile
    private var cache: SimpleCache? = null

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val json = Json { ignoreUnknownKeys = true }
    private val serializer = MapSerializer(String.serializer(), Long.serializer())
    private val lock = Any()
    private val access = ConcurrentHashMap<String, Long>()
    @Volatile private var accessLoaded = false
    @Volatile private var accessFile: File? = null
    private var saveJob: Job? = null

    /** The song playing now: its cache entries are off limits to eviction. */
    @Volatile
    private var playingId: String? = null

    fun get(context: Context): SimpleCache = cache ?: synchronized(this) {
        cache ?: SimpleCache(
            File(context.cacheDir, "audio"),
            LeastRecentlyUsedCacheEvictor(AppSettings.library.value.songCacheMb.toLong() * 1024 * 1024),
            StandaloneDatabaseProvider(context),
        ).also {
            cache = it
            loadAccess(context)
            // Bring an over-limit cache from the last launch back within its limit.
            val app = context.applicationContext
            scope.launch { runCatching { enforceLimit(app) } }
        }
    }

    private fun loadAccess(context: Context) {
        synchronized(lock) {
            if (accessLoaded) return
            accessLoaded = true
            accessFile = File(context.filesDir, "audio-cache-access.json")
            val f = accessFile ?: return
            runCatching { json.decodeFromString(serializer, f.readText()) }
                .getOrNull()?.let(access::putAll)
        }
    }

    private fun saveAccess() {
        val f = accessFile ?: return
        saveJob?.cancel()
        saveJob = scope.launch {
            delay(400L)
            runCatching {
                synchronized(lock) {
                    // Local plays record an access with nothing cached under it; keep the
                    // index to the most recent few thousand keys either way.
                    while (access.size > 5_000) {
                        access.minByOrNull { it.value }?.key?.let(access::remove) ?: break
                    }
                    val tmp = File(f.parentFile, "${f.name}.tmp")
                    tmp.writeText(json.encodeToString(serializer, HashMap(access)))
                    if (!tmp.renameTo(f)) { f.delete(); tmp.renameTo(f) }
                }
            }
        }
    }

    /** Marks [videoId] (and every cache key it owns) as just used, so replaying it re-ages it. */
    fun touch(context: Context, videoId: String) {
        val c = get(context)
        val now = System.currentTimeMillis()
        synchronized(lock) {
            access[videoId] = now
            runCatching { c.keys.filter { it == videoId || it.startsWith("$videoId:") } }
                .getOrDefault(emptyList()).forEach { access[it] = now }
        }
        saveAccess()
    }

    /** The song now playing: [enforceLimit] will not evict its entries. */
    fun markPlaying(videoId: String?) {
        playingId = videoId
    }

    fun usedBytes(context: Context): Long = runCatching { get(context).cacheSpace }.getOrDefault(0L)

    /** Actual cached bytes per cache key, from the spans on disk (partial downloads included). */
    fun sizesByKey(context: Context): Map<String, Long> {
        val c = get(context)
        return runCatching {
            c.keys.associateWith { key ->
                runCatching { c.getCachedSpans(key).sumOf { it.length } }.getOrDefault(0L)
            }
        }.getOrDefault(emptyMap())
    }

    /**
     * Evicts least recently used entries until the bytes on disk fit the configured limit.
     * The playing song is skipped, and a key Media3 refuses to drop (locked by an in-flight
     * write or read) is skipped for this pass rather than failing the rest. An entry larger
     * than the whole limit can never fit alongside anything, so it is evicted like any other
     * once it is no longer playing.
     */
    fun enforceLimit(context: Context) {
        val c = get(context)
        val capacity = AppSettings.library.value.songCacheMb.toLong() * 1024 * 1024
        var total = runCatching { c.cacheSpace }.getOrDefault(0L)
        if (total <= capacity) return
        val sizes = sizesByKey(context)
        val snapshot = HashMap(access)
        for (key in LruEviction.order(sizes, snapshot, playingId)) {
            if (total <= capacity) break
            runCatching { c.removeResource(key) }
            synchronized(lock) {
                access.remove(key)
                access.remove(key.substringBefore(':'))
            }
            total = runCatching { c.cacheSpace }.getOrDefault(total)
        }
        saveAccess()
    }

    /** Whether any of [videoId]'s audio is kept here, in any quality or from any source. */
    fun holds(context: Context, videoId: String): Boolean =
        runCatching { get(context).keys.any { videoId in it } }.getOrDefault(false)

    /**
     * Whether all of the stream kept under [key] is here: its length is on record and every byte
     * of it is cached. Such a song plays from the phone from start to end, so it needs no stream
     * address and nothing of it is fetched.
     */
    fun holdsWhole(cache: Cache, key: String): Boolean = runCatching {
        val length = ContentMetadata.getContentLength(cache.getContentMetadata(key))
        length > 0 && cache.isCached(key, 0, length)
    }.getOrDefault(false)

    /** Drops [videoId]'s kept audio, every copy of it; it's fetched again the next time it plays. */
    fun remove(context: Context, videoId: String) {
        val c = get(context)
        c.keys.filter { videoId in it }.forEach { runCatching { c.removeResource(it) } }
        synchronized(lock) { access.keys.filter { it == videoId || it.startsWith("$videoId:") }.forEach(access::remove) }
        saveAccess()
    }

    fun clear(context: Context) {
        val c = get(context)
        c.keys.toList().forEach { runCatching { c.removeResource(it) } }
        synchronized(lock) { access.clear() }
        saveAccess()
    }
}

/** The pure half of the LRU pass, kept testable: who goes first, and who is untouchable. */
internal object LruEviction {
    fun order(sizes: Map<String, Long>, lastAccess: Map<String, Long>, playingId: String?): List<String> {
        fun accessOf(key: String): Long =
            lastAccess[key] ?: lastAccess[key.substringBefore(':')] ?: Long.MIN_VALUE
        fun protected(key: String): Boolean =
            playingId != null && (key == playingId || key.startsWith("$playingId:"))
        return sizes.keys
            .filterNot(::protected)
            .sortedWith(compareBy<String> { accessOf(it) }.thenBy { it })
    }
}
