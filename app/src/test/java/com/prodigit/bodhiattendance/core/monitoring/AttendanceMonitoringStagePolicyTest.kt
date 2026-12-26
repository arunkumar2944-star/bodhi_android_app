package com.prodigit.bodhiattendance.core.monitoring

import com.prodigit.bodhiattendance.domain.attendance.AttendanceState
import com.prodigit.bodhiattendance.domain.model.AttendanceLocationConfig
import com.prodigit.bodhiattendance.domain.model.AttendanceWifiConfig
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDateTime

class AttendanceMonitoringStagePolicyTest {

    private fun sampleOffice(
        wifiRequired: Boolean = true,
        bssid: String = "aa:bb:cc:dd:ee:01"
    ) = AttendanceLocationConfig(
        id = 1L,
        locationName = "Head Office",
        locationCode = "HQ",
        latitude = 13.0827,
        longitude = 80.2707,
        geofenceRadiusMeters = 100.0,
        maxAccuracyMeters = 35.0,
        wifiRequired = wifiRequired,
        wifiAccessPoints = listOf(
            AttendanceWifiConfig(id = 10L, name = "Office-AP", ssid = "Bodhi-Office", bssid = bssid)
        )
    )

    @Test
    fun resolveStage_returnsPassiveStandbyWhenNotCheckedInOrNull() {
        assertEquals(MonitoringStage.PASSIVE_STANDBY, AttendanceMonitoringStagePolicy.resolveStage(AttendanceState.NOT_CHECKED_IN))
        assertEquals(MonitoringStage.PASSIVE_STANDBY, AttendanceMonitoringStagePolicy.resolveStage(null))
        assertEquals(MonitoringStage.PASSIVE_STANDBY, AttendanceMonitoringStagePolicy.resolveStage(AttendanceState.CHECKED_OUT))
    }

    @Test
    fun resolveStage_returnsActiveMonitoringWhenWorkingOrOnBreakOrCalibrating() {
        assertEquals(MonitoringStage.ACTIVE_MONITORING, AttendanceMonitoringStagePolicy.resolveStage(AttendanceState.WORKING))
        assertEquals(MonitoringStage.ACTIVE_MONITORING, AttendanceMonitoringStagePolicy.resolveStage(AttendanceState.ON_BREAK))
        assertEquals(
            MonitoringStage.ACTIVE_MONITORING,
            AttendanceMonitoringStagePolicy.resolveStage(AttendanceState.NOT_CHECKED_IN, calibrating = true)
        )
    }

    @Test
    fun matchesApprovedOfficeWifi_matchesCaseInsensitivelyAndRejectsPlaceholderBssids() {
        val offices = listOf(sampleOffice(bssid = "AA:BB:CC:DD:EE:01"))
        assertTrue(AttendanceMonitoringStagePolicy.matchesApprovedOfficeWifi("aa:bb:cc:dd:ee:01", false, offices))
        assertFalse(AttendanceMonitoringStagePolicy.matchesApprovedOfficeWifi("aa:bb:cc:dd:ee:01", true, offices))
        assertFalse(AttendanceMonitoringStagePolicy.matchesApprovedOfficeWifi("11:22:33:44:55:66", false, offices))
        assertFalse(AttendanceMonitoringStagePolicy.matchesApprovedOfficeWifi("02:00:00:00:00:00", false, offices))
        assertNull(AttendanceMonitoringStagePolicy.normalizeReadableBssid("00:00:00:00:00:00", false))
    }

    @Test
    fun shouldRunGpsVerification_blocksOffsiteGpsInPassiveStandby() {
        assertFalse(
            AttendanceMonitoringStagePolicy.shouldRunGpsVerification(
                stage = MonitoringStage.PASSIVE_STANDBY,
                wifiMatchedApprovedOffice = false,
                recentGeofenceEnter = false,
                anyOfficeWithoutWifiRequirement = false,
                appInForeground = false
            )
        )
        assertFalse(
            AttendanceMonitoringStagePolicy.shouldRunGpsVerification(
                stage = MonitoringStage.PASSIVE_STANDBY,
                wifiMatchedApprovedOffice = false,
                recentGeofenceEnter = false,
                anyOfficeWithoutWifiRequirement = false,
                appInForeground = true
            )
        )
    }

