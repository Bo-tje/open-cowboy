package com.cowboy.c1

import android.annotation.SuppressLint
import android.content.Context
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.net.Uri
import android.os.Looper
import androidx.core.content.FileProvider
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import java.io.File
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit
import java.util.Locale
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.sin
import kotlin.math.sqrt

data class TrackPoint(
    val lat: Double,
    val lon: Double,
    val ele: Double?,
    val timeMs: Long,
    val speedKmh: Double?,
    val watts: Double?,
    val cadenceRpm: Double?,
)

data class RideStats(
    val recording: Boolean = false,
    val elapsedSec: Long = 0L,
    val distanceKm: Double = 0.0,
    val avgSpeedKmh: Double = 0.0,
    val maxSpeedKmh: Double = 0.0,
    val energyWh: Double = 0.0,
    val whPerKm: Double = 0.0,
    val pointsCount: Int = 0,
)

/**
 * GPS + e-bike telemetry ride recorder using native Android LocationManager
 * (no Google Play Services dependency) with GPX 1.1 export.
 */
class RideTracker(private val context: Context? = null) {

    private val _stats = MutableStateFlow(RideStats())
    val stats: StateFlow<RideStats> = _stats

    private val points = mutableListOf<TrackPoint>()
    private var startTimeMs = 0L
    private var lastPowerSampleMs = 0L
    private var distanceMeters = 0.0
    private var energyWh = 0.0
    private var maxSpeedKmh = 0.0
    private var latestTelemetry = BikeTelemetry()
    private var locationListener: LocationListener? = null

    fun onTelemetryTick(telemetry: BikeTelemetry, nowMs: Long = System.currentTimeMillis()) {
        latestTelemetry = telemetry
        val s = _stats.value
        if (!s.recording) return

        val spd = telemetry.speedKmh ?: 0.0
        if (spd > maxSpeedKmh) maxSpeedKmh = spd

        val watts = telemetry.powerWatts
        if (watts != null && watts > 0.0 && lastPowerSampleMs > 0L) {
            val dtHours = (nowMs - lastPowerSampleMs).coerceIn(0L, 10_000L) / 3_600_000.0
            energyWh += watts * dtHours
        }
        lastPowerSampleMs = nowMs
        publishStats(nowMs, recording = true)
    }

    @SuppressLint("MissingPermission")
    fun start(nowMs: Long = System.currentTimeMillis()) {
        points.clear()
        startTimeMs = nowMs
        lastPowerSampleMs = nowMs
        distanceMeters = 0.0
        energyWh = 0.0
        maxSpeedKmh = 0.0
        publishStats(nowMs, recording = true)

        val lm = context?.getSystemService(LocationManager::class.java) ?: return
        val listener = LocationListener { loc: Location ->
            addGpsPoint(
                lat = loc.latitude,
                lon = loc.longitude,
                ele = if (loc.hasAltitude()) loc.altitude else null,
                timeMs = loc.time.takeIf { it > 0L } ?: System.currentTimeMillis(),
                gpsSpeedKmh = if (loc.hasSpeed()) loc.speed * 3.6 else null,
            )
        }
        locationListener = listener
        runCatching {
            if (lm.isProviderEnabled(LocationManager.GPS_PROVIDER)) {
                lm.requestLocationUpdates(LocationManager.GPS_PROVIDER, 1000L, 1f, listener, Looper.getMainLooper())
            } else if (lm.isProviderEnabled(LocationManager.NETWORK_PROVIDER)) {
                lm.requestLocationUpdates(LocationManager.NETWORK_PROVIDER, 2000L, 2f, listener, Looper.getMainLooper())
            }
        }
    }

    fun stop(nowMs: Long = System.currentTimeMillis()): RideRecord? {
        val wasRecording = _stats.value.recording
        val lm = context?.getSystemService(LocationManager::class.java)
        locationListener?.let { listener -> runCatching { lm?.removeUpdates(listener) } }
        locationListener = null
        publishStats(nowMs, recording = false)
        if (!wasRecording) return null
        val s = _stats.value
        if (s.elapsedSec < 5L && points.isEmpty()) return null
        val gpxName = saveGpxToCache()
        return RideRecord(
            id = startTimeMs.toString(),
            startedAtMs = startTimeMs,
            elapsedSec = s.elapsedSec,
            distanceKm = s.distanceKm,
            avgSpeedKmh = s.avgSpeedKmh,
            maxSpeedKmh = s.maxSpeedKmh,
            energyWh = s.energyWh,
            whPerKm = s.whPerKm,
            gpxFileName = gpxName,
        )
    }

