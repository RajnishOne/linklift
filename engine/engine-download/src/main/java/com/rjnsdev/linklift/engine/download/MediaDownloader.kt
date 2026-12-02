package com.rjnsdev.linklift.engine.download

import android.util.Log
import com.rjnsdev.linklift.engine.util.DEFAULT_USER_AGENT
import com.rjnsdev.linklift.engine.util.HttpClients
import com.rjnsdev.linklift.engine.util.MediaRequestHeaders
import com.rjnsdev.linklift.engine.util.buildGoogleVideoChunkUrl
import com.rjnsdev.linklift.engine.util.executeCancellable
import com.rjnsdev.linklift.engine.util.isYouTubeUrl
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.net.ProtocolException
import java.net.SocketException
import java.net.SocketTimeoutException
import java.util.Locale
import java.util.concurrent.TimeUnit
import kotlin.math.min

/**
 * HTTP media downloader: retries with backoff, resumes from the partial file, bounded range
 * requests for GoogleVideo (#13), a finite read timeout (#42) and cancellable requests.
 * Extracted from LinkLift's MergeDownloadService; has no Service or UI dependency.
 */
class MediaDownloader(private val okHttpClient: OkHttpClient = defaultClient()) {

    /** Fetches a subtitle track and writes it to [target] as SRT (WebVTT is converted). */
    fun fetchSubtitleAsSrt(url: String, ext: String?, target: File) {
        val request = Request.Builder().url(url).build()
        okHttpClient.newCall(request).execute().use { response ->
            if (!response.isSuccessful) return
            val body = response.body?.string().orEmpty()
            if (body.isBlank()) return
            val srt = if (ext.equals("vtt", ignoreCase = true) || body.contains("WEBVTT")) {
                convertVttToSrt(body)
            } else {
                body
            }
            target.writeText(srt, Charsets.UTF_8)
        }
    }

    /** Fetches a thumbnail into [target]; returns its extension (jpg/png/webp) or null. */
    fun fetchThumbnail(url: String, target: File): String? {
        val request = Request.Builder()
            .url(url)
            .header("User-Agent", DEFAULT_USER_AGENT)
            .build()
        okHttpClient.newCall(request).execute().use { response ->
            if (!response.isSuccessful) return null
            val body = response.body ?: return null
            target.outputStream().use { out ->
                body.byteStream().copyTo(out)
            }
            val contentType = response.header("Content-Type").orEmpty().lowercase(Locale.ROOT)
            return when {
                contentType.contains("webp") -> "webp"
                contentType.contains("png") -> "png"
                url.contains(".webp", ignoreCase = true) -> "webp"
                url.contains(".png", ignoreCase = true) -> "png"
                else -> "jpg"
            }
        }
    }

    /**
     * Downloads [url] into [target] with retries and resume (GoogleVideo URLs use bounded
     * range requests). Cancelling the coroutine aborts the in-flight request.
     */
    suspend fun download(
        url: String,
        headers: Map<String, String>,
        target: File,
        expectedSize: Long? = null,
        onProgress: (Long, Long?) -> Unit,
    ) {
        var attempt = 0
        var lastError: Throwable? = null
        while (attempt < DOWNLOAD_MAX_ATTEMPTS) {
            kotlinx.coroutines.currentCoroutineContext().ensureActive()
            val bytesBefore = target.takeIf { it.exists() }?.length() ?: 0L
            try {
                downloadFileAttempt(url, headers, target, expectedSize, onProgress)
                return
            } catch (cancellation: CancellationException) {
                throw cancellation
            } catch (error: Throwable) {
                // A user cancel aborts the HTTP call, which surfaces as an IOException here.
                // Rethrow it as cancellation instead of treating it as a retryable failure.
                kotlinx.coroutines.currentCoroutineContext().ensureActive()
                lastError = error
                // Attempts that made progress don't count towards the limit: a slow connection
                // that times out now and then keeps resuming instead of failing after 4 stalls.
                val madeProgress = (target.takeIf { it.exists() }?.length() ?: 0L) > bytesBefore
                attempt = if (madeProgress) 1 else attempt + 1
                if (attempt >= DOWNLOAD_MAX_ATTEMPTS || !isTransientDownloadFailure(error)) {
                    throw error
                }
                delay(downloadRetryDelayMs(attempt))
            }
        }
        throw lastError ?: IOException("Download failed after $DOWNLOAD_MAX_ATTEMPTS attempts")
    }

