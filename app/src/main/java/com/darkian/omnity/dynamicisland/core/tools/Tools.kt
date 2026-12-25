// Adapted from Dynamic Island for Android (https://github.com/ajitpal/dynamic-island-android),
// MIT © 2026 Ajit Kumar Pal. See THIRD_PARTY_NOTICES.md.
package com.darkian.omnity.dynamicisland.core.tools

import com.darkian.omnity.R

/** What a tool needs beyond the core permissions. */
enum class ToolNeed { NONE, DND_ACCESS }

/**
 * A tool that can be placed in the island's tools panel.
 * Ids are stable strings saved in settings: "torch", "timer:5", "app:com.whatsapp" …
 * Phase 2 adds tools contributed by add-on modules ("mod:<module>/<tool>").
 */
class ToolDef(
    val id: String,
    val label: String,
    val icon: Int,
    val category: String,
    val need: ToolNeed = ToolNeed.NONE,
    val activeLabel: String? = null,
)

object ToolCatalog {
    const val APP_PREFIX = "app:"
    const val TIMER_PREFIX = "timer:"

    val builtIn: List<ToolDef> = listOf(
        ToolDef("torch", "Flashlight", R.drawable.di_ic_torch, "Everyday", activeLabel = "Light off"),
        ToolDef("screenshot", "Screenshot", R.drawable.di_ic_screenshot, "Everyday"),
        ToolDef("note", "Pin note", R.drawable.di_ic_note, "Everyday"),
        ToolDef("inbox", "Inbox", R.drawable.di_ic_inbox, "Everyday"),
        ToolDef("otp", "Copy OTP", R.drawable.di_ic_key, "Everyday"),
        ToolDef("digest", "Catch me up", R.drawable.di_ic_spark, "Everyday"),
        ToolDef("timer:1", "Timer 1m", R.drawable.di_ic_timer, "Timers"),
        ToolDef("timer:3", "Timer 3m", R.drawable.di_ic_timer, "Timers"),
        ToolDef("timer:5", "Timer 5m", R.drawable.di_ic_timer, "Timers"),
        ToolDef("timer:10", "Timer 10m", R.drawable.di_ic_timer, "Timers"),
        ToolDef("timer:25", "Focus 25m", R.drawable.di_ic_timer, "Timers"),
        ToolDef("timer:custom", "Timer…", R.drawable.di_ic_timer, "Timers"),
        ToolDef("stopwatch", "Stopwatch", R.drawable.di_ic_stopwatch, "Timers"),
        ToolDef("play", "Play / pause", R.drawable.di_ic_play, "Media"),
        ToolDef("next", "Next track", R.drawable.di_ic_next, "Media"),
        ToolDef("prev", "Previous", R.drawable.di_ic_prev, "Media"),
        ToolDef("volume", "Volume", R.drawable.di_ic_volume, "Sound"),
        ToolDef("search", "Search", R.drawable.di_ic_search, "Everyday"),
        ToolDef("standby", "Standby", R.drawable.di_ic_moon, "Everyday"),
        ToolDef("recognize", "What's this song?", R.drawable.di_ic_spark, "Media"),
        ToolDef("ringer", "Ring / vibrate", R.drawable.di_ic_bell, "Sound"),
        ToolDef("dnd", "Do Not Disturb", R.drawable.di_ic_moon, "Sound", ToolNeed.DND_ACCESS),
        ToolDef("wifi", "Internet", R.drawable.di_ic_wifi, "Connectivity"),
        ToolDef("bt", "Bluetooth", R.drawable.di_ic_bluetooth, "Connectivity"),
        ToolDef("nfc", "NFC", R.drawable.di_ic_nfc, "Connectivity"),
        ToolDef("lock", "Lock screen", R.drawable.di_ic_lock, "System"),
        ToolDef("power", "Power menu", R.drawable.di_ic_power, "System"),
        ToolDef("recents", "Recent apps", R.drawable.di_ic_recents, "System"),
        ToolDef("split", "Split screen", R.drawable.di_ic_split, "System"),
        ToolDef("shade", "Notifications", R.drawable.di_ic_bell, "System"),
        ToolDef("qs", "Quick settings", R.drawable.di_ic_tune, "System"),
    )

    const val DEFAULT = "torch,timer:1,timer:5,stopwatch,screenshot,note,inbox,otp,play,wifi,volume,dnd"

    fun def(id: String): ToolDef? = builtIn.firstOrNull { it.id == id }
    fun isApp(id: String) = id.startsWith(APP_PREFIX)
    fun appPackage(id: String) = id.removePrefix(APP_PREFIX)
    fun isKnown(id: String) = def(id) != null || (isApp(id) && appPackage(id).isNotBlank())
}

/** The user's tool arrangement, stored as a comma-separated list of ids. Pure Kotlin so it can be unit-tested. */
object ToolLayout {
    fun parse(raw: String?): List<String> =
        (raw ?: ToolCatalog.DEFAULT).split(',').map { it.trim() }.filter { it.isNotEmpty() }.distinct()

    fun join(ids: List<String>): String = ids.distinct().joinToString(",")

    fun pages(ids: List<String>, perPage: Int): List<List<String>> =
        if (ids.isEmpty()) listOf(emptyList()) else ids.chunked(perPage.coerceIn(3, 8))

    fun move(ids: List<String>, from: Int, to: Int): List<String> {
        if (from !in ids.indices || to !in ids.indices) return ids
        val m = ids.toMutableList(); val x = m.removeAt(from); m.add(to, x); return m
    }
}
