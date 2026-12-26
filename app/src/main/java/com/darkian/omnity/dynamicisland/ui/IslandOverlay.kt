// Adapted from Dynamic Island for Android (https://github.com/ajitpal/dynamic-island-android),
// MIT © 2026 Ajit Kumar Pal. See THIRD_PARTY_NOTICES.md.
package com.darkian.omnity.dynamicisland.ui

import android.accessibilityservice.AccessibilityService
import android.animation.ValueAnimator
import android.app.NotificationManager
import android.content.ClipData
import android.content.ClipboardManager
import android.media.AudioManager
import android.provider.Settings
import android.view.KeyEvent
import androidx.core.content.ContextCompat
import com.darkian.omnity.dynamicisland.core.Colors
import com.darkian.omnity.dynamicisland.core.NotificationParser
import com.darkian.omnity.dynamicisland.core.inbox.InboxEntry
import com.darkian.omnity.dynamicisland.core.inbox.InboxStore
import com.darkian.omnity.dynamicisland.core.tools.ToolCatalog
import com.darkian.omnity.dynamicisland.core.tools.ToolLayout
import android.app.ActivityOptions
import android.app.KeyguardManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.hardware.display.DisplayManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.view.ContextThemeWrapper
import android.view.Display
import android.view.GestureDetector
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.WindowInsets
import android.view.WindowManager
import android.view.inputmethod.InputMethodManager
import android.widget.FrameLayout
import android.widget.LinearLayout
import androidx.core.animation.doOnEnd
import androidx.core.view.isVisible
import com.darkian.omnity.R
import com.darkian.omnity.dynamicisland.core.IslandAction
import com.darkian.omnity.dynamicisland.core.IslandDebug
import com.darkian.omnity.dynamicisland.core.IslandActivity
import com.darkian.omnity.dynamicisland.core.IslandRepository
import com.darkian.omnity.dynamicisland.core.IslandTools
import com.darkian.omnity.dynamicisland.core.Kind
import com.darkian.omnity.dynamicisland.core.Prefs
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * The island itself: a black pill drawn around the punch-hole camera that morphs between
 * IDLE (just the pill), COMPACT (icon left of the camera, info right of it) and EXPANDED
 * (a full card with controls). Lives in a TYPE_ACCESSIBILITY_OVERLAY window, so it draws
 * above the status bar, the lock screen and full-screen apps without "draw over apps".
 */
