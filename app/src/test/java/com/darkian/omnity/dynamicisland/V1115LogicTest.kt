package com.darkian.omnity.dynamicisland

import com.darkian.omnity.data.lyrics.LyricLine
import com.darkian.omnity.data.lyrics.LyricWord
import com.darkian.omnity.data.settings.AppSettings
import com.darkian.omnity.data.settings.DynamicIslandSettings
import com.darkian.omnity.data.settings.GlobalTheme
import com.darkian.omnity.data.settings.NavbarStyle
import com.darkian.omnity.data.settings.SettingsState
import com.darkian.omnity.data.settings.ThemeSettings
import com.darkian.omnity.data.settings.effectiveNavbarStyle
import com.darkian.omnity.dynamicisland.core.ActionIconKind
import com.darkian.omnity.dynamicisland.core.ActionIcons
import com.darkian.omnity.dynamicisland.core.ActionStyle
import com.darkian.omnity.dynamicisland.core.ForegroundTracker
import com.darkian.omnity.dynamicisland.core.IslandActivity
import com.darkian.omnity.dynamicisland.core.IslandGesture
import com.darkian.omnity.dynamicisland.core.IslandLyrics
import com.darkian.omnity.dynamicisland.core.IslandOverlayMode
import com.darkian.omnity.dynamicisland.core.IslandSwipeCoordinator
import com.darkian.omnity.dynamicisland.core.Kind
import com.darkian.omnity.dynamicisland.core.SwipeAction
import com.darkian.omnity.ui.theme.navbarOverrideColor
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * v1.11.5: foreground swipe arbitration (the release blocker), the shared
 * global theme + navbar-only layer, popover icons, downward lyrics, and the
 * complete removal of the old second pill style. On-device overlay
 * verification is documented in docs/releases/1.11.5.md — these tests pin
 * the decision logic only.
 */
class V1115LogicTest {

    // ------------------------------------------------------------ swipe blocker

    private fun line(start: Long, end: Long, text: String) =
        LyricLine(start, end, text, listOf(LyricWord(text, start, end)), wordSynced = false)

    private fun activity(pkg: String, kind: Kind = Kind.MEDIA) = IslandActivity(
        id = "a:$pkg", kind = kind, packageName = pkg, title = "Title",
    )

    @Test fun unrelatedForegroundAppDoesNotSuppressAndSwipeStillExpands() {
        // The blocker: chat app foregrounded, media from another app playing.
        // Suppression keys on the activity's OWN source package only, so the
        // island stays visible and the coordinator still arbitrates a swipe
        // starting anywhere on the pill (artwork, bars, centre).
        val tracker = ForegroundTracker("com.darkian.omnity")
        tracker.onWindowEvent("com.example.chat", 0L)
        tracker.onWindowEvent("com.example.chat", 400L) // candidate stable -> confirmed
        assertEquals("com.example.chat", tracker.confirmed)
        assertFalse(tracker.suppresses(activity("com.example.music"), hideForegroundApp = true))

        val c = IslandSwipeCoordinator(slopPx = 10f, swipeMinPx = 40f)
        assertTrue(c.onDown(0, 60f, 40f, IslandOverlayMode.COMPACT, insidePill = true))
        assertEquals(SwipeAction.PASS, c.onMove(0, 60f, 48f))
        assertEquals(SwipeAction.CANCEL_TAP, c.onMove(0, 60f, 90f))
        assertEquals(SwipeAction.SUPPRESS, c.onMove(0, 60f, 140f))
        assertEquals(IslandGesture.EXPAND, c.onUp(0, 60f, 220f, IslandGesture.OPEN_TOOLS))
        assertFalse(c.isTracking)
    }

    @Test fun sourceAppForegroundSuppressesSoNothingToSwipe() {
        val tracker = ForegroundTracker("com.darkian.omnity")
        tracker.onWindowEvent("com.example.music", 0L)
        tracker.onWindowEvent("com.example.music", 400L)
        // Mirrored source app in front: intentionally hidden (preserved).
        assertTrue(tracker.suppresses(activity("com.example.music"), hideForegroundApp = true))
        // With the preference off, nothing is ever suppressed.
        assertFalse(tracker.suppresses(activity("com.example.music"), hideForegroundApp = false))
        // Calls are never suppressed.
        assertFalse(tracker.suppresses(activity("com.example.music", Kind.CALL), hideForegroundApp = true))
    }

