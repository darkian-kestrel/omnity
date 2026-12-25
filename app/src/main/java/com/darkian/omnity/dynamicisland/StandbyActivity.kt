// Adapted from Dynamic Island for Android (https://github.com/ajitpal/dynamic-island-android),
// MIT © 2026 Ajit Kumar Pal. See THIRD_PARTY_NOTICES.md.
//
// v1.11.2 Standby: a full-screen bedside/nightstand screen in the spirit of
// Dotch's standby pages, built natively here (no Dotch code or assets).
// Pages: clock, calendar + weather, and now-playing. Weather comes from
// Open-Meteo for the city named in Settings › Dynamic Island › Standby
// (no location permission, no account); with no city set the page says so
// instead of guessing. The screen stays on while this activity is up; it
// runs only while the user keeps it open (or the charging reminder the
// user launches it from), so it does not drain the battery in the background.
package com.darkian.omnity.dynamicisland

import android.app.Activity
import android.content.ComponentName
import android.media.MediaMetadata
import android.media.session.MediaController
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.WindowInsets
import android.view.WindowManager
import android.widget.LinearLayout
import android.widget.TextView
import com.darkian.omnity.dynamicisland.core.Prefs
import com.darkian.omnity.dynamicisland.core.StandbyWeather
import com.darkian.omnity.dynamicisland.service.IslandNotificationListener
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Locale

