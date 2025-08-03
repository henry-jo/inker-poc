package com.naver.booking.service

import com.naver.booking.exception.RoomNotAvailableException
import org.springframework.stereotype.Service

/**
 * 방 관리 서비스
 */
@Service
class RoomService {
    
    fun validateRoom(roomId: Int) {
        when {
            roomId <= 0 -> {
                throw RoomNotAvailableException("Invalid room ID: $roomId")
            }
            roomId == 999 -> {
                throw RoomNotAvailableException("Room $roomId is maintenance")
            }
            roomId > 500 -> {
                throw RoomNotAvailableException("Room $roomId does not exist")
            }
        }
    }
    
    fun checkAvailability(roomId: Int, date: String): Boolean {
        if (roomId == 100 && date.contains("2024-12-25")) {
            throw RoomNotAvailableException("Room $roomId is fully booked on $date")
        }
        return true
    }
} 