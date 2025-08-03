package com.naver.booking.controller

import com.naver.booking.dto.BookingRequest
import com.naver.booking.dto.BookingResponse
import com.naver.booking.dto.BookingListResponse
import com.naver.booking.exception.BookingNotFoundException
import com.naver.booking.exception.InvalidBookingException
import com.naver.booking.service.BookingService
import org.springframework.http.HttpStatus
import org.springframework.web.bind.annotation.*

/**
 * 예약 관리 REST API 컨트롤러 (서비스 레이어 호출)
 */
@RestController
@RequestMapping("/api/v1/bookings")
class BookingController(
    private val bookingService: BookingService
) {
    
    /**
     * 새로운 예약 생성 (서비스 호출을 통한 깊은 예외 전파 테스트)
     */
    @PostMapping
    fun createBooking(@RequestBody request: BookingRequest): BookingResponse {
        // 기본 유효성 검증 (컨트롤러 레벨)
        if (request.userId.isBlank()) {
            throw InvalidBookingException("User ID is required")
        }
        
        // 서비스 레이어 호출 (여기서 깊은 호출 체인의 예외들이 전파됨)
        // BookingService -> PaymentService -> BankService (exception 발생)
        // BookingService -> RoomService (exception 발생)
        return bookingService.createBooking(request)
    }
    
    /**
     * 예약 조회
     */
    @GetMapping("/{bookingId}")
    fun getBooking(@PathVariable bookingId: Long): BookingResponse {
        // 예약 존재 여부 확인
        if (bookingId <= 0) {
            throw BookingNotFoundException("Booking not found with ID: $bookingId")
        }
        
        return BookingResponse(
            id = bookingId,
            userId = "user123",
            roomId = 101,
            checkInDate = "2024-01-15",
            checkOutDate = "2024-01-17",
            status = "CONFIRMED",
            totalAmount = 150000.0
        )
    }
    
    /**
     * 사용자별 예약 목록 조회
     */
    @GetMapping
    fun getBookingsByUser(
        @RequestParam userId: String,
        @RequestParam(defaultValue = "0") page: Int,
        @RequestParam(defaultValue = "10") size: Int
    ): BookingListResponse {
        
        if (userId.isBlank()) {
            throw InvalidBookingException("User ID parameter is required")
        }
        
        val bookings = listOf(
            BookingResponse(
                id = 1L,
                userId = userId,
                roomId = 101,
                checkInDate = "2024-01-15",
                checkOutDate = "2024-01-17",
                status = "CONFIRMED",
                totalAmount = 150000.0
            )
        )
        
        return BookingListResponse(
            bookings = bookings,
            totalCount = 1,
            page = page,
            size = size
        )
    }
    
    /**
     * 예약 수정
     */
    @PutMapping("/{bookingId}")
    fun updateBooking(
        @PathVariable bookingId: Long,
        @RequestBody request: BookingRequest
    ): BookingResponse {
        
        if (bookingId <= 0) {
            throw BookingNotFoundException("Booking not found with ID: $bookingId")
        }
        
        return BookingResponse(
            id = bookingId,
            userId = request.userId,
            roomId = request.roomId,
            checkInDate = request.checkInDate,
            checkOutDate = request.checkOutDate,
            status = "UPDATED",
            totalAmount = 150000.0
        )
    }
    
    /**
     * 예약 취소
     */
    @DeleteMapping("/{bookingId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    fun cancelBooking(@PathVariable bookingId: Long) {
        if (bookingId <= 0) {
            throw BookingNotFoundException("Booking not found with ID: $bookingId")
        }
        
        // 예약 취소 로직
    }
} 