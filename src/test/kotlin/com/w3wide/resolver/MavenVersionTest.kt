package com.w3wide.resolver

import com.w3wide.resolver.resolve.MavenVersion
import com.w3wide.resolver.resolve.VersionRangeSelector
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class MavenVersionTest {
    @Test
    fun `compares numeric segments and qualifiers correctly`() {
        assertTrue(MavenVersion("1.10.0") > MavenVersion("1.9.0"))
        assertTrue(MavenVersion("1.0.0") > MavenVersion("1.0.0-alpha1"))
        assertTrue(MavenVersion("1.0.0-rc1") > MavenVersion("1.0.0-beta2"))
        assertTrue(MavenVersion("1.0.0-sp1") > MavenVersion("1.0.0"))
        assertEquals(0, MavenVersion("1.1.1").compareTo(MavenVersion("1-1-1")))
    }

    @Test
    fun `prefers android suffix over jre for identical base version`() {
        assertTrue(MavenVersion.compareAndroidFirst("33.3.1-android", "33.3.1-jre") > 0)
        assertTrue(MavenVersion.compareAndroidFirst("33.4.0-jre", "33.3.1-android") > 0)
    }

    @Test
    fun `handles exclusive upper bound ranges`() {
        val versions = listOf("1.0.0", "1.5.0", "2.0.0-alpha1", "2.0.0")
        assertEquals("1.5.0", VersionRangeSelector.selectBest("[1.0.0,2.0.0)", versions))
        assertEquals("1.5.0", VersionRangeSelector.selectBest("1.+", versions))
        assertEquals("1.2.0", VersionRangeSelector.selectBest("1.2+", listOf("1.2.0", "1.20.0")))
    }

    @Test
    fun `handles multi-interval range unions`() {
        val versions = listOf("1.0.0", "1.5.0", "2.2.0", "3.1.0", "4.0.0")
        assertEquals("3.1.0", VersionRangeSelector.selectBest("[1.0.0,2.0.0),[3.0.0,3.5.0]", versions))
        assertEquals("1.5.0", VersionRangeSelector.selectBest("[1.0.0,2.0.0),[3.5.0,3.9.0]", versions))
    }

    @Test
    fun `orders pre-release qualifiers ascending and ignores trailing zeros`() {
        assertTrue(MavenVersion("1.0.0-dev1") < MavenVersion("1.0.0-alpha1"))
        assertTrue(MavenVersion("1.0.0-alpha1") < MavenVersion("1.0.0-beta1"))
        assertTrue(MavenVersion("1.0.0-beta1") < MavenVersion("1.0.0-milestone1"))
        assertTrue(MavenVersion("1.0.0-milestone1") < MavenVersion("1.0.0-rc1"))
        assertTrue(MavenVersion("1.0.0-rc1") < MavenVersion("1.0.0-snapshot"))
        assertTrue(MavenVersion("1.0.0-snapshot") < MavenVersion("1.0.0"))
        assertEquals(0, MavenVersion("1.0").compareTo(MavenVersion("1.0.0")))
        assertEquals(MavenVersion("1.0").hashCode(), MavenVersion("1.0.0").hashCode())
        assertNull(VersionRangeSelector.selectBest("9.9.9", listOf("1.0.0", "2.0.0")))
        assertNull(VersionRangeSelector.selectBest("[1.0,2.0", listOf("1.0.0", "2.0.0")))
    }

    @Test
    fun `compareAndroidFirst is transitive across unknown qualifiers`() {
        val versions = listOf("33.0.0-android", "33.0.0-jre", "33.0.0-foo", "33.0.0")
        val sorted = versions.sortedWith { a, b -> MavenVersion.compareAndroidFirst(a, b) }
        assertEquals("33.0.0-android", sorted.last())
        assertEquals("33.0.0", sorted[sorted.size - 2])
    }
}
