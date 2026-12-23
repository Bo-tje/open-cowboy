package com.cowboy.c1

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import kotlin.math.roundToInt

data class ParkedLocation(
    val lat: Double,
    val lon: Double,
    val savedAtMs: Long,
)

data class RideRecord(
    val id: String,
    val startedAtMs: Long,
    val elapsedSec: Long,
    val distanceKm: Double,
    val avgSpeedKmh: Double,
    val maxSpeedKmh: Double,
    val energyWh: Double,
    val whPerKm: Double,
    val gpxFileName: String?,
)

/**
 * Single owner of local persistence ("cowboy_c1_prefs" + ride_history.json)
 * and pure calculations for range estimation and thermal/voltage alerts.
 */
object BikeStorage {
    private const val PREFS = "cowboy_c1_prefs"
    private const val KEY_MAC = "saved_mac"
    private const val KEY_AUTO = "auto_connect"
    private const val KEY_BAT_REL = "last_bat_rel"
    private const val KEY_BAT_ABS = "last_bat_abs"
    private const val KEY_BAT_VOLT = "last_bat_volt"
    private const val KEY_BAT_CYCLES = "last_bat_cycles"
    private const val KEY_PARK_LAT = "park_lat"
    private const val KEY_PARK_LON = "park_lon"
    private const val KEY_PARK_TIME = "park_time"
    private const val KEY_AVG_WH_KM = "rolling_wh_km"
    private const val HISTORY_FILE = "ride_history.json"

    // Cowboy C1+ battery pack: 36V 10Ah = 360 Wh nominal
    const val C1_PACK_WH = 360.0
    const val DEFAULT_WH_PER_KM = 9.0

    private fun prefs(context: Context) = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun estimateRangeKm(
        batteryRelSoc: Double?,
        rollingWhPerKm: Double = DEFAULT_WH_PER_KM,
        packWh: Double = C1_PACK_WH,
    ): Double? {
        val soc = batteryRelSoc?.coerceIn(0.0, 100.0) ?: return null
        return (packWh * (soc / 100.0)) / rollingWhPerKm.coerceIn(4.0, 25.0)
    }

    fun evaluateAlerts(t: BikeTelemetry): List<String> = buildList {
        t.motorTempC?.takeIf { it >= 75.0 }?.let { add("High motor temp: ${it.roundToInt()}°C") }
        t.controllerTempC?.takeIf { it >= 75.0 }?.let { add("High controller temp: ${it.roundToInt()}°C") }
        t.batteryVoltage?.takeIf { it in 10.0..32.5 }?.let { add("Low battery voltage: ${"%.1f".format(it)} V") }
    }

    fun loadSavedMac(context: Context): String? = prefs(context).getString(KEY_MAC, null)
    fun saveMac(context: Context, mac: String?) = prefs(context).edit().putString(KEY_MAC, mac).apply()

    fun loadAutoConnect(context: Context): Boolean = prefs(context).getBoolean(KEY_AUTO, false)
    fun saveAutoConnect(context: Context, enabled: Boolean) = prefs(context).edit().putBoolean(KEY_AUTO, enabled).apply()

    fun loadLastBattery(context: Context): BikeTelemetry {
        val p = prefs(context)
        return BikeTelemetry(
            batteryRelSoc = p.getFloat(KEY_BAT_REL, -1f).takeIf { it >= 0f }?.toDouble(),
            batteryAbsSoc = p.getFloat(KEY_BAT_ABS, -1f).takeIf { it >= 0f }?.toDouble(),
            batteryVoltage = p.getFloat(KEY_BAT_VOLT, -1f).takeIf { it >= 0f }?.toDouble(),
            batteryCycles = p.getFloat(KEY_BAT_CYCLES, -1f).takeIf { it >= 0f }?.toDouble(),
        )
    }

    fun saveLastBattery(context: Context, t: BikeTelemetry) {
        prefs(context).edit().apply {
            t.batteryRelSoc?.let { putFloat(KEY_BAT_REL, it.toFloat()) }
            t.batteryAbsSoc?.let { putFloat(KEY_BAT_ABS, it.toFloat()) }
            t.batteryVoltage?.let { putFloat(KEY_BAT_VOLT, it.toFloat()) }
            t.batteryCycles?.let { putFloat(KEY_BAT_CYCLES, it.toFloat()) }
            apply()
        }
    }

    fun saveParkedLocation(context: Context, loc: ParkedLocation) {
        prefs(context).edit()
            .putString(KEY_PARK_LAT, loc.lat.toString())
            .putString(KEY_PARK_LON, loc.lon.toString())
            .putLong(KEY_PARK_TIME, loc.savedAtMs)
            .apply()
    }

    fun loadParkedLocation(context: Context): ParkedLocation? {
        val p = prefs(context)
        val lat = p.getString(KEY_PARK_LAT, null)?.toDoubleOrNull() ?: return null
        val lon = p.getString(KEY_PARK_LON, null)?.toDoubleOrNull() ?: return null
        return ParkedLocation(lat, lon, p.getLong(KEY_PARK_TIME, 0L))
    }

    fun loadRollingWhPerKm(context: Context): Double =
        prefs(context).getFloat(KEY_AVG_WH_KM, DEFAULT_WH_PER_KM.toFloat())
            .toDouble().takeIf { it in 4.0..25.0 } ?: DEFAULT_WH_PER_KM

    fun updateRollingWhPerKm(context: Context, rideWhPerKm: Double): Double {
        if (rideWhPerKm !in 3.0..30.0) return loadRollingWhPerKm(context)
        val blended = loadRollingWhPerKm(context) * 0.7 + rideWhPerKm * 0.3
        prefs(context).edit().putFloat(KEY_AVG_WH_KM, blended.toFloat()).apply()
        return blended
    }

    fun loadRideHistory(context: Context): List<RideRecord> {
        val file = File(context.filesDir, HISTORY_FILE)
        if (!file.exists()) return emptyList()
        return runCatching {
            val arr = JSONArray(file.readText(Charsets.UTF_8))
            List(arr.length()) { i ->
                val o = arr.getJSONObject(i)
                RideRecord(
                    id = o.getString("id"),
                    startedAtMs = o.getLong("startedAtMs"),
                    elapsedSec = o.getLong("elapsedSec"),
                    distanceKm = o.getDouble("distanceKm"),
                    avgSpeedKmh = o.getDouble("avgSpeedKmh"),
                    maxSpeedKmh = o.getDouble("maxSpeedKmh"),
                    energyWh = o.getDouble("energyWh"),
                    whPerKm = o.getDouble("whPerKm"),
                    gpxFileName = o.optString("gpxFileName", "").takeIf { it.isNotEmpty() },
                )
            }
        }.getOrDefault(emptyList())
    }

    fun saveRideHistory(context: Context, rides: List<RideRecord>) {
        val arr = JSONArray()
        for (r in rides.take(50)) {
            arr.put(
                JSONObject().apply {
                    put("id", r.id)
                    put("startedAtMs", r.startedAtMs)
                    put("elapsedSec", r.elapsedSec)
                    put("distanceKm", r.distanceKm)
                    put("avgSpeedKmh", r.avgSpeedKmh)
                    put("maxSpeedKmh", r.maxSpeedKmh)
                    put("energyWh", r.energyWh)
                    put("whPerKm", r.whPerKm)
                    if (r.gpxFileName != null) put("gpxFileName", r.gpxFileName)
                }
            )
        }
        File(context.filesDir, HISTORY_FILE).writeText(arr.toString(), Charsets.UTF_8)
    }
}
