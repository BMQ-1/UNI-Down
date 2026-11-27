package com.unidown.app.engine.ffmpeg

import com.arthenica.ffmpegkit.FFmpegKit
import com.arthenica.ffmpegkit.FFmpegSession
import com.arthenica.ffmpegkit.FFprobeKit
import com.arthenica.ffmpegkit.ReturnCode
import com.unidown.app.data.model.MediaMetadataInfo
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.asContextElement
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaTypeOrNull
import okhttp3.MultipartBody
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.asRequestBody
import java.io.File
import java.io.FileOutputStream
import java.util.UUID
import java.util.concurrent.TimeUnit

object FFmpegMuxer {

    /**
     * Exact command-template resolver mirroring `rhg.a()` from the original APK:
     * resolves `Name(<id>.<ext>)`, `Array(<start>:<end>,<sep>)`, and `@sp@`.
     */
    fun formatCommandTemplate(
        outputDir: File,
        template: String,
        inputFiles: List<String>
    ): Pair<String, String> {
        val nameMap = mutableMapOf<String, String>()
        var lastGeneratedOutput = ""
        var command = template

        val nameRegex = Regex("Name\\((.*?(\\..*?)?)\\)")
        for (match in nameRegex.findAll(template)) {
            val fullToken = match.groupValues[0]
            val id = match.groupValues[1]
            val ext = match.groupValues[2]
            if (!nameMap.containsKey(id)) {
                val outPath = File(outputDir, "${UUID.randomUUID()}$ext").absolutePath
                nameMap[id] = outPath
                lastGeneratedOutput = outPath
            }
            command = command.replace(fullToken, "\"${nameMap[id]}\"")
        }

        val arrayRegex = Regex("Array\\((\\d*)(?:(:)(\\d*))?(?:,(.*?))?\\)")
        for (match in arrayRegex.findAll(command)) {
            val startRaw = match.groupValues[1]
            val colon = match.groupValues[2]
            val endRaw = match.groupValues[3]
            val sepRaw = match.groupValues[4]

            var start = if (startRaw.isEmpty()) 0 else startRaw.toInt()
            var end = if (endRaw.isEmpty()) start else endRaw.toInt()
            if (colon.isNotEmpty()) {
                if (startRaw.isEmpty() && endRaw.isEmpty()) {
                    start = 0
                    end = inputFiles.size
                } else if (endRaw.isEmpty()) {
                    end = inputFiles.size
                }
            }
            val sep = sepRaw.ifEmpty { " " }
            if (inputFiles.isNotEmpty()) {
                if (start >= inputFiles.size) start = inputFiles.size - 1
                val subEnd = minOf(end + 1, inputFiles.size)
                val joined = inputFiles.subList(start, subEnd).joinToString(sep) { "\"$it\"" }
                command = command.replace(match.groupValues[0], joined)
            }
        }

        command = command.replace("@sp@", " ")
        return command to lastGeneratedOutput
    }

    private data class ProgressHook(val durationMs: Long, val onPercent: (Int) -> Unit)
    private val progressHookLocal = ThreadLocal<ProgressHook?>()

    suspend fun runCommand(
        command: String,
        isCancelled: (() -> Boolean)? = null
    ): Result<Unit> = withContext(Dispatchers.IO) {
        val hook = progressHookLocal.get()
        val deferred = CompletableDeferred<FFmpegSession>()
        val session = FFmpegKit.executeAsync(
            command,
            { completedSession -> deferred.complete(completedSession) },
            null,
            { stats ->
                if (hook != null && hook.durationMs > 0L && stats.time > 0) {
                    val pct = ((stats.time * 100L) / hook.durationMs).toInt().coerceIn(0, 99)
                    hook.onPercent(pct)
                }
            }
        )
        val cancelWatcher = if (isCancelled != null) {
            launch {
                while (!deferred.isCompleted) {
                    if (isCancelled()) {
                        FFmpegKit.cancel(session.sessionId)
                        break
                    }
                    delay(200)
                }
            }
        } else null

        val completed = deferred.await()
        cancelWatcher?.cancel()
        if (isCancelled?.invoke() == true) {
            Result.failure(InterruptedException("Cancelled"))
        } else if (ReturnCode.isSuccess(completed.returnCode)) {
            Result.success(Unit)
        } else {
            val detail = extractFfmpegError(completed.output) ?: completed.failStackTrace ?: "FFmpeg failed"
            Result.failure(IllegalStateException(detail))
        }
    }

