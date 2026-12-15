package com.prodigit.bodhiattendance.domain.attendance

import junit.framework.TestCase.assertEquals
import junit.framework.TestCase.assertNotNull
import junit.framework.TestCase.assertTrue
import org.junit.Test

class AttendancePresenceDecisionEngineTest {


    @Test
    fun uncertainEvidence_preservesUnconfirmedGrace_withoutEvent() {
        val result = AttendancePresenceDecisionEngine.evaluate(
            AttendanceState.WORKING, AttendanceEnginePhase.AbsenceGrace(1000L),
            OfficePresenceSnapshot(false, true, capturedAtElapsedRealtimeMs = 500000L, observationUncertain = true),
            AttendanceEnginePolicy(180000L, 5400000L, wifiRequired = true, bleRequired = false))
        assertTrue(result is AttendanceEngineDecision.NoAttendanceEvent)
        assertEquals(AttendanceEnginePhase.AbsenceGrace(1000L), (result as AttendanceEngineDecision.NoAttendanceEvent).nextPhase)
    }
    @Test
    fun uncertainEvidence_doesNotCheckInOrEndBreak() {
        val policy = AttendanceEnginePolicy(180000L, 5400000L, true, false)
        val evidence = OfficePresenceSnapshot(true, true, capturedAtElapsedRealtimeMs = 500000L, observationUncertain = true)
        val checkIn = AttendancePresenceDecisionEngine.evaluate(AttendanceState.NOT_CHECKED_IN, AttendanceEnginePhase.NotMonitoring, evidence, policy)
        val endBreak = AttendancePresenceDecisionEngine.evaluate(AttendanceState.ON_BREAK, AttendanceEnginePhase.BreakActive(1000L, 181000L), evidence, policy)
        assertTrue(checkIn is AttendanceEngineDecision.NoAttendanceEvent)
        assertTrue(endBreak is AttendanceEngineDecision.NoAttendanceEvent)
    }

    @Test
    fun outsideAfterObservationGap_confirmsBreakUsingOriginalDeparture() {
        val original = AttendanceEnginePhase.AbsenceGrace(1000L)
        val uncertain = AttendancePresenceDecisionEngine.evaluate(
            AttendanceState.WORKING, original,
            OfficePresenceSnapshot(false, false, capturedAtElapsedRealtimeMs = 250000L, observationUncertain = true),
            AttendanceEnginePolicy(180000L, 5400000L, true, false)) as AttendanceEngineDecision.NoAttendanceEvent
        assertEquals(original, uncertain.nextPhase)
        val confirmed = AttendancePresenceDecisionEngine.evaluate(
            AttendanceState.WORKING, uncertain.nextPhase,
            OfficePresenceSnapshot(false, false, capturedAtElapsedRealtimeMs = 280000L),
            AttendanceEnginePolicy(180000L, 5400000L, true, false)) as AttendanceEngineDecision.CreateAttendanceEvent
        assertEquals(AttendanceEventType.BREAK_START, confirmed.eventType)
        assertEquals(1000L, confirmed.eventElapsedRealtimeMs)
    }

    @Test
    fun uncertainAtCheckoutDeadline_doesNotCheckout_untilFreshOutsideEvidence() {
        val original = AttendanceEnginePhase.BreakActive(1000L, 181000L)
        val policy = AttendanceEnginePolicy(180000L, 5400000L, true, false)
        val unknown = AttendancePresenceDecisionEngine.evaluate(AttendanceState.ON_BREAK, original,
            OfficePresenceSnapshot(false, false, capturedAtElapsedRealtimeMs = 5500000L, observationUncertain = true), policy)
        assertTrue(unknown is AttendanceEngineDecision.NoAttendanceEvent)
        val confirmed = AttendancePresenceDecisionEngine.evaluate(AttendanceState.ON_BREAK, original,
            OfficePresenceSnapshot(false, false, capturedAtElapsedRealtimeMs = 5530000L), policy)
        assertTrue(confirmed is AttendanceEngineDecision.ClassifyCheckout)
        assertEquals(1000L, (confirmed as AttendanceEngineDecision.ClassifyCheckout).effectiveCheckoutElapsedRealtimeMs)
    }

