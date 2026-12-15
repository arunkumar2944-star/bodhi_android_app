package com.prodigit.bodhiattendance.ui.requests

/**
 * Employees can cancel any submitted request only while it is still PENDING review.
 * Once a request is APPROVED, REJECTED, or already CANCELLED, cancellation is disallowed.
 */
object RequestCancellationPolicy {

    fun canCancel(status: String?): Boolean =
        status?.trim()?.equals("PENDING", ignoreCase = true) == true

    fun canCancel(status: BodhiRequestStatus): Boolean =
        status == BodhiRequestStatus.PENDING

    fun canCancel(status: EmployeeRequestStatus): Boolean =
        status == EmployeeRequestStatus.PENDING

    fun rejectionMessageFor(status: String?): String = when (status?.trim()?.uppercase()) {
        "APPROVED" -> "Approved requests cannot be cancelled"
        "REJECTED" -> "Rejected requests cannot be cancelled"
        "CANCELLED" -> "This request is already cancelled"
        else -> "Only pending requests can be cancelled"
    }
}
