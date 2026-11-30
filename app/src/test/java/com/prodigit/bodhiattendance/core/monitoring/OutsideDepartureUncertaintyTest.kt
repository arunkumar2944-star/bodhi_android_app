package com.prodigit.bodhiattendance.core.monitoring

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class OutsideDepartureUncertaintyTest {

    @Test
    fun `far outside GPS with masked non-office Wi-Fi is NOT uncertain`() {
        // Reproduces ArunKumar (1197m away, 11.4m accuracy) and Sanjai (7607m away)
        assertFalse(
            AutomaticAttendanceEvaluator.isOutsideEvidenceUncertain(
                distanceMeters = 1197.8,
                accuracyMeters = 11.4,
                geofenceRadiusMeters = 30.0,
                wifiRequired = true,
                wifiVerified = false,
                wifiDisconnected = false,
                readableBssid = null
            )
        )
    }

    @Test
    fun `near office perimeter with masked Wi-Fi remains uncertain to prevent false breaks`() {
        assertTrue(
            AutomaticAttendanceEvaluator.isOutsideEvidenceUncertain(
                distanceMeters = 55.0,
                accuracyMeters = 10.0,
                geofenceRadiusMeters = 30.0,
                wifiRequired = true,
                wifiVerified = false,
                wifiDisconnected = false,
                readableBssid = null
            )
        )
    }

    @Test
    fun `confirmed office Wi-Fi still blocks outside departure even with GPS drift`() {
        assertTrue(
            AutomaticAttendanceEvaluator.isOutsideEvidenceUncertain(
                distanceMeters = 250.0,
                accuracyMeters = 10.0,
                geofenceRadiusMeters = 30.0,
                wifiRequired = true,
                wifiVerified = true,
                wifiDisconnected = false,
                readableBssid = "0e:36:23:2a:42:3a"
            )
        )
    }

    @Test
    fun `boundary GPS overlap remains uncertain even when Wi-Fi is disconnected`() {
        assertTrue(
            AutomaticAttendanceEvaluator.isOutsideEvidenceUncertain(
                distanceMeters = 35.0,
                accuracyMeters = 10.0,
                geofenceRadiusMeters = 30.0,
                wifiRequired = true,
                wifiVerified = false,
                wifiDisconnected = true,
                readableBssid = null
            )
        )
    }
}
