package com.darkian.omnity.lyrics

import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import android.util.TypedValue
import androidx.activity.ComponentActivity
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.launch

/**
 * A deliberately simple, OLED-friendly lyric display. This is an AOD-like lock-screen
 * activity; it is not Samsung's native AOD and keeps the display awake at very low brightness.
 */
class LyricGlowActivity : ComponentActivity() {
    private lateinit var currentLine: TextView
    private lateinit var nextLine: TextView
    private lateinit var content: LinearLayout
    private val shiftHandler = Handler(Looper.getMainLooper())
    private var shiftStep = 0
    private val antiBurnInShift = object : Runnable {
        override fun run() {
            if (!::content.isInitialized) return
            // Move the static text by a few physical pixels periodically on OLED displays.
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

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
            setShowWhenLocked(true)
            setTurnScreenOn(true)
        } else {
            @Suppress("DEPRECATION")
            window.addFlags(
                WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED or
                    WindowManager.LayoutParams.FLAG_TURN_SCREEN_ON
            )
        }

        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        window.setBackgroundDrawable(ColorDrawable(Color.BLACK))
        window.attributes = window.attributes.apply { screenBrightness = 0.015f }
        @Suppress("DEPRECATION")
        window.decorView.systemUiVisibility = (
            View.SYSTEM_UI_FLAG_FULLSCREEN or
                View.SYSTEM_UI_FLAG_HIDE_NAVIGATION or
                View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY or
                View.SYSTEM_UI_FLAG_LAYOUT_STABLE or
                View.SYSTEM_UI_FLAG_LOW_PROFILE
            )

        val density = resources.displayMetrics.density
        fun dp(value: Int) = (value * density).toInt()
        val root = FrameLayout(this).apply {
            setBackgroundColor(Color.BLACK)
            setPadding(dp(32), dp(32), dp(32), dp(32))
            isFocusable = true
            isFocusableInTouchMode = true
            setOnClickListener { finish() }
        }
        content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
        }
        val brand = TextView(this).apply {
            text = "OMNITY  ·  LYRICGLOW"
            setTextColor(0xFF777777.toInt())
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 10f)
            letterSpacing = 0.18f
            gravity = Gravity.CENTER
        }
        currentLine = TextView(this).apply {
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 27f)
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            gravity = Gravity.CENTER
            textAlignment = View.TEXT_ALIGNMENT_CENTER
            includeFontPadding = false
            maxLines = 4
        }
        nextLine = TextView(this).apply {
            setTextColor(0xFF777777.toInt())
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 18f)
            typeface = Typeface.create("sans-serif", Typeface.NORMAL)
            gravity = Gravity.CENTER
            textAlignment = View.TEXT_ALIGNMENT_CENTER
            includeFontPadding = false
            maxLines = 3
        }
        content.addView(brand, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(38) })
        content.addView(currentLine, LinearLayout.LayoutParams(-1, -2))
        content.addView(nextLine, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(24) })
        root.addView(content, FrameLayout.LayoutParams(-1, -1, Gravity.CENTER))
        setContentView(root)

        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                LyricGlow.now.collect { now ->
                    currentLine.text = now?.current?.text ?: "Waiting for synced lyrics…"
                    nextLine.text = now?.next?.text.orEmpty()
                    nextLine.visibility = if (now?.next == null) View.GONE else View.VISIBLE
                }
            }
        }
    }

    override fun onStart() {
        super.onStart()
        LyricGlow.onActivityStarted(this)
        shiftHandler.postDelayed(antiBurnInShift, 30_000L)
    }

    override fun onStop() {
        shiftHandler.removeCallbacks(antiBurnInShift)
        LyricGlow.onActivityStopped(this)
        super.onStop()
    }
}
