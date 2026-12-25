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

    // Icons are Omnity's own symbol_* set (ui/theme/AppIcons) wherever it has
    // the glyph — play/pause/skip, queue, repeat family, volume, search,
    // timer, stars, bell, wifi, tune, split, lock, pin, bedtime (Standby) and
    // do-not-disturb. The remaining di_* vectors (torch, screenshot, inbox,
    // OTP key, stopwatch, bluetooth, NFC, airplane, alarm, wifi-off,
    // lock-open, power, recents, record, live, hotspot) are upstream vectors
    // kept only where Omnity's set has no equivalent glyph (v1.11.3).
    val builtIn: List<ToolDef> = listOf(
        ToolDef("torch", "Flashlight", R.drawable.di_ic_torch, "Everyday", activeLabel = "Light off"),
        ToolDef("screenshot", "Screenshot", R.drawable.di_ic_screenshot, "Everyday"),
        ToolDef("note", "Pin note", R.drawable.symbol_keep_rounded, "Everyday"),
        ToolDef("inbox", "Inbox", R.drawable.di_ic_inbox, "Everyday"),
        ToolDef("otp", "Copy OTP", R.drawable.di_ic_key, "Everyday"),
        ToolDef("digest", "Catch me up", R.drawable.symbol_stars_rounded, "Everyday"),
        ToolDef("timer:1", "Timer 1m", R.drawable.symbol_timer_rounded, "Timers"),
        ToolDef("timer:3", "Timer 3m", R.drawable.symbol_timer_rounded, "Timers"),
        ToolDef("timer:5", "Timer 5m", R.drawable.symbol_timer_rounded, "Timers"),
        ToolDef("timer:10", "Timer 10m", R.drawable.symbol_timer_rounded, "Timers"),
        ToolDef("timer:25", "Focus 25m", R.drawable.symbol_timer_rounded, "Timers"),
        ToolDef("timer:custom", "Timer…", R.drawable.symbol_timer_rounded, "Timers"),
        ToolDef("stopwatch", "Stopwatch", R.drawable.di_ic_stopwatch, "Timers"),
        ToolDef("play", "Play / pause", R.drawable.symbol_play_arrow_rounded, "Media"),
        ToolDef("next", "Next track", R.drawable.symbol_skip_next_rounded, "Media"),
        ToolDef("prev", "Previous", R.drawable.symbol_skip_previous_rounded, "Media"),
        ToolDef("volume", "Volume", R.drawable.symbol_volume_up_rounded, "Sound"),
        ToolDef("search", "Search", R.drawable.symbol_search_rounded, "Everyday"),
        ToolDef("standby", "Standby", R.drawable.symbol_bedtime_rounded, "Everyday"),
        ToolDef("recognize", "What's this song?", R.drawable.symbol_stars_rounded, "Media"),
        ToolDef("ringer", "Ring / vibrate", R.drawable.symbol_notifications_rounded, "Sound"),
        ToolDef("dnd", "Do Not Disturb", R.drawable.symbol_do_not_disturb_on_outline_rounded, "Sound", ToolNeed.DND_ACCESS),
        ToolDef("wifi", "Internet", R.drawable.symbol_wifi_rounded, "Connectivity"),
        ToolDef("bt", "Bluetooth", R.drawable.di_ic_bluetooth, "Connectivity"),
        ToolDef("nfc", "NFC", R.drawable.di_ic_nfc, "Connectivity"),
        ToolDef("lock", "Lock screen", R.drawable.symbol_lock, "System"),
        ToolDef("power", "Power menu", R.drawable.di_ic_power, "System"),
        ToolDef("recents", "Recent apps", R.drawable.di_ic_recents, "System"),
        ToolDef("split", "Split screen", R.drawable.symbol_vertical_split_rounded, "System"),
        ToolDef("shade", "Notifications", R.drawable.symbol_notifications_rounded, "System"),
        ToolDef("qs", "Quick settings", R.drawable.symbol_tune_rounded, "System"),
        ToolDef("record", "Record screen", R.drawable.di_ic_record, "System"),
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
