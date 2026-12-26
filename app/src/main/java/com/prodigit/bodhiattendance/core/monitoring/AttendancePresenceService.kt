package com.prodigit.bodhiattendance.core.monitoring

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.location.Location
import android.location.LocationManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.net.wifi.WifiManager
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import android.os.SystemClock
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.google.android.gms.location.*
import com.google.android.gms.tasks.CancellationTokenSource
import com.google.android.gms.tasks.Task
import com.prodigit.bodhiattendance.core.network.RetrofitClient
import com.prodigit.bodhiattendance.core.session.AndroidTokenManager
import com.prodigit.bodhiattendance.data.repository.AttendanceConfigRepositoryImpl
import kotlinx.coroutines.*
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/** Wi-Fi/geofence triggers plus bounded fixes. No continuous GPS subscription. */
class AttendancePresenceService : Service() {
    private val tag = "ATTENDANCE_MONITOR"
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val diagnostics by lazy { AttendanceDiagnostics(applicationContext) }
    private val offlineSession by lazy { OfflineWorkSessionStore(applicationContext) }
    private val evaluator by lazy { AutomaticAttendanceEvaluator(applicationContext, requireNotNull(workDate)) }
    private val arrivals by lazy { ArrivalCandidateRecorder(applicationContext) }
    @Volatile private var arrivalOffices = emptyList<com.prodigit.bodhiattendance.domain.model.AttendanceLocationConfig>()
    @Volatile private var wifiSignal: Pair<String, Long>? = null
    private val evidenceJournal by lazy { PresenceEvidenceJournal(applicationContext) }
    private val tokens by lazy { AndroidTokenManager(applicationContext) }
    private val fused by lazy { LocationServices.getFusedLocationProviderClient(this) }
    private val fences by lazy { LocationServices.getGeofencingClient(this) }
    private val connectivity by lazy { getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager }
    private val sensorReadinessMutex = Mutex()
    private val workingSensorTamperTracker = WorkingSensorTamperTracker()
    @Volatile private var currentMonitoringStage: MonitoringStage = MonitoringStage.PASSIVE_STANDBY
    @Volatile private var lastWifiAtOfficePromptElapsedMs: Long? = null
    private var worker: Job? = null
    private var arrivalUploadJob: Job? = null
    private var heartbeatJob: Job? = null
    private var departureWakeLock: PowerManager.WakeLock? = null
    private var lastSensorIssue: String? = null
    private var lastReadinessSignature: String? = null
    @Volatile private var lastHeartbeatReceivedElapsedMs: Long? = null
    private var registered = false
    private var recoveryNetworkRegistered = false
    private val recoveryWakeups = Channel<Unit>(Channel.CONFLATED)
    private val recoveryCallback = object : ConnectivityManager.NetworkCallback() {
        override fun onAvailable(network: Network) {
            recoveryWakeups.trySend(Unit)
            AttendanceVerificationSignals.request("Network available — revalidate offline work session")
            AttendanceBackgroundSync.schedule(applicationContext)
        }
    }
    private var workDate: String? = null
    private var workdayDeadlineElapsedMs: Long? = null
    private var workdayEndJob: Job? = null

