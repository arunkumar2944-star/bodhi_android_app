package com.prodigit.bodhiattendance.ui.requests

import androidx.compose.material3.MaterialTheme

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AccessTime
import androidx.compose.material.icons.outlined.Assignment
import androidx.compose.material.icons.outlined.BusinessCenter
import androidx.compose.material.icons.outlined.Cancel
import androidx.compose.material.icons.outlined.ChevronRight
import androidx.compose.material.icons.outlined.DateRange
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material.icons.outlined.DoneAll
import androidx.compose.material.icons.outlined.EventBusy
import androidx.compose.material.icons.outlined.FactCheck
import androidx.compose.material.icons.outlined.Home
import androidx.compose.material.icons.outlined.HomeWork
import androidx.compose.material.icons.outlined.HourglassTop
import androidx.compose.material.icons.outlined.ReportProblem
import androidx.compose.material.icons.outlined.Shield
import androidx.compose.material.icons.outlined.SyncProblem
import androidx.compose.material.icons.outlined.Work

import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue

import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.prodigit.bodhiattendance.ui.theme.isBodhiDarkTheme


// ============================================================
// REQUEST TYPE
// ============================================================

enum class EmployeeRequestType {

    REGULARIZATION,

    PERMISSION,

    ATTENDANCE_ISSUE,

    LEAVE,

    ON_DUTY,

    WORK_FROM_HOME
}


// ============================================================
// REQUEST STATUS
// ============================================================

enum class EmployeeRequestStatus {

    PENDING,

    APPROVED,

    REJECTED,

    CANCELLED
}


// ============================================================
// REQUEST ITEM
// ============================================================

data class EmployeeRequestItem(

    val id: String,

    val type: EmployeeRequestType,

    val title: String,

    val date: String,

    val description: String,

    val status: EmployeeRequestStatus
)


// ============================================================
// REQUEST SCREEN
//
// BODY ONLY
//
// MainAppLayout owns:
//
// - App background
// - Global header
// - Scaffold
// - Bottom navigation
// ============================================================

