package com.w3wide.resolver.resolve

import com.w3wide.resolver.http.ArtifactCache
import com.w3wide.resolver.http.FetchResult
import com.w3wide.resolver.http.HttpFetcher
import com.w3wide.resolver.metadata.EffectivePom
import com.w3wide.resolver.metadata.MavenMetadataParser
import com.w3wide.resolver.metadata.ModuleDependency
import com.w3wide.resolver.metadata.ModuleMetadataParser
import com.w3wide.resolver.metadata.NormalizedDependency
import com.w3wide.resolver.metadata.PomDependency
import com.w3wide.resolver.metadata.PomModel
import com.w3wide.resolver.metadata.PomModelMerger
import com.w3wide.resolver.metadata.PomParser
import com.w3wide.resolver.metadata.VariantSelector
import com.w3wide.resolver.model.ArtifactKey
import com.w3wide.resolver.model.ConflictReason
import com.w3wide.resolver.model.Coordinate
import com.w3wide.resolver.model.Exclusion
import com.w3wide.resolver.model.MetadataSource
import com.w3wide.resolver.model.ModuleKey
import com.w3wide.resolver.model.ResolutionError
import com.w3wide.resolver.model.ResolutionEvent
import com.w3wide.resolver.model.ResolutionListener
import com.w3wide.resolver.model.ResolutionResult
import com.w3wide.resolver.model.ResolutionWarning
import com.w3wide.resolver.model.ResolvedArtifact
import com.w3wide.resolver.model.VersionConflict
import com.w3wide.resolver.repo.MavenRepository
import com.w3wide.resolver.repo.SmartRepoRouter
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList

private val SKIPPED_SCOPES = setOf("test", "provided", "import")
private val PLATFORM_CATEGORIES = setOf("platform", "enforced-platform")

private fun ModuleDependency.isPlatform(): Boolean =
    attributes["org.gradle.category"] in PLATFORM_CATEGORIES

