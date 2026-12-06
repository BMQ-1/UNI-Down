package com.unidown.app.ui.downloads

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.widget.Toast
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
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
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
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

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DownloadsScreen() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val dao = remember { UniDownApp.instance.database.downloadDao() }
    val allDownloads by dao.observeAll().collectAsState(initial = emptyList())
    var filter by remember { mutableStateOf(DownloadFilter.ALL) }
    var selectedInfo by remember { mutableStateOf<DownloadEntity?>(null) }

    val counts = remember(allDownloads) {
        val active = allDownloads.count {
            it.status in setOf(DownloadStatus.QUEUED, DownloadStatus.DOWNLOADING, DownloadStatus.MERGING, DownloadStatus.PAUSED)
        }
        val completed = allDownloads.count { it.status == DownloadStatus.COMPLETED }
        val failed = allDownloads.count {
            it.status == DownloadStatus.FAILED || it.status == DownloadStatus.CANCELLED
        }
        mapOf(
            DownloadFilter.ALL to allDownloads.size,
            DownloadFilter.ACTIVE to active,
            DownloadFilter.COMPLETED to completed,
            DownloadFilter.FAILED to failed
        )
    }

    val downloadingNow = remember(allDownloads) {
        allDownloads.filter { it.status == DownloadStatus.DOWNLOADING || it.status == DownloadStatus.MERGING }
    }
    val queuedCount = remember(allDownloads) {
        allDownloads.count { it.status == DownloadStatus.QUEUED }
    }
    val totalSpeed = remember(downloadingNow) {
        downloadingNow.sumOf { it.speedBytesPerSec.coerceAtLeast(0L) }
    }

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
                val labelBase = stringResource(strRes)
                val cnt = counts[f] ?: 0
                FilterChip(
                    selected = filter == f,
                    onClick = { filter = f },
                    label = {
                        Text(
                            text = if (cnt > 0) "$labelBase · $cnt" else labelBase,
                            style = MaterialTheme.typography.labelLarge.copy(fontFeatureSettings = "tnum")
                        )
                    },
                    colors = FilterChipDefaults.filterChipColors(
                        selectedContainerColor = BrandTeal,
                        selectedLabelColor = Color.White
                    )
                )
            }
        }

        AnimatedVisibility(visible = downloadingNow.isNotEmpty()) {
            Surface(
                shape = RoundedCornerShape(12.dp),
                color = BrandTeal.copy(alpha = 0.10f),
                border = BorderStroke(1.dp, BrandTeal.copy(alpha = 0.30f)),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 10.dp)
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    val mergingCount = downloadingNow.count { it.status == DownloadStatus.MERGING }
                    val dlCount = downloadingNow.size - mergingCount
                    val statusSummary = buildString {
                        if (dlCount > 0) append("$dlCount downloading")
                        if (mergingCount > 0) {
                            if (isNotEmpty()) append(" · ")
                            append("$mergingCount merging")
                        }
                        if (queuedCount > 0) {
                            if (isNotEmpty()) append(" · ")
                            append("$queuedCount queued")
                        }
                    }
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.weight(1f)) {
                        Icon(Icons.Rounded.Downloading, contentDescription = null, tint = BrandTeal, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(8.dp))
                        Text(
                            text = statusSummary,
                            style = MaterialTheme.typography.labelMedium.copy(fontFeatureSettings = "tnum"),
                            color = MaterialTheme.colorScheme.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    if (totalSpeed > 0L) {
                        Text(
                            text = "${FormatUtils.formatBytes(totalSpeed)}/s",
                            style = MaterialTheme.typography.labelMedium.copy(
                                fontWeight = FontWeight.SemiBold,
                                fontFeatureSettings = "tnum"
                            ),
                            color = BrandTeal
                        )
                    }
                }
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
        val statusColor = when (item.status) {
            DownloadStatus.COMPLETED -> SuccessGreen
            DownloadStatus.FAILED, DownloadStatus.CANCELLED -> ErrorRed
            DownloadStatus.PAUSED -> WarningOrange
            else -> BrandTeal
        }
        ModalBottomSheet(
            onDismissRequest = { selectedInfo = null },
            containerColor = MaterialTheme.colorScheme.surface
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp)
                    .padding(bottom = 24.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(
                        modifier = Modifier
                            .size(72.dp, 48.dp)
                            .clip(RoundedCornerShape(10.dp))
                            .background(MaterialTheme.colorScheme.surfaceVariant),
                        contentAlignment = Alignment.Center
                    ) {
                        if (!item.thumbnailUrl.isNullOrBlank()) {
                            AsyncImage(
                                model = item.thumbnailUrl,
                                contentDescription = null,
                                contentScale = ContentScale.Crop,
                                modifier = Modifier.fillMaxSize()
                            )
                        } else {
                            Text(
                                text = item.extension.uppercase(),
                                color = statusColor,
                                style = MaterialTheme.typography.labelLarge,
                                fontWeight = FontWeight.Bold
                            )
                        }
                    }
                    Spacer(Modifier.width(12.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = item.title,
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis
                        )
                        Spacer(Modifier.height(4.dp))
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Text(
                                text = item.site,
                                style = MaterialTheme.typography.labelMedium,
                                color = BrandTeal
                            )
                            Surface(
                                shape = RoundedCornerShape(6.dp),
                                color = statusColor.copy(alpha = 0.14f)
                            ) {
                                Text(
                                    text = item.status.name,
                                    color = statusColor,
                                    style = MaterialTheme.typography.labelSmall,
                                    fontWeight = FontWeight.SemiBold,
                                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                                )
                            }
                        }
                    }
                }

                HorizontalDivider(color = MaterialTheme.colorScheme.outline)

                DetailMetaRow("Quality", "${item.quality} · ${item.extension.uppercase()}")
                DetailMetaRow(
                    "Size",
                    if (item.totalBytes > 0) "${FormatUtils.formatBytes(item.downloadedBytes)} / ${FormatUtils.formatBytes(item.totalBytes)}"
                    else FormatUtils.formatBytes(item.downloadedBytes)
                )
                DetailMetaRow("Saved Path", item.outputFilePath)

                if (item.sourceUrl.isNotBlank()) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("Source URL", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            Text(
                                text = item.sourceUrl,
                                style = MaterialTheme.typography.bodySmall,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        IconButton(onClick = {
                            val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                            cm.setPrimaryClip(ClipData.newPlainText("URL", item.sourceUrl))
                            Toast.makeText(context, "URL copied", Toast.LENGTH_SHORT).show()
                        }) {
                            Icon(Icons.Rounded.ContentCopy, contentDescription = "Copy URL", tint = BrandTeal, modifier = Modifier.size(18.dp))
                        }
                    }
                }

                if (!item.errorMessage.isNullOrBlank()) {
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = ErrorRed.copy(alpha = 0.10f),
                        border = BorderStroke(1.dp, ErrorRed.copy(alpha = 0.30f)),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            text = friendlyDownloadError(item.errorMessage),
                            color = ErrorRed,
                            style = MaterialTheme.typography.bodySmall,
                            modifier = Modifier.padding(10.dp)
                        )
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    if (item.status in setOf(DownloadStatus.FAILED, DownloadStatus.PAUSED, DownloadStatus.CANCELLED)) {
                        Button(
                            onClick = {
                                DownloadService.startById(context, item.id)
                                selectedInfo = null
                            },
                            colors = ButtonDefaults.buttonColors(containerColor = BrandTeal),
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier.weight(1f)
                        ) {
                            Icon(Icons.Rounded.Refresh, contentDescription = null, modifier = Modifier.size(18.dp), tint = Color.White)
                            Spacer(Modifier.width(6.dp))
                            Text("Retry", color = Color.White)
                        }
                    }
                    if (item.status == DownloadStatus.COMPLETED) {
                        OutlinedButton(
                            onClick = {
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
                            },
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier.weight(1f)
                        ) {
                            Text("Save to Device", color = BrandTeal)
                        }
                        Button(
                            onClick = {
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
                            },
                            colors = ButtonDefaults.buttonColors(containerColor = BrandTeal),
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier.weight(1f)
                        ) {
                            Text(stringResource(R.string.share), color = Color.White)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun DetailMetaRow(label: String, value: String) {
    Column(modifier = Modifier.fillMaxWidth()) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Text(
            text = value,
            style = MaterialTheme.typography.bodySmall.copy(fontFeatureSettings = "tnum"),
            color = MaterialTheme.colorScheme.onSurface,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis
        )
    }
}

private fun friendlyDownloadError(raw: String): String {
    val lower = raw.lowercase()
    return when {
        lower.contains("403") -> "Blocked by host (HTTP 403) — tap Retry to re-fetch or use fallback engine."
        lower.contains("410") -> "Stream link expired (HTTP 410) — tap Retry to refresh."
        lower.contains("timeout") || lower.contains("timed out") -> "Connection timed out — tap Retry when network is stable."
        else -> raw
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
        Column(modifier = Modifier.padding(12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    modifier = Modifier
                        .size(width = 76.dp, height = 52.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .background(statusColor.copy(alpha = 0.12f)),
                    contentAlignment = Alignment.Center
                ) {
                    if (!item.thumbnailUrl.isNullOrBlank()) {
                        AsyncImage(
                            model = item.thumbnailUrl,
                            contentDescription = null,
                            contentScale = ContentScale.Crop,
                            modifier = Modifier.fillMaxSize()
                        )
                    } else {
                        Icon(
                            imageVector = when (item.extension.lowercase()) {
                                "mp3", "m4a", "aac", "ogg", "flac", "wav" -> Icons.Rounded.MusicNote
                                "jpg", "jpeg", "png", "webp", "gif" -> Icons.Rounded.Image
                                "pdf", "doc", "docx", "txt" -> Icons.Rounded.Description
                                else -> Icons.Rounded.Movie
                            },
                            contentDescription = null,
                            tint = statusColor,
                            modifier = Modifier.size(22.dp)
                        )
                    }
                    Surface(
                        shape = RoundedCornerShape(4.dp),
                        color = Color.Black.copy(alpha = 0.72f),
                        modifier = Modifier
                            .align(Alignment.BottomEnd)
                            .padding(3.dp)
                    ) {
                        Text(
                            text = item.extension.uppercase(),
                            color = Color.White,
                            fontSize = 9.sp,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.padding(horizontal = 4.dp, vertical = 1.dp)
                        )
                    }
                }
                Spacer(Modifier.width(12.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = item.title,
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Spacer(Modifier.height(2.dp))
                    Text(
                        text = "${item.site} · ${item.quality}",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }

                if (item.status in setOf(DownloadStatus.QUEUED, DownloadStatus.PAUSED, DownloadStatus.FAILED)) {
                    IconButton(onClick = onBumpPriority, modifier = Modifier.size(36.dp)) {
                        Icon(Icons.Rounded.VerticalAlignTop, contentDescription = "Move to top", tint = BrandTeal, modifier = Modifier.size(20.dp))
                    }
                }
                when (item.status) {
                    DownloadStatus.DOWNLOADING, DownloadStatus.QUEUED -> {
                        IconButton(onClick = onPause, modifier = Modifier.size(36.dp)) {
                            Icon(Icons.Rounded.Pause, contentDescription = stringResource(R.string.pause), modifier = Modifier.size(20.dp))
                        }
                    }
                    DownloadStatus.PAUSED, DownloadStatus.FAILED, DownloadStatus.CANCELLED -> {
                        if (item.status == DownloadStatus.PAUSED &&
                            item.errorMessage?.startsWith("Waiting for Wi-Fi") == true
                        ) {
                            IconButton(onClick = onForceCellular, modifier = Modifier.size(36.dp)) {
                                Icon(Icons.Rounded.CellTower, contentDescription = "Download on cellular once", tint = WarningOrange, modifier = Modifier.size(20.dp))
                            }
                        }
                        IconButton(onClick = onResume, modifier = Modifier.size(36.dp)) {
                            Icon(Icons.Rounded.PlayArrow, contentDescription = stringResource(R.string.resume), tint = BrandTeal, modifier = Modifier.size(20.dp))
                        }
                    }
                    else -> {
                        IconButton(onClick = onShowInfo, modifier = Modifier.size(36.dp)) {
                            Icon(Icons.Rounded.Info, contentDescription = "Info", modifier = Modifier.size(20.dp))
                        }
                    }
                }
                IconButton(onClick = onDelete, modifier = Modifier.size(36.dp)) {
                    Icon(Icons.Rounded.DeleteOutline, contentDescription = stringResource(R.string.delete), tint = ErrorRed, modifier = Modifier.size(20.dp))
                }
            }

            if (item.status in setOf(DownloadStatus.DOWNLOADING, DownloadStatus.MERGING, DownloadStatus.PAUSED, DownloadStatus.QUEUED)) {
                Spacer(Modifier.height(10.dp))
                if (item.status == DownloadStatus.MERGING || (item.status == DownloadStatus.DOWNLOADING && item.totalBytes <= 0)) {
                    LinearProgressIndicator(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(5.dp)
                            .clip(RoundedCornerShape(4.dp)),
                        color = statusColor
                    )
                } else {
                    LinearProgressIndicator(
                        progress = { progress },
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(5.dp)
                            .clip(RoundedCornerShape(4.dp)),
                        color = statusColor
                    )
                }
                Spacer(Modifier.height(6.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    val leftText = when (item.status) {
                        DownloadStatus.MERGING -> "Merging audio & video…"
                        DownloadStatus.QUEUED -> "Queued"
                        DownloadStatus.PAUSED -> if (item.totalBytes > 0) "Paused · ${FormatUtils.formatBytes(item.downloadedBytes)} / ${FormatUtils.formatBytes(item.totalBytes)}" else "Paused"
                        else -> if (item.totalBytes > 0) "${FormatUtils.formatBytes(item.downloadedBytes)} / ${FormatUtils.formatBytes(item.totalBytes)}" else FormatUtils.formatBytes(item.downloadedBytes)
                    }
                    val rightText = when {
                        item.status == DownloadStatus.DOWNLOADING && item.speedBytesPerSec > 0 -> {
                            val pct = if (item.totalBytes > 0) "${(progress * 100).toInt()}% · " else ""
                            val eta = FormatUtils.formatEta(item.etaMillis)
                            buildString {
                                append(pct)
                                append("${FormatUtils.formatBytes(item.speedBytesPerSec)}/s")
                                if (eta.isNotEmpty()) append(" · $eta")
                            }
                        }
                        item.status == DownloadStatus.DOWNLOADING && item.totalBytes > 0 -> "${(progress * 100).toInt()}%"
                        item.status == DownloadStatus.PAUSED -> item.errorMessage?.takeIf { it.startsWith("Waiting") } ?: "Paused"
                        else -> ""
                    }
                    Text(
                        text = leftText,
                        style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f)
                    )
                    if (rightText.isNotEmpty()) {
                        Text(
                            text = rightText,
                            style = MaterialTheme.typography.labelSmall.copy(
                                fontWeight = FontWeight.Medium,
                                fontFeatureSettings = "tnum"
                            ),
                            color = statusColor
                        )
                    }
                }
            } else if (item.status == DownloadStatus.COMPLETED) {
                Spacer(Modifier.height(8.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = if (item.totalBytes > 0) FormatUtils.formatBytes(item.totalBytes) else FormatUtils.formatBytes(item.downloadedBytes),
                        style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Rounded.CheckCircle, contentDescription = null, tint = SuccessGreen, modifier = Modifier.size(14.dp))
                        Spacer(Modifier.width(4.dp))
                        Text(
                            text = "Saved",
                            style = MaterialTheme.typography.labelSmall,
                            color = SuccessGreen,
                            fontWeight = FontWeight.Medium
                        )
                    }
                }
            }

            if (!item.errorMessage.isNullOrBlank() && item.status == DownloadStatus.FAILED) {
                Spacer(Modifier.height(8.dp))
                Surface(
                    shape = RoundedCornerShape(8.dp),
                    color = ErrorRed.copy(alpha = 0.10f),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = friendlyDownloadError(item.errorMessage),
                        color = ErrorRed,
                        style = MaterialTheme.typography.labelSmall,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 6.dp)
                    )
                }
            }
        }
    }
}
