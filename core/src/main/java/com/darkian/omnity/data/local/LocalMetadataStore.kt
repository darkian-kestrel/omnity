package com.darkian.omnity.data.local

import android.content.Context
import com.darkian.omnity.data.lyrics.Lyrics
import com.darkian.omnity.data.model.Song
import java.io.File
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json

/** Durable application-data fallback. This is intentionally separate from disposable caches. */
internal object LocalMetadataStore {
    @Serializable
    data class Entry(
        val fingerprint: String,
        val state: String,
        val attemptedAt: Long,
        val title: String? = null,
        val artist: String? = null,
        val album: String? = null,
        val provider: String? = null,
        val recordingId: String? = null,
        val confidence: Double? = null,
        val durationMs: Long = 0,
        val fileFormat: String? = null,
        val encoding: String? = null,
        val lyrics: Lyrics? = null,
        val lyricsState: String = "missing",
        val lyricsAttemptedAt: Long = 0,
        val artworkState: String = "missing",
        val artworkAttemptedAt: Long = 0,
        val artworkUrl: String? = null,
        val taggingState: String = "pending",
        val taggingDetail: String? = null,
    )

    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
    private val serializer = MapSerializer(String.serializer(), Entry.serializer())
    @Volatile private var file: File? = null
    private val entries = LinkedHashMap<String, Entry>()
    private var loaded = false

    @Synchronized fun init(context: Context) {
        // The shared lyrics lookup reads a local file's kept lyrics through here.
        com.darkian.omnity.data.lyrics.LyricsRepository.localLyrics = { id, ms -> lyrics(id, ms) }
        if (loaded) return
        file = File(context.applicationContext.filesDir, "local-metadata.json")
        file?.takeIf(File::exists)?.let { source ->
            runCatching { json.decodeFromString(serializer, source.readText()) }
                .getOrNull()?.let(entries::putAll)
        }
        loaded = true
    }

    @Synchronized fun get(key: String, fingerprint: String): Entry? = entries[key]?.takeIf { it.fingerprint == fingerprint }
    @Synchronized fun get(key: String): Entry? = entries[key]

    @Synchronized fun put(key: String, entry: Entry) {
        entries[key] = entry
        persist()
    }

    @Synchronized fun update(key: String, fingerprint: String, transform: (Entry) -> Entry) {
        val previous = entries[key]?.takeIf { it.fingerprint == fingerprint }
            ?: Entry(fingerprint, "pending", System.currentTimeMillis())
        entries[key] = transform(previous)
        persist()
    }

    @Synchronized fun lyrics(key: String, durationMs: Long): Lyrics? =
        entries[key]?.takeIf { entry ->
            entry.state == "identified" && entry.lyrics != null &&
                (entry.durationMs <= 0 || durationMs <= 0 || kotlin.math.abs(entry.durationMs - durationMs) <= 5_000)
        }?.lyrics

    /** Reuses durable fallback metadata on later scans when the audio format cannot hold it. */
    @Synchronized fun apply(song: Song, durationMs: Long): Song {
        val entry = entries[song.videoId]?.takeIf {
            it.state == "identified" && (it.durationMs <= 0 || durationMs <= 0 || kotlin.math.abs(it.durationMs - durationMs) <= 5_000)
        } ?: return song
        val title = song.title.takeUnless(LocalIdentification::genericTitle) ?: entry.title ?: song.title
        val artist = song.artist.takeIf(LocalIdentification::reliableArtist) ?: entry.artist ?: song.artist
        val album = song.albumName?.takeIf(String::isNotBlank) ?: entry.album ?: song.albumName
        val artwork = if (entry.artworkState == "available") entry.artworkUrl else null
        val thumbnail = artwork?.let { com.darkian.omnity.data.library.LibraryArtwork.local(it) ?: it }
            ?: song.thumbnailUrl
        return song.copy(title = title, artist = artist, albumName = album, thumbnailUrl = thumbnail)
    }

    private fun persist() {
        val destination = file ?: return
        runCatching {
            val temporary = File(destination.parentFile, destination.name + ".tmp")
            temporary.writeText(json.encodeToString(serializer, entries))
            // Keep the old persistent record if the atomic replacement fails.
            if (!temporary.renameTo(destination)) {
                val backup = File(destination.parentFile, destination.name + ".bak")
                if (destination.exists() && !destination.renameTo(backup)) return@runCatching
                if (!temporary.renameTo(destination)) {
                    if (backup.exists()) backup.renameTo(destination)
                } else backup.delete()
            }
        }
    }
}
