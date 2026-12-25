// Adapted from Dynamic Island for Android (https://github.com/ajitpal/dynamic-island-android),
// MIT © 2026 Ajit Kumar Pal. See THIRD_PARTY_NOTICES.md.
package com.darkian.omnity.dynamicisland.ui

import android.content.Context
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Shader
import android.graphics.Typeface
import android.graphics.drawable.Drawable
import android.media.session.MediaController
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import com.darkian.omnity.dynamicisland.core.IslandAction
import com.darkian.omnity.dynamicisland.core.IslandActivity
import com.darkian.omnity.dynamicisland.core.ActionStyle
import com.darkian.omnity.dynamicisland.core.chronoText

/**
 * How an island activity is drawn. A presenter is presentation only: it receives the
 * shared [IslandActivity] the producers published and binds views for the pill's compact
 * and expanded shapes. Swapping styles (Settings › Dynamic Island › Style) swaps the
 * presenter; it never touches activity state or what the buttons do.
 */
interface IslandPresenter {
    fun bindCompact(host: FrameLayout, activity: IslandActivity, camGapPx: Int)
    fun bindExpanded(host: FrameLayout, activity: IslandActivity)

    /** Called twice a second while the pill shows [activity], for clocks. */
    fun onTick(activity: IslandActivity) {}

    /** Drops view references (host is about to be cleared). */
    fun reset() {}
}

/** Artwork, else the app's icon, else a letter tile: the picture at the pill's left. */
internal fun artworkView(ctx: Context, activity: IslandActivity, sizePx: Int, radiusPx: Float): ImageView {
    val v = ImageView(ctx).apply {
        layoutParams = LinearLayout.LayoutParams(sizePx, sizePx)
        scaleType = ImageView.ScaleType.CENTER_CROP
        clipRound(radiusPx)
    }
    val art = activity.image
    when {
        art != null -> v.setImageBitmap(art)
        activity.icon != null -> {
            val d: Drawable = activity.icon.mutate()
            if (activity.tintIcon) d.setTint(activity.accent)
            v.setImageDrawable(d)
            v.scaleType = ImageView.ScaleType.CENTER_INSIDE
            v.setPadding(sizePx / 5, sizePx / 5, sizePx / 5, sizePx / 5)
        }
        else -> v.setImageBitmap(letterAvatar(activity.title, activity.accent, sizePx.coerceAtLeast(48)))
    }
    return v
}

internal fun fireAction(ctx: Context, action: IslandAction) {
    try {
        action.intent?.send()
    } catch (e: Exception) {
        try {
            action.intent?.send(ctx, 0, null)
        } catch (_: Exception) {
        }
    }
}

/** Play/pause/skip for a media activity, through its session's transport controls. */
internal fun mediaTransport(media: MediaController?, playing: Boolean, what: String) {
    val tc = media?.transportControls ?: return
    try {
        when (what) {
            "prev" -> tc.skipToPrevious()
            "next" -> tc.skipToNext()
            else -> if (playing) tc.pause() else tc.play()
        }
    } catch (_: Exception) {
    }
}

/** The quick-reply row, when an action takes typed input. Shared by both styles. */
internal fun replyRow(ctx: Context, activity: IslandActivity): View? {
    val action = activity.actions.firstOrNull { it.onInput != null } ?: return null
    val row = LinearLayout(ctx).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
    }
    val input = EditText(ctx).apply {
        hint = "Reply…"
        setHintTextColor(0xFF8E8E93.toInt())
        setTextColor(Color.WHITE)
        textSize = 14f
        maxLines = 3
        background = roundedRect(0xFF2C2C2E.toInt(), ctx.dp(14).toFloat())
        setPadding(ctx.dp(12), ctx.dp(8), ctx.dp(12), ctx.dp(8))
    }
    val send = TextView(ctx).apply {
        text = "Send"
        setTextColor(Color.WHITE)
        textSize = 14f
        typeface = Typeface.DEFAULT_BOLD
        gravity = Gravity.CENTER
        background = roundedRect(activity.accent, ctx.dp(14).toFloat())
        setPadding(ctx.dp(14), ctx.dp(8), ctx.dp(14), ctx.dp(8))
        setOnClickListener {
            val txt = input.text?.toString().orEmpty()
            if (txt.isNotBlank()) action.onInput?.invoke(txt)
            input.text?.clear()
        }
    }
    row.addView(input, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
        marginEnd = ctx.dp(8)
    })
    row.addView(send)
    return row
}

internal fun plainText(
    ctx: Context,
    text: CharSequence?,
    sizeSp: Float,
    color: Int,
    bold: Boolean = false,
    maxLines: Int = Int.MAX_VALUE,
): TextView = TextView(ctx).apply {
    this.text = text
    textSize = sizeSp
    setTextColor(color)
    if (bold) typeface = Typeface.DEFAULT_BOLD
    setMaxLines(maxLines)
    ellipsize = TextUtils.TruncateAt.END
    includeFontPadding = false
}

