# AndroidDependencyResolver

Lightweight, Android-first Kotlin/JVM Maven & Gradle Module Metadata (`.module` + `.pom`) dependency resolver and downloader — built with **zero Jackson / Android SDK bloat**.

## Features

- **`.module` JSON first, `.pom` XML fallback** — follows Gradle `available-at` redirections for Kotlin Multiplatform libraries (`kotlinx-*`, `androidx.*`, `okio`).
- **Android-first variant selection** — prefers `androidJvm` / `android` / `*-android` over `*-jvm` / `*-jre` variants (including explicit `-android` > `-jre` tie-breaking for Guava).
- **Smart repository routing** — routes `androidx.*`/`com.google.android.*` to Google Maven (`dl.google.com`), `com.github.*` to JitPack, `io.github.*`/standard groups to Maven Central, and `-SNAPSHOT` to Sonatype Snapshots (opt-in).
- **Tolerant SAX POM parser** — ignores `<build>`, `<plugins>`, `<executions>`, `<goals>`, `<licenses>`, `<developers>`; supports parent POM inheritance, imported BOMs, `${property}` substitution, active profiles, exclusions, relocations, and `packaging=bundle` → `.jar`.
- **Disk cache & integrity** — repository-partitioned cache with atomic temp-file writes, SHA-256 / SHA-1 checksum verification, and negative `.module` 404 caching.
- **Minimal-boilerplate API** — one-line Kotlin `suspend` and Java blocking calls, plus an optional DSL builder.

## Installation

```kotlin
dependencies {
    implementation("com.w3wide:android-dependency-resolver:0.1.0")
}
```

## Quick Start

### Kotlin (suspend)

```kotlin
val result = AndroidResolver.resolveAndDownload(
    coordinate = "com.google.guava:guava:33.3.1-android",
    outputDir = libsDir
)
val files = result.files // downloaded JAR/AAR files
```

### Java (blocking)

```java
ResolutionResult result = AndroidResolver.resolveAndDownloadBlocking(
    "androidx.appcompat:appcompat:1.7.0",
    libsDir
);
```

### Custom Configuration

```kotlin
val resolver = AndroidResolver.create {
    cacheDir = File(context.cacheDir, "maven-cache")
    targetJvmVersion = 17
    enableSnapshots = false
    forceRefresh = false
    exclude("com.google.guava", "listenablefuture")
    addRepository("custom", "https://maven.example.com", groupPrefix = "com.example.")
    listener = ResolutionListener { event ->
        // Handle Resolving, MetadataFound, VariantSelected, DownloadStarted, DownloadCompleted, Warning
    }
}

val result = resolver.resolveAndDownload("com.squareup.okhttp3:okhttp:4.12.0", libsDir)
```

Coordinate parsing supports raw `group:artifact:version`, Groovy `implementation 'g:a:v'`, and Kotlin `implementation("g:a:v")`.

## Testing

```bash
# Offline unit & MockWebServer tests
./gradlew test

# Live integration tests against Maven Central & Google Maven
./gradlew test -PrunLiveTests=true --tests "*LiveIntegrationTest*" --rerun-tasks
```

## Publishing

Published to **Sonatype Maven Central Portal** under `com.w3wide:android-dependency-resolver`.

## License

[MIT License](LICENSE)
