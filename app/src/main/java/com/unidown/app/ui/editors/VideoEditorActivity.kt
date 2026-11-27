package com.unidown.app.ui.editors

import android.net.Uri
import android.os.Bundle
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.common.MediaItem
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.PlayerView
import com.unidown.app.UniDownApp
import com.unidown.app.engine.ffmpeg.FFmpegMuxer
import com.unidown.app.engine.security.SecurityPrivacyHelper
import com.unidown.app.ui.theme.BrandTeal
import com.unidown.app.ui.theme.UniDownTheme
import kotlinx.coroutines.launch
import java.io.File

class VideoEditorActivity : AppCompatActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        SecurityPrivacyHelper.applySecureFlag(this, UniDownApp.instance.prefs.screenPrivacyEnabled.value)
        val path = intent.getStringExtra("file_path") ?: run { finish(); return }
        val file = File(path)
        if (!file.exists()) {
            Toast.makeText(this, "File not found", Toast.LENGTH_SHORT).show()
            finish()
            return
        }

        setContent {
            val themeMode by UniDownApp.instance.prefs.themeMode.collectAsState()
            val language by UniDownApp.instance.prefs.language.collectAsState()
            UniDownTheme(themeMode = themeMode, languageCode = language) {
                VideoEditorScreen(file = file, onBack = { finish() })
            }
        }
    }
}

