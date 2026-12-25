// Adapted from Dynamic Island for Android (https://github.com/ajitpal/dynamic-island-android),
// MIT © 2026 Ajit Kumar Pal. See THIRD_PARTY_NOTICES.md.
//
// v1.11.4 notification replacement (first-class): eligibility for cancelling
// the original notification after Omnity has taken it into the island. The
// caller must have parsed the notification, accepted it, and committed it to
// the activity model/rendering pipeline first — this object only decides
// whether cancellation via NotificationListenerService.cancelNotification is
// safe for that already-committed activity. Pure Kotlin (flag/category
// inputs) so every rule is unit-tested.
package com.darkian.omnity.dynamicisland.core

object NotificationReplacement {

    // android.app.Notification flag values (platform constants, kept as literals
    // so this file stays Android-free for JVM tests).
    const val FLAG_ONGOING_EVENT = 0x00000002
    const val FLAG_FOREGROUND_SERVICE = 0x00000040
    const val FLAG_GROUP_SUMMARY = 0x00000200

    // android.app.Notification visibility.
    const val VISIBILITY_SECRET = -1

    // android.app.Notification category values that must never be replaced:
    // calls (answer/decline must stay reachable in the shade) and alarms.
    private val NEVER_CATEGORIES = setOf("call", "alarm")

    // The island generates its own system glimpses; the system packages'
    // notifications are never cancelled by a listener.
    private val NEVER_PACKAGES = setOf("android", "com.android.systemui")

    /**
     * Whether [pkg]'s notification may be cancelled now that its activity is
     * committed. Requires the global switch on, the app explicitly picked in
     * [includedApps] (the per-app opt-in: Settings › Dynamic Island › Apps ›
     * "Move to the island"), and the app not in [excludedApps].
     *
     * Never eligible: calls and alarms (critical/system presentation),
     * ongoing or foreground-service notifications (cancelling would misstate
     * the source app's running service), group summaries (cancelling one
     * corrupts its children), non-clearable notifications, secret-visibility
     * notifications, notifications carrying a full-screen intent (the
     * platform's own must-see presentation), and system packages.
     * Media notifications are ongoing while playing, so they stay in the
     * shade as the media controls every player expects.
     */
    fun eligible(
        globalOn: Boolean,
        includedApps: Set<String>,
        excludedApps: Set<String>,
        pkg: String?,
        kind: Kind?,
        category: String?,
        flags: Int,
        clearable: Boolean,
        groupSummary: Boolean,
        hasFullScreenIntent: Boolean,
        visibility: Int,
    ): Boolean {
        if (!globalOn) return false
        if (pkg.isNullOrBlank() || pkg in NEVER_PACKAGES) return false
        if (pkg !in includedApps || pkg in excludedApps) return false
        if (kind == null || kind == Kind.CALL) return false
        if (category != null && category in NEVER_CATEGORIES) return false
        if (flags and (FLAG_ONGOING_EVENT or FLAG_FOREGROUND_SERVICE or FLAG_GROUP_SUMMARY) != 0) return false
        if (groupSummary || hasFullScreenIntent) return false
        if (!clearable) return false
        if (visibility == VISIBILITY_SECRET) return false
        return true
    }
}