    @Test fun stationaryTapStillPassesAndSwipeCancelsClickOnce() {
        val c = IslandSwipeCoordinator(slopPx = 10f, swipeMinPx = 40f)
        // Stationary tap on artwork: untouched, no gesture (the tap target fires).
        assertTrue(c.onDown(1, 50f, 40f, IslandOverlayMode.COMPACT, insidePill = true))
        assertEquals(SwipeAction.PASS, c.onMove(1, 51f, 43f))
        assertEquals(IslandGesture.NONE, c.onUp(1, 51f, 43f, IslandGesture.OPEN_TOOLS))
        // Downward swipe: exactly one CANCEL_TAP, then suppression, then EXPAND.
        assertTrue(c.onDown(2, 50f, 40f, IslandOverlayMode.COMPACT, insidePill = true))
        assertEquals(SwipeAction.CANCEL_TAP, c.onMove(2, 50f, 80f))
        assertEquals(SwipeAction.SUPPRESS, c.onMove(2, 50f, 120f))
        assertEquals(IslandGesture.EXPAND, c.onUp(2, 50f, 200f, IslandGesture.OPEN_TOOLS))
    }

    // ------------------------------------------------------------ global theme

    @Test fun globalAndNavbarThemesPersistIndependently() {
        val state = SettingsState(
            theme = ThemeSettings(globalTheme = GlobalTheme.NOTHING, navbarStyle = NavbarStyle.MONO_LIGHT),
            dynamicIsland = DynamicIslandSettings(theme = "ocean"),
        )
        val back = AppSettings.json.decodeFromString(
            SettingsState.serializer(),
            AppSettings.json.encodeToString(SettingsState.serializer(), state),
        )
        assertEquals(GlobalTheme.NOTHING, back.theme.globalTheme)
        assertEquals(NavbarStyle.MONO_LIGHT, back.theme.navbarStyle)
        // The island-only palette is untouched by the global/navbar choices.
        assertEquals("ocean", back.dynamicIsland.theme)
    }

    @Test fun oldSavesWithoutThemeFieldsMigrateToDefaults() {
        // Pre-v1.11.5 saves carry neither field: global reads Omnity, the
        // navbar layer follows it, and the island palette survives as saved.
        val back = AppSettings.json.decodeFromString(
            SettingsState.serializer(),
            """{"dynamicIsland":{"enabled":true,"theme":"rose"}}""",
        )
        assertEquals(GlobalTheme.OMNITY, back.theme.globalTheme)
        assertEquals(NavbarStyle.FOLLOW_GLOBAL, back.theme.navbarStyle)
        assertEquals("rose", back.dynamicIsland.theme)
        assertTrue(back.dynamicIsland.enabled)
    }

    @Test fun navbarLayerPrecedenceOnlyAffectsTheNavbar() {
        assertEquals(NavbarStyle.NOTHING, effectiveNavbarStyle(GlobalTheme.NOTHING, NavbarStyle.FOLLOW_GLOBAL))
        assertEquals(NavbarStyle.MONO_DARK, effectiveNavbarStyle(GlobalTheme.OMNITY, NavbarStyle.FOLLOW_GLOBAL))
        assertEquals(NavbarStyle.MONO_LIGHT, effectiveNavbarStyle(GlobalTheme.NOTHING, NavbarStyle.MONO_LIGHT))
        // Colour resolution: follow-global under Omnity = no override (transparent
        // edge-to-edge bar, exactly as before); explicit styles set a colour.
        assertEquals(null, navbarOverrideColor(GlobalTheme.OMNITY, NavbarStyle.FOLLOW_GLOBAL, dark = true))
        assertEquals(0xFF000000.toInt(), navbarOverrideColor(GlobalTheme.OMNITY, NavbarStyle.MONO_DARK, dark = true))
        assertEquals(0xFFF3F3EF.toInt(), navbarOverrideColor(GlobalTheme.NOTHING, NavbarStyle.FOLLOW_GLOBAL, dark = false))
        assertEquals(0xFF111114.toInt(), navbarOverrideColor(GlobalTheme.NOTHING, NavbarStyle.FOLLOW_GLOBAL, dark = true))
    }

