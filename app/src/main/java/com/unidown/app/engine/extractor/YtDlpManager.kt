package com.unidown.app.engine.extractor

import android.content.Context
import com.yausername.youtubedl_android.YoutubeDL
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

enum class EngineInitState { IDLE, UNPACKING, READY, FAILED }

/**
 * Coordinates one-time initialization, version reporting, and in-app updates
 * for the embedded `youtubedl-android` (yt-dlp + Python runtime).
 */
object YtDlpManager {

    private val initMutex = Mutex()
    private val backgroundScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    @Volatile
    private var initialized = false

    private val _initState = MutableStateFlow(EngineInitState.IDLE)
    val initState: StateFlow<EngineInitState> = _initState.asStateFlow()

    fun initInBackground(context: Context) {
        val appContext = context.applicationContext
        backgroundScope.launch {
            ensureInitialized(appContext)
        }
    }

    suspend fun ensureInitialized(context: Context): Result<Unit> = withContext(Dispatchers.IO) {
        if (initialized) return@withContext Result.success(Unit)
        initMutex.withLock {
            if (initialized) return@withContext Result.success(Unit)
            _initState.value = EngineInitState.UNPACKING
            val res = runCatching {
                YoutubeDL.getInstance().init(context.applicationContext)
                initialized = true
            }
            _initState.value = if (res.isSuccess) EngineInitState.READY else EngineInitState.FAILED
            res
        }
    }

    fun getVersion(context: Context): String? {
        return try {
            YoutubeDL.getInstance().version(context.applicationContext)
        } catch (_: Throwable) {
            null
        }
    }

    suspend fun update(
        context: Context,
        channel: YoutubeDL.UpdateChannel = YoutubeDL.UpdateChannel.STABLE
    ): Result<YoutubeDL.UpdateStatus?> = withContext(Dispatchers.IO) {
        val initRes = ensureInitialized(context)
        if (initRes.isFailure) {
            return@withContext Result.failure(initRes.exceptionOrNull() ?: IllegalStateException("YoutubeDL init failed"))
        }
        runCatching {
            YoutubeDL.getInstance().updateYoutubeDL(context.applicationContext, channel)
        }
    }
}
