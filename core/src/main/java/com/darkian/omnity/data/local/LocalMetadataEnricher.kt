package com.darkian.omnity.data.local

import android.content.Context
import android.net.Uri
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import com.darkian.omnity.data.DebugLog
import com.darkian.omnity.data.SavedFile
import com.darkian.omnity.data.Http
import com.darkian.omnity.data.covers.AlbumCovers
import com.darkian.omnity.data.library.LibraryArtwork
import com.darkian.omnity.data.lyrics.Lyrics
import com.darkian.omnity.data.lyrics.LyricsRepository
import com.darkian.omnity.data.lyrics.TrackNameCleaner
import com.darkian.omnity.data.metadata.RecordingMetadataProviders
import com.darkian.omnity.data.metadata.TrackMetadata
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
import okhttp3.Request

/** Whether a local file's tags can be trusted to name a recording, for [LocalMetadataEnricher]. */
internal object LocalIdentification {
    data class FilenameMatch(val title: String, val artist: String?)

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

    /**
     * Make search hypotheses from a display filename without changing that filename or
     * claiming which side of a separator is the artist. Providers must validate the result.
     */
    fun filenameMatches(filename: String): List<FilenameMatch> {
        val stem = filename.substringAfterLast('/').substringAfterLast('\\')
            .replace(Regex("(?i)\\.(mp3|m4a|aac|flac|ogg|opus|wav|wma|aiff?)$"), "")
        var cleaned = stem.trim()
        val noise = Regex(
            "(?i)(?:\\s*[(\\[][^)\\]]*(?:official|lyrics?|lyric\\s+video|visuali[sz]er|\\bhd\\b|\\bhq\\b|\\b4k\\b|\\d{3,4}p)[^)\\]]*[)\\]])+$|(?:[_\\s-]+)(?:official[ _-]*(?:audio|video)|lyrics?|lyric[ _-]*video|visuali[sz]er|hd|hq|4k|\\d{3,4}p)$",
        )
        while (true) {
            val next = noise.replace(cleaned, "").trim().trimEnd('_', '-', ' ')
            if (next == cleaned) break
            cleaned = next
        }
        if (cleaned.isBlank()) return emptyList()

        // The three separator spellings are deliberately recognized before ordinary
        // underscores are expanded, so a meaningful hyphen inside a title is retained.
        val separator = Regex("\\s*(?:_-_| - |__)\\s*")
        val match = separator.find(cleaned)
        if (match == null) {
            val title = cleaned.replace('_', ' ').replace(Regex("\\s+"), " ").trim()
            return if (genericTitle(title)) emptyList() else listOf(FilenameMatch(title, null))
        }

        val left = cleaned.substring(0, match.range.first).replace('_', ' ').replace(Regex("\\s+"), " ").trim()
        val right = cleaned.substring(match.range.last + 1).replace('_', ' ').replace(Regex("\\s+"), " ").trim()
        if (left.isBlank() || right.isBlank()) return emptyList()
        val candidates = listOf(FilenameMatch(right, left), FilenameMatch(left, right))
            .filter { !genericTitle(it.title) && it.artist?.let(::reliableArtist) == true }
        return candidates.distinctBy { it.title.lowercase(Locale.ROOT) to it.artist?.lowercase(Locale.ROOT) }
    }

    /** Existing valid tags lead; filename interpretations supplement only missing tag fields. */
    fun hypotheses(song: Song, filename: String): List<RecordingHypothesis> {
        val cleaned = TrackNameCleaner.clean(song.title, song.artist)
        val taggedTitle = cleaned.title.takeUnless(::genericTitle)
        val taggedArtist = cleanArtist(song.artist).takeIf(::reliableArtist)
        val album = song.albumName?.takeIf(String::isNotBlank)
        val output = linkedMapOf<String, RecordingHypothesis>()
        if (taggedTitle != null) {
            val h = RecordingHypothesis(taggedTitle, taggedArtist, album)
            output["${taggedTitle.lowercase(Locale.ROOT)}|${taggedArtist.orEmpty().lowercase(Locale.ROOT)}"] = h
        }
        if (taggedArtist == null || taggedTitle == null) {
            filenameMatches(filename).forEach { parsed ->
                val title = if (taggedTitle != null && normalize(taggedTitle) == normalize(parsed.title)) taggedTitle else parsed.title
                val artist = taggedArtist ?: parsed.artist
                val h = RecordingHypothesis(title, artist, album)
                output.putIfAbsent("${title.lowercase(Locale.ROOT)}|${artist.orEmpty().lowercase(Locale.ROOT)}", h)
            }
        }
        return output.values.toList()
    }

