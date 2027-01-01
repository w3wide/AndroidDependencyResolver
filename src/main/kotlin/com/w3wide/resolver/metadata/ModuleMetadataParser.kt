package com.w3wide.resolver.metadata

import com.w3wide.resolver.model.isSafePathSegment
import kotlinx.serialization.json.Json
import com.w3wide.resolver.model.isSafePathSegment
import kotlinx.serialization.json.JsonArray
import com.w3wide.resolver.model.isSafePathSegment
import kotlinx.serialization.json.JsonElement
import com.w3wide.resolver.model.isSafePathSegment
import kotlinx.serialization.json.JsonNull
import com.w3wide.resolver.model.isSafePathSegment
import kotlinx.serialization.json.JsonObject
import com.w3wide.resolver.model.isSafePathSegment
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
        val formatVersion = root.string("formatVersion")
            ?: throw IllegalArgumentException("Missing 'formatVersion' in Gradle module metadata")

        val componentAttributes = root.obj("component")
            ?.obj("attributes")
            ?.let(::parseAttributes)
            .orEmpty()

        val variants = root.array("variants")?.mapNotNull { element ->
            (element as? JsonObject)?.let(::parseVariant)
        }.orEmpty()

        return ModuleMetadata(
            formatVersion = formatVersion,
            componentAttributes = componentAttributes,
            variants = variants
        )
    }

    private fun JsonObject.string(key: String): String? =
        (this[key] as? JsonPrimitive)?.contentOrNull

    private fun JsonObject.obj(key: String): JsonObject? =
        this[key] as? JsonObject

    private fun JsonObject.array(key: String): JsonArray? =
        this[key] as? JsonArray

    private fun JsonObject.safeSegment(key: String): String? =
        string(key)?.takeIf(String::isSafePathSegment)

    private fun parseVariant(obj: JsonObject): ModuleVariant? {
        val name = obj.string("name")?.takeIf { it.isNotBlank() } ?: return null
        val attributes = obj.obj("attributes")?.let(::parseAttributes).orEmpty()

        val availableAt = obj.obj("available-at")?.let { aa ->
            val url = aa.string("url")?.takeIf(::isSafeRedirectUrl) ?: return@let null
            val group = aa.safeSegment("group") ?: return@let null
            val module = aa.safeSegment("module") ?: return@let null
            val version = aa.safeSegment("version") ?: return@let null
            AvailableAt(url = url, group = group, module = module, version = version)
        }

        val files = obj.array("files")?.mapNotNull { el ->
            val fileObj = el as? JsonObject ?: return@mapNotNull null
            val fileName = fileObj.string("name") ?: return@mapNotNull null
            val fileUrl = fileObj.string("url") ?: return@mapNotNull null
            if (!isSafeRelativeUrl(fileUrl)) {
                throw IllegalArgumentException("Unsafe or non-relative file url in module metadata: '$fileUrl'")
            }
            ModuleFile(name = fileName, url = fileUrl)
        }.orEmpty()

        val dependencies = obj.array("dependencies")?.mapNotNull { el ->
            (el as? JsonObject)?.let(::parseDependency)
        }.orEmpty()

        val constraints = obj.array("dependencyConstraints")?.mapNotNull { el ->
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
        val group = obj.string("group") ?: return null
        val module = obj.string("module") ?: return null
        val version = obj.obj("version")?.let(::parseVersionConstraint)
        val excludes = obj.array("excludes")?.mapNotNull { el ->
            val exObj = el as? JsonObject ?: return@mapNotNull null
            ModuleExclude(
                group = exObj.string("group") ?: "*",
                module = exObj.string("module") ?: "*"
            )
        }.orEmpty()
        val attributes = obj.obj("attributes")?.let(::parseAttributes).orEmpty()
        val selector = obj.obj("thirdPartyCompatibility")
            ?.obj("artifactSelector")
            ?.let { sel ->
                val type = sel.string("type")
                ArtifactSelector(
                    name = sel.string("name"),
                    type = type,
                    extension = sel.string("extension") ?: type,
                    classifier = sel.string("classifier")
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
        val group = obj.string("group") ?: return null
        val module = obj.string("module") ?: return null
        val version = obj.obj("version")?.let(::parseVersionConstraint)
        val attributes = obj.obj("attributes")?.let(::parseAttributes).orEmpty()
        return ModuleDependencyConstraint(
            group = group,
            module = module,
            version = version,
            attributes = attributes
        )
    }

    private fun parseVersionConstraint(obj: JsonObject): ModuleVersionConstraint =
        ModuleVersionConstraint(
            requires = obj.string("requires"),
            prefers = obj.string("prefers"),
            strictly = obj.string("strictly"),
            rejects = obj.array("rejects")?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull }.orEmpty()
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
        // Allow at most one parent step so sibling-version references like '../33.7.1-jre/guava-33.7.1-jre.jar'
        // stay within the artifact's own groupId/artifactId directory while blocking directory escapes.
        var depth = 0
        for (segment in url.split('/')) {
            if (segment.isEmpty() || segment == ".") continue
            if (segment == "..") {
                depth--
                if (depth < -1) return false
            } else {
                depth++
            }
        }
        return depth >= 0
    }

    private val SCHEME_REGEX = Regex("^[a-zA-Z][a-zA-Z0-9+.-]*:")
}
