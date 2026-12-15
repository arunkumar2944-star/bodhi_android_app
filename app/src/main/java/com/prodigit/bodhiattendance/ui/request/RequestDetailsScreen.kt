
package com.prodigit.bodhiattendance.ui.requests

import androidx.compose.material3.MaterialTheme

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.prodigit.bodhiattendance.ui.theme.isBodhiDarkTheme

private val DetailBackground: Color
    @Composable get() = MaterialTheme.colorScheme.background
private val DetailText: Color
    @Composable get() = MaterialTheme.colorScheme.onSurface
private val DetailMuted: Color
    @Composable get() = MaterialTheme.colorScheme.onSurfaceVariant
private val DetailBorder: Color
    @Composable get() = MaterialTheme.colorScheme.outlineVariant
private val DetailBlue: Color
    @Composable get() = MaterialTheme.colorScheme.primary
private val DetailDanger: Color
    @Composable get() = if (isBodhiDarkTheme) Color(0xFFFB7185) else Color(0xFFD64154)

private fun formatSubtypeLabel(subtype: String?): String? {
    if (subtype.isNullOrBlank()) return null
    return when (subtype) {
        "MISSED_CHECK_IN" -> "Missed Check-In"
        "MISSED_CHECK_OUT" -> "Missed Check-Out"
        "MISSED_BREAK_START" -> "Missed Break Start"
        "MISSED_BREAK_END" -> "Missed Break End"
        "INCORRECT_STATUS" -> "Incorrect Attendance Status"
        "LATE_ARRIVAL" -> "Late Arrival"
        "EARLY_LEAVE" -> "Early Departure"
        "FULL_DAY" -> "Full Day"
        "FIRST_HALF" -> "First Half"
        "SECOND_HALF" -> "Second Half"
        else -> subtype.replace('_', ' ')
    }
}