    private fun normalize(value: String) = value.lowercase(Locale.ROOT).replace(Regex("[^\\p{L}\\p{N}]"), "")

    fun cleanArtist(value: String) = value.trim()
        .replace(Regex("(?i)\\s*(?:VEVO|- Topic|Official|Music)$"), "").trim()

    /** Title/artist worth searching catalogues with, after the usual upload-title tidying. */
    fun cleaned(song: Song): Pair<String, String>? {
        val cleaned = TrackNameCleaner.clean(song.title, song.artist)
        var title = cleaned.title
        var artist = cleanArtist(song.artist).takeIf(::reliableArtist) ?: cleaned.artist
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
 * to its disk cache; [AlbumCovers] keeps its answers, firm "none"s included, and the matching
 * artwork URLs to the durable local metadata record). Identification is validated before a
 * result is applied, and files with generic names are rejected when tags are insufficient.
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
    private val stagedTagWrites = ConcurrentHashMap<String, StagedAudioTags>()
    private val safeToWrite = ConcurrentHashMap.newKeySet<String>()
    data class TagWriteRequest(
        val videoId: String, val uri: Uri, val displayName: String, val fromPickedFolder: Boolean,
        val intentSender: android.content.IntentSender? = null,
    )
    private val _tagWriteRequests = MutableStateFlow<List<TagWriteRequest>>(emptyList())
    /** Staged tag writes that are no longer for the file currently playing. */
    val tagWriteRequests: StateFlow<List<TagWriteRequest>> = _tagWriteRequests.asStateFlow()
    /** Last empty answers, by "<videoId>|lyrics|artwork": providers aren't re-asked before due. */
    private val emptyAt = ConcurrentHashMap<String, Long>()
    private var savedFile: SavedFile? = null
    private var saveJob: Job? = null
    @Volatile private var recoveryJob: Job? = null
    @Volatile private var connectivity: ConnectivityManager? = null
    @Volatile private var appContext: Context? = null

    private val _updated = MutableStateFlow<Pair<String, Long>?>(null)
    /** The last recording enriched (id to a tick), so the player can pick its new words/art up. */
    val updated: StateFlow<Pair<String, Long>?> = _updated.asStateFlow()

    fun init(context: Context) {
        val app = context.applicationContext
        appContext = app
        LocalMetadataStore.init(app)
        recoveryJob = scope.launch(Dispatchers.IO) { AudioMetadataTagger.recover(app) }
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
        if (!running.add(song.videoId)) return
        scope.launch {
            try {
                val recovery = recoveryJob
                recovery?.join()
                if (recovery?.isCancelled == true) {
                    DebugLog.w(TAG, "Tag recovery is incomplete; skipping enrichment for ${song.videoId}")
                    return@launch
                }
                run(song, durationMs)
            } catch (error: Exception) {
                DebugLog.w(TAG, "Enrichment failed for ${song.videoId}: ${error.message}")
            } finally {
                running.remove(song.videoId)
            }
        }
    }

