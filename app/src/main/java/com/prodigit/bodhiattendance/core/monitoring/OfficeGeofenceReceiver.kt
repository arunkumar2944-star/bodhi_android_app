package com.prodigit.bodhiattendance.core.monitoring

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.SystemClock
import android.util.Log
import com.google.android.gms.location.Geofence
import com.google.android.gms.location.GeofencingEvent
import kotlinx.coroutines.channels.Channel

internal object AttendanceVerificationSignals {
    val triggers = Channel<String>(Channel.CONFLATED)

    @Volatile
    private var lastGeofenceEnterElapsedMs: Long? = null

    fun request(reason: String) {
        triggers.trySend(reason)
    }

    fun recordGeofenceEnter(elapsedMs: Long = SystemClock.elapsedRealtime()) {
        lastGeofenceEnterElapsedMs = elapsedMs
    }

    fun lastGeofenceEnterMs(): Long? = lastGeofenceEnterElapsedMs

    fun clearGeofenceEnter() {
        lastGeofenceEnterElapsedMs = null
    }
}

class OfficeGeofenceReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val event = GeofencingEvent.fromIntent(intent) ?: return
        if (event.hasError()) {
            Log.w("ATTENDANCE_MONITOR", "Geofence error=" + event.errorCode)
            return
        }
        val todayStr = java.time.LocalDate.now(java.time.ZoneId.of("Asia/Kolkata")).toString()
        if (!AttendancePrivacyPolicy.canResumeOn(context, todayStr)) return
        val transition = event.geofenceTransition
        Log.i("ATTENDANCE_MONITOR", "Geofence transition received: transitionType=$transition")
        if (transition == Geofence.GEOFENCE_TRANSITION_ENTER) {
            AttendanceVerificationSignals.recordGeofenceEnter()
        }
        AttendanceMonitorStartGate.onGeofenceTransition(context, transition)
    }
}
