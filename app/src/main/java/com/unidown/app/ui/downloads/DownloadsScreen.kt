package com.unidown.app.ui.downloads

import android.widget.Toast
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.unidown.app.UniDownApp
import com.unidown.app.data.db.DownloadEntity
import com.unidown.app.data.db.DownloadStatus
import com.unidown.app.engine.downloader.DownloadService
import com.unidown.app.engine.files.PublicMediaExporter
import com.unidown.app.ui.common.FormatUtils
import com.unidown.app.ui.theme.BrandTeal
import com.unidown.app.ui.theme.ErrorRed
import com.unidown.app.ui.theme.SuccessGreen
import com.unidown.app.ui.theme.WarningOrange
import com.unidown.app.R
import kotlinx.coroutines.launch
import java.io.File

private enum class DownloadFilter { ALL, ACTIVE, COMPLETED, FAILED }

@Composable
fun DownloadsScreen() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val dao = remember { UniDownApp.instance.database.downloadDao() }
    val allDownloads by dao.observeAll().collectAsState(initial = emptyList())
    var filter by remember { mutableStateOf(DownloadFilter.ALL) }
    var selectedInfo by remember { mutableStateOf<DownloadEntity?>(null) }

    val filtered = remember(allDownloads, filter) {
        when (filter) {
            DownloadFilter.ALL -> allDownloads
            DownloadFilter.ACTIVE -> allDownloads.filter {
                it.status in setOf(DownloadStatus.QUEUED, DownloadStatus.DOWNLOADING, DownloadStatus.MERGING, DownloadStatus.PAUSED)
            }
            DownloadFilter.COMPLETED -> allDownloads.filter { it.status == DownloadStatus.COMPLETED }
            DownloadFilter.FAILED -> allDownloads.filter {
                it.status == DownloadStatus.FAILED || it.status == DownloadStatus.CANCELLED
            }
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .padding(horizontal = 16.dp, vertical = 12.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = stringResource(R.string.downloads_title),
                style = MaterialTheme.typography.headlineMedium,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.weight(1f)
            )
            if (allDownloads.any { it.status == DownloadStatus.DOWNLOADING || it.status == DownloadStatus.QUEUED }) {
                IconButton(onClick = { DownloadService.pauseAll(context) }) {
                    Icon(Icons.Rounded.PauseCircleOutline, contentDescription = "Pause all")
                }
            }
            if (allDownloads.any { it.status == DownloadStatus.PAUSED }) {
                IconButton(onClick = { scope.launch { DownloadService.resumeAllPaused(context) } }) {
                    Icon(Icons.Rounded.PlayCircleOutline, contentDescription = "Resume all")
                }
            }
            if (allDownloads.any { it.status == DownloadStatus.COMPLETED }) {
                IconButton(onClick = { scope.launch { dao.deleteCompleted() } }) {
                    Icon(Icons.Rounded.ClearAll, contentDescription = "Clear completed")
                }
            }
        }

        Spacer(Modifier.height(10.dp))

        LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            val chips = listOf(
                DownloadFilter.ALL to R.string.filter_all,
                DownloadFilter.ACTIVE to R.string.filter_active,
                DownloadFilter.COMPLETED to R.string.filter_completed,
                DownloadFilter.FAILED to R.string.filter_failed
            )
            items(chips) { (f, strRes) ->
                FilterChip(
                    selected = filter == f,
                    onClick = { filter = f },
                    label = { Text(stringResource(strRes)) },
                    colors = FilterChipDefaults.filterChipColors(
                        selectedContainerColor = BrandTeal,
                        selectedLabelColor = Color.White
                    )
                )
            }
        }

        Spacer(Modifier.height(12.dp))

        AnimatedContent(
            targetState = filtered.isEmpty(),
            transitionSpec = { fadeIn(tween(180)) togetherWith fadeOut(tween(140)) },
            label = "downloads_empty_state",
            modifier = Modifier.weight(1f)
        ) { isEmpty ->
            if (isEmpty) {
                Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Icon(
                            Icons.Rounded.CloudDownload,
                            contentDescription = null,
                            modifier = Modifier.size(64.dp),
                            tint = BrandTeal.copy(alpha = 0.55f)
                        )
                        Spacer(Modifier.height(10.dp))
                        Text(
                            stringResource(R.string.empty_downloads),
                            style = MaterialTheme.typography.titleMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            } else {
                LazyColumn(
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                    contentPadding = PaddingValues(bottom = 24.dp)
                ) {
                    items(filtered, key = { it.id }) { item ->
                        val deleteAction = {
                            if (item.status == DownloadStatus.DOWNLOADING) {
                                DownloadService.cancelById(context, item.id)
                            }
                            scope.launch {
                                File(context.getExternalFilesDir(android.os.Environment.DIRECTORY_DOWNLOADS), "tmp_${item.groupId}").deleteRecursively()
                                File(context.getExternalFilesDir(android.os.Environment.DIRECTORY_DOWNLOADS), "tmp_hls_${item.groupId}").deleteRecursively()
                                File("${item.outputFilePath}.chunks").delete()
                                dao.deleteById(item.id)
                            }
                            Unit
                        }
                        val dismissState = rememberSwipeToDismissBoxState()
                        LaunchedEffect(dismissState.currentValue) {
                            if (dismissState.currentValue == SwipeToDismissBoxValue.EndToStart ||
                                dismissState.currentValue == SwipeToDismissBoxValue.StartToEnd
                            ) {
                                deleteAction()
                            }
                        }
                        SwipeToDismissBox(
                            state = dismissState,
                            modifier = Modifier.animateItem(),
                            backgroundContent = {
                                Box(
                                    modifier = Modifier
                                        .fillMaxSize()
                                        .clip(RoundedCornerShape(16.dp))
                                        .background(ErrorRed.copy(alpha = 0.16f))
                                        .padding(horizontal = 20.dp),
                                    contentAlignment = Alignment.CenterEnd
                                ) {
                                    Icon(Icons.Rounded.DeleteOutline, contentDescription = "Dismiss", tint = ErrorRed)
                                }
                            }
                        ) {
                            DownloadItemCard(
                                item = item,
                                onOpen = {
                                    if (item.status == DownloadStatus.COMPLETED) {
                                        if (item.outputFilePath.startsWith("content://")) {
                                            runCatching {
                                                val uri = android.net.Uri.parse(item.outputFilePath)
                                                val mime = context.contentResolver.getType(uri) ?: "*/*"
                                                val intent = android.content.Intent(android.content.Intent.ACTION_VIEW)
                                                    .setDataAndType(uri, mime)
                                                    .addFlags(android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION)
                                                context.startActivity(android.content.Intent.createChooser(intent, "Open with"))
                                            }.onFailure {
                                                Toast.makeText(context, "Unable to open exported file", Toast.LENGTH_SHORT).show()
                                            }
                                        } else {
                                            val f = File(item.outputFilePath)
                                            if (f.exists()) {
                                                FormatUtils.openFileWithBuiltInViewer(context, f)
                                            } else {
                                                Toast.makeText(context, "File no longer exists at saved path", Toast.LENGTH_SHORT).show()
                                            }
                                        }
                                    } else {
                                        selectedInfo = item
                                    }
                                },
                                onPause = { DownloadService.pauseById(context, item.id) },
                                onResume = { DownloadService.startById(context, item.id) },
                                onForceCellular = { DownloadService.startBypassingWifiOnce(context, item.id) },
                                onBumpPriority = {
                                    scope.launch {
                                        dao.bumpPriority(item.id, System.currentTimeMillis())
                                        if (item.status == DownloadStatus.PAUSED || item.status == DownloadStatus.QUEUED) {
                                            DownloadService.startById(context, item.id)
                                        }
                                        Toast.makeText(context, "Moved to top of queue", Toast.LENGTH_SHORT).show()
                                    }
                                },
                                onDelete = deleteAction,
                                onShowInfo = { selectedInfo = item }
                            )
                        }
                    }
                }
            }
        }
    }

    selectedInfo?.let { item ->
        AlertDialog(
            onDismissRequest = { selectedInfo = null },
            title = { Text(item.title, maxLines = 2, overflow = TextOverflow.Ellipsis) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("Site: ${item.site}")
                    Text("Quality: ${item.quality} (${item.extension.uppercase()})")
                    Text("Status: ${item.status.name}")
                    Text("Size: ${FormatUtils.formatBytes(item.downloadedBytes)} / ${FormatUtils.formatBytes(item.totalBytes)}")
                    Text("Path: ${item.outputFilePath}", style = MaterialTheme.typography.bodySmall)
                    if (!item.errorMessage.isNullOrBlank()) {
                        Text("Error: ${item.errorMessage}", color = ErrorRed)
                    }
                }
            },
            confirmButton = {
                if (item.status == DownloadStatus.COMPLETED) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        TextButton(onClick = {
                            val f = File(item.outputFilePath)
                            if (f.exists()) {
                                scope.launch {
                                    val res = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                                        PublicMediaExporter.exportToDevice(context, f, UniDownApp.instance.prefs.publicFolderName.value)
                                    }
                                    res.onSuccess { folder ->
                                        Toast.makeText(context, "Saved to $folder", Toast.LENGTH_SHORT).show()
                                    }.onFailure { err ->
                                        Toast.makeText(context, err.message ?: "Save failed", Toast.LENGTH_SHORT).show()
                                    }
                                }
                            }
                            selectedInfo = null
                        }) {
                            Text("Save to Device", color = BrandTeal)
                        }
                        TextButton(onClick = {
                            if (item.outputFilePath.startsWith("content://")) {
                                val uri = android.net.Uri.parse(item.outputFilePath)
                                val share = android.content.Intent(android.content.Intent.ACTION_SEND)
                                    .setType("*/*")
                                    .putExtra(android.content.Intent.EXTRA_STREAM, uri)
                                    .addFlags(android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION)
                                context.startActivity(android.content.Intent.createChooser(share, "Share"))
                            } else {
                                val f = File(item.outputFilePath)
                                if (f.exists()) FormatUtils.shareFile(context, f)
                            }
                            selectedInfo = null
                        }) {
                            Text(stringResource(R.string.share))
                        }
                    }
                }
            },
            dismissButton = {
                TextButton(onClick = { selectedInfo = null }) {
                    Text(stringResource(R.string.close))
                }
            }
        )
    }
}