    private suspend fun run(song: Song, durationMs: Long) {
        val isOnline = online()
        val filename = displayName(song) ?: song.title
        val embedded = AudioMetadataTagger.inspect(
            appContext ?: return, LocalMusic.contentUri(song.videoId), filename, durationMs,
        )
        val inspectedSong = song.copy(
            title = embedded?.title?.takeUnless(LocalIdentification::genericTitle) ?: song.title,
            artist = embedded?.artist?.takeIf(LocalIdentification::reliableArtist) ?: song.artist,
            albumName = embedded?.album?.takeIf(String::isNotBlank) ?: song.albumName,
        )
        val embeddedLyrics = embedded?.lyrics
        val hypotheses = LocalIdentification.hypotheses(inspectedSong, filename)
        if (hypotheses.isEmpty()) {
            DebugLog.d(TAG, "No usable tags or filename for ${song.videoId}")
            return
        }
        val fingerprint = listOf(filename, durationMs, inspectedSong.title, inspectedSong.artist, inspectedSong.albumName.orEmpty()).joinToString("|")
        val stored = LocalMetadataStore.get(song.videoId, fingerprint) ?: LocalMetadataStore.get(song.videoId)
            ?.takeIf { entry ->
                (entry.taggingState == "tagged" || (
                    entry.state == "identified" && entry.title.equals(inspectedSong.title, ignoreCase = true) &&
                        entry.artist.equals(inspectedSong.artist, ignoreCase = true) &&
                        (entry.album.isNullOrBlank() || entry.album.equals(inspectedSong.albumName, ignoreCase = true))
                    )) && (entry.durationMs <= 0 || kotlin.math.abs(entry.durationMs - durationMs) <= 5_000)
            }
        val storedMetadata = stored?.takeIf { it.state == "identified" && it.title != null && it.artist != null }
            ?.let { record -> TrackMetadata(
                recordingId = record.recordingId.orEmpty(), title = record.title!!, credits = record.artist!!,
                isrcs = emptyList(), album = record.album, releaseDate = null,
                durationMs = record.durationMs, provider = record.provider.orEmpty(),
            ) }
        if (!isOnline && storedMetadata == null) {
            LocalMetadataStore.put(song.videoId, LocalMetadataStore.Entry(
                fingerprint, "provider_unavailable", System.currentTimeMillis(), durationMs = durationMs,
            ))
            return
        }
        if (!isOnline) return
        val identification = if (storedMetadata != null) RecordingIdentification.Identified(storedMetadata, stored?.confidence ?: 1.0)
        else {
            val retryWindow = when (stored?.state) {
                "provider_unavailable" -> PROVIDER_RETRY_MS
                "ambiguous" -> AMBIGUOUS_RETRY_MS
                "no_candidate" -> MISS_RETRY_MS
                else -> 0L
            }
            if (stored != null && System.currentTimeMillis() - stored.attemptedAt < retryWindow) return
            RecordingIdentifier(RecordingMetadataProviders.all).identify(hypotheses, durationMs)
        }
        val metadata = (identification as? RecordingIdentification.Identified)?.metadata
        if (metadata == null) {
            val status = when (identification) {
                RecordingIdentification.Ambiguous -> "ambiguous recording match"
                RecordingIdentification.ProviderUnavailable -> "metadata providers unavailable"
                else -> "no validated recording candidate"
            }
            DebugLog.d(TAG, "$status for ${song.videoId}")
            val state = when (identification) {
                RecordingIdentification.Ambiguous -> "ambiguous"
                RecordingIdentification.ProviderUnavailable -> "provider_unavailable"
                else -> "no_candidate"
            }
            LocalMetadataStore.put(song.videoId, LocalMetadataStore.Entry(fingerprint, state, System.currentTimeMillis(), durationMs = durationMs))
            return
        }
        // Valid embedded values take priority. A candidate fills only absent or generic tags.
        val tagged = TrackNameCleaner.clean(inspectedSong.title, inspectedSong.artist)
        val title = tagged.title.takeUnless(LocalIdentification::genericTitle) ?: metadata.title
        val artist = LocalIdentification.cleanArtist(inspectedSong.artist).takeIf(LocalIdentification::reliableArtist) ?: metadata.credits
        val album = inspectedSong.albumName?.takeIf(String::isNotBlank) ?: metadata.album
        val cleaned = inspectedSong.copy(title = title, artist = artist, albumName = album)
        LocalMetadataStore.put(song.videoId, LocalMetadataStore.Entry(
            fingerprint = fingerprint, state = "identified", attemptedAt = System.currentTimeMillis(),
            title = title, artist = artist, album = album, provider = metadata.provider,
            recordingId = metadata.recordingId, confidence = (identification as RecordingIdentification.Identified).confidence,
            durationMs = durationMs, fileFormat = filename.substringAfterLast('.', "").lowercase(Locale.ROOT),
            encoding = embedded?.encoding ?: stored?.encoding, lyrics = embeddedLyrics ?: stored?.lyrics,
            lyricsState = if (embeddedLyrics != null) "available" else stored?.lyricsState ?: "missing",
            lyricsAttemptedAt = stored?.lyricsAttemptedAt ?: 0,
            artworkState = stored?.artworkState ?: "missing", artworkAttemptedAt = stored?.artworkAttemptedAt ?: 0,
            taggingState = stored?.taggingState ?: "pending",
            taggingDetail = stored?.taggingDetail,
        ))
        stageTags(song, filename, title, artist, album, fingerprint)
        val now = System.currentTimeMillis()
        val lyricsDue = when (stored?.lyricsState) {
            "available" -> false
            "provider_unavailable" -> now - (stored.lyricsAttemptedAt) >= PROVIDER_RETRY_MS
            "not_found" -> now - stored.lyricsAttemptedAt >= LYRICS_RETRY_MS
            else -> due("${song.videoId}|lyrics", LYRICS_RETRY_MS)
        }
        val artworkDue = when (stored?.artworkState) {
            "available", "not_found" -> false
            "provider_unavailable" -> now - stored.artworkAttemptedAt >= PROVIDER_RETRY_MS
            else -> due("${song.videoId}|artwork", ARTWORK_RETRY_MS)
        }
        val needLyrics = embeddedLyrics == null && stored?.lyricsState != "available" && !LyricsRepository.readyFor(song.videoId) && lyricsDue
        val needArtwork = embedded?.hasArtwork != true && !AlbumCovers.answered(cleaned) && artworkDue

        var foundLyrics = false
        var foundArtwork: String? = null
        coroutineScope {
            val jobs = mutableListOf<kotlinx.coroutines.Deferred<Unit>>()
            if (needLyrics) jobs += async {
                val result = runCatching {
                    LyricsRepository.lyricsForEnrichment(song.videoId, title, artist, durationMs)
                }.getOrNull()
                val lyrics = result?.lyrics
                foundLyrics = lyrics != null
                val lyricsState = when {
                    lyrics != null -> "available"
                    result == null -> "provider_unavailable"
                    result?.transientProviderFailure == true -> "provider_unavailable"
                    else -> "not_found"
                }
                LocalMetadataStore.update(song.videoId, fingerprint) {
                    it.copy(lyrics = lyrics ?: it.lyrics, lyricsState = lyricsState, lyricsAttemptedAt = System.currentTimeMillis())
                }
                recordEmpty("${song.videoId}|lyrics", foundLyrics)
            }
            if (needArtwork) jobs += async {
                // AlbumCovers itself leaves a file with real embedded art alone.
                val cover = runCatching { AlbumCovers.coverFor(cleaned, durationMs) }.getOrNull()
                foundArtwork = cover
                val artworkState = when {
                    cover != null -> "available"
                    AlbumCovers.answered(cleaned) -> "not_found"
                    else -> "provider_unavailable"
                }
                LocalMetadataStore.update(song.videoId, fingerprint) {
                    it.copy(artworkState = artworkState, artworkAttemptedAt = System.currentTimeMillis(), artworkUrl = cover ?: it.artworkUrl)
                }
                // A firm "none" is remembered by AlbumCovers itself (answered() then
                // short-circuits above); anything else empty backs off for a day here.
                recordEmpty("${song.videoId}|artwork", artworkState != "provider_unavailable")
            }
            jobs.awaitAll()
        }
        // Stage the independently retrieved fields from the untouched original. Existing valid
        // embedded content is preserved, and all newly written values are validated together.
        if (foundLyrics || foundArtwork != null) {
            val enrichedLyrics = if (foundLyrics) LocalMetadataStore.get(song.videoId)?.lyrics else embeddedLyrics
            val enrichedArtwork = foundArtwork?.let(::downloadArtwork)
            if (foundArtwork != null && enrichedArtwork != null) LibraryArtwork.keep(foundArtwork!!, enrichedArtwork)
            stageTags(
                song, filename, title, artist, album, fingerprint,
                lyrics = enrichedLyrics,
                artwork = enrichedArtwork,
                allowRestage = true,
            )
        }
        // Also refresh canonical tags that were recovered without a lyrics/artwork hit.
        _updated.value = song.videoId to System.currentTimeMillis()
    }

