package com.w3wide.resolver.http

import com.w3wide.resolver.model.ResolutionError
import com.w3wide.resolver.repo.MavenRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import okhttp3.Call
import okhttp3.Callback
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import java.io.File
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

sealed class FetchResult<out T> {
    data class Found<T>(val value: T, val url: String, val fromCache: Boolean = false) : FetchResult<T>()
    data class NotFound(val url: String, val statusCode: Int) : FetchResult<Nothing>()
}

class HttpFetcher(
    private val client: OkHttpClient = defaultClient(),
    private val cache: ArtifactCache? = null,
    private val forceRefresh: Boolean = false,
    private val verifyChecksums: Boolean = true
) {
    suspend fun fetchText(
        repository: MavenRepository,
        relativePath: String,
        isDynamic: Boolean = false
    ): FetchResult<String> = withContext(Dispatchers.IO) {
        val url = repository.urlFor(relativePath)
        cache?.let { c ->
            if (c.isKnownMissing(repository, relativePath, forceRefresh)) {
                return@withContext FetchResult.NotFound(url, 404)
            }
            c.getCachedBytes(repository, relativePath, isDynamic, forceRefresh)?.let { cached ->
                return@withContext FetchResult.Found(cached.toString(Charsets.UTF_8), url, fromCache = true)
            }
        }

        val request = buildRequest(repository, url)
        execute(request).use { response ->
            when {
                response.code == 404 -> {
                    cache?.markMissing(repository, relativePath)
                    FetchResult.NotFound(url, 404)
                }
                response.code == 401 || response.code == 403 -> {
                    FetchResult.NotFound(url, response.code)
                }
                !response.isSuccessful -> {
                    throw ResolutionError.Network(url, response.code)
                }
                else -> {
                    val bytes = response.body.bytes()
                    cache?.putBytes(repository, relativePath, bytes)
                    FetchResult.Found(bytes.toString(Charsets.UTF_8), url, fromCache = false)
                }
            }
        }
    }

    suspend fun downloadFile(
        repository: MavenRepository,
        relativePath: String,
        outputFile: File? = null,
        isDynamic: Boolean = false
    ): FetchResult<Pair<File, String?>> = withContext(Dispatchers.IO) {
        val url = repository.urlFor(relativePath)
        val cached = cache?.getCachedFile(repository, relativePath, forceRefresh, isDynamic)
        if (cached != null) {
            val finalFile = if (outputFile != null) copyToOutput(cached, outputFile) else cached
            val sha = ArtifactCache.digest(finalFile, "SHA-256")
            return@withContext FetchResult.Found(finalFile to sha, url, fromCache = true)
        }

        val request = buildRequest(repository, url)
        val downloaded = execute(request).use { response ->
            when {
                response.code == 404 || response.code == 401 || response.code == 403 ->
                    return@withContext FetchResult.NotFound(url, response.code)
                !response.isSuccessful -> throw ResolutionError.Network(url, response.code)
                else -> {
                    val body = response.body
                    val target = if (cache != null) {
                        cache.writeStreamAtomically(repository, relativePath) { temp ->
                            body.byteStream().use { input ->
                                temp.outputStream().use { output -> input.copyTo(output) }
                            }
                        }
                    } else {
                        val dest = outputFile
                            ?: throw IllegalArgumentException("Either cacheDir or outputFile must be provided")
                        val parent = dest.parentFile ?: File(".")
                        parent.mkdirs()
                        val temp = File.createTempFile("${dest.name}.", ".tmp", parent)
                        try {
                            body.byteStream().use { input ->
                                temp.outputStream().use { output -> input.copyTo(output) }
                            }
                            ArtifactCache.moveReplacing(temp, dest)
                        } catch (t: Throwable) {
                            temp.delete()
                            throw t
                        }
                        dest
                    }
                    target
                }
            }
        }

        val sha256 = ArtifactCache.digest(downloaded, "SHA-256")
        if (verifyChecksums) {
            try {
                verifyRemoteChecksum(repository, relativePath, downloaded, sha256, isDynamic)
            } catch (t: Throwable) {
                downloaded.delete()
                throw t
            }
        }

        val finalFile = if (outputFile != null && downloaded.canonicalPath != outputFile.canonicalPath) {
            copyToOutput(downloaded, outputFile)
        } else {
            downloaded
        }
        FetchResult.Found(finalFile to sha256, url, fromCache = false)
    }

    private suspend fun verifyRemoteChecksum(
        repository: MavenRepository,
        relativePath: String,
        file: File,
        localSha256: String,
        isDynamic: Boolean
    ) {
        val url = repository.urlFor(relativePath)
        val sha256Result = fetchText(repository, "$relativePath.sha256", isDynamic = isDynamic)
        if (sha256Result is FetchResult.Found) {
            val expected = sha256Result.value.trim().split(Regex("\\s+")).firstOrNull()?.lowercase()
            if (!expected.isNullOrEmpty() && expected != localSha256.lowercase()) {
                file.delete()
                throw ResolutionError.ChecksumMismatch(url, "SHA-256", expected, localSha256)
            }
            return
        }

        val sha1Result = fetchText(repository, "$relativePath.sha1", isDynamic = isDynamic)
        if (sha1Result is FetchResult.Found) {
            val expected = sha1Result.value.trim().split(Regex("\\s+")).firstOrNull()?.lowercase()
            if (!expected.isNullOrEmpty()) {
                val actual = ArtifactCache.digest(file, "SHA-1").lowercase()
                if (expected != actual) {
                    file.delete()
                    throw ResolutionError.ChecksumMismatch(url, "SHA-1", expected, actual)
                }
            }
        }
    }

    private fun copyToOutput(source: File, outputFile: File): File {
        val parent = outputFile.parentFile ?: File(".")
        parent.mkdirs()
        val temp = File.createTempFile("${outputFile.name}.", ".tmp", parent)
        try {
            source.inputStream().use { input ->
                temp.outputStream().use { output -> input.copyTo(output) }
            }
            ArtifactCache.moveReplacing(temp, outputFile)
        } catch (t: Throwable) {
            temp.delete()
            throw t
        }
        return outputFile
    }

    private fun buildRequest(repository: MavenRepository, url: String): Request {
        val builder = Request.Builder().url(url).get()
        if (!repository.authHeader.isNullOrBlank()) {
            builder.header("Authorization", repository.authHeader)
        }
        return builder.build()
    }

    private suspend fun execute(request: Request): Response =
        suspendCancellableCoroutine { continuation ->
            val call = client.newCall(request)
            continuation.invokeOnCancellation { call.cancel() }
            call.enqueue(object : Callback {
                override fun onFailure(call: Call, e: IOException) {
                    if (continuation.isActive) {
                        continuation.resumeWithException(ResolutionError.Network(request.url.toString(), cause = e))
                    }
                }

                override fun onResponse(call: Call, response: Response) {
                    if (continuation.isActive) {
                        continuation.resume(response)
                    } else {
                        response.close()
                    }
                }
            })
        }

    companion object {
        fun defaultClient(): OkHttpClient = OkHttpClient.Builder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(30, TimeUnit.SECONDS)
            .writeTimeout(30, TimeUnit.SECONDS)
            .followRedirects(true)
            .followSslRedirects(true)
            .build()
    }
}