    @Test
    fun shouldRunGpsVerification_allowsGpsOnOfficeWifiOrGeofenceEnterOrActiveMonitoring() {
        assertTrue(
            AttendanceMonitoringStagePolicy.shouldRunGpsVerification(
                stage = MonitoringStage.PASSIVE_STANDBY,
                wifiMatchedApprovedOffice = true,
                recentGeofenceEnter = false,
                anyOfficeWithoutWifiRequirement = false,
                appInForeground = false
            )
        )
        assertTrue(
            AttendanceMonitoringStagePolicy.shouldRunGpsVerification(
                stage = MonitoringStage.PASSIVE_STANDBY,
                wifiMatchedApprovedOffice = false,
                recentGeofenceEnter = true,
                anyOfficeWithoutWifiRequirement = false,
                appInForeground = false
            )
        )
        assertTrue(
            AttendanceMonitoringStagePolicy.shouldRunGpsVerification(
                stage = MonitoringStage.PASSIVE_STANDBY,
                wifiMatchedApprovedOffice = false,
                recentGeofenceEnter = false,
                anyOfficeWithoutWifiRequirement = true,
                appInForeground = true
            )
        )
        assertTrue(
            AttendanceMonitoringStagePolicy.shouldRunGpsVerification(
                stage = MonitoringStage.ACTIVE_MONITORING,
                wifiMatchedApprovedOffice = false,
                recentGeofenceEnter = false,
                anyOfficeWithoutWifiRequirement = false,
                appInForeground = false
            )
        )
    }

    @Test
    fun shouldRecordOffsiteEvidence_blocksOffsiteCaptureWhenNotCheckedIn() {
        assertFalse(
            AttendanceMonitoringStagePolicy.shouldRecordOffsiteEvidence(
                attendanceState = AttendanceState.NOT_CHECKED_IN,
                matchedReviewOffice = false
            )
        )
        assertTrue(
            AttendanceMonitoringStagePolicy.shouldRecordOffsiteEvidence(
                attendanceState = AttendanceState.NOT_CHECKED_IN,
                matchedReviewOffice = true
            )
        )
        assertTrue(
            AttendanceMonitoringStagePolicy.shouldRecordOffsiteEvidence(
                attendanceState = AttendanceState.WORKING,
                matchedReviewOffice = false
            )
        )
        assertTrue(
            AttendanceMonitoringStagePolicy.shouldRecordOffsiteEvidence(
                attendanceState = AttendanceState.ON_BREAK,
                matchedReviewOffice = false
            )
        )
    }

    @Test
    fun shouldPromptWifiAtOffice_firesOnceWithinCooldownOnGeofenceEnter() {
        val t0 = 1_000_000L
        assertTrue(
            AttendanceMonitoringStagePolicy.shouldPromptWifiAtOffice(
                attendanceState = AttendanceState.NOT_CHECKED_IN,
                recentGeofenceEnter = true,
                wifiMatchedApprovedOffice = false,
                anyOfficeRequiresWifi = true,
                lastPromptElapsedMs = null,
                nowElapsedMs = t0
            )
        )
        // Throttled inside 30m cooldown
        assertFalse(
            AttendanceMonitoringStagePolicy.shouldPromptWifiAtOffice(
                attendanceState = AttendanceState.NOT_CHECKED_IN,
                recentGeofenceEnter = true,
                wifiMatchedApprovedOffice = false,
                anyOfficeRequiresWifi = true,
                lastPromptElapsedMs = t0,
                nowElapsedMs = t0 + 10 * 60_000L
            )
        )
        // Allowed again after 30m cooldown
        assertTrue(
            AttendanceMonitoringStagePolicy.shouldPromptWifiAtOffice(
                attendanceState = AttendanceState.NOT_CHECKED_IN,
                recentGeofenceEnter = true,
                wifiMatchedApprovedOffice = false,
                anyOfficeRequiresWifi = true,
                lastPromptElapsedMs = t0,
                nowElapsedMs = t0 + AttendanceMonitoringStagePolicy.OFFICE_WIFI_PROMPT_COOLDOWN_MS
            )
        )
        // Never prompt if already connected to office Wi-Fi
        assertFalse(
            AttendanceMonitoringStagePolicy.shouldPromptWifiAtOffice(
                attendanceState = AttendanceState.NOT_CHECKED_IN,
                recentGeofenceEnter = true,
                wifiMatchedApprovedOffice = true,
                anyOfficeRequiresWifi = true,
                lastPromptElapsedMs = null,
                nowElapsedMs = t0
            )
        )
    }

