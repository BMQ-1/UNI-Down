package com.unidown.app.engine.downloader

import android.content.Context
import android.os.Environment
import com.google.gson.Gson
import com.google.gson.reflect.TypeToken
import com.unidown.app.UniDownApp
import com.unidown.app.data.db.DownloadEntity
import com.unidown.app.data.db.DownloadStatus
import com.unidown.app.data.model.MediaUrl
import com.unidown.app.engine.extractor.MediaExtractorEngine
import com.unidown.app.engine.extractor.SponsorBlockHelper
import com.unidown.app.engine.extractor.YtDlpManager
import com.unidown.app.engine.ffmpeg.FFmpegMuxer
import com.unidown.app.engine.files.FileManagerRepository
import com.unidown.app.engine.files.PublicMediaExporter
import com.unidown.app.engine.security.SecurityPrivacyHelper
import com.unidown.app.engine.security.SiteCookieStore
import com.unidown.app.engine.security.VaultCryptoHelper
import com.yausername.youtubedl_android.YoutubeDL
import com.yausername.youtubedl_android.YoutubeDLRequest
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.runBlocking
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicLongArray

/**
 * Shared download execution pipeline used by both [DownloadService] and [WifiResumeWorker].
 * Supports parallel chunked HTTP, parallel HLS (.m3u8), multi-stream FFmpeg remuxing,
 * time-range clipping, 320 kbps MP3 + cover art tagging, subtitles, and Direct-to-Vault encryption.
 */