class IslandOverlay(
    base: Context,
    private val prefs: Prefs,
    /** Runs an AccessibilityService global action (screenshot, lock, recents…). */
    private val globalAction: (Int) -> Boolean,
) : ContentBinder.Host {

    enum class Mode { HIDDEN, IDLE, COMPACT, EXPANDED }

    private data class Geo(
        val screenW: Int, val screenH: Int, val cx: Int, val top: Int,
        val idleW: Int, val idleH: Int, val camGap: Int, val expandedW: Int,
        /** Height of the compact pill; the idle pill is just the camera hole. */
        val compactH: Int, val compactW: Int,
    )

    companion object {
        const val TOOLS_ID = "__tools"
        const val DIGEST_ID = "sys:digest"
        const val REPLY_LABEL = "Suggest replies"
        const val INBOX_ID = "__inbox"
        /** Long-press the circle: every running activity in a list. */
        const val STACK_ID = "__stack"
        fun isPanel(id: String?) = id == TOOLS_ID || id == INBOX_ID || id == STACK_ID
    }

    private val ctx: Context = ContextThemeWrapper(base, R.style.DynamicIslandOverlay)
    private val wm = base.getSystemService(WindowManager::class.java)
    private val handler = Handler(Looper.getMainLooper())
    private val binder = ContentBinder(ctx, this)
    private fun dp(v: Int) = ctx.dp(v)
    private fun dp(v: Float) = ctx.dp(v)

    // ---- views
    private val root = LinearLayout(ctx).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
        clipChildren = false; clipToPadding = false
    }
    private val leftSpacer = View(ctx)
    private val pillBg = GradientDrawable().apply { setColor(Color.BLACK) }
    private val pill = FrameLayout(ctx).apply {
        background = pillBg
        clipToOutline = true
        contentDescription = "Dynamic Island"
    }
    private val compactRow = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
    private val compactLeft = FrameLayout(ctx)
    private val compactGap = View(ctx)
    private val compactRight = FrameLayout(ctx)
    private val expandedHost = FrameLayout(ctx)
    private val privacyDot = View(ctx)
    /** The small circle beside the island (second activity), with a "+N" badge when more are running. */
    private val bubble = FrameLayout(ctx).apply { clipChildren = false; clipToPadding = false; isLongClickable = true }
    private val bubbleCircle = FrameLayout(ctx).apply { background = circle(Color.BLACK); clipToOutline = true }
    private val bubbleBadge = android.widget.TextView(ctx).apply {
        setTextColor(Color.WHITE); textSize = 9.5f; typeface = android.graphics.Typeface.DEFAULT_BOLD
        gravity = Gravity.CENTER; includeFontPadding = false
        background = GradientDrawable().apply { setColor(0xFF0A84FF.toInt()); cornerRadius = 999f; setStroke(dp(1.5f), Color.BLACK) }
        importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        isVisible = false
    }

    /**
     * The island is drawn in one window and touched through another (issues #3 and #5).
     *
     * The drawing window never moves sideways: it is centred on the camera and only its height changes,
     * from the top. Android applies a window's new position before the island has redrawn at the new size,
     * so when one window was moved and resized on every expand and collapse, the old picture showed for a
     * frame in the wrong place: the island jumped sideways and back ("shiver", flicker). It takes no touches,
     * so the wide window doesn't block the status bar around the island.
     *
     * The touch window is invisible and covers exactly what the island shows (as the single window did);
     * it hands every touch and hover (TalkBack) to the drawing window's views.
     */
    private val params = WindowManager.LayoutParams(
        1, 1,
        WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
        WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
            WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
            WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS or
            WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED,
        PixelFormat.TRANSLUCENT,
    ).apply {
        gravity = Gravity.TOP or Gravity.START
        layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
        title = "DynamicIsland"
        softInputMode = WindowManager.LayoutParams.SOFT_INPUT_ADJUST_NOTHING
    }

    /** Invisible, sized and placed like the island; passes its touches to the island's views. */
    private val touchView = View(ctx).apply {
        importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
    }
    private val touchParams = WindowManager.LayoutParams(
        1, 1,
        WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
        WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
            WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS or
            WindowManager.LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH or
            WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL,
        PixelFormat.TRANSLUCENT,
    ).apply {
        gravity = Gravity.TOP or Gravity.START
        layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
        title = "DynamicIslandTouch"
    }

    // ---- state
    private var attached = false
    private var touchAttached = false
    /** What each window was last given, so an update that changes nothing doesn't make Android lay it out again. */
    private var drawApplied = ""
    private var touchApplied = ""
    private val rootLoc = IntArray(2)
    private lateinit var geo: Geo
    private var mode = Mode.HIDDEN
    private var lastKey = ""
    /** What was last drawn, so an update that changes nothing visible doesn't rebuild the island (issue #2). */
    private var lastSig = ""
    private var curW = 0
    private var curH = 0
    private var curR = 0f
    private var bubbleW = 0
    private var animator: ValueAnimator? = null
    private var expandedId: String? = null
    /** v1.11.3: the queue panel attached below the expanded media card. */
    private var queueOpen = false
    private var stickyPeekId: String? = null
    private var preferredId: String? = null
    private var toolsPage = 0
    @Volatile private var inboxCache: List<InboxEntry> = emptyList()
    @Volatile private var inboxUnread = 0
    private val dismissed = HashMap<String, Int>()
    // v1.11.2: confirmed foreground tracking (see ForegroundTracker). Raw
    // window events are noisy across Recents/QS/shade transitions; only a
    // package that stays front-most is confirmed.
    private val foregroundTracker = com.darkian.omnity.dynamicisland.core.ForegroundTracker(base.packageName)
    private val transientPackages = mutableSetOf<String>()
    // v1.11.4: one swipe coordinator for the whole pill surface (see
    // IslandSwipeCoordinator). It runs ahead of dispatch in the touch
    // window, so a downward swipe starting on the artwork, the soundwave or
    // any other pill content expands the island instead of being eaten by
    // the tap target that consumed the DOWN.
    private val swipeCoordinator = com.darkian.omnity.dynamicisland.core.IslandSwipeCoordinator(
        slopPx = android.view.ViewConfiguration.get(ctx).scaledTouchSlop.toFloat(),
        swipeMinPx = max(android.view.ViewConfiguration.get(ctx).scaledTouchSlop * 4f, dp(24).toFloat()),
    )
    private val pillLoc = IntArray(2)
    private val foregroundFlush = Runnable {
        if (foregroundTracker.flush(System.currentTimeMillis()) != null) {
            IslandDebug.foreground = foregroundTracker.confirmed ?: ""
            refresh()
            reassertWindows()
        }
    }
    private var statusBarHidden = false
    private var seenStatusBar = false
    private var input: ContentBinder.InputState? = null
    private var inputFor: String? = null
    private var primary: IslandActivity? = null
    private var secondary: IslandActivity? = null
    /** All visible activities, how many are behind the badge, and what was running last refresh. */
    private var stack: com.darkian.omnity.dynamicisland.core.IslandStack<IslandActivity> = com.darkian.omnity.dynamicisland.core.IslandStack(null, null, 0, emptyList())
    private var previousIds: Set<String> = emptySet()
    private val tickers = mutableListOf<() -> Unit>()

    private val collapseRunnable = Runnable { if (input == null) collapse() }
    private val tickRunnable = object : Runnable {
        override fun run() {
            tickers.forEach { it() }
            handler.postDelayed(this, 500)
        }
    }

    // ------------------------------------------------------------------ lifecycle

    fun attach() {
        if (attached) return
        geo = computeGeo()
        compactRow.addView(compactLeft, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f))
        compactRow.addView(compactGap, LinearLayout.LayoutParams(geo.camGap, 1))
        compactRow.addView(compactRight, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f))
        pill.addView(compactRow, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        pill.addView(expandedHost, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        privacyDot.background = circle(Color.GREEN)
        pill.addView(privacyDot, FrameLayout.LayoutParams(dp(7), dp(7), Gravity.END or Gravity.CENTER_VERTICAL).apply { marginEnd = dp(10) })
        root.addView(leftSpacer, LinearLayout.LayoutParams(0, 1))
        root.addView(pill, LinearLayout.LayoutParams(geo.idleW, geo.idleH))
        bubble.addView(bubbleCircle, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        bubble.addView(bubbleBadge, FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(14), Gravity.TOP or Gravity.END))
        root.addView(bubble, LinearLayout.LayoutParams(geo.compactH, geo.compactH).apply { marginStart = dp(6) })
        bubble.isVisible = false
        expandedHost.isVisible = false

        val detector = GestureDetector(ctx, gestures)
        pill.setOnTouchListener { _, e ->
            if (e.actionMasked == MotionEvent.ACTION_DOWN && mode == Mode.EXPANDED) rescheduleCollapse()
            detector.onTouchEvent(e)
            true
        }
        // Tap the circle: it becomes the island, and the next running activity moves into the circle.
        bubble.setOnClickListener {
            secondary?.let { preferredId = it.id; haptic(); refresh() }
        }
        // Touch and hold: all running activities in a list (the only way to reach a fourth one quickly).
        bubble.setOnLongClickListener {
            if (stack.count > 1) { haptic(); expand(STACK_ID) }
            true
        }
        touchView.setOnTouchListener { _, e ->
            if (e.actionMasked == MotionEvent.ACTION_OUTSIDE) {
                if (mode == Mode.EXPANDED && input == null) collapse()
                return@setOnTouchListener false
            }
            dispatchTouch(e)
            true
        }
        // TalkBack's explore-by-touch arrives as hover events in the touch window.
        touchView.setOnHoverListener { _, e -> forward(e, hover = true) }
        // Hide while an app is full-screen (status bar hidden): videos, games, camera.
        // Some ROMs (HyperOS) never report the status bar as visible to an overlay window, which
        // would hide the island forever. So only trust "hidden" after we've seen it visible once.
        root.setOnApplyWindowInsetsListener { v, insets ->
            val sbVisible = insets.isVisible(WindowInsets.Type.statusBars())
            if (sbVisible) seenStatusBar = true
            val hidden = seenStatusBar && !sbVisible
            IslandDebug.statusBarReported = if (sbVisible) "visible" else "hidden"
            if (hidden != statusBarHidden) { statusBarHidden = hidden; handler.post { refresh() } }
            v.onApplyWindowInsets(insets)
        }

        curW = geo.idleW; curH = geo.idleH; curR = geo.idleH / 2f
        applyPill(curW, curH, curR)
        try {
            wm.addView(root, params)
            attached = true
            IslandDebug.overlayAttached = "yes"
        } catch (e: Exception) {
            IslandDebug.overlayAttached = "FAILED: ${e.javaClass.simpleName}: ${e.message}"
            return
        }
        try {
            wm.addView(touchView, touchParams)
            touchAttached = true
        } catch (e: Exception) {
            // Without the touch window, let the drawing window take touches itself so the island still works.
            IslandDebug.overlayAttached = "yes (touch window FAILED: ${e.javaClass.simpleName}: ${e.message})"
            root.setOnTouchListener { _, ev ->
                if (ev.actionMasked == MotionEvent.ACTION_OUTSIDE && mode == Mode.EXPANDED && input == null) collapse()
                false
            }
            params.flags = params.flags or WindowManager.LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH or WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL
        }
        setWindow(curW, curH)
        refresh()
    }

    fun detach() {
        handler.removeCallbacksAndMessages(null)
        swipeCoordinator.onCancel()
        animator?.cancel()
        if (touchAttached) try { wm.removeView(touchView) } catch (_: Exception) {}
        if (attached) try { wm.removeView(root) } catch (_: Exception) {}
        attached = false; touchAttached = false
        drawApplied = ""; touchApplied = ""
    }

    fun onSettingsChanged() {
        if (!attached) return
        geo = computeGeo()
        (compactGap.layoutParams as LinearLayout.LayoutParams).width = geo.camGap
        compactGap.requestLayout()
        lastKey = ""; lastSig = ""
        refresh()
        reassertWindows()
    }

    fun setForeground(pkg: String) {
        val now = System.currentTimeMillis()
        val changed = foregroundTracker.onWindowEvent(pkg, now, transientPackages)
        if (changed != null) {
            IslandDebug.foreground = changed
            handler.removeCallbacks(foregroundFlush)
            refresh()
            reassertWindows()
        } else {
            // Confirm a stable candidate even if no further event arrives.
            handler.removeCallbacks(foregroundFlush)
            handler.postDelayed(foregroundFlush, com.darkian.omnity.dynamicisland.core.ForegroundTracker.STABLE_MS + 50)
        }
    }

    /** Input-method packages feed the tracker as transients (keyboard windows). */
    fun addTransientPackages(pkgs: Set<String>) { transientPackages += pkgs }

    // ------------------------------------------------------------------ geometry

    private fun statusBarHeight(): Int {
        val id = ctx.resources.getIdentifier("status_bar_height", "dimen", "android")
        val h = if (id > 0) ctx.resources.getDimensionPixelSize(id) else 0
        return if (h in dp(16)..dp(64)) h else dp(28)
    }

    /**
     * Size everything from what the system reports, so the island adapts to the phone, its
     * camera hole and the "Display size" setting. OEM cutout rects are sanity-checked: HyperOS
     * often pads the cutout to the full status-bar height, which made the old pill a big block.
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
        } catch (e: Exception) { null }

        // A punch hole is round: its real diameter is the smaller side of the (possibly padded) rect.
        val maxCam = (sbH * 0.6f).roundToInt()
        val camD = (cut?.let { minOf(it.width(), it.height()) }?.takeIf { it >= dp(5) } ?: (sbH * 0.5f).roundToInt())
            .coerceAtMost(maxCam)
        val cx = cut?.centerX() ?: (sw / 2)
        val camCy = if (cut != null && cut.height() <= cut.width() * 1.3f) cut.centerY() else (cut?.let { it.top + camD / 2 } ?: (sbH / 2))

        // Resting island = exactly the camera hole (black on black → invisible). Fine-tune with holeAdjust.
        val idle = (camD + prefs.holeAdjust).coerceAtLeast(dp(4))
        val baseH = (camD + dp(10)).coerceIn(dp(20), (sbH * 0.95f).roundToInt().coerceAtLeast(dp(20)))
        // The compact pill always goes around the camera hole: at least 1 dp of black on each side (issue #3).
        val compactH = (baseH * prefs.heightScale).roundToInt().coerceAtLeast(idle + dp(2))
        val compactW = ((compactH * 2.6f) * prefs.widthScale).roundToInt().coerceAtLeast(camD + dp(14))
        // The window's top is the compact pill's top; smaller shapes are centred on the camera inside it.
        val top = max(0, camCy - compactH / 2)
        IslandDebug.geometry = "statusBar=${sbH}px cutout=${cut?.toShortString() ?: "none"} cam=${camD}px idle=${idle}px compact=${compactW}x${compactH}px"
        // Pop-up width (Settings → Look → Pop-ups): narrow, standard (today's) or wide.
        val expandedW = when (prefs.popupWidth) { 0 -> (sw * 0.84f).roundToInt(); 2 -> sw - dp(6); else -> sw - dp(16) }
        binder.expandedScale = if (prefs.popupLargeText) 1.18f else 1f
        return Geo(sw, sh, cx, top, idle, idle, camD + dp(10), expandedW, compactH, compactW)
    }

    // ------------------------------------------------------------------ state machine

    private fun isVisible(a: IslandActivity): Boolean {
        if (!prefs.kindEnabled(a.kind)) return false
        dismissed[a.id]?.let { if (it == a.contentHash) return false else dismissed.remove(a.id) }
        // v1.11.2: hide while the mirrored source app is the confirmed
        // foreground app. Background playback keeps the island (suppression
        // keys on foreground only). By source identity alone (v1.11.3):
        // Omnity suppresses only when Omnity itself is the mirrored source.
        if (foregroundTracker.suppresses(a, prefs.hideForegroundApp)) return false
        return true
    }

    private fun hiddenByEnvironment(): Boolean {
        val landscape = ctx.resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE
        if (landscape && prefs.hideLandscape) { IslandDebug.hiddenReason = "landscape"; return true }
        if (statusBarHidden && prefs.hideFullscreen && expandedId == null) {
            // Still show calls even in full screen.
            val hide = IslandRepository.activities.value.values.none { it.kind == Kind.CALL && isVisible(it) }
            IslandDebug.hiddenReason = if (hide) "full-screen app" else "-"
            return hide
        }
        IslandDebug.hiddenReason = "-"
        return false
    }

    fun refresh(force: Boolean = false) {
        if (!attached) return
        // v1.11.6 swipe hardening: if the system dropped the touch window
        // while another app was foregrounded, re-assert both windows before
        // deciding visibility — a visible island must stay swipeable over
        // any foreground app, not only over the launcher.
        if (touchAttached && !touchView.isAttachedToWindow) reassertWindows()
        if (input != null && !force) return // don't rebuild while the user is typing
        val visible = IslandRepository.activities.value.values
            .filter { isVisible(it) }
            .sortedWith(compareByDescending<IslandActivity> { it.priority }.thenByDescending { it.updatedAt }.thenBy { it.id })
        // A new call takes the island back from whatever the user switched to.
        preferredId = com.darkian.omnity.dynamicisland.core.IslandStack.keepPreferred(preferredId, visible, previousIds, { it.id }, { it.kind == Kind.CALL })
        previousIds = visible.mapTo(HashSet()) { it.id }
        stack = com.darkian.omnity.dynamicisland.core.IslandStack.arrange(visible, preferredId) { it.id }
        primary = stack.primary
        secondary = stack.bubble
        if (expandedId == STACK_ID && stack.count < 2) expandedId = null
        // The attached queue lives only under its media card: no media
        // activity (or a different card expanded) closes it.
        if (queueOpen && visible.none { it.kind == Kind.MEDIA }) queueOpen = false

        // A sticky peek (incoming call) closes as soon as it is no longer a peek (answered / ended).
        stickyPeekId?.let { id ->
            val a = visible.firstOrNull { it.id == id }
            if (a == null || !a.peek) { stickyPeekId = null; if (expandedId == id) expandedId = null }
        }
        val exp = expandedId
        val expActivity = if (exp != null && !isPanel(exp)) visible.firstOrNull { it.id == exp } else null
        if (exp != null && !isPanel(exp) && expActivity == null) expandedId = null
        if (queueOpen && (expActivity == null || expActivity.kind != Kind.MEDIA)) queueOpen = false

        val target = when {
            hiddenByEnvironment() -> Mode.HIDDEN
            isPanel(expandedId) -> Mode.EXPANDED
            expActivity != null -> Mode.EXPANDED
            primary != null -> Mode.COMPACT
            prefs.showIdle || prefs.calibrate -> Mode.IDLE
            else -> Mode.HIDDEN
        }
        render(target, if (target == Mode.EXPANDED) expActivity else primary)
    }

    private fun render(target: Mode, a: IslandActivity?) {
        val privacyNow = prefs.fPrivacyDots && (IslandRepository.cameraInUse.value || IslandRepository.micInUse.value)
        // v1.11.6: palette/theme identity is part of the signature, so changing
        // the global theme (or light/dark) rebuilds the island even when the
        // activity itself is unchanged — previously the island could keep the
        // old palette indefinitely after a theme switch.
        val sig = listOf(target, expandedId, queueOpen, inputFor, binder.lyricsExpandedFor, sigOf(a), sigOf(secondary), stack.hidden, privacyNow, IslandRepository.cameraInUse.value, palette.id, palette.bg, prefs.globalTheme, prefs.isDark,
            if (target == Mode.EXPANDED && isPanel(expandedId)) System.nanoTime() else 0).joinToString("|")
        if (sig == lastSig && target != Mode.HIDDEN) return
        lastSig = sig
        val key = "$target:${a?.id}:$expandedId:$queueOpen:${inputFor}"
        val swap = key != lastKey
        lastKey = key
        mode = target
        IslandDebug.mode = "$target ${a?.kind ?: ""} ${a?.title ?: ""}".trim()
        tickers.clear()
        val g = geo
        val privacy = prefs.fPrivacyDots && (IslandRepository.cameraInUse.value || IslandRepository.micInUse.value)
        privacyDot.background = circle(
            if (prefs.globalTheme == com.darkian.omnity.data.settings.GlobalTheme.NOTHING) {
                if (IslandRepository.cameraInUse.value) prefs.designTokens.success else prefs.designTokens.warning
            } else if (IslandRepository.cameraInUse.value) 0xFF30D158.toInt() else 0xFFFF9F0A.toInt(),
        )

        if (target == Mode.HIDDEN) {
            root.visibility = View.INVISIBLE
            setTouchable(false)
            setWindow(1, 1)
            stopTicking()
            return
        }
        root.visibility = View.VISIBLE
        setTouchable(true)
        pill.contentDescription = a?.let { "${it.title}. ${it.text ?: ""}" } ?: "Dynamic Island"

        when (target) {
            Mode.IDLE -> if (prefs.idleStyle == com.darkian.omnity.dynamicisland.core.IdleInfo.Style.INFO && !prefs.calibrate) {
                // Info pill (2.4): one item left and one right of the camera, kept current every second.
                expandedHost.isVisible = false
                compactRow.isVisible = true
                privacyDot.isVisible = privacy
                setBubble(null)
                compactLeft.setPadding((g.compactH * 0.32f).roundToInt(), 0, 0, 0)
                compactRight.setPadding(0, 0, if (privacy) dp(22) else (g.compactH * 0.32f).roundToInt(), 0)
                idleKey = ""
                bindInfoPill()
                tickers += { bindInfoPill() }
                applyLook(null)
                val extra = (g.compactH * 3.4f * prefs.widthScale).roundToInt()
                animateTo((g.compactW + extra).coerceAtMost(g.screenW - dp(24)), g.compactH, pillRadius(g.compactH))
                if (swap) fadeIn(compactRow)
            } else {
                compactRow.isVisible = false
                expandedHost.isVisible = false
                privacyDot.isVisible = privacy
                setBubble(null)
                applyLook(null, idle = true)
                // Grows out of the camera hole only when there's a camera/mic dot to show.
                if (privacy) animateTo(g.compactH * 2, g.compactH, pillRadius(g.compactH))
                else animateTo(g.idleW, g.idleH, g.idleH / 2f)
            }
            Mode.COMPACT -> {
                val act = a!!
                expandedHost.isVisible = false
                compactRow.isVisible = true
                privacyDot.isVisible = privacy
                compactLeft.setPadding((g.compactH * 0.18f).roundToInt(), 0, 0, 0)
                compactRight.setPadding(0, 0, if (privacy) dp(22) else dp(12), 0)
                binder.bindCompact(act, compactLeft, compactRight, (g.compactH * 0.74f).roundToInt())
                // Upstream's widths again (v1.11.3): the default media pill is
                // the narrow artwork+soundwave pill.
                val wide = act.kind in setOf(Kind.MESSAGE, Kind.NOTE, Kind.NAVIGATION, Kind.GENERIC)
                val extra = (g.compactH * (if (wide) 5.2f else 3.2f) * prefs.widthScale).roundToInt()
                applyLook(act)
                setBubble(secondary)
                animateTo((g.compactW + extra).coerceAtMost(g.screenW - dp(24)), g.compactH, pillRadius(g.compactH))
                if (swap) fadeIn(compactRow)
            }
            Mode.EXPANDED -> {
                compactRow.isVisible = false
                privacyDot.isVisible = false
                setBubble(null)
                expandedHost.isVisible = true
                expandedHost.removeAllViews()
                val topPad = g.compactH + dp(2)
                val content = if (expandedId == TOOLS_ID) {
                    val ids = prefs.tools
                    val pages = ToolLayout.pages(ids, prefs.toolsPerPage)
                    toolsPage = toolsPage.coerceIn(0, pages.size - 1)
                    binder.expanded { buildTools(topPad, pages[toolsPage].mapNotNull { toolCell(it) }, toolsPage, pages.size, input) }
                } else if (expandedId == INBOX_ID) {
                    binder.expanded { buildInbox(topPad, inboxCache, inboxUnread, isLocked()) }
                } else if (expandedId == STACK_ID) {
                    binder.expanded { buildStack(topPad, stack.all.take(com.darkian.omnity.dynamicisland.core.IslandStack.LIST_MAX), stack.primary?.id, stack.count) }
                } else if (queueOpen && a!!.kind == Kind.MEDIA) {
                    // v1.11.3: the queue is a panel attached BELOW the expanded
                    // card, inside the same pill — the card's contents and
                    // controls stay exactly where they were above it, and
                    // closing the queue reveals the unchanged card. It never
                    // replaces or swaps out the expanded island.
                    val stackCol = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
                    stackCol.addView(binder.expanded { buildExpanded(a, topPad, if (inputFor == a.id) input else null) })
                    val divider = View(ctx).apply {
                        setBackgroundColor(palette.fg3)
                        alpha = 0.35f
                    }
                    stackCol.addView(divider, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(1)).apply {
                        marginStart = dp(18); marginEnd = dp(18)
                    })
                    stackCol.addView(binder.expanded { buildQueue(dp(4), a) })
                    stackCol
                } else {
                    binder.expanded { buildExpanded(a!!, topPad, if (inputFor == a.id) input else null) }
                }
                expandedHost.addView(content)
                content.measure(
                    View.MeasureSpec.makeMeasureSpec(g.expandedW, View.MeasureSpec.EXACTLY),
                    View.MeasureSpec.makeMeasureSpec(g.screenH / 2, View.MeasureSpec.AT_MOST),
                )
                applyLook(a)
                animateTo(g.expandedW, max(content.measuredHeight, g.compactH * 2), dp(8) + dp(26) * prefs.roundness)
                if (swap) fadeIn(expandedHost)
            }
            Mode.HIDDEN -> Unit
        }
        if (tickers.isNotEmpty()) startTicking() else stopTicking()
    }

    private fun setBubble(a: IslandActivity?) {
        val size = geo.compactH
        if (a == null) {
            bubble.isVisible = false; bubbleW = 0
            (leftSpacer.layoutParams as LinearLayout.LayoutParams).width = 0
        } else {
            bubbleCircle.removeAllViews()
            val inner = size - dp(10)
            bubbleCircle.addView(binder.bubbleIcon(a, inner), FrameLayout.LayoutParams(inner, inner, Gravity.CENTER))
            val badge = com.darkian.omnity.dynamicisland.core.IslandStack.badge(stack.hidden)
            bubbleBadge.text = badge ?: ""
            bubbleBadge.isVisible = badge != null
            bubbleBadge.minWidth = dp(14)
            bubbleBadge.setPadding(dp(3), 0, dp(3), 0)
            bubble.contentDescription = com.darkian.omnity.dynamicisland.core.IslandStack.bubbleDescription(a.title, stack.hidden)
            bubble.isVisible = true
            (bubble.layoutParams as LinearLayout.LayoutParams).apply { width = size; height = size }
            bubbleW = size + dp(6)
            (leftSpacer.layoutParams as LinearLayout.LayoutParams).width = bubbleW
        }
        leftSpacer.requestLayout()
    }

    /** Everything about an activity that changes how it looks (not its Drawable objects, which are new on every post). */
    private fun sigOf(a: IslandActivity?): String = if (a == null) "-" else listOf(
        a.id, a.kind, a.title, a.text, a.compactText, a.progress, a.indeterminate, a.chronoBase, a.countDown, a.incoming, a.isPlaying,
        a.accent, a.image?.let { imageSig(it) }, a.actions.joinToString(",") { it.title }, hideContent(a),
        a.queueState, a.queue.joinToString(";") { "${it.queueId}:${it.title}:${it.isCurrent}" },
        a.repeatMode, a.shuffleMode, queueOpen,
        com.darkian.omnity.dynamicisland.core.IslandLyrics.signature(a.lyricVideoId, a.lyricSynced),
    ).joinToString("¦")

    /**
     * Apps send a new copy of the same picture with every update, and each copy has a new generationId, so
     * the island used to rebuild every second for a recorder or a download (issue #3). Compare a few pixels
     * instead; hardware bitmaps can't be read, so those fall back to the old id.
     */
    private fun imageSig(b: android.graphics.Bitmap): String = try {
        var h = 17
        for (i in 0 until 4) for (j in 0 until 4) {
            h = h * 31 + b.getPixel((b.width - 1) * (2 * i + 1) / 8, (b.height - 1) * (2 * j + 1) / 8)
        }
        "${b.width}x${b.height}:$h"
    } catch (e: Exception) {
        "${b.width}x${b.height}:${b.generationId}"
    }

    // ------------------------------------------------------------------ info pill (2.4)

    private var idleKey = ""

    /** Rebuild the two items only when what they say changes (the ticker runs twice a second). */
    private fun bindInfoPill() {
        val now = idleNow()
        val l = com.darkian.omnity.dynamicisland.core.IdleInfo.cell(prefs.idleLeft, now)
        val r = com.darkian.omnity.dynamicisland.core.IdleInfo.cell(prefs.idleRight, now)
        val key = "$l|$r"
        if (key == idleKey) return
        idleKey = key
        binder.bindIdle(l, r, compactLeft, compactRight, (geo.compactH * 0.74f).roundToInt())
        pill.contentDescription = com.darkian.omnity.dynamicisland.core.IdleInfo.spoken(l, r)
    }

    private fun idleNow(): com.darkian.omnity.dynamicisland.core.IdleInfo.Now {
        val c = java.util.Calendar.getInstance()
        val bm = ctx.getSystemService(android.os.BatteryManager::class.java)
        val level = bm?.getIntProperty(android.os.BatteryManager.BATTERY_PROPERTY_CAPACITY) ?: -1
        val alarm = try {
            ctx.getSystemService(android.app.AlarmManager::class.java)?.nextAlarmClock?.triggerTime
                ?.takeIf { it - System.currentTimeMillis() in 0..24 * 3600_000L }
                ?.let { t -> java.util.Calendar.getInstance().apply { timeInMillis = t }.let { it.get(java.util.Calendar.HOUR_OF_DAY) to it.get(java.util.Calendar.MINUTE) } }
        } catch (e: Exception) { null }
        val cm = ctx.getSystemService(android.net.ConnectivityManager::class.java)
        val caps = try { cm?.getNetworkCapabilities(cm.activeNetwork) } catch (e: Exception) { null }
        val net = when {
            caps == null -> com.darkian.omnity.dynamicisland.core.IdleInfo.Net.OFFLINE
            caps.hasTransport(android.net.NetworkCapabilities.TRANSPORT_WIFI) -> com.darkian.omnity.dynamicisland.core.IdleInfo.Net.WIFI
            else -> com.darkian.omnity.dynamicisland.core.IdleInfo.Net.MOBILE
        }
        if (prefs.idleLeft == com.darkian.omnity.dynamicisland.core.IdleInfo.Item.UNREAD || prefs.idleRight == com.darkian.omnity.dynamicisland.core.IdleInfo.Item.UNREAD) refreshUnread()
        return com.darkian.omnity.dynamicisland.core.IdleInfo.Now(
            c.get(java.util.Calendar.HOUR_OF_DAY), c.get(java.util.Calendar.MINUTE), android.text.format.DateFormat.is24HourFormat(ctx),
            java.text.SimpleDateFormat("EEE", java.util.Locale.getDefault()).format(c.time), c.get(java.util.Calendar.DAY_OF_MONTH),
            level, bm?.isCharging == true, alarm, inboxUnread, net,
        )
    }

    private var unreadAt = 0L
    /** The unread count lives in the encrypted inbox: read it off the main thread, at most every 20 s. */
    private fun refreshUnread(force: Boolean = false) {
        val now = System.currentTimeMillis()
        if (!force && now - unreadAt < 20_000) return
        unreadAt = now
        Thread { val n = InboxStore.unreadCount(ctx); handler.post { inboxUnread = n } }.start()
    }

    // ------------------------------------------------------------------ animation & window

    private fun pillRadius(h: Int) = h / 2f * prefs.roundness

    /**
     * Colour, transparency and optional accent outline chosen in settings.
     * Precedence (v1.11.5): the Nothing global theme wins for the island;
     * otherwise the island-only palette ([DynamicIslandSettings.theme])
     * applies. The navigation-bar style never reaches the island.
     */
    override val palette get() = if (prefs.globalTheme == com.darkian.omnity.data.settings.GlobalTheme.NOTHING) {
        // v1.11.6: derived from the shared design tokens (dark or light by the
        // theme mode), never a separately hardcoded island palette.
        Themes.nothingPalette(prefs.isDark)
    } else {
        Themes.byId(prefs.theme)
    }

    /** The shared design tokens for the selected global theme (host contract). */
    override val designTokens get() = prefs.designTokens

    private fun applyLook(a: IslandActivity?, idle: Boolean = false) {
        if (idle) {
            // Must match the camera hole exactly: pure opaque black (or red while calibrating).
            try { pillBg.colors = null } catch (_: Exception) {}
            pillBg.setColor(if (prefs.calibrate) 0xCCFF3B30.toInt() else Color.BLACK)
            pillBg.setStroke(0, Color.TRANSPARENT)
            return
        }
        val p = palette
        // v1.11.2: 120% of the old glass strength at the same setting,
        // bounded to a valid alpha (see GlassSurface).
        val alpha = GlassSurface.effectiveAlpha((prefs.opacity * 100).roundToInt(), p.bgAlpha)
        val col = (alpha shl 24) or (p.bg and 0x00FFFFFF)
        // Omnity polish (the upstream pill is flat): a quiet vertical gradient — a lit top
        // edge falling to a deeper base — so the glass/black surface has the depth and
        // highlight of a physical pill rather than a flat rectangle. Same colour and
        // opacity the user picked; only the falloff is added.
        if (prefs.globalTheme == com.darkian.omnity.data.settings.GlobalTheme.NOTHING) {
            // v1.11.6: Nothing's matte hardware module — a flat token surface
            // (no sheen gradient), outlined in the token outline colour.
            try { pillBg.colors = null } catch (_: Exception) {}
            pillBg.setColor(col)
            if (prefs.outline) pillBg.setStroke(dp(1.5f), ((a?.accent ?: p.fg) and 0x00FFFFFF) or (0x99 shl 24))
            else pillBg.setStroke(dp(1f), p.stroke)
            (bubbleCircle.background as? GradientDrawable)?.setColor(col)
            (bubbleBadge.background as? GradientDrawable)?.setColor(prefs.designTokens.primary)
            bubbleBadge.setTextColor(prefs.designTokens.onPrimary)
            return
        }
        try {
            pillBg.gradientType = GradientDrawable.LINEAR_GRADIENT
            pillBg.orientation = GradientDrawable.Orientation.TOP_BOTTOM
            fun shade(rgb: Int, towardWhite: Float, towardBlack: Float): Int {
                val r = ((rgb shr 16) and 0xFF).toFloat()
                val g = ((rgb shr 8) and 0xFF).toFloat()
                val b = (rgb and 0xFF).toFloat()
                fun f(v: Float) = (v + (255f - v) * towardWhite) * (1f - towardBlack)
                return (alpha shl 24) or
                    ((f(r).toInt().coerceIn(0, 255) shl 16) or (f(g).toInt().coerceIn(0, 255) shl 8) or f(b).toInt().coerceIn(0, 255))
            }
            // Artwork-derived sheen on the lit edge (media only): a whisper
            // of the cover's accent in the top stop, surface stays glass.
            val topRgb = if (a?.kind == Kind.MEDIA && a.image != null) {
                fun ch(rgb: Int, acc: Int, shift: Int) = (((rgb shr shift) and 0xFF) * 0.88f + ((acc shr shift) and 0xFF) * 0.12f).toInt()
                (ch(p.bg, a.accent, 16) shl 16) or (ch(p.bg, a.accent, 8) shl 8) or ch(p.bg, a.accent, 0)
            } else p.bg
            pillBg.colors = intArrayOf(shade(topRgb, 0.10f, 0f), col, shade(p.bg, 0f, 0.28f))
        } catch (_: Exception) {
            pillBg.setColor(col)
        }
        when {
            prefs.outline -> pillBg.setStroke(dp(1.5f), ((a?.accent ?: p.fg) and 0x00FFFFFF) or (0x99 shl 24))
            p.stroke != 0 -> pillBg.setStroke(dp(1f), p.stroke)
            else -> pillBg.setStroke(0, Color.TRANSPARENT)
        }
        (bubbleCircle.background as? GradientDrawable)?.setColor(col)
    }

    private fun applyPill(w: Int, h: Int, r: Float) {
        val lp = pill.layoutParams ?: LinearLayout.LayoutParams(w, h)
        lp.width = w; lp.height = h
        (lp as? LinearLayout.LayoutParams)?.topMargin = max(0, (geo.compactH - h) / 2)
        pill.layoutParams = lp
        pillBg.cornerRadius = r
    }

    private fun animateTo(w: Int, h: Int, r: Float) {
        animator?.cancel()
        val fw = curW; val fh = curH; val fr = curR
        if (fw == w && fh == h) {
            applyPill(w, h, r); curR = r
            setWindow(w, h)
            return
        }
        val slack = dp(24)
        setWindow(max(fw, w) + slack, max(fh, h) + slack)
        animator = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = (560 / prefs.animSpeed).roundToInt().toLong()
            // Reduced motion: no springy overshoot, just a short straight resize.
            interpolator = if (reducedMotion()) android.view.animation.DecelerateInterpolator() else SpringInterpolator()
            addUpdateListener {
                val t = it.animatedValue as Float
                curW = (fw + (w - fw) * t).roundToInt().coerceAtLeast(1)
                curH = (fh + (h - fh) * t).roundToInt().coerceAtLeast(1)
                curR = fr + (r - fr) * t
                applyPill(curW, curH, curR)
            }
            doOnEnd {
                curW = w; curH = h; curR = r
                applyPill(w, h, r)
                setWindow(w, h)
            }
            start()
        }
    }

    private fun setWindow(pillW: Int, pillH: Int) {
        if (!attached) return
        val c = geo.cx + dp(prefs.offsetX)
        val h = max(pillH, geo.compactH)
        val y = geo.top + dp(prefs.offsetY)
        // Drawing window: centred on the camera and at least as wide as the screen (so nothing on screen is
        // cut off), with a width that never changes: it never moves sideways; only its height changes, from
        // the top. With the camera in the middle it is exactly the screen (x = 0).
        val w = pillW + bubbleW * 2
        val half = max(c, geo.screenW - c).coerceAtLeast(1)
        // (If the touch window couldn't be added, the drawing window takes touches, so keep it island-sized.)
        params.width = if (touchAttached) half * 2 else w
        params.x = if (touchAttached) c - half else c - w / 2
        params.height = h
        params.y = y
        applyWindow(root, params, touch = false)
        // Touch window: exactly what the island shows, like the single window before 2.4.2.
        touchParams.width = w
        touchParams.height = h
        touchParams.x = c - w / 2
        touchParams.y = y
        if (touchAttached) applyWindow(touchView, touchParams, touch = true)
    }

    /**
     * The touch window takes touches only while the island shows (the drawing
     * window never does, unless it's alone). v1.11.5: the flag change is
     * pushed to the window manager immediately — previously it only mutated
     * the params object and reached the window on the next setWindow, so a
     * render that early-returned (unchanged signature) or a foreground-app
     * transition could leave the visible island with a NOT_TOUCHABLE touch
     * window: visible on the launcher, dead over another app.
     */
    private fun setTouchable(on: Boolean) {
        val lp = if (touchAttached) touchParams else params
        val newFlags = com.darkian.omnity.dynamicisland.core.IslandTouchWindowPolicy.flagsFor(lp.flags, on)
        if (newFlags == lp.flags) return
        lp.flags = newFlags
        if (touchAttached) {
            applyWindow(touchView, touchParams, touch = true, force = true)
        }
        if (!touchAttached && attached) {
            applyWindow(root, params, touch = false, force = true)
        }
    }

    private fun applyWindow(v: View, p: WindowManager.LayoutParams, touch: Boolean, force: Boolean = false) {
        val k = "${p.x},${p.y},${p.width},${p.height},${p.flags},${p.softInputMode}"
        if (!force && k == (if (touch) touchApplied else drawApplied)) return
        try {
            wm.updateViewLayout(v, p)
            if (touch) touchApplied = k else drawApplied = k
        } catch (_: Exception) {}
    }

    /**
     * v1.11.5 foreground-transition hardening: re-assert both windows after
     * the confirmed foreground package changes. Re-adds a touch window the
     * system dropped, re-applies the current touchable state (visible island
     * = touchable over ANY foreground app; hidden-by-suppression = not),
     * and clears the apply-cache so the layout is pushed again. Source-app
     * suppression is untouched: a suppressed island renders HIDDEN, gets
     * NOT_TOUCHABLE, and there is correctly nothing to swipe.
     */
    private fun reassertWindows() {
        if (!attached) return
        if (touchAttached && !touchView.isAttachedToWindow) {
            touchAttached = false
            try {
                wm.addView(touchView, touchParams)
                touchAttached = true
            } catch (_: Exception) {}
        } else if (!touchAttached) {
            try {
                wm.addView(touchView, touchParams)
                touchAttached = true
            } catch (_: Exception) {}
        }
        drawApplied = ""; touchApplied = ""
        setTouchable(mode != Mode.HIDDEN)
        setWindow(curW, curH)
    }

    /**
     * Hands a touch (or TalkBack hover) from the touch window to the island's views. rawX - x is where Android
     * had the touch window for this very event, so the island gets the right spot even while the touch window
     * is being resized mid-gesture.
     */
    private fun forward(e: MotionEvent, hover: Boolean): Boolean {
        if (!attached) return false
        root.getLocationOnScreen(rootLoc)
        val ev = MotionEvent.obtain(e)
        ev.offsetLocation(e.rawX - e.x - rootLoc[0], e.rawY - e.y - rootLoc[1])
        val handled = try {
            if (hover) root.dispatchGenericMotionEvent(ev) else root.dispatchTouchEvent(ev)
        } finally {
            ev.recycle()
        }
        return handled
    }

    /**
     * Whether a screen point falls on the pill's touch surface. The primary
     * test is the pill rect; during a resize animation its laid-out rect can
     * lag the touch window, so a point inside the touch window itself (which
     * covers exactly the island + bubble slack) also counts — a stationary
     * tap there still passes through untouched, so the bubble keeps its tap.
     */
    private fun isInsidePill(rawX: Float, rawY: Float): Boolean {
        if (pill.width <= 0 || pill.height <= 0) return true // touch window covers only the island
        pill.getLocationOnScreen(pillLoc)
        if (rawX >= pillLoc[0] && rawX < pillLoc[0] + pill.width &&
            rawY >= pillLoc[1] && rawY < pillLoc[1] + pill.height) return true
        if (touchView.width > 0 && touchView.height > 0) {
            touchView.getLocationOnScreen(pillLoc)
            return rawX >= pillLoc[0] && rawX < pillLoc[0] + touchView.width &&
                rawY >= pillLoc[1] && rawY < pillLoc[1] + touchView.height
        }
        return false
    }

    /** Sends a synthesized ACTION_CANCEL through the island views (clears pressed/click state). */
    private fun dispatchCancel(e: MotionEvent) {
        val cancel = MotionEvent.obtain(e.downTime, e.eventTime, MotionEvent.ACTION_CANCEL, e.rawX, e.rawY, e.metaState)
        try {
            forward(cancel, hover = false)
        } finally {
            cancel.recycle()
        }
    }

    /**
     * The touch window's single entry point (v1.11.4): the swipe coordinator
     * arbitrates compact/idle touches over the whole pill, and everything
     * else (taps, expanded controls, hover) forwards exactly as before. The
     * touch window is attached whenever the island shows, over any
     * foreground app — suppression hides the island surface itself, so there
     * is correctly nothing to swipe while the source app is in front.
     */
    private fun dispatchTouch(e: MotionEvent) {
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                swipeCoordinator.onDown(
                    e.getPointerId(0), e.rawX, e.rawY,
                    mode.toGestureMode(), isInsidePill(e.rawX, e.rawY),
                )
                forward(e, hover = false)
            }
            MotionEvent.ACTION_POINTER_DOWN -> {
                if (swipeCoordinator.onSecondPointerDown()) dispatchCancel(e) else forward(e, hover = false)
            }
            MotionEvent.ACTION_MOVE -> {
                when (swipeCoordinator.onMove(e.getPointerId(0), e.getRawX(0), e.getRawY(0))) {
                    com.darkian.omnity.dynamicisland.core.SwipeAction.PASS -> forward(e, hover = false)
                    com.darkian.omnity.dynamicisland.core.SwipeAction.CANCEL_TAP -> dispatchCancel(e)
                    com.darkian.omnity.dynamicisland.core.SwipeAction.SUPPRESS -> Unit
                }
            }
            MotionEvent.ACTION_UP -> {
                val wasSwiping = swipeCoordinator.isSwiping
                val idleDown = if (prefs.inboxEnabled) com.darkian.omnity.dynamicisland.core.IslandGesture.OPEN_INBOX
                    else com.darkian.omnity.dynamicisland.core.IslandGesture.OPEN_TOOLS
                val gesture = swipeCoordinator.onUp(e.getPointerId(0), e.rawX, e.rawY, idleDown)
                if (wasSwiping) applySwipeGesture(gesture) else forward(e, hover = false)
            }
            MotionEvent.ACTION_CANCEL -> {
                swipeCoordinator.onCancel()
                forward(e, hover = false)
            }
            else -> forward(e, hover = false)
        }
    }

    private fun applySwipeGesture(gesture: com.darkian.omnity.dynamicisland.core.IslandGesture) {
        when (gesture) {
            com.darkian.omnity.dynamicisland.core.IslandGesture.EXPAND -> primary?.let { expand(it.id) }
            com.darkian.omnity.dynamicisland.core.IslandGesture.OPEN_TOOLS -> expand(TOOLS_ID)
            com.darkian.omnity.dynamicisland.core.IslandGesture.OPEN_INBOX -> openInboxPanel()
            com.darkian.omnity.dynamicisland.core.IslandGesture.COLLAPSE -> if (input == null) collapse()
            com.darkian.omnity.dynamicisland.core.IslandGesture.DISMISS ->
                primary?.let { dismissed[it.id] = it.contentHash; haptic(); refresh() }
            com.darkian.omnity.dynamicisland.core.IslandGesture.NONE -> Unit
        }
    }

    private fun fadeIn(v: View) {
        v.alpha = 0f
        v.animate().alpha(1f).setStartDelay(140).setDuration(220).start()
    }

    private fun startTicking() {
        handler.removeCallbacks(tickRunnable)
        handler.post(tickRunnable)
    }

    private fun stopTicking() = handler.removeCallbacks(tickRunnable)

    // ------------------------------------------------------------------ gestures

    private fun Mode.toGestureMode() = when (this) {
        Mode.HIDDEN -> com.darkian.omnity.dynamicisland.core.IslandOverlayMode.HIDDEN
        Mode.IDLE -> com.darkian.omnity.dynamicisland.core.IslandOverlayMode.IDLE
        Mode.COMPACT -> com.darkian.omnity.dynamicisland.core.IslandOverlayMode.COMPACT
        Mode.EXPANDED -> com.darkian.omnity.dynamicisland.core.IslandOverlayMode.EXPANDED
    }

    private val gestures = object : GestureDetector.SimpleOnGestureListener() {
        override fun onDown(e: MotionEvent) = true

        override fun onSingleTapUp(e: MotionEvent): Boolean {
            // v1.11.2: a container tap never expands or opens anything. The
            // artwork and soundwave regions are click targets in the binder
            // (open source app / toggle playback) and consume their taps
            // before they reach this detector; taps that do reach it land on
            // the pill background. Expanded cards collapse on container tap;
            // the explicit Open button remains the way to the app.
            when (com.darkian.omnity.dynamicisland.core.IslandGestures.tap(mode.toGestureMode())) {
                com.darkian.omnity.dynamicisland.core.IslandGesture.COLLAPSE -> if (input == null) collapse()
                else -> {
                    if (mode == Mode.IDLE && dismissed.isNotEmpty()) { dismissed.clear(); haptic(); refresh() }
                    else if (mode == Mode.IDLE) bounce()
                }
            }
            return true
        }

        override fun onLongPress(e: MotionEvent) {
            haptic()
            when (mode) {
                Mode.IDLE -> expand(TOOLS_ID)
                Mode.COMPACT -> primary?.let { expand(it.id) }
                Mode.EXPANDED -> if (input == null) collapse()
                Mode.HIDDEN -> Unit
            }
        }

        override fun onFling(e1: MotionEvent?, e2: MotionEvent, velocityX: Float, velocityY: Float): Boolean {
            val horizontal = abs(velocityX) >= abs(velocityY)
            // Tools paging keeps its sideways swipe while the tools panel is up.
            if (horizontal && mode == Mode.EXPANDED && expandedId == TOOLS_ID && input == null) {
                val pages = ToolLayout.pages(prefs.tools, prefs.toolsPerPage).size
                if (pages > 1) {
                    toolsPage = (toolsPage + (if (velocityX < 0) 1 else pages - 1)) % pages
                    haptic(); rescheduleCollapse(); lastKey = ""; lastSig = ""; refresh()
                } else collapse()
                return true
            }
            val idleDown = if (prefs.inboxEnabled) com.darkian.omnity.dynamicisland.core.IslandGesture.OPEN_INBOX
                else com.darkian.omnity.dynamicisland.core.IslandGesture.OPEN_TOOLS
            val decision = com.darkian.omnity.dynamicisland.core.IslandGestures.fling(
                mode.toGestureMode(), primary?.kind, velocityX, velocityY, idleDown,
            )
            when (decision) {
                com.darkian.omnity.dynamicisland.core.IslandGesture.EXPAND -> primary?.let { expand(it.id) }
                com.darkian.omnity.dynamicisland.core.IslandGesture.OPEN_TOOLS -> expand(TOOLS_ID)
                com.darkian.omnity.dynamicisland.core.IslandGesture.OPEN_INBOX -> openInboxPanel()
                com.darkian.omnity.dynamicisland.core.IslandGesture.COLLAPSE -> if (input == null) collapse()
                com.darkian.omnity.dynamicisland.core.IslandGesture.DISMISS ->
                    primary?.let { dismissed[it.id] = it.contentHash; haptic(); refresh() }
                com.darkian.omnity.dynamicisland.core.IslandGesture.NONE -> Unit
            }
            return true
        }
    }

    private fun bounce() {
        if (reducedMotion()) return
        pill.animate().scaleX(1.08f).scaleY(1.08f).setDuration(110).withEndAction {
            pill.animate().scaleX(1f).scaleY(1f).setInterpolator(SpringInterpolator()).setDuration(400).start()
        }.start()
    }

    private fun expand(id: String) {
        expandedId = id
        if (isPanel(id)) queueOpen = false
        stickyPeekId = null
        rescheduleCollapse()
        refresh()
    }

    private fun rescheduleCollapse(ms: Long = 10_000) {
        handler.removeCallbacks(collapseRunnable)
        handler.postDelayed(collapseRunnable, a11yTimeout(ms))
    }

    /** HIG: minimise time-boxed UI. Honour Android's "Time to take action" accessibility setting. */
    private fun a11yTimeout(ms: Long): Long = try {
        ctx.getSystemService(android.view.accessibility.AccessibilityManager::class.java)
            ?.getRecommendedTimeoutMillis(ms.toInt(), android.view.accessibility.AccessibilityManager.FLAG_CONTENT_TEXT or
                android.view.accessibility.AccessibilityManager.FLAG_CONTENT_CONTROLS)?.toLong()?.coerceAtLeast(ms) ?: ms
    } catch (e: Exception) { ms }

    /** "Remove animations" (or a 0 animator scale) is on. */
    private fun reducedMotion(): Boolean =
        !android.animation.ValueAnimator.areAnimatorsEnabled() ||
            android.provider.Settings.Global.getFloat(ctx.contentResolver, android.provider.Settings.Global.ANIMATOR_DURATION_SCALE, 1f) == 0f

    fun collapse() {
        handler.removeCallbacks(collapseRunnable)
        val wasInput = input != null
        queueOpen = false
        binder.lyricsExpandedFor = null
        expandedId = null
        stickyPeekId = null
        if (wasInput) endInput()
        refresh(force = true)
    }

    fun onPeek(id: String) {
        IslandDebug.lastPeek = "$id (blocked)"
        if (!prefs.peek || input != null) return
        val a = IslandRepository.get(id) ?: return
        if (!isVisible(a) || hiddenByEnvironment() && a.kind != Kind.CALL) return
        IslandDebug.lastPeek = "$id ${a.kind}"
        // Don't steal the island from something the user opened themselves (except calls).
        if (expandedId != null && expandedId != id && stickyPeekId == null && a.kind != Kind.CALL) return
        expandedId = id
        haptic()
        handler.removeCallbacks(collapseRunnable)
        if (a.peekMs > 0) {
            stickyPeekId = null
            handler.postDelayed(collapseRunnable, a11yTimeout(a.peekMs))
        } else {
            stickyPeekId = id
        }
        refresh()
    }

    private fun haptic() {
        if (prefs.haptics) IslandTools.tick(ctx)
    }

    // ------------------------------------------------------------------ ContentBinder.Host

    override fun hideContent(a: IslandActivity): Boolean {
        if (!prefs.privacyLock || (a.kind != Kind.MESSAGE && a.kind != Kind.GENERIC)) return false
        return ctx.getSystemService(KeyguardManager::class.java)?.isKeyguardLocked == true
    }

    override fun open(a: IslandActivity) {
        haptic()
        when {
            a.onTap != null -> a.onTap.invoke()
            a.contentIntent == null && (a.packageName == ctx.packageName || a.id.startsWith("mod:")) -> { expand(a.id); return }
            else -> launch(a.contentIntent, a.packageName)
        }
        if (mode == Mode.EXPANDED) collapse()
        if (a.kind == Kind.MESSAGE || a.kind == Kind.GENERIC) IslandRepository.remove(a.id)
    }

    override fun perform(a: IslandActivity, act: IslandAction) {
        haptic()
        when {
            act.onInput != null -> {
                val replyTo = if (a.kind == Kind.MESSAGE && !a.text.isNullOrBlank()) a.title.toString() to a.text.toString() else null
                startInput(a.id, act.inputHint ?: "Reply…", replyTo, act.onInput); return
            }
            act.onClick != null -> act.onClick.invoke()
            act.intent != null -> sendPending(act.intent)
        }
        if (a.kind == Kind.MESSAGE) IslandRepository.remove(a.id)
        collapse()
    }

    /** A row in the "all activities" list: make it the island's activity and show its card. */
    override fun stackPick(id: String) {
        haptic()
        preferredId = id
        val a = IslandRepository.get(id)
        if (a != null && (a.actions.isNotEmpty() || a.text != null)) expand(id) else collapse()
    }

    /** v1.11.5: lyrics expanded/collapsed in the binder — re-measure the card so it reflows downward. */
    override fun lyricsExpansionChanged() {
        lastSig = ""; lastKey = ""
        refresh(force = true)
    }

    override fun media(a: IslandActivity, cmd: ContentBinder.MediaCmd) {
        haptic()
        val c = a.media ?: return
        val tc = c.transportControls
        when (cmd) {
            ContentBinder.MediaCmd.PREV -> tc.skipToPrevious()
            ContentBinder.MediaCmd.NEXT -> tc.skipToNext()
            ContentBinder.MediaCmd.TOGGLE -> if (a.isPlaying) tc.pause() else tc.play()
            ContentBinder.MediaCmd.CYCLE_MODE -> {
                // The session's own next mode (see PlaybackModeCycle), written
                // back over the same compat custom-action protocol its state
                // was read with — the framework TransportControls has no
                // repeat/shuffle setters. Unavailable sessions never reach
                // here (the button is disabled), and a null next changes
                // nothing rather than guessing.
                val next = com.darkian.omnity.dynamicisland.core.PlaybackModeCycle.next(a.repeatMode, a.shuffleMode)
                if (next != null) {
                    try {
                        val (repeat, shuffle) = next
                        tc.sendCustomAction(
                            com.darkian.omnity.dynamicisland.core.MediaModeActions.SET_REPEAT_MODE,
                            android.os.Bundle().apply { putInt(com.darkian.omnity.dynamicisland.core.MediaModeActions.ARG_REPEAT_MODE, repeat) },
                        )
                        if (shuffle != com.darkian.omnity.dynamicisland.core.PlaybackModeCycle.UNKNOWN) {
                            tc.sendCustomAction(
                                com.darkian.omnity.dynamicisland.core.MediaModeActions.SET_SHUFFLE_MODE,
                                android.os.Bundle().apply { putInt(com.darkian.omnity.dynamicisland.core.MediaModeActions.ARG_SHUFFLE_MODE, shuffle) },
                            )
                        }
                    } catch (_: Exception) { /* session went away mid-tap */ }
                }
            }
        }
        rescheduleCollapse()
    }

    override fun openQueue(a: IslandActivity) {
        // Toggles the panel attached below the expanded card. The card above
        // it is untouched either way; expanding a different card closes it.
        haptic()
        if (expandedId != a.id) {
            expand(a.id)
            queueOpen = true
        } else {
            queueOpen = !queueOpen
        }
        rescheduleCollapse()
        refresh(force = true)
    }

    override fun playQueueItem(a: IslandActivity, entry: com.darkian.omnity.dynamicisland.core.QueueEntry) {
        haptic()
        val c = a.media ?: return
        if (!entry.isCurrent) {
            try { c.transportControls.skipToQueueItem(entry.queueId) } catch (_: Exception) {}
        }
        // The queue stays attached under the (unchanged) expanded card; its
        // current-entry marker follows the session's next publish. The card
        // collapses only through the usual collapse paths.
        refresh()
    }

    /** Resolve a saved tool id into what the tools grid shows. */
    private fun toolCell(id: String): ContentBinder.ToolCell? {
        // Upstream also resolves "mod:…" tool ids from add-on modules here. Omnity does not
        // bundle that ecosystem (its modules only serve a host signed with the upstream
        // release certificate), so a saved module id simply shows nothing.
        if (ToolCatalog.isApp(id)) {
            val pkg = ToolCatalog.appPackage(id)
            val icon = NotificationParser.appIcon(ctx, pkg) ?: return null
            return ContentBinder.ToolCell(id, NotificationParser.appLabel(ctx, pkg), icon, tint = false, active = false)
        }
        val d = ToolCatalog.def(id) ?: return null
        val active = when (id) {
            "torch" -> IslandRepository.torchOn.value
            "dnd" -> ctx.getSystemService(NotificationManager::class.java)?.currentInterruptionFilter.let { it != null && it != NotificationManager.INTERRUPTION_FILTER_ALL }
            else -> false
        }
        val label = if (active && d.activeLabel != null) d.activeLabel else d.label
        return ContentBinder.ToolCell(id, label, ContextCompat.getDrawable(ctx, d.icon), tint = true, active = active)
    }

    override fun tool(id: String) {
        haptic()
        fun global(action: Int) { collapse(); handler.postDelayed({ globalAction(action) }, 350) }
        when {
            id == "torch" -> { IslandTools.toggleTorch(ctx); handler.postDelayed({ collapse() }, 250) }
            id == "timer:custom" -> startInput(TOOLS_ID, "Minutes (e.g. 12)…") { txt ->
                txt.trim().toDoubleOrNull()?.takeIf { it > 0 }?.let { IslandTools.startTimer(ctx, (it * 60_000).toLong()) }
            }
            id.startsWith(ToolCatalog.TIMER_PREFIX) -> {
                id.removePrefix(ToolCatalog.TIMER_PREFIX).toLongOrNull()?.let { IslandTools.startTimer(ctx, it * 60_000) }
                collapse()
            }
            id == "stopwatch" -> { IslandTools.startStopwatch(ctx); collapse() }
            id == "screenshot" -> {
                collapse()
                handler.postDelayed({
                    globalAction(AccessibilityService.GLOBAL_ACTION_TAKE_SCREENSHOT)
                    handler.postDelayed({ captureScreenshotCard() }, 900)
                }, 450)
            }
            id == "search" -> startInput(TOOLS_ID, "Search…") { q ->
                val query = q.trim()
                if (query.isNotEmpty()) {
                    val intent = Intent(Intent.ACTION_WEB_SEARCH).apply {
                        putExtra("query", query)
                        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    }
                    if (!launchIntentTry(intent)) {
                        launchIntent(Intent(Intent.ACTION_VIEW, android.net.Uri.parse("https://duckduckgo.com/?q=" + android.net.Uri.encode(query))))
                    }
                }
            }
            id == "standby" -> { collapse(); launchIntent(Intent(ctx, com.darkian.omnity.dynamicisland.StandbyActivity::class.java)) }
            id == "recognize" -> {
                collapse()
                if (com.darkian.omnity.widget.RecognizeOverlay.usable(ctx)) {
                    com.darkian.omnity.widget.RecognizeOverlay.show(ctx)
                } else {
                    flash("What's this song?", "Turn on “Listen over other apps” in Settings › Playback, then try again")
                }
            }
            id == "note" -> startInput(TOOLS_ID, "Pin a note to the island…") { IslandTools.pinNote(ctx, it) }
            id == "inbox" -> openInboxPanel()
            id == "otp" -> copyLatestOtp()
            id == "digest" -> catchUp()
            id == "record" -> {
                // Screen recording (v1.11.3, from upstream's screen module): explicit
                // tap → CaptureActivity asks for permissions and Android's own
                // recording consent; tapping again while recording stops it.
                collapse()
                handler.postDelayed({
                    launchIntent(Intent(ctx, com.darkian.omnity.dynamicisland.recording.CaptureActivity::class.java))
                }, 350)
            }
            id == "lock" -> global(AccessibilityService.GLOBAL_ACTION_LOCK_SCREEN)
            id == "power" -> global(AccessibilityService.GLOBAL_ACTION_POWER_DIALOG)
            id == "recents" -> global(AccessibilityService.GLOBAL_ACTION_RECENTS)
            id == "split" -> global(AccessibilityService.GLOBAL_ACTION_TOGGLE_SPLIT_SCREEN)
            id == "shade" -> global(AccessibilityService.GLOBAL_ACTION_NOTIFICATIONS)
            id == "qs" -> global(AccessibilityService.GLOBAL_ACTION_QUICK_SETTINGS)
            id == "play" -> mediaKey(KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE)
            id == "next" -> mediaKey(KeyEvent.KEYCODE_MEDIA_NEXT)
            id == "prev" -> mediaKey(KeyEvent.KEYCODE_MEDIA_PREVIOUS)
            id == "wifi" -> { collapse(); launchIntent(Intent(Settings.Panel.ACTION_INTERNET_CONNECTIVITY)) }
            id == "bt" -> { collapse(); launchIntent(Intent(Settings.ACTION_BLUETOOTH_SETTINGS)) }
            id == "nfc" -> { collapse(); launchIntent(Intent(Settings.Panel.ACTION_NFC)) }
            id == "volume" -> { collapse(); launchIntent(Intent(Settings.Panel.ACTION_VOLUME)) }
            id == "ringer" -> cycleRinger()
            id == "dnd" -> toggleDnd()
            ToolCatalog.isApp(id) -> {
                collapse()
                ctx.packageManager.getLaunchIntentForPackage(ToolCatalog.appPackage(id))?.let { launchIntent(it) }
            }
        }
    }

    private fun mediaKey(code: Int) {
        val am = ctx.getSystemService(AudioManager::class.java) ?: return
        am.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, code))
        am.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_UP, code))
        rescheduleCollapse(3000)
    }

    private fun cycleRinger() {
        val am = ctx.getSystemService(AudioManager::class.java) ?: return
        val nm = ctx.getSystemService(NotificationManager::class.java)
        val next = when (am.ringerMode) {
            AudioManager.RINGER_MODE_NORMAL -> AudioManager.RINGER_MODE_VIBRATE
            AudioManager.RINGER_MODE_VIBRATE -> if (nm?.isNotificationPolicyAccessGranted == true) AudioManager.RINGER_MODE_SILENT else AudioManager.RINGER_MODE_NORMAL
            else -> AudioManager.RINGER_MODE_NORMAL
        }
        try { am.ringerMode = next } catch (_: Exception) {}
        collapse()
    }

    private fun toggleDnd() {
        val nm = ctx.getSystemService(NotificationManager::class.java) ?: return
        collapse()
        if (!nm.isNotificationPolicyAccessGranted) {
            flash("Allow Do Not Disturb access", "Find Dynamic Island in the list and switch it on")
            launchIntent(Intent(Settings.ACTION_NOTIFICATION_POLICY_ACCESS_SETTINGS))
            return
        }
        val on = nm.currentInterruptionFilter != NotificationManager.INTERRUPTION_FILTER_ALL
        nm.setInterruptionFilter(if (on) NotificationManager.INTERRUPTION_FILTER_ALL else NotificationManager.INTERRUPTION_FILTER_PRIORITY)
    }

    private fun copyLatestOtp() {
        Thread {
            val otp = InboxStore.latestOtp(ctx)
            handler.post {
                collapse()
                if (otp != null) {
                    ctx.getSystemService(ClipboardManager::class.java)?.setPrimaryClip(ClipData.newPlainText("OTP", otp))
                    flash("OTP $otp copied", "Paste it where you need it")
                } else flash("No recent OTP", "Nothing in the last 15 minutes")
            }
        }.start()
    }

    /** A short system-style glimpse in the island. */
    private fun flash(title: String, text: String) {
        val now = System.currentTimeMillis()
        IslandRepository.upsert(
            IslandActivity(
                id = "sys", kind = Kind.SYSTEM, packageName = ctx.packageName, title = title, text = text,
                icon = ContextCompat.getDrawable(ctx, R.drawable.symbol_info_rounded), tintIcon = true, accent = Colors.GREEN,
                compactText = title, expiresAt = now + 2600, contentHash = now.toInt(),
            )
        )
    }

    // ------------------------------------------------------------------ screenshot card (v1.11.2)

    /**
     * After the screenshot tool fires, find the capture the system just saved
     * and show it as an island card with Share/Edit/Copy (and Delete where
     * scoped storage allows it: screenshots belong to SystemUI, so on many
     * phones the delete asks the system to confirm or is refused — the card
     * says so instead of pretending).
     */
    private fun captureScreenshotCard() {
        Thread {
            val found = latestScreenshotUri()
            handler.post { if (found != null) showScreenshotCard(found) }
        }.start()
    }

    /** The newest screenshot-named image in MediaStore, when it is fresh. */
    private fun latestScreenshotUri(): android.net.Uri? = try {
        val resolver = ctx.contentResolver
        resolver.query(
            android.provider.MediaStore.Images.Media.EXTERNAL_CONTENT_URI,
            arrayOf(
                android.provider.MediaStore.Images.Media._ID,
                android.provider.MediaStore.Images.Media.DATE_ADDED,
            ),
            "${android.provider.MediaStore.Images.Media.DISPLAY_NAME} LIKE ?",
            arrayOf("%Screenshot%"),
            "${android.provider.MediaStore.Images.Media.DATE_ADDED} DESC",
        )?.use { cursor ->
            if (!cursor.moveToFirst()) null
            else if (cursor.getLong(1) < System.currentTimeMillis() / 1000 - 20) null
            else android.content.ContentUris.withAppendedId(android.provider.MediaStore.Images.Media.EXTERNAL_CONTENT_URI, cursor.getLong(0))
        }
    } catch (_: Exception) { null }

    private fun showScreenshotCard(uri: android.net.Uri) {
        val thumb = try {
            if (android.os.Build.VERSION.SDK_INT >= 29) ctx.contentResolver.loadThumbnail(uri, android.util.Size(320, 320), null)
            else null
        } catch (_: Exception) { null } ?: return
        val now = System.currentTimeMillis()
        IslandRepository.upsert(
            IslandActivity(
                id = "sys:screenshot", kind = Kind.SYSTEM, packageName = ctx.packageName,
                title = "Screenshot", text = "Saved to Pictures/Screenshots",
                icon = ContextCompat.getDrawable(ctx, R.drawable.di_ic_screenshot), tintIcon = true,
                image = thumb, accent = Colors.BLUE, compactText = "Shot",
                peek = true, peekMs = 6000,
                expiresAt = now + 30_000, contentHash = uri.hashCode(),
                actions = listOf(
                    IslandAction("Share", onClick = {
                        val send = Intent(Intent.ACTION_SEND).apply {
                            type = "image/*"
                            putExtra(Intent.EXTRA_STREAM, uri)
                            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
                        }
                        launchIntent(send)
                    }),
                    IslandAction("Edit", onClick = {
                        val edit = Intent(Intent.ACTION_EDIT).apply {
                            setDataAndType(uri, "image/*")
                            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
                        }
                        launchIntent(edit)
                    }),
                    IslandAction("Copy", onClick = {
                        ctx.getSystemService(ClipboardManager::class.java)
                            ?.setPrimaryClip(ClipData.newUri(ctx.contentResolver, "Screenshot", uri))
                        flash("Screenshot copied", "Paste it where you need it")
                    }),
                ),
            )
        )
    }

    // ------------------------------------------------------------------ inbox panel

    private fun openInboxPanel() {
        loadInbox()
        expand(INBOX_ID)
    }

    private fun loadInbox() {
        Thread {
            val list = InboxStore.query(ctx, limit = 60).distinctBy { it.pkg + "|" + it.title }.take(5)
            val unread = InboxStore.unreadCount(ctx)
            handler.post {
                inboxCache = list; inboxUnread = unread
                if (expandedId == INBOX_ID) { lastKey = ""; lastSig = ""; refresh() }
            }
        }.start()
    }

    /** Called when the inbox changes (new notification, cleared…). */
    fun onInboxChanged() {
        if (expandedId == INBOX_ID && input == null) loadInbox()
        refreshUnread(force = true)
    }

    override fun openInbox(e: InboxEntry) {
        haptic()
        InboxStore.markRead(ctx, e.id)
        collapse()
        val pi = InboxStore.liveIntents[e.key]
        if (pi != null) launch(pi, e.pkg) else ctx.packageManager.getLaunchIntentForPackage(e.pkg)?.let { launchIntent(it) }
    }

    override fun inboxAction(action: String) {
        haptic()
        when (action) {
            "clear" -> { InboxStore.clearAll(ctx); inboxCache = emptyList(); inboxUnread = 0; lastKey = ""; lastSig = ""; refresh(force = true) }
            "all" -> { collapse(); launchIntent(Intent(ctx, com.darkian.omnity.dynamicisland.InboxActivity::class.java)) }
        }
    }

    private fun isLocked() = prefs.privacyLock && ctx.getSystemService(KeyguardManager::class.java)?.isKeyguardLocked == true

    private fun launchIntentTry(intent: Intent): Boolean = try {
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        ctx.startActivity(intent)
        true
    } catch (_: Exception) { false }

    /** Start an activity from the overlay (works with Android 14+ background-start rules). */
    private fun launchIntent(intent: Intent) {
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        val pi = PendingIntent.getActivity(ctx, intent.hashCode(), intent, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        if (!sendPending(pi)) try { ctx.startActivity(intent) } catch (_: Exception) {}
    }

    override fun addTicker(t: () -> Unit) { tickers += t }

    override fun submitInput(text: String) {
        val i = input ?: return
        if (text.isNotBlank()) i.onSend(text.trim())
        endInput()
        if (inputFor != TOOLS_ID) primary?.takeIf { it.kind == Kind.MESSAGE }?.let { IslandRepository.remove(it.id) }
        collapse()
    }

    override fun cancelInput() {
        endInput()
        collapse()
    }

    private fun startInput(forId: String, hint: String, replyTo: Pair<String, String>? = null, onSend: (String) -> Unit) {
        handler.removeCallbacks(collapseRunnable)
        input = ContentBinder.InputState(hint, onSend, replyTo)
        inputFor = forId
        expandedId = forId
        stickyPeekId = null
        // Make the window focusable so the keyboard can type into it.
        params.flags = params.flags and WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE.inv()
        params.softInputMode = WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_VISIBLE or
            WindowManager.LayoutParams.SOFT_INPUT_ADJUST_NOTHING
        refresh(force = true)
        val et = input?.editText ?: return
        handler.postDelayed({
            et.requestFocus()
            ctx.getSystemService(InputMethodManager::class.java)?.showSoftInput(et, InputMethodManager.SHOW_IMPLICIT)
        }, 200)
    }

    // ---- "Catch me up" in the island (Smart Inbox, on-device AI Engine) ----

    private fun digestCard(title: String, text: String, actions: List<IslandAction>, done: Boolean, progress: Float? = null) = IslandActivity(
        id = DIGEST_ID, kind = Kind.LIVE, packageName = ctx.packageName, title = title, text = text,
        icon = ContextCompat.getDrawable(ctx, R.drawable.symbol_stars_rounded), tintIcon = true, accent = com.darkian.omnity.dynamicisland.core.Colors.PURPLE,
        compactText = if (done) "Catch-up" else "…", indeterminate = !done && progress == null, actions = actions,
        expiresAt = System.currentTimeMillis() + if (done) 120_000 else 600_000, contentHash = 7,
        onTap = { IslandRepository.remove(DIGEST_ID); launchIntent(Intent(ctx, com.darkian.omnity.dynamicisland.InboxActivity::class.java)) },
    )

    /** Draws Catch Me Up's state as an island card while the island is the one showing it. */
    private var digestShown = false
    private val digestListener = com.darkian.omnity.dynamicisland.core.ai.CatchUp.Listener { st -> if (digestShown) renderDigest(st) }

    private fun renderDigest(st: com.darkian.omnity.dynamicisland.core.ai.CatchUp.State) {
        val cu = com.darkian.omnity.dynamicisland.core.ai.CatchUp
        val openInbox = IslandAction("Open Inbox", onClick = { closeDigest(); launchIntent(Intent(ctx, com.darkian.omnity.dynamicisland.InboxActivity::class.java)) })
        val card = when (st) {
            is com.darkian.omnity.dynamicisland.core.ai.CatchUp.State.Working -> digestCard(
                "Catching Up · ${cu.elapsed(st)} s",
                st.text?.takeIf { it.isNotBlank() }?.let { com.darkian.omnity.dynamicisland.core.ai.SmartInbox.forIsland(it) } ?: cu.stepText(st),
                listOf(IslandAction("Cancel", onClick = { cu.cancel() })), false)
            is com.darkian.omnity.dynamicisland.core.ai.CatchUp.State.Done -> digestCard(
                if (st.unchanged) "Catch-Up · nothing new" else "Catch-Up · ${st.count} notifications",
                com.darkian.omnity.dynamicisland.core.ai.SmartInbox.forIsland(st.text),
                listOf(openInbox, IslandAction("Mark Read", onClick = { InboxStore.markAllRead(ctx); closeDigest() })), true)
            com.darkian.omnity.dynamicisland.core.ai.CatchUp.State.Empty -> digestCard("All Caught Up", "Nothing new in the last day.", listOf(openInbox), true)
            is com.darkian.omnity.dynamicisland.core.ai.CatchUp.State.Failed -> digestCard(st.title, st.message, when (st.reason) {
                com.darkian.omnity.dynamicisland.core.ai.CatchUp.Reason.BUSY, com.darkian.omnity.dynamicisland.core.ai.CatchUp.Reason.ERROR ->
                    listOf(IslandAction("Try Again", onClick = { cu.dismiss(); catchUp() }))
                com.darkian.omnity.dynamicisland.core.ai.CatchUp.Reason.OFF -> listOf(IslandAction("Settings", onClick = { closeDigest(); launchIntent(Intent(ctx, com.darkian.omnity.MainActivity::class.java)) }))
                else -> listOf(IslandAction("Not Available", onClick = { closeDigest(); flash("AI Engine not included", "Omnity doesn't bundle the on-device AI Engine module") }))
            }, true)
            com.darkian.omnity.dynamicisland.core.ai.CatchUp.State.Idle -> { closeDigest(); return }
        }
        IslandRepository.upsert(card)
    }

    private fun closeDigest() {
        digestShown = false
        com.darkian.omnity.dynamicisland.core.ai.CatchUp.removeListener(digestListener)
        IslandRepository.remove(DIGEST_ID)
        com.darkian.omnity.dynamicisland.core.ai.CatchUp.dismiss()
    }

    private fun catchUp() {
        val cu = com.darkian.omnity.dynamicisland.core.ai.CatchUp
        if (isLocked()) {
            IslandRepository.upsert(digestCard("Unlock to Catch Up", "Your catch-up includes message text, so it's hidden on the lock screen.", emptyList(), true))
            expand(DIGEST_ID); return
        }
        // Tapping again while it runs shows the running one; it never starts a second request.
        if (!cu.running) cu.start(ctx)
        if (!digestShown) { digestShown = true; cu.addListener(digestListener) } else renderDigest(cu.state)
        expand(DIGEST_ID)
    }

    // ---- Smart replies (optional, on-device AI Engine) ----
    // Upstream asks the AI Engine module here. That module only serves a host signed with
    // the upstream release certificate, so in Omnity it is never available: the binder never
    // shows the suggest chip (smartReplies below), and suggestReplies just explains why if
    // it is ever reached.
    override val smartReplies: Boolean get() = false

    override fun suggestReplies(input: ContentBinder.InputState) {
        android.widget.Toast.makeText(ctx, "Smart replies need the AI Engine module, which Omnity doesn't include", android.widget.Toast.LENGTH_SHORT).show()
    }

    private fun endInput() {
        input?.let { i -> if (i.loading) { i.loading = false; com.darkian.omnity.dynamicisland.core.ai.AiGate.release(REPLY_LABEL) } }
        input?.editText?.let { et ->
            ctx.getSystemService(InputMethodManager::class.java)?.hideSoftInputFromWindow(et.windowToken, 0)
        }
        input = null
        inputFor = null
        params.flags = params.flags or WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
        params.softInputMode = WindowManager.LayoutParams.SOFT_INPUT_ADJUST_NOTHING
        if (attached) applyWindow(root, params, touch = false)
    }

    // ------------------------------------------------------------------ launching

    private fun bgStartOptions() = ActivityOptions.makeBasic().apply {
        if (Build.VERSION.SDK_INT >= 34) {
            @Suppress("DEPRECATION")
            setPendingIntentBackgroundActivityStartMode(ActivityOptions.MODE_BACKGROUND_ACTIVITY_START_ALLOWED)
        }
    }.toBundle()

    private fun sendPending(pi: PendingIntent): Boolean = try {
        pi.send(ctx, 0, null, null, null, null, bgStartOptions())
        true
    } catch (e: Exception) {
        false
    }

    private fun launch(pi: PendingIntent?, pkg: String) {
        if (pi != null && sendPending(pi)) return
        try {
            ctx.packageManager.getLaunchIntentForPackage(pkg)?.let {
                it.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                ctx.startActivity(it)
            }
        } catch (_: Exception) {
        }
    }
}
