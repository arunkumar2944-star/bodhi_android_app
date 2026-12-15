package com.prodigit.bodhiattendance.core.monitoring

import android.Manifest
import android.annotation.SuppressLint
import android.app.Activity
import android.app.ActivityManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import android.util.Log
import androidx.core.net.toUri

/**
 * Reusable helper for checking Android Doze / battery optimization status,
 * launching the 1-tap system battery exemption prompt (with App Info & OEM fallbacks),
 * and formatting diagnostic telemetry.
 */
object BatteryOptimizationHelper {

    private const val TAG = "BATTERY_OPT_HELPER"

    private val AGGRESSIVE_OEM_TOKENS = listOf(
        "vivo",
        "iqoo",
        "xiaomi",
        "redmi",
        "poco",
        "oppo",
        "realme",
        "oneplus",
    )

    private val OEM_BACKGROUND_COMPONENTS = listOf(
        // Vivo / iQOO
        ComponentName("com.iqoo.powersaving", "com.iqoo.powersaving.PowerSavingManagerActivity"),
        ComponentName("com.vivo.abe", "com.vivo.applicationbehaviorengine.ui.ExcessivePowerManagerActivity"),
        ComponentName("com.vivo.permissionmanager", "com.vivo.permissionmanager.activity.BgStartUpManagerActivity"),
        ComponentName("com.iqoo.secure", "com.iqoo.secure.ui.phoneoptimize.AddWhiteListActivity"),
        ComponentName("com.iqoo.secure", "com.iqoo.secure.ui.phoneoptimize.BgStartUpManager"),
        // Xiaomi / Redmi / POCO
        ComponentName("com.miui.securitycenter", "com.miui.permcenter.autostart.AutoStartManagementActivity"),
        ComponentName("com.miui.powerkeeper", "com.miui.powerkeeper.ui.HiddenAppsConfigActivity"),
        // OPPO / Realme / OnePlus
        ComponentName("com.coloros.safecenter", "com.coloros.safecenter.permission.startup.StartupAppListActivity"),
        ComponentName("com.coloros.safecenter", "com.coloros.safecenter.startupapp.StartupAppListActivity"),
        ComponentName("com.oplus.battery", "com.oplus.powermanager.fuelgaue.PowerUsageModelActivity"),
        ComponentName("com.oneplus.security", "com.oneplus.security.chainlaunch.view.ChainLaunchAppListActivity"),
    )

    /**
     * Returns true when this app is exempt from standard Android battery optimizations.
     */
    fun isIgnoringBatteryOptimizations(context: Context): Boolean {
        val powerManager =
            (context.getSystemService(Context.POWER_SERVICE) as? PowerManager) ?: return false
        return try {
            powerManager.isIgnoringBatteryOptimizations(context.packageName)
        } catch (e: Exception) {
            Log.w(TAG, "Unable to read battery optimization state: ${e.javaClass.simpleName}")
            false
        }
    }

