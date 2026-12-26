package com.prodigit.bodhiattendance.data.remote.dto.attendance

data class TimeAnchorResponse(

    val success: Boolean = false,

    val message: String? = null,

    val data: TimeAnchorData? = null
)