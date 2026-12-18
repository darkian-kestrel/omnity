package com.darkian.omnity.data.lyrics

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AZLyricsTest {
    // The shape of a real song page, cut down to the part that matters.
    private val songPage = """
        <html><head><title>Adele - Hello Lyrics | AZLyrics.com</title></head><body>
        <b>"Hello"</b><br><br>
        <div>
        <!-- Usage of azlyrics.com content by any third-party lyrics provider is prohibited by our licensing agreement. Sorry about that. -->
        Hello, it's me<br>
        I was wondering if after all these years you'd like to meet<br>
        <br>
        Hello from the other side &amp; back<br>
        </div>

        <!-- MxM banner -->
        <div>noprint ad</div></body></html>
    """.trimIndent()

    @Test fun readsTheLyricsBetweenTheMarkers() {
        assertEquals(
            "Hello, it's me\nI was wondering if after all these years you'd like to meet\n\nHello from the other side & back",
            AZLyrics.parseLyricsText(songPage),
        )
    }

    @Test fun aPageWithoutTheMarkersHasNoLyrics() {
        assertNull(AZLyrics.parseLyricsText("<title>AZLyrics - request for access</title>"))
        assertNull(AZLyrics.parseLyricsText(""))
    }

    // The shape of a real artist page: album headers (with an id on the div)
    // and one listalbum-item per song, then an "other songs" section.
    private val artistPage = """
        <html><head><title>Adele Lyrics</title></head><body>
        <div id="listAlbum">
        <div id="6777" class="album">album: <b>"19"</b> (2008)<div><img src="/images/albums/677/x.jpg" /></div></div>
        <div class="listalbum-item"><a href="/lyrics/adele/daydreamer.html" target="_blank">Daydreamer</a></div>
        <div class="listalbum-item"><a href="/lyrics/adele/coldshoulder.html" target="_blank">Cold Shoulder</a><div class="comment">(x)</div></div>
        <div class="album"><b>other songs:</b></div>
        <div class="listalbum-item"><a href="/lyrics/adele/skyfall.html" target="_blank">Skyfall</a></div>
        </div>
        <a href="/lyrics/adele/hello.html">a sidebar link, not a catalog song</a>
        </body></html>
    """.trimIndent()

    @Test fun listsTheCatalogSongs() {
        assertEquals(
            listOf(
                AZLyrics.Song("Daydreamer", "https://www.azlyrics.com/lyrics/adele/daydreamer.html"),
                AZLyrics.Song("Cold Shoulder", "https://www.azlyrics.com/lyrics/adele/coldshoulder.html"),
                AZLyrics.Song("Skyfall", "https://www.azlyrics.com/lyrics/adele/skyfall.html"),
            ),
            AZLyrics.parseCatalog(artistPage),
        )
    }

    @Test fun letterPagesNameTheRealSlugs() {
        // As live: Beyonce is filed under knowles, Blink-182 under blink.
        val page = """<a href="b/beyazz.html">Beyazz</a> <a href="k/knowles.html">Beyonce</a> <a href="b/blink.html">Blink-182</a> <a href="a.html">A</a>"""
        assertEquals(
            listOf(
                AZLyrics.LetterEntry("beyazz", "Beyazz"),
                AZLyrics.LetterEntry("knowles", "Beyonce"),
                AZLyrics.LetterEntry("blink", "Blink-182"),
            ),
            AZLyrics.letterEntries(page),
        )
    }

    @Test fun slugsStripEverythingButLettersAndDigits() {
        assertEquals("beyonce", AZLyrics.slugify("Beyoncé"))
        assertEquals("acdc", AZLyrics.slugify("AC/DC"))
        assertEquals("dontyouremember", AZLyrics.slugify("Don't You Remember"))
        assertEquals("19", AZLyrics.bucketForSlug("50cent"))
        assertEquals("a", AZLyrics.bucketForSlug("adele"))
        assertTrue(AZLyrics.artistSlugVariants("The Beatles").contains("beatles"))
        assertTrue(AZLyrics.titleSlugVariants("Hello World (feat. Someone)").contains("helloworld"))
    }

    @Test fun scoresCatalogTitles() {
        assertEquals(1.0, AZLyrics.titleScore("Hello", "Hello"), 0.0)
        assertTrue(AZLyrics.titleScore("hello", "Hello (Live)") >= 0.85)
        assertTrue(AZLyrics.titleScore("Cold Shoulder", "Cold Shoulder") == 1.0)
        assertTrue(AZLyrics.titleScore("zzzzqqqq", "Hello") < 0.65)
    }

    @Test fun findsAnUnreleasedSongUnderItsCatalogName() {
        // The upload is titled after its first line; AZLyrics files the
        // same song as "Dark Place (Demo)". Packaging words and (…) notes
        // on both sides come off before comparing.
        val upload = "Lost In The Dark place Video Lyrics (Unreleased)"
        assertTrue(AZLyrics.titleSlugVariants(upload).contains("lostinthedarkplace"))
        assertTrue(
            "expected the demo to match, got ${AZLyrics.titleScore(upload, "Dark Place (Demo)")}",
            AZLyrics.titleScore(upload, "Dark Place (Demo)") >= 0.85,
        )
        // …and it stays well ahead of the merely similar songs.
        assertTrue(AZLyrics.titleScore(upload, "Lost Her") < 0.75)
    }
}
