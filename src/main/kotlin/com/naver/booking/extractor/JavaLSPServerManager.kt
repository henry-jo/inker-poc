package com.naver.booking.extractor

import org.slf4j.LoggerFactory
import org.springframework.stereotype.Component
import java.io.*
import java.util.concurrent.TimeUnit
import com.fasterxml.jackson.databind.ObjectMapper
import com.fasterxml.jackson.databind.JsonNode
import jakarta.annotation.PreDestroy

/**
 * Eclipse JDT Language Server 관리 및 LSP 통신 (Java 전용)
 */
@Component
class JavaLSPServerManager {
    
    private val logger = LoggerFactory.getLogger(JavaLSPServerManager::class.java)
    private val objectMapper = ObjectMapper()
    
    private var lspProcess: Process? = null
    private var lspWriter: PrintWriter? = null
    private var lspReader: BufferedReader? = null
    private var isServerRunning = false
    private var requestId = 1
    
    /**
     * Eclipse JDT Language Server 시작
     */
    fun startServer(): Boolean {
        if (isServerRunning) {
            logger.debug("Java LSP server is already running")
            return true
        }
        
        try {
            // Eclipse JDT Language Server 실행 파일 찾기
            val serverPath = findJavaLanguageServer()
            if (serverPath == null) {
                logger.warn("Eclipse JDT Language Server not found. Attempting to install...")
                return installAndStartServer()
            }
            
            logger.info("Starting Eclipse JDT Language Server from: $serverPath")
            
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
                logger.info("Eclipse JDT Language Server started successfully")
                return true
            } else {
                stopServer()
                return false
            }
            
        } catch (e: Exception) {
            logger.error("Failed to start Eclipse JDT Language Server: ${e.message}")
            return false
        }
    }
    
    /**
     * Eclipse JDT Language Server 찾기
     */
    private fun findJavaLanguageServer(): String? {
        val possiblePaths = listOf(
            // VS Code 확장에서 설치된 경우
            System.getProperty("user.home") + "/.vscode/extensions/redhat.java-*/server/plugins/org.eclipse.equinox.launcher_*.jar",
            // Manual 설치
            "./jdt-language-server/plugins/org.eclipse.equinox.launcher_*.jar",
            // Homebrew 설치 (macOS)
            "/opt/homebrew/Cellar/jdtls/*/libexec/plugins/org.eclipse.equinox.launcher_*.jar",
            // Linux package manager
            "/usr/share/java/jdtls/plugins/org.eclipse.equinox.launcher_*.jar"
        )
        
        for (pathPattern in possiblePaths) {
            try {
                val file = File(pathPattern.replace("*", ""))
                val parentDir = file.parentFile
                if (parentDir?.exists() == true) {
                    val matchingFiles = parentDir.listFiles { _, name ->
                        name.startsWith("org.eclipse.equinox.launcher_") && name.endsWith(".jar")
                    }
                    if (matchingFiles?.isNotEmpty() == true) {
                        return createJavaCommand(matchingFiles[0].absolutePath)
                    }
                }
            } catch (e: Exception) {
                // 무시하고 다음 경로 시도
            }
        }
        
        return null
    }
    
    /**
     * Java LSP 서버 실행 명령어 생성
     */
    private fun createJavaCommand(launcherJarPath: String): String {
        val workspaceDir = System.getProperty("user.dir")
        val configDir = "$workspaceDir/.jdt-ls-config"
        val dataDir = "$workspaceDir/.jdt-ls-workspace"
        
        return listOf(
            "java",
            "-Declipse.application=org.eclipse.jdt.ls.core.id1",
            "-Dosgi.bundles.defaultStartLevel=4",
            "-Declipse.product=org.eclipse.jdt.ls.core.product",
            "-Dlog.level=ALL",
            "-noverify",
            "-Xmx1G",
            "-jar", launcherJarPath,
            "-configuration", configDir,
            "-data", dataDir
        ).joinToString(" ")
    }
    
    /**
     * Eclipse JDT Language Server 설치 시도
     */
    private fun installAndStartServer(): Boolean {
        try {
            logger.info("Attempting to download Eclipse JDT Language Server...")
            
            // wget이나 curl로 다운로드 시도
            val downloadCommands = listOf(
                arrayOf("wget", "-O", "jdt-language-server.tar.gz", 
                       "https://download.eclipse.org/jdtls/milestones/1.9.0/jdt-language-server-1.9.0-202203031534.tar.gz"),
                arrayOf("curl", "-L", "-o", "jdt-language-server.tar.gz",
                       "https://download.eclipse.org/jdtls/milestones/1.9.0/jdt-language-server-1.9.0-202203031534.tar.gz")
            )
            
            var downloadSuccess = false
            for (command in downloadCommands) {
                try {
                    val process = ProcessBuilder(*command).start()
                    val success = process.waitFor(60, TimeUnit.SECONDS)
                    if (success && process.exitValue() == 0) {
                        downloadSuccess = true
                        break
                    }
                } catch (e: Exception) {
                    logger.debug("Download command failed: ${command.joinToString(" ")}")
                }
            }
            
            if (downloadSuccess) {
                // 압축 해제
                val extractProcess = ProcessBuilder("tar", "-xzf", "jdt-language-server.tar.gz", "-C", "jdt-language-server")
                    .start()
                val extracted = extractProcess.waitFor(30, TimeUnit.SECONDS)
                
                if (extracted && extractProcess.exitValue() == 0) {
                    logger.info("Eclipse JDT Language Server installed successfully")
                    return startServer()
                }
            }
            
            logger.warn("Failed to install Eclipse JDT Language Server automatically")
            return false
            
        } catch (e: Exception) {
            logger.error("Failed to install Eclipse JDT Language Server: ${e.message}")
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
                            "callHierarchy" to mapOf<String, Any>("dynamicRegistration" to true),
                            "definition" to mapOf<String, Any>("dynamicRegistration" to true),
                            "references" to mapOf<String, Any>("dynamicRegistration" to true)
                        )
                    ),
                    "initializationOptions" to mapOf<String, Any>(
                        "bundles" to emptyList<String>(),
                        "workspaceFolders" to listOf(workspaceUri)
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
                
                logger.debug("Java LSP server initialized successfully")
                return true
            }
            
        } catch (e: Exception) {
            logger.error("Failed to initialize Java LSP server: ${e.message}")
        }
        
        return false
    }
    
    /**
     * 호출 계층 구조 조회
     */
    fun getCallHierarchy(filePath: String, line: Int, character: Int): List<CallHierarchyItem> {
        if (!isServerRunning) {
            logger.warn("Java LSP server is not running")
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
                    
                    // callHierarchy/outgoingCalls 요청 (이 메서드가 호출하는 것들)
                    val outgoingRequest = mapOf<String, Any>(
                        "jsonrpc" to "2.0",
                        "id" to requestId++,
                        "method" to "callHierarchy/outgoingCalls",
                        "params" to mapOf<String, Any>("item" to firstItem)
                    )
                    
                    sendRequest(outgoingRequest)
                    val outgoingResponse = readResponse()
                    
                    return parseCallHierarchyResponse(outgoingResponse)
                }
            }
            
        } catch (e: Exception) {
            logger.error("Failed to get call hierarchy from Java LSP: ${e.message}")
        }
        
        return emptyList()
    }
    
    /**
     * 호출 계층 응답 파싱
     */
    private fun parseCallHierarchyResponse(response: JsonNode?): List<CallHierarchyItem> {
        val results = mutableListOf<CallHierarchyItem>()
        
        response?.get("result")?.forEach { call ->
            val to = call["to"]
            val name = to["name"]?.asText() ?: ""
            val uri = to["uri"]?.asText() ?: ""
            val range = to["range"]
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
        
        logger.debug("Sent Java LSP request: ${request["method"]}")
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
            logger.debug("Received Java LSP response: ${jsonString.take(100)}...")
            
            return objectMapper.readTree(jsonString)
            
        } catch (e: Exception) {
            logger.error("Failed to read Java LSP response: ${e.message}")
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
            logger.info("Java LSP server stopped")
            
        } catch (e: Exception) {
            logger.warn("Error stopping Java LSP server: ${e.message}")
        }
    }
}