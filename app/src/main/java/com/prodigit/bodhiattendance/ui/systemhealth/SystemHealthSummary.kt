package com.prodigit.bodhiattendance.ui.systemhealth

internal data class SystemHealthSummary(
    val readyCount: Int,
    val pendingCount: Int,
    val attentionCount: Int,
    val totalCount: Int,
    val policyPending: Boolean,
    val readinessFraction: Float,
    val readinessPercent: Int,
    val overallReady: Boolean,
)

/**
 * Returns the exact checks rendered on [SystemHealthScreen], in display order.
 * Items marked [HealthStatus.NOT_REQUIRED] ("N/A") are excluded from Ready/Pending/Action counts.
 */
internal fun displayedSystemHealthItems(uiState: SystemHealthUiState): List<HealthItemState> = listOf(
    uiState.registeredDevice,
    uiState.trustedTime,
    uiState.batteryOptimization,
    uiState.locationPermission,
    uiState.backgroundLocationPermission,
    uiState.gpsIntegrity,
    uiState.locationService,
    uiState.bluetoothPermission,
    uiState.bluetoothService,
    uiState.network,
    uiState.officeBeacon,
    uiState.officeWifi,
    uiState.offlineStorage,
    uiState.sync,
)

internal fun summarizeSystemHealth(uiState: SystemHealthUiState): SystemHealthSummary {
    val activeItems = displayedSystemHealthItems(uiState)
        .filter { it.status != HealthStatus.NOT_REQUIRED }

    val readyCount = activeItems.count { it.status == HealthStatus.READY }
    val attentionCount = activeItems.count { it.status == HealthStatus.NOT_READY }
    val pendingCount = activeItems.count {
        it.status == HealthStatus.NOT_CONFIGURED || it.status == HealthStatus.CHECKING
    }
    val totalCount = activeItems.size
    val policyPending = uiState.officeWifiRequirement == null || uiState.officeBleRequirement == null
    val readinessFraction = if (totalCount > 0) {
        readyCount.toFloat() / totalCount.toFloat()
    } else {
        0f
    }
    val readinessPercent = (readinessFraction * 100).toInt()
    val overallReady = attentionCount == 0 && pendingCount == 0 && !policyPending

    return SystemHealthSummary(
        readyCount = readyCount,
        pendingCount = pendingCount,
        attentionCount = attentionCount,
        totalCount = totalCount,
        policyPending = policyPending,
        readinessFraction = readinessFraction,
        readinessPercent = readinessPercent,
        overallReady = overallReady,
    )
}
