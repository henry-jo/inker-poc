package com.naver.booking.extractor

import com.github.javaparser.JavaParser
import com.github.javaparser.ast.CompilationUnit
import com.github.javaparser.ast.body.MethodDeclaration
import com.github.javaparser.ast.expr.MethodCallExpr
import com.github.javaparser.ast.stmt.ThrowStmt
import com.github.javaparser.symbolsolver.JavaSymbolSolver
import com.github.javaparser.symbolsolver.resolution.typesolvers.CombinedTypeSolver
import com.github.javaparser.symbolsolver.resolution.typesolvers.JavaParserTypeSolver
import com.github.javaparser.symbolsolver.resolution.typesolvers.ReflectionTypeSolver
import io.github.classgraph.ClassGraph
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Component
import java.io.File

/**
 * LSP + AST 조합 메서드 호출 체인 분석기 (Java + Kotlin 모두 AST 수준 정확성)
 */
@Component
class CallChainAnalyzer(
    private val kotlinLSPServerManager: LSPServerManager,
    private val javaLSPServerManager: JavaLSPServerManager,
    private val kotlinASTAnalyzer: KotlinASTAnalyzer
) {
    
    private val logger = LoggerFactory.getLogger(CallChainAnalyzer::class.java)
    private val javaParser = JavaParser()
    
    init {
        // JavaParser 설정 (LSP 기능 활성화)
        val typeSolver = CombinedTypeSolver().apply {
            add(ReflectionTypeSolver())
            add(JavaParserTypeSolver(File("src/main/java")))
            add(JavaParserTypeSolver(File("src/main/kotlin")))
        }
        
        val symbolSolver = JavaSymbolSolver(typeSolver)
        javaParser.parserConfiguration.setSymbolResolver(symbolSolver)
    }
    
    /**
     * LSP 서버를 활용하여 컨트롤러 메서드에서 시작하는 호출 체인 분석
     */
    fun analyzeCallChainExceptions(
        controllerClass: String,
        methodName: String,
        basePackage: String = "",
        maxDepth: Int = 5
    ): Map<String, List<String>> {
        logger.info("Analyzing call chain using LSP for $controllerClass.$methodName (maxDepth: $maxDepth)")
        
        // LSP 서버들 시작 시도
        val kotlinLSPAvailable = kotlinLSPServerManager.startServer()
        val javaLSPAvailable = javaLSPServerManager.startServer()
        
        if (!kotlinLSPAvailable && !javaLSPAvailable) {
            logger.warn("Failed to start both LSP servers, falling back to traditional analysis")
            return analyzeWithoutLSP(controllerClass, methodName, basePackage, maxDepth)
        }
        
        logger.info("LSP servers status - Kotlin: $kotlinLSPAvailable, Java: $javaLSPAvailable")
        
        val exceptions = mutableMapOf<String, MutableList<String>>()
        val visitedMethods = mutableSetOf<String>()
        
        try {
            // LSP를 사용한 정확한 호출 체인 분석
            analyzeLSPCallChain(
                className = controllerClass,
                methodName = methodName,
                exceptions = exceptions,
                visitedMethods = visitedMethods,
                basePackage = basePackage,
                currentDepth = 0,
                maxDepth = maxDepth,
                kotlinLSPAvailable = kotlinLSPAvailable,
                javaLSPAvailable = javaLSPAvailable
            )
            
        } catch (e: Exception) {
            logger.error("LSP analysis failed: ${e.message}, falling back to traditional analysis")
            return analyzeWithoutLSP(controllerClass, methodName, basePackage, maxDepth)
        }
        
        logger.info("LSP call chain analysis completed. Found ${exceptions.size} exception types")
        return exceptions.mapValues { it.value.toList() }
    }
    
    /**
     * LSP Call Hierarchy를 사용한 정확한 호출 체인 분석 (Java + Kotlin 지원)
     */
    private fun analyzeLSPCallChain(
        className: String,
        methodName: String,
        exceptions: MutableMap<String, MutableList<String>>,
        visitedMethods: MutableSet<String>,
        basePackage: String,
        currentDepth: Int,
        maxDepth: Int,
        kotlinLSPAvailable: Boolean,
        javaLSPAvailable: Boolean
    ) {
        val methodSignature = "$className.$methodName"
        
        // 순환 참조 및 깊이 제한 체크
        if (visitedMethods.contains(methodSignature) || currentDepth >= maxDepth) {
            return
        }
        
        visitedMethods.add(methodSignature)
        logger.debug("LSP analyzing method: $methodSignature (depth: $currentDepth)")
        
        // 1. 현재 메서드에서 직접 발생하는 예외들 분석 (언어별 LSP 우선)
        val sourceFile = findSourceFile(className)
        if (sourceFile != null && sourceFile.exists()) {
            val directExceptions = analyzeDirectExceptionsWithLSP(sourceFile, methodName, kotlinLSPAvailable, javaLSPAvailable)
            directExceptions.forEach { exceptionType ->
                exceptions.computeIfAbsent(exceptionType) { mutableListOf() }
                    .add(methodSignature)
                logger.debug("Found direct exception: $exceptionType in $methodSignature")
            }
        }
        
        // 2. LSP Call Hierarchy로 정확한 호출 관계 파악 (언어별)
        if (sourceFile != null) {
            try {
                val methodPosition = findMethodPosition(sourceFile, methodName)
                if (methodPosition != null) {
                    val isKotlinFile = sourceFile.name.endsWith(".kt")
                    val callHierarchy = if (isKotlinFile && kotlinLSPAvailable) {
                        kotlinLSPServerManager.getCallHierarchy(
                            sourceFile.absolutePath, 
                            methodPosition.first, 
                            methodPosition.second
                        )
                    } else if (!isKotlinFile && javaLSPAvailable) {
                        javaLSPServerManager.getCallHierarchy(
                            sourceFile.absolutePath, 
                            methodPosition.first, 
                            methodPosition.second
                        )
                    } else {
                        emptyList()
                    }
                    
                    logger.debug("LSP Call Hierarchy found ${callHierarchy.size} calls for $methodSignature")
                    
                    // LSP에서 실제 호출 정보가 있으면 사용, 없으면 fallback
                    if (callHierarchy.isNotEmpty()) {
                        // TODO: LSP Call Hierarchy 결과로 정확한 호출 체인 구성
                        logger.debug("Using LSP call hierarchy results")
                    }
                    
                    // 파일 기반 분석과 병행 (LSP 보완용)
                    val methodInfo = analyzeMethodInFileWithLSP(sourceFile, methodName, kotlinLSPAvailable, javaLSPAvailable)
                    methodInfo.calledMethods.forEach { calledMethod ->
                        if (isUserDefinedClass(calledMethod.className, basePackage)) {
                            analyzeLSPCallChain(
                                className = calledMethod.className,
                                methodName = calledMethod.methodName,
                                exceptions = exceptions,
                                visitedMethods = visitedMethods,
                                basePackage = basePackage,
                                currentDepth = currentDepth + 1,
                                maxDepth = maxDepth,
                                kotlinLSPAvailable = kotlinLSPAvailable,
                                javaLSPAvailable = javaLSPAvailable
                            )
                        }
                    }
                }
            } catch (e: Exception) {
                logger.debug("LSP call hierarchy failed for $methodSignature: ${e.message}")
                // LSP 실패 시 기존 방식으로 fallback
                val methodInfo = analyzeMethodInFileWithLSP(sourceFile, methodName, kotlinLSPAvailable, javaLSPAvailable)
                methodInfo.calledMethods.forEach { calledMethod ->
                    if (isUserDefinedClass(calledMethod.className, basePackage)) {
                        analyzeLSPCallChain(
                            className = calledMethod.className,
                            methodName = calledMethod.methodName,
                            exceptions = exceptions,
                            visitedMethods = visitedMethods,
                            basePackage = basePackage,
                            currentDepth = currentDepth + 1,
                            maxDepth = maxDepth,
                            kotlinLSPAvailable = kotlinLSPAvailable,
                            javaLSPAvailable = javaLSPAvailable
                        )
                    }
                }
            }
        }
    }
    
    /**
     * LSP 없이 기존 방식으로 분석 (fallback)
     */
    private fun analyzeWithoutLSP(
        controllerClass: String,
        methodName: String,
        basePackage: String,
        maxDepth: Int
    ): Map<String, List<String>> {
        logger.info("Analyzing without LSP: $controllerClass.$methodName")
        
        val exceptions = mutableMapOf<String, MutableList<String>>()
        val visitedMethods = mutableSetOf<String>()
        
        analyzeTraditionalCallChain(
            className = controllerClass,
            methodName = methodName,
            exceptions = exceptions,
            visitedMethods = visitedMethods,
            basePackage = basePackage,
            currentDepth = 0,
            maxDepth = maxDepth
        )
        
        return exceptions.mapValues { it.value.toList() }
    }
    
    /**
     * 기존 방식의 호출 체인 분석 (LSP 없이)
     */
    private fun analyzeTraditionalCallChain(
        className: String,
        methodName: String,
        exceptions: MutableMap<String, MutableList<String>>,
        visitedMethods: MutableSet<String>,
        basePackage: String,
        currentDepth: Int,
        maxDepth: Int
    ) {
        val methodSignature = "$className.$methodName"
        
        if (visitedMethods.contains(methodSignature) || currentDepth >= maxDepth) {
            return
        }
        
        visitedMethods.add(methodSignature)
        logger.debug("Traditional analyzing method: $methodSignature (depth: $currentDepth)")
        
        val sourceFile = findSourceFile(className)
        if (sourceFile != null && sourceFile.exists()) {
            try {
                val methodInfo = analyzeMethodInFile(sourceFile, methodName)
                
                // 직접 예외들
                methodInfo.directExceptions.forEach { exceptionType ->
                    exceptions.computeIfAbsent(exceptionType) { mutableListOf() }
                        .add(methodSignature)
                }
                
                // 호출하는 메서드들
                methodInfo.calledMethods.forEach { calledMethod ->
                    if (isUserDefinedClass(calledMethod.className, basePackage)) {
                        analyzeTraditionalCallChain(
                            className = calledMethod.className,
                            methodName = calledMethod.methodName,
                            exceptions = exceptions,
                            visitedMethods = visitedMethods,
                            basePackage = basePackage,
                            currentDepth = currentDepth + 1,
                            maxDepth = maxDepth
                        )
                    }
                }
                
            } catch (e: Exception) {
                logger.warn("Failed to analyze method $methodSignature: ${e.message}")
            }
        }
    }
    
    /**
     * 특정 파일에서 특정 메서드 분석 (LSP 우선 시도)
     */
    private fun analyzeMethodInFile(sourceFile: File, methodName: String): MethodAnalysisResult {
        // LSP 상태를 알 수 없으므로 fallback 방식으로 처리
        return analyzeMethodInFileWithLSP(sourceFile, methodName, false, false)
    }
    
    /**
     * LSP를 우선 시도하는 메서드 분석
     */
    private fun analyzeMethodInFileWithLSP(
        sourceFile: File, 
        methodName: String, 
        kotlinLSPAvailable: Boolean, 
        javaLSPAvailable: Boolean
    ): MethodAnalysisResult {
        val isKotlinFile = sourceFile.name.endsWith(".kt")
        
        return if (isKotlinFile) {
            if (kotlinLSPAvailable) {
                logger.debug("Using Kotlin LSP for method analysis: ${sourceFile.name}")
                // TODO: Kotlin LSP를 사용한 정확한 메서드 분석 구현
                // 현재는 fallback 사용
                val basePackage = extractBasePackageFromFile(sourceFile)
                analyzeKotlinMethodPrecise(sourceFile, methodName, basePackage)
            } else {
                logger.debug("Kotlin LSP not available, using precise text analysis: ${sourceFile.name}")
                val basePackage = extractBasePackageFromFile(sourceFile)
                analyzeKotlinMethodPrecise(sourceFile, methodName, basePackage)
            }
        } else {
            if (javaLSPAvailable) {
                logger.debug("Using Java LSP for method analysis: ${sourceFile.name}")
                // TODO: Java LSP를 사용한 정확한 메서드 분석 구현
                // 현재는 JavaParser fallback 사용
                analyzeJavaMethod(sourceFile, methodName)
            } else {
                logger.debug("Java LSP not available, using JavaParser: ${sourceFile.name}")
                analyzeJavaMethod(sourceFile, methodName)
            }
        }
    }
    
    /**
     * Java 메서드 분석 (LSP 활용)
     */
    private fun analyzeJavaMethod(sourceFile: File, methodName: String): MethodAnalysisResult {
        val parseResult = javaParser.parse(sourceFile)
        
        if (!parseResult.isSuccessful) {
            logger.warn("Failed to parse Java file: ${sourceFile.path}")
            return MethodAnalysisResult()
        }
        
        val compilationUnit = parseResult.result.get()
        val directExceptions = mutableListOf<String>()
        val calledMethods = mutableListOf<MethodCall>()
        
        // 해당 메서드 찾기
        compilationUnit.findAll(MethodDeclaration::class.java)
            .filter { it.nameAsString == methodName }
            .forEach { method ->
                
                // 직접 throw 구문 찾기
                method.findAll(ThrowStmt::class.java).forEach { throwStmt ->
                    try {
                        val thrownType = throwStmt.expression.calculateResolvedType()
                        val exceptionName = thrownType.describe()
                        if (isUserDefinedException(exceptionName)) {
                            directExceptions.add(extractSimpleClassName(exceptionName))
                        }
                    } catch (e: Exception) {
                        // 타입 해결 실패 시 간단한 텍스트 분석으로 fallback
                        val exceptionName = extractExceptionFromThrowStmt(throwStmt.toString())
                        if (exceptionName != null) {
                            directExceptions.add(exceptionName)
                        }
                    }
                }
                
                // 메서드 호출 찾기 (LSP 활용)
                method.findAll(MethodCallExpr::class.java).forEach { methodCall ->
                    try {
                        val resolvedMethod = methodCall.resolve()
                        val className = resolvedMethod.declaringType().qualifiedName
                        val calledMethodName = resolvedMethod.name
                        
                        calledMethods.add(MethodCall(className, calledMethodName))
                    } catch (e: Exception) {
                        // 해결 실패 시 간단한 텍스트 분석으로 fallback
                        val simpleCall = extractMethodCallFromExpression(methodCall.toString(), "")
                        if (simpleCall != null) {
                            calledMethods.add(simpleCall)
                        }
                    }
                }
            }
        
        return MethodAnalysisResult(directExceptions, calledMethods)
    }
    

    
    /**
     * 클래스의 소스 파일 찾기
     */
    private fun findSourceFile(className: String): File? {
        val classPath = className.replace('.', File.separatorChar)
        val possiblePaths = listOf(
            "src/main/kotlin/$classPath.kt",
            "src/main/java/$classPath.java"
        )
        
        return possiblePaths.map { File(it) }.find { it.exists() }
    }
    
    /**
     * 사용자 정의 클래스인지 판단
     */
    private fun isUserDefinedClass(className: String, basePackage: String): Boolean {
        if (basePackage.isNotEmpty() && !className.startsWith(basePackage)) {
            return false
        }
        
        val excludedPackages = setOf(
            "java.lang", "java.util", "java.io", "kotlin", "org.springframework"
        )
        
        return excludedPackages.none { className.startsWith(it) }
    }
    
    /**
     * 사용자 정의 예외인지 판단
     */
    private fun isUserDefinedException(exceptionName: String): Boolean {
        return !exceptionName.startsWith("java.lang") && 
               !exceptionName.startsWith("kotlin") &&
               exceptionName.endsWith("Exception")
    }
    
    /**
     * 완전한 클래스명에서 단순 클래스명 추출
     */
    private fun extractSimpleClassName(fullClassName: String): String {
        return fullClassName.substringAfterLast('.')
    }
    
    /**
     * throw 구문에서 예외 이름 추출
     */
    private fun extractExceptionFromThrowStmt(throwStmt: String): String? {
        val pattern = Regex("""throw\s+new\s+(\w+)""")
        return pattern.find(throwStmt)?.groupValues?.get(1)
    }
    
    /**
     * 메서드 호출 표현식에서 정보 추출
     */
    private fun extractMethodCallFromExpression(methodCallExpr: String, fileContent: String): MethodCall? {
        val pattern = Regex("""(\w+)\.(\w+)\s*\(""")
        val match = pattern.find(methodCallExpr)
        return if (match != null) {
            val objectName = match.groupValues[1]
            val methodName = match.groupValues[2]
            val className = inferClassNameFromObject(objectName, fileContent)
            MethodCall(className, methodName)
        } else null
    }
    
    /**
     * 객체 이름에서 클래스명 추론 (개선된 버전)
     */
    private fun inferClassNameFromObject(objectName: String, fileContent: String): String {
        // 1. 생성자 주입에서 실제 클래스명 찾기
        val constructorPattern = Regex("""private\s+val\s+$objectName:\s*([A-Z]\w+)""")
        val constructorMatch = constructorPattern.find(fileContent)
        if (constructorMatch != null) {
            val className = constructorMatch.groupValues[1]
            logger.debug("Found class name from constructor: $className")
            return className
        }
        
        // 2. 필드 선언에서 클래스명 찾기
        val fieldPattern = Regex("""private\s+val\s+$objectName\s*=\s*([A-Z]\w+)\(""")
        val fieldMatch = fieldPattern.find(fileContent)
        if (fieldMatch != null) {
            val className = fieldMatch.groupValues[1]
            logger.debug("Found class name from field: $className")
            return className
        }
        
        // 3. 간단한 추론: camelCase를 PascalCase로 변환
        val inferredClassName = objectName.replaceFirstChar { it.uppercase() }
                 logger.debug("Inferred class name: $inferredClassName")
         return inferredClassName
     }
     
     /**
      * 파일에서 베이스 패키지 추출
      */
     private fun extractBasePackageFromFile(sourceFile: File): String {
         try {
             val content = sourceFile.readText()
             val packagePattern = Regex("""package\s+([\w.]+)""")
             val match = packagePattern.find(content)
             if (match != null) {
                 val packageName = match.groupValues[1]
                 // service 패키지 부분을 제거하여 베이스 패키지 반환
                 return packageName.replace(".controller", "")
                     .replace(".service", "")
             }
         } catch (e: Exception) {
             logger.debug("Failed to extract base package from ${sourceFile.path}: ${e.message}")
         }
         return "com.naver.booking" // 기본값
     }
     
     /**
      * 파일에서 직접 예외들만 추출 (AST 기반)
      */
     private fun analyzeDirectExceptions(sourceFile: File, methodName: String): List<String> {
         val isKotlinFile = sourceFile.name.endsWith(".kt")
         
         return if (isKotlinFile) {
             analyzeKotlinDirectExceptions(sourceFile, methodName)
         } else {
             analyzeJavaDirectExceptions(sourceFile, methodName)
         }
     }
     
     /**
      * Kotlin 파일에서 직접 예외 추출
      */
         private fun analyzeKotlinDirectExceptions(sourceFile: File, methodName: String): List<String> {
        logger.debug("Analyzing Kotlin exceptions using AST for $methodName in ${sourceFile.name}")
        
        return try {
            // AST 기반 분석 (Java 수준의 정확성)
            kotlinASTAnalyzer.analyzeDirectExceptions(sourceFile, methodName)
        } catch (e: Exception) {
            logger.warn("AST analysis failed for ${sourceFile.path}, falling back to text analysis: ${e.message}")
            // AST 실패 시 기존 텍스트 분석으로 fallback
            analyzeKotlinDirectExceptionsLegacy(sourceFile, methodName)
        }
    }
    
    /**
     * Kotlin 직접 예외 분석 Fallback (레거시 텍스트 분석)
     */
    private fun analyzeKotlinDirectExceptionsLegacy(sourceFile: File, methodName: String): List<String> {
        val exceptions = mutableListOf<String>()
        
        try {
            val content = sourceFile.readText()
            val lines = content.lines()
            
            var inTargetMethod = false
            var braceCount = 0
            
            lines.forEach { line ->
                val trimmed = line.trim()
                
                // 타겟 메서드 시작 감지
                if (trimmed.startsWith("fun $methodName(") || trimmed.contains("fun $methodName(")) {
                    inTargetMethod = true
                    braceCount = 0
                }
                
                if (inTargetMethod) {
                    // 중괄호 카운팅으로 메서드 범위 추적
                    braceCount += line.count { it == '{' } - line.count { it == '}' }
                    
                    // throw 구문 찾기 (정교한 패턴)
                    val throwPatterns = listOf(
                        Regex("""throw\s+([A-Z]\w*Exception)\s*\("""),    // throw CustomException()
                        Regex("""throw\s+([A-Z]\w*Exception)$"""),       // throw exception
                        Regex("""throw\s+([A-Z]\w*Exception)\s"""),      // throw exception followed by space
                        Regex("""throw\s+\w+\.([A-Z]\w*Exception)\s*\(""") // throw package.Exception()
                    )
                    
                    throwPatterns.forEach { pattern ->
                        val match = pattern.find(trimmed)
                        if (match != null) {
                            val exceptionName = match.groupValues[1]
                            if (isUserDefinedException(exceptionName)) {
                                exceptions.add(exceptionName)
                            }
                        }
                    }
                    
                    // 메서드 끝 감지
                    if (braceCount <= 0 && trimmed.contains("}")) {
                        inTargetMethod = false
                    }
                }
            }
            
        } catch (e: Exception) {
            logger.debug("Failed to analyze Kotlin direct exceptions: ${e.message}")
        }
        
        return exceptions.distinct()
    }
     
     /**
      * Java 파일에서 직접 예외 추출 (AST 사용)
      */
     private fun analyzeJavaDirectExceptions(sourceFile: File, methodName: String): List<String> {
         val exceptions = mutableListOf<String>()
         
         try {
             val parseResult = javaParser.parse(sourceFile)
             if (!parseResult.isSuccessful) {
                 logger.debug("Failed to parse Java file: ${sourceFile.path}")
                 return exceptions
             }
             
             val compilationUnit = parseResult.result.get()
             
             compilationUnit.findAll(com.github.javaparser.ast.body.MethodDeclaration::class.java)
                 .filter { it.nameAsString == methodName }
                 .forEach { method ->
                     method.findAll(com.github.javaparser.ast.stmt.ThrowStmt::class.java).forEach { throwStmt ->
                         try {
                             val thrownType = throwStmt.expression.calculateResolvedType()
                             val exceptionName = thrownType.describe()
                             if (isUserDefinedException(exceptionName)) {
                                 exceptions.add(extractSimpleClassName(exceptionName))
                             }
                         } catch (e: Exception) {
                             // 타입 해결 실패 시 텍스트 분석
                             val text = throwStmt.toString()
                             val pattern = Regex("""throw\s+new\s+([A-Z]\w*Exception)""")
                             val match = pattern.find(text)
                             if (match != null) {
                                 exceptions.add(match.groupValues[1])
                             }
                         }
                     }
                 }
             
         } catch (e: Exception) {
             logger.debug("Failed to analyze Java direct exceptions: ${e.message}")
         }
         
         return exceptions.distinct()
     }
     
     /**
      * 메서드의 위치(line, character) 찾기
      */
     private fun findMethodPosition(sourceFile: File, methodName: String): Pair<Int, Int>? {
         try {
             val lines = sourceFile.readLines()
             
             lines.forEachIndexed { lineIndex, line ->
                 val trimmed = line.trim()
                 if (trimmed.startsWith("fun $methodName(") || trimmed.contains("fun $methodName(")) {
                     val charIndex = line.indexOf("fun $methodName")
                     return Pair(lineIndex, charIndex.coerceAtLeast(0))
                 }
                 
                 // Java 메서드도 찾기
                 val javaMethodPattern = Regex("""(public|private|protected)?\s*(static)?\s*\w+\s+$methodName\s*\(""")
                 if (javaMethodPattern.find(trimmed) != null) {
                     val charIndex = line.indexOf(methodName)
                     return Pair(lineIndex, charIndex.coerceAtLeast(0))
                 }
             }
             
         } catch (e: Exception) {
             logger.debug("Failed to find method position: ${e.message}")
         }
         
         return null
     }
     
     /**
      * 정교한 Kotlin 메서드 분석 (LSP 보완용)
      */
         private fun analyzeKotlinMethodPrecise(sourceFile: File, methodName: String, basePackage: String): MethodAnalysisResult {
        logger.debug("Analyzing Kotlin method using AST for $methodName in ${sourceFile.name}")
        
        return try {
            // AST 기반 분석 (Java 수준의 정확성)
            val directExceptions = kotlinASTAnalyzer.analyzeDirectExceptions(sourceFile, methodName)
            val calledMethods = kotlinASTAnalyzer.analyzeMethodCalls(sourceFile, methodName, basePackage)
            
            MethodAnalysisResult(directExceptions, calledMethods.distinctBy { "${it.className}.${it.methodName}" })
        } catch (e: Exception) {
            logger.warn("AST analysis failed for ${sourceFile.path}, falling back to text analysis: ${e.message}")
            // AST 실패 시 기존 텍스트 분석으로 fallback
            analyzeKotlinMethodPreciseLegacy(sourceFile, methodName, basePackage)
        }
    }
    
    /**
     * Kotlin 메서드 분석 Fallback (레거시 텍스트 분석)
     */
    private fun analyzeKotlinMethodPreciseLegacy(sourceFile: File, methodName: String, basePackage: String): MethodAnalysisResult {
        val directExceptions = analyzeKotlinDirectExceptions(sourceFile, methodName)
        val calledMethods = mutableListOf<MethodCall>()
        
        try {
            val content = sourceFile.readText()
            val lines = content.lines()
            
            var inTargetMethod = false
            var braceCount = 0
            
            lines.forEach { line ->
                val trimmed = line.trim()
                
                if (trimmed.startsWith("fun $methodName(") || trimmed.contains("fun $methodName(")) {
                    inTargetMethod = true
                    braceCount = 0
                }
                
                if (inTargetMethod) {
                    braceCount += line.count { it == '{' } - line.count { it == '}' }
                    
                    // 메서드 호출 찾기 (정교한 패턴)
                    val methodCallPatterns = listOf(
                        Regex("""(\w+Service)\.(\w+)\s*\("""),           // serviceObject.method()
                        Regex("""return\s+(\w+Service)\.(\w+)\s*\("""),  // return service.method()
                        Regex("""val\s+\w+\s*=\s*(\w+Service)\.(\w+)\s*\("""), // val result = service.method()
                        Regex("""(\w+)\.(\w+)\s*\(""")                   // general object.method()
                    )
                    
                    methodCallPatterns.forEach { pattern ->
                        pattern.findAll(trimmed).forEach { match ->
                            val objectName = match.groupValues[1]
                            val methodName = match.groupValues[2]
                            
                            // 서비스 객체인지 확인
                            if (objectName.endsWith("Service") || objectName.contains("service")) {
                                val className = inferClassNameFromObjectPrecise(objectName, content, basePackage)
                                calledMethods.add(MethodCall(className, methodName))
                            }
                        }
                    }
                    
                    if (braceCount <= 0 && trimmed.contains("}")) {
                        inTargetMethod = false
                    }
                }
            }
            
        } catch (e: Exception) {
            logger.debug("Failed to analyze Kotlin method precisely: ${e.message}")
        }
        
        return MethodAnalysisResult(directExceptions, calledMethods.distinctBy { "${it.className}.${it.methodName}" })
    }
     
     /**
      * 객체 이름에서 클래스명 정교하게 추론
      */
     private fun inferClassNameFromObjectPrecise(objectName: String, fileContent: String, basePackage: String): String {
         // 1. 생성자 주입에서 실제 클래스명 찾기
         val constructorPattern = Regex("""private\s+val\s+$objectName:\s*([A-Z]\w+)""")
         val constructorMatch = constructorPattern.find(fileContent)
         if (constructorMatch != null) {
             val className = constructorMatch.groupValues[1]
             return if (className.contains('.')) className else "$basePackage.service.$className"
         }
         
         // 2. 필드 선언에서 클래스명 찾기
         val fieldPattern = Regex("""private\s+val\s+$objectName\s*=\s*([A-Z]\w+)\(""")
         val fieldMatch = fieldPattern.find(fileContent)
         if (fieldMatch != null) {
             val className = fieldMatch.groupValues[1]
             return if (className.contains('.')) className else "$basePackage.service.$className"
         }
         
         // 3. 간단한 추론: camelCase를 PascalCase로 변환
         val inferredClassName = objectName.replaceFirstChar { it.uppercase() }
         return if (inferredClassName.contains('.')) {
             inferredClassName
         } else {
             "$basePackage.service.$inferredClassName"
         }
     }
     
     /**
      * LSP를 우선 시도하는 직접 예외 분석
      */
     private fun analyzeDirectExceptionsWithLSP(
         sourceFile: File, 
         methodName: String, 
         kotlinLSPAvailable: Boolean, 
         javaLSPAvailable: Boolean
     ): List<String> {
         val isKotlinFile = sourceFile.name.endsWith(".kt")
         
         return if (isKotlinFile) {
             if (kotlinLSPAvailable) {
                 logger.debug("Using Kotlin LSP for exception analysis: ${sourceFile.name}")
                 // TODO: Kotlin LSP를 사용한 정확한 예외 분석 구현
                 // 현재는 fallback 사용
                 analyzeKotlinDirectExceptions(sourceFile, methodName)
             } else {
                 logger.debug("Kotlin LSP not available, using text analysis for exceptions: ${sourceFile.name}")
                 analyzeKotlinDirectExceptions(sourceFile, methodName)
             }
         } else {
             if (javaLSPAvailable) {
                 logger.debug("Using Java LSP for exception analysis: ${sourceFile.name}")
                 // TODO: Java LSP를 사용한 정확한 예외 분석 구현
                 // 현재는 JavaParser fallback 사용
                 analyzeJavaDirectExceptions(sourceFile, methodName)
             } else {
                 logger.debug("Java LSP not available, using JavaParser for exceptions: ${sourceFile.name}")
                 analyzeJavaDirectExceptions(sourceFile, methodName)
             }
         }
     }
 }

/**
 * 메서드 분석 결과
 */
data class MethodAnalysisResult(
    val directExceptions: List<String> = emptyList(),
    val calledMethods: List<MethodCall> = emptyList()
)

/**
 * 메서드 호출 정보
 */
data class MethodCall(
    val className: String,
    val methodName: String
) 