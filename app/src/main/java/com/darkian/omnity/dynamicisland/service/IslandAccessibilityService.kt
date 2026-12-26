// Adapted from Dynamic Island for Android (https://github.com/ajitpal/dynamic-island-android),
// MIT © 2026 Ajit Kumar Pal. See THIRD_PARTY_NOTICES.md.
//
// Compatibility adaptation: upstream watches its own SharedPreferences for the master
// switch and look changes; Omnity's settings live in AppSettings (see core/Prefs.kt), so
// this service collects that flow instead. The window, the system-event monitor and the
// pinned-note restore are upstream's, unchanged.
package com.darkian.omnity.dynamicisland.service

import android.accessibilityservice.AccessibilityService
import android.content.res.Configuration
import android.view.accessibility.AccessibilityEvent
import android.view.inputmethod.InputMethodManager
import com.darkian.omnity.data.settings.AppSettings
import com.darkian.omnity.dynamicisland.DynamicIslandAccess
import com.darkian.omnity.dynamicisland.core.IslandRepository
import com.darkian.omnity.dynamicisland.core.IslandTools
import com.darkian.omnity.dynamicisland.core.Prefs
import com.darkian.omnity.dynamicisland.core.SystemEventMonitor
import com.darkian.omnity.dynamicisland.ui.IslandOverlay
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch

/**
 * Hosts the island window. An accessibility overlay is the only way for a normal app to draw
 * on top of the status bar / lock screen and to know which app is in the foreground.
 * We only listen to window-state changes; no screen content is read
 * (`canRetrieveWindowContent=false` in the service config).
 *
 * The window exists only while the island is on in Settings and the phone runs
 * Android 12 or later: the service watches [AppSettings.dynamicIsland], so turning the
 * island off detaches the window and clears its activities at once, and turning it on
 * brings it back without a restart.
 */
class IslandAccessibilityService : AccessibilityService() {

    private lateinit var prefs: Prefs
    private var overlay: IslandOverlay? = null
    private var edgePanel: com.darkian.omnity.dynamicisland.ui.EdgePanel? = null
    private var monitor: SystemEventMonitor? = null
    private var scope: CoroutineScope? = null
    private val ignoredPackages = mutableSetOf("com.android.systemui")

    /** The master switch: remove the island window when off, put it back when on. The service keeps running so this is instant. */
    private fun applyOnOff() {
        if (prefs.islandOn && DynamicIslandAccess.isSupported()) {
            if (overlay == null) {
                overlay = IslandOverlay(this, prefs) { performGlobalAction(it) }.also {
                    it.addTransientPackages(ignoredPackages)
                    it.attach()
                }
            }
        } else {
            edgePanel?.detach(); edgePanel = null
            overlay?.detach(); overlay = null
            IslandRepository.clear()
        }
        syncEdgePanel()
        IslandToggleTile.refresh(this)
    }

    /** v1.11.2: the edge handle exists only while the island and the edge setting are both on. */
    private fun syncEdgePanel() {
        val want = prefs.islandOn && prefs.edgePanelEnabled && DynamicIslandAccess.isSupported() && overlay != null
        if (want && edgePanel == null) {
            edgePanel = com.darkian.omnity.dynamicisland.ui.EdgePanel(this, prefs) { performGlobalAction(it) }.also { it.attach() }
        } else if (!want) {
            edgePanel?.detach(); edgePanel = null
        }
    }

    override fun onServiceConnected() {
        super.onServiceConnected()
        running = true
        prefs = Prefs(this)
        // Below Android 12 the island has no host: drop out of the enabled list instead
        // of sitting there granted-but-inert. Settings keeps the switch off there too.
        if (!DynamicIslandAccess.isSupported()) {
            disableSelf()
            running = false
            return
        }
        try {
            getSystemService(InputMethodManager::class.java)?.inputMethodList?.forEach { ignoredPackages += it.packageName }
        } catch (_: Exception) {}

        applyOnOff()
        monitor = SystemEventMonitor(this, prefs).also { it.start() }
        IslandTools.restore(this)
        // Upstream also starts its add-on module registry here; Omnity does not bundle
        // that ecosystem (see docs/releases/1.11.1.md).

        scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate).also { s ->
            s.launch {
                AppSettings.dynamicIsland.collect { settings ->
                    val wasOn = overlay != null
                    if (settings.enabled != wasOn) applyOnOff()
                    else if (settings.enabled) {
                        overlay?.onSettingsChanged()
                        syncEdgePanel()
                    }
                }
            }
            // v1.11.6: the GLOBAL theme (and its light/dark mode) lives in
            // AppSettings.theme, not in dynamicIsland — collect it too, or a
            // theme switch in Settings never reaches the running island until
            // some activity happens to change. onSettingsChanged rebuilds the
            // pill from the shared design tokens and re-asserts its windows.
            s.launch {
                AppSettings.theme.collect {
                    if (overlay != null) overlay?.onSettingsChanged()
                }
            }
            s.launch { IslandRepository.activities.collect { overlay?.refresh() } }
            s.launch { IslandRepository.peeks.collect { overlay?.onPeek(it) } }
            s.launch { com.darkian.omnity.dynamicisland.core.inbox.InboxStore.version.collect { overlay?.onInboxChanged() } }
            s.launch {
                combine(IslandRepository.cameraInUse, IslandRepository.micInUse, IslandRepository.torchOn) { a, b, c -> Triple(a, b, c) }
                    .collect { overlay?.refresh() }
            }
        }
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (event?.eventType != AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) return
        val pkg = event.packageName?.toString() ?: return
        if (pkg in ignoredPackages) return
        overlay?.setForeground(pkg)
    }

    override fun onInterrupt() {}

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        overlay?.onSettingsChanged()
    }

    override fun onDestroy() {
        cleanup()
        super.onDestroy()
    }

    private fun cleanup() {
        running = false
        scope?.cancel(); scope = null
        monitor?.stop(); monitor = null
        edgePanel?.detach(); edgePanel = null
        overlay?.detach(); overlay = null
    }

    companion object {
        @Volatile var running = false
            private set
    }
}
