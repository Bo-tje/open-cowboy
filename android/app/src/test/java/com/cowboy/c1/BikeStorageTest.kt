package com.cowboy.c1

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class BikeStorageTest {

    @Test
    fun rangeEstimation() {
        // 50% of 360 Wh = 180 Wh; at 9.0 Wh/km -> 20.0 km
        assertEquals(20.0, BikeStorage.estimateRangeKm(50.0, 9.0)!!, 1e-6)
        // 100% at 12.0 Wh/km -> 30.0 km
        assertEquals(30.0, BikeStorage.estimateRangeKm(100.0, 12.0)!!, 1e-6)
        assertNull(BikeStorage.estimateRangeKm(null, 9.0))
    }

    @Test
    fun thermalAndVoltageAlerts() {
        assertTrue(BikeStorage.evaluateAlerts(BikeTelemetry(motorTempC = 45.0, controllerTempC = 40.0, batteryVoltage = 38.5)).isEmpty())

        val alerts = BikeStorage.evaluateAlerts(
            BikeTelemetry(motorTempC = 80.0, controllerTempC = 76.0, batteryVoltage = 31.8)
        )
        assertEquals(3, alerts.size)
        assertTrue(alerts.any { it.contains("motor temp") })
        assertTrue(alerts.any { it.contains("controller temp") })
        assertTrue(alerts.any { it.contains("Low battery voltage") })
    }
}
