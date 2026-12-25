package com.calt.focus.system

import android.os.Build
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService

/**
 * Android Quick Settings tile showing the active timetable profile and letting
 * the user toggle the Android App Blocker directly from the status bar shade.
 */
class CaltFocusTileService : TileService() {
    override fun onStartListening() {
        super.onStartListening()
        refreshTile()
    }

    override fun onClick() {
        super.onClick()
        val next = !AppBlocker.isEnabled(this)
        AppBlocker.setEnabled(this, next)
        CaltFocusWidget.refreshAll(this)
        refreshTile()
    }

    private fun refreshTile() {
        val tile = qsTile ?: return
        val requested = AppBlocker.isEnabled(this)
        val enabled = requested && AppBlocker.ready(this)
        val (profile, _, _) = AppBlocker.currentMode(this)
        val profLabel = AppBlocker.profileLabel(profile)
        tile.label = "CALT · $profLabel"
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            tile.subtitle = if (enabled) "Blocker On" else if (requested) "Open CALT for setup" else "Blocker Off"
        }
        tile.state = if (enabled) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE
        tile.updateTile()
    }
}
