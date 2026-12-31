package com.w3wide.resolver

import com.w3wide.resolver.http.ArtifactCache
import com.w3wide.resolver.model.Coordinate
import com.w3wide.resolver.model.MetadataSource
import com.w3wide.resolver.model.ResolutionError
import kotlinx.coroutines.test.runTest
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import java.io.File
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class ResolverMockServerTest {
    @Test
    fun `parses groovy kotlin and plain coordinate formats`() {
        assertEquals("com.squareup.okhttp3:okhttp:4.12.0", Coordinate.parse("com.squareup.okhttp3:okhttp:4.12.0").toString())
        assertEquals("com.squareup.okhttp3:okhttp:4.12.0", Coordinate.parse("implementation 'com.squareup.okhttp3:okhttp:4.12.0'").toString())
        assertEquals("com.squareup.okhttp3:okhttp:4.12.0", Coordinate.parse("implementation(\"com.squareup.okhttp3:okhttp:4.12.0\")").toString())
    }

    @Test
    fun `follows module available-at redirect to android variant and falls back to pom on 404`() = runTest {
        val server = MockWebServer()
        val depBytes = "fake-dep-jar".toByteArray()
        val depTmp = Files.createTempFile("dep", ".jar").toFile().apply { writeBytes(depBytes) }
        val depSha256 = ArtifactCache.digest(depTmp, "SHA-256")
        depTmp.delete()

        val rootBytes = "fake-android-aar".toByteArray()
        val rootTmp = Files.createTempFile("root", ".aar").toFile().apply { writeBytes(rootBytes) }
        val rootSha256 = ArtifactCache.digest(rootTmp, "SHA-256")
        rootTmp.delete()

        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse = when (request.path) {
                "/com/example/kmp/1.0/kmp-1.0.module" -> MockResponse().setBody(
                    """
                    {
                      "formatVersion": "1.1",
                      "variants": [
                        {
                          "name": "androidRuntime",
                          "attributes": {
                            "org.gradle.category": "library",
                            "org.gradle.usage": "java-runtime",
                            "org.gradle.jvm.environment": "android",
                            "org.jetbrains.kotlin.platform.type": "androidJvm"
                          },
                          "available-at": {
                            "url": "../../kmp-android/1.0/kmp-android-1.0.module",
                            "group": "com.example",
                            "module": "kmp-android",
                            "version": "1.0"
                          }
                        }
                      ]
                    }
                    """.trimIndent()
                )
                "/com/example/kmp-android/1.0/kmp-android-1.0.module" -> MockResponse().setBody(
                    """
                    {
                      "formatVersion": "1.1",
                      "variants": [
                        {
                          "name": "releaseRuntime",
                          "attributes": {
                            "org.gradle.category": "library",
                            "org.gradle.usage": "java-runtime",
                            "org.gradle.jvm.environment": "android",
                            "org.gradle.libraryelements": "aar"
                          },
                          "dependencies": [
                            { "group": "com.example", "module": "dep", "version": { "requires": "2.0" } }
                          ],
                          "files": [{ "name": "kmp-android-1.0.aar", "url": "kmp-android-1.0.aar" }]
                        }
                      ]
                    }
                    """.trimIndent()
                )
                "/com/example/kmp-android/1.0/kmp-android-1.0.aar" -> MockResponse().setBody(String(rootBytes))
                "/com/example/kmp-android/1.0/kmp-android-1.0.aar.sha256" -> MockResponse().setBody(rootSha256)
                "/com/example/dep/2.0/dep-2.0.module" -> MockResponse().setResponseCode(404)
                "/com/example/dep/2.0/dep-2.0.pom" -> MockResponse().setBody(
                    """
                    <project>
                      <modelVersion>4.0.0</modelVersion>
                      <groupId>com.example</groupId>
                      <artifactId>dep</artifactId>
                      <version>2.0</version>
                      <packaging>bundle</packaging>
                    </project>
                    """.trimIndent()
                )
                "/com/example/dep/2.0/dep-2.0.jar" -> MockResponse().setBody(String(depBytes))
                "/com/example/dep/2.0/dep-2.0.jar.sha256" -> MockResponse().setBody(depSha256)
                else -> MockResponse().setResponseCode(404)
            }
        }
        server.start()
        try {
            val cacheDir = Files.createTempDirectory("adr-cache").toFile()
            val outDir = Files.createTempDirectory("adr-out").toFile()
            val resolver = AndroidResolver.create {
                clearDefaultRepositories()
                addRepository("local", server.url("/").toString())
                this.cacheDir = cacheDir
            }

            val result = resolver.resolveAndDownload("com.example:kmp:1.0", outDir)
            assertEquals(2, result.artifacts.size)
            val androidArt = result.artifacts.first { it.coordinate.artifactId == "kmp-android" }
            val depArt = result.artifacts.first { it.coordinate.artifactId == "dep" }

            assertEquals(MetadataSource.GRADLE_MODULE, androidArt.metadataSource)
            assertEquals("aar", androidArt.extension)
            assertTrue(androidArt.file?.isFile == true)

            assertEquals(MetadataSource.MAVEN_POM, depArt.metadataSource)
            assertEquals("jar", depArt.extension)
            assertTrue(depArt.file?.isFile == true)

            cacheDir.deleteRecursively()
            outDir.deleteRecursively()
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun `throws ChecksumMismatch on corrupt download`() = runTest {
        val server = MockWebServer()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse = when (request.path) {
                "/com/example/corrupt/1.0/corrupt-1.0.module" -> MockResponse().setResponseCode(404)
                "/com/example/corrupt/1.0/corrupt-1.0.pom" -> MockResponse().setBody(
                    "<project><groupId>com.example</groupId><artifactId>corrupt</artifactId><version>1.0</version></project>"
                )
                "/com/example/corrupt/1.0/corrupt-1.0.jar" -> MockResponse().setBody("corrupt-bytes")
                "/com/example/corrupt/1.0/corrupt-1.0.jar.sha256" -> MockResponse().setBody("0000000000000000000000000000000000000000000000000000000000000000")
                else -> MockResponse().setResponseCode(404)
            }
        }
        server.start()
        try {
            val outDir = Files.createTempDirectory("adr-corrupt").toFile()
            val resolver = AndroidResolver.create {
                clearDefaultRepositories()
                addRepository("local", server.url("/").toString())
            }
            assertFailsWith<ResolutionError.ChecksumMismatch> {
                resolver.resolveAndDownload("com.example:corrupt:1.0", outDir)
            }
            outDir.deleteRecursively()
        } finally {
            server.shutdown()
        }
    }
}