@Composable
fun RequestScreen(

    modifier: Modifier = Modifier,

    onRegularizationClick: () -> Unit = {},

    onPermissionClick: () -> Unit = {},

    onAttendanceIssueClick: () -> Unit = {},

    onApplyLeaveOnDutyWfhClick: () -> Unit = {},

    onViewAllRequestsClick: () -> Unit = {},

    onRequestClick: (EmployeeRequestItem) -> Unit = {},

    onCancelRequest: ((EmployeeRequestItem) -> Unit)? = null,

    cancelling: Boolean = false

) {

    val live = com.prodigit.bodhiattendance.ui.live.liveUiState()
    if (live.requests == null) {
        com.prodigit.bodhiattendance.ui.live.DataUnavailable("Requests", live.errors["requests"] ?: live.errors["all"], live.loading)
        return
    }
    var requestToCancel by remember { mutableStateOf<EmployeeRequestItem?>(null) }
    val cancelDangerColor = if (isBodhiDarkTheme) Color(0xFFFB7185) else Color(0xFFD64154)
    val requests = live.requests.mapNotNull { item ->
        val type = EmployeeRequestType.entries.firstOrNull { it.name == item.type } ?: return@mapNotNull null
        val status = EmployeeRequestStatus.entries.firstOrNull { it.name == item.status } ?: return@mapNotNull null
        val prettyTitle = when (type) {
            EmployeeRequestType.REGULARIZATION -> "Attendance Regularization"
            EmployeeRequestType.PERMISSION -> "Permission / Short-Time"
            EmployeeRequestType.ATTENDANCE_ISSUE -> "Attendance Issue"
            EmployeeRequestType.LEAVE -> "Leave Request"
            EmployeeRequestType.ON_DUTY -> "On Duty Request"
            EmployeeRequestType.WORK_FROM_HOME -> "Work From Home"
        }
        val formattedDate = if (!item.endDate.isNullOrBlank() && item.endDate != item.requestDate) {
            "${com.prodigit.bodhiattendance.ui.live.displayDate(item.requestDate)} → ${com.prodigit.bodhiattendance.ui.live.displayDate(item.endDate)}"
        } else {
            com.prodigit.bodhiattendance.ui.live.displayDate(item.requestDate)
        }
        EmployeeRequestItem(item.id, type, prettyTitle, formattedDate, item.description, status)
    }

    val pendingCount =
        requests.count {
            it.status == EmployeeRequestStatus.PENDING
        }


    val approvedCount =
        requests.count {
            it.status == EmployeeRequestStatus.APPROVED
        }


    val rejectedCount =
        requests.count {
            it.status == EmployeeRequestStatus.REJECTED
        }


    LazyColumn(

        modifier =
            modifier.fillMaxSize(),

        contentPadding =
            PaddingValues(
                start = 16.dp,
                end = 16.dp,
                top = 14.dp,
                bottom = 30.dp
            ),

        verticalArrangement =
            Arrangement.spacedBy(
                15.dp
            )

    ) {


        // ====================================================
        // PAGE HEADER
        // ====================================================

        item {

            RequestHeader()
        }


        // ====================================================
        // HERO CARD
        // ====================================================

        item {

            RequestHeroCard(

                total =
                    requests.size,

                pending =
                    pendingCount
            )
        }


        // ====================================================
        // NEW REQUEST HEADER
        // ====================================================

        item {

            SectionHeader(

                title =
                    "New Request",

                subtitle =
                    "Select the type of attendance request"
            )
        }


        // ====================================================
        // LEAVE / ON DUTY / WORK FROM HOME (UNIFIED)
        // ====================================================

        item {

            PremiumRequestCard(

                icon =
                    Icons.Outlined.DateRange,

                title =
                    "Leave / On Duty / WFH",

                subtitle =
                    "Apply for leave, on-duty visit, or work from home",

                supportingText =
                    "Leave • On Duty • Work From Home",

                accent =
                    if (isBodhiDarkTheme) Color(0xFF60A5FA) else Color(0xFF1E88E5),

                lightAccent =
                    MaterialTheme.colorScheme.surfaceVariant,

                onClick =
                    onApplyLeaveOnDutyWfhClick
            )
        }


        // ====================================================
        // REGULARIZATION
        // ====================================================

        item {

            PremiumRequestCard(

                icon =
                    Icons.Outlined.FactCheck,

                title =
                    "Attendance Regularization",

                subtitle =
                    "Correct missed or incorrect attendance",

                supportingText =
                    "Check-in • Check-out • Break • Attendance status",

                accent =
                    if (isBodhiDarkTheme) Color(0xFF7AA7FF) else Color(
                        0xFF156FE8
                    ),

                lightAccent =
                    MaterialTheme.colorScheme.surfaceVariant,

                onClick =
                    onRegularizationClick
            )
        }


        // ====================================================
        // PERMISSION
        // ====================================================

        item {

            PremiumRequestCard(

                icon =
                    Icons.Outlined.AccessTime,

                title =
                    "Permission / Short-Time",

                subtitle =
                    "Late arrival or early departure",

                supportingText =
                    "30 • 45 • 60 minutes only",

                accent =
                    if (isBodhiDarkTheme) Color(0xFFFBBF24) else Color(
                        0xFFF09318
                    ),

                lightAccent =
                    MaterialTheme.colorScheme.surfaceVariant,

                onClick =
                    onPermissionClick
            )
        }


        // ====================================================
        // ATTENDANCE ISSUE
        // ====================================================

        item {

            PremiumRequestCard(

                icon =
                    Icons.Outlined.SyncProblem,

                title =
                    "Report Attendance Issue",

                subtitle =
                    "Report automatic attendance problems",

                supportingText =
                    "GPS • BLE • Sync • Device • Recording",

                accent =
                    if (isBodhiDarkTheme) Color(0xFF34D399) else Color(
                        0xFF0A9F5A
                    ),

                lightAccent =
                    MaterialTheme.colorScheme.surfaceVariant,

                onClick =
                    onAttendanceIssueClick
            )
        }


        // ====================================================
        // MY REQUESTS HEADER
        // ====================================================

        item {

            Row(

                modifier =
                    Modifier.fillMaxWidth(),

                verticalAlignment =
                    Alignment.CenterVertically

            ) {

                Column(

                    modifier =
                        Modifier.weight(
                            1f
                        )

                ) {

                    Text(

                        text =
                            "My Requests",

                        color =
                            MaterialTheme.colorScheme.onSurface,

                        fontSize =
                            18.sp,

                        fontWeight =
                            FontWeight.Bold
                    )


                    Text(

                        text =
                            "Track request progress and decisions",

                        color =
                            MaterialTheme.colorScheme.onSurfaceVariant,

                        fontSize =
                            11.sp
                    )
                }


                Surface(

                    modifier =
                        Modifier.clickable {

                            onViewAllRequestsClick()
                        },

                    shape =
                        RoundedCornerShape(
                            50
                        ),

                    color =
                        MaterialTheme.colorScheme.surfaceVariant

                ) {

                    Row(

                        modifier =
                            Modifier.padding(
                                horizontal = 11.dp,
                                vertical = 7.dp
                            ),

                        verticalAlignment =
                            Alignment.CenterVertically

                    ) {

                        Text(

                            text =
                                "View All",

                            color =
                                MaterialTheme.colorScheme.primary,

                            fontSize =
                                11.sp,

                            fontWeight =
                                FontWeight.SemiBold
                        )


                        Spacer(
                            modifier =
                                Modifier.width(
                                    2.dp
                                )
                        )


                        Icon(

                            imageVector =
                                Icons.Outlined.ChevronRight,

                            contentDescription =
                                null,

                            modifier =
                                Modifier.size(
                                    16.dp
                                ),

                            tint =
                                MaterialTheme.colorScheme.primary
                        )
                    }
                }
            }
        }


        // ====================================================
        // STATUS ANALYTICS
        // ====================================================

        item {

            RequestAnalyticsCard(

                pending =
                    pendingCount,

                approved =
                    approvedCount,

                rejected =
                    rejectedCount
            )
        }


        // ====================================================
        // RECENT REQUESTS
        // ====================================================

        item {

            SectionHeader(

                title =
                    "Recent Activity",

                subtitle =
                    "Latest attendance requests and decisions"
            )
        }


        requests.forEach { request ->

            item(key = request.id) {

                ModernRecentRequestCard(

                    request =
                        request,

                    onClick = {

                        onRequestClick(
                            request
                        )
                    },

                    onCancelClick = if (
                        RequestCancellationPolicy.canCancel(request.status) &&
                        onCancelRequest != null
                    ) {
                        { requestToCancel = request }
                    } else {
                        null
                    },

                    cancelling = cancelling
                )
            }
        }


        item {

            Spacer(
                modifier =
                    Modifier.height(
                        8.dp
                    )
            )
        }
    }

    val activeCancelTarget = requestToCancel
        ?.let { target -> requests.firstOrNull { it.id == target.id } }
        ?.takeIf { RequestCancellationPolicy.canCancel(it.status) }

    if (activeCancelTarget != null && onCancelRequest != null) {
        AlertDialog(
            onDismissRequest = { requestToCancel = null },
            title = { Text("Cancel Request?") },
            text = {
                Text(
                    "Are you sure you want to cancel this pending ${activeCancelTarget.title.lowercase()} for ${activeCancelTarget.date}?"
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        requestToCancel = null
                        onCancelRequest(activeCancelTarget)
                    },
                    colors = ButtonDefaults.textButtonColors(contentColor = cancelDangerColor)
                ) {
                    Text("Yes, Cancel", fontWeight = FontWeight.Bold)
                }
            },
            dismissButton = {
                TextButton(onClick = { requestToCancel = null }) {
                    Text("Keep Request")
                }
            }
        )
    }
}


