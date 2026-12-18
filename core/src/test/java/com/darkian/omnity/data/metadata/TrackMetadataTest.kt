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

    @Test fun deezerGroupsSameIsrcEditionsAndRejectsWrongVersionsAndLengths() {
        val query = RecordingSearchQuery("I'll Be There", "Jess Glynne", durationMs = 193_000)
        val rows = listOf(
            Deezer.Track(1, "I'll Be There", "Jess Glynne", 193, "GBAHS1800322", null, "I'll Be There"),
            Deezer.Track(2, "I'll Be There", "Jess Glynne", 194, "GBAHS1800322", null, "Always in Between"),
            Deezer.Track(3, "I'll Be There (Acoustic)", "Jess Glynne", 195, "GBAHS1800402", null, "Acoustic"),
            Deezer.Track(4, "I'll Be There", "Another Artist", 193, "GBOTHER000001", null, "Single"),
            Deezer.Track(5, "I'll Be There", "Jess Glynne", 220, "GBOTHER000002", null, "Single"),
        )
        val candidates = DeezerRecordingProvider.candidates(query, rows)
        assertEquals(1, candidates.size)
        assertEquals("GBAHS1800322", candidates.single().isrcs.single())
        assertEquals(193_000L, candidates.single().durationMs)
    }

    @Test fun deezerKeepsDistinctIsrcsAmbiguousForIdentifierToReject() {
        val query = RecordingSearchQuery("I'll Be There", "Jess Glynne", durationMs = 193_000)
        val rows = listOf(
            Deezer.Track(1, "I'll Be There", "Jess Glynne", 193, "GBAHS1800322", null),
            Deezer.Track(2, "I'll Be There", "Jess Glynne", 193, "GBOTHER000001", null),
        )
        assertEquals(2, DeezerRecordingProvider.candidates(query, rows).size)
    }

    @Test fun providersAgreeingOnIsrcResolveDifferentReleaseEditionsAsOneRecording() = kotlinx.coroutines.runBlocking {
        val query = RecordingHypothesis("I'll Be There", "Jess Glynne", null)
        val candidates = listOf(
            TrackMetadata("mb:one", "I'll Be There", "Jess Glynne", listOf("GBAHS1800322"), "I'll Be There", null, 193_000),
            TrackMetadata("deezer:GBAHS1800322", "I'll Be There", "Jess Glynne", listOf("GBAHS1800322"), "Always in Between", null, 194_000, "deezer"),
        )
        val result = RecordingIdentifier(listOf(object : RecordingMetadataProvider {
            override val id = "isrc-fixture"
            override suspend fun search(query: RecordingSearchQuery) = candidates
        })).identify(listOf(query), 193_000)
        assertTrue(result is RecordingIdentification.Identified)
        assertEquals("GBAHS1800322", (result as RecordingIdentification.Identified).metadata.isrcs.single())
    }
}
