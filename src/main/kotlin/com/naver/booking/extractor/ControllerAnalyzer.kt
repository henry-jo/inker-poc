package com.naver.booking.extractor

import com.naver.booking.model.ControllerInfo
import com.naver.booking.model.EndpointInfo
import io.github.classgraph.ClassGraph
import io.github.classgraph.ClassInfo
import io.github.classgraph.MethodInfo
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Component
import java.io.File
import java.lang.reflect.Method

/**
 * ClassGraph를 사용하여 @RestController 클래스들을 탐색하고 분석
 */
@Component
class ControllerAnalyzer {
    
    private val logger = LoggerFactory.getLogger(ControllerAnalyzer::class.java)
    
    private val httpMethodAnnotations = setOf(
        "GetMapping", "PostMapping", "PutMapping", "DeleteMapping", "PatchMapping", "RequestMapping"
    )
    
    /**
     * 지정된 패키지에서 Controller 클래스들을 탐색
     */
    fun findControllers(basePackage: String = ""): List<ControllerInfo> {
        logger.info("Scanning for @RestController classes in package: $basePackage")
        
        return ClassGraph()
            .enableAllInfo()
            .acceptPackages(if (basePackage.isEmpty()) "*" else basePackage)
            .scan().use { scanResult ->
                val controllers = mutableListOf<ControllerInfo>()
                val processedClasses = mutableSetOf<String>()
                
                // @RestController 어노테이션이 붙은 클래스들 찾기
                scanResult.getClassesWithAnnotation("org.springframework.web.bind.annotation.RestController")
                    .forEach { classInfo ->
                        try {
                            if (!processedClasses.contains(classInfo.name)) {
                                val controllerInfo = analyzeController(classInfo)
                                controllers.add(controllerInfo)
                                processedClasses.add(classInfo.name)
                                logger.info("Added @RestController: ${controllerInfo.className} (total: ${controllers.size})")
                            } else {
                                logger.info("Skipped duplicate @RestController: ${classInfo.name}")
                            }
                        } catch (e: Exception) {
                            logger.warn("Failed to analyze controller ${classInfo.name}: ${e.message}")
                        }
                    }
                
                // @Controller 어노테이션도 포함 (REST API가 포함된 경우, 아직 처리되지 않은 클래스만)
                scanResult.getClassesWithAnnotation("org.springframework.stereotype.Controller")
                    .filter { it.hasMethodWithAnnotation(httpMethodAnnotations) }
                    .forEach { classInfo ->
                        try {
                            if (!processedClasses.contains(classInfo.name)) {
                                val controllerInfo = analyzeController(classInfo)
                                controllers.add(controllerInfo)
                                processedClasses.add(classInfo.name)
                                logger.info("Added @Controller with REST endpoints: ${controllerInfo.className} (total: ${controllers.size})")
                            } else {
                                logger.info("Skipped duplicate @Controller: ${classInfo.name}")
                            }
                        } catch (e: Exception) {
                            logger.warn("Failed to analyze controller ${classInfo.name}: ${e.message}")
                        }
                    }
                
                controllers
            }
    }
    
    /**
     * 개별 Controller 클래스 분석
     */
    private fun analyzeController(classInfo: ClassInfo): ControllerInfo {
        val endpoints = mutableListOf<EndpointInfo>()
        val classAnnotations = classInfo.annotationInfo.map { it.name }
        
        // 클래스 레벨의 RequestMapping 추출
        val baseMapping = extractBaseMappingFromClass(classInfo)
        
        // 메서드들 분석
        classInfo.methodInfo.forEach { methodInfo ->
            val endpointInfo = analyzeEndpoint(methodInfo, baseMapping)
            if (endpointInfo != null) {
                endpoints.add(endpointInfo)
            }
        }
        
        return ControllerInfo(
            className = classInfo.simpleName,
            packageName = classInfo.packageName,
            filePath = findSourceFilePath(classInfo),
            endpoints = endpoints,
            annotations = classAnnotations,
            baseMapping = baseMapping
        )
    }
    
    /**
     * 개별 엔드포인트 메서드 분석
     */
    private fun analyzeEndpoint(methodInfo: MethodInfo, baseMapping: String?): EndpointInfo? {
        val annotations = methodInfo.annotationInfo.map { it.name }
        
        // HTTP 메서드 어노테이션이 있는지 확인
        val httpMethodAnnotation = annotations.find { annotation ->
            httpMethodAnnotations.any { annotation.endsWith(it) }
        } ?: return null
        
        val httpMethod = extractHttpMethod(httpMethodAnnotation)
        val path = combinePaths(baseMapping, extractPathFromAnnotation(methodInfo, httpMethodAnnotation))
        
        // Request/Response 타입 추출
        val requestTypes = extractRequestTypes(methodInfo)
        val responseType = extractResponseType(methodInfo)
        
        // 예외 추출 (throws 절에서)
        val exceptions = extractThrownExceptions(methodInfo)
        
        return EndpointInfo(
            methodName = methodInfo.name,
            httpMethod = httpMethod,
            path = path,
            requestTypes = requestTypes,
            responseType = responseType,
            throwsExceptions = exceptions,
            annotations = annotations
        )
    }
    
