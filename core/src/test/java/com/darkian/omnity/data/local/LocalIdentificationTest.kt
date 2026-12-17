package com.darkian.omnity.data.local

import com.darkian.omnity.data.model.Song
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
}
