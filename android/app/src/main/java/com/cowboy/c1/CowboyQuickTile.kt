package com.cowboy.c1

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Build
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import androidx.core.content.ContextCompat

/**
 * Android Quick Settings Tile: displays live/last battery % & lock state,
 * and toggles Lock/Unlock (or reconnects to the saved C1+) on tap.
 */
class CowboyQuickTile : TileService() {

    override fun onStartListening() {
        super.onStartListening()
        BikeController.init(applicationContext)
        refreshTile()
    }

    override fun onClick() {
        super.onClick()
        BikeController.init(applicationContext)
        val state = BikeController.ble.state.value
        if (state == ConnectionState.Ready) {
            val intent = Intent(this, BikeForegroundService::class.java)
                .setAction(BikeForegroundService.ACTION_TOGGLE_LOCK)
            ContextCompat.startForegroundService(this, intent)
        } else {
            val mac = BikeController.savedMac.value
            if (mac != null) {
                BikeForegroundService.startAndConnect(this, mac)
            }
        }
        refreshTile()
    }

    private fun refreshTile() {
        val tile = qsTile ?: return
        val conn = BikeController.ble.state.value
        val locked = BikeController.ble.locked.value
        val bat = BikeController.telemetry.value.batteryRelSoc?.toInt()

        tile.label = "Open Cowboy"
        val sub = when (conn) {
            ConnectionState.Ready -> {
                val lk = if (locked == true) "Locked" else "Unlocked"
                if (bat != null) "$bat% · $lk" else lk
            }
            ConnectionState.Connecting -> "Connecting…"
            ConnectionState.Disconnected -> if (bat != null) "$bat% · Offline" else "Offline"
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            tile.subtitle = sub
        }
        tile.state = when {
            conn == ConnectionState.Ready && locked == false -> Tile.STATE_ACTIVE
            conn == ConnectionState.Ready -> Tile.STATE_INACTIVE
            else -> Tile.STATE_INACTIVE
        }
        tile.updateTile()
    }

    companion object {
        fun requestUpdate(context: Context) {
            runCatching {
                requestListeningState(context, ComponentName(context, CowboyQuickTile::class.java))
            }
        }
    }
}