    @Test
    fun verifiedReturnCancelsRetainedGrace() {
        val result = AttendancePresenceDecisionEngine.evaluate(AttendanceState.WORKING,
            AttendanceEnginePhase.AbsenceGrace(1000L),
            OfficePresenceSnapshot(true, true, capturedAtElapsedRealtimeMs = 280000L),
            AttendanceEnginePolicy(180000L, 5400000L, true, false)) as AttendanceEngineDecision.NoAttendanceEvent
        assertEquals(AttendanceEnginePhase.Present, result.nextPhase)
    }

    @Test
    fun repeatedCallbacksDuringGrace_doNotResetGraceTimer() {
        val originalDeparture = 1000L
        val policy = AttendanceEnginePolicy(180000L, 5400000L, true, false)
        // Callback 1 at +30s
        val call1 = AttendancePresenceDecisionEngine.evaluate(
            AttendanceState.WORKING,
            AttendanceEnginePhase.AbsenceGrace(originalDeparture),
            OfficePresenceSnapshot(false, false, capturedAtElapsedRealtimeMs = 31000L),
            policy
        ) as AttendanceEngineDecision.NoAttendanceEvent
        assertEquals(AttendanceEnginePhase.AbsenceGrace(originalDeparture), call1.nextPhase)

        // Callback 2 at +90s
        val call2 = AttendancePresenceDecisionEngine.evaluate(
            AttendanceState.WORKING,
            call1.nextPhase,
            OfficePresenceSnapshot(false, false, capturedAtElapsedRealtimeMs = 91000L),
            policy
        ) as AttendanceEngineDecision.NoAttendanceEvent
        assertEquals(AttendanceEnginePhase.AbsenceGrace(originalDeparture), call2.nextPhase)

        // Callback 3 at +180s (3 minutes reached)
        val call3 = AttendancePresenceDecisionEngine.evaluate(
            AttendanceState.WORKING,
            call2.nextPhase,
            OfficePresenceSnapshot(false, false, capturedAtElapsedRealtimeMs = 181000L),
            policy
        ) as AttendanceEngineDecision.CreateAttendanceEvent
        assertEquals(AttendanceEventType.BREAK_START, call3.eventType)
        assertEquals(originalDeparture, call3.eventElapsedRealtimeMs)
    }

    @Test
    fun processRecoveryDuringGrace_retainsOriginalAbsenceTime() {
        val originalDeparture = 10000L
        val recoveredPhase = DeparturePhaseRecovery.compatible(
            AttendanceState.WORKING,
            AttendanceEnginePhase.AbsenceGrace(originalDeparture)
        )
        assertNotNull(recoveredPhase)
        val policy = AttendanceEnginePolicy(180000L, 5400000L, true, false)
        // Evaluates at +180s from original departure after process recovery
        val result = AttendancePresenceDecisionEngine.evaluate(
            AttendanceState.WORKING,
            recoveredPhase!!,
            OfficePresenceSnapshot(false, false, capturedAtElapsedRealtimeMs = 190001L),
            policy
        ) as AttendanceEngineDecision.CreateAttendanceEvent
        assertEquals(AttendanceEventType.BREAK_START, result.eventType)
        assertEquals(originalDeparture, result.eventElapsedRealtimeMs)
    }

    // ========================================================
    // TEST POLICY
    //
    // 3 minutes  = 180,000 ms
    // 90 minutes = 5,400,000 ms
    // ========================================================

    private val policy =
        AttendanceEnginePolicy(
            gracePeriodMs = 3 * 60 * 1000L,
            maximumAbsenceMs = 90 * 60 * 1000L,
            wifiRequired = true,
            bleRequired = false
        )


    // ========================================================
    // TEST 1
    //
    // NOT_CHECKED_IN
    // +
    // Geofence verified
    // +
    // Wi-Fi verified
    //
    // => CHECK_IN
    // ========================================================