class StandbyActivity : Activity() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val handler = Handler(Looper.getMainLooper())
    private lateinit var prefs: Prefs

    private lateinit var clockPage: LinearLayout
    private lateinit var calendarPage: LinearLayout
    private lateinit var musicPage: LinearLayout
    private lateinit var clockText: TextView
    private lateinit var dateText: TextView
    private lateinit var batteryText: TextView
    private lateinit var weatherText: TextView
    private lateinit var nowTitle: TextView
    private lateinit var nowArtist: TextView
    private val tabs = LinkedHashMap<String, TextView>()

    private val tick = object : Runnable {
        override fun run() {
            tickClock()
            tickMusic()
            handler.postDelayed(this, 1000)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        prefs = Prefs(this)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        requestedOrientation = android.content.pm.ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(0xFF000000.toInt())
            setPadding(dp(20), dp(16), dp(20), dp(12))
        }
        root.setOnApplyWindowInsetsListener { v, insets ->
            val bars = insets.getInsets(WindowInsets.Type.systemBars())
            v.setPadding(dp(20), bars.top + dp(12), dp(20), bars.bottom + dp(10))
            insets
        }

        clockPage = page()
        clockText = bigText(64f)
        dateText = bigText(20f)
        batteryText = smallText(16f)
        clockPage.addView(clockText)
        clockPage.addView(dateText)
        clockPage.addView(batteryText)

        calendarPage = page()
        calendarPage.addView(bigText(22f).apply { text = monthTitle() })
        calendarPage.addView(monthGrid())
        weatherText = smallText(18f)
        calendarPage.addView(weatherText)
        loadWeather()

        musicPage = page()
        nowTitle = bigText(26f)
        nowArtist = smallText(18f)
        musicPage.addView(nowTitle)
        musicPage.addView(nowArtist)
        val controls = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER }
        controls.addView(controlButton("⏮ Previous") { transport { it.skipToPrevious() } })
        controls.addView(controlButton("⏯ Play / pause") { transport { tc -> if (isPlayingNow()) tc.pause() else tc.play() } })
        controls.addView(controlButton("⏭ Next") { transport { it.skipToNext() } })
        musicPage.addView(controls, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(16) })

        root.addView(clockPage, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f))
        root.addView(calendarPage, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f))
        root.addView(musicPage, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f))

        val tabRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER }
        listOf("Clock" to clockPage, "Calendar" to calendarPage, "Music" to musicPage).forEach { (label, page) ->
            val tv = TextView(this).apply {
                text = label
                setTextColor(0xFFAEAEB2.toInt())
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
                setPadding(dp(18), dp(10), dp(18), dp(10))
                isClickable = true
                setOnClickListener { showPage(page) }
            }
            tabs[label] = tv
            tabRow.addView(tv)
        }
        root.addView(tabRow)

        setContentView(root)
        showPage(clockPage)
        tick.run()
    }

    override fun onDestroy() {
        handler.removeCallbacks(tick)
        scope.cancel()
        super.onDestroy()
    }

    private fun page() = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        gravity = Gravity.CENTER
    }

    private fun bigText(sp: Float) = TextView(this).apply {
        setTextColor(0xFFFFFFFF.toInt())
        setTextSize(TypedValue.COMPLEX_UNIT_SP, sp)
        gravity = Gravity.CENTER
        includeFontPadding = false
    }

    private fun smallText(sp: Float) = TextView(this).apply {
        setTextColor(0xFFAEAEB2.toInt())
        setTextSize(TypedValue.COMPLEX_UNIT_SP, sp)
        gravity = Gravity.CENTER
        includeFontPadding = false
        setPadding(0, dp(6), 0, 0)
    }

    private fun controlButton(label: String, click: () -> Unit) = TextView(this).apply {
        text = label
        setTextColor(0xFFFFFFFF.toInt())
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f)
        setPadding(dp(16), dp(12), dp(16), dp(12))
        isClickable = true
        setOnClickListener { click() }
    }

    private fun showPage(page: View) {
        clockPage.visibility = if (page === clockPage) View.VISIBLE else View.GONE
        calendarPage.visibility = if (page === calendarPage) View.VISIBLE else View.GONE
        musicPage.visibility = if (page === musicPage) View.VISIBLE else View.GONE
        tabs.forEach { (label, tv) ->
            val active = (label == "Clock" && page === clockPage) || (label == "Calendar" && page === calendarPage) || (label == "Music" && page === musicPage)
            tv.setTextColor(if (active) 0xFFFFFFFF.toInt() else 0xFFAEAEB2.toInt())
        }
    }

    private fun tickClock() {
        val now = Calendar.getInstance()
        val fmt = java.text.DateFormat.getTimeInstance(java.text.DateFormat.SHORT, Locale.getDefault())
        clockText.text = fmt.format(now.time)
        dateText.text = SimpleDateFormat("EEEE, d MMMM", Locale.getDefault()).format(now.time)
        val bm = getSystemService(android.os.BatteryManager::class.java)
        val level = bm?.getIntProperty(android.os.BatteryManager.BATTERY_PROPERTY_CAPACITY) ?: -1
        batteryText.text = if (level >= 0) "Battery $level%${if (bm?.isCharging == true) " · Charging" else ""}" else ""
    }

    private fun monthTitle(): String {
        val now = Calendar.getInstance()
        return SimpleDateFormat("MMMM yyyy", Locale.getDefault()).format(now.time)
    }

    private fun monthGrid(): View {
        val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val now = Calendar.getInstance()
        val first = (now.clone() as Calendar).apply { set(Calendar.DAY_OF_MONTH, 1) }
        val startDow = first.get(Calendar.DAY_OF_WEEK) - Calendar.SUNDAY // 0=Sunday
        val daysInMonth = first.getActualMaximum(Calendar.DAY_OF_MONTH)
        val today = now.get(Calendar.DAY_OF_MONTH)
        fun cell(text: String, bold: Boolean, accent: Boolean): TextView = TextView(this).apply {
            this.text = text
            gravity = Gravity.CENTER
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
            setTextColor(if (accent) 0xFF0A84FF.toInt() else 0xFFD1D1D6.toInt())
            if (bold) typeface = android.graphics.Typeface.DEFAULT_BOLD
        }
        // Header row
        val head = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        listOf("S", "M", "T", "W", "T", "F", "S").forEach { head.addView(cell(it, true, false), LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)) }
        col.addView(head)
        var day = 1
        var weekOffset = startDow
        while (day <= daysInMonth) {
            val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
            for (colIdx in 0..6) {
                if (colIdx < weekOffset && day == 1) {
                    row.addView(cell("", false, false), LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
                } else if (day <= daysInMonth) {
                    row.addView(cell(day.toString(), day == today, day == today), LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
                    day++
                } else {
                    row.addView(cell("", false, false), LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
                }
            }
            weekOffset = 0
            col.addView(row)
        }
        return col
    }

    private fun loadWeather() {
        val city = prefs.standbyCity
        if (city.isBlank()) {
            weatherText.text = "Weather off — name a city in Settings › Dynamic Island › Standby"
            return
        }
        weatherText.text = "Weather for $city…"
        scope.launch {
            val result = runCatching { fetchWeather(city) }.getOrNull()
            weatherText.text = result ?: "Weather unavailable for $city right now"
        }
    }

    private suspend fun fetchWeather(city: String): String? = withContext(Dispatchers.IO) {
        val geo = JSONObject(get(StandbyWeather.geocodeUrl(city)))
        val hit = geo.optJSONArray("results")?.optJSONObject(0) ?: return@withContext null
        val lat = hit.optDouble("latitude")
        val lon = hit.optDouble("longitude")
        val name = hit.optString("name", city)
        val forecast = JSONObject(get(StandbyWeather.forecastUrl(lat, lon)))
        val current = forecast.optJSONObject("current") ?: return@withContext null
        val temp = current.optDouble("temperature_2m", Double.NaN)
        val code = current.optInt("weather_code", -1)
        if (temp.isNaN()) null else "$name · ${temp.toInt()}° · ${StandbyWeather.label(code)}"
    }

    private fun get(url: String): String {
        val conn = (URL(url).openConnection() as HttpURLConnection).apply {
            connectTimeout = 8000; readTimeout = 8000; requestMethod = "GET"
            setRequestProperty("Accept", "application/json")
        }
        return try {
            conn.inputStream.bufferedReader().use { it.readText() }
        } finally { conn.disconnect() }
    }

    private fun activeController(): MediaController? = try {
        val msm = getSystemService(MediaSessionManager::class.java)
        val component = ComponentName(this, IslandNotificationListener::class.java)
        val sessions = msm?.getActiveSessions(component).orEmpty()
        sessions.firstOrNull { it.playbackState?.state == PlaybackState.STATE_PLAYING }
            ?: sessions.firstOrNull()
    } catch (_: Exception) { null }

    private fun isPlayingNow(): Boolean =
        activeController()?.playbackState?.state == PlaybackState.STATE_PLAYING

    private fun transport(action: (android.media.session.MediaController.TransportControls) -> Unit) {
        activeController()?.transportControls?.let(action)
        handler.postDelayed({ tickMusic() }, 300)
    }

    private fun tickMusic() {
        val c = activeController()
        if (c == null) {
            nowTitle.text = "Nothing playing"
            nowArtist.text = if (DynamicIslandAccess.notificationAccessGranted(this)) "Play something in any music app" else "Turn on notification access in Settings › Dynamic Island to see what's playing"
            return
        }
        val meta: MediaMetadata? = c.metadata
        val title = meta?.getString(MediaMetadata.METADATA_KEY_TITLE)
            ?: meta?.getString(MediaMetadata.METADATA_KEY_DISPLAY_TITLE)
        val artist = meta?.getString(MediaMetadata.METADATA_KEY_ARTIST)
            ?: meta?.getString(MediaMetadata.METADATA_KEY_ALBUM_ARTIST)
        nowTitle.text = title ?: "Nothing playing"
        nowArtist.text = artist ?: (c.packageName ?: "")
    }

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()
}
