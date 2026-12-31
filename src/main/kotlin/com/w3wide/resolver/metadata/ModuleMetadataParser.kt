package com.w3wide.resolver.metadata

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

data class ModuleMetadata(
    val formatVersion: String,
    val componentAttributes: Map<String, Any>,
    val variants: List<ModuleVariant>
)

data class ModuleVariant(
    val name: String,
    val attributes: Map<String, Any>,
    val files: List<ModuleFile>,
    val dependencies: List<ModuleDependency>,
    val dependencyConstraints: List<ModuleDependencyConstraint>,
    val availableAt: AvailableAt?
)

data class ModuleFile(
    val name: String,
    val url: String
)

data class ModuleVersionConstraint(
    val requires: String? = null,
    val prefers: String? = null,
    val strictly: String? = null,
    val rejects: List<String> = emptyList()
) {
    fun preferredVersion(): String? = strictly ?: requires ?: prefers
}

data class ModuleExclude(
    val group: String = "*",
    val module: String = "*"
)

data class ArtifactSelector(
    val name: String?,
    val type: String?,
    val extension: String?,
    val classifier: String?
)

data class ModuleDependency(
    val group: String,
    val module: String,
    val version: ModuleVersionConstraint?,
    val excludes: List<ModuleExclude>,
    val attributes: Map<String, Any>,
    val artifactSelector: ArtifactSelector?
)

data class ModuleDependencyConstraint(
    val group: String,
    val module: String,
    val version: ModuleVersionConstraint?,
    val attributes: Map<String, Any>
)

data class AvailableAt(
    val url: String,
    val group: String,
    val module: String,
    val version: String
)

object ModuleMetadataParser {
    private val json = Json {
        ignoreUnknownKeys = true
        isLenient = true
    }

    fun parse(content: String): ModuleMetadata {
        val root = json.parseToJsonElement(content).jsonObject
        val formatVersion = root["formatVersion"]?.jsonPrimitive?.content
            ?: throw IllegalArgumentException("Missing 'formatVersion' in Gradle module metadata")

        val componentAttributes = root["component"]
            ?.jsonObject
            ?.get("attributes")
            ?.jsonObject
            ?.let(::parseAttributes)
            .orEmpty()

        val variants = root["variants"]?.jsonArray?.mapNotNull { element ->
            parseVariant(element.jsonObject)
        }.orEmpty()

        return ModuleMetadata(
            formatVersion = formatVersion,
            componentAttributes = componentAttributes,
            variants = variants
        )
    }

    private fun parseVariant(obj: JsonObject): ModuleVariant? {
        val name = obj["name"]?.jsonPrimitive?.content?.takeIf { it.isNotBlank() } ?: return null
        val attributes = obj["attributes"]?.jsonObject?.let(::parseAttributes).orEmpty()

        val availableAt = obj["available-at"]?.jsonObject?.let { aa ->
            val url = aa["url"]?.jsonPrimitive?.content ?: return@let null
            val group = aa["group"]?.jsonPrimitive?.content ?: return@let null
            val module = aa["module"]?.jsonPrimitive?.content ?: return@let null
            val version = aa["version"]?.jsonPrimitive?.content ?: return@let null
            AvailableAt(url = url, group = group, module = module, version = version)
        }

        val files = obj["files"]?.jsonArray?.mapNotNull { el ->
            val fileObj = el.jsonObject
            val fileName = fileObj["name"]?.jsonPrimitive?.content ?: return@mapNotNull null
            val fileUrl = fileObj["url"]?.jsonPrimitive?.content ?: return@mapNotNull null
            if (!isSafeRelativeUrl(fileUrl)) {
                throw IllegalArgumentException("Unsafe or non-relative file url in module metadata: '$fileUrl'")
            }
            ModuleFile(name = fileName, url = fileUrl)
        }.orEmpty()

        val dependencies = obj["dependencies"]?.jsonArray?.mapNotNull { el ->
            parseDependency(el.jsonObject)
        }.orEmpty()

        val constraints = obj["dependencyConstraints"]?.jsonArray?.mapNotNull { el ->
            parseConstraint(el.jsonObject)
        }.orEmpty()

        if (availableAt != null && (files.isNotEmpty() || constraints.isNotEmpty())) {
            throw IllegalArgumentException(
                "Variant '$name' declares 'available-at' alongside 'files' or 'dependencyConstraints'"
            )
        }

        return ModuleVariant(
            name = name,
            attributes = attributes,
            files = files,
            dependencies = dependencies,
            dependencyConstraints = constraints,
            availableAt = availableAt
        )
    }

