package com.naver.booking.service

import com.naver.booking.exception.PaymentFailedException
import com.naver.booking.exception.InsufficientBalanceException
import org.springframework.stereotype.Service

/**
 * 결제 처리 서비스 (깊은 호출 체인의 중간 레이어)
 */
@Service
class PaymentService(
    private val bankService: BankService
) {
    
    fun processPayment(userId: String, amount: Double): PaymentResult {
        // 1단계: 사용자 유효성 검증
        if (userId.startsWith("invalid")) {
            throw PaymentFailedException("Invalid user for payment: $userId")
        }
        
        // 2단계: 은행 서비스 호출 (더 깊은 레이어에서 예외 발생)
        val bankResult = bankService.chargeAmount(userId, amount)
        
        // 3단계: 결제 결과 처리
        return PaymentResult(
            transactionId = "TXN_${System.currentTimeMillis()}",
            amount = amount,
            status = "SUCCESS"
        )
    }
    
    fun validatePaymentAmount(amount: Double) {
        if (amount <= 0) {
            throw PaymentFailedException("Payment amount must be positive: $amount")
        }
        
        if (amount > 1000000) {
            throw PaymentFailedException("Payment amount too large: $amount")
        }
    }
}

data class PaymentResult(
    val transactionId: String,
    val amount: Double,
    val status: String
) 