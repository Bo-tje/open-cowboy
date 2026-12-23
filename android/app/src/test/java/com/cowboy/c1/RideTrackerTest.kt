package com.cowboy.c1

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class RideTrackerTest {

    @Test
    fun distanceEnergyAndGpxExport() {
        val tracker = RideTracker(context = null)
        val t0 = 1_700_000_000_000L
        tracker.start(nowMs = t0)

        // Simulate 10 seconds at 250 W (~0.694 Wh) and ~111 m north (0.001 deg latitude)
        tracker.onTelemetryTick(BikeTelemetry(speedKmh = 25.0, powerWatts = 250.0, cadenceRpm = 72.0), nowMs = t0)
        tracker.addGpsPoint(50.8500, 4.3500, 40.0, t0)
        tracker.onTelemetryTick(BikeTelemetry(speedKmh = 25.0, powerWatts = 250.0, cadenceRpm = 72.0), nowMs = t0 + 10_000L)
        tracker.addGpsPoint(50.8510, 4.3500, 42.5, t0 + 10_000L)
        tracker.stop(nowMs = t0 + 10_000L)

        val stats = tracker.stats.value
        assertEquals(2, stats.pointsCount)
        assertEquals(10L, stats.elapsedSec)
        assertEquals(0.1112, stats.distanceKm, 0.005)
        assertEquals(250.0 * (10.0 / 3600.0), stats.energyWh, 0.01)
        assertTrue(stats.whPerKm > 0.0)

        val gpx = tracker.buildGpxXml()
        assertTrue(gpx.contains("""<gpx version="1.1""""))
        assertTrue(gpx.contains("""lat="50.850000" lon="4.350000""""))
        assertTrue(gpx.contains("<power>250</power>"))
        assertTrue(gpx.contains("<cadence>72</cadence>"))
    }
}
