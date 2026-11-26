package com.unidown.app

import android.app.Application
import android.app.NotificationChannel
import android.app.NotificationManager
import android.os.Build
import com.unidown.app.data.db.DownloadDatabase
import com.unidown.app.data.prefs.AppPreferences
import com.unidown.app.engine.extractor.YtDlpManager
import com.unidown.app.engine.files.FileManagerRepository
import com.unidown.app.engine.security.SecurityPrivacyHelper
import com.unidown.app.ui.settings.LauncherIconHelper
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

class UniDownApp : Application() {
    lateinit var prefs: AppPreferences
        private set

    lateinit var database: DownloadDatabase
        private set

    private val appScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    override fun onCreate() {
        super.onCreate()
        instance = this
        prefs = AppPreferences(this)
        database = DownloadDatabase.getInstance(this)
        createNotificationChannels()
        LauncherIconHelper.syncOnStartup(this, prefs.activeIconAlias.value)
        SecurityPrivacyHelper.syncNoMediaFile(this, prefs.hideFromGallery.value && !prefs.autoSaveGallery.value)
        appScope.launch {
            runCatching { com.unidown.app.engine.security.VaultCryptoHelper.clearEphemeralPreviewCache(this@UniDownApp) }
            runCatching { database.downloadDao().resetOrphanedActiveToPaused() }
            runCatching { FileManagerRepository(this@UniDownApp).purgeExpiredTrash(maxAgeDays = 30) }
        }
        YtDlpManager.initInBackground(this)
        com.unidown.app.engine.extractor.YtDlpUpdateWorker.syncSchedule(this, prefs.autoUpdateYtDlp.value)
    }

    private fun createNotificationChannels() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val nm = getSystemService(NotificationManager::class.java)
            nm.createNotificationChannel(
                NotificationChannel(
                    CHANNEL_DOWNLOADS,
                    "Downloads",
                    NotificationManager.IMPORTANCE_LOW
                ).apply {
                    description = "Active file downloads and FFmpeg stream merging"
                }
            )
            nm.createNotificationChannel(
                NotificationChannel(
                    CHANNEL_PLAYBACK,
                    "Media Playback",
                    NotificationManager.IMPORTANCE_LOW
                ).apply {
                    description = "Background audio and video playback controls"
                }
            )
        }
    }

    companion object {
        const val CHANNEL_DOWNLOADS = "unidown_downloads"
        const val CHANNEL_PLAYBACK = "unidown_playback"

        @Volatile
        lateinit var instance: UniDownApp
            private set
    }
}