    private suspend fun downloadFileAttempt(
        url: String,
        headers: Map<String, String>,
        target: File,
        expectedSize: Long? = null,
        onProgress: (Long, Long?) -> Unit,
    ) {
        val resumeFrom = target.takeIf { it.exists() }?.length()?.takeIf { it > 0L } ?: 0L
        val builder = Request.Builder().url(url)
        val effectiveUserAgent = MediaRequestHeaders.userAgent(headers)

        if (MediaRequestHeaders.isGoogleVideo(url)) {
            val totalBytes = resolveGoogleVideoExpectedSize(url, expectedSize)
            downloadGoogleVideoChunked(url, headers, target, effectiveUserAgent, totalBytes, onProgress)
            return
        }

        builder.header("User-Agent", effectiveUserAgent)
        MediaRequestHeaders.forwardable(url, headers).forEach { (name, value) -> builder.header(name, value) }
        if (resumeFrom > 0L) {
            builder.header("Range", "bytes=$resumeFrom-")
        }

        Log.d(TAG, "Starting HTTP download from: ${url.take(80)}... target: ${target.name} resumeFrom: $resumeFrom UA: $effectiveUserAgent")
        okHttpClient.newCall(builder.get().build()).executeCancellable { resp ->
            Log.d(TAG, "HTTP response code: ${resp.code} for target: ${target.name} content-length: ${resp.header("Content-Length")}")
            if (resp.code == 416 && resumeFrom > 0L) {
                onProgress(resumeFrom, resumeFrom)
                return
            }
            if (!resp.isSuccessful) {
                val retryable = isRetryableHttpCode(resp.code)
                Log.e(TAG, "Download failed: HTTP ${resp.code} for $url")
                val isYt = isYouTubeUrl(url) || url.contains("googlevideo.com")
                val detail = if (resp.code == 403 && isYt) {
                    "HTTP 403 (GoogleVideo stream forbidden)"
                } else {
                    "HTTP ${resp.code}${if (retryable) " (retryable)" else ""}"
                }
                throw IOException("Download failed: $detail for $url")
            }
            val body = resp.body ?: throw IOException("Empty response body for $url")
            val append = resp.code == 206
            if (resumeFrom > 0L && !append) {
                target.delete()
            }
            val total = contentLengthTotal(resp, resumeFrom, body.contentLength())
            FileOutputStream(target, append).use { output ->
                body.byteStream().use { input ->
                    val buffer = ByteArray(64 * 1024)
                    var read: Int
                    var bytesSoFar = if (append) resumeFrom else 0L
                    var lastReported = 0L
                    while (input.read(buffer).also { read = it } > 0) {
                        kotlinx.coroutines.currentCoroutineContext().ensureActive()
                        output.write(buffer, 0, read)
                        bytesSoFar += read
                        val now = System.currentTimeMillis()
                        if (now - lastReported >= 250L) {
                            lastReported = now
                            onProgress(bytesSoFar, total)
                        }
                    }
                    onProgress(bytesSoFar, total)
                }
            }
        }
    }

    private suspend fun downloadGoogleVideoChunked(
        url: String,
        headers: Map<String, String>,
        target: File,
        effectiveUserAgent: String,
        initialTotalBytes: Long?,
        onProgress: (Long, Long?) -> Unit,
    ) {
        val chunkSize = 10 * 1024 * 1024L // 10MB chunks
        var totalBytes = initialTotalBytes
        var bytesSoFar = target.takeIf { it.exists() }?.length() ?: 0L
        if (totalBytes != null && totalBytes > 0L && bytesSoFar >= totalBytes) {
            onProgress(totalBytes, totalBytes)
            return
        }

        val sanitizedHeaders = MediaRequestHeaders.forwardable(url, headers)

        var requestNumber = (bytesSoFar / chunkSize).toInt()
        FileOutputStream(target, true).use { output ->
            while (totalBytes == null || bytesSoFar < totalBytes!!) {
                kotlinx.coroutines.currentCoroutineContext().ensureActive()
                val chunkEnd = totalBytes?.let { minOf(bytesSoFar + chunkSize - 1L, it - 1L) }
                    ?: (bytesSoFar + chunkSize - 1L)
                requestNumber++
                val chunkUrl = buildGoogleVideoChunkUrl(url, bytesSoFar, chunkEnd, requestNumber)
                val reqBuilder = Request.Builder()
                    .url(chunkUrl)
                    .header("User-Agent", effectiveUserAgent)

                sanitizedHeaders.forEach { (k, v) -> reqBuilder.header(k, v) }

                okHttpClient.newCall(reqBuilder.get().build()).executeCancellable { resp ->
                    if (resp.code == 416 && bytesSoFar > 0L) {
                        onProgress(bytesSoFar, bytesSoFar)
                        return
                    }
                    if (!resp.isSuccessful) {
                        val isYt = url.contains("googlevideo.com")
                        val retryNote = if (isRetryableHttpCode(resp.code)) " (retryable)" else ""
                        val detail = if (resp.code == 403 && isYt) {
                            "HTTP 403 (GoogleVideo CDN rejected range $bytesSoFar-$chunkEnd)"
                        } else {
                            "HTTP ${resp.code}$retryNote"
                        }
                        throw IOException("Download chunk failed: $detail for $chunkUrl")
                    }

                    if (totalBytes == null || totalBytes!! <= 0L) {
                        val resolvedTotal = parseContentRangeTotal(resp.header("Content-Range"))
                        if (resolvedTotal != null && resolvedTotal > 0L) {
                            totalBytes = resolvedTotal
                        }
                    }

                    val body = resp.body ?: throw IOException("Empty response body for $chunkUrl")
                    val buffer = ByteArray(64 * 1024)
                    var read: Int
                    var chunkBytesRead = 0L
                    var lastReported = 0L
                    body.byteStream().use { input ->
                        while (input.read(buffer).also { read = it } > 0) {
                            kotlinx.coroutines.currentCoroutineContext().ensureActive()
                            output.write(buffer, 0, read)
                            bytesSoFar += read
                            chunkBytesRead += read
                            val now = System.currentTimeMillis()
                            if (now - lastReported >= 250L) {
                                lastReported = now
                                onProgress(bytesSoFar, totalBytes)
                            }
                        }
                    }
                    val expectedChunkBytes = chunkEnd - (bytesSoFar - chunkBytesRead) + 1L
                    if (totalBytes == null && chunkBytesRead < expectedChunkBytes) {
                        totalBytes = bytesSoFar
                    }
                    if (chunkBytesRead == 0L) {
                        break
                    }
                }
                onProgress(bytesSoFar, totalBytes)
            }
        }
    }

