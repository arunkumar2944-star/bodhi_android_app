package com.prodigit.bodhiattendance.domain.attendance

import com.prodigit.bodhiattendance.data.local.entity.AttendanceEngineStateEntity
import com.prodigit.bodhiattendance.data.local.repository.AttendanceEngineStatePersistence
import com.prodigit.bodhiattendance.data.local.repository.AttendanceEngineStateStore
import com.prodigit.bodhiattendance.data.local.security.BootSessionProvider
import com.prodigit.bodhiattendance.data.local.security.StoredTimeAnchor
import kotlinx.coroutines.runBlocking
import okhttp3.MediaType
import okhttp3.ResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import retrofit2.HttpException
import retrofit2.Response

class AttendanceEngineReconciliationManagerTest {

    private class InMemoryStatePersistence : AttendanceEngineStatePersistence {
        var saved: AttendanceEngineStateEntity? = null
        override suspend fun saveState(state: AttendanceEngineStateEntity) {
            saved = state
        }
        override suspend fun getState(userId: Int, deviceId: String): AttendanceEngineStateEntity? =
            saved?.takeIf { it.userId == userId && it.deviceId == deviceId }
        override suspend fun deleteState(userId: Int, deviceId: String) {
            if (saved?.userId == userId && saved?.deviceId == deviceId) saved = null
        }
    }

    private class FakeBootProvider(
        private val bootId: String = "BOOT-1",
        private val elapsedMs: Long = 5_000_000L
    ) : BootSessionProvider {
        override fun getBootId(): String = bootId
        override fun getElapsedRealtimeMs(): Long = elapsedMs
    }

    private fun createManager(
        bootstrapResult: Result<AttendanceBootstrapState>,
        anchorResult: Result<StoredTimeAnchor> = Result.success(
            StoredTimeAnchor(
                anchorUuid = "anchor-1",
                serverTime = "2026-12-22T13:00:00Z",
                elapsedRealtimeMs = 5_000_000L,
                bootId = "BOOT-1"
            )
        )
    ): AttendanceEngineReconciliationManager {
        val repo = object : AttendanceBootstrapRepository {
            override suspend fun getCurrentAttendanceState(
                token: String,
                userId: Int,
                companyId: Int,
                deviceId: String
            ): Result<AttendanceBootstrapState> = bootstrapResult
        }
        val store = AttendanceEngineStateStore(InMemoryStatePersistence(), FakeBootProvider())
        return AttendanceEngineReconciliationManager(
            bootstrapRepository = repo,
            createFreshAnchor = { _, _ -> anchorResult },
            attendanceEngineStateStore = store
        )
    }

    @Test
    fun reconcile_onBreakWithUtcTimestampReconstructsBreakActiveWithoutBlocking() = runBlocking {
        val manager = createManager(
            Result.success(
                AttendanceBootstrapState(
                    attendanceState = AttendanceState.ON_BREAK,
                    latestEventType = AttendanceEventType.BREAK_START,
                    attendanceId = 10L,
                    onDutyActive = false,
                    officeId = 2L,
                    lastEventEffectiveTime = "2026-12-22T12:45:00Z",
                    serverTime = "2026-12-22T13:00:00Z"
                )
            )
        )

        val result = manager.reconcile("tok", 7, 1, "dev-1")
        assertTrue("Expected Ready, got $result", result is AttendanceEngineBootstrapResult.Ready)
        val ready = result as AttendanceEngineBootstrapResult.Ready
        assertEquals(AttendanceState.ON_BREAK, ready.attendanceState)
        val phase = ready.phase as AttendanceEnginePhase.BreakActive
        assertEquals(5_000_000L, phase.breakConfirmedElapsedRealtimeMs)
        assertEquals(5_000_000L - 15 * 60_000L, phase.absenceStartedElapsedRealtimeMs)
    }

    @Test
    fun reconcile_onBreakWithIstOffsetTimestampParsesCorrectly() = runBlocking {
        val manager = createManager(
            Result.success(
                AttendanceBootstrapState(
                    attendanceState = AttendanceState.ON_BREAK,
                    latestEventType = AttendanceEventType.BREAK_START,
                    attendanceId = 10L,
                    onDutyActive = false,
                    lastEventEffectiveTime = "2026-12-22T18:20:00+05:30",
                    serverTime = "2026-12-22T18:30:00+05:30"
                )
            ),
            anchorResult = Result.success(
                StoredTimeAnchor(
                    anchorUuid = "anchor-2",
                    serverTime = "2026-12-22T18:30:00+05:30",
                    elapsedRealtimeMs = 4_000_000L,
                    bootId = "BOOT-1"
                )
            )
        )

        val result = manager.reconcile("tok", 7, 1, "dev-1")
        assertTrue(result is AttendanceEngineBootstrapResult.Ready)
        val phase = (result as AttendanceEngineBootstrapResult.Ready).phase as AttendanceEnginePhase.BreakActive
        assertEquals(4_000_000L - 10 * 60_000L, phase.absenceStartedElapsedRealtimeMs)
    }

    @Test
    fun reconcile_dayEndCheckedOutWithCheckInOrNullEventNeverBlocks() = runBlocking {
        val states = listOf(
            AttendanceBootstrapState(AttendanceState.CHECKED_OUT, null, 1L, false),
            AttendanceBootstrapState(AttendanceState.CHECKED_OUT, AttendanceEventType.CHECK_IN, 1L, false),
            AttendanceBootstrapState(AttendanceState.CHECKED_OUT, AttendanceEventType.BREAK_START, 1L, false),
            AttendanceBootstrapState(AttendanceState.WORKING, null, 1L, false),
            AttendanceBootstrapState(AttendanceState.NOT_CHECKED_IN, AttendanceEventType.CHECK_OUT, null, false),
            AttendanceBootstrapState(AttendanceState.WORKING, AttendanceEventType.CHECK_IN, 1L, onDutyActive = true),
            AttendanceBootstrapState(AttendanceState.ON_DUTY, AttendanceEventType.CHECK_IN, 1L, onDutyActive = true)
        )

        for (state in states) {
            val result = createManager(Result.success(state)).reconcile("tok", 7, 1, "dev-1")
            assertTrue("Expected Ready for $state, got $result", result is AttendanceEngineBootstrapResult.Ready)
            assertEquals(state.attendanceState, (result as AttendanceEngineBootstrapResult.Ready).attendanceState)
        }
    }

    @Test
    fun reconcile_propagatesHttp401InRetryLaterError() = runBlocking {
        val http401 = HttpException(
            Response.error<Any>(
                401,
                ResponseBody.create(MediaType.parse("application/json"), """{"success":false}""")
            )
        )
        val result = createManager(Result.failure(http401)).reconcile("tok", 7, 1, "dev-1")
        assertTrue(result is AttendanceEngineBootstrapResult.RetryLater)
        val retry = result as AttendanceEngineBootstrapResult.RetryLater
        val err = retry.error as? HttpException
        assertEquals(401, err?.code())
    }
}
