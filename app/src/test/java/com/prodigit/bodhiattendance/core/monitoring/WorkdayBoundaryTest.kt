package com.prodigit.bodhiattendance.core.monitoring

import java.time.Instant
import org.junit.Assert.*
import org.junit.Test

class WorkdayBoundaryTest {
    @Test fun midnightIstStopsTheOldDayEvenWhenOffline() {
        val server = Instant.parse("2026-10-16T18:29:30Z").toEpochMilli()
        val deadline = WorkdayBoundary.deadlineElapsed("2026-10-16", server, 100_000L)
        assertEquals(130_000L, deadline)
        assertFalse(WorkdayBoundary.expired(deadline, 129_999L))
        assertTrue(WorkdayBoundary.expired(deadline, 130_000L))
        assertTrue(WorkdayBoundary.expired(deadline, 200_000L))
    }
    @Test fun absentAuthorizationNeverAllowsSensorsToMarkAttendance() {
        assertTrue(WorkdayBoundary.expired(null, 0L))
    }
    @Test(expected = IllegalArgumentException::class)
    fun nextDayResponseCannotAuthorizeTheOldWorkday() {
        WorkdayBoundary.deadlineElapsed("2026-10-16", Instant.parse("2026-10-16T18:30:00Z").toEpochMilli(), 100L)
    }
    @Test fun monthAndYearBoundariesUseTheIstCalendar() {
        assertEquals(1_001L, WorkdayBoundary.deadlineElapsed("2026-12-31",
            Instant.parse("2026-12-31T18:29:59Z").toEpochMilli(), 1L))
    }
    @Test fun eveningCheckoutStartIsExactly1800Ist() {
        // 2026-12-04 09:00:00 IST = 2026-12-04T03:30:00Z
        val nineAmIst = Instant.parse("2026-12-04T03:30:00Z").toEpochMilli()
        val deadline = WorkdayBoundary.deadlineElapsed("2026-12-04", nineAmIst, 100_000L)
        val eveningStart = WorkdayBoundary.eveningCheckoutStartElapsed(deadline)
        // 09:00 IST to 18:00 IST is exactly 9 hours = 32,400,000 ms
        assertEquals(100_000L + 9L * 60L * 60L * 1000L, eveningStart)
    }
}
