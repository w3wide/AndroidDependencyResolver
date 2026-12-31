package com.w3wide.resolver

import kotlinx.coroutines.test.runTest
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertTrue

class RealWorldFuzzTest {
    private val enabled: Boolean
        get() = System.getProperty("runFuzzTests")?.toBoolean() == true

    @Test
    fun `fuzzes tricky Android KMP BOM and JitPack libraries`() = runTest {
        if (!enabled) return@runTest
        val coords = listOf(
            "com.squareup.retrofit2:retrofit:2.11.0",
            "com.squareup.moshi:moshi-kotlin:1.15.2",
            "com.github.bumptech.glide:glide:4.16.0",
            "io.coil-kt:coil:2.7.0",
            "com.airbnb.android:lottie:6.6.0",
            "androidx.room:room-runtime:2.6.1",
            "androidx.work:work-runtime-ktx:2.10.0",
            "androidx.datastore:datastore-preferences:1.1.1",
            "androidx.paging:paging-runtime:3.3.5",
            "androidx.camera:camera-core:1.4.1",
            "androidx.compose.ui:ui:1.7.6",
            "androidx.navigation:navigation-compose:2.8.5",
            "com.google.dagger:hilt-android:2.53.1",
            "com.google.android.gms:play-services-ads:23.6.0",
            "io.ktor:ktor-client-okhttp:3.0.3",
            "com.squareup.okio:okio:3.9.1",
            "androidx.collection:collection:1.4.5",
            "androidx.lifecycle:lifecycle-runtime-ktx:2.8.7",
            "io.reactivex.rxjava3:rxjava:3.1.10",
            "com.jakewharton.timber:timber:5.0.1"
        )

        val outDir = Files.createTempDirectory("adr-fuzz").toFile()
        val cacheDir = Files.createTempDirectory("adr-fuzz-cache").toFile()
        val resolver = AndroidResolver.create {
            this.cacheDir = cacheDir
        }
        val failures = mutableListOf<String>()
        try {
            for (coord in coords) {
                try {
                    val res = resolver.resolveAndDownload(coord, outDir)
                    val root = res.artifacts.firstOrNull { it.isRoot } ?: res.artifacts.firstOrNull()
                    val warnNote = if (res.warnings.isNotEmpty()) {
                        " | warn=${res.warnings.map { it.coordinate?.toString() + ":" + it.message.take(60) }}"
                    } else ""
                    println("OK | $coord -> root=${root?.coordinate} (${root?.metadataSource}, ${root?.extension}, ${root?.repository?.name}) | ${res.artifacts.size} arts | ${res.elapsedMillis}ms$warnNote")
                    if (res.binaryArtifacts.none { it.file?.isFile == true }) {
                        failures.add("$coord: no binary downloaded")
                    }
                } catch (e: Throwable) {
                    println("FAIL | $coord -> ${e.javaClass.simpleName}: ${e.message}")
                    failures.add("$coord: ${e.javaClass.simpleName}: ${e.message}")
                }
            }
            println("SUMMARY: ${coords.size - failures.size}/${coords.size} passed")
            assertTrue(failures.isEmpty(), "Failures:\n${failures.joinToString("\n")}")
        } finally {
            outDir.deleteRecursively()
            cacheDir.deleteRecursively()
        }
    }
}
