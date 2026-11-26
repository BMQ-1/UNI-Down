package com.unidown.app.engine.downloader

import com.unidown.app.engine.ffmpeg.FFmpegMuxer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import okhttp3.ConnectionPool
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.FileOutputStream
import java.net.URI
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong

/**
 * Parallel HLS (.m3u8) segment downloader with pause/resume persistence.
 * Downloads .ts/.m4s segments concurrently into [tempDir], skipping already-completed
 * segments on resume, then concatenates & remuxes locally with FFmpeg.
 * Falls back to [FFmpegMuxer.downloadHlsToMp4] for encrypted (#EXT-X-KEY) playlists.
 */
class HlsParallelDownloader(
    private val client: OkHttpClient = OkHttpClient.Builder()
        .connectionPool(ConnectionPool(16, 5, TimeUnit.MINUTES))
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(45, TimeUnit.SECONDS)
        .followRedirects(true)
        .followSslRedirects(true)
        .build()
) {
    companion object {
        private const val USER_AGENT =
            "Mozilla/5.0 (Linux; Android 15) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Mobile Safari/537.36"
    }

    suspend fun downloadHls(
        m3u8Url: String,
        headers: Map<String, String>,
        tempDir: File,
        outputMp4: File,
        concurrency: Int,
        isCancelled: () -> Boolean,
        onProgress: suspend (downloadedBytes: Long, estimatedTotalBytes: Long, speedBps: Long, etaMs: Long) -> Unit,
        onMerging: suspend () -> Unit
    ): Result<File> = withContext(Dispatchers.IO) {
        try {
            tempDir.mkdirs()
            val resolved = resolveMediaPlaylist(m3u8Url, headers)
                ?: return@withContext fallbackToFfmpeg(m3u8Url, headers, outputMp4, onMerging)

            if (resolved.isEncrypted || resolved.segments.isEmpty()) {
                return@withContext fallbackToFfmpeg(m3u8Url, headers, outputMp4, onMerging)
            }

            val totalSegments = resolved.segments.size
            val completedCount = AtomicInteger(0)
            val downloadedBytes = AtomicLong(0L)
            val lastProgressMs = AtomicLong(0L)
            val startTime = System.currentTimeMillis()
            val semaphore = Semaphore(concurrency.coerceIn(2, 8))

            // Account for already-downloaded segments on resume
            val segmentFiles = resolved.segments.mapIndexed { idx, _ ->
                val ext = if (resolved.initUrl != null) "m4s" else "ts"
                File(tempDir, "seg_${idx.toString().padStart(5, '0')}.$ext")
            }
            segmentFiles.forEach { f ->
                if (f.exists() && f.length() > 0L) {
                    completedCount.incrementAndGet()
                    downloadedBytes.addAndGet(f.length())
                }
            }

            val initFile = resolved.initUrl?.let { initUri ->
                val f = File(tempDir, "init.mp4")
                if (!f.exists() || f.length() == 0L) {
                    downloadSingleSegment(initUri, headers, f, isCancelled)
                }
                f
            }

            coroutineScope {
                resolved.segments.mapIndexed { idx, segUrl ->
                    async(Dispatchers.IO) {
                        semaphore.withPermit {
                            if (isCancelled()) throw InterruptedException("Cancelled")
                            val target = segmentFiles[idx]
                            if (!target.exists() || target.length() == 0L) {
                                val bytes = downloadSegmentWithRetry(segUrl, headers, target, isCancelled)
                                val totalDown = downloadedBytes.addAndGet(bytes)
                                val done = completedCount.incrementAndGet()
                                val now = System.currentTimeMillis()
                                val prev = lastProgressMs.get()
                                if (done == totalSegments || (now - prev >= 400L && lastProgressMs.compareAndSet(prev, now))) {
                                    val elapsed = (now - startTime).coerceAtLeast(1L)
                                    val speed = (totalDown * 1000L) / elapsed
                                    val avgSegSize = (totalDown / done.coerceAtLeast(1)).coerceAtLeast(1L)
                                    val estTotal = avgSegSize * totalSegments
                                    val eta = if (speed > 0 && estTotal > totalDown) ((estTotal - totalDown) * 1000L) / speed else -1L
                                    onProgress(totalDown, estTotal, speed, eta)
                                }
                            }
                        }
                    }
                }.awaitAll()
            }

            if (isCancelled()) {
                return@withContext Result.failure(InterruptedException("Cancelled"))
            }

            onMerging()
            outputMp4.parentFile?.mkdirs()

            val combinedBytes = (initFile?.length() ?: 0L) + segmentFiles.sumOf { if (it.exists()) it.length() else 0L }
            val usable = outputMp4.parentFile?.usableSpace ?: Long.MAX_VALUE
            if (usable in 1L until (combinedBytes + 1_048_576L)) {
                throw IllegalStateException("Not enough free storage space to merge HLS stream")
            }

            if (initFile != null && initFile.exists()) {
                // fMP4: binary concat init + segments into temp.mp4 (deleting segments as we go) then faststart remux
                val rawMp4 = File(tempDir, "combined.mp4")
                FileOutputStream(rawMp4).use { out ->
                    initFile.inputStream().use { it.copyTo(out) }
                    initFile.delete()
                    segmentFiles.forEach { seg ->
                        if (seg.exists()) {
                            seg.inputStream().use { it.copyTo(out) }
                            seg.delete()
                        }
                    }
                }
                val cmd = "-y -i \"${rawMp4.absolutePath}\" -c copy -movflags +faststart \"${outputMp4.absolutePath}\""
                FFmpegMuxer.runCommand(cmd, isCancelled = isCancelled).getOrThrow()
                rawMp4.delete()
            } else {
                // MPEG-TS: binary concat all .ts segments (deleting segments as we go) then remux to clean MP4
                val combinedTs = File(tempDir, "combined.ts")
                FileOutputStream(combinedTs).use { out ->
                    segmentFiles.forEach { seg ->
                        if (seg.exists()) {
                            seg.inputStream().use { it.copyTo(out) }
                            seg.delete()
                        }
                    }
                }
                val cmd = "-y -i \"${combinedTs.absolutePath}\" -c copy -bsf:a aac_adtstoasc -movflags +faststart \"${outputMp4.absolutePath}\""
                FFmpegMuxer.runCommand(cmd, isCancelled = isCancelled).getOrThrow()
                combinedTs.delete()
            }

            tempDir.deleteRecursively()
            Result.success(outputMp4)
        } catch (t: Throwable) {
            Result.failure(t)
        }
    }

    private suspend fun fallbackToFfmpeg(
        m3u8Url: String,
        headers: Map<String, String>,
        outputMp4: File,
        onMerging: suspend () -> Unit
    ): Result<File> {
        onMerging()
        return FFmpegMuxer.downloadHlsToMp4(m3u8Url, headers, outputMp4.absolutePath)
    }

    private data class ResolvedHls(
        val segments: List<String>,
        val initUrl: String?,
        val isEncrypted: Boolean
    )

    private fun resolveMediaPlaylist(url: String, headers: Map<String, String>, depth: Int = 0): ResolvedHls? {
        if (depth > 3) return null
        val text = fetchText(url, headers) ?: return null
        val lines = text.lines().map { it.trim() }.filter { it.isNotEmpty() }

        // If master playlist, pick highest-bandwidth variant
        if (lines.any { it.startsWith("#EXT-X-STREAM-INF", ignoreCase = true) }) {
            var bestBw = -1L
            var bestUrl: String? = null
            for (i in lines.indices) {
                if (lines[i].startsWith("#EXT-X-STREAM-INF", ignoreCase = true)) {
                    val bw = Regex("BANDWIDTH=(\\d+)").find(lines[i])?.groupValues?.get(1)?.toLongOrNull() ?: 0L
                    val nextLine = lines.drop(i + 1).firstOrNull { !it.startsWith("#") }
                    if (nextLine != null && bw >= bestBw) {
                        bestBw = bw
                        bestUrl = resolveUri(url, nextLine)
                    }
                }
            }
            return bestUrl?.let { resolveMediaPlaylist(it, headers, depth + 1) }
        }

        val isEncrypted = lines.any {
            it.startsWith("#EXT-X-KEY", ignoreCase = true) && !it.contains("METHOD=NONE", ignoreCase = true)
        }
        val hasByteRange = lines.any { it.startsWith("#EXT-X-BYTERANGE", ignoreCase = true) }
        val isVodComplete = lines.any { it.startsWith("#EXT-X-ENDLIST", ignoreCase = true) }
        if (hasByteRange || !isVodComplete) {
            return ResolvedHls(segments = emptyList(), initUrl = null, isEncrypted = true)
        }
        var initUrl: String? = null
        val segments = mutableListOf<String>()
        for (line in lines) {
            if (line.startsWith("#EXT-X-MAP:", ignoreCase = true)) {
                val uri = Regex("URI=\"([^\"]+)\"").find(line)?.groupValues?.get(1)
                if (uri != null) initUrl = resolveUri(url, uri)
            } else if (!line.startsWith("#")) {
                segments.add(resolveUri(url, line))
            }
        }
        return ResolvedHls(segments = segments, initUrl = initUrl, isEncrypted = isEncrypted)
    }

    private fun fetchText(url: String, headers: Map<String, String>): String? {
        val req = Request.Builder().url(url).header("User-Agent", USER_AGENT).apply {
            headers.forEach { (k, v) -> header(k, v) }
        }.build()
        return runCatching {
            client.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) null else resp.body?.string()
            }
        }.getOrNull()
    }

    private suspend fun downloadSegmentWithRetry(
        url: String,
        headers: Map<String, String>,
        dest: File,
        isCancelled: () -> Boolean,
        maxRetries: Int = 3
    ): Long {
        var attempt = 0
        var lastErr: Throwable? = null
        while (attempt < maxRetries && !isCancelled()) {
            try {
                return downloadSingleSegment(url, headers, dest, isCancelled)
            } catch (t: Throwable) {
                if (t is InterruptedException || isCancelled()) throw t
                lastErr = t
                attempt++
                if (attempt < maxRetries) kotlinx.coroutines.delay(400L * attempt)
            }
        }
        throw (lastErr ?: InterruptedException("Cancelled"))
    }

    private fun downloadSingleSegment(
        url: String,
        headers: Map<String, String>,
        dest: File,
        isCancelled: () -> Boolean
    ): Long {
        val tmp = File(dest.parentFile, "${dest.name}.part")
        val req = Request.Builder().url(url).header("User-Agent", USER_AGENT).apply {
            headers.forEach { (k, v) -> header(k, v) }
        }.build()
        var total = 0L
        client.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) throw IllegalStateException("HLS segment HTTP ${resp.code}")
            val body = resp.body ?: throw IllegalStateException("Empty HLS segment")
            FileOutputStream(tmp).use { out ->
                val buf = ByteArray(64 * 1024)
                body.byteStream().use { input ->
                    while (!isCancelled()) {
                        val r = input.read(buf)
                        if (r == -1) break
                        out.write(buf, 0, r)
                        total += r
                    }
                }
            }
        }
        if (isCancelled()) {
            tmp.delete()
            throw InterruptedException("Cancelled")
        }
        if (!tmp.renameTo(dest)) {
            tmp.copyTo(dest, overwrite = true)
            tmp.delete()
        }
        return total
    }

    private fun resolveUri(baseUrl: String, ref: String): String {
        return runCatching { URI(baseUrl).resolve(ref).toString() }.getOrDefault(ref)
    }
}
