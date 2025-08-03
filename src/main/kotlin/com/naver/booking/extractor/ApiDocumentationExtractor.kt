package com.naver.booking.extractor

import com.fasterxml.jackson.databind.ObjectMapper
import com.fasterxml.jackson.dataformat.yaml.YAMLFactory
import com.fasterxml.jackson.module.kotlin.registerKotlinModule
import com.naver.booking.model.ApiDocumentation
import com.naver.booking.model.ControllerInfo
import com.naver.booking.model.ExceptionInfo
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Service
import java.io.File
import java.time.LocalDateTime

/**
 * API 문서 작성에 필요한 파일들을 추출하는 메인 서비스
 */
@Service
class ApiDocumentationExtractor(
    private val controllerAnalyzer: ControllerAnalyzer,
    private val dependencyTracker: DependencyTracker,
    private val exceptionExtractor: ExceptionExtractor
) {
    
    private val logger = LoggerFactory.getLogger(ApiDocumentationExtractor::class.java)
    
    private val jsonMapper = ObjectMapper().registerKotlinModule()
    private val yamlMapper = ObjectMapper(YAMLFactory()).registerKotlinModule()
    
    /**
     * 지정된 프로젝트에서 API 문서 작성에 필요한 모든 파일들을 추출
     */
    fun extractApiDocumentation(
        projectPath: String = ".",
        basePackage: String = "",
        includeTransitiveDependencies: Boolean = true,
        maxDependencyDepth: Int = 3
    ): ApiDocumentation {
        logger.info("Starting API documentation extraction for project: $projectPath")
        logger.info("Base package: ${if (basePackage.isEmpty()) "all packages" else basePackage}")
        
        val startTime = System.currentTimeMillis()
        
        try {
            // 1단계: Controller 클래스들 탐색
            logger.info("Step 1: Analyzing controllers...")
            val controllers = controllerAnalyzer.findControllers(basePackage)
            logger.info("Found ${controllers.size} controllers")
            
            if (controllers.isEmpty()) {
                logger.warn("No controllers found. Please check the base package or ensure controllers exist.")
                return ApiDocumentation(
                    controllers = emptyList(),
                    requestModels = emptyList(),
                    responseModels = emptyList(),
                    exceptions = emptyList()
                )
            }
            
            // 2단계: Request/Response 타입들 추출
            logger.info("Step 2: Extracting Request/Response types...")
            val (requestTypes, responseTypes) = dependencyTracker.extractRequestResponseTypes(
                controllers, basePackage
            )
            logger.info("Found ${requestTypes.size} request types and ${responseTypes.size} response types")
            
            // 3단계: 의존성 타입들 추가 수집 (선택적)
            val finalRequestTypes = if (includeTransitiveDependencies && requestTypes.isNotEmpty()) {
                logger.info("Step 3a: Collecting transitive dependencies for request types...")
                dependencyTracker.collectDependentTypes(requestTypes, basePackage, maxDependencyDepth)
            } else {
                requestTypes
            }
            
            val finalResponseTypes = if (includeTransitiveDependencies && responseTypes.isNotEmpty()) {
                logger.info("Step 3b: Collecting transitive dependencies for response types...")
                dependencyTracker.collectDependentTypes(responseTypes, basePackage, maxDependencyDepth)
            } else {
                responseTypes
            }
            
            // 4단계: 사용자 정의 예외들 추출
            logger.info("Step 4: Extracting custom exceptions...")
            val exceptions = exceptionExtractor.extractExceptions(controllers, basePackage)
            logger.info("Found ${exceptions.size} custom exceptions")
            
            // 5단계: 컨트롤러 엔드포인트에 예외 정보 연결
            val controllersWithExceptions = linkExceptionsToEndpoints(controllers, exceptions)
            
            // 6단계: 결과 구성
            val apiDocumentation = ApiDocumentation(
                controllers = controllersWithExceptions,
                requestModels = finalRequestTypes,
                responseModels = finalResponseTypes,
                exceptions = exceptions
            )
            
            val endTime = System.currentTimeMillis()
            val duration = endTime - startTime
            
            logger.info("API documentation extraction completed in ${duration}ms")
            logger.info("Summary: ${apiDocumentation.getStatistics()}")
            
            return apiDocumentation
            
        } catch (e: Exception) {
            logger.error("Failed to extract API documentation", e)
            throw RuntimeException("API documentation extraction failed: ${e.message}", e)
        }
    }
    
    /**
     * 추출된 API 문서 정보를 JSON 파일로 저장
     */
    fun saveToJsonFile(apiDocumentation: ApiDocumentation, outputPath: String = "api-documentation.json"): File {
        logger.info("Saving API documentation to JSON file: $outputPath")
        
        val outputFile = File(outputPath)
        jsonMapper.writerWithDefaultPrettyPrinter()
            .writeValue(outputFile, apiDocumentation)
        
        logger.info("API documentation saved to: ${outputFile.absolutePath}")
        return outputFile
    }
    
    /**
     * 추출된 API 문서 정보를 YAML 파일로 저장
     */
    fun saveToYamlFile(apiDocumentation: ApiDocumentation, outputPath: String = "api-documentation.yaml"): File {
        logger.info("Saving API documentation to YAML file: $outputPath")
        
        val outputFile = File(outputPath)
        yamlMapper.writeValue(outputFile, apiDocumentation)
        
        logger.info("API documentation saved to: ${outputFile.absolutePath}")
        return outputFile
    }
    
    /**
     * 관련 파일들을 지정된 디렉토리에 복사
     */
    fun copyRelevantFiles(
        apiDocumentation: ApiDocumentation, 
        outputDirectory: String = "extracted-files"
    ): File {
        logger.info("Copying relevant files to directory: $outputDirectory")
        
        val outputDir = File(outputDirectory)
        if (!outputDir.exists()) {
            outputDir.mkdirs()
        }
        
        val relevantFiles = apiDocumentation.getAllRelevantFiles()
        var copiedCount = 0
        
        relevantFiles.forEach { filePath ->
            val sourceFile = File(filePath)
            if (sourceFile.exists()) {
                try {
                    val targetFile = File(outputDir, sourceFile.name)
                    sourceFile.copyTo(targetFile, overwrite = true)
                    copiedCount++
                    logger.debug("Copied: ${sourceFile.path} -> ${targetFile.path}")
                } catch (e: Exception) {
                    logger.warn("Failed to copy file ${sourceFile.path}: ${e.message}")
                }
            } else {
                logger.warn("Source file not found: $filePath")
            }
        }
        
        logger.info("Copied $copiedCount out of ${relevantFiles.size} relevant files")
        return outputDir
    }
    
    /**
     * 추출 결과를 마크다운 보고서로 생성
     */
    fun generateMarkdownReport(
        apiDocumentation: ApiDocumentation,
        outputPath: String = "api-documentation-report.md"
    ): File {
        logger.info("Generating markdown report: $outputPath")
        
        val report = buildString {
            appendLine("# API 문서 추출 보고서")
            appendLine()
            appendLine("생성일시: ${apiDocumentation.extractedAt}")
            appendLine()
            
            // 통계 정보
            val stats = apiDocumentation.getStatistics()
            appendLine("## 추출 통계")
            appendLine()
            appendLine("| 구분 | 개수 |")
            appendLine("|------|------|")
            stats.forEach { (key, value) ->
                val koreanKey = when (key) {
                    "controllers" -> "컨트롤러"
                    "requestModels" -> "Request 모델"
                    "responseModels" -> "Response 모델"
                    "exceptions" -> "사용자 정의 예외"
                    "totalFiles" -> "총 파일 수"
                    else -> key
                }
                appendLine("| $koreanKey | $value |")
            }
            appendLine()
            
            // 컨트롤러 목록
            if (apiDocumentation.controllers.isNotEmpty()) {
                appendLine("## 컨트롤러 목록")
                appendLine()
                apiDocumentation.controllers.forEach { controller ->
                    appendLine("### ${controller.className}")
                    appendLine("- **패키지**: ${controller.packageName}")
                    appendLine("- **파일**: ${controller.filePath}")
                    appendLine("- **베이스 경로**: ${controller.baseMapping ?: "/"}")
                    appendLine("- **엔드포인트 수**: ${controller.endpoints.size}")
                    appendLine()
                    
                    if (controller.endpoints.isNotEmpty()) {
                        appendLine("#### 엔드포인트")
                        controller.endpoints.forEach { endpoint ->
                            appendLine("- **${endpoint.httpMethod}** `${endpoint.path}` - ${endpoint.methodName}")
                        }
                        appendLine()
                    }
                }
            }
            
            // Request 모델 목록
            if (apiDocumentation.requestModels.isNotEmpty()) {
                appendLine("## Request 모델 목록")
                appendLine()
                apiDocumentation.requestModels.forEach { model ->
                    appendLine("### ${model.typeName}")
                    appendLine("- **패키지**: ${model.packageName}")
                    appendLine("- **파일**: ${model.filePath}")
                    if (model.fields.isNotEmpty()) {
                        appendLine("- **필드**:")
                        model.fields.forEach { field ->
                            appendLine("  - `${field.name}`: ${field.type}")
                        }
                    }
                    appendLine()
                }
            }
            
            // Response 모델 목록  
            if (apiDocumentation.responseModels.isNotEmpty()) {
                appendLine("## Response 모델 목록")
                appendLine()
                apiDocumentation.responseModels.forEach { model ->
                    appendLine("### ${model.typeName}")
                    appendLine("- **패키지**: ${model.packageName}")
                    appendLine("- **파일**: ${model.filePath}")
                    if (model.fields.isNotEmpty()) {
                        appendLine("- **필드**:")
                        model.fields.forEach { field ->
                            appendLine("  - `${field.name}`: ${field.type}")
                        }
                    }
                    appendLine()
                }
            }
            
            // 예외 목록
            if (apiDocumentation.exceptions.isNotEmpty()) {
                appendLine("## 사용자 정의 예외 목록")
                appendLine()
                apiDocumentation.exceptions.forEach { exception ->
                    appendLine("### ${exception.className}")
                    appendLine("- **패키지**: ${exception.packageName}")
                    appendLine("- **파일**: ${exception.filePath}")
                    appendLine("- **상속**: ${exception.superException}")
                    if (exception.httpStatus != null) {
                        appendLine("- **HTTP 상태**: ${exception.httpStatus}")
                    }
                    if (exception.errorCode != null) {
                        appendLine("- **에러 코드**: ${exception.errorCode}")
                    }
                    if (exception.thrownBy.isNotEmpty()) {
                        appendLine("- **발생 위치**: ${exception.thrownBy.joinToString(", ")}")
                    }
                    appendLine()
                }
            }
            
            // 파일 목록
            appendLine("## 관련 파일 목록")
            appendLine()
            val allFiles = apiDocumentation.getAllRelevantFiles().sorted()
            allFiles.forEach { filePath ->
                appendLine("- `$filePath`")
            }
        }
        
        val outputFile = File(outputPath)
        outputFile.writeText(report)
        
        logger.info("Markdown report generated: ${outputFile.absolutePath}")
        return outputFile
    }
    
    /**
     * 간단한 추출 작업 (현재 프로젝트 대상)
     */
    fun extractFromCurrentProject(basePackage: String = "com.naver.booking"): ApiDocumentation {
        return extractApiDocumentation(
            projectPath = ".",
            basePackage = basePackage,
            includeTransitiveDependencies = true,
            maxDependencyDepth = 2
        )
    }
    
    /**
     * 결과를 모든 형식으로 저장 (JSON, YAML, 마크다운 보고서, 파일 복사)
     */
    fun extractAndSaveAll(
        basePackage: String = "com.naver.booking",
        outputDirectory: String = "api-documentation-output"
    ): Map<String, File> {
        logger.info("Starting complete extraction and save process")
        
        // 출력 디렉토리 생성
        val outputDir = File(outputDirectory)
        if (!outputDir.exists()) {
            outputDir.mkdirs()
        }
        
        // API 문서 추출
        val apiDoc = extractFromCurrentProject(basePackage)
        
        // 모든 형식으로 저장
        val results = mutableMapOf<String, File>()
        
        try {
            results["json"] = saveToJsonFile(apiDoc, "$outputDirectory/api-documentation.json")
            results["yaml"] = saveToYamlFile(apiDoc, "$outputDirectory/api-documentation.yaml")
            results["markdown"] = generateMarkdownReport(apiDoc, "$outputDirectory/report.md")
            results["files"] = copyRelevantFiles(apiDoc, "$outputDirectory/extracted-files")
            
            logger.info("All documentation files generated successfully in: ${outputDir.absolutePath}")
            
        } catch (e: Exception) {
            logger.error("Failed to save documentation files", e)
            throw RuntimeException("Failed to save documentation: ${e.message}", e)
        }
        
        return results
    }
    
    /**
     * 컨트롤러 엔드포인트에 예외 정보를 연결
     */
    private fun linkExceptionsToEndpoints(
        controllers: List<ControllerInfo>,
        exceptions: List<ExceptionInfo>
    ): List<ControllerInfo> {
        logger.info("Linking exceptions to controller endpoints...")
        
        // 예외별 발생 위치 맵 생성 (클래스명.메서드명 -> 예외명들)
        val methodToExceptions = mutableMapOf<String, MutableList<String>>()
        
        exceptions.forEach { exception ->
            exception.thrownBy.forEach { location ->
                methodToExceptions.computeIfAbsent(location) { mutableListOf() }
                    .add(exception.className)
            }
        }
        
        logger.debug("Method to exceptions map: $methodToExceptions")
        
        // 각 컨트롤러의 엔드포인트에 예외 정보 연결
        return controllers.map { controller ->
            val updatedEndpoints = controller.endpoints.map { endpoint ->
                val methodLocation = "${controller.className}.${endpoint.methodName}"
                val endpointExceptions = methodToExceptions[methodLocation] ?: emptyList()
                
                logger.debug("Endpoint ${endpoint.methodName} exceptions: $endpointExceptions")
                
                endpoint.copy(throwsExceptions = endpointExceptions)
            }
            
            controller.copy(endpoints = updatedEndpoints)
        }
    }
} 