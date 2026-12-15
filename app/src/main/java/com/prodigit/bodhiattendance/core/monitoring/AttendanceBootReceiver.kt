package com.prodigit.bodhiattendance.core.monitoring

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log
import com.prodigit.bodhiattendance.core.session.SessionManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/**
 * Recovers background attendance synchronization and monitoring state upon device reboot
 * or app package update.
 */
class AttendanceBootReceiver : BroadcastReceiver() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    companion object {
        fun isRecoveryAction(action: String?): Boolean =
            action == Intent.ACTION_BOOT_COMPLETED ||
                action == Intent.ACTION_MY_PACKAGE_REPLACED ||
                action == "android.intent.action.QUICKBOOT_POWERON" ||
                action == AttendanceWorkdayScheduler.ACTION_SHIFT_START ||
                action == AttendanceWorkdayScheduler.ACTION_SESSION_RECOVERY
    }

    override fun onReceive(context: Context, intent: Intent) {
        val action = intent.action ?: return
        if (!isRecoveryAction(action)) {
            return
        }

        val pendingResult = goAsync()
        scope.launch {
            try {
                Log.i("ATTENDANCE_BOOT", "Boot/Update recovery triggered: $action")
                val appContext = context.applicationContext
                val userId = SessionManager(appContext).getUserId()
                val todayStr = java.time.LocalDate.now(java.time.ZoneId.of("Asia/Kolkata")).toString()
                if (userId <= 0 || !AttendancePrivacyPolicy.canResumeOn(appContext, todayStr)) {
                    Log.i("ATTENDANCE_BOOT", "User not logged in or monitoring paused for today; skipping service start")
                    return@launch
                }

                // 1. Schedule durable background synchronization for any queued Room events
                AttendanceBackgroundSync.schedule(appContext)

                // 2. Trigger system recovery check
                AttendanceMonitorStartGate.onSystemRecovery(appContext)
            } catch (e: Exception) {
                Log.w("ATTENDANCE_BOOT", "Boot recovery failed: ${e.javaClass.simpleName}", e)
            } finally {
                pendingResult.finish()
            }
        }
    }
}