// ============================================================
// HEADER
// ============================================================

@Composable
private fun RequestHeader() {

    Column {

        Text(

            text =
                "Requests",

            color =
                MaterialTheme.colorScheme.onSurface,

            fontSize =
                26.sp,

            fontWeight =
                FontWeight.Bold
        )


        Spacer(
            modifier =
                Modifier.height(
                    2.dp
                )
        )


        Text(

            text =
                "Manage attendance corrections and exceptions",

            color =
                MaterialTheme.colorScheme.onSurfaceVariant,

            fontSize =
                14.sp
        )
    }
}


// ============================================================
// HERO CARD
// ============================================================

@Composable
private fun RequestHeroCard(

    total: Int,

    pending: Int

) {

    Card(

        modifier =
            Modifier.fillMaxWidth(),

        shape =
            RoundedCornerShape(
                24.dp
            ),

        colors =
            CardDefaults.cardColors(

                containerColor = MaterialTheme.colorScheme.surface
            ),

        border =
            BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),

        elevation =
            CardDefaults.cardElevation(
                defaultElevation = 2.dp
            )

    ) {

        Column(

            modifier =
                Modifier
                    .fillMaxWidth()
                    .padding(
                        18.dp
                    )

        ) {


            // =================================================
            // HEADER
            // =================================================

            Row(

                modifier =
                    Modifier.fillMaxWidth(),

                verticalAlignment =
                    Alignment.CenterVertically

            ) {

                Surface(

                    modifier =
                        Modifier.size(
                            48.dp
                        ),

                    shape =
                        RoundedCornerShape(
                            15.dp
                        ),

                    color =
                        MaterialTheme.colorScheme.primary.copy(alpha = if (isBodhiDarkTheme) 0.18f else 0.12f)

                ) {

                    Box(

                        contentAlignment =
                            Alignment.Center

                    ) {

                        Icon(

                            imageVector =
                                Icons.Outlined.Assignment,

                            contentDescription =
                                null,

                            modifier =
                                Modifier.size(
                                    25.dp
                                ),

                            tint =
                                MaterialTheme.colorScheme.primary
                        )
                    }
                }


                Spacer(

                    modifier =
                        Modifier.width(
                            12.dp
                        )
                )


                Column(

                    modifier =
                        Modifier.weight(
                            1f
                        )

                ) {

                    Text(

                        text =
                            "Employee Request Centre",

                        color = MaterialTheme.colorScheme.onSurface,

                        fontSize =
                            16.sp,

                        fontWeight =
                            FontWeight.Bold
                    )


                    Spacer(

                        modifier =
                            Modifier.height(
                                2.dp
                            )
                    )


                    Text(

                        text =
                            "Attendance-related requests only",

                        color = MaterialTheme.colorScheme.onSurfaceVariant,

                        fontSize =
                            11.sp
                    )
                }


                val reviewedTone = if (isBodhiDarkTheme) Color(0xFF34D399) else Color(0xFF087B38)
                Surface(

                    shape =
                        RoundedCornerShape(
                            50
                        ),

                    color =
                        reviewedTone.copy(alpha = if (isBodhiDarkTheme) 0.18f else 0.12f)

                ) {

                    Row(

                        modifier =
                            Modifier.padding(
                                horizontal = 10.dp,
                                vertical = 7.dp
                            ),

                        verticalAlignment =
                            Alignment.CenterVertically

                    ) {

                        Icon(

                            imageVector =
                                Icons.Outlined.Shield,

                            contentDescription =
                                null,

                            modifier =
                                Modifier.size(
                                    14.dp
                                ),

                            tint =
                                reviewedTone
                        )


                        Spacer(

                            modifier =
                                Modifier.width(
                                    5.dp
                                )
                        )


                        Text(

                            text =
                                "CRM Reviewed",

                            color =
                                reviewedTone,

                            fontSize =
                                9.sp,

                            fontWeight =
                                FontWeight.SemiBold
                        )
                    }
                }
            }


            Spacer(

                modifier =
                    Modifier.height(
                        16.dp
                    )
            )


            // =================================================
            // DESCRIPTION
            // =================================================

            Text(

                text =
                    "Submit attendance corrections, short-time permission and attendance issues.",

                color = MaterialTheme.colorScheme.onSurfaceVariant,

                fontSize =
                    11.sp
            )


            Spacer(

                modifier =
                    Modifier.height(
                        14.dp
                    )
            )


            // =================================================
            // METRICS
            // =================================================

            Row(

                modifier =
                    Modifier.fillMaxWidth(),

                horizontalArrangement =
                    Arrangement.spacedBy(
                        10.dp
                    )

            ) {

                LightHeroMetric(

                    modifier =
                        Modifier.weight(
                            1f
                        ),

                    value =
                        total.toString(),

                    label =
                        "Total Requests",

                    accent =
                        MaterialTheme.colorScheme.primary,

                    background =
                        MaterialTheme.colorScheme.surfaceVariant
                )


                LightHeroMetric(

                    modifier =
                        Modifier.weight(
                            1f
                        ),

                    value =
                        pending.toString(),

                    label =
                        "Awaiting Decision",

                    accent =
                        if (isBodhiDarkTheme) Color(0xFFFBBF24) else Color(0xFFE68A12),

                    background =
                        MaterialTheme.colorScheme.surfaceVariant
                )
            }
        }
    }
}


