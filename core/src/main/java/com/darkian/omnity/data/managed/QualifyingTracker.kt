package com.darkian.omnity.data.managed

/**
 * Decides when a listen qualifies for caching (D5, §7): media time consumed in
 * the session reaches `min(30 s, duration / 2)`. Event-driven, no polling ticker.
 *
 * Segments: while the player reports playing, media time between
 * [segmentStartPos] and the current position counts. Pauses, rebuffering and
 * stops flush the open segment; a position discontinuity (seek) flushes the old
 * stretch authoritatively, so a forward seek never counts as listening and a
 * backward seek counts only the time actually re-listened. Speed needs no
 * handling for the accounting — a position delta is media time by definition —
 * but a speed change re-arms the delayed check at the new rate (§19F): the
 * check is scheduled in wall time, which is speed-dependent.
 *
 * The host schedules one delayed check at a time through [schedule] and cancels
 * it on every flush through [cancel]. The check is armed for
 * `(T - consumed - (position - segmentStart)) / max(speed, 0.25)` of wall time.
 * When it fires the host calls [onTimerFired] with the live position; the
 * tracker re-evaluates from live positions and re-arms if still short, so a
 * scheduling delay never misclassifies a seek. Unknown or non-positive
 * duration means ineligible until the length is known.
 *
 * One tracker per player (main and Crossfade tail): the tracker observes the
 * player that owns the item.
 */
class QualifyingTracker(
    private val clock: ManagedClock,
    /** Arms the single delayed check [delayMs] of wall time from now. */
    private val schedule: (delayMs: Long) -> Unit,
    /** Cancels a pending delayed check. */
    private val cancel: () -> Unit,
    /** Fires once, when the threshold passes, with the song and `qualifiedAt` (D6). */
    private val onQualify: (songId: String, qualifiedAtMs: Long) -> Unit,
) {
    private val lock = Any()

    @Volatile var songId: String? = null
        private set
    @Volatile var durationMs: Long = 0L
        private set
    @Volatile var consumedMs: Long = 0L
        private set
    @Volatile var segmentStartPos: Long? = null
        private set
    @Volatile var speed: Float = 1f
        private set
    @Volatile var triggered: Boolean = false
        private set

    /** `min(30 s, duration/2)`, or null while the duration is unknown/non-positive. */
    fun thresholdMs(): Long? = synchronized(lock) { thresholdLocked() }

    private fun thresholdLocked(): Long? =
        if (durationMs > 0) minOf(QUALIFY_MAX_MS, durationMs / 2) else null

    /** A new media item (or a new session): everything resets. */
    fun onItem(newSongId: String?, durationMs: Long) {
        synchronized(lock) {
            songId = newSongId
            this.durationMs = durationMs
            consumedMs = 0L
            segmentStartPos = null
            triggered = false
        }
        cancel()
    }

    /** The length became known after the item started (players report it late). */
    fun onDurationKnown(durationMs: Long, positionMs: Long) {
        synchronized(lock) {
            if (durationMs > 0) this.durationMs = durationMs
        }
        arm(positionMs)
    }

    /** isPlaying became true: open a segment at [positionMs] and arm the check. */
    fun onPlayingChanged(playing: Boolean, positionMs: Long) {
        var fire = false
        synchronized(lock) {
            if (playing) {
                if (segmentStartPos == null) segmentStartPos = positionMs
            } else {
                segmentStartPos?.let { consumedMs += maxOf(0L, positionMs - it) }
                segmentStartPos = null
                // A pause landing past the threshold still qualifies (§7's check
                // would have fired while playing; the flush must not lose it).
                val threshold = thresholdLocked()
                if (!triggered && songId != null && threshold != null && consumedMs >= threshold) {
                    triggered = true
                    fire = true
                }
            }
        }
        cancel()
        if (fire) fireQualify() else if (playing) arm(positionMs)
    }

    private fun fireQualify() {
        val id = synchronized(lock) { songId } ?: return
        onQualify(id, clock.nowMs())
    }

    /** A seek (or any discontinuity) flushes the old stretch authoritatively (§7). */
    fun onDiscontinuity(oldPositionMs: Long, newPositionMs: Long) {
        synchronized(lock) {
            segmentStartPos?.let { start ->
                consumedMs += maxOf(0L, oldPositionMs - start)
                segmentStartPos = newPositionMs
            }
        }
        cancel()
        arm(newPositionMs)
    }

    /** Speed changed: flush the segment and re-arm at the new rate (§19F). */
    fun onParametersChanged(newSpeed: Float, positionMs: Long) {
        synchronized(lock) {
            if (newSpeed > 0f && newSpeed.isFinite()) speed = newSpeed
            segmentStartPos?.let { start ->
                consumedMs += maxOf(0L, positionMs - start)
                segmentStartPos = positionMs
            }
        }
        cancel()
        arm(positionMs)
    }

    /**
     * The delayed check fired. Re-evaluates from the live [positionMs] and
     * re-arms if still short. With no open segment (paused meanwhile) nothing happens.
     */
    fun onTimerFired(positionMs: Long) {
        synchronized(lock) { if (segmentStartPos == null) return }
        arm(positionMs)
    }

    /** Media time consumed including the open segment, at [positionMs]. */
    fun consumedAt(positionMs: Long): Long = synchronized(lock) {
        consumedMs + (segmentStartPos?.let { maxOf(0L, positionMs - it) } ?: 0L)
    }

    /**
     * Fires [onQualify] if the threshold has passed at [positionMs]; otherwise
     * arms the delayed check for the remaining media time at the current speed.
     */
    private fun arm(positionMs: Long) {
        var delayMs: Long? = null
        var fire = false
        synchronized(lock) {
            if (triggered || songId == null) return
            val threshold = thresholdLocked() ?: return
            val start = segmentStartPos ?: return
            val total = consumedMs + maxOf(0L, positionMs - start)
            if (total >= threshold) {
                triggered = true
                fire = true
            } else {
                delayMs = wallDelayMs(threshold - total, speed)
            }
        }
        if (fire) {
            val id = synchronized(lock) { songId } ?: return
            onQualify(id, clock.nowMs())
        } else {
            delayMs?.let(schedule)
        }
    }

    companion object {
        const val QUALIFY_MAX_MS = 30_000L
        const val MIN_SPEED = 0.25f

        /** The threshold for [durationMs], or null when ineligible. */
        fun thresholdFor(durationMs: Long): Long? =
            if (durationMs > 0) minOf(QUALIFY_MAX_MS, durationMs / 2) else null

        /** Wall-time delay until [remainingMediaMs] of media plays at [speed]. */
        fun wallDelayMs(remainingMediaMs: Long, speed: Float): Long =
            (remainingMediaMs / maxOf(speed, MIN_SPEED).toDouble()).toLong().coerceAtLeast(1L)
    }
}
