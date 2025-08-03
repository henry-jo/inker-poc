package com.naver.booking.extractor

import com.naver.booking.model.ControllerInfo
import com.naver.booking.model.TypeInfo
import com.naver.booking.model.FieldInfo
import com.naver.booking.model.UsageContext
import io.github.classgraph.ClassGraph
import io.github.classgraph.ClassInfo
import io.github.classgraph.FieldInfo as ClassGraphFieldInfo
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Component
import java.io.File

/**
 * 컨트롤러에서 사용되는 Request/Response 타입들을 추적하고 분석
 */
@Component
class DependencyTracker {
    
    private val logger = LoggerFactory.getLogger(DependencyTracker::class.java)
    
    /**
     * 컨트롤러들에서 사용되는 모든 Request/Response 타입들을 추출
     */
    fun extractRequestResponseTypes(
        controllers: List<ControllerInfo>,
        basePackage: String = ""
    ): Pair<List<TypeInfo>, List<TypeInfo>> {
        logger.info("Extracting Request/Response types from ${controllers.size} controllers")
        
        val allTypes = mutableSetOf<String>()
        val typeUsageMap = mutableMapOf<String, MutableSet<UsageContext>>()
        
        // 컨트롤러들에서 사용되는 타입들 수집
        controllers.forEach { controller ->
            controller.endpoints.forEach { endpoint ->
                // Request 타입들
                endpoint.requestTypes.forEach { type ->
                    allTypes.add(type)
                    typeUsageMap.computeIfAbsent(type) { mutableSetOf() }.add(UsageContext.REQUEST)
                }
                
                // Response 타입
                endpoint.responseType?.let { type ->
                    allTypes.add(type)
                    typeUsageMap.computeIfAbsent(type) { mutableSetOf() }.add(UsageContext.RESPONSE)
                }
            }
        }
        
        // 타입 정보 분석
        val typeInfos = analyzeTypes(allTypes, basePackage, typeUsageMap)
        
        // Request와 Response로 분류
        val requestTypes = typeInfos.filter { 
            it.usageContext.contains(UsageContext.REQUEST) || it.usageContext.contains(UsageContext.BOTH)
        }
        val responseTypes = typeInfos.filter { 
            it.usageContext.contains(UsageContext.RESPONSE) || it.usageContext.contains(UsageContext.BOTH)
        }
        
        logger.info("Found ${requestTypes.size} request types and ${responseTypes.size} response types")
        
        return Pair(requestTypes, responseTypes)
    }
    
    /**
     * 타입 정보들을 분석하여 TypeInfo 객체들 생성
     */
    private fun analyzeTypes(
        typeNames: Set<String>,
        basePackage: String,
        usageMap: Map<String, Set<UsageContext>>
    ): List<TypeInfo> {
        return ClassGraph()
            .enableAllInfo()
            .acceptPackages(if (basePackage.isEmpty()) "*" else basePackage)
            .scan().use { scanResult ->
                typeNames.mapNotNull { typeName ->
                    try {
                        val cleanTypeName = cleanTypeName(typeName)
                        val classInfo = scanResult.getClassInfo(cleanTypeName)
                        
                        if (classInfo != null && shouldIncludeType(classInfo)) {
                            analyzeTypeInfo(classInfo, usageMap[typeName] ?: emptySet())
                        } else {
                            null
                        }
                    } catch (e: Exception) {
                        logger.warn("Failed to analyze type $typeName: ${e.message}")
                        null
                    }
                }
            }
    }
    
    /**
     * 개별 타입 정보 분석
     */
    private fun analyzeTypeInfo(classInfo: ClassInfo, usageContext: Set<UsageContext>): TypeInfo {
        val fields = extractFields(classInfo)
        val annotations = classInfo.annotationInfo.map { it.name }
        val superTypes = extractSuperTypes(classInfo)
        
        return TypeInfo(
            typeName = classInfo.simpleName,
            packageName = classInfo.packageName,
            filePath = findSourceFilePath(classInfo),
            fields = fields,
            annotations = annotations,
            isEnum = classInfo.isEnum,
            superTypes = superTypes,
            usageContext = usageContext
        )
    }
    
    /**
     * 클래스의 필드들 추출
     */
    private fun extractFields(classInfo: ClassInfo): List<FieldInfo> {
        return classInfo.fieldInfo
            .filter { !it.isStatic && !it.isSynthetic }
            .map { fieldInfo ->
                FieldInfo(
                    name = fieldInfo.name,
                    type = fieldInfo.typeDescriptor.toString(),
                    annotations = fieldInfo.annotationInfo.map { it.name },
                    isNullable = isNullableField(fieldInfo),
                    defaultValue = extractDefaultValue(fieldInfo)
                )
            }
    }
    
