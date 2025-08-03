package com.naver.booking.exception

import org.springframework.http.HttpStatus
import org.springframework.web.bind.annotation.ResponseStatus

/**
 * 예약을 찾을 수 없을 때 발생하는 예외
 */
@ResponseStatus(HttpStatus.NOT_FOUND)
class BookingNotFoundException(
    message: String,
    cause: Throwable? = null
) : RuntimeException(message, cause) {
    
    constructor(bookingId: Long) : this("Booking not found with ID: $bookingId")
}

/**
 * 잘못된 예약 요청일 때 발생하는 예외
 */
@ResponseStatus(HttpStatus.BAD_REQUEST)
class InvalidBookingException(
    message: String,
    val errorCode: String = "INVALID_BOOKING",
    cause: Throwable? = null
) : RuntimeException(message, cause) {
    
    constructor(field: String, value: Any?) : this(
        "Invalid value for field '$field': $value",
        "INVALID_FIELD_VALUE"
    )
}

/**
 * 예약 충돌이 발생했을 때의 예외
 */
@ResponseStatus(HttpStatus.CONFLICT)
class BookingConflictException(
    message: String,
    val conflictingBookingId: Long? = null,
    cause: Throwable? = null
) : RuntimeException(message, cause) {
    
    constructor(roomId: Int, date: String) : this(
        "Room $roomId is not available on $date"
    )
} 