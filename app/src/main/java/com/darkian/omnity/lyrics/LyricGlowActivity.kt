package com.darkian.omnity.lyrics

import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Shader
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.util.TypedValue
import android.view.GestureDetector
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.darkian.omnity.data.lyrics.LyricLine
import com.darkian.omnity.data.settings.AppSettings
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.sin

/** LSS (Lyrical Screen Saver): an OLED-friendly, lyric-led lock-screen display. */
class LyricGlowActivity : ComponentActivity() {
    private lateinit var content: FrameLayout
    private lateinit var lyricsList: LinearLayout
    private lateinit var lyricsScroll: ScrollView
    private lateinit var tip: TextView
    private lateinit var metadata: TextView
    private lateinit var visualizer: EqualizerView
    private lateinit var backgroundGestures: GestureDetector
    private var renderedLines: List<LyricLine> = emptyList()
    private var latestNow: LyricsNow? = null
    private var lastCurrentIndex = -1
    private var activeLine: TextView? = null
    private var manualScroll = false
    private var shiftStep = 0
    private var tipIndex = 0
    private var glowPhase = 0f
    private var accent = 0xFFFFC857.toInt()
    private var accentSecondary = 0xFFFF8A65.toInt()
    private val shiftHandler = Handler(Looper.getMainLooper())
    private val tips = listOf(
        "Double-tap the background to exit LSS",
        "Recently streamed songs can play offline without downloading",
        "Tap a lyric line to correct its timing"
    )
    private val tipRotation = object : Runnable {
        override fun run() {
            if (!::tip.isInitialized) return
            tipIndex = (tipIndex + 1) % tips.size
            tip.text = tips[tipIndex]
            shiftHandler.postDelayed(this, 7_000L)
        }
    }
    private val antiBurnInShift = object : Runnable {
        override fun run() {
            if (!::content.isInitialized) return
            val offsets = arrayOf(
                0f to 0f, 1.5f to 0f, 1.5f to 1.5f, 0f to 1.5f,
                -1.5f to 1.5f, -1.5f to 0f, -1.5f to -1.5f, 0f to -1.5f, 1.5f to -1.5f,
            )
            val (x, y) = offsets[shiftStep++ % offsets.size]
            val density = resources.displayMetrics.density
            content.translationX = x * density
            content.translationY = y * density
            shiftHandler.postDelayed(this, 30_000L)
        }
    }
    private val lyricGlowPulse = object : Runnable {
        override fun run() {
            val line = activeLine ?: return
            glowPhase += 0.10f
            val wave = (sin(glowPhase) + 1f) / 2f
            line.setShadowLayer(dp(10 + (wave * 13).toInt()).toFloat(), 0f, 0f, accent)
            shiftHandler.postDelayed(this, 55L)
        }
    }

