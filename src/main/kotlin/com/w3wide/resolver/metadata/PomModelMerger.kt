package com.w3wide.resolver.metadata

import com.w3wide.resolver.model.Coordinate
import com.w3wide.resolver.model.Exclusion

data class NormalizedDependency(
    val coordinate: Coordinate,
    val scope: String,
    val optional: Boolean,
    val exclusions: List<Exclusion>
)

data class EffectivePom(
    val coordinate: Coordinate,
    val packaging: String,
    val extension: String,
    val properties: Map<String, String>,
    val dependencyManagement: Map<String, PomDependency>,
    val dependencies: List<NormalizedDependency>,
    val relocation: Coordinate?,
    val hasGradleMetadataMarker: Boolean
)

object PomModelMerger {
    private val PROPERTY_REGEX = Regex("""\$\{([^}]+)\}""")

    private val JAR_PACKAGING_TYPES = setOf(
        "jar",
        "bundle",
        "test-jar",
        "ejb-client",
        "ejb",
        "maven-plugin",
        "eclipse-plugin"
    )

    fun normalizePackagingToExtension(packagingOrType: String?): String {
        val normalized = packagingOrType?.trim()?.lowercase()?.takeIf { it.isNotEmpty() } ?: return "jar"
        return when {
            normalized == "aar" -> "aar"
            normalized == "pom" -> "pom"
            normalized in JAR_PACKAGING_TYPES -> "jar"
            else -> normalized
        }
    }

    fun implicitClassifier(type: String?): String? = when (type?.trim()?.lowercase()) {
        "test-jar" -> "tests"
        "ejb-client" -> "client"
        else -> null
    }

    fun resolveActiveProfiles(profiles: List<PomProfile>, properties: Map<String, String>): List<PomProfile> {
        val propertyActivated = profiles.filter { profile ->
            val propName = profile.activationPropertyName ?: return@filter false
            val expectedValue = profile.activationPropertyValue
            if (expectedValue != null) {
                if (expectedValue.startsWith("!")) {
                    properties[propName] != expectedValue.substring(1)
                } else {
                    properties[propName] == expectedValue
                }
            } else if (propName.startsWith("!")) {
                !properties.containsKey(propName.substring(1))
            } else {
                properties.containsKey(propName)
            }
        }
        if (propertyActivated.isNotEmpty()) return propertyActivated
        return profiles.filter { it.activeByDefault }
    }

    fun substituteProperties(value: String?, properties: Map<String, String>, maxDepth: Int = 8): String? {
        if (value == null || !value.contains("\${")) return value
        var current: String = value
        repeat(maxDepth) {
            var changed = false
            val replaced = PROPERTY_REGEX.replace(current) { match ->
                val key = match.groupValues[1].trim()
                val resolved = properties[key]
                if (resolved != null && resolved != match.value) {
                    changed = true
                    resolved
                } else {
                    match.value
                }
            }
            current = replaced
            if (!changed) return current
        }
        return current
    }

    fun buildProperties(
        requestedCoordinate: Coordinate,
        pom: PomModel,
        parentProperties: Map<String, String>,
        activeProfiles: List<PomProfile>,
        childProperties: Map<String, String> = emptyMap()
    ): Map<String, String> {
        val merged = linkedMapOf<String, String>()
        merged.putAll(parentProperties)
        merged.putAll(pom.properties)
        for (profile in activeProfiles) {
            merged.putAll(profile.properties)
        }
        merged.putAll(childProperties)

        val resolvedGroup = pom.groupId ?: pom.parent?.groupId ?: requestedCoordinate.groupId
        val resolvedArtifact = pom.artifactId ?: requestedCoordinate.artifactId
        val resolvedVersion = pom.version ?: pom.parent?.version ?: requestedCoordinate.version

        merged["project.groupId"] = resolvedGroup
        merged["pom.groupId"] = resolvedGroup
        merged["groupId"] = resolvedGroup

        merged["project.artifactId"] = resolvedArtifact
        merged["pom.artifactId"] = resolvedArtifact
        merged["artifactId"] = resolvedArtifact

        merged["project.version"] = resolvedVersion
        merged["pom.version"] = resolvedVersion
        merged["version"] = resolvedVersion

        pom.parent?.let { p ->
            p.groupId?.let {
                merged["parent.groupId"] = it
                merged["project.parent.groupId"] = it
            }
            p.artifactId?.let {
                merged["parent.artifactId"] = it
                merged["project.parent.artifactId"] = it
            }
            p.version?.let {
                merged["parent.version"] = it
                merged["project.parent.version"] = it
            }
        }
        return merged
    }

