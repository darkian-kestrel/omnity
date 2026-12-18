package com.darkian.omnity.data.local

import com.darkian.omnity.data.metadata.RecordingMetadataProvider
import com.darkian.omnity.data.metadata.RecordingSearchQuery
import com.darkian.omnity.data.metadata.TrackMetadata
import java.text.Normalizer
import java.util.Locale
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope

internal data class RecordingHypothesis(val title: String, val artist: String?, val album: String?)

internal sealed interface RecordingIdentification {
    data class Identified(val metadata: TrackMetadata, val confidence: Double) : RecordingIdentification
    data object NoCandidate : RecordingIdentification
    data object Ambiguous : RecordingIdentification
    data object ProviderUnavailable : RecordingIdentification
}

/** Queries independent providers and accepts a recording only when the evidence is strong. */
internal class RecordingIdentifier(
    private val providers: List<RecordingMetadataProvider>,
) {
    suspend fun identify(
        hypotheses: List<RecordingHypothesis>,
        durationMs: Long,
    ): RecordingIdentification = coroutineScope {
        if (hypotheses.isEmpty()) return@coroutineScope RecordingIdentification.NoCandidate
        val requests = hypotheses.flatMap { hypothesis ->
            val query = RecordingSearchQuery(hypothesis.title, hypothesis.artist, hypothesis.album, durationMs)
            providers.filter { it.supports(query) }.map { provider -> async {
                runCatching { provider.search(query) }
            } }
        }
        // No provider can answer these hypotheses; this is not a provider outage.
        if (requests.isEmpty()) return@coroutineScope RecordingIdentification.NoCandidate
        val outcomes = requests.awaitAll()
        val answers = outcomes.flatMap { it.getOrDefault(emptyList()) }
        // Only applicable providers count. For a title-only filename Apple and Deezer are
        // intentionally inapplicable; their empty lists must not mask a MusicBrainz outage.
        if (answers.isEmpty()) return@coroutineScope if (outcomes.all { it.isFailure }) RecordingIdentification.ProviderUnavailable else RecordingIdentification.NoCandidate

        val scored = answers.mapNotNull { candidate ->
            val matchingQueries = hypotheses.mapNotNull { h -> score(candidate, h, durationMs) }
            matchingQueries.maxByOrNull { it }
                ?.let { value -> Scored(candidate, value) }
        }.filter { it.score >= MIN_CONFIDENCE }
        if (scored.isEmpty()) return@coroutineScope RecordingIdentification.NoCandidate

        // Providers often return the same release under unrelated provider IDs. Group by
        // normalized title/artist/album and duration, then retain each provider's best evidence.
        val groups = scored.groupBy { identity(it.metadata) }.values
            .map { rows -> rows.maxBy { it.score } }
            .sortedByDescending { it.score }
        val best = groups.first()
        val next = groups.getOrNull(1)
        if (next != null && best.score - next.score < MIN_MARGIN) RecordingIdentification.Ambiguous
        else RecordingIdentification.Identified(best.metadata, best.score)
    }

    private data class Scored(val metadata: TrackMetadata, val score: Double)

    private fun score(candidate: TrackMetadata, query: RecordingHypothesis, durationMs: Long): Double? {
        val titleScore = similarity(candidate.title, query.title)
        if (titleScore < 0.92) return null
        val components = mutableListOf(0.55 to titleScore)
        query.artist?.takeIf(String::isNotBlank)?.let { artist ->
            val artistScore = similarity(candidate.credits, artist)
            if (artistScore < 0.82) return null
            components += 0.25 to artistScore
        }
        if (durationMs > 0) {
            val difference = kotlin.math.abs(candidate.durationMs - durationMs)
            if (candidate.durationMs <= 0 || difference > MAX_DURATION_DIFFERENCE_MS) return null
            components += 0.20 to (1.0 - difference.toDouble() / MAX_DURATION_DIFFERENCE_MS)
        }
        query.album?.takeIf(String::isNotBlank)?.let { album ->
            val albumScore = similarity(candidate.album.orEmpty(), album)
            if (albumScore < 0.82) return null
            components += 0.10 to albumScore
        }
        // A title alone is not enough. Require either artist or duration evidence.
        if (components.size < 2) return null
        return components.sumOf { it.first * it.second } / components.sumOf { it.first }
    }

    private fun identity(metadata: TrackMetadata): String = metadata.isrcs
        .map { it.uppercase(Locale.ROOT) }.distinct().sorted().takeIf { it.isNotEmpty() }
        ?.let { "isrc:${it.joinToString(",")}" }
        ?: listOf(
            normalize(metadata.title), normalize(metadata.credits), normalize(metadata.album.orEmpty()),
            (metadata.durationMs / 2_000).toString(),
        ).joinToString("|")

    private fun similarity(a: String, b: String): Double {
        val left = normalize(a)
        val right = normalize(b)
        if (left.isEmpty() || right.isEmpty()) return 0.0
        if (left == right) return 1.0
        // Small normalized edit distance handles punctuation, initials, and common minor
        // catalog spelling differences without making broad title-only guesses.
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

    private fun normalize(value: String) = Normalizer.normalize(value, Normalizer.Form.NFKC)
        .lowercase(Locale.ROOT).replace(Regex("[^\\p{L}\\p{N}]"), "")

    private companion object {
        const val MIN_CONFIDENCE = 0.84
        const val MIN_MARGIN = 0.06
        const val MAX_DURATION_DIFFERENCE_MS = 5_000L
    }
}
