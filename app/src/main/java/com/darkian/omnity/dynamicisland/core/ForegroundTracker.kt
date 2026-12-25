// Adapted from Dynamic Island for Android (https://github.com/ajitpal/dynamic-island-android),
// MIT © 2026 Ajit Kumar Pal. See THIRD_PARTY_NOTICES.md.
//
// v1.11.2 foreground tracking (v1.11.3: suppression is by source identity
// alone — Omnity-as-source suppresses over Omnity, unrelated sources do not):
// the island must step aside while the app it is
// mirroring is on screen, and must not flicker while the user moves between
// apps, Recents, Quick Settings, the shade or the lock screen. Accessibility
// window events arrive in bursts during those transitions (including events
// for SystemUI, launchers and input methods), so a raw "last package wins"
// rule oscillates. This tracker confirms a new foreground package only once
// it has stayed the candidate for [STABLE_MS], and ignores transient system
// packages entirely, so a brief window never replaces the confirmed one.
package com.darkian.omnity.dynamicisland.core

/**
 * Confirms foreground packages from noisy window-state events. Pure Kotlin
 * (timestamps are passed in) so the transition rules are unit-tested.
 */
class ForegroundTracker(private val ownPackage: String) {

    /** Packages that are never the user's foreground app in the sense the
     *  island cares about: system UI surfaces, launchers mid-transition and
     *  keyboards. Events for them neither confirm nor clear a candidate. */
    private val transientPackages = setOf(
        "com.android.systemui",
        "android",
        "com.android.launcher",
        "com.android.launcher3",
        "com.google.android.apps.nexuslauncher",
    )

    /** The confirmed foreground package, or null before the first one settles. */
    var confirmed: String? = null
        private set

    private var candidate: String? = null
    private var candidateSince = 0L

    companion object {
        /** How long a candidate must stay front-most before it is confirmed.
         *  Long enough to ride out Recents/shade bursts, short enough that
         *  leaving an app restores its island activity without feeling laggy. */
        const val STABLE_MS = 300L
    }

    /**
     * Feeds one window-state event. Returns the confirmation sequence to apply
     * (the new [confirmed], or null when nothing changed). Input-method
     * packages are supplied by the caller as additional transients.
     */
    fun onWindowEvent(pkg: String?, nowMs: Long, extraTransient: Set<String> = emptySet()): String? {
        if (pkg.isNullOrBlank() || pkg in transientPackages || pkg in extraTransient) return null
        if (pkg == confirmed) {
            candidate = null
            return null
        }
        if (pkg != candidate) {
            candidate = pkg
            candidateSince = nowMs
            return null
        }
        if (nowMs - candidateSince >= STABLE_MS) return confirm()
        return null
    }

    /** Confirms a pending candidate once it has been stable long enough
     *  (the service calls this after [STABLE_MS] with no further events). */
    fun flush(nowMs: Long): String? {
        val c = candidate ?: return null
        if (nowMs - candidateSince < STABLE_MS) return null
        return confirm()
    }

    private fun confirm(): String? {
        val c = candidate ?: return null
        candidate = null
        if (c == confirmed) return null
        confirmed = c
        return c
    }

    /** Drops all state (service stopped). */
    fun reset() {
        confirmed = null
        candidate = null
        candidateSince = 0L
    }

    /**
     * Whether an activity must be hidden because its source app is the
     * confirmed foreground app. Background playback of the same app is
     * unaffected: suppression keys on the foreground package only, never on
     * playback state.
     *
     * Suppression is by the activity's actual source identity
     * ([IslandActivity.packageName]) alone — there is no package-name
     * exemption. In particular Omnity is not globally exempt (v1.11.3): when
     * Omnity itself is the mirrored source (its own media session is the
     * activity being shown) and Omnity is foregrounded, the island hides
     * over Omnity and returns when the user leaves it; but Omnity being
     * foregrounded while an unrelated app (say Spotify, playing in the
     * background) is the source does not suppress that source's activity.
     * Calls (which must be answerable from anywhere) and system glimpses
     * (Omnity's own transient flashes) keep upstream's exemption.
     */
    fun suppresses(a: IslandActivity, hideForegroundApp: Boolean): Boolean {
        if (!hideForegroundApp) return false
        if (a.kind == Kind.CALL || a.kind == Kind.SYSTEM) return false
        val fg = confirmed ?: return false
        return a.packageName == fg
    }
}