    fun managementKey(groupId: String, artifactId: String, type: String? = null, classifier: String? = null): String {
        val t = type?.lowercase()?.takeIf { it.isNotEmpty() } ?: "jar"
        val c = classifier?.takeIf { it.isNotEmpty() }.orEmpty()
        return "$groupId:$artifactId:$t:$c"
    }

    fun mergeDependencyManagement(
        parentMgmt: Map<String, PomDependency>,
        importedBomMgmt: Map<String, PomDependency>,
        currentMgmt: List<PomDependency>,
        properties: Map<String, String>
    ): Map<String, PomDependency> {
        val merged = linkedMapOf<String, PomDependency>()
        merged.putAll(parentMgmt)
        merged.putAll(importedBomMgmt)
        for (dep in currentMgmt) {
            val g = substituteProperties(dep.groupId, properties) ?: continue
            val a = substituteProperties(dep.artifactId, properties) ?: continue
            val v = substituteProperties(dep.version, properties)
            val s = substituteProperties(dep.scope, properties)
            val t = substituteProperties(dep.type, properties)
            val c = substituteProperties(dep.classifier, properties) ?: implicitClassifier(t)
            val resolvedExclusions = dep.exclusions.map {
                PomExclusion(
                    groupId = substituteProperties(it.groupId, properties) ?: it.groupId,
                    artifactId = substituteProperties(it.artifactId, properties) ?: it.artifactId
                )
            }
            val resolved = dep.copy(
                groupId = g,
                artifactId = a,
                version = v,
                scope = s,
                type = t,
                classifier = c,
                exclusions = resolvedExclusions
            )
            if (s.equals("import", ignoreCase = true) && t.equals("pom", ignoreCase = true)) {
                continue
            }
            merged[managementKey(g, a, t, c)] = resolved
        }
        return merged
    }

    fun normalizeDependencies(
        owner: Coordinate,
        rawDeps: List<PomDependency>,
        dependencyManagement: Map<String, PomDependency>,
        properties: Map<String, String>
    ): List<NormalizedDependency> {
        val resultByKey = linkedMapOf<String, NormalizedDependency>()

        for (dep in rawDeps) {
            val g = substituteProperties(dep.groupId, properties) ?: continue
            val a = substituteProperties(dep.artifactId, properties) ?: continue
            if (g == owner.groupId && a == owner.artifactId) continue

            val t = substituteProperties(dep.type, properties)
            val c = substituteProperties(dep.classifier, properties) ?: implicitClassifier(t)
            val key = managementKey(g, a, t, c)
            val managed = dependencyManagement[key] ?: if (t == null) {
                dependencyManagement[managementKey(g, a, "jar", c)]
                    ?: dependencyManagement[managementKey(g, a, "aar", c)]
            } else {
                null
            }

            val v = substituteProperties(dep.version, properties)?.takeIf { it.isNotBlank() }
                ?: managed?.version?.takeIf { it.isNotBlank() }
                ?: continue

            val scope = (substituteProperties(dep.scope, properties)
                ?: managed?.scope
                ?: "compile").lowercase()

            val effectiveExclusions = if (dep.exclusions.isNotEmpty()) {
                dep.exclusions
            } else {
                managed?.exclusions.orEmpty()
            }.map {
                Exclusion(
                    groupId = substituteProperties(it.groupId, properties) ?: it.groupId,
                    artifactId = substituteProperties(it.artifactId, properties) ?: it.artifactId
                )
            }

            val normalizedExt = normalizePackagingToExtension(t)
            val dedupKey = "$g:$a:$normalizedExt:${c.orEmpty()}"
            val ext = if (t != null) normalizedExt else null
            val candidate = NormalizedDependency(
                coordinate = Coordinate(
                    groupId = g,
                    artifactId = a,
                    version = v,
                    classifier = c,
                    extension = ext
                ),
                scope = scope,
                optional = dep.optional,
                exclusions = effectiveExclusions
            )
            val existing = resultByKey[dedupKey]
            if (existing == null || isStrongerDependency(candidate, existing)) {
                resultByKey[dedupKey] = candidate
            }
        }
        return resultByKey.values.toList()
    }

    private fun isStrongerDependency(candidate: NormalizedDependency, existing: NormalizedDependency): Boolean {
        if (existing.optional && !candidate.optional) return true
        if (!existing.optional && candidate.optional) return false
        return scopePriority(candidate.scope) > scopePriority(existing.scope)
    }

    private fun scopePriority(scope: String): Int = when (scope) {
        "compile" -> 3
        "runtime" -> 2
        "provided" -> 1
        else -> 0
    }
}
