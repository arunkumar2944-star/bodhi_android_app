package com.prodigit.bodhiattendance.data.repository

import com.prodigit.bodhiattendance.data.remote.AttendanceApiService
import com.prodigit.bodhiattendance.data.remote.dto.attendance.AttendanceBootstrapData
import com.prodigit.bodhiattendance.data.remote.dto.attendance.AttendanceBootstrapLastEvent
import com.prodigit.bodhiattendance.data.remote.dto.attendance.AttendanceBootstrapResponse
import com.prodigit.bodhiattendance.data.remote.dto.attendance.AttendanceConfigResponse
import com.prodigit.bodhiattendance.data.remote.dto.attendance.AttendanceEventRequest
import com.prodigit.bodhiattendance.data.remote.dto.attendance.AttendanceEventResponse
import com.prodigit.bodhiattendance.data.remote.dto.attendance.TimeAnchorRequest
import com.prodigit.bodhiattendance.data.remote.dto.attendance.TimeAnchorResponse
import com.prodigit.bodhiattendance.domain.attendance.AttendanceEventType
import com.prodigit.bodhiattendance.domain.attendance.AttendanceState
import kotlinx.coroutines.runBlocking
import okhttp3.MediaType
import okhttp3.ResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import retrofit2.HttpException
import retrofit2.Response

class AttendanceBootstrapRepositoryImplTest {

    private fun fakeApi(
        bootstrapResponse: Response<AttendanceBootstrapResponse>
    ): AttendanceApiService = object : AttendanceApiService {
        override suspend fun createTimeAnchor(
            authorization: String,
            request: TimeAnchorRequest
        ): Response<TimeAnchorResponse> = error("Unused")

        override suspend fun recordAttendanceEvent(
            authorization: String,
            request: AttendanceEventRequest
        ): Response<AttendanceEventResponse> = error("Unused")

        override suspend fun getActiveAttendanceConfig(
            authorization: String
        ): Response<AttendanceConfigResponse> = error("Unused")

        override suspend fun getBootstrapState(
            authorization: String,
            deviceId: String
        ): Response<AttendanceBootstrapResponse> = bootstrapResponse
    }

    @Test
    fun getCurrentAttendanceState_toleratesNullOptionalFieldsAndUnknownEventType() = runBlocking {
        val repo = AttendanceBootstrapRepositoryImpl(
            fakeApi(
                Response.success(
                    AttendanceBootstrapResponse(
                        success = true,
                        message = null,
                        data = AttendanceBootstrapData(
                            attendanceState = "CHECKED_OUT",
                            latestEventType = "DAY_END_CLOSURE",
                            lastEvent = AttendanceBootstrapLastEvent(
                                eventType = "AUTO_CHECK_OUT",
                                effectiveEventTime = "2026-12-22T18:10:00+05:30"
                            ),
                            attendanceId = null,
                            onDutyActive = null,
                            officeId = 5L,
                            serverTime = "2026-12-22T18:30:00Z"
                        )
                    )
                )
            )
        )

        val result = repo.getCurrentAttendanceState("tok", 7, 1, "dev-1")
        assertTrue(result.isSuccess)
        val state = result.getOrThrow()
        assertEquals(AttendanceState.CHECKED_OUT, state.attendanceState)
        assertNull(state.latestEventType)
        assertFalse(state.onDutyActive)
        assertEquals("2026-12-22T18:10:00+05:30", state.lastEventEffectiveTime)
    }

    @Test
    fun getCurrentAttendanceState_normalizesLeaveWfhHolidayAndCheckedInSynonyms() = runBlocking {
        val cases = listOf(
            "LEAVE" to AttendanceState.NOT_CHECKED_IN,
            "WFH" to AttendanceState.NOT_CHECKED_IN,
            "HOLIDAY" to AttendanceState.NOT_CHECKED_IN,
            "CHECKED_IN" to AttendanceState.WORKING,
            "PRESENT" to AttendanceState.WORKING,
            "AUTO_CHECKED_OUT" to AttendanceState.CHECKED_OUT,
            "BREAK" to AttendanceState.ON_BREAK
        )
        for ((raw, expected) in cases) {
            val repo = AttendanceBootstrapRepositoryImpl(
                fakeApi(
                    Response.success(
                        AttendanceBootstrapResponse(
                            success = true,
                            data = AttendanceBootstrapData(attendanceState = raw)
                        )
                    )
                )
            )
            val state = repo.getCurrentAttendanceState("tok", 7, 1, "dev-1").getOrThrow()
            assertEquals("Failed for raw state=$raw", expected, state.attendanceState)
        }
    }

    @Test
    fun getCurrentAttendanceState_readsLastEventFallbackForOnBreak() = runBlocking {
        val repo = AttendanceBootstrapRepositoryImpl(
            fakeApi(
                Response.success(
                    AttendanceBootstrapResponse(
                        success = true,
                        data = AttendanceBootstrapData(
                            attendanceState = "ON_BREAK",
                            latestEventType = null,
                            lastEvent = AttendanceBootstrapLastEvent(
                                eventType = "BREAK_START",
                                effectiveEventTime = "2026-12-22T12:00:00Z"
                            ),
                            attendanceId = 99L,
                            onDutyActive = false
                        )
                    )
                )
            )
        )

        val state = repo.getCurrentAttendanceState("tok", 7, 1, "dev-1").getOrThrow()
        assertEquals(AttendanceState.ON_BREAK, state.attendanceState)
        assertEquals(AttendanceEventType.BREAK_START, state.latestEventType)
        assertEquals("2026-12-22T12:00:00Z", state.lastEventEffectiveTime)
    }

    @Test
    fun getCurrentAttendanceState_preservesHttp401Failure() = runBlocking {
        val repo = AttendanceBootstrapRepositoryImpl(
            fakeApi(
                Response.error(
                    401,
                    ResponseBody.create(MediaType.parse("application/json"), """{"success":false}""")
                )
            )
        )

        val result = repo.getCurrentAttendanceState("tok", 7, 1, "dev-1")
        assertTrue(result.isFailure)
        val err = result.exceptionOrNull()
        assertTrue(err is HttpException && err.code() == 401)
    }
}
