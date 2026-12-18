package com.darkian.omnity.lyrics

import android.content.Context
import android.content.Intent
import android.os.PowerManager
import com.darkian.omnity.data.settings.AppSettings
import java.lang.ref.WeakReference
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * A lock-screen lyrics experience, not a system AOD integration. When the display turns off
 * during playback, this opens a black, very dim activity over the keyguard. It deliberately
 * uses the same overlay permission as FloatingLyrics because Android restricts background
 * activity launches; the permission is requested from the LyricGlow setting.
 *
 * The activity is only launched on a screen-off transition. Turning the display off while
 * LyricGlow is already visible suppresses another launch until the next screen-on transition,
 * so pressing the power button to dismiss it really turns the display off.
 */
object LyricGlow : LyricsOutlet {
    override val minIntervalMs = 100L

    private val _now = MutableStateFlow<LyricsNow?>(null)
    val now: StateFlow<LyricsNow?> = _now.asStateFlow()

    @Volatile private var wantedNow = false
    @Volatile private var activityVisible = false
    @Volatile private var suppressedUntilScreenOn = false
    private var activity = WeakReference<LyricGlowActivity>(null)

    override fun wanted(context: Context, playing: Boolean): Boolean {
        val wanted = AppSettings.lyrics.value.lyricGlow && playing && FloatingLyrics.allowed(context)
        wantedNow = wanted
        return wanted
    }

    override fun show(context: Context, now: LyricsNow?) {
        if (!wantedNow) {
            _now.value = null
            activity.get()?.finish()
            return
        }

        val interactive = context.getSystemService(PowerManager::class.java)?.isInteractive != false
        if (interactive) {
            // The screen-on broadcast is also the reset that permits the next screen-off launch.
            suppressedUntilScreenOn = false
            if (activityVisible) _now.value = now
            return
        }

        if (suppressedUntilScreenOn || now == null) {
            if (activityVisible) _now.value = now
            return
        }

        _now.value = now
        if (!activityVisible) {
            val intent = Intent(context, LyricGlowActivity::class.java).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP)
            }
            // Android/OEM background-start policy can still refuse this. Never interfere with playback.
            runCatching { context.startActivity(intent) }
        }
    }

    internal fun onActivityStarted(screen: LyricGlowActivity) {
        activity = WeakReference(screen)
        activityVisible = true
        suppressedUntilScreenOn = false
        // The activity may have turned the display back on; resume the line clock immediately.
        LyricsOutside.poke()
    }

    internal fun onActivityStopped(screen: LyricGlowActivity) {
        if (activity.get() === screen) activity.clear()
        activityVisible = false
        val interactive = screen.getSystemService(PowerManager::class.java)?.isInteractive != false
        if (!interactive) suppressedUntilScreenOn = true
    }
}
