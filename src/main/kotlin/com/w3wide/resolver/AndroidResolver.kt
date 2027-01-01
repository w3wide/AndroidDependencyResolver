package com.w3wide.resolver

import com.w3wide.resolver.http.ArtifactCache
import com.w3wide.resolver.http.HttpFetcher
import com.w3wide.resolver.metadata.VariantSelector
import com.w3wide.resolver.model.Coordinate
import com.w3wide.resolver.model.Exclusion
import com.w3wide.resolver.model.ResolutionListener
import com.w3wide.resolver.model.ResolutionResult
import com.w3wide.resolver.repo.MavenRepository
import com.w3wide.resolver.repo.SmartRepoRouter
import com.w3wide.resolver.resolve.DependencyGraphResolver
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import java.io.File

class AndroidResolver private constructor(
    private val config: Config
) {
    private val router = SmartRepoRouter(config.repositories, config.enableSnapshots)
    private val cache = config.cacheDir?.let { ArtifactCache(it) }
    private val fetcher = HttpFetcher(
        client = config.okHttpClient,
        cache = cache,
        forceRefresh = config.forceRefresh,
        verifyChecksums = config.verifyChecksums,
        offlineOnly = config.offlineOnly
    )
    private val variantSelector = VariantSelector(
        targetJvmVersion = config.targetJvmVersion,
        preferRuntime = config.preferRuntime
    )

    suspend fun resolve(coordinate: String): ResolutionResult =
        resolve(Coordinate.parse(coordinate))

    suspend fun resolve(coordinate: Coordinate): ResolutionResult =
        newGraphResolver().resolve(coordinate, downloadToDir = null)

    suspend fun resolveAndDownload(coordinate: String, outputDir: File): ResolutionResult =
        resolveAndDownload(Coordinate.parse(coordinate), outputDir)

    suspend fun resolveAndDownload(coordinate: Coordinate, outputDir: File): ResolutionResult =
        newGraphResolver().resolve(coordinate, downloadToDir = outputDir)

    fun resolveSync(coordinate: String): ResolutionResult = runBlocking {
        resolve(coordinate)
    }

    fun resolveAndDownloadSync(coordinate: String, outputDir: File): ResolutionResult = runBlocking {
        resolveAndDownload(coordinate, outputDir)
    }

    private fun newGraphResolver(): DependencyGraphResolver = DependencyGraphResolver(
        router = router,
        fetcher = fetcher,
        variantSelector = variantSelector,
        globalExclusions = config.exclusions,
        skipTransitive = config.skipTransitive,
        maxConcurrency = config.maxConcurrency,
        listener = config.listener
    )

    data class Config(
        val repositories: List<MavenRepository>,
        val cacheDir: File?,
        val okHttpClient: OkHttpClient,
        val targetJvmVersion: Int,
        val preferRuntime: Boolean,
        val enableSnapshots: Boolean,
        val forceRefresh: Boolean,
        val verifyChecksums: Boolean,
        val offlineOnly: Boolean = false,
        val skipTransitive: Boolean,
        val maxConcurrency: Int,
        val exclusions: List<Exclusion>,
        val listener: ResolutionListener?
    )

    class Builder {
        private val customRepositories = mutableListOf<MavenRepository>()
        private var useDefaultRepositories = true
        var cacheDir: File? = null
        var okHttpClient: OkHttpClient? = null
        var targetJvmVersion: Int = 17
        var preferRuntime: Boolean = true
        var enableSnapshots: Boolean = false
        var forceRefresh: Boolean = false
        var verifyChecksums: Boolean = true
        var offlineOnly: Boolean = false
        var skipTransitive: Boolean = false
        var maxConcurrency: Int = 8
        var listener: ResolutionListener? = null
        private val exclusions = mutableListOf<Exclusion>()

        fun clearDefaultRepositories(): Builder = apply {
            useDefaultRepositories = false
        }

        fun addRepository(
            name: String,
            url: String,
            groupPrefix: String? = null,
            authHeader: String? = null,
            snapshotsOnly: Boolean = false
        ): Builder = apply {
            customRepositories.add(MavenRepository(name, url, groupPrefix, authHeader, snapshotsOnly))
        }

        fun addRepository(repository: MavenRepository): Builder = apply {
            customRepositories.add(repository)
        }

        fun exclude(groupId: String, artifactId: String = "*"): Builder = apply {
            exclusions.add(Exclusion(groupId, artifactId))
        }

        fun build(): AndroidResolver {
            val repos = buildList {
                addAll(customRepositories)
                if (useDefaultRepositories) {
                    addAll(MavenRepository.DEFAULTS)
                    if (enableSnapshots) add(MavenRepository.SONATYPE_SNAPSHOTS)
                }
            }.distinctBy { it.normalizedUrl }

            return AndroidResolver(
                Config(
                    repositories = repos,
                    cacheDir = cacheDir,
                    okHttpClient = okHttpClient ?: HttpFetcher.defaultClient(),
                    targetJvmVersion = targetJvmVersion,
                    preferRuntime = preferRuntime,
                    enableSnapshots = enableSnapshots,
                    forceRefresh = forceRefresh,
                    verifyChecksums = verifyChecksums,
                    offlineOnly = offlineOnly,
                    skipTransitive = skipTransitive,
                    maxConcurrency = maxConcurrency,
                    exclusions = exclusions.toList(),
                    listener = listener
                )
            )
        }
    }

    companion object {
        private val defaultInstance: AndroidResolver by lazy { create() }

        fun create(block: Builder.() -> Unit = {}): AndroidResolver =
            Builder().apply(block).build()

        suspend fun resolve(coordinate: String): ResolutionResult =
            defaultInstance.resolve(coordinate)

        suspend fun resolveAndDownload(coordinate: String, outputDir: File): ResolutionResult =
            defaultInstance.resolveAndDownload(coordinate, outputDir)

        @JvmStatic
        fun resolveBlocking(coordinate: String): ResolutionResult =
            defaultInstance.resolveSync(coordinate)

        @JvmStatic
        fun resolveAndDownloadBlocking(coordinate: String, outputDir: File): ResolutionResult =
            defaultInstance.resolveAndDownloadSync(coordinate, outputDir)
    }
}