class DownloadTaskRunner(
    private val context: Context,
    private val downloader: ChunkedDownloader = ChunkedDownloader(),
    private val hlsDownloader: HlsParallelDownloader = HlsParallelDownloader(),
    private val gson: Gson = Gson()
) {
    private val refreshedOnceIds = ConcurrentHashMap.newKeySet<Long>()
    private val ytDlpFallbackTriedIds = ConcurrentHashMap.newKeySet<Long>()

    suspend fun runTask(
        id: Long,
        isCancelled: () -> Boolean,
        isExplicitCancel: () -> Boolean = { false },
        onStatusUpdate: suspend (title: String, progress: Int) -> Unit
    ) {
        val dao = UniDownApp.instance.database.downloadDao()
        val entity = dao.getById(id) ?: return
        val prefs = UniDownApp.instance.prefs

        try {
            dao.updateStatus(id, DownloadStatus.DOWNLOADING)
            val parallelCount = prefs.parallelConnections.value
            val urls: List<MediaUrl> = gson.fromJson(
                entity.urlsJson,
                object : TypeToken<List<MediaUrl>>() {}.type
            )
            val commands: List<String>? = entity.commandsJson?.let {
                gson.fromJson(it, object : TypeToken<List<String>>() {}.type)
            }

            val targetDir = File(entity.targetDir).apply { mkdirs() }
            val savedOut = File(entity.outputFilePath)
            val finalFile = if (savedOut.parentFile?.absolutePath == targetDir.absolutePath && savedOut.exists() && savedOut.length() > 0L) {
                savedOut
            } else {
                DownloadService.uniqueFile(targetDir, DownloadService.sanitizeFileName("${entity.fileName}.${entity.extension}")).also {
                    if (it.absolutePath != entity.outputFilePath) {
                        dao.update(entity.copy(outputFilePath = it.absolutePath))
                    }
                }
            }

            if (urls.size == 1 && (urls[0].url.contains(".m3u8", ignoreCase = true) || entity.extension.equals("m3u8", true))) {
                val hlsTempDir = File(context.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS), "tmp_hls_${entity.groupId}").apply { mkdirs() }
                val mp4File = if (finalFile.extension.equals("mp4", true)) finalFile else DownloadService.uniqueFile(targetDir, DownloadService.sanitizeFileName("${entity.fileName}.mp4"))
                val hlsHeaders = enrichWithCookies(urls[0].url, entity.sourceUrl, urls[0].request?.headers.orEmpty())
                val res = hlsDownloader.downloadHls(
                    m3u8Url = urls[0].url,
                    headers = hlsHeaders,
                    tempDir = hlsTempDir,
                    outputMp4 = mp4File,
                    concurrency = parallelCount,
                    isCancelled = isCancelled,
                    onProgress = { downloaded, total, speed, eta ->
                        dao.updateProgress(id, downloaded, total, speed, eta)
                        val pct = if (total > 0) ((downloaded * 100) / total).toInt().coerceIn(0, 99) else -1
                        onStatusUpdate(entity.title, pct)
                    },
                    onMerging = {
                        dao.updateStatus(id, DownloadStatus.MERGING)
                        onStatusUpdate("Remuxing ${entity.title}…", -1)
                    }
                )
                res.getOrThrow()
                finishSuccess(id, mp4File, isCancelled, onStatusUpdate)
            } else if (urls.size == 1 && (urls[0].url.contains(".mpd", ignoreCase = true) || urls[0].extension.equals("mpd", true))) {
                val mp4File = if (finalFile.extension.equals("mp4", true)) finalFile else DownloadService.uniqueFile(targetDir, DownloadService.sanitizeFileName("${entity.fileName}.mp4"))
                val mpdHeaders = enrichWithCookies(urls[0].url, entity.sourceUrl, urls[0].request?.headers.orEmpty())
                dao.updateStatus(id, DownloadStatus.MERGING)
                onStatusUpdate("Remuxing ${entity.title}…", -1)
                FFmpegMuxer.downloadHlsToMp4(urls[0].url, mpdHeaders, mp4File.absolutePath, isCancelled = isCancelled).getOrThrow()
                finishSuccess(id, mp4File, isCancelled, onStatusUpdate)
            } else if (urls.size <= 1) {
                val u = urls.firstOrNull() ?: throw IllegalStateException("No download URL")
                val reqHeaders = enrichWithCookies(u.url, entity.sourceUrl, u.request?.headers.orEmpty())
                val rawDest = if (entity.convertToMp3 && !u.extension.equals("mp3", true)) {
                    File(targetDir, ".raw_${entity.groupId}.${u.extension.ifBlank { "m4a" }}")
                } else {
                    finalFile
                }
                val res = downloader.downloadFile(
                    url = u.url,
                    headers = reqHeaders,
                    destFile = rawDest,
                    isCancelled = isCancelled,
                    parallelChunks = parallelCount,
                    maxSpeedKbps = prefs.speedLimitKbps.value
                ) { downloaded, total, speed, eta ->
                    dao.updateProgress(id, downloaded, total, speed, eta)
                    val pct = if (total > 0) ((downloaded * 100) / total).toInt() else -1
                    onStatusUpdate(entity.title, pct)
                }
                res.getOrThrow()
                finishSuccess(id, rawDest, isCancelled, onStatusUpdate)
            } else {
                val tempDir = File(context.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS), "tmp_${entity.groupId}").apply { mkdirs() }
                val totalParts = urls.size
                val partDownloaded = AtomicLongArray(totalParts)
                val partTotals = AtomicLongArray(totalParts)
                val lastUpdateMs = AtomicLong(0L)

                val partFiles = coroutineScope {
                    urls.mapIndexed { idx, mediaUrl ->
                        async(Dispatchers.IO) {
                            if (isCancelled()) throw InterruptedException("Cancelled")
                            val partFile = File(tempDir, "part_${idx}.${mediaUrl.extension}")
                            val reqHeaders = enrichWithCookies(mediaUrl.url, entity.sourceUrl, mediaUrl.request?.headers.orEmpty())
                            val res = downloader.downloadFile(
                                url = mediaUrl.url,
                                headers = reqHeaders,
                                destFile = partFile,
                                isCancelled = isCancelled,
                                parallelChunks = parallelCount,
                                maxSpeedKbps = prefs.speedLimitKbps.value
                            ) { downloaded, total, speed, eta ->
                                partDownloaded.set(idx, downloaded)
                                if (total > 0) partTotals.set(idx, total)
                                val now = System.currentTimeMillis()
                                val prev = lastUpdateMs.get()
                                if (now - prev >= 350 && lastUpdateMs.compareAndSet(prev, now)) {
                                    var sumDown = 0L
                                    var sumTotal = 0L
                                    for (i in 0 until totalParts) {
                                        sumDown += partDownloaded.get(i)
                                        val pt = partTotals.get(i)
                                        if (pt > 0) sumTotal += pt
                                    }
                                    val pct = if (sumTotal > 0) ((sumDown * 100) / sumTotal).toInt().coerceIn(0, 99) else -1
                                    dao.updateProgress(id, sumDown, if (sumTotal > 0) sumTotal else -1L, speed, eta)
                                    onStatusUpdate(entity.title, pct)
                                }
                            }
                            res.getOrThrow()
                            partFile.absolutePath
                        }
                    }.awaitAll()
                }

                dao.updateStatus(id, DownloadStatus.MERGING)
                onStatusUpdate("Merging ${entity.title}…", -1)

                if (!commands.isNullOrEmpty()) {
                    val (cmd, genOut) = FFmpegMuxer.formatCommandTemplate(targetDir, commands[0], partFiles)
                    FFmpegMuxer.runCommand(cmd, isCancelled = isCancelled).getOrThrow()
                    val merged = File(genOut)
                    val dest = if (merged.exists()) {
                        merged.renameTo(finalFile)
                        finalFile
                    } else finalFile
                    tempDir.deleteRecursively()
                    finishSuccess(id, dest, isCancelled, onStatusUpdate)
                } else if (partFiles.size >= 2) {
                    val mergedFile = FFmpegMuxer.mergeVideoAndAudio(partFiles[0], partFiles[1], finalFile.absolutePath, isCancelled = isCancelled).getOrThrow()
                    tempDir.deleteRecursively()
                    finishSuccess(id, mergedFile, isCancelled, onStatusUpdate)
                }
            }
        } catch (t: Throwable) {
            if (isCancelled()) {
                if (!isExplicitCancel()) {
                    val current = dao.getById(id)
                    if (current != null && current.status != DownloadStatus.CANCELLED) {
                        dao.updateStatus(id, DownloadStatus.PAUSED)
                    }
                }
            } else {
                val isExpiredUrl = (t is HttpStatusException && (t.code == 403 || t.code == 410)) ||
                    t.message?.contains("HTTP 403") == true ||
                    t.message?.contains("HTTP 410") == true
                if (isExpiredUrl && refreshedOnceIds.add(id)) {
                    val fresh = MediaExtractorEngine(context.applicationContext)
                        .extract(entity.sourceUrl, prefs.customExtractorUrl.value)
                        .getOrNull()
                    val freshLink = fresh?.let { DownloadService.selectPreferredLink(it.links, entity.quality) }
                    if (freshLink != null && freshLink.urls.isNotEmpty()) {
                        dao.update(entity.copy(urlsJson = gson.toJson(freshLink.urls), status = DownloadStatus.QUEUED, errorMessage = null))
                        runTask(
                            id = id,
                            isCancelled = isCancelled,
                            isExplicitCancel = isExplicitCancel,
                            onStatusUpdate = onStatusUpdate
                        )
                        return
                    }
                }
                if (isExpiredUrl && entity.sourceUrl.startsWith("http", ignoreCase = true) && ytDlpFallbackTriedIds.add(id)) {
                    val fallbackRes = runCatching {
                        val urls: List<MediaUrl> = gson.fromJson(
                            entity.urlsJson,
                            object : TypeToken<List<MediaUrl>>() {}.type
                        )
                        val targetDir = File(entity.targetDir).apply { mkdirs() }
                        val fallbackOut = DownloadService.uniqueFile(
                            targetDir,
                            DownloadService.sanitizeFileName("${entity.fileName}.${entity.extension}")
                        )
                        val downloaded = downloadViaYtDlpNative(
                            entity = entity,
                            preferredFormatId = urls.firstOrNull()?.formatId,
                            targetFile = fallbackOut,
                            isCancelled = isCancelled,
                            onStatusUpdate = onStatusUpdate
                        )
                        finishSuccess(id, downloaded, isCancelled, onStatusUpdate)
                    }
                    if (fallbackRes.isSuccess) return
                }
                dao.updateStatus(id, DownloadStatus.FAILED, t.message ?: "Download failed")
            }
        }
    }

    private suspend fun finishSuccess(
        id: Long,
        outputFile: File,
        isCancelled: () -> Boolean = { false },
        onStatusUpdate: suspend (title: String, progress: Int) -> Unit
    ) {
        val prefs = UniDownApp.instance.prefs
        if (prefs.stripExifEnabled.value) {
            SecurityPrivacyHelper.stripJpegMetadata(outputFile)
        }
        val dao = UniDownApp.instance.database.downloadDao()
        val entity = dao.getById(id)
        var finalOutput = outputFile

        // 1. Optional Time-Range Clipping
        if (entity != null && entity.clipStartSec != null && entity.clipEndSec != null &&
            entity.clipEndSec > entity.clipStartSec
        ) {
            dao.updateStatus(id, DownloadStatus.MERGING)
            onStatusUpdate("Clipping ${entity.title}…", -1)
            val clippedOut = File(finalOutput.parentFile, "${finalOutput.nameWithoutExtension}_clip.${finalOutput.extension}")
            val clipRes = FFmpegMuxer.trimMedia(finalOutput.absolutePath, clippedOut.absolutePath, entity.clipStartSec, entity.clipEndSec, isCancelled = isCancelled)
            if (clipRes.isSuccess && clippedOut.exists() && clippedOut.length() > 0L) {
                finalOutput.delete()
                finalOutput = clippedOut
            }
        } else if (entity != null && prefs.sponsorBlockEnabled.value &&
            SponsorBlockHelper.extractYouTubeId(entity.sourceUrl) != null &&
            finalOutput.extension.lowercase() in setOf("mp4", "mkv", "webm", "mov", "m4a", "mp3")
        ) {
            val skipRanges = SponsorBlockHelper.fetchSkipSegments(entity.sourceUrl)
            val durSec = FFmpegMuxer.probeMedia(finalOutput).durationSec ?: 0.0
            val keepRanges = SponsorBlockHelper.invertToKeepRanges(skipRanges, durSec)
            if (keepRanges.isNotEmpty()) {
                dao.updateStatus(id, DownloadStatus.MERGING)
                onStatusUpdate("Removing sponsors…", -1)
                val cleanOut = File(finalOutput.parentFile, "${finalOutput.nameWithoutExtension}_sb.${finalOutput.extension}")
                val sbTemp = File(context.cacheDir, "sb_${entity.groupId}")
                val sbRes = FFmpegMuxer.keepOnlyRanges(finalOutput.absolutePath, cleanOut.absolutePath, keepRanges, sbTemp, isCancelled = isCancelled)
                if (sbRes.isSuccess && cleanOut.exists() && cleanOut.length() > 0L) {
                    finalOutput.delete()
                    finalOutput = cleanOut
                }
            }
        }

        // 2. Optional MP3 Conversion + Cover Art & ID3/MP4 Tagging
        if (entity != null && (entity.convertToMp3 || (finalOutput.extension.equals("m4a", true) && prefs.embedMetadata.value))) {
            dao.updateStatus(id, DownloadStatus.MERGING)
            onStatusUpdate("Tagging ${entity.title}…", -1)
            val coverFile = downloadThumbnailForCover(entity.thumbnailUrl, entity.groupId, isCancelled)
            val targetExt = if (entity.convertToMp3) "mp3" else finalOutput.extension
            val targetDir = File(entity.targetDir).apply { mkdirs() }
            val taggedDest = DownloadService.uniqueFile(targetDir, DownloadService.sanitizeFileName("${entity.fileName}.$targetExt"))
            val tagRes = FFmpegMuxer.convertAndTagAudio(
                inputPath = finalOutput.absolutePath,
                outputPath = taggedDest.absolutePath,
                title = entity.title,
                artist = entity.artist?.ifBlank { entity.site } ?: entity.site,
                coverArtPath = coverFile?.absolutePath,
                transcodeToMp3 = entity.convertToMp3,
                isCancelled = isCancelled
            )
            coverFile?.delete()
            if (tagRes.isSuccess && taggedDest.exists() && taggedDest.length() > 0L) {
                if (finalOutput.absolutePath != taggedDest.absolutePath) finalOutput.delete()
                finalOutput = taggedDest
            }
        }

        // 3. Optional Subtitles
        if (entity != null && prefs.autoDownloadSubtitles.value && entity.subtitleUrl.isNullOrBlank() &&
            finalOutput.extension.lowercase() in setOf("mp4", "mkv", "webm", "mov")
        ) {
            val tracks = runCatching { MediaExtractorEngine(context.applicationContext).extractSubtitles(entity.sourceUrl) }.getOrNull().orEmpty()
            val prefLang = prefs.preferredSubtitleLang.value
            val match = tracks.firstOrNull { it.lang.equals(prefLang, ignoreCase = true) }
                ?: tracks.firstOrNull { it.lang.startsWith(prefLang, ignoreCase = true) }
                ?: tracks.firstOrNull()
            if (match != null) {
                finalOutput = downloadAndAttachSubtitle(finalOutput, match.url, match.lang, match.ext, prefs.embedMetadata.value, isCancelled)
            }
        } else if (entity != null && !entity.subtitleUrl.isNullOrBlank() &&
            finalOutput.extension.lowercase() in setOf("mp4", "mkv", "webm", "mov")
        ) {
            finalOutput = downloadAndAttachSubtitle(
                finalOutput,
                entity.subtitleUrl,
                entity.subtitleLang ?: "sub",
                if (entity.subtitleUrl.contains("fmt=srt")) "srt" else "vtt",
                prefs.embedMetadata.value,
                isCancelled
            )
        }

        // 3b. Optional Chapter-to-Track Splitting
        if (entity != null && prefs.splitChaptersEnabled.value &&
            entity.clipStartSec == null && !entity.saveToVault &&
            finalOutput.extension.lowercase() in setOf("mp4", "mkv", "webm", "mov", "mp3", "m4a")
        ) {
            val chapters = MediaExtractorEngine(context.applicationContext).extractChapters(entity.sourceUrl)
            if (chapters.size > 1) {
                val chapDir = File(finalOutput.parentFile, DownloadService.sanitizeFileName("${entity.fileName}_chapters")).apply { mkdirs() }
                val safTree = prefs.customSafTreeUri.value
                chapters.forEachIndexed { idx, ch ->
                    val safeTitle = DownloadService.sanitizeFileName("${(idx + 1).toString().padStart(2, '0')} - ${ch.title}.${finalOutput.extension}")
                    val outChap = File(chapDir, safeTitle)
                    val trimRes = FFmpegMuxer.trimMedia(finalOutput.absolutePath, outChap.absolutePath, ch.startSec, ch.endSec)
                    if (trimRes.isSuccess && outChap.exists() && outChap.length() > 0L &&
                        safTree.isNotBlank() && !prefs.hideFromGallery.value
                    ) {
                        if (PublicMediaExporter.exportToSafTree(context.applicationContext, outChap, safTree).isSuccess) {
                            outChap.delete()
                        }
                    }
                }
                if (chapDir.listFiles().isNullOrEmpty()) chapDir.delete()
            }
        }

        // 4. Direct-to-Vault vs Public Gallery Export
        if (entity?.saveToVault == true) {
            val vaultDir = FileManagerRepository(context.applicationContext).vaultDir
            val vaulted = if (prefs.vaultEncryptFiles.value) {
                VaultCryptoHelper.encryptIntoVault(finalOutput, vaultDir)
            } else {
                val dest = DownloadService.uniqueFile(vaultDir.apply { mkdirs() }, finalOutput.name)
                if (finalOutput.renameTo(dest)) dest else throw IllegalStateException("Failed to move file into Vault")
            }
            finalOutput = vaulted
            dao.markCompleted(id, DownloadStatus.COMPLETED, finalOutput.absolutePath, finalOutput.length())
        } else {
            val fileLen = finalOutput.length()
            val safTree = prefs.customSafTreeUri.value
            if (safTree.isNotBlank() && !prefs.hideFromGallery.value) {
                val safRes = PublicMediaExporter.exportToSafTree(context.applicationContext, finalOutput, safTree)
                val safUri = safRes.getOrNull()
                if (!safUri.isNullOrBlank()) {
                    finalOutput.delete()
                    dao.markCompleted(id, DownloadStatus.COMPLETED, safUri, fileLen)
                } else {
                    dao.markCompleted(id, DownloadStatus.COMPLETED, finalOutput.absolutePath, fileLen)
                }
            } else if (prefs.autoSaveGallery.value && !prefs.hideFromGallery.value) {
                PublicMediaExporter.exportToDevice(
                    context.applicationContext,
                    finalOutput,
                    prefs.publicFolderName.value
                )
                dao.markCompleted(id, DownloadStatus.COMPLETED, finalOutput.absolutePath, fileLen)
            } else {
                dao.markCompleted(id, DownloadStatus.COMPLETED, finalOutput.absolutePath, fileLen)
            }
        }
        if (prefs.autoDeleteCompleted.value) {
            dao.deleteById(id)
        }
    }

    private suspend fun downloadThumbnailForCover(
        thumbUrl: String?,
        groupId: Int,
        isCancelled: () -> Boolean = { false }
    ): File? {
        if (thumbUrl.isNullOrBlank() || isCancelled()) return null
        val dest = File(context.cacheDir, "cover_${groupId}.jpg")
        val res = downloader.downloadFile(
            url = thumbUrl,
            headers = emptyMap(),
            destFile = dest,
            isCancelled = isCancelled,
            parallelChunks = 2
        ) { _, _, _, _ -> }
        return if (res.isSuccess && dest.exists() && dest.length() > 0L) dest else {
            dest.delete()
            null
        }
    }

    private suspend fun downloadAndAttachSubtitle(
        videoFile: File,
        subUrl: String,
        lang: String,
        ext: String,
        embedIntoVideo: Boolean,
        isCancelled: () -> Boolean = { false }
    ): File {
        if (isCancelled()) return videoFile
        val cleanExt = ext.lowercase().ifBlank { "srt" }
        val sidecar = File(videoFile.parentFile, "${videoFile.nameWithoutExtension}.$lang.$cleanExt")
        val dl = downloader.downloadFile(
            url = subUrl,
            headers = enrichWithCookies(subUrl, subUrl, emptyMap()),
            destFile = sidecar,
            isCancelled = isCancelled,
            parallelChunks = 2
        ) { _, _, _, _ -> }
        if (dl.isFailure || !sidecar.exists() || sidecar.length() == 0L) return videoFile
        if (!embedIntoVideo) return videoFile

        val subbedOut = File(videoFile.parentFile, "${videoFile.nameWithoutExtension}_sub.${videoFile.extension}")
        val embedRes = FFmpegMuxer.addSubtitlesToVideo(videoFile.absolutePath, sidecar.absolutePath, subbedOut.absolutePath, burnIn = false, isCancelled = isCancelled)
        return if (embedRes.isSuccess) {
            val resFile = embedRes.getOrThrow()
            if (resFile.exists() && resFile.length() > 0L) {
                if (resFile.absolutePath == videoFile.absolutePath) videoFile
                else {
                    videoFile.delete()
                    resFile
                }
            } else videoFile
        } else {
            videoFile
        }
    }

    private suspend fun downloadViaYtDlpNative(
        entity: DownloadEntity,
        preferredFormatId: String?,
        targetFile: File,
        isCancelled: () -> Boolean,
        onStatusUpdate: suspend (title: String, progress: Int) -> Unit
    ): File {
        val initRes = YtDlpManager.ensureInitialized(context.applicationContext)
        if (initRes.isFailure) {
            throw (initRes.exceptionOrNull() ?: IllegalStateException("yt-dlp init failed"))
        }

        val dao = UniDownApp.instance.database.downloadDao()
        val parentDir = targetFile.parentFile ?: File(entity.targetDir)
        parentDir.mkdirs()
        val baseName = targetFile.nameWithoutExtension
        val outputTemplate = File(parentDir, "$baseName.%(ext)s").absolutePath
        val processId = "unidown_${entity.id}"
        var ephemeralCookieFile: File? = null

        try {
            ephemeralCookieFile = SiteCookieStore(context.applicationContext)
                .writeEphemeralNetscapeCookiesFile(entity.sourceUrl)

            val formatSelector = when {
                entity.convertToMp3 -> "bestaudio/best"
                !preferredFormatId.isNullOrBlank() -> "$preferredFormatId/best[ext=mp4]/best"
                else -> "best[ext=mp4]/best"
            }

            val request = YoutubeDLRequest(entity.sourceUrl).apply {
                addOption("--no-playlist")
                addOption("--no-part")
                addOption("--no-warnings")
                addOption("-f", formatSelector)
                addOption("-o", outputTemplate)
                if (ephemeralCookieFile != null) {
                    addOption("--cookies", ephemeralCookieFile.absolutePath)
                }
            }

            YoutubeDL.getInstance().execute(request, processId) { progress, etaInSeconds, _ ->
                if (isCancelled()) {
                    YoutubeDL.getInstance().destroyProcessById(processId)
                    return@execute
                }
                val pct = progress.toInt().coerceIn(0, 99)
                runBlocking {
                    val etaMs = if (etaInSeconds > 0L) etaInSeconds * 1000L else -1L
                    dao.updateProgress(entity.id, pct.toLong(), 100L, 0L, etaMs)
                    onStatusUpdate(entity.title, pct)
                }
            }

            if (isCancelled()) throw InterruptedException("Cancelled")

            val resolved = if (targetFile.exists() && targetFile.length() > 0L) {
                targetFile
            } else {
                parentDir.listFiles()
                    ?.firstOrNull { f ->
                        f.isFile && f.nameWithoutExtension == baseName && f.length() > 0L
                    }
                    ?: throw IllegalStateException("yt-dlp completed but output file was not found")
            }
            return resolved
        } finally {
            ephemeralCookieFile?.delete()
        }
    }

    private fun enrichWithCookies(
        targetUrl: String,
        sourceUrl: String,
        existingHeaders: Map<String, String>
    ): Map<String, String> {
        val merged = linkedMapOf<String, String>()
        merged.putAll(existingHeaders)
        if (merged.keys.none { it.equals("Cookie", ignoreCase = true) }) {
            val store = SiteCookieStore(context.applicationContext)
            val cookie = store.getCookieHeaderForUrl(targetUrl)
                ?: store.getCookieHeaderForUrl(sourceUrl)
            if (!cookie.isNullOrBlank()) {
                merged["Cookie"] = cookie
            }
        }
        val lowerTarget = targetUrl.lowercase()
        val lowerSource = sourceUrl.lowercase()
        val isTikTok = listOf("tiktok.com", "tiktokcdn", "tiktokv", "byteoversea", "ibytedtos").any {
            lowerTarget.contains(it) || lowerSource.contains(it)
        }
        if (isTikTok && merged.keys.none { it.equals("Referer", ignoreCase = true) }) {
            merged["Referer"] = "https://www.tiktok.com/"
        }
        return merged
    }
}
