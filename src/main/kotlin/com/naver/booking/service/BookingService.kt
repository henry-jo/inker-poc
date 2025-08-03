package com.naver.booking.service

import com.naver.booking.dto.BookingRequest
import com.naver.booking.dto.BookingResponse
import com.naver.booking.exception.InvalidBookingException
import org.springframework.stereotype.Service

/**
 * 예약 비즈니스 로직 서비스
 */
@Service
class BookingService(
    private val paymentService: PaymentService,
    private val roomService: RoomService
) {
    
    fun createBooking(request: BookingRequest): BookingResponse {
        // 1단계: 방 유효성 검증
        roomService.validateRoom(request.roomId)
        
        // 2단계: 결제 처리 (여기서 깊은 예외 발생 가능)
        val paymentResult = paymentService.processPayment(request.userId, 150000.0)
        
        // 3단계: 예약 생성
        return BookingResponse(
            id = System.currentTimeMillis(),
            userId = request.userId,
            roomId = request.roomId,
            checkInDate = request.checkInDate,
            checkOutDate = request.checkOutDate,
            status = "CONFIRMED",
            totalAmount = 150000.0
        )
    }
    
    fun validateBookingData(request: BookingRequest) {
        if (request.userId.isBlank()) {
            throw InvalidBookingException("User ID cannot be blank")
        }
        
        if (request.roomId <= 0) {
            throw InvalidBookingException("Room ID must be positive")
        }
    }
} 