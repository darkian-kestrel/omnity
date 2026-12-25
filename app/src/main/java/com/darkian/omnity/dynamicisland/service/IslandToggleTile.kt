// Adapted from Dynamic Island for Android (https://github.com/ajitpal/dynamic-island-android),
// MIT © 2026 Ajit Kumar Pal. See THIRD_PARTY_NOTICES.md.
package com.darkian.omnity.dynamicisland.service

import android.content.ComponentName
import android.content.Context
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import com.darkian.omnity.dynamicisland.DynamicIslandController
import com.darkian.omnity.dynamicisland.core.Prefs

/** Quick Settings tile: turn the island on or off from the notification shade. */
class IslandToggleTile : TileService() {

    override fun onStartListening() { super.onStartListening(); update() }

    override fun onClick() {
        super.onClick()
        val prefs = Prefs(this)
        DynamicIslandController.setEnabled(!prefs.islandOn)
        update()
    }

    private fun update() {
        val t = qsTile ?: return
        val prefs = Prefs(this)
        val ready = IslandAccessibilityService.running
        t.state = when {
            !ready -> Tile.STATE_UNAVAILABLE
            prefs.islandOn -> Tile.STATE_ACTIVE
            else -> Tile.STATE_INACTIVE
        }
        t.subtitle = when {
            !ready -> "Not set up"
            prefs.islandOn -> "On"
            else -> "Off"
        }
        t.contentDescription = "Dynamic Island, ${t.subtitle}"
        t.updateTile()
    }

    companion object {
        /** Ask the system to redraw the tile after the switch changed somewhere else. */
        fun refresh(ctx: Context) = runCatching {
            requestListeningState(ctx, ComponentName(ctx, IslandToggleTile::class.java))
        }
    }
}
