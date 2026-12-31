package com.w3wide.resolver

import com.w3wide.resolver.model.Coordinate
import com.w3wide.resolver.repo.MavenRepository
import com.w3wide.resolver.repo.SmartRepoRouter
import kotlin.test.Test
import kotlin.test.assertEquals

class SmartRepoRouterTest {
    private val router = SmartRepoRouter(
        repositories = MavenRepository.DEFAULTS + MavenRepository.SONATYPE_SNAPSHOTS,
        enableSnapshots = false
    )

    @Test
    fun `routes androidx and com_google_android to Google Maven first`() {
        val androidx = router.rank(Coordinate.parse("androidx.appcompat:appcompat:1.7.0"))
        assertEquals("google", androidx.first().name)

        val material = router.rank(Coordinate.parse("com.google.android.material:material:1.12.0"))
        assertEquals("google", material.first().name)
    }

    @Test
    fun `routes com_github to JitPack first`() {
        val ranked = router.rank(Coordinate.parse("com.github.bumptech.glide:glide:4.16.0"))
        assertEquals("jitpack", ranked.first().name)
    }

    @Test
    fun `routes io_github and standard groups to Maven Central first`() {
        val ioGithub = router.rank(Coordinate.parse("io.github.rosemoe:editor:0.23.4"))
        assertEquals("mavenCentral", ioGithub.first().name)

        val okhttp = router.rank(Coordinate.parse("com.squareup.okhttp3:okhttp:4.12.0"))
        assertEquals("mavenCentral", okhttp.first().name)

        val guava = router.rank(Coordinate.parse("com.google.guava:guava:33.3.1-android"))
        assertEquals("mavenCentral", guava.first().name)
    }

    @Test
    fun `routes SNAPSHOT to Sonatype Snapshots first`() {
        val ranked = router.rank(Coordinate.parse("com.example:lib:1.0.0-SNAPSHOT"))
        assertEquals("sonatypeSnapshots", ranked.first().name)
    }

    @Test
    fun `custom repo groupPrefix takes highest priority`() {
        val custom = MavenRepository("w3wide", "https://maven.w3wide.com/", groupPrefix = "com.w3wide.")
        val customRouter = SmartRepoRouter(MavenRepository.DEFAULTS + custom)
        val ranked = customRouter.rank(Coordinate.parse("com.w3wide.tools:core:1.0.0"))
        assertEquals("w3wide", ranked.first().name)
        assertEquals("https://maven.w3wide.com", ranked.first().normalizedUrl)
    }
}
