package com.prodigit.bodhiattendance.ui.notifications

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme

import androidx.compose.runtime.*
import androidx.compose.material3.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import com.prodigit.bodhiattendance.data.remote.MobileNotification
import com.prodigit.bodhiattendance.ui.common.BodhiOrbitLoadingComponent
import com.prodigit.bodhiattendance.ui.live.*
import com.prodigit.bodhiattendance.ui.settings.PrototypePage
import com.prodigit.bodhiattendance.ui.settings.PrototypePanel
import com.prodigit.bodhiattendance.ui.settings.PrototypeDetail
import kotlinx.coroutines.CancellationException

@Composable
fun NotificationDetailScreen(id: String, onBack: () -> Unit) {
    val model = liveUiViewModel()
    val live = liveUiState()
    var detail by remember(id) { mutableStateOf<MobileNotification?>(null) }
    var error by remember(id) { mutableStateOf<String?>(null) }
    var attempt by remember(id) { mutableIntStateOf(0) }
    LaunchedEffect(id, attempt, live.refreshEpoch) {
        error = null
        detail = null
        try { detail = model.openNotification(id) }
        catch (e: CancellationException) { throw e }
        catch (e: Exception) { error = e.message ?: "Notification unavailable" }
    }
    if (error == null && detail == null) {
        Box(
            modifier = Modifier.fillMaxSize(),
            contentAlignment = Alignment.Center
        ) {
            BodhiOrbitLoadingComponent()
        }
        return
    }
    PrototypePage("Notification details", "Updates from CRM", onBack) {
        if (error != null) {
            Text(error.orEmpty())
            Button(onClick = { attempt++ }) { Text("Retry") }
        } else detail?.let { row ->
            PrototypePanel {
                Text(row.title, style = MaterialTheme.typography.titleLarge)
                row.requestDate?.let { PrototypeDetail("Date", it) }
                row.requestDescription?.takeIf { it.isNotBlank() }?.let { PrototypeDetail(if (row.requestType == "ON_DUTY") "Assignment" else "Your request", it) }
                PrototypeDetail("Decision", row.status.orEmpty())
                PrototypeDetail("Remarks", row.description.ifBlank { "No additional remarks" })
                row.reviewedBy?.takeIf { it.isNotBlank() }?.let { PrototypeDetail(if (row.requestType == "ON_DUTY") "Assigned by" else "Reviewed by", it) }
                row.time?.let { PrototypeDetail("Decision time", it) }
            }
        }
    }
}
