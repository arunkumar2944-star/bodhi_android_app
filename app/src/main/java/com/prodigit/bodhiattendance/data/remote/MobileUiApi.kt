package com.prodigit.bodhiattendance.data.remote

import retrofit2.Response
import retrofit2.http.*

// Dedicated employee read models; event-writing APIs remain owned by the engine.
interface MobileUiApi {
    @GET("api/v1/attendance/day-policy/mine") suspend fun dayEligibility(@Header("Authorization") token: String, @Query("device_id") deviceId: String): Response<MobileReply<DailyEligibility>>
    @GET("api/v1/auth/me") suspend fun profile(@Header("Authorization") token: String): Response<ProfileReply>
    @GET("api/v1/attendance/mobile/attendance") suspend fun attendance(@Header("Authorization") token: String): Response<MobileReply<AttendanceReadModel>>
    @GET("api/v1/attendance/mobile/requests") suspend fun requests(@Header("Authorization") token: String): Response<MobileReply<List<MobileRequest>>>
    @POST("api/v1/attendance/mobile/requests") suspend fun submit(@Header("Authorization") token: String, @Body request: MobileRequestSubmission): Response<MobileReply<RequestReceipt>>
    @PATCH("api/v1/attendance/mobile/requests/{id}/cancel") suspend fun cancelRequest(@Header("Authorization") token: String, @Path("id") id: String): Response<MobileReply<RequestReceipt>>
    @GET("api/v1/attendance/mobile/notifications") suspend fun notifications(@Header("Authorization") token: String): Response<MobileReply<List<MobileNotification>>>
    @GET("api/v1/attendance/mobile/notifications/{id}") suspend fun notificationDetail(@Header("Authorization") token: String, @Path("id") id: String): Response<MobileReply<MobileNotification>>
    @PATCH("api/v1/attendance/mobile/notifications/{id}/read") suspend fun readNotification(@Header("Authorization") token: String, @Path("id") id: String): Response<MobileReply<NotificationReadReceipt>>
    @GET("api/v1/attendance/mobile/on-duty") suspend fun onDuty(@Header("Authorization") token: String): Response<MobileReply<List<MobileDuty>>>
}
data class MobileReply<T>(val success: Boolean, val data: T?, val message: String?, val unreadCount: Int? = null)
data class ProfileReply(val success: Boolean, val user: MobileProfile?)
data class MobileProfile(val id: Int, val first_name: String?, val last_name: String?, val email: String?, val phone: String?, val role: String?)
data class AttendanceReadModel(
    val today: String,
    val serverTimeMs: Long,
    val days: List<MobileAttendanceDay>,
    val holidays: List<String> = emptyList(),
    val holidayDetails: List<MobileHoliday> = emptyList(),
    val approvedLeaves: List<MobileApprovedLeave> = emptyList(),
    val approvedOnDuty: List<MobileApprovedOnDuty> = emptyList(),
    val approvedWfh: List<MobileApprovedWfh> = emptyList(),
    val absentDates: List<String>? = null
)
data class MobileApprovedLeave(val date: String, val subtype: String? = null, val reason: String? = null)
data class MobileApprovedOnDuty(val date: String, val startTime: String? = null, val endTime: String? = null, val location: String? = null, val purpose: String? = null)
data class MobileApprovedWfh(val date: String, val reason: String? = null)
data class MobileHoliday(val date: String, val name: String? = null)
data class MobileAttendanceDay(val date: String, val officeName: String?, val officeId: Long?, val state: String, val checkInTimeMs: Long?, val checkOutTimeMs: Long?, val workMinutes: Int?, val breakMinutes: Int?, val events: List<MobileEvent>, val requiresReview: Boolean = false, val closureReason: String? = null)
data class MobileEvent(val uuid: String, val type: String, val timeMs: Long)
data class MobileRequest(val id: String, val type: String, val status: String, val requestDate: String, val description: String, val durationMinutes: Int?, val reviewedBy: String?, val reviewedAt: String?, val reviewRemarks: String?, val endDate: String? = null, val subtype: String? = null, val requestedTime: String? = null)
data class MobileRequestSubmission(val id: String, val type: String, val requestDate: String, val description: String, val durationMinutes: Int? = null, val subtype: String? = null, val requestedTime: String? = null, val endDate: String? = null)
data class RequestReceipt(val id: String)
data class MobileNotification(val id: String, val title: String, val description: String, val time: String?,
    val readAt: String? = null, val requestType: String? = null, val status: String? = null,
    val requestDate: String? = null, val requestDescription: String? = null, val reviewedBy: String? = null)
data class NotificationReadReceipt(val id: String, val readAt: String)
data class MobileDuty(val date: String, val dutyType: String, val startTime: String, val endTime: String, val location: String, val purpose: String, val assignedBy: String, val status: String, val remarks: String)

data class DailyEligibility(val userId: Int, val date: String, val serverTimeMs: Long,
    val status: String, val monitoringMode: String, val hasCheckIn: Boolean,
    val attendanceState: String, val validUntilMs: Long,
    val offlinePermit: String? = null, val offlineValidUntilMs: Long? = null, val companyId: Int? = null,
    val shiftStartTime: String? = "08:30:00", val shiftEndTime: String? = "17:30:00",
    val halfDayPeriod: String? = null, val timezone: String? = "Asia/Kolkata", val policyVersion: Int? = 2)
