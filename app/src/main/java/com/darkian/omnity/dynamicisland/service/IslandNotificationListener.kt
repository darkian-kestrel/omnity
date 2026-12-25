// Adapted from Dynamic Island for Android (https://github.com/ajitpal/dynamic-island-android),
// MIT © 2026 Ajit Kumar Pal. See THIRD_PARTY_NOTICES.md.
//
// Compatibility adaptation: while Omnity's island switch is off this listener does no
// island work at all (media tracker stopped, posted notifications dropped, inbox not
// captured) — upstream's own master switch only hid the window and kept the inbox
// running, but Omnity's Settings switch is the consent the user flips, as it was in
// Omnity's pre-port island. Everything else — reconcile sweep, move-to-island, ranking
// peek rules — is upstream's.
package com.darkian.omnity.dynamicisland.service

import android.content.ComponentName
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import com.darkian.omnity.data.settings.AppSettings
import com.darkian.omnity.dynamicisland.DynamicIslandController
import com.darkian.omnity.dynamicisland.core.IslandDebug
import com.darkian.omnity.dynamicisland.core.IslandRepository
import com.darkian.omnity.dynamicisland.core.Kind
import com.darkian.omnity.dynamicisland.core.MediaTracker
import com.darkian.omnity.dynamicisland.core.NotificationParser
import com.darkian.omnity.dynamicisland.core.NotificationReplacement
import com.darkian.omnity.dynamicisland.core.Prefs
import com.darkian.omnity.dynamicisland.core.inbox.InboxStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

/** Feeds notifications (messages, calls, timers, navigation, progress) and media sessions to the island. */
class IslandNotificationListener : NotificationListenerService() {

    private lateinit var prefs: Prefs
    private var media: MediaTracker? = null
    private var scope: CoroutineScope? = null

    override fun onCreate() {
        super.onCreate()
        prefs = Prefs(this)
    }

    private val handler = android.os.Handler(android.os.Looper.getMainLooper())

    /**
     * Safety net (issue #2): every 15 seconds, drop island items whose notification is gone. A missed
     * "removed" callback (some skins skip it for ongoing notifications, or after the listener rebinds)
     * left a recording timer running in the island after the recording had stopped.
     */
    private val reconcile = object : Runnable {
        override fun run() {
            try {
                val live = activeNotifications?.mapTo(HashSet()) { "n:" + it.key }
                if (live != null) IslandRepository.removeWhere { a ->
                    a.id.startsWith("n:") && a.id !in live && a.id.removePrefix("n:") !in movedKeys && a.expiresAt == 0L
                }
            } catch (_: Exception) {}
            handler.postDelayed(this, 15_000)
        }
    }

    private fun startWork() {
        if (media == null) {
            media = MediaTracker(this, ComponentName(this, IslandNotificationListener::class.java), prefs).also { it.start() }
        }
        // Pick up things already running (a timer, a download, navigation) but don't
        // re-announce old messages.
        try {
            activeNotifications?.forEach { sbn ->
                val parsed = try { NotificationParser.parse(this, sbn, prefs) } catch (_: Exception) { null }
                if (parsed != null && parsed.kind != Kind.MESSAGE && parsed.kind != Kind.GENERIC) {
                    val committed = parsed.copy(peek = false)
                    val ok = try { IslandRepository.upsert(committed); true } catch (_: Exception) { false }
                    if (ok) maybeReplace(sbn, committed)
                }
            }
        } catch (_: Exception) {}
    }

    private fun stopWork() {
        media?.stop(); media = null
        IslandRepository.removeWhere { it.id.startsWith("n:") }
    }

