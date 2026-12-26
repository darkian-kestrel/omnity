// Adapted from Dynamic Island for Android (https://github.com/ajitpal/dynamic-island-android),
// MIT © 2026 Ajit Kumar Pal. See THIRD_PARTY_NOTICES.md.
//
// Compatibility adaptation: upstream's InboxActivity is an AppCompat activity with a
// RecyclerView (swipe-to-delete), Material chips/buttons/dialogs and a Material bottom
// sheet for Catch Me Up. Omnity bundles none of the Material Components library, so this
// port keeps the same behaviour — search, filter chips, day headers, tap to open,
// long-press for copy/delete, mark-all-read, clear-all with confirmation, Catch Me Up —
// with platform views. Posting a notification anywhere is unchanged.
package com.darkian.omnity.dynamicisland

import android.app.Activity
import android.app.ActivityOptions
import android.app.AlertDialog
import android.content.ClipData
import android.content.ClipboardManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.Editable
import android.text.TextWatcher
import android.text.format.DateUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.WindowInsets
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import com.darkian.omnity.dynamicisland.core.NotificationParser
import com.darkian.omnity.dynamicisland.core.Prefs
import com.darkian.omnity.dynamicisland.core.ai.CatchUp
import com.darkian.omnity.dynamicisland.core.ai.SmartInbox
import com.darkian.omnity.dynamicisland.core.inbox.InboxEntry
import com.darkian.omnity.dynamicisland.core.inbox.InboxFilter
import com.darkian.omnity.dynamicisland.core.inbox.InboxStore
import com.darkian.omnity.dynamicisland.ui.circle
import com.darkian.omnity.dynamicisland.ui.dp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Calendar

/** Every notification you received, until you clear it. Search, filter, tap to open, long-press for copy/delete. */
class InboxActivity : Activity() {
    companion object { const val EXTRA_CATCH_UP = "catchUp" }

    private var filter = InboxFilter.ALL
    private var search = ""
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private lateinit var listCol: LinearLayout
    private lateinit var empty: TextView
    private lateinit var count: TextView
    private val chipViews = mutableListOf<Pair<InboxFilter, TextView>>()

    // v1.11.6: under the Nothing global theme this page takes the shared
    // design tokens (background/surface/foreground/muted, token typefaces);
    // under Omnity it keeps its existing dark surfaces exactly.
    private val tokens by lazy { Prefs(this).designTokens }
    private val nothingTheme get() = tokens.theme == com.darkian.omnity.data.settings.GlobalTheme.NOTHING
    private val colBg get() = if (nothingTheme) tokens.background else 0xFF000000.toInt()
    private val colFg get() = if (nothingTheme) tokens.onSurface else 0xFFFFFFFF.toInt()
    private val colFg2 get() = if (nothingTheme) tokens.onSurfaceVariant else 0xFFAEAEB2.toInt()
    private val colHint get() = if (nothingTheme) tokens.muted else 0xFF8E8E93.toInt()
    private val colSurface get() = if (nothingTheme) tokens.surfaceVariant else 0xFF1C1C1E.toInt()
    private val colSurface2 get() = if (nothingTheme) tokens.surfaceContainerHigh else 0xFF2C2C2E.toInt()
    private val colAccent get() = if (nothingTheme) tokens.primary else 0xFF0A84FF.toInt()

