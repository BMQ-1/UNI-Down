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
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import java.io.File
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLongArray

class DownloadService : Service() {

    private enum class CancelReason { PAUSE, CANCEL }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val taskRunner by lazy { DownloadTaskRunner(applicationContext) }
    private val activeJobs = ConcurrentHashMap<Long, Job>()
    private val cancelReasons = ConcurrentHashMap<Long, CancelReason>()
    private val queueMutex = Mutex()
    private val bypassWifiOnceIds = ConcurrentHashMap.newKeySet<Long>()
    private val quickExtractSemaphore = Semaphore(2)
    private val pendingQuickExtracts = AtomicInteger(0)

    override fun onCreate() {
        super.onCreate()
        activeInstance = this
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onTimeout(startId: Int, fgsType: Int) {
        val activeIds = activeJobs.keys.toList()
        activeIds.forEach { id ->
            cancelReasons[id] = CancelReason.PAUSE
            cancelItemNotification(id)
        }
        runBlocking(Dispatchers.IO) {
            val dao = UniDownApp.instance.database.downloadDao()
            activeIds.forEach { id ->
                runCatching { dao.updateStatus(id, DownloadStatus.PAUSED, "Timed out; tap Resume to continue") }
            }
        }
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf(startId)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        startForeground(NOTIF_ID, buildSummaryNotification("UNI-Down"))
        when (intent?.action) {
            ACTION_START_QUEUE -> {
                val id = intent.getLongExtra(EXTRA_DOWNLOAD_ID, -1L)
                if (id > 0) {
                    scope.launch {
                        queueMutex.withLock {
                            val cap = UniDownApp.instance.prefs.maxConcurrentDownloads.value
                            if (activeJobs.size < cap) startDownloadTaskLocked(id) else startNextQueuedIfRoomLocked()
                        }
                    }
                }
            }
            ACTION_FORCE_START_NO_WIFI -> {
                val id = intent.getLongExtra(EXTRA_DOWNLOAD_ID, -1L)
                if (id > 0) {
                    bypassWifiOnceIds.add(id)
                    scope.launch {
                        queueMutex.withLock {
                            startDownloadTaskLocked(id)
                        }
                    }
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

    private fun startDownloadTaskLocked(id: Long) {
        if (activeJobs.containsKey(id)) return
        cancelReasons.remove(id)
        startForeground(NOTIF_ID, buildSummaryNotification("Downloading…"))

        val job = scope.launch {
            val dao = UniDownApp.instance.database.downloadDao()
            try {
                val prefs = UniDownApp.instance.prefs
                val bypassWifi = bypassWifiOnceIds.remove(id)
                if (prefs.wifiOnlyDownloads.value && !bypassWifi && !isOnUnmeteredWifi()) {
                    dao.updateStatus(id, DownloadStatus.PAUSED, WAITING_WIFI_MSG)
                    WifiResumeWorker.schedule(applicationContext)
                    return@launch
                }
                if (prefs.scheduleWindowEnabled.value && !bypassWifi &&
                    !isWithinScheduleWindow(
                        java.util.Calendar.getInstance().get(java.util.Calendar.HOUR_OF_DAY),
                        prefs.scheduleStartHour.value,
                        prefs.scheduleEndHour.value
                    )
                ) {
                    val s = prefs.scheduleStartHour.value
                    val e = prefs.scheduleEndHour.value
                    dao.updateStatus(id, DownloadStatus.PAUSED, "Scheduled for ${s}:00–${e}:00")
                    WifiResumeWorker.schedule(applicationContext)
                    return@launch
                }
                taskRunner.runTask(
                    id = id,
                    isCancelled = { cancelReasons.containsKey(id) },
                    isExplicitCancel = { cancelReasons[id] == CancelReason.CANCEL },
                    onStatusUpdate = { title, pct -> updateItemNotification(id, title, pct) }
                )
                val finished = dao.getById(id)
                if (finished != null && finished.status == DownloadStatus.COMPLETED) {
                    postCompletionNotification(
                        id = id,
                        title = "Download Complete",
                        body = finished.title
                    )
                } else if (finished != null && finished.status == DownloadStatus.FAILED) {
                    postCompletionNotification(
                        id = id,
                        title = "Download Failed",
                        body = finished.errorMessage ?: finished.title
                    )
                }
            } finally {
                queueMutex.withLock {
                    activeJobs.remove(id)
                    cancelReasons.remove(id)
                    cancelItemNotification(id)
                    val startedNext = startNextQueuedIfRoomLocked()
                    if (activeJobs.isEmpty() && !startedNext && pendingQuickExtracts.get() == 0) {
                        stopForeground(STOP_FOREGROUND_REMOVE)
                        stopSelf()
                    }
                }
            }
        }
        activeJobs[id] = job
    }

    private fun processQueue() {
        scope.launch {
            queueMutex.withLock {
                val started = startNextQueuedIfRoomLocked()
                if (activeJobs.isEmpty() && !started && pendingQuickExtracts.get() == 0) {
                    stopForeground(STOP_FOREGROUND_REMOVE)
                    stopSelf()
                }
            }
        }
    }

    private suspend fun startNextQueuedIfRoomLocked(): Boolean {
        val cap = UniDownApp.instance.prefs.maxConcurrentDownloads.value
        val dao = UniDownApp.instance.database.downloadDao()
        var startedAny = false
        while (activeJobs.size < cap) {
            val next = dao.getNextQueued() ?: break
            if (activeJobs.containsKey(next.id)) break
            dao.updateStatus(next.id, DownloadStatus.DOWNLOADING)
            startDownloadTaskLocked(next.id)
            startedAny = true
        }
        return startedAny
    }

    private fun isOnUnmeteredWifi(): Boolean {
        val cm = getSystemService(ConnectivityManager::class.java) ?: return true
        val net = cm.activeNetwork ?: return false
        val caps = cm.getNetworkCapabilities(net) ?: return false
        return caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) ||
            caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET)
    }

    private fun pauseTask(id: Long) {
        cancelReasons[id] = CancelReason.PAUSE
        cancelItemNotification(id)
        scope.launch {
            UniDownApp.instance.database.downloadDao().updateStatus(id, DownloadStatus.PAUSED)
        }
    }

    private fun cancelTask(id: Long) {
        cancelReasons[id] = CancelReason.CANCEL
        cancelItemNotification(id)
        scope.launch {
            val dao = UniDownApp.instance.database.downloadDao()
            val entity = dao.getById(id)
            dao.updateStatus(id, DownloadStatus.CANCELLED)
            if (entity != null) {
                File(getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS), "tmp_${entity.groupId}").deleteRecursively()
                File(getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS), "tmp_hls_${entity.groupId}").deleteRecursively()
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

    private fun postCompletionNotification(id: Long, title: String, body: String) {
        val nm = getSystemService(android.app.NotificationManager::class.java)
        val openIntent = Intent(this, MainActivity::class.java).apply {
            putExtra(MainActivity.EXTRA_OPEN_TAB, "DOWNLOADS")
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val pi = PendingIntent.getActivity(
            this,
            30000 + (id % 10000).toInt(),
            openIntent,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val n = NotificationCompat.Builder(this, UniDownApp.CHANNEL_DOWNLOADS)
            .setSmallIcon(R.drawable.ic_unidown_notif)
            .setColor(NOTIF_BRAND_COLOR)
            .setContentTitle(title)
            .setContentText(body)
            .setStyle(NotificationCompat.BigTextStyle().bigText(body))
            .setAutoCancel(true)
            .setContentIntent(pi)
            .build()
        nm.notify(NOTIF_DONE_BASE + (id % 10000).toInt(), n)
    }

    private fun postAlertNotification(title: String, body: String, intent: Intent) {
        val nm = getSystemService(android.app.NotificationManager::class.java)
        val pi = PendingIntent.getActivity(this, 42, intent, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val n = NotificationCompat.Builder(this, UniDownApp.CHANNEL_DOWNLOADS)
            .setSmallIcon(R.drawable.ic_unidown_notif)
            .setColor(NOTIF_BRAND_COLOR)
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
            .setColor(NOTIF_BRAND_COLOR)
            .setContentTitle("UNI-Down")
            .setContentText(statusText)
            .setGroup(GROUP_DOWNLOADS)
            .setGroupSummary(true)
            .setOnlyAlertOnce(true)
            .setOngoing(true)
            .setContentIntent(pi)
            .build()
    }

    private fun buildItemNotification(id: Long, title: String, progress: Int): Notification {
        val openIntent = Intent(this, MainActivity::class.java).apply {
            putExtra(MainActivity.EXTRA_OPEN_TAB, "DOWNLOADS")
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val reqBase = (id % 10000).toInt() * 4
        val openPi = PendingIntent.getActivity(this, reqBase + 1, openIntent, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)

        val pauseIntent = Intent(this, DownloadService::class.java).apply {
            action = ACTION_PAUSE
            putExtra(EXTRA_DOWNLOAD_ID, id)
        }
        val pausePi = PendingIntent.getForegroundService(this, reqBase + 2, pauseIntent, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)

        val cancelIntent = Intent(this, DownloadService::class.java).apply {
            action = ACTION_CANCEL
            putExtra(EXTRA_DOWNLOAD_ID, id)
        }
        val cancelPi = PendingIntent.getForegroundService(this, reqBase + 3, cancelIntent, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)

        return NotificationCompat.Builder(this, UniDownApp.CHANNEL_DOWNLOADS)
            .setSmallIcon(R.drawable.ic_unidown_notif)
            .setColor(NOTIF_BRAND_COLOR)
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
        private const val NOTIF_DONE_BASE = 16000
        private const val NOTIF_BRAND_COLOR = 0xFF579594.toInt()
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
            val safeName = formatFileName(
                template = prefs.filenameTemplate.value,
                title = info.title,
                uploader = info.username,
                quality = link.quality ?: "",
                site = info.site
            )
            val groupId = UUID.randomUUID().toString().hashCode()
            val outFile = uniqueFile(dir, "$safeName.$finalExt")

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
            CoroutineScope(Dispatchers.IO).launch {
                runCatching { UniDownApp.instance.database.downloadDao().updateStatus(id, DownloadStatus.PAUSED) }
            }
        }

        fun cancelById(context: Context, id: Long) {
            val running = activeInstance
            if (running != null) {
                running.cancelTask(id)
                return
            }
            CoroutineScope(Dispatchers.IO).launch {
                runCatching {
                    val dao = UniDownApp.instance.database.downloadDao()
                    val entity = dao.getById(id)
                    dao.updateStatus(id, DownloadStatus.CANCELLED)
                    if (entity != null) {
                        File(context.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS), "tmp_${entity.groupId}").deleteRecursively()
                        File(context.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS), "tmp_hls_${entity.groupId}").deleteRecursively()
                        File("${entity.outputFilePath}.chunks").delete()
                    }
                }
            }
        }

        fun sanitizeFileName(name: String): String {
            return name.replace(Regex("[\\\\/:*?\"<>|\\n\\r]+"), "_")
                .trim()
                .ifBlank { "unidown_${System.currentTimeMillis()}" }
                .take(100)
        }

        fun formatFileName(
            template: String,
            title: String,
            uploader: String,
            quality: String,
            site: String
        ): String {
            val rendered = template
                .replace("{title}", title.ifBlank { "Media" })
                .replace("{uploader}", uploader.ifBlank { site })
                .replace("{quality}", quality)
                .replace("{site}", site)
                .replace(Regex("\\(\\s*\\)|\\[\\s*]"), "")
                .replace(Regex("\\s{2,}"), " ")
                .trim()
            return sanitizeFileName(rendered)
        }

        fun isWithinScheduleWindow(hourOfDay: Int, startHour: Int, endHour: Int): Boolean {
            return if (startHour == endHour) true
            else if (startHour < endHour) hourOfDay in startHour until endHour
            else hourOfDay >= startHour || hourOfDay < endHour
        }

        fun pauseAll(context: Context) {
            activeInstance?.let { svc ->
                svc.activeJobs.keys.forEach { svc.pauseTask(it) }
            }
        }

        suspend fun resumeAllPaused(context: Context) {
            val dao = UniDownApp.instance.database.downloadDao()
            val paused = dao.getPaused()
            if (paused.isEmpty()) return
            paused.forEach { dao.updateStatus(it.id, DownloadStatus.QUEUED, null) }
            scheduleQueue(context)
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