    override fun onListenerConnected() {
        super.onListenerConnected()
        connected = true
        handler.removeCallbacks(reconcile)
        handler.postDelayed(reconcile, 15_000)
        if (DynamicIslandController.isEnabled()) startWork()
        scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate).also { s ->
            s.launch {
                AppSettings.dynamicIsland.map { it.enabled }.distinctUntilChanged().collect { on ->
                    if (on) startWork() else stopWork()
                }
            }
        }
    }

    override fun onListenerDisconnected() {
        connected = false
        handler.removeCallbacks(reconcile)
        scope?.cancel(); scope = null
        stopWork()
        super.onListenerDisconnected()
    }

    override fun onNotificationPosted(sbn: StatusBarNotification?) {
        sbn ?: return
        if (!DynamicIslandController.isEnabled()) {
            IslandRepository.remove("n:" + sbn.key)
            return
        }
        if (sbn.packageName != packageName) prefs.markSeen(sbn.packageName)
        var a = try { NotificationParser.parse(this, sbn, prefs) } catch (e: Exception) { null }
        // Silent / low-importance notifications still show in the island, but don't pop it open.
        if (a != null && a.peek && a.kind == Kind.GENERIC) {
            val r = Ranking()
            if (currentRanking?.getRanking(sbn.key, r) == true && r.importance <= android.app.NotificationManager.IMPORTANCE_LOW) {
                a = a.copy(peek = false, expiresAt = System.currentTimeMillis() + 4000)
            }
        }
        IslandDebug.lastNotification =
            "${sbn.packageName} cat=${sbn.notification?.category} → ${a?.kind ?: "ignored"}"
        // Capture and suppression are separate stages (v1.11.4): the original
        // notification is cancelled only after it parsed and its activity was
        // successfully committed above. A parse or upsert failure leaves the
        // original untouched — the user still sees the event, in the shade.
        val committed = if (a != null) {
            try { IslandRepository.upsert(a); a } catch (_: Exception) { null }
        } else {
            if (sbn.key !in movedKeys) IslandRepository.remove("n:" + sbn.key)
            null
        }

        // Keep it in the Inbox until the user clears it.
        try { InboxStore.capture(this, sbn, prefs) } catch (_: Exception) {}

        // Notification replacement ("Move to the island"): for apps the user
        // picked, take the notification out of the shade so it isn't shown
        // twice. It stays in the island and the Inbox; its tap/reply actions
        // keep working through the committed activity. Eligibility (global
        // switch, per-app inclusion/exclusions, ongoing/foreground-service/
        // group-summary/call/alarm safeguards) lives in NotificationReplacement.
        maybeReplace(sbn, committed)
    }

    /**
     * Cancels the original notification by its exact key, but only for an
     * already-committed activity that [NotificationReplacement] deems safe.
     * Cancellation failure (non-dismissible, platform refusal) simply leaves
     * the original in the shade: the island copy stays, nothing is hidden by
     * a trick. [movedKeys] keeps our own removal from dropping the island
     * activity; a source re-post (same key) upserts over it and re-cancels,
     * so updates stay in sync without duplicate cards (activity id "n:<key>").
     */
    private fun maybeReplace(sbn: StatusBarNotification, a: com.darkian.omnity.dynamicisland.core.IslandActivity?) {
        val n = sbn.notification ?: return
        a ?: return
        if (!NotificationReplacement.eligible(
                globalOn = prefs.replaceNotifications,
                includedApps = prefs.moveApps(),
                excludedApps = prefs.replaceExcludedApps(),
                pkg = sbn.packageName,
                kind = a.kind,
                category = n.category,
                flags = n.flags,
                clearable = sbn.isClearable,
                groupSummary = (n.flags and android.app.Notification.FLAG_GROUP_SUMMARY) != 0,
                hasFullScreenIntent = n.fullScreenIntent != null,
                visibility = n.visibility,
            )
        ) return
        movedKeys += sbn.key
        try {
            cancelNotification(sbn.key)
        } catch (_: Exception) {
            movedKeys -= sbn.key
        }
    }

    override fun onNotificationRemoved(sbn: StatusBarNotification?) {
        sbn ?: return
        // We removed it ourselves ("move to island"): keep showing it until it expires.
        if (movedKeys.remove(sbn.key)) return
        IslandRepository.remove("n:" + sbn.key)
        InboxStore.liveIntents.remove(sbn.key)
    }

    override fun onDestroy() {
        scope?.cancel(); scope = null
        super.onDestroy()
    }

    private val movedKeys: MutableSet<String> = java.util.Collections.newSetFromMap(java.util.concurrent.ConcurrentHashMap())

    companion object {
        @Volatile var connected = false
            private set
    }
}
