// Adapted from Dynamic Island for Android (https://github.com/ajitpal/dynamic-island-android),
// MIT © 2026 Ajit Kumar Pal. See THIRD_PARTY_NOTICES.md.
//
// v1.11.4: the current lyric line for the expanded island, taken from the
// music player's own lyrics feed (com.darkian.omnity.lyrics.NowPlayingLyrics,
// the same loaded state the player screen, widgets and floating lyrics read).
// Nothing here looks lyrics up, polls, or keeps a second feed: MediaTracker
// snapshots the loaded synced lyrics onto Omnity's own media activity, and
// the binder asks this object which line is sung at the session's position
// (via the player's own momentAt, so instrumental breaks show no line
// instead of leaving a stale one lit). Plain/unsynced lyrics have no current
// line here and show nothing, rather than pretending to be synced.
package com.darkian.omnity.dynamicisland.core

import com.darkian.omnity.data.lyrics.LyricLine
import com.darkian.omnity.data.lyrics.Lyrics
import com.darkian.omnity.data.lyrics.momentAt

object IslandLyrics {

    /**
     * The synced lyrics to attach to a media activity, or null: only
     * Omnity's own session can have the player's loaded lyrics, only when
     * they are synced (not plain), and only when they belong to the song the
     * session is actually showing. [sessionMediaId] is the session metadata's
     * media id when it publishes one; when it does, it must match
     * [loadedVideoId] exactly — a mismatch is a track change the loaded
     * lyrics have not caught up with yet, and shows no line.
     */
    fun syncedFor(
        isOwnSession: Boolean,
        loadedVideoId: String?,
        loaded: Lyrics?,
        sessionMediaId: String?,
    ): Pair<String, Lyrics.Synced>? {
        if (!isOwnSession || loadedVideoId.isNullOrBlank()) return null
        if (!sessionMediaId.isNullOrBlank() && sessionMediaId != loadedVideoId) return null
        val synced = loaded as? Lyrics.Synced ?: return null
        if (synced.lines.none { it.text.isNotBlank() }) return null
        return loadedVideoId to synced
    }

    /** The line being sung at [positionMs] (player offset already added), or null. */
    fun currentLine(lines: List<LyricLine>, positionMs: Long): LyricLine? {
        if (lines.isEmpty()) return null
        return lines.momentAt(positionMs).current?.takeIf { it.text.isNotBlank() }
    }

    /** [currentLine]'s text, trimmed, or null when nothing is sung now. */
    fun currentText(lines: List<LyricLine>, positionMs: Long): String? =
        currentLine(lines, positionMs)?.text?.trim()?.takeIf { it.isNotEmpty() }

    /**
     * v1.11.5: the index of [currentLine] in [lines] (or -1 during a break /
     * before the first line), for highlighting and scrolling the expanded
     * lyrics region. Same momentAt source as [currentLine] — no second feed.
     */
    fun currentIndex(lines: List<LyricLine>, positionMs: Long): Int {
        if (lines.isEmpty()) return -1
        val cur = lines.momentAt(positionMs).current ?: return -1
        if (cur.text.isBlank()) return -1
        return lines.indexOf(cur)
    }

    /**
     * v1.11.5 expanded-lyrics layout cap: the region below the header grows
     * downward inside the card's column and is capped (in dp) so it can never
     * cover the header or push the controls off the available island height;
     * longer lyrics scroll inside the cap. Pure logic, unit-tested.
     */
    fun expandedCapDp(screenHeightDp: Int, headerAndControlsDp: Int, wantDp: Int = EXPANDED_CAP_DP): Int {
        val room = (screenHeightDp / 2) - headerAndControlsDp
        return wantDp.coerceAtMost(room.coerceAtLeast(MIN_EXPANDED_CAP_DP))
    }

    const val EXPANDED_CAP_DP = 176
    const val MIN_EXPANDED_CAP_DP = 72

    /** Stable signature for the overlay's rebuild check (arrival/track change). */
    fun signature(videoId: String?, synced: Lyrics.Synced?): String {
        if (videoId == null || synced == null || synced.lines.isEmpty()) return ""
        val first = synced.lines.first().startMs
        val last = synced.lines.last().startMs
        return "$videoId:${synced.lines.size}:$first:$last"
    }
}
