// Adapted from Dynamic Island for Android (https://github.com/ajitpal/dynamic-island-android),
// MIT © 2026 Ajit Kumar Pal. See THIRD_PARTY_NOTICES.md.
package com.darkian.omnity.dynamicisland.ui

import android.content.Context
import android.graphics.Color
import android.graphics.drawable.Drawable
import android.media.session.PlaybackState
import android.os.SystemClock
import android.text.InputType
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.inputmethod.EditorInfo
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.style.ForegroundColorSpan
import androidx.core.content.ContextCompat
import com.darkian.omnity.R
import com.darkian.omnity.dynamicisland.core.ActionStyle
import com.darkian.omnity.dynamicisland.core.Colors
import com.darkian.omnity.dynamicisland.core.IslandAction
import com.darkian.omnity.dynamicisland.core.IslandActivity
import com.darkian.omnity.data.lyrics.lyricsOffset
import com.darkian.omnity.data.settings.AppSettings
import com.darkian.omnity.dynamicisland.core.IslandLyrics
import com.darkian.omnity.dynamicisland.core.Kind
import com.darkian.omnity.dynamicisland.core.chronoText
import com.darkian.omnity.dynamicisland.core.formatClock

/** Builds the compact (pill) and expanded (card) content for an activity. */
class ContentBinder(private val ctx: Context, private val host: Host) {

    interface Host {
        val palette: Palette
        fun hideContent(a: IslandActivity): Boolean
        fun open(a: IslandActivity)
        fun perform(a: IslandActivity, act: IslandAction)
        fun media(a: IslandActivity, cmd: MediaCmd)
        /** Opens the media session's queue panel (v1.11.2 Up Next). */
        fun openQueue(a: IslandActivity) {}
        /** Plays the tapped queue entry on the active session. */
        fun playQueueItem(a: IslandActivity, entry: com.darkian.omnity.dynamicisland.core.QueueEntry) {}
        fun tool(id: String)
        fun openInbox(e: com.darkian.omnity.dynamicisland.core.inbox.InboxEntry)
        fun inboxAction(action: String)
        fun addTicker(t: () -> Unit)
        fun submitInput(text: String)
        fun cancelInput()
        /** Smart replies are on and the AI Engine is available. */
        val smartReplies: Boolean
        fun suggestReplies(input: InputState)
        /** Long-press on a tool (module tools show that module's shortcuts and options). */
        fun toolLongPress(id: String) {}
        /** A row in the "all activities" list was tapped. */
        fun stackPick(id: String) {}
    }

    enum class MediaCmd { PREV, TOGGLE, NEXT, CYCLE_MODE }

    /** [replyTo] = (sender, message) when this is a reply, used for AI suggestions. */
    class InputState(val hint: String, val onSend: (String) -> Unit, val replyTo: Pair<String, String>? = null) {
        var editText: EditText? = null
        var chipRow: LinearLayout? = null
        var suggestions: List<String>? = null
        var loading = false
        var requestId: String? = null
    }

    private fun dp(v: Int) = ctx.dp(v)
    private val pal get() = host.palette

    /**
     * Omnity's Smbraille drawing style (Settings › Dynamic Island › Style): when set, the
     * text this binder writes through [label] is rendered with the real SMbraille font
     * (see [Smbraille]) in toilet's metal bands, instead of plain text. Presentation only:
     * the activity, its actions and this binder's structure are upstream's either way.
     * Buttons, the reply field and tool labels the user must tap/read at a glance are set
     * by other code in this file and stay plain (SMbraille has no buttons).
     */
    var smbraille: Boolean = false

    // ------------------------------------------------------------------ compact

