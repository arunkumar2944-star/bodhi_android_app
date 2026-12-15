package com.prodigit.bodhiattendance.core.monitoring

import android.content.Context
import android.content.Intent
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.util.Log
import com.prodigit.bodhiattendance.core.device.DeviceIdManager
import com.prodigit.bodhiattendance.core.session.*
import com.prodigit.bodhiattendance.domain.attendance.*
import kotlinx.coroutines.*

/** Coordinates attendance monitoring startup, foreground activity state, and background recovery. */
object AttendanceMonitorStartGate {
    private var startupReady = false
    private var activityResumed = false
    private var startRequested = false
    private var task: Job? = null
    private var pendingNetworkRetryJob: Job? = null
    private var recoveryAppContext: Context? = null
    private var recoveryCoordinator: StartGateRecoveryCoordinator? = null
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    private val validatedNetworkCallback = object : ConnectivityManager.NetworkCallback() {
        override fun onAvailable(network: Network) {
            recoveryCoordinator?.onValidatedNetworkAvailable()
        }

        override fun onCapabilitiesChanged(network: Network, networkCapabilities: NetworkCapabilities) {
            if (networkCapabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)) {
                recoveryCoordinator?.onValidatedNetworkAvailable()
            }
        }
    }

    private const val START_DIAGNOSTICS_PREFS = "attendance_monitor_start_diagnostics"
    private const val LAST_START_RESULT = "last_result"

    private fun rememberStartResult(context: Context, result: String) {
        context.getSharedPreferences(START_DIAGNOSTICS_PREFS, Context.MODE_PRIVATE)
            .edit().putString(LAST_START_RESULT, result.take(300)).apply()
    }

    private suspend fun auditAndDeliverStartResult(context: Context) {
        if (AttendanceDiagnostics(context).auditLocalPersistence()) {
            AttendanceDiagnosticDelivery.request(context.applicationContext)
        }
    }

    private suspend fun traceStartResult(context: Context, result: String) {
        rememberStartResult(context, result)
        auditAndDeliverStartResult(context)
    }

    private fun traceStartResultAsync(context: Context, result: String) {
        val app = context.applicationContext
        rememberStartResult(app, result)
        scope.launch {
            try {
                auditAndDeliverStartResult(app)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w("ATTENDANCE_MONITOR", "Start-result diagnostics deferred: ${e.javaClass.simpleName}")
            }
        }
    }

    /** Records a service-level startup rejection without changing attendance policy. */
    @Synchronized fun onServiceStartRejected(context: Context, reason: String) {
        traceStartResultAsync(context, "SERVICE_REJECTED:" + reason.take(250))
    }

    /** Confirms that the service worker passed daily eligibility and entered its monitor loop. */
    @Synchronized fun onServiceMonitoringStarted(context: Context, workDate: String) {
        clearRecovery()
        traceStartResultAsync(context, "MONITOR_RUNNING:workDate=" + workDate.take(10))
    }

    @Synchronized fun onStartupReady(context: Context) {
        startupReady = true
        if (!activityResumed) traceStartResultAsync(context, "WAITING:ACTIVITY_NOT_RESUMED")
        tryStart(context.applicationContext)
    }
    @Synchronized fun onActivityResumed(context: Context) {
        activityResumed = true
        if (!startupReady) traceStartResultAsync(context, "WAITING:STARTUP_NOT_READY")
        tryStart(context.applicationContext)
    }
    @Synchronized fun onActivityPaused() { activityResumed = false }
    @Synchronized fun onServiceStopped() { startRequested = false }
    @Synchronized fun isVisible(): Boolean = activityResumed
    @Synchronized fun canRunMonitoring(context: Context, workDate: String? = null): Boolean {
        val app = context.applicationContext
        if (SessionManager(app).getUserId() <= 0) return false
        if (workDate != null) return AttendancePrivacyPolicy.canResumeOn(app, workDate)
        val todayStr = java.time.LocalDate.now(java.time.ZoneId.of("Asia/Kolkata")).toString()
        return AttendancePrivacyPolicy.canResumeOn(app, todayStr)
    }

    @Synchronized fun reset() {
        task?.cancel()
        task = null
        clearRecovery()
        startupReady = false
        startRequested = false
    }

    @Synchronized private fun ensureRecoveryCoordinator(context: Context): StartGateRecoveryCoordinator {
        val app = context.applicationContext
        recoveryAppContext = app
        recoveryCoordinator?.let { return it }
        return StartGateRecoveryCoordinator(
            scope = scope,
            registerNetwork = { registerValidatedNetworkCallback(app) },
            unregisterNetwork = { unregisterValidatedNetworkCallback() },
            canContinue = { canRunMonitoring(app) && !AttendanceMonitorStatus.state.value.running },
            onTriggerRetry = { triggerRecoveryStart(app) }
        ).also { recoveryCoordinator = it }
    }

    private fun registerValidatedNetworkCallback(context: Context): Boolean {
        val connectivity = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return false
        val request = NetworkRequest.Builder()
            .addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
            .addCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
            .build()
        return try {
            connectivity.registerNetworkCallback(request, validatedNetworkCallback)
            true
        } catch (e: Exception) {
            Log.w("ATTENDANCE_MONITOR", "Start-gate network callback registration deferred: ${e.javaClass.simpleName}")
            false
        }
    }

    private fun unregisterValidatedNetworkCallback() {
        val app = recoveryAppContext ?: return
        val connectivity = app.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return
        try {
            connectivity.unregisterNetworkCallback(validatedNetworkCallback)
        } catch (_: Exception) {
            // Already unregistered or system unavailable.
        }
    }

    private fun scheduleRecovery(context: Context, reason: String) {
        val app = context.applicationContext
        if (!canRunMonitoring(app) || AttendanceMonitorStatus.state.value.running) {
            clearRecovery()
            return
        }
        Log.i("ATTENDANCE_MONITOR", "Scheduling start-gate recovery ($reason)")
        ensureRecoveryCoordinator(app).scheduleRetry()
    }

    private fun triggerRecoveryStart(context: Context) {
        val app = context.applicationContext
        if (!canRunMonitoring(app) || AttendanceMonitorStatus.state.value.running) {
            clearRecovery()
            return
        }
        val activeTask = task
        if (activeTask?.isActive == true) {
            if (pendingNetworkRetryJob?.isActive != true) {
                pendingNetworkRetryJob = scope.launch {
                    activeTask.join()
                    if (canRunMonitoring(app) && !AttendanceMonitorStatus.state.value.running) {
                        tryStart(app, allowBackground = true)
                    } else {
                        clearRecovery()
                    }
                }
            }
            return
        }
        tryStart(app, allowBackground = true)
    }

    @Synchronized private fun clearRecovery() {
        pendingNetworkRetryJob?.cancel()
        pendingNetworkRetryJob = null
        recoveryCoordinator?.cancel()
        recoveryCoordinator = null
    }

    fun onSystemRecovery(context: Context) {
        val app = context.applicationContext
        if (!canRunMonitoring(app)) {
            clearRecovery()
            return
        }
        tryStart(app, allowBackground = true)
    }

    fun onGeofenceTransition(context: Context, transitionType: Int? = null) {
        val app = context.applicationContext
        if (!canRunMonitoring(app)) {
            clearRecovery()
            return
        }
        if (transitionType == com.google.android.gms.location.Geofence.GEOFENCE_TRANSITION_ENTER) {
            AttendanceVerificationSignals.recordGeofenceEnter()
            AttendanceVerificationSignals.request("geofence enter")
        } else {
            AttendanceVerificationSignals.request("geofence transition")
        }
        if (!AttendanceMonitorStatus.state.value.running) {
            tryStart(app, allowBackground = true)
        }
    }

    private fun tryStart(context: Context, allowBackground: Boolean = false) {
        val app = context.applicationContext
        if (!canRunMonitoring(app)) {
            clearRecovery()
            return
        }
        if (!allowBackground && (!startupReady || !activityResumed)) return
        if (task?.isActive == true) return
        task = scope.launch {
            try {
                rememberStartResult(app, "ATTEMPT:VISIBLE_START_GATE")
                AttendancePrivacyPolicy.removeLegacyAutomation(app)
                try {
                    AttendanceBackgroundSync.run(app, diagnostics = false)
                } catch (e: Exception) {
                    Log.w("ATTENDANCE_MONITOR", "Pre-start sync deferred", e)
                }
                traceStartResult(app, "PASS:PRESTART_SYNC")
                val day = AttendanceDayGate.fetch(app)
                val scheduledMs = AttendanceWorkdayScheduler.calculateNextShiftStartMs(
                    shiftStartTimeStr = day.shiftStartTime ?: "08:30:00"
                )
                AttendanceWorkdayScheduler.recordScheduledStart(app, scheduledMs)

                if (day.monitoringMode == "PAUSED" || !AttendancePrivacyPolicy.canResumeOn(app, day.date)) {
                    clearRecovery()
                    traceStartResult(app, "BLOCKED:DAILY_POLICY:status=" + day.status + ";mode=" + day.monitoringMode)
                    AttendanceWorkdayScheduler.recordStopReason(app, "PAUSED:" + day.status)
                    if (day.status == "CHECKED_OUT") AttendancePrivacyPolicy.pauseAfterCheckout(app, day.date)
                    app.stopService(Intent(app, AttendancePresenceService::class.java))
                    return@launch
                }
                if (startRequested && AttendanceMonitorStatus.state.value.running) {
                    clearRecovery()
                    traceStartResult(app, "ALREADY_RUNNING:VERIFY_REQUESTED")
                    AttendanceVerificationSignals.request("Session active; refresh CRM state")
                    return@launch
                }
                val session = SessionManager(app)
                val device = DeviceIdManager(app).getDeviceId()
                if (device == null) {
                    clearRecovery()
                    traceStartResult(app, "BLOCKED:DEVICE_ID_UNAVAILABLE")
                    return@launch
                }
                val tokenManager = AndroidTokenManager(app)
                val token = tokenManager.usableAccessToken()
                if (token == null) {
                    traceStartResult(app, "BLOCKED:ACCESS_TOKEN_UNAVAILABLE")
                    if (StartGateRecoveryPolicy.shouldRetryAccessTokenUnavailable(
                            hasRefreshCredential = tokenManager.hasRefreshCredential(),
                            lastHttpStatus = tokenManager.lastHttpStatus
                        )
                    ) {
                        scheduleRecovery(app, "ACCESS_TOKEN_UNAVAILABLE_OFFLINE")
                    } else {
                        clearRecovery()
                    }
                    return@launch
                }
                val provider = AttendanceEngineRuntimeProvider.getInstance(app)
                val initialized = provider.runtimeSession.initialize(session.getUserId(), device)
                val officeContext = AttendanceOfficeContext(app)
                val boot = com.prodigit.bodhiattendance.data.local.security.BootSessionManager(app).getBootId()
                val oldOffice = officeContext.read(session.getUserId(), session.getCompanyId(), device, day.date, boot)
                val restored = (initialized as? AttendanceEngineRuntimeStartResult.Ready)?.snapshot
                val resumePhase = restored?.phase?.takeIf { oldOffice != null }
                val result = provider.reconciliationManager.reconcile(token, session.getUserId(), session.getCompanyId(), device, resumePhase)
                if (result !is AttendanceEngineBootstrapResult.Ready) {
                    traceStartResult(app, "BLOCKED:RECONCILIATION_NOT_READY:" + result.javaClass.simpleName)
                    if (StartGateRecoveryPolicy.shouldRetryBootstrapResult(result)) {
                        scheduleRecovery(app, "RECONCILIATION_RETRY_LATER")
                    } else {
                        clearRecovery()
                    }
                    return@launch
                }
                val state = provider.runtimeSession.applyReconciledState(session.getUserId(), device, result)
                if (state.attendanceState == AttendanceState.CHECKED_OUT) {
                    clearRecovery()
                    traceStartResult(app, "BLOCKED:SERVER_CONFIRMED_CHECKED_OUT")
                    AttendancePrivacyPolicy.pauseAfterCheckout(app, day.date)
                    app.stopService(Intent(app, AttendancePresenceService::class.java))
                    return@launch
                }
                if (state.mode != AttendanceEngineRuntimeMode.READY) {
                    clearRecovery()
                    traceStartResult(app, "BLOCKED:RUNTIME_MODE_" + state.mode)
                    return@launch
                }
                if (state.attendanceState in setOf(AttendanceState.WORKING, AttendanceState.ON_BREAK)) {
                    result.officeId?.takeIf { it > 0 }?.let { office ->
                        officeContext.save(session.getUserId(), session.getCompanyId(), device, day.date, boot, office)
                    }
                }
                currentCoroutineContext().ensureActive()
                var serviceStartRequested: Boolean? = null
                synchronized(this@AttendanceMonitorStartGate) {
                    if (canRunMonitoring(app)) {
                        AttendancePrivacyPolicy.resumeAfterServerValidation(app)
                        serviceStartRequested = AttendancePresenceService.start(app, day.date)
                        startRequested = serviceStartRequested == true
                    }
                }
                when (serviceStartRequested) {
                    true -> {
                        AttendanceWorkdayScheduler.recordActualStart(app)
                        traceStartResult(app, "START_REQUEST_ACCEPTED:workDate=" + day.date + "; service execution not yet confirmed")
                    }
                    false -> traceStartResult(app, "BLOCKED:SERVICE_START_RETURNED_FALSE")
                    null -> traceStartResult(app, "BLOCKED:ACTIVITY_NOT_VISIBLE_AT_SERVICE_START")
                }
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) {
                traceStartResult(app, "DEFERRED:EXCEPTION_" + e.javaClass.simpleName)
                Log.w("ATTENDANCE_MONITOR", "Monitoring start deferred", e)
                if (StartGateRecoveryPolicy.shouldRetryException(e)) {
                    scheduleRecovery(app, "EXCEPTION_" + e.javaClass.simpleName)
                } else {
                    clearRecovery()
                }
            }
        }
    }
}
