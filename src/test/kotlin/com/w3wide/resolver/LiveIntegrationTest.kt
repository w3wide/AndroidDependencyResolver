package com.w3wide.resolver

import kotlinx.coroutines.test.runTest
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertTrue

class LiveIntegrationTest {
    private val enabled: Boolean
        get() = System.getProperty("runLiveTests")?.toBoolean() == true

    @Test
    fun `resolves and downloads guava 33_3_1-android issue 2248 reproducer`() = runTest {
        if (!enabled) return@runTest
        val outDir = Files.createTempDirectory("adr-live-guava").toFile()
        try {
            val result = AndroidResolver.resolveAndDownload("com.google.guava:guava:33.3.1-android", outDir)
            println("Resolved guava in ${result.elapsedMillis}ms: ${result.artifacts.map { "${it.coordinate} (${it.metadataSource}, ${it.extension})" }}")
            assertTrue(result.artifacts.any { it.coordinate.artifactId == "guava" && it.file?.isFile == true })
        } finally {
            outDir.deleteRecursively()
        }
    }

    @Test
    fun `resolves and downloads androidx appcompat and okhttp`() = runTest {
        if (!enabled) return@runTest
        val outDir = Files.createTempDirectory("adr-live-androidx").toFile()
        try {
            val appcompat = AndroidResolver.resolveAndDownload("androidx.appcompat:appcompat:1.7.0", outDir)
            println("Resolved appcompat in ${appcompat.elapsedMillis}ms: ${appcompat.artifacts.size} artifacts")
            assertTrue(appcompat.artifacts.any { it.coordinate.artifactId == "appcompat" && it.extension == "aar" })

            val okhttp = AndroidResolver.resolveAndDownload("com.squareup.okhttp3:okhttp:4.12.0", outDir)
            println("Resolved okhttp in ${okhttp.elapsedMillis}ms: ${okhttp.artifacts.size} artifacts")
            assertTrue(okhttp.artifacts.any { it.coordinate.artifactId == "okhttp" && it.file?.isFile == true })
        } finally {
            outDir.deleteRecursively()
        }
    }
}
