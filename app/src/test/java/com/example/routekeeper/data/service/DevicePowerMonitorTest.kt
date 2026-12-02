package com.example.routekeeper.data.service

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DevicePowerMonitorTest {

    @Test
    fun `isBatterySaverEffective activates only when enabled and not charging`() {
        assertFalse(DevicePowerMonitor.isBatterySaverEffective(batterySaverEnabled = false, isCharging = false))
        assertFalse(DevicePowerMonitor.isBatterySaverEffective(batterySaverEnabled = false, isCharging = true))
        assertFalse(DevicePowerMonitor.isBatterySaverEffective(batterySaverEnabled = true, isCharging = true))
        assertTrue(DevicePowerMonitor.isBatterySaverEffective(batterySaverEnabled = true, isCharging = false))
    }

    @Test
    fun `effectiveGpsIntervalSeconds scales interval up during active battery saver`() {
        assertEquals(3, DevicePowerMonitor.effectiveGpsIntervalSeconds(userIntervalSeconds = 3, batterySaverActive = false))
        assertEquals(15, DevicePowerMonitor.effectiveGpsIntervalSeconds(userIntervalSeconds = 1, batterySaverActive = true))
        assertEquals(16, DevicePowerMonitor.effectiveGpsIntervalSeconds(userIntervalSeconds = 4, batterySaverActive = true))
        assertEquals(20, DevicePowerMonitor.effectiveGpsIntervalSeconds(userIntervalSeconds = 5, batterySaverActive = true))
    }
}
