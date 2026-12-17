package com.darkian.omnity.data.local

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import com.darkian.omnity.data.DebugLog
import com.darkian.omnity.data.SavedFile
import com.darkian.omnity.data.covers.AlbumCovers
import com.darkian.omnity.data.library.LibraryArtwork
import com.darkian.omnity.data.lyrics.LyricsRepository
import com.darkian.omnity.data.lyrics.TrackNameCleaner
import com.darkian.omnity.data.model.Song
import java.io.File
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json

/** Whether a local file's tags can be trusted to name a recording, for [LocalMetadataEnricher]. */
internal object LocalIdentification {
    // Recorder-export names, not titles. Bare "song" is left out: "Song 2" is a title,
    // and a generic "Song 1" file still fails on its unreliable artist below.
    private val GENERIC_TITLE = Regex(
        """(?i)^(audio|track|recording|voice|mpeg|file|sound|clip|untitled|unknown|new\s+recording)[ _.\-]?\d*$""",
    )
    private val UNRELIABLE_ARTISTS = setOf(
        "", "<unknown>", "unknown", "unknown artist", "various artists", "various",
        "artist", "song", "video", "album", "single",
    )

    fun genericTitle(title: String): Boolean {
        val t = title.trim().removeSuffix(".mp3").removeSuffix(".m4a").removeSuffix(".flac")
            .removeSuffix(".ogg").removeSuffix(".opus").removeSuffix(".wav").trim()
        if (t.isEmpty()) return true
        if (GENERIC_TITLE.matches(t)) return true
        // Numbers and punctuation alone name nothing a catalogue can match.
        return t.count { it.isLetter() } < 2
    }

    fun reliableArtist(artist: String): Boolean =
        artist.trim().lowercase(Locale.ROOT) !in UNRELIABLE_ARTISTS

    /** Title/artist worth searching catalogues with, after the usual upload-title tidying. */
    fun cleaned(song: Song): Pair<String, String>? {
        val cleaned = TrackNameCleaner.clean(song.title, song.artist)
        var title = cleaned.title
        var artist = cleaned.artist
        // "Artist - Title" filenames with no usable artist tag: the dash still separates them.
        if (!reliableArtist(artist)) {
            val dash = song.title.indexOf(" - ")
            if (dash > 0) {
                val left = song.title.substring(0, dash).trim()
                val right = song.title.substring(dash + 3).trim()
                if (reliableArtist(left) && !genericTitle(right)) {
                    artist = left
                    title = right
                }
            }
        }
        if (genericTitle(title) || !reliableArtist(artist)) return null
        return title to artist
    }
}

/**
 * Fills a local song's missing lyrics and artwork from the catalogues Omnity already uses,
 * without ever standing in playback's way: triggered as a song starts, runs beside it, and
 * persists what it finds through the existing stores ([LyricsRepository] keeps settled lyrics
 * to its disk cache; [AlbumCovers] keeps its answers, firm "none"s included; the picture is
 * copied into [LibraryArtwork]'s durable store). Identification is by tags only — a file whose
 * name is all we have ("Audio1234", "Track 01", …) is skipped rather than risking another
 * recording's words or sleeve. Duplicate work for one recording is suppressed in flight, and
 * a field that came back empty is not asked about again for days.
 */
object LocalMetadataEnricher {
    private const val TAG = "LocalMusic"
    private const val LYRICS_RETRY_MS = 3L * 24 * 60 * 60 * 1000
    private const val ARTWORK_RETRY_MS = 24L * 60 * 60 * 1000

    private val json = Json { ignoreUnknownKeys = true }
    private val serializer = MapSerializer(String.serializer(), Long.serializer())
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val lock = Any()
    private val running = ConcurrentHashMap.newKeySet<String>()
    /** Last empty answers, by "<videoId>|lyrics|artwork": providers aren't re-asked before due. */
    private val emptyAt = ConcurrentHashMap<String, Long>()
    private var savedFile: SavedFile? = null
    private var saveJob: Job? = null
    @Volatile private var connectivity: ConnectivityManager? = null

    private val _updated = MutableStateFlow<Pair<String, Long>?>(null)
    /** The last recording enriched (id to a tick), so the player can pick its new words/art up. */
    val updated: StateFlow<Pair<String, Long>?> = _updated.asStateFlow()

