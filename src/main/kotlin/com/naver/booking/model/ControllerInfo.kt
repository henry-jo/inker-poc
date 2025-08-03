package com.naver.booking.model

/**
 * Controller 클래스 정보
 */
data class ControllerInfo(
    val className: String,
    val packageName: String,
    val filePath: String,
    val endpoints: List<EndpointInfo>,
    val annotations: List<String>,
    val baseMapping: String? = null
)

/**
 * 개별 엔드포인트 정보
 */
data class EndpointInfo(
    val methodName: String,
    val httpMethod: String, // GET, POST, PUT, DELETE 등
    val path: String,
    val requestTypes: List<String>, // Request body, parameters 타입들
    val responseType: String?, // Response 타입
    val throwsExceptions: List<String>, // 발생 가능한 예외들
    val annotations: List<String>,
    val description: String? = null
) 