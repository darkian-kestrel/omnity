package com.darkian.omnity.data.metadata

import com.darkian.omnity.core.BuildConfig
import com.darkian.omnity.data.lossless.LosslessHttp
import com.darkian.omnity.data.model.Song
import java.text.Normalizer
import java.util.Locale
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.*
import okhttp3.HttpUrl.Companion.toHttpUrl

/** One shared gate for cover lookup and recording lookup. Network failures are never cached. */
internal object MusicBrainzRequests {
    private val gate = Mutex()
    private var last = 0L
    suspend fun <T> politely(block: suspend () -> T): T = gate.withLock {
        val wait = 1_100L - (System.nanoTime() - last) / 1_000_000
        if (wait > 0) delay(wait)
        try { block() } finally { last = System.nanoTime() }
    }
}

data class TrackMetadata(
    val recordingId: String,
    val title: String,
    val credits: String,
    val isrcs: List<String>,
    val album: String?,
    val releaseDate: String?,
    val durationMs: Long,
    val provider: String = "musicbrainz",
)

data class RecordingSearchQuery(
    val title: String,
    val artist: String? = null,
    val album: String? = null,
    val durationMs: Long = 0,
)

/** Provider boundary for normalized recording candidates; providers never choose a match. */
interface RecordingMetadataProvider {
    val id: String

    /**
     * Whether this provider can meaningfully search [query]. An inapplicable provider must
     * not be counted as a successful empty answer: doing so can turn the failure of the only
     * usable provider (MusicBrainz for title-only filenames) into a long-lived "no match".
     */
    fun supports(query: RecordingSearchQuery): Boolean = true

    suspend fun search(query: RecordingSearchQuery): List<TrackMetadata>
}

object MusicBrainzRecordingProvider : RecordingMetadataProvider {
    override val id = "musicbrainz"
    override suspend fun search(query: RecordingSearchQuery) = TrackMetadataRepository.search(query)
}

/** Apple is supplementary catalog evidence only; its artwork is deliberately not returned here. */
object AppleRecordingProvider : RecordingMetadataProvider {
    override val id = "apple-search"
    override fun supports(query: RecordingSearchQuery) =
        !query.artist.isNullOrBlank() && query.durationMs > 0 && query.title.isNotBlank()

    override suspend fun search(query: RecordingSearchQuery): List<TrackMetadata> {
        if (!supports(query)) return emptyList()
        val artist = query.artist!!
        val song = Song("local-identification", query.title, artist, null, albumName = query.album)
        val result = AppleTrackMetadataRepository.lookup(song, query.durationMs) ?: return emptyList()
        return listOf(TrackMetadata(
            recordingId = "apple:${result.id}", title = query.title, credits = result.artist,
            isrcs = emptyList(), album = result.album, releaseDate = result.releaseDate,
            durationMs = query.durationMs, provider = id,
        ))
    }
}

/** Deezer is an independent recording signal when MusicBrainz is unavailable. */
object DeezerRecordingProvider : RecordingMetadataProvider {
    override val id = "deezer"

    override fun supports(query: RecordingSearchQuery) =
        !query.artist.isNullOrBlank() && query.durationMs > 0 && query.title.isNotBlank()

    override suspend fun search(query: RecordingSearchQuery): List<TrackMetadata> {
        if (!supports(query)) return emptyList()
        return candidates(query, Deezer.search("${query.title} ${query.artist}", limit = 25))
    }