// ============================================================
// HERO METRIC
// ============================================================

@Composable
private fun LightHeroMetric(

    modifier: Modifier,

    value: String,

    label: String,

    accent: Color,

    background: Color

) {

    Surface(

        modifier =
            modifier,

        shape =
            RoundedCornerShape(
                16.dp
            ),

        color =
            background,

        border =
            BorderStroke(
                1.dp,
                accent.copy(
                    alpha = 0.12f
                )
            )

    ) {

        Column(

            modifier =
                Modifier.padding(
                    12.dp
                )

        ) {

            Text(

                text =
                    value,

                color =
                    accent,

                fontSize =
                    21.sp,

                fontWeight =
                    FontWeight.Bold
            )


            Spacer(

                modifier =
                    Modifier.height(
                        2.dp
                    )
            )


            Text(

                text =
                    label,

                color = MaterialTheme.colorScheme.onSurfaceVariant,

                fontSize =
                    10.sp
            )
        }
    }
}

// ============================================================
// SECTION HEADER
// ============================================================

@Composable
private fun SectionHeader(

    title: String,

    subtitle: String

) {

    Column {

        Text(

            text =
                title,

            color =
                MaterialTheme.colorScheme.onSurface,

            fontSize =
                17.sp,

            fontWeight =
                FontWeight.Bold
        )


        Text(

            text =
                subtitle,

            color =
                MaterialTheme.colorScheme.onSurfaceVariant,

            fontSize =
                11.sp
        )
    }
}


