package com.unidown.app.ui.player

import android.app.PictureInPictureParams
import android.content.ComponentName
import android.content.res.Configuration
import android.media.AudioManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.util.Rational
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.appcompat.app.AppCompatActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.VolumeOff
import androidx.compose.material.icons.automirrored.rounded.VolumeUp
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.MimeTypes
import androidx.media3.common.Player
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import androidx.media3.ui.PlayerView
import com.unidown.app.UniDownApp
import com.unidown.app.engine.files.FileManagerRepository
import com.unidown.app.engine.security.SecurityPrivacyHelper
import com.unidown.app.ui.common.FormatUtils
import com.unidown.app.ui.theme.BrandTeal
import com.unidown.app.ui.theme.DarkBackground
import com.unidown.app.ui.theme.UniDownTheme
import kotlinx.coroutines.delay
import java.io.File

class MediaPlayerActivity : AppCompatActivity() {
    private var isInPip by mutableStateOf(false)
    private var activeController: MediaController? = null
    private var isAudioOnlyFile = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        SecurityPrivacyHelper.applySecureFlag(this, UniDownApp.instance.prefs.screenPrivacyEnabled.value)
        val filePath = intent.getStringExtra("file_path") ?: run { finish(); return }
        val file = File(filePath)
        if (!file.exists() || !SecurityPrivacyHelper.isSafeUserFile(this, file)) {
            finish()
            return
        }
        val isAudioOnly = file.extension.lowercase() in FileManagerRepository.AUDIO_EXTS
        isAudioOnlyFile = isAudioOnly

        setContent {
            val prefs = UniDownApp.instance.prefs
            val themeMode by prefs.themeMode.collectAsState()
            val language by prefs.language.collectAsState()
            val skipSec by prefs.skipSeconds.collectAsState()
            val gesturesEnabled by prefs.gesturesEnabled.collectAsState()
            val pipEnabled by prefs.pipEnabled.collectAsState()

            UniDownTheme(themeMode = themeMode, languageCode = language) {
                MediaPlayerScreen(
                    file = file,
                    isAudioOnly = isAudioOnly,
                    skipSeconds = skipSec,
                    gesturesEnabled = gesturesEnabled,
                    pipEnabled = pipEnabled,
                    isInPip = isInPip,
                    onEnterPip = {
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && !isAudioOnly) {
                            enterPictureInPictureMode(
                                PictureInPictureParams.Builder()
                                    .setAspectRatio(Rational(16, 9))
                                    .build()
                            )
                        }
                    },
                    onAdjustBrightness = { delta ->
                        val lp = window.attributes
                        val current = if (lp.screenBrightness < 0f) 0.5f else lp.screenBrightness
                        lp.screenBrightness = (current + delta).coerceIn(0.05f, 1.0f)
                        window.attributes = lp
                    },
                    onControllerReady = { activeController = it },
                    onBack = {
                        activeController?.pause()
                        activeController?.stop()
                        finish()
                    }
                )
            }
        }
    }

    override fun onDestroy() {
        activeController?.pause()
        activeController?.release()
        activeController = null
        super.onDestroy()
    }

    override fun onUserLeaveHint() {
        super.onUserLeaveHint()
        if (!isAudioOnlyFile && UniDownApp.instance.prefs.pipEnabled.value && Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            enterPictureInPictureMode(
                PictureInPictureParams.Builder()
                    .setAspectRatio(Rational(16, 9))
                    .build()
            )
        }
    }

    override fun onStop() {
        super.onStop()
        if (isFinishing) {
            activeController?.pause()
            activeController?.stop()
        } else if (!isAudioOnlyFile && !isInPip) {
            // Pause video when leaving without PiP so audio does not keep playing invisibly
            activeController?.pause()
        }
    }

    override fun onPictureInPictureModeChanged(isInPictureInPictureMode: Boolean, newConfig: Configuration) {
        super.onPictureInPictureModeChanged(isInPictureInPictureMode, newConfig)
        isInPip = isInPictureInPictureMode
    }
}

