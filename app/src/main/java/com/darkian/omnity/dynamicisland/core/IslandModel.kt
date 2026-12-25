// Adapted from Dynamic Island for Android (https://github.com/ajitpal/dynamic-island-android),
// MIT © 2026 Ajit Kumar Pal. See THIRD_PARTY_NOTICES.md.
package com.darkian.omnity.dynamicisland.core

import android.app.PendingIntent
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.drawable.Drawable
import android.media.session.MediaController
import com.darkian.omnity.data.lyrics.Lyrics

/**
 * What kind of live activity is shown in the island. The base priority decides which
 * activity wins the main pill when several are running (the runner-up goes to the bubble).
 */
enum class Kind(val basePriority: Int) {
    CALL(100),        // incoming / ongoing calls (phone, WhatsApp, Telegram...)
    SYSTEM(90),       // short system events: charging, silent mode, bluetooth, timer done
    NAVIGATION(80),   // turn-by-turn directions
    TIMER(70),        // timers, stopwatches, anything with a running chronometer
    MEDIA(60),        // now playing (any app with a MediaSession)
    LIVE(55),         // live scores & Android 16 "Live Updates" (promoted ongoing notifications)
    PROGRESS(50),     // downloads, uploads, food delivery, cab ETA (progress notifications)
    MESSAGE(45),      // incoming chat/SMS/email previews
    TOOL(25),         // island tools: flashlight
    NOTE(20),         // a note the user pinned to the island
    GENERIC(10),      // any other notification (opt-in)
}

enum class ActionStyle { NORMAL, POSITIVE, NEGATIVE }

/**
 * One entry of a media session's queue (v1.11.2). [queueId] is the session's
 * own id, handed back to skipToQueueItem; [isCurrent] marks the entry the
 * session is playing now. Built only from the active session's own queue —
 * never fabricated from notifications.
 */
data class QueueEntry(
    val queueId: Long,
    val title: String,
    val subtitle: String? = null,
    val isCurrent: Boolean = false,
)

/** Whether a session exposed an addressable queue at all. */
enum class QueueState { AVAILABLE, UNAVAILABLE, EMPTY }

/**
 * The expanded island's far-left playback-mode control (v1.11.3): one button
 * cycling the player's supported modes — repeat off, repeat all, repeat one,
 * shuffle — in that order. Values mirror androidx.media's
 * PlaybackStateCompat repeat/shuffle modes, which is how MediaSessionCompat /
 * media3 sessions publish them and accept them back (the framework
 * MediaController.TransportControls has no repeat/shuffle setters; the compat
 * setters travel as the SET_REPEAT_MODE / SET_SHUFFLE_MODE custom actions in
 * [MediaModeActions]). Pure Kotlin, unit-tested.
 */
object PlaybackModeCycle {
    const val REPEAT_NONE = 0
    const val REPEAT_ONE = 1
    const val REPEAT_ALL = 2
    const val SHUFFLE_NONE = 0
    const val SHUFFLE_ALL = 1
    /** No state read from the session (compat INVALID). */
    const val UNKNOWN = -1

    enum class Combined { OFF, REPEAT_ALL, REPEAT_ONE, SHUFFLE, UNAVAILABLE }

    /** The mode a (repeat, shuffle) pair presents as. Shuffle on wins the icon. */
    fun combined(repeat: Int, shuffle: Int): Combined = when {
        repeat == UNKNOWN -> Combined.UNAVAILABLE
        shuffle == SHUFFLE_ALL -> Combined.SHUFFLE
        repeat == REPEAT_ALL -> Combined.REPEAT_ALL
        repeat == REPEAT_ONE -> Combined.REPEAT_ONE
        else -> Combined.OFF
    }

    /** True when the session reported a repeat mode we may cycle (and show). */
    fun available(repeat: Int): Boolean = repeat != UNKNOWN

