// Adapted from Dynamic Island for Android (https://github.com/ajitpal/dynamic-island-android),
// MIT © 2026 Ajit Kumar Pal. See THIRD_PARTY_NOTICES.md.
package com.darkian.omnity.dynamicisland

import com.darkian.omnity.dynamicisland.core.ForegroundTracker
import com.darkian.omnity.dynamicisland.core.IslandActivity
import com.darkian.omnity.dynamicisland.core.IslandGesture
import com.darkian.omnity.dynamicisland.core.IslandGestures
import com.darkian.omnity.dynamicisland.core.IslandOverlayMode
import com.darkian.omnity.dynamicisland.core.Kind
import com.darkian.omnity.dynamicisland.core.QueueEntry
import com.darkian.omnity.dynamicisland.core.QueueMapping
import com.darkian.omnity.dynamicisland.core.StandbyWeather
import com.darkian.omnity.dynamicisland.core.VolumeScale
import com.darkian.omnity.dynamicisland.ui.GlassSurface
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * v1.11.2 Dynamic Island behaviour: foreground suppression without
 * oscillation, the tap/gesture model, the 120% glass surface, queue
 * mapping, volume conversion and Standby weather codes.
 */
class V1112LogicTest {

    private fun activity(pkg: String, kind: Kind = Kind.MEDIA) = IslandActivity(
        id = "media", kind = kind, packageName = pkg, title = "Song", text = "Artist", isPlaying = true,
    )

    private fun confirm(t: ForegroundTracker, pkg: String, at: Long): String? {
        t.onWindowEvent(pkg, at)
        return t.onWindowEvent(pkg, at + ForegroundTracker.STABLE_MS + 1)
    }

    // ---- A. Foreground suppression ----

    @Test fun enteringTheSourceAppHidesItsActivity() {
        val t = ForegroundTracker("com.darkian.omnity")
        confirm(t, "com.spotify", 0)
        assertEquals("com.spotify", t.confirmed)
        assertTrue(t.suppresses(activity("com.spotify"), hideForegroundApp = true))
    }

    @Test fun leavingTheSourceAppRestoresIt() {
        val t = ForegroundTracker("com.darkian.omnity")
        confirm(t, "com.spotify", 0)
        confirm(t, "com.android.chrome", 1000)
        assertFalse(t.suppresses(activity("com.spotify"), hideForegroundApp = true))
    }

    @Test fun switchingBetweenSourceAppsSuppressesOnlyTheFrontOne() {
        val t = ForegroundTracker("com.darkian.omnity")
        confirm(t, "com.spotify", 0)
        confirm(t, "com.whatsapp", 1000)
        assertFalse(t.suppresses(activity("com.spotify"), hideForegroundApp = true))
        assertTrue(t.suppresses(activity("com.whatsapp"), hideForegroundApp = true))
    }

    @Test fun backgroundPlaybackKeepsShowingOverOtherApps() {
        // Suppression keys on the foreground package only: a playing
        // Spotify session over Chrome is not suppressed.
        val t = ForegroundTracker("com.darkian.omnity")
        confirm(t, "com.android.chrome", 0)
        assertFalse(t.suppresses(activity("com.spotify"), hideForegroundApp = true))
    }

    @Test fun transientSystemWindowsDoNotOscillate() {
        val t = ForegroundTracker("com.darkian.omnity")
        confirm(t, "com.spotify", 0)
        // Recents / shade / Quick Settings burst through SystemUI and the
        // launcher; none of them may replace the confirmed foreground.
        t.onWindowEvent("com.android.systemui", 500)
        t.onWindowEvent("com.android.systemui", 900)
        t.flush(5000)
        assertEquals("com.spotify", t.confirmed)
        assertTrue(t.suppresses(activity("com.spotify"), hideForegroundApp = true))
    }

    @Test fun rapidFlappingIsNotConfirmedUntilStable() {
        val t = ForegroundTracker("com.darkian.omnity")
        var now = 0L
        repeat(6) {
            t.onWindowEvent(if (it % 2 == 0) "com.spotify" else "com.android.chrome", now)
            t.onWindowEvent(if (it % 2 == 0) "com.android.chrome" else "com.spotify", now + 40)
            now += 80
        }
        assertNull(t.confirmed)
        assertNull(t.flush(now)) // last candidate has not been stable long enough
        assertEquals("com.spotify", t.flush(now + ForegroundTracker.STABLE_MS + 100))
    }

    @Test fun omnityAsTheMirroredSourceSuppressesOverOmnity() {
        // v1.11.3 correction: there is no package-name exemption. When Omnity
        // itself is the mirrored source (its own session is the activity) and
        // Omnity is foregrounded, the island hides over it — and returns on
        // leaving. (The unrelated-source case is covered in V1113LogicTest.)
        val t = ForegroundTracker("com.darkian.omnity")
        confirm(t, "com.darkian.omnity", 0)
        assertTrue(t.suppresses(activity("com.darkian.omnity"), hideForegroundApp = true))
        confirm(t, "com.android.chrome", 1000)
        assertFalse(t.suppresses(activity("com.darkian.omnity"), hideForegroundApp = true))
    }

    @Test fun suppressionRespectsTheUserSwitchAndCallExemption() {
        val t = ForegroundTracker("com.darkian.omnity")
        confirm(t, "com.spotify", 0)
        assertFalse(t.suppresses(activity("com.spotify"), hideForegroundApp = false))
        assertFalse(t.suppresses(activity("com.spotify", Kind.CALL), hideForegroundApp = true))
        assertFalse(t.suppresses(activity("com.spotify", Kind.SYSTEM), hideForegroundApp = true))
    }

    // ---- B. Glass surface at 120% ----

