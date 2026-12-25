// Adapted from Dynamic Island for Android (https://github.com/ajitpal/dynamic-island-android),
// MIT © 2026 Ajit Kumar Pal. See THIRD_PARTY_NOTICES.md.
package com.darkian.omnity.dynamicisland.ui

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.hardware.display.DisplayManager
import android.os.Handler
import android.os.Looper
import android.view.Display
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.FrameLayout
import com.darkian.omnity.data.settings.DynamicIslandStyle
import com.darkian.omnity.dynamicisland.core.IslandActivity
import com.darkian.omnity.dynamicisland.core.IslandRepository
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * The island itself: a black pill drawn around the punch-hole camera that morphs between
 * COMPACT (artwork left of the camera, live detail right of it) and EXPANDED (a card with
 * controls). It lives in a single `TYPE_ACCESSIBILITY_OVERLAY` window, sized to what it
 * shows, so it draws above the status bar and lock screen without "display over other
 * apps" and never blocks touches outside the pill.
 *
 * Trimmed from upstream's two-window version (which also carried the inbox, tools and
 * module panels): one window, tap to expand, long-press or swipe up to shrink back,
 * tap expanded to open the activity's app. The style only changes how the presenter
 * draws the activity; geometry, gestures and state are shared.
 */
class IslandOverlay(
    base: Context,
    private val styleProvider: () -> DynamicIslandStyle,
) {
    enum class Mode { COMPACT, EXPANDED }

    private data class Geo(
        val screenW: Int, val screenH: Int, val cx: Int, val top: Int,
        val camGap: Int, val compactH: Int, val compactW: Int, val expandedW: Int,
    )

    private val ctx: Context = base
    private val wm = base.getSystemService(WindowManager::class.java)
    private val handler = Handler(Looper.getMainLooper())

    private val pillBg = GradientDrawable().apply { setColor(Color.BLACK) }
    private val host = FrameLayout(ctx)
    private val pill = FrameLayout(ctx).apply {
        background = pillBg
        clipToOutline = true
        contentDescription = "Dynamic Island"
        isFocusable = false
        addView(host, FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT,
        ))
    }

    private val params = WindowManager.LayoutParams(
        1, 1,
        WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
        WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
            WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS or
            WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED,
        PixelFormat.TRANSLUCENT,
    ).apply {
        gravity = Gravity.TOP or Gravity.START
        layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
        title = "OmnityDynamicIsland"
        softInputMode = WindowManager.LayoutParams.SOFT_INPUT_ADJUST_NOTHING
    }

    private var geo: Geo? = null
    private var presenterStyle: DynamicIslandStyle = styleProvider()
    private var presenter: IslandPresenter = islandPresenter(presenterStyle)
    private var mode = Mode.COMPACT
    private var expandedId: String? = null
    private var attached = false
    private var lastSig = ""
    private var primary: IslandActivity? = null
    private var foregroundPkg: String? = null

    private var curW = 0
    private var curH = 0
    private var curR = 0f
    private var curX = 0
    private var curY = 0
    private var animator: ValueAnimator? = null

    private val collapseRunnable = Runnable { collapse() }
    private val tickRunnable = object : Runnable {
        override fun run() {
            primary?.takeIf { it.chronoBase != 0L }?.let { presenter.onTick(it) }
            if (attached) handler.postDelayed(this, 500)
        }
    }

    // ---- gestures -------------------------------------------------------

    private var downX = 0f
    private var downY = 0f
    private var downAt = 0L
    private var swipedUp = false
    private val longPressRunnable = Runnable {
        if (mode == Mode.COMPACT) expand(primary?.id) else collapse()
    }

    private val touchListener = View.OnTouchListener { _, ev ->
        when (ev.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downX = ev.rawX; downY = ev.rawY; downAt = System.currentTimeMillis()
                swipedUp = false
                handler.postDelayed(longPressRunnable, 550)
                false
            }
            MotionEvent.ACTION_MOVE -> {
                if (ev.rawY - downY < -ctx.dp(36) && !swipedUp) {
                    swipedUp = true
                    handler.removeCallbacks(longPressRunnable)
                    collapse()
                }
                false
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                handler.removeCallbacks(longPressRunnable)
                val quick = System.currentTimeMillis() - downAt < 400
                val still = abs(ev.rawX - downX) < ctx.dp(14) && abs(ev.rawY - downY) < ctx.dp(14)
                if (ev.actionMasked == MotionEvent.ACTION_UP && quick && still && !swipedUp) {
                    onTap()
                }
                false
            }
            else -> false
        }
    }

    private fun onTap() {
        when (mode) {
            Mode.COMPACT -> expand(primary?.id)
            Mode.EXPANDED -> {
                val act = primary
                val opened = try {
                    act?.contentIntent?.send()
                    act?.contentIntent != null
                } catch (e: Exception) {
                    false
                }
                if (!opened) collapse()
            }
        }
    }

    // ---- lifecycle ------------------------------------------------------

    fun attach() {
        pill.setOnTouchListener(touchListener)
        refresh()
    }

    fun detach() {
        animator?.cancel(); animator = null
        handler.removeCallbacks(collapseRunnable)
        handler.removeCallbacks(longPressRunnable)
        handler.removeCallbacks(tickRunnable)
        presenter.reset()
        if (attached) {
            try { wm.removeView(pill) } catch (_: Exception) {}
            attached = false
        }
        lastSig = ""
        primary = null
    }

    /** The island was switched on or its style changed (also on rotation). */
    fun onSettingsChanged() {
        geo = null
        lastSig = ""
        refresh()
    }

    fun setForeground(pkg: String?) {
        foregroundPkg = pkg
        refresh()
    }

    fun onPeek(id: String) {
        val act = IslandRepository.get(id) ?: return
        expand(id)
        handler.removeCallbacks(collapseRunnable)
        if (act.peekMs > 0) handler.postDelayed(collapseRunnable, act.peekMs)
    }

    private fun expand(id: String?) {
        if (id == null) return
        mode = Mode.EXPANDED
        expandedId = id
        handler.removeCallbacks(collapseRunnable)
        lastSig = ""
        refresh()
    }

    private fun collapse() {
        if (mode == Mode.COMPACT && expandedId == null) return
        mode = Mode.COMPACT
        expandedId = null
        handler.removeCallbacks(collapseRunnable)
        lastSig = ""
        refresh()
    }

    // ---- geometry -------------------------------------------------------

    private fun statusBarHeight(): Int {
        val id = ctx.resources.getIdentifier("status_bar_height", "dimen", "android")
        return if (id > 0) ctx.resources.getDimensionPixelSize(id) else ctx.dp(24)
    }

    /**
     * Where the camera hole is, so the pill wraps it. Adapted from upstream's geometry:
     * the cutout nearest the top-centre, sanity-checked against OEMs that pad the
     * cutout rect to the full status-bar height. No cutout: top-centre, sized from the
     * status bar.
     */
    private fun computeGeo(): Geo {
        val bounds = wm.maximumWindowMetrics.bounds
        val sw = bounds.width(); val sh = bounds.height()
        val sbH = statusBarHeight()
        val display = ctx.getSystemService(DisplayManager::class.java)?.getDisplay(Display.DEFAULT_DISPLAY)
        val cut = try {
            display?.cutout?.boundingRects
                ?.filter { it.top < sbH && it.width() in 1 until sw / 4 && it.height() in 1..sbH * 2 }
                ?.minByOrNull { abs(it.centerX() - sw / 2) }
        } catch (e: Exception) {
            null
        }
        val maxCam = (sbH * 0.6f).roundToInt()
        val camD = (cut?.let { minOf(it.width(), it.height()) }?.takeIf { it >= ctx.dp(5) } ?: (sbH * 0.5f).roundToInt())
            .coerceAtMost(maxCam)
        val cx = cut?.centerX() ?: (sw / 2)
        val camCy = if (cut != null && cut.height() <= cut.width() * 1.3f) cut.centerY() else (cut?.let { it.top + camD / 2 } ?: (sbH / 2))
        val compactH = (camD + ctx.dp(12)).coerceIn(ctx.dp(30), (sbH * 1.35f).roundToInt().coerceAtLeast(ctx.dp(30)))
        val camGap = camD + ctx.dp(10)
        // Room for a left view, the camera gap and a right view; the braille style's
        // text is wider, and geometry is presentation, so it gets the wider pill.
        val compactW = max(camGap + ctx.dp(96), compactH * 3).let {
            if (presenterStyle == DynamicIslandStyle.SMBRAILLE) max(it, ctx.dp(196)) else it
        }
        val top = max(0, camCy - compactH / 2)
        return Geo(sw, sh, cx, top, camGap, compactH, compactW, sw - ctx.dp(16))
    }

    // ---- state machine ----------------------------------------------------

    fun refresh() {
        val style = styleProvider()
        if (style != presenterStyle) {
            presenterStyle = style
            presenter.reset()
            presenter = islandPresenter(style)
            lastSig = ""
        }
        val g = geo ?: computeGeo().also { geo = it }
        val now = System.currentTimeMillis()
        val visible = IslandRepository.activities.value.values
            .filter { (it.expiresAt == 0L || it.expiresAt > now) && it.packageName != foregroundPkg }
            .sortedWith(compareByDescending<IslandActivity> { it.priority }.thenByDescending { it.updatedAt })
        val act = visible.firstOrNull()
        primary = act
        if (act == null) {
            hide()
            return
        }
        val expanded = mode == Mode.EXPANDED && (expandedId == null || expandedId == act.id)
        val sig = "${act.id}|${act.contentHash}|${if (expanded) "x" else "c"}|$presenterStyle"
        val targetW: Int
        val targetH: Int
        if (sig != lastSig) {
            lastSig = sig
            presenter.reset()
            host.removeAllViews()
            if (expanded) {
                presenter.bindExpanded(host, act)
                val wSpec = View.MeasureSpec.makeMeasureSpec(g.expandedW, View.MeasureSpec.EXACTLY)
                val hSpec = View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED)
                host.measure(wSpec, hSpec)
                targetW = g.expandedW
                targetH = host.measuredHeight.coerceIn(g.compactH, (g.screenH * 0.65).toInt())
            } else {
                presenter.bindCompact(host, act, g.camGap)
                targetW = g.compactW
                targetH = g.compactH
            }
        } else {
            targetW = if (expanded) g.expandedW else g.compactW
            targetH = if (expanded) curH.coerceAtLeast(g.compactH) else g.compactH
        }
        val targetX = (g.cx - targetW / 2).coerceIn(ctx.dp(4), max(ctx.dp(4), g.screenW - targetW - ctx.dp(4)))
        val targetY = g.top
        val targetR = if (expanded) ctx.dp(28).toFloat() else targetH / 2f
        show(targetW, targetH, targetX, targetY, targetR)
    }

    private fun hide() {
        if (!attached) return
        animator?.cancel(); animator = null
        handler.removeCallbacks(collapseRunnable)
        handler.removeCallbacks(tickRunnable)
        try { wm.removeView(pill) } catch (_: Exception) {}
        attached = false
        lastSig = ""
    }

    private fun show(w: Int, h: Int, x: Int, y: Int, r: Float) {
        if (!attached) {
            try {
                wm.addView(pill, params)
                attached = true
                curW = w; curH = h; curR = r; curX = x; curY = y
                applyLayout(w, h, x, y, r)
                handler.removeCallbacks(tickRunnable)
                handler.postDelayed(tickRunnable, 500)
                return
            } catch (e: Exception) {
                return
            }
        }
        if (w == curW && h == curH && x == curX && y == curY && r == curR) return
        animator?.cancel()
        val fromW = curW; val fromH = curH; val fromX = curX; val fromY = curY; val fromR = curR
        animator = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 240
            addUpdateListener {
                val t = it.animatedValue as Float
                val ease = 1 - (1 - t) * (1 - t)
                val nw = (fromW + (w - fromW) * ease).roundToInt().coerceAtLeast(1)
                val nh = (fromH + (h - fromH) * ease).roundToInt().coerceAtLeast(1)
                applyLayout(
                    nw, nh,
                    (fromX + (x - fromX) * ease).roundToInt(),
                    (fromY + (y - fromY) * ease).roundToInt(),
                    fromR + (r - fromR) * ease,
                )
            }
            start()
        }
        curW = w; curH = h; curX = x; curY = y; curR = r
    }

    private fun applyLayout(w: Int, h: Int, x: Int, y: Int, r: Float) {
        curW = w; curH = h; curX = x; curY = y; curR = r
        pillBg.cornerRadius = r
        if (pill.parent == null) return
        try {
            params.width = w; params.height = h; params.x = x; params.y = y
            wm.updateViewLayout(pill, params)
        } catch (_: Exception) {
        }
        pill.pivotX = 0f; pill.pivotY = 0f
    }
}
