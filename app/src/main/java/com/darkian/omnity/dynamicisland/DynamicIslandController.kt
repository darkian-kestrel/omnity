package com.darkian.omnity.dynamicisland

import com.darkian.omnity.data.settings.AppSettings
import com.darkian.omnity.dynamicisland.core.IslandRepository

/**
 * The island's side of Settings. The persisted switch lives in [AppSettings] like every
 * other setting; the services observe it and start or stop feature-owned work (the
 * overlay window, the media tracker, the activities themselves). Turning the island off
 * here drops everything it owns without touching Omnity's player or other services.
 */
object DynamicIslandController {

    fun isEnabled(): Boolean = try {
        AppSettings.dynamicIsland.value.enabled
    } catch (e: Exception) {
        false
    }

    fun isSupported(): Boolean = DynamicIslandAccess.isSupported()

    /**
     * Called when the user flips the switch in Settings. Off: every activity goes at
     * once (the accessibility service also detaches the window when it sees the flow),
     * so the pill disappears even while Settings itself is on screen. On: nothing to
     * start here — the bound services pick the flow up.
     */
    fun onEnabledChanged(enabled: Boolean) {
        if (!enabled) IslandRepository.clear()
    }

    /** Flips the persisted switch (the Quick Settings tile uses this), then applies it. */
    fun setEnabled(enabled: Boolean) {
        try {
            AppSettings.updateDynamicIsland { it.copy(enabled = enabled) }
        } catch (e: Exception) {
            return
        }
        onEnabledChanged(enabled)
    }
}