@Composable
private fun MediaPlayerScreen(
    file: File,
    isAudioOnly: Boolean,
    skipSeconds: Int,
    gesturesEnabled: Boolean,
    pipEnabled: Boolean,
    isInPip: Boolean,
    onEnterPip: () -> Unit,
    onAdjustBrightness: (Float) -> Unit,
    onControllerReady: (MediaController?) -> Unit,
    onBack: () -> Unit
) {
    val context = LocalContext.current
    val audioManager = remember { context.getSystemService(AudioManager::class.java) }

    var controller by remember { mutableStateOf<MediaController?>(null) }
    var isPlaying by remember { mutableStateOf(true) }
    var positionMs by remember { mutableLongStateOf(0L) }
    var durationMs by remember { mutableLongStateOf(0L) }
    var speed by remember { mutableFloatStateOf(1.0f) }
    var repeatOne by remember { mutableStateOf(false) }
    var childLocked by remember { mutableStateOf(false) }
    var showControls by remember { mutableStateOf(true) }
    var isMuted by remember { mutableStateOf(false) }
    var subtitlesEnabled by remember { mutableStateOf(true) }

    val sidecarSubtitles = remember(file.absolutePath) {
        val stem = file.nameWithoutExtension
        file.parentFile?.listFiles().orEmpty()
            .filter {
                !it.isDirectory &&
                    it.nameWithoutExtension.startsWith(stem, ignoreCase = true) &&
                    it.extension.lowercase() in setOf("srt", "vtt")
            }
            .map { sub ->
                val mime = if (sub.extension.equals("vtt", true)) MimeTypes.TEXT_VTT else MimeTypes.APPLICATION_SUBRIP
                val lang = sub.nameWithoutExtension.removePrefix(stem).trim('.', '_', '-').ifBlank { "sub" }
                MediaItem.SubtitleConfiguration.Builder(Uri.fromFile(sub))
                    .setMimeType(mime)
                    .setLanguage(lang)
                    .setSelectionFlags(C.SELECTION_FLAG_DEFAULT)
                    .build()
            }
    }

    DisposableEffect(file.absolutePath) {
        val token = SessionToken(context, ComponentName(context, PlaybackService::class.java))
        val future = MediaController.Builder(context, token).buildAsync()
        future.addListener({
            val mc = future.get()
            controller = mc
            onControllerReady(mc)
            val item = MediaItem.Builder()
                .setUri(Uri.fromFile(file))
                .setSubtitleConfigurations(sidecarSubtitles)
                .setMediaMetadata(MediaMetadata.Builder().setTitle(file.nameWithoutExtension).build())
                .build()
            mc.setMediaItem(item)
            mc.prepare()
            mc.play()
            mc.addListener(object : Player.Listener {
                override fun onIsPlayingChanged(playing: Boolean) {
                    isPlaying = playing
                }
            })
        }, ContextCompat.getMainExecutor(context))

        onDispose {
            MediaController.releaseFuture(future)
        }
    }

    LaunchedEffect(controller) {
        while (true) {
            controller?.let { mc ->
                positionMs = mc.currentPosition.coerceAtLeast(0L)
                durationMs = mc.duration.coerceAtLeast(0L)
            }
            delay(300)
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black)
            .pointerInput(childLocked, gesturesEnabled) {
                detectTapGestures(
                    onTap = { if (!childLocked) showControls = !showControls },
                    onLongPress = {
                        if (gesturesEnabled && !childLocked) {
                            isMuted = !isMuted
                            controller?.volume = if (isMuted) 0f else 1f
                        }
                    }
                )
            }
            .pointerInput(childLocked, gesturesEnabled) {
                if (gesturesEnabled && !childLocked) {
                    detectDragGestures { change, dragAmount ->
                        change.consume()
                        val isLeftSide = change.position.x < size.width / 2f
                        if (isLeftSide) {
                            onAdjustBrightness(-dragAmount.y / 600f)
                        } else if (dragAmount.y < -20f) {
                            audioManager?.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_RAISE, 0)
                        } else if (dragAmount.y > 20f) {
                            audioManager?.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_LOWER, 0)
                        }
                    }
                }
            }
    ) {
        if (isAudioOnly) {
            // Audio Visualizer / Cover View
            Box(
                modifier = Modifier.fillMaxSize().background(DarkBackground),
                contentAlignment = Alignment.Center
            ) {
                Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.padding(24.dp)) {
                    Box(
                        modifier = Modifier
                            .size(150.dp)
                            .clip(CircleShape)
                            .background(BrandTeal.copy(alpha = 0.2f)),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(Icons.Rounded.MusicNote, contentDescription = null, tint = BrandTeal, modifier = Modifier.size(72.dp))
                    }
                    Spacer(Modifier.height(20.dp))
                    Text(file.nameWithoutExtension, color = Color.White, style = MaterialTheme.typography.titleLarge, maxLines = 2)
                }
            }
        } else {
            AndroidView(
                factory = { ctx ->
                    PlayerView(ctx).apply {
                        useController = false
                    }
                },
                update = { pv -> pv.player = controller },
                modifier = Modifier.fillMaxSize()
            )
        }

        if (!isInPip && childLocked) {
            IconButton(
                onClick = { childLocked = false },
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .statusBarsPadding()
                    .padding(16.dp)
                    .clip(CircleShape)
                    .background(Color.Black.copy(alpha = 0.6f))
            ) {
                Icon(Icons.Rounded.Lock, contentDescription = "Unlock", tint = BrandTeal)
            }
        }

        if (!isInPip && !childLocked && showControls) {
            // Top bar
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(Color.Black.copy(alpha = 0.48f))
                    .statusBarsPadding()
                    .padding(horizontal = 8.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                IconButton(onClick = onBack) {
                    Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "Back", tint = Color.White)
                }
                Text(
                    text = file.name,
                    color = Color.White,
                    style = MaterialTheme.typography.titleMedium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
                if (pipEnabled && !isAudioOnly) {
                    IconButton(onClick = onEnterPip) {
                        Icon(Icons.Rounded.PictureInPictureAlt, contentDescription = "PiP", tint = Color.White)
                    }
                }
                IconButton(onClick = { childLocked = true }) {
                    Icon(Icons.Rounded.LockOpen, contentDescription = "Child Lock", tint = Color.White)
                }
            }

            // Center Playback Controls
            Row(
                modifier = Modifier.align(Alignment.Center),
                horizontalArrangement = Arrangement.spacedBy(28.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                IconButton(
                    onClick = { controller?.seekTo((positionMs - skipSecFrom(skipSeconds)).coerceAtLeast(0L)) },
                    modifier = Modifier.size(52.dp).clip(CircleShape).background(Color.Black.copy(alpha = 0.45f))
                ) {
                    Icon(Icons.Rounded.Replay10, contentDescription = "Rewind", tint = Color.White, modifier = Modifier.size(32.dp))
                }

                IconButton(
                    onClick = {
                        controller?.let { if (it.isPlaying) it.pause() else it.play() }
                    },
                    modifier = Modifier.size(68.dp).clip(CircleShape).background(BrandTeal)
                ) {
                    Icon(
                        if (isPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                        contentDescription = "Play/Pause",
                        tint = Color.White,
                        modifier = Modifier.size(40.dp)
                    )
                }

                IconButton(
                    onClick = { controller?.seekTo((positionMs + skipSecFrom(skipSeconds)).coerceAtMost(durationMs)) },
                    modifier = Modifier.size(52.dp).clip(CircleShape).background(Color.Black.copy(alpha = 0.45f))
                ) {
                    Icon(Icons.Rounded.Forward10, contentDescription = "Forward", tint = Color.White, modifier = Modifier.size(32.dp))
                }
            }

            // Bottom Scrub Bar & Speed/Repeat Controls
            Column(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth()
                    .background(Color.Black.copy(alpha = 0.55f))
                    .navigationBarsPadding()
                    .padding(horizontal = 16.dp, vertical = 10.dp)
            ) {
                Slider(
                    value = if (durationMs > 0) positionMs.toFloat() / durationMs.toFloat() else 0f,
                    onValueChange = { frac ->
                        if (durationMs > 0) controller?.seekTo((frac * durationMs).toLong())
                    },
                    colors = SliderDefaults.colors(thumbColor = BrandTeal, activeTrackColor = BrandTeal)
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        "${FormatUtils.formatDuration(positionMs / 1000.0)} / ${FormatUtils.formatDuration(durationMs / 1000.0)}",
                        color = Color.White,
                        style = MaterialTheme.typography.labelMedium,
                        modifier = Modifier.weight(1f)
                    )
                    TextButton(onClick = {
                        val speeds = listOf(0.5f, 1.0f, 1.25f, 1.5f, 2.0f)
                        val next = speeds[(speeds.indexOf(speed) + 1) % speeds.size]
                        speed = next
                        controller?.setPlaybackSpeed(next)
                    }) {
                        Text("${speed}x", color = BrandTeal, fontWeight = FontWeight.Bold)
                    }
                    if (!isAudioOnly) {
                        IconButton(onClick = {
                            val next = !subtitlesEnabled
                            subtitlesEnabled = next
                            controller?.let { mc ->
                                mc.trackSelectionParameters = mc.trackSelectionParameters
                                    .buildUpon()
                                    .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, !next)
                                    .build()
                            }
                        }) {
                            Icon(
                                Icons.Rounded.ClosedCaption,
                                contentDescription = "Toggle Subtitles",
                                tint = if (subtitlesEnabled) BrandTeal else Color.White.copy(alpha = 0.6f)
                            )
                        }
                    }
                    IconButton(onClick = {
                        repeatOne = !repeatOne
                        controller?.repeatMode = if (repeatOne) Player.REPEAT_MODE_ONE else Player.REPEAT_MODE_OFF
                    }) {
                        Icon(
                            if (repeatOne) Icons.Rounded.RepeatOne else Icons.Rounded.Repeat,
                            contentDescription = "Repeat",
                            tint = if (repeatOne) BrandTeal else Color.White
                        )
                    }
                    IconButton(onClick = {
                        isMuted = !isMuted
                        controller?.volume = if (isMuted) 0f else 1f
                    }) {
                        Icon(
                            if (isMuted) Icons.AutoMirrored.Rounded.VolumeOff else Icons.AutoMirrored.Rounded.VolumeUp,
                            contentDescription = "Mute",
                            tint = if (isMuted) Color.Red else Color.White
                        )
                    }
                }
            }
        }
    }
}

private fun skipSecFrom(sec: Int): Long = sec * 1000L
