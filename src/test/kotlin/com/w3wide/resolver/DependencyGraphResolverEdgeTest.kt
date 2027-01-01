package com.w3wide.resolver

import com.w3wide.resolver.model.ArtifactKey
import com.w3wide.resolver.model.ConflictReason
import com.w3wide.resolver.model.Coordinate
import com.w3wide.resolver.model.ResolutionError
import com.w3wide.resolver.model.ResolutionEvent
import com.w3wide.resolver.model.ResolutionListener
import kotlinx.coroutines.test.runTest
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import okio.Buffer
import java.nio.file.Files
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class DependencyGraphResolverEdgeTest {
    @Test
    fun `handles relocation and global exclusions cleanly`() = runTest {
        val server = MockWebServer()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse = when (request.path) {
                "/com/example/old/1.0/old-1.0.module" -> MockResponse().setResponseCode(404)
                "/com/example/old/1.0/old-1.0.pom" -> MockResponse().setBody(
                    """
                    <project>
                      <groupId>com.example</groupId>
                      <artifactId>old</artifactId>
                      <version>1.0</version>
                      <distributionManagement>
                        <relocation>
                          <groupId>com.example</groupId>
                          <artifactId>newlib</artifactId>
                          <version>2.0</version>
                        </relocation>
                      </distributionManagement>
                    </project>
                    """.trimIndent()
                )
                "/com/example/newlib/2.0/newlib-2.0.module" -> MockResponse().setResponseCode(404)
                "/com/example/newlib/2.0/newlib-2.0.pom" -> MockResponse().setBody(
                    """
                    <project>
                      <groupId>com.example</groupId>
                      <artifactId>newlib</artifactId>
                      <version>2.0</version>
                      <dependencies>
                        <dependency>
                          <groupId>org.skipme</groupId>
                          <artifactId>unwanted</artifactId>
                          <version>1.0</version>
                        </dependency>
                      </dependencies>
                    </project>
                    """.trimIndent()
                )
                else -> MockResponse().setResponseCode(404)
            }
        }
        server.start()
        try {
            val resolver = AndroidResolver.create {
                clearDefaultRepositories()
                addRepository("local", server.url("/").toString())
                exclude("org.skipme")
            }
            val result = resolver.resolve("com.example:old:1.0")
            assertEquals(1, result.artifacts.size)
            assertEquals("newlib", result.artifacts.first().coordinate.artifactId)
            assertEquals("2.0", result.artifacts.first().coordinate.version)
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun `respects skipTransitive flag and resolves highest version on conflict`() = runTest {
        val server = MockWebServer()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse = when (request.path) {
                "/com/example/root/1.0/root-1.0.module" -> MockResponse().setResponseCode(404)
                "/com/example/root/1.0/root-1.0.pom" -> MockResponse().setBody(
                    """
                    <project>
                      <groupId>com.example</groupId>
                      <artifactId>root</artifactId>
                      <version>1.0</version>
                      <dependencies>
                        <dependency><groupId>com.example</groupId><artifactId>a</artifactId><version>1.0</version></dependency>
                        <dependency><groupId>com.example</groupId><artifactId>shared</artifactId><version>1.0</version></dependency>
                      </dependencies>
                    </project>
                    """.trimIndent()
                )
                "/com/example/a/1.0/a-1.0.module" -> MockResponse().setResponseCode(404)
                "/com/example/a/1.0/a-1.0.pom" -> MockResponse().setBody(
                    """
                    <project>
                      <groupId>com.example</groupId>
                      <artifactId>a</artifactId>
                      <version>1.0</version>
                      <dependencies>
                        <dependency><groupId>com.example</groupId><artifactId>shared</artifactId><version>2.5</version></dependency>
                      </dependencies>
                    </project>
                    """.trimIndent()
                )
                "/com/example/shared/1.0/shared-1.0.module" -> MockResponse().setResponseCode(404)
                "/com/example/shared/1.0/shared-1.0.pom" -> MockResponse().setBody(
                    "<project><groupId>com.example</groupId><artifactId>shared</artifactId><version>1.0</version></project>"
                )
                "/com/example/shared/2.5/shared-2.5.module" -> MockResponse().setResponseCode(404)
                "/com/example/shared/2.5/shared-2.5.pom" -> MockResponse().setBody(
                    "<project><groupId>com.example</groupId><artifactId>shared</artifactId><version>2.5</version></project>"
                )
                else -> MockResponse().setResponseCode(404)
            }
        }
        server.start()
        try {
            val skipResolver = AndroidResolver.create {
                clearDefaultRepositories()
                addRepository("local", server.url("/").toString())
                skipTransitive = true
            }
            val skipped = skipResolver.resolve("com.example:root:1.0")
            assertEquals(1, skipped.artifacts.size)

            val fullResolver = AndroidResolver.create {
                clearDefaultRepositories()
                addRepository("local", server.url("/").toString())
            }
            val full = fullResolver.resolve("com.example:root:1.0")
            val shared = full.artifacts.firstOrNull { it.coordinate.artifactId == "shared" }
            assertTrue(shared != null && shared.coordinate.version == "2.5")
            assertEquals(
                listOf(ArtifactKey("com.example", "a"), ArtifactKey("com.example", "shared")),
                full.dependencyTree[ArtifactKey("com.example", "root")]
            )
            val conflict = full.conflicts.firstOrNull { it.module.artifactId == "shared" }
            assertTrue(conflict != null)
            assertEquals("1.0", conflict.previousVersion)
            assertEquals("2.5", conflict.winningVersion)
            assertEquals(ConflictReason.HIGHER_VERSION, conflict.reason)
            assertEquals("a", conflict.requestedBy?.artifactId)
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun `emits download progress and supports offlineOnly cache mode`() = runTest {
        val payload = ByteArray(150 * 1024) { (it % 127).toByte() }
        val server = MockWebServer()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse = when (request.path) {
                "/com/example/big/1.0/big-1.0.module" -> MockResponse().setResponseCode(404)
                "/com/example/big/1.0/big-1.0.pom" -> MockResponse().setBody(
                    "<project><groupId>com.example</groupId><artifactId>big</artifactId><version>1.0</version></project>"
                )
                "/com/example/big/1.0/big-1.0.jar" -> MockResponse().setBody(Buffer().write(payload))
                else -> MockResponse().setResponseCode(404)
            }
        }
        server.start()
        val cacheDir = Files.createTempDirectory("adr-offline-cache").toFile()
        val outDir = Files.createTempDirectory("adr-offline-out").toFile()
        val progressEvents = CopyOnWriteArrayList<ResolutionEvent.DownloadProgress>()
        try {
            val onlineResolver = AndroidResolver.create {
                clearDefaultRepositories()
                addRepository("local", server.url("/").toString())
                this.cacheDir = cacheDir
                verifyChecksums = false
                listener = ResolutionListener { event ->
                    if (event is ResolutionEvent.DownloadProgress) progressEvents.add(event)
                }
            }
            val online = onlineResolver.resolveAndDownload("com.example:big:1.0", outDir)
            assertEquals(1, online.binaryArtifacts.size)
            assertTrue(progressEvents.isNotEmpty())
            assertEquals(payload.size.toLong(), progressEvents.last().bytesRead)
            assertEquals(payload.size.toLong(), progressEvents.last().totalBytes)

            val requestsBeforeOffline = server.requestCount
            val offlineResolver = AndroidResolver.create {
                clearDefaultRepositories()
                addRepository("local", server.url("/").toString())
                this.cacheDir = cacheDir
                verifyChecksums = false
                offlineOnly = true
            }
            val offlineHit = offlineResolver.resolveAndDownload("com.example:big:1.0", outDir)
            assertEquals(1, offlineHit.binaryArtifacts.size)
            assertEquals(requestsBeforeOffline, server.requestCount)

            assertFailsWith<ResolutionError.NotFound> {
                offlineResolver.resolve("com.example:uncached:1.0")
            }
            assertEquals(requestsBeforeOffline, server.requestCount)
        } finally {
            server.shutdown()
            cacheDir.deleteRecursively()
            outDir.deleteRecursively()
        }
    }

    @Test
    fun `rejects path traversal in coordinate segments`() {
        assertFailsWith<ResolutionError.InvalidCoordinate> {
            Coordinate.parse("../../../tmp:evil:1.0")
        }
        assertFailsWith<ResolutionError.InvalidCoordinate> {
            Coordinate.parse("com.example:..:1.0")
        }
    }

    @Test
    fun `detects cyclic parent pom without hanging`() = runTest {
        val server = MockWebServer()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse = when (request.path) {
                "/com/example/cycA/1.0/cycA-1.0.module" -> MockResponse().setResponseCode(404)
                "/com/example/cycA/1.0/cycA-1.0.pom" -> MockResponse().setBody(
                    """
                    <project>
                      <parent><groupId>com.example</groupId><artifactId>cycB</artifactId><version>1.0</version></parent>
                      <groupId>com.example</groupId><artifactId>cycA</artifactId><version>1.0</version>
                    </project>
                    """.trimIndent()
                )
                "/com/example/cycB/1.0/cycB-1.0.module" -> MockResponse().setResponseCode(404)
                "/com/example/cycB/1.0/cycB-1.0.pom" -> MockResponse().setBody(
                    """
                    <project>
                      <parent><groupId>com.example</groupId><artifactId>cycA</artifactId><version>1.0</version></parent>
                      <groupId>com.example</groupId><artifactId>cycB</artifactId><version>1.0</version>
                    </project>
                    """.trimIndent()
                )
                else -> MockResponse().setResponseCode(404)
            }
        }
        server.start()
        try {
            val outDir = Files.createTempDirectory("adr-cyc").toFile()
            val resolver = AndroidResolver.create {
                clearDefaultRepositories()
                addRepository("local", server.url("/").toString())
            }
            val result = runCatching { resolver.resolveAndDownload("com.example:cycA:1.0", outDir) }
            assertTrue(result.isFailure)
            outDir.deleteRecursively()
        } finally {
            server.shutdown()
        }
    }
}