    @Test
    fun shouldPromptEmergencyAbsenceNudge_triggersOnceAfterShiftPlus60Minutes() {
        val workDate = "2026-12-07"
        // Before 09:30 AM for 08:30 shift -> false
        assertFalse(
            AttendanceMonitoringStagePolicy.shouldPromptEmergencyAbsenceNudge(
                workDate = workDate,
                nowIst = LocalDateTime.of(2026, 12, 7, 9, 29),
                shiftStartTimeStr = "08:30:00",
                attendanceState = AttendanceState.NOT_CHECKED_IN,
                alreadyPromptedWorkDate = null
            )
        )
        // At 09:30 AM -> true
        assertTrue(
            AttendanceMonitoringStagePolicy.shouldPromptEmergencyAbsenceNudge(
                workDate = workDate,
                nowIst = LocalDateTime.of(2026, 12, 7, 9, 30),
                shiftStartTimeStr = "08:30:00",
                attendanceState = AttendanceState.NOT_CHECKED_IN,
                alreadyPromptedWorkDate = null
            )
        )
        // Already prompted today -> false
        assertFalse(
            AttendanceMonitoringStagePolicy.shouldPromptEmergencyAbsenceNudge(
                workDate = workDate,
                nowIst = LocalDateTime.of(2026, 12, 7, 10, 0),
                shiftStartTimeStr = "08:30:00",
                attendanceState = AttendanceState.NOT_CHECKED_IN,
                alreadyPromptedWorkDate = workDate
            )
        )
        // Already checked in -> false
        assertFalse(
            AttendanceMonitoringStagePolicy.shouldPromptEmergencyAbsenceNudge(
                workDate = workDate,
                nowIst = LocalDateTime.of(2026, 12, 7, 10, 0),
                shiftStartTimeStr = "08:30:00",
                attendanceState = AttendanceState.WORKING,
                alreadyPromptedWorkDate = null
            )
        )
        // After 17:00 -> false
        assertFalse(
            AttendanceMonitoringStagePolicy.shouldPromptEmergencyAbsenceNudge(
                workDate = workDate,
                nowIst = LocalDateTime.of(2026, 12, 7, 17, 0),
                shiftStartTimeStr = "08:30:00",
                attendanceState = AttendanceState.NOT_CHECKED_IN,
                alreadyPromptedWorkDate = null
            )
        )
    }

    @Test
    fun workingSensorTamperTracker_ignoresNotCheckedInAndNormalWifiDisconnect() {
        val tracker = WorkingSensorTamperTracker(graceMs = 5 * 60_000L)
        // Wi-Fi turned off while NOT_CHECKED_IN (e.g. emergency day at home) -> NO alert
        assertEquals(
            WorkingSensorAlertAction.None,
            tracker.evaluate(AttendanceState.NOT_CHECKED_IN, "WIFI_DISABLED", 10_000L)
        )
        assertEquals(
            WorkingSensorAlertAction.None,
            tracker.evaluate(AttendanceState.NOT_CHECKED_IN, "WIFI_DISABLED", 10 * 60_000L)
        )
        // Normal Wi-Fi disconnect when walking out for tea break while WORKING -> NO tamper alert
        assertEquals(
            WorkingSensorAlertAction.None,
            tracker.evaluate(AttendanceState.WORKING, "WIFI_DISCONNECTED", 11 * 60_000L)
        )
        assertEquals(
            WorkingSensorAlertAction.None,
            tracker.evaluate(AttendanceState.WORKING, "WIFI_DISCONNECTED", 20 * 60_000L)
        )
    }

    @Test
    fun workingSensorTamperTracker_warnsImmediatelyThenEscalatesOnceAfterFiveMinutes() {
        val tracker = WorkingSensorTamperTracker(graceMs = 5 * 60_000L)
        val t0 = 100_000L

        // T=0: Wi-Fi switched OFF while WORKING -> immediate employee warning
        assertEquals(
            WorkingSensorAlertAction.WarnEmployee("WIFI_DISABLED"),
            tracker.evaluate(AttendanceState.WORKING, "WIFI_DISABLED", t0)
        )
        // T=3m: Still within 5m grace -> None
        assertEquals(
            WorkingSensorAlertAction.None,
            tracker.evaluate(AttendanceState.WORKING, "WIFI_DISABLED", t0 + 3 * 60_000L)
        )
        // T=5m: Grace expired -> Escalate to manager/regularization ONCE
        assertEquals(
            WorkingSensorAlertAction.EscalateToManager("WIFI_DISABLED", 300L),
            tracker.evaluate(AttendanceState.WORKING, "WIFI_DISABLED", t0 + 5 * 60_000L)
        )
        // T=7m: Already escalated -> None (no duplicate spam)
        assertEquals(
            WorkingSensorAlertAction.None,
            tracker.evaluate(AttendanceState.WORKING, "WIFI_DISABLED", t0 + 7 * 60_000L)
        )
        // T=8m: Restored -> Restored(wasEscalated = true)
        assertEquals(
            WorkingSensorAlertAction.Restored("WIFI_DISABLED", wasEscalated = true),
            tracker.evaluate(AttendanceState.WORKING, "SENSORS_RESTORED", t0 + 8 * 60_000L)
        )
        // T=9m: Subsequent clean tick -> None
        assertEquals(
            WorkingSensorAlertAction.None,
            tracker.evaluate(AttendanceState.WORKING, "SENSORS_RESTORED", t0 + 9 * 60_000L)
        )
    }

