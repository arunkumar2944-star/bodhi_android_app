package com.prodigit.bodhiattendance.ui.requests

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RequestCancellationPolicyTest {

    @Test
    fun pendingRequestsAreCancellable() {
        assertTrue(RequestCancellationPolicy.canCancel("PENDING"))
        assertTrue(RequestCancellationPolicy.canCancel(" pending "))
        assertTrue(RequestCancellationPolicy.canCancel(BodhiRequestStatus.PENDING))
        assertTrue(RequestCancellationPolicy.canCancel(EmployeeRequestStatus.PENDING))
    }

    @Test
    fun approvedAndRejectedAndCancelledRequestsCannotBeCancelled() {
        assertFalse(RequestCancellationPolicy.canCancel("APPROVED"))
        assertFalse(RequestCancellationPolicy.canCancel("approved"))
        assertFalse(RequestCancellationPolicy.canCancel("REJECTED"))
        assertFalse(RequestCancellationPolicy.canCancel("rejected"))
        assertFalse(RequestCancellationPolicy.canCancel("CANCELLED"))
        assertFalse(RequestCancellationPolicy.canCancel(null))
        assertFalse(RequestCancellationPolicy.canCancel(""))

        assertFalse(RequestCancellationPolicy.canCancel(BodhiRequestStatus.APPROVED))
        assertFalse(RequestCancellationPolicy.canCancel(BodhiRequestStatus.REJECTED))
        assertFalse(RequestCancellationPolicy.canCancel(BodhiRequestStatus.CANCELLED))

        assertFalse(RequestCancellationPolicy.canCancel(EmployeeRequestStatus.APPROVED))
        assertFalse(RequestCancellationPolicy.canCancel(EmployeeRequestStatus.REJECTED))
        assertFalse(RequestCancellationPolicy.canCancel(EmployeeRequestStatus.CANCELLED))
    }

    @Test
    fun rejectionMessageExplainsWhyCancellationIsBlocked() {
        assertEquals("Approved requests cannot be cancelled", RequestCancellationPolicy.rejectionMessageFor("APPROVED"))
        assertEquals("Rejected requests cannot be cancelled", RequestCancellationPolicy.rejectionMessageFor("REJECTED"))
        assertEquals("This request is already cancelled", RequestCancellationPolicy.rejectionMessageFor("CANCELLED"))
    }
}