    private fun armWorkdayEnd(day: com.prodigit.bodhiattendance.data.remote.DailyEligibility) {
        if (day.date != workDate) return
        if (OfflineWorkSessionStore.isOffline() && workdayDeadlineElapsedMs != null) return
        // Map server time to request START, so network latency cannot extend tracking past midnight.
        val reference = AttendanceDayGate.verifiedClockElapsed(day)
            ?: if (workdayDeadlineElapsedMs != null) return else error("Online workday clock validation required")
        val proposed = WorkdayBoundary.deadlineElapsed(day.date, day.serverTimeMs, reference)
        // Refreshes never extend an already-authorized workday.
        val deadline = minOf(workdayDeadlineElapsedMs ?: proposed, proposed)
        workdayDeadlineElapsedMs = deadline
        evaluator.setWorkdayDeadline(deadline)
        workdayEndJob?.cancel()
        workdayEndJob = scope.launch {
            delay((deadline - SystemClock.elapsedRealtime()).coerceAtLeast(0L))
            diagnostics.record("WORKDAY_ENDED", "workDate=${day.date}; sensors stopped; server policy closure pending; saved events retained")
            AttendancePrivacyPolicy.pauseAtWorkdayEnd(this@AttendancePresenceService, day.date)
            stopSelf()
        }
    }
    private var lastWifiSignature: String? = null
    private val fenceIntent by lazy {
        val flags = PendingIntent.FLAG_UPDATE_CURRENT or
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) PendingIntent.FLAG_MUTABLE else 0
        PendingIntent.getBroadcast(this, 2402, Intent(this, OfficeGeofenceReceiver::class.java), flags)
    }
    private val callback = object : ConnectivityManager.NetworkCallback() {
        override fun onAvailable(network: Network) = signalWifi("Wi-Fi available")
        override fun onLost(network: Network) = signalWifi("Wi-Fi lost")
        override fun onCapabilitiesChanged(network: Network, caps: NetworkCapabilities) {
            val signature = network.toString() + ":" + readBssid()
            if (signature != lastWifiSignature) {
                lastWifiSignature = signature
                signalWifi("Wi-Fi capabilities/BSSID changed")
            }
        }
    }
    private fun signalWifi(reason: String) {
        if (AttendancePrivacyPolicy.isPaused(this)) return
        val bssid = readBssid()
        if (reason == "Wi-Fi lost") {
            wifiSignal = null
            // Hold bounded CPU WakeLock immediately on Wi-Fi drop only during active
            // office monitoring so screen-off Wi-Fi -> mobile data handoff at exit
            // cannot freeze before BREAK_START, while staying idle in passive standby.
            if (currentMonitoringStage == MonitoringStage.ACTIVE_MONITORING) {
                acquireDepartureWakeLock()
            }
        } else if (bssid != null && !bssid.equals(wifiSignal?.first, true)) {
            wifiSignal = bssid to SystemClock.elapsedRealtime()
        }
        val observed = wifiSignal
        scope.launch {
            diagnostics.record("WIFI_TRIGGER", reason)
            if (reason == "Wi-Fi lost") arrivals.resetContinuity()
            try {
                if (arrivalOffices.isEmpty()) refreshOfficeConfiguration()
                if (!HomeLocationCalibration.requested && observed != null) arrivals.record(observed.first.takeUnless { isWifiDisconnected() }, observed.second, arrivalOffices)
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) { Log.w("ARRIVAL_EVIDENCE", "Arrival observation deferred", e) }
        }
        AttendanceVerificationSignals.request(reason)
    }

    override fun onCreate() {
        super.onCreate()
        val notificationManager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        notificationManager.createNotificationChannel(
            NotificationChannel(CHANNEL_ID, "Automatic attendance monitoring", NotificationManager.IMPORTANCE_LOW)
        )
        notificationManager.createNotificationChannel(
            NotificationChannel(ALERTS_CHANNEL_ID, "Attendance reminders & alerts", NotificationManager.IMPORTANCE_DEFAULT)
        )
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (worker?.isActive == true) return START_STICKY
        if (!hasFineLocation()) {
            AttendanceMonitorStartGate.onServiceStartRejected(this, "FINE_LOCATION_PERMISSION_MISSING")
            stopSelf(); return START_NOT_STICKY
        }
        if (AttendancePrivacyPolicy.isPaused(this)) {
            AttendanceMonitorStartGate.onServiceStartRejected(this, "PRIVACY_POLICY_PAUSED")
            stopSelf(); return START_NOT_STICKY
        }
        workDate = intent?.getStringExtra("work_date")
            ?: getSharedPreferences("attendance_day_gate", Context.MODE_PRIVATE).getString("date", null)
            ?: java.time.LocalDate.now(java.time.ZoneId.of("Asia/Kolkata")).toString()
        try {
            val notification = NotificationCompat.Builder(this, CHANNEL_ID)
                .setSmallIcon(com.prodigit.bodhiattendance.R.drawable.ic_stat_bodhi)
                .setContentTitle("Bodhi attendance")
                .setContentText("Monitoring attendance for the work session you started")
                .setOngoing(true).build()
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q)
                startForeground(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION)
            else startForeground(NOTIFICATION_ID, notification)
            if (!recoveryNetworkRegistered) {
                connectivity.registerDefaultNetworkCallback(recoveryCallback)
                recoveryNetworkRegistered = true
            }
            if (worker?.isActive != true) {
                worker = scope.launch {
                    try {
                        val day = awaitDailyEligibility() ?: return@launch
                        if (day.date != workDate || day.monitoringMode == "PAUSED") {
                            if (day.monitoringMode == "PAUSED") stopHeartbeatIfPolicyPaused()
                        if (day.date != workDate) {
                            workDate?.let { AttendancePrivacyPolicy.pauseAtWorkdayEnd(this@AttendancePresenceService, it) }
                        }
                        diagnostics.record("POLICY_PAUSED", "CRM daily status=${day.status}; monitoring stopped")
                        stopSelf(); return@launch
                    }
                    armWorkdayEnd(day)
                    if (AttendancePrivacyPolicy.isPaused(this@AttendancePresenceService)) { stopSelf(); return@launch }
                    if (!registered) {
                        connectivity.registerNetworkCallback(NetworkRequest.Builder()
                            .addTransportType(NetworkCapabilities.TRANSPORT_WIFI).build(), callback)
                        registered = true
                    }
                    val initialState = com.prodigit.bodhiattendance.domain.attendance.AttendanceEngineRuntimeProvider
                        .getInstance(this@AttendancePresenceService).runtimeSession.getSnapshot().attendanceState
                    val initialStage = AttendanceMonitoringStagePolicy.resolveStage(initialState, HomeLocationCalibration.requested)
                    currentMonitoringStage = initialStage
                    if (initialStage == MonitoringStage.PASSIVE_STANDBY) {
                        AttendanceMonitorStatus.standby()
                    } else {
                        AttendanceMonitorStatus.running()
                    }
                    AttendanceMonitorStartGate.onServiceMonitoringStarted(this@AttendancePresenceService, day.date)
                    AttendanceBackgroundSync.scheduleWatchdog(this@AttendancePresenceService)
                    startHeartbeatLoop()
                    showVerificationNotification(
                        if (initialStage == MonitoringStage.PASSIVE_STANDBY) {
                            "Standby — starts automatically at Office Wi-Fi"
                        } else {
                            "Monitoring attendance for the work session you started"
                        }
                    )
                    arrivals.resetContinuity()
                    signalWifi("startup")
                    verificationLoop()
                    } catch (e: CancellationException) { throw e }
                    catch (e: Exception) {
                        Log.e(tag, "Monitoring worker stopped", e)
                        AttendanceMonitorStartGate.onServiceStartRejected(
                            this@AttendancePresenceService, "MONITORING_WORKER_EXCEPTION:" + e.javaClass.simpleName
                        )
                        stopSelf()
                    }
                }
            }
        } catch (e: RuntimeException) {
            Log.e(tag, "Monitoring start blocked", e)
            AttendanceMonitorStartGate.onServiceStartRejected(this, "FOREGROUND_START_EXCEPTION:" + e.javaClass.simpleName)
            AttendanceWorkdayScheduler.scheduleImmediateRecoveryAlarm(this, 15_000L)
            stopSelf(); return START_NOT_STICKY
        }
        return START_STICKY
    }

    override fun onTaskRemoved(rootIntent: Intent?) {
        super.onTaskRemoved(rootIntent)
        val todayStr = java.time.LocalDate.now(java.time.ZoneId.of("Asia/Kolkata")).toString()
        if (com.prodigit.bodhiattendance.core.session.SessionManager(applicationContext).getUserId() > 0 &&
            AttendancePrivacyPolicy.canResumeOn(applicationContext, todayStr)
        ) {
            Log.i(tag, "App task swiped from Recents during active workday; scheduling monitoring continuity recovery")
            AttendanceBackgroundSync.schedule(applicationContext)
            AttendanceBackgroundSync.scheduleWatchdog(applicationContext)
            AttendanceWorkdayScheduler.scheduleImmediateRecoveryAlarm(applicationContext, 5_000L)
        }
    }


    /**
     * Network-only liveness signal, independent of GPS verification.
     * A force-stopped process cannot send this; the CRM scheduler detects silence.
     * Do not enqueue historical heartbeats: delayed sends would misrepresent liveness.
     */
    private fun startHeartbeatLoop() {
        if (heartbeatJob?.isActive == true) return
        heartbeatJob = scope.launch(Dispatchers.IO) {
            while (isActive && !AttendancePrivacyPolicy.isPaused(applicationContext)) {
                try {
                    reportSensorReadiness()
                    val session = com.prodigit.bodhiattendance.core.session.SessionManager(applicationContext)
                    val deviceId = com.prodigit.bodhiattendance.core.device.DeviceIdManager(applicationContext).getDeviceId()
                    if (session.getUserId() <= 0 || deviceId.isNullOrBlank()) break
                    val runtime = com.prodigit.bodhiattendance.domain.attendance.AttendanceEngineRuntimeProvider
                        .getInstance(applicationContext).runtimeSession.getSnapshot()
                    if (runtime.attendanceState == com.prodigit.bodhiattendance.domain.attendance.AttendanceState.CHECKED_OUT) break
                    if (runtime.mode in setOf(
                            com.prodigit.bodhiattendance.domain.attendance.AttendanceEngineRuntimeMode.READY,
                            com.prodigit.bodhiattendance.domain.attendance.AttendanceEngineRuntimeMode.RECONCILIATION_REQUIRED)) {
                        val token = tokens.usableAccessToken()
                        if (token != null) {
                            val response = RetrofitClient.attendanceHeartbeatApi.send(
                                "Bearer $token",
                                com.prodigit.bodhiattendance.data.remote.AttendanceHeartbeatRequest(deviceId)
                            )
                            if (!response.isSuccessful) Log.w(tag, "Heartbeat rejected HTTP ${response.code()}")
                            else {
                                lastHeartbeatReceivedElapsedMs = SystemClock.elapsedRealtime()
                                if (response.body()?.recovered == true)
                                    diagnostics.record("MONITORING_RECOVERED", "Server confirmed monitoring heartbeat recovery")
                            }
                        }
                    }
                } catch (e: CancellationException) { throw e }
                catch (e: Exception) { Log.w(tag, "Heartbeat deferred: ${e.javaClass.simpleName}") }
                delay(HEARTBEAT_INTERVAL_MS)
            }
        }
    }

    /** Change-only sensor evidence, retained offline in Room and later uploaded.
     * Captured values are device observations, not proof of employee intent or departure.
     * Also tracks sustained sensor-disabled incidents while WORKING so the employee is
     * warned first and escalated for manager/regularization review after 5 minutes.
     */
    private suspend fun reportSensorReadiness() = sensorReadinessMutex.withLock {
        val locationManager = getSystemService(Context.LOCATION_SERVICE) as LocationManager
        val locationEnabled = try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) locationManager.isLocationEnabled
            else locationManager.isProviderEnabled(LocationManager.GPS_PROVIDER) ||
                locationManager.isProviderEnabled(LocationManager.NETWORK_PROVIDER)
        } catch (_: Exception) { false }
        val permissionGranted = hasFineLocation()
        val wifiEnabled = (getSystemService(Context.WIFI_SERVICE) as WifiManager).isWifiEnabled
        val bssid = if (wifiEnabled) readBssid() else null
        val wifiDisconnected = isWifiDisconnected()
        val network = connectivity.activeNetwork?.let { connectivity.getNetworkCapabilities(it) }
        val internetValidated = network?.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED) == true
        val now = SystemClock.elapsedRealtime()
        val heartbeatAgeSeconds = lastHeartbeatReceivedElapsedMs?.let { ((now - it) / 1000).coerceAtLeast(0) }
        val currentAttendanceState = com.prodigit.bodhiattendance.domain.attendance.AttendanceEngineRuntimeProvider
            .getInstance(applicationContext).runtimeSession.getSnapshot().attendanceState
        val session = com.prodigit.bodhiattendance.core.session.SessionManager(applicationContext)
        val deviceId = com.prodigit.bodhiattendance.core.device.DeviceIdManager(applicationContext).getDeviceId()
        val activeWorkDateForOffice = workDate ?: java.time.LocalDate.now(java.time.ZoneId.of("Asia/Kolkata")).toString()
        val boundOfficeId = if (session.getUserId() > 0 && !deviceId.isNullOrBlank()) {
            val bootId = com.prodigit.bodhiattendance.data.local.security.BootSessionManager(applicationContext).getBootId()
            AttendanceOfficeContext(applicationContext).read(
                session.getUserId(),
                session.getCompanyId(),
                deviceId,
                activeWorkDateForOffice,
                bootId
            )
        } else {
            null
        }
        val effectiveWifiRequired = AttendanceMonitoringStagePolicy.resolveEffectiveWifiRequired(
            boundOfficeId = boundOfficeId,
            offices = arrivalOffices
        )
        val state = when {
            !permissionGranted -> "LOCATION_PERMISSION_MISSING"
            !locationEnabled -> "LOCATION_DISABLED"
            effectiveWifiRequired && !wifiEnabled -> "WIFI_DISABLED"
            effectiveWifiRequired && wifiDisconnected -> "WIFI_DISCONNECTED"
            !internetValidated -> "NETWORK_UNAVAILABLE"
            else -> "SENSORS_RESTORED"
        }
        val wifiMatchedApprovedOffice = AttendanceMonitoringStagePolicy.matchesApprovedOfficeWifi(
            bssid = bssid,
            wifiDisconnected = wifiDisconnected,
            offices = arrivalOffices
        )
        // Zero off-site tracking: never record personal home/public Wi-Fi BSSID while NOT_CHECKED_IN.
        val safeLoggedBssid = when {
            currentAttendanceState == com.prodigit.bodhiattendance.domain.attendance.AttendanceState.NOT_CHECKED_IN &&
                !wifiMatchedApprovedOffice -> if (wifiDisconnected) "DISCONNECTED" else "STANDBY_NON_OFFICE"
            else -> bssid ?: "UNAVAILABLE"
        }
        // Do not create an event on every heartbeat. Capture transitions, including
        // network recovery and separate sensor failure combinations.
        val signature = listOf(
            permissionGranted,
            locationEnabled,
            effectiveWifiRequired,
            wifiEnabled,
            wifiDisconnected,
            safeLoggedBssid,
            internetValidated
        ).joinToString("|")
        if (signature != lastReadinessSignature) {
            diagnostics.record("SENSOR_STATE",
                "state=$state; officeId=${boundOfficeId ?: "NONE"}; wifiRequired=$effectiveWifiRequired; " +
                "locationPermission=$permissionGranted; locationEnabled=$locationEnabled; " +
                "wifiEnabled=$wifiEnabled; wifiConnected=${!wifiDisconnected}; bssid=$safeLoggedBssid; " +
                "networkValidated=$internetValidated; lastHeartbeatAckAgeSeconds=${heartbeatAgeSeconds ?: "NONE"}; " +
                "observedElapsedMs=$now; noAttendanceInference=true")
            lastReadinessSignature = signature
            lastSensorIssue = if (state == "SENSORS_RESTORED") null else state
            AttendanceBackgroundSync.schedule(applicationContext)
            AttendanceVerificationSignals.request("Sensor availability changed")
        }

        // Evaluate sustained Wi-Fi / Location OFF incidents strictly while WORKING.
        when (val alertAction = workingSensorTamperTracker.evaluate(
            attendanceState = currentAttendanceState,
            sensorState = state,
            nowElapsedMs = now,
            wifiRequired = effectiveWifiRequired
        )) {
            is WorkingSensorAlertAction.WarnEmployee -> {
                showWorkingSensorWarning(alertAction.sensorState)
                diagnostics.record(
                    "WORKING_SENSOR_WARNING",
                    "workDate=${workDate ?: "UNKNOWN"}; sensorState=${alertAction.sensorState}; " +
                        "graceSeconds=${AttendanceMonitoringStagePolicy.SENSOR_TAMPER_GRACE_MS / 1000L}"
                )
                AttendanceBackgroundSync.schedule(applicationContext)
            }
            is WorkingSensorAlertAction.EscalateToManager -> {
                val activeWorkDate = workDate ?: java.time.LocalDate.now(java.time.ZoneId.of("Asia/Kolkata")).toString()
                diagnostics.record(
                    "WORKING_SENSOR_ALERT",
                    "workDate=$activeWorkDate; sensorState=${alertAction.sensorState}; " +
                        "disabledDurationSeconds=${alertAction.disabledDurationSeconds}; requiresRegularization=true"
                )
                showWorkingSensorEscalatedNotice(alertAction.sensorState, activeWorkDate)
                try {
                    diagnostics.upload()
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    Log.w(tag, "Working sensor alert upload deferred for retry")
                }
                AttendanceBackgroundSync.schedule(applicationContext)
            }
            is WorkingSensorAlertAction.Restored -> {
                cancelAlertNotification(NOTIFICATION_ID_SENSOR_ALERT)
                if (alertAction.wasEscalated) {
                    diagnostics.record(
                        "WORKING_SENSOR_RESTORED",
                        "workDate=${workDate ?: "UNKNOWN"}; previousSensorState=${alertAction.previousSensorState}"
                    )
                    AttendanceBackgroundSync.schedule(applicationContext)
                }
            }
            WorkingSensorAlertAction.None -> Unit
        }
    }

    private fun standbyPrefs() = getSharedPreferences(STANDBY_PREFS, Context.MODE_PRIVATE)

    private fun postAlertNotification(
        notificationId: Int,
        title: String,
        message: String,
        intentType: String? = null,
        extraWorkDate: String? = null
    ) {
        try {
            val launchIntent = Intent(this, com.prodigit.bodhiattendance.MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
                if (!intentType.isNullOrBlank()) putExtra("type", intentType)
                if (!extraWorkDate.isNullOrBlank()) putExtra("attendance_date", extraWorkDate)
            }
            val pendingFlags = PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            val contentIntent = PendingIntent.getActivity(this, notificationId, launchIntent, pendingFlags)
            val notification = NotificationCompat.Builder(this, ALERTS_CHANNEL_ID)
                .setSmallIcon(com.prodigit.bodhiattendance.R.drawable.ic_stat_bodhi)
                .setContentTitle(title)
                .setContentText(message)
                .setStyle(NotificationCompat.BigTextStyle().bigText(message))
                .setAutoCancel(true)
                .setContentIntent(contentIntent)
                .build()
            requireNotNull(getSystemService(NotificationManager::class.java))
                .notify(notificationId, notification)
        } catch (_: SecurityException) {
            Log.w(tag, "Notification permission unavailable for alert $notificationId")
        } catch (e: Exception) {
            Log.w(tag, "Unable to post alert notification $notificationId: ${e.javaClass.simpleName}")
        }
    }

    private fun cancelAlertNotification(notificationId: Int) {
        try {
            getSystemService(NotificationManager::class.java)?.cancel(notificationId)
        } catch (_: Exception) {
            // Ignore cancellation issues during shutdown.
        }
    }

    private fun clearStandbyPrompts() {
        cancelAlertNotification(NOTIFICATION_ID_WIFI_PROMPT)
        cancelAlertNotification(NOTIFICATION_ID_EMERGENCY_NUDGE)
    }

    private fun showWifiAtOfficePrompt() {
        postAlertNotification(
            notificationId = NOTIFICATION_ID_WIFI_PROMPT,
            title = "Connect to Office Wi-Fi",
            message = "You appear to be at the office. Turn on and connect to Office Wi-Fi to start automatic attendance."
        )
    }

    private fun showEmergencyAbsenceNudge(dateStr: String) {
        postAlertNotification(
            notificationId = NOTIFICATION_ID_EMERGENCY_NUDGE,
            title = "Not at office today?",
            message = "You haven't checked in yet. If you have an emergency or are working remotely, tap to apply for Leave, WFH, or On-Duty.",
            intentType = "EMERGENCY_REQUEST_REMINDER",
            extraWorkDate = dateStr
        )
    }

    private fun sensorStateLabel(sensorState: String): String = when (sensorState) {
        "WIFI_DISABLED" -> "Wi-Fi is turned off"
        "LOCATION_DISABLED" -> "Location is turned off"
        "LOCATION_PERMISSION_MISSING" -> "Location permission is missing"
        else -> "Attendance sensor is disabled"
    }

    private fun showWorkingSensorWarning(sensorState: String) {
        val label = sensorStateLabel(sensorState)
        postAlertNotification(
            notificationId = NOTIFICATION_ID_SENSOR_ALERT,
            title = "Attendance sensor paused",
            message = "$label during your active work session. Please re-enable within 5 minutes so your attendance is not flagged for regularization."
        )
    }

    private fun showWorkingSensorEscalatedNotice(sensorState: String, dateStr: String) {
        val label = sensorStateLabel(sensorState)
        postAlertNotification(
            notificationId = NOTIFICATION_ID_SENSOR_ALERT,
            title = "Attendance issue logged",
            message = "$label for over 5 minutes while working. This has been logged for manager review — tap to submit an attendance regularization request if needed.",
            intentType = "SENSOR_ISSUE_REGULARIZATION",
            extraWorkDate = dateStr
        )
    }


    private suspend fun stopHeartbeatIfPolicyPaused() {
        try {
            val id = com.prodigit.bodhiattendance.core.device.DeviceIdManager(applicationContext).getDeviceId() ?: return
            val token = withTimeoutOrNull(3_000L) { tokens.usableAccessToken() } ?: return
            withTimeoutOrNull(3_000L) {
                RetrofitClient.attendanceHeartbeatApi.stop(
                    "Bearer $token", com.prodigit.bodhiattendance.data.remote.AttendanceHeartbeatRequest(id))
            }
        } catch (e: CancellationException) { throw e }
        catch (e: Exception) { Log.w(tag, "Monitor stop will be reconciled by CRM policy", e) }
    }

    private fun showVerificationNotification(message: String) {
        requireNotNull(getSystemService(NotificationManager::class.java)).notify(NOTIFICATION_ID,
            NotificationCompat.Builder(this, CHANNEL_ID)
                .setSmallIcon(com.prodigit.bodhiattendance.R.drawable.ic_stat_bodhi)
                .setContentTitle("Bodhi attendance")
                .setContentText(message).setOngoing(true).setOnlyAlertOnce(true).build())
    }

    /** Retry online policy or use a bounded, previously server-authorized offline session. */
    private suspend fun awaitDailyEligibility(): com.prodigit.bodhiattendance.data.remote.DailyEligibility? {
        var attempt = 0
        while (currentCoroutineContext().isActive) {
            if (AttendancePrivacyPolicy.isPaused(this) ||
                com.prodigit.bodhiattendance.core.session.SessionManager(this).getUserId() <= 0) {
                stopSelf()
                return null
            }
            // Only network changes during this attempt should accelerate its next retry.
            while (recoveryWakeups.tryReceive().isSuccess) { /* Drain earlier connectivity signals. */ }
            try {
                val activeNetwork = connectivity.activeNetwork
                val networkReady = activeNetwork?.let { connectivity.getNetworkCapabilities(it) }
                    ?.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED) == true
                if (!networkReady) {
                    val wasOffline = OfflineWorkSessionStore.isOffline()
                    val cached = offlineSession.useOffline()
                    if (cached != null && cached.lease.workDate == workDate) {
                        AttendanceMonitorStatus.running()
                        if (!wasOffline) diagnostics.record("OFFLINE_AUTHORIZED", "Connectivity unavailable; using bounded cached work session")
                        return cached.eligibility
                    }
                }
                val wasOffline = OfflineWorkSessionStore.isOffline()
                val day = AttendanceDayGate.fetch(this)
                offlineSession.online()
                if (attempt > 0 || wasOffline) {
                    diagnostics.record("API_RECOVERED", "Daily eligibility recovered after $attempt failed attempts; checking current CRM status")
                    AttendanceBackgroundSync.schedule(this)
                }
                return day
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) {
                if (e is EligibilityHttpFailure && !EligibilityRecoveryPolicy.shouldRetryHttp(e.status)) {
                    OfflineWorkSessionStore.clear(this, "CRM denied access — monitoring stopped")
                    diagnostics.record("API_BLOCKED", "Daily eligibility denied HTTP ${e.status}; monitoring stopped")
                    AttendanceBackgroundSync.schedule(this)
                    stopSelf()
                    return null
                }
                val temporary = e is java.io.IOException ||
                    (e is EligibilityHttpFailure && (e.status >= 500 || e.status in setOf(408, 429)))
                if (temporary) {
                    val previouslyOffline = OfflineWorkSessionStore.isOffline()
                    val cached = offlineSession.useOffline()
                    if (cached != null && cached.lease.workDate == workDate) {
                        AttendanceMonitorStatus.running()
                        showVerificationNotification("Offline attendance — saved on phone, pending CRM validation")
                        if (!previouslyOffline) diagnostics.record("OFFLINE_AUTHORIZED", "Using bounded work-session authorization; validUntilMs=${cached.lease.validUntilMs}")
                        return cached.eligibility
                    }
                } else {
                    OfflineWorkSessionStore.clear(this, "CRM policy could not be validated — connect to CRM")
                }
                attempt = (attempt + 1).coerceAtMost(1000)
                val delayMs = EligibilityRecoveryPolicy.retryDelayMillis(attempt)
                AttendanceMonitorStatus.waitingForEligibility()
                showVerificationNotification("Verification pending — reconnecting to CRM; GPS paused")
                val cause = if (e is EligibilityHttpFailure) "HTTP ${e.status}" else e.javaClass.simpleName
                diagnostics.record("API_RETRY", "Daily eligibility unavailable ($cause); attempt=$attempt; retryMs=$delayMs; service retained and GPS paused")
                Log.w(tag, "Daily eligibility unavailable ($cause); service retained; retry in ${delayMs}ms")
                withTimeoutOrNull(delayMs) { recoveryWakeups.receive() }
            }
        }
        return null
    }

    private fun updateDepartureWakeLock(active: Boolean) {
        if (active) {
            acquireDepartureWakeLock()
        } else {
            releaseDepartureWakeLock()
        }
    }

    private fun acquireDepartureWakeLock() {
        try {
            val lock = departureWakeLock ?: (getSystemService(Context.POWER_SERVICE) as? PowerManager)
                ?.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, DEPARTURE_WAKELOCK_TAG)
                ?.apply { setReferenceCounted(false) }
                ?.also { departureWakeLock = it }
                ?: return
            if (!lock.isHeld) {
                lock.acquire(DEPARTURE_WAKELOCK_TIMEOUT_MS)
                Log.i(tag, "Acquired bounded departure grace WakeLock (timeout=${DEPARTURE_WAKELOCK_TIMEOUT_MS}ms)")
            }
        } catch (e: Exception) {
            Log.w(tag, "Bounded departure WakeLock unavailable: ${e.javaClass.simpleName}")
        }
    }

    private fun releaseDepartureWakeLock() {
        try {
            departureWakeLock?.let { lock ->
                if (lock.isHeld) {
                    lock.release()
                    Log.i(tag, "Released departure grace WakeLock")
                }
            }
        } catch (e: Exception) {
            Log.w(tag, "Departure WakeLock release ignored: ${e.javaClass.simpleName}")
        }
    }

    private suspend fun verificationLoop() {
        var waitMs = RECOVERY_MS
        var gpsRetries = 0
        try {
        while (currentCoroutineContext().isActive) {
            if (com.prodigit.bodhiattendance.domain.attendance.AttendanceEngineRuntimeProvider.getInstance(this@AttendancePresenceService)
                    .runtimeSession.getSnapshot().mode !in setOf(
                        com.prodigit.bodhiattendance.domain.attendance.AttendanceEngineRuntimeMode.READY,
                        com.prodigit.bodhiattendance.domain.attendance.AttendanceEngineRuntimeMode.RECONCILIATION_REQUIRED)) {
                stopSelf()
                return
            }
            if (com.prodigit.bodhiattendance.domain.attendance.AttendanceEngineRuntimeProvider.getInstance(this@AttendancePresenceService)
                    .runtimeSession.getSnapshot().attendanceState == com.prodigit.bodhiattendance.domain.attendance.AttendanceState.CHECKED_OUT) {
                stopHeartbeatIfPolicyPaused()
                AttendancePrivacyPolicy.pauseAfterCheckout(this@AttendancePresenceService)
                stopSelf()
                return
            }
            val reason = withTimeoutOrNull(waitMs) { AttendanceVerificationSignals.triggers.receive() }
                ?: "recovery/policy deadline"
            try {
                if (AttendancePrivacyPolicy.isPaused(this@AttendancePresenceService) ||
                    com.prodigit.bodhiattendance.domain.attendance.AttendanceEngineRuntimeProvider.getInstance(this@AttendancePresenceService)
                        .runtimeSession.getSnapshot().attendanceState == com.prodigit.bodhiattendance.domain.attendance.AttendanceState.CHECKED_OUT) {
                    AttendancePrivacyPolicy.pauseAfterCheckout(this@AttendancePresenceService)
                    stopSelf()
                    return
                }
                val day = awaitDailyEligibility() ?: return
                if (day.date != workDate || day.monitoringMode == "PAUSED") {
                    if (day.monitoringMode == "PAUSED") stopHeartbeatIfPolicyPaused()
                    if (day.date != workDate) {
                        workDate?.let { AttendancePrivacyPolicy.pauseAtWorkdayEnd(this@AttendancePresenceService, it) }
                    }
                    diagnostics.record("POLICY_PAUSED", "CRM daily status=${day.status}; monitoring stopped")
                    stopSelf(); return
                }
                armWorkdayEnd(day)
                if (WorkdayBoundary.expired(workdayDeadlineElapsedMs, SystemClock.elapsedRealtime())) { stopSelf(); return }
                if (!evaluator.refreshServerState(day)) {
                    // No sensor evaluation while queued writes or reconciliation remain unresolved.
                    waitMs = MIN_RETRY_MS
                    continue
                }
                if (com.prodigit.bodhiattendance.domain.attendance.AttendanceEngineRuntimeProvider.getInstance(this)
                        .runtimeSession.getSnapshot().attendanceState == com.prodigit.bodhiattendance.domain.attendance.AttendanceState.CHECKED_OUT) {
                    diagnostics.record("PRIVACY_PAUSED", "CRM reconciliation confirmed checkout; tracking stopped")
                    AttendancePrivacyPolicy.pauseAfterCheckout(this, day.date)
                    stopSelf(); return
                }
                val currentAttendanceState = com.prodigit.bodhiattendance.domain.attendance.AttendanceEngineRuntimeProvider.getInstance(this)
                    .runtimeSession.getSnapshot().attendanceState
                val calibrating = HomeLocationCalibration.requested
                val stage = AttendanceMonitoringStagePolicy.resolveStage(currentAttendanceState, calibrating)
                currentMonitoringStage = stage
                if (stage == MonitoringStage.PASSIVE_STANDBY) {
                    AttendanceMonitorStatus.standby()
                } else {
                    AttendanceMonitorStatus.running()
                    clearStandbyPrompts()
                }
                val notificationText = when {
                    OfflineWorkSessionStore.isOffline() -> "Offline attendance — saved on phone, pending CRM validation"
                    stage == MonitoringStage.PASSIVE_STANDBY -> "Standby — starts automatically at Office Wi-Fi"
                    currentAttendanceState == com.prodigit.bodhiattendance.domain.attendance.AttendanceState.ON_BREAK -> "Tea / Short break active — backdated to exit time"
                    else -> "Monitoring attendance for the work session you started"
                }
                showVerificationNotification(notificationText)
                reportSensorReadiness()
                Log.i(tag, "Verification burst ($stage): " + reason)
                diagnostics.record("VERIFICATION", "Verification burst ($stage): " + reason)
                TrustedTimeMonitor(applicationContext).report()
                // Refresh office evidence policy and keep OS office geofences registered for arrival/exit.
                val freshConfiguration = if (OfflineWorkSessionStore.isOffline()) false else try {
                    withTimeoutOrNull(10_000L) { refreshOfficeConfiguration() } == true
                } catch (e: CancellationException) { throw e }
                catch (e: Exception) { Log.w(tag, "Office configuration refresh deferred", e); false }
                if (freshConfiguration) offlineSession.authorize(day, arrivalOffices)
                if (AttendancePrivacyPolicy.isPaused(this@AttendancePresenceService)) { stopSelf(); return }

                val nowElapsedMs = SystemClock.elapsedRealtime()
                val currentBssid = readBssid()
                val wifiDisconnectedNow = isWifiDisconnected()
                val wifiMatchedApprovedOffice = AttendanceMonitoringStagePolicy.matchesApprovedOfficeWifi(
                    bssid = currentBssid,
                    wifiDisconnected = wifiDisconnectedNow,
                    offices = arrivalOffices
                )
                val recentGeofenceEnter = AttendanceMonitoringStagePolicy.isRecentGeofenceEnter(
                    lastGeofenceEnterElapsedMs = AttendanceVerificationSignals.lastGeofenceEnterMs(),
                    nowElapsedMs = nowElapsedMs
                )
                val anyOfficeRequiresWifi = arrivalOffices.any { it.wifiRequired == true }
                val anyOfficeWithoutWifiRequirement = arrivalOffices.any { it.wifiRequired == false }

                if (stage == MonitoringStage.PASSIVE_STANDBY) {
                    val nowIst = java.time.LocalDateTime.now(java.time.ZoneId.of("Asia/Kolkata"))
                    val promptedDate = standbyPrefs().getString(KEY_EMERGENCY_NUDGE_DATE, null)
                    if (AttendanceMonitoringStagePolicy.shouldPromptEmergencyAbsenceNudge(
                            workDate = day.date,
                            nowIst = nowIst,
                            shiftStartTimeStr = day.shiftStartTime,
                            attendanceState = currentAttendanceState,
                            alreadyPromptedWorkDate = promptedDate
                        )
                    ) {
                        standbyPrefs().edit().putString(KEY_EMERGENCY_NUDGE_DATE, day.date).apply()
                        showEmergencyAbsenceNudge(day.date)
                        diagnostics.record(
                            "STANDBY_NUDGE",
                            "workDate=${day.date}; prompted employee for Leave/WFH/On-Duty after shift start grace"
                        )
                    }
                    if (AttendanceMonitoringStagePolicy.shouldPromptWifiAtOffice(
                            attendanceState = currentAttendanceState,
                            recentGeofenceEnter = recentGeofenceEnter,
                            wifiMatchedApprovedOffice = wifiMatchedApprovedOffice,
                            anyOfficeRequiresWifi = anyOfficeRequiresWifi,
                            lastPromptElapsedMs = lastWifiAtOfficePromptElapsedMs,
                            nowElapsedMs = nowElapsedMs
                        )
                    ) {
                        lastWifiAtOfficePromptElapsedMs = nowElapsedMs
                        showWifiAtOfficePrompt()
                        diagnostics.record(
                            "STANDBY_WIFI_PROMPT",
                            "workDate=${day.date}; geofence enter detected without Office Wi-Fi"
                        )
                    }
                    val allowGps = AttendanceMonitoringStagePolicy.shouldRunGpsVerification(
                        stage = stage,
                        wifiMatchedApprovedOffice = wifiMatchedApprovedOffice,
                        recentGeofenceEnter = recentGeofenceEnter,
                        anyOfficeWithoutWifiRequirement = anyOfficeWithoutWifiRequirement,
                        appInForeground = AttendanceMonitorStartGate.isVisible()
                    )
                    if (!allowGps) {
                        updateDepartureWakeLock(false)
                        if (!OfflineWorkSessionStore.isOffline()) {
                            try { diagnostics.upload() }
                            catch (e: CancellationException) { throw e }
                            catch (_: Exception) { Log.w(tag, "Standby diagnostics retained for retry") }
                        }
                        waitMs = AttendanceMonitoringStagePolicy.STANDBY_POLICY_CHECK_MS
                        delay(MIN_RETRY_MS)
                        continue
                    }
                }

                // Persist approved Wi-Fi arrival before waiting for any GPS fix.
                try {
                    if (!calibrating) {
                        val bssid = currentBssid
                        val signal = wifiSignal?.takeIf { it.first.equals(bssid, true) &&
                            SystemClock.elapsedRealtime() - it.second in 0..60_000L }
                        arrivals.record(bssid.takeUnless { wifiDisconnectedNow }, signal?.second ?: SystemClock.elapsedRealtime(), arrivalOffices)
                    }
                } catch (e: CancellationException) { throw e }
                catch (e: Exception) { Log.w("ARRIVAL_EVIDENCE", "Arrival evidence retained for retry", e) }
                if (AttendancePrivacyPolicy.isPaused(this@AttendancePresenceService)) { stopSelf(); return }
                if (!hasFineLocation()) { waitMs = MIN_RETRY_MS; continue }
                val sensorBudget = if (OfflineWorkSessionStore.isOffline()) offlineSession.sensorBudgetMs() else 35_000L
                if (sensorBudget <= 0L) { waitMs = MIN_RETRY_MS; continue }
                val source = CancellationTokenSource()
                @android.annotation.SuppressLint("MissingPermission")
                val location = try {
                    withTimeoutOrNull(sensorBudget.coerceAtMost(35_000L)) {
                        fused.getCurrentLocation(CurrentLocationRequest.Builder()
                            .setPriority(Priority.PRIORITY_HIGH_ACCURACY)
                            .setMaxUpdateAgeMillis(0L).setDurationMillis(sensorBudget.coerceIn(1L, 30_000L)).build(), source.token).awaitResult()
                    }
                } finally { source.cancel() }
                // A one-shot fix may be inaccurate indoors. If so, briefly sample
                // additional Fused Location fixes; CRM accuracy policy remains authoritative.
                val refinedLocation = if (location != null && GpsEvidenceStatus.rejection(location) == null && location.hasAccuracy() &&
                    location.accuracy > REFINE_ABOVE_METERS) {
                    val remaining = if (OfflineWorkSessionStore.isOffline()) offlineSession.sensorBudgetMs() else REFINE_WINDOW_MS
                    if (remaining > 0L) withTimeoutOrNull(remaining) { improvePoorFix(location) } ?: location else location
                } else location
                if (calibrating) HomeLocationCalibration.record(refinedLocation, readBssid())
                if (refinedLocation != null) {
                    val bssid = readBssid()
                    AttendanceMonitorStatus.observation(refinedLocation.latitude, refinedLocation.longitude, refinedLocation.accuracy, bssid)
                    if (!calibrating) {
                        evaluator.observe(refinedLocation, bssid, wifiDisconnected = isWifiDisconnected())
                    }
                } else {
                    Log.w(tag, "No fresh GPS fix; attendance remains unknown")
                    diagnostics.record("GPS", "No fresh GPS fix; attendance remains unknown")
                    val bssid = readBssid()
                    val disconnected = isWifiDisconnected()
                    val reviewOffice = arrivalOffices.filter { office -> !disconnected && bssid != null &&
                        office.wifiAccessPoints.any { it.bssid.equals(bssid, true) } }.singleOrNull()
                    val snapshotState = com.prodigit.bodhiattendance.domain.attendance.AttendanceEngineRuntimeProvider
                        .getInstance(applicationContext).runtimeSession.getSnapshot().attendanceState
                    if (AttendanceMonitoringStagePolicy.shouldRecordOffsiteEvidence(snapshotState, reviewOffice != null)) {
                        AttendanceReviewEvidence(applicationContext).record(
                            null, bssid, disconnected, reviewOffice,
                            "UNAVAILABLE", snapshotState?.name ?: "UNKNOWN"
                        )
                    }
                }
                if (recentGeofenceEnter) {
                    AttendanceVerificationSignals.clearGeofenceEnter()
                }
                val postVerifySnapshot = com.prodigit.bodhiattendance.domain.attendance.AttendanceEngineRuntimeProvider
                    .getInstance(this@AttendancePresenceService).runtimeSession.getSnapshot()
                if (postVerifySnapshot.attendanceState == com.prodigit.bodhiattendance.domain.attendance.AttendanceState.WORKING) {
                    clearStandbyPrompts()
                    AttendanceMonitorStatus.running()
                }
                if (!calibrating && postVerifySnapshot.attendanceState == com.prodigit.bodhiattendance.domain.attendance.AttendanceState.CHECKED_OUT) {
                    workingSensorTamperTracker.reset()
                    cancelAlertNotification(NOTIFICATION_ID_SENSOR_ALERT)
                    clearStandbyPrompts()
                    diagnostics.record("PRIVACY_PAUSED", "Checked out; tracking stopped; next workday requires manual app opening")
                    AttendancePrivacyPolicy.pauseAfterCheckout(this@AttendancePresenceService)
                    stopSelf()
                    return
                }
                if (!calibrating && !OfflineWorkSessionStore.isOffline()) {
                    try { diagnostics.upload() }
                    catch (e: CancellationException) { throw e }
                    catch (_: Exception) { Log.w(tag, "Diagnostics retained for retry") }
                    uploadEvidenceSafely()
                    scheduleArrivalUpload()
                }
                val currentSnapshot = postVerifySnapshot
                val currentPhase = currentSnapshot.phase
                val isAbsenceGrace = currentPhase is com.prodigit.bodhiattendance.domain.attendance.AttendanceEnginePhase.AbsenceGrace
                val isWorking = currentSnapshot.attendanceState == com.prodigit.bodhiattendance.domain.attendance.AttendanceState.WORKING
                updateDepartureWakeLock(isAbsenceGrace || (isWorking && evaluator.needsContinuityChecks))
                val gpsNeedsRetry = refinedLocation == null || evaluator.needsBetterGps
                val due = if (refinedLocation != null) evaluator.nextVerificationElapsedMs else null
                val postStage = AttendanceMonitoringStagePolicy.resolveStage(currentSnapshot.attendanceState, calibrating)
                currentMonitoringStage = postStage
                waitMs = if (postStage == MonitoringStage.PASSIVE_STANDBY && !wifiMatchedApprovedOffice) {
                    gpsRetries = 0
                    AttendanceMonitoringStagePolicy.STANDBY_POLICY_CHECK_MS
                } else if (isAbsenceGrace || evaluator.needsContinuityChecks || arrivals.hasPending()) {
                    gpsRetries = 0
                    // Reconfirm departure promptly; do not let the normal recovery delay invalidate the pair.
                    15_000L
                } else if (gpsNeedsRetry && gpsRetries < MAX_GPS_RETRIES) {
                    gpsRetries++
                    Log.i(tag, "Automatic GPS retry " + gpsRetries + "/" + MAX_GPS_RETRIES)
                    GPS_RETRY_MS
                } else {
                    if (gpsNeedsRetry) Log.w(tag, "GPS retry budget reached; waiting for recovery or sensor trigger")
                    gpsRetries = 0
                    due?.let { (it - SystemClock.elapsedRealtime()).coerceIn(MIN_RETRY_MS, RECOVERY_MS) }
                        ?: RECOVERY_MS
                }
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) {
                Log.w(tag, "Verification unavailable; no absence inferred", e)
                diagnostics.record("VERIFICATION", "Verification failed; no absence inferred")
                waitMs = RECOVERY_MS
            }
            if (HomeLocationCalibration.requested) {
                if (HomeLocationCalibration.active) {
                    // Roughly one minute between bounded survey fixes.
                    waitMs = 45_000L
                } else {
                    HomeLocationCalibration.finish()
                    waitMs = MIN_RETRY_MS
                }
            }
            // Coalesce callbacks generated during a fix and bound rapid Wi-Fi flapping.
            delay(MIN_RETRY_MS)
        }
        } finally {
            releaseDepartureWakeLock()
        }
    }

    /**
     * Only refine a poor one-shot fused fix. This does not lower office accuracy
     * requirements or turn uncertainty into absence. The callback is always removed
     * when the bounded observation finishes or is cancelled.
     */
    private suspend fun improvePoorFix(initial: Location): Location {
        val fixes = Channel<Location>(Channel.CONFLATED)
        val callback = object : LocationCallback() {
            override fun onLocationResult(result: LocationResult) {
                result.locations.forEach { fixes.trySend(it) }
            }
        }
        val request = LocationRequest.Builder(Priority.PRIORITY_HIGH_ACCURACY, 1000L)
            .setMinUpdateIntervalMillis(750L)
            .setMaxUpdateDelayMillis(0L)
            .build()
        var subscribed = false
        var best = initial
        try {
            if (!hasFineLocation()) return initial
            try {
                fused.requestLocationUpdates(request, callback, mainLooper).awaitResult()
            } catch (e: SecurityException) {
                Log.w(tag, "Location permission revoked during refinement", e)
                return initial
            }
            subscribed = true
            withTimeoutOrNull(REFINE_WINDOW_MS) {
                while (currentCoroutineContext().isActive) {
                    val fix = fixes.receive()
                    val mocked = androidx.core.location.LocationCompat.isMock(fix)
                    // Surface mock fixes to the evaluator instead of silently keeping an older real fix.
                    if (mocked) {
                        best = fix
                        break
                    }
                    val age = SystemClock.elapsedRealtimeNanos() - fix.elapsedRealtimeNanos
                    if (!mocked && fix.hasAccuracy() && fix.accuracy.isFinite() &&
                        fix.accuracy >= 0f && age in 0L..15_000_000_000L &&
                        (!best.hasAccuracy() || fix.accuracy < best.accuracy)) {
                        best = fix
                    }
                    if (best.hasAccuracy() && best.accuracy <= REFINE_TARGET_METERS) break
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(tag, "Short fused-location refinement unavailable; retaining original fix", e)
        } finally {
            if (subscribed) {
                try {
                    fused.removeLocationUpdates(callback)
                } catch (e: SecurityException) {
                    Log.w(tag, "Location permission revoked during cleanup", e)
                }
            }
            fixes.close()
        }
        Log.i(tag, "Fused fix refinement: initial=${initial.accuracy}m, best=${best.accuracy}m")
        return best
    }

    private fun scheduleArrivalUpload() {
        if (arrivalUploadJob?.isActive == true) return
        arrivalUploadJob = scope.launch {
            try {
                arrivals.upload()
                if (!ProvisionalArrivalRecorder(applicationContext).upload()) AttendanceBackgroundSync.schedule(applicationContext)
            }
            catch (e: CancellationException) { throw e }
            catch (e: Exception) { Log.w("ARRIVAL_EVIDENCE", "Arrival evidence upload deferred", e) }
        }
    }

    private suspend fun uploadEvidenceSafely() {
        // An audit-only upload. Failure never blocks normal attendance processing.
        val token = tokens.usableAccessToken() ?: return
        val deviceId = com.prodigit.bodhiattendance.core.device.DeviceIdManager(applicationContext)
            .getDeviceId() ?: return
        val pending = evidenceJournal.pending()
        if (pending.isEmpty()) return
        try {
            val batch = com.prodigit.bodhiattendance.data.remote.PresenceEvidenceBatch(
                deviceId,
                pending.map {
                    com.prodigit.bodhiattendance.data.remote.PresenceEvidenceItem(
                        it.id, it.officeId, it.elapsedMs, it.latitude, it.longitude,
                        it.accuracyMeters, it.wifiMatched, it.classification
                    )
                }
            )
            val response = com.prodigit.bodhiattendance.core.network.RetrofitClient
                .presenceEvidenceApi.upload("Bearer $token", batch)
            if (response.isSuccessful && response.body()?.success == true) {
                evidenceJournal.markUploaded(response.body()?.accepted.orEmpty())
            }
        } catch (e: CancellationException) { throw e }
        catch (e: Exception) { Log.w(tag, "Evidence upload deferred; retained for next verification", e) }
    }

    private suspend fun refreshOfficeConfiguration(): Boolean {
        val token = tokens.usableAccessToken() ?: return false
        if (arrivalOffices.isEmpty()) {
            arrivalOffices = com.prodigit.bodhiattendance.data.local.repository.AttendanceConfigCacheRepository(
                com.prodigit.bodhiattendance.data.local.database.AttendanceDatabase.getInstance(applicationContext).attendanceConfigDao()
            ).getCachedConfiguration()
        }
        val remote = AttendanceConfigRepositoryImpl(RetrofitClient.attendanceApi).getActiveAttendanceConfig(token)
        if (remote.isSuccess) {
            arrivalOffices = remote.getOrThrow()
            com.prodigit.bodhiattendance.data.local.repository.AttendanceConfigCacheRepository(
                com.prodigit.bodhiattendance.data.local.database.AttendanceDatabase.getInstance(applicationContext).attendanceConfigDao()
            ).replaceConfiguration(arrivalOffices)
            registerActiveOfficeGeofences(arrivalOffices)
            return true
        } else if (arrivalOffices.isEmpty()) {
            arrivalOffices = com.prodigit.bodhiattendance.data.local.repository.AttendanceConfigCacheRepository(
                com.prodigit.bodhiattendance.data.local.database.AttendanceDatabase.getInstance(applicationContext).attendanceConfigDao()
            ).getCachedConfiguration()
            registerActiveOfficeGeofences(arrivalOffices)
        }
        return false
    }

    @android.annotation.SuppressLint("MissingPermission")
    private fun registerActiveOfficeGeofences(
        offices: List<com.prodigit.bodhiattendance.domain.model.AttendanceLocationConfig>
    ) {
        if (offices.isEmpty() || AttendancePrivacyPolicy.isPaused(this) || !hasFineLocation()) return
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_BACKGROUND_LOCATION) !=
                PackageManager.PERMISSION_GRANTED
        ) {
            return
        }
        try {
            val geofenceList = offices
                .filter { it.geofenceRadiusMeters.isFinite() && it.geofenceRadiusMeters >= 20.0 }
                .map { office ->
                    Geofence.Builder()
                        .setRequestId("bodhi_office_${office.id}")
                        .setCircularRegion(
                            office.latitude,
                            office.longitude,
                            office.geofenceRadiusMeters.toFloat().coerceAtLeast(30f)
                        )
                        .setExpirationDuration(16 * 60 * 60 * 1000L)
                        .setTransitionTypes(
                            Geofence.GEOFENCE_TRANSITION_EXIT or Geofence.GEOFENCE_TRANSITION_ENTER
                        )
                        .build()
                }
            if (geofenceList.isEmpty()) return
            val request = GeofencingRequest.Builder()
                .setInitialTrigger(0)
                .addGeofences(geofenceList)
                .build()
            fences.addGeofences(request, fenceIntent)
                .addOnFailureListener { e -> Log.w(tag, "Office geofence registration deferred: ${e.javaClass.simpleName}") }
        } catch (e: Exception) {
            Log.w(tag, "Office geofence setup skipped: ${e.javaClass.simpleName}")
        }
    }

    @Suppress("DEPRECATION")
    private fun isWifiDisconnected(): Boolean = try {
        connectivity.allNetworks.none { network ->
            connectivity.getNetworkCapabilities(network)?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) == true
        }
    } catch (_: SecurityException) { false }

    private fun readBssid(): String? = try {
        (applicationContext.getSystemService(Context.WIFI_SERVICE) as WifiManager).connectionInfo?.bssid
    } catch (_: SecurityException) { null }

    private fun hasFineLocation() = ContextCompat.checkSelfPermission(this,
        Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED

    override fun onDestroy() {
        workingSensorTamperTracker.reset()
        cancelAlertNotification(NOTIFICATION_ID_SENSOR_ALERT)
        releaseDepartureWakeLock()
        if (registered) connectivity.unregisterNetworkCallback(callback)
        if (recoveryNetworkRegistered) connectivity.unregisterNetworkCallback(recoveryCallback)
        workdayEndJob?.cancel()
        heartbeatJob?.cancel()
        scope.cancel()
        val pausedForDay = AttendancePrivacyPolicy.isPaused(applicationContext)
        if (pausedForDay) {
            clearStandbyPrompts()
            fences.removeGeofences(fenceIntent)
                .addOnFailureListener { Log.w(tag, "Geofence cleanup failed", it) }
                .addOnCompleteListener {
                    AttendanceDayGate.cancelLegacyAutomation(applicationContext).addOnCompleteListener {
                        AttendancePrivacyPolicy.terminateAfterCheckoutCleanup(applicationContext)
                    }
                }
        } else {
            // Unexpected OS/OEM termination during active workday: keep office exit geofence
            // armed and schedule immediate background recovery so evening departure is not missed.
            AttendanceBackgroundSync.schedule(applicationContext)
            AttendanceBackgroundSync.scheduleWatchdog(applicationContext)
            AttendanceWorkdayScheduler.scheduleImmediateRecoveryAlarm(applicationContext, 10_000L)
        }
        stopForeground(STOP_FOREGROUND_REMOVE)
        AttendanceMonitorStatus.stopped()
        AttendanceMonitorStartGate.onServiceStopped()
        super.onDestroy()
    }
    override fun onBind(intent: Intent?): IBinder? = null

    companion object {
        const val ACTION_VISIBLE_START = "com.prodigit.bodhiattendance.VISIBLE_WORK_SESSION"
        const val ACTION_GEOFENCE_START = "com.prodigit.bodhiattendance.GEOFENCE_WORK_SESSION"
        const val ACTION_BOOT_RECOVERY = "com.prodigit.bodhiattendance.BOOT_RECOVERY"
        private const val CHANNEL_ID = "attendance_presence"
        private const val ALERTS_CHANNEL_ID = "attendance_alerts"
        private const val NOTIFICATION_ID = 2401
        private const val NOTIFICATION_ID_WIFI_PROMPT = 2403
        private const val NOTIFICATION_ID_EMERGENCY_NUDGE = 2404
        private const val NOTIFICATION_ID_SENSOR_ALERT = 2405
        private const val STANDBY_PREFS = "attendance_standby_prompts"
        private const val KEY_EMERGENCY_NUDGE_DATE = "emergency_nudge_date"
        private const val DEPARTURE_WAKELOCK_TAG = "BodhiAttendance:DepartureGrace"
        private const val DEPARTURE_WAKELOCK_TIMEOUT_MS = 4 * 60_000L
        private const val HEARTBEAT_INTERVAL_MS = 2 * 60_000L
        private const val RECOVERY_MS = 5 * 60_000L
        private const val MIN_RETRY_MS = 15_000L
        private const val GPS_RETRY_MS = 30_000L
        private const val REFINE_ABOVE_METERS = 20f
        private const val REFINE_TARGET_METERS = 10f
        private const val REFINE_WINDOW_MS = 12_000L
        private const val MAX_GPS_RETRIES = 3
        fun start(context: Context, workDate: String, action: String = ACTION_VISIBLE_START): Boolean {
            if (AttendancePrivacyPolicy.isPaused(context)) return false
            if (ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) !=
                PackageManager.PERMISSION_GRANTED) return false
            return try {
                ContextCompat.startForegroundService(context, Intent(context, AttendancePresenceService::class.java)
                    .setAction(action).putExtra("work_date", workDate))
                true
            } catch (e: RuntimeException) {
                Log.e("ATTENDANCE_MONITOR", "Monitoring start blocked: ${e.javaClass.simpleName}", e)
                AttendanceBackgroundSync.schedule(context)
                false
            }
        }
    }
}

private suspend fun <T> Task<T>.awaitResult(): T = suspendCancellableCoroutine { continuation ->
    addOnSuccessListener { if (continuation.isActive) continuation.resume(it) }
    addOnFailureListener { if (continuation.isActive) continuation.resumeWithException(it) }
    addOnCanceledListener { continuation.cancel() }
}
