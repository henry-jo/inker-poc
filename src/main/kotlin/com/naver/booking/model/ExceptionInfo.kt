package com.naver.booking.model

/**
 * 사용자 정의 예외 클래스 정보
 */
data class ExceptionInfo(
    val className: String,
    val packageName: String,
    val filePath: String,
    val superException: String, // 상속받은 예외 클래스
    val constructors: List<ConstructorInfo>,
    val thrownBy: List<String>, // 이 예외를 발생시키는 메서드들
    val httpStatus: String? = null, // HTTP 상태 코드 (있는 경우)
    val errorCode: String? = null, // 커스텀 에러 코드 (있는 경우)
    val description: String? = null
)

/**
 * 예외 클래스의 생성자 정보
 */
data class ConstructorInfo(
    val parameters: List<ParameterInfo>,
    val annotations: List<String>
)

/**
 * 매개변수 정보
 */
data class ParameterInfo(
    val name: String,
    val type: String,
    val isNullable: Boolean = false,
    val hasDefaultValue: Boolean = false
) 