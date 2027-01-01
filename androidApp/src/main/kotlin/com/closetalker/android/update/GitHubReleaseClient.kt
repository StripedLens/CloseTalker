package com.closetalker.android.update

import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

sealed interface HttpTextResult {
    data class Success(val body: String) : HttpTextResult
    data class HttpError(val code: Int, val message: String) : HttpTextResult
    data class NetworkError(val message: String) : HttpTextResult
}

sealed interface HttpDownloadResult {
    data class Success(val file: File, val bytesWritten: Long) : HttpDownloadResult
    data class HttpError(val code: Int, val message: String) : HttpDownloadResult
    data class NetworkError(val message: String) : HttpDownloadResult
}

/**
 * Minimal HTTP client abstraction for fetching GitHub Release metadata, `SHA256SUMS`,
 * and downloading release APKs with streaming progress.
 */
interface ReleaseHttpClient {
    fun fetchText(url: String, acceptHeader: String? = null): HttpTextResult
    fun downloadFile(
        url: String,
        destinationFile: File,
        expectedSizeBytes: Long = -1L,
        onProgress: (bytesDownloaded: Long, totalBytes: Long) -> Unit = { _, _ -> },
    ): HttpDownloadResult
}

/**
 * JDK `HttpURLConnection`-backed HTTPS-only client with short timeouts and manual
 * HTTPS redirect handling (for GitHub Release CDN redirects).
 */
class HttpUrlConnectionReleaseClient(
    private val userAgent: String,
    private val connectTimeoutMs: Int = DEFAULT_CONNECT_TIMEOUT_MS,
    private val readTimeoutMs: Int = DEFAULT_READ_TIMEOUT_MS,
    private val downloadReadTimeoutMs: Int = DEFAULT_DOWNLOAD_READ_TIMEOUT_MS,
) : ReleaseHttpClient {

    override fun fetchText(url: String, acceptHeader: String?): HttpTextResult {
        var connection: HttpURLConnection? = null
        return try {
            connection = openHttpsConnectionWithRedirects(
                initialUrl = url,
                acceptHeader = acceptHeader,
                readTimeout = readTimeoutMs,
            )
            val code = connection.responseCode
            if (code !in 200..299) {
                HttpTextResult.HttpError(code, "HTTP $code")
            } else {
                val body = connection.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
                HttpTextResult.Success(body)
            }
        } catch (e: IOException) {
            HttpTextResult.NetworkError(e.message ?: "Unable to reach update server")
        } finally {
            connection?.disconnect()
        }
    }

    override fun downloadFile(
        url: String,
        destinationFile: File,
        expectedSizeBytes: Long,
        onProgress: (bytesDownloaded: Long, totalBytes: Long) -> Unit,
    ): HttpDownloadResult {
        var connection: HttpURLConnection? = null
        val tempFile = File(destinationFile.parentFile, "${destinationFile.name}.part")
        return try {
            destinationFile.parentFile?.mkdirs()
            if (tempFile.exists()) tempFile.delete()

            connection = openHttpsConnectionWithRedirects(
                initialUrl = url,
                acceptHeader = "application/octet-stream",
                readTimeout = downloadReadTimeoutMs,
            )
            val code = connection.responseCode
            if (code !in 200..299) {
                return HttpDownloadResult.HttpError(code, "HTTP $code")
            }

            val contentLength = connection.contentLengthLong.takeIf { it > 0L } ?: expectedSizeBytes
            var totalRead = 0L
            onProgress(0L, contentLength)

            connection.inputStream.use { input ->
                FileOutputStream(tempFile).use { output ->
                    val buffer = ByteArray(16 * 1024)
                    var lastReported = 0L
                    while (true) {
                        val read = input.read(buffer)
                        if (read <= 0) break
                        output.write(buffer, 0, read)
                        totalRead += read
                        if (totalRead - lastReported >= PROGRESS_EMIT_STEP_BYTES || totalRead == contentLength) {
                            lastReported = totalRead
                            onProgress(totalRead, contentLength)
                        }
                    }
                    output.flush()
                }
            }

            if (destinationFile.exists()) {
                destinationFile.delete()
            }
            if (!tempFile.renameTo(destinationFile)) {
                tempFile.copyTo(destinationFile, overwrite = true)
                tempFile.delete()
            }

            onProgress(totalRead, if (contentLength > 0L) contentLength else totalRead)
            HttpDownloadResult.Success(destinationFile, totalRead)
        } catch (e: IOException) {
            tempFile.delete()
            destinationFile.delete()
            HttpDownloadResult.NetworkError(e.message ?: "Download interrupted")
        } finally {
            connection?.disconnect()
        }
    }

    private fun openHttpsConnectionWithRedirects(
        initialUrl: String,
        acceptHeader: String?,
        readTimeout: Int,
    ): HttpURLConnection {
        var currentUrl = initialUrl
        for (hop in 0..MAX_REDIRECTS) {
            if (!currentUrl.startsWith("https://", ignoreCase = true)) {
                throw IOException("Refusing non-HTTPS update URL")
            }
            val parsedUrl = URL(currentUrl)
            val conn = (parsedUrl.openConnection() as? HttpURLConnection)
                ?: throw IOException("Unsupported URL connection")
            conn.instanceFollowRedirects = false
            conn.requestMethod = "GET"
            conn.connectTimeout = connectTimeoutMs
            conn.readTimeout = readTimeout
            conn.setRequestProperty("User-Agent", userAgent)
            if (!acceptHeader.isNullOrBlank()) {
                conn.setRequestProperty("Accept", acceptHeader)
            }
            if (parsedUrl.host.equals("api.github.com", ignoreCase = true)) {
                conn.setRequestProperty("X-GitHub-Api-Version", GITHUB_API_VERSION)
            }

            val code = conn.responseCode
            if (code in setOf(301, 302, 303, 307, 308)) {
                val location = conn.getHeaderField("Location")
                conn.disconnect()
                if (location.isNullOrBlank()) {
                    throw IOException("Redirect missing Location header")
                }
                val resolved = URL(parsedUrl, location).toString()
                if (!resolved.startsWith("https://", ignoreCase = true)) {
                    throw IOException("Refusing redirect to non-HTTPS URL")
                }
                currentUrl = resolved
                continue
            }
            return conn
        }
        throw IOException("Too many redirects while contacting update server")
    }

    companion object {
        const val LATEST_RELEASE_API_URL =
            "https://api.github.com/repos/StripedLens/CloseTalker/releases/latest"
        const val GITHUB_ACCEPT_HEADER = "application/vnd.github+json"
        private const val GITHUB_API_VERSION = "2022-11-28"
        private const val DEFAULT_CONNECT_TIMEOUT_MS = 8_000
        private const val DEFAULT_READ_TIMEOUT_MS = 10_000
        private const val DEFAULT_DOWNLOAD_READ_TIMEOUT_MS = 30_000
        private const val MAX_REDIRECTS = 5
        private const val PROGRESS_EMIT_STEP_BYTES = 32L * 1024L
    }
}