    internal fun candidates(query: RecordingSearchQuery, rows: List<Deezer.Track>): List<TrackMetadata> {
        val artist = query.artist?.takeIf(String::isNotBlank) ?: return emptyList()
        if (query.durationMs <= 0 || query.title.isBlank()) return emptyList()
        val valid = rows
            .filter { row ->
                similarity(row.title, query.title) >= 0.92 &&
                    similarity(row.artist, artist) >= 0.82 &&
                    row.durationS > 0 && kotlin.math.abs(row.durationS * 1000 - query.durationMs) <= 5_000
            }
        // Deezer returns the same recording on several releases. A supplied album
        // breaks that tie; otherwise keep the result whose length best fits the file.
        val recordings = valid.groupBy { it.isrc?.takeIf(String::isNotBlank) ?: "id:${it.id}" }
        return recordings.values.mapNotNull { editions ->
            val album = query.album?.takeIf(String::isNotBlank)
            val pool = if (album == null) editions else editions.filter {
                it.album?.let { name -> similarity(name, album) >= 0.82 } == true
            }
            pool.minByOrNull { kotlin.math.abs(it.durationS * 1000 - query.durationMs) }
                ?.let { row -> TrackMetadata(
                    recordingId = row.isrc?.takeIf(String::isNotBlank)?.let { "deezer:$it" } ?: "deezer:${row.id}",
                    title = row.title, credits = row.artist, isrcs = listOfNotNull(row.isrc),
                    album = row.album, releaseDate = null, durationMs = row.durationS * 1000, provider = id,
                ) }
        }
    }

    private fun similarity(left: String, right: String): Double {
        val a = left.lowercase(Locale.ROOT).replace(Regex("[^\\p{L}\\p{N}]"), "")
        val b = right.lowercase(Locale.ROOT).replace(Regex("[^\\p{L}\\p{N}]"), "")
        if (a.isEmpty() || b.isEmpty()) return 0.0
        val previous = IntArray(b.length + 1) { it }
        for (i in a.indices) {
            var diagonal = previous[0]
            previous[0] = i + 1
            for (j in b.indices) {
                val old = previous[j + 1]
                previous[j + 1] = minOf(previous[j + 1] + 1, previous[j] + 1,
                    diagonal + if (a[i] == b[j]) 0 else 1)
                diagonal = old
            }
        }
        return 1.0 - previous[b.length].toDouble() / maxOf(a.length, b.length)
    }
}

object RecordingMetadataProviders {
    /** Public, non-paid providers with distinct matching evidence; artwork licensing is handled separately. */
    val all: List<RecordingMetadataProvider> = listOf(MusicBrainzRecordingProvider, AppleRecordingProvider, DeezerRecordingProvider)
}

object TrackMetadataRepository {
    private val lock = Mutex()
    private val headers get() = mapOf("User-Agent" to "Omnity/${BuildConfig.VERSION_NAME} (https://github.com/2kDarki/Omnity)")

    suspend fun lookup(song: Song, durationMs: Long): TrackMetadata? {
        val candidates = search(RecordingSearchQuery(
            title = song.title,
            artist = song.artist.takeIf { it.isNotBlank() && !it.equals("Unknown artist", true) },
            album = song.albumName?.takeIf(String::isNotBlank),
            durationMs = durationMs,
        ))
        return candidates.singleOrNull()
    }

    suspend fun search(query: RecordingSearchQuery): List<TrackMetadata> = lock.withLock {
        if (query.title.isBlank()) return@withLock emptyList()
        val key = "${query.title}|${query.artist}|${query.album}|${query.durationMs}"
        val cached = candidateCache[key]
        if (cached != null) return@withLock cached
        val expression = buildString {
            append("recording:\"").append(escape(query.title)).append('\"')
            query.artist?.takeIf(String::isNotBlank)?.let { append(" AND artist:\"").append(escape(it)).append('\"') }
            query.album?.takeIf(String::isNotBlank)?.let { append(" AND release:\"").append(escape(it)).append('\"') }
        }
        val url = "https://musicbrainz.org/ws/2/recording/".toHttpUrl().newBuilder()
            .addQueryParameter("query", expression).addQueryParameter("fmt", "json")
            .addQueryParameter("limit", "10").build()
        val response = MusicBrainzRequests.politely { LosslessHttp.text(url.toString(), headers) }
        val candidates = candidates(Json.parseToJsonElement(response).jsonObject, query)
        candidateCache[key] = candidates
        candidates
    }