    private suspend fun stageTags(
        song: Song, filename: String, title: String, artist: String, album: String?, fingerprint: String,
        lyrics: Lyrics? = null, artwork: ByteArray? = null, allowRestage: Boolean = false,
    ) {
        if (LocalMetadataStore.get(song.videoId)?.taggingState == "tagged") return
        if (stagedTagWrites.containsKey(song.videoId)) {
            if (!allowRestage) return
            stagedTagWrites.remove(song.videoId)?.stagedFile?.delete()
            safeToWrite.remove(song.videoId)
            _tagWriteRequests.value = _tagWriteRequests.value.filterNot { it.videoId == song.videoId }
        }
        val context = appContext ?: return
        if (!AudioMetadataTagger.supported(filename)) {
            LocalMetadataStore.update(song.videoId, fingerprint) { it.copy(taggingState = "unsupported_format", taggingDetail = filename.substringAfterLast('.', "unknown")) }
            return
        }
        val uri = runCatching { LocalMusic.contentUri(song.videoId) }.getOrNull() ?: return
        when (val result = AudioMetadataTagger.stage(
            context, uri, filename,
            AudioTagPatch(title = title, artist = artist, album = album, lyrics = lyrics, artwork = artwork),
        )) {
            is TagStageResult.Ready -> {
                stagedTagWrites[song.videoId] = result.staged
                LocalMetadataStore.update(song.videoId, fingerprint) { it.copy(taggingState = "staged", taggingDetail = null) }
            }
            TagStageResult.NoChange -> LocalMetadataStore.update(song.videoId, fingerprint) {
                it.copy(taggingState = "no_change", taggingDetail = null)
            }
            TagStageResult.UnsupportedFormat -> LocalMetadataStore.update(song.videoId, fingerprint) { it.copy(taggingState = "unsupported_format") }
            is TagStageResult.Failed -> LocalMetadataStore.update(song.videoId, fingerprint) { it.copy(taggingState = "write_failed", taggingDetail = result.reason) }
        }
    }