    private fun contentLengthTotal(
        response: Response,
        resumeFrom: Long,
        bodyLength: Long,
    ): Long? {
        parseContentRangeTotal(response.header("Content-Range"))?.let { return it }
        if (bodyLength > 0L) {
            return if (resumeFrom > 0L) resumeFrom + bodyLength else bodyLength
        }
        return null
    }

    private fun downloadRetryDelayMs(attempt: Int): Long {
        val exponent = attempt - 1
        val scaled = DOWNLOAD_RETRY_BASE_MS * (1L shl exponent.coerceAtMost(3))
        return min(scaled, DOWNLOAD_RETRY_MAX_MS)
    }

    private fun isRetryableHttpCode(code: Int): Boolean =
        code == 408 || code == 429 || code in 500..599

    private fun isTransientDownloadFailure(error: Throwable): Boolean {
        var cause: Throwable? = error
        while (cause != null) {
            when (cause) {
                is SocketException,
                is SocketTimeoutException,
                is ProtocolException,
                -> return true
                is IOException -> {
                    val message = cause.message?.lowercase(Locale.ROOT).orEmpty()
                    if (message.contains("connection reset") ||
                        message.contains("connection abort") ||
                        message.contains("software caused connection abort") ||
                        message.contains("broken pipe") ||
                        message.contains("unexpected end of stream") ||
                        message.contains("connection closed") ||
                        message.contains("timeout") ||
                        message.contains("timed out") ||
                        message.contains("(retryable)")
                    ) {
                        return true
                    }
                }
            }
            cause = cause.cause
        }
        return false
    }

    companion object {
        private const val TAG = "MediaDownloader"
        private const val DOWNLOAD_MAX_ATTEMPTS = 4
        private const val READ_TIMEOUT_SECONDS = 90L
        private const val DOWNLOAD_RETRY_BASE_MS = 1_000L
        private const val DOWNLOAD_RETRY_MAX_MS = 8_000L

        /** Download client: shares the app-wide pool, with timeouts suited to large media. */
        fun defaultClient(): OkHttpClient = HttpClients.shared.newBuilder()
            .connectTimeout(30, TimeUnit.SECONDS)
            // Generous read timeout: mobile networks can pause briefly, but a connection that
            // stays silent this long is dead. The retry loop in downloadFile resumes from the
            // partial file. (Previously 0 = infinite, which could hang a worker forever, #42.)
            .readTimeout(READ_TIMEOUT_SECONDS, TimeUnit.SECONDS)
            .writeTimeout(60, TimeUnit.SECONDS)
            .build()

        fun resolveGoogleVideoExpectedSize(url: String, metadataSize: Long?): Long? {
            val clen = url.toHttpUrlOrNull()?.queryParameter("clen")?.toLongOrNull()?.takeIf { it > 0L }
            return clen ?: metadataSize?.takeIf { it > 0L }
        }

        fun parseContentRangeTotal(contentRange: String?): Long? {
            if (contentRange.isNullOrBlank()) return null
            val totalPart = contentRange.substringAfter('/', "").trim()
            return totalPart.toLongOrNull()?.takeIf { it > 0L }
        }
    }
}
