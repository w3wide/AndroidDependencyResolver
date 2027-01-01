package com.w3wide.resolver.http

import com.w3wide.resolver.repo.MavenRepository
import java.io.File
import java.io.IOException
import java.security.MessageDigest
import java.util.concurrent.TimeUnit

class ArtifactCache(
    private val rootDir: File,
    private val releaseMetadataTtlMillis: Long = TimeUnit.HOURS.toMillis(24),
    private val dynamicMetadataTtlMillis: Long = TimeUnit.HOURS.toMillis(1),
    private val negativeEntryTtlMillis: Long = TimeUnit.HOURS.toMillis(6)
) {
    fun fileFor(repository: MavenRepository, relativePath: String): File {
        val cacheRoot = rootDir.canonicalFile
        val urlHash = sha256Short(repository.normalizedUrl)
        val safeName = sanitizeRepoName(repository.name)
        val repoDir = File(cacheRoot, "${safeName}_$urlHash").canonicalFile
        if (!isInsideDirectory(repoDir, cacheRoot)) {
            throw SecurityException("Path traversal blocked in repository cache dir: ${repository.name}")
        }
        val target = File(repoDir, relativePath.trimStart('/')).canonicalFile
        if (!isInsideDirectory(target, repoDir)) {
            throw SecurityException("Path traversal blocked in cache path: $relativePath")
        }
        return target
    }

    private fun negativeMarkerFor(repository: MavenRepository, relativePath: String): File {
        val target = fileFor(repository, relativePath)
        return File(target.parentFile, "${target.name}.missing")
    }

    fun getCachedBytes(
        repository: MavenRepository,
        relativePath: String,
        isDynamic: Boolean,
        forceRefresh: Boolean,
        ignoreTtl: Boolean = false
    ): ByteArray? {
        if (forceRefresh) return null
        val file = fileFor(repository, relativePath)
        if (!file.isFile || file.length() == 0L) return null
        if (!ignoreTtl) {
            val ttl = if (isDynamic) dynamicMetadataTtlMillis else releaseMetadataTtlMillis
            if (System.currentTimeMillis() - file.lastModified() > ttl) return null
        }
        return file.readBytes()
    }

    fun getCachedFile(
        repository: MavenRepository,
        relativePath: String,
        forceRefresh: Boolean,
        isDynamic: Boolean = false,
        ignoreTtl: Boolean = false
    ): File? {
        if (forceRefresh) return null
        val file = fileFor(repository, relativePath)
        if (!file.isFile || file.length() == 0L) return null
        if (!ignoreTtl && isDynamic && System.currentTimeMillis() - file.lastModified() > dynamicMetadataTtlMillis) {
            return null
        }
        return file
    }

    fun isKnownMissing(
        repository: MavenRepository,
        relativePath: String,
        forceRefresh: Boolean
    ): Boolean {
        if (forceRefresh) return false
        val marker = negativeMarkerFor(repository, relativePath)
        if (!marker.isFile) return false
        return System.currentTimeMillis() - marker.lastModified() <= negativeEntryTtlMillis
    }

    fun markMissing(repository: MavenRepository, relativePath: String) {
        val marker = negativeMarkerFor(repository, relativePath)
        writeAtomically(marker) { temp -> temp.writeText(System.currentTimeMillis().toString()) }
    }

    fun putBytes(repository: MavenRepository, relativePath: String, bytes: ByteArray): File {
        val target = fileFor(repository, relativePath)
        writeAtomically(target) { temp -> temp.writeBytes(bytes) }
        negativeMarkerFor(repository, relativePath).delete()
        return target
    }

    fun writeStreamAtomically(
        repository: MavenRepository,
        relativePath: String,
        writer: (File) -> Unit
    ): File {
        val target = fileFor(repository, relativePath)
        writeAtomically(target, writer)
        negativeMarkerFor(repository, relativePath).delete()
        return target
    }

    private fun writeAtomically(target: File, writer: (File) -> Unit) {
        val parent = target.parentFile ?: throw IOException("No parent directory for $target")
        parent.mkdirs()
        val temp = File.createTempFile("${target.name}.", ".tmp", parent)
        try {
            writer(temp)
            moveReplacing(temp, target)
        } catch (t: Throwable) {
            temp.delete()
            throw t
        }
    }

    companion object {
        fun sanitizeRepoName(name: String): String {
            val cleaned = name.replace(Regex("[^a-zA-Z0-9._-]"), "_").trim('.')
            return if (cleaned.isEmpty() || cleaned == "." || cleaned == "..") "repo" else cleaned
        }

        fun isInsideDirectory(candidate: File, parentDir: File): Boolean {
            val parentPath = parentDir.canonicalPath
            val candidatePath = candidate.canonicalPath
            if (candidatePath == parentPath) return false
            val prefix = if (parentPath.endsWith(File.separator)) parentPath else parentPath + File.separator
            return candidatePath.startsWith(prefix)
        }

        private fun sha256Short(value: String): String {
            val md = MessageDigest.getInstance("SHA-256")
            return md.digest(value.toByteArray(Charsets.UTF_8))
                .take(4)
                .joinToString("") { "%02x".format(it) }
        }

        fun moveReplacing(source: File, target: File) {
            target.parentFile?.mkdirs()
            if (source.canonicalPath == target.canonicalPath) return
            if (source.renameTo(target)) return
            if (target.exists()) {
                target.delete()
                if (source.renameTo(target)) return
            }
            source.inputStream().use { input ->
                target.outputStream().use { output ->
                    input.copyTo(output)
                }
            }
            source.delete()
        }

        fun digest(file: File, algorithm: String): String {
            val md = MessageDigest.getInstance(algorithm)
            file.inputStream().use { input ->
                val buffer = ByteArray(16 * 1024)
                while (true) {
                    val read = input.read(buffer)
                    if (read <= 0) break
                    md.update(buffer, 0, read)
                }
            }
            return md.digest().joinToString("") { "%02x".format(it) }
        }
    }
}