    /**
     * 클래스 레벨의 RequestMapping에서 base path 추출
     */
    private fun extractBaseMappingFromClass(classInfo: ClassInfo): String? {
        val requestMappingAnnotation = classInfo.annotationInfo.find { 
            it.name.endsWith("RequestMapping") 
        }
        return extractStringValueFromAnnotation(requestMappingAnnotation?.parameterValues?.get("value")?.value)
    }
    
    /**
     * HTTP 메서드 추출
     */
    private fun extractHttpMethod(annotationName: String): String {
        return when {
            annotationName.endsWith("GetMapping") -> "GET"
            annotationName.endsWith("PostMapping") -> "POST"
            annotationName.endsWith("PutMapping") -> "PUT"
            annotationName.endsWith("DeleteMapping") -> "DELETE"
            annotationName.endsWith("PatchMapping") -> "PATCH"
            annotationName.endsWith("RequestMapping") -> "GET" // 기본값
            else -> "UNKNOWN"
        }
    }
    
    /**
     * 어노테이션에서 경로 추출
     */
    private fun extractPathFromAnnotation(methodInfo: MethodInfo, annotationName: String): String {
        val annotation = methodInfo.annotationInfo.find { it.name == annotationName }
        return extractStringValueFromAnnotation(annotation?.parameterValues?.get("value")?.value) ?: ""
    }
    
    /**
     * 어노테이션 값에서 문자열 추출 (배열 처리 포함)
     */
    private fun extractStringValueFromAnnotation(value: Any?): String? {
        return when (value) {
            is Array<*> -> {
                // 배열인 경우 첫 번째 문자열 요소 반환
                value.firstOrNull()?.toString()?.trim('"')
            }
            is String -> {
                // 이미 문자열인 경우
                value.trim('"')
            }
            else -> {
                // 기타 경우 문자열로 변환
                value?.toString()?.trim('"')
            }
        }
    }
    
    /**
     * 경로 결합
     */
    private fun combinePaths(basePath: String?, methodPath: String): String {
        val base = basePath?.removePrefix("/")?.removeSuffix("/") ?: ""
        val method = methodPath.removePrefix("/")
        
        return when {
            base.isEmpty() && method.isEmpty() -> "/"
            base.isEmpty() -> "/$method"
            method.isEmpty() -> "/$base"
            else -> "/$base/$method"
        }
    }
    
    /**
     * Request 타입들 추출 (파라미터에서)
     */
    private fun extractRequestTypes(methodInfo: MethodInfo): List<String> {
        return methodInfo.parameterInfo.map { param ->
            param.typeDescriptor.toString()
        }.filter { type ->
            // 기본 타입들 제외
            !type.startsWith("java.lang") && 
            !type.startsWith("javax.servlet") &&
            !type.startsWith("org.springframework")
        }
    }
    
    /**
     * Response 타입 추출
     */
    private fun extractResponseType(methodInfo: MethodInfo): String? {
        val returnType = methodInfo.typeDescriptor.resultType.toString()
        return if (returnType.startsWith("java.lang") || returnType == "void") {
            null
        } else {
            returnType
        }
    }
    
    /**
     * Throws 절에서 예외 추출
     */
    private fun extractThrownExceptions(methodInfo: MethodInfo): List<String> {
        // ClassGraph에서는 throws 정보를 직접 제공하지 않으므로
        // 추후 AST 분석으로 보완 필요
        return emptyList()
    }
    
    /**
     * 소스 파일 경로 찾기
     */
    private fun findSourceFilePath(classInfo: ClassInfo): String {
        val className = classInfo.name.replace('.', File.separatorChar)
        val possiblePaths = listOf(
            "src/main/kotlin/$className.kt",
            "src/main/java/$className.java"
        )
        
        return possiblePaths.find { File(it).exists() } ?: "$className.kt"
    }
    
    /**
     * 클래스가 HTTP 메서드 어노테이션을 가진 메서드가 있는지 확인
     */
    private fun ClassInfo.hasMethodWithAnnotation(annotations: Set<String>): Boolean {
        return this.methodInfo.any { method ->
            method.annotationInfo.any { annotation ->
                annotations.any { annotation.name.endsWith(it) }
            }
        }
    }
} 