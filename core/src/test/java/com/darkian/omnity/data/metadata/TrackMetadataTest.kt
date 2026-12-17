package com.darkian.omnity.data.metadata

import com.darkian.omnity.data.model.Song
import com.darkian.omnity.data.local.RecordingHypothesis
import com.darkian.omnity.data.local.RecordingIdentification
import com.darkian.omnity.data.local.RecordingIdentifier
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.*
import org.junit.Test

class TrackMetadataTest {
    private val song = Song("video", "Uyi Amma", "Madhubanti Bagchi", null, albumName = "Azaad")
    private val recording = """{"id":"12345678-1234-1234-1234-123456789012","title":"Uyi Amma","length":253833,
        "artist-credit":[{"name":"Madhubanti Bagchi"}],"isrcs":["INZ031417833"],
        "releases":[{"title":"Azaad","date":"2025-01-04"}]}"""
    private fun select(recordings: String, wanted: Song = song) = TrackMetadataRepository.select(
        Json.parseToJsonElement("""{"recordings":[$recordings]}""").jsonObject, wanted, 253000)
    @Test fun matchesRecordingAndRetainsRealIsrc() {
        assertEquals(listOf("INZ031417833"), select(recording)?.isrcs)
    }
    @Test fun rejectsAnotherRecordingEvenWhenSearchScoresItHighly() {
        assertNull(select(recording.replace("253833", "290000")))
        assertNull(select(recording, song.copy(title = "Uyi Amma (Remix)")))
        assertNull(select(recording, song.copy(artist = "Another artist")))
        assertNull(select(recording, song.copy(albumName = "Another album")))
    }
    @Test fun rejectsAmbiguousMatches() {
        assertNull(select(recording + "," + recording.replace("123456789012", "123456789013")))
    }
    @Test fun titleAndDurationCanIdentifyWithoutAnArtistTag() {
        val noArtist = TrackMetadataRepository.candidates(
            Json.parseToJsonElement("""{"recordings":[$recording]}""").jsonObject,
            RecordingSearchQuery(title = "Uyi Amma", durationMs = 253_000),
        )
        assertEquals(1, noArtist.size)
        assertEquals("Madhubanti Bagchi", noArtist.single().credits)
    }
    @Test fun titleOnlyWithoutAnotherEvidenceSignalCannotBeAutoMatched() {
        val candidates = TrackMetadataRepository.candidates(
            Json.parseToJsonElement("""{"recordings":[$recording]}""").jsonObject,
            RecordingSearchQuery(title = "Uyi Amma"),
        )
        assertEquals(1, candidates.size)
        val result = kotlinx.coroutines.runBlocking {
            RecordingIdentifier(listOf(object : RecordingMetadataProvider {
                override val id = "test"
                override suspend fun search(query: RecordingSearchQuery) = candidates
            })).identify(listOf(RecordingHypothesis("Uyi Amma", null, null)), 0)
        }
        assertEquals(RecordingIdentification.NoCandidate, result)
    }
}