    @Test
    fun validPresence_whenNotCheckedIn_createsCheckIn() {

        val snapshot =
            OfficePresenceSnapshot(
                geofenceVerified = true,
                wifiVerified = true,
                capturedAtElapsedRealtimeMs = 1_000_000L
            )


        val result =
            AttendancePresenceDecisionEngine.evaluate(
                attendanceState =
                    AttendanceState.NOT_CHECKED_IN,

                currentPhase =
                    AttendanceEnginePhase.NotMonitoring,

                presence =
                    snapshot,

                policy =
                    policy
            )


        assertTrue(
            result is AttendanceEngineDecision.CreateAttendanceEvent
        )


        result as AttendanceEngineDecision.CreateAttendanceEvent


        assertEquals(
            AttendanceEventType.CHECK_IN,
            result.eventType
        )


        assertEquals(
            AttendanceState.WORKING,
            result.expectedNextAttendanceState
        )


        assertEquals(
            1_000_000L,
            result.eventElapsedRealtimeMs
        )
    }


    // ========================================================
    // TEST 2
    //
    // WORKING
    // +
    // presence lost
    //
    // => start grace
    //
    // NO attendance event
    // ========================================================

    @Test
    fun presenceLost_whenWorking_startsGraceWithoutAttendanceEvent() {

        val snapshot =
            OfficePresenceSnapshot(
                geofenceVerified = false,
                wifiVerified = true,
                capturedAtElapsedRealtimeMs = 2_000_000L
            )


        val result =
            AttendancePresenceDecisionEngine.evaluate(
                attendanceState =
                    AttendanceState.WORKING,

                currentPhase =
                    AttendanceEnginePhase.Present,

                presence =
                    snapshot,

                policy =
                    policy
            )


        assertTrue(
            result is AttendanceEngineDecision.NoAttendanceEvent
        )


        result as AttendanceEngineDecision.NoAttendanceEvent


        assertTrue(
            result.nextPhase is
                    AttendanceEnginePhase.AbsenceGrace
        )


        val grace =
            result.nextPhase as
                    AttendanceEnginePhase.AbsenceGrace


        assertEquals(
            2_000_000L,
            grace.absenceStartedElapsedRealtimeMs
        )
    }


    // ========================================================
    // TEST 3
    //
    // Employee returns before 3 minutes.
    //
    // => grace cancelled
    // => PRESENT
    // => NO BREAK_START
    // ========================================================

    @Test
    fun presenceReturnsBeforeGraceEnds_doesNotCreateBreakStart() {

        val absenceStarted =
            3_000_000L


        val gracePhase =
            AttendanceEnginePhase.AbsenceGrace(
                absenceStartedElapsedRealtimeMs =
                    absenceStarted
            )


        // Returns after 2 minutes.

        val snapshot =
            OfficePresenceSnapshot(
                geofenceVerified = true,
                wifiVerified = true,
                capturedAtElapsedRealtimeMs =
                    absenceStarted +
                            (2 * 60 * 1000L)
            )


        val result =
            AttendancePresenceDecisionEngine.evaluate(
                attendanceState =
                    AttendanceState.WORKING,

                currentPhase =
                    gracePhase,

                presence =
                    snapshot,

                policy =
                    policy
            )


        assertTrue(
            result is AttendanceEngineDecision.NoAttendanceEvent
        )


        result as AttendanceEngineDecision.NoAttendanceEvent


        assertEquals(
            AttendanceEnginePhase.Present,
            result.nextPhase
        )
    }


    // ========================================================
    // TEST 4
    //
    // Employee remains absent for 3 minutes.
    //
    // => BREAK_START
    // ========================================================

