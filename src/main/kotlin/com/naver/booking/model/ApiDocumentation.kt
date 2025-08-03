package com.naver.booking.model

/**
 * API 문서 작성에 필요한 모든 정보를 담는 메인 모델
 */
data class ApiDocumentation(
    val controllers: List<ControllerInfo>,
    val requestModels: List<TypeInfo>,
    val responseModels: List<TypeInfo>,
    val exceptions: List<ExceptionInfo>,
    val extractedAt: String = java.time.LocalDateTime.now().toString()
) {
    /**
     * 모든 관련 파일 경로 목록 반환
     */
    fun getAllRelevantFiles(): Set<String> {
        val files = mutableSetOf<String>()
        controllers.forEach { files.add(it.filePath) }
        requestModels.forEach { files.add(it.filePath) }
        responseModels.forEach { files.add(it.filePath) }
        exceptions.forEach { files.add(it.filePath) }
        return files
    }
    
    /**
     * 통계 정보 반환
     */
    fun getStatistics(): Map<String, Int> = mapOf(
        "controllers" to controllers.size,
        "requestModels" to requestModels.size,
        "responseModels" to responseModels.size,
        "exceptions" to exceptions.size,
        "totalFiles" to getAllRelevantFiles().size
    )
} 