    private fun parseDependency(obj: JsonObject): ModuleDependency? {
        val group = obj["group"]?.jsonPrimitive?.content ?: return null
        val module = obj["module"]?.jsonPrimitive?.content ?: return null
        val version = obj["version"]?.jsonObject?.let(::parseVersionConstraint)
        val excludes = obj["excludes"]?.jsonArray?.map { el ->
            val exObj = el.jsonObject
            ModuleExclude(
                group = exObj["group"]?.jsonPrimitive?.content ?: "*",
                module = exObj["module"]?.jsonPrimitive?.content ?: "*"
            )
        }.orEmpty()
        val attributes = obj["attributes"]?.jsonObject?.let(::parseAttributes).orEmpty()
        val selector = obj["thirdPartyCompatibility"]
            ?.jsonObject
            ?.get("artifactSelector")
            ?.jsonObject
            ?.let { sel ->
                val type = sel["type"]?.jsonPrimitive?.content
                ArtifactSelector(
                    name = sel["name"]?.jsonPrimitive?.content,
                    type = type,
                    extension = sel["extension"]?.jsonPrimitive?.content ?: type,
                    classifier = sel["classifier"]?.jsonPrimitive?.content
                )
            }
        return ModuleDependency(
            group = group,
            module = module,
            version = version,
            excludes = excludes,
            attributes = attributes,
            artifactSelector = selector
        )
    }

    private fun parseConstraint(obj: JsonObject): ModuleDependencyConstraint? {
        val group = obj["group"]?.jsonPrimitive?.content ?: return null
        val module = obj["module"]?.jsonPrimitive?.content ?: return null
        val version = obj["version"]?.jsonObject?.let(::parseVersionConstraint)
        val attributes = obj["attributes"]?.jsonObject?.let(::parseAttributes).orEmpty()
        return ModuleDependencyConstraint(
            group = group,
            module = module,
            version = version,
            attributes = attributes
        )
    }

    private fun parseVersionConstraint(obj: JsonObject): ModuleVersionConstraint =
        ModuleVersionConstraint(
            requires = obj["requires"]?.jsonPrimitive?.content,
            prefers = obj["prefers"]?.jsonPrimitive?.content,
            strictly = obj["strictly"]?.jsonPrimitive?.content,
            rejects = obj["rejects"]?.jsonArray?.map { it.jsonPrimitive.content }.orEmpty()
        )

    private fun parseAttributes(obj: JsonObject): Map<String, Any> {
        val result = linkedMapOf<String, Any>()
        for ((key, value) in obj) {
            extractAttributeValue(value)?.let { result[key] = it }
        }
        return result
    }

    private fun extractAttributeValue(element: JsonElement): Any? {
        if (element is JsonPrimitive) {
            if (element.isString) return element.content
            element.booleanOrNull?.let { return it }
            element.intOrNull?.let { return it }
            return element.content
        }
        if (element is JsonArray) return null
        return null
    }

    fun isSafeRelativeUrl(url: String): Boolean {
        if (url.isBlank()) return false
        if (url.startsWith('/') || url.contains('\\')) return false
        if (url.contains("://") || Regex("^[a-zA-Z]+:").containsMatchIn(url)) return false
        if (url.split('/').any { it == ".." }) return false
        return true
    }
}