    private fun extractFfmpegError(output: String?): String? {
        if (output.isNullOrBlank()) return null
        val meaningful = output.lines()
            .map { it.trim() }
            .filter { line ->
                line.isNotBlank() &&
                    !line.startsWith("ffmpeg version", ignoreCase = true) &&
                    !line.startsWith("built with", ignoreCase = true) &&
                    !line.startsWith("configuration:", ignoreCase = true) &&
                    !line.startsWith("lib", ignoreCase = true) &&
                    !line.startsWith("Copyright", ignoreCase = true)
            }
        return meaningful.takeLast(4).joinToString(" | ").takeIf { it.isNotBlank() }
    }

    internal fun safeArg(raw: String): String =
        raw.replace("\r", "").replace("\n", "").replace("\"", "")

    suspend fun mergeVideoAndAudio(
        videoPath: String,
        audioPath: String,
        outputPath: String,
        isCancelled: (() -> Boolean)? = null
    ): Result<File> = withContext(Dispatchers.IO) {
        val outFile = File(outputPath)
        outFile.parentFile?.mkdirs()
        val videoExt = File(videoPath).extension.lowercase()
        val audioExt = File(audioPath).extension.lowercase()

        // WebM (VP9/AV1/Opus) streams cannot always be stream-copied into MP4 with faststart;
        // try fast MP4 remux when compatible, and fall back to Matroska (.mkv) stream-copy if needed.
        val isWebmInput = videoExt == "webm" || audioExt == "webm"
        if (!isWebmInput) {
            val audioCodec = if (audioExt in setOf("m4a", "aac", "mp4")) "copy" else "aac"
            val cmd = "-y -i \"${safeArg(videoPath)}\" -i \"${safeArg(audioPath)}\" -c:v copy -c:a $audioCodec -movflags +faststart -shortest \"${safeArg(outputPath)}\""
            val first = runCommand(cmd, isCancelled)
            if (first.isSuccess) return@withContext Result.success(outFile)
            if (isCancelled?.invoke() == true) return@withContext Result.failure(InterruptedException("Cancelled"))

            // Retry without faststart/copy constraints
            val retryCmd = "-y -i \"${safeArg(videoPath)}\" -i \"${safeArg(audioPath)}\" -c:v copy -c:a aac -shortest \"${safeArg(outputPath)}\""
            val second = runCommand(retryCmd, isCancelled)
            if (second.isSuccess) return@withContext Result.success(outFile)
            if (isCancelled?.invoke() == true) return@withContext Result.failure(InterruptedException("Cancelled"))
        }

        val mkvFile = File(outFile.parentFile, "${outFile.nameWithoutExtension}.mkv")
        val mkvCmd = "-y -i \"${safeArg(videoPath)}\" -i \"${safeArg(audioPath)}\" -c copy -shortest \"${safeArg(mkvFile.absolutePath)}\""
        runCommand(mkvCmd, isCancelled).map { mkvFile }
    }

    suspend fun downloadHlsToMp4(
        m3u8Url: String,
        headers: Map<String, String>,
        outputPath: String,
        isCancelled: (() -> Boolean)? = null
    ): Result<File> = withContext(Dispatchers.IO) {
        val outFile = File(outputPath)
        outFile.parentFile?.mkdirs()
        val headerString = if (headers.isNotEmpty()) {
            val joined = headers.entries.joinToString("\r\n") { (k, v) ->
                val sk = k.replace("\r", "").replace("\n", "").replace(":", "").replace("\"", "")
                val sv = v.replace("\r", "").replace("\n", "").replace("\"", "")
                "$sk: $sv"
            } + "\r\n"
            "-headers \"$joined\" "
        } else ""
        val cmd = "-y -reconnect 1 -reconnect_streamed 1 -reconnect_delay_max 2 ${headerString}-i \"${safeArg(m3u8Url)}\" -c copy -bsf:a aac_adtstoasc -movflags +faststart \"${safeArg(outputPath)}\""
        runCommand(cmd, isCancelled).map { outFile }
    }