    private val candidateCache = object : LinkedHashMap<String, List<TrackMetadata>>() {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, List<TrackMetadata>>?) = size > 200
    }

    /** Reject ambiguity, different versions and duration/artist mismatches rather than invent credits. */
    internal fun select(response: JsonObject, song: Song, durationMs: Long): TrackMetadata? {
        return candidates(response, RecordingSearchQuery(song.title, song.artist, song.albumName, durationMs)).singleOrNull()
    }

    internal fun candidates(response: JsonObject, query: RecordingSearchQuery): List<TrackMetadata> {
        val wantedArtists = query.artist?.split(Regex("[,;&]| feat\\. | ft\\. | & ", RegexOption.IGNORE_CASE))
            .orEmpty().map(::normal).filter(String::isNotEmpty)
        return (response["recordings"] as? JsonArray).orEmpty().mapNotNull { item ->
            val rec = item as? JsonObject ?: return@mapNotNull null
            val title = rec.text("title") ?: return@mapNotNull null
            val length = rec["length"]?.jsonPrimitive?.longOrNull ?: return@mapNotNull null
            if (similarity(title, query.title) < 0.75) return@mapNotNull null
            if (query.durationMs > 0 && kotlin.math.abs(length - query.durationMs) > 5_000) return@mapNotNull null
            val artists = (rec["artist-credit"] as? JsonArray).orEmpty().mapNotNull { a ->
                (a as? JsonObject)?.let { it.text("name") ?: (it["artist"] as? JsonObject)?.text("name") }
            }
            if (wantedArtists.isNotEmpty() && wantedArtists.any { wanted -> artists.none { similarity(it, wanted) >= 0.82 } }) return@mapNotNull null
            val releases = (rec["releases"] as? JsonArray).orEmpty().mapNotNull { it as? JsonObject }
            val album = releases.firstOrNull { similarity(it.text("title").orEmpty(), query.album.orEmpty()) >= 0.82 }
                ?: if (!query.album.isNullOrBlank()) return@mapNotNull null else releases.firstOrNull()
            val id = rec.text("id")?.takeIf { it.matches(Regex("[a-f0-9-]{36}")) } ?: return@mapNotNull null
            TrackMetadata(id, title, artists.joinToString(", "),
                (rec["isrcs"] as? JsonArray).orEmpty().mapNotNull { it.jsonPrimitive.contentOrNull }
                    .filter { it.matches(Regex("[A-Z]{2}[A-Z0-9]{3}[0-9]{7}")) }.distinct(),
                album?.text("title"), album?.text("date") ?: rec.text("first-release-date"), length)
        }.distinctBy { it.recordingId }
    }

    private fun JsonObject.text(key: String) = (get(key) as? JsonPrimitive)?.contentOrNull
    private fun escape(s: String) = s.replace("\\", "\\\\").replace("\"", "\\\"")
    private fun normal(s: String) = Normalizer.normalize(s, Normalizer.Form.NFKC).lowercase(Locale.ROOT)
        .replace(Regex("[^\\p{L}\\p{N}]"), "")

    private fun similarity(a: String, b: String): Double {
        val left = normal(a)
        val right = normal(b)
        if (left.isEmpty() || right.isEmpty()) return 0.0
        if (left == right) return 1.0
        val previous = IntArray(right.length + 1) { it }
        for (i in left.indices) {
            var diagonal = previous[0]
            previous[0] = i + 1
            for (j in right.indices) {
                val old = previous[j + 1]
                previous[j + 1] = minOf(previous[j + 1] + 1, previous[j] + 1, diagonal + if (left[i] == right[j]) 0 else 1)
                diagonal = old
            }
        }
        return 1.0 - previous[right.length].toDouble() / maxOf(left.length, right.length)
    }
}
