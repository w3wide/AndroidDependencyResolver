package com.w3wide.resolver

import com.w3wide.resolver.http.ArtifactCache
import com.w3wide.resolver.metadata.MavenMetadataParser
import com.w3wide.resolver.repo.MavenRepository
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class MavenMetadataAndCacheTest {
    @Test
    fun `parses release latest versions and snapshot timestamp metadata`() {
        val xml = """
            <metadata>
              <versioning>
                <latest>2.0.0-SNAPSHOT</latest>
                <release>1.9.0</release>
                <versions>
                  <version>1.8.0</version>
                  <version>1.9.0</version>
                  <version>2.0.0-SNAPSHOT</version>
                </versions>
                <snapshot>
                  <timestamp>20270101.010203</timestamp>
                  <buildNumber>4</buildNumber>
                </snapshot>
              </versioning>
            </metadata>
        """.trimIndent()

        val metadata = MavenMetadataParser.parse(xml)
        assertEquals("1.9.0", metadata.release)
        assertEquals("2.0.0-SNAPSHOT", metadata.latest)
        assertEquals(3, metadata.versions.size)
        assertEquals("2.0.0-20270101.010203-4", metadata.resolveSnapshotVersion("2.0.0-SNAPSHOT"))
    }

    @Test
    fun `caches bytes supports forceRefresh and tracks negative missing entries`() {
        val root = Files.createTempDirectory("adr-cache-test").toFile()
        try {
            val cache = ArtifactCache(root)
            val repo = MavenRepository("my/custom repo", "https://example.com/m2")
            val relPath = "com/example/lib/1.0/lib-1.0.pom"

            assertNull(cache.getCachedBytes(repo, relPath, isDynamic = false, forceRefresh = false))
            cache.markMissing(repo, relPath)
            assertTrue(cache.isKnownMissing(repo, relPath, forceRefresh = false))
            assertFalse(cache.isKnownMissing(repo, relPath, forceRefresh = true))

            cache.putBytes(repo, relPath, "<project/>".toByteArray())
            assertFalse(cache.isKnownMissing(repo, relPath, forceRefresh = false))

            val hit = cache.getCachedBytes(repo, relPath, isDynamic = false, forceRefresh = false)
            assertNotNull(hit)
            assertEquals("<project/>", hit.toString(Charsets.UTF_8))
            assertNull(cache.getCachedBytes(repo, relPath, isDynamic = false, forceRefresh = true))
        } finally {
            root.deleteRecursively()
        }
    }
}
