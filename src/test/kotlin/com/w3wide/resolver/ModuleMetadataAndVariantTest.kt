package com.w3wide.resolver

import com.w3wide.resolver.metadata.ModuleMetadataParser
import com.w3wide.resolver.metadata.VariantSelector
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class ModuleMetadataAndVariantTest {
    private val selector = VariantSelector(targetJvmVersion = 17, preferRuntime = true)

    @Test
    fun `prefers androidJvm runtime variant over jvm and documentation`() {
        val json = """
            {
              "formatVersion": "1.1",
              "variants": [
                {
                  "name": "javadocElements",
                  "attributes": { "org.gradle.category": "documentation" },
                  "files": [{ "name": "lib-javadoc.jar", "url": "lib-javadoc.jar" }]
                },
                {
                  "name": "jvmRuntimeElements",
                  "attributes": {
                    "org.gradle.category": "library",
                    "org.gradle.usage": "java-runtime",
                    "org.gradle.jvm.environment": "standard-jvm",
                    "org.jetbrains.kotlin.platform.type": "jvm"
                  },
                  "available-at": {
                    "url": "../../lib-jvm/1.0/lib-jvm-1.0.module",
                    "group": "com.example",
                    "module": "lib-jvm",
                    "version": "1.0"
                  }
                },
                {
                  "name": "androidRuntimeElements",
                  "attributes": {
                    "org.gradle.category": "library",
                    "org.gradle.usage": "java-runtime",
                    "org.gradle.jvm.environment": "android",
                    "org.jetbrains.kotlin.platform.type": "androidJvm"
                  },
                  "available-at": {
                    "url": "../../lib-android/1.0/lib-android-1.0.module",
                    "group": "com.example",
                    "module": "lib-android",
                    "version": "1.0"
                  }
                }
              ]
            }
        """.trimIndent()

        val metadata = ModuleMetadataParser.parse(json)
        val selected = selector.selectBestVariant(metadata)
        assertNotNull(selected)
        assertEquals("androidRuntimeElements", selected.name)
        assertEquals("lib-android", selected.availableAt?.module)
    }

    @Test
    fun `rejects unsafe absolute file urls`() {
        val badJson = """
            {
              "formatVersion": "1.1",
              "variants": [
                {
                  "name": "runtime",
                  "files": [{ "name": "bad.jar", "url": "https://evil.example/bad.jar" }]
                }
              ]
            }
        """.trimIndent()

        assertFailsWith<IllegalArgumentException> {
            ModuleMetadataParser.parse(badJson)
        }
    }

    @Test
    fun `rejects available-at combined with files`() {
        val badJson = """
            {
              "formatVersion": "1.1",
              "variants": [
                {
                  "name": "runtime",
                  "files": [{ "name": "a.jar", "url": "a.jar" }],
                  "available-at": {
                    "url": "../other/1.0/other-1.0.module",
                    "group": "com.example",
                    "module": "other",
                    "version": "1.0"
                  }
                }
              ]
            }
        """.trimIndent()

        assertFailsWith<IllegalArgumentException> {
            ModuleMetadataParser.parse(badJson)
        }
    }

    @Test
    fun `rejects relative path traversal file urls`() {
        val traversalJson = """
            {
              "formatVersion": "1.1",
              "variants": [
                {
                  "name": "runtime",
                  "files": [{ "name": "evil.jar", "url": "../../../../evil.jar" }]
                }
              ]
            }
        """.trimIndent()

        assertFailsWith<IllegalArgumentException> {
            ModuleMetadataParser.parse(traversalJson)
        }
        assertTrue(ModuleMetadataParser.isSafeRelativeUrl("../33.7.1-jre/guava-33.7.1-jre.jar"))
        assertFalse(ModuleMetadataParser.isSafeRelativeUrl("../../evil.jar"))
        assertFalse(ModuleMetadataParser.isSafeRelativeUrl("a/../../../evil.jar"))
        assertFalse(ModuleMetadataParser.isSafeRelativeUrl("../"))
    }
}