    @Test
    fun absenceReachesGracePeriod_createsBreakStart() {

        val absenceStarted =
            4_000_000L


        val gracePhase =
            AttendanceEnginePhase.AbsenceGrace(
                absenceStartedElapsedRealtimeMs =
                    absenceStarted
            )


        val threeMinutesLater =
            absenceStarted +
                    (3 * 60 * 1000L)


        val snapshot =
            OfficePresenceSnapshot(
                geofenceVerified = false,
                wifiVerified = false,
                capturedAtElapsedRealtimeMs =
                    threeMinutesLater
            )


        val result =
            AttendancePresenceDecisionEngine.evaluate(
                attendanceState =
                    AttendanceState.WORKING,

                currentPhase =
                    gracePhase,

                presence =
                    snapshot,

                policy =
                    policy
            )


        assertTrue(
            result is AttendanceEngineDecision.CreateAttendanceEvent
        )


        result as AttendanceEngineDecision.CreateAttendanceEvent


        assertEquals(
            AttendanceEventType.BREAK_START,
            result.eventType
        )


        assertEquals(
            AttendanceState.ON_BREAK,
            result.expectedNextAttendanceState
        )


        assertEquals(
            absenceStarted,
            result.eventElapsedRealtimeMs
        )


        assertTrue(
            result.nextPhase is
                    AttendanceEnginePhase.BreakActive
        )
    }


    // ========================================================
    // TEST 5
    //
    // ON_BREAK
    // +
    // presence restored
    //
    // => BREAK_END
    // ========================================================

    @Test
    fun presenceRestored_whenOnBreak_createsBreakEnd() {

        val absenceStarted =
            5_000_000L


        val breakStarted =
            absenceStarted +
                    (3 * 60 * 1000L)


        val breakPhase =
            AttendanceEnginePhase.BreakActive(
                absenceStartedElapsedRealtimeMs =
                    absenceStarted,

                breakConfirmedElapsedRealtimeMs =
                    breakStarted
            )


        val returnedAt =
            absenceStarted +
                    (20 * 60 * 1000L)


        val snapshot =
            OfficePresenceSnapshot(
                geofenceVerified = true,
                wifiVerified = true,
                capturedAtElapsedRealtimeMs =
                    returnedAt
            )


        val result =
            AttendancePresenceDecisionEngine.evaluate(
                attendanceState =
                    AttendanceState.ON_BREAK,

                currentPhase =
                    breakPhase,

                presence =
                    snapshot,

                policy =
                    policy
            )


        assertTrue(
            result is AttendanceEngineDecision.CreateAttendanceEvent
        )


        result as AttendanceEngineDecision.CreateAttendanceEvent


        assertEquals(
            AttendanceEventType.BREAK_END,
            result.eventType
        )


        assertEquals(
            AttendanceState.WORKING,
            result.expectedNextAttendanceState
        )


        assertEquals(
            returnedAt,
            result.eventElapsedRealtimeMs
        )
    }


    // ========================================================
    // TEST 6
    //
    // Employee remains absent for 89 minutes.
    //
    // => still BREAK_ACTIVE
    // => NO CHECK_OUT
    // ========================================================

    @Test
    fun absenceBelowMaximum_doesNotClassifyCheckout() {

        val absenceStarted =
            6_000_000L


        val breakPhase =
            AttendanceEnginePhase.BreakActive(
                absenceStartedElapsedRealtimeMs =
                    absenceStarted,

                breakConfirmedElapsedRealtimeMs =
                    absenceStarted +
                            (3 * 60 * 1000L)
            )


        val snapshot =
            OfficePresenceSnapshot(
                geofenceVerified = false,
                wifiVerified = false,
                capturedAtElapsedRealtimeMs =
                    absenceStarted +
                            (89 * 60 * 1000L)
            )


        val result =
            AttendancePresenceDecisionEngine.evaluate(
                attendanceState =
                    AttendanceState.ON_BREAK,

                currentPhase =
                    breakPhase,

                presence =
                    snapshot,

                policy =
                    policy
            )


        assertTrue(
            result is AttendanceEngineDecision.NoAttendanceEvent
        )


        result as AttendanceEngineDecision.NoAttendanceEvent


        assertTrue(
            result.nextPhase is
                    AttendanceEnginePhase.BreakActive
        )
    }


