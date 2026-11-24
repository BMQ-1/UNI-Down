package com.unidown.app.ui.instagram

import android.content.Intent
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.CircleShape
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import coil.compose.AsyncImage
import com.unidown.app.data.model.DownloadInfoModel
import com.unidown.app.data.model.MediaLink
import com.unidown.app.data.model.MediaUrl
import com.unidown.app.data.model.UrlRequest
import com.unidown.app.engine.downloader.DownloadService
import com.unidown.app.engine.instagram.IgMediaType
import com.unidown.app.engine.instagram.IgProfilePage
import com.unidown.app.engine.instagram.IgProfilePost
import com.unidown.app.engine.instagram.InstagramExtractor
import com.unidown.app.engine.instagram.InstagramLoginRequiredException
import com.unidown.app.ui.theme.BrandTeal
import com.unidown.app.ui.theme.ErrorRed
import kotlinx.coroutines.launch

/**
 * Interactive Instagram Profile & Stories browser modeled on InstaDownload 3.1.0-stories:
 * lets users browse profile grids, filter by Photos/Videos/Carousels/caption,
 * grab the profile avatar or active Stories, and batch-download selected posts.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun InstagramProfileDialog(
    username: String,
    extractor: InstagramExtractor,
    onDismiss: () -> Unit,
    onStoriesLoaded: (DownloadInfoModel) -> Unit,
    onNavigateToDownloads: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var posts by remember { mutableStateOf<List<IgProfilePost>>(emptyList()) }
    var avatarUrl by remember { mutableStateOf<String?>(null) }
    var nextCursor by remember { mutableStateOf<String?>(null) }
    var isLoading by remember { mutableStateOf(true) }
    var isBatchDownloading by remember { mutableStateOf(false) }
    var errorMsg by remember { mutableStateOf<String?>(null) }

    var selectedCodes by remember { mutableStateOf<Set<String>>(emptySet()) }
    var typeFilter by remember { mutableStateOf<IgMediaType?>(null) }
    var captionQuery by remember { mutableStateOf("") }

    fun loadPage(cursor: String?) {
        scope.launch {
            isLoading = true
            errorMsg = null
            extractor.loadProfilePage(username, cursor)
                .onSuccess { page: IgProfilePage ->
                    posts = if (cursor == null) page.posts else (posts + page.posts).distinctBy { it.shortCode }
                    nextCursor = page.nextCursor
                    if (page.avatarUrl != null) avatarUrl = page.avatarUrl
                }
                .onFailure { err ->
                    errorMsg = err.message ?: "Failed to load profile"
                }
            isLoading = false
        }
    }

    LaunchedEffect(username) {
        loadPage(null)
    }

    val filteredPosts = remember(posts, typeFilter, captionQuery) {
        posts.filter { post ->
            val matchesType = typeFilter == null || post.mediaType == typeFilter
            val matchesCaption = captionQuery.isBlank() ||
                post.caption.contains(captionQuery, ignoreCase = true) ||
                post.shortCode.contains(captionQuery, ignoreCase = true)
            matchesType && matchesCaption
        }
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Surface(
            modifier = Modifier
                .fillMaxSize()
                .padding(10.dp),
            shape = RoundedCornerShape(22.dp),
            color = MaterialTheme.colorScheme.background
        ) {
            Column(modifier = Modifier.fillMaxSize()) {
                // Header
                TopAppBar(
                    title = {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            if (!avatarUrl.isNullOrBlank()) {
                                AsyncImage(
                                    model = avatarUrl,
                                    contentDescription = null,
                                    contentScale = ContentScale.Crop,
                                    modifier = Modifier
                                        .size(34.dp)
                                        .clip(CircleShape)
                                )
                                Spacer(Modifier.width(10.dp))
                            }
                            Column {
                                Text("@$username", fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Text(
                                    "${posts.size} posts loaded",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = BrandTeal
                                )
                            }
                        }
                    },
                    navigationIcon = {
                        IconButton(onClick = onDismiss) {
                            Icon(Icons.Rounded.Close, contentDescription = "Close")
                        }
                    },
                    actions = {
                        // Download Avatar directly
                        if (!avatarUrl.isNullOrBlank()) {
                            IconButton(onClick = {
                                val pic = avatarUrl!!
                                scope.launch {
                                    val info = DownloadInfoModel(
                                        title = "${username}_avatar",
                                        site = "Instagram",
                                        url = "https://www.instagram.com/$username/",
                                        username = username,
                                        thumbnail = pic,
                                        links = listOf(
                                            MediaLink(
                                                quality = "Avatar JPG",
                                                extension = "jpg",
                                                thumbnail = pic,
                                                urls = listOf(MediaUrl(url = pic, extension = "jpg"))
                                            )
                                        )
                                    )
                                    DownloadService.enqueue(context, info, info.links.first())
                                    Toast.makeText(context, "Avatar added to Downloads", Toast.LENGTH_SHORT).show()
                                }
                            }) {
                                Icon(Icons.Rounded.AccountCircle, contentDescription = "Save Avatar", tint = BrandTeal)
                            }
                        }
                        // Fetch Stories for @username
                        TextButton(onClick = {
                            scope.launch {
                                extractor.fetchUserStoriesDirect(username)
                                    .onSuccess { storiesInfo ->
                                        onDismiss()
                                        onStoriesLoaded(storiesInfo)
                                    }
                                    .onFailure { err ->
                                        if (err is InstagramLoginRequiredException) {
                                            Toast.makeText(context, err.message, Toast.LENGTH_LONG).show()
                                            context.startActivity(Intent(context, InstagramLoginActivity::class.java))
                                        } else {
                                            Toast.makeText(context, err.message ?: "No stories available", Toast.LENGTH_LONG).show()
                                        }
                                    }
                            }
                        }) {
                            Icon(Icons.Rounded.AutoStories, contentDescription = null, modifier = Modifier.size(18.dp), tint = BrandTeal)
                            Spacer(Modifier.width(4.dp))
                            Text("Stories", color = BrandTeal)
                        }
                    }
                )

                // Caption search + filter chips
                Column(modifier = Modifier.padding(horizontal = 14.dp)) {
                    OutlinedTextField(
                        value = captionQuery,
                        onValueChange = { captionQuery = it },
                        placeholder = { Text("Filter by caption, #hashtag, or @mention…") },
                        singleLine = true,
                        leadingIcon = { Icon(Icons.Rounded.Search, contentDescription = null) },
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.fillMaxWidth()
                    )

                    Spacer(Modifier.height(8.dp))

                    Row(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        val filters = listOf(
                            null to "All",
                            IgMediaType.VIDEO to "Videos",
                            IgMediaType.CAROUSEL to "Carousels",
                            IgMediaType.PHOTO to "Photos"
                        )
                        filters.forEach { (type, label) ->
                            FilterChip(
                                selected = typeFilter == type,
                                onClick = { typeFilter = type },
                                label = { Text(label, fontSize = 12.sp) },
                                colors = FilterChipDefaults.filterChipColors(
                                    selectedContainerColor = BrandTeal,
                                    selectedLabelColor = Color.White
                                )
                            )
                        }
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            "${selectedCodes.size} of ${filteredPosts.size} selected",
                            style = MaterialTheme.typography.labelLarge
                        )
                        Row {
                            TextButton(onClick = {
                                selectedCodes = filteredPosts.map { it.shortCode }.toSet()
                            }) { Text("Select All") }
                            TextButton(onClick = { selectedCodes = emptySet() }) { Text("Clear") }
                        }
                    }
                }

                if (errorMsg != null) {
                    Surface(
                        color = ErrorRed.copy(alpha = 0.14f),
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 14.dp, vertical = 6.dp)
                    ) {
                        Row(
                            modifier = Modifier.padding(12.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(errorMsg.orEmpty(), color = ErrorRed, modifier = Modifier.weight(1f), style = MaterialTheme.typography.bodySmall)
                            TextButton(onClick = { loadPage(nextCursor) }) { Text("Retry") }
                        }
                    }
                }

                // 3-column post grid
                Box(modifier = Modifier.weight(1f)) {
                    if (isLoading && posts.isEmpty()) {
                        CircularProgressIndicator(
                            color = BrandTeal,
                            modifier = Modifier.align(Alignment.Center)
                        )
                    } else {
                        LazyVerticalGrid(
                            columns = GridCells.Fixed(3),
                            contentPadding = PaddingValues(12.dp),
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                            modifier = Modifier.fillMaxSize()
                        ) {
                            items(filteredPosts, key = { it.shortCode }) { post ->
                                val selected = post.shortCode in selectedCodes
                                Box(
                                    modifier = Modifier
                                        .aspectRatio(1f)
                                        .clip(RoundedCornerShape(10.dp))
                                        .background(MaterialTheme.colorScheme.surfaceVariant)
                                        .then(
                                            if (selected) Modifier.border(3.dp, BrandTeal, RoundedCornerShape(10.dp))
                                            else Modifier
                                        )
                                        .clickable {
                                            selectedCodes = if (selected) {
                                                selectedCodes - post.shortCode
                                            } else {
                                                selectedCodes + post.shortCode
                                            }
                                        }
                                ) {
                                    if (!post.thumbnailUrl.isNullOrBlank()) {
                                        AsyncImage(
                                            model = post.thumbnailUrl,
                                            contentDescription = null,
                                            contentScale = ContentScale.Crop,
                                            modifier = Modifier.fillMaxSize()
                                        )
                                    }
                                    // Type badge top-right
                                    if (post.mediaType != IgMediaType.PHOTO) {
                                        Surface(
                                            color = Color.Black.copy(alpha = 0.65f),
                                            shape = RoundedCornerShape(6.dp),
                                            modifier = Modifier
                                                .align(Alignment.TopEnd)
                                                .padding(4.dp)
                                        ) {
                                            Row(
                                                modifier = Modifier.padding(horizontal = 5.dp, vertical = 2.dp),
                                                verticalAlignment = Alignment.CenterVertically
                                            ) {
                                                Icon(
                                                    if (post.mediaType == IgMediaType.VIDEO) Icons.Rounded.PlayArrow else Icons.Rounded.Collections,
                                                    contentDescription = null,
                                                    tint = Color.White,
                                                    modifier = Modifier.size(13.dp)
                                                )
                                                if (post.mediaType == IgMediaType.CAROUSEL && post.carouselCount > 1) {
                                                    Text(
                                                        "${post.carouselCount}",
                                                        color = Color.White,
                                                        fontSize = 10.sp
                                                    )
                                                }
                                            }
                                        }
                                    }
                                    // Selection checkbox bottom-right
                                    Icon(
                                        if (selected) Icons.Rounded.CheckCircle else Icons.Rounded.RadioButtonUnchecked,
                                        contentDescription = null,
                                        tint = if (selected) BrandTeal else Color.White.copy(alpha = 0.85f),
                                        modifier = Modifier
                                            .align(Alignment.BottomEnd)
                                            .padding(4.dp)
                                            .size(22.dp)
                                    )
                                }
                            }
                        }
                    }
                }

                // Footer action bar (Load More + Batch Download)
                Surface(tonalElevation = 3.dp, modifier = Modifier.fillMaxWidth()) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 14.dp, vertical = 10.dp),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        if (nextCursor != null) {
                            OutlinedButton(
                                onClick = { loadPage(nextCursor) },
                                enabled = !isLoading && !isBatchDownloading,
                                shape = RoundedCornerShape(12.dp)
                            ) {
                                Text(if (isLoading) "Loading…" else "Load More")
                            }
                        }

                        Button(
                            onClick = {
                                val chosen = filteredPosts.filter { it.shortCode in selectedCodes }
                                if (chosen.isEmpty()) return@Button
                                scope.launch {
                                    isBatchDownloading = true
                                    var queued = 0
                                    for (post in chosen) {
                                        val items = extractor.fetchPostItemsForBatch(post.shortCode).getOrNull().orEmpty()
                                        items.forEachIndexed { idx, mediaItem ->
                                            val ext = if (mediaItem.isVideo) "mp4" else "jpg"
                                            val title = if (items.size > 1) "${mediaItem.baseName}_${idx + 1}" else mediaItem.baseName
                                            val info = DownloadInfoModel(
                                                title = title,
                                                site = "Instagram",
                                                url = "https://www.instagram.com/p/${post.shortCode}/",
                                                username = username,
                                                thumbnail = mediaItem.thumbnailUrl,
                                                links = listOf(
                                                    MediaLink(
                                                        quality = if (mediaItem.isVideo) "Video MP4" else "Photo JPG",
                                                        extension = ext,
                                                        thumbnail = mediaItem.thumbnailUrl,
                                                        urls = listOf(
                                                            MediaUrl(
                                                                url = mediaItem.url,
                                                                extension = ext,
                                                                request = UrlRequest(
                                                                    headers = mapOf("Referer" to "https://www.instagram.com/")
                                                                )
                                                            )
                                                        )
                                                    )
                                                )
                                            )
                                            DownloadService.enqueue(context, info, info.links.first())
                                            queued++
                                        }
                                    }
                                    isBatchDownloading = false
                                    Toast.makeText(context, "Queued $queued file(s) from @$username", Toast.LENGTH_SHORT).show()
                                    onDismiss()
                                    onNavigateToDownloads()
                                }
                            },
                            enabled = selectedCodes.isNotEmpty() && !isBatchDownloading,
                            colors = ButtonDefaults.buttonColors(containerColor = BrandTeal),
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier.weight(1f)
                        ) {
                            if (isBatchDownloading) {
                                CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp, color = Color.White)
                                Spacer(Modifier.width(8.dp))
                                Text("Queueing…", color = Color.White)
                            } else {
                                Icon(Icons.Rounded.Download, contentDescription = null, tint = Color.White)
                                Spacer(Modifier.width(6.dp))
                                Text("Download (${selectedCodes.size})", color = Color.White)
                            }
                        }
                    }
                }
            }
        }
    }
}
