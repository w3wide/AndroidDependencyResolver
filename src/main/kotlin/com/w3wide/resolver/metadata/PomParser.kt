package com.w3wide.resolver.metadata

import org.xml.sax.Attributes
import org.xml.sax.EntityResolver
import org.xml.sax.InputSource
import org.xml.sax.ext.DefaultHandler2
import java.io.StringReader
import javax.xml.parsers.SAXParserFactory

data class PomModel(
    val parent: PomParent? = null,
    val groupId: String? = null,
    val artifactId: String? = null,
    val version: String? = null,
    val packaging: String? = null,
    val properties: Map<String, String> = emptyMap(),
    val dependencyManagement: List<PomDependency> = emptyList(),
    val dependencies: List<PomDependency> = emptyList(),
    val profiles: List<PomProfile> = emptyList(),
    val relocation: PomRelocation? = null,
    val hasGradleMetadataMarker: Boolean = false
)

data class PomParent(
    val groupId: String?,
    val artifactId: String?,
    val version: String?
)

data class PomRelocation(
    val groupId: String?,
    val artifactId: String?,
    val version: String?
)

data class PomExclusion(
    val groupId: String,
    val artifactId: String
)

data class PomDependency(
    val groupId: String?,
    val artifactId: String?,
    val version: String?,
    val scope: String?,
    val type: String?,
    val classifier: String?,
    val optional: Boolean,
    val exclusions: List<PomExclusion> = emptyList()
)

data class PomProfile(
    val id: String?,
    val activeByDefault: Boolean,
    val activationPropertyName: String?,
    val properties: Map<String, String>,
    val dependencyManagement: List<PomDependency>,
    val dependencies: List<PomDependency>,
    val activationPropertyValue: String? = null
)

object PomParser {
    private const val GRADLE_5_MARKER = "do-not-remove: published-with-gradle-metadata"
    private const val GRADLE_6_MARKER = "do_not_remove: published-with-gradle-metadata"

    fun parse(rawXml: String): PomModel {
        val xml = stripUtf8Bom(rawXml)
        val factory = SAXParserFactory.newInstance().apply {
            isNamespaceAware = true
            isValidating = false
            setFeatureSafe("http://apache.org/xml/features/disallow-doctype-decl", true)
            setFeatureSafe("http://xml.org/sax/features/external-general-entities", false)
            setFeatureSafe("http://xml.org/sax/features/external-parameter-entities", false)
            setFeatureSafe("http://apache.org/xml/features/nonvalidating/load-external-dtd", false)
        }
        val parser = factory.newSAXParser()
        val handler = PomSaxHandler()
        parser.xmlReader.entityResolver = EntityResolver { _, _ -> InputSource(StringReader("")) }
        try {
            parser.setProperty("http://xml.org/sax/properties/lexical-handler", handler)
        } catch (_: Exception) {
        }
        parser.parse(InputSource(StringReader(xml)), handler)
        return handler.build()
    }

    private fun stripUtf8Bom(text: String): String =
        if (text.isNotEmpty() && text[0] == '\uFEFF') text.substring(1) else text

    private fun SAXParserFactory.setFeatureSafe(feature: String, value: Boolean) {
        try {
            setFeature(feature, value)
        } catch (_: Exception) {
        }
    }

    private class PomSaxHandler : DefaultHandler2() {
        private val path = ArrayDeque<String>()
        private val textBuf = StringBuilder()

        private var rootValid = false
        private var hasGradleMarker = false

        private var groupId: String? = null
        private var artifactId: String? = null
        private var version: String? = null
        private var packaging: String? = null

        private var parentGroupId: String? = null
        private var parentArtifactId: String? = null
        private var parentVersion: String? = null
        private var hasParent = false

        private var relocationGroupId: String? = null
        private var relocationArtifactId: String? = null
        private var relocationVersion: String? = null
        private var hasRelocation = false

        private val properties = linkedMapOf<String, String>()
        private val dependencyManagement = mutableListOf<PomDependency>()
        private val dependencies = mutableListOf<PomDependency>()
        private val profiles = mutableListOf<PomProfile>()

        private var currentDep: MutableDep? = null
        private var currentDepTarget: MutableList<PomDependency>? = null
        private var currentExclusionGroup: String? = null
        private var currentExclusionArtifact: String? = null

        private var currentProfile: MutableProfile? = null

        override fun comment(ch: CharArray, start: Int, length: Int) {
            if (path.size == 1 && rootValid) {
                val value = String(ch, start, length)
                if (value.contains(GRADLE_5_MARKER) || value.contains(GRADLE_6_MARKER)) {
                    hasGradleMarker = true
                }
            }
        }

