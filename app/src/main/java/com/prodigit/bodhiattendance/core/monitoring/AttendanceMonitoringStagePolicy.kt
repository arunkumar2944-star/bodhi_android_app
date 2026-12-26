package com.prodigit.bodhiattendance.core.monitoring

import com.prodigit.bodhiattendance.domain.attendance.AttendanceState
import com.prodigit.bodhiattendance.domain.model.AttendanceLocationConfig
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.format.DateTimeFormatter

/**
 * Two-stage privacy-preserving attendance monitoring policy:
 *
 * 1. PASSIVE_STANDBY (NOT_CHECKED_IN):
 *    - No periodic GPS polling and no off-site coordinates stored or uploaded.
 *    - Waits passively for approved Office Wi-Fi BSSID or OS Office Geofence ENTER.
 *    - Prompts employee (not manager) if no check-in occurs 60m after shift start
 *      so sudden emergencies can be submitted via Leave / WFH / On-Duty.
 *
 * 2. ACTIVE_MONITORING (WORKING / ON_BREAK):
 *    - Runs bounded GPS + Wi-Fi presence verification and break/checkout tracking.
 *    - Watches for Wi-Fi/Location being switched OFF while WORKING, giving a 5-minute
 *      employee warning grace before escalating an alert for manager/regularization review.
 */
enum class MonitoringStage {
    PASSIVE_STANDBY,
    ACTIVE_MONITORING
}

object AttendanceMonitoringStagePolicy {

    const val GEOFENCE_ARRIVAL_WINDOW_MS = 3 * 60_000L
    const val STANDBY_POLICY_CHECK_MS = 15 * 60_000L
    const val OFFICE_WIFI_PROMPT_COOLDOWN_MS = 30 * 60_000L
    const val EMERGENCY_NUDGE_DELAY_MINUTES = 60L
    const val EMERGENCY_NUDGE_END_HOUR = 17
    const val SENSOR_TAMPER_GRACE_MS = 5 * 60_000L

    private val INVALID_BSSIDS = setOf("02:00:00:00:00:00", "00:00:00:00:00:00")

    fun resolveStage(
        attendanceState: AttendanceState?,
        calibrating: Boolean = false
    ): MonitoringStage {
        if (calibrating) return MonitoringStage.ACTIVE_MONITORING
        return when (attendanceState) {
            AttendanceState.WORKING,
            AttendanceState.ON_BREAK -> MonitoringStage.ACTIVE_MONITORING
            else -> MonitoringStage.PASSIVE_STANDBY
        }
    }

    fun normalizeReadableBssid(bssid: String?, wifiDisconnected: Boolean): String? {
        if (wifiDisconnected || bssid.isNullOrBlank()) return null
        val trimmed = bssid.trim().lowercase()
        if (trimmed in INVALID_BSSIDS) return null
        return trimmed
    }

    fun matchesApprovedOfficeWifi(
        bssid: String?,
        wifiDisconnected: Boolean,
        offices: List<AttendanceLocationConfig>
    ): Boolean {
        val readable = normalizeReadableBssid(bssid, wifiDisconnected) ?: return false
        return offices.any { office ->
            office.wifiAccessPoints.any { ap -> ap.bssid.equals(readable, ignoreCase = true) }
        }
    }

    fun isRecentGeofenceEnter(
        lastGeofenceEnterElapsedMs: Long?,
        nowElapsedMs: Long
    ): Boolean {
        if (lastGeofenceEnterElapsedMs == null || nowElapsedMs < lastGeofenceEnterElapsedMs) return false
        return (nowElapsedMs - lastGeofenceEnterElapsedMs) <= GEOFENCE_ARRIVAL_WINDOW_MS
    }

    /**
     * Decides whether a GPS fix is permitted in the current verification cycle.
     *
     * In ACTIVE_MONITORING: always true.
     * In PASSIVE_STANDBY: ONLY when triggered by approved Office Wi-Fi, a recent
     * OS Office Geofence ENTER, or when an office does not require Wi-Fi and the
     * employee explicitly has the app open in foreground.
     */
    fun shouldRunGpsVerification(
        stage: MonitoringStage,
        wifiMatchedApprovedOffice: Boolean,
        recentGeofenceEnter: Boolean,
        anyOfficeWithoutWifiRequirement: Boolean,
        appInForeground: Boolean
    ): Boolean {
        if (stage == MonitoringStage.ACTIVE_MONITORING) return true
        if (wifiMatchedApprovedOffice) return true
        if (recentGeofenceEnter) return true
        return anyOfficeWithoutWifiRequirement && appInForeground
    }

    /**
     * Off-site privacy guard: never store/upload GPS coordinates or personal Wi-Fi
     * evidence when the employee has not checked in and is not connected to any
     * approved office router.
     */
    fun shouldRecordOffsiteEvidence(
        attendanceState: AttendanceState?,
        matchedReviewOffice: Boolean
    ): Boolean {
        if (matchedReviewOffice) return true
        return attendanceState == AttendanceState.WORKING || attendanceState == AttendanceState.ON_BREAK
    }