private enum class VideoTool { TRIM, CROP, ROTATE, SPEED, GIF, AUDIO, SUBTITLES }

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun VideoEditorScreen(file: File, onBack: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var activeTool by remember { mutableStateOf(VideoTool.TRIM) }
    var durationSec by remember { mutableFloatStateOf(30f) }
    var trimRange by remember { mutableStateOf(0f..10f) }
    var selectedSpeed by remember { mutableFloatStateOf(1.5f) }
    var burnInSubtitles by remember { mutableStateOf(false) }
    var processing by remember { mutableStateOf(false) }

    val srtPickerLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            processing = true
            val outDir = file.parentFile ?: context.getExternalFilesDir(null)!!
            val mime = context.contentResolver.getType(uri)?.lowercase().orEmpty()
            val dispName = runCatching {
                context.contentResolver.query(uri, arrayOf(android.provider.OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                    if (c.moveToFirst()) c.getString(0) else null
                }
            }.getOrNull().orEmpty().lowercase()
            val subExt = when {
                dispName.endsWith(".vtt") || mime.contains("vtt") || uri.toString().lowercase().contains(".vtt") -> "vtt"
                dispName.endsWith(".ass") || mime.contains("ass") -> "ass"
                else -> "srt"
            }
            val tmpSub = File(context.cacheDir, "picked_sub_${System.currentTimeMillis()}.$subExt")
            val copyOk = runCatching {
                context.contentResolver.openInputStream(uri)?.use { input ->
                    tmpSub.outputStream().use { out -> input.copyTo(out) }
                }
                tmpSub.exists() && tmpSub.length() > 0L
            }.getOrDefault(false)
            if (!copyOk) {
                processing = false
                Toast.makeText(context, "Could not read subtitle file", Toast.LENGTH_SHORT).show()
                return@launch
            }
            val out = File(outDir, "${file.nameWithoutExtension}_sub_${System.currentTimeMillis()}.mp4")
            val res = FFmpegMuxer.addSubtitlesToVideo(file.absolutePath, tmpSub.absolutePath, out.absolutePath, burnInSubtitles)
            tmpSub.delete()
            processing = false
            res.onSuccess { saved ->
                Toast.makeText(context, "Subtitled video saved: ${saved.name}", Toast.LENGTH_LONG).show()
            }.onFailure { err ->
                Toast.makeText(context, "Subtitle failed: ${err.message}", Toast.LENGTH_LONG).show()
            }
        }
    }

    val player = remember(file.absolutePath) {
        ExoPlayer.Builder(context).build().apply {
            setMediaItem(MediaItem.fromUri(Uri.fromFile(file)))
            prepare()
            playWhenReady = true
        }
    }

    LaunchedEffect(file.absolutePath) {
        val meta = FFmpegMuxer.probeMedia(file)
        val dur = (meta.durationSec ?: 30.0).toFloat().coerceAtLeast(1f)
        durationSec = dur
        trimRange = 0f..dur
    }

    DisposableEffect(Unit) {
        onDispose { player.release() }
    }

    fun executeOp(label: String, op: suspend (File) -> Result<File>) {
        if (processing) return
        scope.launch {
            processing = true
            val outDir = file.parentFile ?: context.getExternalFilesDir(null)!!
            val res = op(outDir)
            processing = false
            res.onSuccess { out ->
                Toast.makeText(context, "$label saved: ${out.name}", Toast.LENGTH_LONG).show()
            }.onFailure { err ->
                Toast.makeText(context, "Failed: ${err.message}", Toast.LENGTH_LONG).show()
            }
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Edit: ${file.name}", maxLines = 1) },
                navigationIcon = {
                    IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "Back") }
                }
            )
        }
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .background(MaterialTheme.colorScheme.background)
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f)
                    .background(Color.Black)
            ) {
                AndroidView(
                    factory = { ctx -> PlayerView(ctx).apply { this.player = player } },
                    modifier = Modifier.fillMaxSize()
                )
                if (processing) {
                    Box(
                        modifier = Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.65f)),
                        contentAlignment = Alignment.Center
                    ) {
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            CircularProgressIndicator(color = BrandTeal)
                            Spacer(Modifier.height(10.dp))
                            Text("Processing with FFmpeg…", color = Color.White, fontWeight = FontWeight.Bold)
                        }
                    }
                }
            }

            // Tool Selector Row
            LazyRow(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                val tools = listOf(
                    VideoTool.TRIM to "Trim",
                    VideoTool.CROP to "Crop",
                    VideoTool.ROTATE to "Rotate",
                    VideoTool.SPEED to "Speed",
                    VideoTool.GIF to "To GIF",
                    VideoTool.AUDIO to "Audio",
                    VideoTool.SUBTITLES to "Subtitles"
                )
                items(tools) { (tool, name) ->
                    FilterChip(
                        selected = activeTool == tool,
                        onClick = { activeTool = tool },
                        label = { Text(name) },
                        colors = FilterChipDefaults.filterChipColors(selectedContainerColor = BrandTeal, selectedLabelColor = Color.White)
                    )
                }
            }

            // Tool Controls Panel
            Surface(
                color = MaterialTheme.colorScheme.surface,
                shape = RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.padding(16.dp)) {
                    when (activeTool) {
                        VideoTool.TRIM -> {
                            Text("Trim Range: ${"%.1f".format(trimRange.start)}s – ${"%.1f".format(trimRange.endInclusive)}s")
                            RangeSlider(
                                value = trimRange,
                                onValueChange = { trimRange = it },
                                valueRange = 0f..durationSec,
                                colors = SliderDefaults.colors(thumbColor = BrandTeal, activeTrackColor = BrandTeal)
                            )
                            Button(
                                onClick = {
                                    executeOp("Trimmed video") { dir ->
                                        val out = File(dir, "${file.nameWithoutExtension}_trim_${System.currentTimeMillis()}.mp4")
                                        FFmpegMuxer.trimMedia(file.absolutePath, out.absolutePath, trimRange.start.toDouble(), trimRange.endInclusive.toDouble())
                                    }
                                },
                                colors = ButtonDefaults.buttonColors(containerColor = BrandTeal),
                                modifier = Modifier.fillMaxWidth()
                            ) { Text("Export Trimmed MP4", color = Color.White) }
                        }

                        VideoTool.CROP -> {
                            Text("Choose Crop Aspect Ratio", fontWeight = FontWeight.Bold)
                            Spacer(Modifier.height(10.dp))
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                listOf(
                                    "1:1" to "crop=min(iw\\,ih):min(iw\\,ih)",
                                    "16:9" to "crop=min(iw\\,ih*16/9):min(ih\\,iw*9/16)",
                                    "9:16" to "crop=min(iw\\,ih*9/16):min(ih\\,iw*16/9)",
                                    "4:3" to "crop=min(iw\\,ih*4/3):min(ih\\,iw*3/4)"
                                ).forEach { (label, filter) ->
                                    Button(
                                        onClick = {
                                            executeOp("Cropped $label") { dir ->
                                                val out = File(dir, "${file.nameWithoutExtension}_crop_${System.currentTimeMillis()}.mp4")
                                                FFmpegMuxer.cropVideo(file.absolutePath, out.absolutePath, filter)
                                            }
                                        },
                                        colors = ButtonDefaults.buttonColors(containerColor = BrandTeal),
                                        modifier = Modifier.weight(1f)
                                    ) { Text(label, color = Color.White) }
                                }
                            }
                        }

                        VideoTool.ROTATE -> {
                            Text("Rotate Video", fontWeight = FontWeight.Bold)
                            Spacer(Modifier.height(10.dp))
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                listOf(90, 180, 270).forEach { deg ->
                                    Button(
                                        onClick = {
                                            executeOp("Rotated $deg°") { dir ->
                                                val out = File(dir, "${file.nameWithoutExtension}_rot${deg}_${System.currentTimeMillis()}.mp4")
                                                FFmpegMuxer.rotateVideo(file.absolutePath, out.absolutePath, deg)
                                            }
                                        },
                                        colors = ButtonDefaults.buttonColors(containerColor = BrandTeal),
                                        modifier = Modifier.weight(1f)
                                    ) { Text("${deg}°", color = Color.White) }
                                }
                            }
                        }

                        VideoTool.SPEED -> {
                            Text("Speed: ${selectedSpeed}x")
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                listOf(0.5f, 0.75f, 1.25f, 1.5f, 2.0f).forEach { sp ->
                                    FilterChip(
                                        selected = selectedSpeed == sp,
                                        onClick = { selectedSpeed = sp },
                                        label = { Text("${sp}x") }
                                    )
                                }
                            }
                            Button(
                                onClick = {
                                    executeOp("Speed ${selectedSpeed}x") { dir ->
                                        val out = File(dir, "${file.nameWithoutExtension}_${selectedSpeed}x_${System.currentTimeMillis()}.mp4")
                                        FFmpegMuxer.changeVideoSpeed(file.absolutePath, out.absolutePath, selectedSpeed)
                                    }
                                },
                                colors = ButtonDefaults.buttonColors(containerColor = BrandTeal),
                                modifier = Modifier.fillMaxWidth()
                            ) { Text("Apply Speed", color = Color.White) }
                        }

                        VideoTool.GIF -> {
                            val gifDur = (trimRange.endInclusive - trimRange.start).coerceIn(1f, 15f)
                            Text("Convert ${"%.1f".format(gifDur)}s clip to animated GIF")
                            Spacer(Modifier.height(8.dp))
                            Button(
                                onClick = {
                                    executeOp("GIF") { dir ->
                                        val out = File(dir, "${file.nameWithoutExtension}_${System.currentTimeMillis()}.gif")
                                        FFmpegMuxer.convertVideoToGif(file.absolutePath, out.absolutePath, trimRange.start.toDouble(), gifDur.toDouble())
                                    }
                                },
                                colors = ButtonDefaults.buttonColors(containerColor = BrandTeal),
                                modifier = Modifier.fillMaxWidth()
                            ) { Text("Export GIF", color = Color.White) }
                        }

                        VideoTool.AUDIO -> {
                            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                    Button(
                                        onClick = {
                                            executeOp("Muted video") { dir ->
                                                val out = File(dir, "${file.nameWithoutExtension}_muted_${System.currentTimeMillis()}.mp4")
                                                FFmpegMuxer.muteVideo(file.absolutePath, out.absolutePath)
                                            }
                                        },
                                        colors = ButtonDefaults.buttonColors(containerColor = BrandTeal),
                                        modifier = Modifier.weight(1f)
                                    ) { Text("Mute Audio", color = Color.White) }
                                    Button(
                                        onClick = {
                                            executeOp("Extracted MP3") { dir ->
                                                val out = File(dir, "${file.nameWithoutExtension}_${System.currentTimeMillis()}.mp3")
                                                FFmpegMuxer.extractAudioMp3(file.absolutePath, out.absolutePath)
                                            }
                                        },
                                        colors = ButtonDefaults.buttonColors(containerColor = BrandTeal),
                                        modifier = Modifier.weight(1f)
                                    ) { Text("Extract MP3", color = Color.White) }
                                }
                                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                    OutlinedButton(
                                        onClick = {
                                            executeOp("Music removed") { dir ->
                                                val out = File(dir, "${file.nameWithoutExtension}_vocals_${System.currentTimeMillis()}.mp4")
                                                FFmpegMuxer.removeMusicKeepVocals(file.absolutePath, out.absolutePath, isVideo = true)
                                            }
                                        },
                                        modifier = Modifier.weight(1f)
                                    ) { Text("Remove Music") }
                                    OutlinedButton(
                                        onClick = {
                                            executeOp("Vocals removed") { dir ->
                                                val out = File(dir, "${file.nameWithoutExtension}_music_${System.currentTimeMillis()}.mp4")
                                                FFmpegMuxer.removeVocalsKeepMusic(file.absolutePath, out.absolutePath, isVideo = true)
                                            }
                                        },
                                        modifier = Modifier.weight(1f)
                                    ) { Text("Remove Vocals") }
                                }
                            }
                        }

                        VideoTool.SUBTITLES -> {
                            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                Text("Add .srt or .vtt Subtitle File", fontWeight = FontWeight.Bold)
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Checkbox(
                                        checked = burnInSubtitles,
                                        onCheckedChange = { burnInSubtitles = it },
                                        colors = CheckboxDefaults.colors(checkedColor = BrandTeal)
                                    )
                                    Text(
                                        if (burnInSubtitles) "Burn-in subtitles (always visible everywhere)" else "Soft subtitle track (instant lossless remux)",
                                        style = MaterialTheme.typography.bodySmall
                                    )
                                }
                                Button(
                                    onClick = { srtPickerLauncher.launch(arrayOf("*/*")) },
                                    colors = ButtonDefaults.buttonColors(containerColor = BrandTeal),
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Icon(Icons.Rounded.Subtitles, contentDescription = null, tint = Color.White)
                                    Spacer(Modifier.width(8.dp))
                                    Text("Choose .SRT / .VTT & Add to Video", color = Color.White)
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