// ============================================================
// PREMIUM REQUEST CARD
// ============================================================

@Composable
private fun PremiumRequestCard(

    icon: ImageVector,

    title: String,

    subtitle: String,

    supportingText: String,

    accent: Color,

    lightAccent: Color,

    onClick: () -> Unit

) {

    Card(

        modifier =
            Modifier
                .fillMaxWidth()
                .clickable {

                    onClick()
                },

        shape =
            RoundedCornerShape(
                21.dp
            ),

        colors =
            CardDefaults.cardColors(

                containerColor = MaterialTheme.colorScheme.surface.copy(
                        alpha =
                            0.96f
                    )
            ),

        border =
            BorderStroke(
                1.dp,
                MaterialTheme.colorScheme.outlineVariant
            ),

        elevation =
            CardDefaults.cardElevation(
                defaultElevation =
                    3.dp
            )

    ) {

        Row(

            modifier =
                Modifier
                    .fillMaxWidth()
                    .padding(
                        15.dp
                    ),

            verticalAlignment =
                Alignment.CenterVertically

        ) {


            // =================================================
            // ACCENT ICON
            // =================================================

            Surface(

                modifier =
                    Modifier.size(
                        52.dp
                    ),

                shape =
                    RoundedCornerShape(
                        16.dp
                    ),

                color = accent.copy(alpha = if (isBodhiDarkTheme) 0.16f else 0.11f)

            ) {

                Box(

                    contentAlignment =
                        Alignment.Center

                ) {

                    Icon(

                        imageVector =
                            icon,

                        contentDescription =
                            null,

                        modifier =
                            Modifier.size(
                                26.dp
                            ),

                        tint =
                            accent
                    )
                }
            }


            Spacer(
                modifier =
                    Modifier.width(
                        13.dp
                    )
            )


            // =================================================
            // CONTENT
            // =================================================

            Column(

                modifier =
                    Modifier.weight(
                        1f
                    )

            ) {

                Text(

                    text =
                        title,

                    color =
                        MaterialTheme.colorScheme.onSurface,

                    fontSize =
                        15.sp,

                    fontWeight =
                        FontWeight.Bold
                )


                Spacer(
                    modifier =
                        Modifier.height(
                            2.dp
                        )
                )


                Text(

                    text =
                        subtitle,

                    color =
                        MaterialTheme.colorScheme.onSurfaceVariant,

                    fontSize =
                        11.sp
                )


                Spacer(
                    modifier =
                        Modifier.height(
                            7.dp
                        )
                )


                Surface(

                    shape =
                        RoundedCornerShape(
                            50
                        ),

                    color = accent.copy(alpha = if (isBodhiDarkTheme) 0.16f else 0.11f)

                ) {

                    Text(

                        text =
                            supportingText,

                        modifier =
                            Modifier.padding(
                                horizontal = 9.dp,
                                vertical = 5.dp
                            ),

                        color =
                            accent,

                        fontSize =
                            9.sp,

                        fontWeight =
                            FontWeight.SemiBold
                    )
                }
            }


            Spacer(
                modifier =
                    Modifier.width(
                        8.dp
                    )
            )


            Surface(

                modifier =
                    Modifier.size(
                        34.dp
                    ),

                shape =
                    CircleShape,

                color =
                    accent.copy(alpha = if (isBodhiDarkTheme) 0.16f else 0.11f)

            ) {

                Box(

                    contentAlignment =
                        Alignment.Center

                ) {

                    Icon(

                        imageVector =
                            Icons.Outlined.ChevronRight,

                        contentDescription =
                            null,

                        tint =
                            accent
                    )
                }
            }
        }
    }
}


