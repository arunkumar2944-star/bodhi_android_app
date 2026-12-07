package com.prodigit.bodhiattendance.ui.request

import android.app.DatePickerDialog
import androidx.compose.foundation.BorderStroke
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
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Calendar
import java.util.Locale

private val ButtonBlue = Color(0xFF1769E8)
private val Blue: Color
    @Composable get() = MaterialTheme.colorScheme.primary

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
    onSubmit: (type: String, date: String, description: String, subtype: String?, requestedTime: String?, endDate: String?) -> Unit
) {
    val context = LocalContext.current
    val live = com.prodigit.bodhiattendance.ui.live.liveUiState()
    val ink = MaterialTheme.colorScheme.onSurface
    val muted = MaterialTheme.colorScheme.onSurfaceVariant

    var selectedType by remember { mutableStateOf(initialType) }
    var leaveSubtype by remember { mutableStateOf("FULL_DAY") } // "FULL_DAY", "FIRST_HALF", "SECOND_HALF"
    var requestDate by remember { mutableStateOf(LocalDate.now().toString()) }
    var endDate by remember { mutableStateOf(LocalDate.now().toString()) }
    var reason by remember { mutableStateOf("") }
    var location by remember { mutableStateOf("") }
    var dutyStartTime by remember { mutableStateOf("09:00") }
    var dutyEndTime by remember { mutableStateOf("17:00") }

    val timePattern = remember { Regex("^([01]\\d|2[0-3]):[0-5]\\d$") }
    val datePattern = remember { Regex("^\\d{4}-\\d{2}-\\d{2}$") }
    val showMultiDayRange = selectedType == "LEAVE" && leaveSubtype == "FULL_DAY"
    val validDateRange = !showMultiDayRange ||
        (datePattern.matches(endDate.trim()) && endDate.trim() >= requestDate.trim())
    val dayCount = remember(requestDate, endDate, showMultiDayRange) {
        if (!showMultiDayRange) 1L
        else runCatching {
            val start = LocalDate.parse(requestDate.trim())
            val end = LocalDate.parse(endDate.trim())
            if (end.isBefore(start)) 0L else java.time.temporal.ChronoUnit.DAYS.between(start, end) + 1L
        }.getOrDefault(0L)
    }
    val validOnDutyTime = selectedType != "ON_DUTY" ||
        (timePattern.matches(dutyStartTime.trim()) &&
            timePattern.matches(dutyEndTime.trim()) &&
            dutyStartTime.trim() < dutyEndTime.trim())
    val canSubmit = reason.trim().length >= 5 &&
        datePattern.matches(requestDate.trim()) &&
        validDateRange &&
        validOnDutyTime &&
        !live.submitting

    val displayFormatter = remember { DateTimeFormatter.ofPattern("dd MMM yyyy", Locale.ENGLISH) }
    fun formatDisplayDate(isoDate: String): String =
        runCatching { LocalDate.parse(isoDate.trim()).format(displayFormatter) }
            .getOrDefault(isoDate.trim())

    fun openDatePicker(
        currentValue: String,
        minIsoDate: String? = null,
        onPicked: (String) -> Unit
    ) {
        val cal = Calendar.getInstance()
        runCatching {
            val parsed = LocalDate.parse(currentValue.trim())
            cal.set(parsed.year, parsed.monthValue - 1, parsed.dayOfMonth)
        }
        val dialog = DatePickerDialog(
            context,
            { _, year, month, day ->
                onPicked("%04d-%02d-%02d".format(Locale.US, year, month + 1, day))
            },
            cal.get(Calendar.YEAR),
            cal.get(Calendar.MONTH),
            cal.get(Calendar.DAY_OF_MONTH)
        )
        if (!minIsoDate.isNullOrBlank()) {
            runCatching {
                val minLocal = LocalDate.parse(minIsoDate.trim())
                val minCal = Calendar.getInstance().apply {
                    set(minLocal.year, minLocal.monthValue - 1, minLocal.dayOfMonth, 0, 0, 0)
                    set(Calendar.MILLISECOND, 0)
                }
                dialog.datePicker.minDate = minCal.timeInMillis
            }
        }
        dialog.show()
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
                val chipColors = FilterChipDefaults.filterChipColors(
                    containerColor = MaterialTheme.colorScheme.surface,
                    labelColor = muted,
                    iconColor = muted,
                    selectedContainerColor = MaterialTheme.colorScheme.primaryContainer,
                    selectedLabelColor = MaterialTheme.colorScheme.onPrimaryContainer,
                    selectedLeadingIconColor = MaterialTheme.colorScheme.onPrimaryContainer
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    FilterChip(
                        selected = selectedType == "LEAVE",
                        onClick = { selectedType = "LEAVE" },
                        label = { Text("Leave", maxLines = 1) },
                        leadingIcon = { Icon(Icons.Outlined.EventBusy, contentDescription = null, modifier = Modifier.size(16.dp)) },
                        colors = chipColors,
                        modifier = Modifier.weight(1f)
                    )
                    FilterChip(
                        selected = selectedType == "ON_DUTY",
                        onClick = { selectedType = "ON_DUTY" },
                        label = { Text("On Duty", maxLines = 1) },
                        leadingIcon = { Icon(Icons.Outlined.BusinessCenter, contentDescription = null, modifier = Modifier.size(16.dp)) },
                        colors = chipColors,
                        modifier = Modifier.weight(1f)
                    )
                    FilterChip(
                        selected = selectedType == "WORK_FROM_HOME",
                        onClick = { selectedType = "WORK_FROM_HOME" },
                        label = { Text("WFH", maxLines = 1) },
                        leadingIcon = { Icon(Icons.Outlined.HomeWork, contentDescription = null, modifier = Modifier.size(16.dp)) },
                        colors = chipColors,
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
                val fieldColors = OutlinedTextFieldDefaults.colors(
                    focusedContainerColor = MaterialTheme.colorScheme.surface,
                    unfocusedContainerColor = MaterialTheme.colorScheme.surface,
                    focusedTextColor = ink,
                    unfocusedTextColor = ink,
                    focusedBorderColor = MaterialTheme.colorScheme.primary,
                    unfocusedBorderColor = MaterialTheme.colorScheme.outlineVariant
                )
                val subChipColors = FilterChipDefaults.filterChipColors(
                    containerColor = MaterialTheme.colorScheme.surface,
                    labelColor = muted,
                    selectedContainerColor = MaterialTheme.colorScheme.primaryContainer,
                    selectedLabelColor = MaterialTheme.colorScheme.onPrimaryContainer
                )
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
                            colors = subChipColors,
                            modifier = Modifier.weight(1f)
                        )
                        FilterChip(
                            selected = leaveSubtype == "FIRST_HALF",
                            onClick = { leaveSubtype = "FIRST_HALF" },
                            label = { Text("1st Half", maxLines = 1) },
                            colors = subChipColors,
                            modifier = Modifier.weight(1f)
                        )
                        FilterChip(
                            selected = leaveSubtype == "SECOND_HALF",
                            onClick = { leaveSubtype = "SECOND_HALF" },
                            label = { Text("2nd Half", maxLines = 1) },
                            colors = subChipColors,
                            modifier = Modifier.weight(1f)
                        )
                    }
                }

                // Request Date / From Date & To Date (multi-day allowed for Full Day Leave)
                if (showMultiDayRange) {
                    Column(
                        modifier = Modifier.fillMaxWidth(),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        DateSelectorField(
                            label = "From Date",
                            displayValue = formatDisplayDate(requestDate),
                            isError = !datePattern.matches(requestDate.trim()),
                            onClick = {
                                openDatePicker(requestDate) { picked ->
                                    requestDate = picked
                                    if (picked > endDate.trim()) endDate = picked
                                }
                            }
                        )
                        DateSelectorField(
                            label = "To Date",
                            displayValue = formatDisplayDate(endDate),
                            isError = !validDateRange,
                            onClick = {
                                openDatePicker(
                                    currentValue = endDate,
                                    minIsoDate = requestDate
                                ) { picked -> endDate = picked }
                            }
                        )
                    }
                    if (!validDateRange) {
                        Text(
                            text = "To Date must be on or after From Date.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.error
                        )
                    } else if (dayCount > 1L) {
                        Text(
                            text = "Total leave duration: $dayCount days (${formatDisplayDate(requestDate)} – ${formatDisplayDate(endDate)})",
                            style = MaterialTheme.typography.bodySmall,
                            fontWeight = FontWeight.Medium,
                            color = Blue
                        )
                    }
                } else {
                    DateSelectorField(
                        label = "Date",
                        displayValue = formatDisplayDate(requestDate),
                        isError = !datePattern.matches(requestDate.trim()),
                        onClick = {
                            openDatePicker(requestDate) { picked ->
                                requestDate = picked
                                endDate = picked
                            }
                        }
                    )
                }

                // Location & Time Window for On Duty
                if (selectedType == "ON_DUTY") {
                    OutlinedTextField(
                        value = location,
                        onValueChange = { location = it },
                        label = { Text("Duty Location / Client Site") },
                        modifier = Modifier.fillMaxWidth(),
                        singleLine = true,
                        colors = fieldColors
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
                            singleLine = true,
                            colors = fieldColors
                        )
                        OutlinedTextField(
                            value = dutyEndTime,
                            onValueChange = { dutyEndTime = it },
                            label = { Text("End (HH:mm)") },
                            modifier = Modifier.weight(1f),
                            singleLine = true,
                            colors = fieldColors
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
                    modifier = Modifier.fillMaxWidth(),
                    colors = fieldColors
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
                        val submittedEndDate = if (showMultiDayRange && endDate.trim() > requestDate.trim()) endDate.trim() else null

                        onSubmit(selectedType, requestDate.trim(), fullDescription, subtype, reqTime, submittedEndDate)
                    },
                    enabled = canSubmit,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(50.dp),
                    shape = RoundedCornerShape(12.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = ButtonBlue,
                        contentColor = Color.White
                    )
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

@Composable
private fun DateSelectorField(
    label: String,
    displayValue: String,
    isError: Boolean = false,
    onClick: () -> Unit
) {
    val borderColor = if (isError) {
        MaterialTheme.colorScheme.error
    } else {
        MaterialTheme.colorScheme.outline
    }
    OutlinedCard(
        onClick = onClick,
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(12.dp),
        colors = CardDefaults.outlinedCardColors(
            containerColor = MaterialTheme.colorScheme.surface
        ),
        border = BorderStroke(1.dp, borderColor)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(2.dp)
            ) {
                Text(
                    text = label,
                    style = MaterialTheme.typography.labelMedium,
                    color = if (isError) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = displayValue,
                    style = MaterialTheme.typography.bodyLarge,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Spacer(modifier = Modifier.width(12.dp))
            Icon(
                imageVector = Icons.Outlined.CalendarMonth,
                contentDescription = "Pick $label",
                tint = Blue,
                modifier = Modifier.size(22.dp)
            )
        }
    }
}

@androidx.compose.ui.tooling.preview.Preview(showBackground = true, widthDp = 360)
@Composable
private fun LeaveDateRangePreview() {
    com.prodigit.bodhiattendance.ui.theme.CRMAttendanceTheme {
        Card(
            shape = RoundedCornerShape(16.dp),
            colors = CardDefaults.cardColors(
                containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f)
            ),
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp)
        ) {
            Column(
                modifier = Modifier.padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                DateSelectorField(
                    label = "From Date",
                    displayValue = "05 Dec 2026",
                    onClick = {}
                )
                DateSelectorField(
                    label = "To Date",
                    displayValue = "08 Dec 2026",
                    onClick = {}
                )
                Text(
                    text = "Total leave duration: 4 days (05 Dec 2026 – 08 Dec 2026)",
                    style = MaterialTheme.typography.bodySmall,
                    fontWeight = FontWeight.Medium,
                    color = Blue
                )
            }
        }
    }
}
