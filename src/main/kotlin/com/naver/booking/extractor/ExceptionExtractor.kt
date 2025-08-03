package com.naver.booking.extractor

import com.github.javaparser.JavaParser
import com.github.javaparser.ast.CompilationUnit
import com.github.javaparser.ast.body.ClassOrInterfaceDeclaration
import com.github.javaparser.ast.body.ConstructorDeclaration
import com.github.javaparser.ast.expr.ObjectCreationExpr
import com.github.javaparser.ast.stmt.ThrowStmt
import com.github.javaparser.symbolsolver.JavaSymbolSolver
import com.github.javaparser.symbolsolver.resolution.typesolvers.CombinedTypeSolver
import com.github.javaparser.symbolsolver.resolution.typesolvers.JavaParserTypeSolver
import com.github.javaparser.symbolsolver.resolution.typesolvers.ReflectionTypeSolver
import com.naver.booking.model.ControllerInfo
import com.naver.booking.model.ExceptionInfo
import com.naver.booking.model.ConstructorInfo
import com.naver.booking.model.ParameterInfo
import io.github.classgraph.ClassGraph
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Component
import java.io.File
import java.nio.file.Files
import java.nio.file.Paths

/**
 * AST 분석을 통해 사용자 정의 예외 클래스들을 추출하고 분석 (LSP 기반 호출 체인 분석 포함)
 */
