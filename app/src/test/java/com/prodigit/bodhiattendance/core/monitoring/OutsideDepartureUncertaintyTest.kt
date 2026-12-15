package com.prodigit.bodhiattendance.core.monitoring

import com.prodigit.bodhiattendance.domain.attendance.AttendanceState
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

    @Test
    fun `unambiguously outside WORKING fix with 27m accuracy is accepted to complete break grace`() {
        // Reproduces Giri's 16:49:36 fix: 75m outside 30m office, 27.15m accuracy, Wi-Fi off
        assertTrue(
            AutomaticAttendanceEvaluator.isAccuracyAcceptableForEvaluation(
                accuracyMeters = 27.15,
                crmAccuracyLimit = 25.0,
                distanceMeters = 75.0,
                geofenceRadiusMeters = 30.0,
                attendanceState = AttendanceState.WORKING,
                wifiVerified = false
            )
        )
    }

    @Test
    fun `arrival check-in and Wi-Fi-verified office fixes still enforce strict 25m accuracy`() {
        assertFalse(
            AutomaticAttendanceEvaluator.isAccuracyAcceptableForEvaluation(
                accuracyMeters = 27.15,
                crmAccuracyLimit = 25.0,
                distanceMeters = 75.0,
                geofenceRadiusMeters = 30.0,
                attendanceState = AttendanceState.NOT_CHECKED_IN,
                wifiVerified = false
            )
        )
        assertFalse(
            AutomaticAttendanceEvaluator.isAccuracyAcceptableForEvaluation(
                accuracyMeters = 27.15,
                crmAccuracyLimit = 25.0,
                distanceMeters = 75.0,
                geofenceRadiusMeters = 30.0,
                attendanceState = AttendanceState.WORKING,
                wifiVerified = true
            )
        )
    }

    @Test
    fun `ON_BREAK return with verified office Wi-Fi inside geofence accepts up to 50m indoor GPS accuracy`() {
        assertTrue(
            AutomaticAttendanceEvaluator.isAccuracyAcceptableForEvaluation(
                accuracyMeters = 38.0,
                crmAccuracyLimit = 25.0,
                distanceMeters = 18.0,
                geofenceRadiusMeters = 30.0,
                attendanceState = AttendanceState.ON_BREAK,
                wifiVerified = true
            )
        )
    }

    @Test
    fun `very noisy GPS above 50m or overlapping geofence remains rejected`() {
        assertFalse(
            AutomaticAttendanceEvaluator.isAccuracyAcceptableForEvaluation(
                accuracyMeters = 60.0,
                crmAccuracyLimit = 25.0,
                distanceMeters = 150.0,
                geofenceRadiusMeters = 30.0,
                attendanceState = AttendanceState.WORKING,
                wifiVerified = false
            )
        )
        assertFalse(
            AutomaticAttendanceEvaluator.isAccuracyAcceptableForEvaluation(
                accuracyMeters = 30.0,
                crmAccuracyLimit = 25.0,
                distanceMeters = 55.0,
                geofenceRadiusMeters = 30.0,
                attendanceState = AttendanceState.WORKING,
                wifiVerified = false
            )
        )
    }
}
