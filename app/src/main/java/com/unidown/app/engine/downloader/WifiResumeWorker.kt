package com.unidown.app.engine.downloader

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.ForegroundInfo
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.google.gson.Gson
import com.google.gson.reflect.TypeToken
import com.unidown.app.MainActivity
import com.unidown.app.R
import com.unidown.app.UniDownApp
import com.unidown.app.data.db.DownloadStatus
import com.unidown.app.data.model.MediaUrl
import com.unidown.app.engine.files.PublicMediaExporter
import com.unidown.app.engine.security.SecurityPrivacyHelper
import com.unidown.app.engine.security.SiteCookieStore
import java.io.File

class WifiResumeWorker(
    appContext: Context,
    params: WorkerParameters
) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result {
        val dao = UniDownApp.instance.database.downloadDao()
        val count = dao.requeueWifiWaiting()
        if (count <= 0) return Result.success()

        // Try normal foreground service if app is foregrounded; on Android 12+ background,
        // run inside WorkManager's own ForegroundInfo so ForegroundServiceStartNotAllowedException never fires.
        val startedService = runCatching {
            DownloadService.scheduleQueue(applicationContext)
        }.isSuccess
        if (startedService) return Result.success()

        setForeground(createForegroundInfo("Resuming Wi-Fi downloads…", -1))
        val downloader = ChunkedDownloader()
        val hlsDownloader = HlsParallelDownloader()
        val gson = Gson()
        val prefs = UniDownApp.instance.prefs

        while (true) {
            val next = dao.getNextQueued() ?: break
            runCatching {
                dao.updateStatus(next.id, DownloadStatus.DOWNLOADING)
                val urls: List<MediaUrl> = gson.fromJson(next.urlsJson, object : TypeToken<List<MediaUrl>>() {}.type)
                val targetDir = File(next.targetDir).apply { mkdirs() }
                val outFile = File(next.outputFilePath)
                val u = urls.firstOrNull() ?: throw IllegalStateException("No URL")
                val cookie = SiteCookieStore(applicationContext).getCookieHeaderForUrl(u.url)
                    ?: SiteCookieStore(applicationContext).getCookieHeaderForUrl(next.sourceUrl)
                val headers = u.request?.headers.orEmpty().let { h ->
                    if (!cookie.isNullOrBlank() && h.keys.none { it.equals("Cookie", true) }) h + ("Cookie" to cookie) else h
                }
                if (urls.size == 1 && (u.url.contains(".m3u8", true) || next.extension.equals("m3u8", true))) {
                    val tmpDir = File(applicationContext.getExternalFilesDir(android.os.Environment.DIRECTORY_DOWNLOADS), "tmp_hls_${next.groupId}")
                    hlsDownloader.downloadHls(
                        m3u8Url = u.url,
                        headers = headers,
                        tempDir = tmpDir,
                        outputMp4 = outFile,
                        concurrency = prefs.parallelConnections.value,
                        isCancelled = { isStopped },
                        onProgress = { d, t, s, e -> dao.updateProgress(next.id, d, t, s, e) },
                        onMerging = { dao.updateStatus(next.id, DownloadStatus.MERGING) }
                    ).getOrThrow()
                } else {
                    downloader.downloadFile(
                        url = u.url,
                        headers = headers,
                        destFile = outFile,
                        isCancelled = { isStopped },
                        parallelChunks = prefs.parallelConnections.value
                    ) { d, t, s, e -> dao.updateProgress(next.id, d, t, s, e) }.getOrThrow()
                }
                if (prefs.stripExifEnabled.value) SecurityPrivacyHelper.stripJpegMetadata(outFile)
                dao.markCompleted(next.id, DownloadStatus.COMPLETED, outFile.absolutePath, outFile.length())
                if (prefs.autoSaveGallery.value && !prefs.hideFromGallery.value) {
                    PublicMediaExporter.exportToDevice(applicationContext, outFile, prefs.publicFolderName.value)
                }
            }.onFailure { err ->
                dao.updateStatus(next.id, DownloadStatus.FAILED, err.message ?: "Download failed")
            }
        }
        return Result.success()
    }

    private fun createForegroundInfo(title: String, progress: Int): ForegroundInfo {
        val intent = Intent(applicationContext, MainActivity::class.java).apply {
            putExtra(MainActivity.EXTRA_OPEN_TAB, "DOWNLOADS")
        }
        val pi = PendingIntent.getActivity(
            applicationContext,
            102,
            intent,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val notif = NotificationCompat.Builder(applicationContext, UniDownApp.CHANNEL_DOWNLOADS)
            .setSmallIcon(R.drawable.ic_unidown_notif)
            .setContentTitle(title)
            .setOngoing(true)
            .setProgress(100, progress.coerceAtLeast(0), progress < 0)
            .setContentIntent(pi)
            .build()
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            ForegroundInfo(4109, notif, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        } else {
            ForegroundInfo(4109, notif)
        }
    }

    companion object {
        private const val WORK_NAME = "unidown_wifi_auto_resume"

        fun schedule(context: Context) {
            val req = OneTimeWorkRequestBuilder<WifiResumeWorker>()
                .setConstraints(
                    Constraints.Builder()
                        .setRequiredNetworkType(NetworkType.UNMETERED)
                        .build()
                )
                .build()
            WorkManager.getInstance(context.applicationContext)
                .enqueueUniqueWork(WORK_NAME, ExistingWorkPolicy.REPLACE, req)
        }
    }
}