internal class DependencyGraphResolver(
    private val router: SmartRepoRouter,
    private val fetcher: HttpFetcher,
    private val variantSelector: VariantSelector,
    private val globalExclusions: List<Exclusion>,
    private val skipTransitive: Boolean,
    private val maxConcurrency: Int,
    private val listener: ResolutionListener?
) {
    private val warnings = CopyOnWriteArrayList<ResolutionWarning>()
    private val conflicts = CopyOnWriteArrayList<VersionConflict>()
    private val resolvedNodes = ConcurrentHashMap<ArtifactKey, ResolvedNode>()
    private val nodeEdges = ConcurrentHashMap<ArtifactKey, Set<ArtifactKey>>()
    private val moduleConstraints = ConcurrentHashMap<ModuleKey, String>()
    private val pomCache = ConcurrentHashMap<String, PomModel>()
    private val semaphore = Semaphore(maxConcurrency.coerceAtLeast(1))

    private data class ResolvedNode(
        val artifact: ResolvedArtifact,
        val dependencies: List<NormalizedDependency>,
        val version: String
    )

    private data class MetadataLookup(
        val repository: MavenRepository,
        val source: MetadataSource,
        val rawContent: String,
        val url: String
    )

    suspend fun resolve(
        rootInput: Coordinate,
        downloadToDir: File? = null
    ): ResolutionResult {
        val startMs = System.currentTimeMillis()
        val rootCoord = resolveDynamicVersion(rootInput)
        val queue = ArrayDeque<Triple<Coordinate, Set<Exclusion>, Coordinate?>>()
        val queuedVersions = mutableMapOf<ArtifactKey, String>()
        val queuedExclusions = mutableMapOf<ArtifactKey, Set<Exclusion>>()
        val rootExclusions = globalExclusions.toSet()

        queue.add(Triple(rootCoord, rootExclusions, null))
        queuedVersions[rootCoord.artifactKey] = rootCoord.version
        queuedExclusions[rootCoord.artifactKey] = rootExclusions

        var isRootStep = true
        var effectiveRootKey = rootCoord.artifactKey
        while (queue.isNotEmpty()) {
            val batch = mutableListOf<Triple<Coordinate, Set<Exclusion>, Coordinate?>>()
            while (queue.isNotEmpty()) {
                batch.add(queue.removeFirst())
            }

            val stepIsRoot = isRootStep
            isRootStep = false

            val levelResults = coroutineScope {
                batch.map { (coord, exclusions, requestedBy) ->
                    async {
                        semaphore.withPermit {
                            processCoordinate(coord, exclusions, isRoot = stepIsRoot, requestedBy = requestedBy)
                        }
                    }
                }.awaitAll()
            }

            if (stepIsRoot) {
                levelResults.firstOrNull()?.first?.let { rootNode ->
                    effectiveRootKey = rootNode.artifact.coordinate.artifactKey
                }
            }

            for ((node, exclusions) in levelResults) {
                if (node == null || skipTransitive) continue
                val ownerKey = node.artifact.coordinate.artifactKey
                val winningNode = resolvedNodes[ownerKey]
                if (winningNode != null && MavenVersion.compareAndroidFirst(node.version, winningNode.version) < 0) {
                    continue
                }
                val edges = linkedSetOf<ArtifactKey>()
                for (dep in node.dependencies) {
                    if (dep.optional || dep.scope in SKIPPED_SCOPES) continue
                    val depCoord = dep.coordinate
                    if (exclusions.any { it.matches(depCoord.groupId, depCoord.artifactId) }) continue

                    val resolvedDepCoord = try {
                        resolveDynamicVersion(depCoord)
                    } catch (e: ResolutionError) {
                        warn(depCoord, "Skipping dependency '${depCoord}': ${e.message}", e)
                        continue
                    }

                    edges.add(resolvedDepCoord.artifactKey)

                    val mergedExclusions = exclusions + dep.exclusions
                    val existingVersion = queuedVersions[resolvedDepCoord.artifactKey]
                    if (existingVersion != null) {
                        val cmp = MavenVersion.compareAndroidFirst(resolvedDepCoord.version, existingVersion)
                        if (cmp > 0) {
                            val prevExclusions = queuedExclusions[resolvedDepCoord.artifactKey]
                            val nextExclusions = if (prevExclusions != null) {
                                prevExclusions intersect mergedExclusions
                            } else {
                                mergedExclusions
                            }
                            queuedVersions[resolvedDepCoord.artifactKey] = resolvedDepCoord.version
                            queuedExclusions[resolvedDepCoord.artifactKey] = nextExclusions
                            queue.add(Triple(resolvedDepCoord, nextExclusions, node.artifact.coordinate))
                        } else if (cmp == 0) {
                            val prevExclusions = queuedExclusions[resolvedDepCoord.artifactKey].orEmpty()
                            val intersected = prevExclusions intersect mergedExclusions
                            if (intersected.size < prevExclusions.size) {
                                queuedExclusions[resolvedDepCoord.artifactKey] = intersected
                                queue.add(Triple(resolvedDepCoord, intersected, node.artifact.coordinate))
                            }
                        }
                        continue
                    }

                    queuedVersions[resolvedDepCoord.artifactKey] = resolvedDepCoord.version
                    queuedExclusions[resolvedDepCoord.artifactKey] = mergedExclusions
                    queue.add(Triple(resolvedDepCoord, mergedExclusions, node.artifact.coordinate))
                }
                nodeEdges.merge(ownerKey, edges) { old, new -> old + new }
            }
        }

        val reachable = mutableSetOf<ArtifactKey>()
        val visitedWalk = mutableSetOf<ArtifactKey>()
        val walk = ArrayDeque<ArtifactKey>()
        if (resolvedNodes.containsKey(effectiveRootKey)) {
            reachable.add(effectiveRootKey)
            visitedWalk.add(effectiveRootKey)
            walk.add(effectiveRootKey)
        }
        while (walk.isNotEmpty()) {
            val current = walk.removeFirst()
            for (child in nodeEdges[current].orEmpty()) {
                if (!visitedWalk.add(child)) continue
                if (resolvedNodes.containsKey(child)) {
                    reachable.add(child)
                    walk.add(child)
                } else if (nodeEdges.containsKey(child)) {
                    walk.add(child)
                }
            }
        }

        val finalArtifacts = (if (reachable.isNotEmpty()) reachable.mapNotNull { resolvedNodes[it]?.artifact } else resolvedNodes.values.map { it.artifact })
            .sortedWith(compareByDescending<ResolvedArtifact> { it.isRoot }.thenBy { it.coordinate.toString() })

        val dependencyTree = buildMap {
            for (key in (if (reachable.isNotEmpty()) reachable else resolvedNodes.keys)) {
                val resolvedChildren = mutableListOf<ArtifactKey>()
                val seenHop = mutableSetOf<ArtifactKey>()
                val stack = ArrayDeque<ArtifactKey>()
                nodeEdges[key].orEmpty().forEach { stack.add(it) }
                while (stack.isNotEmpty()) {
                    val child = stack.removeFirst()
                    if (!seenHop.add(child)) continue
                    if (resolvedNodes.containsKey(child)) {
                        resolvedChildren.add(child)
                    } else {
                        nodeEdges[child].orEmpty().forEach { stack.add(it) }
                    }
                }
                put(key, resolvedChildren)
            }
        }

        val outputArtifacts = if (downloadToDir != null) {
            downloadAll(finalArtifacts, downloadToDir)
        } else {
            finalArtifacts
        }

        return ResolutionResult(
            root = rootCoord,
            artifacts = outputArtifacts,
            warnings = warnings.toList(),
            elapsedMillis = System.currentTimeMillis() - startMs,
            dependencyTree = dependencyTree,
            conflicts = conflicts.toList()
        )
    }

    private suspend fun processCoordinate(
        coord: Coordinate,
        exclusions: Set<Exclusion>,
        isRoot: Boolean,
        redirectDepth: Int = 0,
        preferredRepo: MavenRepository? = null,
        requestedBy: Coordinate? = null
    ): Pair<ResolvedNode?, Set<Exclusion>> {
        if (redirectDepth > 5) {
            warn(coord, "Too many redirects/relocations while resolving $coord")
            return null to exclusions
        }

        val existing = resolvedNodes[coord.artifactKey]
        if (existing != null && MavenVersion.compareAndroidFirst(coord.version, existing.version) <= 0) {
            return existing to exclusions
        }

        listener?.onEvent(ResolutionEvent.Resolving(coord))

        val lookup = try {
            fetchMetadata(coord, preferredRepo)
        } catch (e: ResolutionError) {
            if (isRoot) throw e
            warn(coord, e.message ?: "Failed to fetch metadata for $coord", e)
            return null to exclusions
        }

        listener?.onEvent(ResolutionEvent.MetadataFound(coord, lookup.repository, lookup.source))

        val node = when (lookup.source) {
            MetadataSource.GRADLE_MODULE -> handleModuleMetadata(coord, lookup, isRoot, exclusions, redirectDepth)
            MetadataSource.MAVEN_POM -> handlePomMetadata(coord, lookup, isRoot, exclusions, redirectDepth)
        } ?: return null to exclusions

        var replacedVersion: String? = null
        resolvedNodes.compute(node.artifact.coordinate.artifactKey) { _, prev ->
            if (prev == null) {
                node
            } else if (MavenVersion.compareAndroidFirst(node.version, prev.version) > 0) {
                replacedVersion = prev.version
                node
            } else {
                prev
            }
        }
        if (replacedVersion != null) {
            conflicts.add(
                VersionConflict(
                    module = node.artifact.coordinate.artifactKey,
                    previousVersion = replacedVersion!!,
                    winningVersion = node.version,
                    reason = ConflictReason.HIGHER_VERSION,
                    requestedBy = requestedBy ?: coord
                )
            )
        }
        if (coord.artifactKey != node.artifact.coordinate.artifactKey) {
            resolvedNodes.remove(coord.artifactKey)
        }
        return node to exclusions
    }

    private suspend fun resolveSnapshotFileVersion(repo: MavenRepository, coord: Coordinate): String {
        if (!coord.isSnapshot) return coord.version
        val res = fetcher.fetchText(repo, coord.snapshotMetadataPath(), isDynamic = true)
        if (res is FetchResult.Found) {
            val parsed = runCatching { MavenMetadataParser.parse(res.value) }.getOrNull()
            val timestamped = parsed?.resolveSnapshotVersion(coord.version)
            if (!timestamped.isNullOrBlank()) return timestamped
        }
        return coord.version
    }

    private suspend fun fetchMetadata(
        coord: Coordinate,
        preferredRepo: MavenRepository? = null
    ): MetadataLookup {
        val attempts = linkedMapOf<String, Int>()
        val ranked = router.rank(coord)
        val repos = if (preferredRepo != null) {
            (listOf(preferredRepo) + ranked).distinctBy { it.normalizedUrl }
        } else {
            ranked
        }
        for (repo in repos) {
            val fileVersion = try {
                resolveSnapshotFileVersion(repo, coord)
            } catch (e: ResolutionError.Network) {
                attempts["${repo.name}:snapshot-metadata"] = e.statusCode ?: 0
                continue
            }
            val modulePath = coord.metadataPath("module", resolvedVersion = fileVersion)
            val moduleRes = try {
                fetcher.fetchText(repo, modulePath, isDynamic = coord.isSnapshot)
            } catch (e: ResolutionError.Network) {
                attempts["${repo.name}:module"] = e.statusCode ?: 0
                null
            }
            if (moduleRes is FetchResult.Found) {
                return MetadataLookup(repo, MetadataSource.GRADLE_MODULE, moduleRes.value, moduleRes.url)
            }
            if (moduleRes is FetchResult.NotFound) {
                attempts["${repo.name}:module"] = moduleRes.statusCode
            }

            val pomPath = coord.metadataPath("pom", resolvedVersion = fileVersion)
            val pomRes = try {
                fetcher.fetchText(repo, pomPath, isDynamic = coord.isSnapshot)
            } catch (e: ResolutionError.Network) {
                attempts["${repo.name}:pom"] = e.statusCode ?: 0
                null
            }
            if (pomRes is FetchResult.Found) {
                return MetadataLookup(repo, MetadataSource.MAVEN_POM, pomRes.value, pomRes.url)
            }
            if (pomRes is FetchResult.NotFound) {
                attempts["${repo.name}:pom"] = pomRes.statusCode
            }
        }
        throw ResolutionError.NotFound(coord, attempts)
    }

    private suspend fun handleModuleMetadata(
        coord: Coordinate,
        lookup: MetadataLookup,
        isRoot: Boolean,
        exclusions: Set<Exclusion>,
        redirectDepth: Int
    ): ResolvedNode? {
        val metadata = try {
            ModuleMetadataParser.parse(lookup.rawContent)
        } catch (e: Exception) {
            val err = ResolutionError.MetadataParse(coord, MetadataSource.GRADLE_MODULE, lookup.url, e)
            if (isRoot) throw err
            warn(coord, err.message ?: "Module parse failed", err)
            return null
        }

        val variant = variantSelector.selectBestVariant(metadata)
        if (variant == null) {
            val fallbackVersion = resolveSnapshotFileVersion(lookup.repository, coord)
            val pomRes = fetcher.fetchText(
                lookup.repository,
                coord.metadataPath("pom", resolvedVersion = fallbackVersion),
                isDynamic = coord.isSnapshot
            )
            if (pomRes is FetchResult.Found) {
                return handlePomMetadata(
                    coord,
                    MetadataLookup(lookup.repository, MetadataSource.MAVEN_POM, pomRes.value, pomRes.url),
                    isRoot,
                    exclusions,
                    redirectDepth
                )
            }
            warn(coord, "No Android-compatible runtime variant found in .module for $coord")
            return null
        }

        variant.availableAt?.let { redirect ->
            val targetCoord = Coordinate(
                groupId = redirect.group,
                artifactId = redirect.module,
                version = redirect.version,
                classifier = coord.classifier,
                extension = coord.extension
            )
            listener?.onEvent(ResolutionEvent.VariantSelected(coord, variant.name, targetCoord))
            val targetNode = processCoordinate(
                targetCoord,
                exclusions,
                isRoot,
                redirectDepth + 1,
                preferredRepo = lookup.repository,
                requestedBy = coord
            ).first
            if (targetNode != null && targetNode.artifact.coordinate != coord) {
                if (coord.artifactKey != targetNode.artifact.coordinate.artifactKey) {
                    nodeEdges.merge(coord.artifactKey, setOf(targetNode.artifact.coordinate.artifactKey)) { old, new -> old + new }
                }
                conflicts.add(
                    VersionConflict(
                        module = targetNode.artifact.coordinate.artifactKey,
                        previousVersion = coord.version,
                        winningVersion = targetNode.version,
                        reason = ConflictReason.AVAILABLE_AT_REDIRECT,
                        requestedBy = coord
                    )
                )
            }
            return targetNode
        }

        val file = variant.files.firstOrNull { f ->
            f.name.endsWith(".aar", ignoreCase = true) || f.name.endsWith(".jar", ignoreCase = true)
        }
        val ext = file?.name?.substringAfterLast('.', "jar")?.lowercase() ?: "pom"
        val relativeDownloadPath = if (file != null) {
            "${coord.groupPath}/${coord.artifactId}/${coord.version}/${file.url}"
        } else {
            val fileVersion = resolveSnapshotFileVersion(lookup.repository, coord)
            coord.artifactPath(ext = ext, resolvedVersion = fileVersion)
        }

        for (constraint in variant.dependencyConstraints) {
            val cv = constraint.version?.preferredVersion() ?: continue
            recordPlatformConstraint(ModuleKey(constraint.group, constraint.module), cv, coord)
        }

        for (dep in variant.dependencies) {
            if (dep.isPlatform()) {
                val depVersion = dep.version?.preferredVersion()
                    ?: variant.dependencyConstraints
                        .firstOrNull { it.group == dep.group && it.module == dep.module }
                        ?.version?.preferredVersion()
                    ?: moduleConstraints[ModuleKey(dep.group, dep.module)]
                if (depVersion != null) {
                    importModulePlatformConstraints(Coordinate(dep.group, dep.module, depVersion), lookup.repository)
                }
            }
        }

        val deps = variant.dependencies.mapNotNull { dep ->
            if (dep.isPlatform()) {
                return@mapNotNull null
            }

            val depVersion = dep.version?.preferredVersion()
                ?: variant.dependencyConstraints
                    .firstOrNull { it.group == dep.group && it.module == dep.module }
                    ?.version?.preferredVersion()
                ?: moduleConstraints[ModuleKey(dep.group, dep.module)]

            val version = depVersion ?: run {
                warn(coord, "Skipping versionless dependency '${dep.group}:${dep.module}' with no matching constraint")
                return@mapNotNull null
            }

            val selector = dep.artifactSelector
            NormalizedDependency(
                coordinate = Coordinate(
                    groupId = dep.group,
                    artifactId = dep.module,
                    version = version,
                    classifier = selector?.classifier,
                    extension = selector?.extension?.let { PomModelMerger.normalizePackagingToExtension(it) }
                ),
                scope = "runtime",
                optional = false,
                exclusions = dep.excludes.map { Exclusion(it.group, it.module) }
            )
        }

        val artifact = ResolvedArtifact(
            coordinate = coord,
            extension = ext,
            repository = lookup.repository,
            metadataSource = MetadataSource.GRADLE_MODULE,
            downloadUrl = lookup.repository.urlFor(relativeDownloadPath),
            classifier = coord.classifier,
            isRoot = isRoot,
            relativePath = relativeDownloadPath
        )
        listener?.onEvent(ResolutionEvent.VariantSelected(coord, variant.name, coord))
        return ResolvedNode(artifact, deps, coord.version)
    }

    private suspend fun handlePomMetadata(
        coord: Coordinate,
        lookup: MetadataLookup,
        isRoot: Boolean,
        exclusions: Set<Exclusion>,
        redirectDepth: Int
    ): ResolvedNode? {
        val effective = try {
            buildEffectivePom(coord, lookup.repository, lookup.rawContent, lookup.url, mutableSetOf())
        } catch (e: ResolutionError) {
            if (isRoot) throw e
            warn(coord, e.message ?: "POM resolution failed for $coord", e)
            return null
        }

        effective.relocation?.let { relocated ->
            val isSameGav = relocated.groupId == coord.groupId &&
                relocated.artifactId == coord.artifactId &&
                relocated.version == coord.version
            if (!isSameGav) {
                val relocatedCoord = relocated.copy(
                    classifier = relocated.classifier ?: coord.classifier,
                    extension = relocated.extension ?: coord.extension
                )
                conflicts.add(
                    VersionConflict(
                        module = relocatedCoord.artifactKey,
                        previousVersion = coord.version,
                        winningVersion = relocatedCoord.version,
                        reason = ConflictReason.RELOCATION,
                        requestedBy = coord
                    )
                )
                val targetNode = processCoordinate(
                    relocatedCoord,
                    exclusions,
                    isRoot,
                    redirectDepth + 1,
                    requestedBy = coord
                ).first
                if (targetNode != null && coord.artifactKey != targetNode.artifact.coordinate.artifactKey) {
                    nodeEdges.merge(coord.artifactKey, setOf(targetNode.artifact.coordinate.artifactKey)) { old, new -> old + new }
                }
                return targetNode
            }
        }

        val ext = coord.extension ?: effective.extension
        val fileVersion = resolveSnapshotFileVersion(lookup.repository, coord)
        val relativeDownloadPath = coord.artifactPath(ext = ext, cls = coord.classifier, resolvedVersion = fileVersion)
        val artifact = ResolvedArtifact(
            coordinate = coord,
            extension = ext,
            repository = lookup.repository,
            metadataSource = MetadataSource.MAVEN_POM,
            downloadUrl = lookup.repository.urlFor(relativeDownloadPath),
            classifier = coord.classifier,
            isRoot = isRoot,
            relativePath = relativeDownloadPath
        )
        return ResolvedNode(artifact, effective.dependencies, coord.version)
    }

    private suspend fun buildEffectivePom(
        coord: Coordinate,
        preferredRepo: MavenRepository,
        rawXml: String,
        sourceUrl: String,
        visitedChain: MutableSet<String>,
        childProperties: Map<String, String> = emptyMap()
    ): EffectivePom {
        val chainKey = "${coord.groupId}:${coord.artifactId}:${coord.version}"
        if (!visitedChain.add(chainKey)) {
            throw ResolutionError.MetadataParse(
                coord,
                MetadataSource.MAVEN_POM,
                sourceUrl,
                IllegalStateException("Cyclic parent/BOM reference detected at $chainKey")
            )
        }

        val pom = pomCache.getOrPut(chainKey) {
            try {
                PomParser.parse(rawXml)
            } catch (e: Exception) {
                throw ResolutionError.MetadataParse(coord, MetadataSource.MAVEN_POM, sourceUrl, e)
            }
        }

        var parentProperties = emptyMap<String, String>()
        var parentMgmt = emptyMap<String, PomDependency>()
        var parentDeps = emptyList<NormalizedDependency>()

        val parent = pom.parent
        if (parent?.groupId != null && parent.artifactId != null && parent.version != null) {
            val parentCoord = Coordinate(parent.groupId, parent.artifactId, parent.version)
            if (parentCoord.toString() != coord.toString()) {
                val parentXml = fetchPomXml(parentCoord, preferredRepo)
                if (parentXml != null) {
                    val mergedChildProps = linkedMapOf<String, String>()
                    mergedChildProps.putAll(pom.properties)
                    mergedChildProps.putAll(childProperties)
                    val parentEffective = buildEffectivePom(
                        coord = parentCoord,
                        preferredRepo = parentXml.first,
                        rawXml = parentXml.second,
                        sourceUrl = parentXml.third,
                        visitedChain = visitedChain,
                        childProperties = mergedChildProps
                    )
                    parentProperties = parentEffective.properties
                    parentMgmt = parentEffective.dependencyManagement
                    parentDeps = parentEffective.dependencies
                }
            }
        }

        val baseProps = PomModelMerger.buildProperties(coord, pom, parentProperties, emptyList(), childProperties)
        val activeProfiles = PomModelMerger.resolveActiveProfiles(pom.profiles, baseProps)
        val properties = PomModelMerger.buildProperties(coord, pom, parentProperties, activeProfiles, childProperties)

        val currentMgmtRaw = pom.dependencyManagement + activeProfiles.flatMap { it.dependencyManagement }
        val importedBomMgmt = linkedMapOf<String, PomDependency>()
        for (entry in currentMgmtRaw) {
            val scope = PomModelMerger.substituteProperties(entry.scope, properties)
            val type = PomModelMerger.substituteProperties(entry.type, properties)
            if (!scope.equals("import", ignoreCase = true) || !type.equals("pom", ignoreCase = true)) {
                continue
            }
            val bg = PomModelMerger.substituteProperties(entry.groupId, properties) ?: continue
            val ba = PomModelMerger.substituteProperties(entry.artifactId, properties) ?: continue
            val bv = PomModelMerger.substituteProperties(entry.version, properties) ?: continue
            val bomCoord = Coordinate(bg, ba, bv)
            val bomXml = fetchPomXml(bomCoord, preferredRepo) ?: continue
            val bomEffective = try {
                buildEffectivePom(
                    coord = bomCoord,
                    preferredRepo = bomXml.first,
                    rawXml = bomXml.second,
                    sourceUrl = bomXml.third,
                    visitedChain = visitedChain.toMutableSet(),
                    childProperties = emptyMap()
                )
            } catch (e: CancellationException) {
                throw e
            } catch (_: ResolutionError) {
                continue
            }
            for ((k, v) in bomEffective.dependencyManagement) {
                importedBomMgmt.putIfAbsent(k, v)
            }
        }

        val effectiveMgmt = PomModelMerger.mergeDependencyManagement(
            parentMgmt = parentMgmt,
            importedBomMgmt = importedBomMgmt,
            currentMgmt = currentMgmtRaw,
            properties = properties
        )

        val rawDeps = pom.dependencies + activeProfiles.flatMap { it.dependencies }
        val normalizedDeps = PomModelMerger.normalizeDependencies(coord, rawDeps, effectiveMgmt, properties)
            .toMutableList()
        val existingKeys = normalizedDeps.map { it.coordinate.moduleKey }.toSet()
        for (pd in parentDeps) {
            if (pd.coordinate.moduleKey !in existingKeys) {
                normalizedDeps.add(pd)
            }
        }

        val packaging = PomModelMerger.substituteProperties(pom.packaging, properties) ?: "jar"
        val relocation = pom.relocation?.let { rel ->
            val rg = PomModelMerger.substituteProperties(rel.groupId, properties) ?: coord.groupId
            val ra = PomModelMerger.substituteProperties(rel.artifactId, properties) ?: coord.artifactId
            val rv = PomModelMerger.substituteProperties(rel.version, properties) ?: coord.version
            Coordinate(rg, ra, rv)
        }

        visitedChain.remove(chainKey)
        return EffectivePom(
            coordinate = coord,
            packaging = packaging,
            extension = PomModelMerger.normalizePackagingToExtension(packaging),
            properties = properties,
            dependencyManagement = effectiveMgmt,
            dependencies = normalizedDeps,
            relocation = relocation,
            hasGradleMetadataMarker = pom.hasGradleMetadataMarker
        )
    }

    private suspend fun fetchPomXml(
        coord: Coordinate,
        preferredRepo: MavenRepository
    ): Triple<MavenRepository, String, String>? {
        val ordered = (listOf(preferredRepo) + router.rank(coord)).distinctBy { it.normalizedUrl }
        for (repo in ordered) {
            val fileVersion = resolveSnapshotFileVersion(repo, coord)
            val path = coord.metadataPath("pom", resolvedVersion = fileVersion)
            val res = fetcher.fetchText(repo, path, isDynamic = coord.isSnapshot)
            if (res is FetchResult.Found) {
                return Triple(repo, res.value, res.url)
            }
        }
        return null
    }

    private suspend fun resolveDynamicVersion(coord: Coordinate): Coordinate {
        if (!VersionRangeSelector.isDynamic(coord.version)) return coord
        val repos = router.rank(coord)
        val attempts = linkedMapOf<String, Int>()
        for (repo in repos) {
            val res = try {
                fetcher.fetchText(repo, coord.mavenMetadataPath(), isDynamic = true)
            } catch (e: ResolutionError.Network) {
                attempts[repo.name] = e.statusCode ?: 0
                continue
            }
            if (res is FetchResult.Found) {
                val metadata = try {
                    MavenMetadataParser.parse(res.value)
                } catch (e: Exception) {
                    warn(coord, "Malformed maven-metadata.xml from ${res.url}: ${e.message}", e)
                    attempts[repo.name] = 200
                    continue
                }
                val candidates = buildList {
                    addAll(metadata.versions)
                    metadata.release?.let { if (it !in this) add(it) }
                    metadata.latest?.let { if (it !in this) add(it) }
                }
                val selected = VersionRangeSelector.selectBest(coord.version, candidates)
                if (selected != null) {
                    return coord.copy(version = selected)
                }
            } else if (res is FetchResult.NotFound) {
                attempts[repo.name] = res.statusCode
            }
        }
        throw ResolutionError.NotFound(coord, attempts)
    }

    private suspend fun importModulePlatformConstraints(
        bomCoord: Coordinate,
        preferredRepo: MavenRepository
    ) {
        val pomXml = fetchPomXml(bomCoord, preferredRepo) ?: return
        val bomEffective = try {
            buildEffectivePom(
                coord = bomCoord,
                preferredRepo = pomXml.first,
                rawXml = pomXml.second,
                sourceUrl = pomXml.third,
                visitedChain = mutableSetOf(),
                childProperties = emptyMap()
            )
        } catch (e: CancellationException) {
            throw e
        } catch (_: ResolutionError) {
            return
        }
        for ((_, managed) in bomEffective.dependencyManagement) {
            val g = managed.groupId ?: continue
            val a = managed.artifactId ?: continue
            val v = managed.version?.takeIf { it.isNotBlank() } ?: continue
            val scope = managed.scope?.lowercase()
            if (scope != null && scope in SKIPPED_SCOPES) continue
            if (!managed.classifier.isNullOrBlank()) continue
            recordPlatformConstraint(ModuleKey(g, a), v, bomCoord)
        }
    }

    private fun recordPlatformConstraint(key: ModuleKey, version: String, requestedBy: Coordinate) {
        moduleConstraints.compute(key) { _, prev ->
            when {
                prev == null -> version
                prev == version -> prev
                MavenVersion.compareAndroidFirst(version, prev) > 0 -> {
                    conflicts.add(
                        VersionConflict(
                            module = ArtifactKey(key.groupId, key.artifactId),
                            previousVersion = prev,
                            winningVersion = version,
                            reason = ConflictReason.PLATFORM_CONSTRAINT,
                            requestedBy = requestedBy
                        )
                    )
                    version
                }
                else -> {
                    conflicts.add(
                        VersionConflict(
                            module = ArtifactKey(key.groupId, key.artifactId),
                            previousVersion = version,
                            winningVersion = prev,
                            reason = ConflictReason.PLATFORM_CONSTRAINT,
                            requestedBy = requestedBy
                        )
                    )
                    prev
                }
            }
        }
    }

    private suspend fun downloadAll(
        artifacts: List<ResolvedArtifact>,
        outputDir: File
    ): List<ResolvedArtifact> = coroutineScope {
        artifacts.map { artifact ->
            async {
                if (!artifact.isBinary) return@async artifact
                semaphore.withPermit {
                    listener?.onEvent(ResolutionEvent.DownloadStarted(artifact))
                    val relativePath = artifact.relativePath
                        ?: artifact.downloadUrl.removePrefix(artifact.repository.normalizedUrl).trimStart('/')
                    val baseDir = outputDir.canonicalFile
                    val outFile = File(baseDir, "${artifact.coordinate.groupId}-${artifact.fileName}").canonicalFile
                    if (!ArtifactCache.isInsideDirectory(outFile, baseDir)) {
                        throw SecurityException("Path traversal blocked in output path: ${outFile.path}")
                    }
                    val res = fetcher.downloadFile(
                        artifact.repository,
                        relativePath,
                        outFile,
                        isDynamic = artifact.coordinate.isSnapshot,
                        onProgress = { bytesRead, totalBytes ->
                            listener?.onEvent(ResolutionEvent.DownloadProgress(artifact, bytesRead, totalBytes))
                        }
                    )
                    when (res) {
                        is FetchResult.Found -> {
                            val (file, sha256) = res.value
                            val updated = artifact.copy(file = file, sha256 = sha256)
                            listener?.onEvent(ResolutionEvent.DownloadCompleted(updated, file, res.fromCache))
                            updated
                        }
                        is FetchResult.NotFound -> {
                            warn(artifact.coordinate, "Binary artifact not found (HTTP ${res.statusCode}): ${artifact.downloadUrl}")
                            artifact
                        }
                    }
                }
            }
        }.awaitAll()
    }

    private fun warn(coord: Coordinate?, message: String, cause: Throwable? = null) {
        val warning = ResolutionWarning(coord, message, cause)
        warnings.add(warning)
        listener?.onEvent(ResolutionEvent.Warning(warning))
    }
}
