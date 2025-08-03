package com.naver.booking.dto

import com.fasterxml.jackson.annotation.JsonFormat

/**
 * 예약 생성/수정 요청 DTO
 */
data class BookingRequest(
    val userId: String,
    val roomId: Int,
    @JsonFormat(pattern = "yyyy-MM-dd")
    val checkInDate: String,
    @JsonFormat(pattern = "yyyy-MM-dd")
    val checkOutDate: String,
    val specialRequests: String? = null,
    val guestCount: Int = 1
) 