/**
 * The upstream pill, as Dynamic Island for Android draws it: a black pill around the
 * camera hole, artwork on the left of the hole and the live detail (animated bars,
 * clock, progress) on the right; expanded, a card with transport controls and the
 * notification's own action buttons.
 */
class DefaultIslandPresenter : IslandPresenter {

    private var chronoView: TextView? = null

    override fun reset() {
        chronoView = null
    }

    override fun onTick(activity: IslandActivity) {
        if (activity.chronoBase != 0L) chronoView?.text = chronoText(activity)
    }

    override fun bindCompact(host: FrameLayout, activity: IslandActivity, camGapPx: Int) {
        val ctx = host.context
        val row = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(ctx.dp(9), 0, ctx.dp(9), 0)
        }
        val side = ctx.dp(28)
        row.addView(artworkView(ctx, activity, side, -1f))
        row.addView(View(ctx).apply { layoutParams = LinearLayout.LayoutParams(camGapPx, 1) })
        val right = FrameLayout(ctx)
        when {
            activity.media != null -> {
                val eq = EqualizerView(ctx).apply {
                    color = activity.accent
                    playing = activity.isPlaying
                    layoutParams = FrameLayout.LayoutParams(ctx.dp(26), ctx.dp(16))
                }
                right.addView(eq, FrameLayout.LayoutParams(ctx.dp(26), ctx.dp(16), Gravity.CENTER))
            }
            activity.chronoBase != 0L -> {
                chronoView = plainText(ctx, chronoText(activity), 13f, Color.WHITE, bold = true)
                right.addView(chronoView, FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.WRAP_CONTENT, FrameLayout.LayoutParams.WRAP_CONTENT, Gravity.CENTER,
                ))
            }
            activity.progress >= 0f -> {
                val pct = plainText(ctx, "${(activity.progress * 100).toInt()}%", 13f, activity.accent, bold = true)
                right.addView(pct, FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.WRAP_CONTENT, FrameLayout.LayoutParams.WRAP_CONTENT, Gravity.CENTER,
                ))
            }
            else -> {
                val label = plainText(ctx, activity.compactText ?: activity.title, 12f, Color.WHITE, maxLines = 1)
                right.addView(label, FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.WRAP_CONTENT, FrameLayout.LayoutParams.WRAP_CONTENT, Gravity.CENTER,
                ))
            }
        }
        row.addView(right, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        host.addView(row, FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT,
        ))
    }

    override fun bindExpanded(host: FrameLayout, activity: IslandActivity) {
        val ctx = host.context
        val col = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(ctx.dp(16), ctx.dp(14), ctx.dp(16), ctx.dp(14))
        }
        val head = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        head.addView(artworkView(ctx, activity, ctx.dp(54), ctx.dp(12).toFloat()).apply {
            layoutParams = LinearLayout.LayoutParams(ctx.dp(54), ctx.dp(54)).apply { marginEnd = ctx.dp(12) }
        })
        val texts = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
        texts.addView(plainText(ctx, activity.title, 16f, Color.WHITE, bold = true, maxLines = 2))
        activity.text?.takeIf { it.isNotBlank() }?.let {
            texts.addView(plainText(ctx, it, 13f, 0xFFAEAEB2.toInt(), maxLines = 3))
        }
        activity.appLabel?.takeIf { activity.media != null }?.let {
            texts.addView(plainText(ctx, it, 11f, 0xFF8E8E93.toInt(), maxLines = 1))
        }
        head.addView(texts, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        if (activity.chronoBase != 0L) {
            val chrono = plainText(ctx, chronoText(activity), 17f, activity.accent, bold = true, maxLines = 1)
            chronoView = chrono
            head.addView(chrono.apply {
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT,
                ).apply { marginStart = ctx.dp(10) }
            })
        }
        col.addView(head)

        if (activity.progress >= 0f || activity.indeterminate) {
            val bar = LineProgress(ctx).apply {
                color = activity.accent
                progress = activity.progress
            }
            col.addView(bar, LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, ctx.dp(5),
            ).apply { topMargin = ctx.dp(12) })
        }

        if (activity.media != null) {
            val transport = LinearLayout(ctx).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER
            }
            fun button(res: Int, what: String, big: Boolean): ImageView {
                val size = if (big) ctx.dp(46) else ctx.dp(34)
                return ImageView(ctx).apply {
                    setImageDrawable(ctx.getDrawable(res)?.mutate()?.apply { setTint(Color.WHITE) })
                    scaleType = ImageView.ScaleType.CENTER_INSIDE
                    setPadding(size / 4, size / 4, size / 4, size / 4)
                    if (big) background = circle(activity.accent)
                    layoutParams = LinearLayout.LayoutParams(size, size).apply {
                        marginStart = ctx.dp(14); marginEnd = ctx.dp(14)
                    }
                    setOnClickListener { mediaTransport(activity.media, activity.isPlaying, what) }
                }
            }
            transport.addView(button(android.R.drawable.ic_media_previous, "prev", false))
            transport.addView(
                button(
                    if (activity.isPlaying) android.R.drawable.ic_media_pause else android.R.drawable.ic_media_play,
                    "toggle", true,
                ),
            )
            transport.addView(button(android.R.drawable.ic_media_next, "next", false))
            col.addView(transport, LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply { topMargin = ctx.dp(10) })
        }

        replyRow(ctx, activity)?.let { row ->
            col.addView(row, LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply { topMargin = ctx.dp(12) })
        }

        val chips = activity.actions.filter { it.onInput == null }
        if (chips.isNotEmpty()) {
            val row = LinearLayout(ctx).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER
            }
            chips.take(3).forEach { action ->
                val bg = when (action.style) {
                    ActionStyle.POSITIVE -> 0xFF34C759.toInt()
                    ActionStyle.NEGATIVE -> 0xFFFF453A.toInt()
                    ActionStyle.NORMAL -> 0xFF2C2C2E.toInt()
                }
                val chip = plainText(ctx, action.title, 13f, Color.WHITE, bold = true, maxLines = 1).apply {
                    gravity = Gravity.CENTER
                    background = roundedRect(bg, ctx.dp(16).toFloat())
                    setPadding(ctx.dp(16), ctx.dp(8), ctx.dp(16), ctx.dp(8))
                    setOnClickListener { fireAction(ctx, action) }
                }
                row.addView(chip, LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT,
                ).apply { marginStart = ctx.dp(6); marginEnd = ctx.dp(6) })
            }
            col.addView(row, LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply { topMargin = ctx.dp(12) })
        }

        host.addView(col, FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.WRAP_CONTENT,
        ))
    }
}

