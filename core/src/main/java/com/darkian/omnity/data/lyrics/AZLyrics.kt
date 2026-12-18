package com.darkian.omnity.data.lyrics

import com.darkian.omnity.data.Http
import java.io.IOException
import java.text.Normalizer
import java.util.Locale
import okhttp3.Request

/**
 * Plain-text lyrics from AZLyrics (azlyrics.com), scraped from its public
 * song pages: no account, key or API. AZLyrics has no usable search
 * endpoint server-side (its search host is gone and the search page is a
 * JavaScript shell), so a song is found the deterministic way the site is
 * built:
 *
 * 1. by slug — `/lyrics/<artist>/<title>.html`, both names lowered with
 *    everything but letters and digits stripped;
 * 2. failing that, through the artist's catalog page, whose every song is
 *    listed and linked under its real slug;
 * 3. with the artist itself resolved through the A–Z letter pages when
 *    its obvious slug 404s: legacy entries live under surprising slugs
 *    (Beyoncé under `knowles`, Blink-182 under `blink`, Guns N' Roses
 *    under `guns`, The Beatles under `beatles`).
 *
 * The lyrics carry no timing, so this answers [Lyrics.Plain]: it loses to
 * any timed source, and the usual vetting in [LyricsQuality] is what keeps
 * a wrong song's words from being shown when other sources answered.
 *
 * AZLyrics' bot filter answers suspicious clients with a reCAPTCHA page
 * ("request for access", HTTP 200) instead of content. [get] treats that
 * as the failure it is rather than a miss, and the User-Agent below is
 * kept in the exact form the filter accepts (verified live: a
 * "(KHTML, like Gecko)" UA with a two-part Chrome version is flagged).
 */
object AZLyrics {
    private const val BASE = "https://www.azlyrics.com"
    private const val SOURCE = "AZLyrics"
    private const val USER_AGENT =
        "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 Chrome/120.0 Safari/537.36"

    /** Where the lyrics sit on a song page, between the licensing note and the banner. */
    private const val LYRICS_START = "<!-- Usage of azlyrics.com"
    private const val LYRICS_END = "<!-- MxM banner -->"

    /** A catalog hit under this match for the queried title is fetched as the song. */
    private const val CATALOG_MIN_SCORE = 0.75

    fun lookup(title: String, artist: String, durationMs: Long): Lyrics? {
        val cleaned = TrackNameCleaner.clean(title, artist)
        if (cleaned.artist.isBlank()) return null
        val artistSlug = resolveArtist(cleaned.artist) ?: return null

        for (titleSlug in titleSlugVariants(cleaned.title)) {
            lyricsTextAt(songUrl(artistSlug, titleSlug))?.let { return Lyrics.Plain(it, SOURCE) }
        }

        // Highest score wins; on a tie (a plain title and its "(Demo)" both
        // score 1.0 once notes are stripped) an exact slug match beats a
        // stripped one, so the studio version is fetched when both exist.
        // (titleScore is pure and cheap; the catalog is at most a few hundred songs.)
        val best = catalogSongs(artistUrl(artistSlug))
            ?.maxWithOrNull(
                compareBy<Song> { titleScore(cleaned.title, it.title) }
                    .thenBy { slugify(it.title) == slugify(cleaned.title) },
            )
            ?.takeIf { titleScore(cleaned.title, it.title) >= CATALOG_MIN_SCORE }
            ?: return null
        return lyricsTextAt(best.url)?.let { Lyrics.Plain(it, SOURCE) }
    }

    private fun lyricsTextAt(url: String): String? = get(url)?.let(::parseLyricsText)

    /** The artist's page slug, or null when AZLyrics has no such artist. */
    private fun resolveArtist(name: String): String? {
        for (slug in artistSlugVariants(name)) {
            if (get(artistUrl(slug)) != null) return slug
        }
        // Legacy slugs: the letter page lists artists by display name with
        // their real hrefs, whatever slug they ended up filed under.
        val wanted = setOf(slugify(name), slugify(name.replace(Regex("^the\\s+", RegexOption.IGNORE_CASE), "")))
        for (slug in artistSlugVariants(name)) {
            val page = get("$BASE/${bucketForSlug(slug)}.html") ?: continue
            letterEntries(page).firstOrNull { slugify(it.name) in wanted }?.let { return it.slug }
        }
        return null
    }

