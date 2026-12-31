package com.w3wide.resolver

import com.w3wide.resolver.metadata.PomDependency
import com.w3wide.resolver.metadata.PomExclusion
import com.w3wide.resolver.metadata.PomModel
import com.w3wide.resolver.metadata.PomModelMerger
import com.w3wide.resolver.metadata.PomParent
import com.w3wide.resolver.metadata.PomProfile
import com.w3wide.resolver.model.Coordinate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class PomModelMergerTest {
    @Test
    fun `normalizes JarDependencyType packagings and implicit classifiers`() {
        assertEquals("jar", PomModelMerger.normalizePackagingToExtension("bundle"))
        assertEquals("jar", PomModelMerger.normalizePackagingToExtension("test-jar"))
        assertEquals("jar", PomModelMerger.normalizePackagingToExtension("ejb-client"))
        assertEquals("jar", PomModelMerger.normalizePackagingToExtension("maven-plugin"))
        assertEquals("jar", PomModelMerger.normalizePackagingToExtension("eclipse-plugin"))
        assertEquals("aar", PomModelMerger.normalizePackagingToExtension("aar"))
        assertEquals("pom", PomModelMerger.normalizePackagingToExtension("pom"))

        assertEquals("tests", PomModelMerger.implicitClassifier("test-jar"))
        assertEquals("client", PomModelMerger.implicitClassifier("ejb-client"))
        assertNull(PomModelMerger.implicitClassifier("jar"))
    }

    @Test
    fun `merges dependencyManagement with parent then BOM then current precedence`() {
        val key = PomModelMerger.managementKey("com.example", "lib")
        val parentMgmt = mapOf(key to dep("com.example", "lib", "1.0.0"))
        val bomMgmt = mapOf(key to dep("com.example", "lib", "2.0.0"))
        val currentMgmt = listOf(dep("com.example", "lib", "3.0.0"))

        val merged = PomModelMerger.mergeDependencyManagement(parentMgmt, bomMgmt, currentMgmt, emptyMap())
        assertEquals("3.0.0", merged[key]?.version)

        val bomOverParent = PomModelMerger.mergeDependencyManagement(parentMgmt, bomMgmt, emptyList(), emptyMap())
        assertEquals("2.0.0", bomOverParent[key]?.version)
    }

    @Test
    fun `import bom entries are not emitted as direct managed entries`() {
        val bomEntry = PomDependency("com.example", "bom", "1.0.0", scope = "import", type = "pom", classifier = null, optional = false)
        val merged = PomModelMerger.mergeDependencyManagement(emptyMap(), emptyMap(), listOf(bomEntry), emptyMap())
        assertTrue(merged.isEmpty())
    }

    @Test
    fun `active profile with negated property overrides activeByDefault`() {
        val defaultProfile = PomProfile("default", activeByDefault = true, activationPropertyName = null, emptyMap(), emptyList(), emptyList())
        val negatedProfile = PomProfile("no-flag", activeByDefault = false, activationPropertyName = "!myFlag", emptyMap(), emptyList(), emptyList())

        val activeWhenMissing = PomModelMerger.resolveActiveProfiles(listOf(defaultProfile, negatedProfile), emptyMap())
        assertEquals(listOf("no-flag"), activeWhenMissing.map { it.id })

        val activeWhenPresent = PomModelMerger.resolveActiveProfiles(listOf(defaultProfile, negatedProfile), mapOf("myFlag" to "1"))
        assertEquals(listOf("default"), activeWhenPresent.map { it.id })
    }

    @Test
    fun `builds built-in project and parent property aliases`() {
        val coord = Coordinate("com.example", "child", "2.0.0")
        val pom = PomModel(
            parent = PomParent("com.example", "parent", "1.0.0"),
            version = "2.0.0",
            properties = mapOf("dep.ver" to "${'$'}{project.version}")
        )
        val props = PomModelMerger.buildProperties(coord, pom, emptyMap(), emptyList())
        assertEquals("2.0.0", props["project.version"])
        assertEquals("1.0.0", props["parent.version"])
        assertEquals("2.0.0", PomModelMerger.substituteProperties("${'$'}{dep.ver}", props))
    }

    @Test
    fun `inherits exclusions from dependencyManagement and drops self dependencies`() {
        val owner = Coordinate("com.example", "app", "1.0.0")
        val mgmtKey = PomModelMerger.managementKey("org.foo", "bar")
        val mgmt = mapOf(
            mgmtKey to dep(
                "org.foo",
                "bar",
                "1.2.3",
                exclusions = listOf(PomExclusion("org.excluded", "*"))
            )
        )
        val raw = listOf(
            dep("com.example", "app", "1.0.0"),
            dep("org.foo", "bar", null)
        )
        val normalized = PomModelMerger.normalizeDependencies(owner, raw, mgmt, emptyMap())
        assertEquals(1, normalized.size)
        assertEquals("1.2.3", normalized[0].coordinate.version)
        assertEquals("org.excluded", normalized[0].exclusions.first().groupId)
        assertEquals("*", normalized[0].exclusions.first().artifactId)
    }

    private fun dep(
        groupId: String,
        artifactId: String,
        version: String?,
        exclusions: List<PomExclusion> = emptyList()
    ) = PomDependency(
        groupId = groupId,
        artifactId = artifactId,
        version = version,
        scope = null,
        type = null,
        classifier = null,
        optional = false,
        exclusions = exclusions
    )
}