    fun bindCompact(a: IslandActivity, left: FrameLayout, right: FrameLayout, size: Int) {
        left.removeAllViews(); right.removeAllViews()
        val hidden = host.hideContent(a)
        // v1.11.2 tap targets: the artwork (left) returns to the source app; it
        // never expands the island. The container tap does nothing.
        val lead = leading(a, size).apply {
            isClickable = true
            contentDescription = "Open ${a.appLabel ?: a.title}"
            setOnClickListener { host.open(a) }
            background = ContextCompat.getDrawable(ctx, R.drawable.di_ripple_round)
        }
        left.addView(lead, FrameLayout.LayoutParams(size, size, Gravity.START or Gravity.CENTER_VERTICAL))

        val trailing: View = when {
            a.kind == Kind.MEDIA && smbraille -> {
                // Smbraille style: the compact pill's right side is the braille word, as the
                // previous Omnity presenter drew it (bars stay the Default style's right side).
                val word = (a.compactText ?: a.title).toString().trim().split(Regex("\\s+")).firstOrNull().orEmpty()
                label(word.ifBlank { a.title }, a.accent, 13f, bold = true).also { right.addView(it, trailingParams()) }
            }
            a.kind == Kind.MEDIA -> {
                // The compact pill, unchanged (v1.11.3 correction): upstream's
                // layout — artwork left, soundwave right, nothing else. The
                // soundwave is a tap target (toggle playback, state from the
                // session itself); Next/Previous/Queue live only in the
                // expanded island. No new controls were added to the pill.
                val eq = EqualizerView(ctx).apply {
                    color = a.accent; playing = a.isPlaying
                    isClickable = true
                    contentDescription = if (a.isPlaying) "Pause" else "Play"
                    setOnClickListener { host.media(a, MediaCmd.TOGGLE) }
                }
                right.addView(eq, FrameLayout.LayoutParams((size * 0.85f).toInt(), (size * 0.7f).toInt(), Gravity.END or Gravity.CENTER_VERTICAL))
                eq
            }
            a.kind == Kind.PROGRESS -> {
                val ring = ProgressRing(ctx).apply { color = a.accent; progress = a.progress; indeterminate = a.indeterminate || a.progress < 0 }
                right.addView(ring, FrameLayout.LayoutParams((size * 0.8f).toInt(), (size * 0.8f).toInt(), Gravity.END or Gravity.CENTER_VERTICAL))
                ring
            }
            a.chronoBase > 0 -> {
                val tv = label(chronoText(a), a.accent, 14f, bold = true)
                host.addTicker { applyLabelText(tv, chronoText(a), a.accent, 14f, 1) }
                right.addView(tv, trailingParams()); tv
            }
            else -> {
                val txt = if (hidden) (a.appLabel ?: "Message") else (a.compactText ?: a.title)
                val color = when (a.kind) {
                    Kind.MESSAGE, Kind.NOTE, Kind.GENERIC, Kind.NAVIGATION, Kind.LIVE -> pal.fg
                    else -> a.accent
                }
                label(txt, color, 13f, bold = true).also { right.addView(it, trailingParams()) }
            }
        }
        // Decorative trailing art stays out of TalkBack; the media pill's
        // transport targets are real controls and stay reachable.
        if (!(a.kind == Kind.MEDIA && !smbraille)) {
            trailing.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        }
    }

    private fun trailingParams() = FrameLayout.LayoutParams(
        FrameLayout.LayoutParams.WRAP_CONTENT, FrameLayout.LayoutParams.WRAP_CONTENT, Gravity.END or Gravity.CENTER_VERTICAL
    )

    /** Round image (album art / avatar) or icon for the left side of the pill. */
    private fun leading(a: IslandActivity, size: Int): View {
        val iv = ImageView(ctx)
        when {
            a.image != null && !host.hideContent(a) -> {
                iv.setImageBitmap(a.image)
                iv.scaleType = ImageView.ScaleType.CENTER_CROP
                iv.clipRound(if (a.kind == Kind.MEDIA) dp(12).toFloat() else -1f)
            }
            a.icon != null && a.tintIcon -> {
                iv.setImageDrawable(a.icon.copy())
                iv.setColorFilter(a.accent)
                iv.setPadding(size / 10, size / 10, size / 10, size / 10)
            }
            a.icon != null -> {
                iv.setImageDrawable(a.icon.copy())
                iv.clipRound(-1f)
            }
            else -> {
                iv.setImageBitmap(letterAvatar(a.title, a.accent, size))
            }
        }
        return iv
    }

    // ------------------------------------------------------------------ expanded