    suspend fun trimMedia(
        inputPath: String,
        outputPath: String,
        startSec: Double,
        endSec: Double,
        isCancelled: (() -> Boolean)? = null
    ): Result<File> = withContext(Dispatchers.IO) {
        val out = File(outputPath)
        out.parentFile?.mkdirs()
        val duration = (endSec - startSec).coerceAtLeast(0.5)
        val cmd = "-y -ss $startSec -i \"${safeArg(inputPath)}\" -t $duration -c copy \"${safeArg(outputPath)}\""
        val res = runCommand(cmd, isCancelled)
        if (res.isSuccess) Result.success(out)
        else if (isCancelled?.invoke() == true) Result.failure(InterruptedException("Cancelled"))
        else {
            val reencodeCmd = "-y -ss $startSec -i \"${safeArg(inputPath)}\" -t $duration \"${safeArg(outputPath)}\""
            runCommand(reencodeCmd, isCancelled).map { out }
        }
    }

    /**
     * Cuts out unwanted segments (e.g., SponsorBlock) by keeping [keepRanges] and concatenating them.
     */
    suspend fun keepOnlyRanges(
        inputPath: String,
        outputPath: String,
        keepRanges: List<Pair<Double, Double>>,
        tempDir: File,
        isCancelled: (() -> Boolean)? = null
    ): Result<File> = withContext(Dispatchers.IO) {
        if (keepRanges.isEmpty()) return@withContext Result.failure(IllegalArgumentException("No keep ranges"))
        tempDir.mkdirs()
        val out = File(outputPath)
        out.parentFile?.mkdirs()
        val ext = File(inputPath).extension.ifBlank { "mp4" }
        val partFiles = mutableListOf<File>()
        try {
            keepRanges.forEachIndexed { idx, (s, e) ->
                if (isCancelled?.invoke() == true) return@withContext Result.failure(InterruptedException("Cancelled"))
                val part = File(tempDir, "keep_${idx}.$ext")
                val res = trimMedia(inputPath, part.absolutePath, s, e, isCancelled)
                if (res.isSuccess && part.exists() && part.length() > 0L) {
                    partFiles.add(part)
                }
            }
            if (isCancelled?.invoke() == true) return@withContext Result.failure(InterruptedException("Cancelled"))
            if (partFiles.isEmpty()) return@withContext Result.failure(IllegalStateException("Failed to slice segments"))
            val listFile = File(tempDir, "concat.txt")
            listFile.writeText(partFiles.joinToString("\n") { "file '${safeArg(it.absolutePath)}'" })
            val cmd = "-y -f concat -safe 0 -i \"${safeArg(listFile.absolutePath)}\" -c copy \"${safeArg(outputPath)}\""
            runCommand(cmd, isCancelled).map { out }
        } finally {
            tempDir.deleteRecursively()
        }
    }

