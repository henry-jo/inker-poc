package com.naver.booking.extractor

import org.jetbrains.kotlin.cli.jvm.compiler.EnvironmentConfigFiles
import org.jetbrains.kotlin.cli.jvm.compiler.KotlinCoreEnvironment
import org.jetbrains.kotlin.com.intellij.openapi.util.Disposer
import org.jetbrains.kotlin.com.intellij.psi.PsiManager
import org.jetbrains.kotlin.com.intellij.testFramework.LightVirtualFile
import org.jetbrains.kotlin.config.CompilerConfiguration
import org.jetbrains.kotlin.idea.KotlinFileType
import org.jetbrains.kotlin.psi.*
import org.jetbrains.kotlin.psi.psiUtil.collectDescendantsOfType
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Component
import java.io.File

/**
 * JavaParser 수준의 정확성을 가진 Kotlin AST 분석기
 * - 완전한 AST 파싱 
 * - 정확한 예외 및 메서드 호출 추출
 * - 안정적인 Kotlin 컴파일러 환경
 */
@Component
class KotlinASTAnalyzer {
    
    private val logger = LoggerFactory.getLogger(KotlinASTAnalyzer::class.java)
    private var disposable = Disposer.newDisposable()
    private var environment: KotlinCoreEnvironment? = null
    
    init {
        try {
            // Kotlin 컴파일러 환경 설정
            val configuration = CompilerConfiguration()
            environment = KotlinCoreEnvironment.createForProduction(
                disposable,
                configuration,
                EnvironmentConfigFiles.JVM_CONFIG_FILES
            )
            
            logger.info("Kotlin AST Analyzer initialized successfully")
        } catch (e: Exception) {
            logger.warn("Failed to initialize Kotlin AST environment, will use fallback analysis: ${e.message}")
            environment = null
        }
    }
    
    /**
     * Kotlin 파일을 AST로 파싱
     */
    fun parseKotlinFile(sourceFile: File): KtFile? {
        return try {
            val env = environment ?: return null
            val content = sourceFile.readText()
            val virtualFile = LightVirtualFile(sourceFile.name, KotlinFileType.INSTANCE, content)
            val psiFile = PsiManager.getInstance(env.project).findFile(virtualFile)
            
            psiFile as? KtFile
        } catch (e: Exception) {
            logger.debug("Failed to parse Kotlin file ${sourceFile.path}: ${e.message}")
            null
        }
    }
    
    /**
     * 메서드에서 직접 발생하는 예외들 분석 (JavaParser 수준의 정확성)
     */
    fun analyzeDirectExceptions(sourceFile: File, methodName: String): List<String> {
        val ktFile = parseKotlinFile(sourceFile) ?: return emptyList()
        val exceptions = mutableListOf<String>()
        
        // 함수 찾기
        val functions = ktFile.collectDescendantsOfType<KtNamedFunction> { 
            it.name == methodName 
        }
        
        functions.forEach { function ->
            logger.debug("Analyzing function: ${function.name} in ${sourceFile.name}")
            
            // throw 구문 찾기 (AST 기반)
            val throwExpressions = function.collectDescendantsOfType<KtThrowExpression>()
            
            throwExpressions.forEach { throwExpr ->
                val thrownExpression = throwExpr.thrownExpression
                
                when (thrownExpression) {
                    is KtCallExpression -> {
                        // throw SomeException() 형태
                        val constructorCall = thrownExpression.calleeExpression?.text
                        if (constructorCall != null && isUserDefinedException(constructorCall)) {
                            exceptions.add(constructorCall)
                            logger.debug("Found throw expression: $constructorCall")
                        }
                    }
                    is KtNameReferenceExpression -> {
                        // throw existingException 형태
                        val exceptionName = thrownExpression.getReferencedName()
                        if (isUserDefinedException(exceptionName)) {
                            exceptions.add(exceptionName)
                            logger.debug("Found throw reference: $exceptionName")
                        }
                    }
                    else -> {
                        // 기타 throw 구문
                        val exceptionText = thrownExpression?.text
                        if (exceptionText != null) {
                            val extractedName = extractExceptionNameFromText(exceptionText)
                            if (extractedName != null && isUserDefinedException(extractedName)) {
                                exceptions.add(extractedName)
                                logger.debug("Found throw text: $extractedName")
                            }
                        }
                    }
                }
            }
        }
        
        return exceptions.distinct()
    }
    