/**
 * The Smbraille style: the same activities, drawn as braille-dot text with metal
 * colours, the way `toilet -f smbraille -F metal` renders a word. Titles, clocks and
 * progress become dot blocks (see [BrailleEncoder]); transport and action labels are
 * metallic-gradient glyphs. No `toilet` at runtime — the effect is native views.
 */
class SmbrailleIslandPresenter : IslandPresenter {

    private var chronoView: TextView? = null

    override fun reset() {
        chronoView = null
    }

    override fun onTick(activity: IslandActivity) {
        if (activity.chronoBase != 0L) {
            chronoView?.text = BrailleEncoder.encode(chronoText(activity)).joinToString("\n")
        }
    }

    /** Silver into gold into copper, the metal a `toilet -F metal` line cycles through. */
    private fun metallic(view: TextView) {
        view.post {
            val h = if (view.height > 0) view.height.toFloat() else view.context.dp(48).toFloat()
            view.paint.shader = LinearGradient(
                0f, 0f, 0f, h,
                intArrayOf(
                    0xFFF4F4F6.toInt(), 0xFFD9B45B.toInt(), 0xFFB08D57.toInt(), 0xFFE8E8EC.toInt(),
                ),
                null, Shader.TileMode.CLAMP,
            )
            view.invalidate()
        }
    }

    private fun braille(
        ctx: Context,
        text: CharSequence?,
        sizeSp: Float,
        maxLines: Int = 4,
    ): TextView {
        val tv = plainText(ctx, null, sizeSp, Color.WHITE, bold = true, maxLines = maxLines).apply {
            typeface = Typeface.MONOSPACE
            includeFontPadding = false
            this.text = BrailleEncoder.encode(text ?: "").joinToString("\n")
        }
        metallic(tv)
        return tv
    }

    private fun brailleLines(
        ctx: Context,
        text: CharSequence?,
        sizeSp: Float,
        maxChars: Int,
    ): TextView {
        val wrapped = BrailleEncoder.wrap(text ?: "", maxChars).joinToString("\n")
        val tv = plainText(ctx, null, sizeSp, Color.WHITE, bold = true).apply {
            typeface = Typeface.MONOSPACE
            includeFontPadding = false
            this.text = BrailleEncoder.encode(wrapped).joinToString("\n")
        }
        metallic(tv)
        return tv
    }

