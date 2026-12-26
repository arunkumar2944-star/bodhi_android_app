package com.prodigit.bodhiattendance.ui.startup

import android.app.Application
import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.util.Log

import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope

import com.prodigit.bodhiattendance.core.device.DeviceIdManager
import com.prodigit.bodhiattendance.core.monitoring.AttendanceMonitorStartGate
import com.prodigit.bodhiattendance.core.network.RetrofitClient
import com.prodigit.bodhiattendance.core.session.SessionManager
import com.prodigit.bodhiattendance.core.session.AndroidTokenManager

import com.prodigit.bodhiattendance.data.local.repository.RegisteredDeviceStore
import com.prodigit.bodhiattendance.data.repository.DeviceRepositoryImpl

import com.prodigit.bodhiattendance.domain.attendance.AttendanceEngineBootstrapResult
import com.prodigit.bodhiattendance.domain.attendance.AttendanceEngineRuntimeProvider
import com.prodigit.bodhiattendance.domain.attendance.AttendanceEngineRuntimeStartResult

import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch


class StartupViewModel(
    application: Application
) : AndroidViewModel(application) {


    private val appContext =
        application.applicationContext


    // ============================================================
    // SESSION
    // ============================================================

    private val tokenManager = AndroidTokenManager(appContext)

    private val sessionManager =
        SessionManager(
            appContext
        )


    // ============================================================
    // DEVICE ID
    // ============================================================

    private val deviceIdManager =
        DeviceIdManager(
            appContext
        )


    // ============================================================
    // DEVICE REPOSITORY
    // ============================================================

    private val registeredDeviceStore = RegisteredDeviceStore(appContext)

    private val deviceRepository =
        DeviceRepositoryImpl(
            RetrofitClient.deviceApi
        )


    // ============================================================
    // STARTUP RETRY JOB
    //
    // Prevents multiple parallel retry coroutines.
    // ============================================================

    private var startupJob: Job? =
        null

    private var retryJob: Job? =
        null


    // ============================================================
    // ATTENDANCE ENGINE RUNTIME PROVIDER
    //
    // Shared dependency provider.
    //
    // StartupViewModel does NOT create duplicate:
    //
    // - BootSessionManager
    // - TimeAnchorManager
    // - Room repositories
    // - AttendanceRepository
    //
    // ============================================================

    private val attendanceRuntimeProvider =
        AttendanceEngineRuntimeProvider.getInstance(
            appContext
        )


    private val attendanceRuntimeSession =
        attendanceRuntimeProvider
            .runtimeSession


    private val attendanceReconciliationManager =
        attendanceRuntimeProvider
            .reconciliationManager


    // ============================================================
    // TRUSTED TIME MANAGER
    //
    // Uses the same TimeAnchorManager owned by the central
    // AttendanceEngineRuntimeProvider.
    // ============================================================

    private val timeAnchorManager =
        attendanceRuntimeProvider
            .trustedTimeManager


    // ============================================================
    // DESTINATION
    // ============================================================

    private val _destination =
        MutableStateFlow(
            StartupDestination.LOADING
        )


    val destination:
            StateFlow<StartupDestination> =
        _destination.asStateFlow()


    // ============================================================
    // NETWORK ERROR
    // ============================================================

    private val _networkError =
        MutableStateFlow(false)


    val networkError:
            StateFlow<Boolean> =
        _networkError.asStateFlow()


    private val _startupError = MutableStateFlow<String?>(null)
    val startupError: StateFlow<String?> = _startupError.asStateFlow()
    private var startupStage = "Connecting to server"

    private fun reportStartupFailure(error: Throwable? = null, detail: String? = null) {
        val httpCode = (error as? retrofit2.HttpException)?.code()
        val errorMessage = error?.message?.trim()
        val causeHint = when {
            httpCode != null -> "HTTP $httpCode"
            error is java.net.SocketTimeoutException -> "Connection timed out"
            error is java.net.UnknownHostException -> "Server unreachable"
            error is java.io.IOException -> "Network error"
            !detail.isNullOrBlank() -> detail.trim().take(90)
            !errorMessage.isNullOrBlank() -> errorMessage.take(90)
            else -> null
        }
        _startupError.value = if (causeHint.isNullOrBlank()) startupStage else "$startupStage ($causeHint)"
        Log.e("STARTUP_DEBUG", "Startup failed at: $startupStage (${causeHint ?: "unknown"})", error)
        _networkError.value = true
    }

    // ============================================================
    // INITIALIZATION
    // ============================================================

    init {
        // All app launches must validate the session, registered device,
        // trusted time and attendance runtime before opening the dashboard.
        checkStartupState()
    }

    fun resetAndCheckStartupState() {
        retryJob?.cancel()
        retryJob = null
        _destination.value = StartupDestination.LOADING
        _startupError.value = null
        _networkError.value = false
        checkStartupState()
    }


    private fun checkStartupState() {

        startupJob?.cancel()
        startupJob = viewModelScope.launch {
            try {

            Log.d(
                "STARTUP_DEBUG",
                "Bodhi launch screen started"
            )


            // ====================================================
            // KEEP EXISTING 9 SECOND LAUNCH SCREEN
            // ====================================================

            delay(9000)


            Log.d(
                "STARTUP_DEBUG",
                "9 second launch period completed"
            )


            // ====================================================
            // CHECK SESSION BEFORE WAITING FOR INTERNET
            // ====================================================

            val savedToken = sessionManager.getToken()
            if (savedToken.isNullOrBlank() && !tokenManager.hasRefreshCredential()) {
                Log.w("STARTUP_DEBUG", "No valid access or refresh token; login required")
                _destination.value = StartupDestination.LOGIN
                return@launch
            }

            // ====================================================
            // WAIT FOR INTERNET
            // ====================================================

            waitForInternet()


            Log.d(
                "STARTUP_DEBUG",
                "Internet connection available"
            )


            _networkError.value =
                false


            // ====================================================
            // SESSION + DEVICE VALIDATION
            // ====================================================

            checkSessionAndDevice()
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                reportStartupFailure(e)
                _destination.value = StartupDestination.LOADING
                retryDeviceValidation()
            }
        }
    }


    // ============================================================
    // WAIT FOR INTERNET
    // ============================================================

    private suspend fun waitForInternet() {

        while (
            !isInternetAvailable()
        ) {

            Log.d(
                "STARTUP_DEBUG",
                "No internet - staying on launch screen"
            )


            _startupError.value = "No internet connection"
            _networkError.value = true

            _destination.value = StartupDestination.LOADING
            delay(3000)
        }


        _networkError.value =
            false


        Log.d(
            "STARTUP_DEBUG",
            "Internet restored"
        )
    }


    // ============================================================
    // SESSION + DEVICE STARTUP VALIDATION
    // ============================================================

    private suspend fun checkSessionAndDevice() {


        // ========================================================
        // STEP 1 — LOCAL SESSION
        // ========================================================

        startupStage = "Restoring login session"
        // A new installation has a valid login JWT but no registered device
        // or rotating refresh credential yet. Use it for device lookup and
        // onboarding only; runtime still requires device-bound activation.
        val savedToken = sessionManager.getToken()
        val deviceSessionToken = if (tokenManager.hasRefreshCredential() ||
            (savedToken != null && com.prodigit.bodhiattendance.core.session.JwtUtils.isDeviceBound(
                savedToken, deviceIdManager.getOrCreateDeviceId()
            ))) tokenManager.usableAccessToken() else null
        val setupToken = savedToken?.takeUnless {
            com.prodigit.bodhiattendance.core.session.JwtUtils.isTokenExpired(it)
        }?.takeIf { !tokenManager.hasRefreshCredential() }
        val token = deviceSessionToken ?: setupToken
        if (token.isNullOrBlank()) {
            if (tokenManager.hasRefreshCredential()) {
                Log.w("STARTUP_DEBUG", "Token temporarily unavailable; retrying without clearing saved identity")
                reportStartupFailure()
                _destination.value = StartupDestination.LOADING
                retryDeviceValidation()
            } else {
                Log.w("STARTUP_DEBUG", "No valid access or refresh token; login required")
                _destination.value = StartupDestination.LOGIN
            }
            return
        }

        // ========================================================
        // STEP 3 — INSTALLATION DEVICE ID
        // ========================================================

        startupStage = "Checking registered device"
        registeredDeviceStore.restoreForUser(sessionManager.getUserId())
        val deviceId =
            deviceIdManager
                .getOrCreateDeviceId()


        Log.d(
            "STARTUP_DEBUG",
            "Checking registered device: $deviceId"
        )


        // ========================================================
        // STEP 4 — DEVICE BACKEND VALIDATION
        // ========================================================

        val result =
            deviceRepository
                .getCurrentDevice(

                    token =
                        token,

                    deviceId =
                        deviceId
                )


        // ========================================================
        // NETWORK / API FAILURE
        // ========================================================

        result.onFailure { error ->

            Log.e(
                "STARTUP_DEBUG",
                "Current device check failed",
                error
            )

            if ((error as? retrofit2.HttpException)?.code() == 401) {
                Log.w("STARTUP_DEBUG", "Saved session rejected with 401 (e.g. backend switched or token invalid); redirecting to login while preserving device ID")
                sessionManager.clearSession()
                _startupError.value = null
                _destination.value = StartupDestination.LOGIN
                return@onFailure
            }

            reportStartupFailure(error)


            _destination.value =
                StartupDestination.LOADING


            retryDeviceValidation()
        }


        // ========================================================
        // BACKEND RESPONSE
        // ========================================================

        result.onSuccess { response ->


            Log.d(
                "STARTUP_DEBUG",
                "Device API status: ${response.status}"
            )


            when (
                response.status
            ) {


                // =================================================
                // DEVICE FOUND
                // =================================================

                "DEVICE_FOUND" -> {


                    val device =
                        response.device


                    // =============================================
                    // DEVICE BODY VALIDATION
                    // =============================================

                    if (
                        device == null
                    ) {

                        Log.e(
                            "STARTUP_DEBUG",
                            "DEVICE_FOUND but device body is null"
                        )


                        reportStartupFailure()


                        _destination.value =
                            StartupDestination.LOADING


                        retryDeviceValidation()

                        return@onSuccess
                    }


                    // =============================================
                    // DEVICE ID MUST MATCH
                    // =============================================

                    if (
                        device.deviceId !=
                        deviceId
                    ) {

                        Log.e(
                            "STARTUP_DEBUG",
                            "CRM device identity mismatch; blocking access rather than onboarding"
                        )

                        _destination.value =
                            StartupDestination.DEVICE_BLOCKED

                        return@onSuccess
                    }


                    // Reject a valid UUID returned for a different account.
                    if (device.userId != sessionManager.getUserId()) {
                        Log.e("STARTUP_DEBUG", "Device registration user mismatch")
                        _destination.value = StartupDestination.DEVICE_BLOCKED
                        return@onSuccess
                    }

                    // =============================================
                    // DEVICE ACTIVE
                    // =============================================

                    if (
                        !device.isActive
                    ) {

                        Log.d(
                            "STARTUP_DEBUG",
                            "Device is disabled"
                        )


                        _destination.value =
                            StartupDestination.DEVICE_BLOCKED

                        return@onSuccess
                    }


                    // Collect continuity baseline for this approved installation.
                    // Failure never permits an unknown device to enter attendance.
                    viewModelScope.launch {
                        com.prodigit.bodhiattendance.core.device.DeviceSecurityEvidence
                            .submitEvidence(appContext, deviceId)
                    }

                    // =============================================
                    // ONBOARDING
                    // =============================================

                    if (
                        !device.isOnboarded
                    ) {

                        Log.d(
                            "STARTUP_DEBUG",
                            "Device found but onboarding incomplete"
                        )


                        _destination.value =
                            StartupDestination.ONBOARDING

                        return@onSuccess
                    }


                    // =============================================
                    // USER / COMPANY
                    // =============================================

                    val userId =
                        sessionManager
                            .getUserId()


                    val savedCompanyId = sessionManager.getCompanyId()
                    val verifiedCompanyId = device.companyId
                    // This device response was checked against the signed-in
                    // user and this installation above. Never invent a tenant ID.
                    if (savedCompanyId > 0 && verifiedCompanyId != null &&
                        verifiedCompanyId > 0 && savedCompanyId != verifiedCompanyId
                    ) {
                        Log.e("STARTUP_DEBUG", "Authenticated company and registered device company mismatch")
                        _startupError.value = "Account and registered device company mismatch. Contact your administrator."
                        _destination.value = StartupDestination.DEVICE_BLOCKED
                        return@onSuccess
                    }

                    val companyId = if (savedCompanyId > 0) {
                        savedCompanyId
                    } else {
                        verifiedCompanyId?.takeIf { it > 0 } ?: -1
                    }


                    if (
                        userId <= 0
                    ) {

                        Log.e(
                            "STARTUP_DEBUG",
                            "Invalid authenticated user ID during attendance startup"
                        )


                        sessionManager
                            .clearSession()


                        _destination.value =
                            StartupDestination.LOGIN

                        return@onSuccess
                    }


                    if (
                        companyId <= 0
                    ) {

                        Log.e(
                            "STARTUP_DEBUG",
                            "Invalid company ID during attendance startup"
                        )


                        // Missing tenant context is a configuration failure,
                        // not proof that the authentication token is invalid.
                        // Preserve the session and device registration for recovery.
                        _startupError.value = "Company information unavailable. Contact your administrator."
                        _destination.value = StartupDestination.LOADING
                        return@onSuccess
                    }

                    if (savedCompanyId <= 0) {
                        try {
                            sessionManager.updateCompanyId(companyId)
                            Log.d("STARTUP_DEBUG", "Company context restored from verified device registration")
                        } catch (error: IllegalStateException) {
                            Log.e("STARTUP_DEBUG", "Could not persist verified company context", error)
                            _startupError.value = "Unable to save company information. Retry app startup."
                            _destination.value = StartupDestination.LOADING
                            return@onSuccess
                        }
                    }

                    // Cache only CRM-confirmed registration data.
                    registeredDeviceStore.saveVerified(
                        userId = userId,
                        registrationId = device.id,
                        deviceId = deviceId,
                        companyId = device.companyId,
                        onboarded = device.isOnboarded
                    )

                    // Provision a rotating refresh credential after the
                    // backend has confirmed this registered device.
                    startupStage = "Activating device session"
                    if (!tokenManager.activateOnApprovedDevice()) {
                        Log.w("STARTUP_DEBUG", "Android refresh session unavailable; retrying before runtime activation")
                        reportStartupFailure()
                        tokenManager.lastHttpStatus?.let {
                            _startupError.value = "Device session unavailable (HTTP $it)"
                        }
                        _destination.value = StartupDestination.LOADING
                        retryDeviceValidation()
                        return@onSuccess
                    }

                    // Activation rotates the access token; use the new one for
                    // all subsequent trusted-time and bootstrap calls.
                    val runtimeToken = sessionManager.getToken() ?: token
                    startupStage = "Restoring attendance state"

                    // =================================================
                    // RESTORE LOCAL RUNTIME BEFORE SELECTING ANCHOR OWNER
                    // =================================================

                    Log.d(
                        "STARTUP_DEBUG",
                        "Checking local attendance runtime; reconciliation owns fresh anchor creation"
                    )


                    val attendanceStartResult =
                        attendanceRuntimeSession
                            .initialize(

                                userId =
                                    userId,

                                deviceId =
                                    deviceId
                            )


                    Log.d(
                        "STARTUP_DEBUG",
                        "Attendance runtime initialization result: $attendanceStartResult"
                    )


                    when (
                        attendanceStartResult
                    ) {


                        // =============================================
                        // RUNTIME READY
                        // =============================================

                        is AttendanceEngineRuntimeStartResult.Ready -> {

                            // =================================================
                            // RESTORED RUNTIME — ENSURE TRUSTED TIME
                            // =================================================

                            Log.d(
                                "STARTUP_DEBUG",
                                "Local runtime restored - ensuring current trusted-time anchor"
                            )


                            startupStage = "Synchronizing trusted time"
                            val anchorResult =
                                timeAnchorManager
                                    .ensureCurrentAnchor(

                                        token =
                                            runtimeToken,

                                        deviceId =
                                            deviceId
                                    )


                            // =================================================
                            // TRUSTED TIME FAILURE
                            // =================================================

                            if (
                                anchorResult.isFailure
                            ) {

                                val error =
                                    anchorResult
                                        .exceptionOrNull()


                                Log.e(
                                    "STARTUP_DEBUG",
                                    "Trusted TimeAnchor initialization failed",
                                    error
                                )

                                if ((error as? retrofit2.HttpException)?.code() == 401) {
                                    Log.w("STARTUP_DEBUG", "TimeAnchor rejected with 401; redirecting to login")
                                    sessionManager.clearSession()
                                    _startupError.value = null
                                    _networkError.value = false
                                    _destination.value = StartupDestination.LOGIN
                                    return@onSuccess
                                }

                                reportStartupFailure(error)


                                _destination.value =
                                    StartupDestination.LOADING


                                retryDeviceValidation()

                                return@onSuccess
                            }


                            // =================================================
                            // TRUSTED TIME READY
                            // =================================================

                            val anchor =
                                anchorResult
                                    .getOrThrow()


                            Log.d(
                                "STARTUP_DEBUG",
                                "Trusted TimeAnchor READY"
                            )


                            Log.d(
                                "STARTUP_DEBUG",
                                "TimeAnchor UUID: ${anchor.anchorUuid}"
                            )


                            Log.d(
                                "STARTUP_DEBUG",
                                "TimeAnchor bootId: ${anchor.bootId}"
                            )


                            Log.d(
                                "STARTUP_DEBUG",
                                "TimeAnchor elapsedRealtimeMs: ${anchor.elapsedRealtimeMs}"
                            )


                            Log.d(
                                "STARTUP_DEBUG",
                                "TimeAnchor serverTime: ${anchor.serverTime}"
                            )




                            Log.d(
                                "STARTUP_DEBUG",
                                "Attendance runtime READY - moving to DASHBOARD"
                            )


                            _networkError.value =
                                false


                            _destination.value =
                                StartupDestination.DASHBOARD

                            // Independent foreground location observer; never checks in on dashboard navigation.
                            AttendanceMonitorStartGate.onStartupReady(appContext)
                        }


                        // =============================================
                        // STATE UNAVAILABLE
                        // =============================================

                        AttendanceEngineRuntimeStartResult.StateUnavailable -> {


                            Log.d(
                                "STARTUP_DEBUG",
                                "Attendance runtime state unavailable - starting reconciliation"
                            )


                            reconcileAttendanceRuntime(

                                token =
                                    runtimeToken,

                                userId =
                                    userId,

                                companyId =
                                    companyId,

                                deviceId =
                                    deviceId
                            )
                        }


                        // =============================================
                        // PHONE REBOOT
                        // =============================================

                        is AttendanceEngineRuntimeStartResult
                        .RebootReconciliationRequired -> {


                            Log.d(
                                "STARTUP_DEBUG",
                                "Attendance runtime reboot detected - starting reconciliation"
                            )


                            reconcileAttendanceRuntime(

                                token =
                                    runtimeToken,

                                userId =
                                    userId,

                                companyId =
                                    companyId,

                                deviceId =
                                    deviceId
                            )
                        }


                        // =============================================
                        // INVALID LOCAL STATE
                        // =============================================

                        is AttendanceEngineRuntimeStartResult
                        .InvalidStateReconciliationRequired -> {


                            Log.e(
                                "STARTUP_DEBUG",
                                "Attendance runtime invalid state: ${attendanceStartResult.reason}"
                            )


                            reconcileAttendanceRuntime(

                                token =
                                    runtimeToken,

                                userId =
                                    userId,

                                companyId =
                                    companyId,

                                deviceId =
                                    deviceId
                            )
                        }


                        // =============================================
                        // FAILURE — SELF-HEAL VIA SERVER RECONCILIATION
                        // =============================================

                        is AttendanceEngineRuntimeStartResult.Failure -> {


                            Log.e(
                                "STARTUP_DEBUG",
                                "Attendance runtime initialization failed - attempting server reconciliation",
                                attendanceStartResult.error
                            )


                            reconcileAttendanceRuntime(

                                token =
                                    runtimeToken,

                                userId =
                                    userId,

                                companyId =
                                    companyId,

                                deviceId =
                                    deviceId
                            )
                        }
                    }
                }


                // =================================================
                // DEVICE NOT REGISTERED
                // =================================================

                "DEVICE_NOT_REGISTERED" -> {


                    Log.d(
                        "STARTUP_DEBUG",
                        "This installation is not registered - moving to ONBOARDING"
                    )


                    _networkError.value =
                        false


                    _destination.value =
                        StartupDestination.ONBOARDING
                }


                "USER_HAS_ACTIVE_DEVICE" -> {
                    Log.w("STARTUP_DEBUG", "Account registered to another installation; requesting replacement approval")
                    _networkError.value = false
                    _destination.value = StartupDestination.DEVICE_REPLACEMENT
                }

                // =================================================
                // DEVICE DISABLED
                // =================================================

                "DEVICE_DISABLED" -> {


                    Log.d(
                        "STARTUP_DEBUG",
                        "Registered device is disabled"
                    )


                    _networkError.value =
                        false


                    _destination.value =
                        StartupDestination.DEVICE_BLOCKED
                }


                // =================================================
                // UNKNOWN DEVICE RESPONSE
                // =================================================

                else -> {


                    Log.e(
                        "STARTUP_DEBUG",
                        "Unexpected device status: ${response.status}"
                    )


                    reportStartupFailure()


                    _destination.value =
                        StartupDestination.LOADING


                    retryDeviceValidation()
                }
            }
        }
    }


    // ============================================================
    // RECONCILE ATTENDANCE RUNTIME
    // ============================================================

    private suspend fun reconcileAttendanceRuntime(

        token: String,

        userId: Int,

        companyId: Int,

        deviceId: String

    ) {


        Log.d(
            "STARTUP_DEBUG",
            "Starting attendance runtime reconciliation"
        )


        startupStage = "Synchronizing attendance state"
        val reconciliationResult =
            attendanceReconciliationManager
                .reconcile(

                    token =
                        token,

                    userId =
                        userId,

                    companyId =
                        companyId,

                    deviceId =
                        deviceId
                )


        // ========================================================
        // RECONCILIATION SUCCESS
        // ========================================================

        if (
            reconciliationResult
                    is AttendanceEngineBootstrapResult.Ready
        ) {


            Log.d(
                "STARTUP_DEBUG",
                "Attendance reconciliation completed successfully"
            )


            val runtimeSnapshot =
                attendanceRuntimeSession
                    .applyReconciledState(

                        userId =
                            userId,

                        deviceId =
                            deviceId,

                        bootstrapResult =
                            reconciliationResult
                    )


            Log.d(
                "STARTUP_DEBUG",
                "Attendance runtime reconciled: $runtimeSnapshot"
            )


            _networkError.value =
                false


            _destination.value =
                StartupDestination.DASHBOARD

            AttendanceMonitorStartGate.onStartupReady(appContext)


            return
        }


        // ========================================================
        // RECONCILIATION NOT READY
        // ========================================================

        Log.e(
            "STARTUP_DEBUG",
            "Attendance reconciliation did not produce READY state: $reconciliationResult"
        )


        val reconciliationError = when (reconciliationResult) {
            is AttendanceEngineBootstrapResult.RetryLater -> reconciliationResult.error
            is AttendanceEngineBootstrapResult.Failure -> reconciliationResult.error
            else -> null
        }
        val reconciliationDetail = when (reconciliationResult) {
            is AttendanceEngineBootstrapResult.RetryLater -> reconciliationResult.reason
            is AttendanceEngineBootstrapResult.Blocked -> reconciliationResult.reason
            is AttendanceEngineBootstrapResult.Failure -> reconciliationResult.error.message
            else -> null
        }

        if ((reconciliationError as? retrofit2.HttpException)?.code() == 401) {
            Log.w("STARTUP_DEBUG", "Attendance reconciliation rejected with 401; redirecting to login while preserving device ID")
            sessionManager.clearSession()
            _startupError.value = null
            _networkError.value = false
            _destination.value = StartupDestination.LOGIN
            return
        }

        reportStartupFailure(reconciliationError, reconciliationDetail)
        if ((reconciliationError as? retrofit2.HttpException)?.code() == 409) {
            _startupError.value = "Attendance timing conflict. Contact your CRM admin."
        }

        _destination.value = StartupDestination.LOADING
        retryDeviceValidation()
    }


    // ============================================================
    // RETRY STARTUP
    // ============================================================

    private fun retryDeviceValidation() {


        if (
            retryJob?.isActive ==
            true
        ) {


            Log.d(
                "STARTUP_DEBUG",
                "Startup retry already active - skipping duplicate retry"
            )


            return
        }


        retryJob =
            viewModelScope.launch {
                try {

                Log.d(
                    "STARTUP_DEBUG",
                    "Startup retry scheduled"
                )


                delay(3000)


                waitForInternet()


                _networkError.value =
                    false


                Log.d(
                    "STARTUP_DEBUG",
                    "Retrying session + device + trusted-time + attendance startup"
                )


                // Release retry guard before retrying.
                retryJob =
                    null


                checkSessionAndDevice()
                } catch (e: kotlinx.coroutines.CancellationException) {
                    throw e
                } catch (e: Exception) {
                    retryJob = null
                    reportStartupFailure(e)
                    _destination.value = StartupDestination.LOADING
                    retryDeviceValidation()
                }
            }
    }


    // ============================================================
    // INTERNET CHECK
    // ============================================================

    private fun isInternetAvailable(): Boolean {


        val connectivityManager =
            appContext.getSystemService(
                Context.CONNECTIVITY_SERVICE
            ) as ConnectivityManager


        val network =
            connectivityManager
                .activeNetwork
                ?: return false


        val capabilities =
            connectivityManager
                .getNetworkCapabilities(
                    network
                )
                ?: return false


        return capabilities.hasCapability(
            NetworkCapabilities.NET_CAPABILITY_INTERNET
        )
    }
}