    /**
     * Returns true when Android's App Standby / background restriction flag is active for this app.
     */
    fun isBackgroundRestricted(context: Context): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.P) return false
        val activityManager =
            (context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager) ?: return false
        return try {
            activityManager.isBackgroundRestricted
        } catch (e: Exception) {
            Log.w(TAG, "Unable to read background restriction state: ${e.javaClass.simpleName}")
            false
        }
    }

    /**
     * Returns true when device-wide Battery Saver is currently turned on.
     */
    fun isPowerSaveMode(context: Context): Boolean {
        val powerManager =
            (context.getSystemService(Context.POWER_SERVICE) as? PowerManager) ?: return false
        return try {
            powerManager.isPowerSaveMode
        } catch (e: Exception) {
            Log.w(TAG, "Unable to read power save mode: ${e.javaClass.simpleName}")
            false
        }
    }

    /**
     * Formats read-only battery/OEM fields for LOCAL_EVIDENCE_AUDIT diagnostics.
     */
    fun diagnosticSummary(context: Context): String = formatBatteryDiagnosticSummary(
        unrestricted = isIgnoringBatteryOptimizations(context),
        backgroundRestricted = isBackgroundRestricted(context),
        powerSaveMode = isPowerSaveMode(context),
        manufacturer = Build.MANUFACTURER.orEmpty(),
        model = Build.MODEL.orEmpty(),
    )

    internal fun formatBatteryDiagnosticSummary(
        unrestricted: Boolean,
        backgroundRestricted: Boolean,
        powerSaveMode: Boolean,
        manufacturer: String,
        model: String,
    ): String {
        fun clean(value: String): String =
            value.trim().replace(';', ',').replace('\n', ' ').replace('\r', ' ').take(40)
        val oem = listOf(clean(manufacturer), clean(model))
            .filter { it.isNotEmpty() }
            .joinToString("/")
            .ifEmpty { "unknown" }
        return "batteryUnrestricted=$unrestricted; backgroundRestricted=$backgroundRestricted; powerSaveMode=$powerSaveMode; deviceOem=$oem"
    }

    /**
     * Requests 1-tap Unrestricted battery exemption via Android's native system dialog when
     * REQUEST_IGNORE_BATTERY_OPTIMIZATIONS is declared and the app is not yet exempt.
     *
     * Falls back cleanly to Bodhi Attendance's own App Info page (Battery -> Unrestricted)
     * and finally to the system battery optimization list.
     */
    @SuppressLint("BatteryLife")
    fun openBatteryOptimizationSettings(context: Context): Boolean {
        val packageUri = "package:${context.packageName}".toUri()
        val candidates = buildList {
            if (!isIgnoringBatteryOptimizations(context) &&
                hasRequestIgnoreBatteryPermission(context)
            ) {
                add(Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, packageUri))
            }
            add(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, packageUri))
            add(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))
        }
        return startFirstAvailable(context, candidates)
    }

    /**
     * Opens Bodhi Attendance's own App Info page (App battery usage -> Unrestricted),
     * falling back to the system battery optimization settings screen.
     */
    fun openAppBatteryDetailsSettings(context: Context): Boolean {
        val candidates = listOf(
            Intent(
                Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                "package:${context.packageName}".toUri(),
            ),
            Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS),
        )
        return startFirstAvailable(context, candidates)
    }

    /**
     * Returns true only when this device actually resolves a known OEM background-power activity.
     */
    fun hasOemBackgroundSettings(context: Context): Boolean =
        resolveFirstOemBackgroundIntent(context) != null

    /**
     * Best-effort deep link to the device manufacturer's background power / autostart manager.
     * Returns false if no known OEM settings activity is available on this device.
     */
    fun openOemBackgroundSettings(context: Context): Boolean {
        val intent = resolveFirstOemBackgroundIntent(context) ?: return false
        return startFirstAvailable(context, listOf(intent))
    }

    private fun resolveFirstOemBackgroundIntent(context: Context): Intent? {
        if (!isAggressiveBackgroundOem()) return null
        val pm = context.packageManager
        for (component in OEM_BACKGROUND_COMPONENTS) {
            val intent = Intent().setComponent(component)
            val resolved = try {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    pm.resolveActivity(intent, PackageManager.ResolveInfoFlags.of(0L))
                } else {
                    @Suppress("DEPRECATION")
                    pm.resolveActivity(intent, 0)
                }
            } catch (_: Exception) {
                null
            }
            if (resolved?.activityInfo?.exported == true) {
                return intent
            }
        }
        return null
    }

    private fun hasRequestIgnoreBatteryPermission(context: Context): Boolean {
        return try {
            val packageInfo = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                context.packageManager.getPackageInfo(
                    context.packageName,
                    PackageManager.PackageInfoFlags.of(PackageManager.GET_PERMISSIONS.toLong()),
                )
            } else {
                @Suppress("DEPRECATION")
                context.packageManager.getPackageInfo(
                    context.packageName,
                    PackageManager.GET_PERMISSIONS,
                )
            }
            packageInfo.requestedPermissions?.contains(
                Manifest.permission.REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
            ) == true
        } catch (_: Exception) {
            false
        }
    }

    private fun startFirstAvailable(context: Context, candidates: List<Intent>): Boolean {
        for (intent in candidates) {
            if (context !is Activity) {
                intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            try {
                context.startActivity(intent)
                return true
            } catch (e: Exception) {
                Log.w(
                    TAG,
                    "Settings intent ${intent.action ?: intent.component} unavailable: ${e.javaClass.simpleName}",
                )
            }
        }
        return false
    }

    /**
     * Detects device manufacturers / brands known for aggressive background process killing.
     */
    fun isAggressiveBackgroundOem(
        manufacturer: String = Build.MANUFACTURER.orEmpty(),
        brand: String = Build.BRAND.orEmpty(),
    ): Boolean {
        val combined = "${manufacturer.lowercase()} ${brand.lowercase()}"
        return AGGRESSIVE_OEM_TOKENS.any { token -> combined.contains(token) }
    }

    /**
     * Concise, Android-version-accurate step instructions shown beneath battery action buttons.
     */
    fun batteryStepInstruction(sdkInt: Int = Build.VERSION.SDK_INT): String =
        if (sdkInt >= 35) {
            "Tap Allow on the popup. If App Info opens instead: App battery usage → tap the text \"Allow background usage\" → Unrestricted."
        } else {
            "Tap Allow on the popup. If App Info opens instead: Battery → Unrestricted."
        }

    /**
     * Returns a concise optional OEM tip advising the user about manufacturer background
     * power settings when present, or null on standard devices.
     */
    fun oemGuidanceNote(
        manufacturer: String = Build.MANUFACTURER.orEmpty(),
        brand: String = Build.BRAND.orEmpty(),
    ): String? {
        if (!isAggressiveBackgroundOem(manufacturer, brand)) return null
        val combined = "${manufacturer.lowercase()} ${brand.lowercase()}"
        return when {
            combined.contains("vivo") || combined.contains("iqoo") ->
                "On Vivo/iQOO devices, if available in Settings, also allow High background power consumption / Autostart so automatic attendance is not paused."
            combined.contains("xiaomi") || combined.contains("redmi") || combined.contains("poco") ->
                "On Xiaomi/Redmi/POCO devices, if available in App Info, also enable Autostart and set Battery saver to No restrictions."
            combined.contains("oppo") || combined.contains("realme") || combined.contains("oneplus") ->
                "On Oppo/Realme/OnePlus devices, if available in Settings, also allow Autostart / Background app refresh and set Battery to Unrestricted."
            else ->
                "If available on your device, also enable Autostart / Background app refresh in battery settings."
        }
    }
}
