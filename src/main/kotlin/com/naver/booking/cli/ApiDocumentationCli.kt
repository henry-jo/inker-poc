package com.naver.booking.cli

import com.naver.booking.extractor.ApiDocumentationExtractor
import org.springframework.boot.CommandLineRunner
import org.springframework.stereotype.Component
import org.slf4j.LoggerFactory

/**
 * API 문서 추출 도구 CLI 인터페이스
 */
@Component
class ApiDocumentationCli(
    private val apiDocumentationExtractor: ApiDocumentationExtractor
) : CommandLineRunner {
    
    private val logger = LoggerFactory.getLogger(ApiDocumentationCli::class.java)
    
    override fun run(vararg args: String?) {
        if (args.isEmpty() || args[0].isNullOrEmpty()) {
            printUsage()
            return
        }
        
        val command = args[0]!!.lowercase()
        
        when (command) {
            "extract" -> handleExtractCommand(args)
            "help", "-h", "--help" -> printUsage()
            else -> {
                logger.error("Unknown command: $command")
                printUsage()
            }
        }
    }
    
    private fun handleExtractCommand(args: Array<out String?>) {
        try {
            val basePackage = args.getOrNull(1) ?: "com.naver.booking"
            val outputDir = args.getOrNull(2) ?: "api-documentation-output"
            
            logger.info("Starting API documentation extraction...")
            logger.info("Base package: $basePackage")
            logger.info("Output directory: $outputDir")
            
            val results = apiDocumentationExtractor.extractAndSaveAll(
                basePackage = basePackage,
                outputDirectory = outputDir
            )
            
            logger.info("API documentation extraction completed successfully!")
            logger.info("Generated files:")
            results.forEach { (type, file) ->
                logger.info("  $type: ${file.absolutePath}")
            }
            
        } catch (e: Exception) {
            logger.error("API documentation extraction failed: ${e.message}", e)
            System.exit(1)
        }
    }
    
    private fun printUsage() {
        val usage = """
            |
            |API 문서 추출 도구 (Inker PoC)
            |================================
            |
            |사용법: java -jar inker-poc.jar [command] [options]
            |
            |Commands:
            |  extract [basePackage] [outputDir]  - API 문서 추출 및 저장
            |  help                               - 도움말 표시
            |
            |Examples:
            |  java -jar inker-poc.jar extract com.naver.booking output
            |  java -jar inker-poc.jar extract com.example.api
            |  java -jar inker-poc.jar extract
            |
            |Arguments:
            |  basePackage  - 스캔할 베이스 패키지 (기본값: com.naver.booking)
            |  outputDir    - 출력 디렉토리 (기본값: api-documentation-output)
            |
            |Output:
            |  - api-documentation.json    : JSON 형태의 추출 결과
            |  - api-documentation.yaml    : YAML 형태의 추출 결과  
            |  - report.md                 : 마크다운 보고서
            |  - extracted-files/          : 관련 소스 파일들 복사본
            |
        """.trimMargin()
        
        println(usage)
    }
} 