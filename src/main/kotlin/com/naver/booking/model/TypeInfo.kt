package com.naver.booking.model

/**
 * Request/Response 모델 타입 정보
 */
data class TypeInfo(
    val typeName: String,
    val packageName: String,
    val filePath: String,
    val fields: List<FieldInfo>,
    val annotations: List<String>,
    val isEnum: Boolean = false,
    val superTypes: List<String> = emptyList(),
    val usageContext: Set<UsageContext> = emptySet() // REQUEST, RESPONSE 또는 둘 다
)

/**
 * 클래스 필드 정보
 */
data class FieldInfo(
    val name: String,
    val type: String,
    val annotations: List<String>,
    val isNullable: Boolean = false,
    val defaultValue: String? = null,
    val description: String? = null
)

/**
 * 타입 사용 컨텍스트
 */
enum class UsageContext {
    REQUEST,    // Request body, parameters
    RESPONSE,   // Response body
    BOTH        // 둘 다 사용
} 