    // ========================================================
    // TEST 7
    //
    // Employee remains absent for 90 minutes.
    //
    // => classify CHECK_OUT
    //
    // IMPORTANT:
    //
    // effective checkout time must be ORIGINAL absence time,
    // NOT 90-minute decision time.
    // ========================================================

    @Test
    fun absenceReachesMaximum_classifiesOriginalExitAsCheckout() {

        val absenceStarted =
            7_000_000L


        val breakPhase =
            AttendanceEnginePhase.BreakActive(
                absenceStartedElapsedRealtimeMs =
                    absenceStarted,

                breakConfirmedElapsedRealtimeMs =
                    absenceStarted +
                            (3 * 60 * 1000L)
            )


        val classifiedAt =
            absenceStarted +
                    (90 * 60 * 1000L)


        val snapshot =
            OfficePresenceSnapshot(
                geofenceVerified = false,
                wifiVerified = false,
                capturedAtElapsedRealtimeMs =
                    classifiedAt
            )


        val result =
            AttendancePresenceDecisionEngine.evaluate(
                attendanceState =
                    AttendanceState.ON_BREAK,

                currentPhase =
                    breakPhase,

                presence =
                    snapshot,

                policy =
                    policy
            )


        assertTrue(
            result is AttendanceEngineDecision.ClassifyCheckout
        )


        result as AttendanceEngineDecision.ClassifyCheckout


        assertEquals(
            absenceStarted,
            result.effectiveCheckoutElapsedRealtimeMs
        )


        assertEquals(
            classifiedAt,
            result.classifiedAtElapsedRealtimeMs
        )
    }


    // ========================================================
    // TEST 8
    //
    // Geofence true
    // Wi-Fi false
    //
    // This is NOT valid office presence.
    //
    // Both are mandatory in V1.
    // ========================================================

    @Test
    fun geofenceOnly_isNotValidOfficePresence() {

        val snapshot =
            OfficePresenceSnapshot(
                geofenceVerified = true,
                wifiVerified = false,
                capturedAtElapsedRealtimeMs = 8_000_000L
            )


        assertEquals(
            false,
            snapshot.isValidOfficePresence(policy)
        )
    }


    // ========================================================
    // TEST 9
    //
    // Wi-Fi true
    // Geofence false
    //
    // Also NOT valid presence.
    // ========================================================

    @Test
    fun wifiOnly_isNotValidOfficePresence() {

        val snapshot =
            OfficePresenceSnapshot(
                geofenceVerified = false,
                wifiVerified = true,
                capturedAtElapsedRealtimeMs = 9_000_000L
            )


        assertEquals(
            false,
            snapshot.isValidOfficePresence(policy)
        )
    }


    // ========================================================
    // TEST 10
    //
    // Both verified.
    // ========================================================

    @Test
    fun geofenceAndWifi_isValidOfficePresence() {

        val snapshot =
            OfficePresenceSnapshot(
                geofenceVerified = true,
                wifiVerified = true,
                capturedAtElapsedRealtimeMs = 10_000_000L
            )


        assertEquals(
            true,
            snapshot.isValidOfficePresence(policy)
        )
    }

    @Test
    fun gpsOnlyOffice_allowsCheckInWithoutWifiOrBle() {
        val result = AttendancePresenceDecisionEngine.evaluate(
            attendanceState = AttendanceState.NOT_CHECKED_IN,
            currentPhase = AttendanceEnginePhase.NotMonitoring,
            presence = OfficePresenceSnapshot(
                geofenceVerified = true,
                wifiVerified = false,
                capturedAtElapsedRealtimeMs = 1_000L
            ),
            policy = policy.copy(wifiRequired = false, bleRequired = false)
        )
        assertTrue(result is AttendanceEngineDecision.CreateAttendanceEvent)
    }

