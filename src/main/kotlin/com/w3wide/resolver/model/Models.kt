package com.w3wide.resolver.model

import com.w3wide.resolver.repo.MavenRepository
import java.io.File

internal fun String.isSafePathSegment(): Boolean =
    isNotBlank() && this != "." && this != ".." &&
        !contains('/') && !contains('\\') && !contains('\u0000')

data class ModuleKey(
    val groupId: String,
    val artifactId: String
) {
    override fun toString(): String = "$groupId:$artifactId"
}

data class ArtifactKey(
    val groupId: String,
    val artifactId: String,
    val classifier: String? = null,
    val extension: String? = null
) {
    override fun toString(): String {
        val base = "$groupId:$artifactId"
        val withClassifier = if (classifier.isNullOrBlank()) base else "$base:$classifier"
        return if (extension.isNullOrBlank()) withClassifier else "$withClassifier@$extension"
    }
}

data class Coordinate(
    val groupId: String,
    val artifactId: String,
    val version: String,
    val classifier: String? = null,
    val extension: String? = null
) {
    init {
        validateSegment(groupId, "groupId")
        validateSegment(artifactId, "artifactId")
        validateSegment(version, "version")
        classifier?.let { validateSegment(it, "classifier") }
        extension?.let { validateSegment(it, "extension") }
    }
    val moduleKey: ModuleKey
        get() = ModuleKey(groupId, artifactId)

    val artifactKey: ArtifactKey
        get() = ArtifactKey(
            groupId = groupId,
            artifactId = artifactId,
            classifier = classifier?.takeIf { it.isNotBlank() },
            extension = extension?.takeIf { it.isNotBlank() }
        )

    val groupPath: String
        get() = groupId.replace('.', '/')

    val isSnapshot: Boolean
        get() = version.endsWith("-SNAPSHOT", ignoreCase = true)

    fun metadataPath(ext: String, resolvedVersion: String = version): String =
        "$groupPath/$artifactId/$version/$artifactId-$resolvedVersion.$ext"

    fun artifactPath(
        ext: String = extension ?: "jar",
        cls: String? = classifier,
        resolvedVersion: String = version
    ): String {
        val suffix = if (cls.isNullOrBlank()) "" else "-$cls"
        return "$groupPath/$artifactId/$version/$artifactId-$resolvedVersion$suffix.$ext"
    }

    fun mavenMetadataPath(): String = "$groupPath/$artifactId/maven-metadata.xml"

    fun snapshotMetadataPath(): String = "$groupPath/$artifactId/$version/maven-metadata.xml"

    override fun toString(): String {
        val base = "$groupId:$artifactId:$version"
        val withClassifier = if (classifier.isNullOrBlank()) base else "$base:$classifier"
        return if (extension.isNullOrBlank()) withClassifier else "$withClassifier@$extension"
    }

    companion object {
        private val DECLARATION_REGEX = Regex(
            """^\s*(?:[a-zA-Z][a-zA-Z0-9_]*\s*\(?\s*)?["']([^"']+)["']\s*\)?\s*$"""
        )

        private fun validateSegment(value: String, label: String) {
            if (!value.isSafePathSegment()) {
                throw ResolutionError.InvalidCoordinate("Invalid $label segment '$value'")
            }
        }

        fun parse(raw: String): Coordinate {
            val trimmed = raw.trim()
            val extracted = DECLARATION_REGEX.matchEntire(trimmed)?.groupValues?.get(1) ?: trimmed

            val extSplit = extracted.split('@', limit = 2)
            val main = extSplit[0].trim()
            val ext = extSplit.getOrNull(1)?.trim()?.takeIf { it.isNotEmpty() }

            val parts = main.split(':').map { it.trim() }
            if (parts.size < 3 || parts.size > 4 || parts[0].isEmpty() || parts[1].isEmpty() || parts[2].isEmpty()) {
                throw ResolutionError.InvalidCoordinate(raw)
            }
            val classifier = parts.getOrNull(3)?.takeIf { it.isNotEmpty() }
            return Coordinate(
                groupId = parts[0],
                artifactId = parts[1],
                version = parts[2],
                classifier = classifier,
                extension = ext
            )
        }
    }
}

data class Exclusion(
    val groupId: String = "*",
    val artifactId: String = "*"
) {
    fun matches(group: String, artifact: String): Boolean {
        val groupMatch = groupId == "*" || groupId == group
        val artifactMatch = artifactId == "*" || artifactId == artifact
        return groupMatch && artifactMatch
    }
}

enum class MetadataSource {
    GRADLE_MODULE,
    MAVEN_POM
}

data class ResolvedArtifact(
    val coordinate: Coordinate,
    val extension: String,
    val repository: MavenRepository,
    val metadataSource: MetadataSource,
    val downloadUrl: String,
    val classifier: String? = null,
    val file: File? = null,
    val sha256: String? = null,
    val isRoot: Boolean = false,
    val relativePath: String? = null
) {
    val fileName: String
        get() = downloadUrl.substringBefore('?').substringBefore('#').substringAfterLast('/')

    val isBinary: Boolean
        get() = extension == "jar" || extension == "aar"
}

data class ResolutionWarning(
    val coordinate: Coordinate?,
    val message: String,
    val cause: Throwable? = null
)

enum class ConflictReason {
    HIGHER_VERSION,
    PLATFORM_CONSTRAINT,
    AVAILABLE_AT_REDIRECT,
    RELOCATION
}

data class VersionConflict(
    val module: ArtifactKey,
    val previousVersion: String,
    val winningVersion: String,
    val reason: ConflictReason,
    val requestedBy: Coordinate? = null
)

data class ResolutionResult(
    val root: Coordinate,
    val artifacts: List<ResolvedArtifact>,
    val warnings: List<ResolutionWarning> = emptyList(),
    val elapsedMillis: Long = 0L,
    val dependencyTree: Map<ArtifactKey, List<ArtifactKey>> = emptyMap(),
    val conflicts: List<VersionConflict> = emptyList()
) {
    val files: List<File>
        get() = artifacts.mapNotNull { it.file }

    val binaryArtifacts: List<ResolvedArtifact>
        get() = artifacts.filter { it.isBinary }
}

sealed class ResolutionEvent {
    data class Resolving(val coordinate: Coordinate) : ResolutionEvent()
    data class MetadataFound(
        val coordinate: Coordinate,
        val repository: MavenRepository,
        val source: MetadataSource
    ) : ResolutionEvent()
    data class VariantSelected(
        val coordinate: Coordinate,
        val variantName: String,
        val targetCoordinate: Coordinate
    ) : ResolutionEvent()
    data class DownloadStarted(val artifact: ResolvedArtifact) : ResolutionEvent()
    data class DownloadProgress(val artifact: ResolvedArtifact, val bytesRead: Long, val totalBytes: Long) : ResolutionEvent()
    data class DownloadCompleted(val artifact: ResolvedArtifact, val file: File, val fromCache: Boolean) : ResolutionEvent()
    data class Warning(val warning: ResolutionWarning) : ResolutionEvent()
}

fun interface ResolutionListener {
    fun onEvent(event: ResolutionEvent)
}
