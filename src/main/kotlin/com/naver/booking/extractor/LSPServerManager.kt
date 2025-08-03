package com.naver.booking.extractor

import org.slf4j.LoggerFactory
import org.springframework.stereotype.Component
import java.io.*
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.Paths
import java.util.concurrent.TimeUnit
import com.fasterxml.jackson.databind.ObjectMapper
import com.fasterxml.jackson.databind.JsonNode
import jakarta.annotation.PreDestroy

/**
 * Kotlin Language Server 관리 및 LSP 통신
 */
@Component
class LSPServerManager {
    
    private val logger = LoggerFactory.getLogger(LSPServerManager::class.java)
    private val objectMapper = ObjectMapper()
    
    private var lspProcess: Process? = null
    private var lspWriter: PrintWriter? = null
    private var lspReader: BufferedReader? = null
    private var isServerRunning = false
    private var requestId = 1
    
    /**
     * Kotlin Language Server 시작
     */
    fun startServer(): Boolean {
        if (isServerRunning) {
            logger.debug("LSP server is already running")
            return true
        }
        
        try {
            // kotlin-language-server 실행 파일 찾기
            val serverPath = findKotlinLanguageServer()
            if (serverPath == null) {
                logger.warn("kotlin-language-server not found. Installing via npm...")
                return installAndStartServer()
            }
            
            logger.info("Starting kotlin-language-server from: $serverPath")
            
            // LSP 서버 프로세스 시작
            val processBuilder = ProcessBuilder(serverPath)
            processBuilder.redirectErrorStream(false)
            
            lspProcess = processBuilder.start()
            
            // 입출력 스트림 설정
            lspWriter = PrintWriter(OutputStreamWriter(lspProcess!!.outputStream, "UTF-8"), true)
            lspReader = BufferedReader(InputStreamReader(lspProcess!!.inputStream, "UTF-8"))
            
            // 초기화
            if (initializeServer()) {
                isServerRunning = true
                logger.info("Kotlin Language Server started successfully")
                return true
            } else {
                stopServer()
                return false
            }
            
        } catch (e: Exception) {
            logger.error("Failed to start Kotlin Language Server: ${e.message}")
            return false
        }
    }
    
    /**
     * kotlin-language-server 찾기
     */
    private fun findKotlinLanguageServer(): String? {
        val possiblePaths = listOf(
            // npm global 설치
            "/usr/local/bin/kotlin-language-server",
            System.getProperty("user.home") + "/.npm-global/bin/kotlin-language-server",
            // 직접 다운로드한 경우
            "./kotlin-language-server",
            // PATH에서 찾기
            "kotlin-language-server"
        )
        
        for (path in possiblePaths) {
            try {
                val file = File(path)
                if (file.exists() && file.canExecute()) {
                    return path
                }
                
                // PATH에서 찾기 시도
                val process = ProcessBuilder("which", "kotlin-language-server").start()
                process.waitFor(5, TimeUnit.SECONDS)
                if (process.exitValue() == 0) {
                    return "kotlin-language-server"
                }
            } catch (e: Exception) {
                // 무시하고 다음 경로 시도
            }
        }
        
        return null
    }
    
    /**
     * npm으로 kotlin-language-server 설치 후 시작
     */
    private fun installAndStartServer(): Boolean {
        try {
            logger.info("Installing kotlin-language-server via npm...")
            
            val installProcess = ProcessBuilder("npm", "install", "-g", "@fwcd/kotlin-language-server")
                .redirectErrorStream(true)
                .start()
            
            val installed = installProcess.waitFor(120, TimeUnit.SECONDS) // 2분 대기
            
            if (!installed || installProcess.exitValue() != 0) {
                logger.error("Failed to install kotlin-language-server")
                return false
            }
            
            logger.info("kotlin-language-server installed successfully")
            
            // 설치 후 다시 시작 시도
            return startServer()
            
        } catch (e: Exception) {
            logger.error("Failed to install kotlin-language-server: ${e.message}")
            return false
        }
    }
    
    /**
     * LSP 서버 초기화
     */
    private fun initializeServer(): Boolean {
        try {
            val workspaceUri = "file://" + System.getProperty("user.dir")
            
            // Initialize 요청
            val initRequest = mapOf<String, Any>(
                "jsonrpc" to "2.0",
                "id" to requestId++,
                "method" to "initialize",
                "params" to mapOf<String, Any>(
                    "processId" to ProcessHandle.current().pid(),
                    "rootUri" to workspaceUri,
                    "capabilities" to mapOf<String, Any>(
                        "textDocument" to mapOf<String, Any>(
                            "callHierarchy" to mapOf<String, Any>("dynamicRegistration" to true)
                        )
                    )
                )
            )
            
            sendRequest(initRequest)
            val response = readResponse()
            
            if (response?.has("result") == true) {
                // Initialized 알림
                val initializedNotification = mapOf<String, Any>(
                    "jsonrpc" to "2.0",
                    "method" to "initialized",
                    "params" to emptyMap<String, Any>()
                )
                sendRequest(initializedNotification)
                
                logger.debug("LSP server initialized successfully")
                return true
            }
            
        } catch (e: Exception) {
            logger.error("Failed to initialize LSP server: ${e.message}")
        }
        
        return false
    }
    