    @Test
    fun workingSensorTamperTracker_resetsWithoutEscalationWhenRestoredWithinGrace() {
        val tracker = WorkingSensorTamperTracker(graceMs = 5 * 60_000L)
        val t0 = 50_000L
        assertEquals(
            WorkingSensorAlertAction.WarnEmployee("LOCATION_DISABLED"),
            tracker.evaluate(AttendanceState.WORKING, "LOCATION_DISABLED", t0)
        )
        assertEquals(
            WorkingSensorAlertAction.Restored("LOCATION_DISABLED", wasEscalated = false),
            tracker.evaluate(AttendanceState.WORKING, "SENSORS_RESTORED", t0 + 2 * 60_000L)
        )
    }

    @Test
    fun resolveEffectiveWifiRequired_usesBoundOfficeCrmPolicyWhenMixedOfficesExist() {
        val headOffice = sampleOffice(wifiRequired = true, bssid = "aa:bb:cc:dd:ee:01").copy(id = 1L, locationName = "Head Office")
        val gpsOnlyOffice = sampleOffice(wifiRequired = false, bssid = "aa:bb:cc:dd:ee:02").copy(
            id = 2L,
            locationName = "Intern Campus",
            wifiAccessPoints = emptyList()
        )
        val offices = listOf(headOffice, gpsOnlyOffice)

        // Bound to Head Office (wifi_required = true) -> Wi-Fi strictly required
        assertTrue(AttendanceMonitoringStagePolicy.resolveEffectiveWifiRequired(boundOfficeId = 1L, offices = offices))
        // Bound to GPS-only office (wifi_required = false) -> Wi-Fi NOT required
        assertFalse(AttendanceMonitoringStagePolicy.resolveEffectiveWifiRequired(boundOfficeId = 2L, offices = offices))
        // Unknown / no bound office -> fail-safe true when any office requires Wi-Fi
        assertTrue(AttendanceMonitoringStagePolicy.resolveEffectiveWifiRequired(boundOfficeId = null, offices = offices))
        assertTrue(AttendanceMonitoringStagePolicy.resolveEffectiveWifiRequired(boundOfficeId = 999L, offices = offices))
        assertTrue(AttendanceMonitoringStagePolicy.resolveEffectiveWifiRequired(boundOfficeId = null, offices = emptyList()))
    }

    @Test
    fun workingSensorTamperTracker_skipsWifiDisabledOnlyWhenWifiNotRequired() {
        val tracker = WorkingSensorTamperTracker(graceMs = 5 * 60_000L)
        val t0 = 200_000L

        // GPS-only office (wifiRequired = false): WIFI_DISABLED does not warn or escalate
        assertEquals(
            WorkingSensorAlertAction.None,
            tracker.evaluate(AttendanceState.WORKING, "WIFI_DISABLED", t0, wifiRequired = false)
        )
        assertEquals(
            WorkingSensorAlertAction.None,
            tracker.evaluate(AttendanceState.WORKING, "WIFI_DISABLED", t0 + 10 * 60_000L, wifiRequired = false)
        )
        // Location disabled STILL warns and escalates on GPS-only offices!
        assertEquals(
            WorkingSensorAlertAction.WarnEmployee("LOCATION_DISABLED"),
            tracker.evaluate(AttendanceState.WORKING, "LOCATION_DISABLED", t0 + 11 * 60_000L, wifiRequired = false)
        )
        assertEquals(
            WorkingSensorAlertAction.EscalateToManager("LOCATION_DISABLED", 300L),
            tracker.evaluate(AttendanceState.WORKING, "LOCATION_DISABLED", t0 + 16 * 60_000L, wifiRequired = false)
        )
        // Head Office (wifiRequired = true): WIFI_DISABLED still warns and escalates
        tracker.reset()
        assertEquals(
            WorkingSensorAlertAction.WarnEmployee("WIFI_DISABLED"),
            tracker.evaluate(AttendanceState.WORKING, "WIFI_DISABLED", t0 + 20 * 60_000L, wifiRequired = true)
        )
    }
}
