package com.prodigit.bodhiattendance.core.monitoring

import com.prodigit.bodhiattendance.domain.attendance.AttendanceEngineBootstrapResult
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException
import java.net.SocketTimeoutException
import java.net.UnknownHostException

class StartGateRecoveryControllerTest {

    @Test
    fun backoffScheduleIncreasesAndCapsAt300Seconds() {
        assertEquals(30_000L, StartGateRecoveryPolicy.backoffDelayMs(1))
        assertEquals(60_000L, StartGateRecoveryPolicy.backoffDelayMs(2))
        assertEquals(120_000L, StartGateRecoveryPolicy.backoffDelayMs(3))
        assertEquals(300_000L, StartGateRecoveryPolicy.backoffDelayMs(4))
        assertEquals(300_000L, StartGateRecoveryPolicy.backoffDelayMs(25))
    }

    @Test
    fun transientExceptionsAndRetryLaterAreRetryableWhileAuthDenialsAreTerminal() {
        assertTrue(StartGateRecoveryPolicy.shouldRetryException(UnknownHostException("offline")))
        assertTrue(StartGateRecoveryPolicy.shouldRetryException(SocketTimeoutException("timeout")))
        assertTrue(StartGateRecoveryPolicy.shouldRetryException(IOException("reset")))
        assertTrue(StartGateRecoveryPolicy.shouldRetryException(EligibilityHttpFailure(503)))
        assertTrue(StartGateRecoveryPolicy.shouldRetryException(EligibilityHttpFailure(429)))

        assertFalse(StartGateRecoveryPolicy.shouldRetryException(EligibilityHttpFailure(401)))
        assertFalse(StartGateRecoveryPolicy.shouldRetryException(EligibilityHttpFailure(403)))
        assertFalse(StartGateRecoveryPolicy.shouldRetryException(CancellationException("cancelled")))

        assertTrue(StartGateRecoveryPolicy.shouldRetryBootstrapResult(AttendanceEngineBootstrapResult.RetryLater("offline")))
        assertFalse(StartGateRecoveryPolicy.shouldRetryBootstrapResult(AttendanceEngineBootstrapResult.Blocked("conflict")))
        assertFalse(StartGateRecoveryPolicy.shouldRetryBootstrapResult(AttendanceEngineBootstrapResult.Failure(IllegalStateException("bad"))))

        assertTrue(StartGateRecoveryPolicy.shouldRetryAccessTokenUnavailable(hasRefreshCredential = true, lastHttpStatus = null))
        assertTrue(StartGateRecoveryPolicy.shouldRetryAccessTokenUnavailable(hasRefreshCredential = true, lastHttpStatus = 502))
        assertFalse(StartGateRecoveryPolicy.shouldRetryAccessTokenUnavailable(hasRefreshCredential = false, lastHttpStatus = null))
        assertFalse(StartGateRecoveryPolicy.shouldRetryAccessTokenUnavailable(hasRefreshCredential = true, lastHttpStatus = 401))
        assertFalse(StartGateRecoveryPolicy.shouldRetryAccessTokenUnavailable(hasRefreshCredential = true, lastHttpStatus = 403))
    }

    @Test
    fun transientFailureSchedulesDeduplicatedNetworkAndBackoffRetry() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            var networkRegisterCalls = 0
            var networkUnregisterCalls = 0
            val observedDelays = mutableListOf<Long>()
            val delayGate = CompletableDeferred<Unit>()
            var triggerCount = 0

            val coordinator = StartGateRecoveryCoordinator(
                scope = scope,
                delayFn = { ms ->
                    observedDelays += ms
                    delayGate.await()
                },
                registerNetwork = { networkRegisterCalls++; true },
                unregisterNetwork = { networkUnregisterCalls++ },
                canContinue = { true },
                onTriggerRetry = { triggerCount++ }
            )

            assertTrue(coordinator.scheduleRetry())
            assertTrue(coordinator.scheduleRetry())
            assertTrue(coordinator.isRecoveryActive)
            assertTrue(coordinator.isNetworkRegistered)
            assertEquals(1, networkRegisterCalls)
            assertEquals(listOf(30_000L), observedDelays)
            assertEquals(0, triggerCount)

            delayGate.complete(Unit)
            assertEquals(1, triggerCount)

            // Simulate MONITOR_RUNNING / onServiceMonitoringStarted
            coordinator.cancel()
            assertFalse(coordinator.isRecoveryActive)
            assertFalse(coordinator.isNetworkRegistered)
            assertEquals(1, networkUnregisterCalls)
            assertEquals(0, coordinator.attemptCount)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun validatedNetworkImmediatelyTriggersRecoveryAndCancelStopsFurtherRetries() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            var networkUnregisterCalls = 0
            val neverEndingDelay = CompletableDeferred<Unit>()
            var triggerCount = 0

            val coordinator = StartGateRecoveryCoordinator(
                scope = scope,
                delayFn = { neverEndingDelay.await() },
                registerNetwork = { true },
                unregisterNetwork = { networkUnregisterCalls++ },
                canContinue = { true },
                onTriggerRetry = { triggerCount++ }
            )

            assertTrue(coordinator.scheduleRetry())
            assertEquals(0, triggerCount)

            // Validated internet comes back before backoff expires
            assertTrue(coordinator.onValidatedNetworkAvailable())
            assertEquals(1, triggerCount)

            // Monitoring starts -> cancel stops everything
            coordinator.cancel()
            assertEquals(1, networkUnregisterCalls)
            assertFalse(coordinator.onValidatedNetworkAvailable())
            assertEquals(1, triggerCount)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun checkedOutOrPausedPolicyPreventsRetriesAndUnregistersNetworkCallback() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            var allowed = true
            var networkUnregisterCalls = 0
            val delayGate = CompletableDeferred<Unit>()
            var triggerCount = 0

            val coordinator = StartGateRecoveryCoordinator(
                scope = scope,
                delayFn = { delayGate.await() },
                registerNetwork = { true },
                unregisterNetwork = { networkUnregisterCalls++ },
                canContinue = { allowed },
                onTriggerRetry = { triggerCount++ }
            )

            assertTrue(coordinator.scheduleRetry())
            assertTrue(coordinator.isNetworkRegistered)

            // Employee checks out before retry executes
            allowed = false
            assertFalse(coordinator.onValidatedNetworkAvailable())
            assertFalse(coordinator.isRecoveryActive)
            assertFalse(coordinator.isNetworkRegistered)
            assertEquals(1, networkUnregisterCalls)
            assertEquals(0, triggerCount)

            // Subsequent retry attempts are rejected while paused/checked out
            assertFalse(coordinator.scheduleRetry())
            assertEquals(0, triggerCount)
        } finally {
            scope.cancel()
        }
    }
}
