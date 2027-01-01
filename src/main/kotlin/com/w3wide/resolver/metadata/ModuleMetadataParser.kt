package com.w3wide.resolver.metadata

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull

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
        val root = json.parseToJsonElement(content) as? JsonObject
            ?: throw IllegalArgumentException("Gradle module metadata root must be a JSON object")
        val formatVersion = root["formatVersion"].asStringOrNull()
            ?: throw IllegalArgumentException("Missing 'formatVersion' in Gradle module metadata")

        val componentAttributes = (root["component"] as? JsonObject)
            ?.get("attributes")
            ?.let { it as? JsonObject }
            ?.let(::parseAttributes)
            .orEmpty()

        val variants = (root["variants"] as? JsonArray)?.mapNotNull { element ->
            (element as? JsonObject)?.let(::parseVariant)
        }.orEmpty()

        return ModuleMetadata(
            formatVersion = formatVersion,
            componentAttributes = componentAttributes,
            variants = variants
        )
    }

    private fun JsonElement?.asStringOrNull(): String? =
        (this as? JsonPrimitive)?.contentOrNull

    private fun parseVariant(obj: JsonObject): ModuleVariant? {
        val name = obj["name"].asStringOrNull()?.takeIf { it.isNotBlank() } ?: return null
        val attributes = (obj["attributes"] as? JsonObject)?.let(::parseAttributes).orEmpty()

        val availableAt = (obj["available-at"] as? JsonObject)?.let { aa ->
            val url = aa["url"].asStringOrNull()?.takeIf { isSafeRedirectUrl(it) } ?: return@let null
            val group = aa["group"].asStringOrNull()?.takeIf { isSafeCoordSegment(it) } ?: return@let null
            val module = aa["module"].asStringOrNull()?.takeIf { isSafeCoordSegment(it) } ?: return@let null
            val version = aa["version"].asStringOrNull()?.takeIf { isSafeCoordSegment(it) } ?: return@let null
            AvailableAt(url = url, group = group, module = module, version = version)
        }

        val files = (obj["files"] as? JsonArray)?.mapNotNull { el ->
            val fileObj = el as? JsonObject ?: return@mapNotNull null
            val fileName = fileObj["name"].asStringOrNull() ?: return@mapNotNull null
            val fileUrl = fileObj["url"].asStringOrNull() ?: return@mapNotNull null
            if (!isSafeRelativeUrl(fileUrl)) {
                throw IllegalArgumentException("Unsafe or non-relative file url in module metadata: '$fileUrl'")
            }
            ModuleFile(name = fileName, url = fileUrl)
        }.orEmpty()

        val dependencies = (obj["dependencies"] as? JsonArray)?.mapNotNull { el ->
            (el as? JsonObject)?.let(::parseDependency)
        }.orEmpty()

        val constraints = (obj["dependencyConstraints"] as? JsonArray)?.mapNotNull { el ->
            (el as? JsonObject)?.let(::parseConstraint)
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
        val group = obj["group"].asStringOrNull() ?: return null
        val module = obj["module"].asStringOrNull() ?: return null
        val version = (obj["version"] as? JsonObject)?.let(::parseVersionConstraint)
        val excludes = (obj["excludes"] as? JsonArray)?.mapNotNull { el ->
            val exObj = el as? JsonObject ?: return@mapNotNull null
            ModuleExclude(
                group = exObj["group"].asStringOrNull() ?: "*",
                module = exObj["module"].asStringOrNull() ?: "*"
            )
        }.orEmpty()
        val attributes = (obj["attributes"] as? JsonObject)?.let(::parseAttributes).orEmpty()
        val selector = (obj["thirdPartyCompatibility"] as? JsonObject)
            ?.get("artifactSelector")
            ?.let { it as? JsonObject }
            ?.let { sel ->
                val type = sel["type"].asStringOrNull()
                ArtifactSelector(
                    name = sel["name"].asStringOrNull(),
                    type = type,
                    extension = sel["extension"].asStringOrNull() ?: type,
                    classifier = sel["classifier"].asStringOrNull()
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
        val group = obj["group"].asStringOrNull() ?: return null
        val module = obj["module"].asStringOrNull() ?: return null
        val version = (obj["version"] as? JsonObject)?.let(::parseVersionConstraint)
        val attributes = (obj["attributes"] as? JsonObject)?.let(::parseAttributes).orEmpty()
        return ModuleDependencyConstraint(
            group = group,
            module = module,
            version = version,
            attributes = attributes
        )
    }

    private fun parseVersionConstraint(obj: JsonObject): ModuleVersionConstraint =
        ModuleVersionConstraint(
            requires = obj["requires"].asStringOrNull(),
            prefers = obj["prefers"].asStringOrNull(),
            strictly = obj["strictly"].asStringOrNull(),
            rejects = (obj["rejects"] as? JsonArray)?.mapNotNull { it.asStringOrNull() }.orEmpty()
        )

    private fun parseAttributes(obj: JsonObject): Map<String, Any> {
        val result = linkedMapOf<String, Any>()
        for ((key, value) in obj) {
            extractAttributeValue(value)?.let { result[key] = it }
        }
        return result
    }

    private fun extractAttributeValue(element: JsonElement): Any? {
        if (element is JsonNull) return null
        if (element is JsonPrimitive) {
            if (element.isString) return element.content
            element.booleanOrNull?.let { return it }
            element.intOrNull?.let { return it }
            return element.contentOrNull
        }
        return null
    }

    private fun isSafeCoordSegment(value: String): Boolean =
        value.isNotBlank() && value != "." && value != ".." &&
            !value.contains('/') && !value.contains('\\') && !value.contains('\u0000')

    private fun isSafeRedirectUrl(url: String): Boolean {
        if (url.isBlank() || url.startsWith('/') || url.contains('\\')) return false
        if (url.any { it.code < 0x20 }) return false
        if (url.contains("://") || SCHEME_REGEX.containsMatchIn(url)) return false
        return true
    }

    fun isSafeRelativeUrl(url: String): Boolean {
        if (url.isBlank()) return false
        if (url.startsWith('/') || url.contains('\\')) return false
        if (url.any { it.code < 0x20 }) return false
        val lower = url.lowercase()
        if (lower.contains("%2e") || lower.contains("%2f") || lower.contains("%5c")) return false
        if (url.contains("://") || SCHEME_REGEX.containsMatchIn(url)) return false
        if (url.split('/').any { it == ".." }) return false
        return true
    }

    private val SCHEME_REGEX = Regex("^[a-zA-Z][a-zA-Z0-9+.-]*:")
}
