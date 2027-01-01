package com.w3wide.resolver.repo

import com.w3wide.resolver.model.Coordinate

data class MavenRepository(
    val name: String,
    val baseUrl: String,
    val groupPrefix: String? = null,
    val authHeader: String? = null,
    val snapshotsOnly: Boolean = false
) {
    val normalizedUrl: String = baseUrl.trimEnd('/')

    fun urlFor(relativePath: String): String =
        "$normalizedUrl/${relativePath.trimStart('/')}"

    companion object {
        val GOOGLE_MAVEN = MavenRepository(
            name = "google",
            baseUrl = "https://dl.google.com/dl/android/maven2"
        )

        val MAVEN_CENTRAL = MavenRepository(
            name = "mavenCentral",
            baseUrl = "https://repo.maven.apache.org/maven2"
        )

        val JITPACK = MavenRepository(
            name = "jitpack",
            baseUrl = "https://jitpack.io"
        )

        val SONATYPE_SNAPSHOTS = MavenRepository(
            name = "sonatypeSnapshots",
            baseUrl = "https://s01.oss.sonatype.org/content/repositories/snapshots",
            snapshotsOnly = true
        )

        val DEFAULTS: List<MavenRepository> = listOf(
            GOOGLE_MAVEN,
            MAVEN_CENTRAL,
            JITPACK
        )
    }
}

class SmartRepoRouter(
    private val repositories: List<MavenRepository>,
    private val enableSnapshots: Boolean = false
) {
    private val googlePrefixes = listOf(
        "androidx.",
        "com.android.",
        "com.google.android.",
        "com.google.firebase.",
        "com.google.gms.",
        "com.google.mlkit.",
        "com.google.ar."
    )

    fun rank(coordinate: Coordinate): List<MavenRepository> {
        val candidates = repositories.filter { repo ->
            if (repo.snapshotsOnly) enableSnapshots || coordinate.isSnapshot else true
        }
        val group = coordinate.groupId
        return candidates.sortedBy { repo ->
            priorityScore(repo, group, coordinate.isSnapshot)
        }
    }

    private fun priorityScore(repo: MavenRepository, group: String, isSnapshot: Boolean): Int {
        if (repo.groupPrefix != null && group.startsWith(repo.groupPrefix)) {
            return 0
        }
        if (isSnapshot && repo.snapshotsOnly) {
            return 1
        }
        val isGoogle = repo.normalizedUrl.equals(MavenRepository.GOOGLE_MAVEN.normalizedUrl, ignoreCase = true)
        val isCentral = repo.normalizedUrl.equals(MavenRepository.MAVEN_CENTRAL.normalizedUrl, ignoreCase = true)
        val isJitPack = repo.normalizedUrl.equals(MavenRepository.JITPACK.normalizedUrl, ignoreCase = true)

        return when {
            googlePrefixes.any { group.startsWith(it) } -> when {
                isGoogle -> 10
                isCentral -> 20
                isJitPack -> 30
                else -> 15
            }
            group.startsWith("com.github.") -> when {
                isJitPack -> 10
                isCentral -> 20
                isGoogle -> 30
                else -> 15
            }
            else -> when {
                isCentral -> 10
                isGoogle -> 20
                isJitPack -> 30
                else -> 15
            }
        }
    }
}
