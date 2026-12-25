// Adapted from Dynamic Island for Android (https://github.com/ajitpal/dynamic-island-android),
// MIT © 2026 Ajit Kumar Pal. See THIRD_PARTY_NOTICES.md.
package com.darkian.omnity.dynamicisland.service

import android.content.ComponentName
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import com.darkian.omnity.data.settings.AppSettings
import com.darkian.omnity.dynamicisland.DynamicIslandController
import com.darkian.omnity.dynamicisland.core.IslandRepository
import com.darkian.omnity.dynamicisland.core.Kind
import com.darkian.omnity.dynamicisland.core.MediaTracker
import com.darkian.omnity.dynamicisland.core.NotificationParser
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

/**
 * Feeds notifications (messages, calls, timers, navigation, progress) and media sessions
 * to the island. Adding or removing a notification never opens or navigates Omnity: the
 * island is a glance at what's already happening elsewhere.
 *
 * While the island is off in Settings this listener does no island work at all: the
 * media tracker stops (its session callbacks are unregistered), posted notifications
 * are dropped, and everything it published is cleared. The system keeps the listener
 * bound once the user grants notification access — Android gives no way to unbind it
 * from inside — so off means inert, not uninstalled.
 */
class IslandNotificationListener : NotificationListenerService() {

    private var media: MediaTracker? = null
    private var scope: CoroutineScope? = null

    private val handler = android.os.Handler(android.os.Looper.getMainLooper())

    /**
     * Safety net: every 15 seconds, drop island items whose notification is gone. A missed
     * "removed" callback (some skins skip it for ongoing notifications, or after the listener
     * rebinds) would leave a finished timer in the island.
     */
    private val reconcile = object : Runnable {
        override fun run() {
            try {
                val live = activeNotifications?.mapTo(HashSet()) { "n:" + it.key }
                if (live != null) IslandRepository.removeWhere { a ->
                    a.id.startsWith("n:") && a.id !in live && a.expiresAt == 0L
                }
            } catch (_: Exception) {}
            handler.postDelayed(this, 15_000)
        }
    }

    private fun startWork() {
        if (media == null) {
            media = MediaTracker(
                this,
                ComponentName(this, IslandNotificationListener::class.java),
            ) { DynamicIslandController.isEnabled() }.also { it.start() }
        }
        // Pick up things already running (a timer, a download, navigation) but don't
        // re-announce old messages.
        try {
            activeNotifications?.forEach { sbn ->
                NotificationParser.parse(this, sbn)?.let {
                    if (it.kind != Kind.MESSAGE) IslandRepository.upsert(it.copy(peek = false))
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
        val a = try { NotificationParser.parse(this, sbn) } catch (e: Exception) { null }
        if (a != null) IslandRepository.upsert(a) else IslandRepository.remove("n:" + sbn.key)
    }

    override fun onNotificationRemoved(sbn: StatusBarNotification?) {
        sbn ?: return
        IslandRepository.remove("n:" + sbn.key)
    }

    override fun onDestroy() {
        scope?.cancel(); scope = null
        super.onDestroy()
    }

    companion object {
        @Volatile var connected = false
            private set
    }
}