    fun buildExpanded(a: IslandActivity, topPad: Int, input: InputState?): View {
        val hidden = host.hideContent(a)
        val col = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(18), topPad, dp(18), dp(16))
        }

        // Header: artwork | title + text | accessory
        val header = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        val big = dp(52)
        header.addView(leading(a, big), LinearLayout.LayoutParams(big, big))
        val texts = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
        val title = if (hidden) (a.appLabel ?: "New message") else a.title
        val body = if (hidden) "Unlock to view" else a.text
        texts.addView(label(title, pal.fg, 16f, bold = true))
        if (!body.isNullOrBlank()) {
            texts.addView(label(body, pal.fg2, 14f, maxLines = when (a.kind) { Kind.MESSAGE, Kind.GENERIC, Kind.NOTE -> 8; else -> 3 }))
        }
        header.addView(texts, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { marginStart = dp(12); marginEnd = dp(8) })

        when {
            a.kind == Kind.MEDIA -> header.addView(
                EqualizerView(ctx).apply {
                    color = a.accent; playing = a.isPlaying
                    isClickable = true
                    contentDescription = if (a.isPlaying) "Pause" else "Play"
                    setOnClickListener { host.media(a, MediaCmd.TOGGLE) }
                },
                LinearLayout.LayoutParams(dp(36), dp(24)).apply { marginStart = dp(4) }
            )
            a.chronoBase > 0 -> {
                val tv = label(chronoText(a), a.accent, 24f, bold = true)
                host.addTicker { applyLabelText(tv, chronoText(a), a.accent, 14f, 1) }
                header.addView(tv)
            }
            a.kind == Kind.PROGRESS && a.progress >= 0 -> header.addView(label("${(a.progress * 100).toInt()}%", a.accent, 20f, bold = true))
            a.image != null && a.icon != null && !a.tintIcon -> header.addView(
                ImageView(ctx).apply { setImageDrawable(a.icon.copy()) }, LinearLayout.LayoutParams(dp(20), dp(20))
            )
        }
        col.addView(header)

        // v1.11.4: the currently sung line sits between the title/artist and
        // the progress bar. It is the player's own synced line (see
        // IslandLyrics): one line, once — never a second feed or a repeat.
        // No synced lyrics on this activity (another app's session, plain
        // lyrics, still loading) adds no view at all; during an instrumental
        // break the reserved line simply stays blank.
        var lyricLabel: TextView? = null
        if (a.kind == Kind.MEDIA && a.lyricSynced != null && a.media != null) {
            val offset = lyricsOffset(AppSettings.lyrics.value.offsets[a.lyricVideoId], a.lyricSynced)
            val now = IslandLyrics.currentText(a.lyricSynced.lines, mediaPosition(a.media!!) + offset) ?: ""
            val tv = label(now, pal.fg2, 14f, maxLines = 2)
            // Reserve one line's height so an instrumental break (nothing
            // sung) neither leaves a hole nor lets the card jump/clip when
            // the next line starts inside the same expanded session.
            tv.minHeight = (TypedValue.applyDimension(
                TypedValue.COMPLEX_UNIT_SP, 14f * scale * 1.35f, ctx.resources.displayMetrics,
            )).toInt()
            lyricLabel = tv
            col.addView(tv, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(10) })
        }

        // Media controls
        if (a.kind == Kind.MEDIA && a.media != null) {
            col.addView(mediaSection(a, lyricLabel), LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(12) })
        } else if (a.progress >= 0) {
            col.addView(LineProgress(ctx).apply { color = a.accent; progress = a.progress },
                LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(5)).apply { topMargin = dp(12) })
        }

        // Inline input (quick reply / note) or action buttons
        if (input != null) {
            if (input.replyTo != null && host.smartReplies) {
                val chips = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
                input.chipRow = chips
                fillReplyChips(input, a.accent)
                col.addView(android.widget.HorizontalScrollView(ctx).apply { isHorizontalScrollBarEnabled = false; addView(chips) },
                    LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(36)).apply { topMargin = dp(10) })
            }
            col.addView(inputRow(input, a.accent), LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(44)).apply { topMargin = dp(12) })
        } else {
            val canOpen = a.contentIntent != null || a.packageName != ctx.packageName
            val base = if (hidden) emptyList() else a.actions
            // Always offer an explicit "Open" so tapping the island can be used just to preview.
            val acts = if (canOpen && a.onTap == null) base.take(2) + IslandAction("Open", onClick = { host.open(a) }) else base.take(3)
            if (acts.isNotEmpty() && a.kind != Kind.MEDIA) {
                val row = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL }
                acts.forEach { act ->
                    row.addView(actionButton(act, a), LinearLayout.LayoutParams(0, dp(40), 1f).apply { marginStart = dp(4); marginEnd = dp(4) })
                }
                col.addView(row, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(12) })
            }
        }
        return col
    }

    /** The session's playback position now: its reported position plus the stretch since, at its speed. */
    private fun mediaPosition(c: android.media.session.MediaController): Long {
        val st = c.playbackState ?: return 0L
        var pos = st.position
        if (st.state == PlaybackState.STATE_PLAYING) {
            pos += ((SystemClock.elapsedRealtime() - st.lastPositionUpdateTime) * st.playbackSpeed).toLong()
        }
        return pos.coerceAtLeast(0L)
    }

    private fun mediaSection(a: IslandActivity, lyricLabel: TextView? = null): View {
        val c = a.media!!
        val box = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
        val bar = LineProgress(ctx).apply { color = pal.fg }
        box.addView(bar, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(4)))
        val times = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL }
        val elapsed = label("0:00", pal.fg3, 11f)
        val remain = label("", pal.fg3, 11f)
        times.addView(elapsed, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        times.addView(remain)
        box.addView(times, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(4) })

        var lastLyric: String? = null
        val tick = {
            val st = c.playbackState
            val dur = c.metadata?.getLong(android.media.MediaMetadata.METADATA_KEY_DURATION) ?: 0L
            if (st != null && dur > 0) {
                var pos = st.position
                if (st.state == PlaybackState.STATE_PLAYING) {
                    pos += ((SystemClock.elapsedRealtime() - st.lastPositionUpdateTime) * st.playbackSpeed).toLong()
                }
                pos = pos.coerceIn(0, dur)
                bar.progress = pos.toFloat() / dur
                applyLabelText(elapsed, formatClock(pos), pal.fg3, 11f, 1)
                applyLabelText(remain, "-" + formatClock(dur - pos), pal.fg3, 11f, 1)
                // The sung line, on the same extrapolated position and the
                // player's own per-song offset — seeks, pause/resume and
                // speed changes move it with the progress bar, and a track
                // change rebuilds the card (the lines are on the activity).
                val synced = a.lyricSynced
                if (lyricLabel != null && synced != null) {
                    val offset = lyricsOffset(AppSettings.lyrics.value.offsets[a.lyricVideoId], synced)
                    val text = IslandLyrics.currentText(synced.lines, pos + offset) ?: ""
                    if (text != lastLyric) {
                        lastLyric = text
                        applyLabelText(lyricLabel, text, pal.fg2, 14f, 2)
                    }
                }
            }
        }
        tick(); host.addTicker(tick)

        // The expanded island's media-control row (v1.11.3): exactly five
        // controls, left to right — repeat/shuffle mode, Previous, Play/Pause,
        // Next, Queue — in equal-weight slots so the row stays balanced and
        // symmetrical (mode mirrors queue, previous mirrors next, play/pause
        // centred and larger) instead of crowding the existing controls.
        // These controls exist in the expanded island only; the compact pill
        // is unchanged. Icons are Omnity's own symbol_* set (AppIcons parity:
        // repeat/repeat-one/shuffle/autorenew as the player screen draws them).
        val controls = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        fun slot(view: ImageView, sz: Int) = controls.addView(
            view,
            LinearLayout.LayoutParams(0, sz, 1f).apply { gravity = Gravity.CENTER_VERTICAL },
        )
        fun btn(res: Int, desc: String, sz: Int, pad: Int = 9, click: () -> Unit) = ImageView(ctx).apply {
            setImageResource(res); setColorFilter(pal.fg)
            setPadding(dp(pad), dp(pad), dp(pad), dp(pad))
            background = ContextCompat.getDrawable(ctx, R.drawable.di_ripple_round)
            contentDescription = desc
            isClickable = true; isFocusable = true
            setOnClickListener { click() }
        }.also { slot(it, sz) }
        // (1) Playback mode at the far left: cycles the session's own modes
        // (off → repeat all → repeat one → shuffle → off). When the session
        // reports no mode state the button is honestly unavailable — dimmed
        // and inert — never a guessed mode the player may not control.
        val mode = com.darkian.omnity.dynamicisland.core.PlaybackModeCycle.combined(a.repeatMode, a.shuffleMode)
        val modeIcon = when (mode) {
            com.darkian.omnity.dynamicisland.core.PlaybackModeCycle.Combined.SHUFFLE -> R.drawable.symbol_shuffle_rounded
            com.darkian.omnity.dynamicisland.core.PlaybackModeCycle.Combined.REPEAT_ONE -> R.drawable.symbol_repeat_one_rounded
            com.darkian.omnity.dynamicisland.core.PlaybackModeCycle.Combined.REPEAT_ALL -> R.drawable.symbol_autorenew_rounded
            else -> R.drawable.symbol_repeat_rounded
        }
        val modeActive = mode == com.darkian.omnity.dynamicisland.core.PlaybackModeCycle.Combined.SHUFFLE ||
            mode == com.darkian.omnity.dynamicisland.core.PlaybackModeCycle.Combined.REPEAT_ONE ||
            mode == com.darkian.omnity.dynamicisland.core.PlaybackModeCycle.Combined.REPEAT_ALL
        ImageView(ctx).apply {
            setImageResource(modeIcon)
            setColorFilter(if (modeActive) pal.fg else pal.fg3)
            setPadding(dp(9), dp(9), dp(9), dp(9))
            background = ContextCompat.getDrawable(ctx, R.drawable.di_ripple_round)
            contentDescription = com.darkian.omnity.dynamicisland.core.PlaybackModeCycle.label(mode)
            val available = com.darkian.omnity.dynamicisland.core.PlaybackModeCycle.available(a.repeatMode)
            isEnabled = available
            isClickable = available; isFocusable = available
            alpha = if (available) 1f else 0.45f
            setOnClickListener { host.media(a, MediaCmd.CYCLE_MODE) }
        }.also { slot(it, dp(44)) }
        // (2) Previous, (3) Play/Pause, (4) Next.
        btn(R.drawable.symbol_skip_previous_rounded, "Previous track", dp(44)) { host.media(a, MediaCmd.PREV) }
        btn(
            if (a.isPlaying) R.drawable.symbol_pause_rounded else R.drawable.symbol_play_arrow_rounded,
            if (a.isPlaying) "Pause" else "Play", dp(52), pad = 11,
        ) { host.media(a, MediaCmd.TOGGLE) }
        btn(R.drawable.symbol_skip_next_rounded, "Next track", dp(44)) { host.media(a, MediaCmd.NEXT) }
        // (5) Queue at the far right, immediately right of Next: toggles the
        // queue panel attached below this card (see IslandOverlay).
        btn(R.drawable.symbol_queue_music_rounded, "Up next queue", dp(44)) { host.openQueue(a) }
        box.addView(controls, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(4) })

        // Device volume (v1.11.2): the island's own volume UI, bound to the
        // music stream. The session's own output volume is not addressable
        // through MediaController, so this is the honest control.
        val am = ctx.getSystemService(android.media.AudioManager::class.java)
        if (am != null) {
            var dragging = false
            val slider = android.widget.SeekBar(ctx).apply {
                max = com.darkian.omnity.dynamicisland.core.VolumeScale.SLIDER_MAX
                progress = com.darkian.omnity.dynamicisland.core.VolumeScale.toSlider(
                    am.getStreamVolume(android.media.AudioManager.STREAM_MUSIC),
                    am.getStreamMaxVolume(android.media.AudioManager.STREAM_MUSIC),
                )
                contentDescription = "Volume"
                setOnSeekBarChangeListener(object : android.widget.SeekBar.OnSeekBarChangeListener {
                    override fun onProgressChanged(seekBar: android.widget.SeekBar?, progress: Int, fromUser: Boolean) {
                        if (fromUser) am.setStreamVolume(
                            android.media.AudioManager.STREAM_MUSIC,
                            com.darkian.omnity.dynamicisland.core.VolumeScale.toLevel(progress, am.getStreamMaxVolume(android.media.AudioManager.STREAM_MUSIC)),
                            0,
                        )
                    }
                    override fun onStartTrackingTouch(seekBar: android.widget.SeekBar?) { dragging = true }
                    override fun onStopTrackingTouch(seekBar: android.widget.SeekBar?) { dragging = false }
                })
            }
            val volRow = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
            volRow.addView(ImageView(ctx).apply {
                setImageResource(R.drawable.symbol_volume_up_rounded); setColorFilter(pal.fg2)
                contentDescription = null
            }, LinearLayout.LayoutParams(dp(20), dp(20)).apply { marginEnd = dp(8) })
            volRow.addView(slider, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
            box.addView(volRow, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(8) })
            host.addTicker {
                if (!dragging) {
                    slider.progress = com.darkian.omnity.dynamicisland.core.VolumeScale.toSlider(
                        am.getStreamVolume(android.media.AudioManager.STREAM_MUSIC),
                        am.getStreamMaxVolume(android.media.AudioManager.STREAM_MUSIC),
                    )
                }
            }
        }
        return box
    }

    /**
     * The Up Next queue panel (v1.11.2): the active session's own queue.
     * Unavailable and empty states say so plainly; a tap plays that entry.
     */
    fun buildQueue(topPad: Int, a: IslandActivity): View {
        val col = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(18), topPad, dp(18), dp(14))
        }
        col.addView(label("Up next", pal.fg3, 12f).apply { gravity = Gravity.CENTER; isAccessibilityHeading = true },
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))
        when (a.queueState) {
            com.darkian.omnity.dynamicisland.core.QueueState.UNAVAILABLE -> {
                col.addView(label("This player doesn't share its queue with the island, so there is no list to show. Play, pause and skip still work.", pal.fg2, 14f, maxLines = 4).apply { gravity = Gravity.CENTER },
                    LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(14) })
            }
            com.darkian.omnity.dynamicisland.core.QueueState.EMPTY -> {
                col.addView(label("The queue is empty.", pal.fg2, 14f).apply { gravity = Gravity.CENTER },
                    LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(14) })
            }
            com.darkian.omnity.dynamicisland.core.QueueState.AVAILABLE -> {
                val scroll = android.widget.ScrollView(ctx)
                val list = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
                a.queue.forEach { e ->
                    val row = LinearLayout(ctx).apply {
                        orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
                        minimumHeight = dp(48)
                        setPadding(dp(4), dp(6), dp(4), dp(6))
                        background = ContextCompat.getDrawable(ctx, R.drawable.di_ripple_round)
                        isClickable = true
                        contentDescription = buildString {
                            append(e.title)
                            if (!e.subtitle.isNullOrBlank()) append(". ").append(e.subtitle)
                            if (e.isCurrent) append(". Now playing")
                        }
                        setOnClickListener { host.playQueueItem(a, e) }
                    }
                    if (e.isCurrent) {
                        row.addView(EqualizerView(ctx).apply { color = a.accent; playing = a.isPlaying },
                            LinearLayout.LayoutParams(dp(20), dp(16)).apply { marginEnd = dp(10) })
                    } else {
                        row.addView(View(ctx).apply { background = circle(pal.fg3) },
                            LinearLayout.LayoutParams(dp(8), dp(8)).apply { marginStart = dp(6); marginEnd = dp(16) })
                    }
                    val texts = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
                    texts.addView(label(e.title, if (e.isCurrent) a.accent else pal.fg, 14.5f, bold = e.isCurrent))
                    if (!e.subtitle.isNullOrBlank()) texts.addView(label(e.subtitle, pal.fg2, 13f))
                    row.addView(texts, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
                    if (e.isCurrent) row.addView(label("Playing", a.accent, 12f, bold = true))
                    list.addView(row)
                }
                scroll.addView(list)
                col.addView(scroll, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(8) })
            }
        }
        return col
    }

    private fun actionButton(act: IslandAction, a: IslandActivity?): View = TextView(ctx).apply {
        text = act.title
        setTextColor(if (act.style == ActionStyle.NORMAL) pal.fg else Color.WHITE)
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
        typeface = android.graphics.Typeface.DEFAULT_BOLD
        gravity = Gravity.CENTER
        maxLines = 1; ellipsize = TextUtils.TruncateAt.END
        val bg = when (act.style) {
            ActionStyle.POSITIVE -> Colors.GREEN
            ActionStyle.NEGATIVE -> Colors.RED
            ActionStyle.NORMAL -> pal.surface
        }
        background = rounded(bg, dp(20).toFloat())
        foreground = ContextCompat.getDrawable(ctx, R.drawable.di_ripple_round)
        setOnClickListener { if (a != null) host.perform(a, act) else act.onClick?.invoke() }
    }

    /** "✨ Suggest" chip, then the suggested replies (tap one to put it in the text field). */
    fun fillReplyChips(input: InputState, accent: Int) {
        val row = input.chipRow ?: return
        row.removeAllViews()
        fun chip(t: String, highlight: Boolean, onClick: (() -> Unit)?) = TextView(ctx).apply {
            text = t; setTextColor(if (highlight) Color.WHITE else pal.fg); setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            maxLines = 1; ellipsize = TextUtils.TruncateAt.END; maxWidth = dp(220)
            gravity = Gravity.CENTER; setPadding(dp(12), 0, dp(12), 0)
            background = rounded(if (highlight) accent else pal.surface, dp(18).toFloat())
            onClick?.let { c -> setOnClickListener { c() } }
        }.also { row.addView(it, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, dp(32)).apply { marginEnd = dp(6) }) }
        val list = input.suggestions
        when {
            input.loading -> chip("✨ Thinking…", false, null)
            list == null -> chip("✨ Suggest replies", true) { host.suggestReplies(input) }
            list.isEmpty() -> chip("✨ No ideas, try again", false) { host.suggestReplies(input) }
            else -> list.forEach { s -> chip(s, false) { input.editText?.let { et -> et.setText(s); et.setSelection(et.text.length) } } }
        }
    }

    private fun inputRow(input: InputState, accent: Int): View {
        val row = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        val et = EditText(ctx).apply {
            hint = input.hint
            setHintTextColor(pal.fg3)
            setTextColor(pal.fg)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
            background = rounded(pal.surface, dp(22).toFloat())
            setPadding(dp(16), 0, dp(16), 0)
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
            imeOptions = EditorInfo.IME_ACTION_SEND
            isSingleLine = true
            setOnEditorActionListener { v, actionId, _ ->
                if (actionId == EditorInfo.IME_ACTION_SEND) { host.submitInput(v.text.toString()); true } else false
            }
        }
        input.editText = et
        row.addView(et, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 1f))
        val send = ImageView(ctx).apply {
            setImageResource(R.drawable.symbol_send_rounded); setColorFilter(Color.WHITE)
            background = circle(accent); setPadding(dp(10), dp(10), dp(10), dp(10))
            contentDescription = "Send"
            setOnClickListener { host.submitInput(et.text.toString()) }
        }
        row.addView(send, LinearLayout.LayoutParams(dp(44), dp(44)).apply { marginStart = dp(8) })
        val close = ImageView(ctx).apply {
            setImageResource(R.drawable.symbol_close_rounded); setColorFilter(pal.fg3)
            setPadding(dp(10), dp(10), dp(10), dp(10)); contentDescription = "Cancel"
            setOnClickListener { host.cancelInput() }
        }
        row.addView(close, LinearLayout.LayoutParams(dp(40), dp(44)))
        return row
    }

    // ------------------------------------------------------------------ tools panel

    /** A tool cell as the overlay resolved it (built-in, app shortcut, or — later — a module tool). */
    class ToolCell(val id: String, val label: String, val icon: Drawable?, val tint: Boolean, val active: Boolean)

    fun buildTools(topPad: Int, cells: List<ToolCell>, page: Int, pages: Int, input: InputState?): View {
        val col = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(14), topPad, dp(14), dp(14))
        }
        col.addView(label("Island tools", pal.fg3, 12f).apply { gravity = Gravity.CENTER },
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))
        if (input != null) {
            col.addView(inputRow(input, Colors.YELLOW), LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(44)).apply { topMargin = dp(12) })
            return col
        }
        if (cells.isEmpty()) {
            col.addView(label("No tools yet — add some in the app under Island tools", pal.fg2, 13f, maxLines = 2).apply { gravity = Gravity.CENTER },
                LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(16) })
            return col
        }
        val cols = if (cells.size > 6) 4 else 3
        cells.chunked(cols).forEach { chunk ->
            val row = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL }
            chunk.forEach { c -> row.addView(toolButton(c) { host.tool(c.id) }.apply { setOnLongClickListener { host.toolLongPress(c.id); true } },
                LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)) }
            repeat(cols - chunk.size) { row.addView(View(ctx), LinearLayout.LayoutParams(0, 1, 1f)) }
            col.addView(row, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(10) })
        }
        if (pages > 1) {
            val dots = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER }
            repeat(pages) { i ->
                dots.addView(View(ctx).apply { background = circle(if (i == page) pal.fg else pal.fg3); alpha = if (i == page) 1f else 0.5f },
                    LinearLayout.LayoutParams(dp(7), dp(7)).apply { marginStart = dp(4); marginEnd = dp(4) })
            }
            col.addView(dots, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(12) })
        }
        return col
    }

    /** Mini inbox in the expanded island: latest conversations, then "Clear all" / "See all". */
    fun buildInbox(topPad: Int, entries: List<com.darkian.omnity.dynamicisland.core.inbox.InboxEntry>, unread: Int, locked: Boolean): View {
        val col = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(18), topPad, dp(18), dp(14))
        }
        col.addView(label(if (unread > 0) "Inbox · $unread unread" else "Inbox", pal.fg3, 12f).apply { gravity = Gravity.CENTER },
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))
        when {
            locked -> col.addView(label("Unlock to see your notifications", pal.fg2, 14f).apply { gravity = Gravity.CENTER },
                LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(14) })
            entries.isEmpty() -> col.addView(label("You're all caught up", pal.fg2, 14f).apply { gravity = Gravity.CENTER },
                LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(14) })
            else -> entries.forEach { e ->
                val row = LinearLayout(ctx).apply {
                    orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
                    setPadding(0, dp(7), 0, dp(7))
                    setOnClickListener { host.openInbox(e) }
                }
                val iv = ImageView(ctx).apply { setImageDrawable(com.darkian.omnity.dynamicisland.core.NotificationParser.appIcon(ctx, e.pkg)); clipRound(-1f) }
                row.addView(iv, LinearLayout.LayoutParams(dp(30), dp(30)))
                val texts = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
                texts.addView(label(e.title.ifBlank { e.app }, pal.fg, 14.5f, bold = !e.read))
                texts.addView(label(e.otp?.let { "OTP $it · ${e.text}" } ?: e.text, pal.fg2, 13f))
                row.addView(texts, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { marginStart = dp(12); marginEnd = dp(8) })
                row.addView(label(android.text.format.DateUtils.getRelativeTimeSpanString(e.posted, System.currentTimeMillis(),
                    android.text.format.DateUtils.MINUTE_IN_MILLIS, android.text.format.DateUtils.FORMAT_ABBREV_RELATIVE), pal.fg3, 11.5f))
                col.addView(row)
            }
        }
        val acts = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL }
        if (!locked && entries.isNotEmpty()) {
            acts.addView(actionButton(IslandAction("Clear all", style = ActionStyle.NORMAL, onClick = { host.inboxAction("clear") }), null),
                LinearLayout.LayoutParams(0, dp(40), 1f).apply { marginEnd = dp(8) })
        }
        acts.addView(actionButton(IslandAction("See all", onClick = { host.inboxAction("all") }), null), LinearLayout.LayoutParams(0, dp(40), 1f))
        col.addView(acts, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(10) })
        return col
    }

    /**
     * Touch and hold the circle: every running activity (up to [rows]), the one in the island
     * marked, "and N more" when the list is cut. Tap a row to switch to it and see its card.
     */
    fun buildStack(topPad: Int, rows: List<IslandActivity>, currentId: String?, total: Int): View {
        val col = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(18), topPad, dp(18), dp(14))
        }
        col.addView(label("$total Activities", pal.fg3, 12f).apply {
            gravity = Gravity.CENTER
            isAccessibilityHeading = true
        }, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))
        rows.forEach { a ->
            val hidden = host.hideContent(a)
            val row = LinearLayout(ctx).apply {
                orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
                minimumHeight = dp(48)
                setPadding(0, dp(6), 0, dp(6))
                setOnClickListener { host.stackPick(a.id) }
                contentDescription = buildString {
                    append(a.title)
                    if (!hidden && !a.text.isNullOrBlank()) append(". ").append(a.text)
                    if (a.id == currentId) append(". In the island")
                }
            }
            row.addView(leading(a, dp(30)), LinearLayout.LayoutParams(dp(30), dp(30)))
            val texts = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
            texts.addView(label(a.title, pal.fg, 14.5f, bold = true))
            val sub = if (hidden) "Unlock to see" else (a.text ?: a.compactText ?: "")
            if (sub.isNotBlank()) texts.addView(label(sub, pal.fg2, 13f))
            row.addView(texts, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { marginStart = dp(12); marginEnd = dp(8) })
            if (a.id == currentId) row.addView(View(ctx).apply { background = circle(a.accent) }, LinearLayout.LayoutParams(dp(8), dp(8)))
            col.addView(row)
        }
        if (total > rows.size) col.addView(label("and ${total - rows.size} more", pal.fg3, 12f).apply { gravity = Gravity.CENTER },
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(6) })
        return col
    }

    private fun toolButton(c: ToolCell, onClick: () -> Unit): View {
        val box = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_HORIZONTAL
            setOnClickListener { onClick() }
            contentDescription = c.label
        }
        val iv = ImageView(ctx).apply {
            setImageDrawable(c.icon)
            if (c.tint) setColorFilter(if (c.active) Color.BLACK else pal.fg)
            background = circle(if (c.active) Colors.YELLOW else pal.surface)
            val pad = if (c.tint) dp(14) else dp(10)
            setPadding(pad, pad, pad, pad)
        }
        box.addView(iv, LinearLayout.LayoutParams(dp(52), dp(52)))
        box.addView(label(c.label, pal.fg2, 11f), LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(6) })
        return box
    }

    // ------------------------------------------------------------------ helpers

    fun bubbleIcon(a: IslandActivity, size: Int): View = leading(a, size)

    /** Larger text in pop-ups (Settings → Look → Pop-ups, 2.4). Applies while [expanded] builds a card. */
    var expandedScale = 1f
    private var scale = 1f

    /** Build a pop-up's content with the pop-up text size. */
    fun expanded(build: ContentBinder.() -> View): View { scale = expandedScale; try { return build() } finally { scale = 1f } }

    // ------------------------------------------------------------------ info pill (2.4)

    /** One item each side of the camera when nothing is running (time, battery…). */
    fun bindIdle(l: com.darkian.omnity.dynamicisland.core.IdleInfo.Cell?, r: com.darkian.omnity.dynamicisland.core.IdleInfo.Cell?, left: FrameLayout, right: FrameLayout, size: Int) {
        left.removeAllViews(); right.removeAllViews()
        l?.let { left.addView(idleCell(it, size), FrameLayout.LayoutParams(FrameLayout.LayoutParams.WRAP_CONTENT, FrameLayout.LayoutParams.WRAP_CONTENT, Gravity.START or Gravity.CENTER_VERTICAL)) }
        r?.let { right.addView(idleCell(it, size), trailingParams()) }
    }

    private fun idleCell(c: com.darkian.omnity.dynamicisland.core.IdleInfo.Cell, size: Int): View {
        val color = when { c.warn -> Colors.RED; c.good -> Colors.GREEN; else -> pal.fg }
        val row = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO }
        c.icon?.let { ic ->
            // Omnity's own symbol_* icons where the set has the glyph;
            // alarm and wifi-off have no Omnity equivalent and keep upstream's.
            val res = when (ic) {
                com.darkian.omnity.dynamicisland.core.IdleInfo.Icon.BATTERY -> R.drawable.symbol_battery_full_rounded
                com.darkian.omnity.dynamicisland.core.IdleInfo.Icon.BOLT -> R.drawable.symbol_battery_charging_full_rounded
                com.darkian.omnity.dynamicisland.core.IdleInfo.Icon.ALARM -> R.drawable.di_ic_alarm
                com.darkian.omnity.dynamicisland.core.IdleInfo.Icon.BELL -> R.drawable.symbol_notifications_rounded
                com.darkian.omnity.dynamicisland.core.IdleInfo.Icon.WIFI -> R.drawable.symbol_wifi_rounded
                com.darkian.omnity.dynamicisland.core.IdleInfo.Icon.MOBILE -> R.drawable.symbol_network_cell_rounded
                com.darkian.omnity.dynamicisland.core.IdleInfo.Icon.OFFLINE -> R.drawable.di_ic_wifi_off
            }
            val s = (size * 0.62f).toInt()
            row.addView(ImageView(ctx).apply { setImageDrawable(ContextCompat.getDrawable(ctx, res)); setColorFilter(color) }, LinearLayout.LayoutParams(s, s))
        }
        if (c.text.isNotEmpty()) row.addView(label(c.text, color, 13f, bold = true).apply {
            if (c.icon != null) setPadding(dp(3), 0, 0, 0)
        })
        return row
    }

    private fun label(text: CharSequence, color: Int, sp: Float, bold: Boolean = false, maxLines: Int = 1) =
        TextView(ctx).apply {
            setTextSize(TypedValue.COMPLEX_UNIT_SP, (if (smbraille) sp * 0.62f else sp) * scale)
            if (bold) typeface = android.graphics.Typeface.DEFAULT_BOLD
            this.maxLines = if (smbraille) Int.MAX_VALUE else maxLines
            ellipsize = TextUtils.TruncateAt.END
            includeFontPadding = false
            setLineSpacing(0f, 1.05f)
            applyLabelText(this, text, color, sp, maxLines)
        }

    /**
     * Writes a label's text (plain, or Smbraille when the style is on). Tickers that refresh
     * a clock call this too, so a Smbraille chrono stays braille instead of flipping plain.
     * In Smbraille mode the source text is wrapped to the island's width and each source
     * line becomes two braille rows in toilet's metal bands (see [Smbraille.metalBand]);
     * at most [maxLines] source lines are kept.
     */
    private fun applyLabelText(tv: TextView, text: CharSequence, color: Int, sp: Float, maxLines: Int) {
        if (!smbraille) {
            tv.setTextColor(color)
            tv.text = text
            return
        }
        tv.typeface = android.graphics.Typeface.MONOSPACE
        val sourceLines = maxLines.coerceAtLeast(1)
        val out = SpannableStringBuilder()
        var first = true
        for (src in wrappedFor(text.toString(), sp, sourceLines)) {
            val rows = Smbraille.render(src)
            for ((y, row) in rows.withIndex()) {
                if (!first) out.append("\n")
                first = false
                val start = out.length
                out.append(row)
                for (x in row.indices) {
                    if (row[x] == ' ') continue
                    val band = Smbraille.metalBand(x, y)
                    out.setSpan(
                        ForegroundColorSpan(Smbraille.METAL_COLORS[band]),
                        start + x, start + x + 1, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE,
                    )
                }
            }
        }
        tv.text = out
    }

    /** Source lines that fit the island at [sp]: braille columns are wide, so wrap early. */
    private fun wrappedFor(text: String, sp: Float, maxSourceLines: Int): List<String> {
        val widthDp = ctx.resources.displayMetrics.widthPixels / ctx.resources.displayMetrics.density
        // Monospace braille at sp pt is ~0.58*sp dp per column; a glyph averages ~3 columns.
        val cols = ((widthDp - 84f) / (sp * 0.62f * 0.58f)).toInt().coerceIn(12, 64)
        val chars = (cols / 3).coerceAtLeast(4)
        return Smbraille.wrap(text, chars).take(maxSourceLines)
    }

    private fun Drawable.copy(): Drawable = constantState?.newDrawable()?.mutate() ?: this
}
