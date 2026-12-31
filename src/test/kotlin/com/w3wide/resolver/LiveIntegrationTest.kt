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

    @Test
    fun `resolves and downloads real reported user libraries across repos`() = runTest {
        if (!enabled) return@runTest
        val coords = listOf(
            "com.w3wide:android-dependency-resolver:0.1.1",
            "com.google.guava:guava:33.7.1-android",
            "androidx.media3:media3-exoplayer:1.9.2",
            "androidx.media3:media3-ui:1.12.0-rc02",
            "androidx.media3:media3-effect:1.12.0-rc02",
            "androidx.sqlite:sqlite:2.5.1",
            "com.google.android.material:material:1.13.0",
            "com.google.code.gson:gson:2.11.0",
            "com.github.chrisbanes:PhotoView:2.3.0",
            "io.github.rosemoe:editor:0.24.7",
            "org.jetbrains.kotlinx:kotlinx-coroutines-android:1.9.0"
        )
        val outDir = Files.createTempDirectory("adr-live-matrix").toFile()
        try {
            val failures = mutableListOf<String>()
            for (coord in coords) {
                try {
                    val res = AndroidResolver.resolveAndDownload(coord, outDir)
                    val root = res.artifacts.firstOrNull { it.isRoot } ?: res.artifacts.firstOrNull()
                    val status = "OK | ${res.elapsedMillis}ms | ${res.artifacts.size} artifacts | root=${root?.coordinate} (${root?.metadataSource}, ${root?.extension}, repo=${root?.repository?.name}) | warnings=${res.warnings.size}"
                    println("$coord -> $status")
                    if (res.binaryArtifacts.none { it.file?.isFile == true }) {
                        failures.add("$coord: no binary downloaded")
                    }
                } catch (e: Throwable) {
                    println("$coord -> FAIL | ${e.javaClass.simpleName}: ${e.message}")
                    failures.add("$coord: ${e.message}")
                }
            }
            assertTrue(failures.isEmpty(), "Failed libraries:\n${failures.joinToString("\n")}")
        } finally {
            outDir.deleteRecursively()
        }
    }
}
