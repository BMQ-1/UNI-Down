package com.unidown.app.engine.extractor

import android.content.Context
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.unidown.app.UniDownApp
import java.util.concurrent.TimeUnit

/**
 * Optional weekly background updater for embedded yt-dlp extractors.
 */
class YtDlpUpdateWorker(
    appContext: Context,
    params: WorkerParameters
) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result {
        if (!UniDownApp.instance.prefs.autoUpdateYtDlp.value) return Result.success()
        val res = YtDlpManager.update(applicationContext)
        return if (res.isSuccess) Result.success() else Result.retry()
    }

    companion object {
        private const val WORK_NAME = "unidown_ytdlp_weekly_update"

        fun syncSchedule(context: Context, enabled: Boolean) {
            val wm = WorkManager.getInstance(context.applicationContext)
            if (!enabled) {
                wm.cancelUniqueWork(WORK_NAME)
                return
            }
            val req = PeriodicWorkRequestBuilder<YtDlpUpdateWorker>(7, TimeUnit.DAYS)
                .setConstraints(
                    Constraints.Builder()
                        .setRequiredNetworkType(NetworkType.UNMETERED)
                        .build()
                )
                .build()
            wm.enqueueUniquePeriodicWork(WORK_NAME, ExistingPeriodicWorkPolicy.KEEP, req)
        }
    }
}