    @Test
    fun mandatoryWifi_blocksCheckInWhenWifiMissing() {
        val result = AttendancePresenceDecisionEngine.evaluate(
            attendanceState = AttendanceState.NOT_CHECKED_IN,
            currentPhase = AttendanceEnginePhase.NotMonitoring,
            presence = OfficePresenceSnapshot(
                geofenceVerified = true,
                wifiVerified = false,
                capturedAtElapsedRealtimeMs = 1_000L
            ),
            policy = policy.copy(wifiRequired = true, bleRequired = false)
        )
        assertTrue(result is AttendanceEngineDecision.NoAttendanceEvent)
    }

    @Test
    fun mandatoryBeacon_blocksCheckInWhenBeaconMissing() {
        val result = AttendancePresenceDecisionEngine.evaluate(
            attendanceState = AttendanceState.NOT_CHECKED_IN,
            currentPhase = AttendanceEnginePhase.NotMonitoring,
            presence = OfficePresenceSnapshot(
                geofenceVerified = true,
                wifiVerified = true,
                beaconVerified = false,
                capturedAtElapsedRealtimeMs = 1_000L
            ),
            policy = policy.copy(wifiRequired = true, bleRequired = true)
        )
        assertTrue(result is AttendanceEngineDecision.NoAttendanceEvent)
    }

    @Test
    fun missingOfficeRequirements_blocksEngine() {
        val result = AttendancePresenceDecisionEngine.evaluate(
            attendanceState = AttendanceState.NOT_CHECKED_IN,
            currentPhase = AttendanceEnginePhase.NotMonitoring,
            presence = OfficePresenceSnapshot(
                geofenceVerified = true,
                wifiVerified = true,
                capturedAtElapsedRealtimeMs = 1_000L
            ),
            policy = policy.copy(wifiRequired = null)
        )
        assertTrue(result is AttendanceEngineDecision.Blocked)
    }
    @Test
    fun crmPolicyControlsRequiredEvidence() {
        val gpsOnlyEvidence = OfficePresenceSnapshot(true, false, false, 1000L)
        assertTrue(gpsOnlyEvidence.isValidOfficePresence(policy.copy(wifiRequired = false)))
        assertEquals(false, gpsOnlyEvidence.isValidOfficePresence(policy.copy(wifiRequired = true)))
        assertEquals(false, gpsOnlyEvidence.isValidOfficePresence(policy.copy(wifiRequired = false, bleRequired = true)))
    }

    @Test
    fun missingCrmPolicyBlocksEvaluation() {
        val result = AttendancePresenceDecisionEngine.evaluate(
            AttendanceState.NOT_CHECKED_IN,
            AttendanceEnginePhase.NotMonitoring,
            OfficePresenceSnapshot(true, true, true, 1000L),
            policy.copy(wifiRequired = null)
        )
        assertTrue(result is AttendanceEngineDecision.Blocked)
    }

    @Test
    fun onBreakReturnAfterServiceRecovery_recordsBreakEndEvenWithoutBreakActivePhase() {
        val result = AttendancePresenceDecisionEngine.evaluate(
            attendanceState = AttendanceState.ON_BREAK,
            currentPhase = AttendanceEnginePhase.NotMonitoring,
            presence = OfficePresenceSnapshot(
                geofenceVerified = true,
                wifiVerified = true,
                capturedAtElapsedRealtimeMs = 2_500_000L
            ),
            policy = policy
        )
        assertTrue(result is AttendanceEngineDecision.CreateAttendanceEvent)
        assertEquals(
            AttendanceEventType.BREAK_END,
            (result as AttendanceEngineDecision.CreateAttendanceEvent).eventType
        )
        assertEquals(AttendanceEnginePhase.Present, result.nextPhase)
    }

