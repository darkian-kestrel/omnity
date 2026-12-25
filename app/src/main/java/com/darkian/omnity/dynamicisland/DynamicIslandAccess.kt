package com.darkian.omnity.dynamicisland

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Build
import android.provider.Settings
import com.darkian.omnity.dynamicisland.service.IslandAccessibilityService
import com.darkian.omnity.dynamicisland.service.IslandNotificationListener

/**
 * What the island needs from Android, and how Settings asks for it. Only two special
 * grants, both asked for at the point they're needed (the rows in Settings › Dynamic
 * Island) and re-read whenever Settings is shown again:
 *
 * - Notification access: read other apps' notifications and media sessions on this
 *   phone, to mirror them in the pill.
 * - The accessibility service: draw the pill over the status bar and lock screen
 *   (`canRetrieveWindowContent=false`, so no screen content is ever read) and notice
 *   which app is in front, so the island steps aside for it.
 *
 * The island draws through a `TYPE_ACCESSIBILITY_OVERLAY` window, so it needs no
 * "display over other apps" grant. Vibrate and the network-state permissions Omnity
 * already holds are normal install-time ones.
 */
object DynamicIslandAccess {

    /** The upstream island is Android 12+; on older Android the setting stays but inert. */
    const val MIN_SDK = Build.VERSION_CODES.S

    fun isSupported(): Boolean = Build.VERSION.SDK_INT >= MIN_SDK

    fun notificationListenerComponent(context: Context): ComponentName =
        ComponentName(context, IslandNotificationListener::class.java)

    fun accessibilityComponent(context: Context): ComponentName =
        ComponentName(context, IslandAccessibilityService::class.java)

    fun notificationAccessGranted(context: Context): Boolean =
        flattenedContains(
            try {
                // The secure-setting key itself (no public constant for it).
                Settings.Secure.getString(context.contentResolver, "enabled_notification_listeners")
            } catch (e: Exception) {
                null
            },
            notificationListenerComponent(context).flattenToString(),
        )

    fun accessibilityGranted(context: Context): Boolean =
        flattenedContains(
            try {
                Settings.Secure.getString(context.contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES)
            } catch (e: Exception) {
                null
            },
            accessibilityComponent(context).flattenToString(),
        )

    /**
     * Whether [flattened] (Android's colon-separated secure-setting value) names
     * [targetFlat] (one component's flattened form), in either the long
     * `pkg/pkg.Class` or the short `pkg/.Class` spelling. Pure string work, so the
     * parsing Settings relies on is unit-tested without Android.
     */
    fun flattenedContains(flattened: String?, targetFlat: String): Boolean {
        if (flattened.isNullOrBlank()) return false
        val target = normalizeFlat(targetFlat) ?: return false
        return flattened.split(':').any { normalizeFlat(it.trim()) == target }
    }

    private fun normalizeFlat(flat: String): String? {
        val slash = flat.indexOf('/')
        if (slash <= 0 || slash == flat.lastIndex) return null
        val pkg = flat.substring(0, slash)
        var cls = flat.substring(slash + 1)
        if (cls.startsWith(".")) cls = pkg + cls
        return "$pkg/$cls"
    }

    /** Android's own page for choosing notification-access apps. */
    fun openNotificationAccess(context: Context) {
        runCatching {
            context.startActivity(
                Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            )
        }
    }

    /**
     * Android's accessibility page. There is no per-service intent: the user picks
     * Omnity (Dynamic Island) from the list, which the Settings row says.
     */
    fun openAccessibility(context: Context) {
        runCatching {
            context.startActivity(
                Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            )
        }
    }
}
