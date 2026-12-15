package com.prodigit.bodhiattendance.core.monitoring

import com.prodigit.bodhiattendance.domain.attendance.AttendanceEngineBootstrapResult
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Pure retry classification and bounded backoff policy for [AttendanceMonitorStartGate].
 */
object StartGateRecoveryPolicy {
    fun backoffDelayMs(attempt: Int): Long = when {
        attempt <= 1 -> 30_000L
        attempt == 2 -> 60_000L
        attempt == 3 -> 120_000L
        else -> 300_000L
    }

    fun shouldRetryBootstrapResult(result: AttendanceEngineBootstrapResult): Boolean =
        result is AttendanceEngineBootstrapResult.RetryLater

    fun shouldRetryAccessTokenUnavailable(
        hasRefreshCredential: Boolean,
        lastHttpStatus: Int?
    ): Boolean = hasRefreshCredential && lastHttpStatus !in setOf(401, 403)

    fun shouldRetryException(error: Throwable): Boolean = when (error) {
        is CancellationException -> false
        is EligibilityHttpFailure -> EligibilityRecoveryPolicy.shouldRetryHttp(error.status)
        else -> true
    }
}

/**
 * Deduplicated, bounded recovery scheduler for [AttendanceMonitorStartGate].
 *
 * Coordinates a single validated-network listener and a single capped exponential
 * backoff timer, cancelling both immediately once monitoring starts or policy pauses.
 */
internal class StartGateRecoveryCoordinator(
    private val scope: CoroutineScope,
    private val delayFn: suspend (Long) -> Unit = { delay(it) },
    private val registerNetwork: () -> Boolean,
    private val unregisterNetwork: () -> Unit,
    private val canContinue: () -> Boolean,
    private val onTriggerRetry: () -> Unit
) {
    private var active = false
    private var networkRegistered = false
    private var attempts = 0
    private var retryJob: Job? = null

    val isRecoveryActive: Boolean
        @Synchronized get() = active

    val isNetworkRegistered: Boolean
        @Synchronized get() = networkRegistered

    val attemptCount: Int
        @Synchronized get() = attempts

    @Synchronized
    fun scheduleRetry(): Boolean {
        if (!canContinue()) {
            cancel()
            return false
        }
        active = true
        attempts = (attempts + 1).coerceAtMost(1000)
        if (!networkRegistered) {
            networkRegistered = registerNetwork()
        }
        if (retryJob?.isActive != true) {
            val waitMs = StartGateRecoveryPolicy.backoffDelayMs(attempts)
            retryJob = scope.launch {
                delayFn(waitMs)
                val shouldRun = synchronized(this@StartGateRecoveryCoordinator) {
                    retryJob = null
                    if (!active || !canContinue()) {
                        cancel()
                        false
                    } else {
                        true
                    }
                }
                if (shouldRun) {
                    onTriggerRetry()
                }
            }
        }
        return true
    }

    @Synchronized
    fun onValidatedNetworkAvailable(): Boolean {
        if (!active) return false
        if (!canContinue()) {
            cancel()
            return false
        }
        retryJob?.cancel()
        retryJob = null
        scope.launch {
            val shouldRun = synchronized(this@StartGateRecoveryCoordinator) {
                active && canContinue()
            }
            if (shouldRun) {
                onTriggerRetry()
            }
        }
        return true
    }

    @Synchronized
    fun cancel() {
        active = false
        attempts = 0
        retryJob?.cancel()
        retryJob = null
        if (networkRegistered) {
            networkRegistered = false
            unregisterNetwork()
        }
    }
}
