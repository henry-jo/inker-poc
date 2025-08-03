package com.naver.booking.exception

import org.springframework.http.HttpStatus
import org.springframework.web.bind.annotation.ResponseStatus

/**
 * 결제 실패 예외 (PaymentService에서 발생)
 */
@ResponseStatus(HttpStatus.PAYMENT_REQUIRED)
class PaymentFailedException(
    message: String,
    val errorCode: String = "PAYMENT_FAILED",
    cause: Throwable? = null
) : RuntimeException(message, cause)

/**
 * 잔액 부족 예외 (BankService에서 발생)
 */
@ResponseStatus(HttpStatus.PAYMENT_REQUIRED)
class InsufficientBalanceException(
    message: String,
    cause: Throwable? = null
) : RuntimeException(message, cause)

/**
 * 은행 연결 실패 예외 (BankService에서 발생)
 */
@ResponseStatus(HttpStatus.SERVICE_UNAVAILABLE)
class BankConnectionException(
    message: String,
    cause: Throwable? = null
) : RuntimeException(message, cause)

/**
 * 방 예약 불가 예외 (RoomService에서 발생)
 */
@ResponseStatus(HttpStatus.CONFLICT)
class RoomNotAvailableException(
    message: String,
    val roomId: Int? = null,
    cause: Throwable? = null
) : RuntimeException(message, cause) 