    private fun catalogSongs(artistUrl: String): List<Song>? =
        get(artistUrl)?.let(::parseCatalog)

    // ---- Fetching ----

    /** The page at [url], or null on a 404. A captcha page is a failure, not a miss. */
    private fun get(url: String): String? {
        val call = Http.client.newCall(
            Request.Builder().url(url)
                .header("User-Agent", USER_AGENT)
                .header("Accept-Language", "en-US,en;q=0.9")
                .header("Referer", "$BASE/")
                .build(),
        )
        return call.execute().use { r ->
            when {
                r.code == 404 -> null
                !r.isSuccessful -> throw IOException("AZLyrics answered ${r.code}")
                else -> r.body?.string()
            }
        }?.also { body ->
            val lowered = body.lowercase(Locale.ROOT)
            if ("request for access" in lowered || ("g-recaptcha" in lowered && "az_unblock" in lowered)) {
                throw IOException("AZLyrics served a captcha page instead of lyrics")
            }
        }
    }

    // ---- Slugs ----

    /** Lowercase ASCII letters and digits only, accents folded away: "Beyoncé" → "beyonce". */
    internal fun slugify(text: String): String =
        Normalizer.normalize(text, Normalizer.Form.NFD).replace(Regex("\\p{M}+"), "")
            .lowercase(Locale.ROOT).filter { it in 'a'..'z' || it in '0'..'9' }

    /** Candidate artist slugs, most likely first (with and without a leading "The"/"&"). */
    internal fun artistSlugVariants(name: String): List<String> {
        val noThe = name.replace(Regex("^the\\s+", RegexOption.IGNORE_CASE), "")
        return listOf(
            slugify(name),
            slugify(noThe),
            slugify(name.replace("&", " and ")),
            slugify(noThe.replace("&", " and ")),
        ).filter { it.isNotEmpty() }.distinct()
    }

    /** Packaging words an upload title trails ("… Video Lyrics (Unreleased)"), never part of the song's name. */
    private val TRAILING_JUNK = Regex(
        """\s+(?:official\s+|music\s+)?(?:video|audio|lyrics?|lyric\s+video|visualizer|unreleased|m/v|mv)\s*$""",
        RegexOption.IGNORE_CASE,
    )

    /** A title with (…) notes taken out, for comparing names: "Dark Place (Demo)" → "Dark Place". */
    private fun withoutParentheticals(text: String): String =
        text.replace(Regex("""\s*[\(\[][^\(\)\[\]]*[\)\]]"""), " ")

    /**
     * Candidate song slugs: as titled, without a "(feat. …)" tail, without a trailing (…) note,
     * and without trailing packaging words ("… Video Lyrics (Unreleased)" → the bare title).
     */
    internal fun titleSlugVariants(title: String): List<String> {
        val noTail = title.replace(Regex("""\s*[\(\[][^\(\)\[\]]*[\)\]]\s*$"""), "").trim()
        var bare = noTail
        repeat(3) {
            val stripped = TRAILING_JUNK.replace(bare, "").trim()
            if (stripped == bare) return@repeat
            bare = stripped
        }
        return listOf(
            slugify(title),
            slugify(title.replace(Regex("""\s*[\(\[]feat\..*?[\)\]]\s*$""", RegexOption.IGNORE_CASE), "")),
            slugify(noTail),
            slugify(bare),
        ).filter { it.isNotEmpty() }.distinct()
    }

    internal fun bucketForSlug(slug: String): String =
        if (slug.isNotEmpty() && slug[0] in 'a'..'z') slug[0].toString() else "19"

    private fun artistUrl(slug: String) = "$BASE/${bucketForSlug(slug)}/$slug.html"

    private fun songUrl(artistSlug: String, titleSlug: String) = "$BASE/lyrics/$artistSlug/$titleSlug.html"

    // ---- Parsing ----

    internal data class Song(val title: String, val url: String)

    internal data class LetterEntry(val slug: String, val name: String)

