package com.unidown.app.ui.folders

import android.net.Uri
import android.view.ViewGroup
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.PlayerView
import coil.compose.AsyncImage
import com.unidown.app.data.model.FileItem
import com.unidown.app.engine.files.FileManagerRepository
import com.unidown.app.engine.security.VaultCryptoHelper
import com.unidown.app.ui.common.FormatUtils
import com.unidown.app.ui.theme.BrandTeal
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MediaPreviewDialog(
    mediaItems: List<FileItem>,
    initialIndex: Int,
    onDismiss: () -> Unit,
    onOpenFullPlayer: (FileItem) -> Unit,
    onShare: (FileItem) -> Unit,
    onSaveToDevice: (FileItem) -> Unit,
    onMoveToVault: (FileItem) -> Unit,
    onDelete: (FileItem) -> Unit
) {
    if (mediaItems.isEmpty()) return
    val pagerState = rememberPagerState(
        initialPage = initialIndex.coerceIn(0, mediaItems.lastIndex),
        pageCount = { mediaItems.size }
    )
    val currentItem = mediaItems[pagerState.currentPage]

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Scaffold(
            containerColor = Color.Black,
            topBar = {
                TopAppBar(
                    colors = TopAppBarDefaults.topAppBarColors(
                        containerColor = Color.Black.copy(alpha = 0.72f),
                        titleContentColor = Color.White,
                        navigationIconContentColor = Color.White,
                        actionIconContentColor = Color.White
                    ),
                    title = {
                        val displayName = VaultCryptoHelper.displayName(currentItem.file)
                        Column {
                            Text(
                                displayName,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                style = MaterialTheme.typography.titleMedium
                            )
                            Text(
                                "${pagerState.currentPage + 1} / ${mediaItems.size} · ${FormatUtils.formatBytes(currentItem.sizeBytes)}",
                                style = MaterialTheme.typography.labelSmall,
                                color = Color.White.copy(alpha = 0.7f)
                            )
                        }
                    },
                    navigationIcon = {
                        IconButton(onClick = onDismiss) {
                            Icon(Icons.Rounded.Close, contentDescription = "Close")
                        }
                    },
                    actions = {
                        IconButton(onClick = { onOpenFullPlayer(currentItem) }) {
                            Icon(Icons.Rounded.OpenInFull, contentDescription = "Full Viewer")
                        }
                    }
                )
            },
            bottomBar = {
                Surface(color = Color.Black.copy(alpha = 0.78f)) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .navigationBarsPadding()
                            .padding(horizontal = 20.dp, vertical = 12.dp),
                        horizontalArrangement = Arrangement.SpaceEvenly,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        IconButton(onClick = { onShare(currentItem) }) {
                            Icon(Icons.Rounded.Share, contentDescription = "Share", tint = Color.White)
                        }
                        IconButton(onClick = { onSaveToDevice(currentItem) }) {
                            Icon(Icons.Rounded.SaveAlt, contentDescription = "Save to Device", tint = Color.White)
                        }
                        IconButton(onClick = { onMoveToVault(currentItem) }) {
                            Icon(Icons.Rounded.Lock, contentDescription = "Move to Vault", tint = BrandTeal)
                        }
                        IconButton(onClick = { onDelete(currentItem) }) {
                            Icon(Icons.Rounded.DeleteOutline, contentDescription = "Delete", tint = Color(0xFFFF6B6B))
                        }
                    }
                }
            }
        ) { padding ->
            HorizontalPager(
                state = pagerState,
                modifier = Modifier
                    .fillMaxSize()
                    .padding(padding)
            ) { page ->
                val item = mediaItems[page]
                val context = LocalContext.current
                val cleanName = VaultCryptoHelper.displayName(item.file)
                val cleanExt = File(cleanName).extension.lowercase()
                val isVideo = cleanExt in FileManagerRepository.VIDEO_EXTS
                val resolvedFile by produceState<File?>(
                    initialValue = if (VaultCryptoHelper.isEncryptedVaultFile(item.file)) null else item.file,
                    key1 = item.path
                ) {
                    if (VaultCryptoHelper.isEncryptedVaultFile(item.file)) {
                        value = runCatching {
                            withContext(Dispatchers.IO) { VaultCryptoHelper.decryptToEphemeralCache(context, item.file) }
                        }.getOrNull()
                    }
                }
                val fileToRender = resolvedFile
                if (fileToRender == null) {
                    Box(modifier = Modifier.fillMaxSize().background(Color.Black), contentAlignment = Alignment.Center) {
                        CircularProgressIndicator(color = BrandTeal)
                    }
                } else {
                    val renderItem = item.copy(file = fileToRender, name = cleanName, extension = cleanExt)
                    if (isVideo) {
                        InlineVideoPage(
                            item = renderItem,
                            isCurrentPage = pagerState.currentPage == page
                        )
                    } else {
                        ZoomableImagePage(item = renderItem)
                    }
                }
            }
        }
    }
}

@Composable
private fun ZoomableImagePage(item: FileItem) {
    var scale by remember(item.path) { mutableFloatStateOf(1f) }
    var offsetX by remember(item.path) { mutableFloatStateOf(0f) }
    var offsetY by remember(item.path) { mutableFloatStateOf(0f) }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black)
            .pointerInput(item.path) {
                detectTransformGestures { _, pan, zoom, _ ->
                    val nextScale = (scale * zoom).coerceIn(1f, 4f)
                    scale = nextScale
                    if (nextScale > 1f) {
                        offsetX += pan.x
                        offsetY += pan.y
                    } else {
                        offsetX = 0f
                        offsetY = 0f
                    }
                }
            },
        contentAlignment = Alignment.Center
    ) {
        AsyncImage(
            model = item.file,
            contentDescription = item.name,
            contentScale = ContentScale.Fit,
            modifier = Modifier
                .fillMaxSize()
                .graphicsLayer(
                    scaleX = scale,
                    scaleY = scale,
                    translationX = offsetX,
                    translationY = offsetY
                )
        )
    }
}

@androidx.annotation.OptIn(UnstableApi::class)
@Composable
private fun InlineVideoPage(
    item: FileItem,
    isCurrentPage: Boolean
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val player = remember(item.path) {
        val stem = item.file.nameWithoutExtension
        val subs = item.file.parentFile?.listFiles().orEmpty()
            .filter { !it.isDirectory && it.nameWithoutExtension.startsWith(stem, true) && it.extension.lowercase() in setOf("srt", "vtt") }
            .map { sub ->
                val mime = if (sub.extension.equals("vtt", true)) MimeTypes.TEXT_VTT else MimeTypes.APPLICATION_SUBRIP
                MediaItem.SubtitleConfiguration.Builder(Uri.fromFile(sub)).setMimeType(mime).build()
            }
        ExoPlayer.Builder(context).build().apply {
            setMediaItem(MediaItem.Builder().setUri(Uri.fromFile(item.file)).setSubtitleConfigurations(subs).build())
            prepare()
        }
    }

    LaunchedEffect(isCurrentPage) {
        player.playWhenReady = isCurrentPage
        if (!isCurrentPage) player.pause()
    }

    DisposableEffect(lifecycleOwner, player) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_STOP) {
                player.pause()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
            player.release()
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black),
        contentAlignment = Alignment.Center
    ) {
        AndroidView(
            modifier = Modifier.fillMaxSize(),
            factory = { ctx ->
                PlayerView(ctx).apply {
                    this.player = player
                    useController = true
                    setShowSubtitleButton(true)
                    layoutParams = ViewGroup.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.MATCH_PARENT
                    )
                }
            }
        )
    }
}