        override fun startElement(uri: String?, localName: String?, qName: String?, attributes: Attributes?) {
            val tag = localName?.takeIf { it.isNotEmpty() } ?: qName.orEmpty()
            path.addLast(tag)
            textBuf.setLength(0)

            val depth = path.size
            if (depth == 1) {
                rootValid = tag == "project" || tag == "model"
                if (!rootValid) {
                    throw IllegalArgumentException("Unexpected POM root element '<$tag>'; expected <project> or <model>")
                }
                return
            }

            if (pathEquals("project", "parent") || pathEquals("model", "parent")) {
                hasParent = true
            } else if (matchesRelocationPath()) {
                hasRelocation = true
            } else if (matchesProfilePath()) {
                currentProfile = MutableProfile()
            } else if (matchesRootDepPath()) {
                currentDep = MutableDep()
                currentDepTarget = dependencies
            } else if (matchesRootDepMgmtPath()) {
                currentDep = MutableDep()
                currentDepTarget = dependencyManagement
            } else if (matchesProfileDepPath()) {
                currentDep = MutableDep()
                currentDepTarget = currentProfile?.dependencies
            } else if (matchesProfileDepMgmtPath()) {
                currentDep = MutableDep()
                currentDepTarget = currentProfile?.dependencyManagement
            } else if (currentDep != null && tag == "exclusion") {
                currentExclusionGroup = null
                currentExclusionArtifact = null
            }
        }

        override fun characters(ch: CharArray, start: Int, length: Int) {
            textBuf.append(ch, start, length)
        }

        override fun endElement(uri: String?, localName: String?, qName: String?) {
            val tag = localName?.takeIf { it.isNotEmpty() } ?: qName.orEmpty()
            val text = textBuf.toString().trim()
            val depth = path.size

            if (depth == 2) {
                when (tag) {
                    "groupId" -> groupId = text.ifEmpty { null }
                    "artifactId" -> artifactId = text.ifEmpty { null }
                    "version" -> version = text.ifEmpty { null }
                    "packaging" -> packaging = text.ifEmpty { null }
                }
            } else if (depth == 3 && parentIs("parent")) {
                when (tag) {
                    "groupId" -> parentGroupId = text.ifEmpty { null }
                    "artifactId" -> parentArtifactId = text.ifEmpty { null }
                    "version" -> parentVersion = text.ifEmpty { null }
                }
            } else if (depth == 3 && parentIs("properties")) {
                if (tag.isNotEmpty()) {
                    properties[tag] = text
                }
            } else if (depth == 4 && pathEndsWith("distributionManagement", "relocation", tag)) {
                when (tag) {
                    "groupId" -> relocationGroupId = text.ifEmpty { null }
                    "artifactId" -> relocationArtifactId = text.ifEmpty { null }
                    "version" -> relocationVersion = text.ifEmpty { null }
                }
            } else if (currentProfile != null && pathContains("profile")) {
                handleProfileEnd(tag, text)
            }

            if (currentDep != null) {
                handleDepEnd(tag, text)
            }

            path.removeLastOrNull()
            textBuf.setLength(0)
        }

        private fun handleProfileEnd(tag: String, text: String) {
            val profile = currentProfile ?: return
            if (matchesProfilePath()) {
                profiles.add(profile.build())
                currentProfile = null
                return
            }
            if (pathEndsWith("profile", "id")) {
                profile.id = text.ifEmpty { null }
            } else if (pathEndsWith("profile", "activation", "activeByDefault")) {
                profile.activeByDefault = text.equals("true", ignoreCase = true)
            } else if (pathEndsWith("profile", "activation", "property", "name")) {
                profile.activationPropertyName = text.ifEmpty { null }
            } else if (pathEndsWith("profile", "activation", "property", "value")) {
                profile.activationPropertyValue = text.ifEmpty { null }
            } else if (path.size == 5 && pathEndsWith("profile", "properties", tag)) {
                if (tag.isNotEmpty()) {
                    profile.properties[tag] = text
                }
            }
        }