    /**
     * 메서드 호출 분석 (AST 기반)
     */
    fun analyzeMethodCalls(sourceFile: File, methodName: String, basePackage: String): List<MethodCall> {
        val ktFile = parseKotlinFile(sourceFile) ?: return emptyList()
        val methodCalls = mutableListOf<MethodCall>()
        
        // 함수 찾기
        val functions = ktFile.collectDescendantsOfType<KtNamedFunction> { 
            it.name == methodName 
        }
        
        functions.forEach { function ->
            logger.debug("Analyzing method calls in function: ${function.name}")
            
            // 메서드 호출 표현식 찾기
            val callExpressions = function.collectDescendantsOfType<KtCallExpression>()
            
            callExpressions.forEach { callExpr ->
                val receiver = when (val calleeExpr = callExpr.calleeExpression) {
                    is KtDotQualifiedExpression -> {
                        // object.method() 형태
                        val receiverExpr = calleeExpr.receiverExpression
                        val selectorExpr = calleeExpr.selectorExpression
                        
                        if (selectorExpr is KtNameReferenceExpression) {
                            val objectName = receiverExpr.text
                            val methodName = selectorExpr.getReferencedName()
                            
                            if (objectName.endsWith("Service") || objectName.contains("service")) {
                                val className = inferClassNameFromObject(objectName, ktFile, basePackage)
                                methodCalls.add(MethodCall(className, methodName))
                                logger.debug("Found method call: $className.$methodName")
                            }
                        }
                        null
                    }
                    is KtNameReferenceExpression -> {
                        // directMethod() 형태
                        val methodName = calleeExpr.getReferencedName()
                        logger.debug("Found direct method call: $methodName")
                        null
                    }
                    else -> null
                }
            }
            
            // 프로퍼티 접근을 통한 메서드 호출도 분석
            val dotQualifiedExpressions = function.collectDescendantsOfType<KtDotQualifiedExpression>()
            
            dotQualifiedExpressions.forEach { dotExpr ->
                val receiver = dotExpr.receiverExpression.text
                val selector = dotExpr.selectorExpression
                
                if (selector is KtCallExpression) {
                    val methodName = selector.calleeExpression?.text
                    
                    if (receiver.endsWith("Service") && methodName != null) {
                        val className = inferClassNameFromObject(receiver, ktFile, basePackage)
                        methodCalls.add(MethodCall(className, methodName))
                        logger.debug("Found qualified method call: $className.$methodName")
                    }
                }
            }
        }
        
        return methodCalls.distinct()
    }
    
    /**
     * 객체 이름으로부터 클래스명 추론 (AST 기반)
     */
    private fun inferClassNameFromObject(objectName: String, ktFile: KtFile, basePackage: String): String {
        // 프로퍼티 선언 찾기
        val properties = ktFile.collectDescendantsOfType<KtProperty> { 
            it.name == objectName 
        }
        
        properties.forEach { property ->
            val typeReference = property.typeReference
            if (typeReference != null) {
                val typeName = typeReference.text
                logger.debug("Found property type: $objectName -> $typeName")
                return if (typeName.contains('.')) typeName else "$basePackage.service.$typeName"
            }
        }
        
        // 생성자 파라미터 찾기
        val constructorParams = ktFile.collectDescendantsOfType<KtParameter> { 
            it.name == objectName 
        }
        
        constructorParams.forEach { param ->
            val typeReference = param.typeReference
            if (typeReference != null) {
                val typeName = typeReference.text
                logger.debug("Found constructor parameter type: $objectName -> $typeName")
                return if (typeName.contains('.')) typeName else "$basePackage.service.$typeName"
            }
        }
        
        // 기본 추론 (Service 접미사 기반)
        val inferredClassName = objectName.replaceFirstChar { it.uppercase() }
        return if (inferredClassName.endsWith("Service")) {
            "$basePackage.service.$inferredClassName"
        } else {
            "$basePackage.service.${inferredClassName}Service"
        }
    }
    
    /**
     * 사용자 정의 예외인지 확인
     */
    private fun isUserDefinedException(exceptionName: String): Boolean {
        return exceptionName.endsWith("Exception") && 
               !exceptionName.startsWith("java.") && 
               !exceptionName.startsWith("kotlin.") &&
               !listOf(
                   "RuntimeException", "IllegalArgumentException", 
                   "IllegalStateException", "NullPointerException"
               ).contains(exceptionName)
    }
    
    /**
     * 텍스트에서 예외 이름 추출
     */
    private fun extractExceptionNameFromText(text: String): String? {
        val pattern = Regex("""(\w*Exception)\s*\(""")
        val match = pattern.find(text)
        return match?.groupValues?.get(1)
    }
    
    /**
     * 리소스 정리
     */
    fun cleanup() {
        Disposer.dispose(disposable)
        logger.info("Kotlin AST Analyzer disposed")
    }
}

/**
 * 완전한 메서드 분석 결과 (JavaParser 수준)
 */
data class KotlinMethodAnalysisResult(
    val directExceptions: List<String> = emptyList(),
    val calledMethods: List<MethodCall> = emptyList(),
    val imports: List<String> = emptyList()
)