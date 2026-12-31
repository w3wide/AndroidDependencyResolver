package com.w3wide.resolver.model

sealed class ResolutionError(
    message: String,
    cause: Throwable? = null
) : RuntimeException(message, cause) {

    class InvalidCoordinate(val raw: String) : ResolutionError(
        "Invalid Maven coordinate: '$raw'. Expected 'groupId:artifactId:version'."
    )

    class NotFound(
        val coordinate: Coordinate,
        val attempts: Map<String, Int>
    ) : ResolutionError(
        "Artifact '$coordinate' not found. Checked repositories: " +
            attempts.entries.joinToString { "${it.key} (HTTP ${it.value})" }
    )

    class MetadataParse(
        val coordinate: Coordinate,
        val source: MetadataSource,
        val url: String,
        cause: Throwable
    ) : ResolutionError(
        "Failed to parse $source metadata for '$coordinate' from $url: ${cause.message}",
        cause
    )

    class Network(
        val url: String,
        val statusCode: Int? = null,
        cause: Throwable? = null
    ) : ResolutionError(
        buildString {
            append("Network failure for $url")
            if (statusCode != null) append(" (HTTP $statusCode)")
            if (cause?.message != null) append(": ${cause.message}")
        },
        cause
    )

    class ChecksumMismatch(
        val url: String,
        val algorithm: String,
        val expected: String,
        val actual: String
    ) : ResolutionError(
        "$algorithm checksum mismatch for $url: expected $expected, got $actual"
    )
}