// ============================================================
// REQUEST ANALYTICS
// ============================================================

@Composable
private fun RequestAnalyticsCard(

    pending: Int,

    approved: Int,

    rejected: Int

) {

    Card(

        modifier =
            Modifier.fillMaxWidth(),

        shape =
            RoundedCornerShape(
                21.dp
            ),

        colors =
            CardDefaults.cardColors(

                containerColor = MaterialTheme.colorScheme.surface
            ),

        border =
            BorderStroke(
                1.dp,
                MaterialTheme.colorScheme.outlineVariant
            ),

        elevation =
            CardDefaults.cardElevation(
                defaultElevation =
                    2.dp
            )

    ) {

        Column(

            modifier =
                Modifier.padding(
                    14.dp
                )

        ) {

            Text(

                text =
                    "Request Status",

                color =
                    MaterialTheme.colorScheme.onSurface,

                fontSize =
                    13.sp,

                fontWeight =
                    FontWeight.SemiBold
            )


            Spacer(
                modifier =
                    Modifier.height(
                        12.dp
                    )
            )


            Row(

                modifier =
                    Modifier.fillMaxWidth(),

                horizontalArrangement =
                    Arrangement.spacedBy(
                        8.dp
                    )

            ) {

                val pendingTone = if (isBodhiDarkTheme) Color(0xFFFBBF24) else Color(0xFFE88E14)
                val approvedTone = if (isBodhiDarkTheme) Color(0xFF34D399) else Color(0xFF08954A)
                val rejectedTone = if (isBodhiDarkTheme) Color(0xFFFB7185) else Color(0xFFE43B4D)

                AnalyticsItem(

                    modifier =
                        Modifier.weight(
                            1f
                        ),

                    icon =
                        Icons.Outlined.HourglassTop,

                    label =
                        "Pending",

                    value =
                        pending,

                    accent =
                        pendingTone,

                    background =
                        pendingTone.copy(alpha = if (isBodhiDarkTheme) 0.15f else 0.10f)
                )


                AnalyticsItem(

                    modifier =
                        Modifier.weight(
                            1f
                        ),

                    icon =
                        Icons.Outlined.DoneAll,

                    label =
                        "Approved",

                    value =
                        approved,

                    accent =
                        approvedTone,

                    background =
                        approvedTone.copy(alpha = if (isBodhiDarkTheme) 0.15f else 0.10f)
                )


                AnalyticsItem(

                    modifier =
                        Modifier.weight(
                            1f
                        ),

                    icon =
                        Icons.Outlined.ReportProblem,

                    label =
                        "Rejected",

                    value =
                        rejected,

                    accent =
                        rejectedTone,

                    background =
                        rejectedTone.copy(alpha = if (isBodhiDarkTheme) 0.15f else 0.10f)
                )
            }
        }
    }
}


// ============================================================
// ANALYTICS ITEM
// ============================================================

@Composable
private fun AnalyticsItem(

    modifier: Modifier,

    icon: ImageVector,

    label: String,

    value: Int,

    accent: Color,

    background: Color

) {

    Surface(

        modifier =
            modifier,

        shape =
            RoundedCornerShape(
                16.dp
            ),

        color = background,

        border = BorderStroke(1.dp, accent.copy(alpha = 0.22f))
    ) {

        Column(

            modifier =
                Modifier.padding(
                    vertical = 12.dp,
                    horizontal = 8.dp
                ),

            horizontalAlignment =
                Alignment.CenterHorizontally

        ) {

            Icon(

                imageVector =
                    icon,

                contentDescription =
                    null,

                modifier =
                    Modifier.size(
                        19.dp
                    ),

                tint =
                    accent
            )


            Spacer(
                modifier =
                    Modifier.height(
                        5.dp
                    )
            )


            Text(

                text =
                    value.toString(),

                color =
                    accent,

                fontSize =
                    18.sp,

                fontWeight =
                    FontWeight.Bold
            )


            Text(

                text =
                    label,

                color = MaterialTheme.colorScheme.onSurfaceVariant,

                fontSize =
                    9.sp
            )
        }
    }
}


