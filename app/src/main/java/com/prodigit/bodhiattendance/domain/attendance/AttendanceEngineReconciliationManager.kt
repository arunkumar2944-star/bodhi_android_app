package com.prodigit.bodhiattendance.domain.attendance

import com.prodigit.bodhiattendance.data.local.repository.AttendanceEngineStateStore
import com.prodigit.bodhiattendance.data.local.security.TimeAnchorManager

import kotlinx.coroutines.CancellationException


// ============================================================
// ATTENDANCE ENGINE RECONCILIATION MANAGER
//
// Repairs/rebuilds automatic attendance runtime state whenever
// local startup cannot safely continue.
//
// Used for:
//
// - StateUnavailable
// - Android reboot
// - invalid persisted engine state
// - stale local engine state
// - backend-rejected event recovery
// - persistence recovery
//
// Flow:
//
// runtime paused
//      ↓
// Express authoritative attendance state
//      ↓
// fresh trusted-time anchor
//      ↓
// construct SAFE current-boot engine phase
//      ↓
// persist AttendanceState + Phase
//      ↓
// return Ready
//
// ============================================================
//
// IMPORTANT:
//
// We NEVER reconstruct old AbsenceGrace or BreakActive timers
// after reboot.
//
// Why?
//
// elapsedRealtime() belongs to one Android boot session only.
//
// After reboot:
//
// WORKING becomes Present
//
// ON_BREAK cannot safely reconstruct the original absence timing
// from current-boot monotonic time.
//
// Therefore ON_BREAK requires conservative handling described
// below.
// ============================================================