    @Test
    fun daytimeClientMeetingExceeding90Minutes_staysOnBreakAndResumesWorkingOnReturn() {
        // Boot at 08:00 IST -> 18:00 IST is at +10h = 36,000,000 ms
        val eighteenHundredIst = 36_000_000L
        // Left for client meeting at 09:45 IST (+1h45m = 6,300,000 ms)
        val exitAt0945 = 6_300_000L
        val breakPhase = AttendanceEnginePhase.BreakActive(
            absenceStartedElapsedRealtimeMs = exitAt0945,
            breakConfirmedElapsedRealtimeMs = exitAt0945 + 180_000L
        )

        // Evaluated at 11:25 IST (+100 mins after exit, still daytime < 18:00 IST) -> MUST stay ON_BREAK!
        val at1125 = exitAt0945 + 100 * 60_000L
        val daytimeDecision = AttendancePresenceDecisionEngine.evaluate(
            attendanceState = AttendanceState.ON_BREAK,
            currentPhase = breakPhase,
            presence = OfficePresenceSnapshot(
                geofenceVerified = false,
                wifiVerified = false,
                capturedAtElapsedRealtimeMs = at1125,
                eveningCheckoutStartElapsedRealtimeMs = eighteenHundredIst
            ),
            policy = policy
        )
        assertTrue(daytimeDecision is AttendanceEngineDecision.NoAttendanceEvent)
        assertEquals(breakPhase, (daytimeDecision as AttendanceEngineDecision.NoAttendanceEvent).nextPhase)

        // Evaluated at 16:30 IST (employee returns to office after client meeting) -> BREAK_END -> WORKING!
        val at1630 = 30_600_000L
        val returnDecision = AttendancePresenceDecisionEngine.evaluate(
            attendanceState = AttendanceState.ON_BREAK,
            currentPhase = daytimeDecision.nextPhase,
            presence = OfficePresenceSnapshot(
                geofenceVerified = true,
                wifiVerified = true,
                capturedAtElapsedRealtimeMs = at1630,
                eveningCheckoutStartElapsedRealtimeMs = eighteenHundredIst
            ),
            policy = policy
        )
        assertTrue(returnDecision is AttendanceEngineDecision.CreateAttendanceEvent)
        returnDecision as AttendanceEngineDecision.CreateAttendanceEvent
        assertEquals(AttendanceEventType.BREAK_END, returnDecision.eventType)
        assertEquals(AttendanceState.WORKING, returnDecision.expectedNextAttendanceState)

        // Even if client meeting ran slightly past 18:00 IST (e.g. 18:20 IST), employee still has
        // the full 90-minute evening window from 18:00 IST to return before auto-checkout.
        val at1820 = eighteenHundredIst + 20 * 60_000L
        val earlyEveningDecision = AttendancePresenceDecisionEngine.evaluate(
            attendanceState = AttendanceState.ON_BREAK,
            currentPhase = breakPhase,
            presence = OfficePresenceSnapshot(
                geofenceVerified = false,
                wifiVerified = false,
                capturedAtElapsedRealtimeMs = at1820,
                eveningCheckoutStartElapsedRealtimeMs = eighteenHundredIst
            ),
            policy = policy
        )
        assertTrue(earlyEveningDecision is AttendanceEngineDecision.NoAttendanceEvent)

        // Evening exit at 18:30 IST evaluated 90 minutes later at 20:00 IST -> ClassifyCheckout at 18:30 IST!
        val exitAt1830 = eighteenHundredIst + 30 * 60_000L
        val eveningBreakPhase = AttendanceEnginePhase.BreakActive(
            absenceStartedElapsedRealtimeMs = exitAt1830,
            breakConfirmedElapsedRealtimeMs = exitAt1830 + 180_000L
        )
        val at2000 = exitAt1830 + 90 * 60_000L
        val eveningCheckout = AttendancePresenceDecisionEngine.evaluate(
            attendanceState = AttendanceState.ON_BREAK,
            currentPhase = eveningBreakPhase,
            presence = OfficePresenceSnapshot(
                geofenceVerified = false,
                wifiVerified = false,
                capturedAtElapsedRealtimeMs = at2000,
                eveningCheckoutStartElapsedRealtimeMs = eighteenHundredIst
            ),
            policy = policy
        )
        assertTrue(eveningCheckout is AttendanceEngineDecision.ClassifyCheckout)
        assertEquals(exitAt1830, (eveningCheckout as AttendanceEngineDecision.ClassifyCheckout).effectiveCheckoutElapsedRealtimeMs)
    }
}
