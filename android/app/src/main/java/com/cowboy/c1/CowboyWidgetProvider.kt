package com.cowboy.c1

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.widget.RemoteViews
import kotlin.math.roundToInt

/**
 * Home Screen Widget showing Cowboy C1+ battery %, estimated range, status,
 * and quick Lock/Unlock + Lights toggles.
 */
class CowboyWidgetProvider : AppWidgetProvider() {

    override fun onUpdate(context: Context, manager: AppWidgetManager, appWidgetIds: IntArray) {
        BikeController.init(context.applicationContext)
        for (id in appWidgetIds) {
            manager.updateAppWidget(id, buildViews(context))
        }
    }

    companion object {
        fun updateAll(context: Context) {
            val mgr = AppWidgetManager.getInstance(context)
            val ids = mgr.getAppWidgetIds(ComponentName(context, CowboyWidgetProvider::class.java))
            if (ids.isEmpty()) return
            val views = buildViews(context)
            for (id in ids) mgr.updateAppWidget(id, views)
        }

        private fun buildViews(context: Context): RemoteViews {
            val views = RemoteViews(context.packageName, R.layout.widget_cowboy)
            val conn = BikeController.ble.state.value
            val t = BikeController.telemetry.value
            val locked = BikeController.ble.locked.value
            val rangeKm = BikeStorage.estimateRangeKm(t.batteryRelSoc, BikeController.rollingWhPerKm.value)

            val batStr = t.batteryRelSoc?.let { "${it.roundToInt()}%" } ?: "—%"
            val rangeStr = rangeKm?.let { "~${it.roundToInt()} km" } ?: "— km"
            val statusStr = when (conn) {
                ConnectionState.Ready -> if (locked == true) "Connected · Locked" else "Connected · Unlocked"
                ConnectionState.Connecting -> "Connecting…"
                ConnectionState.Disconnected -> "Last connected"
            }

            views.setTextViewText(R.id.widget_battery, "$batStr  ($rangeStr)")
            views.setTextViewText(R.id.widget_status, statusStr)
            views.setTextViewText(
                R.id.widget_btn_lock,
                when {
                    conn != ConnectionState.Ready -> "Connect"
                    locked == true -> "Unlock"
                    else -> "Lock"
                }
            )
            views.setTextViewText(
                R.id.widget_btn_lights,
                if (t.lightsOn == true) "Lights OFF" else "Lights ON",
            )

            val openPi = PendingIntent.getActivity(
                context, 10,
                Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
            )
            views.setOnClickPendingIntent(R.id.widget_header, openPi)

            val lockIntent = if (conn == ConnectionState.Ready) {
                Intent(context, BikeForegroundService::class.java).setAction(BikeForegroundService.ACTION_TOGGLE_LOCK)
            } else {
                Intent(context, BikeForegroundService::class.java).apply {
                    BikeController.savedMac.value?.let { putExtra(BikeForegroundService.EXTRA_MAC, it) }
                }
            }
            val lockPi = PendingIntent.getForegroundService(
                context, 11, lockIntent,
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
            )
            views.setOnClickPendingIntent(R.id.widget_btn_lock, lockPi)

            val lightsPi = PendingIntent.getForegroundService(
                context, 12,
                Intent(context, BikeForegroundService::class.java).setAction(BikeForegroundService.ACTION_TOGGLE_LIGHTS),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
            )
            views.setOnClickPendingIntent(R.id.widget_btn_lights, lightsPi)

            return views
        }
    }
}