    /**
     * The next (repeat, shuffle) to write, or null when unavailable — never
     * invent a mode for a player that reported none. When shuffle state is
     * unknown but repeat is known, the cycle is repeat-only
     * (off → all → one → off) and shuffle is left untouched (null shuffle in
     * the pair means "do not write shuffle"; see [nextShuffle]).
     */
    fun next(repeat: Int, shuffle: Int): Pair<Int, Int>? {
        if (!available(repeat)) return null
        return when (combined(repeat, shuffle)) {
            Combined.OFF -> REPEAT_ALL to shuffle
            Combined.REPEAT_ALL -> REPEAT_ONE to shuffle
            Combined.REPEAT_ONE ->
                if (shuffle == UNKNOWN) REPEAT_NONE to shuffle else REPEAT_NONE to SHUFFLE_ALL
            Combined.SHUFFLE -> REPEAT_NONE to SHUFFLE_NONE
            Combined.UNAVAILABLE -> null
        }
    }

    /** Spoken/button label for a combined mode, from the session's own state. */
    fun label(c: Combined): String = when (c) {
        Combined.OFF -> "Repeat off"
        Combined.REPEAT_ALL -> "Repeat all"
        Combined.REPEAT_ONE -> "Repeat one"
        Combined.SHUFFLE -> "Shuffle on"
        Combined.UNAVAILABLE -> "Repeat and shuffle not available for this player"
    }
}

/** The compat custom-action protocol for repeat/shuffle over a framework session. */
object MediaModeActions {
    const val SET_REPEAT_MODE = "android.support.v4.media.session.action.SET_REPEAT_MODE"
    const val SET_SHUFFLE_MODE = "android.support.v4.media.session.action.SET_SHUFFLE_MODE"
    const val ARG_REPEAT_MODE = "android.support.v4.media.session.action.ARGUMENT_REPEAT_MODE"
    const val ARG_SHUFFLE_MODE = "android.support.v4.media.session.action.ARGUMENT_SHUFFLE_MODE"
}

/** Pure queue helpers (unit-tested). */
object QueueMapping {
    /**
     * Index of the entry matching the session's current metadata, or -1.
     * Framework queues carry no "current" flag, so the current entry is the
     * one whose title (and artist, when both are known) matches what the
     * session says is playing.
     */
    fun currentIndex(entries: List<QueueEntry>, title: String?, artist: String?): Int {
        if (title.isNullOrBlank()) return -1
        val byTitle = entries.indexOfFirst { it.title.equals(title.trim(), ignoreCase = true) }
        if (byTitle < 0) return -1
        if (artist.isNullOrBlank()) return byTitle
        val both = entries.indexOfFirst {
            it.title.equals(title.trim(), ignoreCase = true) &&
                it.subtitle.equals(artist.trim(), ignoreCase = true)
        }
        return if (both >= 0) both else byTitle
    }

    /** Marks [current] (or the metadata match when it is -1) as current. */
    fun markCurrent(entries: List<QueueEntry>, title: String?, artist: String?): List<QueueEntry> {
        val idx = entries.indexOfFirst { it.isCurrent }.takeIf { it >= 0 } ?: currentIndex(entries, title, artist)
        if (idx < 0) return entries
        return entries.mapIndexed { i, e -> e.copy(isCurrent = i == idx) }
    }
}

/** A button shown in the expanded island. */
class IslandAction(
    val title: String,
    val intent: PendingIntent? = null,
    val style: ActionStyle = ActionStyle.NORMAL,
    val onClick: (() -> Unit)? = null,
    /** When set, the action opens an inline text field (quick reply, note) and receives the text. */
    val onInput: ((String) -> Unit)? = null,
    val inputHint: String? = null,
)