@Composable
fun RequestDetailsScreen(
    request: BodhiRequest?,
    onBack: () -> Unit,
    onCancelRequest: ((String) -> Unit)? = null,
    cancelling: Boolean = false,
    modifier: Modifier = Modifier
) {
    var showCancelDialog by remember { mutableStateOf(false) }
    Column(
        modifier = modifier
            .fillMaxSize()
            .background(DetailBackground)
    ) {
        RequestChildHeader(
            title = "Request Details",
            subtitle = "Request information and review",
            onBack = onBack
        )

        if (request == null) {
            Box(
                modifier = Modifier.fillMaxSize(),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    "Request not found",
                    color = DetailMuted
                )
            }
            return@Column
        }

        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {



            // ============================================
            // REQUEST STATUS CARD
            // ============================================

            Card(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(20.dp),
                colors = CardDefaults.cardColors(
                    containerColor = MaterialTheme.colorScheme.surface
                ),
                border = BorderStroke(
                    1.dp,
                    DetailBorder
                )
            ) {
                Column(
                    modifier = Modifier.padding(20.dp),
                    verticalArrangement =
                        Arrangement.spacedBy(12.dp)
                ) {
                    Icon(
                        when (request.status) {
                            BodhiRequestStatus.APPROVED ->
                                Icons.Default.CheckCircle
                            BodhiRequestStatus.REJECTED ->
                                Icons.Default.Cancel
                            BodhiRequestStatus.PENDING ->
                                Icons.Default.PendingActions
                            BodhiRequestStatus.CANCELLED ->
                                Icons.Default.DoNotDisturbOn
                        },
                        contentDescription = null,
                        tint = when (request.status) {
                            BodhiRequestStatus.APPROVED ->
                                if (isBodhiDarkTheme) Color(0xFF34D399) else Color(0xFF16865C)
                            BodhiRequestStatus.REJECTED ->
                                if (isBodhiDarkTheme) Color(0xFFFB7185) else Color(0xFFD64154)
                            BodhiRequestStatus.PENDING ->
                                if (isBodhiDarkTheme) Color(0xFFFBBF24) else Color(0xFFC3831F)
                            BodhiRequestStatus.CANCELLED ->
                                if (isBodhiDarkTheme) Color(0xFF94A3B8) else Color(0xFF64748B)
                        },
                        modifier = Modifier.size(40.dp)
                    )

                    Text(
                        request.type.label,
                        color = DetailText,
                        fontSize = 19.sp,
                        fontWeight = FontWeight.Bold
                    )

                    Text(
                        "Request ID: ${request.id}",
                        color = DetailMuted,
                        fontSize = 12.sp
                    )

                    RequestStatusBadge(request.status)
                }
            }

            // ============================================
            // DETAILS CARD
            // ============================================

            DetailSectionCard(
                title = "Request Information"
            ) {
                DetailRow(
                    "Request Type",
                    request.type.label
                )

                DetailRow(
                    "Attendance / Permission Date",
                    request.requestDate
                )

                formatSubtypeLabel(request.subtype)?.let { subLabel ->
                    DetailRow(
                        "Category / Subtype",
                        subLabel
                    )
                }

                request.requestedTime?.takeIf { it.isNotBlank() }?.let { reqTime ->
                    DetailRow(
                        if (request.type == BodhiRequestType.ON_DUTY) "Time Window" else "Proposed Event Time",
                        "$reqTime IST"
                    )
                }

                if (request.durationMinutes != null) {
                    DetailRow(
                        "Duration",
                        "${request.durationMinutes} minutes"
                    )
                }

                HorizontalDivider(color = DetailBorder)

                Text(
                    "Request Description",
                    fontWeight = FontWeight.Bold,
                    color = DetailText,
                    fontSize = 13.sp
                )

                Text(
                    request.description,
                    color = DetailMuted,
                    fontSize = 13.sp,
                    lineHeight = 20.sp
                )
            }

            // ============================================
            // MANAGEMENT REVIEW
            // ============================================

            DetailSectionCard(
                title = "CRM Review"
            ) {

                DetailRow(
                    "Current Status",
                    request.status.label
                )

                if (request.status ==
                    BodhiRequestStatus.PENDING
                ) {
                    Text(
                        "Awaiting management review.",
                        color = DetailMuted,
                        fontSize = 13.sp
                    )
                } else if (request.status ==
                    BodhiRequestStatus.CANCELLED
                ) {
                    Text(
                        "You cancelled this request before review.",
                        color = DetailMuted,
                        fontSize = 13.sp
                    )
                } else {
                    DetailRow(
                        "Reviewed By",
                        request.reviewedBy
                            ?: "Not available"
                    )

                    DetailRow(
                        "Reviewed On",
                        request.reviewedAt
                            ?: "Not available"
                    )

                    Text(
                        "Reviewer Remarks",
                        fontWeight = FontWeight.Bold,
                        color = DetailText,
                        fontSize = 13.sp
                    )

                    Text(
                        request.reviewRemarks
                            ?: "No remarks provided.",
                        color = DetailMuted,
                        fontSize = 13.sp
                    )
                }
            }

            if (RequestCancellationPolicy.canCancel(request.status) && onCancelRequest != null) {
                OutlinedButton(
                    onClick = { showCancelDialog = true },
                    enabled = !cancelling,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(48.dp),
                    shape = RoundedCornerShape(12.dp),
                    border = BorderStroke(1.dp, DetailDanger),
                    colors = ButtonDefaults.outlinedButtonColors(contentColor = DetailDanger)
                ) {
                    Icon(
                        Icons.Default.Cancel,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(Modifier.width(8.dp))
                    Text(
                        text = if (cancelling) "Cancelling…" else "Cancel Request",
                        fontWeight = FontWeight.Bold,
                        fontSize = 14.sp
                    )
                }
            }

            // ============================================
            // INFO NOTE
            // ============================================

            Surface(
                color = MaterialTheme.colorScheme.surfaceVariant,
                shape = RoundedCornerShape(14.dp)
            ) {
                Row(
                    modifier = Modifier.padding(14.dp),
                    horizontalArrangement =
                        Arrangement.spacedBy(10.dp)
                ) {
                    Icon(
                        Icons.Default.Info,
                        contentDescription = null,
                        tint = DetailBlue
                    )

                    Text(
                        "Attendance corrections and decisions " +
                                "are controlled by the CRM. " +
                                "This screen is read-only.",
                        color = DetailText,
                        fontSize = 12.sp,
                        lineHeight = 18.sp
                    )
                }
            }
        }
    }

    if (
        showCancelDialog &&
        request != null &&
        RequestCancellationPolicy.canCancel(request.status) &&
        onCancelRequest != null
    ) {
        AlertDialog(
            onDismissRequest = { showCancelDialog = false },
            title = { Text("Cancel Request?") },
            text = { Text("Are you sure you want to cancel this pending ${request.type.label.lowercase()} for ${request.requestDate}?") },
            confirmButton = {
                TextButton(
                    onClick = {
                        showCancelDialog = false
                        if (RequestCancellationPolicy.canCancel(request.status)) {
                            onCancelRequest(request.id)
                        }
                    },
                    colors = ButtonDefaults.textButtonColors(contentColor = DetailDanger)
                ) {
                    Text("Yes, Cancel", fontWeight = FontWeight.Bold)
                }
            },
            dismissButton = {
                TextButton(onClick = { showCancelDialog = false }) {
                    Text("Keep Request")
                }
            }
        )
    }
}

@Composable
private fun DetailSectionCard(
    title: String,
    content: @Composable ColumnScope.() -> Unit
) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surface
        ),
        shape = RoundedCornerShape(18.dp),
        border = BorderStroke(
            1.dp,
            DetailBorder
        )
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement =
                Arrangement.spacedBy(12.dp)
        ) {
            Text(
                title,
                color = DetailText,
                fontSize = 15.sp,
                fontWeight = FontWeight.Bold
            )

            HorizontalDivider(color = DetailBorder)

            content()
        }
    }
}

@Composable
private fun DetailRow(
    label: String,
    value: String
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement =
            Arrangement.SpaceBetween,
        verticalAlignment = Alignment.Top
    ) {
        Text(
            label,
            color = DetailMuted,
            fontSize = 12.sp,
            modifier = Modifier.weight(1f)
        )

        Spacer(Modifier.width(12.dp))

        Text(
            value,
            color = DetailText,
            fontSize = 12.sp,
            fontWeight = FontWeight.SemiBold,
            modifier = Modifier.weight(1f)
        )
    }
}