    /**
     * 상위 타입들 추출
     */
    private fun extractSuperTypes(classInfo: ClassInfo): List<String> {
        val superTypes = mutableListOf<String>()
        
        classInfo.superclass?.let { superclass ->
            if (superclass.name != "java.lang.Object") {
                superTypes.add(superclass.name)
            }
        }
        
        classInfo.interfaces.forEach { interfaceInfo ->
            superTypes.add(interfaceInfo.name)
        }
        
        return superTypes
    }
    
    /**
     * 필드가 nullable인지 확인
     */
    private fun isNullableField(fieldInfo: ClassGraphFieldInfo): Boolean {
        return fieldInfo.annotationInfo.any { 
            it.name.endsWith("Nullable") || it.name.endsWith("Optional")
        }
    }
    
    /**
     * 필드의 기본값 추출 (가능한 경우)
     */
    private fun extractDefaultValue(fieldInfo: ClassGraphFieldInfo): String? {
        // ClassGraph로는 기본값을 직접 추출하기 어려움
        // 추후 AST 분석으로 보완 필요
        return null
    }
    
    /**
     * 타입명 정제 (제네릭 타입 등 처리)
     */
    private fun cleanTypeName(typeName: String): String {
        // 제네릭 타입에서 기본 클래스명만 추출
        return typeName
            .replace(Regex("<.*>"), "") // 제네릭 타입 제거
            .replace("[]", "") // 배열 표시 제거
            .replace("L", "") // 바이트코드 표기법 제거
            .replace(";", "")
            .trim()
    }
    
    /**
     * 포함할 타입인지 판단
     */
    private fun shouldIncludeType(classInfo: ClassInfo): Boolean {
        val packageName = classInfo.packageName
        
        // 시스템 패키지들 제외
        val excludedPackages = setOf(
            "java.lang", "java.util", "java.io", "java.net",
            "javax", "org.springframework", "org.hibernate",
            "com.fasterxml.jackson", "kotlin"
        )
        
        return excludedPackages.none { packageName.startsWith(it) } &&
                !classInfo.isInterface && 
                !classInfo.isAbstract &&
                !classInfo.isAnnotation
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
     * 의존성 추적을 통한 관련 타입들 재귀적 수집
     */
    fun collectDependentTypes(
        initialTypes: List<TypeInfo>,
        basePackage: String = "",
        maxDepth: Int = 3
    ): List<TypeInfo> {
        logger.info("Collecting dependent types with max depth: $maxDepth")
        
        val collectedTypes = mutableMapOf<String, TypeInfo>()
        val processedTypes = mutableSetOf<String>()
        
        // 초기 타입들 추가
        initialTypes.forEach { type ->
            collectedTypes[type.typeName] = type
        }
        
        var currentDepth = 0
        var typesToProcess = initialTypes.map { it.typeName }.toSet()
        
        while (currentDepth < maxDepth && typesToProcess.isNotEmpty()) {
            val newTypes = mutableSetOf<String>()
            
            typesToProcess.forEach { typeName ->
                if (!processedTypes.contains(typeName)) {
                    val dependentTypes = findDependentTypes(typeName, basePackage)
                    newTypes.addAll(dependentTypes)
                    processedTypes.add(typeName)
                }
            }
            
            // 새로운 타입들을 분석하여 추가
            val newTypeInfos = analyzeTypes(newTypes, basePackage, emptyMap())
            newTypeInfos.forEach { typeInfo ->
                if (!collectedTypes.containsKey(typeInfo.typeName)) {
                    collectedTypes[typeInfo.typeName] = typeInfo
                }
            }
            
            typesToProcess = newTypes - processedTypes
            currentDepth++
        }
        
        logger.info("Collected total ${collectedTypes.size} types after ${currentDepth} depth levels")
        
        return collectedTypes.values.toList()
    }
    
    /**
     * 특정 타입의 의존 타입들 찾기
     */
    private fun findDependentTypes(typeName: String, basePackage: String): Set<String> {
        return ClassGraph()
            .enableAllInfo()
            .acceptPackages(if (basePackage.isEmpty()) "*" else basePackage)
            .scan().use { scanResult ->
                val classInfo = scanResult.getClassInfo(typeName)
                val dependentTypes = mutableSetOf<String>()
                
                classInfo?.let { clazz ->
                    // 필드 타입들에서 의존성 추출
                    clazz.fieldInfo.forEach { field ->
                        val fieldType = cleanTypeName(field.typeDescriptor.toString())
                        if (shouldIncludeType(scanResult.getClassInfo(fieldType))) {
                            dependentTypes.add(fieldType)
                        }
                    }
                    
                    // 상위 클래스/인터페이스에서 의존성 추출
                    clazz.superclass?.let { superclass ->
                        if (shouldIncludeType(superclass)) {
                            dependentTypes.add(superclass.name)
                        }
                    }
                }
                
                dependentTypes
            }
    }
} 