    /** Fetch a validated candidate cover once for embedding and the persistent artwork store. */
    private fun downloadArtwork(url: String): ByteArray? = runCatching {
        Http.client.newCall(Request.Builder().url(url).build()).execute().use { response ->
            if (!response.isSuccessful) return null
            val body = response.body ?: return null
            if (body.contentLength() > MAX_EMBEDDED_ARTWORK_BYTES) return null
            body.byteStream().use { input ->
                val output = java.io.ByteArrayOutputStream()
                val buffer = ByteArray(16 * 1024)
                while (true) {
                    val count = input.read(buffer)
                    if (count < 0) break
                    if (output.size() + count > MAX_EMBEDDED_ARTWORK_BYTES) return null
                    output.write(buffer, 0, count)
                }
                output.toByteArray().takeIf { it.isNotEmpty() }
            }
        }
    }.getOrNull()

    /** Called when the player changes items; a staged copy is offered only after its source stops playing. */
    fun onPlaybackTransition(currentVideoId: String?) {
        stagedTagWrites.keys.filter { it != currentVideoId }.forEach { id ->
            if (!safeToWrite.add(id)) return@forEach
            val staged = stagedTagWrites[id] ?: return@forEach
            val request = TagWriteRequest(id, staged.originalUri, staged.displayName, MusicFolder.isFolderSong(id))
            _tagWriteRequests.value = _tagWriteRequests.value.filterNot { it.videoId == id } + request
        }
    }

