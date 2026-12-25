// Adapted from Dynamic Island for Android (https://github.com/ajitpal/dynamic-island-android),
// MIT © 2026 Ajit Kumar Pal. See THIRD_PARTY_NOTICES.md.
package com.darkian.omnity.dynamicisland.service

import android.accessibilityservice.AccessibilityService
import android.content.res.Configuration
import android.view.accessibility.AccessibilityEvent
import android.view.inputmethod.InputMethodManager
import com.darkian.omnity.data.settings.AppSettings
import com.darkian.omnity.dynamicisland.DynamicIslandAccess
import com.darkian.omnity.dynamicisland.core.IslandRepository
import com.darkian.omnity.dynamicisland.ui.IslandOverlay
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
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

    private var overlay: IslandOverlay? = null
    private var scope: CoroutineScope? = null
    private val ignoredPackages = mutableSetOf("com.android.systemui")

    private fun applyOnOff(on: Boolean) {
        if (on && DynamicIslandAccess.isSupported()) {
            if (overlay == null) {
                overlay = IslandOverlay(this) { AppSettings.dynamicIsland.value.style }.also { it.attach() }
            } else {
                overlay?.refresh()
            }
        } else {
            overlay?.detach(); overlay = null
            IslandRepository.clear()
        }
    }

    override fun onServiceConnected() {
        super.onServiceConnected()
        running = true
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

        applyOnOff(AppSettings.dynamicIsland.value.enabled)
        scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate).also { s ->
            s.launch {
                AppSettings.dynamicIsland.collect { settings ->
                    val wasOn = overlay != null
                    if (settings.enabled != wasOn) applyOnOff(settings.enabled)
                    else if (settings.enabled) overlay?.onSettingsChanged()
                }
            }
            s.launch { IslandRepository.activities.collect { overlay?.refresh() } }
            s.launch { IslandRepository.peeks.collect { overlay?.onPeek(it) } }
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
        overlay?.detach(); overlay = null
    }

    companion object {
        @Volatile var running = false
            private set
    }
}
