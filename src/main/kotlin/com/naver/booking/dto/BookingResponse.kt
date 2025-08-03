package com.naver.booking.dto

import com.fasterxml.jackson.annotation.JsonFormat

/**
 * 예약 응답 DTO
 */
data class BookingResponse(
    val id: Long,
    val userId: String,
    val roomId: Int,
    @JsonFormat(pattern = "yyyy-MM-dd")
    val checkInDate: String,
    @JsonFormat(pattern = "yyyy-MM-dd")
    val checkOutDate: String,
    val status: String,
    val totalAmount: Double,
    val specialRequests: String? = null,
    val guestCount: Int = 1,
    @JsonFormat(pattern = "yyyy-MM-dd'T'HH:mm:ss")
    val createdAt: String? = null,
    @JsonFormat(pattern = "yyyy-MM-dd'T'HH:mm:ss")
    val updatedAt: String? = null
)

/**
 * 예약 목록 응답 DTO
 */
data class BookingListResponse(
    val bookings: List<BookingResponse>,
    val totalCount: Int,
    val page: Int,
    val size: Int,
    val hasNext: Boolean = (page + 1) * size < totalCount
) 