    override fun bindCompact(host: FrameLayout, activity: IslandActivity, camGapPx: Int) {
        val ctx = host.context
        val row = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(ctx.dp(10), 0, ctx.dp(10), 0)
        }
        val word = (activity.compactText ?: activity.title).toString()
            .trim().split(Regex("\\s+")).firstOrNull().orEmpty().take(6)
        val left = braille(ctx, word.ifBlank { activity.title }, 13f, maxLines = 2)
        row.addView(left)
        row.addView(View(ctx).apply { layoutParams = LinearLayout.LayoutParams(camGapPx, 1) })
        val rightText: TextView = when {
            activity.media != null -> plainText(
                ctx, BrailleEncoder.progressBar(if (activity.isPlaying) 0.85f else 0.3f, 4), 15f, Color.WHITE,
            ).apply { typeface = Typeface.MONOSPACE }
            activity.chronoBase != 0L -> {
                chronoView = braille(ctx, chronoText(activity), 13f)
                chronoView!!
            }
            activity.progress >= 0f -> plainText(
                ctx, BrailleEncoder.progressBar(activity.progress, 6), 15f, Color.WHITE,
            ).apply { typeface = Typeface.MONOSPACE }
            else -> braille(ctx, activity.compactText ?: activity.title, 13f, maxLines = 2)
        }
        metallic(rightText)
        val right = FrameLayout(ctx)
        right.addView(rightText, FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.WRAP_CONTENT, FrameLayout.LayoutParams.WRAP_CONTENT, Gravity.CENTER,
        ))
        row.addView(right, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        host.addView(row, FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT,
        ))
    }

    override fun bindExpanded(host: FrameLayout, activity: IslandActivity) {
        val ctx = host.context
        val col = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(ctx.dp(18), ctx.dp(14), ctx.dp(18), ctx.dp(14))
        }
        col.addView(brailleLines(ctx, activity.title, 17f, maxChars = 11))
        activity.text?.takeIf { it.isNotBlank() }?.let {
            col.addView(brailleLines(ctx, it, 12f, maxChars = 15).apply {
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT,
                ).apply { topMargin = ctx.dp(6) }
            })
        }
        if (activity.chronoBase != 0L) {
            chronoView = braille(ctx, chronoText(activity), 20f)
            col.addView(chronoView!!.apply {
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT,
                ).apply { topMargin = ctx.dp(8) }
            })
        }
        if (activity.progress >= 0f || activity.indeterminate) {
            val bar = plainText(
                ctx, BrailleEncoder.progressBar(if (activity.progress >= 0f) activity.progress else 0.4f, 16),
                16f, Color.WHITE, maxLines = 1,
            ).apply { typeface = Typeface.MONOSPACE }
            metallic(bar)
            col.addView(bar.apply {
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT,
                ).apply { topMargin = ctx.dp(10) }
            })
        }
        if (activity.media != null) {
            val transport = LinearLayout(ctx).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER
            }
            fun glyph(label: String, what: String): TextView {
                val tv = plainText(ctx, label, 20f, Color.WHITE, bold = true, maxLines = 1).apply {
                    gravity = Gravity.CENTER
                    setPadding(ctx.dp(14), ctx.dp(6), ctx.dp(14), ctx.dp(6))
                    layoutParams = LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT,
                    ).apply { marginStart = ctx.dp(6); marginEnd = ctx.dp(6) }
                    setOnClickListener { mediaTransport(activity.media, activity.isPlaying, what) }
                }
                metallic(tv)
                return tv
            }
            transport.addView(glyph("◀◀", "prev"))
            transport.addView(glyph(if (activity.isPlaying) "❚❚" else "▶", "toggle"))
            transport.addView(glyph("▶▶", "next"))
            col.addView(transport, LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply { topMargin = ctx.dp(10) })
        }
        replyRow(ctx, activity)?.let { row ->
            col.addView(row, LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply { topMargin = ctx.dp(12) })
        }
        val chips = activity.actions.filter { it.onInput == null }
        if (chips.isNotEmpty()) {
            val row = LinearLayout(ctx).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER
            }
            chips.take(3).forEach { action ->
                val tv = plainText(ctx, action.title, 14f, Color.WHITE, bold = true, maxLines = 1).apply {
                    gravity = Gravity.CENTER
                    setPadding(ctx.dp(14), ctx.dp(8), ctx.dp(14), ctx.dp(8))
                    layoutParams = LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT,
                    ).apply { marginStart = ctx.dp(6); marginEnd = ctx.dp(6) }
                    setOnClickListener { fireAction(ctx, action) }
                }
                metallic(tv)
                row.addView(tv)
            }
            col.addView(row, LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply { topMargin = ctx.dp(12) })
        }
        host.addView(col, FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.WRAP_CONTENT,
        ))
    }
}

/** The presenter for [style]: presentation only, created fresh when the style changes. */
fun islandPresenter(style: com.darkian.omnity.data.settings.DynamicIslandStyle): IslandPresenter =
    when (style) {
        com.darkian.omnity.data.settings.DynamicIslandStyle.DEFAULT -> DefaultIslandPresenter()
        com.darkian.omnity.data.settings.DynamicIslandStyle.SMBRAILLE -> SmbrailleIslandPresenter()
    }