    /**
     * 호출 계층 구조 조회
     */
    fun getCallHierarchy(filePath: String, line: Int, character: Int): List<CallHierarchyItem> {
        if (!isServerRunning) {
            logger.warn("LSP server is not running")
            return emptyList()
        }
        
        try {
            val fileUri = "file://${File(filePath).absolutePath}"
            
            // textDocument/prepareCallHierarchy 요청
            val prepareRequest = mapOf<String, Any>(
                "jsonrpc" to "2.0",
                "id" to requestId++,
                "method" to "textDocument/prepareCallHierarchy",
                "params" to mapOf<String, Any>(
                    "textDocument" to mapOf<String, Any>("uri" to fileUri),
                    "position" to mapOf<String, Any>("line" to line, "character" to character)
                )
            )
            
            sendRequest(prepareRequest)
            val prepareResponse = readResponse()
            
            if (prepareResponse?.has("result") == true) {
                val items = prepareResponse["result"]
                if (items.isArray && items.size() > 0) {
                    val firstItem = items[0]
                    
                    // callHierarchy/incomingCalls 요청 (이 메서드를 호출하는 곳들)
                    val incomingRequest = mapOf<String, Any>(
                        "jsonrpc" to "2.0",
                        "id" to requestId++,
                        "method" to "callHierarchy/incomingCalls",
                        "params" to mapOf("item" to firstItem)
                    )
                    
                    sendRequest(incomingRequest)
                    val incomingResponse = readResponse()
                    
                    return parseCallHierarchyResponse(incomingResponse)
                }
            }
            
        } catch (e: Exception) {
            logger.error("Failed to get call hierarchy: ${e.message}")
        }
        
        return emptyList()
    }
    
    /**
     * 호출 계층 응답 파싱
     */
    private fun parseCallHierarchyResponse(response: JsonNode?): List<CallHierarchyItem> {
        val results = mutableListOf<CallHierarchyItem>()
        
        response?.get("result")?.forEach { call ->
            val from = call["from"]
            val name = from["name"]?.asText() ?: ""
            val uri = from["uri"]?.asText() ?: ""
            val range = from["range"]
            val line = range?.get("start")?.get("line")?.asInt() ?: 0
            val character = range?.get("start")?.get("character")?.asInt() ?: 0
            
            results.add(CallHierarchyItem(name, uri, line, character))
        }
        
        return results
    }
    
    /**
     * LSP 요청 전송
     */
    private fun sendRequest(request: Map<String, Any?>) {
        val json = objectMapper.writeValueAsString(request)
        val content = "Content-Length: ${json.toByteArray().size}\r\n\r\n$json"
        
        lspWriter?.print(content)
        lspWriter?.flush()
        
        logger.debug("Sent LSP request: ${request["method"]}")
    }
    
    /**
     * LSP 응답 읽기
     */
    private fun readResponse(): JsonNode? {
        try {
            // Content-Length 헤더 읽기
            val headerLine = lspReader?.readLine() ?: return null
            if (!headerLine.startsWith("Content-Length:")) {
                return null
            }
            
            val contentLength = headerLine.substringAfter(":").trim().toInt()
            
            // 빈 줄 건너뛰기
            lspReader?.readLine()
            
            // JSON 내용 읽기
            val jsonContent = CharArray(contentLength)
            lspReader?.read(jsonContent, 0, contentLength)
            
            val jsonString = String(jsonContent)
            logger.debug("Received LSP response: ${jsonString.take(100)}...")
            
            return objectMapper.readTree(jsonString)
            
        } catch (e: Exception) {
            logger.error("Failed to read LSP response: ${e.message}")
            return null
        }
    }
    
    /**
     * LSP 서버 종료
     */
    @PreDestroy
    fun stopServer() {
        try {
            if (isServerRunning) {
                // Shutdown 요청
                val shutdownRequest = mapOf<String, Any?>(
                    "jsonrpc" to "2.0",
                    "id" to requestId++,
                    "method" to "shutdown",
                    "params" to null
                )
                sendRequest(shutdownRequest)
                
                // Exit 알림
                val exitNotification = mapOf<String, Any?>(
                    "jsonrpc" to "2.0",
                    "method" to "exit",
                    "params" to null
                )
                sendRequest(exitNotification)
            }
            
            lspWriter?.close()
            lspReader?.close()
            lspProcess?.destroyForcibly()
            
            isServerRunning = false
            logger.info("LSP server stopped")
            
        } catch (e: Exception) {
            logger.warn("Error stopping LSP server: ${e.message}")
        }
    }
}

/**
 * 호출 계층 구조 항목
 */
data class CallHierarchyItem(
    val name: String,
    val uri: String,
    val line: Int,
    val character: Int
) {
    fun getFilePath(): String {
        return uri.removePrefix("file://")
    }
}