    /**
     * Prompts the employee to enable/connect Office Wi-Fi when OS Geofence ENTER
     * detects arrival at a Wi-Fi-required office while Wi-Fi is off or unconnected.
     */
    fun shouldPromptWifiAtOffice(
        attendanceState: AttendanceState?,
        recentGeofenceEnter: Boolean,
        wifiMatchedApprovedOffice: Boolean,
        anyOfficeRequiresWifi: Boolean,
        lastPromptElapsedMs: Long?,
        nowElapsedMs: Long
    ): Boolean {
        if (attendanceState != AttendanceState.NOT_CHECKED_IN) return false
        if (!recentGeofenceEnter || wifiMatchedApprovedOffice || !anyOfficeRequiresWifi) return false
        if (lastPromptElapsedMs != null && nowElapsedMs >= lastPromptElapsedMs &&
            (nowElapsedMs - lastPromptElapsedMs) < OFFICE_WIFI_PROMPT_COOLDOWN_MS
        ) {
            return false
        }
        return true
    }

    /**
     * Resolves whether Wi-Fi is required for sensor-readiness checks strictly from CRM office
     * configuration (never hardcoded by location name).
     *
     * - When checked in at a known bound office: uses ONLY that office's `wifiRequired` flag
     *   (fails safe to `true` if null/unconfigured).
     * - When no bound office is matched yet: returns `true` if `offices` is empty or any office
     *   requires Wi-Fi.
     */
    fun resolveEffectiveWifiRequired(
        boundOfficeId: Long?,
        offices: List<AttendanceLocationConfig>
    ): Boolean {
        if (boundOfficeId != null) {
            val boundOffice = offices.firstOrNull { it.id == boundOfficeId }
            if (boundOffice != null) {
                return boundOffice.wifiRequired != false
            }
        }
        return offices.isEmpty() || offices.any { it.wifiRequired != false }
    }

    /**
     * Friendly once-per-day employee nudge when still NOT_CHECKED_IN at least 60 minutes
     * after shift start (e.g. 09:30 AM IST for an 08:30 AM shift) so employees facing a
     * sudden emergency can submit Leave / WFH / On-Duty in one tap.
     */
    fun shouldPromptEmergencyAbsenceNudge(
        workDate: String,
        nowIst: LocalDateTime,
        shiftStartTimeStr: String?,
        attendanceState: AttendanceState?,
        alreadyPromptedWorkDate: String?
    ): Boolean {
        if (attendanceState != AttendanceState.NOT_CHECKED_IN) return false
        if (alreadyPromptedWorkDate == workDate) return false
        if (nowIst.toLocalDate().toString() != workDate) return false
        val shiftStart = runCatching {
            LocalTime.parse(shiftStartTimeStr ?: "08:30:00", DateTimeFormatter.ISO_LOCAL_TIME)
        }.getOrDefault(LocalTime.of(8, 30, 0))
        val nudgeTime = shiftStart.plusMinutes(EMERGENCY_NUDGE_DELAY_MINUTES)
        val currentTime = nowIst.toLocalTime()
        return !currentTime.isBefore(nudgeTime) && currentTime.hour < EMERGENCY_NUDGE_END_HOUR
    }
}

sealed interface WorkingSensorAlertAction {
    data object None : WorkingSensorAlertAction
    data class WarnEmployee(val sensorState: String) : WorkingSensorAlertAction
    data class EscalateToManager(
        val sensorState: String,
        val disabledDurationSeconds: Long
    ) : WorkingSensorAlertAction
    data class Restored(val previousSensorState: String, val wasEscalated: Boolean) : WorkingSensorAlertAction
}

/**
 * Tracks sensor-disabled incidents (Wi-Fi radio OFF, Location OFF, or Location permission
 * revoked) strictly while the employee is WORKING. Normal Wi-Fi disconnection when walking
 * outside for a break does NOT trigger a sensor tamper alert.
 */
class WorkingSensorTamperTracker(
    private val graceMs: Long = AttendanceMonitoringStagePolicy.SENSOR_TAMPER_GRACE_MS
) {
    private var activeSensorState: String? = null
    private var startedElapsedMs: Long? = null
    private var employeeWarned: Boolean = false
    private var managerEscalated: Boolean = false

    fun evaluate(
        attendanceState: AttendanceState?,
        sensorState: String,
        nowElapsedMs: Long,
        wifiRequired: Boolean = true
    ): WorkingSensorAlertAction {
        val alertableState = sensorState in ALERTABLE_DISABLED_STATES &&
            (wifiRequired || sensorState != "WIFI_DISABLED")
        val disabledWhileWorking = attendanceState == AttendanceState.WORKING && alertableState

        if (!disabledWhileWorking) {
            val previous = activeSensorState ?: return WorkingSensorAlertAction.None
            val wasEscalated = managerEscalated
            reset()
            return WorkingSensorAlertAction.Restored(previous, wasEscalated)
        }

        if (activeSensorState == null || startedElapsedMs == null || nowElapsedMs < startedElapsedMs!!) {
            activeSensorState = sensorState
            startedElapsedMs = nowElapsedMs
            employeeWarned = true
            managerEscalated = false
            return WorkingSensorAlertAction.WarnEmployee(sensorState)
        }

        activeSensorState = sensorState
        val elapsedDisabledMs = (nowElapsedMs - startedElapsedMs!!).coerceAtLeast(0L)
        if (!managerEscalated && elapsedDisabledMs >= graceMs) {
            managerEscalated = true
            return WorkingSensorAlertAction.EscalateToManager(
                sensorState = sensorState,
                disabledDurationSeconds = elapsedDisabledMs / 1000L
            )
        }

        return WorkingSensorAlertAction.None
    }

    fun reset() {
        activeSensorState = null
        startedElapsedMs = null
        employeeWarned = false
        managerEscalated = false
    }

    companion object {
        val ALERTABLE_DISABLED_STATES = setOf(
            "WIFI_DISABLED",
            "LOCATION_DISABLED",
            "LOCATION_PERMISSION_MISSING"
        )
    }
}