@Composable
private fun DownloadItemCard(
    item: DownloadEntity,
    modifier: Modifier = Modifier,
    onOpen: () -> Unit,
    onPause: () -> Unit,
    onResume: () -> Unit,
    onForceCellular: () -> Unit,
    onBumpPriority: () -> Unit,
    onDelete: () -> Unit,
    onShowInfo: () -> Unit
) {
    val statusColor = when (item.status) {
        DownloadStatus.COMPLETED -> SuccessGreen
        DownloadStatus.FAILED, DownloadStatus.CANCELLED -> ErrorRed
        DownloadStatus.PAUSED -> WarningOrange
        else -> BrandTeal
    }
    val rawProgress = if (item.totalBytes > 0) {
        (item.downloadedBytes.toFloat() / item.totalBytes.toFloat()).coerceIn(0f, 1f)
    } else 0f
    val progress by animateFloatAsState(
        targetValue = rawProgress,
        animationSpec = tween(280),
        label = "dl_progress"
    )

    Surface(
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
        shadowElevation = 1.dp,
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .clickable { onOpen() }
    ) {
        Column(modifier = Modifier.padding(14.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    modifier = Modifier
                        .size(42.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .background(statusColor.copy(alpha = 0.16f)),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = item.extension.uppercase(),
                        color = statusColor,
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.Bold
                    )
                }
                Spacer(Modifier.width(12.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = item.title,
                        style = MaterialTheme.typography.titleMedium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    val subtitle = buildString {
                        append(item.quality)
                        if (item.totalBytes > 0) {
                            append(" · ")
                            append(FormatUtils.formatBytes(item.downloadedBytes))
                            append("/")
                            append(FormatUtils.formatBytes(item.totalBytes))
                        }
                        if (item.status == DownloadStatus.DOWNLOADING && item.speedBytesPerSec > 0) {
                            append(" · ${FormatUtils.formatBytes(item.speedBytesPerSec)}/s")
                            val eta = FormatUtils.formatEta(item.etaMillis)
                            if (eta.isNotEmpty()) append(" ($eta)")
                        }
                    }
                    Text(
                        text = subtitle,
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.72f),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }

                if (item.status in setOf(DownloadStatus.QUEUED, DownloadStatus.PAUSED, DownloadStatus.FAILED)) {
                    IconButton(onClick = onBumpPriority) {
                        Icon(Icons.Rounded.VerticalAlignTop, contentDescription = "Move to top", tint = BrandTeal)
                    }
                }
                when (item.status) {
                    DownloadStatus.DOWNLOADING, DownloadStatus.QUEUED -> {
                        IconButton(onClick = onPause) {
                            Icon(Icons.Rounded.Pause, contentDescription = stringResource(R.string.pause))
                        }
                    }
                    DownloadStatus.PAUSED, DownloadStatus.FAILED, DownloadStatus.CANCELLED -> {
                        if (item.status == DownloadStatus.PAUSED &&
                            item.errorMessage?.startsWith("Waiting for Wi-Fi") == true
                        ) {
                            IconButton(onClick = onForceCellular) {
                                Icon(Icons.Rounded.CellTower, contentDescription = "Download on cellular once", tint = WarningOrange)
                            }
                        }
                        IconButton(onClick = onResume) {
                            Icon(Icons.Rounded.PlayArrow, contentDescription = stringResource(R.string.resume), tint = BrandTeal)
                        }
                    }
                    else -> {
                        IconButton(onClick = onShowInfo) {
                            Icon(Icons.Rounded.Info, contentDescription = "Info")
                        }
                    }
                }
                IconButton(onClick = onDelete) {
                    Icon(Icons.Rounded.DeleteOutline, contentDescription = stringResource(R.string.delete), tint = ErrorRed)
                }
            }

            if (item.status == DownloadStatus.DOWNLOADING || item.status == DownloadStatus.MERGING) {
                Spacer(Modifier.height(10.dp))
                if (item.status == DownloadStatus.MERGING || item.totalBytes <= 0) {
                    LinearProgressIndicator(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(6.dp)),
                        color = BrandTeal
                    )
                } else {
                    LinearProgressIndicator(
                        progress = { progress },
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(6.dp)),
                        color = BrandTeal
                    )
                }
            }
            if (!item.errorMessage.isNullOrBlank() && item.status == DownloadStatus.FAILED) {
                Spacer(Modifier.height(6.dp))
                Text(
                    text = item.errorMessage,
                    color = ErrorRed,
                    style = MaterialTheme.typography.labelMedium,
                    maxLines = 2
                )
            }
        }
    }
}