    /** Called after Android's MediaStore approval UI (or a persisted SAF write grant) succeeds. */
    fun commitTagWrite(videoId: String, approved: Boolean) {
        val staged = stagedTagWrites[videoId] ?: return
        val context = appContext ?: return
        if (!approved) {
            LocalMetadataStore.update(videoId, LocalMetadataStore.get(videoId)?.fingerprint.orEmpty()) {
                it.copy(taggingState = "permission_denied", taggingDetail = null)
            }
            safeToWrite.remove(videoId)
            _tagWriteRequests.value = _tagWriteRequests.value.filterNot { it.videoId == videoId }
            return
        }
        scope.launch {
            when (val result = AudioMetadataTagger.commit(context, staged, authorized = true)) {
                TagCommitResult.Verified -> {
                    stagedTagWrites.remove(videoId)
                    safeToWrite.remove(videoId)
                    _tagWriteRequests.value = _tagWriteRequests.value.filterNot { it.videoId == videoId }
                    if (MusicFolder.isFolderSong(videoId)) MusicFolder.forgetScan()
                    LocalMetadataStore.update(videoId, LocalMetadataStore.get(videoId)?.fingerprint.orEmpty()) {
                        it.copy(taggingState = "tagged", taggingDetail = null)
                    }
                }
                is TagCommitResult.PermissionRequired -> {
                    LocalMetadataStore.update(videoId, LocalMetadataStore.get(videoId)?.fingerprint.orEmpty()) {
                        it.copy(taggingState = "permission_required")
                    }
                    if (result.action != null) _tagWriteRequests.value = _tagWriteRequests.value.map {
                        if (it.videoId == videoId) it.copy(intentSender = result.action) else it
                    }
                }
                is TagCommitResult.Failed -> {
                    discardStagedWrite(videoId, staged)
                    LocalMetadataStore.update(videoId, LocalMetadataStore.get(videoId)?.fingerprint.orEmpty()) {
                        it.copy(taggingState = "write_failed", taggingDetail = result.reason)
                    }
                }
                is TagCommitResult.RollbackFailed -> {
                    discardStagedWrite(videoId, staged)
                    LocalMetadataStore.update(videoId, LocalMetadataStore.get(videoId)?.fingerprint.orEmpty()) {
                        it.copy(taggingState = "rollback_failed", taggingDetail = "${result.reason}; backup: ${result.backupFile.name}")
                    }
                }
            }
        }
    }

    private fun discardStagedWrite(videoId: String, staged: StagedAudioTags) {
        stagedTagWrites.remove(videoId)
        staged.stagedFile.delete()
        safeToWrite.remove(videoId)
        _tagWriteRequests.value = _tagWriteRequests.value.filterNot { it.videoId == videoId }
    }

    private fun displayName(song: Song): String? = runCatching {
        val context = appContext ?: return null
        context.contentResolver.query(
            LocalMusic.contentUri(song.videoId),
            arrayOf(android.provider.OpenableColumns.DISPLAY_NAME),
            null, null, null,
        )?.use { cursor -> if (cursor.moveToFirst()) cursor.getString(0) else null }
    }.getOrNull()

    private const val PROVIDER_RETRY_MS = 60L * 60 * 1000
    private const val AMBIGUOUS_RETRY_MS = 7L * 24 * 60 * 60 * 1000
    private const val MISS_RETRY_MS = 14L * 24 * 60 * 60 * 1000
    private const val MAX_EMBEDDED_ARTWORK_BYTES = 15L * 1024 * 1024
}
