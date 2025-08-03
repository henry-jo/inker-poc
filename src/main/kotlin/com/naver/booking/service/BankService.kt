package com.naver.booking.service

import com.naver.booking.exception.InsufficientBalanceException
import com.naver.booking.exception.BankConnectionException
import org.springframework.stereotype.Service

/**
 * 은행 연동 서비스 (가장 깊은 레이어에서 예외 발생)
 */
@Service
class BankService {
    
    fun chargeAmount(userId: String, amount: Double): BankResult {
        // 시뮬레이션: 다양한 케이스에서 예외 발생
        when {
            userId.contains("poor") -> {
                throw InsufficientBalanceException("Insufficient balance for user: $userId")
            }
            userId.contains("network") -> {
                throw BankConnectionException("Failed to connect to bank API")
            }
            amount > 500000 -> {
                throw InsufficientBalanceException("Daily limit exceeded: $amount")
            }
        }
        
        // 정상 처리
        return BankResult(
            accountId = "ACC_$userId",
            chargedAmount = amount,
            remainingBalance = 1000000.0 - amount
        )
    }
    
    fun validateAccount(userId: String) {
        if (userId.contains("invalid")) {
            throw BankConnectionException("Invalid account: $userId")
        }
    }
}

data class BankResult(
    val accountId: String,
    val chargedAmount: Double,
    val remainingBalance: Double
) 