        private fun handleDepEnd(tag: String, text: String) {
            val dep = currentDep ?: return
            if (tag == "dependency" && (
                    matchesRootDepPath() ||
                        matchesRootDepMgmtPath() ||
                        matchesProfileDepPath() ||
                        matchesProfileDepMgmtPath()
                    )
            ) {
                currentDepTarget?.add(dep.build())
                currentDep = null
                currentDepTarget = null
                return
            }

            if (tag == "exclusion" && parentIs("exclusions")) {
                dep.exclusions.add(
                    PomExclusion(
                        groupId = currentExclusionGroup?.takeIf { it.isNotEmpty() } ?: "*",
                        artifactId = currentExclusionArtifact?.takeIf { it.isNotEmpty() } ?: "*"
                    )
                )
                return
            }

            if (parentIs("exclusion")) {
                when (tag) {
                    "groupId" -> currentExclusionGroup = text
                    "artifactId" -> currentExclusionArtifact = text
                }
                return
            }

            if (parentIs("dependency")) {
                when (tag) {
                    "groupId" -> dep.groupId = text.ifEmpty { null }
                    "artifactId" -> dep.artifactId = text.ifEmpty { null }
                    "version" -> dep.version = text.ifEmpty { null }
                    "scope" -> dep.scope = text.ifEmpty { null }
                    "type" -> dep.type = text.ifEmpty { null }
                    "classifier" -> dep.classifier = text.ifEmpty { null }
                    "optional" -> dep.optional = text.equals("true", ignoreCase = true)
                }
            }
        }

        private fun pathEquals(vararg expected: String): Boolean {
            if (path.size != expected.size) return false
            var i = 0
            for (segment in path) {
                if (segment != expected[i]) return false
                i++
            }
            return true
        }

        private fun pathEndsWith(vararg suffix: String): Boolean {
            if (path.size < suffix.size) return false
            val list = path.toList()
            val offset = list.size - suffix.size
            for (i in suffix.indices) {
                if (list[offset + i] != suffix[i]) return false
            }
            return true
        }

        private fun parentIs(expectedParent: String): Boolean {
            if (path.size < 2) return false
            val list = path.toList()
            return list[list.size - 2] == expectedParent
        }

        private fun pathContains(tag: String): Boolean = tag in path

        private fun matchesRelocationPath(): Boolean =
            path.size == 3 && pathEndsWith("distributionManagement", "relocation")

        private fun matchesProfilePath(): Boolean =
            path.size == 3 && pathEndsWith("profiles", "profile")

        private fun matchesRootDepPath(): Boolean =
            path.size == 3 && pathEndsWith("dependencies", "dependency")

        private fun matchesRootDepMgmtPath(): Boolean =
            path.size == 4 && pathEndsWith("dependencyManagement", "dependencies", "dependency")

        private fun matchesProfileDepPath(): Boolean =
            path.size == 5 && pathEndsWith("profile", "dependencies", "dependency")

        private fun matchesProfileDepMgmtPath(): Boolean =
            path.size == 6 && pathEndsWith("profile", "dependencyManagement", "dependencies", "dependency")

        fun build(): PomModel = PomModel(
            parent = if (hasParent) PomParent(parentGroupId, parentArtifactId, parentVersion) else null,
            groupId = groupId,
            artifactId = artifactId,
            version = version,
            packaging = packaging,
            properties = properties,
            dependencyManagement = dependencyManagement,
            dependencies = dependencies,
            profiles = profiles,
            relocation = if (hasRelocation) {
                PomRelocation(relocationGroupId, relocationArtifactId, relocationVersion)
            } else {
                null
            },
            hasGradleMetadataMarker = hasGradleMarker
        )
    }

    private class MutableDep {
        var groupId: String? = null
        var artifactId: String? = null
        var version: String? = null
        var scope: String? = null
        var type: String? = null
        var classifier: String? = null
        var optional: Boolean = false
        val exclusions = mutableListOf<PomExclusion>()

        fun build(): PomDependency = PomDependency(
            groupId = groupId,
            artifactId = artifactId,
            version = version,
            scope = scope,
            type = type,
            classifier = classifier,
            optional = optional,
            exclusions = exclusions.toList()
        )
    }

    private class MutableProfile {
        var id: String? = null
        var activeByDefault: Boolean = false
        var activationPropertyName: String? = null
        var activationPropertyValue: String? = null
        val properties = linkedMapOf<String, String>()
        val dependencyManagement = mutableListOf<PomDependency>()
        val dependencies = mutableListOf<PomDependency>()

        fun build(): PomProfile = PomProfile(
            id = id,
            activeByDefault = activeByDefault,
            activationPropertyName = activationPropertyName,
            properties = properties,
            dependencyManagement = dependencyManagement,
            dependencies = dependencies,
            activationPropertyValue = activationPropertyValue
        )
    }
}