    private val LINE_BREAK = Regex("""<br\s*/?>[ \t]*\r?\n?""", RegexOption.IGNORE_CASE)
    private val TAG = Regex("<[^>]+>")
    private val SONG_LINK = Regex(
        """<div class="listalbum-item">\s*<a href="(/lyrics/[a-z0-9]+/[a-z0-9]+\.html)"[^>]*>(.*?)</a>""",
        setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL),
    )
    private val LETTER_LINK = Regex("""href="([a-z0-9]+)/([a-z0-9]+)\.html"[^>]*>([^<]+)</a>""")

    /** The lyrics off a song page, or null when the page has none to give. */
    internal fun parseLyricsText(page: String): String? {
        val start = page.indexOf(LYRICS_START)
        val end = page.indexOf(LYRICS_END)
        if (start < 0 || end <= start) return null
        var segment = page.substring(start, end).substringAfter("-->")
        segment = segment.trimEnd().removeSuffix("</div>")
        // AZLyrics writes "<br>\n" per line; swallow the source newline so
        // lines don't double-space (a real "<br>\n<br>" stays a verse break).
        segment = TAG.replace(LINE_BREAK.replace(segment, "\n"), "")
        val cleaned = ArrayList<String>()
        for (raw in segment.lines()) {
            val line = raw.trimEnd()
            if (line.isBlank() && (cleaned.isEmpty() || cleaned.last().isBlank())) continue
            cleaned += line
        }
        return LyricsQuality.unescape(cleaned.joinToString("\n").trim()).ifBlank { null }
    }

    /** Every song an artist page lists, under the slugs the page itself links. */
    internal fun parseCatalog(page: String): List<Song> =
        SONG_LINK.findAll(page).map { m ->
            Song(cleanText(m.groupValues[2]), BASE + m.groupValues[1])
        }.toList()

    /** The artists a letter page lists, with their real slugs. */
    internal fun letterEntries(page: String): List<LetterEntry> =
        LETTER_LINK.findAll(page).map { m -> LetterEntry(m.groupValues[2], cleanText(m.groupValues[3])) }.toList()

    private fun cleanText(fragment: String): String =
        LyricsQuality.unescape(TAG.replace(fragment, "")).replace(Regex("\\s+"), " ").trim()

    // ---- Matching ----

    /**
     * 0..1 how likely a catalog [songTitle] is the song [queryTitle] asked for.
     * Both sides lose their (…) notes first: an unreleased song whose upload
     * title is a lyric line ("Lost In The Dark place Video Lyrics
     * (Unreleased)") is catalogued as "Dark Place (Demo)", and its words
     * are inside the query's once both are bare.
     */
    internal fun titleScore(queryTitle: String, songTitle: String): Double {
        val queryWords = wordsOf(withoutParentheticals(queryTitle))
        val songWords = wordsOf(withoutParentheticals(songTitle))
        var best = 0.0
        if (queryWords.isNotEmpty() && songWords.isNotEmpty() &&
            (queryWords.all { it in songWords } || songWords.all { it in queryWords })
        ) {
            // A title that just adds words ("Hello" / "Hello Again") is the same song.
            best = maxOf(best, 0.88)
        }
        for (q in titleSlugVariants(queryTitle)) {
            for (target in titleSlugVariants(songTitle)) {
                if (q == target) return 1.0
                var score = editRatio(q, target)
                if (target.startsWith(q) || q.startsWith(target)) score = maxOf(score, 0.9)
                best = maxOf(best, score)
            }
        }
        return best
    }

    private fun wordsOf(text: String): Set<String> =
        Regex("[a-z0-9]+").findAll(text.lowercase(Locale.ROOT)).map { it.value }.toSet()

    /** 1 minus the Levenshtein distance over the longer slug's length. */
    private fun editRatio(a: String, b: String): Double {
        if (a.isEmpty() || b.isEmpty()) return 0.0
        var prev = IntArray(b.length + 1) { it }
        var curr = IntArray(b.length + 1)
        for (i in 1..a.length) {
            curr[0] = i
            for (j in 1..b.length) {
                val cost = if (a[i - 1] == b[j - 1]) 0 else 1
                curr[j] = minOf(prev[j] + 1, curr[j - 1] + 1, prev[j - 1] + cost)
            }
            val swap = prev; prev = curr; curr = swap
        }
        return 1.0 - prev[b.length].toDouble() / maxOf(a.length, b.length)
    }
}
