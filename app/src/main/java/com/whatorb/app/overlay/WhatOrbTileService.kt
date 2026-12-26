package com.whatorb.app.overlay

import android.app.PendingIntent
import android.content.Intent
import android.provider.Settings
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import androidx.core.service.quicksettings.PendingIntentActivityWrapper
import androidx.core.service.quicksettings.TileServiceCompat
import com.whatorb.app.MainActivity
import com.whatorb.app.R

/**
 * Android System Quick Settings Tile ("What? 悬浮词灵").
 * Pull down the control center from any app to toggle the floating lookup orb in 1 tap.
 */
class WhatOrbTileService : TileService() {

    override fun onStartListening() {
        super.onStartListening()
        refreshTileState()
    }

    override fun onClick() {
        super.onClick()
        if (FloatingOrbService.isRunning.value) {
            FloatingOrbService.stop(this)
        } else if (Settings.canDrawOverlays(this)) {
            FloatingOrbService.start(this)
        } else {
            val intent = Intent(this, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK
            }
            // AndroidX selects the PendingIntent overload on Android 14+ and the legacy one below.
            val launch = PendingIntentActivityWrapper(this, 0, intent, PendingIntent.FLAG_UPDATE_CURRENT, false)
            TileServiceCompat.startActivityAndCollapse(this, launch)
        }
        refreshTileState()
    }

    private fun refreshTileState() {
        val tile = qsTile ?: return
        val running = FloatingOrbService.isRunning.value
        tile.state = if (running) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE
        tile.label = getString(R.string.app_name)
        tile.updateTile()
    }
}