// ============================================================
// RECENT REQUEST CARD
// ============================================================

@Composable
private fun ModernRecentRequestCard(

    request: EmployeeRequestItem,

    onClick: () -> Unit,

    onCancelClick: (() -> Unit)? = null,

    cancelling: Boolean = false

) {

    val visual =
        requestVisual(
            request.type
        )
    val cancelDanger = if (isBodhiDarkTheme) Color(0xFFFB7185) else Color(0xFFD64154)


    Card(

        modifier =
            Modifier
                .fillMaxWidth()
                .clickable {

                    onClick()
                },

        shape =
            RoundedCornerShape(
                19.dp
            ),

        colors =
            CardDefaults.cardColors(

                containerColor = MaterialTheme.colorScheme.surface.copy(
                        alpha =
                            0.96f
                    )
            ),

        border =
            BorderStroke(
                1.dp,
                MaterialTheme.colorScheme.outlineVariant
            ),

        elevation =
            CardDefaults.cardElevation(
                defaultElevation =
                    2.dp
            )

    ) {

        Column {


            Row(

                modifier =
                    Modifier
                        .fillMaxWidth()
                        .padding(
                            14.dp
                        ),

                verticalAlignment =
                    Alignment.CenterVertically

            ) {


                Surface(

                    modifier =
                        Modifier.size(
                            43.dp
                        ),

                    shape =
                        RoundedCornerShape(
                            13.dp
                        ),

                    color =
                        visual.background

                ) {

                    Box(

                        contentAlignment =
                            Alignment.Center

                    ) {

                        Icon(

                            imageVector =
                                visual.icon,

                            contentDescription =
                                null,

                            modifier =
                                Modifier.size(
                                    21.dp
                                ),

                            tint =
                                visual.accent
                        )
                    }
                }


                Spacer(
                    modifier =
                        Modifier.width(
                            11.dp
                        )
                )


                Column(

                    modifier =
                        Modifier.weight(
                            1f
                        )

                ) {

                    Text(

                        text =
                            request.title,

                        color =
                            MaterialTheme.colorScheme.onSurface,

                        fontSize =
                            13.sp,

                        fontWeight =
                            FontWeight.Bold
                    )


                    Text(

                        text =
                            request.date,

                        color =
                            MaterialTheme.colorScheme.onSurfaceVariant,

                        fontSize =
                            10.sp
                    )


                    Spacer(
                        modifier =
                            Modifier.height(
                                4.dp
                            )
                    )


                    Text(

                        text =
                            request.description,

                        color =
                            MaterialTheme.colorScheme.onSurfaceVariant,

                        fontSize =
                            10.sp,

                        maxLines =
                            1
                    )
                }


                Spacer(
                    modifier =
                        Modifier.width(
                            6.dp
                        )
                )


                StatusChip(
                    status =
                        request.status
                )
            }


            HorizontalDivider(
                color =
                    MaterialTheme.colorScheme.outlineVariant
            )


            Row(

                modifier =
                    Modifier
                        .fillMaxWidth()
                        .padding(
                            horizontal = 14.dp,
                            vertical = 8.dp
                        ),

                verticalAlignment =
                    Alignment.CenterVertically

            ) {

                Icon(

                    imageVector =
                        Icons.Outlined.Description,

                    contentDescription =
                        null,

                    modifier =
                        Modifier.size(
                            14.dp
                        ),

                    tint =
                        MaterialTheme.colorScheme.onSurfaceVariant
                )


                Spacer(
                    modifier =
                        Modifier.width(
                            6.dp
                        )
                )


                Text(

                    text =
                        "View request details",

                    modifier =
                        Modifier.weight(
                            1f
                        ),

                    color =
                        MaterialTheme.colorScheme.onSurfaceVariant,

                    fontSize =
                        10.sp
                )


                Icon(

                    imageVector =
                        Icons.Outlined.ChevronRight,

                    contentDescription =
                        null,

                    modifier =
                        Modifier.size(
                            17.dp
                        ),

                    tint =
                        MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            if (RequestCancellationPolicy.canCancel(request.status) && onCancelClick != null) {
                OutlinedButton(
                    onClick = onCancelClick,
                    enabled = !cancelling,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = 14.dp, end = 14.dp, bottom = 12.dp)
                        .height(38.dp),
                    shape = RoundedCornerShape(10.dp),
                    border = BorderStroke(1.dp, cancelDanger),
                    colors = ButtonDefaults.outlinedButtonColors(contentColor = cancelDanger),
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp)
                ) {
                    Icon(
                        imageVector = Icons.Outlined.Cancel,
                        contentDescription = null,
                        modifier = Modifier.size(15.dp)
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = if (cancelling) "Cancelling…" else "Cancel Request",
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                }
            }
        }
    }
}


// ============================================================
// STATUS CHIP
// ============================================================

@Composable
private fun StatusChip(

    status: EmployeeRequestStatus

) {

    val dark = isBodhiDarkTheme
    val text: String
    val accent: Color

    when (
        status
    ) {

        EmployeeRequestStatus.PENDING -> {
            text = "Pending"
            accent = if (dark) Color(0xFFFBBF24) else Color(0xFFD9850E)
        }

        EmployeeRequestStatus.APPROVED -> {
            text = "Approved"
            accent = if (dark) Color(0xFF34D399) else Color(0xFF07893E)
        }

        EmployeeRequestStatus.REJECTED -> {
            text = "Rejected"
            accent = if (dark) Color(0xFFFB7185) else Color(0xFFE12F43)
        }

        EmployeeRequestStatus.CANCELLED -> {
            text = "Cancelled"
            accent = if (dark) Color(0xFF94A3B8) else Color(0xFF64748B)
        }
    }

    Surface(

        shape =
            RoundedCornerShape(
                50
            ),

        color = accent.copy(alpha = if (dark) 0.18f else 0.12f)
    ) {

        Text(

            text =
                text,

            modifier =
                Modifier.padding(
                    horizontal = 9.dp,
                    vertical = 5.dp
                ),

            color =
                accent,

            fontSize =
                9.sp,

            fontWeight =
                FontWeight.SemiBold
        )
    }
}


// ============================================================
// VISUAL MODEL
// ============================================================

private data class RequestVisual(

    val icon: ImageVector,

    val accent: Color,

    val background: Color
)


// ============================================================
// REQUEST VISUAL
// ============================================================

@Composable
private fun requestVisual(

    type: EmployeeRequestType

): RequestVisual {
    val dark = isBodhiDarkTheme
    val alpha = if (dark) 0.16f else 0.12f

    return when (
        type
    ) {

        EmployeeRequestType.REGULARIZATION -> {
            val c = if (dark) Color(0xFF7AA7FF) else Color(0xFF156FE8)
            RequestVisual(Icons.Outlined.FactCheck, c, c.copy(alpha = alpha))
        }

        EmployeeRequestType.PERMISSION -> {
            val c = if (dark) Color(0xFFFBBF24) else Color(0xFFF09318)
            RequestVisual(Icons.Outlined.AccessTime, c, c.copy(alpha = alpha))
        }

        EmployeeRequestType.ATTENDANCE_ISSUE -> {
            val c = if (dark) Color(0xFF34D399) else Color(0xFF0A9F5A)
            RequestVisual(Icons.Outlined.SyncProblem, c, c.copy(alpha = alpha))
        }

        EmployeeRequestType.LEAVE -> {
            val c = if (dark) Color(0xFFFB7185) else Color(0xFFE53935)
            RequestVisual(Icons.Outlined.DateRange, c, c.copy(alpha = alpha))
        }

        EmployeeRequestType.ON_DUTY -> {
            val c = if (dark) Color(0xFF60A5FA) else Color(0xFF1E88E5)
            RequestVisual(Icons.Outlined.Work, c, c.copy(alpha = alpha))
        }

        EmployeeRequestType.WORK_FROM_HOME -> {
            val c = if (dark) Color(0xFFC084FC) else Color(0xFF8E24AA)
            RequestVisual(Icons.Outlined.Home, c, c.copy(alpha = alpha))
        }
    }
}