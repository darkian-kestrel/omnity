// Adapted from Dynamic Island for Android (https://github.com/ajitpal/dynamic-island-android),
// MIT © 2026 Ajit Kumar Pal. See THIRD_PARTY_NOTICES.md.
//
// v1.11.2 edge panel (Dotch-inspired, Omnity's own implementation): a thin
// handle on the right edge that opens a small panel of tools and pinned
// apps. Off by default. Clipboard shows only the current clip when Android
// lets a background service read it (Android 10+ restricts background
// clipboard reads; history is not available to a non-foreground app, so no
// history is promised). People/contacts need READ_CONTACTS, which Omnity
// does not hold for the island, so contacts are not offered here.
package com.darkian.omnity.dynamicisland.ui

import android.accessibilityservice.AccessibilityService
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import com.darkian.omnity.dynamicisland.StandbyActivity
import com.darkian.omnity.dynamicisland.core.IslandTools
import com.darkian.omnity.dynamicisland.core.NotificationParser
import com.darkian.omnity.dynamicisland.core.Prefs
import com.darkian.omnity.dynamicisland.core.tools.ToolCatalog

/** Hosts the edge handle and its panel in accessibility-overlay windows. */
class EdgePanel(
    base: Context,
    private val prefs: Prefs,
    private val globalAction: (Int) -> Boolean,
) {
    private val ctx = base
    private val wm = base.getSystemService(WindowManager::class.java)
    private val handler = Handler(Looper.getMainLooper())
    private var handleAttached = false
    private var panelAttached = false

    private val handle = FrameLayout(ctx).apply {
        background = GradientDrawable().apply {
            cornerRadius = dp(10f)
            setColor(0x59FFFFFF)
        }
        isClickable = true
        contentDescription = "Edge panel"
        setOnClickListener { openPanel() }
    }
    private val handleParams = WindowManager.LayoutParams(
        dp(14), dp(150),
        WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
        WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
            WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
        PixelFormat.TRANSLUCENT,
    ).apply {
        gravity = Gravity.END or Gravity.CENTER_VERTICAL
        title = "IslandEdgeHandle"
    }

    private val panel = FrameLayout(ctx)
    private val panelParams = WindowManager.LayoutParams(
        dp(270), WindowManager.LayoutParams.WRAP_CONTENT,
        WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
        WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
            WindowManager.LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH or
            WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL,
        PixelFormat.TRANSLUCENT,
    ).apply {
        gravity = Gravity.END or Gravity.CENTER_VERTICAL
        x = dp(6)
        title = "IslandEdgePanel"
    }

    fun attach() {
        if (handleAttached) return
        try {
            wm.addView(handle, handleParams)
            handleAttached = true
        } catch (_: Exception) {}
    }

    fun detach() {
        closePanel()
        if (handleAttached) try { wm.removeView(handle) } catch (_: Exception) {}
        handleAttached = false
    }

    private fun openPanel() {
        panel.removeAllViews()
        panel.background = GradientDrawable().apply {
            // v1.11.6: under the Nothing global theme the panel takes the
            // shared token surface/radius/outline (light mode included).
            if (prefs.globalTheme == com.darkian.omnity.data.settings.GlobalTheme.NOTHING) {
                val t = prefs.designTokens
                cornerRadius = dp(t.radiusCard)
                setColor(t.popoverBg)
                setStroke(dp(1), t.outline)
            } else {
                cornerRadius = dp(24f)
                setColor(0xF20A0A0C.toInt())
            }
        }
        panel.clipToOutline = true
        val col = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(14), dp(16), dp(14))
        }
        col.addView(label("Edge panel", 16f, true))
        clipboardRow()?.let { col.addView(it) }
        col.addView(label("Tools", 12f, false).apply { setPadding(0, dp(12), 0, dp(4)) })

        fun row(title: String, sub: String? = null, click: () -> Unit) {
            val r = LinearLayout(ctx).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(6), dp(9), dp(6), dp(9))
                isClickable = true
                contentDescription = title
                setOnClickListener { click() }
            }
            r.addView(label(title, 15f, false))
            if (!sub.isNullOrBlank()) r.addView(label(sub, 12f, false).apply { setTextColor(if (prefs.globalTheme == com.darkian.omnity.data.settings.GlobalTheme.NOTHING) prefs.designTokens.onSurfaceVariant else 0xFFAEAEB2.toInt()) })
            col.addView(r)
        }
        fun act(action: Int) { closePanel(); handler.postDelayed({ globalAction(action) }, 250) }
        row("Flashlight") { IslandTools.toggleTorch(ctx) }
        row("Screenshot") { act(AccessibilityService.GLOBAL_ACTION_TAKE_SCREENSHOT) }
        row("Standby") { closePanel(); launch(Intent(ctx, StandbyActivity::class.java)) }
        row("What's this song?") {
            closePanel()
            if (com.darkian.omnity.widget.RecognizeOverlay.usable(ctx)) {
                com.darkian.omnity.widget.RecognizeOverlay.show(ctx)
            }
        }
        row("Recent apps") { act(AccessibilityService.GLOBAL_ACTION_RECENTS) }
        row("Notifications") { act(AccessibilityService.GLOBAL_ACTION_NOTIFICATIONS) }
        row("Quick Settings") { act(AccessibilityService.GLOBAL_ACTION_QUICK_SETTINGS) }
        row("Split screen") { act(AccessibilityService.GLOBAL_ACTION_TOGGLE_SPLIT_SCREEN) }
        row("Lock screen") { act(AccessibilityService.GLOBAL_ACTION_LOCK_SCREEN) }

        val pinned = prefs.tools.filter { ToolCatalog.isApp(it) }
        if (pinned.isNotEmpty()) {
            col.addView(label("Pinned apps", 12f, false).apply { setPadding(0, dp(12), 0, dp(4)) })
            pinned.forEach { id ->
                val pkg = ToolCatalog.appPackage(id)
                row(NotificationParser.appLabel(ctx, pkg), pkg) {
                    closePanel()
                    ctx.packageManager.getLaunchIntentForPackage(pkg)?.let { launch(it) }
                }
            }
        }
        panel.addView(col)
        if (!panelAttached) {
            try { wm.addView(panel, panelParams); panelAttached = true } catch (_: Exception) {}
        }
        panel.setOnTouchListener { _, e ->
            if (e.actionMasked == MotionEvent.ACTION_OUTSIDE) closePanel()
            false
        }
    }

    private fun closePanel() {
        if (panelAttached) try { wm.removeView(panel) } catch (_: Exception) {}
        panelAttached = false
    }

    /** Current clipboard text when Android allows the read; null hides the row. */
    private fun clipboardRow(): View? {
        val clip = try {
            ctx.getSystemService(ClipboardManager::class.java)?.primaryClip
        } catch (_: Exception) { null } ?: return null
        val text = (0 until clip.itemCount).firstNotNullOfOrNull { i ->
            clip.getItemAt(i).coerceToText(ctx)?.toString()
        }?.trim() ?: return null
        if (text.isEmpty()) return null
        val shown = if (text.length > 90) text.take(90) + "…" else text
        return LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(6), dp(9), dp(6), dp(9))
            isClickable = true
            contentDescription = "Clipboard: $shown. Tap to copy again"
            setOnClickListener {
                ctx.getSystemService(ClipboardManager::class.java)
                    ?.setPrimaryClip(ClipData.newPlainText("Omnity clipboard", text))
            }
        }.also {
            it.addView(label("Clipboard now", 12f, false).apply { setTextColor(if (prefs.globalTheme == com.darkian.omnity.data.settings.GlobalTheme.NOTHING) prefs.designTokens.onSurfaceVariant else 0xFFAEAEB2.toInt()) })
            it.addView(label(shown, 14f, false))
        }
    }

    private fun launch(intent: Intent) {
        try {
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            ctx.startActivity(intent)
        } catch (_: Exception) {}
    }

    private fun label(text: String, sp: Float, bold: Boolean) = TextView(ctx).apply {
        this.text = text
        if (prefs.globalTheme == com.darkian.omnity.data.settings.GlobalTheme.NOTHING) {
            setTextColor(prefs.designTokens.onSurface)
            typeface = runCatching {
                androidx.core.content.res.ResourcesCompat.getFont(
                    ctx,
                    if (sp <= 12.5f) com.darkian.omnity.R.font.space_mono_regular else com.darkian.omnity.R.font.space_grotesk,
                )
            }.getOrNull()?.let { if (bold) android.graphics.Typeface.create(it, android.graphics.Typeface.BOLD) else it }
                ?: if (bold) android.graphics.Typeface.DEFAULT_BOLD else android.graphics.Typeface.DEFAULT
        } else {
            setTextColor(0xFFFFFFFF.toInt())
            if (bold) typeface = android.graphics.Typeface.DEFAULT_BOLD
        }
        textSize = sp
        includeFontPadding = false
    }

    private fun dp(v: Int) = (v * ctx.resources.displayMetrics.density).toInt()
    private fun dp(v: Float) = (v * ctx.resources.displayMetrics.density)
}