    private fun tokenTypeface(bold: Boolean): android.graphics.Typeface {
        if (!nothingTheme) return if (bold) android.graphics.Typeface.DEFAULT_BOLD else android.graphics.Typeface.DEFAULT
        val base = runCatching {
            androidx.core.content.res.ResourcesCompat.getFont(this, com.darkian.omnity.R.font.space_grotesk)
        }.getOrNull() ?: return if (bold) android.graphics.Typeface.DEFAULT_BOLD else android.graphics.Typeface.DEFAULT
        return if (bold) android.graphics.Typeface.create(base, android.graphics.Typeface.BOLD) else base
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(12), dp(16), 0)
            setBackgroundColor(colBg)
        }
        root.setOnApplyWindowInsetsListener { v, insets ->
            val bars = insets.getInsets(WindowInsets.Type.systemBars())
            v.setPadding(dp(16), bars.top + dp(12), dp(16), bars.bottom)
            insets
        }
        root.addView(TextView(this).apply {
            text = "Inbox"; setTextColor(colFg)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 30f)
            typeface = if (nothingTheme) tokenTypeface(bold = true) else android.graphics.Typeface.create(typeface, android.graphics.Typeface.BOLD)
        })
        count = TextView(this).apply {
            setTextColor(colFg2); alpha = 0.8f; setPadding(0, dp(2), 0, dp(10))
        }
        root.addView(count)

        val searchBox = EditText(this).apply {
            hint = "Search notifications"
            setHintTextColor(colHint)
            setTextColor(colFg)
            setSingleLine(true)
            setBackgroundColor(colSurface)
            setPadding(dp(12), dp(10), dp(12), dp(10))
        }
        searchBox.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun afterTextChanged(s: Editable?) { search = s?.toString().orEmpty(); reload() }
        })
        root.addView(searchBox, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT,
        ).apply { bottomMargin = dp(8) })

        val chipsRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        InboxFilter.entries.forEach { f ->
            val chip = TextView(this).apply {
                text = f.label
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
                setPadding(dp(14), dp(8), dp(14), dp(8))
                setMinHeight(dp(40))
                gravity = Gravity.CENTER
                setOnClickListener { filter = f; refreshChips(); reload() }
            }
            chipViews += f to chip
            chipsRow.addView(chip, LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT,
            ).apply { marginEnd = dp(8) })
        }
        refreshChips()
        root.addView(HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false; addView(chipsRow)
        })

        val actions = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        actions.addView(actionButton("Mark all read") {
            InboxStore.markAllRead(this)
            Toast.makeText(this, "Marked all as read", Toast.LENGTH_SHORT).show()
        }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = dp(8) })
        actions.addView(actionButton("Clear all") {
            AlertDialog.Builder(this)
                .setTitle("Clear the whole inbox?")
                .setMessage("This deletes every saved notification from Dynamic Island. Your apps' own notifications are not affected.")
                .setPositiveButton("Clear") { _, _ -> InboxStore.clearAll(this) }
                .setNegativeButton("Cancel", null)
                .show()
        }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        root.addView(actions, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT,
        ).apply { topMargin = dp(8) })

        if (Prefs(this).smartDigest) {
            root.addView(actionButton("✨ Catch Me Up") { catchUp() },
                LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT,
                ).apply { topMargin = dp(8) })
        }

        empty = TextView(this).apply {
            text = "Nothing here yet.\nNotifications you receive will be kept here until you clear them."
            setTextColor(colFg2)
            gravity = Gravity.CENTER; alpha = 0.7f; setPadding(0, dp(60), 0, 0); visibility = View.GONE
        }
        root.addView(empty)

        listCol = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val scroll = ScrollView(this).apply { addView(listCol); clipToPadding = false }
        root.addView(scroll, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f,
        ))

        setContentView(root)
        scope.launch { InboxStore.version.collect { reload() } }
        if (savedInstanceState == null && intent.getBooleanExtra(EXTRA_CATCH_UP, false) && Prefs(this).smartDigest) {
            Handler(Looper.getMainLooper()).post { catchUp() }
        }
    }

    private fun actionButton(label: String, onClick: () -> Unit): TextView = TextView(this).apply {
        text = label
        setTextColor(colFg)
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
        gravity = Gravity.CENTER
        setPadding(dp(12), dp(12), dp(12), dp(12))
        setBackgroundColor(colSurface2)
        setOnClickListener { onClick() }
        isClickable = true
    }

    private fun refreshChips() {
        chipViews.forEach { (f, chip) ->
            val on = f == filter
            chip.setTextColor(if (on) (if (nothingTheme) tokens.onPrimary else colFg) else colFg2)
            chip.setBackgroundColor(if (on) colAccent else colSurface2)
        }
    }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }

    private fun reload() {
        scope.launch {
            val items = withContext(Dispatchers.IO) { InboxStore.query(this@InboxActivity, filter, search) }
            val unread = items.count { !it.read }
            count.text = "${items.size} notification${if (items.size == 1) "" else "s"} · $unread unread · kept for ${Prefs(this@InboxActivity).inboxDays} days"
            rebuildList(items)
            empty.visibility = if (items.isEmpty()) View.VISIBLE else View.GONE
        }
    }

    private fun rebuildList(items: List<InboxEntry>) {
        listCol.removeAllViews()
        var lastDay = ""
        for (e in items) {
            val day = dayLabel(e.posted)
            if (day != lastDay) {
                lastDay = day
                listCol.addView(TextView(this).apply {
                    text = day.uppercase()
                    setTextColor(colFg2); alpha = 0.7f
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
                    setPadding(dp(4), dp(18), 0, dp(6))
                })
            }
            listCol.addView(itemView(e))
        }
    }

    private fun itemView(e: InboxEntry): LinearLayout {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.TOP
            setPadding(dp(4), dp(10), dp(4), dp(10))
        }
        val tv = TypedValue()
        theme.resolveAttribute(android.R.attr.selectableItemBackground, tv, true)
        row.setBackgroundResource(tv.resourceId)
        val icon = ImageView(this).apply {
            setImageDrawable(NotificationParser.appIcon(context, e.pkg))
        }
        row.addView(icon, LinearLayout.LayoutParams(dp(36), dp(36)).apply { marginEnd = dp(12); topMargin = dp(2) })
        val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        col.addView(TextView(this).apply {
            text = "${e.app} · ${DateUtils.getRelativeTimeSpanString(e.posted, System.currentTimeMillis(), DateUtils.MINUTE_IN_MILLIS)}" +
                (e.otp?.let { " · OTP $it" } ?: "")
            setTextColor(colFg2); alpha = 0.7f
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
        })
        col.addView(TextView(this).apply {
            text = e.title.ifBlank { e.app }
            setTextColor(colFg)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
            typeface = if (nothingTheme) tokenTypeface(bold = true) else android.graphics.Typeface.create(typeface, android.graphics.Typeface.BOLD)
            maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END
        })
        col.addView(TextView(this).apply {
            text = e.text
            setTextColor(colFg); alpha = 0.8f
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            maxLines = 3; ellipsize = android.text.TextUtils.TruncateAt.END
            visibility = if (e.text.isBlank()) View.GONE else View.VISIBLE
        })
        row.addView(col, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        row.addView(View(this).apply {
            background = circle(colAccent)
            visibility = if (e.read) View.INVISIBLE else View.VISIBLE
        }, LinearLayout.LayoutParams(dp(8), dp(8)).apply { marginStart = dp(8); topMargin = dp(8) })
        row.setOnClickListener { open(e) }
        row.setOnLongClickListener {
            AlertDialog.Builder(this)
                .setTitle(e.title.ifBlank { e.app })
                .setItems(arrayOf(if (e.otp != null) "Copy OTP" else "Copy text", "Delete")) { _, which ->
                    if (which == 0) copy(e) else InboxStore.delete(this, e.id)
                }
                .show()
            true
        }
        row.contentDescription = "${e.title}. ${e.text}"
        return row
    }

    private fun open(e: InboxEntry) {
        InboxStore.markRead(this, e.id)
        val pi = InboxStore.liveIntents[e.key]
        if (pi != null) {
            try {
                val opts = ActivityOptions.makeBasic().apply {
                    if (Build.VERSION.SDK_INT >= 34) {
                        @Suppress("DEPRECATION")
                        setPendingIntentBackgroundActivityStartMode(ActivityOptions.MODE_BACKGROUND_ACTIVITY_START_ALLOWED)
                    }
                }.toBundle()
                pi.send(this, 0, null, null, null, null, opts); return
            } catch (_: Exception) {}
        }
        packageManager.getLaunchIntentForPackage(e.pkg)?.let {
            startActivity(it.addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK))
        } ?: Toast.makeText(this, "Can't open ${e.app}", Toast.LENGTH_SHORT).show()
    }

    private fun copy(e: InboxEntry) {
        val txt = e.otp ?: "${e.title}\n${e.text}"
        getSystemService(ClipboardManager::class.java)?.setPrimaryClip(ClipData.newPlainText("notification", txt))
        Toast.makeText(this, if (e.otp != null) "OTP copied" else "Copied", Toast.LENGTH_SHORT).show()
    }

    /**
     * Catch Me Up as a dialog. Starting it while one is already running shows the running
     * one. In Omnity there is no AI Engine module (it only serves a host signed with the
     * upstream release certificate), so this ends at the engine-unavailable state — the
     * same sheet upstream draws, with that explained instead of an engine to open.
     */
    private var catchDialog: AlertDialog? = null
    private var catchBody: TextView? = null

    private fun catchUp() {
        if (catchDialog?.isShowing == true) return
        val body = TextView(this).apply {
            setTextColor(colFg)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
            setPadding(dp(20), dp(8), dp(20), dp(8))
        }
        catchBody = body
        val listener = CatchUp.Listener { st -> renderCatchState(st) }
        val dialog = AlertDialog.Builder(this)
            .setTitle("Catch Me Up")
            .setView(FrameLayout(this).apply {
                addView(ScrollView(this@InboxActivity).apply { addView(body) })
            })
            .setNegativeButton("Cancel") { _, _ -> CatchUp.cancel() }
            .setPositiveButton("Done") { _, _ -> }
            .create()
        dialog.setOnDismissListener {
            CatchUp.removeListener(listener)
            if (!CatchUp.running) CatchUp.dismiss()
            catchDialog = null; catchBody = null
        }
        catchDialog = dialog
        if (!CatchUp.running) CatchUp.start(this)
        CatchUp.addListener(listener)
        dialog.show()
    }

    private fun renderCatchState(st: CatchUp.State) {
        val body = catchBody ?: return
        body.text = when (st) {
            is CatchUp.State.Working -> st.text?.takeIf { it.isNotBlank() }?.let { SmartInbox.forIsland(it) } ?: CatchUp.stepText(st)
            is CatchUp.State.Done -> SmartInbox.forIsland(st.text)
            CatchUp.State.Empty -> "Nothing new in the last day."
            is CatchUp.State.Failed -> "${st.title}\n\n${st.message}"
            CatchUp.State.Idle -> ""
        }
    }

    private fun dayLabel(t: Long): String {
        val now = Calendar.getInstance(); val c = Calendar.getInstance().apply { timeInMillis = t }
        val sameYear = now.get(Calendar.YEAR) == c.get(Calendar.YEAR)
        return when {
            sameYear && now.get(Calendar.DAY_OF_YEAR) == c.get(Calendar.DAY_OF_YEAR) -> "Today"
            sameYear && now.get(Calendar.DAY_OF_YEAR) - c.get(Calendar.DAY_OF_YEAR) == 1 -> "Yesterday"
            else -> DateUtils.formatDateTime(this, t, DateUtils.FORMAT_SHOW_DATE or DateUtils.FORMAT_SHOW_WEEKDAY)
        }
    }
}
