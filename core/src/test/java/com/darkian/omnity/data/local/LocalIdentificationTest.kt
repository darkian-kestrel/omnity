package com.darkian.omnity.data.local

import com.darkian.omnity.data.model.Song
import com.darkian.omnity.data.metadata.RecordingMetadataProvider
import com.darkian.omnity.data.metadata.RecordingSearchQuery
import com.darkian.omnity.data.metadata.TrackMetadata
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LocalIdentificationTest {
    private fun song(title: String, artist: String) = Song(
        videoId = "local:1", title = title, artist = artist, thumbnailUrl = null,
    )

    @Test fun genericFilenamesAreNotIdentification() {
        assertTrue(LocalIdentification.genericTitle("Audio1234"))
        assertTrue(LocalIdentification.genericTitle("Track 01"))
        assertTrue(LocalIdentification.genericTitle("track_07.mp3"))
        assertTrue(LocalIdentification.genericTitle("20240101"))
        assertTrue(LocalIdentification.genericTitle(""))
    }

    @Test fun realTitlesPass() {
        assertTrue(!LocalIdentification.genericTitle("Blinding Lights"))
        assertTrue(!LocalIdentification.genericTitle("Song 2")) // a real title that happens to end in a digit
    }

    @Test fun usableTagsAreNeeded() {
        assertNull(LocalIdentification.cleaned(song("Audio1234", "Unknown artist")))
        assertNull(LocalIdentification.cleaned(song("Blinding Lights", "Unknown artist")))
        assertNull(LocalIdentification.cleaned(song("Blinding Lights", "")))
        assertEquals(
            "Blinding Lights" to "The Weeknd",
            LocalIdentification.cleaned(song("Blinding Lights", "The Weeknd")),
        )
    }

    @Test fun artistDashTitleFilenamesSplit() {
        assertEquals(
            "Blinding Lights" to "The Weeknd",
            LocalIdentification.cleaned(song("The Weeknd - Blinding Lights", "<unknown>")),
        )
    }

    @Test fun filenameHypothesesRemoveDistributionNoiseAndPreserveAmbiguity() {
        assertEquals(
            setOf(
                LocalIdentification.FilenameMatch("Dandelions", "Ruth B"),
                LocalIdentification.FilenameMatch("Ruth B", "Dandelions"),
            ),
            LocalIdentification.filenameMatches("Ruth_B_-_Dandelions__Lyrics_(480p).mp3").toSet(),
        )
        assertEquals(
            setOf(
                LocalIdentification.FilenameMatch("Chandelier", "Sia"),
                LocalIdentification.FilenameMatch("Sia", "Chandelier"),
            ),
            LocalIdentification.filenameMatches("Sia_-_Chandelier__Official_Video.mp3").toSet(),
        )
        assertEquals(
            setOf(
                LocalIdentification.FilenameMatch("Hello", "Aqyila"),
                LocalIdentification.FilenameMatch("Aqyila", "Hello"),
            ),
            LocalIdentification.filenameMatches("Aqyila_-_Hello__Official_Audio.m4a").toSet(),
        )
        assertEquals(
            setOf(LocalIdentification.FilenameMatch("Umbrella", "Rihanna"), LocalIdentification.FilenameMatch("Rihanna", "Umbrella")),
            LocalIdentification.filenameMatches("Umbrella_-_Rihanna_(Lyrics).mp3").toSet(),
        )
    }

    @Test fun filenameOnlyTitlesAreSupportedButGenericNamesAreNot() {
        assertEquals(listOf(LocalIdentification.FilenameMatch("Ngowani", null)), LocalIdentification.filenameMatches("Ngowani(360p).mp3"))
        assertEquals(
            setOf(
                LocalIdentification.FilenameMatch("i ll be there", "jess glynne"),
                LocalIdentification.FilenameMatch("jess glynne", "i ll be there"),
            ),
            LocalIdentification.filenameMatches("jess_glynne_-_i_ll_be_there___lyrics(128k)").toSet(),
        )
        assertTrue(LocalIdentification.filenameMatches("Audio1234.mp3").isEmpty())
    }

    @Test fun multipleArtistCreditsAreNotTruncatedBySearchCleanup() {
        assertEquals(
            listOf(RecordingHypothesis("STAY", "The Kid LAROI, Justin Bieber", null)),
            LocalIdentification.hypotheses(song("STAY", "The Kid LAROI, Justin Bieber"), "The Kid LAROI, Justin Bieber - STAY.mp3"),
        )
    }

    @Test fun filenameHypothesesAreQueriesAndProviderMustValidateThem() = runBlocking {
        val provider = object : RecordingMetadataProvider {
            override val id = "test"
            override suspend fun search(query: RecordingSearchQuery): List<TrackMetadata> = when (query.title) {
                "Dandelions" -> listOf(TrackMetadata("d1", "Dandelions", "Ruth B", emptyList(), "Safe Haven", null, 212_000))
                else -> emptyList()
            }
        }
        val hypotheses = LocalIdentification.filenameMatches("Ruth_B_-_Dandelions__Lyrics_(480p).mp3")
            .map { RecordingHypothesis(it.title, it.artist, null) }
        val result = RecordingIdentifier(listOf(provider)).identify(hypotheses, 212_000)
        assertTrue(result is RecordingIdentification.Identified)
        assertEquals("Ruth B", (result as RecordingIdentification.Identified).metadata.credits)
    }

    @Test fun multiplePlausibleProviderCandidatesAreNotAutoAccepted() = runBlocking {
        val provider = object : RecordingMetadataProvider {
            override val id = "test"
            override suspend fun search(query: RecordingSearchQuery): List<TrackMetadata> = listOf(
                TrackMetadata("a", "Umbrella", "Rihanna", emptyList(), "Good Girl Gone Bad", null, 275_000),
                TrackMetadata("b", "Umbrella", "Rihanna", emptyList(), "Good Girl Gone Bad: Reloaded", null, 275_000),
            )
        }
        val result = RecordingIdentifier(listOf(provider)).identify(
            listOf(RecordingHypothesis("Umbrella", "Rihanna", null)), 275_000,
        )
        assertEquals(RecordingIdentification.Ambiguous, result)
    }


    @Test fun inapplicableProvidersDoNotHideTheOnlyApplicableProviderOutage() = runBlocking {
        val titleOnlyProvider = object : RecordingMetadataProvider {
            override val id = "musicbrainz"
            override suspend fun search(query: RecordingSearchQuery): List<TrackMetadata> =
                throw java.io.IOException("MusicBrainz unavailable")
        }
        val artistRequiredProvider = object : RecordingMetadataProvider {
            override val id = "artist-required"
            override fun supports(query: RecordingSearchQuery) = !query.artist.isNullOrBlank()
            override suspend fun search(query: RecordingSearchQuery): List<TrackMetadata> =
                error("An inapplicable provider must not be called")
        }

        val result = RecordingIdentifier(listOf(titleOnlyProvider, artistRequiredProvider)).identify(
            listOf(RecordingHypothesis("Ngowani", null, null)), 210_000,
        )

        assertEquals(RecordingIdentification.ProviderUnavailable, result)
    }

    @Test fun successfulEmptyApplicableSearchIsStillANoCandidate() = runBlocking {
        val provider = object : RecordingMetadataProvider {
            override val id = "musicbrainz"
            override suspend fun search(query: RecordingSearchQuery): List<TrackMetadata> = emptyList()
        }
        val artistRequiredProvider = object : RecordingMetadataProvider {
            override val id = "artist-required"
            override fun supports(query: RecordingSearchQuery) = !query.artist.isNullOrBlank()
            override suspend fun search(query: RecordingSearchQuery): List<TrackMetadata> =
                error("An inapplicable provider must not be called")
        }

        val result = RecordingIdentifier(listOf(provider, artistRequiredProvider)).identify(
            listOf(RecordingHypothesis("Ngowani", null, null)), 210_000,
        )

        assertEquals(RecordingIdentification.NoCandidate, result)
    }

}
