package com.w3wide.resolver.metadata

class VariantSelector(
    private val targetJvmVersion: Int = 17,
    private val preferRuntime: Boolean = true
) {
    private val rejectedCategories = setOf(
        "documentation",
        "verification",
        "platform",
        "enforced-platform"
    )

    private val acceptedExtensions = setOf("aar", "jar")

    fun selectBestVariant(metadata: ModuleMetadata): ModuleVariant? {
        val scored = metadata.variants.mapNotNull { variant ->
            val attrs = metadata.componentAttributes + variant.attributes
            val score = scoreVariant(variant, attrs) ?: return@mapNotNull null
            variant to score
        }
        return scored.maxByOrNull { it.second }?.first
    }

    fun isPlatformVariant(metadata: ModuleMetadata, variant: ModuleVariant): Boolean {
        val category = (metadata.componentAttributes + variant.attributes)["org.gradle.category"] as? String
        return category == "platform" || category == "enforced-platform"
    }

    private val rejectedNameTokens = setOf("sources", "javadoc", "test", "tests", "testfixtures")
    private val nameTokenSplitRegex = Regex("""[-_.]|(?<=[a-z0-9])(?=[A-Z])""")

    private fun isRejectedVariantName(name: String): Boolean {
        val tokens = nameTokenSplitRegex.split(name).map { it.lowercase() }
        return tokens.any { it in rejectedNameTokens }
    }

    private fun scoreVariant(variant: ModuleVariant, attrs: Map<String, Any>): Int? {
        val nameLower = variant.name.lowercase()
        if (isRejectedVariantName(variant.name)) {
            return null
        }

        val category = attrs["org.gradle.category"] as? String
        if (category != null && category in rejectedCategories) {
            return null
        }

        val env = attrs["org.gradle.jvm.environment"] as? String
        if (env == "non-jvm") {
            return null
        }

        val platformType = attrs["org.jetbrains.kotlin.platform.type"] as? String
        if (platformType != null && platformType !in setOf("androidJvm", "jvm", "common")) {
            return null
        }

        val usage = attrs["org.gradle.usage"] as? String
        if (usage != null && usage !in setOf("java-runtime", "java-api")) {
            return null
        }

        val jvmVersion = (attrs["org.gradle.jvm.version"] as? Number)?.toInt()
        if (jvmVersion != null && jvmVersion > targetJvmVersion) {
            return null
        }

        if (variant.availableAt == null) {
            if (variant.files.isEmpty()) return null
            val hasBinary = variant.files.any { file ->
                val ext = file.name.substringAfterLast('.', "").lowercase()
                ext in acceptedExtensions
            }
            if (!hasBinary) return null
        }

        var score = 0

        score += when (platformType) {
            "androidJvm" -> 100
            "jvm" -> 40
            "common" -> 10
            null -> 20
            else -> 0
        }

        score += when (env) {
            "android" -> 100
            null -> 50
            "standard-jvm" -> 30
            else -> 0
        }

        score += when {
            preferRuntime && usage == "java-runtime" -> 80
            preferRuntime && usage == "java-api" -> 20
            !preferRuntime && usage == "java-api" -> 80
            !preferRuntime && usage == "java-runtime" -> 20
            else -> 10
        }

        score += when (attrs["org.gradle.dependency.bundling"] as? String) {
            "external" -> 15
            null -> 10
            else -> 0
        }

        score += when (attrs["org.gradle.status"] as? String) {
            "release" -> 20
            "milestone" -> 10
            else -> 0
        }

        if (jvmVersion != null) {
            score += jvmVersion.coerceAtMost(targetJvmVersion)
        }

        val libraryElements = attrs["org.gradle.libraryelements"] as? String
        score += when (libraryElements) {
            "aar" -> 12
            "jar" -> 10
            else -> 0
        }

        score += when {
            nameLower.contains("android") -> 30
            variant.files.any { it.name.endsWith(".aar", ignoreCase = true) } -> 20
            nameLower.contains("jvm") || nameLower.contains("jre") -> 0
            else -> 10
        }

        return score
    }
}