    fun init(context: Context) {
        val app = context.applicationContext
        connectivity = app.getSystemService(ConnectivityManager::class.java)
        val file = SavedFile(File(app.filesDir, "local-enrichment.json"), TAG)
        savedFile = file
        val saved = file.read(emptyMap()) { json.decodeFromString(serializer, it) }
        emptyAt.putAll(saved)
        // Attempts from other recordings age out quietly; a few hundred entries is the norm.
        val cutoff = System.currentTimeMillis() - LYRICS_RETRY_MS
        emptyAt.entries.removeIf { it.value < cutoff }
    }

    private fun online(): Boolean {
        val cm = connectivity ?: return true
        return runCatching {
            val caps = cm.getNetworkCapabilities(cm.activeNetwork) ?: return false
            caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) &&
                caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
        }.getOrDefault(true)
    }

    private fun due(key: String, windowMs: Long): Boolean {
        val at = emptyAt[key] ?: return true
        return System.currentTimeMillis() - at >= windowMs
    }

    private fun recordEmpty(key: String, found: Boolean) {
        if (found) emptyAt.remove(key) else emptyAt[key] = System.currentTimeMillis()
        save()
    }

    private fun save() {
        val file = savedFile ?: return
        file.dirty = true
        saveJob?.cancel()
        saveJob = scope.launch {
            delay(400L)
            runCatching { synchronized(lock) { file.write(json.encodeToString(serializer, HashMap(emptyAt))) } }
        }
    }

    /** Called from Core.flush when the app is going away. */
    fun flush() {
        savedFile?.flushIfDirty { json.encodeToString(serializer, HashMap(emptyAt)) }
    }

    /**
     * Enriches [song] beside playback. Safe to call on every play: reliable identification is
     * required, already-kept lyrics/artwork is left alone, one job per recording runs at a time,
     * and empty answers back off instead of re-querying providers on the next play.
     */
    fun enrich(song: Song, durationMs: Long) {
        if (!LocalMusic.isLocal(song.videoId)) return
        if (durationMs <= 0) return
        val (title, artist) = LocalIdentification.cleaned(song) ?: return
        if (!running.add(song.videoId)) return
        scope.launch {
            try {
                run(song, title, artist, durationMs)
            } catch (error: Exception) {
                DebugLog.w(TAG, "Enrichment failed for ${song.videoId}: ${error.message}")
            } finally {
                running.remove(song.videoId)
            }
        }
    }

    /** The title/artist pair to search with, or null when the tags can't name the recording. */
    private suspend fun run(song: Song, title: String, artist: String, durationMs: Long) {
        if (!online()) return
        val cleaned = song.copy(title = title, artist = artist)
        val needLyrics = !LyricsRepository.readyFor(song.videoId) &&
            due("${song.videoId}|lyrics", LYRICS_RETRY_MS)
        val needArtwork = !AlbumCovers.answered(cleaned) &&
            due("${song.videoId}|artwork", ARTWORK_RETRY_MS)

        var foundLyrics = false
        var foundArtwork: String? = null
        coroutineScope {
            val jobs = mutableListOf<kotlinx.coroutines.Deferred<Unit>>()
            if (needLyrics) jobs += async {
                val lyrics = runCatching {
                    LyricsRepository.lyricsFor(song.videoId, title, artist, durationMs)
                }.getOrNull()
                foundLyrics = lyrics != null
                recordEmpty("${song.videoId}|lyrics", foundLyrics)
            }
            if (needArtwork) jobs += async {
                // AlbumCovers itself leaves a file with real embedded art alone.
                val cover = runCatching { AlbumCovers.coverFor(cleaned, durationMs) }.getOrNull()
                foundArtwork = cover
                if (cover != null) LibraryArtwork.keep(listOf(cover), opened = true)
                // A firm "none" is remembered by AlbumCovers itself (answered() then
                // short-circuits above); anything else empty backs off for a day here.
                recordEmpty("${song.videoId}|artwork", cover != null)
            }
            jobs.awaitAll()
        }
        if (foundLyrics || foundArtwork != null) {
            _updated.value = song.videoId to System.currentTimeMillis()
        }
    }
}
