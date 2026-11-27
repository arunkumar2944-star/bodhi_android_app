package com.prodigit.bodhiattendance.ui.request

import android.app.DatePickerDialog
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.outlined.BusinessCenter
import androidx.compose.material.icons.outlined.CalendarMonth
import androidx.compose.material.icons.outlined.EventBusy
import androidx.compose.material.icons.outlined.HomeWork
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.time.LocalDate
import java.util.Calendar

private val Blue = Color(0xFF1769E8)

// ============================================================
// LEAVE / ON DUTY / WORK FROM HOME REQUEST SCREEN
//
// BODY ONLY — MainAppLayout already owns the global header,
// background, scaffold, and bottom navigation footer.
// ============================================================

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LeaveOnDutyWfhRequestScreen(
    initialType: String = "LEAVE", // "LEAVE", "ON_DUTY", "WORK_FROM_HOME"
    onBack: () -> Unit,
    onSubmit: (type: String, date: String, description: String, subtype: String?, requestedTime: String?) -> Unit
) {
    val context = LocalContext.current
    val live = com.prodigit.bodhiattendance.ui.live.liveUiState()
    val ink = MaterialTheme.colorScheme.onSurface
    val muted = MaterialTheme.colorScheme.onSurfaceVariant

    var selectedType by remember { mutableStateOf(initialType) }
    var leaveSubtype by remember { mutableStateOf("FULL_DAY") } // "FULL_DAY", "FIRST_HALF", "SECOND_HALF"
    var requestDate by remember { mutableStateOf(LocalDate.now().toString()) }
    var reason by remember { mutableStateOf("") }
    var location by remember { mutableStateOf("") }
    var dutyStartTime by remember { mutableStateOf("09:00") }
    var dutyEndTime by remember { mutableStateOf("17:00") }

    val timePattern = remember { Regex("^([01]\\d|2[0-3]):[0-5]\\d$") }
    val datePattern = remember { Regex("^\\d{4}-\\d{2}-\\d{2}$") }
    val validOnDutyTime = selectedType != "ON_DUTY" ||
        (timePattern.matches(dutyStartTime.trim()) &&
            timePattern.matches(dutyEndTime.trim()) &&
            dutyStartTime.trim() < dutyEndTime.trim())
    val canSubmit = reason.trim().length >= 5 &&
        datePattern.matches(requestDate.trim()) &&
        validOnDutyTime &&
        !live.submitting

    fun openDatePicker() {
        val cal = Calendar.getInstance()
        runCatching {
            val parsed = LocalDate.parse(requestDate.trim())
            cal.set(parsed.year, parsed.monthValue - 1, parsed.dayOfMonth)
        }
        DatePickerDialog(
            context,
            { _, year, month, day ->
                requestDate = "%04d-%02d-%02d".format(year, month + 1, day)
            },
            cal.get(Calendar.YEAR),
            cal.get(Calendar.MONTH),
            cal.get(Calendar.DAY_OF_MONTH)
        ).show()
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 14.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        // Section Back Row (body-only; global header & footer are owned by MainAppLayout)
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.fillMaxWidth()
        ) {
            IconButton(onClick = onBack) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back", tint = ink)
            }
            Column {
                Text(
                    text = when (selectedType) {
                        "ON_DUTY" -> "On Duty Request"
                        "WORK_FROM_HOME" -> "Work From Home"
                        else -> "Leave Request"
                    },
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold,
                    color = ink
                )
                Text(
                    text = "Leave • On Duty • Work From Home",
                    style = MaterialTheme.typography.bodySmall,
                    color = muted
                )
            }
        }

        // Unified Request Category Selector
        Card(
            shape = RoundedCornerShape(16.dp),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f))
        ) {
            Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("Request Type", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold, color = ink)
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    FilterChip(
                        selected = selectedType == "LEAVE",
                        onClick = { selectedType = "LEAVE" },
                        label = { Text("Leave", maxLines = 1) },
                        leadingIcon = { Icon(Icons.Outlined.EventBusy, contentDescription = null, modifier = Modifier.size(16.dp)) },
                        modifier = Modifier.weight(1f)
                    )
                    FilterChip(
                        selected = selectedType == "ON_DUTY",
                        onClick = { selectedType = "ON_DUTY" },
                        label = { Text("On Duty", maxLines = 1) },
                        leadingIcon = { Icon(Icons.Outlined.BusinessCenter, contentDescription = null, modifier = Modifier.size(16.dp)) },
                        modifier = Modifier.weight(1f)
                    )
                    FilterChip(
                        selected = selectedType == "WORK_FROM_HOME",
                        onClick = { selectedType = "WORK_FROM_HOME" },
                        label = { Text("WFH", maxLines = 1) },
                        leadingIcon = { Icon(Icons.Outlined.HomeWork, contentDescription = null, modifier = Modifier.size(16.dp)) },
                        modifier = Modifier.weight(1f)
                    )
                }
            }
        }

        // Form Content
        Card(
            shape = RoundedCornerShape(16.dp),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f))
        ) {
            Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                // Subtype for Leave
                if (selectedType == "LEAVE") {
                    Text("Leave Type", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold, color = ink)
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        FilterChip(
                            selected = leaveSubtype == "FULL_DAY",
                            onClick = { leaveSubtype = "FULL_DAY" },
                            label = { Text("Full Day", maxLines = 1) },
                            modifier = Modifier.weight(1f)
                        )
                        FilterChip(
                            selected = leaveSubtype == "FIRST_HALF",
                            onClick = { leaveSubtype = "FIRST_HALF" },
                            label = { Text("1st Half", maxLines = 1) },
                            modifier = Modifier.weight(1f)
                        )
                        FilterChip(
                            selected = leaveSubtype == "SECOND_HALF",
                            onClick = { leaveSubtype = "SECOND_HALF" },
                            label = { Text("2nd Half", maxLines = 1) },
                            modifier = Modifier.weight(1f)
                        )
                    }
                }

                // Request Date (tap icon to open date picker or type YYYY-MM-DD)
                OutlinedTextField(
                    value = requestDate,
                    onValueChange = { requestDate = it },
                    label = { Text("Date (YYYY-MM-DD)") },
                    leadingIcon = {
                        Icon(
                            Icons.Outlined.CalendarMonth,
                            contentDescription = "Pick Date",
                            modifier = Modifier.clickable { openDatePicker() }
                        )
                    },
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true
                )

                // Location & Time Window for On Duty
                if (selectedType == "ON_DUTY") {
                    OutlinedTextField(
                        value = location,
                        onValueChange = { location = it },
                        label = { Text("Duty Location / Client Site") },
                        modifier = Modifier.fillMaxWidth(),
                        singleLine = true
                    )

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        OutlinedTextField(
                            value = dutyStartTime,
                            onValueChange = { dutyStartTime = it },
                            label = { Text("Start (HH:mm)") },
                            modifier = Modifier.weight(1f),
                            singleLine = true
                        )
                        OutlinedTextField(
                            value = dutyEndTime,
                            onValueChange = { dutyEndTime = it },
                            label = { Text("End (HH:mm)") },
                            modifier = Modifier.weight(1f),
                            singleLine = true
                        )
                    }
                    if (!validOnDutyTime) {
                        Text(
                            text = "Enter valid 24-hour times (HH:mm) where start is before end.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.error
                        )
                    }
                }

                // Reason / Purpose
                OutlinedTextField(
                    value = reason,
                    onValueChange = { reason = it },
                    label = {
                        Text(when (selectedType) {
                            "ON_DUTY" -> "Purpose of On Duty Visit"
                            "WORK_FROM_HOME" -> "Reason for Work From Home"
                            else -> "Reason for Leave"
                        })
                    },
                    minLines = 3,
                    modifier = Modifier.fillMaxWidth()
                )

                // Submit Button
                Button(
                    onClick = {
                        val trimmedReason = reason.trim()
                        if (trimmedReason.length < 5) return@Button
                        val fullDescription = if (selectedType == "ON_DUTY" && location.isNotBlank()) {
                            "Location: ${location.trim()} · Time: ${dutyStartTime.trim()}–${dutyEndTime.trim()} · $trimmedReason"
                        } else {
                            trimmedReason
                        }
                        val subtype = if (selectedType == "LEAVE") leaveSubtype else null
                        val reqTime = if (selectedType == "ON_DUTY") "${dutyStartTime.trim()}-${dutyEndTime.trim()}" else null

                        onSubmit(selectedType, requestDate.trim(), fullDescription, subtype, reqTime)
                    },
                    enabled = canSubmit,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(50.dp),
                    shape = RoundedCornerShape(12.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = Blue)
                ) {
                    Text(
                        text = if (live.submitting) "Submitting Request…" else "Submit Request",
                        fontSize = 15.sp,
                        fontWeight = FontWeight.Bold
                    )
                }
            }
        }

        Spacer(modifier = Modifier.height(12.dp))
    }
}
