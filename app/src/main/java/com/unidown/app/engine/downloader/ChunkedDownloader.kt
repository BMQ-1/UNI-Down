package com.unidown.app.engine.downloader

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext
import okhttp3.ConnectionPool
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.RandomAccessFile
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong

class HttpStatusException(val code: Int, message: String = "HTTP $code") : IllegalStateException(message)
private class RangeIgnoredException : IllegalStateException("Server ignored Range header")

/**
 * Clean-room parallel HTTP Range downloader inspired by `kelvin_downloader.ParallelFileDownloaderImpl`.
 * Supports multi-slice concurrent downloads, Range 0-0 fallback probing, automatic sequential fallback,
 * and up to 5 retries per slice.
 */
class ChunkedDownloader(
    private val client: OkHttpClient = OkHttpClient.Builder()
        .dispatcher(okhttp3.Dispatcher().apply {
            maxRequests = 64
            maxRequestsPerHost = 16
        })
        .connectionPool(ConnectionPool(24, 5, TimeUnit.MINUTES))
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(45, TimeUnit.SECONDS)
        .followRedirects(true)
        .followSslRedirects(true)
        .build()
) {
    companion object {
        private const val DEFAULT_PARALLEL_CHUNKS = 6
        private const val MIN_CHUNK_SIZE = 524_288L // 512 KiB
        private const val MAX_RETRIES = 5
        private const val USER_AGENT =
            "Mozilla/5.0 (Linux; Android 15) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Mobile Safari/537.36"
    }

    suspend fun downloadFile(
        url: String,
        headers: Map<String, String>,
        destFile: File,
        isCancelled: () -> Boolean,
        parallelChunks: Int = DEFAULT_PARALLEL_CHUNKS,
        maxSpeedKbps: Int = 0,
        onProgress: suspend (downloaded: Long, total: Long, speedBps: Long, etaMs: Long) -> Unit
    ): Result<File> = withContext(Dispatchers.IO) {
        try {
            destFile.parentFile?.mkdirs()
            val probe = probeServer(url, headers)
            val totalLength = probe.first
            val supportsRanges = probe.second

            val stateFile = File("${destFile.absolutePath}.chunks")
            if (totalLength > 0 && destFile.exists() && destFile.length() == totalLength && !stateFile.exists()) {
                onProgress(totalLength, totalLength, 0L, 0L)
                return@withContext Result.success(destFile)
            }

            if (!supportsRanges || totalLength <= MIN_CHUNK_SIZE * 2) {
                downloadSequential(url, headers, destFile, totalLength, maxSpeedKbps, isCancelled, onProgress)
            } else {
                try {
                    downloadParallel(url, headers, destFile, totalLength, parallelChunks.coerceIn(2, 8), maxSpeedKbps, isCancelled, onProgress)
                } catch (_: RangeIgnoredException) {
                    File("${destFile.absolutePath}.chunks").delete()
                    destFile.delete()
                    downloadSequential(url, headers, destFile, totalLength, maxSpeedKbps, isCancelled, onProgress)
                }
            }
            if (isCancelled()) {
                Result.failure(InterruptedException("Cancelled"))
            } else {
                Result.success(destFile)
            }
        } catch (t: Throwable) {
            Result.failure(t)
        }
    }

    private fun probeServer(url: String, headers: Map<String, String>): Pair<Long, Boolean> {
        val headBuilder = Request.Builder()
            .url(url)
            .head()
            .header("User-Agent", USER_AGENT)
        headers.forEach { (k, v) -> headBuilder.header(k, v) }

        val headResult = runCatching {
            client.newCall(headBuilder.build()).execute().use { resp ->
                val len = resp.header("Content-Length")?.toLongOrNull() ?: -1L
                val acceptRanges = resp.header("Accept-Ranges")?.contains("bytes", ignoreCase = true) == true
                len to (acceptRanges && len > 0)
            }
        }.getOrNull()

        if (headResult != null && headResult.second) return headResult

        // Many video CDNs omit Accept-Ranges on HEAD; verify with a 1-byte Range GET.
        val rangeBuilder = Request.Builder()
            .url(url)
            .get()
            .header("User-Agent", USER_AGENT)
            .header("Range", "bytes=0-0")
        headers.forEach { (k, v) -> rangeBuilder.header(k, v) }

        return runCatching {
            client.newCall(rangeBuilder.build()).execute().use { resp ->
                if (resp.code == 206) {
                    val contentRange = resp.header("Content-Range").orEmpty()
                    val total = contentRange.substringAfterLast('/').toLongOrNull() ?: -1L
                    total to (total > 0)
                } else {
                    val len = resp.header("Content-Length")?.toLongOrNull() ?: (headResult?.first ?: -1L)
                    len to false
                }
            }
        }.getOrElse { headResult ?: (-1L to false) }
    }

    private suspend fun downloadSequential(
        url: String,
        headers: Map<String, String>,
        destFile: File,
        knownTotal: Long,
        maxSpeedKbps: Int,
        isCancelled: () -> Boolean,
        onProgress: suspend (Long, Long, Long, Long) -> Unit
    ) {
        val initialExisting = if (destFile.exists()) destFile.length() else 0L
        if (knownTotal > 0L) {
            val remainingNeeded = (knownTotal - initialExisting).coerceAtLeast(0L)
            val usable = destFile.parentFile?.usableSpace ?: Long.MAX_VALUE
            if (usable in 1L until (remainingNeeded + 1_048_576L)) {
                throw IllegalStateException("Not enough free storage space")
            }
        }

        var attempt = 0
        var lastError: Throwable? = null
        while (attempt < MAX_RETRIES && !isCancelled()) {
            try {
                val existingBytes = if (destFile.exists()) destFile.length() else 0L
                val reqBuilder = Request.Builder()
                    .url(url)
                    .header("User-Agent", USER_AGENT)
                headers.forEach { (k, v) -> reqBuilder.header(k, v) }
                if (existingBytes > 0 && knownTotal > existingBytes) {
                    reqBuilder.header("Range", "bytes=$existingBytes-")
                }

                client.newCall(reqBuilder.build()).execute().use { resp ->
                    if (!resp.isSuccessful) throw HttpStatusException(resp.code)
                    val body = resp.body ?: throw IllegalStateException("Empty body")
                    val isAppend = resp.code == 206 && existingBytes > 0
                    val total = if (knownTotal > 0) knownTotal else (body.contentLength().takeIf { it > 0 }?.plus(if (isAppend) existingBytes else 0L) ?: -1L)

                    RandomAccessFile(destFile, "rw").use { raf ->
                        if (isAppend) raf.seek(existingBytes) else raf.setLength(0L)
                        var downloaded = if (isAppend) existingBytes else 0L
                        val buffer = ByteArray(128 * 1024)
                        var lastReportTime = System.currentTimeMillis()
                        var lastReportBytes = downloaded
                        var windowStart = System.currentTimeMillis()
                        var windowBytes = 0L

                        body.byteStream().use { input ->
                            while (!isCancelled()) {
                                val read = input.read(buffer)
                                if (read == -1) break
                                raf.write(buffer, 0, read)
                                downloaded += read
                                if (maxSpeedKbps > 0) {
                                    windowBytes += read
                                    val maxBps = maxSpeedKbps * 1024L
                                    val elapsedMs = (System.currentTimeMillis() - windowStart).coerceAtLeast(1L)
                                    val expectedMs = (windowBytes * 1000L) / maxBps
                                    if (expectedMs > elapsedMs) {
                                        delay((expectedMs - elapsedMs).coerceAtMost(500L))
                                    }
                                    if (elapsedMs >= 1000L) {
                                        windowStart = System.currentTimeMillis()
                                        windowBytes = 0L
                                    }
                                }
                                val now = System.currentTimeMillis()
                                if (now - lastReportTime >= 400) {
                                    val dt = (now - lastReportTime).coerceAtLeast(1)
                                    val speed = ((downloaded - lastReportBytes) * 1000L) / dt
                                    val eta = if (total > downloaded && speed > 0) ((total - downloaded) * 1000L) / speed else -1L
                                    onProgress(downloaded, total, speed, eta)
                                    lastReportTime = now
                                    lastReportBytes = downloaded
                                }
                            }
                        }
                        onProgress(downloaded, total, 0L, 0L)
                    }
                }
                return
            } catch (t: Throwable) {
                if (t is HttpStatusException && t.code in setOf(400, 401, 403, 404, 410)) {
                    throw t
                }
                lastError = t
                attempt++
                delay(500L * attempt)
            }
        }
        if (!isCancelled() && lastError != null) throw lastError
    }

    private suspend fun downloadParallel(
        url: String,
        headers: Map<String, String>,
        destFile: File,
        totalBytes: Long,
        chunkCount: Int,
        maxSpeedKbps: Int,
        isCancelled: () -> Boolean,
        onProgress: suspend (Long, Long, Long, Long) -> Unit
    ) = coroutineScope {
        val stateFile = File("${destFile.absolutePath}.chunks")
        val savedOffsets = if (destFile.exists() && destFile.length() == totalBytes && stateFile.exists()) {
            runCatching {
                stateFile.readLines().mapNotNull { line ->
                    val parts = line.split(':')
                    if (parts.size == 3) Triple(parts[0].toLong(), parts[1].toLong(), parts[2].toLong()) else null
                }
            }.getOrNull()?.takeIf { it.isNotEmpty() }
        } else null

        val slices = savedOffsets ?: run {
            val usable = destFile.parentFile?.usableSpace ?: Long.MAX_VALUE
            if (usable in 1L until (totalBytes + 1_048_576L)) {
                throw IllegalStateException("Not enough free storage space")
            }
            RandomAccessFile(destFile, "rw").use { it.setLength(totalBytes) }
            val sliceSize = totalBytes / chunkCount
            (0 until chunkCount).map { idx ->
                val start = idx * sliceSize
                val end = if (idx == chunkCount - 1) totalBytes - 1 else (start + sliceSize - 1)
                Triple(start, start, end)
            }
        }

        val sliceOffsets = java.util.concurrent.atomic.AtomicLongArray(slices.size)
        var initialDone = 0L
        slices.forEachIndexed { idx, (start, offset, _) ->
            sliceOffsets.set(idx, offset)
            initialDone += (offset - start).coerceAtLeast(0L)
        }
        val totalDownloaded = AtomicLong(initialDone)
        val startTime = System.currentTimeMillis()

        val stateLock = Any()
        fun persistState() {
            synchronized(stateLock) {
                runCatching {
                    val lines = slices.indices.joinToString("\n") { i ->
                        "${slices[i].first}:${sliceOffsets.get(i)}:${slices[i].third}"
                    }
                    val tmp = File("${stateFile.absolutePath}.tmp")
                    tmp.writeText(lines)
                    if (!tmp.renameTo(stateFile)) {
                        stateFile.writeText(lines)
                        tmp.delete()
                    }
                }
            }
        }

        val reporter = async {
            var lastTime = startTime
            var lastBytes = initialDone
            while (isActive && !isCancelled()) {
                delay(400)
                val current = totalDownloaded.get()
                val now = System.currentTimeMillis()
                val dt = (now - lastTime).coerceAtLeast(1)
                val speed = ((current - lastBytes) * 1000L) / dt
                val eta = if (totalBytes > current && speed > 0) ((totalBytes - current) * 1000L) / speed else -1L
                onProgress(current, totalBytes, speed, eta)
                persistState()
                lastTime = now
                lastBytes = current
                if (current >= totalBytes) break
            }
        }

        val perSliceKbps = if (maxSpeedKbps > 0) (maxSpeedKbps / slices.size.coerceAtLeast(1)).coerceAtLeast(32) else 0
        val tasks = slices.mapIndexed { idx, (_, offset, end) ->
            async(Dispatchers.IO) {
                if (offset <= end) {
                    downloadSliceWithRetry(url, headers, destFile, offset, end, idx, sliceOffsets, totalDownloaded, perSliceKbps, isCancelled)
                }
            }
        }
        tasks.awaitAll()
        reporter.cancel()
        if (isCancelled()) {
            persistState()
        } else {
            stateFile.delete()
        }
        onProgress(totalDownloaded.get(), totalBytes, 0L, 0L)
    }

    private suspend fun downloadSliceWithRetry(
        url: String,
        headers: Map<String, String>,
        destFile: File,
        startByte: Long,
        endByte: Long,
        sliceIndex: Int,
        sliceOffsets: java.util.concurrent.atomic.AtomicLongArray,
        counter: AtomicLong,
        perSliceKbps: Int,
        isCancelled: () -> Boolean
    ) {
        var attempt = 0
        var offset = startByte
        var lastError: Throwable? = null
        while (attempt < MAX_RETRIES && !isCancelled()) {
            try {
                val reqBuilder = Request.Builder()
                    .url(url)
                    .header("User-Agent", USER_AGENT)
                    .header("Range", "bytes=$offset-$endByte")
                headers.forEach { (k, v) -> reqBuilder.header(k, v) }

                client.newCall(reqBuilder.build()).execute().use { resp ->
                    if (resp.code == 200) throw RangeIgnoredException()
                    if (resp.code != 206) throw HttpStatusException(resp.code)
                    val body = resp.body ?: throw IllegalStateException("Empty slice body")
                    RandomAccessFile(destFile, "rw").use { raf ->
                        raf.seek(offset)
                        val buffer = ByteArray(128 * 1024)
                        var winStart = System.currentTimeMillis()
                        var winBytes = 0L
                        body.byteStream().use { input ->
                            while (!isCancelled()) {
                                val read = input.read(buffer)
                                if (read == -1) break
                                raf.write(buffer, 0, read)
                                offset += read
                                sliceOffsets.set(sliceIndex, offset)
                                counter.addAndGet(read.toLong())
                                if (perSliceKbps > 0) {
                                    winBytes += read
                                    val maxBps = perSliceKbps * 1024L
                                    val elapsedMs = (System.currentTimeMillis() - winStart).coerceAtLeast(1L)
                                    val expectedMs = (winBytes * 1000L) / maxBps
                                    if (expectedMs > elapsedMs) {
                                        delay((expectedMs - elapsedMs).coerceAtMost(500L))
                                    }
                                    if (elapsedMs >= 1000L) {
                                        winStart = System.currentTimeMillis()
                                        winBytes = 0L
                                    }
                                }
                            }
                        }
                    }
                }
                return
            } catch (t: Throwable) {
                if (t is RangeIgnoredException) throw t
                if (t is HttpStatusException && t.code in setOf(400, 401, 403, 404, 410)) {
                    throw t
                }
                lastError = t
                attempt++
                delay(500L * attempt)
            }
        }
        if (!isCancelled() && lastError != null) throw lastError
    }
}