class AttendanceEngineReconciliationManager internal constructor(

    private val bootstrapRepository:
    AttendanceBootstrapRepository,

    private val createFreshAnchor:
    suspend (token: String, deviceId: String) -> Result<com.prodigit.bodhiattendance.data.local.security.StoredTimeAnchor>,

    private val attendanceEngineStateStore:
    AttendanceEngineStateStore

) {

    constructor(
        bootstrapRepository: AttendanceBootstrapRepository,
        timeAnchorManager: TimeAnchorManager,
        attendanceEngineStateStore: AttendanceEngineStateStore
    ) : this(
        bootstrapRepository = bootstrapRepository,
        createFreshAnchor = { token, deviceId ->
            timeAnchorManager.createFreshAnchor(token = token, deviceId = deviceId)
        },
        attendanceEngineStateStore = attendanceEngineStateStore
    )


    // ========================================================
    // RECONCILE
    // ========================================================

    suspend fun reconcile(

        token: String,

        userId: Int,

        companyId: Int,

        deviceId: String,

        resumePhase: AttendanceEnginePhase? = null

    ): AttendanceEngineBootstrapResult {


        // ====================================================
        // BASIC VALIDATION
        // ====================================================

        if (token.isBlank()) {

            return AttendanceEngineBootstrapResult
                .Blocked(
                    reason =
                        "Authenticated session token is unavailable"
                )
        }


        if (userId <= 0) {

            return AttendanceEngineBootstrapResult
                .Blocked(
                    reason =
                        "Valid authenticated user ID is required"
                )
        }


        if (companyId <= 0) {

            return AttendanceEngineBootstrapResult
                .Blocked(
                    reason =
                        "Valid company ID is required"
                )
        }


        if (deviceId.isBlank()) {

            return AttendanceEngineBootstrapResult
                .Blocked(
                    reason =
                        "Registered device ID is required"
                )
        }


        // ====================================================
        // GET AUTHORITATIVE EXPRESS STATE
        // ====================================================

        val serverStateResult =
            try {

                bootstrapRepository
                    .getCurrentAttendanceState(

                        token =
                            token,

                        userId =
                            userId,

                        companyId =
                            companyId,

                        deviceId =
                            deviceId
                    )

            } catch (
                e: CancellationException
            ) {

                throw e

            } catch (
                e: Exception
            ) {

                return AttendanceEngineBootstrapResult
                    .RetryLater(

                        reason =
                            e.message
                                ?: "Unable to obtain authoritative attendance state",

                        error =
                            e
                    )
            }


        if (serverStateResult.isFailure) {

            val error =
                serverStateResult
                    .exceptionOrNull()


            return AttendanceEngineBootstrapResult
                .RetryLater(

                    reason =
                        error?.message
                            ?: "Unable to obtain authoritative attendance state",

                    error =
                        error
                )
        }


        val serverState =
            try {

                serverStateResult
                    .getOrThrow()

            } catch (
                e: CancellationException
            ) {

                throw e

            } catch (
                e: Exception
            ) {

                return AttendanceEngineBootstrapResult
                    .Failure(
                        error = e
                    )
            }


        // ====================================================
        // SERVER STATE IS AUTHORITATIVE
        //
        // Express owns the authoritative attendanceState.
        // Informational fields like latestEventType or onDutyActive
        // may legitimately differ during admin regularizations,
        // day-end auto-closures, or next-day rollovers, so never
        // block startup on metadata mismatches.
        // ====================================================


        // ====================================================
        // CREATE FRESH TRUSTED TIME ANCHOR
        //
        // Reconciliation establishes a clean current-boot trust
        // context before automatic attendance resumes.
        //
        // TimeAnchorManager already persists the anchor in Room
        // before exposing it to the application.
        // ====================================================

        val anchorResult =
            try {

                createFreshAnchor(
                    token,
                    deviceId
                )

            } catch (
                e: CancellationException
            ) {

                throw e

            } catch (
                e: Exception
            ) {

                return AttendanceEngineBootstrapResult
                    .RetryLater(

                        reason =
                            e.message
                                ?: "Unable to create fresh trusted time anchor",

                        error =
                            e
                    )
            }


        if (anchorResult.isFailure) {

            val error =
                anchorResult
                    .exceptionOrNull()


            return AttendanceEngineBootstrapResult
                .RetryLater(

                    reason =
                        error?.message
                            ?: "Unable to create fresh trusted time anchor",

                    error =
                        error
                )
        }


        val anchor = anchorResult.getOrThrow()

        // ====================================================
        // BUILD SAFE CURRENT-BOOT ENGINE PHASE
        // ====================================================

        val resumed = DeparturePhaseRecovery.compatible(serverState.attendanceState, resumePhase)
        val phaseResult = resumed?.let { SafePhaseResult.Ready(it) } ?: buildSafePhase(
            serverState = serverState,
            anchor = anchor
        )


        if (phaseResult is SafePhaseResult.Blocked) {

            return AttendanceEngineBootstrapResult
                .Blocked(
                    reason =
                        phaseResult.reason
                )
        }


        // The caller may supply only same-day, same-boot Room-restored timing.
        // Server state still wins; fresh sensors must revalidate before any event.
        val phase = (phaseResult as SafePhaseResult.Ready).phase


        // ====================================================
        // PERSIST RECONCILED STATE
        //
        // This writes the CURRENT bootId through the existing
        // AttendanceEngineStateStore.
        // ====================================================

        try {

            attendanceEngineStateStore
                .saveCurrentState(

                    userId =
                        userId,

                    companyId =
                        companyId,

                    deviceId =
                        deviceId,

                    attendanceState =
                        serverState
                            .attendanceState,

                    phase =
                        phase
                )

        } catch (
            e: CancellationException
        ) {

            throw e

        } catch (
            e: Exception
        ) {

            return AttendanceEngineBootstrapResult
                .RetryLater(

                    reason =
                        e.message
                            ?: "Unable to persist reconciled attendance engine state",

                    error =
                        e
                )
        }


        // ====================================================
        // READY
        // ====================================================

        return AttendanceEngineBootstrapResult
            .Ready(

                attendanceState =
                    serverState
                        .attendanceState,

                phase =
                    phase,

                officeId = serverState.officeId
            )
    }


    // ========================================================
    // SAFE PHASE RESULT
    // ========================================================

    private sealed class SafePhaseResult {


        data class Ready(

            val phase:
            AttendanceEnginePhase

        ) : SafePhaseResult()


        data class Blocked(

            val reason:
            String

        ) : SafePhaseResult()
    }


    // ========================================================
    // BUILD SAFE PHASE AFTER SERVER RECONCILIATION
    //
    // IMPORTANT:
    //
    // We NEVER manufacture historical monotonic timestamps.
    // ========================================================

    private fun buildSafePhase(

        serverState:
        AttendanceBootstrapState,

        anchor: com.prodigit.bodhiattendance.data.local.security.StoredTimeAnchor

    ): SafePhaseResult {


        return when (
            serverState.attendanceState
        ) {


            // =================================================
            // NOT CHECKED IN
            // =================================================

            AttendanceState.NOT_CHECKED_IN -> {


                SafePhaseResult.Ready(
                    phase =
                        AttendanceEnginePhase
                            .NotMonitoring
                )
            }


            // =================================================
            // WORKING
            //
            // Fresh reconciliation means we do not know of an
            // active current-boot absence timer.
            //
            // Start safely from Present.
            //
            // The next real sensor observation may immediately
            // move to AbsenceGrace if office presence is absent.
            // =================================================

            AttendanceState.WORKING -> {


                SafePhaseResult.Ready(
                    phase =
                        AttendanceEnginePhase
                            .Present
                )
            }


            // =================================================
            // ON BREAK
            //
            // Reconstruct BreakActive timing in the current boot's
            // monotonic coordinate space using Express's authoritative
            // BREAK_START effectiveEventTime and the fresh trusted
            // TimeAnchor (pure server-time delta, zero phone-clock trust).
            // =================================================

            AttendanceState.ON_BREAK -> {
                val anchorElapsed = anchor.elapsedRealtimeMs.coerceAtLeast(0L)
                val breakElapsedMs = computeServerElapsedMs(
                    startIso = serverState.lastEventEffectiveTime,
                    referenceIso = anchor.serverTime.takeIf { it.isNotBlank() } ?: serverState.serverTime
                )
                val absenceStartedElapsed = (anchorElapsed - breakElapsedMs).coerceAtLeast(0L)
                SafePhaseResult.Ready(
                    phase = AttendanceEnginePhase.BreakActive(
                        absenceStartedElapsedRealtimeMs = absenceStartedElapsed,
                        breakConfirmedElapsedRealtimeMs = anchorElapsed
                    )
                )
            }


            // =================================================
            // CHECKED OUT
            // =================================================

            AttendanceState.CHECKED_OUT -> {


                SafePhaseResult.Ready(
                    phase =
                        AttendanceEnginePhase
                            .NotMonitoring
                )
            }


            // =================================================
            // OUTSIDE WORK
            // =================================================

            AttendanceState.ON_DUTY -> {


                SafePhaseResult.Ready(
                    phase =
                        AttendanceEnginePhase
                            .OnDutyBypass
                )
            }
        }
    }

    private fun computeServerElapsedMs(startIso: String?, referenceIso: String?): Long {
        val startMs = parseServerInstantMs(startIso) ?: return 0L
        val refMs = parseServerInstantMs(referenceIso) ?: return 0L
        return (refMs - startMs).coerceAtLeast(0L)
    }

    private fun parseServerInstantMs(iso: String?): Long? {
        if (iso.isNullOrBlank()) return null
        val trimmed = iso.trim()
        return runCatching { java.time.OffsetDateTime.parse(trimmed).toInstant().toEpochMilli() }
            .recoverCatching { java.time.Instant.parse(trimmed).toEpochMilli() }
            .getOrNull()
    }
}