    /**
     * Converts audio to 320 kbps MP3 (or tags M4A/MP3) with embedded title, artist, and optional JPEG/PNG cover art.
     */
    suspend fun convertAndTagAudio(
        inputPath: String,
        outputPath: String,
        title: String,
        artist: String?,
        coverArtPath: String? = null,
        transcodeToMp3: Boolean = true,
        isCancelled: (() -> Boolean)? = null
    ): Result<File> = withContext(Dispatchers.IO) {
        val out = File(outputPath)
        out.parentFile?.mkdirs()
        val safeTitle = safeArg(title)
        val safeArtist = safeArg(artist.orEmpty())
        val hasCover = !coverArtPath.isNullOrBlank() && File(coverArtPath).let { it.exists() && it.length() > 0L }
        val metaFlags = buildString {
            if (safeTitle.isNotBlank()) append("-metadata title=\"$safeTitle\" ")
            if (safeArtist.isNotBlank()) append("-metadata artist=\"$safeArtist\" ")
        }
        val cmd = if (transcodeToMp3) {
            if (hasCover) {
                "-y -i \"${safeArg(inputPath)}\" -i \"${safeArg(coverArtPath.orEmpty())}\" -map 0:a:0 -map 1:v:0 -c:a libmp3lame -b:a 320k -c:v mjpeg -id3v2_version 3 -metadata:s:v title=\"Album cover\" -metadata:s:v comment=\"Cover (front)\" $metaFlags\"${safeArg(outputPath)}\""
            } else {
                "-y -i \"${safeArg(inputPath)}\" -vn -c:a libmp3lame -b:a 320k -id3v2_version 3 $metaFlags\"${safeArg(outputPath)}\""
            }
        } else {
            if (hasCover) {
                "-y -i \"${safeArg(inputPath)}\" -i \"${safeArg(coverArtPath.orEmpty())}\" -map 0:a:0 -map 1:v:0 -c:a copy -c:v mjpeg -disposition:v attached_pic $metaFlags\"${safeArg(outputPath)}\""
            } else {
                "-y -i \"${safeArg(inputPath)}\" -vn -c:a copy $metaFlags\"${safeArg(outputPath)}\""
            }
        }
        val res = runCommand(cmd, isCancelled)
        if (res.isSuccess) Result.success(out)
        else if (isCancelled?.invoke() == true) Result.failure(InterruptedException("Cancelled"))
        else if (hasCover) {
            // Fallback without cover art if cover codec fails
            val fallback = if (transcodeToMp3) {
                "-y -i \"${safeArg(inputPath)}\" -vn -c:a libmp3lame -b:a 320k -id3v2_version 3 $metaFlags\"${safeArg(outputPath)}\""
            } else {
                "-y -i \"${safeArg(inputPath)}\" -vn -c:a copy $metaFlags\"${safeArg(outputPath)}\""
            }
            runCommand(fallback, isCancelled).map { out }
        } else res.map { out }
    }

    suspend fun rotateVideo(
        inputPath: String,
        outputPath: String,
        degrees: Int
    ): Result<File> = withContext(Dispatchers.IO) {
        val filter = when (degrees % 360) {
            90 -> "transpose=1"
            180 -> "transpose=1,transpose=1"
            270 -> "transpose=2"
            else -> return@withContext Result.failure(IllegalArgumentException("Unsupported angle $degrees"))
        }
        val cmd = "-y -i \"${safeArg(inputPath)}\" -vf \"$filter\" -c:a copy \"${safeArg(outputPath)}\""
        runCommand(cmd).map { File(outputPath) }
    }

    suspend fun cropVideo(
        inputPath: String,
        outputPath: String,
        cropFilter: String // e.g. "crop=iw:ih*9/16" or "crop=min(iw\\,ih):min(iw\\,ih)"
    ): Result<File> = withContext(Dispatchers.IO) {
        val cmd = "-y -i \"${safeArg(inputPath)}\" -vf \"${safeArg(cropFilter)}\" -c:a copy \"${safeArg(outputPath)}\""
        runCommand(cmd).map { File(outputPath) }
    }

    suspend fun muteVideo(inputPath: String, outputPath: String): Result<File> =
        withContext(Dispatchers.IO) {
            val cmd = "-y -i \"${safeArg(inputPath)}\" -c:v copy -an \"${safeArg(outputPath)}\""
            runCommand(cmd).map { File(outputPath) }
        }

    suspend fun extractAudioMp3(inputPath: String, outputPath: String): Result<File> =
        withContext(Dispatchers.IO) {
            val cmd = "-y -i \"${safeArg(inputPath)}\" -vn -acodec libmp3lame -q:a 2 \"${safeArg(outputPath)}\""
            runCommand(cmd).map { File(outputPath) }
        }