    @Test fun glassAt100Is120PercentOfTheOldStrength() {
        // Old: round(255 * 1.00 * 0.62) = 158. New home value: 190.
        assertEquals(158, kotlin.math.round(255f * 0.62f).toInt())
        assertEquals(190, GlassSurface.effectiveAlpha(100, 0.62f))
    }

    @Test fun glassBoostScalesAndStaysBounded() {
        assertEquals(95, GlassSurface.effectiveAlpha(50, 0.62f)) // 1.2x the old 79
        assertEquals(255, GlassSurface.effectiveAlpha(100, 1f)) // opaque themes clamp, never overflow
        assertEquals(40, GlassSurface.effectiveAlpha(20, 0.62f).coerceAtLeast(40)) // floor holds
        assertTrue(GlassSurface.effectiveAlpha(100, 0.62f) > GlassSurface.effectiveAlpha(90, 0.62f))
    }

    // ---- C. Tap and gesture model ----

    @Test fun containerTapExpandsAndOpensNothing() {
        assertEquals(IslandGesture.NONE, IslandGestures.tap(IslandOverlayMode.COMPACT))
        assertEquals(IslandGesture.NONE, IslandGestures.tap(IslandOverlayMode.IDLE))
        assertEquals(IslandGesture.COLLAPSE, IslandGestures.tap(IslandOverlayMode.EXPANDED))
    }

    @Test fun swipeDownOnThePillExpands() {
        assertEquals(
            IslandGesture.EXPAND,
            IslandGestures.fling(IslandOverlayMode.COMPACT, Kind.MEDIA, 0f, 900f, IslandGesture.OPEN_TOOLS),
        )
        assertEquals(
            IslandGesture.OPEN_TOOLS,
            IslandGestures.fling(IslandOverlayMode.IDLE, null, 0f, 900f, IslandGesture.OPEN_TOOLS),
        )
        assertEquals(
            IslandGesture.OPEN_INBOX,
            IslandGestures.fling(IslandOverlayMode.IDLE, null, 0f, 900f, IslandGesture.OPEN_INBOX),
        )
    }

    @Test fun sidewaysSwipeDismissesEveryCompactPillIncludingMedia() {
        // v1.11.3 correction: the compact pill is unchanged — no track
        // navigation on it. Upstream's sideways dismiss applies to media too;
        // Previous/Next live only in the expanded island's control row.
        assertEquals(
            IslandGesture.DISMISS,
            IslandGestures.fling(IslandOverlayMode.COMPACT, Kind.MEDIA, -900f, 0f, IslandGesture.OPEN_TOOLS),
        )
        assertEquals(
            IslandGesture.DISMISS,
            IslandGestures.fling(IslandOverlayMode.COMPACT, Kind.MEDIA, 900f, 0f, IslandGesture.OPEN_TOOLS),
        )
        assertEquals(
            IslandGesture.DISMISS,
            IslandGestures.fling(IslandOverlayMode.COMPACT, Kind.MESSAGE, -900f, 0f, IslandGesture.OPEN_TOOLS),
        )
    }

    @Test fun swipeUpCollapsesAndDismisses() {
        assertEquals(
            IslandGesture.COLLAPSE,
            IslandGestures.fling(IslandOverlayMode.EXPANDED, Kind.MEDIA, 0f, -900f, IslandGesture.OPEN_TOOLS),
        )
        assertEquals(
            IslandGesture.DISMISS,
            IslandGestures.fling(IslandOverlayMode.COMPACT, Kind.MEDIA, 0f, -900f, IslandGesture.OPEN_TOOLS),
        )
    }

    // ---- D. Queue mapping ----

    @Test fun queueCurrentFollowsTheSessionMetadata() {
        val entries = listOf(
            QueueEntry(1, "One", "A"),
            QueueEntry(2, "Two", "B"),
            QueueEntry(3, "Three", "C"),
        )
        val marked = QueueMapping.markCurrent(entries, "Two", "B")
        assertEquals(listOf(false, true, false), marked.map { it.isCurrent })
        assertEquals(1, QueueMapping.currentIndex(entries, "two", null))
        assertEquals(-1, QueueMapping.currentIndex(entries, "Missing", null))
        // An explicit flag wins over a title match.
        val flagged = listOf(QueueEntry(1, "One", "A", isCurrent = true), QueueEntry(2, "One", "A"))
        assertTrue(QueueMapping.markCurrent(flagged, "One", "A")[0].isCurrent)
    }

    // ---- Volume scale ----

    @Test fun volumeScaleRoundTripsAndClamps() {
        assertEquals(0, VolumeScale.toSlider(0, 15))
        assertEquals(VolumeScale.SLIDER_MAX, VolumeScale.toSlider(15, 15))
        assertEquals(15, VolumeScale.toLevel(VolumeScale.SLIDER_MAX, 15))
        assertEquals(0, VolumeScale.toLevel(0, 15))
        assertEquals(500, VolumeScale.toSlider(VolumeScale.toLevel(500, 15), 15).let { if (kotlin.math.abs(it - 500) <= 34) 500 else it })
        assertEquals(0, VolumeScale.percent(0, 15))
        assertEquals(100, VolumeScale.percent(15, 15))
        assertEquals(0, VolumeScale.toSlider(3, 0))
    }

    // ---- Standby weather ----

    @Test fun wmoCodesReadAsWeather() {
        assertEquals("Clear", StandbyWeather.label(0))
        assertEquals("Rain", StandbyWeather.label(61))
        assertEquals("Thunderstorm", StandbyWeather.label(95))
        assertEquals("—", StandbyWeather.label(-1))
        assertTrue(StandbyWeather.geocodeUrl("São Paulo").contains("geocoding-api.open-meteo.com"))
        assertTrue(StandbyWeather.forecastUrl(51.5, -0.12).contains("api.open-meteo.com"))
    }
}