    internal fun addGpsPoint(
        lat: Double,
        lon: Double,
        ele: Double?,
        timeMs: Long,
        gpsSpeedKmh: Double? = null,
    ) {
        if (!_stats.value.recording) return
        val prev = points.lastOrNull()
        if (prev != null) {
            val seg = haversineMeters(prev.lat, prev.lon, lat, lon)
            // Ignore tiny GPS jitter (< 0.5m) or absurd jumps (> 100m/s)
            if (seg in 0.5..250.0) distanceMeters += seg
        }
        val speed = latestTelemetry.speedKmh ?: gpsSpeedKmh
        if (speed != null && speed > maxSpeedKmh) maxSpeedKmh = speed

        points.add(
            TrackPoint(
                lat = lat,
                lon = lon,
                ele = ele,
                timeMs = timeMs,
                speedKmh = speed,
                watts = latestTelemetry.powerWatts,
                cadenceRpm = latestTelemetry.cadenceRpm,
            )
        )
        publishStats(timeMs, recording = true)
    }

    private fun publishStats(nowMs: Long, recording: Boolean) {
        val elapsedSec = max(0L, (nowMs - startTimeMs) / 1000L)
        val distKm = distanceMeters / 1000.0
        val avgKmh = if (elapsedSec > 0) distKm / (elapsedSec / 3600.0) else 0.0
        val whPerKm = if (distKm >= 0.05) energyWh / distKm else 0.0
        _stats.value = RideStats(
            recording = recording,
            elapsedSec = elapsedSec,
            distanceKm = distKm,
            avgSpeedKmh = avgKmh,
            maxSpeedKmh = maxSpeedKmh,
            energyWh = energyWh,
            whPerKm = whPerKm,
            pointsCount = points.size,
        )
    }

    fun buildGpxXml(): String = buildGpxXml(points)

    private fun saveGpxToCache(): String? {
        val ctx = context ?: return null
        if (points.isEmpty()) return null
        val dir = File(ctx.cacheDir, "rides").apply { mkdirs() }
        val stamp = FILE_STAMP.format(Instant.ofEpochMilli(startTimeMs))
        val name = "cowboy_ride_$stamp.gpx"
        File(dir, name).writeText(buildGpxXml(points), Charsets.UTF_8)
        return name
    }

    fun exportGpxFile(): Uri? {
        val ctx = context ?: return null
        val name = saveGpxToCache() ?: return null
        return gpxUriForFileName(ctx, name)
    }

    companion object {
        private val FILE_STAMP: DateTimeFormatter =
            DateTimeFormatter.ofPattern("yyyyMMdd_HHmmss", Locale.US).withZone(ZoneId.systemDefault())

        fun gpxUriForFileName(context: Context, fileName: String): Uri? {
            val file = File(File(context.cacheDir, "rides"), fileName)
            if (!file.exists()) return null
            return FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
        }
        fun haversineMeters(lat1: Double, lon1: Double, lat2: Double, lon2: Double): Double {
            val r = 6371000.0
            val dLat = Math.toRadians(lat2 - lat1)
            val dLon = Math.toRadians(lon2 - lon1)
            val a = sin(dLat / 2) * sin(dLat / 2) +
                cos(Math.toRadians(lat1)) * cos(Math.toRadians(lat2)) *
                sin(dLon / 2) * sin(dLon / 2)
            return 2 * r * atan2(sqrt(a), sqrt(1 - a))
        }

        fun buildGpxXml(track: List<TrackPoint>): String = buildString {
            appendLine("""<?xml version="1.0" encoding="UTF-8"?>""")
            appendLine("""<gpx version="1.1" creator="CowboyC1+" xmlns="http://www.topografix.com/GPX/1/1">""")
            appendLine("  <trk><name>Cowboy C1+ Ride</name><trkseg>")
            for (p in track) {
                val isoTime = Instant.ofEpochMilli(p.timeMs).truncatedTo(ChronoUnit.SECONDS).toString()
                append("""    <trkpt lat="${"%.6f".format(Locale.US, p.lat)}" lon="${"%.6f".format(Locale.US, p.lon)}">""")
                p.ele?.let { append("<ele>${"%.1f".format(Locale.US, it)}</ele>") }
                append("<time>$isoTime</time>")
                if (p.watts != null || p.cadenceRpm != null) {
                    append("<extensions>")
                    p.watts?.let { append("<power>${it.toInt()}</power>") }
                    p.cadenceRpm?.let { append("<cadence>${it.toInt()}</cadence>") }
                    append("</extensions>")
                }
                appendLine("</trkpt>")
            }
            appendLine("  </trkseg></trk>")
            appendLine("</gpx>")
        }
    }
}