    /**
     * On-device vocal isolation ("Remove Music"): preserves center-panned speech/vocals
     * with bandpass & light noise reduction while copying video stream untouched when present.
     */
    suspend fun removeMusicKeepVocals(inputPath: String, outputPath: String, isVideo: Boolean): Result<File> =
        withContext(Dispatchers.IO) {
            val af = "pan=mono|c0=0.5*FL+0.5*FR,highpass=f=180,lowpass=f=4200,afftdn=nf=-20"
            val vFlag = if (isVideo) "-c:v copy " else "-vn "
            val cmd = "-y -i \"${safeArg(inputPath)}\" -af \"$af\" ${vFlag}\"${safeArg(outputPath)}\""
            runCommand(cmd).map { File(outputPath) }
        }

    /**
     * On-device center-channel cancellation ("Remove Vocals"): subtracts center vocals to leave
     * stereo instrumental/music untouched.
     */
    suspend fun removeVocalsKeepMusic(inputPath: String, outputPath: String, isVideo: Boolean): Result<File> =
        withContext(Dispatchers.IO) {
            val af = "pan=stereo|c0=c0-c1|c1=c1-c0"
            val vFlag = if (isVideo) "-c:v copy " else "-vn "
            val cmd = "-y -i \"${safeArg(inputPath)}\" -af \"$af\" ${vFlag}\"${safeArg(outputPath)}\""
            runCommand(cmd).map { File(outputPath) }
        }

    /**
     * Adds an .srt or .vtt subtitle file to any local video:
     * - burnIn = false: instant lossless soft subtitle muxing (mov_text in MP4 / srt in MKV)
     * - burnIn = true: hard-burns subtitles onto video frames so any player shows them
     */
    suspend fun addSubtitlesToVideo(
        videoPath: String,
        subtitlePath: String,
        outputPath: String,
        burnIn: Boolean,
        isCancelled: (() -> Boolean)? = null
    ): Result<File> = withContext(Dispatchers.IO) {
        val out = File(outputPath)
        out.parentFile?.mkdirs()
        if (burnIn) {
            val escSub = safeArg(subtitlePath).replace("\\", "/").replace(":", "\\:")
            val cmd = "-y -i \"${safeArg(videoPath)}\" -vf \"subtitles='$escSub'\" -preset veryfast -crf 22 -c:a copy -movflags +faststart \"${safeArg(outputPath)}\""
            runCommand(cmd, isCancelled).map { out }
        } else {
            val cmd = "-y -i \"${safeArg(videoPath)}\" -i \"${safeArg(subtitlePath)}\" -c:v copy -c:a copy -c:s mov_text -movflags +faststart \"${safeArg(outputPath)}\""
            val mp4Res = runCommand(cmd, isCancelled)
            if (mp4Res.isSuccess) return@withContext Result.success(out)
            if (isCancelled?.invoke() == true) return@withContext Result.failure(InterruptedException("Cancelled"))
            val mkvFile = File(out.parentFile, "${out.nameWithoutExtension}.mkv")
            val mkvCmd = "-y -i \"${safeArg(videoPath)}\" -i \"${safeArg(subtitlePath)}\" -c copy \"${safeArg(mkvFile.absolutePath)}\""
            runCommand(mkvCmd, isCancelled).map { mkvFile }
        }
    }