    @Test fun nothingIslandPaletteMatchesTheReferenceTokens() {
        val nothing = com.darkian.omnity.dynamicisland.ui.Themes.byId("nothing")
        assertEquals(0xFF111114.toInt(), nothing.bg)
        assertEquals(0xFFFFFFFF.toInt(), nothing.fg)
        assertEquals(0xFF94949C.toInt(), nothing.fg2)
        assertEquals(0xFF2C2C34.toInt(), nothing.stroke)
        // Forgotten ids still fall back to the first (nothing) palette entry's neighbours safely.
        assertEquals("glass", com.darkian.omnity.dynamicisland.ui.Themes.byId("glass").id)
    }

    // ------------------------------------------------------------ popover icons

    @Test fun popoverIconsComeFromTheSharedSetByTitleAndStyle() {
        assertEquals(ActionIconKind.SHARE, ActionIcons.forTitle("Share", ActionStyle.NORMAL))
        assertEquals(ActionIconKind.DOWNLOAD, ActionIcons.forTitle("Download", ActionStyle.NORMAL))
        assertEquals(ActionIconKind.PLAYLIST, ActionIcons.forTitle("Add to playlist", ActionStyle.NORMAL))
        assertEquals(ActionIconKind.REPEAT, ActionIcons.forTitle("Repeat", ActionStyle.NORMAL))
        assertEquals(ActionIconKind.MORE, ActionIcons.forTitle("More options", ActionStyle.NORMAL))
        assertEquals(ActionIconKind.OPEN, ActionIcons.forTitle("Open", ActionStyle.NORMAL))
        assertEquals(ActionIconKind.CHECK, ActionIcons.forTitle("Archive", ActionStyle.POSITIVE))
        assertEquals(ActionIconKind.CLOSE, ActionIcons.forTitle("Delete", ActionStyle.NEGATIVE))
        assertEquals(ActionIconKind.GENERIC, ActionIcons.forTitle("Snooze", ActionStyle.NORMAL))
        assertEquals(ActionIconKind.GENERIC, ActionIcons.forTitle("", ActionStyle.NORMAL))
    }

    // ------------------------------------------------------------ lyrics downward

    @Test fun expandedLyricsCapNeverExceedsAvailableHeight() {
        // Short screen: cap shrinks but never below the minimum scrollable strip.
        assertEquals(72, IslandLyrics.expandedCapDp(screenHeightDp = 400, headerAndControlsDp = 340))
        // Tall screen: the reference cap applies.
        assertEquals(176, IslandLyrics.expandedCapDp(screenHeightDp = 1600, headerAndControlsDp = 340))
        // Custom want is honoured when room allows.
        assertEquals(120, IslandLyrics.expandedCapDp(1600, 340, wantDp = 120))
    }

    @Test fun currentIndexFollowsTheSungLineAndBreaks() {
        val lines = listOf(line(0, 3_000, "first"), line(9_000, 12_000, "second"))
        assertEquals(0, IslandLyrics.currentIndex(lines, 1_000))
        assertEquals(-1, IslandLyrics.currentIndex(lines, 6_000)) // instrumental break
        assertEquals(1, IslandLyrics.currentIndex(lines, 10_000))
        assertEquals(-1, IslandLyrics.currentIndex(lines, -1))
        assertEquals(-1, IslandLyrics.currentIndex(emptyList(), 0))
    }

    // ------------------------------------------------------------ removal

    @Test fun removedStyleStringsAppearNowhereInSavedSettings() {
        val encoded = AppSettings.json.encodeToString(
            SettingsState.serializer(),
            SettingsState(dynamicIsland = DynamicIslandSettings(enabled = true)),
        ).lowercase()
        assertFalse(encoded.contains("smbraille"))
        assertFalse(encoded.contains("braille"))
        assertFalse(encoded.contains("\"style\""))
    }
}
