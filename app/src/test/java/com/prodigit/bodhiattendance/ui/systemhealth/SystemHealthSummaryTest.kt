package com.prodigit.bodhiattendance.ui.systemhealth

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SystemHealthSummaryTest {

    private fun item(status: HealthStatus, title: String = "") =
        HealthItemState(status = status, title = title)

    private fun readyBaseState(
        wifiRequired: Boolean? = true,
        bleRequired: Boolean? = false,
    ): SystemHealthUiState = SystemHealthUiState(
        registeredDevice = item(HealthStatus.READY, "Registered Device"),
        trustedTime = item(HealthStatus.READY, "Trusted Time"),
        batteryOptimization = item(HealthStatus.READY, "Battery Optimization"),
        locationPermission = item(HealthStatus.READY, "Location Permission"),
        backgroundLocationPermission = item(HealthStatus.NOT_REQUIRED, "Background Location"),
        gpsIntegrity = item(HealthStatus.READY, "GPS Integrity"),
        locationService = item(HealthStatus.READY, "Location Service"),
        bluetoothPermission = item(
            if (bleRequired == true) HealthStatus.READY
            else if (bleRequired == false) HealthStatus.NOT_REQUIRED
            else HealthStatus.NOT_CONFIGURED,
            "Bluetooth Permission",
        ),
        bluetoothService = item(
            if (bleRequired == true) HealthStatus.READY
            else if (bleRequired == false) HealthStatus.NOT_REQUIRED
            else HealthStatus.NOT_CONFIGURED,
            "Bluetooth",
        ),
        network = item(HealthStatus.READY, "Internet Connection"),
        officeBeacon = item(
            if (bleRequired == true) HealthStatus.READY
            else if (bleRequired == false) HealthStatus.NOT_REQUIRED
            else HealthStatus.NOT_CONFIGURED,
            "Office BLE",
        ),
        officeWifi = item(
            if (wifiRequired == true) HealthStatus.READY
            else if (wifiRequired == false) HealthStatus.NOT_REQUIRED
            else HealthStatus.NOT_CONFIGURED,
            "Office Wi-Fi Router",
        ),
        officeWifiRequirement = wifiRequired,
        officeBleRequirement = bleRequired,
        // Not rendered on SystemHealthScreen; must not inflate summary counts.
        attendanceConfiguration = item(HealthStatus.READY, "Attendance Configuration"),
        offlineStorage = item(HealthStatus.READY, "Offline Storage"),
        sync = item(HealthStatus.READY, "Data Sync"),
    )

    @Test
    fun mainOfficeSummaryMatchesAllTenDisplayedReadyChecks() {
        val summary = summarizeSystemHealth(readyBaseState(wifiRequired = true, bleRequired = false))

        assertEquals(10, summary.readyCount)
        assertEquals(0, summary.pendingCount)
        assertEquals(0, summary.attentionCount)
        assertEquals(10, summary.totalCount)
        assertEquals(100, summary.readinessPercent)
        assertTrue(summary.overallReady)
    }

    @Test
    fun gpsOnlyOfficeExcludesNotRequiredWifiAndBleFromCounts() {
        val summary = summarizeSystemHealth(readyBaseState(wifiRequired = false, bleRequired = false))

        assertEquals(9, summary.readyCount)
        assertEquals(0, summary.pendingCount)
        assertEquals(0, summary.attentionCount)
        assertEquals(9, summary.totalCount)
        assertEquals(100, summary.readinessPercent)
        assertTrue(summary.overallReady)
    }

    @Test
    fun unknownOfficePolicyCountsAllDisplayedPendingItems() {
        val summary = summarizeSystemHealth(readyBaseState(wifiRequired = null, bleRequired = null))

        assertEquals(9, summary.readyCount)
        assertEquals(4, summary.pendingCount)
        assertEquals(0, summary.attentionCount)
        assertEquals(13, summary.totalCount)
        assertTrue(summary.policyPending)
        assertFalse(summary.overallReady)
    }

    @Test
    fun networkAndSyncActionsAreReflectedInSummaryCounters() {
        val state = readyBaseState(wifiRequired = true, bleRequired = false).copy(
            network = item(HealthStatus.NOT_READY, "Internet Connection"),
            sync = item(HealthStatus.NOT_READY, "Data Sync"),
        )
        val summary = summarizeSystemHealth(state)

        assertEquals(8, summary.readyCount)
        assertEquals(0, summary.pendingCount)
        assertEquals(2, summary.attentionCount)
        assertEquals(10, summary.totalCount)
        assertEquals(80, summary.readinessPercent)
        assertFalse(summary.overallReady)
    }
}