    /**
     * Optional user-configured remote Spleeter AI separation fallback:
     * sends audio to [endpointUrl] when configured and falls back cleanly on error.
     */
    suspend fun separateWithCustomSpleeter(
        inputFile: File,
        outputFile: File,
        endpointUrl: String,
        keepVocals: Boolean
    ): Result<File> = withContext(Dispatchers.IO) {
        runCatching {
            val client = OkHttpClient.Builder()
                .connectTimeout(30, TimeUnit.SECONDS)
                .readTimeout(180, TimeUnit.SECONDS)
                .build()
            val body = MultipartBody.Builder()
                .setType(MultipartBody.FORM)
                .addFormDataPart("mode", if (keepVocals) "vocals" else "accompaniment")
                .addFormDataPart("file", inputFile.name, inputFile.asRequestBody("application/octet-stream".toMediaTypeOrNull()))
                .build()
            val req = Request.Builder().url(endpointUrl).post(body).build()
            client.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) throw IllegalStateException("Spleeter endpoint HTTP ${resp.code}")
                val respBody = resp.body ?: throw IllegalStateException("Empty Spleeter response")
                outputFile.parentFile?.mkdirs()
                FileOutputStream(outputFile).use { out -> respBody.byteStream().use { it.copyTo(out) } }
                outputFile
            }
        }
    }

    suspend fun <T> withLiveFfmpegProgress(
        durationSec: Double?,
        onPercent: (Int) -> Unit,
        block: suspend () -> T
    ): T {
        val durMs = ((durationSec ?: 0.0) * 1000.0).toLong()
        return withContext(progressHookLocal.asContextElement(ProgressHook(durMs, onPercent))) {
            block()
        }
    }

    internal fun buildAtempoChain(speed: Float): String {
        val parts = mutableListOf<String>()
        var rem = speed.coerceIn(0.25f, 8.0f)
        while (rem > 2.0f) {
            parts.add("atempo=2.0")
            rem /= 2.0f
        }
        while (rem < 0.5f) {
            parts.add("atempo=0.5")
            rem /= 0.5f
        }
        parts.add(String.format(java.util.Locale.US, "atempo=%.4f", rem))
        return parts.joinToString(",")
    }

    suspend fun changeVideoSpeed(inputPath: String, outputPath: String, speed: Float): Result<File> =
        withContext(Dispatchers.IO) {
            val safeSpeed = speed.coerceIn(0.25f, 8.0f)
            val pts = 1.0f / safeSpeed
            val meta = probeMedia(File(inputPath))
            val hasAudio = !meta.audioCodec.isNullOrBlank()
            val cmd = if (hasAudio) {
                val atempoChain = buildAtempoChain(safeSpeed)
                "-y -i \"${safeArg(inputPath)}\" -filter_complex \"[0:v]setpts=$pts*PTS[v];[0:a]$atempoChain[a]\" -map \"[v]\" -map \"[a]\" \"${safeArg(outputPath)}\""
            } else {
                "-y -i \"${safeArg(inputPath)}\" -vf \"setpts=$pts*PTS\" -an \"${safeArg(outputPath)}\""
            }
            runCommand(cmd).map { File(outputPath) }
        }

    suspend fun convertVideoToGif(
        inputPath: String,
        outputPath: String,
        startSec: Double,
        durationSec: Double,
        fps: Int = 12,
        width: Int = 480
    ): Result<File> = withContext(Dispatchers.IO) {
        val cmd = "-y -ss $startSec -t $durationSec -i \"${safeArg(inputPath)}\" -vf \"fps=$fps,scale=$width:-1:flags=lanczos\" \"${safeArg(outputPath)}\""
        runCommand(cmd).map { File(outputPath) }
    }

    suspend fun probeMedia(file: File): MediaMetadataInfo = withContext(Dispatchers.IO) {
        val session = FFprobeKit.getMediaInformation(file.absolutePath)
        val info = session.mediaInformation
        var vCodec: String? = null
        var resolution: String? = null
        var aCodec: String? = null
        var sampleRate: String? = null
        var channels: Int? = null

        info?.streams?.forEach { s ->
            when (s.type) {
                "video" -> if (vCodec == null) {
                    vCodec = s.codec
                    if (s.width != null && s.height != null) {
                        resolution = "${s.width}x${s.height}"
                    }
                }
                "audio" -> if (aCodec == null) {
                    aCodec = s.codec
                    sampleRate = s.sampleRate
                    channels = s.allProperties?.optInt("channels")?.takeIf { it > 0 }
                }
            }
        }

        MediaMetadataInfo(
            fileName = file.name,
            path = file.absolutePath,
            sizeBytes = file.length(),
            formatName = info?.format,
            durationSec = info?.duration?.toDoubleOrNull(),
            bitRate = info?.bitrate?.toLongOrNull(),
            videoCodec = vCodec,
            resolution = resolution,
            audioCodec = aCodec,
            sampleRate = sampleRate,
            channels = channels
        )
    }
}