data class IslandActivity(
    val id: String,
    val kind: Kind,
    val packageName: String,
    val title: CharSequence,
    val text: CharSequence? = null,
    val icon: Drawable? = null,
    val image: Bitmap? = null,
    val accent: Int = Colors.BLUE,
    /** Tint [icon] with [accent] (for our own monochrome vector icons). */
    val tintIcon: Boolean = false,
    val compactText: CharSequence? = null,
    /** 0..1, or -1 when there is no progress. */
    val progress: Float = -1f,
    val indeterminate: Boolean = false,
    /** Wall-clock millis. Count-up: start time. Count-down: end time. 0 = none. */
    val chronoBase: Long = 0L,
    val countDown: Boolean = false,
    val incoming: Boolean = false,
    val isPlaying: Boolean = false,
    val media: MediaController? = null,
    /** The media session's queue (media activities only; see [QueueState]). */
    val queue: List<QueueEntry> = emptyList(),
    val queueState: QueueState = QueueState.UNAVAILABLE,
    /**
     * The session's repeat/shuffle state as MediaSessionCompat values
     * (see [PlaybackModeCycle]); [PlaybackModeCycle.UNKNOWN] when the session
     * reports none, in which case the mode control is shown unavailable
     * rather than guessing a mode the player cannot control.
     */
    val repeatMode: Int = PlaybackModeCycle.UNKNOWN,
    val shuffleMode: Int = PlaybackModeCycle.UNKNOWN,
    /**
     * v1.11.4: the player's own synced lyrics for this media activity, when
     * the session is Omnity's own and the player has loaded them (see
     * IslandLyrics). [lyricVideoId] is the song they belong to, so a track
     * change can never show the previous song's lines. Null/empty for every
     * other session and for plain (unsynced) lyrics: the expanded island
     * then simply shows no lyric line.
     */
    val lyricVideoId: String? = null,
    val lyricSynced: Lyrics.Synced? = null,
    val contentIntent: PendingIntent? = null,
    val onTap: (() -> Unit)? = null,
    val actions: List<IslandAction> = emptyList(),
    val appLabel: String? = null,
    /** Pop the island open automatically when this activity appears / changes. */
    val peek: Boolean = false,
    /** How long a peek stays open. 0 = until the activity changes (incoming calls). */
    val peekMs: Long = 4000L,
    /** Wall-clock millis at which the activity removes itself. 0 = never. */
    val expiresAt: Long = 0L,
    val priority: Int = kind.basePriority,
    val updatedAt: Long = System.currentTimeMillis(),
    /** Changes whenever the visible content changes; used to de-duplicate peeks. */
    val contentHash: Int = 0,
)

object Colors {
    const val GREEN = 0xFF34C759.toInt()
    const val BLUE = 0xFF0A84FF.toInt()
    const val ORANGE = 0xFFFF9F0A.toInt()
    const val RED = 0xFFFF453A.toInt()
    const val YELLOW = 0xFFFFD60A.toInt()
    const val PURPLE = 0xFFBF5AF2.toInt()
    const val PINK = 0xFFFF375F.toInt()
    const val GRAY = 0xFF8E8E93.toInt()
    const val SURFACE = 0xFF2C2C2E.toInt()
    const val TEXT_SECONDARY = 0xFFAEAEB2.toInt()

    /** A bright colour picked from artwork, readable on a black island. */
    fun vivid(bitmap: Bitmap?): Int? {
        if (bitmap == null) return null
        return try {
            val src = if (bitmap.config == Bitmap.Config.HARDWARE) bitmap.copy(Bitmap.Config.ARGB_8888, false) else bitmap
            val px = Bitmap.createScaledBitmap(src, 1, 1, true).getPixel(0, 0)
            val hsv = FloatArray(3)
            Color.colorToHSV(px, hsv)
            hsv[1] = hsv[1].coerceAtLeast(0.45f)
            hsv[2] = hsv[2].coerceAtLeast(0.85f)
            Color.HSVToColor(hsv)
        } catch (e: Exception) {
            null
        }
    }
}

fun formatClock(ms: Long): String {
    val total = (ms.coerceAtLeast(0) + 500) / 1000
    val h = total / 3600
    val m = (total % 3600) / 60
    val s = total % 60
    return if (h > 0) "%d:%02d:%02d".format(h, m, s) else "%d:%02d".format(m, s)
}

fun chronoText(a: IslandActivity): String {
    val now = System.currentTimeMillis()
    return formatClock(if (a.countDown) a.chronoBase - now else now - a.chronoBase)
}
