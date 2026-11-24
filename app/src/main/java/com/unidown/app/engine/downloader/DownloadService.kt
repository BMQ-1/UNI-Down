package com.unidown.app.engine.downloader

import android.app.Notification
import android.app.PendingIntent
import android.app.Service
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.media.MediaScannerConnection
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.Build
import android.os.Environment
import android.os.IBinder
import android.provider.MediaStore
import android.webkit.MimeTypeMap
import androidx.core.app.NotificationCompat
import com.google.gson.Gson
import com.google.gson.reflect.TypeToken
import com.unidown.app.UniDownApp
import com.unidown.app.MainActivity
import com.unidown.app.data.db.DownloadEntity
import com.unidown.app.data.db.DownloadStatus
import com.unidown.app.data.model.DownloadInfoModel
import com.unidown.app.data.model.MediaLink
import com.unidown.app.data.model.MediaUrl
import com.unidown.app.data.prefs.DownloadPathMode
import com.unidown.app.engine.extractor.MediaExtractorEngine
import com.unidown.app.engine.ffmpeg.FFmpegMuxer
import com.unidown.app.engine.files.FileManagerRepository
import com.unidown.app.engine.files.PublicMediaExporter
import com.unidown.app.engine.instagram.InstagramLoginRequiredException
import com.unidown.app.engine.security.SecurityPrivacyHelper
import com.unidown.app.engine.security.SiteCookieStore
import com.unidown.app.engine.security.VaultCryptoHelper
import com.unidown.app.ui.instagram.InstagramLoginActivity
import com.unidown.app.R
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.cancel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import java.io.File
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLongArray

class DownloadService : Service() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val downloader = ChunkedDownloader()
    private val hlsDownloader = HlsParallelDownloader()
    private val gson = Gson()
    private val activeJobs = ConcurrentHashMap<Long, Job>()
    private val cancelledFlags = ConcurrentHashMap<Long, Boolean>()
    private val bypassWifiOnceIds = ConcurrentHashMap.newKeySet<Long>()
    private val refreshedOnceIds = ConcurrentHashMap.newKeySet<Long>()
    private val quickExtractSemaphore = Semaphore(2)
    private val pendingQuickExtracts = AtomicInteger(0)

    override fun onCreate() {
        super.onCreate()
        activeInstance = this
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onTimeout(startId: Int, fgsType: Int) {
        activeJobs.keys.forEach { pauseTask(it) }
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf(startId)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_START_QUEUE -> {
                val id = intent.getLongExtra(EXTRA_DOWNLOAD_ID, -1L)
                if (id > 0) {
                    val cap = UniDownApp.instance.prefs.maxConcurrentDownloads.value
                    if (activeJobs.size < cap) startDownloadTask(id) else processQueue()
                }
            }
            ACTION_FORCE_START_NO_WIFI -> {
                val id = intent.getLongExtra(EXTRA_DOWNLOAD_ID, -1L)
                if (id > 0) {
                    bypassWifiOnceIds.add(id)
                    startDownloadTask(id)
                }
            }
            ACTION_PROCESS_QUEUE -> processQueue()
            ACTION_PAUSE -> {
                val id = intent.getLongExtra(EXTRA_DOWNLOAD_ID, -1L)
                if (id > 0) pauseTask(id)
            }
            ACTION_CANCEL -> {
                val id = intent.getLongExtra(EXTRA_DOWNLOAD_ID, -1L)
                if (id > 0) cancelTask(id)
            }
            ACTION_QUICK_URL -> {
                val rawUrl = intent.getStringExtra(EXTRA_RAW_URL)
                val qOverride = intent.getStringExtra(EXTRA_QUALITY_OVERRIDE)
                if (!rawUrl.isNullOrBlank()) handleQuickUrl(rawUrl, qOverride)
            }
        }
        return START_NOT_STICKY
    }

    private fun handleQuickUrl(rawUrl: String, qualityOverride: String? = null) {
        pendingQuickExtracts.incrementAndGet()
        startForeground(NOTIF_ID, buildSummaryNotification("Extracting media…"))
        scope.launch {
            try {
                val res = quickExtractSemaphore.withPermit {
                    MediaExtractorEngine(applicationContext).extract(
                        rawUrl,
                        UniDownApp.instance.prefs.customExtractorUrl.value
                    )
                }
                res.onSuccess { info ->
                    val preferred = qualityOverride?.takeIf { it.isNotBlank() } ?: UniDownApp.instance.prefs.preferredQuality.value
                    val targets = if (info.site.equals("Instagram", ignoreCase = true) && info.links.size > 1) {
                        info.links
                    } else {
                        listOfNotNull(selectPreferredLink(info.links, preferred))
                    }
                    targets.forEachIndexed { idx, link ->
                        val itemInfo = if (targets.size > 1) info.copy(title = "${info.title}_${idx + 1}") else info
                        enqueue(applicationContext, itemInfo, link)
                    }
                }.onFailure { err ->
                    val targetIntent = if (err is InstagramLoginRequiredException) {
                        Intent(this@DownloadService, InstagramLoginActivity::class.java)
                    } else {
                        Intent(this@DownloadService, MainActivity::class.java)
                    }
                    postAlertNotification(
                        title = if (err is InstagramLoginRequiredException) {
                            "Login required for Instagram Stories"
                        } else {
                            "Quick Download Failed"
                        },
                        body = err.message ?: "Tap to open UNI-Down",
                        intent = targetIntent
                    )
                }
            } finally {
                if (pendingQuickExtracts.decrementAndGet() == 0 && activeJobs.isEmpty()) {
                    stopForeground(STOP_FOREGROUND_REMOVE)
                    stopSelf()
                }
            }
        }
    }

    private fun startDownloadTask(id: Long) {
        if (activeJobs.containsKey(id)) return
        cancelledFlags[id] = false
        startForeground(NOTIF_ID, buildSummaryNotification("Downloading…"))

        val job = scope.launch {
            val dao = UniDownApp.instance.database.downloadDao()
            val entity = dao.getById(id) ?: return@launch
            try {
                val prefs = UniDownApp.instance.prefs
                val bypassWifi = bypassWifiOnceIds.remove(id)
                if (prefs.wifiOnlyDownloads.value && !bypassWifi && !isOnUnmeteredWifi()) {
                    dao.updateStatus(id, DownloadStatus.PAUSED, WAITING_WIFI_MSG)
                    WifiResumeWorker.schedule(applicationContext)
                    return@launch
                }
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
                    uniqueFile(targetDir, sanitizeFileName("${entity.fileName}.${entity.extension}")).also {
                        if (it.absolutePath != entity.outputFilePath) {
                            dao.update(entity.copy(outputFilePath = it.absolutePath))
                        }
                    }
                }

                if (urls.size == 1 && (urls[0].url.contains(".m3u8", ignoreCase = true) || entity.extension.equals("m3u8", true))) {
                    val hlsTempDir = File(getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS), "tmp_hls_${entity.groupId}").apply { mkdirs() }
                    val mp4File = if (finalFile.extension.equals("mp4", true)) finalFile else uniqueFile(targetDir, sanitizeFileName("${entity.fileName}.mp4"))
                    val hlsHeaders = enrichWithCookies(urls[0].url, entity.sourceUrl, urls[0].request?.headers.orEmpty())
                    val res = hlsDownloader.downloadHls(
                        m3u8Url = urls[0].url,
                        headers = hlsHeaders,
                        tempDir = hlsTempDir,
                        outputMp4 = mp4File,
                        concurrency = parallelCount,
                        isCancelled = { cancelledFlags[id] == true },
                        onProgress = { downloaded, total, speed, eta ->
                            dao.updateProgress(id, downloaded, total, speed, eta)
                            val pct = if (total > 0) ((downloaded * 100) / total).toInt().coerceIn(0, 99) else -1
                            updateItemNotification(id, entity.title, pct)
                        },
                        onMerging = {
                            dao.updateStatus(id, DownloadStatus.MERGING)
                            updateItemNotification(id, "Remuxing ${entity.title}…", -1)
                        }
                    )
                    res.getOrThrow()
                    finishSuccess(id, mp4File)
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
                        isCancelled = { cancelledFlags[id] == true },
                        parallelChunks = parallelCount
                    ) { downloaded, total, speed, eta ->
                        dao.updateProgress(id, downloaded, total, speed, eta)
                        val pct = if (total > 0) ((downloaded * 100) / total).toInt() else -1
                        updateItemNotification(id, entity.title, pct)
                    }
                    res.getOrThrow()
                    finishSuccess(id, rawDest)
                } else {
                    // Concurrent multi-stream download + instant FFmpeg remux
                    val tempDir = File(getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS), "tmp_${entity.groupId}").apply { mkdirs() }
                    val totalParts = urls.size
                    val partDownloaded = AtomicLongArray(totalParts)
                    val partTotals = AtomicLongArray(totalParts)
                    val lastUpdateMs = java.util.concurrent.atomic.AtomicLong(0L)

                    val partFiles = coroutineScope {
                        urls.mapIndexed { idx, mediaUrl ->
                            async(Dispatchers.IO) {
                                if (cancelledFlags[id] == true) throw InterruptedException("Cancelled")
                                val partFile = File(tempDir, "part_${idx}.${mediaUrl.extension}")
                                val reqHeaders = enrichWithCookies(mediaUrl.url, entity.sourceUrl, mediaUrl.request?.headers.orEmpty())
                                val res = downloader.downloadFile(
                                    url = mediaUrl.url,
                                    headers = reqHeaders,
                                    destFile = partFile,
                                    isCancelled = { cancelledFlags[id] == true },
                                    parallelChunks = parallelCount
                                ) { downloaded, total, speed, eta ->
                                    partDownloaded.set(idx, downloaded)
                                    if (total > 0) partTotals.set(idx, total)
                                    val now = System.currentTimeMillis()
                                    if (now - lastUpdateMs.get() >= 350) {
                                        lastUpdateMs.set(now)
                                        var sumDown = 0L
                                        var sumTotal = 0L
                                        for (i in 0 until totalParts) {
                                            sumDown += partDownloaded.get(i)
                                            val pt = partTotals.get(i)
                                            if (pt > 0) sumTotal += pt
                                        }
                                        val pct = if (sumTotal > 0) ((sumDown * 100) / sumTotal).toInt().coerceIn(0, 99) else -1
                                        dao.updateProgress(id, sumDown, if (sumTotal > 0) sumTotal else -1L, speed, eta)
                                        updateItemNotification(id, entity.title, pct)
                                    }
                                }
                                res.getOrThrow()
                                partFile.absolutePath
                            }
                        }.awaitAll()
                    }

                    dao.updateStatus(id, DownloadStatus.MERGING)
                    updateItemNotification(id, "Merging ${entity.title}…", -1)

                    if (!commands.isNullOrEmpty()) {
                        val (cmd, genOut) = FFmpegMuxer.formatCommandTemplate(targetDir, commands[0], partFiles)
                        FFmpegMuxer.runCommand(cmd).getOrThrow()
                        val merged = File(genOut)
                        val dest = if (merged.exists()) {
                            merged.renameTo(finalFile)
                            finalFile
                        } else finalFile
                        tempDir.deleteRecursively()
                        finishSuccess(id, dest)
                    } else if (partFiles.size >= 2) {
                        val mergedFile = FFmpegMuxer.mergeVideoAndAudio(partFiles[0], partFiles[1], finalFile.absolutePath).getOrThrow()
                        tempDir.deleteRecursively()
                        finishSuccess(id, mergedFile)
                    }
                }
            } catch (t: Throwable) {
                if (cancelledFlags[id] == true) {
                    val current = dao.getById(id)
                    if (current != null && current.status != DownloadStatus.CANCELLED) {
                        dao.updateStatus(id, DownloadStatus.PAUSED)
                    }
                } else {
                    val isExpiredUrl = (t is HttpStatusException && (t.code == 403 || t.code == 410)) ||
                        t.message?.contains("HTTP 403") == true ||
                        t.message?.contains("HTTP 410") == true
                    if (isExpiredUrl && refreshedOnceIds.add(id)) {
                        val fresh = MediaExtractorEngine(applicationContext)
                            .extract(entity.sourceUrl, UniDownApp.instance.prefs.customExtractorUrl.value)
                            .getOrNull()
                        val freshLink = fresh?.let { selectPreferredLink(it.links, entity.quality) }
                        if (freshLink != null && freshLink.urls.isNotEmpty()) {
                            dao.update(entity.copy(urlsJson = gson.toJson(freshLink.urls), status = DownloadStatus.QUEUED, errorMessage = null))
                            activeJobs.remove(id)
                            startDownloadTask(id)
                            return@launch
                        }
                    }
                    dao.updateStatus(id, DownloadStatus.FAILED, t.message ?: "Download failed")
                }
            } finally {
                activeJobs.remove(id)
                cancelItemNotification(id)
                val startedNext = startNextQueuedIfRoom()
                if (activeJobs.isEmpty() && !startedNext && pendingQuickExtracts.get() == 0) {
                    stopForeground(STOP_FOREGROUND_REMOVE)
                    stopSelf()
                }
            }
        }
        activeJobs[id] = job
    }

    private fun processQueue() {
        scope.launch {
            val started = startNextQueuedIfRoom()
            if (activeJobs.isEmpty() && !started) {
                stopForeground(STOP_FOREGROUND_REMOVE)
                stopSelf()
            }
        }
    }

    private suspend fun startNextQueuedIfRoom(): Boolean {
        val cap = UniDownApp.instance.prefs.maxConcurrentDownloads.value
        val dao = UniDownApp.instance.database.downloadDao()
        var startedAny = false
        while (activeJobs.size < cap) {
            val next = dao.getNextQueued() ?: break
            if (activeJobs.containsKey(next.id)) break
            startDownloadTask(next.id)
            startedAny = true
        }
        return startedAny
    }

    private suspend fun finishSuccess(id: Long, outputFile: File) {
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
            updateItemNotification(id, "Clipping ${entity.title}…", -1)
            val clippedOut = File(finalOutput.parentFile, "${finalOutput.nameWithoutExtension}_clip.${finalOutput.extension}")
            val clipRes = FFmpegMuxer.trimMedia(finalOutput.absolutePath, clippedOut.absolutePath, entity.clipStartSec, entity.clipEndSec)
            if (clipRes.isSuccess && clippedOut.exists() && clippedOut.length() > 0L) {
                finalOutput.delete()
                finalOutput = clippedOut
            }
        }

        // 2. Optional MP3 Conversion + Cover Art & ID3/MP4 Tagging
        if (entity != null && (entity.convertToMp3 || (finalOutput.extension.equals("m4a", true) && prefs.embedMetadata.value))) {
            dao.updateStatus(id, DownloadStatus.MERGING)
            updateItemNotification(id, "Tagging ${entity.title}…", -1)
            val coverFile = downloadThumbnailForCover(entity.thumbnailUrl, entity.groupId)
            val targetExt = if (entity.convertToMp3) "mp3" else finalOutput.extension
            val targetDir = File(entity.targetDir).apply { mkdirs() }
            val taggedDest = uniqueFile(targetDir, sanitizeFileName("${entity.fileName}.$targetExt"))
            val tagRes = FFmpegMuxer.convertAndTagAudio(
                inputPath = finalOutput.absolutePath,
                outputPath = taggedDest.absolutePath,
                title = entity.title,
                artist = entity.artist?.ifBlank { entity.site } ?: entity.site,
                coverArtPath = coverFile?.absolutePath,
                transcodeToMp3 = entity.convertToMp3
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
            val tracks = runCatching { MediaExtractorEngine(applicationContext).extractSubtitles(entity.sourceUrl) }.getOrNull().orEmpty()
            val prefLang = prefs.preferredSubtitleLang.value
            val match = tracks.firstOrNull { it.lang.equals(prefLang, ignoreCase = true) }
                ?: tracks.firstOrNull { it.lang.startsWith(prefLang, ignoreCase = true) }
                ?: tracks.firstOrNull()
            if (match != null) {
                finalOutput = downloadAndAttachSubtitle(finalOutput, match.url, match.lang, match.ext, prefs.embedMetadata.value)
            }
        } else if (entity != null && !entity.subtitleUrl.isNullOrBlank() &&
            finalOutput.extension.lowercase() in setOf("mp4", "mkv", "webm", "mov")
        ) {
            finalOutput = downloadAndAttachSubtitle(
                finalOutput,
                entity.subtitleUrl,
                entity.subtitleLang ?: "sub",
                if (entity.subtitleUrl.contains("fmt=srt")) "srt" else "vtt",
                prefs.embedMetadata.value
            )
        }

        // 4. Direct-to-Vault vs Public Gallery Export
        if (entity?.saveToVault == true) {
            val vaultDir = FileManagerRepository(applicationContext).vaultDir
            val vaulted = if (prefs.vaultEncryptFiles.value) {
                runCatching { VaultCryptoHelper.encryptIntoVault(finalOutput, vaultDir) }.getOrDefault(finalOutput)
            } else {
                val dest = uniqueFile(vaultDir.apply { mkdirs() }, finalOutput.name)
                if (finalOutput.renameTo(dest)) dest else finalOutput
            }
            finalOutput = vaulted
            dao.markCompleted(id, DownloadStatus.COMPLETED, finalOutput.absolutePath, finalOutput.length())
        } else {
            dao.markCompleted(id, DownloadStatus.COMPLETED, finalOutput.absolutePath, finalOutput.length())
            if (prefs.autoSaveGallery.value && !prefs.hideFromGallery.value) {
                PublicMediaExporter.exportToDevice(applicationContext, finalOutput, prefs.publicFolderName.value)
            }
        }
        if (prefs.autoDeleteCompleted.value) {
            dao.deleteById(id)
        }
    }

    private suspend fun downloadThumbnailForCover(thumbUrl: String?, groupId: Int): File? {
        if (thumbUrl.isNullOrBlank()) return null
        val dest = File(cacheDir, "cover_${groupId}.jpg")
        val res = downloader.downloadFile(
            url = thumbUrl,
            headers = emptyMap(),
            destFile = dest,
            isCancelled = { false },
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
        embedIntoVideo: Boolean
    ): File {
        val cleanExt = ext.lowercase().ifBlank { "srt" }
        val sidecar = File(videoFile.parentFile, "${videoFile.nameWithoutExtension}.$lang.$cleanExt")
        val dl = downloader.downloadFile(
            url = subUrl,
            headers = enrichWithCookies(subUrl, subUrl, emptyMap()),
            destFile = sidecar,
            isCancelled = { false },
            parallelChunks = 2
        ) { _, _, _, _ -> }
        if (dl.isFailure || !sidecar.exists() || sidecar.length() == 0L) return videoFile
        if (!embedIntoVideo) return videoFile

        val subbedOut = File(videoFile.parentFile, "${videoFile.nameWithoutExtension}_sub.${videoFile.extension}")
        val embedRes = FFmpegMuxer.addSubtitlesToVideo(videoFile.absolutePath, sidecar.absolutePath, subbedOut.absolutePath, burnIn = false)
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

    private fun enrichWithCookies(
        targetUrl: String,
        sourceUrl: String,
        existingHeaders: Map<String, String>
    ): Map<String, String> {
        if (existingHeaders.keys.any { it.equals("Cookie", ignoreCase = true) }) {
            return existingHeaders
        }
        val store = SiteCookieStore(applicationContext)
        val cookie = store.getCookieHeaderForUrl(targetUrl) ?: store.getCookieHeaderForUrl(sourceUrl)
        return if (!cookie.isNullOrBlank()) {
            existingHeaders + ("Cookie" to cookie)
        } else {
            existingHeaders
        }
    }

    private fun isOnUnmeteredWifi(): Boolean {
        val cm = getSystemService(ConnectivityManager::class.java) ?: return true
        val net = cm.activeNetwork ?: return false
        val caps = cm.getNetworkCapabilities(net) ?: return false
        return caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) ||
            caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET)
    }

    private fun pauseTask(id: Long) {
        cancelledFlags[id] = true
        cancelItemNotification(id)
        scope.launch {
            UniDownApp.instance.database.downloadDao().updateStatus(id, DownloadStatus.PAUSED)
        }
    }

    private fun cancelTask(id: Long) {
        cancelledFlags[id] = true
        cancelItemNotification(id)
        scope.launch {
            val dao = UniDownApp.instance.database.downloadDao()
            val entity = dao.getById(id)
            dao.updateStatus(id, DownloadStatus.CANCELLED)
            if (entity != null) {
                File(getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS), "tmp_${entity.groupId}").deleteRecursively()
                File("${entity.outputFilePath}.chunks").delete()
            }
        }
    }

    private fun updateItemNotification(id: Long, title: String, progress: Int) {
        val nm = getSystemService(android.app.NotificationManager::class.java)
        nm.notify(NOTIF_ITEM_BASE + (id % 10000).toInt(), buildItemNotification(id, title, progress))
    }

    private fun cancelItemNotification(id: Long) {
        val nm = getSystemService(android.app.NotificationManager::class.java)
        nm.cancel(NOTIF_ITEM_BASE + (id % 10000).toInt())
    }

    private fun postAlertNotification(title: String, body: String, intent: Intent) {
        val nm = getSystemService(android.app.NotificationManager::class.java)
        val pi = PendingIntent.getActivity(this, 42, intent, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val n = NotificationCompat.Builder(this, UniDownApp.CHANNEL_DOWNLOADS)
            .setSmallIcon(R.drawable.ic_unidown_notif)
            .setContentTitle(title)
            .setContentText(body)
            .setStyle(NotificationCompat.BigTextStyle().bigText(body))
            .setAutoCancel(true)
            .setContentIntent(pi)
            .build()
        nm.notify(NOTIF_ALERT_ID, n)
    }

    private fun buildSummaryNotification(statusText: String): Notification {
        val intent = Intent(this, MainActivity::class.java).apply {
            putExtra(MainActivity.EXTRA_OPEN_TAB, "DOWNLOADS")
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val pi = PendingIntent.getActivity(this, 0, intent, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        return NotificationCompat.Builder(this, UniDownApp.CHANNEL_DOWNLOADS)
            .setSmallIcon(R.drawable.ic_unidown_notif)
            .setContentTitle("UNI-Down")
            .setContentText(statusText)
            .setGroup(GROUP_DOWNLOADS)
            .setGroupSummary(true)
            .setOngoing(true)
            .setContentIntent(pi)
            .build()
    }

    private fun buildItemNotification(id: Long, title: String, progress: Int): Notification {
        val openIntent = Intent(this, MainActivity::class.java).apply {
            putExtra(MainActivity.EXTRA_OPEN_TAB, "DOWNLOADS")
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val openPi = PendingIntent.getActivity(this, id.toInt(), openIntent, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)

        val pauseIntent = Intent(this, DownloadService::class.java).apply {
            action = ACTION_PAUSE
            putExtra(EXTRA_DOWNLOAD_ID, id)
        }
        val pausePi = PendingIntent.getForegroundService(this, 10000 + id.toInt(), pauseIntent, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)

        val cancelIntent = Intent(this, DownloadService::class.java).apply {
            action = ACTION_CANCEL
            putExtra(EXTRA_DOWNLOAD_ID, id)
        }
        val cancelPi = PendingIntent.getForegroundService(this, 20000 + id.toInt(), cancelIntent, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)

        return NotificationCompat.Builder(this, UniDownApp.CHANNEL_DOWNLOADS)
            .setSmallIcon(R.drawable.ic_unidown_notif)
            .setContentTitle(title)
            .setContentText(if (progress >= 0) "$progress%" else getString(R.string.merging_ffmpeg))
            .setProgress(100, progress.coerceAtLeast(0), progress < 0)
            .setGroup(GROUP_DOWNLOADS)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setContentIntent(openPi)
            .addAction(0, getString(R.string.pause), pausePi)
            .addAction(0, getString(R.string.cancel), cancelPi)
            .build()
    }

    override fun onDestroy() {
        activeInstance = null
        super.onDestroy()
        scope.cancel()
    }

    companion object {
        @Volatile
        private var activeInstance: DownloadService? = null

        private const val NOTIF_ID = 4102
        private const val NOTIF_ALERT_ID = 4103
        private const val NOTIF_ITEM_BASE = 5000
        private const val GROUP_DOWNLOADS = "com.unidown.app.GROUP_DOWNLOADS"
        const val WAITING_WIFI_MSG = "Waiting for Wi-Fi (auto-resumes on Wi-Fi)"
        const val ACTION_START_QUEUE = "com.unidown.app.START_DOWNLOAD"
        const val ACTION_FORCE_START_NO_WIFI = "com.unidown.app.FORCE_START_NO_WIFI"
        const val ACTION_PROCESS_QUEUE = "com.unidown.app.PROCESS_QUEUE"
        const val ACTION_PAUSE = "com.unidown.app.PAUSE_DOWNLOAD"
        const val ACTION_CANCEL = "com.unidown.app.CANCEL_DOWNLOAD"
        const val ACTION_QUICK_URL = "com.unidown.app.QUICK_URL"
        const val EXTRA_DOWNLOAD_ID = "download_id"
        const val EXTRA_RAW_URL = "raw_url"
        const val EXTRA_QUALITY_OVERRIDE = "quality_override"

        fun enqueueQuickUrl(context: Context, rawUrl: String, qualityOverride: String? = null) {
            val intent = Intent(context, DownloadService::class.java).apply {
                action = ACTION_QUICK_URL
                putExtra(EXTRA_RAW_URL, rawUrl)
                if (!qualityOverride.isNullOrBlank()) putExtra(EXTRA_QUALITY_OVERRIDE, qualityOverride)
            }
            context.startForegroundService(intent)
        }

        fun resolveTargetDir(context: Context, mode: DownloadPathMode, site: String, ext: String, customDir: File? = null): File {
            val base = File(context.getExternalFilesDir(null), "UniDownFiles").apply { mkdirs() }
            if (customDir != null) return customDir.apply { mkdirs() }
            return when (mode) {
                DownloadPathMode.BY_MY_FILES -> base
                DownloadPathMode.BY_SOURCE -> File(base, sanitizeFileName(site.ifBlank { "Direct" })).apply { mkdirs() }
                DownloadPathMode.BY_TYPE -> {
                    val sub = when (ext.lowercase()) {
                        "mp4", "mkv", "webm", "mov", "avi", "m3u8" -> "Videos"
                        "mp3", "m4a", "wav", "aac", "ogg", "flac" -> "Audio"
                        "jpg", "jpeg", "png", "webp", "gif" -> "Images"
                        "pdf", "doc", "docx", "xls", "xlsx", "ppt", "pptx", "txt", "md", "json", "csv" -> "Documents"
                        else -> "Others"
                    }
                    File(base, sub).apply { mkdirs() }
                }
                DownloadPathMode.BY_ASKING_ME -> base
            }
        }

        suspend fun enqueue(
            context: Context,
            info: DownloadInfoModel,
            link: MediaLink,
            customTargetDir: File? = null,
            subtitleUrl: String? = null,
            subtitleLang: String? = null,
            saveToVault: Boolean = false,
            convertToMp3: Boolean = false,
            clipStartSec: Double? = null,
            clipEndSec: Double? = null
        ): Long {
            val prefs = UniDownApp.instance.prefs
            val gson = Gson()
            val wantMp3 = convertToMp3 || (link.extension.equals("mp3", true) && link.urls.firstOrNull()?.extension?.equals("mp3", true) != true)
            val finalExt = if (wantMp3) "mp3" else link.extension
            val dir = resolveTargetDir(context, prefs.downloadPathMode.value, info.site, finalExt, customTargetDir)
            val safeName = sanitizeFileName("${info.title} ${link.quality ?: ""}".trim())
            val groupId = UUID.randomUUID().toString().hashCode()
            val outFile = File(dir, "$safeName.$finalExt")

            val entity = DownloadEntity(
                groupId = groupId,
                title = info.title,
                fileName = safeName,
                sourceUrl = info.url,
                site = info.site,
                quality = link.quality ?: "Original",
                extension = finalExt,
                thumbnailUrl = link.thumbnail ?: info.thumbnail,
                targetDir = dir.absolutePath,
                outputFilePath = outFile.absolutePath,
                urlsJson = gson.toJson(link.urls),
                commandsJson = link.commands?.let { gson.toJson(it) },
                totalBytes = link.sizeBytes ?: -1L,
                subtitleUrl = subtitleUrl,
                subtitleLang = subtitleLang,
                saveToVault = saveToVault,
                convertToMp3 = wantMp3,
                artist = info.username.ifBlank { info.site },
                clipStartSec = clipStartSec,
                clipEndSec = clipEndSec
            )
            val id = UniDownApp.instance.database.downloadDao().insert(entity)
            scheduleQueue(context)
            return id
        }

        fun scheduleQueue(context: Context) {
            val intent = Intent(context, DownloadService::class.java).apply {
                action = ACTION_PROCESS_QUEUE
            }
            context.startForegroundService(intent)
        }

        fun startById(context: Context, id: Long) {
            val intent = Intent(context, DownloadService::class.java).apply {
                action = ACTION_START_QUEUE
                putExtra(EXTRA_DOWNLOAD_ID, id)
            }
            context.startForegroundService(intent)
        }

        fun startBypassingWifiOnce(context: Context, id: Long) {
            val intent = Intent(context, DownloadService::class.java).apply {
                action = ACTION_FORCE_START_NO_WIFI
                putExtra(EXTRA_DOWNLOAD_ID, id)
            }
            context.startForegroundService(intent)
        }

        fun pauseById(context: Context, id: Long) {
            val running = activeInstance
            if (running != null) {
                running.pauseTask(id)
                return
            }
            val intent = Intent(context, DownloadService::class.java).apply {
                action = ACTION_PAUSE
                putExtra(EXTRA_DOWNLOAD_ID, id)
            }
            runCatching { context.startForegroundService(intent) }
        }

        fun cancelById(context: Context, id: Long) {
            val running = activeInstance
            if (running != null) {
                running.cancelTask(id)
                return
            }
            val intent = Intent(context, DownloadService::class.java).apply {
                action = ACTION_CANCEL
                putExtra(EXTRA_DOWNLOAD_ID, id)
            }
            runCatching { context.startForegroundService(intent) }
        }

        fun sanitizeFileName(name: String): String {
            return name.replace(Regex("[\\\\/:*?\"<>|\\n\\r]+"), "_")
                .trim()
                .ifBlank { "unidown_${System.currentTimeMillis()}" }
                .take(100)
        }

        fun selectPreferredLink(links: List<MediaLink>, preferredQuality: String): MediaLink? {
            if (links.isEmpty()) return null
            return when (preferredQuality.uppercase()) {
                "AUDIO" -> links.firstOrNull {
                    it.extension.lowercase() in setOf("m4a", "mp3", "aac", "ogg", "opus", "wav") ||
                        (it.quality?.contains("Audio", ignoreCase = true) == true)
                }
                "1080", "720", "480" -> links.firstOrNull {
                    it.quality?.contains(preferredQuality, ignoreCase = true) == true
                }
                else -> null
            } ?: links.firstOrNull()
        }

        fun uniqueFile(dir: File, fileName: String): File {
            var candidate = File(dir, fileName)
            if (!candidate.exists()) return candidate
            val dot = fileName.lastIndexOf('.')
            val base = if (dot > 0) fileName.substring(0, dot) else fileName
            val ext = if (dot > 0) fileName.substring(dot) else ""
            var i = 1
            while (candidate.exists()) {
                candidate = File(dir, "${base}_($i)$ext")
                i++
            }
            return candidate
        }
    }
}