@Component
class ExceptionExtractor(
    private val callChainAnalyzer: CallChainAnalyzer
) {
    
    private val logger = LoggerFactory.getLogger(ExceptionExtractor::class.java)
    private val javaParser = JavaParser()
    
    init {
        // JavaParser 설정
        val typeSolver = CombinedTypeSolver().apply {
            add(ReflectionTypeSolver())
            add(JavaParserTypeSolver(File("src/main/java")))
            add(JavaParserTypeSolver(File("src/main/kotlin")))
        }
        
        val symbolSolver = JavaSymbolSolver(typeSolver)
        javaParser.parserConfiguration.setSymbolResolver(symbolSolver)
    }
    
    /**
     * 컨트롤러들과 관련 서비스들에서 발생하는 모든 사용자 정의 예외들을 추출
     */
    fun extractExceptions(
        controllers: List<ControllerInfo>,
        basePackage: String = ""
    ): List<ExceptionInfo> {
        logger.info("Extracting exceptions from ${controllers.size} controllers and related services")
        
        val thrownExceptions = mutableSetOf<String>()
        val thrownByMap = mutableMapOf<String, MutableList<String>>()
        
        // 1단계: 컨트롤러 소스 코드에서 throw 구문 분석
        controllers.forEach { controller ->
            val exceptions = analyzeControllerForExceptions(controller)
            exceptions.forEach { (exceptionType, thrownByMethods) ->
                thrownExceptions.add(exceptionType)
                thrownByMethods.forEach { methodName ->
                    thrownByMap.computeIfAbsent(exceptionType) { mutableListOf() }
                        .add("${controller.className}.${methodName}")
                }
            }
        }
        
        // 2단계: LSP 기반 호출 체인 분석으로 깊은 예외들 추출 (새로 추가)
        controllers.forEach { controller ->
            controller.endpoints.forEach { endpoint ->
                logger.info("Analyzing call chain for ${controller.className}.${endpoint.methodName}")
                
                val callChainExceptions = callChainAnalyzer.analyzeCallChainExceptions(
                    controllerClass = controller.packageName + "." + controller.className,
                    methodName = endpoint.methodName,
                    basePackage = basePackage,
                    maxDepth = 5
                )
                
                callChainExceptions.forEach { (exceptionType, thrownByMethods) ->
                    thrownExceptions.add(exceptionType)
                    thrownByMethods.forEach { location ->
                        // 컨트롤러 엔드포인트와 연결
                        thrownByMap.computeIfAbsent(exceptionType) { mutableListOf() }
                            .add("${controller.className}.${endpoint.methodName}")
                    }
                }
            }
        }
        
        // 3단계: 사용자 정의 예외 클래스들 찾기
        val customExceptions = findCustomExceptionClasses(basePackage)
        
        // 4단계: 실제로 사용되는 예외들만 필터링
        val usedExceptions = customExceptions.filter { exception ->
            thrownExceptions.any { it.endsWith(exception.className) }
        }
        
        // 5단계: 예외 정보 구성
        val exceptionInfos = usedExceptions.map { exception ->
            val thrownBy = thrownByMap.entries
                .filter { it.key.endsWith(exception.className) }
                .flatMap { it.value }
            
            exception.copy(thrownBy = thrownBy)
        }
        
        logger.info("Found ${exceptionInfos.size} custom exceptions")
        
        return exceptionInfos
    }
    
    /**
     * 개별 컨트롤러에서 발생하는 예외들 분석
     */
    private fun analyzeControllerForExceptions(controller: ControllerInfo): Map<String, List<String>> {
        val exceptions = mutableMapOf<String, MutableList<String>>()
        
        try {
            val sourceFile = File(controller.filePath)
            if (!sourceFile.exists()) {
                logger.warn("Controller source file not found: ${controller.filePath}")
                return exceptions
            }
            
            val isKotlinFile = sourceFile.name.endsWith(".kt")
            
            if (isKotlinFile) {
                // Kotlin 파일 분석
                analyzeKotlinFileForExceptions(sourceFile, exceptions)
            } else {
                // Java 파일 분석
                analyzeJavaFileForExceptions(sourceFile, exceptions)
            }
            
        } catch (e: Exception) {
            logger.warn("Failed to analyze controller ${controller.className}: ${e.message}")
        }
        
        return exceptions.mapValues { it.value.toList() }
    }
    

    
    /**
     * Java 파일에서 예외 분석
     */
    private fun analyzeJavaFileForExceptions(sourceFile: File, exceptions: MutableMap<String, MutableList<String>>) {
        try {
            val parseResult = javaParser.parse(sourceFile)
            if (parseResult.isSuccessful) {
                val compilationUnit = parseResult.result.get()
                
                // throw 구문 찾기
                compilationUnit.findAll(ThrowStmt::class.java).forEach { throwStmt ->
                    val methodName = findContainingMethodName(throwStmt)
                    
                    if (throwStmt.expression is ObjectCreationExpr) {
                        val objCreation = throwStmt.expression as ObjectCreationExpr
                        val exceptionType = objCreation.type.nameAsString
                        exceptions.computeIfAbsent(exceptionType) { mutableListOf() }.add(methodName)
                    }
                }
                
            } else {
                logger.warn("Failed to parse Java file: ${sourceFile.path}")
            }
        } catch (e: Exception) {
            logger.warn("Error parsing Java file ${sourceFile.path}: ${e.message}")
        }
    }
    
    /**
     * Kotlin 파일에서 예외 분석 (간단한 텍스트 분석)
     */
    private fun analyzeKotlinFileForExceptions(sourceFile: File, exceptions: MutableMap<String, MutableList<String>>) {
        try {
            val content = Files.readString(sourceFile.toPath())
            val lines = content.lines()
            
            var currentMethod = "unknown"
            
            lines.forEachIndexed { _, line ->
                // 메서드 이름 추출 (더 정확한 패턴)
                if (line.trim().startsWith("fun ")) {
                    val methodMatch = Regex("""fun\s+(\w+)\s*\(""").find(line)
                    if (methodMatch != null) {
                        currentMethod = methodMatch.groupValues[1]
                        logger.debug("Found method: $currentMethod in ${sourceFile.name}")
                    }
                }
                
                // throw 구문 찾기 (더 정확한 패턴)
                if (line.contains("throw ")) {
                    val throwMatch = Regex("""throw\s+([A-Z]\w+)""").find(line)
                    if (throwMatch != null) {
                        val exceptionType = throwMatch.groupValues[1]
                        exceptions.computeIfAbsent(exceptionType) { mutableListOf() }.add(currentMethod)
                        logger.debug("Found exception: $exceptionType in method: $currentMethod")
                    }
                }
            }
            
        } catch (e: Exception) {
            logger.warn("Error parsing Kotlin file ${sourceFile.path}: ${e.message}")
        }
    }
    
    /**
     * throw 구문을 포함하는 메서드명 찾기
     */
    private fun findContainingMethodName(throwStmt: ThrowStmt): String {
        var parent = throwStmt.parentNode.orElse(null)
        
        while (parent != null) {
            if (parent is com.github.javaparser.ast.body.MethodDeclaration) {
                return parent.nameAsString
            }
            parent = parent.parentNode.orElse(null)
        }
        
        return "unknown"
    }
    
    /**
     * 사용자 정의 예외 클래스들 찾기
     */
    private fun findCustomExceptionClasses(basePackage: String): List<ExceptionInfo> {
        logger.info("Searching for custom exception classes in package: $basePackage")
        
        return ClassGraph()
            .enableAllInfo()
            .acceptPackages(if (basePackage.isEmpty()) "*" else basePackage)
            .scan().use { scanResult ->
                val exceptions = mutableListOf<ExceptionInfo>()
                
                // Exception을 상속받는 클래스들 찾기
                scanResult.getSubclasses("java.lang.Exception").forEach { classInfo ->
                    if (isCustomException(classInfo.name)) {
                        try {
                            val exceptionInfo = analyzeExceptionClass(classInfo.name)
                            exceptions.add(exceptionInfo)
                        } catch (e: Exception) {
                            logger.warn("Failed to analyze exception ${classInfo.name}: ${e.message}")
                        }
                    }
                }
                
                // RuntimeException을 상속받는 클래스들도 찾기
                scanResult.getSubclasses("java.lang.RuntimeException").forEach { classInfo ->
                    if (isCustomException(classInfo.name)) {
                        try {
                            val exceptionInfo = analyzeExceptionClass(classInfo.name)
                            exceptions.add(exceptionInfo)
                        } catch (e: Exception) {
                            logger.warn("Failed to analyze runtime exception ${classInfo.name}: ${e.message}")
                        }
                    }
                }
                
                exceptions
            }
    }
    
    /**
     * 사용자 정의 예외인지 판단
     */
    private fun isCustomException(className: String): Boolean {
        val excludedPackages = setOf(
            "java.lang", "java.util", "java.io", "java.net",
            "javax", "org.springframework", "org.hibernate"
        )
        
        return excludedPackages.none { className.startsWith(it) }
    }
    
    /**
     * 예외 클래스 분석
     */
    private fun analyzeExceptionClass(className: String): ExceptionInfo {
        val classInfo = Class.forName(className)
        val constructors = classInfo.constructors.map { constructor ->
            ConstructorInfo(
                parameters = constructor.parameters.map { param ->
                    ParameterInfo(
                        name = param.name,
                        type = param.type.simpleName,
                        isNullable = false // Java reflection으로는 nullable 정보를 정확히 얻기 어려움
                    )
                },
                annotations = constructor.annotations.map { it.annotationClass.simpleName ?: "Unknown" }
            )
        }
        
        val superException = classInfo.superclass?.simpleName ?: "Exception"
        val packageName = classInfo.`package`?.name ?: ""
        
        // HTTP 상태 코드 추출 (어노테이션에서)
        val httpStatus = extractHttpStatusFromClass(classInfo)
        val errorCode = extractErrorCodeFromClass(classInfo)
        
        return ExceptionInfo(
            className = classInfo.simpleName,
            packageName = packageName,
            filePath = findSourceFilePathForException(className),
            superException = superException,
            constructors = constructors,
            thrownBy = emptyList(), // 추후 설정됨
            httpStatus = httpStatus,
            errorCode = errorCode
        )
    }
    
    /**
     * 클래스에서 HTTP 상태 코드 추출
     */
    private fun extractHttpStatusFromClass(clazz: Class<*>): String? {
        return clazz.annotations
            .find { it.annotationClass.simpleName?.contains("ResponseStatus") == true }
            ?.let { annotation ->
                // ResponseStatus 어노테이션에서 value 추출
                try {
                    val valueMethod = annotation.annotationClass.java.getDeclaredMethod("value")
                    val httpStatus = valueMethod.invoke(annotation)
                    httpStatus?.toString()
                } catch (e: Exception) {
                    null
                }
            }
    }
    
    /**
     * 클래스에서 에러 코드 추출
     */
    private fun extractErrorCodeFromClass(clazz: Class<*>): String? {
        // 사용자 정의 어노테이션이나 상수에서 에러 코드 추출
        // 예: @ErrorCode("USER_NOT_FOUND")
        return clazz.annotations
            .find { it.annotationClass.simpleName?.contains("ErrorCode") == true }
            ?.let { annotation ->
                try {
                    val valueMethod = annotation.annotationClass.java.getDeclaredMethod("value")
                    valueMethod.invoke(annotation)?.toString()
                } catch (e: Exception) {
                    null
                }
            }
    }
    
    /**
     * 예외 클래스의 소스 파일 경로 찾기
     */
    private fun findSourceFilePathForException(className: String): String {
        val classPath = className.replace('.', File.separatorChar)
        val possiblePaths = listOf(
            "src/main/kotlin/$classPath.kt",
            "src/main/java/$classPath.java"
        )
        
        return possiblePaths.find { File(it).exists() } ?: "$classPath.kt"
    }
} 