    private fun dp(value: Int) = (value * resources.displayMetrics.density).toInt()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
            setShowWhenLocked(true)
            setTurnScreenOn(true)
        } else {
            @Suppress("DEPRECATION")
            window.addFlags(WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED or WindowManager.LayoutParams.FLAG_TURN_SCREEN_ON)
        }
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        window.setBackgroundDrawable(ColorDrawable(Color.BLACK))
        @Suppress("DEPRECATION")
        window.decorView.systemUiVisibility = (
            View.SYSTEM_UI_FLAG_FULLSCREEN or View.SYSTEM_UI_FLAG_HIDE_NAVIGATION or
                View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY or View.SYSTEM_UI_FLAG_LAYOUT_STABLE or
                View.SYSTEM_UI_FLAG_LOW_PROFILE
            )

        val themeSettings = AppSettings.theme.value
        // Use the user's configured accent seed by default; when Material You is
        // enabled, the activity theme's resolved accent follows the wallpaper palette.
        accent = themeSettings.seedColor
        val accentValue = TypedValue()
        if (themeSettings.dynamicColor && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
            theme.resolveAttribute(android.R.attr.colorAccent, accentValue, true)
        ) {
            accent = accentValue.data
        }
        val hsv = FloatArray(3)
        Color.colorToHSV(accent, hsv)
        val hueShift = when (themeSettings.paletteStyle.name) {
            "Expressive" -> 72f
            "FruitSalad" -> 48f
            "Vibrant" -> 28f
            "Fidelity" -> 16f
            "Neutral" -> 8f
            "Monochrome" -> 0f
            else -> 12f
        }
        hsv[0] = (hsv[0] + hueShift) % 360f
        if (themeSettings.paletteStyle.name == "Monochrome") hsv[1] = 0.12f
        accentSecondary = Color.HSVToColor(hsv)

        val root = FrameLayout(this).apply {
            setBackgroundColor(Color.BLACK)
            isFocusable = true
            isFocusableInTouchMode = true
        }
        backgroundGestures = GestureDetector(this, object : GestureDetector.SimpleOnGestureListener() {
            override fun onDown(e: MotionEvent) = true
            override fun onDoubleTap(e: MotionEvent): Boolean {
                finish()
                return true
            }
        })

        content = FrameLayout(this).apply {
            setPadding(dp(28), dp(22), dp(28), dp(12))
        }
        tip = TextView(this).apply {
            text = tips.first()
            setTextColor(0x80FFFFFF.toInt())
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
            typeface = Typeface.create("sans-serif-light", Typeface.NORMAL)
            gravity = Gravity.CENTER
            maxLines = 1
        }
        lyricsScroll = ScrollView(this).apply {
            isFillViewport = true
            overScrollMode = View.OVER_SCROLL_NEVER
            isVerticalScrollBarEnabled = false
        }
        lyricsList = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setPadding(0, dp(24), 0, dp(24))
        }
        lyricsScroll.addView(lyricsList, FrameLayout.LayoutParams(-1, -2))
        var downY = 0f
        val touchSlop = ViewConfiguration.get(this).scaledTouchSlop
        lyricsScroll.setOnTouchListener { _, event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> downY = event.y
                MotionEvent.ACTION_MOVE -> if (abs(event.y - downY) > touchSlop) manualScroll = true
            }
            false
        }
        metadata = TextView(this).apply {
            setTextColor(0x80FFFFFF.toInt())
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            gravity = Gravity.CENTER
            maxLines = 1
            ellipsize = android.text.TextUtils.TruncateAt.END
            includeFontPadding = false
            letterSpacing = 0.10f
        }
        visualizer = EqualizerView().apply { setAccent(accent) }
        // Keep the lyric viewport deliberately compact: the active line and its
        // neighbours are the visual focus, while the full list remains swipe-scrollable.
        content.addView(
            tip,
            FrameLayout.LayoutParams(-1, dp(30), Gravity.TOP or Gravity.CENTER_HORIZONTAL),
        )
        content.addView(
            lyricsScroll,
            FrameLayout.LayoutParams(-1, dp(270), Gravity.CENTER),
        )
        val footer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
        }
        footer.addView(metadata, LinearLayout.LayoutParams(-1, dp(30)))
        footer.addView(visualizer, LinearLayout.LayoutParams(-1, dp(58)))
        content.addView(
            footer,
            FrameLayout.LayoutParams(-1, dp(88), Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL),
        )
        root.addView(content, FrameLayout.LayoutParams(-1, -1, Gravity.CENTER))
        setContentView(root)

        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                LyricGlow.now.collect { render(it) }
            }
        }
    }

    override fun dispatchTouchEvent(event: MotionEvent): Boolean {
        if (!isOnLyricLine(event.rawX, event.rawY)) backgroundGestures.onTouchEvent(event)
        return super.dispatchTouchEvent(event)
    }

    private fun isOnLyricLine(x: Float, y: Float): Boolean {
        if (!::lyricsList.isInitialized) return false
        for (index in 0 until lyricsList.childCount) {
            val line = lyricsList.getChildAt(index)
            val location = IntArray(2)
            line.getLocationOnScreen(location)
            if (x >= location[0] && x <= location[0] + line.width &&
                y >= location[1] && y <= location[1] + line.height
            ) return true
        }
        return false
    }

    private fun render(now: LyricsNow?) {
        latestNow = now
        val lines = now?.lines.orEmpty()
        if (lines != renderedLines || (lines.isEmpty() && lyricsList.childCount == 0)) {
            renderedLines = lines
            lastCurrentIndex = -1
            lyricsList.removeAllViews()
            activeLine = null
            if (lines.isEmpty()) {
                lyricsList.addView(TextView(this).apply {
                    text = "Waiting for synced lyrics…"
                    setTextColor(0x99FFFFFF.toInt())
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 18f)
                    typeface = Typeface.create("sans-serif-light", Typeface.NORMAL)
                    gravity = Gravity.CENTER
                    textAlignment = View.TEXT_ALIGNMENT_CENTER
                }, LinearLayout.LayoutParams(-1, -2))
            }
            lines.forEach { line ->
                val lineView = TextView(this).apply {
                    text = line.text
                    setTextColor(0x72FFFFFF)
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 21f)
                    typeface = Typeface.create("sans-serif", Typeface.NORMAL)
                    gravity = Gravity.CENTER
                    textAlignment = View.TEXT_ALIGNMENT_CENTER
                    includeFontPadding = false
                    setPadding(0, dp(13), 0, dp(13))
                    maxLines = 3
                    setLineSpacing(dp(2).toFloat(), 1f)
                    val lineGestures = GestureDetector(this@LyricGlowActivity, object : GestureDetector.SimpleOnGestureListener() {
                        override fun onDown(e: MotionEvent) = true
                        override fun onSingleTapConfirmed(e: MotionEvent): Boolean {
                            correctOffset(line.startMs)
                            return true
                        }
                        override fun onDoubleTap(e: MotionEvent): Boolean {
                            correctOffset(line.startMs)
                            return true
                        }
                    })
                    setOnTouchListener { _, event -> lineGestures.onTouchEvent(event) }
                }
                lyricsList.addView(lineView, LinearLayout.LayoutParams(-1, -2))
            }
        }

        val currentIndex = now?.currentIndex ?: -1
        if (currentIndex != lastCurrentIndex && currentIndex >= 0 && currentIndex < lyricsList.childCount) {
            shiftHandler.removeCallbacks(lyricGlowPulse)
            activeLine = null
            val active = lyricsList.getChildAt(currentIndex) as TextView
            for (i in 0 until lyricsList.childCount) {
                (lyricsList.getChildAt(i) as? TextView)?.apply {
                    val selected = i == currentIndex
                    setTextColor(if (selected) accent else 0x72FFFFFF)
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, if (selected) 27f else 21f)
                    typeface = Typeface.create(if (selected) "sans-serif-black" else "sans-serif-medium", Typeface.NORMAL)
                    letterSpacing = if (selected) -0.015f else 0f
                    setShadowLayer(0f, 0f, 0f, Color.TRANSPARENT)
                    paint.shader = null
                }
            }
            activeLine = active
            active.setTextColor(Color.WHITE)
            active.post {
                val activeTextWidth = active.paint.measureText(active.text.toString())
                val activeTextLeft = ((active.width - activeTextWidth) / 2f).coerceAtLeast(0f)
                active.paint.shader = LinearGradient(
                    activeTextLeft, 0f, activeTextLeft + maxOf(dp(90).toFloat(), activeTextWidth),
                    0f, accent, accentSecondary, Shader.TileMode.CLAMP,
                )
                active.invalidate()
            }
            shiftHandler.post(lyricGlowPulse)
            visualizer.setAccent(accent)
            if (!manualScroll) lyricsScroll.post {
                lyricsScroll.smoothScrollTo(0, (active.top - (lyricsScroll.height - active.height) / 2).coerceAtLeast(0))
            }
            lastCurrentIndex = currentIndex
        }
        metadata.text = listOfNotNull(
            now?.title?.takeIf { it.isNotBlank() },
            now?.artist?.takeIf { it.isNotBlank() }
        ).joinToString("  ·  ").uppercase()
    }

    private fun correctOffset(lineStartMs: Long) {
        val now = latestNow ?: return
        AppSettings.setLyricsOffset(now.videoId, now.positionMs - lineStartMs)
        Toast.makeText(this, "Lyrics timing corrected", Toast.LENGTH_SHORT).show()
    }

    override fun onStart() {
        super.onStart()
        LyricGlow.onActivityStarted(this)
        shiftHandler.postDelayed(antiBurnInShift, 30_000L)
        shiftHandler.postDelayed(tipRotation, 7_000L)
        shiftHandler.post(lyricGlowPulse)
    }

    override fun onStop() {
        shiftHandler.removeCallbacks(antiBurnInShift)
        shiftHandler.removeCallbacks(tipRotation)
        shiftHandler.removeCallbacks(lyricGlowPulse)
        LyricGlow.onActivityStopped(this)
        super.onStop()
    }

    /** Animated, restrained equalizer bars; purely decorative and independent of playback timing. */
    private inner class EqualizerView : View(this@LyricGlowActivity) {
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        private var phase = 0f
        private var tint = accent

        fun setAccent(color: Int) {
            tint = color
            invalidate()
        }

        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            val count = 36
            val gap = width.toFloat() / (count * 1.8f)
            val barWidth = gap * 0.8f
            val baseY = height.toFloat()
            for (i in 0 until count) {
                val envelope = sin((i.toFloat() / (count - 1)) * Math.PI).toFloat()
                val movement = (sin(phase + i * 0.57f) + 1f) / 2f
                val barHeight = dp(5) + (height * 0.78f * envelope * (0.18f + movement * 0.82f))
                paint.color = tint
                paint.alpha = (35 + envelope * 125).toInt()
                val left = i * gap + (gap - barWidth) / 2f
                canvas.drawRoundRect(left, baseY - barHeight, left + barWidth, baseY, barWidth / 2f, barWidth / 2f, paint)
            }
            phase += 0.11f
            if (isShown) postInvalidateDelayed(65L)
        }
    }
}
